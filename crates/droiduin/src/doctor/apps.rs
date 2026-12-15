//! Doctor's checks of installed apps: `packages.list` against the app dirs, the apps' desktop
//! entries (stale, missing, or left by uninstalled packages), stale AOT caches and leftover translation output, and data dirs of packages no
//! longer installed (reported with their size, never deleted: they are the user's data).

use std::{
    collections::HashSet,
    fs::{self, File},
    io,
    path::{Path, PathBuf},
    process::Command,
    time::SystemTime,
};

use prefix::{Prefix, packages::Package};

use super::{Check, Context, Group, Status, list, size};
use crate::{cds, desktop, manifest::Manifest, pinned_shortcuts};

pub(super) fn checks(ctx: &Context) -> Vec<Check> {
    let installed = match prefix::packages::read(&ctx.prefix.packages_list()) {
        Ok(p) => p,
        Err(e) => {
            return vec![
                Check::new(
                    "app-files",
                    Group::Apps,
                    "Installed apps",
                    Status::Error,
                    format!("{}: {e}", ctx.prefix.packages_list().display()),
                )
                .hint(
                    "Restore or remove the file (apps installed with it must be installed again)",
                ),
            ];
        }
    };
    let entries = ctx
        .data_home
        .as_deref()
        .map(|d| own_entries(d, ctx))
        .unwrap_or_default();
    vec![
        app_files(ctx, &installed),
        app_entries(ctx, &installed, &entries),
        orphan_entries(ctx, &installed, &entries),
        stale_caches(ctx, &installed),
        orphaned_data(ctx, &installed),
    ]
}

/// `packages.list` against `data/app/`: listed packages whose APK is gone, and app dirs of
/// packages not listed (an interrupted install or uninstall).
fn app_files(ctx: &Context, installed: &[Package]) -> Check {
    let new = |status, detail: String| {
        Check::new("app-files", Group::Apps, "Installed apps", status, detail)
    };
    let missing: Vec<String> = installed
        .iter()
        .filter(|p| !Path::new(&p.apk).is_file())
        .map(|p| p.name.clone())
        .collect();
    let listed: HashSet<&str> = installed.iter().map(|p| p.name.as_str()).collect();
    let unlisted: Vec<String> = subdirs(&ctx.prefix.root.join("data/app"))
        .into_iter()
        .filter(|n| !listed.contains(n.as_str()))
        .collect();
    match (missing.is_empty(), unlisted.is_empty()) {
        (true, true) => new(Status::Ok, format!("{} installed", installed.len())),
        (false, _) => new(
            Status::Warn,
            format!("installed but their APK is missing: {}", list(&missing)),
        )
        .hint("Install them again, or uninstall them (`droiduin uninstall <package>`)"),
        (true, false) => new(
            Status::Warn,
            format!(
                "app files of packages that are not installed in {}: {}",
                ctx.prefix.root.join("data/app").display(),
                list(&unlisted)
            ),
        )
        .hint(
            "Remove them with `droiduin uninstall --keep-data <package>` (their data stays), \
             or install them again",
        ),
    }
}

/// A desktop entry of this prefix that launches an app (its main entry or a pinned shortcut).
struct Entry {
    path: PathBuf,
    /// The launcher program (`droiduin`).
    program: PathBuf,
    package: String,
}

/// The entries in `data_home/applications` that launch an app of this prefix: a `droiduin-*`
/// entry whose command is `droiduin run ... <package>`, with the prefix the launcher names
/// (`desktop::launcher`) being this one. The hub's entry and other prefixes' are not.
fn own_entries(data_home: &Path, ctx: &Context) -> Vec<Entry> {
    let root = ctx.prefix.root.display().to_string();
    let own_root = (!ctx.own_prefix).then_some(root.as_str());
    let Ok(dir) = fs::read_dir(data_home.join("applications")) else {
        return Vec::new();
    };
    let mut out: Vec<Entry> = dir
        .flatten()
        .filter_map(|e| {
            let name = e.file_name().into_string().ok()?;
            if !name.starts_with("droiduin-") || !name.ends_with(".desktop") {
                return None;
            }
            let text = fs::read_to_string(e.path()).ok()?;
            let (root, program, package) = launch(&text)?;
            (root.as_deref() == own_root).then(|| Entry {
                path: e.path(),
                program,
                package,
            })
        })
        .collect();
    out.sort_by(|a, b| a.path.cmp(&b.path));
    out
}

