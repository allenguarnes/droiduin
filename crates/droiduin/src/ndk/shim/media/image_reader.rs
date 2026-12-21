//! `AImageReader_*` / `AImage_*` (libmediandk): frames from any producer as `AHardwareBuffer`s.
//!
//! A reader's surface is a Java `SurfaceTexture`'s native one, as `android.media.ImageReader`'s
//! is, so every producer that can draw to a `Surface` feeds it: MediaCodec (in the video's own
//! size), EGL window surfaces, canvases and `ANativeWindow_lock`. `Surface.readerTexture` has
//! each frame reported ([`on_frame`]) on the producing thread, which copies it (BGRA rows)
//! into an RGBA `AHardwareBuffer` ([`BufferRef`]) and queues that. `AImageReader_getWindow` is
//! the producer's `ANativeWindow`, `ANativeWindow_toSurface` its Java `Surface`.
//!
//! Buffers: a deleted image's buffer goes back to the reader with its release fence, which the
//! next frame written into it waits for. A buffer the app still holds a reference to (an
//! `EGLImage` of it, say) is written again only if the app set a buffer-removed listener, whose
//! contract covers cached buffers; else the reader lets go of it. No more frames wait than the
//! app has images left to acquire (at least one): a newer frame replaces the oldest, where
//! Android may make the producer wait. Acquire fences are always -1: a queued frame is complete.
//!
//! Listeners run on a thread of the reader's own, one call per frame. None starts after the
//! listener is cleared, or runs after `AImageReader_delete` returns.
//!
//! Formats: `PRIVATE` (no planes, `RGBA_8888` underneath), `RGBA_8888` and `RGBX_8888`. The
//! others (YUV, JPEG, raw) are `AMEDIA_ERROR_UNSUPPORTED`, as is protected content.
//!
//! ponytail: one CPU copy per frame and, for a GPU consumer, its upload; a decoder's dmabufs
//! could back the buffers instead.
//!
//! Spec reference: NDK `media/NdkImageReader.h`, `media/NdkImage.h`; platform
//! `frameworks/av/media/ndk/NdkImageReader.cpp`, `NdkImage.cpp` (return codes) @
//! android-15.0.0_r36.

use std::{
    collections::VecDeque,
    ffi::{c_int, c_void},
    os::fd::{FromRawFd, IntoRawFd, OwnedFd},
    ptr,
    sync::{
        Arc, Condvar, Mutex, MutexGuard, PoisonError,
        atomic::{AtomicI64, Ordering},
    },
    thread::{self, JoinHandle},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{GlobalRef, JClass, JObject, JValue},
    sys::jlong,
};

use super::{
    super::{
        android::{VM, clear},
        hardware_buffer::{BufferRef, RGBA_8888, RGBX_8888, wait_fence},
        platform, window,
    },
    ERROR_INVALID_OBJECT, ERROR_INVALID_PARAMETER, ERROR_UNKNOWN, ERROR_UNSUPPORTED, OK, Status,
};
use crate::display::Subsurface;

const NO_BUFFER_AVAILABLE: Status = -30001;
const MAX_IMAGES_ACQUIRED: Status = -30002;
const CANNOT_LOCK_IMAGE: Status = -30003;

/// `AIMAGE_FORMAT_PRIVATE`.
const PRIVATE: i32 = 0x22;
/// `AIMAGE_FORMAT_*` a reader may have on Android and not here: `RGB_888`, `RGB_565`,
/// `RGBA_FP16`, `RAW16`, `YUV_420_888`, `RAW_PRIVATE`, `RAW10`, `RAW12`, `P010`, `JPEG`,
/// `DEPTH_POINT_CLOUD`, `RAW_DEPTH`, `RAW_DEPTH10`, `DEPTH16`, `Y8`, `DEPTH_JPEG`, `HEIC`.
const KNOWN_FORMATS: [i32; 17] = [
    3,
    4,
    0x16,
    0x20,
    0x23,
    0x24,
    0x25,
    0x26,
    0x36,
    0x100,
    0x101,
    0x1002,
    0x1003,
    0x4436_3159,
    0x2020_3859,
    0x6963_6d64,
    0x4849_4346,
];
/// `BufferQueueDefs::NUM_BUFFER_SLOTS`.
const MAX_MAX_IMAGES: i32 = 64;
/// `AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN`.
const USAGE_CPU_READ_OFTEN: u64 = 3;

