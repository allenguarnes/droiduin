// Copyright (C) 2008 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

// Derived from AOSP frameworks/base/libs/androidfw/ResourceTypes.cpp @ android-15.0.0_r36

//! `ResTable_config`: the qualifiers of one resource variant, and the device
//! configuration it is matched against.
//!
//! [`Config::matches`] and [`Config::is_better_than`] port AOSP's
//! `ResTable_config::match` and `isBetterThan`, the rules behind
//! `AssetManager2`'s best-match selection, including density scaling
//! preference. Locale handling (likely scripts, parent locales) lives in
//! `locale`.

mod locale;
#[rustfmt::skip]
mod locale_data;
mod qualifiers;

use crate::chunk::{u8_at, u16_at, u32_at};
use crate::{Error, Result};

/// A resource configuration, field for field as `ResTable_config` (host byte
/// order). The same type describes the device: set the fields that are known
/// and leave the rest 0 ("any").
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Hash)]
pub struct Config {
    pub mcc: u16,
    pub mnc: u16,
    /// Packed language: two ASCII letters, or a 3-letter code packed into 15 bits.
    pub language: [u8; 2],
    /// Packed region: two ASCII letters, or a 3-digit code packed into 15 bits.
    pub country: [u8; 2],
    pub orientation: u8,
    pub touchscreen: u8,
    pub density: u16,
    pub keyboard: u8,
    pub navigation: u8,
    pub input_flags: u8,
    pub grammatical_inflection: u8,
    pub screen_width: u16,
    pub screen_height: u16,
    pub sdk_version: u16,
    pub minor_version: u16,
    pub screen_layout: u8,
    pub ui_mode: u8,
    pub smallest_screen_width_dp: u16,
    pub screen_width_dp: u16,
    pub screen_height_dp: u16,
    pub locale_script: [u8; 4],
    pub locale_variant: [u8; 8],
    pub screen_layout2: u8,
    pub color_mode: u8,
    /// The script was inferred from language and region, not given.
    pub locale_script_was_computed: bool,
    pub locale_numbering_system: [u8; 8],
}

impl Config {
    pub const ORIENTATION_PORT: u8 = 1;
    pub const ORIENTATION_LAND: u8 = 2;
    pub const ORIENTATION_SQUARE: u8 = 3;

    pub const TOUCHSCREEN_NOTOUCH: u8 = 1;
    pub const TOUCHSCREEN_STYLUS: u8 = 2;
    pub const TOUCHSCREEN_FINGER: u8 = 3;

    pub const DENSITY_LOW: u16 = 120;
    pub const DENSITY_MEDIUM: u16 = 160;
    pub const DENSITY_TV: u16 = 213;
    pub const DENSITY_HIGH: u16 = 240;
    pub const DENSITY_XHIGH: u16 = 320;
    pub const DENSITY_XXHIGH: u16 = 480;
    pub const DENSITY_XXXHIGH: u16 = 640;
    pub const DENSITY_ANY: u16 = 0xfffe;
    pub const DENSITY_NONE: u16 = 0xffff;

    pub const KEYBOARD_NOKEYS: u8 = 1;
    pub const KEYBOARD_QWERTY: u8 = 2;
    pub const KEYBOARD_12KEY: u8 = 3;

    pub const NAVIGATION_NONAV: u8 = 1;
    pub const NAVIGATION_DPAD: u8 = 2;
    pub const NAVIGATION_TRACKBALL: u8 = 3;
    pub const NAVIGATION_WHEEL: u8 = 4;

    pub const MASK_KEYSHIDDEN: u8 = 0x03;
    pub const KEYSHIDDEN_NO: u8 = 1;
    pub const KEYSHIDDEN_YES: u8 = 2;
    pub const KEYSHIDDEN_SOFT: u8 = 3;
    pub const MASK_NAVHIDDEN: u8 = 0x0c;
    pub const NAVHIDDEN_NO: u8 = 1 << 2;
    pub const NAVHIDDEN_YES: u8 = 2 << 2;

