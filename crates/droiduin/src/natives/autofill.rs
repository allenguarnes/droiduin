//! Natives of `droiduin.app.AutofillServices`: an autofill service's app asking to be the
//! one apps fill with (`Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE`), confirmed by the user
//! in Droiduin's dialog outside the app, and giving it up
//! (`AutofillManager.disableAutofillServices`); both in `crate::consent`.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::jboolean,
};

use crate::consent;

const CLASS: &str = "droiduin/app/AutofillServices";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CLASS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        CLASS,
        &[
            NativeMethod {
                name: "nativeRequest".into(),
                sig: "(Ljava/lang/String;)Z".into(),
                fn_ptr: request as *mut c_void,
            },
            NativeMethod {
                name: "nativeDisable".into(),
                sig: "()V".into(),
                fn_ptr: disable as *mut c_void,
            },
        ],
    )
}

/// `nativeRequest(class)`: asks the user to make the app's service `class` the autofill
/// service, blocking until they answer; whether it is now.
extern "system" fn request(mut env: JNIEnv, _: JClass, class: JString) -> jboolean {
    let Ok(class) = env.get_string(&class).map(String::from) else {
        return 0;
    };
    let set = consent::request_autofill_service(&class).unwrap_or_else(|e| {
        eprintln!("W/droiduin: choosing the autofill service: {e}");
        false
    });
    // The app checks at once (`hasEnabledAutofillServices`), before the watcher's report.
    if set && let Err(e) = crate::live_settings::refresh() {
        eprintln!("W/droiduin: settings not read again: {e}");
    }
    set.into()
}

/// `nativeDisable()`: the app's own service is no longer the autofill service.
extern "system" fn disable(_: JNIEnv, _: JClass) {
    if let Err(e) = consent::disable_autofill() {
        eprintln!("W/droiduin: disabling autofill: {e}");
    }
}