const SURFACE: &str = "android/view/Surface";

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AImageReader_new" => create as *const () as usize,
        b"AImageReader_newWithUsage" => create_with_usage as *const () as usize,
        b"AImageReader_newWithDataSpace" => create_with_data_space as *const () as usize,
        b"AImageReader_delete" => delete as *const () as usize,
        b"AImageReader_getWindow" => get_window as *const () as usize,
        b"AImageReader_getWidth" => reader_width as *const () as usize,
        b"AImageReader_getHeight" => reader_height as *const () as usize,
        b"AImageReader_getFormat" => reader_format as *const () as usize,
        b"AImageReader_getMaxImages" => reader_max_images as *const () as usize,
        b"AImageReader_setImageListener" => set_image_listener as *const () as usize,
        b"AImageReader_setBufferRemovedListener" => set_removed_listener as *const () as usize,
        b"AImageReader_acquireNextImage" => acquire_next as *const () as usize,
        b"AImageReader_acquireLatestImage" => acquire_latest as *const () as usize,
        b"AImageReader_acquireNextImageAsync" => acquire_next_async as *const () as usize,
        b"AImageReader_acquireLatestImageAsync" => acquire_latest_async as *const () as usize,
        b"AImage_delete" => image_delete as *const () as usize,
        b"AImage_deleteAsync" => image_delete_async as *const () as usize,
        b"AImage_getWidth" => image_width as *const () as usize,
        b"AImage_getHeight" => image_height as *const () as usize,
        b"AImage_getFormat" => image_format as *const () as usize,
        b"AImage_getDataSpace" => image_data_space as *const () as usize,
        b"AImage_getTimestamp" => image_timestamp as *const () as usize,
        b"AImage_getCropRect" => image_crop as *const () as usize,
        b"AImage_getNumberOfPlanes" => image_planes as *const () as usize,
        b"AImage_getPlanePixelStride" => plane_pixel_stride as *const () as usize,
        b"AImage_getPlaneRowStride" => plane_row_stride as *const () as usize,
        b"AImage_getPlaneData" => plane_data as *const () as usize,
        b"AImage_getHardwareBuffer" => image_hardware_buffer as *const () as usize,
        _ => return None,
    })
}

/// `AImageReader_ImageListener`.
#[repr(C)]
#[derive(Clone, Copy)]
struct ImageListener {
    context: *mut c_void,
    on_image: Option<unsafe extern "C" fn(*mut c_void, *mut c_void)>,
}

/// `AImageReader_BufferRemovedListener`.
#[repr(C)]
#[derive(Clone, Copy)]
struct RemovedListener {
    context: *mut c_void,
    on_removed: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, *mut c_void)>,
}

/// An `AImageReader*` (an `Arc` pointer).
struct Reader {
    /// Names the reader to Java, which may report a frame while it is being deleted.
    id: i64,
    width: i32,
    height: i32,
    format: i32,
    usage: u64,
    max_images: i32,
    /// The surface producers draw to, and the Java SurfaceTexture owning it (none in unit
    /// tests).
    sub: Arc<Subsurface>,
    texture: Option<GlobalRef>,
    state: Mutex<State>,
    /// Wakes the callback thread.
    wake: Condvar,
}

struct State {
    /// Until `AImageReader_delete`.
    open: bool,
    /// The reader's `ANativeWindow*` (one reference), made on first use; 0 before.
    window: usize,
    /// Frames to acquire, oldest first.
    queued: VecDeque<Frame>,
    /// Buffers to write next, with the fence their last user signals.
    free: VecDeque<(BufferRef, Option<OwnedFd>)>,
    acquired: i32,
    image_listener: Option<ImageListener>,
    removed_listener: Option<RemovedListener>,
    /// What the callback thread has yet to report.
    events: VecDeque<Event>,
    /// The callback thread, from the first listener on.
    thread: Option<JoinHandle<()>>,
}

// SAFETY: the raw pointers are the app's listener contexts, which it gives to be passed back
// on the callback thread.
unsafe impl Send for State {}

struct Frame {
    buffer: BufferRef,
    timestamp: i64,
}

enum Event {
    Image,
    /// The reader let go of this buffer, kept until the listener has heard of it.
    Removed(BufferRef),
}

/// An `AImage*`: an acquired frame.
struct Image {
    reader: Arc<Reader>,
    frame: Frame,
}

/// The readers not deleted yet, for [`on_frame`].
static READERS: Mutex<Vec<Arc<Reader>>> = Mutex::new(Vec::new());

fn readers() -> MutexGuard<'static, Vec<Arc<Reader>>> {
    READERS.lock().unwrap_or_else(PoisonError::into_inner)
}

impl Reader {
    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The format of the buffers: `PRIVATE` images are RGBA underneath.
    fn buffer_format(&self) -> u32 {
        if self.format == RGBX_8888 as i32 {
            RGBX_8888
        } else {
            RGBA_8888
        }
    }

    /// Queues the surface's latest frame, produced at `timestamp`. On the producing thread.
    fn frame_arrived(&self, timestamp: i64) {
        let opaque = self.buffer_format() == RGBX_8888;
        let copied = self.sub.read_frame(|bgra, (w, h), _| {
            let (buffer, fence) = self.take_buffer((w as u32, h as u32))?;
            if let Some(fence) = fence {
                wait_fence(fence.into_raw_fd());
            }
            buffer.write(|rgba| copy_as_rgba(bgra, rgba, opaque));
            Some(buffer)
        });
        if let Some(Some(buffer)) = copied {
            self.queue(Frame { buffer, timestamp });
        }
    }

