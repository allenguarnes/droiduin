//! Natives of `droiduin.runtime.NativeLoader` and `JniOnLoad`: loading an app's NDK library
//! with our ELF loader (`crate::ndk`), binding its `Java_*` functions, and calling its
//! `JNI_OnLoad` with the real `JavaVM*`. `NativeActivity.nLoad` loads and binds its library
//! the same way, without `JNI_OnLoad` (as Android's `NativeActivity` does); the rest of
//! `NativeActivity` and the `droiduin.ndk` glue get their natives from [`ndk::shim`]. Also
//! hands the bionic shim the framework natives it builds on (bitmaps, SurfaceView
//! surfaces, the app's EGL and Wayland display, the main message loop),
//! [`ndk::shim::Platform`].

use std::{
    ffi::c_void,
    os::fd::RawFd,
    path::Path,
    ptr,
    sync::{Mutex, OnceLock},
    time::Instant,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass, JObject, JString, JValue},
    sys::{jclass, jint, jlong},
};

use super::{
    egl,
    graphics::{
        bitmap::from_handle,
        text::{fonts, system},
    },
    message_queue::event_loop,
};
use crate::{arm64_bridge, ndk};

const NATIVE_LOADER: &str = "droiduin/runtime/NativeLoader";
const JNI_ON_LOAD: &str = "droiduin/runtime/JniOnLoad";
const NATIVE_ACTIVITY: &str = "android/app/NativeActivity";

/// Libraries [`load`] was asked for (their addresses): a `JNI_OnLoad` runs on the first, as
/// ART's `LoadNativeLibrary` runs it for a path no `loadLibrary` loaded before, one already
/// mapped as another's dependency included.
static ON_LOADED: Mutex<Vec<usize>> = Mutex::new(Vec::new());

/// Libraries whose `Java_` functions [`bind`] bound (their addresses).
static BOUND: Mutex<Vec<usize>> = Mutex::new(Vec::new());

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(NATIVE_LOADER) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let vm = env.get_java_vm()?;
    ndk::shim::set_vm(vm);
    ndk::shim::set_platform(ndk::shim::Platform {
        subsurface: super::surface::subsurface,
        bitmap_pixels,
        egl_default_display: egl::default_display,
        egl_config_attribs: egl::config_attribs,
        egl_config_value: egl::config_value,
        egl_window_surface: egl::window_surface,
        egl_destroy_surface: egl::destroy_window,
        egl_swap: egl::swap,
        frame_posted: egl::notify_frame,
        egl_swap_interval: egl::set_swap_interval,
        egl_terminate: egl::terminate_display,
        egl_context_made: egl::context_made,
        egl_error: egl::take_error,
        wl_display: egl::wayland_display,
        watch_looper_fd,
        system_fonts,
        match_font,
        image_codec: super::graphics::bitmap::codec,
    });
    env.register_native_methods(
        NATIVE_LOADER,
        &[
            NativeMethod {
                name: "nLoad".into(),
                sig: "(Ljava/lang/String;Ljava/lang/ClassLoader;)J".into(),
                fn_ptr: load as *mut c_void,
            },
            NativeMethod {
                name: "nRegister".into(),
                sig: "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/String;J)V".into(),
                fn_ptr: register_native as *mut c_void,
            },
            NativeMethod {
                name: "nDefineTrampoline".into(),
                sig: "(Ljava/lang/ClassLoader;[B)Ljava/lang/Class;".into(),
                fn_ptr: define_trampoline as *mut c_void,
            },
            NativeMethod {
                name: "nRunExitHandlers".into(),
                sig: "()V".into(),
                fn_ptr: run_exit_handlers as *mut c_void,
            },
        ],
    )?;
    ndk::shim::init();
    let trampoline = env.find_class(JNI_ON_LOAD)?;
    register_trampoline(env, &trampoline)
}

/// Binds `NativeActivity` as it initializes: its `nLoad` and the glue's natives.
pub(super) fn register_native_activity(env: &mut JNIEnv) -> jni::errors::Result<()> {
    env.register_native_methods(
        NATIVE_ACTIVITY,
        &[NativeMethod {
            name: "nLoad".into(),
            sig: "(Ljava/lang/String;Ljava/lang/ClassLoader;)J".into(),
            fn_ptr: activity_load as *mut c_void,
        }],
    )?;
    ndk::shim::bind(env, "android.app.NativeActivity").map(drop)
}

