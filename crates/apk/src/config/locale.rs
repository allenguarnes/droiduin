// Copyright (C) 2016 The Android Open Source Project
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

// Derived from AOSP frameworks/base/libs/androidfw/LocaleData.cpp and
// ResourceTypes.cpp @ android-15.0.0_r36

//! Locale matching: script inference, parent-locale distance, and the locale
//! steps of `ResTable_config::match` / `isBetterThan`. Locales are packed as
//! `language << 16 | region` (each two bytes, as stored in `ResTable_config`).

use super::Config;
use super::locale_data::{
    LIKELY_SCRIPTS, MAX_PARENT_DEPTH, REPRESENTATIVE_LOCALES, SCRIPT_CODES, SCRIPT_PARENTS,
};

const ENGLISH: [u8; 2] = *b"en";
const UNITED_STATES: [u8; 2] = *b"US";
/// "fil", packed.
const FILIPINO: [u8; 2] = [0xad, 0x05];
const TAGALOG: [u8; 2] = *b"tl";
const LATIN: [u8; 4] = *b"Latn";

const PACKED_ROOT: u32 = 0;
const US_SPANISH: u32 = 0x6573_5553; // es-US
const MEXICAN_SPANISH: u32 = 0x6573_4d58; // es-MX
const LATIN_AMERICAN_SPANISH: u32 = 0x6573_a424; // es-419
const ENGLISH_STOP_LIST: [u32; 2] = [0x656e_0000, 0x656e_8400]; // en, en-001

fn langs_equivalent(a: [u8; 2], b: [u8; 2]) -> bool {
    a == b || (a == TAGALOG && b == FILIPINO) || (a == FILIPINO && b == TAGALOG)
}

fn pack_locale(language: [u8; 2], region: [u8; 2]) -> u32 {
    u32::from_be_bytes([language[0], language[1], region[0], region[1]])
}

fn drop_region(packed: u32) -> u32 {
    packed & 0xffff_0000
}

fn has_region(packed: u32) -> bool {
    packed & 0xffff != 0
}

/// The likely script of a language (and region), or zeros when unknown.
pub(super) fn compute_script(language: [u8; 2], region: [u8; 2]) -> [u8; 4] {
    if language[0] == 0 {
        return [0; 4];
    }
    let find = |key| LIKELY_SCRIPTS.binary_search_by_key(&key, |&(k, _)| k).ok();
    let key = pack_locale(language, region);
    let hit = find(key).or_else(|| {
        if region[0] != 0 {
            find(drop_region(key))
        } else {
            None
        }
    });
    hit.map_or([0; 4], |i| SCRIPT_CODES[LIKELY_SCRIPTS[i].1 as usize])
}

fn find_parent(packed: u32, script: [u8; 4]) -> u32 {
    if !has_region(packed) {
        return PACKED_ROOT;
    }
    if let Some((_, map)) = SCRIPT_PARENTS.iter().find(|(s, _)| *s == script)
        && let Ok(i) = map.binary_search_by_key(&packed, |&(k, _)| k)
    {
        return map[i].1;
    }
    drop_region(packed)
}

/// Walks `packed` and its ancestors (at most `MAX_PARENT_DEPTH + 1`) into `out`
/// until one is in `stop_list`. Returns the count walked and the stop index.
fn find_ancestors(
    out: &mut [u32; MAX_PARENT_DEPTH + 1],
    packed: u32,
    script: [u8; 4],
    stop_list: &[u32],
) -> (usize, Option<usize>) {
    let mut ancestor = packed;
    let mut count = 0;
    while count < out.len() {
        out[count] = ancestor;
        count += 1;
        if let Some(i) = stop_list.iter().position(|&s| s == ancestor) {
            return (count, Some(i));
        }
        ancestor = find_parent(ancestor, script);
        if ancestor == PACKED_ROOT {
            break;
        }
    }
    (count, None)
}

fn find_distance(supported: u32, script: [u8; 4], request_ancestors: &[u32]) -> isize {
    let mut scratch = [0; MAX_PARENT_DEPTH + 1];
    let (count, index) = find_ancestors(&mut scratch, supported, script, request_ancestors);
    count as isize + index.map_or(-1, |i| i as isize) - 1
}

fn is_representative(language_and_region: u32, script: [u8; 4]) -> bool {
    let key = (language_and_region as u64) << 32 | u32::from_be_bytes(script) as u64;
    REPRESENTATIVE_LOCALES.binary_search(&key).is_ok()
}

