//! `droiduin.display.RemoteSurface` natives: both ends of an `android.view.Surface` parceled
//! to another process (`display/remote.rs` has the model).
//!
//! The producer's end ([`connect`]) is a headless [`Subsurface`] whose frames are calls to
//! the consumer: each [`Request`] becomes a call of a static Java method of
//! `RemoteSurface`, which makes the Binder transaction on the Surface's producer binder
//! (descriptors cross as numbers, duplicated into the parcel there) and returns the
//! consumer's answer as one `long` ([`State::pack`]). The handle is a Subsurface handle like
//! any other (`natives/surface.rs`), so canvases, `ANativeWindow`s and EGL window surfaces
//! use it unchanged.
//!
//! The consumer's end is a [`Consumer`] per producer binder: what it keeps between the
//! producer's calls (its mapping of the shared pixel memory, the dmabuf descriptors of each
//! ring slot, and which slots the compositor holds), dropped when the producer detaches or
//! its process dies (`RemoteSurface.Consumer`). Each call names the Surface's native surface
//! as it is then, posts to it, and answers with its state. Java runs the calls of one
//! consumer one at a time.
//!
//! The calls of the app's native layers (`ASurfaceControl`) on a remote Surface cross the same
//! way ([`call_layers`], [`layers`]), but need no [`Consumer`] and run beside its calls: one
//! may wait for a frame.
//!
//! Everything a call carries comes from another process (of the same app): sizes, plane
//! counts and descriptors are checked before use, and a frame that fails is dropped.

use std::{
    ffi::c_void,
    os::fd::{AsFd, AsRawFd, BorrowedFd, FromRawFd, OwnedFd},
    sync::{
        Arc, OnceLock,
        atomic::{AtomicBool, AtomicU32, Ordering},
    },
};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{GlobalRef, JClass, JIntArray, JObject, JValue},
    sys::{jboolean, jint, jlong},
};

use super::surface::subsurface;
use crate::display::{
    Subsurface,
    dmabuf::{self, Hold, Picture, Plane, Posted},
    layers,
    remote::{Call, LayerCall, MAX_SIDE, Mapping, RING, Remote, Request, State, Status},
};

const CLASS: &str = "droiduin/display/RemoteSurface";

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native(
                "nConnect",
                "(Landroid/os/IBinder;)J",
                connect as *mut c_void,
            ),
            native("nRefresh", "(J)J", refresh as *mut c_void),
            native("nConsumer", "()J", consumer as *mut c_void),
            native("nFree", "(J)V", free as *mut c_void),
            native("nQuery", "(JJZ)J", query as *mut c_void),
            native("nLayers", "(JJ[I[I)J", layers as *mut c_void),
            native("nLayersGone", "(J)V", layers_gone as *mut c_void),
            native("nPostPixels", "(JJIIIZ)J", post_pixels as *mut c_void),
            native("nPostDmabuf", "(JJI[IIIIJ[IZ)J", post_dmabuf as *mut c_void),
        ],
    )
}

/// `RemoteSurface`, for the producer's calls from any thread.
static JAVA: OnceLock<(JavaVM, GlobalRef)> = OnceLock::new();