/// Runs `f` on the calling thread's `MessageQueue` loop whenever `fd` is readable.
fn watch_looper_fd(env: &mut JNIEnv, fd: RawFd, f: fn()) -> bool {
    let queue = env
        .call_static_method(
            "android/os/Looper",
            "myQueue",
            "()Landroid/os/MessageQueue;",
            &[],
        )
        .and_then(|q| q.l())
        .and_then(|q| env.get_field(&q, "mPtr", "J"))
        .and_then(|p| p.j());
    let ptr = match queue {
        Ok(p) if p != 0 => p,
        _ => {
            let _ = env.exception_clear();
            return false;
        }
    };
    // SAFETY: the calling thread's own live MessageQueue.
    let lp = unsafe { event_loop(ptr) };
    lp.add_fd(fd, libc::EPOLLIN as u32, Box::new(move |_, _| f()))
        .is_ok()
}

/// The pixels of a live native bitmap handle, marked changed (for `AndroidBitmap_*`).
fn bitmap_pixels(handle: i64) -> Option<(*mut u8, usize)> {
    if handle == 0 {
        return None;
    }
    // SAFETY: the caller holds the Java Bitmap, which keeps its handle until recycled.
    let bitmap = unsafe { from_handle(handle) };
    bitmap
        .draw(|c| {
            c.peek_pixels()
                .map(|p| (p.writable_addr().cast::<u8>(), p.row_bytes()))
        })
        .flatten()
}

fn register_trampoline(env: &mut JNIEnv, class: &JClass) -> jni::errors::Result<()> {
    env.register_native_methods(
        class,
        &[NativeMethod {
            name: "call".into(),
            sig: "(J)I".into(),
            fn_ptr: call_on_load as *mut c_void,
        }],
    )
}

/// `NativeLoader.nRunExitHandlers`: the NDK libraries' exit handlers, from a shutdown hook.
extern "system" fn run_exit_handlers(_env: JNIEnv, _class: JClass) {
    ndk::shim::run_exit_handlers();
}

fn throw_link_error(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/UnsatisfiedLinkError", msg);
}

/// Makes HotSpot's JNI behave as ART's (`ndk::jni_env`) before the first app library loads
/// or the first array-backed direct buffer is made (`super::direct_buffers`): only app native
/// code and those buffers depend on it. Not at startup, where its JVMTI env and safepoint
/// took 6-7 ms of every launch (calc, release), apps without NDK libraries included. Whether
/// it is installed.
pub(super) fn art_jni(env: &JNIEnv) -> bool {
    static INSTALLED: OnceLock<bool> = OnceLock::new();
    *INSTALLED.get_or_init(|| {
        let installed = env
            .get_java_vm()
            .map_err(|e| e.to_string())
            .and_then(|vm| ndk::jni_env::install(vm.get_java_vm_pointer()));
        if let Err(e) = &installed {
            eprintln!("W/droiduin: ART JNI names unavailable: {e}");
        }
        installed.is_ok()
    })
}

/// `NativeLoader.nLoad`: loads `path`, binds its and its dependencies' `Java_` functions
/// ([`bind`]), and returns the `JNI_OnLoad` `dlsym(root, ...)` finds (the root's, else the first
/// in its dependency tree, breadth-first) on the root's first load (else 0).
extern "system" fn load<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    loader: JObject<'l>,
) -> jlong {
    let path: String = match env.get_string(&path) {
        Ok(p) => p.into(),
        Err(_) => return 0,
    };
    art_jni(&env);
    if let Some(guest) = arm64_bridge::guest_file(Path::new(&path)) {
        return load_arm64(&mut env, &guest, &loader);
    }
    let t0 = Instant::now();
    let loaded = match ndk::load(Path::new(&path)) {
        Ok(l) => l,
        Err(e) => {
            throw_link_error(&mut env, &format!("dlopen failed: {e}"));
            return 0;
        }
    };
    let took = t0.elapsed();
    if let Err(e) = bind(&mut env, &loader, loaded.root) {
        if !env.exception_check().unwrap_or(false) {
            throw_link_error(&mut env, &format!("binding natives of {path} failed: {e}"));
        }
        return 0;
    }
    if !loaded.new.is_empty() && crate::run::verbose() {
        eprintln!(
            "I/droiduin: native {} loaded in {} us ({} libraries mapped), bound in {} us",
            loaded.root.file_name,
            took.as_micros(),
            loaded.new.len(),
            (t0.elapsed() - took).as_micros()
        );
    }
    let root = ptr::from_ref(loaded.root) as usize;
    let mut done = ON_LOADED.lock().unwrap_or_else(|e| e.into_inner());
    if done.contains(&root) {
        return 0;
    }
    done.push(root);
    // ART looks it up with `dlsym` on the library's handle, which searches its dependency
    // tree too: RingRTC's libringrtc.so has none of its own, its libringrtc_rffi.so does.
    ndk::lookup_from(loaded.root, b"JNI_OnLoad").unwrap_or(0) as jlong
}

