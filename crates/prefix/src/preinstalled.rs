//! Droiduin's preinstalled system packages: the packages a phone ships in `/system/priv-app`
//! that apps expect to find, built with the framework (`framework/res/build.sh`) and
//! installed in every prefix by `droiduin` itself (`crates/droiduin/src/preinstalled.rs`).
//! Calendar Storage, which serves `com.android.calendar` to every app from one database of
//! its own, and Contacts Storage, which serves `com.android.contacts` (and the legacy
//! `contacts`) and `call_log` the same way.
//!
//! Like microG's packages (`crate::microg`), their names are reserved: only the installer
//! [`INSTALLER`] installs them, and `packages.list` records it, which makes them system
//! packages to the broker (force-queryable, the permissions they request granted, as
//! Android's default grants and privileged allowlist give its own) and keeps them out of the
//! hub's app list.

/// Each preinstalled package and its APK, relative to the framework directory.
pub const PACKAGES: [(&str, &str); 2] = [
    (
        "com.android.providers.calendar",
        "priv-app/CalendarProvider.apk",
    ),
    (
        "com.android.providers.contacts",
        "priv-app/ContactsProvider.apk",
    ),
];

/// The jar holding `package`'s code, relative to the framework directory, if it is a
/// preinstalled package: beside its APK, which has no dex (`framework/build.sh`). No shared
/// library, so no other app can load it.
pub fn code_jar(package: &str) -> Option<String> {
    let (_, apk) = PACKAGES.iter().find(|(p, _)| *p == package)?;
    Some(format!("{}.jar", apk.strip_suffix(".apk").unwrap_or(apk)))
}

/// The installer `packages.list` records for a preinstalled package. Not a package name (it
/// has no dot), so no app can be it.
pub const INSTALLER: &str = "droiduin-preinstalled";

/// Whether `package` is the name of a preinstalled package.
pub fn is_reserved(package: &str) -> bool {
    PACKAGES.iter().any(|(p, _)| *p == package)
}

/// Whether `package`, installed by `installer`, is a preinstalled package.
pub fn is(package: &str, installer: Option<&str>) -> bool {
    is_reserved(package) && installer == Some(INSTALLER)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reserves_preinstalled_packages_only() {
        assert!(is("com.android.providers.calendar", Some(INSTALLER)));
        assert!(!is("com.android.providers.calendar", None));
        assert!(!is("com.example.app", Some(INSTALLER)));
        assert!(!INSTALLER.contains('.'));
        assert!(!is_reserved("com.android.providers.calendar.extra"));
        assert!(is("com.android.providers.contacts", Some(INSTALLER)));
        assert_eq!(
            code_jar("com.android.providers.calendar").as_deref(),
            Some("priv-app/CalendarProvider.jar")
        );
        assert_eq!(
            code_jar("com.android.providers.contacts").as_deref(),
            Some("priv-app/ContactsProvider.jar")
        );
        assert_eq!(code_jar("com.example.app"), None);
    }
}
