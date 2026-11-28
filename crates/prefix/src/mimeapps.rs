//! The desktop's default applications, as the freedesktop MIME Applications Associations
//! Specification 1.0.1 keeps them in `mimeapps.list` files: which installed program opens a
//! MIME type (for links, `x-scheme-handler/<scheme>`), and setting one as `xdg-mime default`
//! does on generic desktops (a `[Default Applications]` line in
//! `$XDG_CONFIG_HOME/mimeapps.list`); and which programs, all but some, can open a URI
//! scheme at all, which decides whether an app's link goes to the desktop or fails as on
//! Android, and where a link no Droiduin app takes goes instead. Also the parts of desktop
//! entries (Desktop Entry Specification 1.5) this needs: an entry's `Name=`, `Exec=`,
//! `Hidden=` and the types in its `MimeType=`.
//!
//! Reading the files instead of running `xdg-mime` keeps the hub and apps from starting
//! host programs, and tests point it at directories of their own.

use std::{
    collections::HashSet,
    env, fs, io,
    path::{Path, PathBuf},
};

/// The desktop file id of a Droiduin app's entry, which `droiduin install` writes to
/// `$XDG_DATA_HOME/applications/`.
pub fn desktop_id(package: &str) -> String {
    format!("droiduin-{package}.desktop")
}

/// `x-scheme-handler/<scheme>`, the MIME type of a URI scheme's handlers.
pub fn scheme_type(scheme: &str) -> String {
    format!("x-scheme-handler/{scheme}")
}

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
        let home = |var: &str, default: &str| {
            env::var_os(var)
                .filter(|d| !d.is_empty())
                .map(PathBuf::from)
                .unwrap_or_else(|| {
                    env::var_os("HOME")
                        .map_or_else(|| PathBuf::from("/"), PathBuf::from)
                        .join(default)
                })
        };
        Dirs {
            config_home: home("XDG_CONFIG_HOME", ".config"),
            config_dirs: list("XDG_CONFIG_DIRS", "/etc/xdg"),
            data_home: home("XDG_DATA_HOME", ".local/share"),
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
            listed(&text, "Default Applications", mime)
                .find(|id| self.entry(id).is_some())
                .map(str::to_owned)
        })
    }

    /// Whether a program other than desktop file id `except` opens `mime`: an installed one
    /// that mimeapps.list makes its default or associates with it, or an installed, not
    /// hidden entry whose `MimeType=` lists it; in each case only an id that `takes`
    /// accepts (the caller's finer check, such as a link's host).
    pub fn has_handler(&self, mime: &str, except: &str, takes: impl Fn(&str) -> bool) -> bool {
        self.handler(mime, |id| id != except && takes(id)).is_some()
    }

    /// The first program that opens `mime` and that `takes` accepts, as [`Dirs::has_handler`]
    /// looks: defaults and associations in lookup order, then the entries claiming it.
    pub fn handler(&self, mime: &str, takes: impl Fn(&str) -> bool) -> Option<String> {
        self.associated(mime, &takes)
            .or_else(|| self.entry_claiming(&[mime], &takes))
    }

    /// Whether a program other than desktop file id `except` opens any of `mimes`, as
    /// [`Dirs::has_handler`] looks, reading the installed entries once.
    pub fn handles_any(&self, mimes: &[&str], except: &str) -> bool {
        let takes = |id: &str| id != except;
        mimes.iter().any(|m| self.associated(m, &takes).is_some())
            || self.entry_claiming(mimes, &takes).is_some()
    }

    /// The first installed program that mimeapps.list makes the default for `mime` or
    /// associates with it, and that `takes` accepts, in lookup order.
    fn associated(&self, mime: &str, takes: &impl Fn(&str) -> bool) -> Option<String> {
        self.lists().iter().find_map(|list| {
            let text = fs::read_to_string(list).ok()?;
            ["Default Applications", "Added Associations"]
                .into_iter()
                .flat_map(|group| listed(&text, group, mime).collect::<Vec<_>>())
                .find(|id| self.entry(id).is_some() && takes(id))
                .map(str::to_owned)
        })
    }

    /// An installed entry that `takes` accepts and lists one of `mimes` in its `MimeType=`:
    /// each desktop file id once, the first data directory's (a `Hidden=true` one hides the
    /// id).
    fn entry_claiming(&self, mimes: &[&str], takes: &impl Fn(&str) -> bool) -> Option<String> {
        let mut seen = HashSet::new();
        let mut stack: Vec<(PathBuf, String)> = std::iter::once(&self.data_home)
            .chain(&self.data_dirs)
            .map(|d| (d.join("applications"), String::new()))
            .rev()
            .collect();
        // Depth first, data home first: subdirectories prefix the id (`kde/a.desktop` is
        // `kde-a.desktop`).
        while let Some((dir, prefix)) = stack.pop() {
            let Ok(read) = fs::read_dir(&dir) else {
                continue;
            };
            let mut subdirs = Vec::new();
            for e in read.flatten() {
                let name = e.file_name().to_string_lossy().into_owned();
                let path = e.path();
                if path.is_dir() {
                    subdirs.push((path, format!("{prefix}{name}-")));
                    continue;
                }
                let id = format!("{prefix}{name}");
                if !id.ends_with(".desktop") || !seen.insert(id.clone()) {
                    continue;
                }
                let Ok(text) = fs::read_to_string(&path) else {
                    continue;
                };
                if entry_value(&text, "Hidden") != Some("true")
                    && entry_types(&text).any(|t| mimes.contains(&t))
                    && takes(&id)
                {
                    return Some(id);
                }
            }
            stack.extend(subdirs);
        }
        None
    }

    /// The `Exec=` value of desktop file id `id` as written (still escaped), if it is
    /// installed and has one.
    pub fn app_exec(&self, id: &str) -> Option<String> {
        let text = fs::read_to_string(self.entry(id)?).ok()?;
        entry_value(&text, "Exec").map(str::to_owned)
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
                && listed(&text, "Default Applications", mime).next().is_some()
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

/// The desktop file ids `[group]` lists for `mime` in one `mimeapps.list`.
fn listed<'a>(text: &'a str, group_name: &'a str, mime: &'a str) -> impl Iterator<Item = &'a str> {
    group(text, group_name)
        .filter(move |(k, _)| *k == mime)
        .flat_map(|(_, v)| v.split(';'))
        .map(str::trim)
        .filter(|id| !id.is_empty())
}

