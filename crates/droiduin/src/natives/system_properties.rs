//! `android.os.SystemProperties` natives: system property reads, answered by
//! `crate::device` (the app's device identity, then Droiduin's own properties), the same
//! values native code gets from `__system_property_get`.

use std::{ffi::c_void, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::jstring,
};

const CLASS: &str = "android/os/SystemProperties";

/// Binds the natives; nothing when the class path has no framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CLASS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        CLASS,
        &[NativeMethod {
            name: "nativeGet".into(),
            sig: "(Ljava/lang/String;)Ljava/lang/String;".into(),
            fn_ptr: get as *mut c_void,
        }],
    )
}

/// `nativeGet(name)`: the value, or null when the property is not set.
extern "system" fn get<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, name: JString<'l>) -> jstring {
    if name.is_null() {
        return ptr::null_mut();
    }
    let Ok(name) = env.get_string(&name).map(String::from) else {
        return ptr::null_mut();
    };
    crate::device::property(&name)
        .and_then(|v| env.new_string(v).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}
