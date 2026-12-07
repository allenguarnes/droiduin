//! `droiduin.display.Subsurface` natives: the [`Subsurface`] behind an `android.view.Surface`
//! of a SurfaceView, of a SurfaceControl layer, or of a SurfaceTexture (a headless texture
//! surface whose frames a TextureView shows through a Bitmap, [`show_frame`]).
//!
//! A handle is an `Arc<Subsurface>` pointer (`Arc::into_raw`); each `nCreate` or `nRetain`
//! is one reference, dropped by `nRelease`. EGL window surfaces take their own
//! ([`subsurface`]). `nCreate`,
//! `nPlace`, `nRestack` and `nDestroy` run on the main thread (they use its display
//! connection); `nCreateDetached` (a layer's surface, in no window until placed), `nResize`,
//! `nPost` and `nProbe` run on any thread.
//!
//! Headless SurfaceView surfaces are listed ([`HEADLESS`]) for window snapshots, which
//! composite each placed one's last frame ([`headless`], [`placement`]).
//!
//! Frames a consumer takes become immutable images over buffers of the surface's
//! [`FramePool`]: a buffer goes back to the pool when Skia drops its image (the bitmap shows a
//! newer frame and no recording or replay holds it), so a playing video reuses two or three
//! buffers instead of a mutable bitmap that each recording snapshots, a frame-sized allocation
//! per frame.

use std::{
    ffi::c_void,
    sync::{Arc, Mutex, Weak},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JIntArray, JLongArray},
    sys::{jboolean, jfloat, jint, jlong, jlongArray},
};
use skia_safe::{AlphaType, ColorType, Data, IRect, ISize, ImageInfo, Picture, images};

use super::display::with_display;
use super::graphics::bitmap::{NativeBitmap, external_handle, from_handle};
use crate::display::{SubPlacement, Subsurface, SurfaceFactory, import::frames};

const CLASS: &str = "droiduin/display/Subsurface";

/// Headless SurfaceView surfaces, oldest first.
static HEADLESS: Mutex<Vec<Weak<Subsurface>>> = Mutex::new(Vec::new());

/// The frame pool of each surface a consumer has taken frames from; dropped with the surface.
static POOLS: Mutex<Vec<(Weak<Subsurface>, Arc<FramePool>)>> = Mutex::new(Vec::new());

/// Free frame buffers of one surface. Buffers in use belong to the images over them.
#[derive(Default)]
struct FramePool {
    free: Mutex<Vec<Vec<u8>>>,
}

impl FramePool {
    /// Free buffers kept: frames come back one at a time, each soon taken again.
    const KEEP: usize = 2;

    /// The pool of the surface behind `handle`, made on first use.
    fn of(handle: jlong) -> Arc<FramePool> {
        let ptr = handle as *const Subsurface;
        let mut pools = POOLS.lock().unwrap_or_else(|e| e.into_inner());
        // A live one only: a dead surface's address may be reused.
        let live = |s: &Weak<Subsurface>| std::ptr::eq(s.as_ptr(), ptr) && s.strong_count() > 0;
        if let Some((_, pool)) = pools.iter().find(|(s, _)| live(s)) {
            return pool.clone();
        }
        pools.retain(|(s, _)| s.strong_count() > 0);
        let pool = Arc::new(FramePool::default());
        // A new reference only to take its `Weak`, dropped at once.
        if let Some(sub) = subsurface(handle) {
            pools.push((Arc::downgrade(&sub), pool.clone()));
        }
        pool
    }

    /// A buffer of `len` bytes, its old contents left: free if there is one, else new.
    fn take(self: &Arc<Self>, len: usize) -> PooledFrame {
        let reused = {
            let mut free = self.free.lock().unwrap_or_else(|e| e.into_inner());
            free.iter()
                .position(|b| b.len() == len)
                .map(|i| free.swap_remove(i))
        };
        PooledFrame {
            buf: reused.unwrap_or_else(|| vec![0; len]),
            pool: Arc::downgrade(self),
        }
    }
}

/// Drops the pools of surfaces that are gone.
fn drop_dead_pools() {
    let mut pools = POOLS.lock().unwrap_or_else(|e| e.into_inner());
    if !pools.is_empty() {
        pools.retain(|(s, _)| s.strong_count() > 0);
    }
}

/// A frame buffer that returns to its pool when dropped (by Skia, with the last reference to
/// the image's data).
struct PooledFrame {
    buf: Vec<u8>,
    pool: Weak<FramePool>,
}

