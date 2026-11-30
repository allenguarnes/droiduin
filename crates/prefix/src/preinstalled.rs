//! Droiduin's preinstalled system packages: the packages a phone ships in `/system/priv-app`
//! that apps expect to find, built with the framework (`framework/res/build.sh`) and
//! installed in every prefix by `droiduin` itself (`crates/droiduin/src/preinstalled.rs`).
//! Today one: Calendar Storage, which serves `com.android.calendar` to every app from one
//! database of its own.
//!
//! Like microG's packages (`crate::microg`), their names are reserved: only the installer
//! [`INSTALLER`] installs them, and `packages.list` records it, which makes them system
//! packages to the broker (force-queryable, the permissions they request granted, as
//! Android's default grants and privileged allowlist give its own) and keeps them out of the
//! hub's app list.

/// Each preinstalled package and its APK, relative to the framework directory.
pub const PACKAGES: [(&str, &str); 1] = [(
    "com.android.providers.calendar",
    "priv-app/CalendarProvider.apk",
)];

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
    }
}
