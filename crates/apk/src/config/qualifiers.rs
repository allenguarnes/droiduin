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

//! Formats a [`Config`] as resource directory qualifiers (`en-rUS-sw600dp-hdpi-v21`),
//! the same text as `ResTable_config::toString` and `aapt2 dump`.

use std::fmt;

use super::Config;
use super::locale::unpack;

/// Writes qualifiers separated by `-`.
struct Parts<'a, 'b> {
    f: &'a mut fmt::Formatter<'b>,
    first: bool,
}

impl Parts<'_, '_> {
    fn put(&mut self, a: fmt::Arguments<'_>) -> fmt::Result {
        if !self.first {
            self.f.write_str("-")?;
        }
        self.first = false;
        self.f.write_fmt(a)
    }

    fn name(&mut self, s: &str) -> fmt::Result {
        self.put(format_args!("{s}"))
    }

    /// `names[v - 1]` for known values, otherwise `label=v`.
    fn pick(&mut self, v: u8, names: &[&str], label: &str) -> fmt::Result {
        match names.get((v as usize).wrapping_sub(1)) {
            Some(n) => self.name(n),
            None => self.put(format_args!("{label}={v}")),
        }
    }
}

fn ascii(b: &[u8]) -> &str {
    let n = b.iter().position(|&c| c == 0).unwrap_or(b.len());
    std::str::from_utf8(&b[..n]).unwrap_or("?")
}

impl Config {
    fn write_locale(&self, p: &mut Parts<'_, '_>) -> fmt::Result {
        if self.language[0] == 0 {
            return Ok(());
        }
        let (lang, n) = unpack(self.language, b'a');
        let lang = ascii(&lang[..n]);
        let (region, n) = unpack(self.country, b'0');
        let region = ascii(&region[..n]);
        let script_given = self.locale_script[0] != 0 && !self.locale_script_was_computed;
        if !script_given && self.locale_variant[0] == 0 && self.locale_numbering_system[0] == 0 {
            p.name(lang)?;
            return if region.is_empty() {
                Ok(())
            } else {
                p.put(format_args!("r{region}"))
            };
        }
        // Modified BCP-47: b+lang+Script+REGION+variant+u+nu+system.
        p.put(format_args!("b+{lang}"))?;
        if script_given {
            write!(p.f, "+{}", ascii(&self.locale_script))?;
        }
        if !region.is_empty() {
            write!(p.f, "+{region}")?;
        }
        if self.locale_variant[0] != 0 {
            write!(p.f, "+{}", ascii(&self.locale_variant))?;
        }
        if self.locale_numbering_system[0] != 0 {
            write!(p.f, "+u+nu+{}", ascii(&self.locale_numbering_system))?;
        }
        Ok(())
    }
}

