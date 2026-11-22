//! What the launcher and the installer need from an APK's binary `AndroidManifest.xml`:
//! the package, version, launcher activity, theme, label, icons and app category.
//!
//! Attribute ids are from AOSP `frameworks/base/core/res/res/values/public.xml`; an
//! attribute is found by id first, then by name in the android namespace.

use std::{fs::File, io::Read, path::Path};

use apk::{Event, Typed, XmlParser};
use zip::ZipArchive;

use crate::Result;

const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";
const ATTR_THEME: u32 = 0x0101_0000;
const ATTR_LABEL: u32 = 0x0101_0001;
const ATTR_ICON: u32 = 0x0101_0002;
const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_ENABLED: u32 = 0x0101_000e;
const ATTR_TARGET_ACTIVITY: u32 = 0x0101_0202;
const ATTR_VERSION_CODE: u32 = 0x0101_021b;
const ATTR_VERSION_NAME: u32 = 0x0101_021c;
const ATTR_ROUND_ICON: u32 = 0x0101_052c;
const ATTR_APP_CATEGORY: u32 = 0x0101_0545;
const ACTION_MAIN: &str = "android.intent.action.MAIN";
const CATEGORY_LAUNCHER: &str = "android.intent.category.LAUNCHER";

/// Class names are fully qualified.
#[derive(Debug, PartialEq)]
pub struct Manifest {
    pub package: String,
    /// `<manifest android:versionCode>`, 0 if unset.
    pub version_code: i64,
    /// `<manifest android:versionName>`, empty if unset or a resource reference.
    pub version_name: String,
    /// `<application android:name>`, if set.
    pub application: Option<String>,
    /// The first enabled `<activity>` with a MAIN/LAUNCHER intent filter, or the
    /// `targetActivity` of such an `<activity-alias>`.
    pub activity: String,
    /// `android:theme` style id of that activity, else of the application; 0 if neither.
    pub theme: u32,
    /// `android:label` of that activity, else of the application, as the Launcher takes it:
    /// `@0x<id>` for a string resource, else the literal text (empty if none).
    pub label: String,
    /// `android:icon` / `android:roundIcon` drawable ids of that activity, else of the
    /// application; 0 if neither.
    pub icon: u32,
    pub round_icon: u32,
    /// `<application android:appCategory>` (`ApplicationInfo.CATEGORY_*`), if set.
    pub category: Option<i32>,
}

/// `android:theme`, `android:label` and the icons of an `<application>` or `<activity>`.
#[derive(Default)]
struct Looks {
    theme: Option<u32>,
    label: Option<String>,
    icon: Option<u32>,
    round_icon: Option<u32>,
}

impl Looks {
    fn read(p: &XmlParser) -> Result<Looks> {
        let label = match attr_index(p, ATTR_LABEL, "label")?.and_then(|i| p.attribute(i)) {
            Some(a) => match a.value.typed() {
                Typed::Reference(id) if id != 0 => Some(format!("@0x{id:08x}")),
                _ => string_attr(p, ATTR_LABEL, "label")?,
            },
            None => None,
        };
        Ok(Looks {
            theme: reference_attr(p, ATTR_THEME, "theme")?,
            label,
            icon: reference_attr(p, ATTR_ICON, "icon")?,
            round_icon: reference_attr(p, ATTR_ROUND_ICON, "roundIcon")?,
        })
    }

    /// `self`, with what it lacks taken from `fallback`.
    fn or(self, fallback: Looks) -> Looks {
        Looks {
            theme: self.theme.or(fallback.theme),
            label: self.label.or(fallback.label),
            icon: self.icon.or(fallback.icon),
            round_icon: self.round_icon.or(fallback.round_icon),
        }
    }
}

