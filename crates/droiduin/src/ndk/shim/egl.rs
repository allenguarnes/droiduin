//! `libEGL` for native code: the host's libEGL, except where Android's EGL means something
//! the host's cannot know. Those calls go to the same code as the Java `EGL14` API
//! (`natives/egl.rs`, through [`super::Platform`]), so both share one display, one window
//! table and one pacing scheme:
//! - `eglGetDisplay(EGL_DEFAULT_DISPLAY)` and `eglGetPlatformDisplay(EGL_PLATFORM_ANDROID_KHR)`
//!   are the app's display (Wayland on our connection, or headless).
//! - `eglChooseConfig` asks for pbuffer configs on a headless display, and
//!   `eglGetConfigAttrib` says there that they take windows (and anywhere that a config is
//!   recordable).
//! - `eglCreateWindowSurface` takes an `ANativeWindow*` ([`super::window`]): a window
//!   surface on its subsurface (a pbuffer of its size when headless).
//! - `eglSwapBuffers`, `eglSwapInterval`, `eglDestroySurface`, `eglTerminate` and
//!   `eglGetError` follow our window surfaces; `eglGetProcAddress` answers these too.
//! - `eglPresentationTimeANDROID` is accepted and ignored.
//! - `AHardwareBuffer`s as images: `eglGetNativeClientBufferANDROID` returns the buffer
//!   itself, and `eglCreateImageKHR`/`eglCreateImage` with `EGL_NATIVE_BUFFER_ANDROID` make a
//!   host image of its texture ([`super::hardware_buffer`]); `eglDestroyImageKHR` drops the
//!   image's buffer reference. `eglQueryString(EGL_EXTENSIONS)` of a display adds
//!   [`NATIVE_BUFFER_EXTENSIONS`]. Other image targets are the host's.
//! - On Mesa's software Wayland EGL, `eglQueryString(EGL_EXTENSIONS)` leaves out contexts
//!   without a config ([`software_wayland`]: a Mesa crash).
//!
//! GLES (`libGLESv2.so`, `libGLESv3.so`) is the host's library as is, but for the few entry
//! points in [`super::gles`], which `eglGetProcAddress` answers too. Extension functions
//! the host libraries don't export (`eglCreateImageKHR`, `glEGLImageTargetTexture2DOES`)
//! bind through the host's `eglGetProcAddress`, as Android's libEGL exports them.
//!
//! Spec references: EGL 1.5; EGL_KHR_platform_android, EGL_ANDROID_presentation_time,
//! EGL_ANDROID_get_native_client_buffer, EGL_ANDROID_image_native_buffer.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    sync::{Mutex, PoisonError},
};

use super::{
    SystemLib, android::VM, hardware_buffer, host_symbol, platform, system_lib, window::window,
};

/// The Android extensions our displays add for `AHardwareBuffer` images.
pub(crate) const NATIVE_BUFFER_EXTENSIONS: &str =
    "EGL_ANDROID_get_native_client_buffer EGL_ANDROID_image_native_buffer";

type Dpy = usize;
type B = u32;

const NONE: i32 = 0x3038;
const BAD_NATIVE_WINDOW: i32 = 0x300B;
const BAD_PARAMETER: i32 = 0x300C;
const NOT_INITIALIZED: i32 = 0x3001;
const PLATFORM_ANDROID_KHR: u32 = 0x3141;
const EXTENSIONS: i32 = 0x3055;
const RECORDABLE_ANDROID: i32 = 0x3142;
const NATIVE_BUFFER_ANDROID: u32 = 0x3140;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"eglGetDisplay" => get_display as *const () as usize,
        b"eglGetPlatformDisplay" | b"eglGetPlatformDisplayEXT" => {
            get_platform_display as *const () as usize
        }
        b"eglChooseConfig" => choose_config as *const () as usize,
        b"eglGetConfigAttrib" => get_config_attrib as *const () as usize,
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
        b"eglCreateContext" => create_context as *const () as usize,
        b"eglTerminate" => terminate as *const () as usize,
        b"eglGetError" => get_error as *const () as usize,
        b"eglGetProcAddress" => get_proc_address as *const () as usize,
        b"eglPresentationTimeANDROID" => presentation_time as *const () as usize,
        b"eglGetNativeClientBufferANDROID" => native_client_buffer as *const () as usize,
        b"eglCreateImageKHR" => create_image_khr as *const () as usize,
        b"eglCreateImage" => create_image as *const () as usize,
        b"eglDestroyImageKHR" | b"eglDestroyImage" => destroy_image as *const () as usize,
        b"eglQueryString" => query_string as *const () as usize,
        _ => return None,
    })
}

