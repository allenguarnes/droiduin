//! Shared storage: Android's shared folders under `/sdcard` and the host folders they map
//! to for apps whose storage permission is Allow.
//!
//! Each [`Folder`] has a [`Mapping`], kept in the `[storage]` table of `permissions.toml`:
//! the default (the XDG user dir, from `$XDG_CONFIG_HOME/user-dirs.dirs`, else `~/Downloads`
//! and so on), a folder the user picked, or unmapped (it stays in the prefix). A mapping that
//! resolves to the home directory itself, one of its ancestors or a missing folder counts as
//! unmapped: an app never gets the whole home through it.
//!
//! Spec: <https://www.freedesktop.org/wiki/Software/xdg-user-dirs/>.

use std::{
    env, fs,
    path::{Path, PathBuf},
};

/// An Android shared folder.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum Folder {
    Download,
    Documents,
    Pictures,
    Dcim,
    Music,
    Movies,
}

/// Where a folder goes.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub enum Mapping {
    /// The XDG user dir.
    #[default]
    Default,
    /// A folder the user picked.
    Folder(PathBuf),
    /// Kept in the prefix.
    Unmapped,
}

impl Folder {
    pub const ALL: [Folder; 6] = [
        Folder::Download,
        Folder::Documents,
        Folder::Pictures,
        Folder::Dcim,
        Folder::Music,
        Folder::Movies,
    ];

    /// The directory name under `/sdcard` (`Environment.DIRECTORY_*`).
    pub fn name(self) -> &'static str {
        match self {
            Folder::Download => "Download",
            Folder::Documents => "Documents",
            Folder::Pictures => "Pictures",
            Folder::Dcim => "DCIM",
            Folder::Music => "Music",
            Folder::Movies => "Movies",
        }
    }

    /// The key in `permissions.toml`.
    pub fn key(self) -> &'static str {
        match self {
            Folder::Download => "download",
            Folder::Documents => "documents",
            Folder::Pictures => "pictures",
            Folder::Dcim => "dcim",
            Folder::Music => "music",
            Folder::Movies => "movies",
        }
    }

    pub fn from_key(key: &str) -> Option<Folder> {
        Folder::ALL.into_iter().find(|f| f.key() == key)
    }

    /// The XDG variable and its usual folder name. Camera photos (DCIM) go with pictures.
    fn xdg(self) -> (&'static str, &'static str) {
        match self {
            Folder::Download => ("XDG_DOWNLOAD_DIR", "Downloads"),
            Folder::Documents => ("XDG_DOCUMENTS_DIR", "Documents"),
            Folder::Pictures | Folder::Dcim => ("XDG_PICTURES_DIR", "Pictures"),
            Folder::Music => ("XDG_MUSIC_DIR", "Music"),
            Folder::Movies => ("XDG_VIDEOS_DIR", "Videos"),
        }
    }
}

impl Mapping {
    pub(crate) fn parse(value: &str) -> Option<Mapping> {
        match value {
            "none" => Some(Mapping::Unmapped),
            "default" => Some(Mapping::Default),
            v if v.starts_with('/') => Some(Mapping::Folder(v.into())),
            _ => None,
        }
    }

    /// The value in the file; `None` for the default (left out).
    pub(crate) fn key(&self) -> Option<String> {
        match self {
            Mapping::Default => None,
            Mapping::Unmapped => Some("none".into()),
            Mapping::Folder(p) => Some(p.display().to_string()),
        }
    }
}

/// The user's XDG user dirs.
#[derive(Debug, Clone, Default)]
pub struct UserDirs {
    home: PathBuf,
    entries: Vec<(String, PathBuf)>,
}

impl UserDirs {
    /// `$XDG_CONFIG_HOME/user-dirs.dirs` (default `~/.config`) for `$HOME`.
    pub fn load() -> UserDirs {
        let home = PathBuf::from(env::var_os("HOME").unwrap_or_default());
        let config = env::var_os("XDG_CONFIG_HOME")
            .filter(|c| Path::new(c).is_absolute())
            .map_or_else(|| home.join(".config"), PathBuf::from);
        let text = fs::read_to_string(config.join("user-dirs.dirs")).unwrap_or_default();
        UserDirs::parse(home, &text)
    }

    fn parse(home: PathBuf, text: &str) -> UserDirs {
        let mut entries = Vec::new();
        for line in text.lines() {
            let Some((key, value)) = line.trim().split_once('=') else {
                continue;
            };
            let value = value.trim().trim_matches('"');
            let path = if let Some(rest) = value.strip_prefix("$HOME") {
                home.join(rest.trim_start_matches('/'))
            } else if value.starts_with('/') {
                PathBuf::from(value)
            } else {
                continue;
            };
            entries.push((key.trim().to_owned(), path));
        }
        UserDirs { home, entries }
    }

    /// The default host folder of `folder`, whether or not it exists.
    pub fn default_folder(&self, folder: Folder) -> PathBuf {
        let (var, name) = folder.xdg();
        self.entries
            .iter()
            .rev()
            .find(|(k, _)| k == var)
            .map_or_else(|| self.home.join(name), |(_, p)| p.clone())
    }

    /// The host folder `mapping` gives `folder`, or `None` when it stays in the prefix (see
    /// the module docs).
    pub fn resolve(&self, folder: Folder, mapping: &Mapping) -> Option<PathBuf> {
        let path = match mapping {
            Mapping::Unmapped => return None,
            Mapping::Default => self.default_folder(folder),
            Mapping::Folder(p) => p.clone(),
        };
        let path = path.canonicalize().ok().filter(|p| p.is_dir())?;
        let home = self
            .home
            .canonicalize()
            .unwrap_or_else(|_| self.home.clone());
        (!home.starts_with(&path)).then_some(path)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_user_dirs_and_falls_back() {
        let dirs = UserDirs::parse(
            "/home/u".into(),
            "# comment\nXDG_DOWNLOAD_DIR=\"$HOME/Téléchargements\"\nXDG_MUSIC_DIR=\"/srv/music\"\nXDG_VIDEOS_DIR=\"$HOME/\"\n",
        );
        assert_eq!(
            dirs.default_folder(Folder::Download),
            Path::new("/home/u/Téléchargements")
        );
        assert_eq!(dirs.default_folder(Folder::Music), Path::new("/srv/music"));
        assert_eq!(
            dirs.default_folder(Folder::Dcim),
            Path::new("/home/u/Pictures")
        );
        assert_eq!(dirs.default_folder(Folder::Movies), Path::new("/home/u/"));
    }

    #[test]
    fn never_resolves_to_home_or_a_missing_folder() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/settings-tests/dirs-{}",
            std::process::id()
        ));
        fs::create_dir_all(root.join("Downloads")).unwrap();
        let root = root.canonicalize().unwrap();
        let dirs = UserDirs::parse(root.clone(), "XDG_VIDEOS_DIR=\"$HOME/\"\n");
        assert_eq!(
            dirs.resolve(Folder::Download, &Mapping::Default),
            Some(root.join("Downloads"))
        );
        assert_eq!(dirs.resolve(Folder::Movies, &Mapping::Default), None);
        assert_eq!(dirs.resolve(Folder::Music, &Mapping::Default), None);
        assert_eq!(dirs.resolve(Folder::Download, &Mapping::Unmapped), None);
        assert_eq!(
            dirs.resolve(Folder::Music, &Mapping::Folder("/".into())),
            None
        );
        fs::remove_dir_all(root).unwrap();
    }
}
