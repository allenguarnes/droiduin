//! `ASurfaceTexture` (libandroid, API 28): the native view of a Java
//! `android.graphics.SurfaceTexture`.
//!
//! On Android both share one native consumer, so attaching in C is attaching in Java. Here
//! the Java object is that consumer (its frames live in a native texture surface and
//! `updateTexImage` uploads the newest one into the app's `GL_TEXTURE_EXTERNAL_OES` texture,
//! `natives/egl/texture.rs`), so an `ASurfaceTexture*` is a global reference to it and each
//! call is the Java method, on the calling thread (attached to the VM if it is not), which
//! must have the GL context current for the GL calls, as on Android. `acquireANativeWindow`
//! is a producer window on the same texture surface, as `new Surface(surfaceTexture)` is.
//!
//! Spec reference: NDK `android/surface_texture.h`, `android/surface_texture_jni.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    ptr,
    sync::OnceLock,
};

use jni::{
    JNIEnv,
    objects::{GlobalRef, JFloatArray, JMethodID, JObject},
    signature::{Primitive, ReturnType},
    sys::{self, jvalue},
};

use super::{
    android::{VM, clear, env},
    window,
};

const CLASS: &str = "android/graphics/SurfaceTexture";

/// `INVALID_OPERATION` (`-ENOSYS`): attaching an attached texture, detaching a detached one.
const INVALID_OPERATION: c_int = -38;
/// `NO_INIT` (`-ENODEV`): the SurfaceTexture was released (abandoned).
const NO_INIT: c_int = -19;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASurfaceTexture_fromSurfaceTexture" => from_surface_texture as *const () as usize,
        b"ASurfaceTexture_release" => release as *const () as usize,
        b"ASurfaceTexture_acquireANativeWindow" => acquire_window as *const () as usize,
        b"ASurfaceTexture_attachToGLContext" => attach as *const () as usize,
        b"ASurfaceTexture_detachFromGLContext" => detach as *const () as usize,
        b"ASurfaceTexture_updateTexImage" => update_tex_image as *const () as usize,
        b"ASurfaceTexture_getTransformMatrix" => transform_matrix as *const () as usize,
        b"ASurfaceTexture_getTimestamp" => timestamp as *const () as usize,
        _ => return None,
    })
}

/// The Java methods each call is.
struct Methods {
    attach: JMethodID,
    detach: JMethodID,
    update: JMethodID,
    transform: JMethodID,
    timestamp: JMethodID,
    handle: JMethodID,
}

static METHODS: OnceLock<Methods> = OnceLock::new();

fn methods(env: &mut JNIEnv) -> jni::errors::Result<&'static Methods> {
    if let Some(m) = METHODS.get() {
        return Ok(m);
    }
    let class = env.find_class(CLASS)?;
    let m = Methods {
        attach: env.get_method_id(&class, "attachToGLContext", "(I)V")?,
        detach: env.get_method_id(&class, "detachFromGLContext", "()V")?,
        update: env.get_method_id(&class, "updateTexImage", "()V")?,
        transform: env.get_method_id(&class, "getTransformMatrix", "([F)V")?,
        timestamp: env.get_method_id(&class, "getTimestamp", "()J")?,
        handle: env.get_method_id(&class, "nativeHandle", "()J")?,
    };
    let _ = env.delete_local_ref(class);
    Ok(METHODS.get_or_init(|| m))
}

/// An `ASurfaceTexture*`.
struct SurfaceTexture {
    object: GlobalRef,
    /// The `float[16]` `getTransformMatrix` fills, reused.
    matrix: GlobalRef,
}

/// # Safety
/// JNI calling convention.
unsafe extern "C" fn from_surface_texture(
    env: *mut sys::JNIEnv,
    object: sys::jobject,
) -> *mut c_void {
    // SAFETY: per the contract.
    let (Some(mut env), false) = (unsafe { self::env(env) }, object.is_null()) else {
        return ptr::null_mut();
    };
    // SAFETY: a live reference from the caller.
    let object = unsafe { JObject::from_raw(object) };
    let made = (|| -> jni::errors::Result<SurfaceTexture> {
        methods(&mut env)?;
        let matrix = env.new_float_array(16)?;
        Ok(SurfaceTexture {
            object: env.new_global_ref(&object)?,
            matrix: env.new_global_ref(&matrix)?,
        })
    })();
    match made {
        Ok(st) => Box::into_raw(Box::new(st)).cast(),
        Err(_) => {
            clear(&mut env);
            ptr::null_mut()
        }
    }
}

