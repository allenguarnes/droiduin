/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/minikin/rust/hyphenator.rs, libs/minikin/HyphenatorMap.cpp and
// libs/minikin/LineBreakerUtil.cpp (hyphenate), and frameworks/base/core/jni/
// android_text_Hyphenator.cpp (the locales and their minimum prefix and suffix)
// @ android-15.0.0_r36

//! Minikin's hyphenator: Knuth-Liang patterns compiled to minikin's `.hyb` format (a trie over
//! alphabet codes, see `Header`), read from the bundled `hyphen-data` directory beside the
//! fonts (`framework/fonts/build.sh`, Android's `/system/usr/hyphen-data`), plus the rules
//! that need no patterns: breaks after hard hyphens and soft hyphens, Catalan "l·l", Polish
//! and Slovenian repeated hyphens, Arabic joiners. [`for_locale`] picks the hyphenator as
//! minikin's `HyphenatorMap` does (exact locale, then fewer subtags, then the script; a soft
//! hyphen-only one when none matches); pattern files are read on first use.

use std::cmp;
use std::sync::OnceLock;

use super::icu;
use super::word_breaker::LocaleKey;

const CHAR_SOFT_HYPHEN: u16 = 0x00AD;
const CHAR_MIDDLE_DOT: u16 = 0x00B7;
const CHAR_HYPHEN_MINUS: u16 = 0x002D;
const CHAR_HYPHEN: u16 = 0x2010;
const CHAR_NBSP: u16 = 0x00A0;

// ICU UJoiningType values.
const U_JT_NON_JOINING: u8 = 0;
const U_JT_JOIN_CAUSING: u8 = 1;
const U_JT_DUAL_JOINING: u8 = 2;
const U_JT_LEFT_JOINING: u8 = 3;
const U_JT_RIGHT_JOINING: u8 = 4;
const U_JT_TRANSPARENT: u8 = 5;

/// Minikin's `HyphenationType`; the values are the ones `Hyphenator.h` and the Java
/// `StaticLayout` side use.
#[repr(u8)]
#[derive(PartialEq, Eq, Copy, Clone, Debug)]
pub(crate) enum HyphenationType {
    /// Do not break.
    DontBreak = 0,
    /// Break the line and insert a normal hyphen.
    BreakAndInsertHyphen = 1,
    /// Break the line and insert an Armenian hyphen (U+058A).
    BreakAndInsertArmenianHyphen = 2,
    /// Break the line and insert a Canadian Syllabics hyphen (U+1400).
    BreakAndInsertUcasHyphen = 4,
    /// Break the line, but don't insert a hyphen (there is one already, or the script uses
    /// none).
    BreakAndDontInsertHyphen = 5,
    /// Break and replace the last code unit with a hyphen (Catalan "l·l" as "l-/l").
    BreakAndReplaceWithHyphen = 6,
    /// Break, and repeat the hyphen (the last character) at the start of the next line
    /// (Polish, Slovenian).
    BreakAndInsertHyphenAtNextLine = 7,
    /// Break, insert a ZWJ and a hyphen on the first line and a ZWJ on the next (Arabic).
    BreakAndInsertHyphenAndZwj = 8,
}

#[derive(PartialEq, Eq, Copy, Clone)]
enum HyphenationLocale {
    Other,
    Catalan,
    Polish,
    Slovenian,
    Portuguese,
}

const MAX_HYPHEN_SIZE: u32 = 64;

/// Very long words trigger O(n^2) behavior in hyphenation, so minikin does not hyphenate
/// words longer than this (code units).
const LONGEST_HYPHENATED_WORD: usize = 45;

/// Little-endian reader over a `.hyb` file.
#[derive(Clone, Copy)]
struct HyphenationData<'a> {
    bytes: &'a [u8],
}

impl<'a> HyphenationData<'a> {
    fn read_u32(&self, offset: u32) -> u32 {
        let o = offset as usize;
        self.bytes
            .get(o..o + 4)
            .map_or(0, |x| u32::from_le_bytes(x.try_into().unwrap_or([0; 4])))
    }
}

/// The file header: magic, version, then the offsets of the alphabet table, the trie and the
/// patterns, then the file size (u32 each).
struct Header<'a> {
    data: HyphenationData<'a>,
}

