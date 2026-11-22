//! Desktop integration of installed apps (and of the hub, see `setup`): a freedesktop
//! `.desktop` entry in `$XDG_DATA_HOME/applications/` and hicolor theme icons in
//! `$XDG_DATA_HOME/icons/` (default `~/.local/share`).
//!
//! Specs: Desktop Entry Specification 1.5 (value escaping, the `Exec` quoting rules) and the
//! Icon Theme Specification (`hicolor/<size>x<size>/apps/<name>.png`).

use std::{
    env, fs, io,
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

use crate::Result;

/// Icon sizes written to the hicolor theme, in pixels.
pub const ICON_SIZES: [u32; 4] = [48, 96, 192, 512];

/// `$XDG_DATA_HOME`, else `~/.local/share`.
pub fn data_home() -> Result<PathBuf> {
    Ok(
        match env::var_os("XDG_DATA_HOME").filter(|d| !d.is_empty()) {
            Some(d) => PathBuf::from(d),
            None => {
                PathBuf::from(env::var_os("HOME").ok_or("neither XDG_DATA_HOME nor HOME is set")?)
                    .join(".local/share")
            }
        },
    )
}

/// Desktop file id and icon name of `package`, and the Wayland `app_id` (and so the
/// `StartupWMClass`) of its windows, which is how compositors find its entry and icon.
pub(crate) fn app_id(package: &str) -> String {
    format!("droiduin-{package}")
}

pub fn entry_path(data_home: &Path, package: &str) -> PathBuf {
    data_home
        .join("applications")
        .join(format!("{}.desktop", app_id(package)))
}

pub fn icon_path(data_home: &Path, package: &str, size: u32) -> PathBuf {
    data_home
        .join(format!("icons/hicolor/{size}x{size}/apps"))
        .join(format!("{}.png", app_id(package)))
}

/// What a desktop entry says about an app.
pub struct Entry<'a> {
    pub package: &'a str,
    pub label: &'a str,
    /// The command line: the program, then its arguments, unquoted.
    pub exec: &'a [String],
    /// `ApplicationInfo.CATEGORY_*` from the manifest, if any.
    pub category: Option<i32>,
}

impl Entry<'_> {
    pub fn format(&self) -> String {
        let mut out = String::from("[Desktop Entry]\nType=Application\nVersion=1.5\n");
        out.push_str("Name=");
        escape_value(self.label, &mut out);
        out.push_str("\nExec=");
        exec_value(self.exec, &mut out);
        out.push_str(&format!(
            "\nIcon={id}\nStartupWMClass={id}\nTerminal=false\n",
            id = app_id(self.package)
        ));
        if let Some(categories) = self.category.and_then(categories) {
            out.push_str(&format!("Categories={categories}\n"));
        }
        out
    }
}

/// Freedesktop categories for an `ApplicationInfo.CATEGORY_*` value (main category first,
/// as the menu spec requires for additional ones).
fn categories(category: i32) -> Option<&'static str> {
    Some(match category {
        0 => "Game;",
        1 => "AudioVideo;Audio;",
        2 => "AudioVideo;Video;",
        3 => "Graphics;",
        4 => "Network;Chat;",
        5 => "Network;News;",
        6 => "Utility;Maps;",
        7 => "Office;",
        8 => "Utility;Accessibility;",
        _ => return None,
    })
}

/// A string value: `\s`-free, but backslash, newline, tab and CR escaped.
fn escape_value(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\t' => out.push_str("\\t"),
            '\r' => out.push_str("\\r"),
            c => out.push(c),
        }
    }
}

/// The start of a launcher command line: `env DROIDUIN_ROOT=<root>` when the prefix is
/// overridden (desktops do not launch with the shell's environment), then `program`.
pub fn launcher(program: &Path) -> Result<Vec<String>> {
    let mut exec = Vec::new();
    if let Some(root) = env::var_os("DROIDUIN_ROOT").filter(|r| !r.is_empty()) {
        exec.push("env".to_owned());
        exec.push(format!(
            "DROIDUIN_ROOT={}",
            std::path::absolute(root)?.display()
        ));
    }
    exec.push(program.display().to_string());
    Ok(exec)
}

/// The value of an `Exec` key for a command line (program, then arguments, unquoted).
pub fn exec_value(exec: &[String], out: &mut String) {
    let exec: Vec<String> = exec.iter().map(|a| quote_arg(a)).collect();
    escape_value(&exec.join(" "), out);
}

