//! The desktop's default applications, as the freedesktop MIME Applications Associations
//! Specification 1.0.1 keeps them in `mimeapps.list` files: which installed program opens a
//! MIME type (for links, `x-scheme-handler/<scheme>`), and setting one as `xdg-mime default`
//! does on generic desktops (a `[Default Applications]` line in
//! `$XDG_CONFIG_HOME/mimeapps.list`). Also the parts of desktop entries (Desktop Entry
//! Specification 1.5) this needs: an entry's `Name=` and the schemes in its `MimeType=`.
//!
//! Reading the files instead of running `xdg-mime` keeps the hub from starting host
//! programs, and tests point it at directories of their own.

use std::{
    env, fs, io,
    path::{Path, PathBuf},
};

use crate::paths;

/// Where the specification looks, most important first within each list.
pub struct Dirs {
    config_home: PathBuf,
    config_dirs: Vec<PathBuf>,
    data_home: PathBuf,
    data_dirs: Vec<PathBuf>,
    /// `$XDG_CURRENT_DESKTOP`'s names, lower case: `<desktop>-mimeapps.list` files come first.
    desktops: Vec<String>,
}

impl Dirs {
    pub fn from_env() -> Dirs {
        let list = |var: &str, default: &str| -> Vec<PathBuf> {
            let value = env::var(var).ok().filter(|v| !v.is_empty());
            value
                .as_deref()
                .unwrap_or(default)
                .split(':')
                .filter(|d| !d.is_empty())
                .map(PathBuf::from)
                .collect()
        };
        Dirs {
            config_home: paths::config_home(),
            config_dirs: list("XDG_CONFIG_DIRS", "/etc/xdg"),
            data_home: paths::data_home(),
            data_dirs: list("XDG_DATA_DIRS", "/usr/local/share:/usr/share"),
            desktops: env::var("XDG_CURRENT_DESKTOP")
                .unwrap_or_default()
                .split(':')
                .filter(|d| !d.is_empty())
                .map(str::to_lowercase)
                .collect(),
        }
    }

    /// The `mimeapps.list` files in lookup order: in each directory (config home, config
    /// dirs, then the `applications/` of data home and data dirs), the desktop-specific ones
    /// before the generic one.
    fn lists(&self) -> Vec<PathBuf> {
        let config = std::iter::once(&self.config_home)
            .chain(&self.config_dirs)
            .cloned();
        let data = std::iter::once(&self.data_home)
            .chain(&self.data_dirs)
            .map(|d| d.join("applications"));
        let mut out = Vec::new();
        for dir in config.chain(data) {
            for desktop in &self.desktops {
                out.push(dir.join(format!("{desktop}-mimeapps.list")));
            }
            out.push(dir.join("mimeapps.list"));
        }
        out
    }

    /// The installed desktop entry of desktop file id `id`, if any.
    fn entry(&self, id: &str) -> Option<PathBuf> {
        if id.contains('/') || !id.ends_with(".desktop") {
            return None;
        }
        std::iter::once(&self.data_home)
            .chain(&self.data_dirs)
            .map(|d| d.join("applications").join(id))
            .find(|p| p.is_file())
    }

    /// The desktop file id of the program that opens `mime`: the first installed one listed
    /// for it under `[Default Applications]`, in the most important file that lists one.
    /// None when no file sets one (the desktop then picks among the programs that can).
    pub fn default_app(&self, mime: &str) -> Option<String> {
        self.lists().iter().find_map(|list| {
            let text = fs::read_to_string(list).ok()?;
            defaults(&text, mime)
                .find(|id| self.entry(id).is_some())
                .map(str::to_owned)
        })
    }

    /// The `Name=` of desktop file id `id`, if it is installed and has one.
    pub fn app_name(&self, id: &str) -> Option<String> {
        let text = fs::read_to_string(self.entry(id)?).ok()?;
        entry_value(&text, "Name").map(str::to_owned)
    }