    pub const GRAMMATICAL_GENDER_MASK: u8 = 0x03;
    pub const GRAMMATICAL_GENDER_NEUTER: u8 = 1;
    pub const GRAMMATICAL_GENDER_FEMININE: u8 = 2;
    pub const GRAMMATICAL_GENDER_MASCULINE: u8 = 3;

    pub const MASK_SCREENSIZE: u8 = 0x0f;
    pub const SCREENSIZE_SMALL: u8 = 1;
    pub const SCREENSIZE_NORMAL: u8 = 2;
    pub const SCREENSIZE_LARGE: u8 = 3;
    pub const SCREENSIZE_XLARGE: u8 = 4;
    pub const MASK_SCREENLONG: u8 = 0x30;
    pub const SCREENLONG_NO: u8 = 1 << 4;
    pub const SCREENLONG_YES: u8 = 2 << 4;
    pub const MASK_LAYOUTDIR: u8 = 0xc0;
    pub const LAYOUTDIR_LTR: u8 = 1 << 6;
    pub const LAYOUTDIR_RTL: u8 = 2 << 6;

    pub const MASK_UI_MODE_TYPE: u8 = 0x0f;
    pub const UI_MODE_TYPE_NORMAL: u8 = 1;
    pub const UI_MODE_TYPE_DESK: u8 = 2;
    pub const UI_MODE_TYPE_CAR: u8 = 3;
    pub const UI_MODE_TYPE_TELEVISION: u8 = 4;
    pub const UI_MODE_TYPE_APPLIANCE: u8 = 5;
    pub const UI_MODE_TYPE_WATCH: u8 = 6;
    pub const UI_MODE_TYPE_VR_HEADSET: u8 = 7;
    pub const MASK_UI_MODE_NIGHT: u8 = 0x30;
    pub const UI_MODE_NIGHT_NO: u8 = 1 << 4;
    pub const UI_MODE_NIGHT_YES: u8 = 2 << 4;

    pub const MASK_SCREENROUND: u8 = 0x03;
    pub const SCREENROUND_NO: u8 = 1;
    pub const SCREENROUND_YES: u8 = 2;

    pub const MASK_WIDE_COLOR_GAMUT: u8 = 0x03;
    pub const WIDE_COLOR_GAMUT_NO: u8 = 1;
    pub const WIDE_COLOR_GAMUT_YES: u8 = 2;
    pub const MASK_HDR: u8 = 0x0c;
    pub const HDR_NO: u8 = 1 << 2;
    pub const HDR_YES: u8 = 2 << 2;

    /// Parses the `ResTable_config` at `d[0..]` (absolute offset `base`).
    /// Fields past its `size` are 0; fields past the struct we know are ignored.
    pub(crate) fn parse(d: &[u8], base: usize) -> Result<Config> {
        let size = u32_at(d, 0).ok_or(Error::new("truncated ResTable_config", base))? as usize;
        let b = d
            .get(..size)
            .ok_or(Error::new("ResTable_config past chunk end", base))?;
        let r8 = |off| u8_at(b, off).unwrap_or(0);
        let r16 = |off| u16_at(b, off).unwrap_or(0);
        let arr = |off: usize, out: &mut [u8]| {
            if let Some(s) = b.get(off..off + out.len()) {
                out.copy_from_slice(s);
            }
        };
        let mut c = Config {
            mcc: r16(4),
            mnc: r16(6),
            orientation: r8(12),
            touchscreen: r8(13),
            density: r16(14),
            keyboard: r8(16),
            navigation: r8(17),
            input_flags: r8(18),
            grammatical_inflection: r8(19),
            screen_width: r16(20),
            screen_height: r16(22),
            sdk_version: r16(24),
            minor_version: r16(26),
            screen_layout: r8(28),
            ui_mode: r8(29),
            smallest_screen_width_dp: r16(30),
            screen_width_dp: r16(32),
            screen_height_dp: r16(34),
            screen_layout2: r8(48),
            color_mode: r8(49),
            locale_script_was_computed: r8(52) != 0,
            ..Config::default()
        };
        arr(8, &mut c.language);
        arr(10, &mut c.country);
        arr(36, &mut c.locale_script);
        arr(40, &mut c.locale_variant);
        arr(53, &mut c.locale_numbering_system);
        Ok(c)
    }

