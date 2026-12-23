//! The per-user Droiduin prefix (`$DROIDUIN_ROOT`, default `~/.droiduin`) and where things
//! live in it, shared by the `droiduin` CLI and the hub:
//!
//! Droiduin's own read-only files (binaries, framework) are either in the prefix (a source
//! install: `install.sh` runs `droiduin setup`, which copies them there) or in a system
//! installation the running binary belongs to ([`system_install`]: a release package's
//! `/usr/lib/droiduin`), which has the same `bin/` and `system/` layout; then the prefix
//! holds only the user's state.
//!
//! ```text
//! bin/                   droiduin, droiduin-hub, droiduin-webview (written by `droiduin setup`)
//! components/<name>/     hub-managed components, e.g. cef/ (see `components`)
//! system/framework/      framework.jar, framework-res.apk, fonts/, priv-app/ (unless --framework names another dir)
//! system/bridge/         the arm64 bridge's build scripts and sources (the source tree's bridge/, written by setup)
//! cache/aot-base/        the shared base archive of a system installation's framework (`droiduin`'s `cds::base`)
//! cache/arm64-bridge-build/  `droiduin component build arm64-bridge`'s work directory (its downloads stay for the next build)
//! data/app/<pkg>/        base.apk (installed apps), classes.jar + its stamp, aot-<id>.aot (droiduin's AOT cache)
//! data/app/<pkg>/lib/<isa>/  its native libraries (x86_64/, arm64/), and lib/.stamp (see `native_code`)
//! data/app/<pkg>/protection  the protection libraries its install found (see `protection`)
//! data/data/<pkg>/       the app's own files
//! data/data/<pkg>/.droiduin_launch.{lock,sock}  the app's running instance (`instance`)
//! data/data/<pkg>/.droiduin_exit  how its last run ended (`last_exit`)
//! data/data/<pkg>/.droiduin_window  its window's remembered size (the runtime writes it)
//! data/system/packages.list   installed packages (see `packages`)
//! data/system/setup      the installation this prefix was last set up for (`droiduin setup`)
//! data/system/sandbox_status  whether the app sandbox works on this system
//! data/system/media_codecs.toml  the media encoders that open on this machine (droiduin's probe)
//! data/system/queryable  packages that interacted with another, which sees them (the broker's)
//! data/system/stopped/<pkg>  a marker per stopped package: installed and never launched, or force stopped (`stopped`)
//! data/system/alarms     the broker's alarms, kept across its restarts (`droiduin-system`)
//! data/media/0/          shared storage (`/sdcard`) of apps whose storage permission is Allow
//! data/media/0/Android/{data,obb,media}/<pkg>/   an app's own dirs, whatever its storage permission
//! data/media/private/<pkg>/   app-only shared storage of the others
//! log/<pkg>.log          output of the app's last run started with `run --log` (private; see `logs`); the runs before: .log.1, .log.2
//! ```
//!
//! Also shared: the desktop's URI scheme handlers and default applications (`mimeapps`), and
//! microG's reserved package names and pinned certificate (`microg`), the preinstalled
//! system packages (`preinstalled`) and which packages are stopped (`stopped`).

pub mod arm64_bridge;
pub mod components;
pub mod instance;
pub mod last_exit;
pub mod logs;
pub mod microg;
pub mod mimeapps;
pub mod native_code;
pub mod packages;
pub mod preinstalled;
pub mod protection;
pub mod stopped;

use std::{
    env, fs, io,
    path::{Path, PathBuf},
    sync::OnceLock,
};

/// This process's prefix when set by [`set_process_root`].
static PROCESS_ROOT: OnceLock<PathBuf> = OnceLock::new();

/// The marker file at a system installation's root, naming how it was installed (`deb`,
/// `arch` or `tarball`): see [`system_install`].
pub const PACKAGED: &str = "packaged";

/// The system installation this process's binary belongs to: the directory above the
/// binary's `bin/` when it holds a [`PACKAGED`] marker (a release package's
/// `/usr/lib/droiduin`, or the release tarball's `lib/droiduin`). `None` for a source install
/// (the binaries in the prefix's `bin/`) and a cargo build.
pub fn system_install() -> Option<&'static Path> {
    static ROOT: OnceLock<Option<PathBuf>> = OnceLock::new();
    ROOT.get_or_init(|| install_root(&env::current_exe().ok()?))
        .as_deref()
}

/// The system installation of binary `exe` (see [`system_install`]).
fn install_root(exe: &Path) -> Option<PathBuf> {
    // `/proc/self/exe` of a binary replaced since it started.
    let exe = exe
        .to_str()
        .and_then(|s| s.strip_suffix(" (deleted)"))
        .map_or(exe, Path::new);
    let root = exe.parent()?.parent()?;
    root.join(PACKAGED).is_file().then(|| root.to_owned())
}

