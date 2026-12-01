//! `droiduin setup`: installs Droiduin itself into the prefix. This binary goes to
//! `bin/droiduin`; framework.jar, the shared library jars beside it (`<name>.jar`, see
//! `Manifest::library_jars`), framework-res.apk, fonts/ and the class list of the shared base
//! archive go to `system/framework/`, where `run` and `install` look when no `--framework` is
//! given; the base archive is then built there in the background (`cds::base`). When a
//! `droiduin-hub` binary sits next to this one, it goes to `bin/droiduin-hub` with a desktop
//! entry and the Droiduin icon (`assets/icon.svg`, as hicolor
//! `scalable/apps/droiduin-hub.svg`), and the MIME types of the split-APK bundles it opens
//! (`mime/packages/droiduin.xml`); a
//! `droiduin-webview` (the WebView helper), `droiduin-speech` (the text-to-speech helper) and
//! `droiduin-system` (the Binder broker between apps), which the runtime finds next to
//! `droiduin`, go to `bin/`. The source tree's `bridge/` (beside `target/`) goes to
//! `system/bridge/`, from which `component build arm64-bridge` builds ARM translation.
//! A speech helper still running from the previous version serves on
//! until it leaves when idle.
//!
//! For the user's own prefix (no `DROIDUIN_ROOT`) with a systemd user instance, the broker's
//! socket and service units go to `$XDG_CONFIG_HOME/systemd/user` (default
//! `~/.config/systemd/user`) and the socket is enabled and started: the first app to connect
//! starts the broker. The login unit `droiduin-boot.service` goes there too, enabled only while
//! an installed package receives `BOOT_COMPLETED` ([`sync_boot_unit`]): at each login it runs
//! `droiduin boot-completed`. Without systemd, or for another prefix, the first app starts it itself
//! (`system::client`).
//!
//! Installed apps' desktop entries are then rewritten by the installed binary
//! (`desktop-entry`), so they pick up this version's launch options, and the apps' logs are
//! brought in line with this version's (`app_log::tidy`). microG's packages are translated
//! again for a new translator (`translate-installed`): other apps load microG's code from
//! that translation.
//!
//! The framework comes from `--framework <dir>`, else `../framework` beside this binary
//! (`target/framework` for a cargo build). Every file is written under a temporary name and
//! renamed, so running setup again replaces an install in place: processes still running the
//! previous version keep the files they opened (the old inodes), never a half-written one.
//!
//! Then the prefix's background processes move to the new version, as a phone reboots after a
//! system update ([`restart_background`]): apps not in use (no window, no foreground service)
//! end and start again, on this version, when something needs them (not a force stop: their
//! alarms stay, and they don't become stopped); the broker is stopped (apps connect to the
//! next one, and register again, as after a broker crash) and a new one started at once, which
//! restores the alarms the old one kept (`data/system/alarms`). An update is no boot: no
//! `BOOT_COMPLETED`, as on Android, where an app update isn't a reboot either; only when the
//! old broker kept no alarms (a version from before it did) does the new one send it, so apps
//! set their alarms again. Apps in use keep running and are listed, to be restarted by the
//! user.

use std::{
    env, fs, io,
    os::unix::ffi::OsStrExt as _,
    path::{Path, PathBuf},
    process::Command,
};

use prefix::{APP_INSTANCE, Prefix, instance, packages};

use crate::{Result, USAGE, desktop};

