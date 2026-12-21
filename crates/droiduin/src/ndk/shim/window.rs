//! `ANativeWindow` (libandroid / libnativewindow) over a SurfaceView's subsurface.
//!
//! An `ANativeWindow*` is a reference-counted [`NativeWindow`] holding the Surface's
//! [`Subsurface`]. Its software path is CPU-only: `ANativeWindow_lock` hands out a buffer
//! of the requested geometry (default: the surface's size, `RGBA_8888`; also `RGBX_8888`,
//! `RGB_565` and `YV12`, the planar YUV that software video players such as TikTok's fill,
//! laid out as gralloc lays it out) that persists between frames, and `unlockAndPost` wraps a
//! copy of it in a Skia image (YV12 converted to BGRA first), scaled to the surface as Android
//! scales buffers, and posts that as the surface's next frame (telling a SurfaceTexture
//! consuming the surface, as Java posts do). EGL window surfaces take the
//! subsurface from the window instead ([`super::egl`]).
//!
//! A Surface parceled from another process is a window like any other: its subsurface sends
//! each frame to the process that shows it (`display/remote.rs`: a posted frame is drawn
//! into memory both map), and has that process's size, asked again whenever the app asks for
//! the window's size ([`NativeWindow::current_size`]).
//!
//! Every window starts with AOSP's `struct ANativeWindow` ([`Header`]), because vendor
//! libraries and engines (Google Maps' `libgoogle3.so`, Unity, Unreal) call its function
//! slots directly instead of the NDK functions. `incRef`/`decRef` share the NDK's reference
//! count, `query` answers what the window knows, and `perform` maps the platform's
//! operations onto the NDK ones (`SET_BUFFERS_GEOMETRY`, `LOCK`, ...), accepts the hints we
//! have no use for, and answers the getters. The buffer-queue slots (`dequeueBuffer` and
//! friends) return `-ENOSYS`: there is no gralloc behind the window; producers use the
//! software lock, EGL or Vulkan.
//!
//! Spec reference: NDK `android/native_window.h`, `android/native_window_jni.h`; platform
//! `system/window.h`, `nativebase/nativebase.h`, `libs/gui/Surface.cpp` (return codes) @
//! android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    sync::{
        Arc, Mutex,
        atomic::{AtomicI32, AtomicU64, AtomicUsize, Ordering},
    },
};

use jni::{
    objects::{GlobalRef, JObject, JValue},
    sys,
};
use skia_safe::{
    AlphaType, ColorType, Data, Image, ImageInfo, Paint, PictureRecorder, Rect, images,
};

use super::{
    android::{VM, clear, env},
    choreographer::FRAME_NANOS,
    platform,
};
use crate::{display::Subsurface, ffmpeg::to_bgra};

const FORMAT_RGBA_8888: i32 = 1;
const FORMAT_RGBX_8888: i32 = 2;
const FORMAT_RGB_565: i32 = 4;
/// `HAL_PIXEL_FORMAT_YV12` (`system/graphics.h`): a Y plane, then V (Cr), then U (Cb).
const FORMAT_YV12: i32 = 0x3231_5659;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ANativeWindow_fromSurface" => from_surface as *const () as usize,
        b"ANativeWindow_toSurface" => to_surface as *const () as usize,
        b"ANativeWindow_acquire" => acquire as *const () as usize,
        b"ANativeWindow_release" => release as *const () as usize,
        b"ANativeWindow_getWidth" => width as *const () as usize,
        b"ANativeWindow_getHeight" => height as *const () as usize,
        b"ANativeWindow_getFormat" => format as *const () as usize,
        b"ANativeWindow_setBuffersGeometry" => set_geometry as *const () as usize,
        b"ANativeWindow_lock" => lock as *const () as usize,
        b"ANativeWindow_unlockAndPost" => unlock_and_post as *const () as usize,
        b"ANativeWindow_setBuffersTransform"
        | b"ANativeWindow_setBuffersDataSpace"
        | b"ANativeWindow_setFrameRate"
        | b"ANativeWindow_setFrameRateWithChangeStrategy" => accept as *const () as usize,
        b"ANativeWindow_getBuffersDataSpace" | b"ANativeWindow_tryAllocateBuffers" => {
            accept as *const () as usize
        }
        _ => return None,
    })
}

/// An `ANativeWindow*`: AOSP's struct first, so C code can use its fields and slots.
#[repr(C)]
pub(super) struct NativeWindow {
    header: Header,
    refs: AtomicUsize,
    /// `NATIVE_WINDOW_SET_BUFFERS_DATASPACE`'s value, for `NATIVE_WINDOW_DATASPACE`.
    dataspace: AtomicI32,
    /// `NATIVE_WINDOW_GET_NEXT_FRAME_ID`: 1, then one more per software frame posted.
    next_frame: AtomicU64,
    pub sub: Arc<Subsurface>,
    /// An `AImageReader`'s window: the Java SurfaceTexture owning `sub`.
    texture: Option<GlobalRef>,
    state: Mutex<State>,
}

/// Buffer geometry (0: the surface's) and the software buffer.
struct State {
    width: i32,
    height: i32,
    format: i32,
    buffer: Vec<u8>,
    /// A posted YV12 buffer as BGRA, reused between frames.
    converted: Vec<u8>,
    /// The locked buffer's geometry, while locked.
    locked: Option<(i32, i32, i32)>,
}

/// `ANativeWindow_Buffer`.
#[repr(C)]
struct Buffer {
    width: i32,
    height: i32,
    stride: i32,
    format: i32,
    bits: *mut c_void,
    reserved: [u32; 6],
}

/// # Safety
/// `w` is a live window from [`from_surface`].
pub(super) unsafe fn window<'a>(w: *const c_void) -> &'a NativeWindow {
    // SAFETY: per the contract.
    unsafe { &*(w as *const NativeWindow) }
}