    /// A buffer of `size` to write the next frame into, once its fence signals: a free one,
    /// else a new one; `None` once the reader is deleted, or without memory. Free buffers that
    /// don't fit, or that the app may still be using, leave the reader.
    fn take_buffer(&self, size: (u32, u32)) -> Option<(BufferRef, Option<OwnedFd>)> {
        let mut s = self.state();
        if !s.open {
            return None;
        }
        while let Some((buffer, fence)) = s.free.pop_front() {
            if buffer.size() == size && (s.removed_listener.is_some() || !buffer.is_shared()) {
                return Some((buffer, fence));
            }
            if s.removed_listener.is_some() {
                s.events.push_back(Event::Removed(buffer));
                self.wake.notify_one();
            }
        }
        drop(s);
        let buffer = BufferRef::allocate(size, self.buffer_format(), self.usage)?;
        Some((buffer, None))
    }

    fn queue(&self, frame: Frame) {
        let mut s = self.state();
        if !s.open {
            return;
        }
        let room = (self.max_images - s.acquired).max(1) as usize;
        while s.queued.len() >= room
            && let Some(old) = s.queued.pop_front()
        {
            s.free.push_back((old.buffer, None));
        }
        s.queued.push_back(frame);
        if s.image_listener.is_some() {
            s.events.push_back(Event::Image);
            self.wake.notify_one();
        }
    }

    /// The oldest queued frame, or with `latest` the newest the image limit lets it reach
    /// (as Android, which acquires the next one before it lets go of the last).
    fn acquire(self: &Arc<Self>, latest: bool) -> Result<Image, Status> {
        let mut s = self.state();
        if s.acquired >= self.max_images {
            return Err(MAX_IMAGES_ACQUIRED);
        }
        let mut frame = s.queued.pop_front().ok_or(NO_BUFFER_AVAILABLE)?;
        s.acquired += 1;
        if latest
            && s.acquired < self.max_images
            && let Some(newest) = s.queued.pop_back()
        {
            let skipped = std::mem::replace(&mut frame, newest);
            s.free.push_back((skipped.buffer, None));
            while let Some(f) = s.queued.pop_front() {
                s.free.push_back((f.buffer, None));
            }
        }
        Ok(Image {
            reader: self.clone(),
            frame,
        })
    }

    /// Takes back an acquired image's buffer, in use until `fence` signals.
    fn release(&self, buffer: BufferRef, fence: Option<OwnedFd>) {
        let mut s = self.state();
        s.acquired -= 1;
        if s.open {
            s.free.push_back((buffer, fence));
        }
    }

    /// Changes the listeners, and starts the callback thread for the first one.
    fn set_listeners(self: &Arc<Self>, set: impl FnOnce(&mut State)) -> Status {
        let mut s = self.state();
        set(&mut s);
        if s.thread.is_some() || (s.image_listener.is_none() && s.removed_listener.is_none()) {
            return OK;
        }
        let reader = self.clone();
        let spawned = thread::Builder::new()
            .name("AImageReader".into())
            .spawn(move || {
                // Attached, as Android's callback thread is.
                if let Some(vm) = VM.get() {
                    let _ = vm.attach_current_thread_as_daemon();
                }
                reader.report();
            });
        match spawned {
            Ok(t) => {
                s.thread = Some(t);
                OK
            }
            Err(e) => {
                eprintln!("E/droiduin: AImageReader: no callback thread: {e}");
                ERROR_UNKNOWN
            }
        }
    }

    /// The callback thread: calls the listeners until the reader is deleted.
    fn report(&self) {
        let this = ptr::from_ref(self).cast_mut().cast::<c_void>();
        let mut s = self.state();
        while s.open {
            let Some(event) = s.events.pop_front() else {
                s = self.wake.wait(s).unwrap_or_else(PoisonError::into_inner);
                continue;
            };
            let (image, removed) = (s.image_listener, s.removed_listener);
            drop(s);
            match event {
                Event::Image => {
                    if let Some(ImageListener {
                        context,
                        on_image: Some(f),
                    }) = image
                    {
                        // SAFETY: the app's callback, with its context and live reader.
                        unsafe { f(context, this) };
                    }
                }
                Event::Removed(buffer) => {
                    if let Some(RemovedListener {
                        context,
                        on_removed: Some(f),
                    }) = removed
                    {
                        // SAFETY: as above; the buffer lives until the callback returns.
                        unsafe { f(context, this, buffer.as_ptr()) };
                    }
                }
            }
            s = self.state();
        }
    }

