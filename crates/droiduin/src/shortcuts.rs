//! App shortcuts, which become desktop actions (`[Desktop Action <id>]`, see `desktop`):
//!
//! - static ones from the launcher activity's `android.app.shortcuts` XML resource
//!   (usually in `res/xml-v25`; `<shortcut android:shortcutId ... android:icon android:shortcutShortLabel>` with
//!   `<intent>` children, the last of which is launched, and their `<extra>`s);
//! - dynamic ones the app publishes through `ShortcutManager`, which the framework keeps in
//!   `<data dir>/.droiduin_shortcuts` and then has the desktop entry rewritten
//!   (`droiduin desktop-entry <pkg>`).
//!
//! The store is text: one record per line, tab-separated fields with `\\`, `\t` and `\n`
//! escaped: `dynamic <id> <short label> <intent args>...` (as `launch::Intent` has them),
//! `pinned <id> <short label> <intent args>...` for shortcuts the app asked to pin (desktop
//! entries of their own once the user accepts, see `pinned_shortcuts`), and `disabled <id>`
//! for shortcuts the app disabled (static ones included). Order is the app's.
//!
//! Attribute ids: AOSP `frameworks/base/core/res/res/values/public.xml`.

use std::{
    fs,
    io::{self, Read},
    path::Path,
};

use apk::{Config, Event, ResourceTable, Typed, XmlParser};

use crate::{
    Result,
    manifest::{self, Manifest, attr_index, attr_string, bool_attr, reference_attr, string_attr},
};

const ATTR_ICON: u32 = 0x0101_0002;
const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_ENABLED: u32 = 0x0101_000e;
const ATTR_TARGET_PACKAGE: u32 = 0x0101_0021;
const ATTR_VALUE: u32 = 0x0101_0024;
const ATTR_MIME_TYPE: u32 = 0x0101_0026;
const ATTR_ACTION: u32 = 0x0101_002d;
const ATTR_DATA: u32 = 0x0101_002e;
const ATTR_TARGET_CLASS: u32 = 0x0101_002f;
const ATTR_SHORTCUT_ID: u32 = 0x0101_0528;
const ATTR_SHORT_LABEL: u32 = 0x0101_0529;

/// The framework's store of dynamic and disabled shortcuts, in the app's data dir.
pub const STORE: &str = ".droiduin_shortcuts";

#[derive(Debug, PartialEq)]
pub struct Shortcut {
    pub id: String,
    pub label: String,
    /// The drawable id of a static shortcut's icon, 0 if none (dynamic ones have none).
    pub icon: u32,
    /// The intent, as `launch::Intent::args`.
    pub args: Vec<String>,
}

/// The shortcuts to show: the enabled static ones the app did not disable, then its
/// dynamic ones.
pub fn all(apk: &Path, manifest: &Manifest, data_dir: &Path) -> Result<Vec<Shortcut>> {
    let store = Store::read(data_dir)?;
    let mut out = static_shortcuts(apk, manifest)?;
    out.retain(|s| !store.disabled.contains(&s.id) && !store.dynamic.iter().any(|d| d.id == s.id));
    out.extend(store.dynamic);
    Ok(out)
}

/// The intent args of shortcut `id` (`run --shortcut`): an enabled static or dynamic one, or
/// one the app pinned and did not disable.
pub fn intent(apk: &Path, data_dir: &Path, id: &str) -> Result<Vec<String>> {
    let manifest = Manifest::read(apk)?;
    let found = all(apk, &manifest, data_dir)?
        .into_iter()
        .find(|s| s.id == id);
    let found = match found {
        Some(s) => Some(s),
        None => {
            let store = Store::read(data_dir)?;
            match store.disabled.iter().any(|d| d == id) {
                true => None,
                false => store.pinned.into_iter().find(|s| s.id == id),
            }
        }
    };
    found
        .map(|s| s.args)
        .ok_or_else(|| format!("{}: no enabled shortcut {id:?}", manifest.package).into())
}

/// Desktop action identifier of shortcut `id`: ASCII letters and digits kept, every other
/// byte as `-XX` (hex), so distinct ids stay distinct.
pub fn action_id(id: &str) -> String {
    let mut out = String::with_capacity(id.len());
    for b in id.bytes() {
        if b.is_ascii_alphanumeric() {
            out.push(b as char);
        } else {
            out.push_str(&format!("-{b:02X}"));
        }
    }
    out
}

/// The shortcut id [`action_id`] made `action` into; `None` for anything it never makes.
pub fn id_from_action(action: &str) -> Option<String> {
    let mut out = Vec::with_capacity(action.len());
    let mut bytes = action.bytes();
    while let Some(b) = bytes.next() {
        match b {
            b'-' => {
                let hex = [bytes.next()?, bytes.next()?];
                out.push(u8::from_str_radix(std::str::from_utf8(&hex).ok()?, 16).ok()?);
            }
            b if b.is_ascii_alphanumeric() => out.push(b),
            _ => return None,
        }
    }
    let id = String::from_utf8(out).ok()?;
    (action_id(&id) == action).then_some(id)
}

