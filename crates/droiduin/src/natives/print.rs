//! Natives of `android.print.PrintSpooler`: the desktop's print dialog and printing
//! (`crate::print`). The blocking ones run on the spooler's own threads, never the main one.

use std::{ffi::c_void, path::Path, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JString},
    sys::{jboolean, jint, jobjectArray, jsize},
};

use crate::print;

const CLASS: &str = "android/print/PrintSpooler";
const IO_EXCEPTION: &str = "java/io/IOException";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nAvailable", "()Z", available as *mut c_void),
            native(
                "nPrepare",
                "(Ljava/lang/String;)[Ljava/lang/String;",
                prepare as *mut c_void,
            ),
            native(
                "nPrint",
                "(Ljava/lang/String;Ljava/lang/String;I)Z",
                print as *mut c_void,
            ),
        ],
    )
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(String::from).unwrap_or_default()
}

extern "system" fn available(_: JNIEnv, _: JClass) -> jboolean {
    print::available().into()
}

/// What the user chose (`crate::print::prepare`), null when they cancelled; throws
/// IOException when the dialog can't be shown.
extern "system" fn prepare(mut env: JNIEnv, _: JClass, title: JString) -> jobjectArray {
    let title = string(&mut env, &title);
    let chosen = match print::prepare(&title) {
        Ok(Some(chosen)) => chosen,
        Ok(None) => return ptr::null_mut(),
        Err(e) => {
            let _ = env.throw_new(IO_EXCEPTION, e.to_string());
            return ptr::null_mut();
        }
    };
    let array = (|| -> jni::errors::Result<jobjectArray> {
        let array =
            env.new_object_array(chosen.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, s) in chosen.iter().enumerate() {
            let s = env.new_string(s)?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        Ok(array.into_raw())
    })();
    array.unwrap_or(ptr::null_mut())
}

/// Prints the PDF at `path`: true when printed, false when the user cancelled; throws
/// IOException when the desktop could not print it.
extern "system" fn print(
    mut env: JNIEnv,
    _: JClass,
    title: JString,
    path: JString,
    token: jint,
) -> jboolean {
    let title = string(&mut env, &title);
    let path = string(&mut env, &path);
    match print::print(&title, Path::new(&path), token as u32) {
        Ok(printed) => printed.into(),
        Err(e) => {
            let _ = env.throw_new(IO_EXCEPTION, e.to_string());
            0
        }
    }
}