/// Which of two regions better serves the requested locale: positive when
/// `left` does, negative when `right` does (`localeDataCompareRegions`).
fn compare_regions(
    left: [u8; 2],
    right: [u8; 2],
    req_language: [u8; 2],
    req_script: [u8; 4],
    req_region: [u8; 2],
) -> i64 {
    if left == right {
        return 0;
    }
    let mut l = pack_locale(req_language, left);
    let mut r = pack_locale(req_language, right);
    let request = pack_locale(req_language, req_region);
    let special = |p| p == US_SPANISH || p == MEXICAN_SPANISH;
    let (l_special, r_special) = (special(l), special(r));
    if l_special && !r_special && r != LATIN_AMERICAN_SPANISH {
        l = LATIN_AMERICAN_SPANISH;
    } else if r_special && !l_special && l != LATIN_AMERICAN_SPANISH {
        r = LATIN_AMERICAN_SPANISH;
    }
    let mut ancestors = [0; MAX_PARENT_DEPTH + 1];
    let (count, index) = find_ancestors(&mut ancestors, request, req_script, &[l, r]);
    match index {
        Some(0) => return 1,
        Some(_) => return -1,
        None => {}
    }
    let ancestors = &ancestors[..count];
    let l_distance = find_distance(l, req_script, ancestors);
    let r_distance = find_distance(r, req_script, ancestors);
    if l_distance != r_distance {
        return (r_distance - l_distance) as i64;
    }
    let (l_rep, r_rep) = (
        is_representative(l, req_script),
        is_representative(r, req_script),
    );
    if l_rep != r_rep {
        return l_rep as i64 - r_rep as i64;
    }
    r as i64 - l as i64
}

fn is_close_to_us_english(region: [u8; 2]) -> bool {
    let mut scratch = [0; MAX_PARENT_DEPTH + 1];
    let (_, index) = find_ancestors(
        &mut scratch,
        pack_locale(ENGLISH, region),
        LATIN,
        &ENGLISH_STOP_LIST,
    );
    index == Some(0)
}

/// Packs a 2- or 3-letter language (`base` b'a') or region (`base` b'0').
fn pack(code: &[u8], base: u8) -> [u8; 2] {
    match *code {
        [a, b] => [a, b],
        [a, b, c] => {
            let (first, second, third) = (
                a.wrapping_sub(base) & 0x7f,
                b.wrapping_sub(base) & 0x7f,
                c.wrapping_sub(base) & 0x7f,
            );
            [0x80 | (third << 2) | (second >> 3), (second << 5) | first]
        }
        _ => [0; 2],
    }
}

/// Unpacks a language or region into ASCII; returns the buffer and length.
pub(super) fn unpack(code: [u8; 2], base: u8) -> ([u8; 3], usize) {
    if code[0] & 0x80 != 0 {
        let first = code[1] & 0x1f;
        let second = ((code[1] & 0xe0) >> 5) + ((code[0] & 0x03) << 3);
        let third = (code[0] & 0x7c) >> 2;
        ([first + base, second + base, third + base], 3)
    } else if code[0] != 0 {
        ([code[0], code[1], 0], 2)
    } else {
        ([0; 3], 0)
    }
}

impl Config {
    /// The locale step of `match`.
    pub(super) fn locale_matches(&self, settings: &Config) -> bool {
        if !langs_equivalent(self.language, settings.language) {
            return false;
        }
        // Without a requested script, fall back to requiring equal regions.
        let script = if settings.locale_script[0] == 0 {
            None
        } else if self.locale_script[0] == 0 && !self.locale_script_was_computed {
            Some(compute_script(self.language, self.country)).filter(|s| s[0] != 0)
        } else {
            Some(self.locale_script)
        };
        match script {
            Some(s) => s == settings.locale_script,
            None => self.country[0] == 0 || self.country == settings.country,
        }
    }

    /// `isLocaleBetterThan`: language, then region distance, variant, and
    /// numbering system.
    pub(super) fn is_locale_better_than(&self, o: &Config, req: &Config) -> bool {
        if !req.locale() || (!self.locale() && !o.locale()) {
            return false;
        }
        if !langs_equivalent(self.language, o.language) {
            // One side has no language. For English requests, the default
            // (no-language) resources are assumed to be US English.
            if req.language == ENGLISH {
                if req.country == UNITED_STATES {
                    return if self.language[0] != 0 {
                        self.country[0] == 0 || self.country == UNITED_STATES
                    } else {
                        !(o.country[0] == 0 || o.country == UNITED_STATES)
                    };
                } else if is_close_to_us_english(req.country) {
                    return if self.language[0] != 0 {
                        is_close_to_us_english(self.country)
                    } else {
                        !is_close_to_us_english(o.country)
                    };
                }
            }
            return self.language[0] != 0;
        }
        let regions = compare_regions(
            self.country,
            o.country,
            req.language,
            req.locale_script,
            req.country,
        );
        if regions != 0 {
            return regions > 0;
        }
        let variant = self.locale_variant == req.locale_variant;
        if variant != (o.locale_variant == req.locale_variant) {
            return variant;
        }
        let numsys = self.locale_numbering_system == req.locale_numbering_system;
        if numsys != (o.locale_numbering_system == req.locale_numbering_system) {
            return numsys;
        }
        self.language == req.language && o.language != req.language
    }