impl AsRef<[u8]> for PooledFrame {
    fn as_ref(&self) -> &[u8] {
        &self.buf
    }
}

impl Drop for PooledFrame {
    fn drop(&mut self) {
        let Some(pool) = self.pool.upgrade() else {
            return;
        };
        let mut free = pool.free.lock().unwrap_or_else(|e| e.into_inner());
        if free.len() < FramePool::KEEP {
            free.push(std::mem::take(&mut self.buf));
        }
    }
}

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
            native("nCreate", "(III)J", create as *mut c_void),
            native("nPlace", "(JIIIIIIIZZIIIIF)V", place as *mut c_void),
            native("nCreateDetached", "(II)J", create_detached as *mut c_void),
            native("nRestack", "(I[JI)V", restack as *mut c_void),
            native("nResize", "(JII)V", resize as *mut c_void),
            native("nDestroy", "(J)V", destroy as *mut c_void),
            native("nRetain", "(J)J", retain as *mut c_void),
            native("nRelease", "(J)V", release as *mut c_void),
            native("nPost", "(JJIIII)Z", post as *mut c_void),
            native("nProbe", "(J)I", probe as *mut c_void),
            native("nCreateTexture", "(II)J", create_texture as *mut c_void),
            native("nFrames", "(J)J", frames as *mut c_void),
            native("nFrameSize", "(J)J", frame_size as *mut c_void),
            native("nCopyFrame", "(JJZ)J", copy_frame as *mut c_void),
            native("nShowFrame", "(JJZ)J", show_frame as *mut c_void),
            native("nFrameBitmap", "(II)J", frame_bitmap as *mut c_void),
            native("nHeadless", "()[J", headless as *mut c_void),
            native("nPlacement", "(J[I)Z", placement as *mut c_void),
            native("nTakeTimestamp", "(J)J", take_timestamp as *mut c_void),
            native("nSetPaced", "(JZ)V", set_paced as *mut c_void),
        ],
    )
}

/// A new reference to the subsurface behind `handle`, or `None` for 0.
pub(super) fn subsurface(handle: jlong) -> Option<Arc<Subsurface>> {
    if handle == 0 {
        return None;
    }
    let ptr = handle as *const Subsurface;
    // SAFETY: a nonzero handle is an `Arc::into_raw` pointer whose count the Java `Surface`
    // holds until `nRelease`; callers only pass handles of live surfaces.
    unsafe {
        Arc::increment_strong_count(ptr);
        Some(Arc::from_raw(ptr))
    }
}

/// Borrows the subsurface behind a live nonzero `handle`.
fn borrow<'a>(handle: jlong) -> &'a Subsurface {
    // SAFETY: as in `subsurface`: the Java side keeps the count while it calls in.
    unsafe { &*(handle as *const Subsurface) }
}

/// A subsurface of window `window` (headless when there is no such window or display),
/// sized `width` x `height` px until placed.
extern "system" fn create(_: JNIEnv, _: JClass, window: jint, width: jint, height: jint) -> jlong {
    let (w, h) = (width.max(1) as u32, height.max(1) as u32);
    let sub = (window >= 0)
        .then(|| with_display(|d| d.create_subsurface(window as u32)))
        .flatten()
        .unwrap_or_else(|| headless_surface(w, h));
    sub.set_size(w, h);
    Arc::into_raw(sub) as jlong
}

/// Makes SurfaceControl surfaces off the main thread; set while a display is connected.
static FACTORY: Mutex<Option<SurfaceFactory>> = Mutex::new(None);

/// Sets (or, disconnected, clears) the display's [`SurfaceFactory`].
pub(super) fn set_factory(factory: Option<SurfaceFactory>) {
    *FACTORY.lock().unwrap_or_else(|e| e.into_inner()) = factory;
}

/// A surface in no window yet (a SurfaceControl's), from any thread: it shows once placed in
/// one. Headless without a display.
extern "system" fn create_detached(_: JNIEnv, _: JClass, width: jint, height: jint) -> jlong {
    let (w, h) = (width.max(1) as u32, height.max(1) as u32);
    let factory = FACTORY.lock().unwrap_or_else(|e| e.into_inner()).clone();
    let sub = match factory {
        Some(f) => f.create(w, h),
        None => headless_surface(w, h),
    };
    Arc::into_raw(sub) as jlong
}