/// # Safety
/// JNI calling convention.
pub(super) unsafe extern "C" fn from_surface(
    env: *mut sys::JNIEnv,
    surface: sys::jobject,
) -> *mut c_void {
    // SAFETY: per the contract.
    let (Some(mut env), false) = (unsafe { self::env(env) }, surface.is_null()) else {
        return std::ptr::null_mut();
    };
    // SAFETY: a live reference from the caller.
    let surface = unsafe { JObject::from_raw(surface) };
    let handle = match env
        .call_method(&surface, "nativeHandle", "()J", &[])
        .and_then(|v| v.j())
    {
        Ok(h) => h,
        Err(_) => {
            clear(&mut env);
            return std::ptr::null_mut();
        }
    };
    from_handle(handle)
}

/// `ANativeWindow_toSurface(env, window)`: a new Java `Surface` producing for the window's
/// surface, as a local reference; null for a null window.
///
/// # Safety
/// JNI calling convention; `w` is null or a live window.
unsafe extern "C" fn to_surface(env: *mut sys::JNIEnv, w: *mut c_void) -> sys::jobject {
    // SAFETY: per the contract.
    let (Some(mut env), false) = (unsafe { self::env(env) }, w.is_null()) else {
        return std::ptr::null_mut();
    };
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    let (width, height) = w.sub.size();
    let null = JObject::null();
    let made = env.call_static_method(
        "android/view/Surface",
        "forWindow",
        "(JLandroid/graphics/SurfaceTexture;II)Landroid/view/Surface;",
        &[
            // Borrowed: the Surface takes its own reference.
            JValue::Long(Arc::as_ptr(&w.sub) as i64),
            JValue::Object(w.texture.as_ref().map_or(&null, |t| t.as_obj())),
            JValue::Int(width as i32),
            JValue::Int(height as i32),
        ],
    );
    match made.and_then(|v| v.l()) {
        Ok(surface) => surface.into_raw(),
        Err(_) => {
            clear(&mut env);
            std::ptr::null_mut()
        }
    }
}

/// A new window (one reference) on the subsurface behind a Java `nativeHandle()` (a
/// Surface's or a SurfaceTexture's); null for 0 or without the platform.
pub(super) fn from_handle(handle: i64) -> *mut c_void {
    match platform().and_then(|p| (p.subsurface)(handle)) {
        Some(sub) => new(sub, None),
        None => std::ptr::null_mut(),
    }
}

/// A new window (one reference) on `sub`, the surface of an `AImageReader` whose Java
/// SurfaceTexture is `texture`. Software frames reach it at the size of their buffer.
pub(super) fn for_reader(sub: Arc<Subsurface>, texture: Option<GlobalRef>) -> *mut c_void {
    new(sub, texture)
}

