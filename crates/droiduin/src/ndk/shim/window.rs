//! `ANativeWindow` (libandroid / libnativewindow) over a SurfaceView's subsurface.
//!
//! An `ANativeWindow*` is a reference-counted [`NativeWindow`] holding the Surface's
//! [`Subsurface`]. Its software path is CPU-only: `ANativeWindow_lock` hands out a buffer
//! of the requested geometry (default: the surface's size, `RGBA_8888`) that persists
//! between frames, and `unlockAndPost` wraps a copy of it in a Skia image, scaled to the
//! surface as Android scales buffers, and posts that as the surface's next frame (telling a
//! SurfaceTexture consuming the surface, as Java posts do). EGL window surfaces take the
//! subsurface from the window instead ([`super::egl`]).
//!
//! Spec reference: NDK `android/native_window.h`, `android/native_window_jni.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    sync::{
        Arc, Mutex,
        atomic::{AtomicUsize, Ordering},
    },
};

use jni::{objects::JObject, sys};
use skia_safe::{AlphaType, ColorType, Data, ImageInfo, Paint, PictureRecorder, Rect, images};

use super::{
    android::{VM, clear, env},
    platform,
};
use crate::display::Subsurface;

const FORMAT_RGBA_8888: i32 = 1;
const FORMAT_RGBX_8888: i32 = 2;
const FORMAT_RGB_565: i32 = 4;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ANativeWindow_fromSurface" => from_surface as *const () as usize,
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

/// An `ANativeWindow*`.
pub(super) struct NativeWindow {
    refs: AtomicUsize,
    pub sub: Arc<Subsurface>,
    state: Mutex<State>,
}

/// Buffer geometry (0: the surface's) and the software buffer.
struct State {
    width: i32,
    height: i32,
    format: i32,
    buffer: Vec<u8>,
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

/// A new window (one reference) on the subsurface behind a Java `nativeHandle()` (a
/// Surface's or a SurfaceTexture's); null for 0 or without the platform.
pub(super) fn from_handle(handle: i64) -> *mut c_void {
    let Some(sub) = platform().and_then(|p| (p.subsurface)(handle)) else {
        return std::ptr::null_mut();
    };
    Box::into_raw(Box::new(NativeWindow {
        refs: AtomicUsize::new(1),
        sub,
        state: Mutex::new(State {
            width: 0,
            height: 0,
            format: FORMAT_RGBA_8888,
            buffer: Vec::new(),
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
    let w = unsafe { window(w) };
    w.size(&w.state()).0
}

/// # Safety
/// `w` is a live window.
unsafe extern "C" fn height(w: *mut c_void) -> i32 {
    // SAFETY: per the contract.
    let w = unsafe { window(w) };
    w.size(&w.state()).1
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
    if width < 0 || height < 0 || (width == 0) != (height == 0) {
        return -::libc::EINVAL;
    }
    if format != 0 && bytes_per_pixel(format).is_none() {
        return -::libc::EINVAL;
    }
    // SAFETY: per the contract.
    let mut s = unsafe { window(w) }.state();
    s.width = width;
    s.height = height;
    if format != 0 {
        s.format = format;
    }
    0
}

fn bytes_per_pixel(format: i32) -> Option<usize> {
    match format {
        FORMAT_RGBA_8888 | FORMAT_RGBX_8888 => Some(4),
        FORMAT_RGB_565 => Some(2),
        _ => None,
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
    let bpp = bytes_per_pixel(s.format).unwrap_or(4);
    s.buffer.resize(width as usize * height as usize * bpp, 0);
    s.locked = Some((width, height, s.format));
    // SAFETY: per the contract.
    unsafe {
        *out = Buffer {
            width,
            height,
            stride: width,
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
            _ => (ColorType::RGBA8888, AlphaType::Premul),
        };
        let info = ImageInfo::new((width, height), ct, alpha, None);
        let row = width as usize * bytes_per_pixel(format).unwrap_or(4);
        images::raster_from_data(&info, Data::new_copy(&s.buffer), row)
    };
    let Some(image) = image else {
        return -::libc::ENOMEM;
    };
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
    match w.sub.post(&picture, None) {
        Ok(shown) => {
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

extern "C" fn accept() -> c_int {
    0
}
