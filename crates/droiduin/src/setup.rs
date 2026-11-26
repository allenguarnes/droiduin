//! `droiduin setup`: installs Droiduin itself into the prefix. This binary goes to
//! `bin/droiduin`; framework.jar, the shared library jars beside it (`<name>.jar`, see
//! `Manifest::library_jars`), framework-res.apk and fonts/ go to `system/framework/`, where
//! `run` and `install` look when no `--framework` is given. When a `droiduin-hub`
//! binary sits next to this one, it goes to `bin/droiduin-hub` with a desktop entry and the
//! Droiduin icon (`assets/icon.svg`, as hicolor `scalable/apps/droiduin-hub.svg`), and the
//! MIME types of the split-APK bundles it opens (`mime/packages/droiduin.xml`); a
//! `droiduin-webview` (the WebView helper), `droiduin-speech` (the text-to-speech helper) and
//! `droiduin-system` (the Binder broker between apps), which the runtime finds next to
//! `droiduin`, go to `bin/`. A speech helper still running from the previous version serves on
//! until it leaves when idle.
//!
//! For the user's own prefix (no `DROIDUIN_ROOT`) with a systemd user instance, the broker's
//! socket and service units go to `$XDG_CONFIG_HOME/systemd/user` (default
//! `~/.config/systemd/user`) and the socket is enabled and started: the first app to connect
//! starts the broker. Without systemd, or for another prefix, the first app starts it itself
//! (`system::client`).
//!
//! Installed apps' desktop entries are then rewritten by the installed binary
//! (`desktop-entry`), so they pick up this version's launch options, and the apps' logs are
//! brought in line with this version's (`app_log::tidy`).
//!
//! The framework comes from `--framework <dir>`, else `../framework` beside this binary
//! (`target/framework` for a cargo build). Every file is written under a temporary name and
//! renamed, so running setup again replaces an install in place.

use std::{
    env, fs, io,
    path::{Path, PathBuf},
    process::Command,
};

use prefix::{Prefix, packages};

use crate::{Result, USAGE, desktop};

const HUB_ENTRY: &str = include_str!("../../hub/droiduin-hub.desktop");
const ICON: &str = include_str!("../../../assets/icon.svg");
const MIME: &str = include_str!("../../hub/droiduin-mime.xml");
const BROKER_SOCKET: &str = include_str!("../../system/droiduin-system.socket");
const BROKER_SERVICE: &str = include_str!("../../system/droiduin-system.service");