/// The main `Exec` of a desktop entry.
pub(super) struct MainExec {
    /// The `DROIDUIN_ROOT` it sets (an `env` before the program).
    root: Option<String>,
    pub(super) program: PathBuf,
    /// What follows the program.
    args: std::vec::IntoIter<String>,
}

/// The main `Exec` of a desktop entry's text.
pub(super) fn main_exec(text: &str) -> Option<MainExec> {
    let mut main = false;
    let exec = text.lines().find_map(|line| {
        if line.starts_with('[') {
            main = line == "[Desktop Entry]";
            return None;
        }
        line.strip_prefix("Exec=").filter(|_| main)
    })?;
    let args: Vec<String> = desktop::command(exec, "")?
        .into_iter()
        .filter(|a| !a.is_empty())
        .collect();
    let mut args = args.into_iter();
    let mut root = None;
    let mut program = args.next()?;
    if program == "env" {
        loop {
            program = args.next()?;
            match program.strip_prefix("DROIDUIN_ROOT=") {
                Some(r) => root = Some(r.to_owned()),
                None if program.contains('=') => {}
                None => break,
            }
        }
    }
    Some(MainExec {
        root,
        program: program.into(),
        args,
    })
}

/// What a desktop entry's text launches: its prefix and program ([`MainExec`]), and the
/// package of its `run`; `None` when it runs no app.
fn launch(text: &str) -> Option<(Option<String>, PathBuf, String)> {
    let MainExec {
        root,
        program,
        mut args,
    } = main_exec(text)?;
    args.find(|a| a == "run")?;
    let package = args.find(|a| !a.starts_with("--"))?;
    Some((root, program, package))
}

/// Installed apps whose entries launch a binary that is gone or not the prefix's own
/// `bin/droiduin` (setup has the installed binary rewrite them), and apps with a launcher
/// activity but no entry.
fn app_entries(ctx: &Context, installed: &[Package], entries: &[Entry]) -> Check {
    let new = |status, detail: String| {
        Check::new(
            "app-entries",
            Group::Apps,
            "App menu entries",
            status,
            detail,
        )
    };
    let Some(data_home) = &ctx.data_home else {
        return new(
            Status::Warn,
            "neither XDG_DATA_HOME nor HOME is set: apps have no desktop entries".into(),
        );
    };
    let droiduin = ctx.prefix.bin_dir().join("droiduin");
    let has_bin = droiduin.is_file();
    let names: HashSet<&str> = installed.iter().map(|p| p.name.as_str()).collect();
    let mut stale: Vec<String> = entries
        .iter()
        .filter(|e| names.contains(e.package.as_str()))
        .filter(|e| !e.program.is_file() || (has_bin && !same_file(&e.program, &droiduin)))
        .map(|e| e.package.clone())
        .collect();
    stale.sort();
    stale.dedup();
    let missing: Vec<String> = installed
        .iter()
        .filter(|p| !desktop::entry_path(data_home, &p.name).exists())
        .filter(|p| Manifest::read(Path::new(&p.apk)).is_ok_and(|m| m.activity.is_some()))
        .map(|p| p.name.clone())
        .collect();
    let with_entries = entries
        .iter()
        .filter(|e| names.contains(e.package.as_str()))
        .count();
    if stale.is_empty() && missing.is_empty() {
        return new(Status::Ok, format!("{with_entries} entries up to date"));
    }
    let mut detail = Vec::new();
    if !stale.is_empty() {
        detail.push(format!(
            "launching an old or missing droiduin: {}",
            list(&stale)
        ));
    }
    if !missing.is_empty() {
        detail.push(format!("missing from the app menu: {}", list(&missing)));
    }
    let mut check = new(Status::Warn, detail.join("; "));
    if !missing.is_empty() {
        check = check.hint("Install the apps without an entry again");
    } else if !has_bin {
        check = check.hint(super::installation::reinstall());
    }
    if !stale.is_empty() && has_bin {
        check = check.fix(move || {
            // As setup does: the installed binary writes them, so they launch it.
            let mut failed = Vec::new();
            for package in &stale {
                let done = Command::new(&droiduin)
                    .args(["desktop-entry", package])
                    .status();
                if !matches!(done, Ok(s) if s.success()) {
                    failed.push(package.clone());
                }
            }
            match failed.is_empty() {
                true => Ok(format!("Rewrote the entries of {}", list(&stale))),
                false => Err(format!("the entries of {} were not rewritten", list(&failed)).into()),
            }
        });
    }
    check
}

