//! Desktop integration of installed apps (and of the hub, see `setup`): a freedesktop
//! `.desktop` entry in `$XDG_DATA_HOME/applications/` and hicolor theme icons in
//! `$XDG_DATA_HOME/icons/` (default `~/.local/share`).
//!
//! An app's entry also lists the URI schemes and MIME types it handles (`MimeType=`, with
//! `Exec` taking `--view %u`), never as the default handler (no `mimeapps.list` change), and
//! its shortcuts as desktop actions (`Actions=`, `[Desktop Action <id>]`). File types are
//! listed only while the app's "Open supported files" is on ([`opens_files`]): where the user
//! set no default for a type, the desktop may open it with any entry that lists it, so an
//! app doesn't become the opener of files the user already has a program for.
//!
//! Every entry names the droiduin binary as its `TryExec`, so desktops hide the entries an
//! uninstalled Droiduin leaves (they come back with a reinstall). Icons are written before
//! their entry, and the hicolor directory's mtime is then bumped ([`touch_icon_theme`]), as
//! `xdg-icon-resource` does: GTK and GNOME Shell rescan a theme without an `icon-theme.cache`
//! only when that changes, so an app installed into existing size directories would show a
//! generic icon until the next login.
//!
//! Specs: Desktop Entry Specification 1.5 (value escaping, the `Exec` quoting rules, field
//! codes, additional actions) and the Icon Theme Specification
//! (`hicolor/<size>x<size>/apps/<name>.png`).

use std::{
    env, fs, io,
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::SystemTime,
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
    named_icon_path(data_home, &app_id(package), size)
}

/// The hicolor PNG of icon `name` at `size`.
pub fn named_icon_path(data_home: &Path, name: &str, size: u32) -> PathBuf {
    data_home
        .join(format!("icons/hicolor/{size}x{size}/apps"))
        .join(format!("{name}.png"))
}

/// The file types among an app's handlers (the rest are URI schemes).
pub fn file_types(handlers: &[String]) -> impl Iterator<Item = &str> {
    handlers
        .iter()
        .map(String::as_str)
        .filter(|h| !h.starts_with("x-scheme-handler/"))
}

/// Whether `package`'s entry lists its file types ("Open supported files"): the user's
/// `choice`, else only while no other program on the desktop opens any of them (read from
/// its `mimeapps.list` files and desktop entries, never changed).
pub fn opens_files(package: &str, handlers: &[String], choice: Option<bool>) -> bool {
    choice.unwrap_or_else(|| {
        let types: Vec<&str> = file_types(handlers).collect();
        !prefix::mimeapps::Dirs::from_env()
            .handles_any(&types, &prefix::mimeapps::desktop_id(package))
    })
}

/// What a desktop entry says about an app.
pub struct Entry<'a> {
    pub package: &'a str,
    pub label: &'a str,
    /// The command line: the program, then its arguments, unquoted. With `handlers`,
    /// `--view %u` follows.
    pub exec: &'a [String],
    /// `ApplicationInfo.CATEGORY_*` from the manifest, if any.
    pub category: Option<i32>,
    /// `MimeType=` values: `x-scheme-handler/<scheme>` and MIME types.
    pub handlers: &'a [String],
    pub actions: &'a [Action],
}

/// A `[Desktop Action <id>]` group.
pub struct Action {
    /// The action identifier: ASCII letters, digits and `-`.
    pub id: String,
    pub name: String,
    pub exec: Vec<String>,
    pub icon: Option<String>,
}

