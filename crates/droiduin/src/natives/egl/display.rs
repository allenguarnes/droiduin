//! The host libEGL (loaded at runtime) and the app's default display: Wayland on
//! Droiduin's own connection, else headless, where configs are chosen for pbuffers. See
//! the parent module.

use std::{
    ffi::{CStr, c_char, c_void},
    sync::{LazyLock, OnceLock},
};

use wayland_client::Connection;

use super::{
    B, Dpy, EXTENSIONS, Handle, NONE, NOT_INITIALIZED, PBUFFER_BIT, PLATFORM_DEVICE_EXT,
    PLATFORM_SURFACELESS_MESA, PLATFORM_WAYLAND_KHR, RECORDABLE_ANDROID, SURFACE_TYPE,
    TRACK_REFERENCES_KHR, WINDOW_BIT, window::fail,
};

macro_rules! egl_fns {
    ($($name:ident: fn($($arg:ty),*) -> $ret:ty;)*) => {
        /// The host libEGL entry points the app API needs.
        #[allow(non_snake_case)]
        pub(super) struct Fns {
            $(pub(super) $name: unsafe extern "C" fn($($arg),*) -> $ret,)*
            /// Kept loaded for the process lifetime.
            _lib: libloading::Library,
        }

        impl Fns {
            fn load() -> Result<Fns, String> {
                // SAFETY: the system libEGL; its initializers have no preconditions.
                let lib = unsafe { libloading::Library::new("libEGL.so.1") }
                    .map_err(|e| e.to_string())?;
                // SAFETY: each symbol is the EGL 1.5 function of that name and signature.
                unsafe {
                    Ok(Fns {
                        $($name: *lib
                            .get(concat!(stringify!($name), "\0").as_bytes())
                            .map_err(|e| e.to_string())?,)*
                        _lib: lib,
                    })
                }
            }
        }
    };
}

egl_fns! {
    eglGetError: fn() -> i32;
    eglGetDisplay: fn(*mut c_void) -> Dpy;
    eglGetPlatformDisplay: fn(u32, *mut c_void, *const isize) -> Dpy;
    eglInitialize: fn(Dpy, *mut i32, *mut i32) -> B;
    eglTerminate: fn(Dpy) -> B;
    eglQueryString: fn(Dpy, i32) -> *const c_char;
    eglGetConfigs: fn(Dpy, *mut Handle, i32, *mut i32) -> B;
    eglChooseConfig: fn(Dpy, *const i32, *mut Handle, i32, *mut i32) -> B;
    eglGetConfigAttrib: fn(Dpy, Handle, i32, *mut i32) -> B;
    eglCreateWindowSurface: fn(Dpy, Handle, *mut c_void, *const i32) -> Handle;
    eglCreatePbufferSurface: fn(Dpy, Handle, *const i32) -> Handle;
    eglDestroySurface: fn(Dpy, Handle) -> B;
    eglQuerySurface: fn(Dpy, Handle, i32, *mut i32) -> B;
    eglBindAPI: fn(u32) -> B;
    eglQueryAPI: fn() -> u32;
    eglWaitClient: fn() -> B;
    eglReleaseThread: fn() -> B;
    eglSurfaceAttrib: fn(Dpy, Handle, i32, i32) -> B;
    eglSwapInterval: fn(Dpy, i32) -> B;
    eglCreateContext: fn(Dpy, Handle, Handle, *const i32) -> Handle;
    eglDestroyContext: fn(Dpy, Handle) -> B;
    eglMakeCurrent: fn(Dpy, Handle, Handle, Handle) -> B;
    eglGetCurrentContext: fn() -> Handle;
    eglGetCurrentSurface: fn(i32) -> Handle;
    eglGetCurrentDisplay: fn() -> Dpy;
    eglQueryContext: fn(Dpy, Handle, i32, *mut i32) -> B;
    eglWaitGL: fn() -> B;
    eglWaitNative: fn(i32) -> B;
    eglSwapBuffers: fn(Dpy, Handle) -> B;
    eglGetProcAddress: fn(*const c_char) -> *mut c_void;
}

// SAFETY: plain function pointers into a library that stays loaded.
unsafe impl Send for Fns {}
// SAFETY: as above; EGL entry points are thread-safe.
unsafe impl Sync for Fns {}

static FNS: LazyLock<Result<Fns, String>> = LazyLock::new(|| {
    Fns::load().inspect_err(|e| eprintln!("W/droiduin: no host libEGL ({e}); EGL calls fail"))
});