/// Icon theme name of a shortcut's icon (a static shortcut's action, a pinned shortcut).
pub fn icon_name(package: &str, id: &str) -> String {
    format!("droiduin-{package}.shortcut.{}", action_id(id))
}

/// The enabled static shortcuts of the APK.
pub fn static_shortcuts(apk: &Path, manifest: &Manifest) -> Result<Vec<Shortcut>> {
    if manifest.shortcuts == 0 {
        return Ok(Vec::new());
    }
    let mut zip = crate::apk_set::zip(apk)?;
    let mut arsc = Vec::new();
    zip.by_name("resources.arsc")?.read_to_end(&mut arsc)?;
    let mut table = ResourceTable::new(&[&arsc])?;
    // Shortcut XML lives in `xml-v25` (its attributes are API 25); match as the framework's
    // `Build.VERSION.SDK_INT`.
    table.set_config(&Config {
        sdk_version: 35,
        ..Config::default()
    });
    let Some(file) = resource_string(&table, manifest.shortcuts)? else {
        return Err(format!(
            "shortcuts resource 0x{:08x} is not a file",
            manifest.shortcuts
        )
        .into());
    };
    let mut xml = Vec::new();
    zip.by_name(&file)?.read_to_end(&mut xml)?;
    parse(&xml, &table, &manifest.package)
        .map_err(|e| format!("{}: {file}: {e}", apk.display()).into())
}

fn parse(xml: &[u8], table: &ResourceTable, package: &str) -> Result<Vec<Shortcut>> {
    let mut p = XmlParser::new(xml)?;
    let mut out = Vec::new();
    // The <shortcut> being read, if enabled, and its last <intent>.
    let mut current: Option<Shortcut> = None;
    loop {
        match p.next()? {
            Event::EndDocument => break,
            Event::StartTag => {
                let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                match (p.depth(), name.as_str()) {
                    (2, "shortcut") => {
                        current = None;
                        let id = string_attr(&p, ATTR_SHORTCUT_ID, "shortcutId")?;
                        let enabled = bool_attr(&p, ATTR_ENABLED, "enabled")? != Some(false);
                        let label = text_attr(&p, table, ATTR_SHORT_LABEL, "shortcutShortLabel")?;
                        if let (Some(id), Some(label), true) = (id, label, enabled) {
                            current = Some(Shortcut {
                                id,
                                label,
                                icon: reference_attr(&p, ATTR_ICON, "icon")?.unwrap_or(0),
                                args: Vec::new(),
                            });
                        }
                    }
                    (3, "intent") => {
                        let Some(s) = current.as_mut() else { continue };
                        s.args = intent_args(&p, package)?;
                    }
                    (4, "extra") => {
                        let Some(s) = current.as_mut() else { continue };
                        if let Some(extra) = extra_arg(&p)? {
                            s.args.extend(extra);
                        }
                    }
                    _ => {}
                }
            }
            Event::EndTag if p.depth() == 2 => {
                // A shortcut without an intent cannot launch anything.
                if let Some(s) = current.take().filter(|s| !s.args.is_empty()) {
                    out.push(s);
                }
            }
            _ => {}
        }
    }
    Ok(out)
}

/// The args of an `<intent>`: the action (`VIEW` if unset, as AOSP's `ShortcutParser`), data,
/// type, and the target class when it is in this package.
fn intent_args(p: &XmlParser, package: &str) -> Result<Vec<String>> {
    let action = string_attr(p, ATTR_ACTION, "action")?
        .unwrap_or_else(|| "android.intent.action.VIEW".to_owned());
    let mut args = vec!["--action".to_owned(), action];
    for (opt, id, name) in [
        ("--data", ATTR_DATA, "data"),
        ("--type", ATTR_MIME_TYPE, "mimeType"),
    ] {
        if let Some(v) = string_attr(p, id, name)? {
            args.extend([opt.to_owned(), v]);
        }
    }
    let target = string_attr(p, ATTR_TARGET_PACKAGE, "targetPackage")?;
    if target.as_deref().is_none_or(|t| t == package)
        && let Some(class) = string_attr(p, ATTR_TARGET_CLASS, "targetClass")?
    {
        args.extend(["--component".to_owned(), manifest::qualify(package, &class)]);
    }
    Ok(args)
}