/// One `Exec` argument: double-quoted if it has reserved characters, with `"`, `` ` ``, `$`
/// and `\` escaped inside the quotes; `%` doubled either way (field codes).
fn quote_arg(arg: &str) -> String {
    let arg = arg.replace('%', "%%");
    const RESERVED: &[char] = &[
        ' ', '\t', '\n', '"', '\'', '\\', '>', '<', '~', '|', '&', ';', '$', '*', '?', '#', '(',
        ')', '`',
    ];
    if !arg.is_empty() && !arg.contains(RESERVED) {
        return arg;
    }
    let mut out = String::with_capacity(arg.len() + 2);
    out.push('"');
    for c in arg.chars() {
        if matches!(c, '"' | '`' | '$' | '\\') {
            out.push('\\');
        }
        out.push(c);
    }
    out.push('"');
    out
}

/// Writes the entry, then refreshes the desktop database if the tool is installed.
pub fn install_entry(data_home: &Path, entry: &Entry) -> Result<()> {
    write_entry(&entry_path(data_home, entry.package), &entry.format())?;
    refresh(data_home);
    Ok(())
}

/// Writes `text` to the `.desktop` file `path` (write then rename).
pub fn write_entry(path: &Path, text: &str) -> Result<()> {
    fs::create_dir_all(path.parent().unwrap())?;
    let tmp = path.with_extension("desktop.tmp");
    fs::write(&tmp, text)?;
    fs::rename(&tmp, path)?;
    Ok(())
}

/// Removes the entry and icons of `package` (missing files are fine), then refreshes caches.
pub fn uninstall(data_home: &Path, package: &str) -> Result<()> {
    let paths = std::iter::once(entry_path(data_home, package))
        .chain(ICON_SIZES.iter().map(|&s| icon_path(data_home, package, s)));
    for path in paths {
        match fs::remove_file(&path) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => {
                return Err(format!("{}: {e}", path.display()).into());
            }
            _ => {}
        }
    }
    refresh(data_home);
    Ok(())
}

/// Runs `update-desktop-database` and `gtk-update-icon-cache` when present; failures are
/// ignored, as desktops also watch these directories themselves.
pub fn refresh(data_home: &Path) {
    let quiet = |cmd: &mut Command| {
        let _ = cmd
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .status();
    };
    let apps = data_home.join("applications");
    if apps.is_dir() {
        quiet(Command::new("update-desktop-database").arg("-q").arg(apps));
    }
    let hicolor = data_home.join("icons/hicolor");
    // Without an index.theme the cache tool refuses the directory (and needs none).
    if hicolor.join("index.theme").is_file() {
        quiet(
            Command::new("gtk-update-icon-cache")
                .args(["-q", "-t", "-f"])
                .arg(hicolor),
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_an_entry() {
        let exec = [
            "/opt/droiduin/bin/droiduin".to_owned(),
            "run".to_owned(),
            "com.example.calc".to_owned(),
        ];
        let entry = Entry {
            package: "com.example.calc",
            label: "Calc",
            exec: &exec,
            category: Some(7),
        };
        assert_eq!(
            entry.format(),
            "[Desktop Entry]\nType=Application\nVersion=1.5\nName=Calc\n\
             Exec=/opt/droiduin/bin/droiduin run com.example.calc\n\
             Icon=droiduin-com.example.calc\nStartupWMClass=droiduin-com.example.calc\n\
             Terminal=false\nCategories=Office;\n"
        );
    }

    #[test]
    fn quotes_and_escapes_exec_and_name() {
        let exec = [
            "env".to_owned(),
            "DROIDUIN_ROOT=/a b/$x".to_owned(),
            "/p/100%/droiduin".to_owned(),
        ];
        let entry = Entry {
            package: "a.b",
            label: "Two\nlines \\ ok",
            exec: &exec,
            category: None,
        };
        let text = entry.format();
        assert!(text.contains("Name=Two\\nlines \\\\ ok\n"), "{text}");
        // Quoted: `"DROIDUIN_ROOT=/a b/\$x"`, then backslashes doubled as a string value.
        assert!(
            text.contains("Exec=env \"DROIDUIN_ROOT=/a b/\\\\$x\" /p/100%%/droiduin\n"),
            "{text}"
        );
        assert!(!text.contains("Categories="));
    }

    #[test]
    fn maps_app_categories() {
        assert_eq!(categories(0), Some("Game;"));
        assert_eq!(categories(5), Some("Network;News;"));
        assert_eq!(categories(-1), None);
        assert_eq!(categories(42), None);
    }

    #[test]
    fn icon_paths_follow_hicolor_layout() {
        assert_eq!(
            icon_path(Path::new("/d"), "a.b", 96),
            Path::new("/d/icons/hicolor/96x96/apps/droiduin-a.b.png")
        );
        assert_eq!(
            entry_path(Path::new("/d"), "a.b"),
            Path::new("/d/applications/droiduin-a.b.desktop")
        );
    }
}