    /// Makes desktop file id `id` the default for `mime`, as `xdg-mime default` does: in
    /// `$XDG_CONFIG_HOME/mimeapps.list` (through a symlink to where it points). A
    /// desktop-specific list there that already names a default for `mime` would still win,
    /// so it gets the same line.
    pub fn set_default(&self, mime: &str, id: &str) -> io::Result<()> {
        fs::create_dir_all(&self.config_home)?;
        for desktop in &self.desktops {
            let list = self.config_home.join(format!("{desktop}-mimeapps.list"));
            if let Ok(text) = fs::read_to_string(&list)
                && defaults(&text, mime).next().is_some()
            {
                write(&list, &with_default(&text, mime, id))?;
            }
        }
        let list = self.config_home.join("mimeapps.list");
        let text = match fs::read_to_string(&list) {
            Ok(t) => t,
            Err(e) if e.kind() == io::ErrorKind::NotFound => String::new(),
            Err(e) => return Err(e),
        };
        write(&list, &with_default(&text, mime, id))
    }
}

/// Replaces `path` with `text` atomically, keeping a symlink and writing where it points.
fn write(path: &Path, text: &str) -> io::Result<()> {
    let target = match path.is_symlink() {
        true => fs::canonicalize(path)?,
        false => path.to_owned(),
    };
    let mut tmp = target.clone().into_os_string();
    tmp.push(".droiduin-hub.tmp");
    fs::write(&tmp, text)?;
    fs::rename(&tmp, &target)
}

/// The `key=value` pairs of group `[group]` in a desktop-entry-style file, keys trimmed.
fn group<'a>(text: &'a str, group: &'a str) -> impl Iterator<Item = (&'a str, &'a str)> {
    let mut inside = false;
    text.lines().filter_map(move |line| {
        let line = line.trim();
        if line.starts_with('[') {
            inside = line.strip_prefix('[').and_then(|l| l.strip_suffix(']')) == Some(group);
            return None;
        }
        if !inside || line.starts_with('#') {
            return None;
        }
        let (k, v) = line.split_once('=')?;
        Some((k.trim(), v.trim()))
    })
}

/// The desktop file ids `[Default Applications]` lists for `mime` in one `mimeapps.list`.
fn defaults<'a>(text: &'a str, mime: &'a str) -> impl Iterator<Item = &'a str> {
    group(text, "Default Applications")
        .filter(move |(k, _)| *k == mime)
        .flat_map(|(_, v)| v.split(';'))
        .map(str::trim)
        .filter(|id| !id.is_empty())
}

/// `key`'s value in a desktop entry's `[Desktop Entry]` group.
fn entry_value<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    group(text, "Desktop Entry").find_map(|(k, v)| (k == key).then_some(v))
}

/// The URI schemes a desktop entry claims (`x-scheme-handler/<scheme>` in `MimeType=`).
pub fn entry_schemes(text: &str) -> Vec<String> {
    entry_value(text, "MimeType")
        .unwrap_or_default()
        .split(';')
        .filter_map(|m| m.trim().strip_prefix("x-scheme-handler/"))
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .collect()
}

/// `text` (a `mimeapps.list`) with `mime=id` as its `[Default Applications]` line for `mime`:
/// the first such line replaced, else one added at the end of the group (before its
/// trailing blank lines), else the group added at the end. Everything else is kept as is.
fn with_default(text: &str, mime: &str, id: &str) -> String {
    let line = format!("{mime}={id}");
    let mut out: Vec<&str> = Vec::new();
    let (mut inside, mut found, mut done) = (false, false, false);
    // Adds `line` to the group `out` ends in, before its trailing blank lines.
    fn add<'a>(out: &mut Vec<&'a str>, line: &'a str) {
        let blanks = out.iter().rev().take_while(|l| l.trim().is_empty()).count();
        out.insert(out.len() - blanks, line);
    }
    for l in text.lines() {
        let t = l.trim();
        if t.starts_with('[') {
            if inside && !done {
                add(&mut out, &line);
                done = true;
            }
            inside = t == "[Default Applications]";
            found |= inside;
        } else if inside && !done && t.split_once('=').is_some_and(|(k, _)| k.trim() == mime) {
            out.push(&line);
            done = true;
            continue;
        }
        out.push(l);
    }
    if !done {
        if !found {
            if out.last().is_some_and(|l| !l.trim().is_empty()) {
                out.push("");
            }
            out.push("[Default Applications]");
        }
        add(&mut out, &line);
    }
    let mut text = out.join("\n");
    text.push('\n');
    text
}

