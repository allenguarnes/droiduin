//! Pinned shortcuts ("Add to home screen": `ShortcutManager.requestPinShortcut`, the legacy
//! `INSTALL_SHORTCUT` broadcast). Each one the user accepted is an entry of its own in the app
//! menu, `droiduin-<pkg>.shortcut.<action id>.desktop` in `$XDG_DATA_HOME/applications/`,
//! drawn with the shortcut's icon (hicolor PNGs of the same name at `desktop::ICON_SIZES`, as
//! static shortcuts' action icons, `shortcuts::icon_name`; the app's icon when it has none)
//! and launching it as the app's desktop actions do (`run --log <pkg> --shortcut <id>`).
//!
//! Only `crate::consent::pin_shortcut`, after the user's Add in Droiduin's own dialog, creates
//! an entry, and the entry existing is the pin (`getPinnedShortcuts`). `droiduin
//! desktop-entry` (run whenever the app's shortcuts change) keeps existing entries current
//! with the app's store (`shortcuts::Store`'s pinned records: the label; disabled ones hidden,
//! where Android greys them) and with the icons the framework staged in
//! `<data dir>/.droiduin_shortcut_icons/<action id>/<size>.png`, and never creates one.
//! Staged icons are taken only as PNG files of the app's own (no symlink out of its data dir).
//!
//! `droiduin pinned-shortcuts <pkg> [remove <id>]` lists them (id, label and icon name,
//! tab-separated; one per line) or removes one (the hub's app page). Uninstalling the app,
//! or clearing its data, removes them all.

use std::{
    fs,
    io::{self, Read as _},
    os::{fd::AsRawFd as _, unix::fs::OpenOptionsExt as _},
    path::{Path, PathBuf},
};

use crate::{
    Result, desktop, manifest,
    shortcuts::{self, Shortcut, Store},
};

/// Where the framework stages a shortcut's icons, in the app's data dir.
const STAGED: &str = ".droiduin_shortcut_icons";
/// The largest staged icon taken, bytes.
const MAX_ICON: u64 = 8 << 20;

/// The entry of `package`'s pinned shortcut `id`.
pub(crate) fn entry_path(data_home: &Path, package: &str, id: &str) -> PathBuf {
    data_home
        .join("applications")
        .join(format!("{}.desktop", shortcuts::icon_name(package, id)))
}

/// The ids of `package`'s pinned shortcuts, sorted.
pub(crate) fn ids(data_home: &Path, package: &str) -> Vec<String> {
    let start = shortcuts::icon_name(package, "");
    let Ok(dir) = fs::read_dir(data_home.join("applications")) else {
        return Vec::new();
    };
    let mut out: Vec<String> = dir
        .flatten()
        .filter_map(|e| {
            let name = e.file_name().into_string().ok()?;
            let action = name.strip_prefix(&start)?.strip_suffix(".desktop")?;
            let id = shortcuts::id_from_action(action)?;
            // Not another app's entry whose package name happens to continue this way.
            is_pinned_entry(&e.path()).then_some(id)
        })
        .collect();
    out.sort();
    out
}

/// Whether `path` is a pinned shortcut's entry (it launches a shortcut).
fn is_pinned_entry(path: &Path) -> bool {
    fs::read_to_string(path).is_ok_and(|text| {
        text.lines()
            .any(|l| l.starts_with("Exec=") && l.contains(" --shortcut "))
    })
}

/// The icons the framework staged for shortcut `id`, one per `desktop::ICON_SIZES`, encoded
/// again (`icons::reencode`): the app's PNGs are never decoded outside its sandbox but in a
/// confined process. `None` when one is missing, not a PNG file of the app's own, or does not
/// decode.
pub(crate) fn staged_icons(data_dir: &Path, id: &str) -> Option<Vec<Vec<u8>>> {
    crate::icons::reencode(&staged_pngs(data_dir, id)?)
}

/// The staged files of [`staged_icons`], as the app wrote them.
fn staged_pngs(data_dir: &Path, id: &str) -> Option<Vec<Vec<u8>>> {
    let own = data_dir.canonicalize().ok()?;
    let dir = staged_dir(data_dir, id);
    desktop::ICON_SIZES
        .iter()
        .map(|size| own_png(&own, &dir.join(format!("{size}.png"))))
        .collect()
}