impl<'a> Header<'a> {
    fn alphabet_table(&self) -> Option<Alphabet<'a>> {
        let bytes = self.read_offset_and_slice(8)?;
        let data = HyphenationData { bytes };
        match data.read_u32(0) {
            // Version 0: a direct table from min to max code point.
            0 => Some(Alphabet::Table0 {
                min_codepoint: data.read_u32(4),
                max_codepoint: data.read_u32(8),
                data,
            }),
            // Version 1: sorted (code point << 11 | code) entries.
            1 => Some(Alphabet::Table1 {
                num_entries: data.read_u32(4),
                data,
            }),
            _ => None,
        }
    }

    fn trie_table(&self) -> Option<Trie<'a>> {
        Some(Trie {
            data: HyphenationData {
                bytes: self.read_offset_and_slice(12)?,
            },
        })
    }

    fn pattern_table(&self) -> Option<Pattern<'a>> {
        let data = HyphenationData {
            bytes: self.read_offset_and_slice(16)?,
        };
        Some(Pattern {
            pattern_offset: data.read_u32(8),
            data,
        })
    }

    fn read_offset_and_slice(&self, offset: u32) -> Option<&'a [u8]> {
        let offset = self.data.read_u32(offset) as usize;
        self.data.bytes.get(offset..)
    }
}

/// Maps code units to the internal alphabet codes.
enum Alphabet<'a> {
    Table0 {
        data: HyphenationData<'a>,
        min_codepoint: u32,
        max_codepoint: u32,
    },
    Table1 {
        data: HyphenationData<'a>,
        num_entries: u32,
    },
}

impl Alphabet<'_> {
    fn get_at(&self, c: u32) -> Option<u16> {
        match *self {
            Alphabet::Table0 {
                data,
                min_codepoint,
                max_codepoint,
            } => {
                if c < min_codepoint || c >= max_codepoint {
                    return None;
                }
                let code = *data.bytes.get((c - min_codepoint) as usize + 12)? as u16;
                (code != 0).then_some(code)
            }
            Alphabet::Table1 { data, num_entries } => {
                // Lower bound of c << 11 among the entries.
                let value = c << 11;
                let (mut b, mut e) = (0, num_entries);
                while b != e {
                    let m = b + (e - b) / 2;
                    if data.read_u32(8 + m * 4) >= value {
                        e = m;
                    } else {
                        b = m + 1;
                    }
                }
                if b == num_entries {
                    return None;
                }
                let entry = data.read_u32(8 + b * 4);
                (entry >> 11 == c).then_some((entry & 0x7ff) as u16)
            }
        }
    }

    /// Alphabet codes of `word` into `codes` (with 0 for the word start and end), and the
    /// hyphenation type from the first character's script; `DontBreak` if a code unit is not
    /// in the alphabet.
    fn lookup(&self, codes: &mut [u16; MAX_HYPHEN_SIZE as usize], word: &[u16]) -> HyphenationType {
        let mut result = HyphenationType::BreakAndInsertHyphen;
        codes[0] = 0; // word start
        for (i, &u) in word.iter().enumerate() {
            let c = u as u32;
            match self.get_at(c) {
                Some(code) => codes[i + 1] = code,
                None => return HyphenationType::DontBreak,
            }
            if result == HyphenationType::BreakAndInsertHyphen {
                result = type_for_script(c);
            }
        }
        codes[word.len() + 1] = 0; // word termination
        result
    }
}

/// The trie: entries are `pattern index | next node | alphabet code` packed per the header's
/// masks and shifts.
struct Trie<'a> {
    data: HyphenationData<'a>,
}

impl Trie<'_> {
    fn get_at(&self, offset: u32) -> u32 {
        self.data.read_u32(24 + offset * 4)
    }
    fn char_mask(&self) -> u32 {
        self.data.read_u32(4)
    }
    fn link_shift(&self) -> u32 {
        self.data.read_u32(8)
    }
    fn link_mask(&self) -> u32 {
        self.data.read_u32(12)
    }
    fn pattern_shift(&self) -> u32 {
        self.data.read_u32(16)
    }
}

