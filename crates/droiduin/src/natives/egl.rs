//! `android.opengl.EGL14` natives: the app's EGL goes straight to the host `libEGL` (Mesa,
//! NVIDIA), loaded at runtime. Handles cross JNI as plain `long`s; the Java side wraps them.
//!
//! The app's display (`eglGetDisplay(EGL_DEFAULT_DISPLAY)`) is, in order:
//! 1. `EGL_PLATFORM_WAYLAND_KHR` on Droiduin's own `wl_display` connection, so window surfaces
//!    can live on SurfaceView subsurfaces of the same client. With `EGL_KHR_display_reference`
//!    it is a reference-tracked display of its own, separate from the UI renderer's; without
//!    it, the driver may hand back the renderer's display, so `eglTerminate` becomes a no-op.
//! 2. headless (no display connection): `EGL_PLATFORM_SURFACELESS_MESA`, then the first
//!    `EGL_PLATFORM_DEVICE_EXT` device, then the driver's default display. There, configs are
//!    chosen for pbuffers instead of windows, and a window surface is a pbuffer of the
//!    Surface's size, so apps that render to a SurfaceView run unchanged and can read their
//!    pixels back.
//!
//! Window surfaces on a subsurface use its `wl_egl_window`; the driver commits the surface in
//! `eglSwapBuffers`. Swap pacing is ours: the driver's swap interval is set to 0 and
//! [`Subsurface::before_swap`] waits for the previous frame callback when the app's interval
//! is above 0, so the frame wait runs on our queue, which wakes the main Looper whenever it
//! reads the socket (the driver's own wait would leave main-thread events queued unseen).
//!
//! A SurfaceTexture's surface (TextureView) is headless whatever the display: a window surface
//! on it is a pbuffer, and each swap reads the frame back into the surface's memory
//! ([`read_back`]) and calls `SurfaceTexture.onNativeFrame` so the consumer redraws. The copy
//! goes through the CPU: the UI renderer has its own GPU context (often Vulkan), and sharing
//! the texture (dmabuf export/import) is not done.
//!
//! Native code's `libEGL` (the NDK shim, `crate::ndk`) reaches the same display, window
//! surfaces, swap pacing and errors through the plain functions marked "for the NDK shim".
//!
//! Errors: failures detected here (a released Surface, no libEGL) are reported through a
//! per-thread pending error that `eglGetError` returns first, as the driver's would be.
//!
//! Spec: EGL 1.5, EGL_KHR_platform_wayland, EGL_MESA_platform_surfaceless,
//! EGL_EXT_platform_device, EGL_KHR_display_reference.

use std::{
    cell::Cell,
    collections::HashMap,
    ffi::{CStr, c_char, c_void},
    sync::{Arc, LazyLock, Mutex, OnceLock},
    time::{Duration, Instant},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JIntArray, JLongArray},
    sys::{jboolean, jint, jlong, jstring},
};
use wayland_client::Connection;

use super::surface::subsurface;
use crate::display::Subsurface;

const CLASS: &str = "android/opengl/EGL14";

type Dpy = *mut c_void;
type Handle = *mut c_void;
type B = u32;

// EGL enums.
const NONE: i32 = 0x3038;
const SUCCESS: i32 = 0x3000;
const NOT_INITIALIZED: i32 = 0x3001;
const BAD_NATIVE_WINDOW: i32 = 0x300B;
const BAD_SURFACE: i32 = 0x300D;
const SURFACE_TYPE: i32 = 0x3033;
const WIDTH: i32 = 0x3057;
const HEIGHT: i32 = 0x3056;
const DRAW: i32 = 0x3059;
const WINDOW_BIT: i32 = 0x0004;
const PBUFFER_BIT: i32 = 0x0001;
const EXTENSIONS: i32 = 0x3055;
const PLATFORM_WAYLAND_KHR: u32 = 0x31D8;
const PLATFORM_SURFACELESS_MESA: u32 = 0x31DD;
const PLATFORM_DEVICE_EXT: u32 = 0x313F;
const TRACK_REFERENCES_KHR: isize = 0x3352;

/// Pacing of headless window surfaces (pbuffers) at a swap interval above 0.
const HEADLESS_FRAME: Duration = Duration::from_micros(16_667);