/// Entries (main and pinned shortcuts) of packages no longer installed.
fn orphan_entries(ctx: &Context, installed: &[Package], entries: &[Entry]) -> Check {
    let new = |status, detail: String| {
        Check::new(
            "orphan-entries",
            Group::Apps,
            "Leftover menu entries",
            status,
            detail,
        )
    };
    let names: HashSet<&str> = installed.iter().map(|p| p.name.as_str()).collect();
    let mut orphans: Vec<String> = entries
        .iter()
        .filter(|e| !names.contains(e.package.as_str()))
        .map(|e| e.package.clone())
        .collect();
    orphans.sort();
    orphans.dedup();
    let (Some(data_home), false) = (ctx.data_home.clone(), orphans.is_empty()) else {
        return new(Status::Ok, "none".into());
    };
    new(
        Status::Warn,
        format!("entries of apps that are not installed: {}", list(&orphans)),
    )
    .fix(move || {
        for package in &orphans {
            remove_entries(&data_home, package)?;
        }
        desktop::refresh(&data_home);
        Ok(format!("Removed the entries of {}", list(&orphans)))
    })
}

/// Removes `package`'s entry, its icons, its actions' icons and its pinned shortcuts.
fn remove_entries(data_home: &Path, package: &str) -> crate::Result<()> {
    pinned_shortcuts::remove_all(data_home, package)?;
    desktop::uninstall(data_home, package)
}

/// What can go in an app dir: AOT caches but the one in use (`cds`), a creation's leftover
/// output dir and an interrupted translation's `classes.jar.tmp`. The runtime regenerates
/// all of it.
struct Stale {
    app_dir: PathBuf,
    /// The cache to keep, when one is current.
    keep: Option<PathBuf>,
    files: Vec<PathBuf>,
    bytes: u64,
}

/// The stale files of installed apps that are not running and whose cache is not being made.
/// A cache is current when it is the newest and newer than the app's translation and
/// framework.jar (both on its class path: a newer one names another cache).
fn stale_files(prefix: &Prefix, installed: &[Package]) -> Vec<Stale> {
    let framework = mtime(&prefix.system_framework().join("framework.jar"));
    let mut out = Vec::new();
    for package in installed {
        let app_dir = prefix.app_dir(&package.name);
        if !app_dir.is_dir() || prefix.running(&package.name) || cds::busy(&app_dir) {
            continue;
        }
        let mut caches: Vec<(SystemTime, PathBuf)> = Vec::new();
        let mut files = Vec::new();
        for e in fs::read_dir(&app_dir).into_iter().flatten().flatten() {
            let name = e.file_name();
            let name = name.to_string_lossy();
            if cds::is_cache_file(&name) {
                let t = mtime(&e.path()).unwrap_or(SystemTime::UNIX_EPOCH);
                match name.ends_with(".aot") && name.starts_with("aot-") {
                    true => caches.push((t, e.path())),
                    false => files.push(e.path()),
                }
            } else if name == cds::CREATION_DIR {
                files.push(e.path());
            }
        }
        let jar = app_dir.join("classes.jar");
        let tmp = jar.with_extension("jar.tmp");
        if tmp.exists() && !locked(&jar.with_extension("jar.lock")) {
            files.push(tmp);
        }
        caches.sort();
        let newest = caches.pop();
        let keep = newest.as_ref().and_then(|(t, path)| {
            let newer = |other: Option<SystemTime>| other.is_none_or(|o| *t >= o);
            (newer(mtime(&jar)) && newer(framework)).then(|| path.clone())
        });
        files.extend(caches.into_iter().map(|(_, p)| p));
        files.extend(newest.map(|(_, p)| p).filter(|p| keep.as_ref() != Some(p)));
        if files.is_empty() {
            continue;
        }
        let bytes = files.iter().map(|f| prefix::disk_usage(f)).sum();
        out.push(Stale {
            app_dir,
            keep,
            files,
            bytes,
        });
    }
    out
}