/// `key`'s value in a desktop entry's `[Desktop Entry]` group.
fn entry_value<'a>(text: &'a str, key: &str) -> Option<&'a str> {
    group(text, "Desktop Entry").find_map(|(k, v)| (k == key).then_some(v))
}

/// The MIME types in a desktop entry's `MimeType=`.
fn entry_types(text: &str) -> impl Iterator<Item = &str> {
    entry_value(text, "MimeType")
        .unwrap_or_default()
        .split(';')
        .map(str::trim)
        .filter(|t| !t.is_empty())
}

/// The URI schemes a desktop entry claims (`x-scheme-handler/<scheme>` in `MimeType=`).
pub fn entry_schemes(text: &str) -> Vec<String> {
    entry_types(text)
        .filter_map(|m| m.strip_prefix("x-scheme-handler/"))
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
            listed(text, "Default Applications", MIME).collect::<Vec<_>>(),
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

    #[test]
    fn finds_handlers_but_the_excepted_one() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/prefix-tests/handlers");
        _ = fs::remove_dir_all(&root);
        let dirs = Dirs {
            config_home: root.join("config"),
            config_dirs: Vec::new(),
            data_home: root.join("data"),
            data_dirs: vec![root.join("usr")],
            desktops: Vec::new(),
        };
        let put = |path: &str, text: &str| {
            let path = root.join(path);
            fs::create_dir_all(path.parent().unwrap()).unwrap();
            fs::write(path, text).unwrap();
        };
        let any = |_: &str| true;
        let claims = "[Desktop Entry]\nMimeType=text/plain;x-scheme-handler/mihon;\n";
        put("data/applications/self.desktop", claims);
        assert!(!dirs.has_handler(MIME, "self.desktop", any));
        assert!(dirs.has_handler(MIME, "other.desktop", any));
        // A system entry, hidden by the user's entry of the same id.
        put("usr/applications/kde/sys.desktop", claims);
        assert!(dirs.has_handler(MIME, "self.desktop", any));
        put(
            "data/applications/kde-sys.desktop",
            "[Desktop Entry]\nHidden=true\n",
        );
        assert!(!dirs.has_handler(MIME, "self.desktop", any));
        // Associated in mimeapps.list without claiming it.
        put(
            "usr/applications/plain.desktop",
            "[Desktop Entry]\nName=Plain\n",
        );
        put(
            "config/mimeapps.list",
            "[Added Associations]\nx-scheme-handler/mihon=plain.desktop;\n",
        );
        assert!(dirs.has_handler(MIME, "self.desktop", any));
        assert!(!dirs.has_handler("x-scheme-handler/market", "self.desktop", any));
        // Each id only when the caller's check takes it.
        assert!(!dirs.has_handler(MIME, "self.desktop", |id| id == "sys.desktop"));
        assert!(dirs.has_handler(MIME, "self.desktop", |id| id == "plain.desktop"));
        assert_eq!(
            dirs.handler(MIME, |id| id != "plain.desktop").as_deref(),
            Some("self.desktop")
        );
        assert_eq!(dirs.app_exec("plain.desktop"), None);
        assert!(dirs.handles_any(&["text/html", MIME], "self.desktop"));
        assert!(!dirs.handles_any(&["text/html", "text/plain"], "self.desktop"));
        assert!(dirs.handles_any(&["text/plain"], "other.desktop"));
    }
}