/// The patterns: entries of `length << 26 | shift << 20 | offset` into the value payload.
struct Pattern<'a> {
    data: HyphenationData<'a>,
    pattern_offset: u32,
}

impl Pattern<'_> {
    fn entry_at(&self, index: u32) -> u32 {
        self.data.read_u32(16 + index * 4)
    }

    fn value_at(&self, entry: u32, offset: u32) -> u8 {
        self.data
            .bytes
            .get((self.pattern_offset + (entry & 0xfffff) + offset) as usize)
            .copied()
            .unwrap_or(0)
    }
}

/// One locale's hyphenator: its patterns (empty for the soft hyphen-only ones) and the
/// shortest word start and end it leaves unbroken.
pub(crate) struct Hyphenator {
    data: &'static [u8],
    min_prefix: u32,
    min_suffix: u32,
    locale: HyphenationLocale,
}

impl Hyphenator {
    fn new(data: &'static [u8], min_prefix: u32, min_suffix: u32, locale: &str) -> Self {
        Self {
            data,
            min_prefix,
            min_suffix,
            locale: match locale {
                "pl" => HyphenationLocale::Polish,
                "ca" => HyphenationLocale::Catalan,
                "sl" => HyphenationLocale::Slovenian,
                "pt" => HyphenationLocale::Portuguese,
                _ => HyphenationLocale::Other,
            },
        }
    }

    /// Minikin's `hyphenate(U16StringPiece, Hyphenator)`: the hyphenation type at each code
    /// unit of `text` (a break before that unit), hyphenating each run of non-NBSP units as a
    /// word, words longer than 45 units not at all. `out` is cleared and filled.
    pub(crate) fn hyphenate_text(&self, text: &[u16], out: &mut Vec<HyphenationType>) {
        out.clear();
        out.resize(text.len(), HyphenationType::DontBreak);
        for (start, word) in nbsp_words(text) {
            if word.len() <= LONGEST_HYPHENATED_WORD {
                self.hyphenate(word, &mut out[start..start + word.len()]);
            }
        }
    }

    /// The hyphenation of one word into `out` (its length).
    fn hyphenate(&self, word: &[u16], out: &mut [HyphenationType]) {
        let len = word.len() as u32;
        let padded_len = len + 2;
        if !self.data.is_empty()
            && len >= self.min_prefix + self.min_suffix
            && padded_len <= MAX_HYPHEN_SIZE
        {
            let header = Header {
                data: HyphenationData { bytes: self.data },
            };
            let mut codes = [0u16; MAX_HYPHEN_SIZE as usize];
            let hyphen_value = header
                .alphabet_table()
                .map_or(HyphenationType::DontBreak, |a| a.lookup(&mut codes, word));
            if hyphen_value != HyphenationType::DontBreak {
                self.hyphenate_from_codes(&header, &codes, padded_len, hyphen_value, word, out);
                return;
            }
            // TODO (as minikin): NFC normalization, non-BMP characters.
        }
        // Always reached for words with a hyphen or soft hyphen: the alphabets have neither.
        self.hyphenate_with_no_pattern(word, out);
    }

    /// Breaks after hard and soft hyphens, and the Catalan "l·l" rule.
    fn hyphenate_with_no_pattern(&self, word: &[u16], out: &mut [HyphenationType]) {
        let word_len = word.len();
        if word_len == 0 {
            return;
        }
        out[0] = HyphenationType::DontBreak;
        for i in 1..word_len {
            let prev_char = word[i - 1];
            out[i] = if i > 1 && is_line_breaking_hyphen(prev_char) {
                if (prev_char == CHAR_HYPHEN_MINUS || prev_char == CHAR_HYPHEN)
                    && matches!(
                        self.locale,
                        HyphenationLocale::Polish | HyphenationLocale::Slovenian
                    )
                    && script_of(word[i]) == *b"Latn"
                {
                    // In Polish and Slovenian, hyphens get repeated at the next line. To be
                    // safe, only if the next character is Latin.
                    HyphenationType::BreakAndInsertHyphenAtNextLine
                } else {
                    HyphenationType::BreakAndDontInsertHyphen
                }
            } else if i > 1 && prev_char == CHAR_SOFT_HYPHEN {
                // Break after soft hyphens, but only if they don't start the word (a soft
                // hyphen starting the word doesn't give any useful break opportunities). The
                // type of the break is based on the script of the character we break on.
                if script_of(word[i]) == *b"Arab" {
                    // For Arabic, look and see if the characters around the soft hyphen
                    // actually join. If they don't, just insert a normal hyphen.
                    type_for_arabic(word, i)
                } else {
                    type_for_script(word[i] as u32)
                }
            } else if prev_char == CHAR_MIDDLE_DOT
                && (self.min_prefix as usize) < i
                && i <= word_len - self.min_suffix as usize
                && ((word[i - 2] == b'l' as u16 && word[i] == b'l' as u16)
                    || (word[i - 2] == b'L' as u16 && word[i] == b'L' as u16))
                && self.locale == HyphenationLocale::Catalan
            {
                // In Catalan, "l·l" breaks as "l-" on the first line and "l" on the next.
                HyphenationType::BreakAndReplaceWithHyphen
            } else {
                HyphenationType::DontBreak
            };
        }
    }