/// Makes `request` on `producer` (the Surface's binder) through `RemoteSurface`'s static
/// methods; `None` when the call failed (they answer -1) or Java can't be reached.
fn call(producer: &GlobalRef, request: &Request) -> Option<State> {
    let (vm, class) = JAVA.get()?;
    let mut env = vm.attach_current_thread_permanently().ok()?;
    let answer = env.with_local_frame(8, |env| -> jni::errors::Result<jlong> {
        let class: &JClass = class.as_obj().into();
        let binder = JValue::Object(producer.as_obj());
        match request {
            Request::Query { wait } => env
                .call_static_method(
                    class,
                    "query",
                    "(Landroid/os/IBinder;Z)J",
                    &[binder, (*wait).into()],
                )?
                .j(),
            Request::Pixels { fd, size, paced } => {
                let fd = fd.map_or(-1, |fd| fd.as_raw_fd());
                let args = [
                    binder,
                    fd.into(),
                    size.0.into(),
                    size.1.into(),
                    (*paced).into(),
                ];
                env.call_static_method(class, "postPixels", "(Landroid/os/IBinder;IIIZ)J", &args)?
                    .j()
            }
            Request::Dmabuf {
                slot,
                fds,
                picture,
                paced,
            } => {
                let layout: Vec<jint> = picture
                    .planes
                    .iter()
                    .flat_map(|p| [p.offset as jint, p.stride as jint])
                    .collect();
                let layout_array = env.new_int_array(layout.len() as jint)?;
                env.set_int_array_region(&layout_array, 0, &layout)?;
                let fd_array = if *fds {
                    let raw: Vec<jint> = picture.planes.iter().map(|p| p.fd).collect();
                    let array = env.new_int_array(raw.len() as jint)?;
                    env.set_int_array_region(&array, 0, &raw)?;
                    JObject::from(array)
                } else {
                    JObject::null()
                };
                let args = [
                    binder,
                    (*slot as jint).into(),
                    JValue::Object(&fd_array),
                    picture.size.0.into(),
                    picture.size.1.into(),
                    (picture.format as jint).into(),
                    (picture.modifier as jlong).into(),
                    JValue::Object(&layout_array),
                    (*paced).into(),
                ];
                env.call_static_method(
                    class,
                    "postDmabuf",
                    "(Landroid/os/IBinder;I[IIIIJ[IZ)J",
                    &args,
                )?
                .j()
            }
            Request::Detach => {
                env.call_static_method(class, "detach", "(Landroid/os/IBinder;)V", &[binder])?;
                Ok(-1)
            }
        }
    });
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
    State::unpack(answer.ok()?)
}

/// Makes layer call `words` with `fds` on `producer`, for the layers of process `client`.
fn call_layers(producer: &GlobalRef, client: u64, words: &[i32], fds: &[BorrowedFd]) -> jlong {
    let Some((vm, class)) = JAVA.get() else {
        return layers::FAILED;
    };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return layers::FAILED;
    };
    let answer = env.with_local_frame(8, |env| -> jni::errors::Result<jlong> {
        let class: &JClass = class.as_obj().into();
        let word_array = env.new_int_array(words.len() as jint)?;
        env.set_int_array_region(&word_array, 0, words)?;
        let raw: Vec<jint> = fds.iter().map(|fd| fd.as_raw_fd()).collect();
        let fd_array = env.new_int_array(raw.len() as jint)?;
        env.set_int_array_region(&fd_array, 0, &raw)?;
        let args = [
            JValue::Object(producer.as_obj()),
            (client as jlong).into(),
            JValue::Object(&word_array),
            JValue::Object(&fd_array),
        ];
        env.call_static_method(class, "layers", "(Landroid/os/IBinder;J[I[I)J", &args)?
            .j()
    });
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
    answer.unwrap_or(layers::FAILED)
}

/// The producer's end of the Surface behind `producer`, another process's binder: a new
/// Subsurface handle (one reference) with the consumer's size, already destroyed if the
/// consumer's surface is.
extern "system" fn connect(env: JNIEnv, class: JClass, producer: JObject) -> jlong {
    if JAVA.get().is_none()
        && let (Ok(vm), Ok(class)) = (env.get_java_vm(), env.new_global_ref(&class))
    {
        let _ = JAVA.set((vm, class));
    }
    let Ok(producer) = env.new_global_ref(producer) else {
        return 0;
    };
    let layer_producer = producer.clone();
    let call: Call = Box::new(move |request| call(&producer, request));
    let layers: LayerCall =
        Box::new(move |client, words, fds| call_layers(&layer_producer, client, words, fds));
    Arc::into_raw(Subsurface::remote(Remote::new(call, layers))) as jlong
}