/// Runs `f`, the call named `what`, with the calling thread's `JNIEnv` (attaching it) and
/// `st`'s state; `None` when there is no VM or `f` threw: the exception is cleared and
/// logged in a line, as Android logs these errors (attaching twice is an app's probe).
///
/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe fn with<R>(
    st: *mut c_void,
    what: &str,
    f: impl FnOnce(&mut JNIEnv, &SurfaceTexture, &Methods) -> jni::errors::Result<R>,
) -> Option<R> {
    let (Some(vm), Some(m), false) = (VM.get(), METHODS.get(), st.is_null()) else {
        return None;
    };
    // SAFETY: per the contract.
    let st = unsafe { &*(st as *const SurfaceTexture) };
    let mut env = vm.attach_current_thread_permanently().ok()?;
    match f(&mut env, st, m) {
        Ok(r) => Some(r),
        Err(_) => {
            if env.exception_check().unwrap_or(false) {
                let _ = env.exception_clear();
            }
            eprintln!("W/droiduin: ASurfaceTexture_{what} failed");
            None
        }
    }
}

/// Calls the `()V`/`(I)V` method `id` of `st`'s object.
fn call_void(
    env: &mut JNIEnv,
    st: &SurfaceTexture,
    id: JMethodID,
    args: &[jvalue],
) -> jni::errors::Result<()> {
    // SAFETY: `id` is a SurfaceTexture method whose parameters `args` match, returning void.
    unsafe {
        env.call_method_unchecked(
            st.object.as_obj(),
            id,
            ReturnType::Primitive(Primitive::Void),
            args,
        )
    }
    .map(drop)
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`, given up here. The Java object stays.
unsafe extern "C" fn release(st: *mut c_void) {
    if !st.is_null() {
        // SAFETY: per the contract; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(st as *mut SurfaceTexture) });
    }
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe extern "C" fn acquire_window(st: *mut c_void) -> *mut c_void {
    // SAFETY: per the contract.
    let handle = unsafe {
        with(st, "acquireANativeWindow", |env, st, m| {
            env.call_method_unchecked(
                st.object.as_obj(),
                m.handle,
                ReturnType::Primitive(Primitive::Long),
                &[],
            )?
            .j()
        })
    };
    handle.map_or(ptr::null_mut(), window::from_handle)
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe extern "C" fn attach(st: *mut c_void, tex_name: u32) -> c_int {
    let arg = jvalue {
        i: tex_name as sys::jint,
    };
    // SAFETY: per the contract.
    match unsafe {
        with(st, "attachToGLContext", |env, st, m| {
            call_void(env, st, m.attach, &[arg])
        })
    } {
        Some(()) => 0,
        None => INVALID_OPERATION,
    }
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe extern "C" fn detach(st: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    match unsafe {
        with(st, "detachFromGLContext", |env, st, m| {
            call_void(env, st, m.detach, &[])
        })
    } {
        Some(()) => 0,
        None => INVALID_OPERATION,
    }
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe extern "C" fn update_tex_image(st: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    match unsafe {
        with(st, "updateTexImage", |env, st, m| {
            call_void(env, st, m.update, &[])
        })
    } {
        Some(()) => 0,
        None => NO_INIT,
    }
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`; `mtx` holds 16 floats.
unsafe extern "C" fn transform_matrix(st: *mut c_void, mtx: *mut f32) {
    if mtx.is_null() {
        return;
    }
    // SAFETY: per the contract.
    let got = unsafe { with(st, "getTransformMatrix", read_matrix) };
    if let Some(out) = got {
        // SAFETY: per the contract.
        unsafe { ptr::copy_nonoverlapping(out.as_ptr(), mtx, 16) };
    }
}

/// `getTransformMatrix` into `st`'s array, then out of it.
fn read_matrix(
    env: &mut JNIEnv,
    st: &SurfaceTexture,
    m: &Methods,
) -> jni::errors::Result<[f32; 16]> {
    let arg = jvalue {
        l: st.matrix.as_obj().as_raw(),
    };
    call_void(env, st, m.transform, &[arg])?;
    // SAFETY: the global reference is to the float[16] made with it; dropping the wrapper
    // deletes nothing.
    let array = unsafe { JFloatArray::from_raw(st.matrix.as_obj().as_raw()) };
    let mut out = [0f32; 16];
    env.get_float_array_region(&array, 0, &mut out)?;
    Ok(out)
}

/// # Safety
/// `st` is a live `ASurfaceTexture*`.
unsafe extern "C" fn timestamp(st: *mut c_void) -> i64 {
    // SAFETY: per the contract.
    unsafe {
        with(st, "getTimestamp", |env, st, m| {
            env.call_method_unchecked(
                st.object.as_obj(),
                m.timestamp,
                ReturnType::Primitive(Primitive::Long),
                &[],
            )?
            .j()
        })
    }
    .unwrap_or(0)
}
