//! `libEGL` for native code: the host's libEGL, except where Android's EGL means something
//! the host's cannot know. Those calls go to the same code as the Java `EGL14` API
//! (`natives/egl.rs`, through [`super::Platform`]), so both share one display, one window
//! table and one pacing scheme:
//! - `eglGetDisplay(EGL_DEFAULT_DISPLAY)` and `eglGetPlatformDisplay(EGL_PLATFORM_ANDROID_KHR)`
//!   are the app's display (Wayland on our connection, or headless).
//! - `eglChooseConfig` asks for pbuffer configs on a headless display.
//! - `eglCreateWindowSurface` takes an `ANativeWindow*` ([`super::window`]): a window
//!   surface on its subsurface (a pbuffer of its size when headless).
//! - `eglSwapBuffers`, `eglSwapInterval`, `eglDestroySurface`, `eglTerminate` and
//!   `eglGetError` follow our window surfaces; `eglGetProcAddress` answers these too.
//! - `eglPresentationTimeANDROID` is accepted and ignored.
//! - `eglGetNativeClientBufferANDROID` fails (`EGL_BAD_PARAMETER`): an `AHardwareBuffer` is
//!   CPU memory the host's EGL can't import ([`super::hardware_buffer`]).
//!
//! GLES (`libGLESv2.so`, `libGLESv3.so`) is the host's library as is. Extension functions
//! the host libraries don't export (`eglCreateImageKHR`, `glEGLImageTargetTexture2DOES`)
//! bind through the host's `eglGetProcAddress`, as Android's libEGL exports them.
//!
//! Spec references: EGL 1.5; EGL_KHR_platform_android, EGL_ANDROID_presentation_time.

use std::ffi::{CStr, c_char, c_void};

use super::{SystemLib, android::VM, host_symbol, platform, system_lib, window::window};

type Dpy = usize;
type B = u32;

const NONE: i32 = 0x3038;
const BAD_NATIVE_WINDOW: i32 = 0x300B;
const BAD_PARAMETER: i32 = 0x300C;
const NOT_INITIALIZED: i32 = 0x3001;
const PLATFORM_ANDROID_KHR: u32 = 0x3141;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"eglGetDisplay" => get_display as *const () as usize,
        b"eglGetPlatformDisplay" | b"eglGetPlatformDisplayEXT" => {
            get_platform_display as *const () as usize
        }
        b"eglChooseConfig" => choose_config as *const () as usize,
        b"eglCreateWindowSurface" => create_window_surface as *const () as usize,
        b"eglCreatePlatformWindowSurface" | b"eglCreatePlatformWindowSurfaceEXT" => {
            create_platform_window_surface as *const () as usize
        }
        b"eglDestroySurface" => destroy_surface as *const () as usize,
        b"eglSwapBuffers" => swap_buffers as *const () as usize,
        b"eglSwapBuffersWithDamageKHR" | b"eglSwapBuffersWithDamageEXT" => {
            swap_buffers_with_damage as *const () as usize
        }
        b"eglSwapInterval" => swap_interval as *const () as usize,
        b"eglTerminate" => terminate as *const () as usize,
        b"eglGetError" => get_error as *const () as usize,
        b"eglGetProcAddress" => get_proc_address as *const () as usize,
        b"eglPresentationTimeANDROID" => presentation_time as *const () as usize,
        b"eglGetNativeClientBufferANDROID" => native_client_buffer as *const () as usize,
        _ => return None,
    })
}

fn egl_lib() -> &'static SystemLib {
    system_lib("libEGL.so").expect("libEGL.so is a system library")
}

/// The host libEGL function `name`, as type `F`.
fn host<F: Copy>(name: &CStr) -> Option<F> {
    let a = host_symbol(egl_lib(), name.to_bytes())?;
    // SAFETY: `F` is the C signature of the EGL function `name` (see the callers).
    Some(unsafe { std::mem::transmute_copy::<usize, F>(&a) })
}

thread_local! {
    /// An error found here (no platform, a bad window), for the next `eglGetError`.
    static PENDING: std::cell::Cell<i32> = const { std::cell::Cell::new(0) };
}