macro_rules! egl_fns {
    ($($name:ident: fn($($arg:ty),*) -> $ret:ty;)*) => {
        /// The host libEGL entry points the app API needs.
        #[allow(non_snake_case)]
        struct Fns {
            $($name: unsafe extern "C" fn($($arg),*) -> $ret,)*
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
fn fns() -> Option<&'static Fns> {
    FNS.as_ref().ok()
}

/// `eglGetProcAddress` of the host libEGL (GLES entry points, extensions).
pub(super) fn proc_address(name: &CStr) -> *mut c_void {
    match fns() {
        // SAFETY: a NUL-terminated name; the call has no other preconditions.
        Some(f) => unsafe { (f.eglGetProcAddress)(name.as_ptr()) },
        None => std::ptr::null_mut(),
    }
}

/// Droiduin's display connection, for the app's Wayland EGL display.
static CONNECTION: OnceLock<Connection> = OnceLock::new();

/// Called once the main thread connects to the compositor.
pub(super) fn set_connection(conn: Connection) {
    let _ = CONNECTION.set(conn);
}

#[derive(Clone, Copy, PartialEq)]
enum Kind {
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
    if has("EGL_MESA_platform_surfaceless")
        && let Some(dpy) = platform(
            PLATFORM_SURFACELESS_MESA,
            std::ptr::null_mut(),
            &[NONE as isize],
        )
    {
        return Some(headless(dpy));
    }
    if has("EGL_EXT_platform_device") {
        type QueryDevices = unsafe extern "C" fn(i32, *mut *mut c_void, *mut i32) -> B;
        let q = proc_address(c"eglQueryDevicesEXT");
        if !q.is_null() {
            // SAFETY: `eglQueryDevicesEXT` has this signature (EGL_EXT_device_enumeration).
            let q: QueryDevices = unsafe { std::mem::transmute(q) };
            let mut dev = std::ptr::null_mut();
            let mut n = 0;
            // SAFETY: room for one device.
            if unsafe { q(1, &mut dev, &mut n) } != 0
                && n > 0
                && let Some(dpy) = platform(PLATFORM_DEVICE_EXT, dev, &[NONE as isize])
            {
                return Some(headless(dpy));
            }
        }
    }
    // SAFETY: EGL_DEFAULT_DISPLAY.
    let d = unsafe { (f.eglGetDisplay)(std::ptr::null_mut()) };
    (!d.is_null()).then(|| headless(d as usize))
}

fn kind_of(dpy: Dpy) -> Option<Kind> {
    APP_DISPLAY
        .get()
        .copied()
        .flatten()
        .filter(|d| d.dpy == dpy as usize)
        .map(|d| d.kind)
}

/// A window surface the app made on a SurfaceView's Surface.
struct Window {
    sub: Arc<Subsurface>,
    /// The app's swap interval (the driver's is 0).
    interval: i32,
    driver_interval_zeroed: bool,
    /// Backed by a pbuffer (headless).
    pbuffer: bool,
    /// A SurfaceTexture's surface: swaps read the frame back.
    texture: bool,
    last_swap: Option<Instant>,
}

static WINDOWS: LazyLock<Mutex<HashMap<usize, Window>>> = LazyLock::new(Mutex::default);

fn windows() -> std::sync::MutexGuard<'static, HashMap<usize, Window>> {
    WINDOWS.lock().unwrap_or_else(|e| e.into_inner())
}

thread_local! {
    /// An error found here, returned by the next `eglGetError` on this thread.
    static PENDING: Cell<i32> = const { Cell::new(SUCCESS) };
}

fn fail<T: Default>(error: i32) -> T {
    PENDING.set(error);
    T::default()
}

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let n = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            n("nGetError", "()I", get_error as *mut c_void),
            n("nGetDisplay", "(J)J", get_display as *mut c_void),
            n("nInitialize", "(J[I)Z", initialize as *mut c_void),
            n("nTerminate", "(J)Z", terminate as *mut c_void),
            n(
                "nQueryString",
                "(JI)Ljava/lang/String;",
                query_string as *mut c_void,
            ),
            n("nGetConfigs", "(J[JI[I)Z", get_configs as *mut c_void),
            n(
                "nChooseConfig",
                "(J[II[JI[I)Z",
                choose_config as *mut c_void,
            ),
            n(
                "nGetConfigAttrib",
                "(JJI[I)Z",
                get_config_attrib as *mut c_void,
            ),
            n(
                "nCreateWindowSurface",
                "(JJJ[II)J",
                create_window_surface as *mut c_void,
            ),
            n(
                "nCreatePbufferSurface",
                "(JJ[II)J",
                create_pbuffer_surface as *mut c_void,
            ),
            n("nDestroySurface", "(JJ)Z", destroy_surface as *mut c_void),
            n("nQuerySurface", "(JJI[I)Z", query_surface as *mut c_void),
            n("nBindAPI", "(I)Z", bind_api as *mut c_void),
            n("nQueryAPI", "()I", query_api as *mut c_void),
            n("nWaitClient", "()Z", wait_client as *mut c_void),
            n("nReleaseThread", "()Z", release_thread as *mut c_void),
            n("nSurfaceAttrib", "(JJII)Z", surface_attrib as *mut c_void),
            n("nSwapInterval", "(JI)Z", swap_interval as *mut c_void),
            n("nCreateContext", "(JJJ[II)J", create_context as *mut c_void),
            n("nDestroyContext", "(JJ)Z", destroy_context as *mut c_void),
            n("nMakeCurrent", "(JJJJ)Z", make_current as *mut c_void),
            n("nGetCurrentContext", "()J", current_context as *mut c_void),
            n("nGetCurrentSurface", "(I)J", current_surface as *mut c_void),
            n("nGetCurrentDisplay", "()J", current_display as *mut c_void),
            n("nQueryContext", "(JJI[I)Z", query_context as *mut c_void),
            n("nWaitGL", "()Z", wait_gl as *mut c_void),
            n("nWaitNative", "(I)Z", wait_native as *mut c_void),
            n("nSwapBuffers", "(JJ)Z", swap_buffers as *mut c_void),
        ],
    )
}