pub fn run(args: &[String]) -> Result<()> {
    let exe = crate::self_exe()?;
    let exe_dir = exe.parent().ok_or("the droiduin binary has no directory")?;
    let source = std::path::absolute(match args {
        [] => exe_dir.join("../framework"),
        [flag, dir] if flag == "--framework" => PathBuf::from(dir),
        _ => return Err(USAGE.into()),
    })?;
    for name in ["framework.jar", "framework-res.apk"] {
        if !source.join(name).is_file() {
            return Err(format!(
                "{} not found: build the framework (framework/build.sh, framework/res/build.sh) \
                 or pass --framework <dir>",
                source.join(name).display()
            )
            .into());
        }
    }

    let prefix = Prefix::from_env()?;
    let (bin, framework) = (prefix.bin_dir(), prefix.system_framework());
    fs::create_dir_all(&bin)?;
    fs::create_dir_all(&framework)?;
    let mut installed = vec![copy_file(&exe, &bin.join("droiduin"))?];
    for name in ["framework.jar", "framework-res.apk"] {
        installed.push(copy_file(&source.join(name), &framework.join(name))?);
    }
    for entry in fs::read_dir(&source)? {
        let name = entry?.file_name();
        if name != "framework.jar" && name.to_string_lossy().ends_with(".jar") {
            installed.push(copy_file(&source.join(&name), &framework.join(&name))?);
        }
    }
    let fonts = source.join("fonts");
    if fonts.is_dir() {
        installed.push(copy_dir(&fonts, &framework.join("fonts"))?);
    } else {
        eprintln!(
            "droiduin: {} not found (framework/fonts/build.sh): apps use the system fonts",
            fonts.display()
        );
    }

    for name in ["droiduin-webview", speech::connect::BINARY] {
        let helper = exe_dir.join(name);
        if helper.is_file() {
            installed.push(copy_file(&helper, &bin.join(name))?);
        }
    }

    let broker = exe_dir.join("droiduin-system");
    if broker.is_file() {
        installed.push(copy_file(&broker, &bin.join("droiduin-system"))?);
        if env::var_os("DROIDUIN_ROOT").is_none_or(|r| r.is_empty()) {
            installed.extend(broker_units(&bin));
        }
    }

    let hub = exe_dir.join("droiduin-hub");
    if hub.is_file() {
        let installed_hub = copy_file(&hub, &bin.join("droiduin-hub"))?;
        let data_home = desktop::data_home()?;
        let entry = data_home.join("applications/droiduin-hub.desktop");
        desktop::write_entry(&entry, &hub_entry(&desktop::launcher(&installed_hub)?))?;
        let icon = data_home.join("icons/hicolor/scalable/apps/droiduin-hub.svg");
        fs::create_dir_all(icon.parent().unwrap())?;
        fs::write(tmp_path(&icon), ICON)?;
        fs::rename(tmp_path(&icon), &icon)?;
        let mime = data_home.join("mime/packages/droiduin.xml");
        fs::create_dir_all(mime.parent().unwrap())?;
        fs::write(tmp_path(&mime), MIME)?;
        fs::rename(tmp_path(&mime), &mime)?;
        // Failures are ignored, as for `desktop::refresh`: the types then stay unknown.
        let _ = Command::new("update-mime-database")
            .arg(data_home.join("mime"))
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .status();
        desktop::refresh(&data_home);
        installed.extend([installed_hub, entry, icon, mime]);
    }

    for path in &installed {
        println!("Installed {}", path.display());
    }
    if let Err(e) = crate::install::migrate_installer_files(&prefix) {
        eprintln!("droiduin: installers were not moved into packages.list: {e}");
    }
    // Apps' logs: private, kept a while, and what older versions wrote filtered and redacted.
    if let Err(e) = crate::app_log::tidy(&prefix) {
        eprintln!("droiduin: the apps' logs were not tidied: {e}");
    }
    // Packages installed by versions before per-package uids get theirs now.
    if let Err(e) = packages::update(&prefix.packages_list(), |_| ()) {
        eprintln!("droiduin: packages were not given uids: {e}");
    }
    // Packages installed before component indexes get theirs (the broker reads them).
    for package in packages::read(&prefix.packages_list()).unwrap_or_default() {
        crate::components::ensure(package.apk.as_ref(), &prefix.app_dir(&package.name));
    }
    // The installed binary writes them, so they launch it (`entry_text` uses its own path).
    let droiduin = bin.join("droiduin");
    for package in packages::read(&prefix.packages_list()).unwrap_or_default() {
        let updated = Command::new(&droiduin)
            .args(["desktop-entry", &package.name])
            .status();
        if !matches!(updated, Ok(s) if s.success()) {
            eprintln!(
                "droiduin: the desktop entry of {} was not updated",
                package.name
            );
        }
    }
    // Probed now, so the first app to list media codecs doesn't wait for it.
    if let Err(e) = crate::ffmpeg::encoder_cache::probe_in_helper(&prefix.root) {
        eprintln!("droiduin: media encoders were not probed: {e}");
    }
    // The `droiduin` a shell runs: the first on PATH. Another one (an old `cargo install`)
    // there would shadow this installation.
    let first = env::var_os("PATH").and_then(|p| {
        env::split_paths(&p)
            .map(|d| d.join("droiduin"))
            .find(|f| f.is_file())
    });
    match first {
        Some(f) if f != droiduin => println!(
            "{} comes first on PATH and is not this installation: remove it, or put {} before it.",
            f.display(),
            bin.display()
        ),
        None => println!(
            "Add {} to PATH to run droiduin from a shell.",
            bin.display()
        ),
        _ => {}
    }
    Ok(())
}

/// The hub's desktop entry with its `Exec` program replaced by `exec` (the installed binary,
/// so the entry works whether or not `bin/` is on `PATH`); the arguments after it stay.
fn hub_entry(exec: &[String]) -> String {
    let mut out = String::with_capacity(HUB_ENTRY.len() + 64);
    for line in HUB_ENTRY.lines() {
        if let Some(command) = line.strip_prefix("Exec=") {
            out.push_str("Exec=");
            desktop::exec_value(exec, &mut out);
            if let Some((_, args)) = command.split_once(' ') {
                out.push(' ');
                out.push_str(args);
            }
        } else {
            out.push_str(line);
        }
        out.push('\n');
    }
    out
}

