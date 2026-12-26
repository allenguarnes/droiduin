//! `android.opengl.EGL14` natives: the app's EGL goes straight to the host `libEGL` (Mesa,
//! NVIDIA), loaded at runtime. Handles cross JNI as plain `long`s; the Java side wraps them.
//!
//! The app's display (`eglGetDisplay(EGL_DEFAULT_DISPLAY)`) is, in order:
//! 1. `EGL_PLATFORM_WAYLAND_KHR` on Droiduin's own `wl_display` connection, so window surfaces
//!    can live on SurfaceView subsurfaces of the same client. With `EGL_KHR_display_reference`
//!    it is a reference-tracked display of its own, separate from the UI renderer's; without
//!    it, the driver may hand back the renderer's display, so `eglTerminate` becomes a no-op.
//! 2. headless (no display connection, as in a process of the app that opens no window):
//!    `EGL_PLATFORM_SURFACELESS_MESA` if that is a GPU, else the first `EGL_PLATFORM_DEVICE_EXT`
//!    device that is one (where Mesa's surfaceless display would render in software beside
//!    another vendor's GPU), else whichever of the two there is, then the driver's default
//!    display. `LIBGL_ALWAYS_SOFTWARE` keeps the surfaceless display. There, configs are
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
//! the texture (dmabuf export/import) is not done. A headless SurfaceView's pbuffer swaps are
//! read back the same way (without the callback), for window snapshots.
//!
//! A Surface parceled from another process (a browser's GPU process draws for its window
//! process) is headless here as well; its swaps hand each frame to that process ([`remote`]).
//!
//! Native code's `libEGL` (the NDK shim, `crate::ndk`) reaches the same display, window
//! surfaces, swap pacing and errors through the plain functions marked "for the NDK shim".
//!
//! This module holds the registration and the thin JNI wrappers; [`display`] loads the
//! host libEGL and picks the app's display, [`window`] keeps window surfaces (pacing,
//! swap interval, pending errors), [`readback`] serves SurfaceTexture consumers.
//!
//! GLES 1.x contexts fall back to a desktop OpenGL compatibility-profile context when the
//! driver has none (Mesa built without GLES 1): see [`create_context`] and
//! `gl::desktop_es1`, which emulates the ES 1 entry points desktop GL lacks.
//!
//! Errors: failures detected here (a released Surface, no libEGL) are reported through a
//! per-thread pending error that `eglGetError` returns first, as the driver's would be.
//!
//! Spec: EGL 1.5, EGL_KHR_platform_wayland, EGL_MESA_platform_surfaceless,
//! EGL_EXT_platform_device, EGL_KHR_display_reference.

mod display;
mod readback;
mod remote;
mod texture;
mod window;

use std::ffi::{CStr, c_void};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JIntArray, JLongArray},
    sys::{jboolean, jint, jlong, jstring},
};

use self::{
    display::fns,
    window::{PENDING, fail, set_presentation_time},
};
pub(super) use self::{
    display::{
        config_attribs, config_value, default_display, proc_address, set_connection,
        terminate_display, wayland_display,
    },
    readback::notify_frame,
    remote::context_made,
    texture::{forget as forget_lent, lend, lends},
    window::{destroy_window, set_swap_interval, swap, take_error, window_surface},
};
use super::surface::subsurface;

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
const READ: i32 = 0x305A;
const WINDOW_BIT: i32 = 0x0004;
const PBUFFER_BIT: i32 = 0x0001;
const EXTENSIONS: i32 = 0x3055;
const PLATFORM_WAYLAND_KHR: u32 = 0x31D8;
const PLATFORM_SURFACELESS_MESA: u32 = 0x31DD;
const PLATFORM_DEVICE_EXT: u32 = 0x313F;
const TRACK_REFERENCES_KHR: isize = 0x3352;
const RECORDABLE_ANDROID: i32 = 0x3142;
const CONTEXT_CLIENT_VERSION: i32 = 0x3098;
const OPENGL_ES_API: u32 = 0x30A0;
const OPENGL_API: u32 = 0x30A2;
const BAD_ALLOC: i32 = 0x3003;
const BAD_CONFIG: i32 = 0x3005;
const BAD_MATCH: i32 = 0x3009;

/// Binds `SurfaceTexture` as it initializes.
pub(super) fn register_surface_texture(env: &mut JNIEnv) -> jni::errors::Result<()> {
    texture::register(env)
}