/// A new window (one reference) on `sub`.
fn new(sub: Arc<Subsurface>, texture: Option<GlobalRef>) -> *mut c_void {
    Box::into_raw(Box::new(NativeWindow {
        header: Header::new(),
        refs: AtomicUsize::new(1),
        dataspace: AtomicI32::new(0),
        next_frame: AtomicU64::new(1),
        sub,
        texture,
        state: Mutex::new(State {
            width: 0,
            height: 0,
            format: FORMAT_RGBA_8888,
            buffer: Vec::new(),
            converted: Vec::new(),
            locked: None,
        }),
    }))
    .cast()
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn acquire(w: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { window(w) }.refs.fetch_add(1, Ordering::Relaxed);
}

/// # Safety
/// `w` is a live window; the caller gives up one reference.
pub(super) unsafe extern "C" fn release(w: *mut c_void) {
    // SAFETY: per the contract.
    if unsafe { window(w) }.refs.fetch_sub(1, Ordering::AcqRel) == 1 {
        // SAFETY: the last reference; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(w as *mut NativeWindow) });
    }
}

impl NativeWindow {
    fn state(&self) -> std::sync::MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// The buffer size: the set geometry, else the surface's.
    fn size(&self, s: &State) -> (i32, i32) {
        if s.width > 0 && s.height > 0 {
            (s.width, s.height)
        } else {
            let (w, h) = self.sub.size();
            (w as i32, h as i32)
        }
    }

    /// The buffer size as the app asks for it: [`NativeWindow::size`], with a Surface of
    /// another process brought up to date first (it may have been resized there).
    fn current_size(&self) -> (i32, i32) {
        self.sub.refresh();
        self.size(&self.state())
    }

    /// Sets the buffer size; 0 x 0 for the surface's.
    fn set_dimensions(&self, width: i32, height: i32) -> c_int {
        if width < 0 || height < 0 || (width == 0) != (height == 0) {
            return -::libc::EINVAL;
        }
        let mut s = self.state();
        s.width = width;
        s.height = height;
        0
    }

    /// Sets the buffer format if the software path can draw it; 0 keeps the current one.
    fn set_format(&self, format: i32) {
        if supported(format) {
            self.state().format = format;
        }
    }
}

/// The buffer size of live window `w`.
///
/// # Safety
/// `w` is a live window.
pub(super) unsafe fn size_of(w: *mut c_void) -> (i32, i32) {
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    w.size(&w.state())
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn width(w: *mut c_void) -> i32 {
    // SAFETY: per the contract.
    unsafe { window(w) }.current_size().0
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn height(w: *mut c_void) -> i32 {
    // SAFETY: per the contract.
    unsafe { window(w) }.current_size().1
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn format(w: *mut c_void) -> i32 {
    // SAFETY: per the contract.
    unsafe { window(w) }.state().format
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn set_geometry(w: *mut c_void, width: i32, height: i32, format: i32) -> c_int {
    if format != 0 && !supported(format) {
        return -::libc::EINVAL;
    }
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    match w.set_dimensions(width, height) {
        0 => {
            w.set_format(format);
            0
        }
        err => err,
    }
}

fn supported(format: i32) -> bool {
    matches!(
        format,
        FORMAT_RGBA_8888 | FORMAT_RGBX_8888 | FORMAT_RGB_565 | FORMAT_YV12
    )
}

/// A software buffer's stride (pixels; YV12: the Y plane's, with its chroma planes' in bytes)
/// and size in bytes, as gralloc allocates `format` at `width` x `height` (YV12: rows of
/// 16-byte multiples, `system/graphics.h`).
fn layout(format: i32, width: usize, height: usize) -> (usize, usize, usize) {
    let align16 = |n: usize| n.next_multiple_of(16);
    match format {
        FORMAT_YV12 => {
            let stride = align16(width);
            let c_stride = align16(stride / 2);
            (
                stride,
                c_stride,
                stride * height + 2 * c_stride * height.div_ceil(2),
            )
        }
        FORMAT_RGB_565 => (width, 0, width * height * 2),
        _ => (width, 0, width * height * 4),
    }
}

/// # Safety
/// `w` is a live window; `out` writable; `dirty` null or a writable `ARect`.
unsafe extern "C" fn lock(w: *mut c_void, out: *mut Buffer, dirty: *mut [i32; 4]) -> c_int {
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    let mut s = w.state();
    if s.locked.is_some() || out.is_null() {
        return -::libc::EINVAL;
    }
    let (width, height) = w.size(&s);
    let (stride, _, len) = layout(s.format, width as usize, height as usize);
    s.buffer.resize(len, 0);
    s.locked = Some((width, height, s.format));
    // SAFETY: per the contract.
    unsafe {
        *out = Buffer {
            width,
            height,
            stride: stride as i32,
            format: s.format,
            bits: s.buffer.as_mut_ptr().cast(),
            reserved: [0; 6],
        };
        if let Some(d) = dirty.as_mut() {
            // The whole buffer is the dirty region.
            *d = [0, 0, width, height];
        }
    }
    0
}

/// # Safety
/// `w` is a live window, locked.
unsafe extern "C" fn unlock_and_post(w: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    let image = {
        let mut s = w.state();
        let Some((width, height, format)) = s.locked.take() else {
            return -::libc::EINVAL;
        };
        let (ct, alpha) = match format {
            FORMAT_RGB_565 => (ColorType::RGB565, AlphaType::Opaque),
            FORMAT_RGBX_8888 => (ColorType::RGB888x, AlphaType::Opaque),
            FORMAT_YV12 => (ColorType::BGRA8888, AlphaType::Opaque),
            _ => (ColorType::RGBA8888, AlphaType::Premul),
        };
        let info = ImageInfo::new((width, height), ct, alpha, None);
        let (bw, bh) = (width as usize, height as usize);
        let (stride, c_stride, len) = layout(format, bw, bh);
        if format == FORMAT_YV12 {
            let s = &mut *s;
            s.converted.resize(bw * bh * 4, 0);
            let planes = (stride, c_stride);
            to_bgra::yv12_to_bgra(&s.buffer[..len], (bw, bh), planes, &mut s.converted);
            images::raster_from_data(&info, Data::new_copy(&s.converted), bw * 4)
        } else {
            let row = len / bh.max(1);
            images::raster_from_data(&info, Data::new_copy(&s.buffer[..len]), row)
        }
    };
    let Some(image) = image else {
        return -::libc::ENOMEM;
    };
    let posted = if w.texture.is_some() {
        Ok(store(&w.sub, &image))
    } else {
        let (sw, sh) = w.sub.size();
        let bounds = Rect::from_wh(sw as f32, sh as f32);
        let mut recorder = PictureRecorder::new();
        recorder.begin_recording(bounds, false).draw_image_rect(
            &image,
            None,
            bounds,
            &Paint::default(),
        );
        let Some(picture) = recorder.finish_recording_as_picture(None) else {
            return -::libc::ENOMEM;
        };
        w.sub.post(&picture, None)
    };
    match posted {
        Ok(shown) => {
            w.next_frame.fetch_add(1, Ordering::Relaxed);
            if let (true, Some(p), Some(vm)) = (shown, platform(), VM.get())
                && let Ok(mut env) = vm.attach_current_thread_permanently()
            {
                (p.frame_posted)(&mut env, &w.sub);
            }
            0
        }
        Err(e) => {
            eprintln!("E/droiduin: ANativeWindow_unlockAndPost: {e}");
            -::libc::EIO
        }
    }
}

/// Makes `image` the latest frame of the headless surface `sub`, at its own size.
fn store(sub: &Subsurface, image: &Image) -> bool {
    let (w, h) = (image.width(), image.height());
    let info = ImageInfo::new((w, h), ColorType::BGRA8888, AlphaType::Premul, None);
    let mut stored = false;
    if !sub.is_destroyed() {
        sub.store_frame(w, h, |rows| {
            stored = image.read_pixels(
                &info,
                rows,
                w as usize * 4,
                (0, 0),
                skia_safe::image::CachingHint::Disallow,
            );
            stored
        });
    }
    stored
}

extern "C" fn accept() -> c_int {
    0
}

/// AOSP `android_native_base_t` (`nativebase/nativebase.h`).
#[repr(C)]
struct NativeBase {
    magic: c_int,
    /// `sizeof` the whole native type.
    version: c_int,
    reserved: [usize; 4],
    inc_ref: unsafe extern "C" fn(*mut NativeBase),
    dec_ref: unsafe extern "C" fn(*mut NativeBase),
}

/// `ANativeWindowBuffer*` slots: the deprecated ones without a fence.
type BufferSlot = unsafe extern "C" fn(*mut c_void, *mut c_void) -> c_int;
type DequeueSlot = unsafe extern "C" fn(*mut c_void, *mut *mut c_void, *mut c_int) -> c_int;
type QueueSlot = unsafe extern "C" fn(*mut c_void, *mut c_void, c_int) -> c_int;

/// AOSP `struct ANativeWindow` (`system/window.h`), the start of every [`NativeWindow`].
#[repr(C)]
struct Header {
    common: NativeBase,
    flags: u32,
    min_swap_interval: c_int,
    max_swap_interval: c_int,
    xdpi: f32,
    ydpi: f32,
    oem: [isize; 4],
    set_swap_interval: unsafe extern "C" fn(*mut c_void, c_int) -> c_int,
    dequeue_buffer_deprecated: unsafe extern "C" fn(*mut c_void, *mut *mut c_void) -> c_int,
    lock_buffer_deprecated: BufferSlot,
    queue_buffer_deprecated: BufferSlot,
    query: unsafe extern "C" fn(*const c_void, c_int, *mut c_int) -> c_int,
    perform: unsafe extern "C" fn(*mut c_void, c_int, ...) -> c_int,
    cancel_buffer_deprecated: BufferSlot,
    dequeue_buffer: DequeueSlot,
    queue_buffer: QueueSlot,
    cancel_buffer: QueueSlot,
}

/// `ANDROID_NATIVE_WINDOW_MAGIC`, `ANDROID_NATIVE_MAKE_CONSTANT('_','w','n','d')`.
const WINDOW_MAGIC: c_int = c_int::from_be_bytes(*b"_wnd");

impl Header {
    /// Swap intervals 0 to 1 and no DPI, as `Surface` sets them.
    fn new() -> Header {
        Header {
            common: NativeBase {
                magic: WINDOW_MAGIC,
                version: std::mem::size_of::<Header>() as c_int,
                reserved: [0; 4],
                inc_ref,
                dec_ref,
            },
            flags: 0,
            min_swap_interval: 0,
            max_swap_interval: 1,
            xdpi: 0.0,
            ydpi: 0.0,
            oem: [0; 4],
            set_swap_interval,
            dequeue_buffer_deprecated,
            lock_buffer_deprecated,
            queue_buffer_deprecated,
            query,
            perform,
            cancel_buffer_deprecated,
            dequeue_buffer,
            queue_buffer,
            cancel_buffer,
        }
    }
}

/// `common.incRef`: the window's own reference count, as `ANativeWindow_acquire`.
///
/// # Safety
/// `base` is a live window's `common` (its address).
unsafe extern "C" fn inc_ref(base: *mut NativeBase) {
    // SAFETY: `common` starts the window.
    unsafe { acquire(base.cast()) }
}

/// `common.decRef`, as `ANativeWindow_release`.
///
/// # Safety
/// `base` is a live window's `common`; the caller gives up one reference.
unsafe extern "C" fn dec_ref(base: *mut NativeBase) {
    // SAFETY: `common` starts the window.
    unsafe { release(base.cast()) }
}

/// `setSwapInterval`: frames are paced by the compositor; EGL apps set theirs through
/// `eglSwapInterval`.
extern "C" fn set_swap_interval(_: *mut c_void, _: c_int) -> c_int {
    0
}

/// The buffer slots: there are no gralloc buffers to hand out.
fn no_buffers(slot: u32, name: &str) -> c_int {
    if first(&SLOTS_LOGGED, slot) {
        eprintln!("W/droiduin: ANativeWindow::{name}: no buffer queue; use lock, EGL or Vulkan");
    }
    -::libc::ENOSYS
}

static SLOTS_LOGGED: AtomicU64 = AtomicU64::new(0);
static OPS_LOGGED: AtomicU64 = AtomicU64::new(0);

/// Whether `bit` (63 for any above) is set in `set` for the first time.
fn first(set: &AtomicU64, bit: u32) -> bool {
    let mask = 1u64 << bit.min(63);
    set.fetch_or(mask, Ordering::Relaxed) & mask == 0
}

extern "C" fn dequeue_buffer_deprecated(_: *mut c_void, _: *mut *mut c_void) -> c_int {
    no_buffers(0, "dequeueBuffer_DEPRECATED")
}

extern "C" fn lock_buffer_deprecated(_: *mut c_void, _: *mut c_void) -> c_int {
    no_buffers(1, "lockBuffer_DEPRECATED")
}

extern "C" fn queue_buffer_deprecated(_: *mut c_void, _: *mut c_void) -> c_int {
    no_buffers(2, "queueBuffer_DEPRECATED")
}

extern "C" fn cancel_buffer_deprecated(_: *mut c_void, _: *mut c_void) -> c_int {
    no_buffers(3, "cancelBuffer_DEPRECATED")
}

extern "C" fn dequeue_buffer(_: *mut c_void, _: *mut *mut c_void, _: *mut c_int) -> c_int {
    no_buffers(4, "dequeueBuffer")
}

extern "C" fn queue_buffer(_: *mut c_void, _: *mut c_void, _: c_int) -> c_int {
    no_buffers(5, "queueBuffer")
}

extern "C" fn cancel_buffer(_: *mut c_void, _: *mut c_void, _: c_int) -> c_int {
    no_buffers(6, "cancelBuffer")
}

// `query` attributes (`system/window.h`, `vndk/window.h`).
const NATIVE_WINDOW_WIDTH: c_int = 0;
const NATIVE_WINDOW_HEIGHT: c_int = 1;
const NATIVE_WINDOW_FORMAT: c_int = 2;
const NATIVE_WINDOW_MIN_UNDEQUEUED_BUFFERS: c_int = 3;
const NATIVE_WINDOW_QUEUES_TO_WINDOW_COMPOSER: c_int = 4;
const NATIVE_WINDOW_CONCRETE_TYPE: c_int = 5;
const NATIVE_WINDOW_DEFAULT_WIDTH: c_int = 6;
const NATIVE_WINDOW_DEFAULT_HEIGHT: c_int = 7;
const NATIVE_WINDOW_TRANSFORM_HINT: c_int = 8;
const NATIVE_WINDOW_CONSUMER_RUNNING_BEHIND: c_int = 9;
const NATIVE_WINDOW_CONSUMER_USAGE_BITS: c_int = 10;
const NATIVE_WINDOW_STICKY_TRANSFORM: c_int = 11;
const NATIVE_WINDOW_DEFAULT_DATASPACE: c_int = 12;
const NATIVE_WINDOW_BUFFER_AGE: c_int = 13;
const NATIVE_WINDOW_LAST_DEQUEUE_DURATION: c_int = 14;
const NATIVE_WINDOW_LAST_QUEUE_DURATION: c_int = 15;
const NATIVE_WINDOW_LAYER_COUNT: c_int = 16;
const NATIVE_WINDOW_IS_VALID: c_int = 17;
const NATIVE_WINDOW_FRAME_TIMESTAMPS_SUPPORTS_PRESENT: c_int = 18;
const NATIVE_WINDOW_CONSUMER_IS_PROTECTED: c_int = 19;
const NATIVE_WINDOW_DATASPACE: c_int = 20;
const NATIVE_WINDOW_MAX_BUFFER_COUNT: c_int = 21;
/// `NATIVE_WINDOW_CONCRETE_TYPE`'s value for a `Surface`.
const NATIVE_WINDOW_SURFACE: c_int = 1;
/// `BufferQueueDefs::NUM_BUFFER_SLOTS`.
const NUM_BUFFER_SLOTS: c_int = 64;

/// `query`: the window's attributes, as `Surface::query` and its `BufferQueue` answer them
/// for a window with one buffer that is never behind; `-EINVAL` for others.
///
/// # Safety
/// `w` is a live window; `value` null or writable.
unsafe extern "C" fn query(w: *const c_void, what: c_int, value: *mut c_int) -> c_int {
    if value.is_null() {
        return -::libc::EINVAL;
    }
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    let v = match what {
        NATIVE_WINDOW_WIDTH | NATIVE_WINDOW_DEFAULT_WIDTH => w.current_size().0,
        NATIVE_WINDOW_HEIGHT | NATIVE_WINDOW_DEFAULT_HEIGHT => w.current_size().1,
        NATIVE_WINDOW_FORMAT => w.state().format,
        NATIVE_WINDOW_MIN_UNDEQUEUED_BUFFERS
        | NATIVE_WINDOW_QUEUES_TO_WINDOW_COMPOSER
        | NATIVE_WINDOW_LAYER_COUNT => 1,
        NATIVE_WINDOW_CONCRETE_TYPE => NATIVE_WINDOW_SURFACE,
        NATIVE_WINDOW_TRANSFORM_HINT
        | NATIVE_WINDOW_CONSUMER_RUNNING_BEHIND
        | NATIVE_WINDOW_CONSUMER_USAGE_BITS
        | NATIVE_WINDOW_STICKY_TRANSFORM
        | NATIVE_WINDOW_DEFAULT_DATASPACE
        | NATIVE_WINDOW_BUFFER_AGE
        | NATIVE_WINDOW_LAST_DEQUEUE_DURATION
        | NATIVE_WINDOW_LAST_QUEUE_DURATION
        | NATIVE_WINDOW_FRAME_TIMESTAMPS_SUPPORTS_PRESENT
        | NATIVE_WINDOW_CONSUMER_IS_PROTECTED => 0,
        NATIVE_WINDOW_IS_VALID => c_int::from(!w.sub.is_destroyed()),
        NATIVE_WINDOW_DATASPACE => w.dataspace.load(Ordering::Relaxed),
        NATIVE_WINDOW_MAX_BUFFER_COUNT => NUM_BUFFER_SLOTS,
        _ => return -::libc::EINVAL,
    };
    // SAFETY: per the contract.
    unsafe { *value = v };
    0
}

// `perform` operations (`system/window.h`, `apex/window.h`).
const NATIVE_WINDOW_SET_USAGE: c_int = 0;
const NATIVE_WINDOW_CONNECT: c_int = 1;
const NATIVE_WINDOW_DISCONNECT: c_int = 2;
const NATIVE_WINDOW_SET_CROP: c_int = 3;
const NATIVE_WINDOW_SET_BUFFER_COUNT: c_int = 4;
const NATIVE_WINDOW_SET_BUFFERS_GEOMETRY: c_int = 5;
const NATIVE_WINDOW_SET_BUFFERS_TRANSFORM: c_int = 6;
const NATIVE_WINDOW_SET_BUFFERS_TIMESTAMP: c_int = 7;
const NATIVE_WINDOW_SET_BUFFERS_DIMENSIONS: c_int = 8;
const NATIVE_WINDOW_SET_BUFFERS_FORMAT: c_int = 9;
const NATIVE_WINDOW_SET_SCALING_MODE: c_int = 10;
const NATIVE_WINDOW_LOCK: c_int = 11;
const NATIVE_WINDOW_UNLOCK_AND_POST: c_int = 12;
const NATIVE_WINDOW_API_CONNECT: c_int = 13;
const NATIVE_WINDOW_API_DISCONNECT: c_int = 14;
const NATIVE_WINDOW_SET_BUFFERS_USER_DIMENSIONS: c_int = 15;
const NATIVE_WINDOW_SET_BUFFERS_STICKY_TRANSFORM: c_int = 17;
const NATIVE_WINDOW_SET_SIDEBAND_STREAM: c_int = 18;
const NATIVE_WINDOW_SET_BUFFERS_DATASPACE: c_int = 19;
const NATIVE_WINDOW_SET_SURFACE_DAMAGE: c_int = 20;
const NATIVE_WINDOW_SET_SHARED_BUFFER_MODE: c_int = 21;
const NATIVE_WINDOW_SET_AUTO_REFRESH: c_int = 22;
const NATIVE_WINDOW_GET_REFRESH_CYCLE_DURATION: c_int = 23;
const NATIVE_WINDOW_GET_NEXT_FRAME_ID: c_int = 24;
const NATIVE_WINDOW_ENABLE_FRAME_TIMESTAMPS: c_int = 25;
const NATIVE_WINDOW_GET_COMPOSITOR_TIMING: c_int = 26;
const NATIVE_WINDOW_GET_FRAME_TIMESTAMPS: c_int = 27;
const NATIVE_WINDOW_SET_USAGE64: c_int = 30;
const NATIVE_WINDOW_GET_CONSUMER_USAGE64: c_int = 31;
const NATIVE_WINDOW_SET_BUFFERS_SMPTE2086_METADATA: c_int = 32;
const NATIVE_WINDOW_SET_BUFFERS_CTA861_3_METADATA: c_int = 33;
const NATIVE_WINDOW_SET_BUFFERS_HDR10_PLUS_METADATA: c_int = 34;
const NATIVE_WINDOW_SET_AUTO_PREROTATION: c_int = 35;
const NATIVE_WINDOW_GET_LAST_DEQUEUE_START: c_int = 36;
const NATIVE_WINDOW_SET_DEQUEUE_TIMEOUT: c_int = 37;
const NATIVE_WINDOW_GET_LAST_DEQUEUE_DURATION: c_int = 38;
const NATIVE_WINDOW_GET_LAST_QUEUE_DURATION: c_int = 39;
const NATIVE_WINDOW_SET_FRAME_RATE: c_int = 40;
const NATIVE_WINDOW_SET_CANCEL_INTERCEPTOR: c_int = 41;
const NATIVE_WINDOW_SET_DEQUEUE_INTERCEPTOR: c_int = 42;
const NATIVE_WINDOW_SET_PERFORM_INTERCEPTOR: c_int = 43;
const NATIVE_WINDOW_SET_QUEUE_INTERCEPTOR: c_int = 44;
const NATIVE_WINDOW_ALLOCATE_BUFFERS: c_int = 45;
const NATIVE_WINDOW_GET_LAST_QUEUED_BUFFER: c_int = 46;
const NATIVE_WINDOW_SET_QUERY_INTERCEPTOR: c_int = 47;
const NATIVE_WINDOW_SET_FRAME_TIMELINE_INFO: c_int = 48;
const NATIVE_WINDOW_GET_LAST_QUEUED_BUFFER2: c_int = 49;
const NATIVE_WINDOW_SET_BUFFERS_ADDITIONAL_OPTIONS: c_int = 50;

/// `perform`, a C variadic: each operation reads the arguments its `system/window.h`
/// wrapper passes. Geometry, format, dataspace, lock and post act on the window; hints are
/// accepted; getters answer for a 60 Hz display with no buffer history; frame timestamps
/// are unsupported (`-ENOSYS`, as `Surface` answers with them disabled); operations we
/// cannot do log once and fail with `-ENOSYS`, unknown ones with `Surface`'s `-ENOENT`
/// (`NAME_NOT_FOUND`).
///
/// # Safety
/// `w` is a live window; the variadic arguments are those of `op`.
unsafe extern "C" fn perform(w: *mut c_void, op: c_int, mut args: ...) -> c_int {
    // SAFETY: per the contract.
    let win = unsafe { window(w) };
    // SAFETY (each `next_arg`): the caller passed `op`'s arguments, of these types (a
    // `uint32_t` arrives as an int, as C promotes it).
    unsafe {
        match op {
            NATIVE_WINDOW_SET_BUFFERS_GEOMETRY => {
                let (width, height) = (args.next_arg::<c_int>(), args.next_arg::<c_int>());
                let format = args.next_arg::<c_int>();
                match win.set_dimensions(width, height) {
                    0 => {
                        win.set_format(format);
                        0
                    }
                    err => err,
                }
            }
            NATIVE_WINDOW_SET_BUFFERS_DIMENSIONS | NATIVE_WINDOW_SET_BUFFERS_USER_DIMENSIONS => {
                win.set_dimensions(args.next_arg::<c_int>(), args.next_arg::<c_int>())
            }
            NATIVE_WINDOW_SET_BUFFERS_FORMAT => {
                win.set_format(args.next_arg::<c_int>());
                0
            }
            NATIVE_WINDOW_SET_BUFFERS_DATASPACE => {
                win.dataspace
                    .store(args.next_arg::<c_int>(), Ordering::Relaxed);
                0
            }
            NATIVE_WINDOW_LOCK => lock(
                w,
                args.next_arg::<*mut Buffer>(),
                args.next_arg::<*mut [i32; 4]>(),
            ),
            NATIVE_WINDOW_UNLOCK_AND_POST => unlock_and_post(w),
            NATIVE_WINDOW_GET_NEXT_FRAME_ID => put(
                args.next_arg::<*mut u64>(),
                win.next_frame.load(Ordering::Relaxed),
            ),
            NATIVE_WINDOW_GET_REFRESH_CYCLE_DURATION => {
                put(args.next_arg::<*mut i64>(), FRAME_NANOS)
            }
            NATIVE_WINDOW_GET_CONSUMER_USAGE64 => put(args.next_arg::<*mut u64>(), 0),
            NATIVE_WINDOW_GET_LAST_DEQUEUE_START
            | NATIVE_WINDOW_GET_LAST_DEQUEUE_DURATION
            | NATIVE_WINDOW_GET_LAST_QUEUE_DURATION => put(args.next_arg::<*mut i64>(), 0),
            NATIVE_WINDOW_SET_USAGE
            | NATIVE_WINDOW_CONNECT
            | NATIVE_WINDOW_DISCONNECT
            | NATIVE_WINDOW_SET_CROP
            | NATIVE_WINDOW_SET_BUFFER_COUNT
            | NATIVE_WINDOW_SET_BUFFERS_TRANSFORM
            | NATIVE_WINDOW_SET_BUFFERS_TIMESTAMP
            | NATIVE_WINDOW_SET_SCALING_MODE
            | NATIVE_WINDOW_API_CONNECT
            | NATIVE_WINDOW_API_DISCONNECT
            | NATIVE_WINDOW_SET_BUFFERS_STICKY_TRANSFORM
            | NATIVE_WINDOW_SET_SURFACE_DAMAGE
            | NATIVE_WINDOW_SET_SHARED_BUFFER_MODE
            | NATIVE_WINDOW_SET_AUTO_REFRESH
            | NATIVE_WINDOW_ENABLE_FRAME_TIMESTAMPS
            | NATIVE_WINDOW_SET_USAGE64
            | NATIVE_WINDOW_SET_BUFFERS_SMPTE2086_METADATA
            | NATIVE_WINDOW_SET_BUFFERS_CTA861_3_METADATA
            | NATIVE_WINDOW_SET_BUFFERS_HDR10_PLUS_METADATA
            | NATIVE_WINDOW_SET_AUTO_PREROTATION
            | NATIVE_WINDOW_SET_DEQUEUE_TIMEOUT
            | NATIVE_WINDOW_SET_FRAME_RATE
            | NATIVE_WINDOW_SET_CANCEL_INTERCEPTOR
            | NATIVE_WINDOW_SET_DEQUEUE_INTERCEPTOR
            | NATIVE_WINDOW_SET_PERFORM_INTERCEPTOR
            | NATIVE_WINDOW_SET_QUEUE_INTERCEPTOR
            | NATIVE_WINDOW_SET_QUERY_INTERCEPTOR
            | NATIVE_WINDOW_ALLOCATE_BUFFERS
            | NATIVE_WINDOW_SET_FRAME_TIMELINE_INFO
            | NATIVE_WINDOW_SET_BUFFERS_ADDITIONAL_OPTIONS => 0,
            NATIVE_WINDOW_GET_COMPOSITOR_TIMING | NATIVE_WINDOW_GET_FRAME_TIMESTAMPS => {
                -::libc::ENOSYS
            }
            NATIVE_WINDOW_SET_SIDEBAND_STREAM
            | NATIVE_WINDOW_GET_LAST_QUEUED_BUFFER
            | NATIVE_WINDOW_GET_LAST_QUEUED_BUFFER2 => {
                if first(&OPS_LOGGED, op as u32) {
                    eprintln!("W/droiduin: ANativeWindow::perform({op}): unsupported");
                }
                -::libc::ENOSYS
            }
            _ => {
                if first(&OPS_LOGGED, u32::try_from(op).unwrap_or(63)) {
                    eprintln!("W/droiduin: ANativeWindow::perform({op}): unknown operation");
                }
                -::libc::ENOENT
            }
        }
    }
}

/// Writes a getter's `value` to `out`: 0, or `-EINVAL` for a null `out`.
///
/// # Safety
/// `out` is null or writable.
unsafe fn put<T>(out: *mut T, value: T) -> c_int {
    // SAFETY: per the contract.
    match unsafe { out.as_mut() } {
        Some(out) => {
            *out = value;
            0
        }
        None => -::libc::EINVAL,
    }
}

#[cfg(test)]
mod tests {
    use std::mem::offset_of;

    use super::*;

    /// A window on a headless 320 x 200 surface, and its header as C code sees it.
    fn test_window() -> (*mut c_void, &'static Header) {
        let w = new(Subsurface::headless(320, 200), None);
        // SAFETY: the header starts the window, which lives until the test releases it.
        (w, unsafe { &*(w as *const Header) })
    }

    #[cfg(target_pointer_width = "64")]
    #[test]
    fn header_matches_aosp_layout() {
        assert_eq!(std::mem::size_of::<NativeBase>(), 56);
        assert_eq!(offset_of!(NativeBase, inc_ref), 40);
        assert_eq!(offset_of!(NativeBase, dec_ref), 48);
        assert_eq!(offset_of!(Header, flags), 56);
        assert_eq!(offset_of!(Header, min_swap_interval), 60);
        assert_eq!(offset_of!(Header, max_swap_interval), 64);
        assert_eq!(offset_of!(Header, xdpi), 68);
        assert_eq!(offset_of!(Header, ydpi), 72);
        assert_eq!(offset_of!(Header, oem), 80);
        assert_eq!(offset_of!(Header, set_swap_interval), 0x70);
        assert_eq!(offset_of!(Header, dequeue_buffer_deprecated), 0x78);
        assert_eq!(offset_of!(Header, lock_buffer_deprecated), 0x80);
        assert_eq!(offset_of!(Header, queue_buffer_deprecated), 0x88);
        assert_eq!(offset_of!(Header, query), 0x90);
        assert_eq!(offset_of!(Header, perform), 0x98);
        assert_eq!(offset_of!(Header, cancel_buffer_deprecated), 0xa0);
        assert_eq!(offset_of!(Header, dequeue_buffer), 0xa8);
        assert_eq!(offset_of!(Header, queue_buffer), 0xb0);
        assert_eq!(offset_of!(Header, cancel_buffer), 0xb8);
        assert_eq!(std::mem::size_of::<Header>(), 0xc0);
        assert_eq!(offset_of!(NativeWindow, header), 0);
    }

    #[test]
    fn header_identifies_the_window() {
        let (w, h) = test_window();
        assert_eq!(h.common.magic, 0x5f776e64);
        assert_eq!(h.common.version as usize, std::mem::size_of::<Header>());
        assert_eq!((h.min_swap_interval, h.max_swap_interval), (0, 1));
        // SAFETY: the test's window.
        unsafe { release(w) };
    }

    #[test]
    fn inc_ref_and_dec_ref_share_the_ndk_count() {
        let (w, h) = test_window();
        let base = w.cast::<NativeBase>();
        // SAFETY: the test's window, with the references taken here.
        unsafe {
            (h.common.inc_ref)(base);
            acquire(w);
            assert_eq!(window(w).refs.load(Ordering::Relaxed), 3);
            (h.common.dec_ref)(base);
            release(w);
            assert_eq!(window(w).refs.load(Ordering::Relaxed), 1);
            (h.common.dec_ref)(base);
        }
    }

    #[test]
    fn query_answers_through_the_slot() {
        let (w, h) = test_window();
        let mut v = -1;
        // SAFETY: the test's window and a writable value.
        unsafe {
            assert_eq!((h.query)(w, NATIVE_WINDOW_WIDTH, &mut v), 0);
            assert_eq!(v, 320);
            assert_eq!((h.query)(w, NATIVE_WINDOW_DEFAULT_HEIGHT, &mut v), 0);
            assert_eq!(v, 200);
            assert_eq!((h.query)(w, NATIVE_WINDOW_FORMAT, &mut v), 0);
            assert_eq!(v, FORMAT_RGBA_8888);
            assert_eq!((h.query)(w, NATIVE_WINDOW_TRANSFORM_HINT, &mut v), 0);
            assert_eq!(v, 0);
            assert_eq!((h.query)(w, NATIVE_WINDOW_IS_VALID, &mut v), 0);
            assert_eq!(v, 1);
            v = -1;
            assert_eq!((h.query)(w, 0x7fff, &mut v), -::libc::EINVAL);
            assert_eq!(v, -1);
            release(w);
        }
    }

    #[test]
    fn perform_sets_geometry_seen_by_the_ndk() {
        let (w, h) = test_window();
        // SAFETY: the test's window, each op with its arguments.
        unsafe {
            let geometry = NATIVE_WINDOW_SET_BUFFERS_GEOMETRY;
            assert_eq!((h.perform)(w, geometry, 64, 32, FORMAT_RGB_565), 0);
            assert_eq!((width(w), height(w), format(w)), (64, 32, FORMAT_RGB_565));
            assert_eq!((h.perform)(w, geometry, 64, 0, 0), -::libc::EINVAL);
            assert_eq!(
                (h.perform)(w, NATIVE_WINDOW_SET_BUFFERS_DIMENSIONS, 0, 0),
                0
            );
            assert_eq!((width(w), height(w)), (320, 200));
            let mut buffer = std::mem::zeroed::<Buffer>();
            let no_dirty = std::ptr::null_mut::<[i32; 4]>();
            assert_eq!((h.perform)(w, NATIVE_WINDOW_LOCK, &mut buffer, no_dirty), 0);
            assert_eq!((buffer.width, buffer.height, buffer.format), (320, 200, 4));
            release(w);
        }
    }

    /// YV12, as software video players set it: gralloc's plane layout, and posted.
    #[test]
    fn yv12_buffers_lock_with_gralloc_strides_and_post() {
        let (w, _) = test_window();
        // SAFETY: the test's window; the buffer is written within its locked size.
        unsafe {
            assert_eq!(set_geometry(w, 100, 50, FORMAT_YV12), 0);
            assert_eq!(set_geometry(w, 100, 50, 0x11), -::libc::EINVAL);
            assert_eq!(format(w), FORMAT_YV12);
            let mut buffer = std::mem::zeroed::<Buffer>();
            assert_eq!(lock(w, &mut buffer, std::ptr::null_mut()), 0);
            assert_eq!((buffer.width, buffer.height, buffer.stride), (100, 50, 112));
            // Y 112x50, then V and U of 64x25 each.
            let len = 112 * 50 + 2 * 64 * 25;
            assert_eq!(window(w).state().buffer.len(), len);
            std::ptr::write_bytes(buffer.bits.cast::<u8>(), 128, len);
            assert_eq!(unlock_and_post(w), 0);
            release(w);
        }
    }

    #[test]
    fn perform_answers_getters_and_refuses_unknown_ops() {
        let (w, h) = test_window();
        // SAFETY: the test's window, each op with its arguments.
        unsafe {
            let mut frame = 0u64;
            assert_eq!(
                (h.perform)(w, NATIVE_WINDOW_GET_NEXT_FRAME_ID, &mut frame),
                0
            );
            assert_eq!(frame, 1);
            let mut ns = 0i64;
            let refresh = NATIVE_WINDOW_GET_REFRESH_CYCLE_DURATION;
            assert_eq!((h.perform)(w, refresh, &mut ns), 0);
            assert_eq!(ns, FRAME_NANOS);
            assert_eq!((h.perform)(w, NATIVE_WINDOW_API_CONNECT, 1), 0);
            assert_eq!(
                (h.perform)(w, NATIVE_WINDOW_SET_FRAME_RATE, 60.0f64, 0, 0),
                0
            );
            assert_eq!((h.perform)(w, 9999), -::libc::ENOENT);
            assert_eq!((h.perform)(w, -1), -::libc::ENOENT);
            let mut buffer = std::ptr::null_mut();
            let mut fence = -1;
            assert_eq!(
                (h.dequeue_buffer)(w, &mut buffer, &mut fence),
                -::libc::ENOSYS
            );
            assert_eq!((h.set_swap_interval)(w, 1), 0);
            release(w);
        }
    }
}