    /// Liang's algorithm over the trie: the maximum pattern value between each pair of
    /// characters, odd values breaking.
    fn hyphenate_from_codes(
        &self,
        header: &Header,
        codes: &[u16; MAX_HYPHEN_SIZE as usize],
        len: u32,
        hyphen_value: HyphenationType,
        word: &[u16],
        out: &mut [HyphenationType],
    ) {
        let (Some(trie), Some(pattern)) = (header.trie_table(), header.pattern_table()) else {
            return;
        };
        let char_mask = trie.char_mask();
        let link_shift = trie.link_shift();
        let link_mask = trie.link_mask();
        let pattern_shift = trie.pattern_shift();
        let max_offset = len - self.min_suffix - 1;
        // Pattern values, max-combined; one per code unit of the word.
        let mut values = [0u8; MAX_HYPHEN_SIZE as usize];

        for i in 0..(len - 1) {
            let mut node: u32 = 0; // index into the trie
            for j in i..len {
                let c: u32 = codes[j as usize].into();
                let entry = trie.get_at(node + c);
                if (entry & char_mask) == c {
                    node = (entry & link_mask) >> link_shift;
                } else {
                    break;
                }
                let pat_ix = trie.get_at(node) >> pattern_shift;
                // The pattern for the substring (i..j) just matched: length, shift (trailing
                // zeros) and offset into the value pool, combined point-wise by max.
                if pat_ix != 0 {
                    let entry = pattern.entry_at(pat_ix);
                    let pat_len = entry >> 26;
                    let pat_shift = (entry >> 20) & 0x3f;
                    let Some(offset) = (j + 1).checked_sub(pat_len + pat_shift) else {
                        continue; // malformed
                    };
                    // offset is the index within the word that lines up with the pattern
                    // start.
                    let start = self.min_prefix.saturating_sub(offset);
                    if offset > max_offset {
                        continue;
                    }
                    let end = cmp::min(pat_len, max_offset - offset);
                    for k in start..end {
                        let v = &mut values[(offset + k) as usize];
                        *v = cmp::max(*v, pattern.value_at(entry, k));
                    }
                }
            }
        }

        // Values outside [min_prefix, len - min_suffix] stay 0: DontBreak.
        for i in self.min_prefix as usize..max_offset as usize {
            if values[i] & 1 == 0 {
                out[i] = HyphenationType::DontBreak;
                continue;
            }
            if i == 0 || !is_line_breaking_hyphen(word[i - 1]) {
                out[i] = hyphen_value;
                continue;
            }
            if self.locale == HyphenationLocale::Portuguese {
                // In Portuguese, prefer to break before the hyphen: the next line starts with
                // the hyphen.
                out[i - 1] = HyphenationType::BreakAndDontInsertHyphen;
                out[i] = HyphenationType::DontBreak;
            } else {
                // A hyphen just before: break after it, without inserting one.
                out[i - 1] = HyphenationType::DontBreak;
                out[i] = HyphenationType::BreakAndDontInsertHyphen;
            }
        }
    }
}

/// The runs of `text` between no-break spaces: (start, word).
fn nbsp_words(text: &[u16]) -> impl Iterator<Item = (usize, &[u16])> {
    let mut start = 0;
    text.split(|&u| u == CHAR_NBSP).map(move |w| {
        let s = start;
        start += w.len() + 1;
        (s, w)
    })
}

