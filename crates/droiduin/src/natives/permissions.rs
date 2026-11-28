//! Natives of `droiduin.app.Permissions`: the app's runtime permissions from the snapshot
//! `crate::live_settings` keeps (the prefix's `permissions.toml`), its own answers written
//! back (those it may store without the user), and the user's asked in Droiduin's dialog
//! (`crate::consent`). Groups and answers cross as their `settings` keys (`location`,
//! `private`, ...). The platform's install-time permissions' protection levels come from
//! framework-res's manifest (`crate::components::permission_defs`), read once from the copy
//! the app's resources already have open.

use std::{collections::HashMap, ffi::c_void, ptr, sync::OnceLock};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JObjectArray, JString},
    sys::{jboolean, jdoubleArray, jint, jobjectArray, jsize, jstring},
};
use settings::{Grant, Group};

use crate::live_settings;

const PERMISSIONS: &str = "droiduin/app/Permissions";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(PERMISSIONS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let method = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        PERMISSIONS,
        &[
            method("nativeInit", "(Ljava/lang/String;)V", init as *mut c_void),
            method(
                "nativeDeclare",
                "([Ljava/lang/String;)V",
                declare as *mut c_void,
            ),
            method(
                "nativeGroup",
                "(Ljava/lang/String;)Ljava/lang/String;",
                group as *mut c_void,
            ),
            method(
                "nativeGrant",
                "(Ljava/lang/String;)Ljava/lang/String;",
                grant as *mut c_void,
            ),
            method(
                "nativeDefaultGrant",
                "(Ljava/lang/String;)Ljava/lang/String;",
                default_grant as *mut c_void,
            ),
            method(
                "nativeChoices",
                "(Ljava/lang/String;)[Ljava/lang/String;",
                choices as *mut c_void,
            ),
            method(
                "nativeAsk",
                "(Ljava/lang/String;)Ljava/lang/String;",
                ask as *mut c_void,
            ),
            method(
                "nativeSetGrant",
                "(Ljava/lang/String;Ljava/lang/String;)Z",
                set_grant as *mut c_void,
            ),
            method("nativeStandIn", "()[D", stand_in as *mut c_void),
            method(
                "nativeProtection",
                "(Ljava/lang/String;Ljava/lang/String;)I",
                protection as *mut c_void,
            ),
            method(
                "nativeRecordAccess",
                "(Ljava/lang/String;)V",
                record_access as *mut c_void,
            ),
        ],
    )
}

fn string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(String::from)
}