    /// `AImageReader_delete`: frames, buffers and callbacks end here; the surface is
    /// abandoned.
    fn close(&self) {
        readers().retain(|r| r.id != self.id);
        let mut s = self.state();
        s.open = false;
        s.image_listener = None;
        s.removed_listener = None;
        let thread = s.thread.take();
        let window = std::mem::take(&mut s.window);
        let buffers = (
            std::mem::take(&mut s.queued),
            std::mem::take(&mut s.free),
            std::mem::take(&mut s.events),
        );
        drop(s);
        // Freeing one may delete its texture: not under the lock.
        drop(buffers);
        self.wake.notify_all();
        if let Some(t) = thread
            && t.thread().id() != thread::current().id()
        {
            let _ = t.join();
        }
        self.sub.unmap_headless();
        if let (Some(texture), Some(vm)) = (&self.texture, VM.get())
            && let Ok(mut env) = vm.attach_current_thread_permanently()
        {
            let sink = "(Ljava/util/function/LongConsumer;)V";
            let none = JObject::null();
            let released = env
                .call_method(texture, "setFrameSink", sink, &[JValue::Object(&none)])
                .and_then(|_| env.call_method(texture, "release", "()V", &[]));
            if released.is_err() {
                clear(&mut env);
            }
        }
        if window != 0 {
            // SAFETY: the reader's own reference, given up once.
            unsafe { window::release(window as *mut c_void) };
        }
    }
}

/// BGRA rows as RGBA ones, `opaque` with an alpha of 255.
fn copy_as_rgba(bgra: &[u8], rgba: &mut [u8], opaque: bool) {
    let or = if opaque { 0xff } else { 0 };
    let (src, dst) = (bgra.as_chunks::<4>().0, rgba.as_chunks_mut::<4>().0);
    for (d, s) in dst.iter_mut().zip(src) {
        *d = [s[2], s[1], s[0], s[3] | or];
    }
}

// ---- readers ----

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn create(
    width: i32,
    height: i32,
    format: i32,
    max_images: i32,
    out: *mut *mut c_void,
) -> Status {
    // SAFETY: per the contract.
    unsafe { create_with_usage(width, height, format, USAGE_CPU_READ_OFTEN, max_images, out) }
}

