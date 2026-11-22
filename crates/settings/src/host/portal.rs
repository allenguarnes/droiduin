//! The freedesktop Settings portal: `ReadAll` of the namespaces we map, and the match rule for
//! its `SettingChanged` signal.
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Settings.html>.
//! `org.freedesktop.appearance` keys: `color-scheme` (u: 0 none, 1 dark, 2 light),
//! `accent-color` ((ddd) sRGB in 0..=1, out of range = unset), `contrast` (u: 1 high),
//! `reduced-motion` (u: 1 reduce).

use std::io;

use super::Host;
use crate::{
    dbus::{Arg, Connection, Value},
    store::{NightMode, TimeFormat},
};

const DESTINATION: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const INTERFACE: &str = "org.freedesktop.portal.Settings";

const APPEARANCE: &str = "org.freedesktop.appearance";
const GNOME_INTERFACE: &str = "org.gnome.desktop.interface";
const KDE_GLOBALS: &str = "org.kde.kdeglobals.KDE";

/// Read lowest precedence first: later namespaces overwrite earlier ones.
const NAMESPACES: [&str; 3] = [GNOME_INTERFACE, KDE_GLOBALS, APPEARANCE];

/// One portal setting.
pub(super) struct Entry {
    namespace: String,
    key: String,
    value: Value,
}

/// `ReadAll` of [`NAMESPACES`].
pub(super) fn read_all(conn: &mut Connection) -> io::Result<Vec<Entry>> {
    let body = conn.call(
        DESTINATION,
        PATH,
        INTERFACE,
        "ReadAll",
        &[Arg::StrArray(&NAMESPACES)],
    )?;
    let mut entries = Vec::new();
    // a{sa{sv}}
    let Some(Value::Array(namespaces)) = body.first() else {
        return Ok(entries);
    };
    for ns in namespaces {
        let Value::Struct(pair) = ns else { continue };
        let [Value::Str(namespace), Value::Array(keys)] = pair.as_slice() else {
            continue;
        };
        for kv in keys {
            if let Value::Struct(kv) = kv
                && let [Value::Str(key), value] = kv.as_slice()
            {
                entries.push(Entry {
                    namespace: namespace.clone(),
                    key: key.clone(),
                    value: value.inner().clone(),
                });
            }
        }
    }
    Ok(entries)
}

/// Applies entries in [`NAMESPACES`] precedence order, whatever order the portal sent.
pub(super) fn apply_all(host: &mut Host, entries: &[Entry]) {
    for ns in NAMESPACES {
        for e in entries.iter().filter(|e| e.namespace == ns) {
            apply(host, ns, &e.key, &e.value);
        }
    }
}

/// Subscribes `conn` to `SettingChanged`. Signals then arrive through
/// [`Connection::drain_signals`]; [`is_setting_changed`] filters them.
pub(crate) fn subscribe(conn: &mut Connection) -> io::Result<()> {
    conn.add_match(&format!(
        "type='signal',interface='{INTERFACE}',member='SettingChanged',path='{PATH}'"
    ))
}

/// Whether a signal is a `SettingChanged` for a namespace we map.
pub(crate) fn is_setting_changed(interface: &str, member: &str, body: &[Value]) -> bool {
    interface == INTERFACE
        && member == "SettingChanged"
        && matches!(body.first(), Some(Value::Str(ns)) if NAMESPACES.contains(&ns.as_str()))
}

