//! Package visibility (Android 11+): which other installed packages an app sees. An app sees
//! every package when it targets API 29 or lower (visibility applies from API 30 on) or
//! requests `QUERY_ALL_PACKAGES`, else those its manifest's `<queries><package>` names, those
//! it installed itself (the installer in `packages.list`, written by `droiduin install
//! --installer`, which every sandbox can read: the app sees a package it installed even while
//! that package's app dir isn't bound in), and the force-queryable system packages. The
//! framework's PackageManager answers from this list, and the sandbox binds these packages'
//! app dirs in, read-only, so the app can read their APKs and code (microG's Dynamite modules
//! load from its APK into the app, as on Android).
//!
//! Force-queryable follows AOSP `AppsFilterImpl.addPackageInternal`: a system package whose
//! manifest says `<application android:forceQueryable="true">` is visible to every app (as
//! Google Play services and the Play Store are on a phone). Droiduin's system packages are the
//! ones the hub's Components page installs (installer `prefix::microg::INSTALLER`, which
//! `droiduin install` takes only for microG's packages signed with its pinned certificate,
//! `crate::signers::check_reserved`); an app's own `forceQueryable` counts for nothing, as
//! on Android.
//!
//! Spec: <https://developer.android.com/training/package-visibility>. Not here: `<queries>`
//! `<intent>` and `<provider>` elements, and packages that interact with the app.

use std::{
    fs, io,
    path::{Path, PathBuf},
    sync::{Mutex, PoisonError},
    time::SystemTime,
};

use prefix::{
    Prefix, microg,
    packages::{self, Package},
};

use crate::manifest::Manifest;

const QUERY_ALL_PACKAGES: &str = "android.permission.QUERY_ALL_PACKAGES";

/// The first API level whose apps see only some packages (Android 11, `R`).
const FILTERED_FROM_SDK: i64 = 30;

/// The installed packages other than itself that the app of `manifest` sees.
pub(crate) fn visible(prefix: &Prefix, manifest: &Manifest) -> io::Result<Vec<Package>> {
    let all = manifest.target_sdk < FILTERED_FROM_SDK
        || manifest.permissions.iter().any(|p| p == QUERY_ALL_PACKAGES);
    let me = &manifest.package;
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .filter(|p| &p.name != me)
        .filter(|p| all || sees(me, &manifest.queries, p, force_queryable))
        .collect())
}

/// Whether app `me`, filtered, sees package `p`: its `<queries>` names it, it installed it, or
/// `p` is a system package whose APK `force_queryable` says is force-queryable.
fn sees(
    me: &str,
    queries: &[String],
    p: &Package,
    force_queryable: impl FnOnce(&Path) -> bool,
) -> bool {
    queries.contains(&p.name)
        || p.installer.as_deref() == Some(me)
        || (p.installer.as_deref() == Some(microg::INSTALLER) && force_queryable(Path::new(&p.apk)))
}

/// `<application android:forceQueryable>` of the APK at `apk` (false if unreadable), parsed
/// once per version of the file: PackageManager asks on every query, and GmsCore's manifest
/// takes milliseconds to parse.
fn force_queryable(apk: &Path) -> bool {
    static SEEN: Mutex<Vec<(PathBuf, SystemTime, bool)>> = Mutex::new(Vec::new());
    let Ok(modified) = fs::metadata(apk).and_then(|m| m.modified()) else {
        return false;
    };
    let mut seen = SEEN.lock().unwrap_or_else(PoisonError::into_inner);
    if let Some(&(_, _, value)) = seen.iter().find(|(p, m, _)| p == apk && *m == modified) {
        return value;
    }
    let value = Manifest::read(apk)
        .inspect_err(|e| eprintln!("W/droiduin: package visibility: {}: {e}", apk.display()))
        .is_ok_and(|m| m.force_queryable);
    seen.retain(|(p, _, _)| p != apk);
    seen.push((apk.to_owned(), modified, value));
    value
}

/// The package that installed `package` through its `PackageInstaller`, if one did.
pub(crate) fn installer(prefix: &Prefix, package: &str) -> io::Result<Option<String>> {
    Ok(packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == package)
        .and_then(|p| p.installer))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn package(name: &str, installer: Option<&str>) -> Package {
        Package {
            name: name.into(),
            version_code: 1,
            version_name: String::new(),
            label: String::new(),
            apk: format!("/prefix/data/app/{name}/base.apk"),
            install_time_ms: 0,
            installer: installer.map(Into::into),
            uid: Some(10_001),
        }
    }

    #[test]
    fn hub_components_that_are_force_queryable_are_seen_by_every_app() {
        let gms = package("com.google.android.gms", Some(microg::INSTALLER));
        assert!(sees("com.example.app", &[], &gms, |apk| {
            assert_eq!(
                apk,
                Path::new("/prefix/data/app/com.google.android.gms/base.apk")
            );
            true
        }));
        // A component whose manifest doesn't ask for it is not.
        assert!(!sees("com.example.app", &[], &gms, |_| false));
        // Nor is a package another installer put there, whatever its manifest says.
        for installer in [None, Some("com.example.store")] {
            let other = package("com.example.other", installer);
            assert!(!sees("com.example.app", &[], &other, |_| true));
        }
    }

    #[test]
    fn queried_and_own_installs_are_seen() {
        let queries = ["com.example.queried".to_owned()];
        let never = |_: &Path| -> bool { panic!("not a system package") };
        let queried = package("com.example.queried", None);
        assert!(sees("com.example.app", &queries, &queried, never));
        let installed = package("com.example.installed", Some("com.example.app"));
        assert!(sees("com.example.app", &queries, &installed, never));
        let unrelated = package("com.example.unrelated", Some("com.example.store"));
        assert!(!sees("com.example.app", &queries, &unrelated, never));
    }

    #[test]
    fn an_unreadable_apk_is_not_force_queryable() {
        assert!(!force_queryable(Path::new("/nonexistent/base.apk")));
    }
}