/// The formats supported here have the same number as a buffer format and as an image format.
///
/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn create_with_data_space(
    width: i32,
    height: i32,
    usage: u64,
    max_images: i32,
    buffer_format: u32,
    _data_space: i32,
    out: *mut *mut c_void,
) -> Status {
    let format = buffer_format as i32;
    // SAFETY: per the contract.
    unsafe { create_with_usage(width, height, format, usage, max_images, out) }
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn create_with_usage(
    width: i32,
    height: i32,
    format: i32,
    usage: u64,
    max_images: i32,
    out: *mut *mut c_void,
) -> Status {
    if out.is_null() {
        return ERROR_INVALID_PARAMETER;
    }
    // SAFETY: per the contract.
    unsafe { *out = ptr::null_mut() };
    if let Err(status) = check(width, height, format, usage, max_images) {
        return status;
    }
    static NEXT_ID: AtomicI64 = AtomicI64::new(1);
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    let Some((texture, sub)) = make_texture(id, width, height) else {
        eprintln!("E/droiduin: AImageReader: no surface");
        return ERROR_UNKNOWN;
    };
    let reader = new_reader(
        id,
        (width, height),
        format,
        usage,
        max_images,
        sub,
        Some(texture),
    );
    // SAFETY: per the contract.
    unsafe { *out = Arc::into_raw(reader).cast_mut().cast() };
    OK
}

/// Whether a reader can be made with these arguments, else why not.
fn check(width: i32, height: i32, format: i32, usage: u64, max_images: i32) -> Result<(), Status> {
    if width <= 0 || height <= 0 || !(1..=MAX_MAX_IMAGES).contains(&max_images) {
        return Err(ERROR_INVALID_PARAMETER);
    }
    let ours = [RGBA_8888 as i32, RGBX_8888 as i32, PRIVATE].contains(&format);
    if !ours && !KNOWN_FORMATS.contains(&format) {
        return Err(ERROR_INVALID_PARAMETER);
    }
    // Formats that can't be made here, and usages (protected content).
    if !ours || !BufferRef::supported(RGBA_8888, usage) {
        eprintln!("W/droiduin: AImageReader: format {format:#x}, usage {usage:#x} unsupported");
        return Err(ERROR_UNSUPPORTED);
    }
    Ok(())
}

/// A reader on `sub`, listed for [`on_frame`].
fn new_reader(
    id: i64,
    (width, height): (i32, i32),
    format: i32,
    usage: u64,
    max_images: i32,
    sub: Arc<Subsurface>,
    texture: Option<GlobalRef>,
) -> Arc<Reader> {
    let reader = Arc::new(Reader {
        id,
        width,
        height,
        format,
        usage,
        max_images,
        sub,
        texture,
        state: Mutex::new(State {
            open: true,
            window: 0,
            queued: VecDeque::new(),
            free: VecDeque::new(),
            acquired: 0,
            image_listener: None,
            removed_listener: None,
            events: VecDeque::new(),
            thread: None,
        }),
        wake: Condvar::new(),
    });
    readers().push(reader.clone());
    reader
}

/// The SurfaceTexture of reader `id` (`Surface.readerTexture`) and its native surface.
fn make_texture(id: i64, width: i32, height: i32) -> Option<(GlobalRef, Arc<Subsurface>)> {
    let mut env = VM.get()?.attach_current_thread_permanently().ok()?;
    let made = env.with_local_frame(8, |env| -> jni::errors::Result<_> {
        // Again for each reader: binding the same function twice changes nothing.
        env.register_native_methods(
            SURFACE,
            &[NativeMethod {
                name: "nReaderFrame".into(),
                sig: "(JJ)V".into(),
                fn_ptr: on_frame as *mut c_void,
            }],
        )?;
        let texture = env
            .call_static_method(
                SURFACE,
                "readerTexture",
                "(JII)Landroid/graphics/SurfaceTexture;",
                &[id.into(), width.into(), height.into()],
            )?
            .l()?;
        let handle = env.call_method(&texture, "nativeHandle", "()J", &[])?.j()?;
        Ok((env.new_global_ref(&texture)?, handle))
    });
    match made {
        Ok((texture, handle)) => Some((texture, (platform()?.subsurface)(handle)?)),
        Err(_) => {
            clear(&mut env);
            None
        }
    }
}

/// `Surface.nReaderFrame`: the surface of reader `id` has a new frame.
extern "system" fn on_frame(_: JNIEnv, _: JClass, id: jlong, timestamp: jlong) {
    let reader = readers().iter().find(|r| r.id == id).cloned();
    if let Some(reader) = reader {
        reader.frame_arrived(timestamp);
    }
}

/// # Safety
/// `r` is null or a live `AImageReader*`, given up here.
unsafe extern "C" fn delete(r: *mut c_void) {
    if !r.is_null() {
        // SAFETY: per the contract; it came from Arc::into_raw.
        unsafe { Arc::from_raw(r as *const Reader) }.close();
    }
}

/// Another reference to a reader, `None` for null.
///
/// # Safety
/// `r` is null or a live `AImageReader*`.
unsafe fn reader(r: *const c_void) -> Option<Arc<Reader>> {
    let r = r.cast::<Reader>();
    if r.is_null() {
        return None;
    }
    // SAFETY: per the contract; it came from Arc::into_raw.
    unsafe {
        Arc::increment_strong_count(r);
        Some(Arc::from_raw(r))
    }
}

/// Writes `get` of reader `r` to `out`.
///
/// # Safety
/// `r` is null or a live `AImageReader*`; `out` null or writable.
unsafe fn reader_get<T>(
    r: *const c_void,
    out: *mut T,
    get: impl FnOnce(&Arc<Reader>) -> T,
) -> Status {
    // SAFETY: per the contract.
    match unsafe { (reader(r), out.as_mut()) } {
        (Some(r), Some(out)) => {
            *out = get(&r);
            OK
        }
        _ => ERROR_INVALID_PARAMETER,
    }
}

/// The reader's window, which stays the reader's: the app takes its own reference to keep it.
///
/// # Safety
/// As [`reader_get`].
unsafe extern "C" fn get_window(r: *mut c_void, out: *mut *mut c_void) -> Status {
    let get = |r: &Arc<Reader>| {
        let mut s = r.state();
        if s.window == 0 {
            s.window = window::for_reader(r.sub.clone(), r.texture.clone()) as usize;
        }
        s.window as *mut c_void
    };
    // SAFETY: per the contract.
    unsafe { reader_get(r, out, get) }
}

/// # Safety
/// As [`reader_get`].
unsafe extern "C" fn reader_width(r: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { reader_get(r, out, |r| r.width) }
}

/// # Safety
/// As [`reader_get`].
unsafe extern "C" fn reader_height(r: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { reader_get(r, out, |r| r.height) }
}

/// # Safety
/// As [`reader_get`].
unsafe extern "C" fn reader_format(r: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { reader_get(r, out, |r| r.format) }
}

/// # Safety
/// As [`reader_get`].
unsafe extern "C" fn reader_max_images(r: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { reader_get(r, out, |r| r.max_images) }
}

/// # Safety
/// `r` is null or a live `AImageReader*`; `listener` null (none) or readable, its callback
/// callable with its context until replaced.
unsafe extern "C" fn set_image_listener(r: *mut c_void, listener: *const ImageListener) -> Status {
    // SAFETY: per the contract.
    let (Some(r), listener) = (unsafe { (reader(r), listener.as_ref()) }) else {
        return ERROR_INVALID_PARAMETER;
    };
    let listener = listener.copied().filter(|l| l.on_image.is_some());
    r.set_listeners(|s| s.image_listener = listener)
}

/// # Safety
/// As [`set_image_listener`].
unsafe extern "C" fn set_removed_listener(
    r: *mut c_void,
    listener: *const RemovedListener,
) -> Status {
    // SAFETY: per the contract.
    let (Some(r), listener) = (unsafe { (reader(r), listener.as_ref()) }) else {
        return ERROR_INVALID_PARAMETER;
    };
    let listener = listener.copied().filter(|l| l.on_removed.is_some());
    r.set_listeners(|s| s.removed_listener = listener)
}

/// # Safety
/// `r` is null or a live `AImageReader*`; `out` and `fence` are null or writable.
unsafe fn acquire(
    r: *mut c_void,
    out: *mut *mut c_void,
    fence: *mut c_int,
    latest: bool,
) -> Status {
    // SAFETY: per the contract.
    let (Some(r), Some(out)) = (unsafe { (reader(r), out.as_mut()) }) else {
        return ERROR_INVALID_PARAMETER;
    };
    *out = ptr::null_mut();
    // SAFETY: per the contract.
    if let Some(fence) = unsafe { fence.as_mut() } {
        *fence = -1;
    }
    match r.acquire(latest) {
        Ok(image) => {
            *out = Box::into_raw(Box::new(image)).cast();
            OK
        }
        Err(status) => status,
    }
}

/// # Safety
/// As [`acquire`].
unsafe extern "C" fn acquire_next(r: *mut c_void, out: *mut *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { acquire(r, out, ptr::null_mut(), false) }
}

/// # Safety
/// As [`acquire`].
unsafe extern "C" fn acquire_latest(r: *mut c_void, out: *mut *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { acquire(r, out, ptr::null_mut(), true) }
}

/// # Safety
/// As [`acquire`].
unsafe extern "C" fn acquire_next_async(
    r: *mut c_void,
    out: *mut *mut c_void,
    fence: *mut c_int,
) -> Status {
    // SAFETY: per the contract.
    unsafe { acquire(r, out, fence, false) }
}

/// # Safety
/// As [`acquire`].
unsafe extern "C" fn acquire_latest_async(
    r: *mut c_void,
    out: *mut *mut c_void,
    fence: *mut c_int,
) -> Status {
    // SAFETY: per the contract.
    unsafe { acquire(r, out, fence, true) }
}

// ---- images ----

/// # Safety
/// `image` is null or a live `AImage*`, given up here.
unsafe extern "C" fn image_delete(image: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { image_delete_async(image, -1) }
}

/// # Safety
/// As [`image_delete`]; `fence` is negative or a descriptor given up here.
unsafe extern "C" fn image_delete_async(image: *mut c_void, fence: c_int) {
    // SAFETY: per the contract.
    let fence = (fence >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fence) });
    if !image.is_null() {
        // SAFETY: per the contract; it came from Box::into_raw.
        let image = *unsafe { Box::from_raw(image.cast::<Image>()) };
        image.reader.release(image.frame.buffer, fence);
    }
}