fn p(h: jlong) -> *mut c_void {
    h as usize as *mut c_void
}

fn j(h: *mut c_void) -> jlong {
    h as usize as jlong
}

fn z(b: B) -> jboolean {
    (b != 0).into()
}

/// The `EGL_NONE`-terminated attribute list at `offset` of `list` (null: an empty list).
/// Throws IllegalArgumentException for a bad offset or a list without `EGL_NONE`.
fn attribs(env: &mut JNIEnv, list: &JIntArray, offset: jint) -> Option<Vec<i32>> {
    if list.is_null() {
        return Some(vec![NONE]);
    }
    let len = env.get_array_length(list).unwrap_or(0);
    if offset < 0 || offset > len {
        let _ = env.throw_new("java/lang/IllegalArgumentException", "offset out of range");
        return None;
    }
    let mut v = vec![0; (len - offset) as usize];
    env.get_int_array_region(list, offset, &mut v).ok()?;
    match v.iter().step_by(2).position(|&a| a == NONE) {
        Some(i) => {
            v.truncate(i * 2 + 1);
            Some(v)
        }
        None => {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "attrib_list must contain EGL_NONE!",
            );
            None
        }
    }
}

/// Writes `values` to the start of `out` (ignored when null or too short).
fn put_ints(env: &mut JNIEnv, out: &JIntArray, values: &[i32]) {
    if !out.is_null() {
        let _ = env.set_int_array_region(out, 0, values);
    }
}

extern "system" fn get_error(_: JNIEnv, _: JClass) -> jint {
    take_error()
}

/// `eglGetError`: an error found here first, else the driver's. For the NDK shim too.
pub(super) fn take_error() -> i32 {
    let pending = PENDING.replace(SUCCESS);
    if pending != SUCCESS {
        return pending;
    }
    match fns() {
        // SAFETY: no preconditions.
        Some(f) => unsafe { (f.eglGetError)() },
        None => NOT_INITIALIZED,
    }
}

extern "system" fn get_display(_: JNIEnv, _: JClass, native: jlong) -> jlong {
    if native == 0 {
        return default_display() as jlong;
    }
    match fns() {
        // SAFETY: the app passes a native display of the default platform.
        Some(f) => j(unsafe { (f.eglGetDisplay)(p(native)) }),
        None => 0,
    }
}

/// The app's `EGL_DEFAULT_DISPLAY` (0 if none). For the NDK shim too.
pub(super) fn default_display() -> usize {
    app_display().map_or(0, |d| d.dpy)
}

extern "system" fn initialize(mut env: JNIEnv, _: JClass, dpy: jlong, out: JIntArray) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let (mut major, mut minor) = (0, 0);
    // SAFETY: two out-params on the stack.
    let ok = unsafe { (f.eglInitialize)(p(dpy), &mut major, &mut minor) };
    if ok != 0 {
        put_ints(&mut env, &out, &[major, minor]);
    }
    z(ok)
}

extern "system" fn terminate(_: JNIEnv, _: JClass, dpy: jlong) -> jboolean {
    z(terminate_display(dpy as usize))
}