/// Of [`staged_icons`], the one the dialog shows: the 192 px one.
pub(crate) fn preview(icons: &[Vec<u8>]) -> Option<&[u8]> {
    let i = desktop::ICON_SIZES.iter().position(|&s| s == 192)?;
    icons.get(i).map(Vec::as_slice)
}

/// Forgets the icons staged for shortcut `id`.
pub(crate) fn remove_staged(data_dir: &Path, id: &str) {
    match fs::remove_dir_all(staged_dir(data_dir, id)) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => {
            eprintln!("W/droiduin: staged shortcut icons not removed: {e}");
        }
        _ => {}
    }
}

fn staged_dir(data_dir: &Path, id: &str) -> PathBuf {
    data_dir.join(STAGED).join(shortcuts::action_id(id))
}

/// The PNG at `path` when it is a regular file in `own` once open (no symlink, nor a dir on
/// the way swapped for one meanwhile).
pub(crate) fn own_png(own: &Path, path: &Path) -> Option<Vec<u8>> {
    let file = fs::File::options()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(path)
        .ok()?;
    let opened = fs::read_link(format!("/proc/self/fd/{}", file.as_raw_fd())).ok()?;
    if !opened.starts_with(own) || !file.metadata().ok()?.is_file() {
        return None;
    }
    let mut bytes = Vec::new();
    file.take(MAX_ICON).read_to_end(&mut bytes).ok()?;
    bytes.starts_with(b"\x89PNG\r\n\x1a\n").then_some(bytes)
}

/// Writes the entry of `package`'s pinned `shortcut`, hidden while `hidden`, and its icons when
/// given (else it keeps the ones it has, else shows the app's icon).
pub(crate) fn write(
    data_home: &Path,
    package: &str,
    shortcut: &Shortcut,
    hidden: bool,
    icons: Option<&[Vec<u8>]>,
) -> Result<()> {
    let name = shortcuts::icon_name(package, &shortcut.id);
    for (size, png) in desktop::ICON_SIZES.iter().zip(icons.unwrap_or_default()) {
        let path = desktop::named_icon_path(data_home, &name, *size);
        fs::create_dir_all(path.parent().unwrap())?;
        let tmp = path.with_extension("png.tmp");
        fs::write(&tmp, png)?;
        fs::rename(&tmp, &path)?;
    }
    let icon = match desktop::named_icon_path(data_home, &name, 48).is_file() {
        true => name,
        false => desktop::app_id(package),
    };
    let mut exec = desktop::launcher(&crate::self_exe()?)?;
    exec.extend([
        "run".to_owned(),
        "--log".to_owned(),
        package.to_owned(),
        "--shortcut".to_owned(),
        shortcut.id.clone(),
    ]);
    let text = desktop::shortcut_entry(package, &shortcut.label, &exec, &icon, hidden);
    let path = entry_path(data_home, package, &shortcut.id);
    if fs::read_to_string(&path).ok().as_deref() != Some(text.as_str()) {
        desktop::write_entry(&path, &text)?;
    }
    Ok(())
}

/// Brings `package`'s pinned entries up to date with its store and staged icons (`droiduin
/// desktop-entry`); creates none.
pub(crate) fn sync(data_home: &Path, package: &str, data_dir: &Path) -> Result<()> {
    let pinned = ids(data_home, package);
    if pinned.is_empty() {
        return Ok(());
    }
    let store = Store::read(data_dir)?;
    for s in store.pinned.iter().filter(|s| pinned.contains(&s.id)) {
        let icons = staged_icons(data_dir, &s.id);
        write(
            data_home,
            package,
            s,
            store.disabled.contains(&s.id),
            icons.as_deref(),
        )?;
        if icons.is_some() {
            remove_staged(data_dir, &s.id);
        }
    }
    desktop::refresh(data_home);
    Ok(())
}

/// Removes `package`'s pinned shortcut `id` and its icons (but those an action of the app's
/// own entry shows too); whether it was pinned.
pub(crate) fn remove(data_home: &Path, package: &str, id: &str) -> Result<bool> {
    let path = entry_path(data_home, package, id);
    if !is_pinned_entry(&path) {
        return Ok(false);
    }
    fs::remove_file(&path)?;
    let name = shortcuts::icon_name(package, id);
    let app_entry = fs::read_to_string(desktop::entry_path(data_home, package)).unwrap_or_default();
    let icon_line = format!("Icon={name}");
    if !app_entry.lines().any(|l| l == icon_line) {
        for size in desktop::ICON_SIZES {
            match fs::remove_file(desktop::named_icon_path(data_home, &name, size)) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e.into()),
                _ => {}
            }
        }
    }
    desktop::refresh(data_home);
    Ok(true)
}

