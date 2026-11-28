//! Natives of `droiduin.app.AccountChooser`: Android's account chooser, shown by Droiduin
//! outside the app (`crate::consent`), which also makes the user's pick visible to the app;
//! and the "grant credentials" prompt, which lets the app have an account's tokens.

use std::{ffi::c_void, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JObjectArray, JString},
    sys::{jboolean, jobjectArray, jsize},
};

use crate::consent::{self, AccountRequest, Choice};

const CHOOSER: &str = "droiduin/app/AccountChooser";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CHOOSER) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        CHOOSER,
        &[
            NativeMethod {
                name: "nativeChoose".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;)\
                      [Ljava/lang/String;"
                    .into(),
                fn_ptr: choose as *mut c_void,
            },
            NativeMethod {
                name: "nativeAdded".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;)Z".into(),
                fn_ptr: added as *mut c_void,
            },
            NativeMethod {
                name: "nativeGrantCredentials".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z".into(),
                fn_ptr: grant_credentials as *mut c_void,
            },
        ],
    )
}

fn string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(String::from)
}

/// The strings of `array`; `None` for null.
fn strings(env: &mut JNIEnv, array: &JObjectArray) -> Option<Vec<String>> {
    if array.is_null() {
        return None;
    }
    let len = env.get_array_length(array).unwrap_or(0);
    let mut out = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        if let Ok(o) = env.get_object_array_element(array, i)
            && let Some(s) = string(env, &JString::from(o))
        {
            out.push(s);
        }
    }
    Some(out)
}

/// `nativeChoose(title, addType, types, accounts)`: the chooser (types and accounts null for
/// any; accounts as type, name pairs), blocking until the user answers: `["account", type,
/// name]`, `["add"]`, or an empty array when cancelled.
extern "system" fn choose(
    mut env: JNIEnv,
    _: JClass,
    title: JString,
    add_type: JString,
    types: JObjectArray,
    accounts: JObjectArray,
) -> jobjectArray {
    let request = AccountRequest {
        title: string(&mut env, &title),
        add_type: string(&mut env, &add_type),
        types: strings(&mut env, &types),
        accounts: strings(&mut env, &accounts).map(|a| {
            a.as_chunks::<2>()
                .0
                .iter()
                .map(|[kind, name]| (kind.clone(), name.clone()))
                .collect()
        }),
    };
    let choice = consent::choose(&request).unwrap_or_else(|e| {
        eprintln!("W/droiduin: account chooser: {e}");
        Choice::Cancelled
    });
    let values = choice.values();
    let result = (|| {
        let array =
            env.new_object_array(values.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, v) in values.iter().enumerate() {
            let s = env.new_string(v)?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        Ok::<_, jni::errors::Error>(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

/// `nativeAdded(type, name)`: the app added this account after the user chose "Add account";
/// whether it became visible to the app.
extern "system" fn added(mut env: JNIEnv, _: JClass, kind: JString, name: JString) -> jboolean {
    let (Some(kind), Some(name)) = (string(&mut env, &kind), string(&mut env, &name)) else {
        return 0;
    };
    match consent::added(&kind, &name) {
        Ok(made) => made.into(),
        Err(e) => {
            eprintln!("W/droiduin: account chooser: {e}");
            0
        }
    }
}

/// `nativeGrantCredentials(type, name, tokenType)`: the "grant credentials" prompt, blocking
/// until the user answers; whether the app may now have the tokens.
extern "system" fn grant_credentials(
    mut env: JNIEnv,
    _: JClass,
    kind: JString,
    name: JString,
    token_type: JString,
) -> jboolean {
    let (Some(kind), Some(name), Some(token_type)) = (
        string(&mut env, &kind),
        string(&mut env, &name),
        string(&mut env, &token_type),
    ) else {
        return 0;
    };
    match consent::grant(&kind, &name, &token_type) {
        Ok(granted) => granted.into(),
        Err(e) => {
            eprintln!("W/droiduin: grant credentials: {e}");
            0
        }
    }
}
