//! `droiduin.security.Keystore$HostKey` natives: the key that seals the app's Keystore file
//! ([`crate::keystore_key`]).

use std::{ffi::c_void, ptr};

use jni::{JNIEnv, NativeMethod, objects::JClass, sys::jbyteArray};

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    env.register_native_methods(
        "droiduin/security/Keystore$HostKey",
        &[NativeMethod {
            name: "nGet".into(),
            sig: "()[B".into(),
            fn_ptr: get as *mut c_void,
        }],
    )
}

/// The app's 32-byte key, or null when it has none.
extern "system" fn get(env: JNIEnv, _: JClass) -> jbyteArray {
    crate::keystore_key::get()
        .and_then(|key| env.byte_array_from_slice(&key).ok())
        .map_or(ptr::null_mut(), |a| a.into_raw())
}
