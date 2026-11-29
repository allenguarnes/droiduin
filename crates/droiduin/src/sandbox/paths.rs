//! The prefix's paths as an app sees them, and what Android puts there before an app runs.
//!
//! Where the view maps Android's paths (sandboxed or Full access, [`super::Entered`]), the
//! app is told those, never the prefix's host paths, which name the user's home: its data dir
//! is `/data/user/0/<pkg>` (`data/user/0` links to `data/data`, as on Android), its APK
//! `/data/app/<pkg>/base.apk`, shared storage `/storage/emulated/0` ([`android_path`]).
//! Without namespaces nothing is mapped and the host paths stay.
//!
//! The VM runs the JDK and the framework where the view shows them, at Android's paths
//! ([`JDK`], [`FRAMEWORK`]): its `java.home`, class path and memory map name those. The
//! bundled fonts are where apps that list the system fonts look ([`FONTS`], [`FONTS_XML`]),
//! the time zone database where bionic and native time zone code look ([`TZDATA`]).
//!
//! Shared storage gets Android's standard folders once, as MediaProvider makes them when a
//! volume first attaches ([`default_folders`]).

use std::{
    fs,
    io::{self, Write as _},
    path::{Path, PathBuf},
    sync::OnceLock,
};

/// Where the view shows the VM's JDK: Android's ART module, Android's `java.home`.
pub(crate) const JDK: &str = "/apex/com.android.art";
/// Where the view shows the framework dir (`framework.jar`, `framework-res.apk`, ...).
pub(crate) const FRAMEWORK: &str = "/system/framework";
/// Where the view shows the bundled fonts (the framework dir's `fonts`), as Android keeps
/// its own, and their `fonts.xml` (`framework/fonts/build.sh`).
pub(super) const FONTS: &str = "/system/fonts";
pub(super) const FONTS_XML: &str = "/system/etc/fonts.xml";
/// Where the view shows Android's time zone database (`super::tzdata`): the tzdata module's
/// path, and the one Android before 10 had.
pub(super) const TZDATA: [&str; 2] = [
    "/apex/com.android.tzdata/etc/tz/tzdata",
    "/system/usr/share/zoneinfo/tzdata",
];

/// The prefix (canonical) whose Android paths this process sees, once they are mapped.
static MAPPED: OnceLock<PathBuf> = OnceLock::new();

/// Records that this process sees `prefix`'s Android paths.
pub(super) fn set_mapped(prefix: &Path) {
    let _ = MAPPED.set(prefix.to_owned());
}

/// `host`, a path in the prefix, as the app sees it when the Android paths are mapped (see
/// the module docs); else, and for paths outside the prefix, `host` itself.
pub(crate) fn android_path(host: &Path) -> PathBuf {
    let Some(prefix) = MAPPED.get() else {
        return host.to_owned();
    };
    in_view(prefix, host)
        .or_else(|| in_view(prefix, &host.canonicalize().ok()?))
        .unwrap_or_else(|| host.to_owned())
}

/// `host` under `prefix` as the view shows it, or `None` outside `/data` and `/system`.
fn in_view(prefix: &Path, host: &Path) -> Option<PathBuf> {
    let rest = host.strip_prefix(prefix).ok()?;
    if let Ok(app) = rest.strip_prefix("data/data")
        && app.components().next().is_some()
    {
        return Some(Path::new("/data/user/0").join(app));
    }
    match rest.starts_with("data") || rest.starts_with("system") {
        true => Some(Path::new("/").join(rest)),
        false => None,
    }
}

/// Makes `data/user/0` in `data` (a prefix's `data`, or the view's `/data`) link to
/// `data/data`, relative, so it leads there on the host and in the view alike.
pub(super) fn user_link(data: &Path) -> io::Result<()> {
    let link = data.join("user/0");
    if fs::symlink_metadata(&link).is_ok() {
        return Ok(());
    }
    fs::create_dir_all(data.join("user"))?;
    match std::os::unix::fs::symlink("../data", &link) {
        Err(e) if e.kind() != io::ErrorKind::AlreadyExists => Err(e),
        _ => Ok(()),
    }
}