/// Binds `EGL14` as it initializes.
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
            n(
                "nPresentationTime",
                "(JJ)Z",
                presentation_time as *mut c_void,
            ),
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
    let mut s = unsafe { CStr::from_ptr(s) }.to_string_lossy();
    if name == EXTENSIONS && dpy != 0 {
        // Native code makes AHardwareBuffer images on this display (the NDK shim).
        s = format!(
            "{} {}",
            s.trim_end(),
            crate::ndk::shim::NATIVE_BUFFER_EXTENSIONS
        )
        .into();
    }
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
    if attr == RECORDABLE_ANDROID {
        // Every config is recordable: input Surface frames are read back.
        put_ints(&mut env, &out, &[1]);
        return 1;
    }
    let mut v = 0;
    // SAFETY: one out-param.
    let ok = unsafe { (f.eglGetConfigAttrib)(p(dpy), p(config), attr, &mut v) };
    if ok != 0 {
        put_ints(&mut env, &out, &[config_value(dpy as usize, attr, v)]);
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
    let made = window_surface(dpy as usize, config as usize, sub, &attrs);
    window::follow_size(made, dpy as usize, config as usize);
    made as jlong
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
    let surface = window::real(surface as usize);
    // SAFETY: one out-param.
    let ok = unsafe { (f.eglQuerySurface)(p(dpy), surface as *mut c_void, attr, &mut v) };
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
        Some(f) => {
            let surface = window::real(surface as usize) as *mut c_void;
            // SAFETY: the driver validates the handles.
            z(unsafe { (f.eglSurfaceAttrib)(p(dpy), surface, attr, value) })
        }
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn swap_interval(_: JNIEnv, _: JClass, dpy: jlong, interval: jint) -> jboolean {
    z(set_swap_interval(dpy as usize, interval))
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
    let ctx = unsafe { (f.eglCreateContext)(p(dpy), p(config), p(share), attrs.as_ptr()) };
    if !ctx.is_null() {
        context_made(ctx as usize);
        return j(ctx);
    }
    // SAFETY: plain EGL call, before any other resets the error.
    let error = unsafe { (f.eglGetError)() };
    if !matches!(error, BAD_ALLOC | BAD_CONFIG | BAD_MATCH) || !wants_es1(f, &attrs) {
        return fail(error);
    }
    match desktop_es1_context(f, p(dpy), p(config), p(share), &attrs) {
        Some(ctx) => {
            context_made(ctx as usize);
            j(ctx)
        }
        None => fail(error),
    }
}

/// Whether `attrs` (for `eglCreateContext`) ask for a GLES 1.x context: the bound API is
/// GLES and the client version is 1, or unset.
fn wants_es1(f: &display::Fns, attrs: &[i32]) -> bool {
    // SAFETY: plain EGL call.
    let api = unsafe { (f.eglQueryAPI)() };
    api == OPENGL_ES_API
        && attrs
            .as_chunks::<2>()
            .0
            .iter()
            .find(|[k, _]| *k == CONTEXT_CLIENT_VERSION)
            .is_none_or(|[_, v]| *v == 1)
}

/// A desktop OpenGL compatibility-profile context standing in for the GLES 1.x one the
/// driver failed to create (it keeps every other attribute), or `None` if that fails too.
/// The bound API stays GLES for the app.
fn desktop_es1_context(
    f: &display::Fns,
    dpy: Dpy,
    config: Handle,
    share: Handle,
    attrs: &[i32],
) -> Option<Handle> {
    let desktop: Vec<i32> = attrs
        .chunks(2)
        .filter(|kv| kv[0] != CONTEXT_CLIENT_VERSION)
        .flatten()
        .copied()
        .collect();
    // SAFETY: plain EGL calls; a NONE-terminated list.
    let ctx = unsafe {
        if (f.eglBindAPI)(OPENGL_API) == 0 {
            return None;
        }
        let ctx = (f.eglCreateContext)(dpy, config, share, desktop.as_ptr());
        (f.eglBindAPI)(OPENGL_ES_API);
        ctx
    };
    if ctx.is_null() {
        return None;
    }
    static LOGGED: std::sync::Once = std::sync::Once::new();
    LOGGED.call_once(|| eprintln!("I/droiduin: GLES 1 runs on a desktop OpenGL context"));
    super::gl::desktop_es1::activate();
    Some(ctx)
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
        Some(f) => {
            let (draw, read) = (window::real(draw as usize), window::real(read as usize));
            let (draw, read) = (draw as *mut c_void, read as *mut c_void);
            // SAFETY: the driver validates the handles.
            z(unsafe { (f.eglMakeCurrent)(p(dpy), draw, read, p(ctx)) })
        }
        None => fail(NOT_INITIALIZED),
    }
}

extern "system" fn current_context(_: JNIEnv, _: JClass) -> jlong {
    // SAFETY: plain EGL call.
    fns().map_or(0, |f| j(unsafe { (f.eglGetCurrentContext)() }))
}

extern "system" fn current_surface(_: JNIEnv, _: JClass, which: jint) -> jlong {
    // SAFETY: plain EGL call.
    fns().map_or(0, |f| {
        // SAFETY: plain EGL call.
        let real = unsafe { (f.eglGetCurrentSurface)(which) };
        window::app(real as usize) as jlong
    })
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

extern "system" fn swap_buffers(
    mut env: JNIEnv,
    _: JClass,
    dpy: jlong,
    surface: jlong,
) -> jboolean {
    z(swap(&mut env, dpy as usize, surface as usize))
}

/// `eglPresentationTimeANDROID`: the time (ns) of the surface's next frame, for consumers that
/// take timestamps (MediaCodec input Surfaces, SurfaceTexture).
extern "system" fn presentation_time(_: JNIEnv, _: JClass, surface: jlong, ns: jlong) -> jboolean {
    if surface == 0 {
        return fail(BAD_SURFACE);
    }
    set_presentation_time(surface as usize, ns);
    1
}