#[cfg(test)]
mod tests {
    use super::*;

    const MIME: &str = "x-scheme-handler/mihon";

    #[test]
    fn sets_a_default_like_xdg_mime() {
        assert_eq!(
            with_default("", MIME, "a.desktop"),
            "[Default Applications]\nx-scheme-handler/mihon=a.desktop\n"
        );
        let text = "[Added Associations]\ntext/plain=b.desktop;\n\n[Default Applications]\n\
                    text/html=f.desktop\n\n[Removed Associations]\nx=y\n";
        assert_eq!(
            with_default(text, MIME, "a.desktop"),
            "[Added Associations]\ntext/plain=b.desktop;\n\n[Default Applications]\n\
             text/html=f.desktop\nx-scheme-handler/mihon=a.desktop\n\n[Removed Associations]\nx=y\n"
        );
        let again = with_default(&with_default(text, MIME, "a.desktop"), MIME, "b.desktop");
        assert_eq!(again.matches(MIME).count(), 1);
        assert!(again.contains("x-scheme-handler/mihon=b.desktop\n"));
        assert_eq!(
            with_default("[Added Associations]\nx=y.desktop;", MIME, "a.desktop"),
            "[Added Associations]\nx=y.desktop;\n\n[Default Applications]\n\
             x-scheme-handler/mihon=a.desktop\n"
        );
    }

    #[test]
    fn reads_defaults_and_entries() {
        let text = "[Added Associations]\nx-scheme-handler/mihon=z.desktop;\n\
                    [Default Applications]\n x-scheme-handler/mihon = a.desktop;b.desktop;\n";
        assert_eq!(
            defaults(text, MIME).collect::<Vec<_>>(),
            ["a.desktop", "b.desktop"]
        );
        let entry = "[Desktop Entry]\nName=Mihon\nMimeType=text/plain;x-scheme-handler/mihon;\
                     x-scheme-handler/tachiyomi;\n\n[Desktop Action a]\nName=Other\n";
        assert_eq!(entry_value(entry, "Name"), Some("Mihon"));
        assert_eq!(entry_schemes(entry), ["mihon", "tachiyomi"]);
    }

    #[test]
    fn looks_up_in_spec_order_and_skips_uninstalled() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/hub-tests/mimeapps");
        _ = fs::remove_dir_all(&root);
        let dirs = Dirs {
            config_home: root.join("config"),
            config_dirs: vec![root.join("etc")],
            data_home: root.join("data"),
            data_dirs: vec![root.join("usr")],
            desktops: vec!["kde".into()],
        };
        let put = |path: &str, text: &str| {
            let path = root.join(path);
            fs::create_dir_all(path.parent().unwrap()).unwrap();
            fs::write(path, text).unwrap();
        };
        put("data/applications/a.desktop", "[Desktop Entry]\nName=A\n");
        put("usr/applications/b.desktop", "[Desktop Entry]\nName=B\n");
        assert_eq!(dirs.default_app(MIME), None);
        put(
            "etc/mimeapps.list",
            "[Default Applications]\nx-scheme-handler/mihon=b.desktop\n",
        );
        assert_eq!(dirs.default_app(MIME).as_deref(), Some("b.desktop"));
        // Not installed: skipped, the next file decides.
        put(
            "config/mimeapps.list",
            "[Default Applications]\nx-scheme-handler/mihon=gone.desktop\n",
        );
        assert_eq!(dirs.default_app(MIME).as_deref(), Some("b.desktop"));
        dirs.set_default(MIME, "a.desktop").unwrap();
        assert_eq!(dirs.default_app(MIME).as_deref(), Some("a.desktop"));
        assert_eq!(dirs.app_name("a.desktop").as_deref(), Some("A"));
        // A desktop-specific list naming a default is updated too, since it comes first.
        put(
            "config/kde-mimeapps.list",
            "[Default Applications]\nx-scheme-handler/mihon=b.desktop\n",
        );
        assert_eq!(dirs.default_app(MIME).as_deref(), Some("b.desktop"));
        dirs.set_default(MIME, "a.desktop").unwrap();
        assert_eq!(dirs.default_app(MIME).as_deref(), Some("a.desktop"));
        assert_eq!(dirs.app_name("../a.desktop"), None);
    }
}
