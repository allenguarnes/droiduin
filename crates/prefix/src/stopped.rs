//! Android's stopped state of a package (AOSP `PackageUserState.isStopped`): an app installed
//! and never launched since, or force stopped, is stopped, and implicit broadcasts don't reach
//! it (`FLAG_EXCLUDE_STOPPED_PACKAGES`, which AOSP's activity manager adds to every
//! broadcast). Its first launch, or another app using one of its components explicitly,
//! clears it.
//!
//! Kept as one empty marker file per stopped package in `data/system/stopped/`, so the CLI
//! (install, force stop, launch) and the broker (explicit use, an activity shown) change it
//! without read-modify-write races. Droiduin's own packages (preinstalled, microG) are never
//! stopped, as Android's system apps aren't.
//!
//! A prefix from before the dir existed is migrated on first use: an installed app with a
//! recorded foreground use (`data/system/app_usage`) was launched, so it is not stopped; one
//! without is.

use std::{collections::HashSet, fs, io, path::PathBuf};

use crate::{Prefix, microg, packages, preinstalled};

/// `data/system/stopped/`.
fn dir(prefix: &Prefix) -> PathBuf {
    prefix.root.join("data/system/stopped")
}

/// Whether `package`, installed as by `installer`, is one of Droiduin's own packages.
fn system(package: &str, installer: Option<&str>) -> bool {
    preinstalled::is(package, installer)
        || microg::is_reserved(package) && installer == Some(microg::INSTALLER)
}

/// Whether `package` of `prefix` is stopped. An unreadable prefix counts as not stopped.
pub fn is(prefix: &Prefix, package: &str) -> bool {
    if migrate(prefix).is_err() {
        return false;
    }
    dir(prefix).join(package).exists()
}

/// Marks `package` of `prefix` stopped or not; Droiduin's own packages stay not stopped.
pub fn set(prefix: &Prefix, package: &str, stopped: bool) -> io::Result<()> {
    migrate(prefix)?;
    let marker = dir(prefix).join(package);
    if !stopped {
        return match fs::remove_file(marker) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        };
    }
    let installer = packages::read(&prefix.packages_list())?
        .into_iter()
        .find(|p| p.name == package)
        .and_then(|p| p.installer);
    if system(package, installer.as_deref()) {
        return Ok(());
    }
    fs::write(marker, "")
}

/// Makes the marker dir of a prefix that has none (see the module doc). The dir appears
/// whole (built under a temporary name, then renamed), so another process migrating at the
/// same time finds it complete or makes the same one.
fn migrate(prefix: &Prefix) -> io::Result<()> {
    let to = dir(prefix);
    if to.is_dir() {
        return Ok(());
    }
    let used: HashSet<String> = fs::read_to_string(prefix.app_usage())
        .unwrap_or_default()
        .lines()
        .filter_map(|l| Some(l.split_once('\t')?.0.to_owned()))
        .collect();
    let tmp = to.with_file_name(format!(".stopped.{}", std::process::id()));
    let _ = fs::remove_dir_all(&tmp);
    fs::create_dir_all(&tmp)?;
    for p in packages::read(&prefix.packages_list())? {
        if !used.contains(&p.name) && !system(&p.name, p.installer.as_deref()) {
            fs::write(tmp.join(&p.name), "")?;
        }
    }
    match fs::rename(&tmp, &to) {
        Ok(()) => Ok(()),
        // Another process made it first.
        Err(_) if to.is_dir() => fs::remove_dir_all(&tmp),
        Err(e) => {
            let _ = fs::remove_dir_all(&tmp);
            Err(e)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn migrates_from_usage_then_follows_the_markers() {
        // Under target/, never /tmp.
        let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/stopped-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&root);
        let prefix = Prefix { root: root.clone() };
        fs::create_dir_all(root.join("data/system")).unwrap();
        let line = |name: &str, installer: &str| {
            format!("{name}\t1\t1\t{name}\t/a.apk\t0\t{installer}\t10001\n")
        };
        let list = [
            line("com.used", ""),
            line("com.never", ""),
            line("com.android.providers.calendar", preinstalled::INSTALLER),
        ]
        .concat();
        fs::write(prefix.packages_list(), list).unwrap();
        fs::write(prefix.app_usage(), "com.used\t5\n").unwrap();
        let names: Vec<String> = packages::read(&prefix.packages_list())
            .unwrap()
            .into_iter()
            .map(|p| p.name)
            .collect();
        assert_eq!(names.len(), 3, "the test's packages.list parses: {names:?}");
        assert!(!is(&prefix, "com.used"));
        assert!(is(&prefix, "com.never"));
        assert!(!is(&prefix, "com.android.providers.calendar"));
        // Launched, then force stopped; a system package never is.
        set(&prefix, "com.never", false).unwrap();
        assert!(!is(&prefix, "com.never"));
        set(&prefix, "com.used", true).unwrap();
        assert!(is(&prefix, "com.used"));
        set(&prefix, "com.android.providers.calendar", true).unwrap();
        assert!(!is(&prefix, "com.android.providers.calendar"));
        fs::remove_dir_all(root).unwrap();
    }
}