    fn imsi(&self) -> bool {
        self.mcc != 0 || self.mnc != 0
    }

    fn locale(&self) -> bool {
        self.language != [0; 2] || self.country != [0; 2]
    }

    fn screen_type(&self) -> bool {
        self.orientation != 0 || self.touchscreen != 0 || self.density != 0
    }

    /// The 24-bit `input` field: keyboard, navigation, input flags.
    fn input(&self) -> bool {
        self.keyboard != 0 || self.navigation != 0 || self.input_flags != 0
    }

    fn screen_size(&self) -> bool {
        self.screen_width != 0 || self.screen_height != 0
    }

    fn version(&self) -> bool {
        self.sdk_version != 0 || self.minor_version != 0
    }

    fn screen_config(&self) -> bool {
        self.screen_layout != 0 || self.ui_mode != 0 || self.smallest_screen_width_dp != 0
    }

    fn screen_size_dp(&self) -> bool {
        self.screen_width_dp != 0 || self.screen_height_dp != 0
    }

    fn screen_config2(&self) -> bool {
        self.screen_layout2 != 0 || self.color_mode != 0
    }

    /// Whether a resource with this configuration may be used on a device
    /// configured as `settings` (`ResTable_config::match`).
    pub fn matches(&self, settings: &Config) -> bool {
        if self.imsi() {
            if self.mcc != 0 && self.mcc != settings.mcc {
                return false;
            }
            if self.mnc != 0 && self.mnc != settings.mnc {
                return false;
            }
        }
        if self.locale() && !self.locale_matches(settings) {
            return false;
        }
        if self.grammatical_inflection != 0
            && self.grammatical_inflection != settings.grammatical_inflection
        {
            return false;
        }
        if self.screen_config() {
            let (sl, set) = (self.screen_layout, settings.screen_layout);
            let layout_dir = sl & Self::MASK_LAYOUTDIR;
            if layout_dir != 0 && layout_dir != set & Self::MASK_LAYOUTDIR {
                return false;
            }
            let size = sl & Self::MASK_SCREENSIZE;
            if size != 0 && size > set & Self::MASK_SCREENSIZE {
                return false;
            }
            let long = sl & Self::MASK_SCREENLONG;
            if long != 0 && long != set & Self::MASK_SCREENLONG {
                return false;
            }
            let ui_type = self.ui_mode & Self::MASK_UI_MODE_TYPE;
            if ui_type != 0 && ui_type != settings.ui_mode & Self::MASK_UI_MODE_TYPE {
                return false;
            }
            let night = self.ui_mode & Self::MASK_UI_MODE_NIGHT;
            if night != 0 && night != settings.ui_mode & Self::MASK_UI_MODE_NIGHT {
                return false;
            }
            if self.smallest_screen_width_dp != 0
                && self.smallest_screen_width_dp > settings.smallest_screen_width_dp
            {
                return false;
            }
        }
        if self.screen_config2() {
            let round = self.screen_layout2 & Self::MASK_SCREENROUND;
            if round != 0 && round != settings.screen_layout2 & Self::MASK_SCREENROUND {
                return false;
            }
            let hdr = self.color_mode & Self::MASK_HDR;
            if hdr != 0 && hdr != settings.color_mode & Self::MASK_HDR {
                return false;
            }
            let wide = self.color_mode & Self::MASK_WIDE_COLOR_GAMUT;
            if wide != 0 && wide != settings.color_mode & Self::MASK_WIDE_COLOR_GAMUT {
                return false;
            }
        }
        if self.screen_size_dp() {
            if self.screen_width_dp != 0 && self.screen_width_dp > settings.screen_width_dp {
                return false;
            }
            if self.screen_height_dp != 0 && self.screen_height_dp > settings.screen_height_dp {
                return false;
            }
        }
        if self.screen_type() {
            if self.orientation != 0 && self.orientation != settings.orientation {
                return false;
            }
            // Density is not filtered: any density can be scaled.
            if self.touchscreen != 0 && self.touchscreen != settings.touchscreen {
                return false;
            }
        }
        if self.input() {
            let keys_hidden = self.input_flags & Self::MASK_KEYSHIDDEN;
            let set_keys_hidden = settings.input_flags & Self::MASK_KEYSHIDDEN;
            // "keysexposed" also matches a device whose keyboard is soft-only.
            if keys_hidden != 0
                && keys_hidden != set_keys_hidden
                && (keys_hidden != Self::KEYSHIDDEN_NO || set_keys_hidden != Self::KEYSHIDDEN_SOFT)
            {
                return false;
            }
            let nav_hidden = self.input_flags & Self::MASK_NAVHIDDEN;
            if nav_hidden != 0 && nav_hidden != settings.input_flags & Self::MASK_NAVHIDDEN {
                return false;
            }
            if self.keyboard != 0 && self.keyboard != settings.keyboard {
                return false;
            }
            if self.navigation != 0 && self.navigation != settings.navigation {
                return false;
            }
        }
        if self.screen_size() {
            if self.screen_width != 0 && self.screen_width > settings.screen_width {
                return false;
            }
            if self.screen_height != 0 && self.screen_height > settings.screen_height {
                return false;
            }
        }
        if self.version() {
            if self.sdk_version != 0 && self.sdk_version > settings.sdk_version {
                return false;
            }
            if self.minor_version != 0 && self.minor_version != settings.minor_version {
                return false;
            }
        }
        true
    }

