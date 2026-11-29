//! `android.os.SystemProperties` natives: system property reads, answered by
//! `crate::device` (the app's device identity, then Droiduin's own properties), the same
//! values native code gets from `__system_property_get`, and the list plain `getprop` prints.
//! Registering hands `crate::device` the VM, which answers the time zone and locale ones.

use std::{ffi::c_void, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JString},
    sys::{jobjectArray, jsize, jstring},
};

const CLASS: &str = "android/os/SystemProperties";

/// Binds the natives; nothing when the class path has no framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CLASS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    crate::device::set_vm(env.get_java_vm()?);
    env.register_native_methods(
        CLASS,
        &[
            NativeMethod {
                name: "nativeGet".into(),
                sig: "(Ljava/lang/String;)Ljava/lang/String;".into(),
                fn_ptr: get as *mut c_void,
            },
            NativeMethod {
                name: "nativeList".into(),
                sig: "()[Ljava/lang/String;".into(),
                fn_ptr: list as *mut c_void,
            },
        ],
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

/// `nativeList()`: every property set as name, value, name, value, ..., sorted by name; null
/// (with the exception pending) when the array can't be made.
extern "system" fn list<'l>(mut env: JNIEnv<'l>, _: JClass<'l>) -> jobjectArray {
    let all = crate::device::all();
    let fill = |env: &mut JNIEnv<'l>| -> jni::errors::Result<jobjectArray> {
        let array = env.new_object_array(
            (all.len() * 2) as jsize,
            "java/lang/String",
            JObject::null(),
        )?;
        for (i, (name, value)) in all.iter().enumerate() {
            for (j, s) in [name.as_str(), value].into_iter().enumerate() {
                let s = env.new_string(s)?;
                env.set_object_array_element(&array, (i * 2 + j) as jsize, &s)?;
                env.delete_local_ref(s)?;
            }
        }
        Ok(array.into_raw())
    };
    fill(&mut env).unwrap_or(ptr::null_mut())
}