fn egl_lib() -> &'static SystemLib {
    system_lib("libEGL.so").expect("libEGL.so is a system library")
}

/// The host libEGL function `name` (or a GLES or extension function, through
/// `eglGetProcAddress`), as type `F`.
pub(super) fn host<F: Copy>(name: &CStr) -> Option<F> {
    let a = host_symbol(egl_lib(), name.to_bytes())
        .or_else(|| extension(egl_lib(), name.to_bytes()))?;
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

/// # Safety
/// EGL's `eglGetConfigAttrib` contract.
unsafe extern "C" fn get_config_attrib(
    dpy: Dpy,
    config: *mut c_void,
    attr: i32,
    value: *mut i32,
) -> B {
    if attr == RECORDABLE_ANDROID && !value.is_null() {
        // Every config is recordable (as `eglChooseConfig` takes it); the host rejects it.
        // SAFETY: per the contract.
        unsafe { *value = 1 };
        return 1;
    }
    type F = unsafe extern "C" fn(Dpy, *mut c_void, i32, *mut i32) -> B;
    let Some(f) = host::<F>(c"eglGetConfigAttrib") else {
        return fail(NOT_INITIALIZED);
    };
    // SAFETY: forwarding the app's arguments.
    let ok = unsafe { f(dpy, config, attr, value) };
    if ok != 0
        && let Some(p) = platform()
    {
        // SAFETY: EGL just wrote the value.
        unsafe { *value = (p.egl_config_value)(dpy, attr, *value) };
    }
    ok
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

/// `eglCreateContext`: the driver's; window surfaces are told of the new context.
unsafe extern "C" fn create_context(
    dpy: Dpy,
    config: usize,
    share: usize,
    attrs: *const i32,
) -> usize {
    type F = unsafe extern "C" fn(Dpy, usize, usize, *const i32) -> usize;
    let Some(f) = host::<F>(c"eglCreateContext") else {
        return fail(NOT_INITIALIZED);
    };
    // SAFETY: forwarding the app's arguments.
    let ctx = unsafe { f(dpy, config, share, attrs) };
    if let Some(p) = platform() {
        (p.egl_context_made)(ctx);
    }
    ctx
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
    if let Some(a) = lookup(n.to_bytes()).or_else(|| super::gles::lookup(n.to_bytes())) {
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

/// `eglGetNativeClientBufferANDROID`: the client buffer is the `AHardwareBuffer*` itself.
extern "C" fn native_client_buffer(buffer: *const c_void) -> usize {
    if buffer.is_null() {
        return fail(BAD_PARAMETER);
    }
    buffer as usize
}

/// An image of an `AHardwareBuffer` (`EGL_NATIVE_BUFFER_ANDROID`), `EGL_NO_IMAGE` with
/// `EGL_BAD_PARAMETER` if it has no GL form.
///
/// # Safety
/// `buffer` is null or a client buffer from [`native_client_buffer`].
unsafe fn native_image(dpy: Dpy, buffer: *mut c_void) -> usize {
    // SAFETY: per the contract.
    match unsafe { hardware_buffer::create_image(dpy, buffer) } {
        0 => fail(BAD_PARAMETER),
        image => image,
    }
}

unsafe extern "C" fn create_image_khr(
    dpy: Dpy,
    ctx: usize,
    target: u32,
    buffer: *mut c_void,
    attrs: *const i32,
) -> usize {
    if target == NATIVE_BUFFER_ANDROID {
        // SAFETY: the app's client buffer for this target.
        return unsafe { native_image(dpy, buffer) };
    }
    type F = unsafe extern "C" fn(Dpy, usize, u32, *mut c_void, *const i32) -> usize;
    match host::<F>(c"eglCreateImageKHR") {
        // SAFETY: forwarding the app's arguments.
        Some(f) => unsafe { f(dpy, ctx, target, buffer, attrs) },
        None => fail(BAD_PARAMETER),
    }
}

unsafe extern "C" fn create_image(
    dpy: Dpy,
    ctx: usize,
    target: u32,
    buffer: *mut c_void,
    attrs: *const isize,
) -> usize {
    if target == NATIVE_BUFFER_ANDROID {
        // SAFETY: the app's client buffer for this target.
        return unsafe { native_image(dpy, buffer) };
    }
    type F = unsafe extern "C" fn(Dpy, usize, u32, *mut c_void, *const isize) -> usize;
    match host::<F>(c"eglCreateImage") {
        // SAFETY: forwarding the app's arguments.
        Some(f) => unsafe { f(dpy, ctx, target, buffer, attrs) },
        None => fail(BAD_PARAMETER),
    }
}

unsafe extern "C" fn destroy_image(dpy: Dpy, image: usize) -> B {
    type F = unsafe extern "C" fn(Dpy, usize) -> B;
    let Some(f) = host::<F>(c"eglDestroyImageKHR").or_else(|| host::<F>(c"eglDestroyImage")) else {
        return fail(NOT_INITIALIZED);
    };
    // SAFETY: forwarding the app's arguments.
    let ok = unsafe { f(dpy, image) };
    if ok != 0 {
        hardware_buffer::image_destroyed(image);
    }
    ok
}

/// `eglQueryString`; a display's `EGL_EXTENSIONS` also lists [`NATIVE_BUFFER_EXTENSIONS`]
/// (and lacks [`CONFIGLESS`] on a [`software_wayland`] display).
unsafe extern "C" fn query_string(dpy: Dpy, name: i32) -> *const c_char {
    type F = unsafe extern "C" fn(Dpy, i32) -> *const c_char;
    let Some(f) = host::<F>(c"eglQueryString") else {
        return fail::<usize>(NOT_INITIALIZED) as *const c_char;
    };
    // SAFETY: forwarding the app's arguments.
    let s = unsafe { f(dpy, name) };
    if s.is_null() || name != EXTENSIONS || dpy == 0 {
        return s;
    }
    // One string per display, kept for the process (EGL's strings live as long as it).
    static WITH_OURS: Mutex<Vec<(Dpy, CString)>> = Mutex::new(Vec::new());
    let mut all = WITH_OURS.lock().unwrap_or_else(PoisonError::into_inner);
    if let Some((_, ours)) = all.iter().find(|(d, _)| *d == dpy) {
        return ours.as_ptr();
    }
    // SAFETY: a NUL-terminated string from libEGL.
    let host = unsafe { CStr::from_ptr(s) }.to_string_lossy();
    let hide = software_wayland(dpy);
    let mut ours = String::with_capacity(host.len() + NATIVE_BUFFER_EXTENSIONS.len() + 1);
    for e in host.split_ascii_whitespace() {
        if !(hide && CONFIGLESS.contains(&e)) {
            ours.push_str(e);
            ours.push(' ');
        }
    }
    ours.push_str(NATIVE_BUFFER_EXTENSIONS);
    let ours = CString::new(ours).unwrap_or_default();
    let p = ours.as_ptr();
    all.push((dpy, ours));
    p
}

/// Context-without-config extensions that [`software_wayland`] displays don't offer.
const CONFIGLESS: [&str; 2] = ["EGL_KHR_no_config_context", "EGL_MESA_configless_context"];

/// `dpy` is the app's Wayland display and Mesa renders it in software (its device is
/// `EGL_MESA_device_software`). There a context made without a config (single-buffered) that
/// flushes a pbuffer crashes Mesa (26.2: the front-buffer flush reaches
/// `dri2_wl_swrast_put_image`, which writes to a back buffer pbuffers never get; GPU drivers
/// and Mesa's surfaceless platform are fine). Without [`CONFIGLESS`] apps pick a config, whose
/// double-buffered context skips that flush, as TikTok's AnimaX does.
fn software_wayland(dpy: Dpy) -> bool {
    const DEVICE_EXT: i32 = 0x322C;
    let Some(p) = platform() else {
        return false;
    };
    if dpy != (p.egl_default_display)() || (p.wl_display)() == 0 {
        return false;
    }
    type QueryDisplay = unsafe extern "C" fn(Dpy, i32, *mut usize) -> B;
    type QueryDevice = unsafe extern "C" fn(usize, i32) -> *const c_char;
    let (Some(display_attrib), Some(device_string)) = (
        host::<QueryDisplay>(c"eglQueryDisplayAttribEXT"),
        host::<QueryDevice>(c"eglQueryDeviceStringEXT"),
    ) else {
        return false;
    };
    let mut device = 0;
    // SAFETY: an initialized display (it answered EGL_EXTENSIONS); `device` is writable.
    if unsafe { display_attrib(dpy, DEVICE_EXT, &mut device) } == 0 || device == 0 {
        // Clears the driver's error, which the app didn't cause.
        if let Some(f) = host::<unsafe extern "C" fn() -> i32>(c"eglGetError") {
            // SAFETY: no preconditions.
            unsafe { f() };
        }
        return false;
    }
    // SAFETY: the display's device.
    let ext = unsafe { device_string(device, EXTENSIONS) };
    // SAFETY: a NUL-terminated string from libEGL.
    !ext.is_null()
        && unsafe { CStr::from_ptr(ext) }
            .to_bytes()
            .split(|&b| b == b' ')
            .any(|e| e == b"EGL_MESA_device_software")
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