    /// Whether this configuration is a better match than `o` for the device
    /// `requested`; both are assumed to [`match`](Self::matches) it
    /// (`ResTable_config::isBetterThan`). Qualifiers are compared in AOSP's
    /// precedence order; the first one that differs decides.
    pub fn is_better_than(&self, o: &Config, requested: &Config) -> bool {
        if (self.imsi() || o.imsi()) && self.mcc != o.mcc && requested.mcc != 0 {
            return self.mcc != 0;
        }
        if (self.imsi() || o.imsi()) && self.mnc != o.mnc && requested.mnc != 0 {
            return self.mnc != 0;
        }
        if requested.locale()
            && (self.locale() || o.locale())
            && self.is_locale_better_than(o, requested)
        {
            return true;
        }
        if (self.grammatical_inflection != 0 || o.grammatical_inflection != 0)
            && self.grammatical_inflection != o.grammatical_inflection
            && requested.grammatical_inflection != 0
        {
            return self.grammatical_inflection != 0;
        }
        if (self.screen_layout != 0 || o.screen_layout != 0)
            && (self.screen_layout ^ o.screen_layout) & Self::MASK_LAYOUTDIR != 0
            && requested.screen_layout & Self::MASK_LAYOUTDIR != 0
        {
            return self.screen_layout & Self::MASK_LAYOUTDIR
                > o.screen_layout & Self::MASK_LAYOUTDIR;
        }
        if (self.smallest_screen_width_dp != 0 || o.smallest_screen_width_dp != 0)
            && self.smallest_screen_width_dp != o.smallest_screen_width_dp
        {
            return self.smallest_screen_width_dp > o.smallest_screen_width_dp;
        }
        if self.screen_size_dp() || o.screen_size_dp() {
            let (mut my_delta, mut other_delta) = (0i32, 0i32);
            if requested.screen_width_dp != 0 {
                my_delta += requested.screen_width_dp as i32 - self.screen_width_dp as i32;
                other_delta += requested.screen_width_dp as i32 - o.screen_width_dp as i32;
            }
            if requested.screen_height_dp != 0 {
                my_delta += requested.screen_height_dp as i32 - self.screen_height_dp as i32;
                other_delta += requested.screen_height_dp as i32 - o.screen_height_dp as i32;
            }
            if my_delta != other_delta {
                return my_delta < other_delta;
            }
        }
        if self.screen_layout != 0 || o.screen_layout != 0 {
            let diff = self.screen_layout ^ o.screen_layout;
            let req_size = requested.screen_layout & Self::MASK_SCREENSIZE;
            if diff & Self::MASK_SCREENSIZE != 0 && req_size != 0 {
                // A larger size is better: the resource was designed for a
                // screen closer to the device's. "Any" counts as normal when
                // the device is normal or larger.
                let my_sl = self.screen_layout & Self::MASK_SCREENSIZE;
                let o_sl = o.screen_layout & Self::MASK_SCREENSIZE;
                let fix = |sl| {
                    if req_size >= Self::SCREENSIZE_NORMAL && sl == 0 {
                        Self::SCREENSIZE_NORMAL
                    } else {
                        sl
                    }
                };
                let (fixed_my, fixed_o) = (fix(my_sl), fix(o_sl));
                if fixed_my == fixed_o {
                    return my_sl != 0;
                }
                return fixed_my > fixed_o;
            }
            if diff & Self::MASK_SCREENLONG != 0
                && requested.screen_layout & Self::MASK_SCREENLONG != 0
            {
                return self.screen_layout & Self::MASK_SCREENLONG != 0;
            }
        }
        if (self.screen_layout2 != 0 || o.screen_layout2 != 0)
            && (self.screen_layout2 ^ o.screen_layout2) & Self::MASK_SCREENROUND != 0
            && requested.screen_layout2 & Self::MASK_SCREENROUND != 0
        {
            return self.screen_layout2 & Self::MASK_SCREENROUND != 0;
        }
        if self.color_mode != 0 || o.color_mode != 0 {
            let diff = self.color_mode ^ o.color_mode;
            if diff & Self::MASK_WIDE_COLOR_GAMUT != 0
                && requested.color_mode & Self::MASK_WIDE_COLOR_GAMUT != 0
            {
                return self.color_mode & Self::MASK_WIDE_COLOR_GAMUT != 0;
            }
            if diff & Self::MASK_HDR != 0 && requested.color_mode & Self::MASK_HDR != 0 {
                return self.color_mode & Self::MASK_HDR != 0;
            }
        }
        if self.orientation != o.orientation && requested.orientation != 0 {
            return self.orientation != 0;
        }
        if self.ui_mode != 0 || o.ui_mode != 0 {
            let diff = self.ui_mode ^ o.ui_mode;
            if diff & Self::MASK_UI_MODE_TYPE != 0
                && requested.ui_mode & Self::MASK_UI_MODE_TYPE != 0
            {
                return self.ui_mode & Self::MASK_UI_MODE_TYPE != 0;
            }
            if diff & Self::MASK_UI_MODE_NIGHT != 0
                && requested.ui_mode & Self::MASK_UI_MODE_NIGHT != 0
            {
                return self.ui_mode & Self::MASK_UI_MODE_NIGHT != 0;
            }
        }
        if self.screen_type() || o.screen_type() {
            if self.density != o.density {
                return self.is_density_better_than(o, requested);
            }
            if self.touchscreen != o.touchscreen && requested.touchscreen != 0 {
                return self.touchscreen != 0;
            }
        }
        if self.input() || o.input() {
            let keys_hidden = self.input_flags & Self::MASK_KEYSHIDDEN;
            let o_keys_hidden = o.input_flags & Self::MASK_KEYSHIDDEN;
            let req_keys_hidden = requested.input_flags & Self::MASK_KEYSHIDDEN;
            if keys_hidden != o_keys_hidden && req_keys_hidden != 0 {
                if keys_hidden == 0 {
                    return false;
                }
                if o_keys_hidden == 0 {
                    return true;
                }
                if req_keys_hidden == keys_hidden {
                    return true;
                }
                if req_keys_hidden == o_keys_hidden {
                    return false;
                }
            }
            let nav_hidden = self.input_flags & Self::MASK_NAVHIDDEN;
            let o_nav_hidden = o.input_flags & Self::MASK_NAVHIDDEN;
            if nav_hidden != o_nav_hidden && requested.input_flags & Self::MASK_NAVHIDDEN != 0 {
                if nav_hidden == 0 {
                    return false;
                }
                if o_nav_hidden == 0 {
                    return true;
                }
            }
            if self.keyboard != o.keyboard && requested.keyboard != 0 {
                return self.keyboard != 0;
            }
            if self.navigation != o.navigation && requested.navigation != 0 {
                return self.navigation != 0;
            }
        }
        if self.screen_size() || o.screen_size() {
            let (mut my_delta, mut other_delta) = (0i32, 0i32);
            if requested.screen_width != 0 {
                my_delta += requested.screen_width as i32 - self.screen_width as i32;
                other_delta += requested.screen_width as i32 - o.screen_width as i32;
            }
            if requested.screen_height != 0 {
                my_delta += requested.screen_height as i32 - self.screen_height as i32;
                other_delta += requested.screen_height as i32 - o.screen_height as i32;
            }
            if my_delta != other_delta {
                return my_delta < other_delta;
            }
        }
        if self.version() || o.version() {
            if self.sdk_version != o.sdk_version && requested.sdk_version != 0 {
                return self.sdk_version > o.sdk_version;
            }
            if self.minor_version != o.minor_version && requested.minor_version != 0 {
                return self.minor_version != 0;
            }
        }
        false
    }

