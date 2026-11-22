//! Natives of `droiduin.settings.SystemSettings`: the effective settings the framework
//! needs ([`load`], which also installs the Material You color overrides), and
//! `android.provider.Settings` reads and writes over `crate::live_settings`.
//!
//! Namespaces cross as ints: 0 `Settings.Global`, 1 `Secure`, 2 `System`.

use std::{ffi::c_void, ptr};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JString},
    sys::{jboolean, jint, jobjectArray, jsize, jstring},
};
use settings::Namespace;

use super::resources;
use crate::live_settings;

const SYSTEM_SETTINGS: &str = "droiduin/settings/SystemSettings";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(SYSTEM_SETTINGS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    env.register_native_methods(
        SYSTEM_SETTINGS,
        &[
            NativeMethod {
                name: "nativeLoad".into(),
                sig: "()[Ljava/lang/String;".into(),
                fn_ptr: load as *mut c_void,
            },
            NativeMethod {
                name: "nativeLookup".into(),
                sig: "(ILjava/lang/String;)Ljava/lang/String;".into(),
                fn_ptr: lookup as *mut c_void,
            },
            NativeMethod {
                name: "nativePut".into(),
                sig: "(ILjava/lang/String;Ljava/lang/String;)Z".into(),
                fn_ptr: put as *mut c_void,
            },
        ],
    )
}

fn namespace(ns: jint) -> Option<Namespace> {
    match ns {
        0 => Some(Namespace::Global),
        1 => Some(Namespace::Secure),
        2 => Some(Namespace::System),
        _ => None,
    }
}

/// `[uiMode night bits, fontScale, locales (comma-separated BCP-47), animator duration
/// scale, palette key]`, or null before the settings are loaded. The palette key is empty
/// without an accent; the framework compares it to see a palette change. Installs the
/// palette for the resource natives.
extern "system" fn load(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let Some(values) = live_settings::with(|s| {
        let e = &s.effective;
        resources::install_palette(e);
        [
            e.ui_mode_night().to_string(),
            e.font_scale.to_string(),
            e.locales.join(","),
            e.animator_duration_scale.to_string(),
            e.accent
                .map(|a| format!("{a:06x}/{}", e.contrast))
                .unwrap_or_default(),
        ]
    }) else {
        return ptr::null_mut();
    };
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

/// `Settings.<ns>.getString(key)`: null when unset.
extern "system" fn lookup(mut env: JNIEnv, _: JClass, ns: jint, key: JString) -> jstring {
    let (Some(ns), Ok(key)) = (namespace(ns), env.get_string(&key)) else {
        return ptr::null_mut();
    };
    let key = String::from(key);
    live_settings::with(|s| s.effective.lookup(&s.store, ns, &key))
        .flatten()
        .and_then(|v| env.new_string(v).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

/// `Settings.<ns>.putString(key, value)` (null removes): saves the store. False on failure.
extern "system" fn put(
    mut env: JNIEnv,
    _: JClass,
    ns: jint,
    key: JString,
    value: JString,
) -> jboolean {
    let Some(ns) = namespace(ns) else {
        return 0;
    };
    let Ok(key) = env.get_string(&key).map(String::from) else {
        return 0;
    };
    let value = if value.is_null() {
        None
    } else {
        match env.get_string(&value) {
            Ok(v) => Some(String::from(v)),
            Err(_) => return 0,
        }
    };
    match live_settings::put(ns, &key, value.as_deref()) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: Settings.{}.put {key}: {e}", ns.name());
            0
        }
    }
}
