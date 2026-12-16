//! Natives of `droiduin.settings.SystemSettings`: the effective settings the framework
//! needs ([`load`], which also installs the Material You color overrides), and
//! `android.provider.Settings` reads and writes over `crate::live_settings`, and the app's
//! own languages and supported languages (`android.app.LocaleManager`), kept per app in the
//! permissions file, and the HTTP proxy (`android.net.Proxy`, from the same file's
//! `[network]`).
//!
//! Namespaces cross as ints: 0 `Settings.Global`, 1 `Secure`, 2 `System`, and 3 Droiduin's
//! own keys, which the framework reads (who picks files, `droiduin.picker_app`) and never
//! writes.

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
            NativeMethod {
                name: "nativeInit".into(),
                sig: "(Ljava/lang/String;)V".into(),
                fn_ptr: init as *mut c_void,
            },
            NativeMethod {
                name: "nativeAppLocales".into(),
                sig: "(Ljava/lang/String;)Ljava/lang/String;".into(),
                fn_ptr: app_locales as *mut c_void,
            },
            NativeMethod {
                name: "nativeSetAppLocales".into(),
                sig: "(Ljava/lang/String;)Z".into(),
                fn_ptr: set_app_locales as *mut c_void,
            },
            NativeMethod {
                name: "nativeLocaleConfig".into(),
                sig: "()Ljava/lang/String;".into(),
                fn_ptr: locale_config as *mut c_void,
            },
            NativeMethod {
                name: "nativeSetLocaleConfig".into(),
                sig: "(Ljava/lang/String;)Z".into(),
                fn_ptr: set_locale_config as *mut c_void,
            },
            NativeMethod {
                name: "nativeHttpProxy".into(),
                sig: "()[Ljava/lang/String;".into(),
                fn_ptr: http_proxy as *mut c_void,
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
/// scale, palette key, the app's own locales (empty: the system's)]`, or null before the
/// settings are loaded. The palette key is empty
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
            live_settings::package()
                .map(|p| s.permissions.locales(p).join(","))
                .unwrap_or_default(),
        ]
    }) else {
        return ptr::null_mut();
    };
    string_array(&mut env, &values)
}

/// `values` as a `String[]`; null on failure.
fn string_array(env: &mut JNIEnv, values: &[String]) -> jobjectArray {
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

/// `nativeHttpProxy()`: `[host, port, bypass list (comma-separated)]` of the user's HTTP
/// proxy, or null for none (or before the settings are loaded).
extern "system" fn http_proxy(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let values = live_settings::with(|s| {
        let p = &s.permissions.proxy;
        p.http.as_ref().map(|server| {
            [
                server.host.clone(),
                server.port.to_string(),
                p.http_bypass.join(","),
            ]
        })
    });
    match values.flatten() {
        Some(values) => string_array(&mut env, &values),
        None => ptr::null_mut(),
    }
}

/// `Settings.<ns>.getString(key)`, and Droiduin's own keys (3): null when unset.
extern "system" fn lookup(mut env: JNIEnv, _: JClass, ns: jint, key: JString) -> jstring {
    let ns = match ns {
        3 => Some(Namespace::Droiduin),
        n => namespace(n),
    };
    let (Some(ns), Ok(key)) = (ns, env.get_string(&key)) else {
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

fn string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(String::from)
}

fn new_string(env: &mut JNIEnv, s: Option<String>) -> jstring {
    s.and_then(|s| env.new_string(s).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

/// `nativeInit(package)`: names the app, before the first [`load`] reads its languages.
extern "system" fn init(mut env: JNIEnv, _: JClass, package: JString) {
    if let Some(package) = string(&mut env, &package) {
        live_settings::set_package(package);
    }
}

/// `nativeAppLocales(package)`: the languages `package` chose for itself, comma-separated
/// (empty when it follows the system's); null before the settings are loaded.
extern "system" fn app_locales(mut env: JNIEnv, _: JClass, package: JString) -> jstring {
    let Some(package) = string(&mut env, &package) else {
        return ptr::null_mut();
    };
    let tags = live_settings::with(|s| s.permissions.locales(&package).join(","));
    new_string(&mut env, tags)
}

/// `nativeSetAppLocales(tags)`: sets the app's own languages. False when a tag is malformed
/// or the file could not be written.
extern "system" fn set_app_locales(mut env: JNIEnv, _: JClass, tags: JString) -> jboolean {
    let Some(tags) = string(&mut env, &tags).and_then(|t| settings::parse_locale_tags(&t)) else {
        return 0;
    };
    match live_settings::set_locales(tags) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: setApplicationLocales: {e}");
            0
        }
    }
}

/// `nativeLocaleConfig()`: the languages the app said it supports, comma-separated; null
/// when it set none.
extern "system" fn locale_config(mut env: JNIEnv, _: JClass) -> jstring {
    let tags = live_settings::package().and_then(|p| {
        live_settings::with(|s| s.permissions.locale_config(p).map(|t| t.join(","))).flatten()
    });
    new_string(&mut env, tags)
}

/// `nativeSetLocaleConfig(tags)`: sets (null: removes) the languages the app says it
/// supports. False when a tag is malformed or the file could not be written.
extern "system" fn set_locale_config(mut env: JNIEnv, _: JClass, tags: JString) -> jboolean {
    let tags = match string(&mut env, &tags) {
        Some(t) => match settings::parse_locale_tags(&t) {
            Some(tags) => Some(tags),
            None => return 0,
        },
        None => None,
    };
    match live_settings::set_locale_config(tags) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: setOverrideLocaleConfig: {e}");
            0
        }
    }
}