/// Removes `dir` and its contents, making any read-only directories inside it writable first.
/// Apps (e.g. dynamic code loaders) sometimes `chmod 0555` subdirectories of their data dir,
/// which makes `fs::remove_dir_all` fail with `PermissionDenied`. Never follows symlinks.
pub fn remove_dir_all(dir: &Path) -> io::Result<()> {
    match fs::remove_dir_all(dir) {
        Err(e) if e.kind() == io::ErrorKind::PermissionDenied => {
            make_dirs_writable(dir);
            fs::remove_dir_all(dir)
        }
        other => other,
    }
}

fn make_dirs_writable(dir: &Path) {
    use std::os::unix::fs::PermissionsExt as _;
    let Ok(meta) = dir.symlink_metadata() else {
        return;
    };
    if !meta.is_dir() {
        return;
    }
    let mode = meta.permissions().mode();
    if mode & 0o700 != 0o700 {
        let _ = fs::set_permissions(dir, fs::Permissions::from_mode(mode | 0o700));
    }
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            if entry.file_type().is_ok_and(|t| t.is_dir()) {
                make_dirs_writable(&entry.path());
            }
        }
    }
}

/// The disk space of `path` and everything below it, links not followed.
pub fn disk_usage(path: &Path) -> u64 {
    use std::os::unix::fs::MetadataExt as _;
    let Ok(meta) = path.symlink_metadata() else {
        return 0;
    };
    let own = meta.blocks() * 512;
    if !meta.is_dir() {
        return own;
    }
    own + fs::read_dir(path)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| disk_usage(&e.path()))
        .sum::<u64>()
}

/// `n` bytes for people: "512 KB", "3.2 MB", "1.5 GB".
pub fn size_text(n: u64) -> String {
    match n {
        n if n >= 1 << 30 => format!("{:.1} GB", n as f64 / (1u64 << 30) as f64),
        n if n >= 1 << 20 => format!("{:.1} MB", n as f64 / (1u64 << 20) as f64),
        n => format!("{} KB", n.div_ceil(1 << 10)),
    }
}

/// Makes `root` this process's prefix for [`Prefix::from_env`], whatever its environment
/// says: a sandboxed app process, whose environment names no host path, knows its prefix
/// this way. The first call wins.
pub fn set_process_root(root: PathBuf) {
    let _ = PROCESS_ROOT.set(root);
}

/// `instance` name of an app's running instance, in its data dir: held while any of the
/// app's processes runs.
pub const APP_INSTANCE: &str = ".droiduin_launch";

/// Name of the record of how an app's last run ended, in its data dir (`last_exit`).
pub const LAST_EXIT: &str = ".droiduin_exit";

#[derive(Debug, Clone)]
pub struct Prefix {
    pub root: PathBuf,
}

impl Prefix {
    /// The process's prefix ([`set_process_root`]), else `$DROIDUIN_ROOT`, else
    /// `~/.droiduin`, made absolute.
    pub fn from_env() -> io::Result<Prefix> {
        if let Some(root) = PROCESS_ROOT.get() {
            return Ok(Prefix { root: root.clone() });
        }
        let root = match env::var_os("DROIDUIN_ROOT").filter(|r| !r.is_empty()) {
            Some(root) => PathBuf::from(root),
            None => {
                let home = env::var_os("HOME").ok_or_else(|| {
                    io::Error::new(
                        io::ErrorKind::NotFound,
                        "neither DROIDUIN_ROOT nor HOME is set",
                    )
                })?;
                PathBuf::from(home).join(".droiduin")
            }
        };
        Ok(Prefix {
            root: std::path::absolute(root)?,
        })
    }

    /// The directory of Droiduin's own read-only files: the [`system_install`] this binary
    /// belongs to, else the prefix (a source install, or a cargo build).
    fn install_dir(&self) -> &Path {
        system_install().unwrap_or(&self.root)
    }

    /// `bin/` of the installation in use: `droiduin`, `droiduin-hub`, `droiduin-webview`,
    /// `droiduin-speech` and `droiduin-system`.
    pub fn bin_dir(&self) -> PathBuf {
        self.install_dir().join("bin")
    }

    /// The CEF (Chromium) component behind `android.webkit.WebView`.
    pub fn cef(&self) -> components::Component {
        components::Component::new(self.root.join("components/cef"))
    }

    /// The arm64 bridge component: the ARM translation runtime and the guest (arm64 bionic)
    /// system for apps with native code for ARM only.
    pub fn arm64_bridge(&self) -> components::Component {
        components::Component::new(self.root.join("components/arm64-bridge"))
    }

    /// The component named `name`, in `components/` (`droiduin component install <name>`).
    pub fn component(&self, name: &str) -> components::Component {
        components::Component::new(self.root.join("components").join(name))
    }