    /// Density preference: an exact match wins; otherwise prefer scaling a
    /// higher density down over scaling a lower one up, and among lower
    /// densities the closest. `anydpi` beats everything; unset counts as mdpi.
    fn is_density_better_than(&self, o: &Config, requested: &Config) -> bool {
        let medium = Self::DENSITY_MEDIUM as i32;
        let this = if self.density != 0 {
            self.density as i32
        } else {
            medium
        };
        let other = if o.density != 0 {
            o.density as i32
        } else {
            medium
        };
        if this == Self::DENSITY_ANY as i32 {
            return true;
        }
        if other == Self::DENSITY_ANY as i32 {
            return false;
        }
        let req = match requested.density {
            0 | Self::DENSITY_ANY => medium,
            d => d as i32,
        };
        let (h, l, i_am_bigger) = if other > this {
            (other, this, false)
        } else {
            (this, other, true)
        };
        if h == req {
            i_am_bigger
        } else if l >= req {
            !i_am_bigger
        } else {
            i_am_bigger
        }
    }
}

/// Index of the best of `candidates` for `device` among those that match it,
/// as `AssetManager2` picks a value: the first candidate wins ties.
#[cfg(test)]
fn select_best<'c>(
    device: &Config,
    candidates: impl IntoIterator<Item = &'c Config>,
) -> Option<usize> {
    let mut best: Option<(usize, &Config)> = None;
    for (i, c) in candidates.into_iter().enumerate() {
        if c.matches(device) && best.is_none_or(|(_, b)| c.is_better_than(b, device)) {
            best = Some((i, c));
        }
    }
    best.map(|(i, _)| i)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Parses qualifiers like `"en-rUS-sw600dp-night-hdpi-v21"` (the subset used here).
    fn q(s: &str) -> Config {
        let mut c = Config::default();
        for part in s.split('-').filter(|p| !p.is_empty()) {
            match part {
                "night" => c.ui_mode |= Config::UI_MODE_NIGHT_YES,
                "notnight" => c.ui_mode |= Config::UI_MODE_NIGHT_NO,
                "land" => c.orientation = Config::ORIENTATION_LAND,
                "port" => c.orientation = Config::ORIENTATION_PORT,
                "ldrtl" => c.screen_layout |= Config::LAYOUTDIR_RTL,
                "ldltr" => c.screen_layout |= Config::LAYOUTDIR_LTR,
                "large" => c.screen_layout |= Config::SCREENSIZE_LARGE,
                "normal" => c.screen_layout |= Config::SCREENSIZE_NORMAL,
                "watch" => c.ui_mode |= Config::UI_MODE_TYPE_WATCH,
                "ldpi" => c.density = Config::DENSITY_LOW,
                "mdpi" => c.density = Config::DENSITY_MEDIUM,
                "hdpi" => c.density = Config::DENSITY_HIGH,
                "xhdpi" => c.density = Config::DENSITY_XHIGH,
                "xxhdpi" => c.density = Config::DENSITY_XXHIGH,
                "xxxhdpi" => c.density = Config::DENSITY_XXXHIGH,
                "nodpi" => c.density = Config::DENSITY_NONE,
                "anydpi" => c.density = Config::DENSITY_ANY,
                p if p.starts_with("sw") => {
                    c.smallest_screen_width_dp = p[2..p.len() - 2].parse().unwrap()
                }
                p if p.starts_with('w') && p.ends_with("dp") => {
                    c.screen_width_dp = p[1..p.len() - 2].parse().unwrap()
                }
                p if p.starts_with('h') && p.ends_with("dp") => {
                    c.screen_height_dp = p[1..p.len() - 2].parse().unwrap()
                }
                p if p.starts_with('v') => c.sdk_version = p[1..].parse().unwrap(),
                p if p.starts_with('r') => c.country.copy_from_slice(&p.as_bytes()[1..3]),
                p if p.len() == 2 => c.language.copy_from_slice(p.as_bytes()),
                p => panic!("qualifier {p}"),
            }
        }
        c
    }

    fn device(locale: &str, rest: &str) -> Config {
        let mut c = q(rest);
        c.set_locale(locale);
        c
    }

    /// The qualifier string of the best candidate.
    fn best<'a>(dev: &Config, cands: &[&'a str]) -> Option<&'a str> {
        let configs: Vec<Config> = cands.iter().map(|s| q(s)).collect();
        select_best(dev, &configs).map(|i| cands[i])
    }

    #[test]
    fn density_prefers_exact_then_scaling_down() {
        let all = ["", "ldpi", "mdpi", "hdpi", "xhdpi", "xxhdpi"];
        assert_eq!(best(&device("", "xhdpi-v35"), &all), Some("xhdpi"));
        assert_eq!(best(&device("", "xxxhdpi-v35"), &all), Some("xxhdpi"));
        // tvdpi (213): scale hdpi down, not mdpi up.
        let mut tv = device("", "v35");
        tv.density = Config::DENSITY_TV;
        assert_eq!(best(&tv, &all), Some("hdpi"));
        // Only lower densities: the closest one.
        assert_eq!(
            best(&device("", "xxhdpi-v35"), &["", "ldpi", "hdpi"]),
            Some("hdpi")
        );
        // Unset density counts as mdpi, which beats ldpi on an mdpi device.
        assert_eq!(best(&device("", "mdpi-v35"), &["ldpi", ""]), Some(""));
        // anydpi beats everything; nodpi (0xffff) is treated as a very high density.
        assert_eq!(
            best(&device("", "hdpi-v35"), &["hdpi", "anydpi"]),
            Some("anydpi")
        );
        assert_eq!(
            best(&device("", "hdpi-v35"), &["mdpi", "nodpi"]),
            Some("nodpi")
        );
    }

    #[test]
    fn locale_fallback() {
        let cands = ["", "en", "en-rGB", "fr", "fr-rCA", "de"];
        assert_eq!(best(&device("fr-CA", "v35"), &cands), Some("fr-rCA"));
        assert_eq!(best(&device("fr-FR", "v35"), &cands), Some("fr"));
        assert_eq!(best(&device("ja-JP", "v35"), &cands), Some(""));
        assert_eq!(best(&device("en-GB", "v35"), &cands), Some("en-rGB"));
        // en-AU and en-GB share the parent en-001 (AOSP's parent-locale
        // tables), so en-GB is closer than en-US...
        assert_eq!(
            best(&device("en-AU", "v35"), &["en-rUS", "en-rGB"]),
            Some("en-rGB")
        );
        // ...but plain en, an ancestor of every English locale, is closer still.
        assert_eq!(best(&device("en-AU", "v35"), &cands), Some("en"));
        assert_eq!(best(&device("en-US", "v35"), &cands), Some("en"));
        // Another region with the same script still matches (since Android 7).
        assert_eq!(
            best(&device("de-AT", "v35"), &["de-rDE", ""]),
            Some("de-rDE")
        );
        // Different script: sr-Latn never matches a Cyrillic resource.
        assert_eq!(
            best(&device("sr-Latn-RS", "v35"), &["", "sr-rRS"]),
            Some("")
        );
        // Same script, different region: es-MX shares es-419 handling.
        assert_eq!(
            best(&device("es-MX", "v35"), &["es", "es-rUS", "es-rES"]),
            Some("es-rUS")
        );
        // tl and fil are the same language.
        assert_eq!(best(&device("fil-PH", "v35"), &["", "tl"]), Some("tl"));
    }

    #[test]
    fn locale_beats_lower_qualifiers() {
        assert_eq!(
            best(&device("de-DE", "night-v35"), &["night", "de"]),
            Some("de")
        );
    }

    #[test]
    fn night_mode() {
        let cands = ["", "night", "notnight"];
        assert_eq!(best(&device("", "night-v35"), &cands), Some("night"));
        assert_eq!(best(&device("", "notnight-v35"), &cands), Some("notnight"));
        assert_eq!(best(&device("", "notnight-v35"), &["", "night"]), Some(""));
        // A device with no night setting matches only unqualified resources.
        assert_eq!(best(&device("", "v35"), &["night"]), None);
    }

    #[test]
    fn sdk_version_qualifiers() {
        let cands = ["", "v21", "v26", "v31"];
        assert_eq!(best(&device("", "v35"), &cands), Some("v31"));
        assert_eq!(best(&device("", "v28"), &cands), Some("v26"));
        assert_eq!(best(&device("", "v19"), &cands), Some(""));
        assert_eq!(best(&device("", "v19"), &["v21"]), None);
    }

    #[test]
    fn screen_width_and_layout_direction() {
        let dev = device("", "sw411dp-w411dp-h891dp-port-ldltr-v35");
        assert_eq!(best(&dev, &["", "sw360dp", "sw600dp"]), Some("sw360dp"));
        assert_eq!(
            best(&dev, &["", "w320dp", "w400dp", "w500dp"]),
            Some("w400dp")
        );
        assert_eq!(best(&dev, &["", "land", "port"]), Some("port"));
        assert_eq!(best(&dev, &["", "ldrtl"]), Some(""));
        // Smallest width outranks orientation and density.
        assert_eq!(
            best(
                &device("", "sw600dp-land-hdpi-v35"),
                &["land-hdpi", "sw600dp"]
            ),
            Some("sw600dp")
        );
    }

    #[test]
    fn screen_size_any_counts_as_normal() {
        let dev = device("", "large-v35");
        assert_eq!(best(&dev, &["", "normal"]), Some("normal"));
        assert_eq!(best(&dev, &["normal", "large"]), Some("large"));
    }

    #[test]
    fn parse_short_and_long_configs() {
        let mut raw = vec![0u8; 64];
        raw[0] = 64;
        raw[8..10].copy_from_slice(b"fr");
        raw[14..16].copy_from_slice(&240u16.to_le_bytes());
        raw[24..26].copy_from_slice(&21u16.to_le_bytes());
        raw[30..32].copy_from_slice(&600u16.to_le_bytes());
        let c = Config::parse(&raw, 0).unwrap();
        assert_eq!(
            (
                c.language,
                c.density,
                c.sdk_version,
                c.smallest_screen_width_dp
            ),
            (*b"fr", 240, 21, 600)
        );
        // An old 28-byte config: later fields read as 0.
        raw[0] = 28;
        let c = Config::parse(&raw, 0).unwrap();
        assert_eq!((c.sdk_version, c.smallest_screen_width_dp), (21, 0));
        assert!(Config::parse(&raw[..20], 0).is_err());
        assert!(Config::parse(&raw[..3], 0).is_err());
    }
}