fn stale_caches(ctx: &Context, installed: &[Package]) -> Check {
    let new = |status, detail: String| {
        Check::new("stale-caches", Group::Apps, "Stale caches", status, detail)
    };
    let stale = stale_files(&ctx.prefix, installed);
    if stale.is_empty() {
        return new(Status::Ok, "none".into());
    }
    let bytes: u64 = stale.iter().map(|s| s.bytes).sum();
    let names: Vec<String> = stale.iter().map(|s| file_name(&s.app_dir)).collect();
    let (prefix, installed) = (ctx.prefix.clone(), installed.to_vec());
    new(
        Status::Info,
        format!(
            "{} in old AOT caches and leftover translation files: {}",
            size(bytes),
            list(&names)
        ),
    )
    .fix(move || {
        // Found again: an app may have started since.
        let stale = stale_files(&prefix, &installed);
        let mut freed = 0;
        for s in &stale {
            cds::remove_caches(&s.app_dir, s.keep.as_deref());
            for f in &s.files {
                let removed = match f.is_dir() {
                    true => fs::remove_dir_all(f),
                    false => fs::remove_file(f),
                };
                match removed {
                    Err(e) if e.kind() != io::ErrorKind::NotFound => {
                        return Err(format!("{}: {e}", f.display()).into());
                    }
                    _ => {}
                }
            }
            freed += s.bytes;
        }
        Ok(format!(
            "Removed {} (the apps make them again when needed)",
            size(freed)
        ))
    })
}

/// Data dirs of packages not installed (`uninstall --keep-data` leaves them on purpose):
/// reported with their size, never removed.
fn orphaned_data(ctx: &Context, installed: &[Package]) -> Check {
    let new = |status, detail: String| {
        Check::new(
            "orphaned-data",
            Group::Apps,
            "Leftover app data",
            status,
            detail,
        )
    };
    let names: HashSet<&str> = installed.iter().map(|p| p.name.as_str()).collect();
    let data = ctx.prefix.root.join("data/data");
    let orphans: Vec<(String, u64)> = subdirs(&data)
        .into_iter()
        .filter(|n| !names.contains(n.as_str()))
        .map(|n| {
            let bytes = prefix::disk_usage(&data.join(&n));
            (n, bytes)
        })
        .collect();
    if orphans.is_empty() {
        return new(Status::Ok, "none".into());
    }
    let total: u64 = orphans.iter().map(|(_, b)| b).sum();
    let shown: Vec<String> = orphans
        .iter()
        .map(|(n, b)| format!("{n} ({})", size(*b)))
        .collect();
    new(
        Status::Info,
        format!(
            "{} of data of apps that are not installed, in {}: {}",
            size(total),
            data.display(),
            list(&shown)
        ),
    )
    .hint(
        "Installing the app again uses it. If you no longer need it, delete the folder \
         yourself: Droiduin never deletes app data on its own",
    )
}

/// The names of the visible subdirectories of `dir`, sorted (hidden ones are in-progress
/// work: an install's `.incoming-<pid>`).
fn subdirs(dir: &Path) -> Vec<String> {
    let mut out: Vec<String> = fs::read_dir(dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| e.file_type().is_ok_and(|t| t.is_dir()))
        .filter_map(|e| e.file_name().into_string().ok())
        .filter(|n| !n.starts_with('.'))
        .collect();
    out.sort();
    out
}