/// An `<extra android:name android:value>` as a typed extra option.
fn extra_arg(p: &XmlParser) -> Result<Option<[String; 2]>> {
    let Some(name) = string_attr(p, ATTR_NAME, "name")? else {
        return Ok(None);
    };
    let Some(i) = attr_index(p, ATTR_VALUE, "value")? else {
        return Ok(None);
    };
    let typed = p.attribute(i).map(|a| a.value.typed());
    let (opt, value) = match typed {
        Some(Typed::Boolean(b)) => ("--ez", b.to_string()),
        Some(Typed::IntDec(v)) => ("--ei", v.to_string()),
        Some(Typed::IntHex(v)) => ("--ei", (v as i32).to_string()),
        _ => match attr_string(p, i)? {
            Some(s) => ("--extra", s),
            None => return Ok(None),
        },
    };
    Ok(Some([opt.to_owned(), format!("{name}={value}")]))
}

/// A text attribute: a string resource (default configuration) or literal text.
fn text_attr(p: &XmlParser, table: &ResourceTable, id: u32, name: &str) -> Result<Option<String>> {
    match reference_attr(p, id, name)? {
        Some(res) => resource_string(table, res),
        None => string_attr(p, id, name),
    }
}

/// The string value of resource `id` (a file resource's path) under the table's config.
pub(crate) fn resource_string(table: &ResourceTable, id: u32) -> Result<Option<String>> {
    let Some(entry) = table.entry(id)? else {
        return Ok(None);
    };
    let Some(value) = entry.value() else {
        return Ok(None);
    };
    Ok(entry
        .string(value)?
        .and_then(|s| s.as_str().map(str::to_owned)))
}

/// What the app's store holds (nothing without one).
#[derive(Debug, Default, PartialEq)]
pub(crate) struct Store {
    pub dynamic: Vec<Shortcut>,
    pub pinned: Vec<Shortcut>,
    pub disabled: Vec<String>,
}

impl Store {
    pub(crate) fn read(data_dir: &Path) -> Result<Store> {
        let text = match fs::read_to_string(data_dir.join(STORE)) {
            Ok(t) => t,
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(Store::default()),
            Err(e) => return Err(e.into()),
        };
        let mut store = Store::default();
        for line in text.lines() {
            let mut fields = line.split('\t').map(unescape);
            let kind = fields.next();
            let Some(id) = fields.next() else { continue };
            let list = match kind.as_deref() {
                Some("dynamic") => &mut store.dynamic,
                Some("pinned") => &mut store.pinned,
                Some("disabled") => {
                    store.disabled.push(id);
                    continue;
                }
                _ => continue,
            };
            let label = fields.next().unwrap_or_default();
            list.push(Shortcut {
                id,
                label,
                icon: 0,
                args: fields.collect(),
            });
        }
        Ok(store)
    }
}

pub(crate) fn unescape(field: &str) -> String {
    let mut out = String::with_capacity(field.len());
    let mut chars = field.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        match chars.next() {
            Some('t') => out.push('\t'),
            Some('n') => out.push('\n'),
            Some(c) => out.push(c),
            None => {}
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn action_ids_keep_ids_apart() {
        assert_eq!(action_id("compose"), "compose");
        assert_eq!(action_id("new-note_1"), "new-2Dnote-5F1");
        assert_ne!(action_id("a-b"), action_id("a_b"));
        for id in ["compose", "new-note_1", "ü ß", ""] {
            assert_eq!(id_from_action(&action_id(id)).as_deref(), Some(id));
        }
        // Lower-case hex and stray characters are never made.
        assert_eq!(id_from_action("a-2d"), None);
        assert_eq!(id_from_action("a.b"), None);
        assert_eq!(id_from_action("a-2"), None);
    }

    #[test]
    fn reads_the_store() {
        let dir = std::env::temp_dir().join(format!("droiduin-shortcuts-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        fs::write(
            dir.join(STORE),
            "dynamic\td1\tTab\\there\t--action\tandroid.intent.action.VIEW\t--data\tx:\\\\y\n\
             pinned\tp1\tPin\t--action\tA\n\
             disabled\ts2\n",
        )
        .unwrap();
        let store = Store::read(&dir).unwrap();
        assert_eq!(
            store.dynamic,
            [Shortcut {
                id: "d1".into(),
                label: "Tab\there".into(),
                icon: 0,
                args: vec![
                    "--action".into(),
                    "android.intent.action.VIEW".into(),
                    "--data".into(),
                    "x:\\y".into()
                ],
            }]
        );
        assert_eq!(
            store.pinned,
            [Shortcut {
                id: "p1".into(),
                label: "Pin".into(),
                icon: 0,
                args: vec!["--action".into(), "A".into()],
            }]
        );
        assert_eq!(store.disabled, ["s2"]);
        fs::remove_dir_all(&dir).unwrap();
        assert_eq!(Store::read(&dir).unwrap(), Store::default());
    }
}