fn apply(host: &mut Host, namespace: &str, key: &str, value: &Value) {
    match (namespace, key, value) {
        (APPEARANCE, "color-scheme", Value::Uint(v)) => match v {
            1 => host.night_mode = Some(NightMode::Dark),
            2 => host.night_mode = Some(NightMode::Light),
            _ => {}
        },
        (APPEARANCE, "accent-color", Value::Struct(rgb)) => {
            if let [Value::Double(r), Value::Double(g), Value::Double(b)] = rgb.as_slice()
                && [r, g, b].iter().all(|c| (0.0..=1.0).contains(*c))
            {
                let byte = |c: f64| (c * 255.0).round() as u32;
                host.accent = Some(byte(*r) << 16 | byte(*g) << 8 | byte(*b));
            }
        }
        (APPEARANCE, "contrast", Value::Uint(v)) => host.high_contrast = Some(*v == 1),
        (APPEARANCE, "reduced-motion", Value::Uint(1)) => host.animation_scale = Some(0.0),
        (KDE_GLOBALS, "AnimationDurationFactor", Value::Str(v)) => {
            if let Ok(f) = v.parse::<f32>()
                && f.is_finite()
                && f >= 0.0
            {
                host.animation_scale = Some(f);
            }
        }
        (GNOME_INTERFACE, "color-scheme", Value::Str(v)) => match v.as_str() {
            "prefer-dark" => host.night_mode = Some(NightMode::Dark),
            "prefer-light" => host.night_mode = Some(NightMode::Light),
            _ => {}
        },
        (GNOME_INTERFACE, "accent-color", Value::Str(name)) => {
            if let Some(rgb) = gnome_accent(name) {
                host.accent = Some(rgb);
            }
        }
        (GNOME_INTERFACE, "text-scaling-factor", Value::Double(f)) => {
            if f.is_finite() && *f > 0.0 && *f != 1.0 {
                host.font_scale = Some(*f as f32);
            }
        }
        (GNOME_INTERFACE, "enable-animations", Value::Bool(false)) => {
            host.animation_scale = Some(0.0)
        }
        (GNOME_INTERFACE, "clock-format", Value::Str(v)) => match v.as_str() {
            "12h" => host.time_format = Some(TimeFormat::H12),
            "24h" => host.time_format = Some(TimeFormat::H24),
            _ => {}
        },
        _ => {}
    }
}

/// GNOME 47's named accent colors (libadwaita `AdwAccentColor`, light-style values).
fn gnome_accent(name: &str) -> Option<u32> {
    Some(match name {
        "blue" => 0x3584e4,
        "teal" => 0x2190a4,
        "green" => 0x3a944a,
        "yellow" => 0xc88800,
        "orange" => 0xed5b00,
        "red" => 0xe62d42,
        "pink" => 0xd56199,
        "purple" => 0x9141ac,
        "slate" => 0x6f8396,
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(namespace: &str, key: &str, value: Value) -> Entry {
        Entry {
            namespace: namespace.into(),
            key: key.into(),
            value,
        }
    }

    #[test]
    fn appearance_overrides_backend_namespaces() {
        // What KDE Plasma 6's portal reported on the development machine, plus GNOME keys.
        let entries = [
            entry(APPEARANCE, "color-scheme", Value::Uint(1)),
            entry(APPEARANCE, "contrast", Value::Uint(0)),
            entry(APPEARANCE, "reduced-motion", Value::Uint(0)),
            entry(
                APPEARANCE,
                "accent-color",
                Value::Struct(vec![
                    Value::Double(0.972549),
                    Value::Double(0.713726),
                    Value::Double(0.713726),
                ]),
            ),
            entry(
                GNOME_INTERFACE,
                "color-scheme",
                Value::Str("prefer-light".into()),
            ),
            entry(GNOME_INTERFACE, "accent-color", Value::Str("blue".into())),
            entry(GNOME_INTERFACE, "text-scaling-factor", Value::Double(1.0)),
            entry(GNOME_INTERFACE, "enable-animations", Value::Bool(true)),
            entry(GNOME_INTERFACE, "clock-format", Value::Str("12h".into())),
            entry(
                KDE_GLOBALS,
                "AnimationDurationFactor",
                Value::Str("0.5".into()),
            ),
        ];
        let mut host = Host::default();
        apply_all(&mut host, &entries);
        assert_eq!(
            host,
            Host {
                night_mode: Some(NightMode::Dark),
                accent: Some(0xf8b6b6),
                high_contrast: Some(false),
                font_scale: None,
                animation_scale: Some(0.5),
                locales: vec![],
                time_format: Some(TimeFormat::H12),
            }
        );
    }

    #[test]
    fn reduced_motion_and_unset_accent() {
        let entries = [
            entry(
                KDE_GLOBALS,
                "AnimationDurationFactor",
                Value::Str("1".into()),
            ),
            entry(APPEARANCE, "reduced-motion", Value::Uint(1)),
            entry(
                APPEARANCE,
                "accent-color",
                Value::Struct(vec![Value::Double(-1.0); 3]),
            ),
            entry(APPEARANCE, "color-scheme", Value::Uint(0)),
            entry(GNOME_INTERFACE, "text-scaling-factor", Value::Double(1.25)),
        ];
        let mut host = Host::default();
        apply_all(&mut host, &entries);
        assert_eq!(host.animation_scale, Some(0.0));
        assert_eq!(host.accent, None);
        assert_eq!(host.night_mode, None);
        assert_eq!(host.font_scale, Some(1.25));
    }
}