fn new_string(env: &mut JNIEnv, s: Option<&str>) -> jstring {
    s.and_then(|s| env.new_string(s).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

fn group_arg(env: &mut JNIEnv, s: &JString) -> Option<Group> {
    string(env, s).and_then(|k| Group::from_key(&k))
}

/// `nativeInit(package)`: names the app.
extern "system" fn init(mut env: JNIEnv, _: JClass, package: JString) {
    if let Some(package) = string(&mut env, &package) {
        live_settings::set_package(package);
    }
}

/// `nativeDeclare(requested permissions)`: records the app's groups for the hub.
extern "system" fn declare(mut env: JNIEnv, _: JClass, requested: JObjectArray) {
    let mut names = Vec::new();
    let len = env.get_array_length(&requested).unwrap_or(0);
    for i in 0..len {
        if let Ok(o) = env.get_object_array_element(&requested, i)
            && let Some(s) = string(&mut env, &JString::from(o))
        {
            names.push(s);
        }
    }
    let declared = Group::declared_by(names.iter().map(String::as_str));
    if let Err(e) = live_settings::declare(declared) {
        eprintln!("W/droiduin: recording the app's permissions: {e}");
    }
}

/// The group of a permission, or null for a normal one.
extern "system" fn group(mut env: JNIEnv, _: JClass, permission: JString) -> jstring {
    let g = string(&mut env, &permission).and_then(|p| Group::of(&p));
    new_string(&mut env, g.map(Group::key))
}

/// `nativeProtection(framework-res.apk, permission)`: the `android:protectionLevel` the
/// platform's manifest gives `permission`, or -1 when the platform doesn't define it. The
/// manifest is read on the first call (the path then given).
extern "system" fn protection(
    mut env: JNIEnv,
    _: JClass,
    framework_res: JString,
    permission: JString,
) -> jint {
    static PLATFORM: OnceLock<HashMap<String, u32>> = OnceLock::new();
    let Some(permission) = string(&mut env, &permission) else {
        return -1;
    };
    let levels = PLATFORM.get_or_init(|| {
        let Some(apk) = string(&mut env, &framework_res) else {
            return HashMap::new();
        };
        let defs = crate::natives::resources::read_shared(&apk, "AndroidManifest.xml")
            .map_err(Box::<dyn std::error::Error>::from)
            .and_then(|axml| crate::components::permission_defs(&axml));
        match defs {
            Ok(defs) => defs.into_iter().map(|p| (p.name, p.protection)).collect(),
            Err(e) => {
                eprintln!("W/droiduin: the platform's permissions: {e}");
                HashMap::new()
            }
        }
    });
    levels.get(&permission).map_or(-1, |&l| l as jint)
}

/// The app's stored answer for a group, or null when not asked.
extern "system" fn grant(mut env: JNIEnv, _: JClass, group: JString) -> jstring {
    let answer = group_arg(&mut env, &group).and_then(|g| {
        let package = live_settings::package()?;
        live_settings::with(|s| s.permissions.grant(package, g)).flatten()
    });
    new_string(&mut env, answer.map(Grant::key))
}

/// The answer a new request for a group gets without asking, or null when the user is
/// asked.
extern "system" fn default_grant(mut env: JNIEnv, _: JClass, group: JString) -> jstring {
    let n = live_settings::with(|s| s.permissions.new_requests).unwrap_or_default();
    let answer = group_arg(&mut env, &group).and_then(|g| g.default_grant(n));
    new_string(&mut env, answer.map(Grant::key))
}

/// The answers a dialog offers for a group, in order.
extern "system" fn choices(mut env: JNIEnv, _: JClass, group: JString) -> jobjectArray {
    let choices = group_arg(&mut env, &group).map_or(&[][..], Group::choices);
    let result = (|| {
        let array =
            env.new_object_array(choices.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, c) in choices.iter().enumerate() {
            let s = env.new_string(c.key())?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        Ok::<_, jni::errors::Error>(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

/// Asks the user for a group in Droiduin's permission dialog, outside the app, which stores
/// the answer (`crate::consent`); blocks until the user answers. The stored answer, or null
/// when the user dismissed the dialog (or it could not be shown).
extern "system" fn ask(mut env: JNIEnv, _: JClass, group: JString) -> jstring {
    let Some(g) = group_arg(&mut env, &group) else {
        return ptr::null_mut();
    };
    let answer = live_settings::ask(g).unwrap_or_else(|e| {
        eprintln!("W/droiduin: asking for {}: {e}", g.key());
        None
    });
    new_string(&mut env, answer.map(Grant::key))
}

/// Stores the app's answer; false if it could not be written (or the user's alone to give).
extern "system" fn set_grant(
    mut env: JNIEnv,
    _: JClass,
    group: JString,
    grant: JString,
) -> jboolean {
    let g = group_arg(&mut env, &group);
    let answer = string(&mut env, &grant).and_then(|k| Grant::from_key(&k));
    let (Some(g), Some(answer)) = (g, answer) else {
        return 0;
    };
    match live_settings::set_grant(g, answer) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: storing {}: {e}", g.key());
            0
        }
    }
}

/// `[latitude, longitude]` of the stand-in place.
extern "system" fn stand_in(env: JNIEnv, _: JClass) -> jdoubleArray {
    let place = live_settings::with(|s| s.permissions.stand_in.clone()).unwrap_or_default();
    let Ok(array) = env.new_double_array(2) else {
        return ptr::null_mut();
    };
    if env
        .set_double_array_region(&array, 0, &[place.latitude, place.longitude])
        .is_err()
    {
        return ptr::null_mut();
    }
    array.into_raw()
}

/// Records a real access to a group (the Java side throttles).
extern "system" fn record_access(mut env: JNIEnv, _: JClass, group: JString) {
    if let Some(g) = group_arg(&mut env, &group)
        && let Err(e) = live_settings::record_access(g)
    {
        eprintln!("W/droiduin: recording {} access: {e}", g.key());
    }
}