/// Like U+2010 HYPHEN in line breaking and usage: a line may break after it, but words
/// containing it are not hyphenated by patterns. Minikin's curated set of the Unicode BA and
/// HY line break classes.
pub(crate) fn is_line_breaking_hyphen(c: u16) -> bool {
    matches!(
        c,
        0x002D // HYPHEN-MINUS
            | 0x058A // ARMENIAN HYPHEN
            | 0x05BE // HEBREW PUNCTUATION MAQAF
            | 0x1400 // CANADIAN SYLLABICS HYPHEN
            | 0x2010 // HYPHEN
            | 0x2013 // EN DASH
            | 0x2027 // HYPHENATION POINT
            | 0x2E17 // DOUBLE OBLIQUE HYPHEN
            | 0x2E40 // DOUBLE HYPHEN
    )
}

fn script_of(u: u16) -> [u8; 4] {
    char::from_u32(u as u32).map_or(*b"Zzzz", icu::script)
}

fn joining(u: u16) -> u8 {
    char::from_u32(u as u32).map_or(U_JT_NON_JOINING, icu::joining_type)
}

/// In Arabic the letter forms must not change: inside a joining context, ZWJs keep them.
fn type_for_arabic(word: &[u16], location: usize) -> HyphenationType {
    let mut i = location;
    let mut join_type = U_JT_NON_JOINING;
    while i < word.len() {
        join_type = joining(word[i]);
        if join_type != U_JT_TRANSPARENT {
            break;
        }
        i += 1;
    }
    if matches!(
        join_type,
        U_JT_DUAL_JOINING | U_JT_RIGHT_JOINING | U_JT_JOIN_CAUSING
    ) {
        // The next character may join the last one; see if the last one is of the right
        // type.
        join_type = U_JT_NON_JOINING;
        if i >= 2 {
            let mut i = location - 2; // skip the soft hyphen
            loop {
                join_type = joining(word[i]);
                if join_type != U_JT_TRANSPARENT || i == 0 {
                    break;
                }
                i -= 1;
            }
        }
        if matches!(
            join_type,
            U_JT_DUAL_JOINING | U_JT_LEFT_JOINING | U_JT_JOIN_CAUSING
        ) {
            return HyphenationType::BreakAndInsertHyphenAndZwj;
        }
    }
    HyphenationType::BreakAndInsertHyphen
}

fn type_for_script(code_point: u32) -> HyphenationType {
    match char::from_u32(code_point).map(icu::script).as_ref() {
        Some(b"Knda" | b"Mlym" | b"Taml" | b"Telu") => HyphenationType::BreakAndDontInsertHyphen,
        Some(b"Armn") => HyphenationType::BreakAndInsertArmenianHyphen,
        Some(b"Cans") => HyphenationType::BreakAndInsertUcasHyphen,
        _ => HyphenationType::BreakAndInsertHyphen,
    }
}

/// The hyphenators AOSP registers (android_text_Hyphenator.cpp `init`): locale, then minimum
/// prefix and suffix. Their pattern files are `hyph-<locale lowercase>.hyb`.
const INDIC: (u32, u32) = (2, 2);
const REGISTERED: &[(&str, (u32, u32))] = &[
    ("af", (1, 1)),
    ("am", (1, 1)),
    ("as", INDIC),
    ("be", (2, 2)),
    ("bg", (2, 2)),
    ("bn", INDIC),
    ("cs", (2, 2)),
    ("cu", (1, 2)),
    ("cy", (2, 3)),
    ("da", (2, 2)),
    ("de-1901", (2, 2)),
    ("de-1996", (2, 2)),
    ("de-CH-1901", (2, 2)),
    ("el", (1, 1)),
    ("en-GB", (2, 3)),
    ("en-US", (2, 3)),
    ("es", (2, 2)),
    ("et", (2, 3)),
    ("eu", (2, 2)),
    ("fr", (2, 3)),
    ("ga", (2, 3)),
    ("gl", (2, 2)),
    ("gu", INDIC),
    ("hi", INDIC),
    ("hr", (2, 2)),
    ("hu", (2, 2)),
    ("hy", (2, 2)),
    ("it", (2, 2)),
    ("ka", (1, 2)),
    ("kn", INDIC),
    ("la", (2, 2)),
    ("lt", (2, 2)),
    ("lv", (2, 2)),
    ("ml", INDIC),
    ("mn-Cyrl", (2, 2)),
    ("mr", INDIC),
    ("nb", (2, 2)),
    ("nl", (2, 2)),
    ("nn", (2, 2)),
    ("or", INDIC),
    ("pa", INDIC),
    ("pl", (2, 2)),
    ("pt", (2, 3)),
    ("ru", (2, 2)),
    ("sk", (2, 2)),
    ("sl", (2, 2)),
    ("sq", (2, 2)),
    ("sv", (1, 2)),
    ("ta", INDIC),
    ("te", INDIC),
    ("tk", (2, 2)),
    ("uk", (2, 2)),
    ("und-Ethi", (1, 1)),
];