/// `eglTerminate`, keeping a shared display initialized. For the NDK shim too.
pub(super) fn terminate_display(dpy: usize) -> B {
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

extern "system" fn query_string(env: JNIEnv, _: JClass, dpy: jlong, name: jint) -> jstring {
    let Some(f) = fns() else {
        PENDING.set(NOT_INITIALIZED);
        return std::ptr::null_mut();
    };
    // SAFETY: plain EGL call; the result is a static string or null.
    let s = unsafe { (f.eglQueryString)(p(dpy), name) };
    if s.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: a NUL-terminated string owned by libEGL.
    let s = unsafe { CStr::from_ptr(s) }.to_string_lossy();
    env.new_string(s)
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Copies `n` config handles into `out` (null: none).
fn put_configs(env: &mut JNIEnv, out: &JLongArray, configs: &[Handle]) {
    if out.is_null() {
        return;
    }
    let v: Vec<jlong> = configs.iter().map(|&c| j(c)).collect();
    let _ = env.set_long_array_region(out, 0, &v);
}

fn long_len(env: &JNIEnv, a: &JLongArray) -> i32 {
    if a.is_null() {
        0
    } else {
        env.get_array_length(a).unwrap_or(0)
    }
}

extern "system" fn get_configs(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    out: JLongArray,
    size: jint,
    num: JIntArray,
) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let size = size.clamp(0, long_len(&env, &out));
    let mut configs = vec![std::ptr::null_mut(); size as usize];
    let mut n = 0;
    let buf = if out.is_null() {
        std::ptr::null_mut()
    } else {
        configs.as_mut_ptr()
    };
    // SAFETY: `buf` has room for `size` configs (or is null with size 0).
    let ok = unsafe { (f.eglGetConfigs)(p(dpy), buf, size, &mut n) };
    if ok != 0 {
        put_configs(
            &mut env,
            &out,
            &configs[..(n.max(0) as usize).min(configs.len())],
        );
        put_ints(&mut env, &num, &[n]);
    }
    z(ok)
}

#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn choose_config(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    list: JIntArray,
    offset: jint,
    out: JLongArray,
    size: jint,
    num: JIntArray,
) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let Some(mut attrs) = attribs(&mut env, &list, offset) else {
        return 0;
    };
    config_attribs(dpy as usize, &mut attrs);
    let size = size.clamp(0, long_len(&env, &out));
    let mut configs = vec![std::ptr::null_mut(); size as usize];
    let buf = if out.is_null() {
        std::ptr::null_mut()
    } else {
        configs.as_mut_ptr()
    };
    let mut n = 0;
    // SAFETY: a NONE-terminated list and room for `size` configs.
    let ok = unsafe { (f.eglChooseConfig)(p(dpy), attrs.as_ptr(), buf, size, &mut n) };
    if ok != 0 {
        put_configs(
            &mut env,
            &out,
            &configs[..(n.max(0) as usize).min(configs.len())],
        );
        put_ints(&mut env, &num, &[n]);
    }
    z(ok)
}