/// Sets the buffer size producers draw at next. Any thread.
extern "system" fn resize(_: JNIEnv, _: JClass, handle: jlong, width: jint, height: jint) {
    if handle != 0 {
        borrow(handle).set_size(width.max(1) as u32, height.max(1) as u32);
    }
}

/// Stacks the surfaces `handles` (bottom first) in window `window`, its own surface after
/// the first `window_at` of them.
extern "system" fn restack(
    env: JNIEnv,
    _: JClass,
    window: jint,
    handles: JLongArray,
    window_at: jint,
) {
    if window < 0 {
        return;
    }
    let Ok(len) = env.get_array_length(&handles) else {
        return;
    };
    let mut raw = vec![0; len as usize];
    if env.get_long_array_region(&handles, 0, &mut raw).is_err() {
        return;
    }
    let subs: Vec<Arc<Subsurface>> = raw.into_iter().filter_map(subsurface).collect();
    with_display(|d| {
        d.restack_subsurfaces(window as u32, &subs, window_at.max(0) as usize);
        Ok(())
    });
}

/// A headless surface, listed for window snapshots.
fn headless_surface(width: u32, height: u32) -> Arc<Subsurface> {
    let sub = Subsurface::headless(width, height);
    let mut list = HEADLESS.lock().unwrap_or_else(|e| e.into_inner());
    list.retain(|s| s.strong_count() > 0);
    list.push(Arc::downgrade(&sub));
    sub
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn place(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    window: jint,
    x: jint,
    y: jint,
    width: jint,
    height: jint,
    buffer_width: jint,
    buffer_height: jint,
    above: jboolean,
    opaque: jboolean,
    clip_x: jint,
    clip_y: jint,
    clip_width: jint,
    clip_height: jint,
    alpha: jfloat,
) {
    let Some(sub) = subsurface(handle) else {
        return;
    };
    let place = SubPlacement {
        rect: [x, y, width, height],
        buffer: (buffer_width.max(1) as u32, buffer_height.max(1) as u32),
        above: above != 0,
        opaque: opaque != 0,
        clip: [clip_x, clip_y, clip_width, clip_height],
        alpha,
    };
    if sub.is_headless() || window < 0 {
        sub.place_headless(&place);
        return;
    }
    with_display(|d| {
        d.place_subsurface(&sub, window as u32, &place);
        Ok(())
    });
}

extern "system" fn destroy(_: JNIEnv, _: JClass, handle: jlong) {
    if handle == 0 {
        return;
    }
    let sub = borrow(handle);
    if sub.is_headless() {
        sub.unmap_headless();
        return;
    }
    // Without a display (disconnected), there is nothing left to unmap.
    with_display(|d| {
        d.destroy_subsurface(sub);
        Ok(())
    });
}

extern "system" fn retain(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle != 0 {
        // SAFETY: a live handle (the caller holds a reference); this adds one.
        unsafe { Arc::increment_strong_count(handle as *const Subsurface) };
    }
    handle
}

extern "system" fn release(_: JNIEnv, _: JClass, handle: jlong) {
    release_handle(handle);
}

fn release_handle(handle: jlong) {
    if handle != 0 {
        // SAFETY: the caller hands back one reference from `create`, `retain` or
        // `headless`, once.
        drop(unsafe { Arc::from_raw(handle as *const Subsurface) });
        drop_dead_pools();
    }
}

/// Replays a `Box<Picture>` handle (ownership moves here) into the surface; `left..bottom`
/// is the dirty rect, empty for all of it.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn post(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    picture: jlong,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
) -> jboolean {
    if picture == 0 {
        return 0;
    }
    // SAFETY: the handle is a `Box<Picture>` from `nRecordPicture` whose ownership the
    // caller hands over.
    let picture = *unsafe { Box::from_raw(picture as *mut Picture) };
    if handle == 0 {
        return 0;
    }
    let dirty = IRect::new(left, top, right, bottom);
    let dirty = (!dirty.is_empty()).then_some(dirty);
    match borrow(handle).post(&picture, dirty) {
        Ok(shown) => shown.into(),
        Err(e) => {
            eprintln!("E/droiduin: surface post: {e}");
            0
        }
    }
}

/// A SurfaceTexture's surface, `width` x `height` px until resized.
extern "system" fn create_texture(_: JNIEnv, _: JClass, width: jint, height: jint) -> jlong {
    Arc::into_raw(Subsurface::texture(
        width.max(1) as u32,
        height.max(1) as u32,
    )) as jlong
}