/// Catalan has no pattern file, only its "l·l" rule.
const WITHOUT_PATTERNS: &[(&str, (u32, u32))] = &[("ca", (2, 2))];

/// Aliases (from, to) as AOSP registers them, in order (a later alias may point at an
/// earlier one's target).
const ALIASES: &[(&str, &str)] = &[
    // English locales that fall back to en-US (CLDR); every other English one is en-GB.
    ("en-AS", "en-US"),
    ("en-GU", "en-US"),
    ("en-MH", "en-US"),
    ("en-MP", "en-US"),
    ("en-PR", "en-US"),
    ("en-UM", "en-US"),
    ("en-VI", "en-US"),
    ("en", "en-GB"),
    // German: the 1996 orthography by default; Liechtenstein uses the Swiss 1901 rules.
    ("de", "de-1996"),
    ("de-LI-1901", "de-CH-1901"),
    ("no", "nb"),
    ("mn", "mn-Cyrl"),
    // Languages likely written in Ethiopic.
    ("am", "und-Ethi"),
    ("byn", "und-Ethi"),
    ("gez", "und-Ethi"),
    ("ti", "und-Ethi"),
    ("wal", "und-Ethi"),
    // Indic patterns are script-based: every language in the script uses them.
    ("und-Beng", "bn"),
    ("und-Deva", "hi"),
    ("und-Gujr", "gu"),
    ("und-Guru", "pa"),
    ("und-Knda", "kn"),
    ("und-Mlym", "ml"),
    ("und-Orya", "or"),
    ("und-Taml", "ta"),
    ("und-Telu", "te"),
];

/// A registered hyphenator, its patterns read on first use.
struct Entry {
    key: LocaleKey,
    name: &'static str,
    prefix_suffix: (u32, u32),
    patterns: bool,
    loaded: OnceLock<Hyphenator>,
}

impl Entry {
    fn get(&self) -> &Hyphenator {
        self.loaded.get_or_init(|| {
            let data = if self.patterns {
                load(self.name)
            } else {
                &[][..]
            };
            let lang = self.name.split('-').next().unwrap_or("");
            Hyphenator::new(data, self.prefix_suffix.0, self.prefix_suffix.1, lang)
        })
    }
}

/// The pattern file of `locale` from the bundled `hyphen-data`, kept for the process (as
/// AOSP maps them once in the zygote); empty if it is not there.
fn load(locale: &str) -> &'static [u8] {
    let Some(dir) = super::fonts_dir() else {
        return &[];
    };
    let path = dir
        .join("hyphen-data")
        .join(format!("hyph-{}.hyb", locale.to_ascii_lowercase()));
    match std::fs::read(&path) {
        Ok(bytes) => Box::leak(bytes.into_boxed_slice()),
        Err(_) => &[],
    }
}

/// The registered hyphenators and the aliases resolved to them (key, entry index).
struct Map {
    entries: Vec<Entry>,
    keys: Vec<(LocaleKey, usize)>,
    soft_hyphen_only: Hyphenator,
}