/// Asks the consumer of producer surface `handle` for its size now: `width << 32 | height`,
/// 0 once the surface is destroyed.
extern "system" fn refresh(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    let Some(sub) = subsurface(handle) else {
        return 0;
    };
    sub.refresh();
    if sub.is_destroyed() {
        return 0;
    }
    let (w, h) = sub.size();
    (w as jlong) << 32 | h as jlong
}

/// What a consumer keeps for one producer.
#[derive(Default)]
struct Consumer {
    /// The shared pixel memory and the frame size it holds.
    pixels: Option<(Mapping, (i32, i32))>,
    /// The descriptors of each ring slot's picture, plane by plane.
    ring: [Vec<OwnedFd>; RING],
    /// How many posts of each slot the compositor still holds.
    busy: Arc<[AtomicU32; RING]>,
}

impl Consumer {
    fn busy(&self) -> u8 {
        let held = |i: usize| self.busy[i].load(Ordering::Acquire) > 0;
        (0..RING).fold(0, |mask, i| mask | (held(i) as u8) << i)
    }

    /// The answer to a call that left a frame with fate `status` on `sub` (`None`: the
    /// Surface has no native surface).
    fn state(&self, sub: Option<&Subsurface>, status: Status) -> jlong {
        let sub = sub.filter(|s| !s.is_destroyed());
        State {
            size: sub.map_or((1, 1), |s| s.size()),
            alive: sub.is_some(),
            dmabuf: sub.is_some_and(|s| s.takes_dmabuf(rgb_format(s), 0, 0).is_ok()),
            busy: self.busy(),
            status,
        }
        .pack()
    }
}

/// The DRM format of a producer's RGBA frames on `sub`: without alpha on an opaque surface
/// (a SurfaceView's default), as its own EGL window surfaces present.
fn rgb_format(sub: &Subsurface) -> u32 {
    if sub.is_opaque() {
        dmabuf::XBGR8888
    } else {
        dmabuf::ABGR8888
    }
}

/// A slot's share of [`Consumer::busy`], given back when the compositor releases the buffer.
struct Held {
    busy: Arc<[AtomicU32; RING]>,
    slot: usize,
}

fn hold(busy: &Arc<[AtomicU32; RING]>, slot: usize) -> Hold {
    /// # Safety
    /// `ptr` is the `Box<Held>` of one `hold`, released once.
    unsafe fn release(ptr: *mut c_void) {
        // SAFETY: per the contract.
        let held = unsafe { Box::from_raw(ptr.cast::<Held>()) };
        held.busy[held.slot].fetch_sub(1, Ordering::AcqRel);
    }
    busy[slot].fetch_add(1, Ordering::AcqRel);
    let held = Box::new(Held {
        busy: busy.clone(),
        slot,
    });
    // SAFETY: `release` frees the box once, from any thread (it holds an `Arc` of atomics).
    unsafe { Hold::new(Box::into_raw(held).cast(), release) }
}

extern "system" fn consumer(_: JNIEnv, _: JClass) -> jlong {
    Box::into_raw(Box::<Consumer>::default()) as jlong
}

extern "system" fn free(_: JNIEnv, _: JClass, consumer: jlong) {
    if consumer != 0 {
        // SAFETY: the handle of `consumer`, which Java gives back once, with no call on it
        // running.
        drop(unsafe { Box::from_raw(consumer as *mut Consumer) });
    }
}

/// The consumer behind a handle Java holds (it runs one call at a time on each).
///
/// # Safety
/// `handle` is a live handle from [`consumer`], used by this call alone.
unsafe fn borrow<'a>(handle: jlong) -> &'a mut Consumer {
    // SAFETY: per the contract.
    unsafe { &mut *(handle as *mut Consumer) }
}