/// Frames produced so far.
extern "system" fn frames(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return 0;
    }
    borrow(handle).frames() as jlong
}

/// The last frame's size, `width << 32 | height`, or 0 before the first frame.
extern "system" fn frame_size(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return 0;
    }
    borrow(handle)
        .frame_size()
        .map_or(0, |(w, h)| (w as jlong) << 32 | h as jlong)
}

/// Copies the last frame into the bitmap `bitmap` (its size), alpha forced to opaque when
/// `opaque`; returns the frame's number, or -1 if there is none or the size differs.
extern "system" fn copy_frame(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    bitmap: jlong,
    opaque: jboolean,
) -> jlong {
    if handle == 0 || bitmap == 0 {
        return -1;
    }
    // SAFETY: the Java Bitmap holds its handle across this call.
    let target = unsafe { from_handle(bitmap) };
    borrow(handle)
        .read_frame(|data, size, n| {
            if target.write_frame(data, size, opaque != 0) {
                n as jlong
            } else {
                -1
            }
        })
        .unwrap_or(-1)
}

/// Shows the last frame through the bitmap `bitmap` (its size): an immutable image over a
/// pooled copy of the frame, alpha forced to opaque when `opaque`, becomes what the bitmap
/// draws ([`NativeBitmap::show`]); its own pixels are left as they were. Returns the frame's
/// number, or -1 if there is none or the size differs.
extern "system" fn show_frame(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    bitmap: jlong,
    opaque: jboolean,
) -> jlong {
    if handle == 0 || bitmap == 0 {
        return -1;
    }
    // SAFETY: the Java Bitmap holds its handle across this call.
    let target = unsafe { from_handle(bitmap) };
    let Some(sub) = subsurface(handle) else {
        return -1;
    };
    if sub.gpu_frame().is_some() {
        // Should the renderer lose its GPU, the view takes the picture again, converted.
        frames::on_lost(|| {
            let vm = env.get_java_vm().ok()?;
            Some(Box::new(move |sub| {
                if let Ok(mut env) = vm.attach_current_thread_as_daemon() {
                    super::egl::notify_frame(&mut env, &sub);
                }
            }))
        });
    }
    show_pooled(&sub, &FramePool::of(handle), target, opaque != 0)
}

/// [`show_frame`] of `sub`'s last frame through `target`, with buffers from `pool`.
fn show_pooled(
    sub: &Arc<Subsurface>,
    pool: &Arc<FramePool>,
    target: &NativeBitmap,
    opaque: bool,
) -> jlong {
    // A decoder's picture the renderer has imported is drawn as it is.
    if let Some((frame, n)) = sub.gpu_frame()
        && let Some(image) = frames::image(&frame, sub)
    {
        return if target.show_texture(image) {
            n as jlong
        } else {
            -1
        };
    }
    let frame = sub.read_frame(|data, (w, h), n| {
        let len = w as usize * h as usize * 4;
        if w <= 0 || h <= 0 || data.len() < len {
            return None;
        }
        let mut buf = pool.take(len);
        buf.buf.copy_from_slice(&data[..len]);
        if opaque {
            for px in buf.buf.as_chunks_mut::<4>().0 {
                px[3] = 0xff;
            }
        }
        Some((buf, (w, h), n))
    });
    let Some(Some((buf, (w, h), n))) = frame else {
        return -1;
    };
    let alpha = if opaque {
        AlphaType::Opaque
    } else {
        AlphaType::Premul
    };
    let info = ImageInfo::new(ISize::new(w, h), ColorType::BGRA8888, alpha, None);
    let image = images::raster_from_data(&info, Data::new_with_owner(buf), w as usize * 4);
    if image.is_some_and(|image| target.show(image)) {
        n as jlong
    } else {
        -1
    }
}

/// A new `width` x `height` bitmap handle for [`show_frame`], its own pixels never written
/// (0 if the size is invalid).
extern "system" fn frame_bitmap(_: JNIEnv, _: JClass, width: jint, height: jint) -> jlong {
    external_handle(width, height)
}

/// The presentation time (ns) set for the frame just produced (`eglPresentationTimeANDROID`),
/// `Long.MIN_VALUE` if none.
extern "system" fn take_timestamp(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    if handle == 0 {
        return jlong::MIN;
    }
    borrow(handle).take_timestamp()
}