fn fail<T: Default>(error: i32) -> T {
    PENDING.set(error);
    T::default()
}

/// An attribute list up to its `EGL_NONE` (null: empty), with the terminator.
///
/// # Safety
/// `list` is null or `EGL_NONE`-terminated.
unsafe fn attribs<T: Copy + Into<i64>>(list: *const T) -> Vec<i32> {
    let mut out = Vec::new();
    if !list.is_null() {
        let mut i = 0;
        loop {
            // SAFETY: per the contract, pairs until EGL_NONE.
            let k: i64 = unsafe { *list.add(i) }.into();
            if k == NONE as i64 {
                break;
            }
            // SAFETY: as above: every key has a value.
            let v: i64 = unsafe { *list.add(i + 1) }.into();
            out.extend([k as i32, v as i32]);
            i += 2;
        }
    }
    out.push(NONE);
    out
}

unsafe extern "C" fn get_display(native: *mut c_void) -> Dpy {
    if native.is_null()
        && let Some(p) = platform()
    {
        return (p.egl_default_display)();
    }
    match host::<unsafe extern "C" fn(*mut c_void) -> Dpy>(c"eglGetDisplay") {
        // SAFETY: forwarding the app's arguments.
        Some(f) => unsafe { f(native) },
        None => 0,
    }
}

unsafe extern "C" fn get_platform_display(
    kind: u32,
    native: *mut c_void,
    attrs: *const isize,
) -> Dpy {
    if kind == PLATFORM_ANDROID_KHR {
        // SAFETY: EGL_DEFAULT_DISPLAY.
        return unsafe { get_display(std::ptr::null_mut()) };
    }
    type F = unsafe extern "C" fn(u32, *mut c_void, *const isize) -> Dpy;
    match host::<F>(c"eglGetPlatformDisplay") {
        // SAFETY: forwarding the app's arguments.
        Some(f) => unsafe { f(kind, native, attrs) },
        None => 0,
    }
}

unsafe extern "C" fn choose_config(
    dpy: Dpy,
    list: *const i32,
    configs: *mut *mut c_void,
    size: i32,
    num: *mut i32,
) -> B {
    // SAFETY: per the EGL contract the list is null or EGL_NONE-terminated.
    let mut attrs = unsafe { attribs(list) };
    if let Some(p) = platform() {
        (p.egl_config_attribs)(dpy, &mut attrs);
    }
    type F = unsafe extern "C" fn(Dpy, *const i32, *mut *mut c_void, i32, *mut i32) -> B;
    match host::<F>(c"eglChooseConfig") {
        // SAFETY: a NONE-terminated list; the rest is the app's.
        Some(f) => unsafe { f(dpy, attrs.as_ptr(), configs, size, num) },
        None => fail(NOT_INITIALIZED),
    }
}

/// A window surface on `win` (an `ANativeWindow*`) with `attrs`.
///
/// # Safety
/// `win` is null or a live window.
unsafe fn window_surface(dpy: Dpy, config: usize, win: *mut c_void, attrs: &[i32]) -> usize {
    let Some(p) = platform() else {
        return fail(NOT_INITIALIZED);
    };
    if win.is_null() {
        return fail(BAD_NATIVE_WINDOW);
    }
    // SAFETY: per the contract.
    let sub = unsafe { window(win) }.sub.clone();
    (p.egl_window_surface)(dpy, config, sub, attrs)
}

unsafe extern "C" fn create_window_surface(
    dpy: Dpy,
    config: usize,
    win: *mut c_void,
    list: *const i32,
) -> usize {
    // SAFETY: the list per EGL; `win` is the app's ANativeWindow.
    unsafe { window_surface(dpy, config, win, &attribs(list)) }
}

unsafe extern "C" fn create_platform_window_surface(
    dpy: Dpy,
    config: usize,
    win: *mut c_void,
    list: *const isize,
) -> usize {
    let list = list.cast::<i64>();
    // SAFETY: EGLAttrib lists are intptr_t pairs; `win` is the app's ANativeWindow.
    unsafe { window_surface(dpy, config, win, &attribs(list)) }
}

