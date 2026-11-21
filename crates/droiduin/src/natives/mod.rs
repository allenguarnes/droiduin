//! Rust implementations of the framework's `native` methods, bound with `RegisterNatives`.
//! One submodule per Java area, each with its own `register`; [`register`] calls them all.

use std::{ffi::c_void, ptr};

use jni::{JNIEnv, NativeMethod, objects::JClass, sys};

mod message_queue;

/// Binds the `native` methods of `droiduin.Native` (framework/src) to Rust.
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    message_queue::register(env)?;
    env.register_native_methods(
        "droiduin/Native",
        &[NativeMethod {
            name: "hello".into(),
            sig: "()Ljava/lang/String;".into(),
            fn_ptr: native_hello as *mut c_void,
        }],
    )
}

extern "system" fn native_hello<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> sys::jstring {
    env.new_string("Hello from Rust")
        .map_or(ptr::null_mut(), |s| s.into_raw())
}
