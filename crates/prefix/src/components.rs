//! Hub-managed components under `components/<name>/` in the prefix: one directory per
//! installed version, a `current` file naming the active one, and `previous` naming the one
//! it replaced (kept for rollback, unless the component offers none:
//! [`Component::drop_previous`]). The hub installs and switches versions; the runtime only
//! reads `current`. Components: CEF (`cef`), behind `android.webkit.WebView`, Kokoro
//! (`speech/kokoro`), the natural text-to-speech voices, and the arm64 bridge
//! (`arm64-bridge`), the ARM translation runtime.
//!
//! ```text
//! components/cef/<version>/   libcef.so, resources, locales/ (a CEF minimal distribution's
//!                             Release/ and Resources/ merged)
//! components/cef/current      "<version>\n"
//! components/cef/previous     "<version>\n"
//! ```

use std::{
    fs, io,
    path::{Path, PathBuf},
};

/// One component's directory.
#[derive(Debug, Clone)]
pub struct Component {
    pub dir: PathBuf,
}

impl Component {
    pub fn new(dir: PathBuf) -> Component {
        Component { dir }
    }

    /// Where `version` is (or would be) installed.
    pub fn version_dir(&self, version: &str) -> PathBuf {
        self.dir.join(version)
    }

    /// The active version, if its directory exists.
    pub fn current(&self) -> Option<String> {
        self.read_pointer("current")
    }

    /// The active version's directory.
    pub fn current_dir(&self) -> Option<PathBuf> {
        self.current().map(|v| self.version_dir(&v))
    }

    /// The version the active one replaced, if its directory still exists.
    pub fn previous(&self) -> Option<String> {
        self.read_pointer("previous")
    }

    fn read_pointer(&self, name: &str) -> Option<String> {
        let text = fs::read_to_string(self.dir.join(name)).ok()?;
        let version = text.trim();
        (valid_version(version) && self.version_dir(version).is_dir()).then(|| version.to_owned())
    }

    fn write_pointer(&self, name: &str, version: Option<&str>) -> io::Result<()> {
        let path = self.dir.join(name);
        let Some(version) = version else {
            return match fs::remove_file(&path) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
                _ => Ok(()),
            };
        };
        let tmp = self.dir.join(format!(".{name}.tmp{}", std::process::id()));
        fs::write(&tmp, format!("{version}\n"))?;
        fs::rename(&tmp, &path)
    }

    /// Makes the installed `version` active, remembering the active one as previous.
    pub fn activate(&self, version: &str) -> io::Result<()> {
        if !valid_version(version) || !self.version_dir(version).is_dir() {
            return Err(io::Error::new(
                io::ErrorKind::NotFound,
                format!("{version} is not installed"),
            ));
        }
        let old = self.current();
        if old.as_deref() == Some(version) {
            return Ok(());
        }
        // `current` last: a reader sees either the old or the new version.
        self.write_pointer("previous", old.as_deref())?;
        self.write_pointer("current", Some(version))
    }

    /// Swaps the active and previous versions. Errors when there is no previous one.
    pub fn roll_back(&self) -> io::Result<String> {
        let previous = self.previous().ok_or_else(|| {
            io::Error::new(
                io::ErrorKind::NotFound,
                "no previous version to roll back to",
            )
        })?;
        let current = self.current();
        self.write_pointer("previous", current.as_deref())?;
        self.write_pointer("current", Some(&previous))?;
        Ok(previous)
    }

    /// Removes installed versions other than the current and previous ones (best effort:
    /// a version that can't be removed now is tried again at the next prune).
    pub fn prune(&self) {
        let keep = [self.current(), self.previous()];
        for version in self.versions() {
            if !keep.iter().flatten().any(|k| *k == version) {
                _ = fs::remove_dir_all(self.version_dir(&version));
            }
        }
    }

    /// Forgets the previous version and removes every installed one but the current, for a
    /// component that offers no rollback. Returns the previous version, if there was one.
    pub fn drop_previous(&self) -> io::Result<Option<String>> {
        let previous = self.previous();
        self.write_pointer("previous", None)?;
        self.prune();
        Ok(previous)
    }

    /// Removes every installed version and the pointers to them; anything else in the
    /// component's directory (the hub's update state) stays.
    pub fn remove_all(&self) -> io::Result<()> {
        for name in ["current", "previous"] {
            match fs::remove_file(self.dir.join(name)) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                _ => {}
            }
        }
        for version in self.versions() {
            match fs::remove_dir_all(self.version_dir(&version)) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                _ => {}
            }
        }
        Ok(())
    }

    /// Installed version directories (names), in no particular order.
    pub fn versions(&self) -> Vec<String> {
        let Ok(entries) = fs::read_dir(&self.dir) else {
            return Vec::new();
        };
        entries
            .flatten()
            .filter(|e| e.file_type().is_ok_and(|t| t.is_dir()))
            .filter_map(|e| e.file_name().into_string().ok())
            .filter(|n| valid_version(n))
            .collect()
    }
}