/// Removes all of `package`'s pinned shortcuts (uninstall).
pub(crate) fn remove_all(data_home: &Path, package: &str) -> Result<()> {
    for id in ids(data_home, package) {
        remove(data_home, package, &id)?;
    }
    Ok(())
}

/// `droiduin pinned-shortcuts <package> [remove <id>]`: see the module doc.
pub fn run(args: &[String]) -> Result<()> {
    const USAGE: &str = "usage: droiduin pinned-shortcuts <package> [remove <id>]";
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let Some((package, rest)) = args.split_first() else {
        return Err(USAGE.into());
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("invalid package name {package:?}").into());
    }
    let data_home = desktop::data_home()?;
    match rest {
        [] => {
            for id in ids(&data_home, package) {
                let text = fs::read_to_string(entry_path(&data_home, package, &id))?;
                let value = |key: &str| {
                    text.lines()
                        .find_map(|l| l.strip_prefix(key))
                        .map(shortcuts::unescape)
                        .unwrap_or_default()
                };
                let clean = |s: &str| s.replace(['\t', '\n', '\r'], " ");
                println!(
                    "{}\t{}\t{}",
                    clean(&id),
                    clean(&value("Name=")),
                    clean(&value("Icon="))
                );
            }
            Ok(())
        }
        ["remove", id] => match remove(&data_home, package, id)? {
            true => Ok(()),
            false => Err(format!("{package}: no pinned shortcut {id:?}").into()),
        },
        _ => Err(USAGE.into()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dir(name: &str) -> PathBuf {
        let d = std::env::temp_dir().join(format!("droiduin-pins-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        fs::create_dir_all(&d).unwrap();
        d
    }

    #[test]
    fn lists_only_shortcut_entries_of_the_package() {
        let home = dir("list");
        let apps = home.join("applications");
        fs::create_dir_all(&apps).unwrap();
        let entry = "[Desktop Entry]\nExec=droiduin run --log a.b --shortcut x\n";
        fs::write(apps.join("droiduin-a.b.shortcut.new-20note.desktop"), entry).unwrap();
        fs::write(apps.join("droiduin-a.b.shortcut.p.desktop"), entry).unwrap();
        // An app named a.b.shortcut.app, and an app's own entry.
        fs::write(
            apps.join("droiduin-a.b.shortcut.app.desktop"),
            "[Desktop Entry]\nExec=droiduin run --log a.b.shortcut.app\n",
        )
        .unwrap();
        fs::write(apps.join("droiduin-a.b.desktop"), entry).unwrap();
        assert_eq!(ids(&home, "a.b"), ["new note", "p"]);
        assert!(remove(&home, "a.b", "p").unwrap());
        assert!(!remove(&home, "a.b", "p").unwrap());
        assert_eq!(ids(&home, "a.b"), ["new note"]);
        fs::remove_dir_all(&home).unwrap();
    }

    #[test]
    fn takes_staged_pngs_only_as_own_png_files() {
        let data = dir("staged");
        let staged = staged_dir(&data, "s");
        fs::create_dir_all(&staged).unwrap();
        let png = b"\x89PNG\r\n\x1a\nrest".to_vec();
        for size in desktop::ICON_SIZES {
            fs::write(staged.join(format!("{size}.png")), &png).unwrap();
        }
        assert_eq!(staged_pngs(&data, "s"), Some(vec![png.clone(); 4]));
        // A symlink to a file outside the data dir, or not a PNG: none.
        let outside = dir("outside");
        fs::write(outside.join("x.png"), &png).unwrap();
        fs::remove_file(staged.join("48.png")).unwrap();
        std::os::unix::fs::symlink(outside.join("x.png"), staged.join("48.png")).unwrap();
        assert_eq!(staged_pngs(&data, "s"), None);
        fs::remove_file(staged.join("48.png")).unwrap();
        fs::write(staged.join("48.png"), b"GIF89a").unwrap();
        assert_eq!(staged_pngs(&data, "s"), None);
        remove_staged(&data, "s");
        assert!(!staged.exists());
        fs::remove_dir_all(&data).unwrap();
        fs::remove_dir_all(&outside).unwrap();
    }
}