const HUB_ENTRY: &str = include_str!("../../hub/droiduin-hub.desktop");
const ICON: &str = include_str!("../../../assets/icon.svg");
const MIME: &str = include_str!("../../hub/droiduin-mime.xml");
const BROKER_SOCKET: &str = include_str!("../../system/droiduin-system.socket");
const BROKER_SERVICE: &str = include_str!("../../system/droiduin-system.service");
const BOOT_SERVICE: &str = include_str!("../../system/droiduin-boot.service");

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
    let list = source.join("aot-base.classlist");
    if list.is_file() {
        installed.push(copy_file(&list, &framework.join("aot-base.classlist"))?);
    }
    // Droiduin's preinstalled packages (Calendar and Contacts Storage), installed below when an
    // app needs them.
    let priv_app = source.join("priv-app");
    if priv_app.is_dir() {
        installed.push(copy_dir(&priv_app, &framework.join("priv-app"))?);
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

    // ARM translation's build scripts and sources (`component build arm64-bridge`), from the
    // source tree this binary was built in (target/<profile>/droiduin).
    let bridge = exe_dir.join("../../bridge");
    if bridge.join("build.sh").is_file() && bridge.join("package.sh").is_file() {
        installed.push(copy_dir(&bridge, &prefix.system_bridge())?);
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
    crate::preinstalled::ensure(&prefix, &framework, &[]);
    // Packages installed before component indexes get theirs (the broker reads them), and
    // native libraries extracted before Android's layout move into it.
    for package in packages::read(&prefix.packages_list()).unwrap_or_default() {
        crate::components::ensure(package.apk.as_ref(), &prefix.app_dir(&package.name));
        crate::install::migrate_native_libs(&prefix, &package.name);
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
    restart_background(&prefix);
    // Other apps load microG's code (Google's dynamite modules) from its install-time
    // translation: redone now for a new translator, before an app waits for it.
    for package in packages::read(&prefix.packages_list()).unwrap_or_default() {
        if !prefix::microg::PACKAGES.contains(&package.name.as_str()) {
            continue;
        }
        let translated = Command::new(&droiduin)
            .args(["translate-installed", &package.name])
            .status();
        if !matches!(translated, Ok(s) if s.success()) {
            eprintln!(
                "droiduin: {} was not translated for this version: it is when it next runs",
                package.name
            );
        }
    }
    // Detached: apps launched meanwhile start without it.
    let base = crate::jvm::find_java_home().and_then(|java_home| {
        crate::cds::base::build_in_background(&java_home, &framework).map_err(Into::into)
    });
    if let Err(e) = base {
        eprintln!("droiduin: the shared base archive is not built: {e}");
    }
    // Another `droiduin` first on PATH (an old `cargo install`) would shadow this installation.
    match first_on_path() {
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

/// The `droiduin` a shell runs: the first on `PATH`.
pub(crate) fn first_on_path() -> Option<PathBuf> {
    env::var_os("PATH").and_then(|p| {
        env::split_paths(&p)
            .map(|d| d.join("droiduin"))
            .find(|f| f.is_file())
    })
}

/// The hub's desktop entry with its `Exec` program replaced by `exec` (the installed binary,
/// so the entry works whether or not `bin/` is on `PATH`); the arguments after it stay.
pub(crate) fn hub_entry(exec: &[String]) -> String {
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

/// The state file each app process keeps in its data dir, before its process index
/// (`droiduin.app.AppThread`): "foreground" while it has an activity task or a foreground
/// service, else "background".
const APP_STATE: &str = ".droiduin_state.";

/// Moves the prefix's background processes to the version just installed (see the module
/// doc).
fn restart_background(prefix: &Prefix) {
    let mut in_use = Vec::new();
    for package in packages::read(&prefix.packages_list()).unwrap_or_default() {
        let dir = prefix.data_dir(&package.name);
        if !instance::running(&dir, APP_INSTANCE) {
            continue;
        }
        if app_in_use(&dir) {
            in_use.push(package.name);
            continue;
        }
        // It starts again, on this version, when something needs it.
        match crate::stop::end(prefix, &package.name) {
            Ok(Some(how)) => println!("{} {how}", package.name),
            Ok(None) => {}
            Err(e) => {
                eprintln!("droiduin: {e}");
                in_use.push(package.name);
            }
        }
    }
    let brokers = broker_pids(&prefix.root);
    // Whether the old broker kept its alarms (it wrote the file when it started).
    let kept = prefix.alarms().exists();
    for &pid in &brokers {
        // SAFETY: kill(2) of this user's droiduin-system of this prefix (`broker_pids`).
        unsafe { libc::kill(pid, libc::SIGTERM) };
    }
    if !brokers.is_empty() {
        wait_gone(&brokers);
        let restarted = match kept {
            // The new one restores the alarms and stays while any is set.
            true => crate::broker::start(prefix),
            // A broker from before alarms were kept: they ended with it, and apps set them
            // again on BOOT_COMPLETED.
            false => crate::broker::send_boot_completed(prefix),
        };
        match restarted {
            Ok(()) => println!("Restarted droiduin-system (apps connect to the new one)"),
            Err(e) => eprintln!("droiduin: droiduin-system not restarted: {e}"),
        }
    }
    if !in_use.is_empty() {
        println!(
            "Still running the previous version: {} (restart them to update)",
            in_use.join(", ")
        );
    }
}

/// Whether the running app in data dir `dir` is in use: one of its processes says so in its
/// state file ([`APP_STATE`]). Versions before state files wrote none: then an app the broker
/// started in the background (`run --background`, the instance holder's command line) counts
/// as not in use, any other as in use.
fn app_in_use(dir: &Path) -> bool {
    let mut stated = false;
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        let name = entry.file_name();
        let is_state = name.to_str().is_some_and(|n| {
            n.strip_prefix(APP_STATE)
                .is_some_and(|i| !i.is_empty() && i.bytes().all(|b| b.is_ascii_digit()))
        });
        if !is_state {
            continue;
        }
        stated = true;
        if fs::read_to_string(entry.path()).is_ok_and(|s| s.trim() == "foreground") {
            return true;
        }
    }
    if stated {
        return false;
    }
    let cmdline = instance::holder(dir, APP_INSTANCE)
        .and_then(|pid| fs::read(format!("/proc/{pid}/cmdline")).ok());
    !cmdline.is_some_and(|c| c.split(|&b| b == 0).any(|arg| arg == b"--background"))
}

/// Waits up to two seconds for processes `pids` to exit, so a new broker isn't asked
/// while the old one still accepts.
fn wait_gone(pids: &[i32]) {
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(2);
    while pids
        .iter()
        .any(|p| Path::new(&format!("/proc/{p}")).exists())
        && std::time::Instant::now() < deadline
    {
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
}

/// This user's running `droiduin-system` processes of the prefix at `root`: the prefix each
/// serves is the one its environment names (`DROIDUIN_ROOT`, relative to its working
/// directory; else `~/.droiduin`), as `Prefix::from_env` reads it there.
fn broker_pids(root: &Path) -> Vec<i32> {
    use std::os::unix::fs::MetadataExt as _;
    // SAFETY: getuid(2) has no failure and no memory effects.
    let me = unsafe { libc::getuid() };
    let root = root.canonicalize().unwrap_or_else(|_| root.to_owned());
    let mut found = Vec::new();
    for entry in fs::read_dir("/proc").into_iter().flatten().flatten() {
        let Some(pid) = entry
            .file_name()
            .to_str()
            .and_then(|p| p.parse::<i32>().ok())
        else {
            continue;
        };
        let proc = entry.path();
        let ours = fs::metadata(&proc).is_ok_and(|m| m.uid() == me);
        let broker =
            fs::read_to_string(proc.join("comm")).is_ok_and(|c| c.trim_end() == "droiduin-system");
        if !ours || !broker {
            continue;
        }
        let Ok(environ) = fs::read(proc.join("environ")) else {
            continue;
        };
        let var = |name: &[u8]| {
            environ.split(|&b| b == 0).find_map(|kv| {
                kv.strip_prefix(name)?
                    .strip_prefix(b"=")
                    .filter(|v| !v.is_empty())
                    .map(|v| PathBuf::from(std::ffi::OsStr::from_bytes(v)))
            })
        };
        let served = match var(b"DROIDUIN_ROOT") {
            Some(r) if r.is_relative() => fs::read_link(proc.join("cwd")).map(|cwd| cwd.join(r)),
            Some(r) => Ok(r),
            None => var(b"HOME")
                .map(|h| h.join(".droiduin"))
                .ok_or_else(|| io::ErrorKind::NotFound.into()),
        };
        if served
            .and_then(|p| p.canonicalize())
            .is_ok_and(|p| p == root)
        {
            found.push(pid);
        }
    }
    found
}

/// Whether the user has a systemd user instance (`systemctl --user is-system-running`).
pub(crate) fn has_systemd_user() -> bool {
    // `is-system-running` exits nonzero for "degraded" too: its answer tells.
    Command::new("systemctl")
        .args(["--user", "is-system-running"])
        .stdin(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .output()
        .is_ok_and(|o| {
            matches!(
                String::from_utf8_lossy(&o.stdout).trim(),
                "running" | "degraded" | "starting" | "initializing" | "maintenance"
            )
        })
}

/// Where the broker's units go: `$XDG_CONFIG_HOME/systemd/user`, else
/// `~/.config/systemd/user`.
pub(crate) fn broker_units_dir() -> Option<PathBuf> {
    let config = env::var_os("XDG_CONFIG_HOME")
        .filter(|d| !d.is_empty())
        .map(PathBuf::from)
        .or_else(|| env::var_os("HOME").map(|h| Path::new(&h).join(".config")))?;
    Some(config.join("systemd/user"))
}

/// The broker's units for the binaries in `bin`: file names and contents.
pub(crate) fn broker_unit_files(bin: &Path) -> [(&'static str, String); 3] {
    let bin = bin.display().to_string();
    [
        ("droiduin-system.socket", BROKER_SOCKET.to_owned()),
        (
            "droiduin-system.service",
            BROKER_SERVICE.replace("@BIN@", &bin),
        ),
        ("droiduin-boot.service", BOOT_SERVICE.replace("@BIN@", &bin)),
    ]
}

/// Installs and starts the broker's systemd user units (socket activation), and enables the
/// login unit (`droiduin boot-completed` at each login) while an app needs it, when the user has a systemd
/// instance; the units written. Failures leave the on-demand start in place.
pub(crate) fn broker_units(bin: &Path) -> Vec<PathBuf> {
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
    if !has_systemd_user() {
        return Vec::new();
    }
    let Some(dir) = broker_units_dir() else {
        return Vec::new();
    };
    let mut written = Vec::new();
    for (name, text) in broker_unit_files(bin) {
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
    if let Ok(prefix) = Prefix::from_env() {
        sync_boot_unit(&prefix);
    }
    written
}

const BOOT_UNIT: &str = "droiduin-boot.service";
const RECEIVE_BOOT_COMPLETED: &str = "android.permission.RECEIVE_BOOT_COMPLETED";

/// Enables the login unit `droiduin-boot.service` only while an installed package of the
/// user's own prefix requests `RECEIVE_BOOT_COMPLETED`, as `systemctl --user enable` and
/// `disable` would (its link in `default.target.wants`): nothing runs at login for apps that
/// don't need it. Only where `setup` wrote the unit; never for another prefix.
pub(crate) fn sync_boot_unit(prefix: &Prefix) {
    if env::var_os("DROIDUIN_ROOT").is_some_and(|r| !r.is_empty()) {
        return;
    }
    let Some(dir) = broker_units_dir() else {
        return;
    };
    let wanted = packages::read(&prefix.packages_list())
        .unwrap_or_default()
        .iter()
        .any(|p| {
            system::index::Index::read(&prefix.app_dir(&p.name))
                .uses
                .iter()
                .any(|u| u == RECEIVE_BOOT_COMPLETED)
        });
    if let Err(e) = set_boot_unit(&dir, wanted) {
        eprintln!("droiduin: {BOOT_UNIT}: {e}");
    }
}

/// Links (`enabled`) or unlinks the login unit in units dir `dir` into `default.target.wants`,
/// if the unit is there.
fn set_boot_unit(dir: &Path, enabled: bool) -> io::Result<()> {
    let unit = dir.join(BOOT_UNIT);
    let link = dir.join("default.target.wants").join(BOOT_UNIT);
    if !enabled || !unit.is_file() {
        return match fs::remove_file(&link) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        };
    }
    if fs::read_link(&link).is_ok_and(|to| to == unit) {
        return Ok(());
    }
    fs::create_dir_all(link.parent().unwrap())?;
    let _ = fs::remove_file(&link);
    std::os::unix::fs::symlink(&unit, &link)
}

/// Copies `src` to `dst` through `<dst>.tmp` (permissions included): a new file renamed over
/// the old one, so running processes keep the old one whole. Returns `dst`.
fn copy_file(src: &Path, dst: &Path) -> Result<PathBuf> {
    let tmp = tmp_path(dst);
    fs::copy(src, &tmp).map_err(|e| format!("{}: {e}", src.display()))?;
    fs::rename(&tmp, dst)?;
    Ok(dst.to_owned())
}

/// Replaces the directory `dst` with a copy of `src` and its subdirectories (built in
/// `<dst>.tmp`, then swapped in by two renames, the old one moved aside to `<dst>.old` and
/// removed after: `dst` is missing only between the renames). Returns `dst`.
fn copy_dir(src: &Path, dst: &Path) -> Result<PathBuf> {
    let tmp = tmp_path(dst);
    remove_dir(&tmp)?;
    copy_tree(src, &tmp)?;
    let mut old = dst.as_os_str().to_owned();
    old.push(".old");
    let old = PathBuf::from(old);
    remove_dir(&old)?;
    match fs::rename(dst, &old) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e.into()),
        _ => {}
    }
    fs::rename(&tmp, dst)?;
    remove_dir(&old)?;
    Ok(dst.to_owned())
}

/// Copies the files and subdirectories of `src` into the new directory `dst` (fonts/ has
/// hyphen-data/).
fn copy_tree(src: &Path, dst: &Path) -> io::Result<()> {
    fs::create_dir(dst)?;
    for entry in fs::read_dir(src)? {
        let entry = entry?;
        let kind = entry.file_type()?;
        if kind.is_file() {
            fs::copy(entry.path(), dst.join(entry.file_name()))?;
        } else if kind.is_dir() {
            copy_tree(&entry.path(), &dst.join(entry.file_name()))?;
        }
    }
    Ok(())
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
    fn app_in_use_follows_its_processes_state_files() {
        let dir = env::temp_dir().join(format!("droiduin-setup-state-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join(".droiduin_state.0"), "background\n").unwrap();
        // A temporary file of a write in progress is not a state.
        fs::write(dir.join(".droiduin_state.1.tmp"), "foreground\n").unwrap();
        assert!(!app_in_use(&dir));
        fs::write(dir.join(".droiduin_state.1"), "foreground\n").unwrap();
        assert!(app_in_use(&dir));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn boot_unit_links_only_while_wanted() {
        // Under target/, never the user's config.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/boot-unit-{}",
            std::process::id()
        ));
        let link = dir.join("default.target.wants").join(BOOT_UNIT);
        fs::create_dir_all(&dir).unwrap();
        set_boot_unit(&dir, true).unwrap();
        assert!(link.symlink_metadata().is_err(), "no unit written: no link");
        fs::write(dir.join(BOOT_UNIT), "").unwrap();
        set_boot_unit(&dir, true).unwrap();
        assert_eq!(fs::read_link(&link).unwrap(), dir.join(BOOT_UNIT));
        set_boot_unit(&dir, true).unwrap();
        set_boot_unit(&dir, false).unwrap();
        assert!(link.symlink_metadata().is_err());
        set_boot_unit(&dir, false).unwrap();
        fs::remove_dir_all(&dir).unwrap();
    }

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