/// Whether a process holds the lock of the file at `path` (`flock`); false without one.
fn locked(path: &Path) -> bool {
    File::open(path).is_ok_and(|f| f.try_lock().is_err())
}

fn mtime(path: &Path) -> Option<SystemTime> {
    fs::metadata(path).and_then(|m| m.modified()).ok()
}

fn same_file(a: &Path, b: &Path) -> bool {
    a == b
        || a.canonicalize()
            .is_ok_and(|a| b.canonicalize().is_ok_and(|b| a == b))
}

fn file_name(path: &Path) -> String {
    path.file_name()
        .unwrap_or_default()
        .to_string_lossy()
        .into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;

    fn context(name: &str) -> Context {
        // Under target/, never /tmp.
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/doctor-tests/{name}-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&root);
        fs::create_dir_all(root.join("data/system")).unwrap();
        let root = std::path::absolute(root).unwrap();
        Context {
            prefix: Prefix { root: root.clone() },
            data_home: Some(root.join("share")),
            own_prefix: false,
        }
    }

    fn package(prefix: &Prefix, name: &str) -> Package {
        let apk = prefix.app_dir(name).join("base.apk");
        fs::create_dir_all(apk.parent().unwrap()).unwrap();
        fs::write(&apk, "").unwrap();
        Package {
            name: name.into(),
            version_code: 1,
            version_name: "1".into(),
            label: name.into(),
            apk: apk.display().to_string(),
            install_time_ms: 0,
            installer: None,
            uid: None,
        }
    }

    fn entry(ctx: &Context, file: &str, package: &str, extra: &str) -> PathBuf {
        let path = ctx
            .data_home
            .as_ref()
            .unwrap()
            .join("applications")
            .join(file);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        let text = format!(
            "[Desktop Entry]\nType=Application\nExec=env \"DROIDUIN_ROOT={}\" /nowhere/droiduin \
             run --log {package}{extra}\n[Desktop Action a]\nExec=other run x\n",
            ctx.prefix.root.display()
        );
        fs::write(&path, text).unwrap();
        path
    }

    #[test]
    fn launch_reads_the_main_exec() {
        let text = "[Desktop Entry]\nName=A\nExec=env DROIDUIN_ROOT=/p\\\\q /b/droiduin run \
                    --log a.b --view %u\n[Desktop Action x]\nExec=/c run z\n";
        let (root, program, package) = launch(text).unwrap();
        assert_eq!(root.as_deref(), Some("/p\\q"));
        assert_eq!(program, Path::new("/b/droiduin"));
        assert_eq!(package, "a.b");
        let (root, _, package) =
            launch("[Desktop Entry]\nExec=\"/x y/droiduin\" run --log c.d --shortcut s\n").unwrap();
        assert_eq!((root, package.as_str()), (None, "c.d"));
        assert!(launch("[Desktop Entry]\nExec=/x/droiduin-hub --install %f\n").is_none());
    }

    #[test]
    fn entries_of_uninstalled_packages_are_removed() {
        let ctx = context("orphans");
        let kept = package(&ctx.prefix, "a.b.c");
        let orphan = entry(&ctx, "droiduin-a.b.desktop", "a.b", "");
        let pinned = entry(
            &ctx,
            "droiduin-a.b.shortcut.s.desktop",
            "a.b",
            " --shortcut s",
        );
        let own = entry(&ctx, "droiduin-a.b.c.desktop", "a.b.c", "");
        let data_home = ctx.data_home.clone().unwrap();
        let kept_icon = desktop::icon_path(&data_home, "a.b.c", 48);
        fs::create_dir_all(kept_icon.parent().unwrap()).unwrap();
        fs::write(&kept_icon, "").unwrap();
        fs::write(desktop::icon_path(&data_home, "a.b", 48), "").unwrap();
        // Another prefix's entry is not this one's to judge.
        let other = data_home.join("applications/droiduin-x.y.desktop");
        fs::write(
            &other,
            "[Desktop Entry]\nExec=env DROIDUIN_ROOT=/elsewhere /d run x.y\n",
        )
        .unwrap();

        let installed = vec![kept];
        let entries = own_entries(&data_home, &ctx);
        assert_eq!(entries.len(), 3);
        let check = orphan_entries(&ctx, &installed, &entries);
        assert_eq!(check.status, Status::Warn);
        assert!(check.detail.ends_with(": a.b"), "{}", check.detail);
        (check.fix.unwrap())().unwrap();
        assert!(!orphan.exists() && !pinned.exists());
        assert!(!desktop::icon_path(&data_home, "a.b", 48).exists());
        assert!(own.exists() && kept_icon.exists() && other.exists());
        let entries = own_entries(&data_home, &ctx);
        assert_eq!(
            orphan_entries(&ctx, &installed, &entries).status,
            Status::Ok
        );
        // The kept app's entry launches a binary that is gone: stale, not fixable without
        // an installed droiduin.
        let check = app_entries(&ctx, &installed, &entries);
        assert_eq!(check.status, Status::Warn);
        assert!(check.detail.contains("old or missing droiduin: a.b.c"));
        assert!(check.fix.is_none());
        fs::remove_dir_all(&ctx.prefix.root).unwrap();
    }

    #[test]
    fn orphaned_data_is_reported_not_deleted() {
        let ctx = context("data");
        let installed = vec![package(&ctx.prefix, "kept.app")];
        fs::create_dir_all(ctx.prefix.data_dir("kept.app")).unwrap();
        let gone = ctx.prefix.data_dir("gone.app");
        fs::create_dir_all(gone.join("files")).unwrap();
        fs::write(gone.join("files/notes"), vec![1u8; 10_000]).unwrap();

        let check = orphaned_data(&ctx, &installed);
        assert_eq!(check.status, Status::Info);
        assert!(check.detail.contains("gone.app ("), "{}", check.detail);
        assert!(!check.detail.contains("kept.app"), "{}", check.detail);
        assert!(check.fix.is_none());
        assert!(gone.join("files/notes").is_file());
        fs::remove_dir_all(&ctx.prefix.root).unwrap();
    }

    #[test]
    fn old_caches_go_and_the_current_one_stays() {
        let ctx = context("caches");
        let installed = vec![package(&ctx.prefix, "a.app")];
        let dir = ctx.prefix.app_dir("a.app");
        let at = |secs| SystemTime::UNIX_EPOCH + Duration::from_secs(secs);
        let write = |name: &str, t| {
            fs::write(dir.join(name), vec![0u8; 5000]).unwrap();
            File::options()
                .write(true)
                .open(dir.join(name))
                .unwrap()
                .set_modified(at(t))
                .unwrap();
        };
        write("classes.jar", 100);
        write("aot-1.aot", 50);
        write("aot-2.aot", 200);
        write("app.jsa", 10);
        write("classes.jar.tmp", 10);
        fs::create_dir_all(dir.join(cds::CREATION_DIR)).unwrap();

        let check = stale_caches(&ctx, &installed);
        assert_eq!(check.status, Status::Info);
        (check.fix.unwrap())().unwrap();
        assert!(dir.join("aot-2.aot").is_file() && dir.join("classes.jar").is_file());
        for gone in ["aot-1.aot", "app.jsa", "classes.jar.tmp", cds::CREATION_DIR] {
            assert!(!dir.join(gone).exists(), "{gone}");
        }
        assert_eq!(stale_caches(&ctx, &installed).status, Status::Ok);
        // A translation newer than the cache makes it stale too.
        write("classes.jar", 300);
        let check = stale_caches(&ctx, &installed);
        assert_eq!(check.status, Status::Info);
        (check.fix.unwrap())().unwrap();
        assert!(!dir.join("aot-2.aot").exists());
        fs::remove_dir_all(&ctx.prefix.root).unwrap();
    }
}
