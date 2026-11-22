//! The per-user prefix (`$DROIDUIN_ROOT`, default `~/.droiduin`) and where things live in it:
//!
//! ```text
//! system/framework/      framework.jar, framework-res.apk (unless --framework names another dir)
//! data/app/<pkg>/        base.apk (installed apps), classes.jar + its stamp, app.jsa (AppCDS)
//! data/data/<pkg>/       the app's own files
//! data/system/packages.list   installed packages (see `packages`)
//! ```

use std::{
    env,
    path::{Path, PathBuf},
};

use crate::Result;

pub struct Prefix {
    pub root: PathBuf,
}

impl Prefix {
    /// `$DROIDUIN_ROOT`, else `~/.droiduin`, made absolute.
    pub fn from_env() -> Result<Prefix> {
        let root = match env::var_os("DROIDUIN_ROOT").filter(|r| !r.is_empty()) {
            Some(root) => PathBuf::from(root),
            None => {
                let home = env::var_os("HOME").ok_or("neither DROIDUIN_ROOT nor HOME is set")?;
                PathBuf::from(home).join(".droiduin")
            }
        };
        Ok(Prefix {
            root: std::path::absolute(root)?,
        })
    }

    /// The directory holding framework.jar and framework-res.apk: `dir` if given, else the
    /// prefix's own. Errors when framework.jar is missing there.
    pub fn framework_dir(&self, dir: Option<&Path>) -> Result<PathBuf> {
        let dir = match dir {
            Some(d) => std::path::absolute(d)?,
            None => self.root.join("system/framework"),
        };
        if !dir.join("framework.jar").is_file() {
            return Err(format!(
                "{} not found: build it with framework/build.sh and pass --framework target/framework",
                dir.join("framework.jar").display()
            )
            .into());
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

    pub fn packages_list(&self) -> PathBuf {
        self.root.join("data/system/packages.list")
    }
}