/// [`load`] for an arm64 library, through the bridge: the same result, the `JNI_OnLoad` being
/// host code that runs the guest's.
fn load_arm64(env: &mut JNIEnv, path: &Path, loader: &JObject) -> jlong {
    let loaded = env
        .get_java_vm()
        .map_err(|e| e.to_string())
        .and_then(|vm| arm64_bridge::load(vm.get_java_vm_pointer(), path));
    let loaded = match loaded {
        Ok(l) => l,
        Err(e) => {
            throw_link_error(env, &format!("dlopen failed: {e}"));
            return 0;
        }
    };
    let found = (loaded.natives.into_iter())
        .filter_map(|(addr, name)| Some((ndk::jni_names::decode(&name)?, addr)))
        .collect();
    if let Err(e) = bind_found(env, loader, found) {
        if !env.exception_check().unwrap_or(false) {
            let path = path.display();
            throw_link_error(env, &format!("binding natives of {path} failed: {e}"));
        }
        return 0;
    }
    loaded.on_load as jlong
}

/// `NativeActivity.nLoad`: loads `path` and binds its and its dependencies' `Java_`
/// functions (its `JNI_OnLoad` is left for a `System.loadLibrary` of it); returns the root
/// library for `nCreate`, or 0 with `UnsatisfiedLinkError` thrown.
extern "system" fn activity_load<'l>(
    mut env: JNIEnv<'l>,
    _: JObject<'l>,
    path: JString<'l>,
    loader: JObject<'l>,
) -> jlong {
    let path: String = match env.get_string(&path) {
        Ok(p) => p.into(),
        Err(_) => return 0,
    };
    art_jni(&env);
    if let Some(file) = arm64_bridge::guest_file(Path::new(&path)) {
        return activity_load_arm64(&mut env, &file, &loader);
    }
    let loaded = match ndk::load(Path::new(&path)) {
        Ok(l) => l,
        Err(e) => {
            throw_link_error(&mut env, &format!("dlopen failed: {e}"));
            return 0;
        }
    };
    if let Err(e) = bind(&mut env, &loader, loaded.root) {
        if !env.exception_check().unwrap_or(false) {
            throw_link_error(&mut env, &format!("binding natives of {path} failed: {e}"));
        }
        return 0;
    }
    ptr::from_ref(loaded.root) as jlong
}

/// [`activity_load`] for an arm64 library, through the bridge: its `Java_` functions bound
/// as [`load_arm64`] binds them, and a handle `nCreate` knows for a guest library
/// ([`arm64_bridge::activity_handle`]).
fn activity_load_arm64(env: &mut JNIEnv, path: &Path, loader: &JObject) -> jlong {
    let loaded = env
        .get_java_vm()
        .map_err(|e| e.to_string())
        .and_then(|vm| arm64_bridge::load(vm.get_java_vm_pointer(), path));
    let loaded = match loaded {
        Ok(l) => l,
        Err(e) => {
            throw_link_error(env, &format!("dlopen failed: {e}"));
            return 0;
        }
    };
    let handle = arm64_bridge::activity_handle(&loaded);
    let found = (loaded.natives.into_iter())
        .filter_map(|(addr, name)| Some((ndk::jni_names::decode(&name)?, addr)))
        .collect();
    if let Err(e) = bind_found(env, loader, found) {
        if !env.exception_check().unwrap_or(false) {
            let path = path.display();
            throw_link_error(env, &format!("binding natives of {path} failed: {e}"));
        }
        return 0;
    }
    handle
}

/// Binds the `Java_*` functions of `root` and the libraries it needs, those bound before left
/// out. Not only of the ones a load just mapped: ART looks a native method up when it is first
/// called, in every library Java loaded, however it came into the process. Firefox's crash
/// reporter `dlopen`s libxul.so through JNA, which maps libmozglue.so, before GeckoLoader's
/// `System.loadLibrary("mozglue")`.
fn bind(
    env: &mut JNIEnv,
    loader: &JObject,
    root: &'static ndk::Library,
) -> jni::errors::Result<()> {
    let mut libs = ndk::with_dependencies(root);
    {
        let bound = BOUND.lock().unwrap_or_else(|e| e.into_inner());
        libs.retain(|&l| !bound.contains(&(ptr::from_ref(l) as usize)));
    }
    let mut found = Vec::new();
    for lib in &libs {
        for (name, addr) in lib.exports() {
            if !name.starts_with(b"Java_") {
                continue;
            }
            let Some(n) = std::str::from_utf8(name)
                .ok()
                .and_then(ndk::jni_names::decode)
            else {
                continue;
            };
            found.push((n, addr));
        }
    }
    bind_found(env, loader, found)?;
    let mut bound = BOUND.lock().unwrap_or_else(|e| e.into_inner());
    bound.extend(libs.into_iter().map(|l| ptr::from_ref(l) as usize));
    Ok(())
}

