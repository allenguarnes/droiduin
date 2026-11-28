//! Natives of `droiduin.app.PinnedShortcuts`: adding the app's shortcut to the app menu,
//! confirmed by the user in Droiduin's dialog outside the app (`crate::consent`), and the
//! shortcuts pinned so far.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::{jboolean, jobjectArray},
};

use crate::consent;

const PINS: &str = "droiduin/app/PinnedShortcuts";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(PINS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        PINS,
        &[
            NativeMethod {
                name: "nativeRequest".into(),
                sig: "(Ljava/lang/String;)Z".into(),
                fn_ptr: request as *mut c_void,
            },
            NativeMethod {
                name: "nativePinned".into(),
                sig: "()[Ljava/lang/String;".into(),
                fn_ptr: pinned as *mut c_void,
            },
        ],
    )
}

/// `nativeRequest(id)`: asks the user to add shortcut `id` (the store's pinned record),
/// blocking until they answer; whether it is pinned.
extern "system" fn request(mut env: JNIEnv, _: JClass, id: JString) -> jboolean {
    let Ok(id) = env.get_string(&id).map(String::from) else {
        return 0;
    };
    consent::request_pin(&id)
        .unwrap_or_else(|e| {
            eprintln!("W/droiduin: pinning a shortcut: {e}");
            false
        })
        .into()
}

/// `nativePinned()`: the ids of the app's pinned shortcuts.
extern "system" fn pinned(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let ids = consent::pinned().unwrap_or_else(|e| {
        eprintln!("W/droiduin: pinned shortcuts: {e}");
        Vec::new()
    });
    super::codec::string_array(&mut env, &ids)
}