/// The host libEGL, if it loaded.
pub(super) fn fns() -> Option<&'static Fns> {
    FNS.as_ref().ok()
}

/// `eglGetProcAddress` of the host libEGL (GLES entry points, extensions).
pub(in crate::natives) fn proc_address(name: &CStr) -> *mut c_void {
    match fns() {
        // SAFETY: a NUL-terminated name; the call has no other preconditions.
        Some(f) => unsafe { (f.eglGetProcAddress)(name.as_ptr()) },
        None => std::ptr::null_mut(),
    }
}

/// Droiduin's display connection, for the app's Wayland EGL display.
static CONNECTION: OnceLock<Connection> = OnceLock::new();

/// Called once the main thread connects to the compositor.
pub(in crate::natives) fn set_connection(conn: Connection) {
    let _ = CONNECTION.set(conn);
}

/// Droiduin's `wl_display*`, or 0 when headless (the NDK shim's Vulkan surfaces).
pub(in crate::natives) fn wayland_display() -> usize {
    CONNECTION
        .get()
        .map_or(0, |c| c.backend().display_ptr() as usize)
}

#[derive(Clone, Copy, PartialEq)]
pub(super) enum Kind {
    Wayland { tracked: bool },
    Headless,
}

/// The app's default display, picked on first use.
#[derive(Clone, Copy)]
struct AppDisplay {
    dpy: usize,
    kind: Kind,
}

static APP_DISPLAY: OnceLock<Option<AppDisplay>> = OnceLock::new();

fn app_display() -> Option<AppDisplay> {
    *APP_DISPLAY.get_or_init(|| {
        let f = fns()?;
        let made = open_display(f);
        match made {
            Some(d) => eprintln!(
                "I/droiduin: app EGL display: {}",
                match d.kind {
                    Kind::Wayland { tracked: true } => "Wayland (reference-tracked)",
                    Kind::Wayland { tracked: false } => "Wayland (shared)",
                    Kind::Headless => "headless",
                }
            ),
            None => eprintln!("W/droiduin: no app EGL display"),
        }
        made
    })
}

fn open_display(f: &Fns) -> Option<AppDisplay> {
    // SAFETY: EGL_NO_DISPLAY query of the client extensions.
    let client = unsafe { (f.eglQueryString)(std::ptr::null_mut(), EXTENSIONS) };
    let client = if client.is_null() {
        ""
    } else {
        // SAFETY: a NUL-terminated string owned by libEGL.
        unsafe { CStr::from_ptr(client) }.to_str().unwrap_or("")
    };
    let has = |ext: &str| client.split(' ').any(|e| e == ext);
    let platform = |p: u32, native: *mut c_void, attrs: &[isize]| -> Option<usize> {
        // SAFETY: `attrs` is NONE-terminated; `native` is valid for platform `p`.
        let d = unsafe { (f.eglGetPlatformDisplay)(p, native, attrs.as_ptr()) };
        (!d.is_null()).then_some(d as usize)
    };
    if let Some(conn) = CONNECTION.get() {
        let wl = conn.backend().display_ptr().cast::<c_void>();
        let tracked = has("EGL_KHR_display_reference");
        let attrs: &[isize] = if tracked {
            &[TRACK_REFERENCES_KHR, 1, NONE as isize]
        } else {
            &[NONE as isize]
        };
        if let Some(dpy) = platform(PLATFORM_WAYLAND_KHR, wl, attrs) {
            return Some(AppDisplay {
                dpy,
                kind: Kind::Wayland { tracked },
            });
        }
    }
    let headless = |dpy| AppDisplay {
        dpy,
        kind: Kind::Headless,
    };
    let surfaceless = has("EGL_MESA_platform_surfaceless")
        .then(|| {
            platform(
                PLATFORM_SURFACELESS_MESA,
                std::ptr::null_mut(),
                &[NONE as isize],
            )
        })
        .flatten();
    let devices = if has("EGL_EXT_platform_device") {
        devices()
    } else {
        Vec::new()
    };
    // Mesa's surfaceless display is the GPU where Mesa drives it. Beside another vendor's GPU
    // it renders in software: a device of that GPU is the display then, so a process that
    // only draws for another one (a browser's GPU process) is accelerated too.
    if let Some(dpy) = surfaceless {
        let keep = std::env::var_os("LIBGL_ALWAYS_SOFTWARE").is_some()
            || !initialized_software(f, dpy as Dpy);
        if keep {
            return Some(headless(dpy));
        }
        for &device in devices.iter().filter(|&&d| !software_device(d)) {
            if let Some(dpy) = platform(PLATFORM_DEVICE_EXT, device, &[NONE as isize])
                // SAFETY: a display just made; the versions are not wanted.
                && unsafe {
                    (f.eglInitialize)(dpy as Dpy, std::ptr::null_mut(), std::ptr::null_mut())
                } != 0
            {
                // SAFETY: the surfaceless display is used by nothing.
                unsafe { (f.eglTerminate)(surfaceless.unwrap_or(0) as Dpy) };
                return Some(headless(dpy));
            }
        }
        return Some(headless(dpy));
    }
    if let Some(&device) = devices.first()
        && let Some(dpy) = platform(PLATFORM_DEVICE_EXT, device, &[NONE as isize])
    {
        return Some(headless(dpy));
    }
    // SAFETY: EGL_DEFAULT_DISPLAY.
    let d = unsafe { (f.eglGetDisplay)(std::ptr::null_mut()) };
    (!d.is_null()).then(|| headless(d as usize))
}

