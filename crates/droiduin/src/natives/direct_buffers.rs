//! `droiduin.runtime.DirectBuffers` natives: pinning the arrays behind `allocateDirect`'s
//! direct, array-backed buffers ([`ndk::pinned_buffers`] has the design).
//!
//! Pinning is offered only under G1, whose `G1 Service` thread names it (a critical hold pins
//! a region there; Serial's and Parallel's block every collection, ZGC's every relocation),
//! and once the patched
//! JNI table that lets native code find the buffers is installed (`super::ndk::art_jni`).

use std::{ffi::c_void, fs};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JClass},
    sys::{jboolean, jlong},
};

use crate::ndk::pinned_buffers;

const DIRECT_BUFFERS: &str = "droiduin/runtime/DirectBuffers";

/// Binds the natives; skipped on a class path without the framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(DIRECT_BUFFERS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        DIRECT_BUFFERS,
        &[
            NativeMethod {
                name: "nPinning".into(),
                sig: "()Z".into(),
                fn_ptr: pinning as *mut c_void,
            },
            NativeMethod {
                name: "nPin".into(),
                sig: "([B)J".into(),
                fn_ptr: pin as *mut c_void,
            },
            NativeMethod {
                name: "nUnpin".into(),
                sig: "([BJ)V".into(),
                fn_ptr: unpin as *mut c_void,
            },
        ],
    )
}

/// `nPinning`: whether arrays may stay pinned and native code finds the buffers.
extern "system" fn pinning(env: JNIEnv, _: JClass) -> jboolean {
    // SAFETY: called from Java on this thread, with no exception pending.
    let ok = g1() && super::ndk::art_jni(&env) && unsafe { pinned_buffers::init(env.get_raw()) };
    ok.into()
}

/// Whether the VM runs G1: its service thread exists from VM start.
fn g1() -> bool {
    let Ok(tasks) = fs::read_dir("/proc/self/task") else {
        return false;
    };
    tasks.flatten().any(|t| {
        fs::read(t.path().join("comm")).is_ok_and(|name| name.trim_ascii_end() == b"G1 Service")
    })
}

/// `nPin`: the pinned array's first element's address, or 0.
extern "system" fn pin(env: JNIEnv, _: JClass, array: JByteArray) -> jlong {
    // SAFETY: a live byte[] from Java; `nPinning` (DirectBuffers' class initializer) succeeded
    // before any call.
    unsafe { pinned_buffers::pin(env.get_raw(), array.as_raw()) as jlong }
}

/// `nUnpin`: releases `nPin`'s hold, from the cleaner once no buffer uses the array.
extern "system" fn unpin(env: JNIEnv, _: JClass, array: JByteArray, address: jlong) {
    if address == 0 {
        return;
    }
    // SAFETY: `array` was pinned at `address` and its buffers are unreachable.
    unsafe { pinned_buffers::unpin(env.get_raw(), array.as_raw(), address as *mut c_void) };
}