impl fmt::Display for Config {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let p = &mut Parts { f, first: true };
        let c = self;
        if c.mcc != 0 {
            p.put(format_args!("mcc{}", c.mcc))?;
        }
        if c.mnc != 0 {
            p.put(format_args!("mnc{}", c.mnc))?;
        }
        c.write_locale(p)?;
        let gender = c.grammatical_inflection & Config::GRAMMATICAL_GENDER_MASK;
        if gender != 0 {
            p.pick(gender, &["neuter", "feminine", "masculine"], "gender")?;
        }
        let layout_dir = c.screen_layout & Config::MASK_LAYOUTDIR;
        if layout_dir != 0 {
            p.pick(layout_dir >> 6, &["ldltr", "ldrtl"], "layoutDir")?;
        }
        if c.smallest_screen_width_dp != 0 {
            p.put(format_args!("sw{}dp", c.smallest_screen_width_dp))?;
        }
        if c.screen_width_dp != 0 {
            p.put(format_args!("w{}dp", c.screen_width_dp))?;
        }
        if c.screen_height_dp != 0 {
            p.put(format_args!("h{}dp", c.screen_height_dp))?;
        }
        let size = c.screen_layout & Config::MASK_SCREENSIZE;
        if size != 0 {
            p.pick(
                size,
                &["small", "normal", "large", "xlarge"],
                "screenLayoutSize",
            )?;
        }
        let long = c.screen_layout & Config::MASK_SCREENLONG;
        if long != 0 {
            p.pick(long >> 4, &["notlong", "long"], "screenLayoutLong")?;
        }
        let round = c.screen_layout2 & Config::MASK_SCREENROUND;
        if round != 0 {
            p.pick(round, &["notround", "round"], "screenRound")?;
        }
        let wide = c.color_mode & Config::MASK_WIDE_COLOR_GAMUT;
        if wide != 0 {
            p.pick(wide, &["nowidecg", "widecg"], "wideColorGamut")?;
        }
        let hdr = c.color_mode & Config::MASK_HDR;
        if hdr != 0 {
            p.pick(hdr >> 2, &["lowdr", "highdr"], "hdr")?;
        }
        if c.orientation != 0 {
            p.pick(c.orientation, &["port", "land", "square"], "orientation")?;
        }
        let ui_type = c.ui_mode & Config::MASK_UI_MODE_TYPE;
        if ui_type != 0 {
            let names = [
                "normal",
                "desk",
                "car",
                "television",
                "appliance",
                "watch",
                "vrheadset",
            ];
            p.pick(ui_type, &names, "uiModeType")?;
        }
        let night = c.ui_mode & Config::MASK_UI_MODE_NIGHT;
        if night != 0 {
            p.pick(night >> 4, &["notnight", "night"], "uiModeNight")?;
        }
        match c.density {
            0 => {}
            Config::DENSITY_LOW => p.name("ldpi")?,
            Config::DENSITY_MEDIUM => p.name("mdpi")?,
            Config::DENSITY_TV => p.name("tvdpi")?,
            Config::DENSITY_HIGH => p.name("hdpi")?,
            Config::DENSITY_XHIGH => p.name("xhdpi")?,
            Config::DENSITY_XXHIGH => p.name("xxhdpi")?,
            Config::DENSITY_XXXHIGH => p.name("xxxhdpi")?,
            Config::DENSITY_NONE => p.name("nodpi")?,
            Config::DENSITY_ANY => p.name("anydpi")?,
            d => p.put(format_args!("{d}dpi"))?,
        }
        if c.touchscreen != 0 {
            p.pick(
                c.touchscreen,
                &["notouch", "stylus", "finger"],
                "touchscreen",
            )?;
        }
        let keys_hidden = c.input_flags & Config::MASK_KEYSHIDDEN;
        if keys_hidden != 0 {
            p.pick(
                keys_hidden,
                &["keysexposed", "keyshidden", "keyssoft"],
                "keysHidden",
            )?;
        }
        if c.keyboard != 0 {
            p.pick(c.keyboard, &["nokeys", "qwerty", "12key"], "keyboard")?;
        }
        let nav_hidden = c.input_flags & Config::MASK_NAVHIDDEN;
        if nav_hidden != 0 {
            p.pick(
                nav_hidden >> 2,
                &["navexposed", "navhidden"],
                "inputFlagsNavHidden",
            )?;
        }
        if c.navigation != 0 {
            p.pick(
                c.navigation,
                &["nonav", "dpad", "trackball", "wheel"],
                "navigation",
            )?;
        }
        if c.screen_size() {
            p.put(format_args!("{}x{}", c.screen_width, c.screen_height))?;
        }
        if c.version() {
            p.put(format_args!("v{}", c.sdk_version))?;
            if c.minor_version != 0 {
                write!(p.f, ".{}", c.minor_version)?;
            }
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_like_aapt2() {
        let mut c = Config::default();
        assert_eq!(c.to_string(), "");
        c.set_locale("en-US");
        c.locale_script_was_computed = true;
        c.smallest_screen_width_dp = 600;
        c.ui_mode = Config::UI_MODE_TYPE_WATCH | Config::UI_MODE_NIGHT_YES;
        c.screen_layout2 = Config::SCREENROUND_YES;
        c.density = Config::DENSITY_XHIGH;
        c.sdk_version = 21;
        assert_eq!(c.to_string(), "en-rUS-sw600dp-round-watch-night-xhdpi-v21");
        let mut b = Config::default();
        b.set_locale("sr-Latn");
        assert_eq!(b.to_string(), "b+sr+Latn");
        b.mcc = 310;
        b.density = 110;
        assert_eq!(b.to_string(), "mcc310-b+sr+Latn-110dpi");
    }
}
