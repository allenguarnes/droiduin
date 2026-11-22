//! KDE config-file fallback for sessions without a Settings portal: `kdeglobals`
//! (`[General] AccentColor`, `[Colors:Window] BackgroundNormal` for dark vs. light,
//! `[KDE] AnimationDurationFactor`) and `kcmfonts` (`[General] forceFontDPI`).
//!
//! Only fills fields the portal left unset. KDE config files are INI-style (KConfig); keys may
//! carry `[$e]`-style flags, which are ignored.

use std::{fs, path::Path};

use super::Host;
use crate::store::{NightMode, parse_hex_color};

/// The DPI KDE treats as 100% text size.
const BASE_DPI: f32 = 96.0;

pub(super) fn fill_gaps(host: &mut Host, config_dir: &Path) {
    if let Ok(text) = fs::read_to_string(config_dir.join("kdeglobals")) {
        fill_from_kdeglobals(host, &text);
    }
    if host.font_scale.is_none()
        && let Ok(text) = fs::read_to_string(config_dir.join("kcmfonts"))
        && let Some(dpi) =
            ini_get(&text, "General", "forceFontDPI").and_then(|v| v.parse::<f32>().ok())
        && dpi > 0.0
    {
        host.font_scale = Some(dpi / BASE_DPI);
    }
}

fn fill_from_kdeglobals(host: &mut Host, text: &str) {
    if host.accent.is_none() {
        host.accent = ini_get(text, "General", "AccentColor").and_then(parse_kde_color);
    }
    if host.night_mode.is_none()
        && let Some(bg) =
            ini_get(text, "Colors:Window", "BackgroundNormal").and_then(parse_kde_color)
    {
        let luma = 0.2126 * (bg >> 16 & 0xff) as f32
            + 0.7152 * (bg >> 8 & 0xff) as f32
            + 0.0722 * (bg & 0xff) as f32;
        host.night_mode = Some(if luma < 128.0 {
            NightMode::Dark
        } else {
            NightMode::Light
        });
    }
    if host.animation_scale.is_none() {
        host.animation_scale = ini_get(text, "KDE", "AnimationDurationFactor")
            .and_then(|v| v.parse::<f32>().ok())
            .filter(|f| f.is_finite() && *f >= 0.0);
    }
}

/// KDE colors are `r,g,b` (optionally `,a`) or `#RRGGBB`.
fn parse_kde_color(v: &str) -> Option<u32> {
    if v.starts_with('#') {
        return parse_hex_color(v);
    }
    let mut parts = v.split(',').map(|p| p.trim().parse::<u8>().ok());
    let (r, g, b) = (parts.next()??, parts.next()??, parts.next()??);
    Some((r as u32) << 16 | (g as u32) << 8 | b as u32)
}

/// The value of `key` in `[section]`.
fn ini_get<'a>(text: &'a str, section: &str, key: &str) -> Option<&'a str> {
    let mut current = "";
    for line in text.lines() {
        let line = line.trim();
        if let Some(name) = line.strip_prefix('[').and_then(|l| l.strip_suffix(']')) {
            current = name;
        } else if current == section
            && let Some((k, v)) = line.split_once('=')
        {
            let k = k.split('[').next().unwrap_or(k).trim();
            if k == key {
                return Some(v.trim());
            }
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    const KDEGLOBALS: &str = "\
[Colors:View]
BackgroundNormal=255,255,255

[Colors:Window]
BackgroundNormal=#1f1515

[General]
AccentColor[$e]=61,174,233
ColorScheme=BreezeDark

[KDE]
AnimationDurationFactor=0.25
";

    #[test]
    fn fills_unset_fields_from_kdeglobals() {
        let mut host = Host::default();
        fill_from_kdeglobals(&mut host, KDEGLOBALS);
        assert_eq!(host.accent, Some(0x3daee9));
        assert_eq!(host.night_mode, Some(NightMode::Dark));
        assert_eq!(host.animation_scale, Some(0.25));
    }

    #[test]
    fn portal_values_win() {
        let mut host = Host {
            night_mode: Some(NightMode::Light),
            accent: Some(0x123456),
            ..Host::default()
        };
        fill_from_kdeglobals(&mut host, KDEGLOBALS);
        assert_eq!(host.accent, Some(0x123456));
        assert_eq!(host.night_mode, Some(NightMode::Light));
    }

    #[test]
    fn parses_kde_colors() {
        assert_eq!(parse_kde_color("1,2,3"), Some(0x010203));
        assert_eq!(parse_kde_color("1,2,3,255"), Some(0x010203));
        assert_eq!(parse_kde_color("#A0b0C0"), Some(0xa0b0c0));
        assert_eq!(parse_kde_color("1,2"), None);
    }
}