/// The EGL devices (EGL_EXT_device_enumeration), none without the extension.
fn devices() -> Vec<*mut c_void> {
    type QueryDevices = unsafe extern "C" fn(i32, *mut *mut c_void, *mut i32) -> B;
    let q = proc_address(c"eglQueryDevicesEXT");
    if q.is_null() {
        return Vec::new();
    }
    // SAFETY: `eglQueryDevicesEXT` has this signature.
    let q: QueryDevices = unsafe { std::mem::transmute(q) };
    let mut devices = vec![std::ptr::null_mut(); 16];
    let mut n = 0;
    // SAFETY: room for `devices.len()` devices.
    if unsafe { q(devices.len() as i32, devices.as_mut_ptr(), &mut n) } == 0 {
        n = 0;
    }
    devices.truncate(n.clamp(0, devices.len() as i32) as usize);
    devices
}

/// `EGL_DEVICE_EXT` (EGL_EXT_device_query).
const DEVICE_EXT: i32 = 0x322C;

/// Whether EGL device `device` renders in software (`EGL_MESA_device_software`).
fn software_device(device: *mut c_void) -> bool {
    type QueryDevice = unsafe extern "C" fn(*mut c_void, i32) -> *const c_char;
    let q = proc_address(c"eglQueryDeviceStringEXT");
    if q.is_null() || device.is_null() {
        return false;
    }
    // SAFETY: `eglQueryDeviceStringEXT` has this signature; the device is the driver's.
    let ext = unsafe { std::mem::transmute::<*mut c_void, QueryDevice>(q)(device, EXTENSIONS) };
    listed(ext, b"EGL_MESA_device_software")
}

/// Initializes `dpy` and says whether it renders in software; false when that can't be told.
fn initialized_software(f: &Fns, dpy: Dpy) -> bool {
    type QueryDisplay = unsafe extern "C" fn(Dpy, i32, *mut usize) -> B;
    let q = proc_address(c"eglQueryDisplayAttribEXT");
    if q.is_null() {
        return false;
    }
    let mut device = 0;
    // SAFETY: `eglQueryDisplayAttribEXT` has this signature; `device` is writable, and an
    // app's own `eglInitialize` of the display finds it initialized.
    let known = unsafe {
        (f.eglInitialize)(dpy, std::ptr::null_mut(), std::ptr::null_mut()) != 0
            && std::mem::transmute::<*mut c_void, QueryDisplay>(q)(dpy, DEVICE_EXT, &mut device)
                != 0
    };
    if !known {
        // Clears the driver's error, which the app didn't cause.
        // SAFETY: no preconditions.
        unsafe { (f.eglGetError)() };
        return false;
    }
    software_device(device as *mut c_void)
}

/// Whether the space-separated extension string `list` (null: empty) names `ext`.
fn listed(list: *const c_char, ext: &[u8]) -> bool {
    // SAFETY: a NUL-terminated string owned by libEGL.
    !list.is_null()
        && unsafe { CStr::from_ptr(list) }
            .to_bytes()
            .split(|&b| b == b' ')
            .any(|e| e == ext)
}

/// Whether initialized display `dpy` offers EGL extension `ext`.
pub(super) fn has_extension(f: &Fns, dpy: Dpy, ext: &[u8]) -> bool {
    // SAFETY: an initialized display's extension string.
    listed(unsafe { (f.eglQueryString)(dpy, EXTENSIONS) }, ext)
}