impl Manifest {
    pub fn read(apk: &Path) -> Result<Manifest> {
        let mut zip = ZipArchive::new(File::open(apk)?)?;
        let mut entry = zip
            .by_name("AndroidManifest.xml")
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()))?;
        let mut axml = Vec::with_capacity(entry.size() as usize);
        entry.read_to_end(&mut axml)?;
        Manifest::parse(&axml)
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()).into())
    }

    fn parse(axml: &[u8]) -> Result<Manifest> {
        let mut p = XmlParser::new(axml)?;
        let mut package = None;
        let (mut version_code, mut version_name) = (0, String::new());
        let mut application = None;
        let mut category = None;
        let mut app_looks = Looks::default();
        let mut activity: Option<(String, Looks)> = None;
        // The <activity> or <activity-alias> being read: (launch target, enabled, is
        // launcher, looks).
        let mut component: Option<(String, bool, bool, Looks)> = None;
        let (mut has_main, mut has_launcher) = (false, false);
        loop {
            match p.next()? {
                Event::EndDocument => break,
                Event::StartTag => {
                    let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                    match (p.depth(), name.as_str()) {
                        (1, "manifest") => {
                            package = p
                                .find_attribute(None, "package")?
                                .map(|i| attr_string(&p, i))
                                .transpose()?
                                .flatten();
                            version_code =
                                int_attr(&p, ATTR_VERSION_CODE, "versionCode")?.unwrap_or(0);
                            version_name = string_attr(&p, ATTR_VERSION_NAME, "versionName")?
                                .unwrap_or_default();
                        }
                        (2, "application") => {
                            application = string_attr(&p, ATTR_NAME, "name")?;
                            category =
                                int_attr(&p, ATTR_APP_CATEGORY, "appCategory")?.map(|c| c as i32);
                            app_looks = Looks::read(&p)?;
                        }
                        (3, "activity" | "activity-alias") => {
                            let pkg = package.as_deref().ok_or("<manifest> has no package")?;
                            let attr = if name == "activity" {
                                (ATTR_NAME, "name")
                            } else {
                                (ATTR_TARGET_ACTIVITY, "targetActivity")
                            };
                            let target = string_attr(&p, attr.0, attr.1)?
                                .ok_or_else(|| format!("<{name}> without android:{}", attr.1))?;
                            component = Some((
                                qualify(pkg, &target),
                                enabled(&p)?,
                                false,
                                Looks::read(&p)?,
                            ));
                        }
                        (4, "intent-filter") => (has_main, has_launcher) = (false, false),
                        (5, "action") => {
                            has_main |=
                                string_attr(&p, ATTR_NAME, "name")?.as_deref() == Some(ACTION_MAIN)
                        }
                        (5, "category") => {
                            has_launcher |= string_attr(&p, ATTR_NAME, "name")?.as_deref()
                                == Some(CATEGORY_LAUNCHER)
                        }
                        _ => {}
                    }
                }
                Event::EndTag => match (p.depth(), p.name()?.map(|n| n.to_string()).as_deref()) {
                    (4, Some("intent-filter")) if has_main && has_launcher => {
                        if let Some(c) = component.as_mut() {
                            c.2 = true;
                        }
                    }
                    (3, Some("activity" | "activity-alias")) => {
                        if let Some((target, true, true, looks)) = component.take()
                            && activity.is_none()
                        {
                            activity = Some((target, looks));
                        }
                    }
                    _ => {}
                },
                _ => {}
            }
        }
        let package = package.ok_or("<manifest> has no package")?;
        if !is_valid_package(&package) {
            return Err(format!("invalid package name {package:?}").into());
        }
        let (activity, looks) =
            activity.ok_or("no enabled activity with a MAIN/LAUNCHER intent filter")?;
        let looks = looks.or(app_looks);
        Ok(Manifest {
            version_code,
            version_name,
            application: application.map(|a| qualify(&package, &a)),
            activity,
            theme: looks.theme.unwrap_or(0),
            label: looks.label.unwrap_or_default(),
            icon: looks.icon.unwrap_or(0),
            round_icon: looks.round_icon.unwrap_or(0),
            category,
            package,
        })
    }
}

/// The index of `android:<name>` (found by resource id, else by name).
fn attr_index(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<usize>> {
    Ok(match p.find_attribute_by_id(res_id) {
        Some(i) => Some(i),
        None => p.find_attribute(Some(ANDROID_NS), name)?,
    })
}

/// The string value of `android:<name>`.
fn string_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<String>> {
    Ok(attr_index(p, res_id, name)?
        .map(|i| attr_string(p, i))
        .transpose()?
        .flatten())
}

/// `android:<name>` as a nonzero resource reference.
fn reference_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<u32>> {
    Ok(attr_index(p, res_id, name)?
        .and_then(|i| p.attribute(i))
        .and_then(|a| match a.value.typed() {
            Typed::Reference(id) if id != 0 => Some(id),
            _ => None,
        }))
}

/// `android:<name>` as an integer (decimal, hex, or a decimal string).
fn int_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<i64>> {
    let Some(i) = attr_index(p, res_id, name)? else {
        return Ok(None);
    };
    Ok(match p.attribute(i).map(|a| a.value.typed()) {
        Some(Typed::IntDec(v)) => Some(v.into()),
        Some(Typed::IntHex(v)) => Some(v.into()),
        _ => attr_string(p, i)?.and_then(|s| s.trim().parse().ok()),
    })
}

fn attr_string(p: &XmlParser, i: usize) -> Result<Option<String>> {
    let Some(attr) = p.attribute(i) else {
        return Ok(None);
    };
    if let Some(raw) = attr.raw_value()? {
        return Ok(Some(raw.to_string()));
    }
    Ok(match attr.value.typed() {
        Typed::String(idx) => Some(p.strings().get(idx)?.to_string()),
        _ => None,
    })
}

/// `android:enabled`: false only for a literal `false` (a resource reference counts as enabled).
fn enabled(p: &XmlParser) -> Result<bool> {
    Ok(!attr_index(p, ATTR_ENABLED, "enabled")?
        .and_then(|i| p.attribute(i))
        .is_some_and(|a| a.value.typed() == Typed::Boolean(false)))
}

/// Whether `name` is a package name (dot-separated segments of ASCII letters, digits and
/// `_`), so it is safe as a file name and in a `.desktop` file.
pub fn is_valid_package(name: &str) -> bool {
    !name.is_empty()
        && name
            .split('.')
            .all(|s| !s.is_empty() && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_'))
}

/// Manifest class names: `.Foo` and `Foo` (no dot) are relative to the package.
fn qualify(package: &str, name: &str) -> String {
    if name.starts_with('.') {
        format!("{package}{name}")
    } else if !name.contains('.') {
        format!("{package}.{name}")
    } else {
        name.to_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn qualifies_relative_class_names() {
        assert_eq!(qualify("com.ex", ".Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "org.other.Main"), "org.other.Main");
    }

    #[test]
    fn validates_package_names() {
        assert!(is_valid_package("com.example.calc"));
        assert!(is_valid_package("a_b.C9"));
        for bad in ["", ".", "a..b", "a/b", "..", "a.b.", "a b", "é"] {
            assert!(!is_valid_package(bad), "{bad:?}");
        }
    }
}