unsafe extern "C" fn destroy_surface(dpy: Dpy, surface: usize) -> B {
    match platform() {
        Some(p) => (p.egl_destroy_surface)(dpy, surface),
        None => fail(NOT_INITIALIZED),
    }
}

unsafe extern "C" fn swap_buffers(dpy: Dpy, surface: usize) -> B {
    let (Some(p), Some(vm)) = (platform(), VM.get()) else {
        return fail(NOT_INITIALIZED);
    };
    match vm.attach_current_thread_permanently() {
        Ok(mut env) => (p.egl_swap)(&mut env, dpy, surface),
        Err(_) => fail(NOT_INITIALIZED),
    }
}

unsafe extern "C" fn swap_buffers_with_damage(
    dpy: Dpy,
    surface: usize,
    _rects: *const i32,
    _n: i32,
) -> B {
    // SAFETY: same handles.
    unsafe { swap_buffers(dpy, surface) }
}

unsafe extern "C" fn swap_interval(dpy: Dpy, interval: i32) -> B {
    match platform() {
        Some(p) => (p.egl_swap_interval)(dpy, interval),
        None => fail(NOT_INITIALIZED),
    }
}

unsafe extern "C" fn terminate(dpy: Dpy) -> B {
    match platform() {
        Some(p) => (p.egl_terminate)(dpy),
        None => fail(NOT_INITIALIZED),
    }
}

extern "C" fn get_error() -> i32 {
    let pending = PENDING.replace(0);
    if pending != 0 {
        return pending;
    }
    match platform() {
        Some(p) => (p.egl_error)(),
        None => NOT_INITIALIZED,
    }
}

unsafe extern "C" fn get_proc_address(name: *const c_char) -> *mut c_void {
    if name.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: a NUL-terminated name.
    let n = unsafe { CStr::from_ptr(name) };
    if let Some(a) = lookup(n.to_bytes()) {
        return a as *mut c_void;
    }
    match host::<unsafe extern "C" fn(*const c_char) -> *mut c_void>(c"eglGetProcAddress") {
        // SAFETY: forwarding the name.
        Some(f) => unsafe { f(name) },
        None => std::ptr::null_mut(),
    }
}

/// An EGL or GLES extension function of `lib` that the host library doesn't export, from
/// the host's `eglGetProcAddress`.
pub(super) fn extension(lib: &SystemLib, name: &[u8]) -> Option<usize> {
    if !matches!(
        lib.name,
        "libEGL.so" | "libGLESv1_CM.so" | "libGLESv2.so" | "libGLESv3.so"
    ) || !(name.starts_with(b"egl") || name.starts_with(b"gl"))
    {
        return None;
    }
    let name = std::ffi::CString::new(name).ok()?;
    let f = host::<unsafe extern "C" fn(*const c_char) -> *mut c_void>(c"eglGetProcAddress")?;
    // SAFETY: a NUL-terminated name.
    let a = unsafe { f(name.as_ptr()) } as usize;
    (a != 0).then_some(a)
}

/// `eglGetNativeClientBufferANDROID`: our buffers are CPU memory, nothing EGL can import.
extern "C" fn native_client_buffer(_buffer: *const c_void) -> usize {
    fail(BAD_PARAMETER)
}

extern "C" fn presentation_time(_dpy: Dpy, _surface: usize, _nanos: i64) -> B {
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn attribute_lists_stop_at_none() {
        let list = [0x3024, 8, 0x3023, 8, NONE, 99];
        // SAFETY: a NONE-terminated list.
        assert_eq!(
            unsafe { attribs(list.as_ptr()) },
            [0x3024, 8, 0x3023, 8, NONE]
        );
        // SAFETY: null is an empty list.
        assert_eq!(unsafe { attribs::<i32>(std::ptr::null()) }, [NONE]);
        let wide: [i64; 3] = [0x3057, 64, NONE as i64];
        // SAFETY: a NONE-terminated EGLAttrib list.
        assert_eq!(unsafe { attribs(wide.as_ptr()) }, [0x3057, 64, NONE]);
    }
}