/// Calls `NativeLoader.bind` with decoded `Java_` function names and their addresses.
fn bind_found(
    env: &mut JNIEnv,
    loader: &JObject,
    found: Vec<(ndk::jni_names::JniName, usize)>,
) -> jni::errors::Result<()> {
    if found.is_empty() {
        return Ok(());
    }
    let len = found.len() as i32;
    let classes = env.new_object_array(len, "java/lang/String", JObject::null())?;
    let methods = env.new_object_array(len, "java/lang/String", JObject::null())?;
    let args = env.new_object_array(len, "java/lang/String", JObject::null())?;
    let addrs = env.new_long_array(len)?;
    let mut raw = Vec::with_capacity(found.len());
    for (i, (n, addr)) in found.iter().enumerate() {
        let i = i as i32;
        let s = env.new_string(&n.class)?;
        env.set_object_array_element(&classes, i, s)?;
        let s = env.new_string(&n.method)?;
        env.set_object_array_element(&methods, i, s)?;
        if let Some(a) = &n.args {
            let s = env.new_string(a)?;
            env.set_object_array_element(&args, i, s)?;
        }
        raw.push(*addr as jlong);
    }
    env.set_long_array_region(&addrs, 0, &raw)?;
    env.call_static_method(
        NATIVE_LOADER,
        "bind",
        "(Ljava/lang/ClassLoader;[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[J)V",
        &[
            JValue::Object(loader),
            JValue::Object(&classes),
            JValue::Object(&methods),
            JValue::Object(&args),
            JValue::Object(&addrs),
        ],
    )?;
    Ok(())
}

/// `NativeLoader.nRegister`: `RegisterNatives` of one method.
extern "system" fn register_native<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    class: JClass<'l>,
    name: JString<'l>,
    desc: JString<'l>,
    addr: jlong,
) {
    let (Ok(name), Ok(desc)) = (env.get_string(&name), env.get_string(&desc)) else {
        return;
    };
    let (name, desc): (String, String) = (name.into(), desc.into());
    let _ = env.register_native_methods(
        &class,
        &[NativeMethod {
            name: name.into(),
            sig: desc.into(),
            fn_ptr: addr as *mut c_void,
        }],
    );
}

/// `NativeLoader.nDefineTrampoline`: defines `JniOnLoad` in `loader` and binds its native.
extern "system" fn define_trampoline<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    loader: JObject<'l>,
    bytes: JByteArray<'l>,
) -> jclass {
    let result = (|| -> jni::errors::Result<JClass<'l>> {
        let bytes = env.convert_byte_array(&bytes)?;
        let class = env.define_class(JNI_ON_LOAD, &loader, &bytes)?;
        register_trampoline(&mut env, &class)?;
        Ok(class)
    })();
    result.map_or(ptr::null_mut(), |c| c.into_raw())
}

/// `JniOnLoad.call`: `JNI_OnLoad(vm, NULL)` at `addr`.
extern "system" fn call_on_load<'l>(env: JNIEnv<'l>, _: JClass<'l>, addr: jlong) -> jint {
    type OnLoad = unsafe extern "system" fn(*mut jni::sys::JavaVM, *mut c_void) -> jint;
    let Ok(vm) = env.get_java_vm() else { return -1 };
    // SAFETY: `addr` is the JNI_OnLoad export of a library we loaded and relocated; it
    // takes the process's JavaVM and a reserved null pointer.
    unsafe {
        std::mem::transmute::<usize, OnLoad>(addr as usize)(
            vm.get_java_vm_pointer(),
            ptr::null_mut(),
        )
    }
}

/// The system font set, for `ASystemFontIterator`.
fn system_fonts() -> Vec<ndk::shim::FontFile> {
    system::fonts().iter().filter_map(font_file).collect()
}

/// `AFontMatcher_match`: the font of the set for the first run of `text`, and its length.
fn match_font(
    family: &str,
    weight: i32,
    italic: bool,
    locales: &str,
    text: &[u16],
) -> Option<(ndk::shim::FontFile, usize)> {
    let (font, run) = system::match_run(family, weight, italic, locales, text)?;
    Some((font_file(font)?, run))
}

/// What an `AFont*` tells of a font of the set (every one has a file).
fn font_file(font: &system::SystemFont) -> Option<ndk::shim::FontFile> {
    use std::os::unix::ffi::OsStrExt;
    let info = fonts::face_info(font.id)?;
    Some(ndk::shim::FontFile {
        path: std::ffi::CString::new(info.file?.as_os_str().as_bytes()).ok()?,
        index: info.ttc_index,
        weight: info.weight.clamp(1, 1000) as u16,
        italic: info.italic,
        locale: font.locale.and_then(|l| std::ffi::CString::new(l).ok()),
        axes: info.axes,
    })
}
