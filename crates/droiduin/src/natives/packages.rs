//! Natives of `droiduin.app.InstalledPackages`: the other installed packages an app sees
//! (`crate::visibility`), the signer certificates of an APK file (as `droiduin install`
//! stores them, for `getPackageArchiveInfo`), and installs and uninstalls for the app's
//! `PackageInstaller`, through the sandbox host when sandboxed (which checks them), else
//! with the same checks here (`crate::install::install_for`); whether microG's package
//! came from the hub's Components page, for its signature rule; and the package of a uid,
//! for a provider's `getCallingPackage` in a call from another app; the app's own App
//! Link states (`system::domains`), for its `DomainVerificationManager`; and a package's
//! install-time translation, for the loader of its code in another app.

use std::{ffi::c_void, path::Path, ptr, sync::OnceLock};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JObjectArray, JString},
    sys::{jboolean, jint, jintArray, jobjectArray, jsize, jstring},
};
use prefix::Prefix;

use crate::{
    Result, install, live_settings, manifest::Manifest, sandbox, translate::AppJar, visibility,
};

const INSTALLED_PACKAGES: &str = "droiduin/app/InstalledPackages";

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(INSTALLED_PACKAGES) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let method = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    const S_S: &str = "(Ljava/lang/String;)Ljava/lang/String;";
    const SS_S: &str = "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;";
    env.register_native_methods(
        INSTALLED_PACKAGES,
        &[
            method(
                "nativeVisible",
                "(Ljava/lang/String;)[Ljava/lang/String;",
                visible as *mut c_void,
            ),
            method("nativeSigners", S_S, signers as *mut c_void),
            method("nativeInstaller", S_S, installer as *mut c_void),
            method("nativeMicrogCertPin", S_S, microg_cert_pin as *mut c_void),
            method(
                "nativeCanInstall",
                "(Ljava/lang/String;)Z",
                can_install as *mut c_void,
            ),
            method(
                "nativeInstall",
                "([Ljava/lang/String;Ljava/lang/String;Z)Ljava/lang/String;",
                install as *mut c_void,
            ),
            method("nativeUninstall", SS_S, uninstall as *mut c_void),
            method(
                "nativeLinkStates",
                "(Ljava/lang/String;[Ljava/lang/String;)[I",
                link_states as *mut c_void,
            ),
            method(
                "nativeInstalledCode",
                "(Ljava/lang/String;)[Ljava/lang/String;",
                installed_code as *mut c_void,
            ),
            method(
                "nativePackageForUid",
                "(I)Ljava/lang/String;",
                package_for_uid as *mut c_void,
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

/// `nativeVisible(own apk)`: name, APK path (as the app sees it) and uid (empty when it has none yet) of each
/// package the app sees, flattened.
extern "system" fn visible(mut env: JNIEnv, _: JClass, apk: JString) -> jobjectArray {
    // The app's package, from its manifest, read once: it does not change while the app runs.
    static PACKAGE: OnceLock<Option<String>> = OnceLock::new();
    let apk = string(&mut env, &apk).unwrap_or_default();
    let package = PACKAGE.get_or_init(|| {
        Manifest::read(Path::new(&apk))
            .inspect_err(|e| eprintln!("W/droiduin: package visibility: {e}"))
            .ok()
            .map(|m| m.package)
    });
    let found = package
        .as_deref()
        .and_then(|me| visibility::visible(&Prefix::from_env().ok()?, me).ok())
        .unwrap_or_default();
    let uids: Vec<String> = found
        .iter()
        .map(|p| p.uid.map(|u| u.to_string()).unwrap_or_default())
        .collect();
    // As the app sees them (`/data/app/<pkg>/base.apk`).
    let apks: Vec<String> = found
        .iter()
        .map(|p| {
            let apk = sandbox::paths::android_path(Path::new(&p.apk));
            apk.to_string_lossy().into_owned()
        })
        .collect();
    let flat: Vec<&str> = found
        .iter()
        .zip(&uids)
        .zip(&apks)
        .flat_map(|((p, uid), apk)| [p.name.as_str(), apk.as_str(), uid.as_str()])
        .collect();
    string_array(&mut env, &flat)
}

/// A `String[]` of `items`, or null when it can't be made.
fn string_array(env: &mut JNIEnv, items: &[&str]) -> jobjectArray {
    let result = (|| {
        let out =
            env.new_object_array(items.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, s) in items.iter().enumerate() {
            let s = env.new_string(s)?;
            env.set_object_array_element(&out, i as jsize, s)?;
        }
        jni::errors::Result::Ok(out.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

/// `nativeInstalledCode(apk)`: for installed package `apk` (its `base.apk`), the install-time
/// jar of its code (empty when not current: a translator update it has not been translated
/// for yet) and the file names of the shared library jars it was translated with; null
/// without a translation. A loader of the package's code under the framework and those
/// libraries sees what the translation saw, so it uses the jar even when partial, rather
/// than translating the package again in every app that loads its code (microG's: 38,000
/// classes, 120 MB).
extern "system" fn installed_code(mut env: JNIEnv, _: JClass, apk: JString) -> jobjectArray {
    let t0 = std::time::Instant::now();
    let Some(jar) = string(&mut env, &apk).and_then(|a| AppJar::installed(Path::new(&a))) else {
        return ptr::null_mut();
    };
    let path = match jar.current {
        true => jar.path.to_string_lossy(),
        false => "".into(),
    };
    if crate::run::verbose() && jar.current {
        eprintln!(
            "I/droiduin: dex load {path} installed, {} us",
            t0.elapsed().as_micros()
        );
    }
    let mut items = vec![path.as_ref()];
    items.extend(jar.libraries.iter().map(String::as_str));
    string_array(&mut env, &items)
}

/// `nativeLinkStates(package, hosts)`: whether the user lets installed `package` open web
/// links (1 or 0), then each host's `DomainVerificationUserState.DOMAIN_STATE_*`: 2 verified,
/// 1 chosen by the user, 0 neither.
extern "system" fn link_states(
    mut env: JNIEnv,
    _: JClass,
    package: JString,
    hosts: JObjectArray,
) -> jintArray {
    use system::domains::{self, Domains};
    let result = (|| {
        let package = string(&mut env, &package).unwrap_or_default();
        let mut names = Vec::new();
        for i in 0..env.get_array_length(&hosts)? {
            let h = JString::from(env.get_object_array_element(&hosts, i)?);
            names.push(string(&mut env, &h).unwrap_or_default());
        }
        let states = Prefix::from_env()
            .map(|p| Domains::read(&p.app_dir(&package)))
            .unwrap_or_default();
        let (allowed, chosen) = live_settings::with(|s| {
            let (allowed, chosen) = s.permissions.link_handling(&package);
            (allowed, chosen.to_vec())
        })
        .unwrap_or((true, Vec::new()));
        let mut out = vec![jint::from(allowed)];
        out.extend(
            names
                .iter()
                .map(|h| match domains::approval(&states, true, &chosen, h) {
                    domains::VERIFIED => 2,
                    domains::SELECTED => 1,
                    _ => 0,
                }),
        );
        let array = env.new_int_array(out.len() as jsize)?;
        env.set_int_array_region(&array, 0, &out)?;
        jni::errors::Result::Ok(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

/// `nativePackageForUid(uid)`: the installed package with app uid `uid` that the app sees
/// (`crate::visibility`), or null. For the uid of a call the app got (the broker stamped it),
/// the app sees the caller: the broker made it so when the caller bound its service or
/// acquired its provider (`system::visibility`); in the sandbox the app's view may not show
/// that yet, so a miss asks the host to bring it up to date first.
extern "system" fn package_for_uid(mut env: JNIEnv, _: JClass, uid: jint) -> jstring {
    let find = |uid: u32| {
        visibility::visible(&Prefix::from_env().ok()?, live_settings::package()?)
            .ok()?
            .into_iter()
            .find(|p| p.uid == Some(uid))
            .map(|p| p.name)
    };
    let found = u32::try_from(uid).ok().and_then(|uid| {
        find(uid).or_else(|| {
            sandbox::host_socket()?;
            sandbox::request(&["system-view"]).ok()?;
            find(uid)
        })
    });
    new_string(&mut env, found.as_deref())
}

/// `nativeSigners(apk)`: the APK's signer certificates in the installed `signatures` format,
/// or null when it is unsigned or unreadable.
extern "system" fn signers(mut env: JNIEnv, _: JClass, apk: JString) -> jstring {
    let text = string(&mut env, &apk).and_then(|apk| {
        crate::signers::signers_text(Path::new(&apk))
            .inspect_err(|e| eprintln!("W/droiduin: {apk}: no signers: {e}"))
            .ok()
            .flatten()
    });
    new_string(&mut env, text.as_deref())
}

/// `nativeInstaller(package)`: the package that installed it, or null.
extern "system" fn installer(mut env: JNIEnv, _: JClass, package: JString) -> jstring {
    let found = string(&mut env, &package)
        .and_then(|p| visibility::installer(&Prefix::from_env().ok()?, &p).ok()?);
    new_string(&mut env, found.as_deref())
}

/// `nativeMicrogCertPin(package)`: for one of microG's packages that the hub's Components page
/// installed (`prefix::microg`), the certificate SHA-256 its signer must have; else null.
extern "system" fn microg_cert_pin(mut env: JNIEnv, _: JClass, package: JString) -> jstring {
    let pin = string(&mut env, &package)
        .filter(|p| prefix::microg::is_reserved(p))
        .and_then(|p| visibility::installer(&Prefix::from_env().ok()?, &p).ok()?)
        .filter(|i| i == prefix::microg::INSTALLER)
        .map(|_| prefix::microg::cert_pin());
    new_string(&mut env, pin.as_deref())
}

/// `nativeCanInstall(package)`: whether the app has the "install unknown apps" access, from
/// the live permissions (the hub's switch reaches a running app).
extern "system" fn can_install(mut env: JNIEnv, _: JClass, package: JString) -> jboolean {
    let allowed = string(&mut env, &package)
        .and_then(|p| live_settings::with(|s| s.permissions.install_packages(&p)))
        .unwrap_or(false);
    allowed.into()
}

/// `nativeInstall(apks, own package, confirm)`: null when installed, else why not; `confirm`:
/// the user confirms it whatever the installer (an install intent).
extern "system" fn install(
    mut env: JNIEnv,
    _: JClass,
    apks: JObjectArray,
    me: JString,
    confirm: jboolean,
) -> jstring {
    let confirm = confirm != 0;
    let Some(me) = string(&mut env, &me) else {
        return new_string(&mut env, Some("no package"));
    };
    let mut paths = Vec::new();
    let n = env.get_array_length(&apks).unwrap_or(0);
    for i in 0..n {
        let Ok(s) = env.get_object_array_element(&apks, i) else {
            break;
        };
        paths.extend(string(&mut env, &JString::from(s)));
    }
    if paths.is_empty() {
        return new_string(&mut env, Some("no APK"));
    }
    let result: Result<()> = match sandbox::host_socket() {
        Some(_) => {
            let mut request = vec!["install"];
            if confirm {
                request.push("--confirm");
            }
            request.extend(paths.iter().map(String::as_str));
            sandbox::request_values(&request, true)
                .map(drop)
                .map_err(Into::into)
        }
        None => {
            let apks: Vec<std::path::PathBuf> = paths.iter().map(Into::into).collect();
            install::install_for(&me, &apks, confirm).map(drop)
        }
    };
    let error = result.err().map(|e| e.to_string());
    new_string(&mut env, error.as_deref())
}

/// `nativeUninstall(package, own package)`: null when uninstalled, else why not.
extern "system" fn uninstall(mut env: JNIEnv, _: JClass, package: JString, me: JString) -> jstring {
    let (Some(package), Some(me)) = (string(&mut env, &package), string(&mut env, &me)) else {
        return new_string(&mut env, Some("no package"));
    };
    let result: Result<()> = match sandbox::host_socket() {
        Some(_) => sandbox::request_values(&["uninstall", &package], true)
            .map(drop)
            .map_err(Into::into),
        None => install::uninstall_for(&me, &package),
    };
    let error = result.err().map(|e| e.to_string());
    new_string(&mut env, error.as_deref())
}