/// Copies `src` to `dst` through `<dst>.tmp` (permissions included). Returns `dst`.
/// Installs and starts the broker's systemd user units (socket activation), when the user
/// has a systemd instance; the units written. Failures leave the on-demand start in place.
fn broker_units(bin: &Path) -> Vec<PathBuf> {
    let systemctl = |args: &[&str]| {
        Command::new("systemctl")
            .arg("--user")
            .args(args)
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::null())
            .stderr(std::process::Stdio::null())
            .status()
            .is_ok_and(|s| s.success())
    };
    // `is-system-running` exits nonzero for "degraded" too: its answer tells.
    let has_instance = Command::new("systemctl")
        .args(["--user", "is-system-running"])
        .stdin(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .output()
        .is_ok_and(|o| {
            matches!(
                String::from_utf8_lossy(&o.stdout).trim(),
                "running" | "degraded" | "starting" | "initializing" | "maintenance"
            )
        });
    if !has_instance {
        return Vec::new();
    }
    let Some(config) = env::var_os("XDG_CONFIG_HOME")
        .filter(|d| !d.is_empty())
        .map(PathBuf::from)
        .or_else(|| env::var_os("HOME").map(|h| Path::new(&h).join(".config")))
    else {
        return Vec::new();
    };
    let dir = config.join("systemd/user");
    let service = BROKER_SERVICE.replace("@BIN@", &bin.display().to_string());
    let mut written = Vec::new();
    for (name, text) in [
        ("droiduin-system.socket", BROKER_SOCKET),
        ("droiduin-system.service", service.as_str()),
    ] {
        let path = dir.join(name);
        let wrote = fs::create_dir_all(&dir)
            .and_then(|()| fs::write(tmp_path(&path), text))
            .and_then(|()| fs::rename(tmp_path(&path), &path));
        match wrote {
            Ok(()) => written.push(path),
            Err(e) => {
                eprintln!("droiduin: {}: {e}", path.display());
                return written;
            }
        }
    }
    if !(systemctl(&["daemon-reload"]) && systemctl(&["enable", "--now", "droiduin-system.socket"]))
    {
        eprintln!("droiduin: droiduin-system.socket was not started; apps start the broker");
    }
    written
}

fn copy_file(src: &Path, dst: &Path) -> Result<PathBuf> {
    let tmp = tmp_path(dst);
    fs::copy(src, &tmp).map_err(|e| format!("{}: {e}", src.display()))?;
    fs::rename(&tmp, dst)?;
    Ok(dst.to_owned())
}

/// Replaces the directory `dst` with a copy of the files directly in `src` (built in
/// `<dst>.tmp`, then swapped in). Returns `dst`.
fn copy_dir(src: &Path, dst: &Path) -> Result<PathBuf> {
    let tmp = tmp_path(dst);
    remove_dir(&tmp)?;
    fs::create_dir(&tmp)?;
    for entry in fs::read_dir(src)? {
        let entry = entry?;
        // ponytail: flat directories only (fonts/ is); recurse if one ever nests.
        if entry.file_type()?.is_file() {
            fs::copy(entry.path(), tmp.join(entry.file_name()))?;
        }
    }
    remove_dir(dst)?;
    fs::rename(&tmp, dst)?;
    Ok(dst.to_owned())
}

fn tmp_path(path: &Path) -> PathBuf {
    let mut name = path.file_name().unwrap_or_default().to_owned();
    name.push(".tmp");
    path.with_file_name(name)
}

fn remove_dir(dir: &Path) -> io::Result<()> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hub_entry_runs_the_installed_binary() {
        let entry = hub_entry(&["/p q/bin/droiduin-hub".to_owned()]);
        assert!(entry.starts_with("[Desktop Entry]\n"), "{entry}");
        assert!(
            entry.contains("\nExec=\"/p q/bin/droiduin-hub\" --install %f\n"),
            "{entry}"
        );
        assert_eq!(entry.matches("Exec=").count(), 1, "{entry}");
        assert!(entry.contains("\nIcon=droiduin-hub\n"), "{entry}");
        assert!(
            entry.contains(
                "\nMimeType=application/vnd.android.package-archive;application/x-apkm;\
                 application/x-apks;application/x-xapk;\n"
            ),
            "{entry}"
        );
    }
}