fn map() -> &'static Map {
    static MAP: OnceLock<Map> = OnceLock::new();
    MAP.get_or_init(|| {
        let mut entries = Vec::new();
        for (list, patterns) in [(REGISTERED, true), (WITHOUT_PATTERNS, false)] {
            for &(name, prefix_suffix) in list {
                entries.push(Entry {
                    key: LocaleKey::parse(name),
                    name,
                    prefix_suffix,
                    patterns,
                    loaded: OnceLock::new(),
                });
            }
        }
        let mut keys: Vec<(LocaleKey, usize)> = entries
            .iter()
            .enumerate()
            .map(|(i, e)| (e.key.clone(), i))
            .collect();
        for &(from, to) in ALIASES {
            let to = LocaleKey::parse(to);
            if let Some(&(_, i)) = keys.iter().find(|(k, _)| *k == to) {
                let from = LocaleKey::parse(from);
                // Overwrite even if there is already an entry.
                keys.retain(|(k, _)| *k != from);
                keys.push((from, i));
            }
        }
        Map {
            entries,
            keys,
            // HyphenatorMap's DEFAULT_MIN_PREFIX and DEFAULT_MAX_PREFIX.
            soft_hyphen_only: Hyphenator::new(&[], 2, 2, ""),
        }
    })
}

/// Minikin's `HyphenatorMap::lookup`: the hyphenator of `locale` (likely subtags added), by
/// the whole locale, then without script, without region, the language alone and the script
/// alone; the soft hyphen-only one if none matches.
pub(crate) fn for_locale(locale: &LocaleKey) -> &'static Hyphenator {
    let map = map();
    let find = |k: &LocaleKey| {
        map.keys
            .iter()
            .find(|(key, _)| key == k)
            .map(|&(_, i)| map.entries[i].get())
    };
    if let Some(h) = find(locale) {
        return h;
    }
    let tries = [
        locale.partial(true, true, true, true),
        locale.partial(true, false, true, true),
        locale.partial(true, false, false, true),
        locale.partial(true, false, false, false),
        locale.partial(false, true, false, false),
    ];
    for partial in tries {
        if partial.is_supported()
            && partial != *locale
            && let Some(h) = find(&partial)
        {
            return h;
        }
    }
    &map.soft_hyphen_only
}

#[cfg(test)]
mod tests {
    use super::*;

    /// `word` hyphenated for the locale `tag` (likely subtags already added): '-' at each
    /// break, '=' where no hyphen is inserted.
    fn types(tag: &str, word: &str) -> String {
        let key = LocaleKey::parse(tag);
        let units: Vec<u16> = word.encode_utf16().collect();
        let mut out = Vec::new();
        for_locale(&key).hyphenate_text(&units, &mut out);
        let mut s = String::new();
        for (u, t) in units.iter().zip(&out) {
            match t {
                HyphenationType::DontBreak => {}
                HyphenationType::BreakAndDontInsertHyphen => s.push('='),
                _ => s.push('-'),
            }
            s.push(char::from_u32(*u as u32).unwrap());
        }
        s
    }

    fn patterns_bundled() -> bool {
        let ok = super::super::fonts_dir()
            .is_some_and(|d| d.join("hyphen-data/hyph-en-us.hyb").is_file());
        if !ok {
            eprintln!("skipped: run framework/fonts/build.sh");
        }
        ok
    }

    #[test]
    fn english_and_german_patterns() {
        if !patterns_bundled() {
            return;
        }
        assert_eq!(types("en-Latn-US", "hyphenation"), "hy-phen-a-tion");
        // en-IN falls back to "en", an alias of en-GB.
        assert_eq!(types("en-Latn-IN", "hyphenation"), "hy-phen-a-tion");
        assert_eq!(
            types("de-Latn-DE", "Donaudampfschifffahrt"),
            "Do-nau-dampf-schiff-fahrt"
        );
        // Too short for en-US's minimum prefix 2 and suffix 3.
        assert_eq!(types("en-Latn-US", "able"), "able");
    }

    #[test]
    fn rules_without_patterns() {
        // Hard and soft hyphens (any locale), Catalan l·l, Polish repeated hyphens.
        assert_eq!(types("xx", "well-known"), "well-=known");
        assert_eq!(types("xx", "super\u{AD}cali"), "super\u{AD}-cali");
        assert_eq!(types("ca-Latn-ES", "col·lecció"), "col·-lecció");
        assert_eq!(types("und", "a\u{A0}b-c"), "a\u{A0}b-=c");
    }
}