    /// The framework directory of the installation in use: framework.jar, framework-res.apk
    /// and fonts/.
    pub fn system_framework(&self) -> PathBuf {
        self.install_dir().join("system/framework")
    }

    /// `system/bridge/` of the installation in use: the arm64 bridge's build scripts and
    /// sources (the source tree's `bridge/`), from which `droiduin component build
    /// arm64-bridge` builds the component.
    pub fn system_bridge(&self) -> PathBuf {
        self.install_dir().join("system/bridge")
    }

    /// `data/system/setup`: the installation the prefix was last set up for.
    pub fn setup_stamp(&self) -> PathBuf {
        self.root.join("data/system/setup")
    }

    /// The directory holding framework.jar and framework-res.apk: `dir` if given, else the
    /// prefix's own. Errors when framework.jar is missing there.
    pub fn framework_dir(&self, dir: Option<&Path>) -> io::Result<PathBuf> {
        let dir = match dir {
            Some(d) => std::path::absolute(d)?,
            None => self.system_framework(),
        };
        let jar = dir.join("framework.jar");
        if !jar.is_file() {
            return Err(io::Error::new(
                io::ErrorKind::NotFound,
                format!(
                    "{} not found: run `droiduin setup --framework <dir>`, or pass --framework <dir>",
                    jar.display()
                ),
            ));
        }
        Ok(dir)
    }

    /// `data/app/<pkg>`: the APK, its translation and its AOT cache.
    pub fn app_dir(&self, package: &str) -> PathBuf {
        self.root.join("data/app").join(package)
    }

    /// `data/data/<pkg>`: the app's own files.
    pub fn data_dir(&self, package: &str) -> PathBuf {
        self.root.join("data/data").join(package)
    }

    /// Whether `package` runs: its instance lock is held (see `instance::running`).
    pub fn running(&self, package: &str) -> bool {
        instance::running(&self.data_dir(package), APP_INSTANCE)
    }

    /// Whether `package`'s running process is ending: its windows are gone and it takes no
    /// more launches, but its exit work still holds the instance lock (`instance::ending`).
    pub fn ending(&self, package: &str) -> bool {
        instance::ending(&self.data_dir(package), APP_INSTANCE)
    }

    /// `data/data/<pkg>/.droiduin_exit`: how the app's last run ended (`last_exit`).
    pub fn last_exit(&self, package: &str) -> PathBuf {
        self.data_dir(package).join(LAST_EXIT)
    }

    /// `data/data/<pkg>/.droiduin_hs_err.log`: where the app's JVM writes its fatal error
    /// report (`-XX:ErrorFile`), the one writable place its sandbox keeps; the run moves it
    /// to [`crash_report`](Self::crash_report) when the app ends.
    pub fn jvm_error_file(&self, package: &str) -> PathBuf {
        self.data_dir(package).join(".droiduin_hs_err.log")
    }

    /// `data/data/<pkg>/.droiduin_window`: the app's remembered window size,
    /// `"<width> <height> <maximized 0|1>"` in dp.
    pub fn window_size(&self, package: &str) -> PathBuf {
        self.data_dir(package).join(".droiduin_window")
    }

    /// `log/`: the apps' logs (`logs`).
    pub fn log_dir(&self) -> PathBuf {
        self.root.join("log")
    }

    /// Where `run --log` writes the app's output.
    pub fn log_file(&self, package: &str) -> PathBuf {
        self.log_dir().join(format!("{package}.log"))
    }

    /// The JVM's report of the app's last native crash (`logs::crash_report`).
    pub fn crash_report(&self, package: &str) -> PathBuf {
        logs::crash_report(&self.log_file(package))
    }

    /// `data/system/sandbox_status`: `ok`, or `unavailable: <why>` when the last launch
    /// found no usable user namespaces (apps then run unsandboxed).
    pub fn sandbox_status(&self) -> PathBuf {
        self.root.join("data/system/sandbox_status")
    }

    /// `data/system/display_status`: `restricted` when the last sandboxed launch with a
    /// display gave the app a Wayland security context, `unrestricted` when the compositor
    /// had none (the app then reaches all of the compositor's features).
    pub fn display_status(&self) -> PathBuf {
        self.root.join("data/system/display_status")
    }

    /// `data/system/media_codecs.toml`: the media encoders that open on this machine, kept
    /// with what the answer depends on, so apps don't probe them at every launch.
    pub fn media_codecs(&self) -> PathBuf {
        self.root.join("data/system/media_codecs.toml")
    }

    /// `data/system/app_usage`: when the user last used each app in the foreground
    /// (`<package>\t<Unix ms>` lines), which `droiduin-system` keeps for App Standby.
    pub fn app_usage(&self) -> PathBuf {
        self.root.join("data/system/app_usage")
    }