/// Writes `get` of `image` to `out`; `AMEDIA_ERROR_INVALID_OBJECT` once its reader is deleted,
/// which closes its images.
///
/// # Safety
/// `image` is null or a live `AImage*`; `out` null or writable.
unsafe fn image_get<T>(
    image: *const c_void,
    out: *mut T,
    get: impl FnOnce(&Image) -> Result<T, Status>,
) -> Status {
    // SAFETY: per the contract.
    let (Some(image), Some(out)) = (unsafe { (image.cast::<Image>().as_ref(), out.as_mut()) })
    else {
        return ERROR_INVALID_PARAMETER;
    };
    if !image.reader.state().open {
        return ERROR_INVALID_OBJECT;
    }
    match get(image) {
        Ok(v) => {
            *out = v;
            OK
        }
        Err(status) => status,
    }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_width(image: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.frame.buffer.size().0 as i32)) }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_height(image: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.frame.buffer.size().1 as i32)) }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_format(image: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.reader.format)) }
}

/// `ADATASPACE_UNKNOWN`, as Android answers for these formats.
///
/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_data_space(image: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |_| Ok(0)) }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_timestamp(image: *const c_void, out: *mut i64) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.frame.timestamp)) }
}

/// The whole image, as an `AImageCropRect` (left, top, right, bottom).
///
/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_crop(image: *const c_void, out: *mut [i32; 4]) -> Status {
    let get = |i: &Image| {
        let (w, h) = i.frame.buffer.size();
        Ok([0, 0, w as i32, h as i32])
    };
    // SAFETY: per the contract.
    unsafe { image_get(image, out, get) }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_planes(image: *const c_void, out: *mut i32) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.planes())) }
}

/// The image's buffer, not acquired: it lives as long as the image.
///
/// # Safety
/// As [`image_get`].
unsafe extern "C" fn image_hardware_buffer(image: *const c_void, out: *mut *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| Ok(i.frame.buffer.as_ptr())) }
}

impl Image {
    fn planes(&self) -> i32 {
        i32::from(self.reader.format != PRIVATE)
    }

