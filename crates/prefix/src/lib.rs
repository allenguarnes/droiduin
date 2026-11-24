//! The per-user Droiduin prefix (`$DROIDUIN_ROOT`, default `~/.droiduin`) and where things
//! live in it, shared by the `droiduin` CLI and the hub:
//!
//! ```text
//! bin/                   droiduin, droiduin-hub, droiduin-webview (written by `droiduin setup`)
//! components/<name>/     hub-managed components, e.g. cef/ (see `components`)
//! system/framework/      framework.jar, framework-res.apk, fonts/ (unless --framework names another dir)
//! data/app/<pkg>/        base.apk (installed apps), classes.jar + its stamp, app.jsa (AppCDS)
//! data/data/<pkg>/       the app's own files
//! data/dalvik-cache/     the shared framework CDS archive and its class list (see droiduin `run`)
//! data/system/packages.list   installed packages (see `packages`)
//! data/system/sandbox_status  whether the app sandbox works on this system
//! data/system/media_codecs.toml  the media encoders that open on this machine (droiduin's probe)
//! data/media/0/          shared storage (`/sdcard`) of apps whose storage permission is Allow
//! data/media/private/<pkg>/   app-only shared storage of the others
//! log/<pkg>.log          output of the app's last run started with `run --log`; the run before: .log.1
//! ```
//!
//! Also shared: the desktop's URI scheme handlers and default applications (`mimeapps`).

pub mod components;
pub mod instance;
pub mod mimeapps;
pub mod packages;

use std::{
    env, fs, io,
    path::{Path, PathBuf},
};

#[derive(Debug, Clone)]
pub struct Prefix {
    pub root: PathBuf,
}

impl Prefix {
    /// `$DROIDUIN_ROOT`, else `~/.droiduin`, made absolute.
    pub fn from_env() -> io::Result<Prefix> {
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

    /// `bin/`: the installed `droiduin`, `droiduin-hub` and `droiduin-webview`.
    pub fn bin_dir(&self) -> PathBuf {
        self.root.join("bin")
    }

    /// The CEF (Chromium) component behind `android.webkit.WebView`.
    pub fn cef(&self) -> components::Component {
        components::Component::new(self.root.join("components/cef"))
    }

    /// The prefix's own framework directory: framework.jar, framework-res.apk and fonts/.
    pub fn system_framework(&self) -> PathBuf {
        self.root.join("system/framework")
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

    /// `data/app/<pkg>`: the APK, its translation and its CDS archive.
    pub fn app_dir(&self, package: &str) -> PathBuf {
        self.root.join("data/app").join(package)
    }

    /// `data/data/<pkg>`: the app's own files.
    pub fn data_dir(&self, package: &str) -> PathBuf {
        self.root.join("data/data").join(package)
    }

    /// Where `run --log` writes the app's output.
    pub fn log_file(&self, package: &str) -> PathBuf {
        self.root.join("log").join(format!("{package}.log"))
    }

    /// `data/dalvik-cache`: archives shared by all apps (the framework CDS base archive).
    pub fn dalvik_cache(&self) -> PathBuf {
        self.root.join("data/dalvik-cache")
    }

    /// `data/system/sandbox_status`: `ok`, or `unavailable: <why>` when the last launch
    /// found no usable user namespaces (apps then run unsandboxed).
    pub fn sandbox_status(&self) -> PathBuf {
        self.root.join("data/system/sandbox_status")
    }

    /// `data/system/media_codecs.toml`: the media encoders that open on this machine, kept
    /// with what the answer depends on, so apps don't probe them at every launch.
    pub fn media_codecs(&self) -> PathBuf {
        self.root.join("data/system/media_codecs.toml")
    }

    pub fn packages_list(&self) -> PathBuf {
        self.root.join("data/system/packages.list")
    }

    /// Empties `data/data/<pkg>` (keeping the directory); a missing one is already clear.
    /// `package` must be a valid package name (no `/`, no `..`): callers check.
    pub fn clear_data(&self, package: &str) -> io::Result<()> {
        let dir = self.data_dir(package);
        let entries = match fs::read_dir(&dir) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(()),
            entries => entries?,
        };
        for entry in entries {
            let entry = entry?;
            if entry.file_type()?.is_dir() {
                fs::remove_dir_all(entry.path())?;
            } else {
                fs::remove_file(entry.path())?;
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
        fs::write(data.join("f"), "x").unwrap();
        prefix.clear_data("a.b").unwrap();
        assert!(data.is_dir());
        assert_eq!(fs::read_dir(&data).unwrap().count(), 0);
        prefix.clear_data("missing").unwrap();
        fs::remove_dir_all(root).unwrap();
    }
}