    /// `data/system/alarms`: the alarms the `droiduin-system` broker holds, kept across its
    /// restarts (its `alarms`); a broker writes it as soon as it starts.
    pub fn alarms(&self) -> PathBuf {
        self.root.join("data/system/alarms")
    }

    pub fn packages_list(&self) -> PathBuf {
        self.root.join("data/system/packages.list")
    }

    /// `data/system/queryable`: which package sees which other because that one interacted
    /// with it (`system::visibility`; droiduin-system writes it).
    pub fn queryable(&self) -> PathBuf {
        self.root.join("data/system/queryable")
    }

    /// Empties `data/data/<pkg>` (keeping the directory) and removes the app's logs; a missing
    /// one is already clear. `package` must be a valid package name (no `/`, no `..`): callers
    /// check.
    pub fn clear_data(&self, package: &str) -> io::Result<()> {
        logs::remove(&self.log_file(package))?;
        let dir = self.data_dir(package);
        let entries = match fs::read_dir(&dir) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(()),
            entries => entries?,
        };
        for entry in entries {
            let entry = entry?;
            if entry.file_type()?.is_dir() {
                remove_dir_all(&entry.path())?;
            } else {
                fs::remove_file(entry.path())?;
            }
        }
        Ok(())
    }
}

/// Whether `package`, installed by `installer`, keeps its background activity while the user
/// turned it off by default: what other apps depend on, the platform itself (`android`),
/// Droiduin's preinstalled packages, and what a component installed (microG, its add-ons).
/// The user's own choice for the package still wins.
pub fn background_exempt(package: &str, installer: Option<&str>) -> bool {
    package == "android"
        || preinstalled::is(package, installer)
        || microg::is_reserved(package)
        || installer == Some(microg::INSTALLER)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_what_apps_depend_on_is_exempt_from_the_background_default() {
        for (package, _) in preinstalled::PACKAGES {
            assert!(background_exempt(package, Some(preinstalled::INSTALLER)));
            assert!(!background_exempt(package, None));
        }
        for package in microg::PACKAGES {
            assert!(background_exempt(package, Some(microg::INSTALLER)));
        }
        assert!(background_exempt(
            "org.example.overlay",
            Some(microg::INSTALLER)
        ));
        assert!(background_exempt("android", None));
        assert!(!background_exempt("org.example.app", None));
        assert!(!background_exempt(
            "org.example.app",
            Some("org.example.store")
        ));
    }

    #[test]
    fn install_root_needs_the_marker_above_bin() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/install-{}",
            std::process::id()
        ));
        fs::create_dir_all(root.join("bin")).unwrap();
        let exe = root.join("bin/droiduin");
        assert_eq!(install_root(&exe), None);
        fs::write(root.join(PACKAGED), "deb\n").unwrap();
        assert_eq!(install_root(&exe).as_deref(), Some(root.as_path()));
        let replaced = PathBuf::from(format!("{} (deleted)", exe.display()));
        assert_eq!(install_root(&replaced).as_deref(), Some(root.as_path()));
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn clear_data_empties_the_dir_and_keeps_it() {
        // Under target/, never /tmp.
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/clear-{}",
            std::process::id()
        ));
        let prefix = Prefix { root: root.clone() };
        let data = prefix.data_dir("a.b");
        fs::create_dir_all(data.join("shared_prefs")).unwrap();
        fs::write(data.join("shared_prefs/p.xml"), "x").unwrap();
        // Read-only subdirectory with a read-only file inside (e.g. dynamic code loader cache).
        let ro = data.join("files/zoin/ro_dir");
        fs::create_dir_all(&ro).unwrap();
        fs::write(ro.join("lib.so"), "x").unwrap();
        {
            use std::os::unix::fs::PermissionsExt as _;
            fs::set_permissions(ro.join("lib.so"), fs::Permissions::from_mode(0o444)).unwrap();
            fs::set_permissions(&ro, fs::Permissions::from_mode(0o555)).unwrap();
        }
        fs::write(data.join("f"), "x").unwrap();
        fs::create_dir_all(prefix.log_dir()).unwrap();
        fs::write(prefix.log_file("a.b"), "x").unwrap();
        fs::write(prefix.log_file("a.b.c"), "x").unwrap();
        fs::write(prefix.crash_report("a.b"), "x").unwrap();
        prefix.clear_data("a.b").unwrap();
        assert!(data.is_dir());
        assert!(!prefix.log_file("a.b").exists() && prefix.log_file("a.b.c").exists());
        assert!(!prefix.crash_report("a.b").exists());
        assert_eq!(fs::read_dir(&data).unwrap().count(), 0);
        prefix.clear_data("missing").unwrap();
        fs::remove_dir_all(root).unwrap();
    }
}