    /// Sets the locale from a BCP-47 tag such as `en-US`, `sr-Latn-RS`, or
    /// `ar-EG-u-nu-latn` (`setBcp47Locale`). Unset scripts are inferred.
    pub fn set_locale(&mut self, tag: &str) {
        self.language = [0; 2];
        self.country = [0; 2];
        self.locale_script = [0; 4];
        self.locale_variant = [0; 8];
        self.locale_numbering_system = [0; 8];
        let mut parts = tag.split(['-', '_']);
        while let Some(part) = parts.next() {
            let p = part.as_bytes();
            match p.len() {
                1 if p[0].eq_ignore_ascii_case(&b'u') => {
                    // Unicode extension: only the numbering system is kept.
                    while let Some(key) = parts.next() {
                        if key.eq_ignore_ascii_case("nu")
                            && let Some(v) = parts.next().filter(|v| (3..=8).contains(&v.len()))
                        {
                            for (d, s) in self.locale_numbering_system.iter_mut().zip(v.bytes()) {
                                *d = s.to_ascii_lowercase();
                            }
                        }
                    }
                }
                2 | 3 if self.language[0] == 0 => {
                    let mut buf = [0; 3];
                    buf[..p.len()].copy_from_slice(p);
                    buf.make_ascii_lowercase();
                    self.language = pack(&buf[..p.len()], b'a');
                }
                2 | 3 => {
                    let mut buf = [0; 3];
                    buf[..p.len()].copy_from_slice(p);
                    buf.make_ascii_uppercase();
                    self.country = pack(&buf[..p.len()], b'0');
                }
                4 if !p[0].is_ascii_digit() => {
                    for (i, (d, s)) in self.locale_script.iter_mut().zip(p).enumerate() {
                        *d = if i == 0 {
                            s.to_ascii_uppercase()
                        } else {
                            s.to_ascii_lowercase()
                        };
                    }
                }
                4..=8 => {
                    for (d, s) in self.locale_variant.iter_mut().zip(p) {
                        *d = s.to_ascii_lowercase();
                    }
                }
                _ => break,
            }
        }
        self.locale_script_was_computed = self.locale_script[0] == 0;
        if self.locale_script_was_computed {
            self.locale_script = compute_script(self.language, self.country);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn packing_round_trips() {
        assert_eq!(pack(b"fil", b'a'), FILIPINO);
        assert_eq!(unpack(FILIPINO, b'a'), (*b"fil", 3));
        let r419 = pack(b"419", b'0');
        assert_eq!(unpack(r419, b'0'), (*b"419", 3));
        assert_eq!(pack_locale(*b"es", r419), LATIN_AMERICAN_SPANISH);
    }

    #[test]
    fn likely_scripts() {
        assert_eq!(compute_script(*b"en", *b"US"), *b"Latn");
        assert_eq!(compute_script(*b"sr", *b"RS"), *b"Cyrl");
        assert_eq!(compute_script(*b"zh", *b"TW"), *b"Hant");
        assert_eq!(compute_script(*b"zh", [0; 2]), *b"Hans");
        assert_eq!(compute_script([0; 2], [0; 2]), [0; 4]);
    }

    #[test]
    fn bcp47_parsing() {
        let mut c = Config::default();
        c.set_locale("sr-Latn-RS");
        assert_eq!(
            (
                c.language,
                c.country,
                c.locale_script,
                c.locale_script_was_computed
            ),
            (*b"sr", *b"RS", *b"Latn", false)
        );
        c.set_locale("ar-EG-u-nu-latn");
        assert_eq!(&c.locale_numbering_system[..4], b"latn");
        assert!(c.locale_script_was_computed);
        c.set_locale("ca-ES-valencia");
        assert_eq!(&c.locale_variant[..8], b"valencia");
    }

    #[test]
    fn close_to_us_english() {
        assert!(is_close_to_us_english(*b"US"));
        assert!(is_close_to_us_english(*b"PR"));
        assert!(!is_close_to_us_english(*b"GB"));
        assert!(!is_close_to_us_english(*b"AU"));
    }
}
