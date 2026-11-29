//! Natives of `droiduin.credentials.CredentialProviders`: a credential provider's app asking
//! to be enabled (`Settings.ACTION_CREDENTIAL_PROVIDER` with its package), confirmed by the
//! user in Droiduin's dialog outside the app (`crate::consent::enable_credential_provider`),
//! and Credential Manager's selector (`crate::credential_selector`).

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObjectArray, JString},
    sys::{jboolean, jint, jintArray},
};

use crate::credential_selector::{self, Kind};

const CLASS: &str = "droiduin/credentials/CredentialProviders";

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
                name: "nativeEnable".into(),
                sig: "(Ljava/lang/String;)Z".into(),
                fn_ptr: enable as *mut c_void,
            },
            NativeMethod {
                name: "nativeSelect".into(),
                sig: "(I[Ljava/lang/String;[Ljava/lang/String;)[I".into(),
                fn_ptr: select as *mut c_void,
            },
        ],
    )
}

/// `nativeEnable(class)`: asks the user to enable the app's provider `class`, blocking until
/// they answer; whether it is enabled now.
extern "system" fn enable(mut env: JNIEnv, _: JClass, class: JString) -> jboolean {
    let Ok(class) = env.get_string(&class).map(String::from) else {
        return 0;
    };
    let on = crate::consent::request_credential_provider(&class).unwrap_or_else(|e| {
        eprintln!("W/droiduin: enabling the credential provider: {e}");
        false
    });
    // The app checks at once (`isEnabledCredentialProviderService`), before the watcher.
    if on && let Err(e) = crate::live_settings::refresh() {
        eprintln!("W/droiduin: settings not read again: {e}");
    }
    on.into()
}

/// `nativeSelect(kind, packages, tokens)`: the selector, blocking until the user answers;
/// `{provider, entry}`, or null when cancelled.
extern "system" fn select(
    mut env: JNIEnv,
    _: JClass,
    kind: jint,
    packages: JObjectArray,
    tokens: JObjectArray,
) -> jintArray {
    let (Some(kind), Ok(packages), Ok(tokens)) = (
        Kind::from_code(kind),
        strings(&mut env, &packages),
        strings(&mut env, &tokens),
    ) else {
        return std::ptr::null_mut();
    };
    if packages.len() != tokens.len() {
        return std::ptr::null_mut();
    }
    let providers: Vec<(String, String)> = packages.into_iter().zip(tokens).collect();
    let picked = credential_selector::request(kind, &providers).unwrap_or_else(|e| {
        eprintln!("W/droiduin: credential selector: {e}");
        None
    });
    let Some((p, e)) = picked else {
        return std::ptr::null_mut();
    };
    let (Ok(p), Ok(e)) = (jint::try_from(p), jint::try_from(e)) else {
        return std::ptr::null_mut();
    };
    match env.new_int_array(2) {
        Ok(out) => {
            if env.set_int_array_region(&out, 0, &[p, e]).is_err() {
                return std::ptr::null_mut();
            }
            out.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn strings(env: &mut JNIEnv, array: &JObjectArray) -> jni::errors::Result<Vec<String>> {
    let n = env.get_array_length(array)?;
    let mut out = Vec::with_capacity(n as usize);
    for i in 0..n {
        let s = JString::from(env.get_object_array_element(array, i)?);
        out.push(env.get_string(&s)?.into());
    }
    Ok(out)
}