/// Android's standard folders of shared storage: MediaProvider's `DEFAULT_FOLDER_NAMES`
/// (`ensureDefaultFolders`), and `Android`, which vold makes.
const DEFAULT_FOLDERS: [&str; 13] = [
    "Music",
    "Podcasts",
    "Ringtones",
    "Alarms",
    "Notifications",
    "Pictures",
    "Movies",
    "Download",
    "DCIM",
    "Documents",
    "Audiobooks",
    "Recordings",
    "Android",
];

/// Makes the standard folders in shared storage `root` (a dir under `prefix`'s
/// `data/media`) the first time it is used, as MediaProvider does once per volume: a folder
/// the user removes later stays removed. `data/system/default_folders` lists the storages
/// done, by their path under `data/media`; a storage that is gone (an app's private one,
/// after an uninstall) gets them again. Folders mapped to host folders are bound over theirs
/// in the view; nothing is made outside the prefix.
pub(super) fn default_folders(prefix: &Path, root: &Path) -> io::Result<()> {
    let Ok(key) = root.strip_prefix(prefix.join("data/media")) else {
        return Ok(());
    };
    let key = key.to_string_lossy();
    let record = prefix.join("data/system/default_folders");
    let text = fs::read_to_string(&record).unwrap_or_default();
    let done = text.lines().any(|l| l == key);
    if done && root.is_dir() {
        return Ok(());
    }
    for name in DEFAULT_FOLDERS {
        fs::create_dir_all(root.join(name))?;
    }
    if !done {
        if let Some(dir) = record.parent() {
            fs::create_dir_all(dir)?;
        }
        let mut file = fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&record)?;
        writeln!(file, "{key}")?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prefix_paths_map_to_android_paths() {
        let p = Path::new("/home/u/.droiduin");
        let view = |h: &str| in_view(p, Path::new(h));
        assert_eq!(
            view("/home/u/.droiduin/data/data/a.b/files"),
            Some("/data/user/0/a.b/files".into())
        );
        assert_eq!(
            view("/home/u/.droiduin/data/data"),
            Some("/data/data".into())
        );
        assert_eq!(
            view("/home/u/.droiduin/data/app/a.b/base.apk"),
            Some("/data/app/a.b/base.apk".into())
        );
        assert_eq!(
            view("/home/u/.droiduin/system/framework"),
            Some("/system/framework".into())
        );
        assert_eq!(view("/home/u/.droiduin/bin/droiduin"), None);
        assert_eq!(view("/home/u/apps/x.apk"), None);
    }

    #[test]
    fn default_folders_are_made_once_per_storage() {
        let t = std::env::temp_dir().join(format!("droiduin-folders-{}", std::process::id()));
        let _ = fs::remove_dir_all(&t);
        let media0 = t.join("data/media/0");
        default_folders(&t, &media0).unwrap();
        for name in DEFAULT_FOLDERS {
            assert!(media0.join(name).is_dir(), "{name}");
        }
        // Removed by the user: stays removed.
        fs::remove_dir(media0.join("Podcasts")).unwrap();
        default_folders(&t, &media0).unwrap();
        assert!(!media0.join("Podcasts").exists());
        // An app's private storage, removed with the app and made again.
        let private = t.join("data/media/private/a.b");
        default_folders(&t, &private).unwrap();
        fs::remove_dir_all(&private).unwrap();
        default_folders(&t, &private).unwrap();
        assert!(private.join("Download").is_dir());
        let record = fs::read_to_string(t.join("data/system/default_folders")).unwrap();
        assert_eq!(record, "0\nprivate/a.b\n");
        fs::remove_dir_all(&t).unwrap();
    }
}