/// The state of the Surface whose native surface is `surface` (0: none), after waiting for a
/// free ring slot with `wait`.
extern "system" fn query(
    _: JNIEnv,
    _: JClass,
    consumer: jlong,
    surface: jlong,
    wait: jboolean,
) -> jlong {
    // SAFETY: Java's live handle, in its one call.
    let consumer = unsafe { borrow(consumer) };
    let sub = subsurface(surface);
    if wait != 0
        && consumer.busy().count_ones() as usize >= RING
        && let Some(sub) = &sub
    {
        sub.await_release();
    }
    consumer.state(sub.as_deref(), Status::Shown)
}

/// Shows the `width` x `height` frame in the producer's shared memory; `fd` (owned from
/// here) is that memory when it is new, else -1.
extern "system" fn post_pixels(
    mut env: JNIEnv,
    _: JClass,
    consumer: jlong,
    surface: jlong,
    fd: jint,
    width: jint,
    height: jint,
    paced: jboolean,
) -> jlong {
    // SAFETY: Java's live handle, in its one call.
    let consumer = unsafe { borrow(consumer) };
    // SAFETY: Java detached the descriptor for this call to own.
    let fd = (fd >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fd) });
    let sub = subsurface(surface);
    let size = (width, height);
    let valid = width > 0 && height > 0 && width <= MAX_SIDE && height <= MAX_SIDE;
    if let Some(fd) = fd {
        consumer.pixels = None;
        if valid {
            let len = width as usize * height as usize * 4;
            match Mapping::of(fd.as_fd(), len) {
                Ok(map) => consumer.pixels = Some((map, size)),
                Err(e) => eprintln!("E/droiduin: remote surface memory: {e}"),
            }
        }
    }
    let shown = match (&sub, &consumer.pixels) {
        (Some(sub), Some((map, held))) if *held == size => sub
            .post_shared(map.bytes(), size, paced != 0)
            .unwrap_or_else(|e| {
                eprintln!("E/droiduin: remote surface post: {e}");
                false
            }),
        _ => false,
    };
    if let (true, Some(sub)) = (shown, &sub)
        && sub.is_texture()
    {
        super::egl::notify_frame(&mut env, sub);
    }
    let status = if shown {
        Status::Shown
    } else {
        Status::Dropped
    };
    consumer.state(sub.as_deref(), status)
}

/// The ints of `array`, none for null.
fn ints(env: &mut JNIEnv, array: &JIntArray) -> Vec<jint> {
    if array.is_null() {
        return Vec::new();
    }
    let mut v = vec![0; env.get_array_length(array).unwrap_or(0) as usize];
    if env.get_int_array_region(array, 0, &mut v).is_err() {
        let _ = env.exception_clear();
        v.clear();
    }
    v
}

/// The descriptors in `raw` (negative: none).
///
/// # Safety
/// Each is open, and this call's to own.
unsafe fn owned(raw: &[jint]) -> Vec<OwnedFd> {
    raw.iter()
        .filter(|&&fd| fd >= 0)
        // SAFETY: per the contract.
        .map(|&fd| unsafe { OwnedFd::from_raw_fd(fd) })
        .collect()
}

/// A layer call of process `client` on the Surface whose native surface is `surface` (0:
/// none); `fds` are owned from here. Any number run at a time.
extern "system" fn layers(
    mut env: JNIEnv,
    _: JClass,
    surface: jlong,
    client: jlong,
    words: JIntArray,
    fds: JIntArray,
) -> jlong {
    // SAFETY: Java detached each descriptor for this call to own.
    let fds = unsafe { owned(&ints(&mut env, &fds)) };
    let words = ints(&mut env, &words);
    layers::receive(subsurface(surface).as_ref(), client as u64, &words, fds)
}

/// Process `client`, which made layers, died.
extern "system" fn layers_gone(_: JNIEnv, _: JClass, client: jlong) {
    layers::client_gone(client as u64);
}