impl Entry<'_> {
    pub fn format(&self) -> String {
        let mut out = String::from("[Desktop Entry]\nType=Application\nVersion=1.5\n");
        out.push_str("Name=");
        escape_value(self.label, &mut out);
        out.push_str("\nExec=");
        exec_value(self.exec, &mut out);
        if !self.handlers.is_empty() {
            out.push_str(" --view %u");
        }
        try_exec(self.exec, &mut out);
        out.push_str(&format!(
            "\nIcon={id}\nStartupWMClass={id}\nTerminal=false\n",
            id = app_id(self.package)
        ));
        if let Some(categories) = self.category.and_then(categories) {
            out.push_str(&format!("Categories={categories}\n"));
        }
        if !self.handlers.is_empty() {
            out.push_str("MimeType=");
            list_value(self.handlers.iter().map(String::as_str), &mut out);
        }
        if !self.actions.is_empty() {
            out.push_str("Actions=");
            list_value(self.actions.iter().map(|a| a.id.as_str()), &mut out);
        }
        for action in self.actions {
            out.push_str(&format!("\n[Desktop Action {}]\nName=", action.id));
            escape_value(&action.name, &mut out);
            out.push_str("\nExec=");
            exec_value(&action.exec, &mut out);
            out.push('\n');
            if let Some(icon) = &action.icon {
                out.push_str(&format!("Icon={icon}\n"));
            }
        }
        out
    }
}

/// The entry of a shortcut the user pinned (`crate::pinned_shortcuts`): named and drawn as
/// the shortcut, its windows the app's (`StartupWMClass`), hidden from menus (`NoDisplay`)
/// while `hidden` (the app disabled it).
pub fn shortcut_entry(
    package: &str,
    label: &str,
    exec: &[String],
    icon: &str,
    hidden: bool,
) -> String {
    let mut out = String::from("[Desktop Entry]\nType=Application\nVersion=1.5\nName=");
    escape_value(label, &mut out);
    out.push_str("\nExec=");
    exec_value(exec, &mut out);
    try_exec(exec, &mut out);
    out.push_str(&format!(
        "\nIcon={icon}\nStartupWMClass={}\nTerminal=false\n",
        app_id(package)
    ));
    if hidden {
        out.push_str("NoDisplay=true\n");
    }
    out
}

/// A `TryExec` line (after an unterminated `Exec` line) for a [`launcher`] command line: its
/// program, past `env` and its assignments, so desktops hide the entry once that is gone.
pub(crate) fn try_exec(exec: &[String], out: &mut String) {
    let mut args = exec.iter();
    let mut program = args.next();
    if program.is_some_and(|p| p == "env") {
        program = args.find(|a| !a.contains('='));
    }
    if let Some(program) = program {
        out.push_str("\nTryExec=");
        escape_value(program, out);
    }
}