/// Paces headless EGL swaps to the display rate (the default), or not.
extern "system" fn set_paced(_: JNIEnv, _: JClass, handle: jlong, paced: jboolean) {
    if handle != 0 {
        borrow(handle).set_paced(paced != 0);
    }
}

/// The center pixel (ARGB) of the last software frame, 0 if none.
extern "system" fn probe(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    if handle == 0 {
        return 0;
    }
    borrow(handle).probe_center().unwrap_or(0) as jint
}

/// New references (handles) to the placed headless SurfaceView surfaces, oldest first; each
/// goes back through `nRelease`.
extern "system" fn headless(env: JNIEnv, _: JClass) -> jlongArray {
    let handles: Vec<jlong> = HEADLESS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .iter()
        .filter_map(Weak::upgrade)
        .filter(|s| s.placement().is_some())
        .map(|s| Arc::into_raw(s) as jlong)
        .collect();
    let array = env
        .new_long_array(handles.len() as i32)
        .and_then(|a| env.set_long_array_region(&a, 0, &handles).map(|_| a));
    match array {
        Ok(a) => a.into_raw(),
        Err(_) => {
            for h in handles {
                release_handle(h);
            }
            std::ptr::null_mut()
        }
    }
}

/// Writes a headless surface's placement into `out` (x, y, width, height, above 0/1, then the
/// clip's x, y, width, height); false when it has none.
extern "system" fn placement(env: JNIEnv, _: JClass, handle: jlong, out: JIntArray) -> jboolean {
    if handle == 0 {
        return 0;
    }
    let Some(p) = borrow(handle).placement() else {
        return 0;
    };
    let [x, y, w, h] = p.rect;
    let [cx, cy, cw, ch] = p.clip;
    env.set_int_array_region(&out, 0, &[x, y, w, h, p.above as i32, cx, cy, cw, ch])
        .is_ok()
        .into()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The address of the pixels `target` draws.
    fn shown_pixels(target: &NativeBitmap) -> usize {
        let image = target.image().expect("an image");
        image.peek_pixels().expect("raster").addr() as usize
    }

    #[test]
    fn frames_reuse_pooled_buffers() {
        let sub = Subsurface::texture(4, 2);
        let pool = Arc::new(FramePool::default());
        let handle = external_handle(4, 2);
        // SAFETY: a live handle from `external_handle`, released below.
        let target = unsafe { from_handle(handle) };
        let store = |b: u8| {
            sub.store_frame(4, 2, |dst| {
                dst.fill(b);
                true
            })
        };
        store(0x40);
        assert_eq!(show_pooled(&sub, &pool, target, true), 1);
        let first = target.image().unwrap();
        let first_px = shown_pixels(target);
        // Opaque: alpha forced; the frame's other bytes kept.
        assert_eq!(
            first.peek_pixels().unwrap().bytes().unwrap()[..4],
            [0x40, 0x40, 0x40, 0xff]
        );
        // A recording still holds the first frame: the second one gets another buffer.
        store(0x41);
        assert_eq!(show_pooled(&sub, &pool, target, false), 2);
        let second_px = shown_pixels(target);
        assert_ne!(second_px, first_px);
        assert_eq!(
            target
                .image()
                .unwrap()
                .peek_pixels()
                .unwrap()
                .bytes()
                .unwrap()[3],
            0x41
        );
        // Once nothing holds it, the first frame's buffer takes the third.
        drop(first);
        store(0x42);
        assert_eq!(show_pooled(&sub, &pool, target, false), 3);
        assert_eq!(shown_pixels(target), first_px);
        // And the second's, free again, the fourth: two buffers in all.
        store(0x43);
        assert_eq!(show_pooled(&sub, &pool, target, false), 4);
        assert_eq!(shown_pixels(target), second_px);
        // SAFETY: the handle's own count, dropped once.
        drop(unsafe { Arc::from_raw(handle as *const NativeBitmap) });
    }

    #[test]
    fn pools_go_with_their_surfaces() {
        let handle = Arc::into_raw(Subsurface::texture(2, 2)) as jlong;
        let pool = Arc::downgrade(&FramePool::of(handle));
        assert!(Arc::ptr_eq(
            &FramePool::of(handle),
            &pool.upgrade().unwrap()
        ));
        release_handle(handle);
        assert!(pool.upgrade().is_none());
    }
}