/// A version name usable as a directory: no separators, not hidden, not `.`/`..`.
pub fn valid_version(version: &str) -> bool {
    !version.is_empty()
        && !version.starts_with('.')
        && !version.contains(['/', '\0', '\n'])
        && Path::new(version).file_name().is_some()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn activate_and_roll_back() {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/components-{}",
            std::process::id()
        ));
        _ = fs::remove_dir_all(&dir);
        let c = Component::new(dir.clone());
        assert_eq!(c.current(), None);
        assert!(c.activate("1.0").is_err(), "not installed");
        fs::create_dir_all(c.version_dir("1.0")).unwrap();
        fs::create_dir_all(c.version_dir("2.0+g1")).unwrap();
        c.activate("1.0").unwrap();
        assert_eq!((c.current(), c.previous()), (Some("1.0".into()), None));
        c.activate("2.0+g1").unwrap();
        assert_eq!(c.current().as_deref(), Some("2.0+g1"));
        assert_eq!(c.previous().as_deref(), Some("1.0"));
        assert_eq!(c.current_dir(), Some(dir.join("2.0+g1")));
        assert_eq!(c.roll_back().unwrap(), "1.0");
        assert_eq!(c.current().as_deref(), Some("1.0"));
        assert_eq!(c.previous().as_deref(), Some("2.0+g1"));
        let mut versions = c.versions();
        versions.sort();
        assert_eq!(versions, ["1.0", "2.0+g1"]);
        // Pruning keeps only the current and previous versions.
        fs::create_dir_all(c.version_dir("0.9")).unwrap();
        c.prune();
        let mut versions = c.versions();
        versions.sort();
        assert_eq!(versions, ["1.0", "2.0+g1"]);
        // A pointer to a removed version reads as none.
        fs::remove_dir(c.version_dir("2.0+g1")).unwrap();
        assert_eq!(c.previous(), None);
        assert!(c.roll_back().is_err());
        // Dropping the previous version leaves only the current one.
        fs::create_dir_all(c.version_dir("2.0+g1")).unwrap();
        c.activate("2.0+g1").unwrap();
        assert_eq!(c.drop_previous().unwrap().as_deref(), Some("1.0"));
        assert_eq!(
            (c.current().as_deref(), c.previous()),
            (Some("2.0+g1"), None)
        );
        assert_eq!(c.versions(), ["2.0+g1"]);
        assert!(!dir.join("previous").exists());
        assert_eq!(c.drop_previous().unwrap(), None);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn version_names_stay_inside_the_directory() {
        assert!(valid_version("158.0.3+g8c29be2+chromium-158.0.8127.18"));
        for bad in ["", ".", "..", ".tmp", "a/b", "a\nb"] {
            assert!(!valid_version(bad), "{bad:?}");
        }
    }
}