    /// Whether the CPU may read plane `index`, else why not.
    fn check_plane(&self, index: c_int) -> Result<(), Status> {
        if self.reader.usage & USAGE_CPU_READ_OFTEN == 0 {
            Err(CANNOT_LOCK_IMAGE)
        } else if !(0..self.planes()).contains(&index) {
            Err(ERROR_INVALID_PARAMETER)
        } else {
            Ok(())
        }
    }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn plane_pixel_stride(
    image: *const c_void,
    index: c_int,
    out: *mut i32,
) -> Status {
    // SAFETY: per the contract.
    unsafe { image_get(image, out, |i| i.check_plane(index).map(|()| 4)) }
}

/// # Safety
/// As [`image_get`].
unsafe extern "C" fn plane_row_stride(image: *const c_void, index: c_int, out: *mut i32) -> Status {
    let get = |i: &Image| {
        i.check_plane(index)
            .map(|()| i.frame.buffer.size().0 as i32 * 4)
    };
    // SAFETY: per the contract.
    unsafe { image_get(image, out, get) }
}

/// # Safety
/// As [`image_get`]; `len` is null or writable.
unsafe extern "C" fn plane_data(
    image: *const c_void,
    index: c_int,
    out: *mut *mut u8,
    len: *mut c_int,
) -> Status {
    // SAFETY: per the contract.
    let Some(len) = (unsafe { len.as_mut() }) else {
        return ERROR_INVALID_PARAMETER;
    };
    let get = |i: &Image| {
        i.check_plane(index)?;
        let (w, h) = i.frame.buffer.size();
        *len = (w * h * 4) as c_int;
        Ok(i.frame.buffer.lock_read())
    };
    // SAFETY: per the contract.
    unsafe { image_get(image, out, get) }
}

#[cfg(test)]
mod tests {
    use std::{
        sync::mpsc::{Receiver, Sender, channel},
        time::Duration,
    };

    use super::{super::super::hardware_buffer, *};

    const GPU_SAMPLED: u64 = 1 << 8;

    /// A `PRIVATE` 1 x 1 reader, as Chromium makes them, without the Java side.
    fn test_reader(max_images: i32) -> (*mut c_void, Arc<Reader>) {
        static ID: AtomicI64 = AtomicI64::new(-1);
        let id = ID.fetch_sub(1, Ordering::Relaxed);
        let sub = Subsurface::texture(1, 1);
        let r = new_reader(id, (1, 1), PRIVATE, GPU_SAMPLED, max_images, sub, None);
        (Arc::into_raw(r.clone()).cast_mut().cast(), r)
    }

    /// A producer's `w` x 2 frame of BGRA pixels `[b, 2, 3, 0xff]`.
    fn produce(r: &Reader, w: i32, b: u8, timestamp: i64) {
        r.sub.store_frame(w, 2, |rows| {
            rows.as_chunks_mut::<4>().0.fill([b, 2, 3, 0xff]);
            true
        });
        r.frame_arrived(timestamp);
    }

    /// Acquires through the NDK function; the image and its timestamp.
    fn take(r: *mut c_void, latest: bool) -> Result<(*mut c_void, i64), Status> {
        let (mut image, mut fence, mut time) = (ptr::null_mut(), 7, 0);
        let acquire = if latest {
            acquire_latest_async
        } else {
            acquire_next_async
        };
        // SAFETY: the test's reader and writable outs.
        unsafe {
            match acquire(r, &mut image, &mut fence) {
                OK => {
                    assert_eq!(fence, -1);
                    assert_eq!(image_timestamp(image, &mut time), OK);
                    Ok((image, time))
                }
                status => {
                    assert!(image.is_null());
                    Err(status)
                }
            }
        }
    }

    fn buffer_of(image: *mut c_void) -> *mut c_void {
        let mut buffer = ptr::null_mut();
        // SAFETY: the test's image.
        assert_eq!(unsafe { image_hardware_buffer(image, &mut buffer) }, OK);
        buffer
    }

    #[test]
    fn a_frame_is_an_rgba_buffer_of_its_own_size() {
        let (r, reader) = test_reader(2);
        assert_eq!(take(r, true), Err(NO_BUFFER_AVAILABLE));
        produce(&reader, 6, 1, 42);
        let (image, time) = take(r, true).unwrap();
        assert_eq!(time, 42);
        let (mut w, mut h, mut format, mut planes) = (0, 0, 0, -1);
        let mut crop = [-1; 4];
        let (mut data, mut len) = (ptr::null_mut(), 0);
        // SAFETY: the test's image and writable outs.
        unsafe {
            assert_eq!(image_width(image, &mut w), OK);
            assert_eq!(image_height(image, &mut h), OK);
            assert_eq!(image_format(image, &mut format), OK);
            assert_eq!(image_planes(image, &mut planes), OK);
            assert_eq!(image_crop(image, &mut crop), OK);
            assert_eq!((w, h, format, planes), (6, 2, PRIVATE, 0));
            assert_eq!(crop, [0, 0, 6, 2]);
            // No CPU usage asked for: no plane access.
            let plane = plane_data(image, 0, &mut data, &mut len);
            assert_eq!(plane, CANNOT_LOCK_IMAGE);
        }
        assert!(!buffer_of(image).is_null());
        // SAFETY: the image from `Box::into_raw`, and its buffer's 12 pixels.
        unsafe {
            let px = (*image.cast::<Image>()).frame.buffer.lock_read();
            assert_eq!(std::slice::from_raw_parts(px, 4), [3, 2, 1, 0xff]);
            assert_eq!(std::slice::from_raw_parts(px.add(44), 4), [3, 2, 1, 0xff]);
            image_delete(image);
            delete(r);
        }
    }