/// Shows the dmabuf picture of ring slot `slot`: `fds` (owned from here) are its planes'
/// descriptors when the slot's picture is new, else null; `layout` is each plane's offset
/// and stride.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn post_dmabuf(
    mut env: JNIEnv,
    _: JClass,
    consumer: jlong,
    surface: jlong,
    slot: jint,
    fds: JIntArray,
    width: jint,
    height: jint,
    format: jint,
    modifier: jlong,
    layout: JIntArray,
    paced: jboolean,
) -> jlong {
    // SAFETY: Java's live handle, in its one call.
    let consumer = unsafe { borrow(consumer) };
    // SAFETY: Java detached each descriptor for this call to own.
    let fds = unsafe { owned(&ints(&mut env, &fds)) };
    let layout = ints(&mut env, &layout);
    let sub = subsurface(surface);
    let slot = slot as usize;
    let valid = slot < RING
        && width > 0
        && height > 0
        && width <= MAX_SIDE
        && height <= MAX_SIDE
        && dmabuf::is_rgb(format as u32)
        && !layout.is_empty()
        && layout.len() <= dmabuf::PLANES * 2
        && layout.len().is_multiple_of(2);
    if !valid {
        return consumer.state(sub.as_deref(), Status::Dropped);
    }
    if !fds.is_empty() {
        consumer.ring[slot] = fds;
    }
    let (Some(sub), true) = (&sub, consumer.ring[slot].len() == layout.len() / 2) else {
        return consumer.state(sub.as_deref(), Status::Dropped);
    };
    let planes: Vec<Plane> = consumer.ring[slot]
        .iter()
        .zip(layout.as_chunks::<2>().0)
        .map(|(fd, &[offset, stride])| Plane {
            fd: fd.as_raw_fd(),
            offset: offset as u32,
            stride: stride as u32,
        })
        .collect();
    let picture = Picture {
        format: rgb_format(sub),
        modifier: modifier as u64,
        size: (width, height),
        planes: &planes,
        standard: 0,
        range: 0,
    };
    let posted = sub.post_dmabuf_paced(&picture, hold(&consumer.busy, slot), paced != 0);
    let status = match posted {
        Posted::Shown => Status::Shown,
        Posted::Dropped => Status::Dropped,
        Posted::Unsupported(_, why) => {
            static LOGGED: AtomicBool = AtomicBool::new(false);
            if !LOGGED.swap(true, Ordering::Relaxed) {
                eprintln!(
                    "I/droiduin: a remote Surface's dmabuf frames are not shown as they are: {why}"
                );
            }
            Status::Unsupported
        }
    };
    consumer.state(Some(sub), status)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_slot_is_busy_until_every_hold_is_released() {
        let consumer = Consumer::default();
        assert_eq!(consumer.busy(), 0);
        let first = hold(&consumer.busy, 1);
        // The same slot posted again before the compositor released the first post.
        let second = hold(&consumer.busy, 1);
        let other = hold(&consumer.busy, 2);
        assert_eq!(consumer.busy(), 0b110);
        drop(first);
        assert_eq!(consumer.busy(), 0b110);
        drop(second);
        assert_eq!(consumer.busy(), 0b100);
        drop(other);
        assert_eq!(consumer.busy(), 0);
    }

    #[test]
    fn a_surface_that_is_gone_answers_not_alive() {
        let consumer = Consumer::default();
        let state = State::unpack(consumer.state(None, Status::Dropped)).unwrap();
        assert!(!state.alive && !state.dmabuf);
        let sub = Subsurface::headless(320, 200);
        let state = State::unpack(consumer.state(Some(&sub), Status::Shown)).unwrap();
        // Headless: alive, at its size, and no dmabufs.
        assert_eq!(
            (state.size, state.alive, state.dmabuf),
            ((320, 200), true, false)
        );
        sub.unmap_headless();
        let state = State::unpack(consumer.state(Some(&sub), Status::Shown)).unwrap();
        assert!(!state.alive);
    }
}