/// Adjusts `eglChooseConfig` attributes (`EGL_NONE`-terminated) for `dpy`. For the NDK
/// shim too.
pub(super) fn config_attribs(dpy: usize, attrs: &mut Vec<i32>) {
    if kind_of(dpy as Dpy) == Some(Kind::Headless) {
        pbuffer_configs(attrs);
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

extern "system" fn get_config_attrib(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    config: jlong,
    attr: jint,
    out: JIntArray,
) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let mut v = 0;
    // SAFETY: one out-param.
    let ok = unsafe { (f.eglGetConfigAttrib)(p(dpy), p(config), attr, &mut v) };
    if ok != 0 {
        put_ints(&mut env, &out, &[v]);
    }
    z(ok)
}

/// A window surface on the Surface whose subsurface handle is `surface`.
extern "system" fn create_window_surface(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    config: jlong,
    surface: jlong,
    list: JIntArray,
    offset: jint,
) -> jlong {
    let Some(attrs) = attribs(&mut env, &list, offset) else {
        return 0;
    };
    let Some(sub) = subsurface(surface) else {
        return fail(BAD_NATIVE_WINDOW);
    };
    window_surface(dpy as usize, config as usize, sub, &attrs) as jlong
}

/// `eglCreateWindowSurface` on `sub` (attributes `EGL_NONE`-terminated). For the NDK shim
/// too.
pub(super) fn window_surface(
    dpy: usize,
    config: usize,
    sub: Arc<Subsurface>,
    attrs: &[i32],
) -> usize {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let (dpy, config) = (dpy as Dpy, config as Handle);
    let wayland = matches!(kind_of(dpy), Some(Kind::Wayland { .. }));
    let native = if wayland {
        match sub.egl_window() {
            Ok(w) => w,
            Err(e) => {
                eprintln!("E/droiduin: wl_egl_window: {e}");
                return fail(BAD_NATIVE_WINDOW);
            }
        }
    } else {
        None
    };
    let made = match native {
        // SAFETY: a live `wl_egl_window` of this display's connection, NONE-terminated list.
        Some(win) => unsafe { (f.eglCreateWindowSurface)(dpy, config, win, attrs.as_ptr()) },
        None => {
            let (w, h) = sub.size();
            let pb = [WIDTH, w as i32, HEIGHT, h as i32, NONE];
            // SAFETY: a NONE-terminated list.
            unsafe { (f.eglCreatePbufferSurface)(dpy, config, pb.as_ptr()) }
        }
    };
    if !made.is_null() {
        let texture = sub.is_texture();
        windows().insert(
            made as usize,
            Window {
                sub,
                interval: 1,
                driver_interval_zeroed: false,
                pbuffer: native.is_none(),
                texture,
                last_swap: None,
            },
        );
    }
    made as usize
}

extern "system" fn create_pbuffer_surface(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    config: jlong,
    list: JIntArray,
    offset: jint,
) -> jlong {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let Some(attrs) = attribs(&mut env, &list, offset) else {
        return 0;
    };
    // SAFETY: a NONE-terminated list.
    j(unsafe { (f.eglCreatePbufferSurface)(p(dpy), p(config), attrs.as_ptr()) })
}

extern "system" fn destroy_surface(_: JNIEnv, _: JClass, dpy: jlong, surface: jlong) -> jboolean {
    z(destroy_window(dpy as usize, surface as usize))
}

/// `eglDestroySurface`, dropping a window surface's subsurface. For the NDK shim too.
pub(super) fn destroy_window(dpy: usize, surface: usize) -> B {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    // SAFETY: the driver validates the handles.
    let ok = unsafe { (f.eglDestroySurface)(dpy as Dpy, surface as Handle) };
    if ok != 0 {
        // The subsurface reference goes after the EGL surface, so its wl_egl_window outlives it.
        let gone = windows().remove(&surface);
        drop(gone);
    }
    ok
}

extern "system" fn query_surface(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    surface: jlong,
    attr: jint,
    out: JIntArray,
) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let mut v = 0;
    // SAFETY: one out-param.
    let ok = unsafe { (f.eglQuerySurface)(p(dpy), p(surface), attr, &mut v) };
    if ok != 0 {
        put_ints(&mut env, &out, &[v]);
    }
    z(ok)
}