    #[test]
    fn images_count_against_the_limit_until_deleted() {
        let (r, reader) = test_reader(2);
        for t in 1..=3 {
            produce(&reader, 4, 0, t);
        }
        // Two wait at most: the first was replaced. The oldest comes first.
        let (a, time) = take(r, false).unwrap();
        assert_eq!(time, 2);
        produce(&reader, 4, 0, 4);
        // One image left to acquire: nothing is skipped, as on Android.
        let (b, time) = take(r, true).unwrap();
        assert_eq!(time, 4);
        produce(&reader, 4, 0, 5);
        assert_eq!(take(r, false), Err(MAX_IMAGES_ACQUIRED));
        // SAFETY: the test's images, deleted once.
        unsafe {
            image_delete(a);
            image_delete(b);
        }
        produce(&reader, 4, 0, 6);
        let (c, time) = take(r, true).unwrap();
        assert_eq!(time, 6);
        assert_eq!(take(r, true), Err(NO_BUFFER_AVAILABLE));
        // SAFETY: as above; the image outlives its reader, which closed it.
        unsafe {
            delete(r);
            let mut w = 0;
            assert_eq!(image_width(c, &mut w), ERROR_INVALID_OBJECT);
            image_delete(c);
        }
    }

    #[test]
    fn a_buffer_is_written_again_after_its_fence_unless_the_app_keeps_it() {
        let (r, reader) = test_reader(2);
        produce(&reader, 4, 0, 1);
        let (image, _) = take(r, true).unwrap();
        let first = buffer_of(image);
        // A pipe stands in for a sync file: readable once signaled.
        let (rx, tx) = std::io::pipe().unwrap();
        // SAFETY: the test's image and descriptor, given up.
        unsafe { image_delete_async(image, OwnedFd::from(rx).into_raw_fd()) };
        let producer = {
            let reader = reader.clone();
            thread::spawn(move || produce(&reader, 4, 9, 2))
        };
        thread::sleep(Duration::from_millis(30));
        assert_eq!(take(r, true), Err(NO_BUFFER_AVAILABLE));
        drop(tx); // hang-up ends the poll too
        producer.join().unwrap();
        let (image, _) = take(r, true).unwrap();
        assert_eq!(buffer_of(image), first);
        // The app keeps the buffer past its image: the next frame goes elsewhere.
        let ndk = |name: &[u8]| {
            let f = hardware_buffer::lookup(name).unwrap();
            // SAFETY: both functions take one buffer and return nothing.
            unsafe { std::mem::transmute::<usize, unsafe extern "C" fn(*mut c_void)>(f) }
        };
        // SAFETY: the test's image and buffer, with the reference taken here.
        unsafe {
            ndk(b"AHardwareBuffer_acquire")(first);
            image_delete(image);
            produce(&reader, 4, 5, 3);
            let (image, _) = take(r, true).unwrap();
            assert_ne!(buffer_of(image), first);
            image_delete(image);
            delete(r);
            ndk(b"AHardwareBuffer_release")(first);
        }
    }

    unsafe extern "C" fn count_image(context: *mut c_void, reader: *mut c_void) {
        // SAFETY: the test's sender, alive until the reader is deleted.
        let tx = unsafe { &*context.cast::<Sender<usize>>() };
        tx.send(reader as usize).unwrap();
    }

    #[test]
    fn the_listener_hears_of_each_frame_until_cleared() {
        let (tx, rx): (Sender<usize>, Receiver<usize>) = channel();
        let (r, reader) = test_reader(1);
        let listener = ImageListener {
            context: ptr::from_ref(&tx).cast_mut().cast(),
            on_image: Some(count_image),
        };
        // SAFETY: the test's reader; the listener's context outlives it.
        unsafe {
            assert_eq!(set_image_listener(r, &listener), OK);
            produce(&reader, 4, 0, 1);
            produce(&reader, 4, 0, 2);
            for _ in 0..2 {
                let heard = rx.recv_timeout(Duration::from_secs(10)).unwrap();
                assert_eq!(heard, r as usize);
            }
            assert_eq!(set_image_listener(r, ptr::null()), OK);
            produce(&reader, 4, 0, 3);
            delete(r);
        }
        assert!(rx.try_recv().is_err());
    }

    #[test]
    fn unsupported_and_invalid_readers_are_told_apart() {
        assert_eq!(check(1, 1, PRIVATE, GPU_SAMPLED, 2), Ok(()));
        assert_eq!(check(0, 1, PRIVATE, 0, 2), Err(ERROR_INVALID_PARAMETER));
        assert_eq!(check(1, 1, 1, 0, 0), Err(ERROR_INVALID_PARAMETER));
        assert_eq!(check(1, 1, 1, 0, 65), Err(ERROR_INVALID_PARAMETER));
        assert_eq!(check(1, 1, 0x7777, 0, 2), Err(ERROR_INVALID_PARAMETER));
        assert_eq!(check(1, 1, 0x23, 3, 2), Err(ERROR_UNSUPPORTED));
        // Protected content.
        assert_eq!(check(1, 1, PRIVATE, 1 << 14, 2), Err(ERROR_UNSUPPORTED));
    }
}