/// A `;`-terminated list value, its items escaped (`;` as `\;`). Ends the line.
fn list_value<'a>(items: impl Iterator<Item = &'a str>, out: &mut String) {
    for item in items {
        let mut value = String::new();
        escape_value(item, &mut value);
        out.push_str(&value.replace(';', "\\;"));
        out.push(';');
    }
    out.push('\n');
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

/// A string value: `\s`-free, but backslash, newline, tab and CR escaped, and other control
/// characters (which an app's label may hold; a NUL ends a line for some parsers) dropped.
fn escape_value(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\t' => out.push_str("\\t"),
            '\r' => out.push_str("\\r"),
            c if c.is_control() => {}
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

/// The command line an `Exec` value (as written, still escaped) runs for `uri`: the string
/// escapes undone, split into arguments by the quoting rules, `%u`, `%U`, `%f` and `%F`
/// replaced by `uri` (appended when there is none), `%%` by `%`, and the other field codes
/// (`%i`, `%c`, `%k`, deprecated ones) dropped. None for an empty or unterminated one.
pub fn command(exec: &str, uri: &str) -> Option<Vec<String>> {
    let mut value = String::with_capacity(exec.len());
    let mut chars = exec.chars();
    while let Some(c) = chars.next() {
        match c {
            '\\' => match chars.next()? {
                's' => value.push(' '),
                'n' => value.push('\n'),
                't' => value.push('\t'),
                'r' => value.push('\r'),
                c => {
                    // `\\` and the quoting escapes (`\"` ...), which the next step reads.
                    if c != '\\' {
                        value.push('\\');
                    }
                    value.push(c);
                }
            },
            c => value.push(c),
        }
    }
    let (mut args, mut used) = (Vec::new(), false);
    let mut chars = value.chars().peekable();
    loop {
        while chars.next_if(|c| *c == ' ' || *c == '\t').is_some() {}
        let Some(first) = chars.next() else { break };
        let mut arg = String::new();
        if first == '"' {
            loop {
                match chars.next()? {
                    '"' => break,
                    '\\' => arg.push(chars.next()?),
                    c => arg.push(c),
                }
            }
            args.push(arg.replace("%%", "%"));
            continue;
        }
        let mut c = Some(first);
        while let Some(ch) = c.filter(|c| *c != ' ' && *c != '\t') {
            match ch {
                '%' => match chars.next() {
                    Some('%') => arg.push('%'),
                    Some('u' | 'U' | 'f' | 'F') => {
                        arg.push_str(uri);
                        used = true;
                    }
                    _ => {}
                },
                ch => arg.push(ch),
            }
            c = chars.next();
        }
        if !arg.is_empty() {
            args.push(arg);
        }
    }
    if args.is_empty() {
        return None;
    }
    if !used {
        args.push(uri.to_owned());
    }
    Some(args)
}

/// Writes `text` to the `.desktop` file `path` (write then rename), in
/// `<data home>/applications`: the icons it shows are written by then, so the icon theme is
/// marked changed ([`touch_icon_theme`]) before the entry appears.
pub fn write_entry(path: &Path, text: &str) -> Result<()> {
    let apps = path.parent().unwrap();
    fs::create_dir_all(apps)?;
    let tmp = path.with_extension("desktop.tmp");
    fs::write(&tmp, text)?;
    if let Some(data_home) = apps.parent() {
        touch_icon_theme(data_home);
    }
    fs::rename(&tmp, path)?;
    Ok(())
}

/// Removes the entry and icons of `package` (its shortcuts' icons too, never another
/// package's; missing files are fine),
/// then refreshes caches.
pub fn uninstall(data_home: &Path, package: &str) -> Result<()> {
    let mut paths = vec![entry_path(data_home, package)];
    // Only this package's actions' icons (`<prefix><action id>.<ext>`; action ids have no
    // dots): `a.b`'s prefix also starts `a.b.c`'s icon names.
    let prefix = crate::shortcuts::icon_name(package, "");
    for size in ICON_SIZES {
        let icon = icon_path(data_home, package, size);
        paths.push(icon.clone());
        let Ok(dir) = fs::read_dir(icon.parent().unwrap()) else {
            continue;
        };
        for e in dir.flatten() {
            let name = e.file_name();
            let rest = name.to_string_lossy();
            if rest
                .strip_prefix(&prefix)
                .is_some_and(|r| r.matches('.').count() == 1)
            {
                paths.push(e.path());
            }
        }
    }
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

/// Sets the mtime of `<data_home>/icons/hicolor` to now, if it exists, as `xdg-icon-resource`
/// does: GTK and GNOME Shell (St) reread a theme without an `icon-theme.cache` only when that
/// changes, and adding or removing a file in its size directories doesn't change it.
/// Failures are ignored, as for [`refresh`].
pub fn touch_icon_theme(data_home: &Path) {
    if let Ok(dir) = fs::File::open(data_home.join("icons/hicolor")) {
        let _ = dir.set_modified(SystemTime::now());
    }
}

/// Marks the icon theme changed ([`touch_icon_theme`]) and runs `update-desktop-database` and
/// `gtk-update-icon-cache` when present; failures are ignored, as desktops also watch these
/// directories themselves.
pub fn refresh(data_home: &Path) {
    touch_icon_theme(data_home);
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
    // GTK trusts a theme directory's icon cache over the files beside it, so an existing cache
    // (other installers write one, index.theme or not) must list the new icons, or GTK apps
    // (resource monitors, docks) show a generic icon. Without a cache GTK reads the
    // directories and none is needed.
    if hicolor.join("icon-theme.cache").is_file() {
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
            handlers: &[],
            actions: &[],
        };
        assert_eq!(
            entry.format(),
            "[Desktop Entry]\nType=Application\nVersion=1.5\nName=Calc\n\
             Exec=/opt/droiduin/bin/droiduin run com.example.calc\n\
             TryExec=/opt/droiduin/bin/droiduin\n\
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
            label: "Two\nlines \\ ok\0\u{1b}\r\nExec=evil",
            exec: &exec,
            category: None,
            handlers: &[],
            actions: &[],
        };
        let text = entry.format();
        // An app's label stays one line of the Name key: no key of its own.
        assert!(
            text.contains("Name=Two\\nlines \\\\ ok\\r\\nExec=evil\n"),
            "{text}"
        );
        assert!(!text.lines().any(|l| l.starts_with("Exec=evil")));
        // Quoted: `"DROIDUIN_ROOT=/a b/\$x"`, then backslashes doubled as a string value.
        assert!(
            text.contains("Exec=env \"DROIDUIN_ROOT=/a b/\\\\$x\" /p/100%%/droiduin\n"),
            "{text}"
        );
        // The program, past `env`, unquoted: TryExec is a plain string.
        assert!(text.contains("\nTryExec=/p/100%/droiduin\n"), "{text}");
        assert!(!text.contains("Categories="));
    }

    #[test]
    fn formats_handlers_and_actions() {
        let exec = ["droiduin".to_owned(), "run".to_owned(), "a.b".to_owned()];
        let actions = [Action {
            id: "new-20note".into(),
            name: "New; note".into(),
            exec: vec![
                "droiduin".into(),
                "run".into(),
                "--shortcut".into(),
                "new note".into(),
            ],
            icon: Some("droiduin-a.b.shortcut.new-20note".into()),
        }];
        let entry = Entry {
            package: "a.b",
            label: "A",
            exec: &exec,
            category: None,
            handlers: &["x-scheme-handler/myscheme".into(), "text/plain".into()],
            actions: &actions,
        };
        assert_eq!(
            entry.format(),
            "[Desktop Entry]\nType=Application\nVersion=1.5\nName=A\n\
             Exec=droiduin run a.b --view %u\nTryExec=droiduin\n\
             Icon=droiduin-a.b\nStartupWMClass=droiduin-a.b\nTerminal=false\n\
             MimeType=x-scheme-handler/myscheme;text/plain;\nActions=new-20note;\n\
             \n[Desktop Action new-20note]\nName=New; note\n\
             Exec=droiduin run --shortcut \"new note\"\n\
             Icon=droiduin-a.b.shortcut.new-20note\n"
        );
    }

    #[test]
    fn formats_a_pinned_shortcut_entry() {
        let exec = [
            "droiduin".to_owned(),
            "--shortcut".to_owned(),
            "a b".to_owned(),
        ];
        let text = shortcut_entry("a.b", "Pin", &exec, "droiduin-a.b.shortcut.p", true);
        assert_eq!(
            text,
            "[Desktop Entry]\nType=Application\nVersion=1.5\nName=Pin\n\
             Exec=droiduin --shortcut \"a b\"\nTryExec=droiduin\nIcon=droiduin-a.b.shortcut.p\n\
             StartupWMClass=droiduin-a.b\nTerminal=false\nNoDisplay=true\n"
        );
    }

    #[test]
    fn reads_exec_values_back() {
        let uri = "s://h?a=1";
        let mut written = String::new();
        let exec = [
            "env".to_owned(),
            "R=/a b/$x\"".to_owned(),
            "/p/100%/d".to_owned(),
        ];
        exec_value(&exec, &mut written);
        let mut want = exec.to_vec();
        want.push(uri.to_owned());
        assert_eq!(command(&written, uri), Some(want));
        assert_eq!(
            command("prog --url=%u %i %c --x %%", uri).unwrap(),
            ["prog", "--url=s://h?a=1", "--x", "%"]
        );
        assert_eq!(command("\"a\\sb\" %U", uri).unwrap(), ["a b", uri]);
        assert_eq!(command("\"unterminated", uri), None);
        assert_eq!(command(" %i ", uri), None);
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