pub(super) fn kind_of(dpy: Dpy) -> Option<Kind> {
    APP_DISPLAY
        .get()
        .copied()
        .flatten()
        .filter(|d| d.dpy == dpy as usize)
        .map(|d| d.kind)
}

/// The app's `EGL_DEFAULT_DISPLAY` (0 if none). For the NDK shim too.
pub(in crate::natives) fn default_display() -> usize {
    app_display().map_or(0, |d| d.dpy)
}

/// `eglTerminate`, keeping a shared display initialized. For the NDK shim too.
pub(in crate::natives) fn terminate_display(dpy: usize) -> B {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    if kind_of(dpy as Dpy) == Some(Kind::Wayland { tracked: false }) {
        // Possibly the UI renderer's display too: keep it initialized.
        return 1;
    }
    // SAFETY: plain EGL call; the driver validates the display.
    unsafe { (f.eglTerminate)(dpy as Dpy) }
}

/// Adjusts `eglChooseConfig` attributes (`EGL_NONE`-terminated) for `dpy`. For the NDK
/// shim too.
pub(in crate::natives) fn config_attribs(dpy: usize, attrs: &mut Vec<i32>) {
    drop_recordable(attrs);
    if kind_of(dpy as Dpy) == Some(Kind::Headless) {
        pbuffer_configs(attrs);
    }
}

/// What `eglGetConfigAttrib` of `dpy` answers for `attr`, given the host's `value`: headless,
/// a pbuffer config takes windows too (as [`config_attribs`] finds it for one), which code
/// that reads every config itself needs to see (ANGLE, in Chromium). For the NDK shim too.
pub(in crate::natives) fn config_value(dpy: usize, attr: i32, value: i32) -> i32 {
    if attr == SURFACE_TYPE && kind_of(dpy as Dpy) == Some(Kind::Headless) {
        window_type(value)
    } else {
        value
    }
}

fn window_type(surface_type: i32) -> i32 {
    if surface_type & PBUFFER_BIT != 0 {
        surface_type | WINDOW_BIT
    } else {
        surface_type
    }
}

/// Drops `EGL_RECORDABLE_ANDROID`, which desktop drivers reject: every config can feed a
/// MediaCodec input Surface here, since its frames are read back.
fn drop_recordable(attrs: &mut Vec<i32>) {
    let end = attrs.len() - 1;
    if let Some(i) = (0..end)
        .step_by(2)
        .find(|&i| attrs[i] == RECORDABLE_ANDROID)
    {
        attrs.drain(i..i + 2);
    }
}

/// Headless: asks for pbuffer configs where the app asked for window ones (the default),
/// since window surfaces become pbuffers there.
fn pbuffer_configs(attrs: &mut Vec<i32>) {
    let end = attrs.len() - 1;
    match (0..end).step_by(2).find(|&i| attrs[i] == SURFACE_TYPE) {
        Some(i) => {
            let v = attrs[i + 1];
            if v != -1 && v & WINDOW_BIT != 0 {
                attrs[i + 1] = (v & !WINDOW_BIT) | PBUFFER_BIT;
            }
        }
        None => attrs
            .splice(end..end, [SURFACE_TYPE, PBUFFER_BIT])
            .for_each(drop),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn recordable_is_dropped() {
        let mut a = vec![0x3024, 8, RECORDABLE_ANDROID, 1, NONE];
        drop_recordable(&mut a);
        assert_eq!(a, [0x3024, 8, NONE]);
        let mut a = vec![0x3024, RECORDABLE_ANDROID, NONE];
        drop_recordable(&mut a);
        assert_eq!(a, [0x3024, RECORDABLE_ANDROID, NONE], "a value, not a key");
    }

    #[test]
    fn headless_configs_ask_for_pbuffers() {
        let mut a = vec![0x3024, 8, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [0x3024, 8, SURFACE_TYPE, PBUFFER_BIT, NONE]);
        assert_eq!(
            window_type(PBUFFER_BIT | 0x400),
            PBUFFER_BIT | WINDOW_BIT | 0x400
        );
        assert_eq!(window_type(0x400), 0x400);
        let mut a = vec![SURFACE_TYPE, WINDOW_BIT | 0x400, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [SURFACE_TYPE, PBUFFER_BIT | 0x400, NONE]);
        let mut a = vec![SURFACE_TYPE, PBUFFER_BIT, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [SURFACE_TYPE, PBUFFER_BIT, NONE]);
    }
}
