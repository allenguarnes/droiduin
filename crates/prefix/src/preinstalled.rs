//! Droiduin's preinstalled system packages: the packages a phone ships in `/system/priv-app`
//! that apps expect to find, built with the framework (`framework/res/build.sh`) and
//! installed by `droiduin` itself (`crates/droiduin/src/preinstalled.rs`) once an installed app
//! needs them ([`needed`]), not in every prefix.
//! Calendar Storage, which serves `com.android.calendar` to every app allowed the calendar
//! from one database of its own, and Contacts Storage, which serves `com.android.contacts`
//! (and the legacy `contacts`) and `call_log` the same way to every app allowed its contacts or
//! call log (an app allowed one privately has a store of its own instead).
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

/// The permissions whose request makes an app need each preinstalled package. On Android,
/// Calendar Storage answers only callers holding `READ_CALENDAR` or `WRITE_CALENDAR`, and
/// Contacts Storage only callers holding the contacts or call-log permissions (its
/// `readPermission`s and `writePermission`s): an app declaring none of them gets a
/// `SecurityException` from it (sync adapters and contacts-structure authenticators too, which
/// must declare them to write), so it doesn't need it.
const NEEDED_FOR: [(&str, &[&str]); 2] = [
    (
        "com.android.providers.calendar",
        &[
            "android.permission.READ_CALENDAR",
            "android.permission.WRITE_CALENDAR",
        ],
    ),
    (
        "com.android.providers.contacts",
        &[
            "android.permission.READ_CONTACTS",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_CALL_LOG",
            "android.permission.WRITE_CALL_LOG",
        ],
    ),
];

/// Whether an app requesting the permissions `uses` needs preinstalled package `package`.
pub fn needed_by(package: &str, uses: &[String]) -> bool {
    NEEDED_FOR
        .iter()
        .find(|(p, _)| *p == package)
        .is_some_and(|(_, needs)| uses.iter().any(|u| needs.contains(&u.as_str())))
}

/// Whether an app of `installed` (preinstalled packages aside) needs preinstalled package
/// `package`, given each one's requested permissions by `uses`.
pub fn needed(
    package: &str,
    installed: &[crate::packages::Package],
    uses: impl Fn(&crate::packages::Package) -> Vec<String>,
) -> bool {
    installed
        .iter()
        .filter(|p| !is(&p.name, p.installer.as_deref()))
        .any(|p| needed_by(package, &uses(p)))
}

/// What preinstalled package `package` (labelled `label`) keeps for the user, for a question
/// whether to keep it: what, how much and where.
pub fn kept(prefix: &crate::Prefix, package: &str, label: &str) -> String {
    let what = match package {
        "com.android.providers.contacts" => "your contacts and call history",
        _ => "your calendars and events",
    };
    let dir = prefix.data_dir(package);
    let size = crate::size_text(crate::disk_usage(&dir));
    format!("{label} keeps {what}: {size} in {}.", dir.display())
}

/// The jar holding `package`'s code, relative to the framework directory, if it is a
/// preinstalled package: beside its APK, which has no dex (`framework/build.sh`). No shared
/// library: no app has it on its class path. (The framework loads it into an app allowed its
/// calendar, contacts or call log privately, as that app's own store:
/// `droiduin.app.PrivateStores`.)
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

    #[test]
    fn needed_by_apps_requesting_their_permissions() {
        let (calendar, contacts) = (PACKAGES[0].0, PACKAGES[1].0);
        let uses = |p: &[&str]| p.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert!(needed_by(
            calendar,
            &uses(&["android.permission.WRITE_CALENDAR"])
        ));
        assert!(!needed_by(
            contacts,
            &uses(&["android.permission.WRITE_CALENDAR"])
        ));
        assert!(needed_by(
            contacts,
            &uses(&["android.permission.READ_CALL_LOG"])
        ));
        assert!(!needed_by(
            calendar,
            &uses(&["android.permission.INTERNET"])
        ));
        let app = |name: &str, installer: Option<&str>| crate::packages::Package {
            name: name.into(),
            version_code: 1,
            version_name: String::new(),
            label: String::new(),
            apk: String::new(),
            install_time_ms: 0,
            installer: installer.map(Into::into),
            uid: None,
        };
        // Calendar Storage requests READ_CALENDAR itself: it doesn't keep itself.
        let installed = [app(calendar, Some(INSTALLER)), app("a.b", None)];
        let reads = |p: &crate::packages::Package| match p.name.as_str() {
            "a.b" => uses(&["android.permission.READ_CONTACTS"]),
            _ => uses(&["android.permission.READ_CALENDAR"]),
        };
        assert!(!needed(calendar, &installed, reads));
        assert!(needed(contacts, &installed, reads));
    }
}
