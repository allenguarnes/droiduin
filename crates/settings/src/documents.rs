//! Files and folders an app was given through the desktop's file chooser (Android's Storage
//! Access Framework) and kept with `takePersistableUriPermission`: each app's persisted
//! [`DocumentGrant`]s, in its `[app."<package>"]` table of `permissions.toml`, keyed by the
//! host path (a quoted key starting with `/`, which no permission group key does):
//!
//! ```toml
//! [app."app.mihon"]
//! "/home/me/Manga" = "tree write 1732400000000"
//! "/home/me/notes.txt" = "file read 1732400000000"
//! ```
//!
//! The value says whether the path is a folder (`tree`: everything below it too) or one file,
//! whether the app may write, and when the grant was taken, in ms since the epoch. The app's
//! sandbox binds each one in at launch; releasing a grant (the app, or the hub's Remove)
//! takes it away at the next launch.

use std::path::{Path, PathBuf};

/// One persisted grant.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DocumentGrant {
    /// Absolute host path.
    pub path: PathBuf,
    /// A folder and everything below it, rather than one file.
    pub tree: bool,
    pub write: bool,
    /// When it was taken, ms since the epoch.
    pub time_ms: u64,
}

impl DocumentGrant {
    /// Whether `key` (an app table's key) names a grant rather than a permission.
    pub(crate) fn is_key(key: &str) -> bool {
        key.starts_with('/')
    }

    /// The grant stored under `key` with `value`; `None` when either is malformed.
    pub(crate) fn parse(key: &str, value: &str) -> Option<DocumentGrant> {
        let path = Path::new(key);
        if !path.is_absolute() {
            return None;
        }
        let mut words = value.split_whitespace();
        let tree = match words.next()? {
            "tree" => true,
            "file" => false,
            _ => return None,
        };
        let write = match words.next()? {
            "write" => true,
            "read" => false,
            _ => return None,
        };
        let time_ms = words.next().map_or(Some(0), |t| t.parse().ok())?;
        Some(DocumentGrant {
            path: path.to_owned(),
            tree,
            write,
            time_ms,
        })
    }

    /// The stored value (the path is the key).
    pub(crate) fn value(&self) -> String {
        format!(
            "{} {} {}",
            if self.tree { "tree" } else { "file" },
            if self.write { "write" } else { "read" },
            self.time_ms
        )
    }

    /// Whether this grant covers `path`: the same path, or one below a tree.
    pub fn covers(&self, path: &Path) -> bool {
        path == self.path || (self.tree && path.starts_with(&self.path))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn values_round_trip_and_bad_ones_are_refused() {
        let g = DocumentGrant::parse("/home/u/Manga", "tree write 17").unwrap();
        assert!(g.tree && g.write && g.time_ms == 17);
        assert_eq!(
            DocumentGrant::parse("/a", &g.value()).unwrap().value(),
            g.value()
        );
        assert!(DocumentGrant::parse("rel/path", "tree write 1").is_none());
        assert!(DocumentGrant::parse("/a", "folder write 1").is_none());
        assert!(DocumentGrant::parse("/a", "file maybe").is_none());
        assert!(DocumentGrant::parse("/a", "file read soon").is_none());
        assert_eq!(DocumentGrant::parse("/a", "file read").unwrap().time_ms, 0);
    }

    #[test]
    fn trees_cover_what_is_below() {
        let tree = DocumentGrant::parse("/home/u/Manga", "tree read 0").unwrap();
        assert!(tree.covers(Path::new("/home/u/Manga")));
        assert!(tree.covers(Path::new("/home/u/Manga/a/b")));
        assert!(!tree.covers(Path::new("/home/u/Manga2")));
        assert!(!tree.covers(Path::new("/home/u")));
        let file = DocumentGrant::parse("/home/u/a.txt", "file read 0").unwrap();
        assert!(!file.covers(Path::new("/home/u/a.txt/x")));
    }
}