extern "system" fn bind_api(_: JNIEnv, _: JClass, api: jint) -> jboolean {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => z(unsafe { (f.eglBindAPI)(api as u32) }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn query_api(_: JNIEnv, _: JClass) -> jint {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => unsafe { (f.eglQueryAPI)() as jint },
        None => 0,
    }
}

extern "system" fn wait_client(_: JNIEnv, _: JClass) -> jboolean {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => z(unsafe { (f.eglWaitClient)() }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn release_thread(_: JNIEnv, _: JClass) -> jboolean {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => z(unsafe { (f.eglReleaseThread)() }),
        None => 1,
    }
}

extern "system" fn surface_attrib(
    _: JNIEnv,
    _: JClass,
    dpy: jlong,
    surface: jlong,
    attr: jint,
    value: jint,
) -> jboolean {
    match fns() {
        // SAFETY: the driver validates the handles.
        Some(f) => z(unsafe { (f.eglSurfaceAttrib)(p(dpy), p(surface), attr, value) }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn swap_interval(_: JNIEnv, _: JClass, dpy: jlong, interval: jint) -> jboolean {
    z(set_swap_interval(dpy as usize, interval))
}

/// `eglSwapInterval`: ours for window surfaces, the driver's otherwise. For the NDK shim too.
pub(super) fn set_swap_interval(dpy: usize, interval: i32) -> B {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    // SAFETY: plain EGL call.
    let current = unsafe { (f.eglGetCurrentSurface)(DRAW) };
    if let Some(w) = windows().get_mut(&(current as usize)) {
        w.interval = interval.max(0);
        return 1;
    }
    // SAFETY: plain EGL call.
    unsafe { (f.eglSwapInterval)(dpy as Dpy, interval) }
}

extern "system" fn create_context(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    config: jlong,
    share: jlong,
    list: JIntArray,
    offset: jint,
) -> jlong {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let Some(attrs) = attribs(&mut env, &list, offset) else {
        return 0;
    };
    // SAFETY: a NONE-terminated list; the driver validates the handles.
    j(unsafe { (f.eglCreateContext)(p(dpy), p(config), p(share), attrs.as_ptr()) })
}

extern "system" fn destroy_context(_: JNIEnv, _: JClass, dpy: jlong, ctx: jlong) -> jboolean {
    match fns() {
        // SAFETY: the driver validates the handles.
        Some(f) => z(unsafe { (f.eglDestroyContext)(p(dpy), p(ctx)) }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn make_current(
    _: JNIEnv,
    _: JClass,
    dpy: jlong,
    draw: jlong,
    read: jlong,
    ctx: jlong,
) -> jboolean {
    match fns() {
        // SAFETY: the driver validates the handles.
        Some(f) => z(unsafe { (f.eglMakeCurrent)(p(dpy), p(draw), p(read), p(ctx)) }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn current_context(_: JNIEnv, _: JClass) -> jlong {
    // SAFETY: plain EGL call.
    fns().map_or(0, |f| j(unsafe { (f.eglGetCurrentContext)() }))
}

extern "system" fn current_surface(_: JNIEnv, _: JClass, which: jint) -> jlong {
    // SAFETY: plain EGL call.
    fns().map_or(0, |f| j(unsafe { (f.eglGetCurrentSurface)(which) }))
}

extern "system" fn current_display(_: JNIEnv, _: JClass) -> jlong {
    // SAFETY: plain EGL call.
    fns().map_or(0, |f| j(unsafe { (f.eglGetCurrentDisplay)() }))
}

extern "system" fn query_context(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    ctx: jlong,
    attr: jint,
    out: JIntArray,
) -> jboolean {
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let mut v = 0;
    // SAFETY: one out-param.
    let ok = unsafe { (f.eglQueryContext)(p(dpy), p(ctx), attr, &mut v) };
    if ok != 0 {
        put_ints(&mut env, &out, &[v]);
    }
    z(ok)
}

extern "system" fn wait_gl(_: JNIEnv, _: JClass) -> jboolean {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => z(unsafe { (f.eglWaitGL)() }),
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn wait_native(_: JNIEnv, _: JClass, engine: jint) -> jboolean {
    match fns() {
        // SAFETY: plain EGL call.
        Some(f) => z(unsafe { (f.eglWaitNative)(engine) }),
        None => fail(NOT_INITIALIZED),
    }
}

/// What a swap of a window surface needs, copied out of the table so the lock isn't held
/// across the frame wait.
struct SwapPlan {
    sub: Arc<Subsurface>,
    interval: i32,
    zero_driver: bool,
    pbuffer: bool,
    texture: bool,
    last_swap: Option<Instant>,
}

extern "system" fn swap_buffers(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    surface: jlong,
) -> jboolean {
    z(swap(&mut env, dpy as usize, surface as usize))
}

/// `eglSwapBuffers` with our pacing and SurfaceTexture read back. For the NDK shim too.
pub(super) fn swap(env: &mut JNIEnv, dpy: usize, surface: usize) -> B {
    let (dpy, surface) = (dpy as jlong, surface as jlong);
    let Some(f) = fns() else {
        return fail(NOT_INITIALIZED);
    };
    let plan = windows().get_mut(&(surface as usize)).map(|w| {
        let plan = SwapPlan {
            sub: w.sub.clone(),
            interval: w.interval,
            zero_driver: !w.driver_interval_zeroed && !w.pbuffer,
            pbuffer: w.pbuffer,
            texture: w.texture,
            last_swap: w.last_swap,
        };
        w.driver_interval_zeroed |= plan.zero_driver;
        w.last_swap = Some(Instant::now());
        plan
    });
    let Some(plan) = plan else {
        if surface == 0 {
            return fail(BAD_SURFACE);
        }
        // SAFETY: the driver validates the handles.
        return unsafe { (f.eglSwapBuffers)(p(dpy), p(surface)) };
    };
    if plan.zero_driver {
        // SAFETY: plain EGL call; applies to the current draw surface, which a swap needs.
        unsafe { (f.eglSwapInterval)(p(dpy), 0) };
    }
    if plan.texture {
        let (mut w, mut h) = (0, 0);
        // SAFETY: plain EGL queries of the app's live surface.
        unsafe {
            (f.eglQuerySurface)(p(dpy), p(surface), WIDTH, &mut w);
            (f.eglQuerySurface)(p(dpy), p(surface), HEIGHT, &mut h);
        }
        plan.sub
            .store_frame(w, h, |buf| read_back(buf, w as usize, h as usize));
        notify_frame(env, &plan.sub);
    }
    if plan.pbuffer {
        if plan.interval > 0
            && let Some(last) = plan.last_swap
        {
            std::thread::sleep(HEADLESS_FRAME.saturating_sub(last.elapsed()));
        }
    } else {
        plan.sub.before_swap(plan.interval > 0);
    }
    // SAFETY: the driver validates the handles.
    let ok = unsafe { (f.eglSwapBuffers)(p(dpy), p(surface)) };
    plan.sub.after_swap();
    ok
}

// GL enums for the read back.
const GL_RGBA: u32 = 0x1908;
const GL_UNSIGNED_BYTE: u32 = 0x1401;
const GL_FRAMEBUFFER: u32 = 0x8D40;
const GL_READ_FRAMEBUFFER: u32 = 0x8CA8;
const GL_FRAMEBUFFER_BINDING: u32 = 0x8CA6;
const GL_READ_FRAMEBUFFER_BINDING: u32 = 0x8CAA;
const GL_PIXEL_PACK_BUFFER: u32 = 0x88EB;
const GL_PIXEL_PACK_BUFFER_BINDING: u32 = 0x88ED;
const GL_PACK_ALIGNMENT: u32 = 0x0D05;
const GL_PACK_ROW_LENGTH: u32 = 0x0D02;
const GL_NO_ERROR: u32 = 0;

/// The GL entry points the read back uses, from `eglGetProcAddress`.
struct ReadFns {
    get_error: unsafe extern "C" fn() -> u32,
    get_integerv: unsafe extern "C" fn(u32, *mut i32),
    bind_framebuffer: unsafe extern "C" fn(u32, u32),
    bind_buffer: unsafe extern "C" fn(u32, u32),
    pixel_storei: unsafe extern "C" fn(u32, i32),
    read_pixels: unsafe extern "C" fn(i32, i32, i32, i32, u32, u32, *mut c_void),
}

static READ_FNS: LazyLock<Option<ReadFns>> = LazyLock::new(|| {
    fn get<F: Copy>(name: &CStr) -> Option<F> {
        let ptr = proc_address(name);
        // SAFETY: `F` is the C signature of `name` (see the uses below).
        (!ptr.is_null()).then(|| unsafe { std::mem::transmute_copy::<*mut c_void, F>(&ptr) })
    }
    Some(ReadFns {
        get_error: get(c"glGetError")?,
        get_integerv: get(c"glGetIntegerv")?,
        bind_framebuffer: get(c"glBindFramebuffer")?,
        bind_buffer: get(c"glBindBuffer")?,
        pixel_storei: get(c"glPixelStorei")?,
        read_pixels: get(c"glReadPixels")?,
    })
});

/// Reads the current context's default framebuffer (`w` x `h`) into `buf` as BGRA rows, top
/// first, leaving the app's framebuffer and pack state as they were. False if GL is missing.
fn read_back(buf: &mut [u8], w: usize, h: usize) -> bool {
    let Some(gl) = READ_FNS.as_ref() else {
        return false;
    };
    if buf.len() < w * h * 4 {
        return false;
    }
    // SAFETY: GL calls on the calling thread's current context (the swap's), with
    // `w * h * 4` bytes of room checked above.
    unsafe {
        // GLES 3 has a separate read binding and pack buffers; GLES 2 rejects the query.
        let mut read_fbo = 0;
        while (gl.get_error)() != GL_NO_ERROR {}
        (gl.get_integerv)(GL_READ_FRAMEBUFFER_BINDING, &mut read_fbo);
        let es3 = (gl.get_error)() == GL_NO_ERROR;
        let (mut pack_buffer, mut row_length, mut alignment) = (0, 0, 4);
        (gl.get_integerv)(GL_PACK_ALIGNMENT, &mut alignment);
        (gl.pixel_storei)(GL_PACK_ALIGNMENT, 4);
        if es3 {
            (gl.get_integerv)(GL_PIXEL_PACK_BUFFER_BINDING, &mut pack_buffer);
            (gl.get_integerv)(GL_PACK_ROW_LENGTH, &mut row_length);
            (gl.bind_buffer)(GL_PIXEL_PACK_BUFFER, 0);
            (gl.pixel_storei)(GL_PACK_ROW_LENGTH, 0);
            (gl.bind_framebuffer)(GL_READ_FRAMEBUFFER, 0);
        } else {
            (gl.get_integerv)(GL_FRAMEBUFFER_BINDING, &mut read_fbo);
            (gl.bind_framebuffer)(GL_FRAMEBUFFER, 0);
        }
        (gl.read_pixels)(
            0,
            0,
            w as i32,
            h as i32,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            buf.as_mut_ptr().cast(),
        );
        if es3 {
            (gl.bind_framebuffer)(GL_READ_FRAMEBUFFER, read_fbo as u32);
            (gl.bind_buffer)(GL_PIXEL_PACK_BUFFER, pack_buffer as u32);
            (gl.pixel_storei)(GL_PACK_ROW_LENGTH, row_length);
        } else {
            (gl.bind_framebuffer)(GL_FRAMEBUFFER, read_fbo as u32);
        }
        (gl.pixel_storei)(GL_PACK_ALIGNMENT, alignment);
    }
    flip_rgba_to_bgra(&mut buf[..w * h * 4], w * 4);
    true
}

/// GL's bottom-up RGBA rows to top-down BGRA, in place.
fn flip_rgba_to_bgra(buf: &mut [u8], row: usize) {
    let swizzle = |r: &mut [u8]| {
        for px in r.as_chunks_mut::<4>().0 {
            px.swap(0, 2);
        }
    };
    let rows = buf.len() / row;
    for y in 0..rows / 2 {
        let (top, bottom) = buf.split_at_mut((rows - 1 - y) * row);
        let a = &mut top[y * row..(y + 1) * row];
        let b = &mut bottom[..row];
        a.swap_with_slice(b);
        swizzle(a);
        swizzle(b);
    }
    if rows % 2 == 1 {
        let mid = rows / 2;
        swizzle(&mut buf[mid * row..(mid + 1) * row]);
    }
}

/// `android.graphics.SurfaceTexture.onNativeFrame(long)`, resolved once.
static ON_FRAME: OnceLock<Option<(jni::objects::GlobalRef, jni::objects::JStaticMethodID)>> =
    OnceLock::new();

/// Tells the SurfaceTexture of `sub` that a frame is ready (from the producing thread).
fn notify_frame(env: &mut JNIEnv, sub: &Arc<Subsurface>) {
    let target = ON_FRAME.get_or_init(|| {
        let class = env.find_class("android/graphics/SurfaceTexture").ok()?;
        let method = env
            .get_static_method_id(&class, "onNativeFrame", "(J)V")
            .ok()?;
        Some((env.new_global_ref(class).ok()?, method))
    });
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
    let Some((class, method)) = target else {
        return;
    };
    let handle = jni::sys::jvalue {
        j: Arc::as_ptr(sub) as jlong,
    };
    let class: &JClass = class.as_obj().into();
    // SAFETY: `method` is `onNativeFrame(J)V` of `class`, called with one long.
    let _ = unsafe {
        env.call_static_method_unchecked(
            class,
            *method,
            jni::signature::ReturnType::Primitive(jni::signature::Primitive::Void),
            &[handle],
        )
    };
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn read_back_flips_and_swizzles() {
        // Two rows of two RGBA pixels, bottom row first.
        let mut buf = vec![1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16];
        flip_rgba_to_bgra(&mut buf, 8);
        assert_eq!(buf, [11, 10, 9, 12, 15, 14, 13, 16, 3, 2, 1, 4, 7, 6, 5, 8]);
        let mut odd = vec![1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12];
        flip_rgba_to_bgra(&mut odd, 4);
        assert_eq!(odd, [11, 10, 9, 12, 7, 6, 5, 8, 3, 2, 1, 4]);
    }

    #[test]
    fn headless_configs_ask_for_pbuffers() {
        let mut a = vec![0x3024, 8, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [0x3024, 8, SURFACE_TYPE, PBUFFER_BIT, NONE]);
        let mut a = vec![SURFACE_TYPE, WINDOW_BIT | 0x400, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [SURFACE_TYPE, PBUFFER_BIT | 0x400, NONE]);
        let mut a = vec![SURFACE_TYPE, PBUFFER_BIT, NONE];
        pbuffer_configs(&mut a);
        assert_eq!(a, [SURFACE_TYPE, PBUFFER_BIT, NONE]);
    }
}
