/*
 * Copyright (C) 2015 The Android Open Source Project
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

// Derived from AOSP frameworks/minikin/libs/minikin/WordBreaker.cpp, LineBreakerUtil.h
// (word style resolution, CharProcessor's walk over the runs), Locale.cpp
// (getStringWithLineBreakOption, subtag parsing) and LocaleListCache.cpp @ android-15.0.0_r36

//! Minikin's word breaker: the line break opportunities `android.text` layouts break at.
//! ICU's line break iterator (UAX #14) for the run's locale and line-break options (`lb`
//! loose/normal/strict, `lw` phrase, or no breaks at all), with minikin's changes: no break
//! after hyphens and soft hyphens (hyphenation's job), after a Myanmar virama, inside emoji
//! ZWJ sequences or before an emoji modifier; and e-mail addresses and URLs break as the
//! Chicago Manual of Style says, with a penalty. Iterators are pooled per thread by locale
//! and options, as minikin's `ICULineBreakerPool` does.
//!
//! [`word_breaks`] walks a paragraph's runs as minikin's line breakers do: each change of
//! locale or options restarts the iterator at the run start (keeping an e-mail or URL in
//! progress), `Auto` options resolve per locale list, and each word's hyphenation comes from
//! [`super::hyphenator`].

use std::cell::RefCell;
use std::ffi::CString;
use std::rc::Rc;

use super::hyphenator::{self, HyphenationType, is_line_breaking_hyphen};
use super::icu::{self, LineIter};

const CHAR_SOFT_HYPHEN: u16 = 0x00AD;
const CHAR_ZWJ: u32 = 0x200D;

/// `LineBreakConfig` line break styles (minikin's `LineBreakStyle`).
const STYLE_NONE: u8 = 0;
const STYLE_LOOSE: u8 = 1;
const STYLE_NORMAL: u8 = 2;
const STYLE_STRICT: u8 = 3;
const STYLE_NO_BREAK: u8 = 4;
const STYLE_AUTO: u8 = 5;
/// `LineBreakConfig` word styles.
const WORD_NONE: u8 = 0;
const WORD_PHRASE: u8 = 1;
const WORD_AUTO: u8 = 2;

/// Minikin's locale identity: language (empty for "und"), script, region and the German
/// orthography variant, each as written in a canonical BCP 47 tag.
#[derive(Clone, PartialEq, Eq, Debug, Default)]
pub(crate) struct LocaleKey {
    lang: Box<str>,
    script: Box<str>,
    region: Box<str>,
    variant: Box<str>,
}

impl LocaleKey {
    /// Minikin's `Locale(StringPiece)`: a 2-3 letter lowercase language (else nothing), an
    /// optional `Titlecase` script, an optional `UPPER` or 3-digit region, and for German a
    /// `1901` or `1996` variant.
    pub(crate) fn parse(tag: &str) -> Self {
        let mut it = tag.split(['-', '_']).peekable();
        let mut key = Self::default();
        let lang = it.next().unwrap_or("");
        let valid_lang =
            matches!(lang.len(), 2 | 3) && lang.bytes().all(|b| b.is_ascii_lowercase());
        if !valid_lang {
            return key;
        }
        if lang != "und" {
            key.lang = lang.into();
        }
        if let Some(t) = it.peek()
            && t.len() == 4
            && t.as_bytes()[0].is_ascii_uppercase()
            && t.bytes().skip(1).all(|b| b.is_ascii_lowercase())
        {
            key.script = (*t).into();
            it.next();
        }
        if let Some(t) = it.peek()
            && ((t.len() == 2 && t.bytes().all(|b| b.is_ascii_uppercase()))
                || (t.len() == 3 && t.bytes().all(|b| b.is_ascii_digit())))
        {
            key.region = (*t).into();
            it.next();
        }
        if lang == "de"
            && let Some(t) = it.peek()
            && matches!(*t, "1901" | "1996")
        {
            key.variant = (*t).into();
        }
        key
    }

    /// The locale keeping only the given subtags (minikin's `getPartialLocale`).
    pub(crate) fn partial(&self, lang: bool, script: bool, region: bool, variant: bool) -> Self {
        let keep = |on: bool, s: &str| -> Box<str> { if on { s.into() } else { "".into() } };
        Self {
            lang: keep(lang, &self.lang),
            script: keep(script, &self.script),
            region: keep(region, &self.region),
            variant: keep(variant, &self.variant),
        }
    }

    pub(crate) fn is_supported(&self) -> bool {
        !(self.lang.is_empty()
            && self.script.is_empty()
            && self.region.is_empty()
            && self.variant.is_empty())
    }

    /// Minikin's `buildLocaleString` and `getStringWithLineBreakOption`: the tag with the
    /// line break options as a Unicode extension (`-u-lb-strict-lw-phrase`).
    fn tag_with_options(&self, style: u8, word: u8) -> String {
        let mut s = String::with_capacity(32);
        s.push_str(if self.lang.is_empty() {
            "und"
        } else {
            &self.lang
        });
        for sub in [&self.script, &self.region, &self.variant] {
            if !sub.is_empty() {
                s.push('-');
                s.push_str(sub);
            }
        }
        if style != STYLE_NONE || word != WORD_NONE {
            s.push_str("-u");
        }
        match style {
            STYLE_LOOSE => s.push_str("-lb-loose"),
            STYLE_NORMAL => s.push_str("-lb-normal"),
            STYLE_STRICT => s.push_str("-lb-strict"),
            _ => {}
        }
        if word == WORD_PHRASE {
            s.push_str("-lw-phrase");
        }
        s
    }
}

/// A paint's locale list as the line breaker sees it: the first locale (likely subtags
/// added, as minikin's locale list cache resolves them) and whether any is Japanese or
/// Korean.
pub(crate) struct BreakLocale {
    key: LocaleKey,
    japanese: bool,
    korean: bool,
    /// The tag with line break options per (style, word style), built on first use.
    tags: RefCell<Vec<(u8, u8, Rc<str>)>>,
    hyphenator: &'static hyphenator::Hyphenator,
}

/// The break locale of a paint's text style extras id (0: no locales).
fn break_locale(extras: i32) -> Rc<BreakLocale> {
    thread_local! {
        static CACHE: RefCell<Vec<(i32, Rc<BreakLocale>)>> = const { RefCell::new(Vec::new()) };
    }
    CACHE.with_borrow_mut(|cache| {
        if let Some((_, l)) = cache.iter().find(|(id, _)| *id == extras) {
            return l.clone();
        }
        let tags: Vec<LocaleKey> = super::shape::extras(extras)
            .map(|e| {
                e.locales()
                    .iter()
                    .filter_map(|t| icu::likely_tag(t))
                    .map(|t| LocaleKey::parse(&t))
                    .filter(LocaleKey::is_supported)
                    .collect()
            })
            .unwrap_or_default();
        let key = tags.first().cloned().unwrap_or_default();
        let l = Rc::new(BreakLocale {
            japanese: tags.iter().any(|k| &*k.script == "Jpan"),
            korean: tags.iter().any(|k| &*k.script == "Kore"),
            hyphenator: hyphenator::for_locale(&key),
            tags: RefCell::new(Vec::new()),
            key,
        });
        cache.push((extras, l.clone()));
        l
    })
}

impl BreakLocale {
    /// The ICU locale tag for the options (cached: the pool looks iterators up by it).
    fn tag(&self, style: u8, word: u8) -> Rc<str> {
        let mut tags = self.tags.borrow_mut();
        if let Some((_, _, t)) = tags.iter().find(|(s, w, _)| *s == style && *w == word) {
            return t.clone();
        }
        let t: Rc<str> = self.key.tag_with_options(style, word).into();
        tags.push((style, word, t.clone()));
        t
    }
}

/// Minikin's `hyphenate(word, hyphenator)` for `word` with the hyphenator of the text style
/// `extras`'s first locale.
pub(crate) fn hyphenate(word: &[u16], extras: i32, out: &mut Vec<HyphenationType>) {
    break_locale(extras).hyphenator.hyphenate_text(word, out);
}

/// An iterator for a locale and options: ICU's, or none for `NoBreak` (only the text end).
enum Iter {
    Icu(LineIter),
    NoBreak(usize),
}

/// Pool key: the locale tag with its options.
struct Slot {
    tag: Rc<str>,
    iter: Iter,
}

thread_local! {
    /// Released iterators, most recent first (minikin keeps 4 per process).
    static POOL: RefCell<Vec<Slot>> = const { RefCell::new(Vec::new()) };
}
const MAX_POOL_SIZE: usize = 4;

fn acquire(tag: Rc<str>, style: u8) -> Option<Slot> {
    if let Some(slot) = POOL.with_borrow_mut(|pool| {
        let i = pool
            .iter()
            .position(|s| Rc::ptr_eq(&s.tag, &tag) || s.tag == tag)?;
        Some(pool.remove(i))
    }) {
        return Some(slot);
    }
    let iter = if style == STYLE_NO_BREAK {
        Iter::NoBreak(0)
    } else {
        Iter::Icu(LineIter::open(
            &icu::locale_id(&tag).unwrap_or_else(|| CString::from(c"")),
        )?)
    };
    Some(Slot { tag, iter })
}

fn release(slot: Slot) {
    POOL.with_borrow_mut(|pool| {
        pool.insert(0, slot);
        pool.truncate(MAX_POOL_SIZE);
    });
}

const DONE: usize = usize::MAX;

/// Minikin's `WordBreaker` over one paragraph.
struct WordBreaker<'t> {
    text: &'t [u16],
    slot: Option<Slot>,
    current: usize,
    last: usize,
    scan_offset: usize,
    in_email_or_url: bool,
}

impl<'t> WordBreaker<'t> {
    fn new(text: &'t [u16]) -> Self {
        Self {
            text,
            slot: None,
            current: 0,
            last: 0,
            scan_offset: 0,
            in_email_or_url: false,
        }
    }

    /// Restarts at `from` with the iterator of `locale` and the options (resolved, not
    /// `Auto`); an e-mail address or URL in progress continues. Returns the next break.
    fn following_with_locale(
        &mut self,
        locale: &BreakLocale,
        style: u8,
        word: u8,
        from: usize,
    ) -> usize {
        if let Some(old) = self.slot.take() {
            release(old);
        }
        let mut slot = acquire(locale.tag(style, word), style);
        match &mut slot {
            // SAFETY: the text outlives this breaker, which re-points the iterator before any
            // later use (pooled iterators are only used after `set_text`).
            Some(Slot {
                iter: Iter::Icu(it),
                ..
            }) => {
                if !unsafe { it.set_text(self.text) } {
                    slot = None;
                }
            }
            Some(Slot {
                iter: Iter::NoBreak(len),
                ..
            }) => *len = self.text.len(),
            None => {}
        }
        self.slot = slot;
        if self.slot.is_none() {
            // No iterator: only the paragraph end.
            self.current = self.text.len();
            return self.current;
        }
        if !self.in_email_or_url {
            // An e-mail address or URL keeps its context: the scan cannot restart inside it.
            self.current = from;
            self.last = from;
            self.scan_offset = from;
            self.next();
        }
        self.current
    }

    fn following(&mut self, offset: usize) -> usize {
        match self.slot.as_mut().map(|s| &mut s.iter) {
            Some(Iter::Icu(it)) => to_offset(it.following(offset as i32)),
            Some(Iter::NoBreak(len)) => {
                if offset < *len {
                    *len
                } else {
                    DONE
                }
            }
            None => DONE,
        }
    }

    fn iter_next(&mut self) -> usize {
        match self.slot.as_mut().map(|s| &mut s.iter) {
            Some(Iter::Icu(it)) => to_offset(it.next()),
            _ => DONE,
        }
    }

    fn is_boundary(&mut self, offset: usize) -> bool {
        match self.slot.as_mut().map(|s| &mut s.iter) {
            Some(Iter::Icu(it)) => it.is_boundary(offset as i32),
            Some(Iter::NoBreak(len)) => offset == *len,
            None => offset == self.text.len(),
        }
    }

    /// Minikin's `isValidBreak`: ICU's break at `i` minus the ones minikin overrides.
    fn is_valid_break(&self, i: usize) -> bool {
        let text = self.text;
        if i == DONE || i >= text.len() {
            return true;
        }
        let Some((code_point, prev_offset)) = prev_char(text, 0, i) else {
            return true;
        };
        // No break on hard or soft hyphens: automatic hyphenation handles them.
        if (code_point < 0x10000 && is_line_breaking_hyphen(code_point as u16))
            || code_point == CHAR_SOFT_HYPHEN as u32
        {
            return false;
        }
        // Myanmar kinzi sequences (ICU ticket 12561): no break after a Myanmar virama.
        if code_point == 0x1039 {
            return false;
        }
        let next = next_char(text, i).unwrap_or(0);
        // LB8 for emoji ZWJ sequences, with minikin's emoji data.
        if code_point == CHAR_ZWJ && is_emoji(next) {
            return false;
        }
        // LB30b.
        if char::from_u32(next).is_some_and(icu::is_emoji_modifier) {
            let mut base = code_point;
            if code_point == 0xFE0F
                && prev_offset > 0
                && let Some((c, _)) = prev_char(text, 0, prev_offset)
            {
                // skip over the emoji variation selector
                base = c;
            }
            if char::from_u32(base).is_some_and(icu::is_emoji_modifier_base) {
                return false;
            }
        }
        true
    }

    /// The next ICU break after the current one that minikin accepts.
    fn iterator_next(&mut self) -> usize {
        let mut result = self.following(self.current);
        while !self.is_valid_break(result) {
            result = self.iter_next();
        }
        result
    }

    fn no_break(&self) -> bool {
        matches!(
            self.slot,
            Some(Slot {
                iter: Iter::NoBreak(_),
                ..
            })
        )
    }

    /// Scans forward from the current position for an e-mail address or URL (ASCII, up to a
    /// space): `@`, or `:` followed by `//`.
    fn detect_email_or_url(&mut self) {
        if self.no_break() {
            self.in_email_or_url = false;
            return;
        }
        if self.last >= self.scan_offset {
            #[derive(PartialEq, Clone, Copy)]
            enum Scan {
                Start,
                SawAt,
                SawColon,
                SawColonSlash,
                SawColonSlashSlash,
            }
            let mut state = Scan::Start;
            let mut i = self.last;
            while i < self.text.len() {
                let c = self.text[i];
                // scan only ASCII characters, stop at space
                if !(0x20 < c && c <= 0x7E) {
                    break;
                }
                if state == Scan::Start && c == b'@' as u16 {
                    state = Scan::SawAt;
                } else if state == Scan::Start && c == b':' as u16 {
                    state = Scan::SawColon;
                } else if state == Scan::SawColon || state == Scan::SawColonSlash {
                    state = match (c == b'/' as u16, state) {
                        (true, Scan::SawColon) => Scan::SawColonSlash,
                        (true, _) => Scan::SawColonSlashSlash,
                        _ => Scan::Start,
                    };
                }
                i += 1;
            }
            if state == Scan::SawAt || state == Scan::SawColonSlashSlash {
                if !self.is_boundary(i) {
                    // Combining marks and such at the end belong to the address: skip to the
                    // next actual boundary.
                    i = self.following(i);
                }
                self.in_email_or_url = true;
            } else {
                self.in_email_or_url = false;
            }
            self.scan_offset = i;
        }
    }

    /// The Chicago Manual of Style (16th ed.) rules for e-mail addresses and URLs.
    fn find_next_break_in_email_or_url(&self) -> usize {
        let text = self.text;
        let mut last_char = text[self.last];
        let mut i = self.last + 1;
        while i < self.scan_offset {
            if break_after(last_char) {
                break;
            }
            // break after double slash
            if last_char == b'/' as u16 && i >= self.last + 2 && text[i - 2] == b'/' as u16 {
                break;
            }
            let this_char = text[i];
            // never break after hyphen
            if last_char != b'-' as u16 {
                if break_before(this_char) {
                    break;
                }
                // break before single slash
                if this_char == b'/' as u16
                    && last_char != b'/' as u16
                    && !(i + 1 < self.scan_offset && text[i + 1] == b'/' as u16)
                {
                    break;
                }
            }
            last_char = this_char;
            i += 1;
        }
        i
    }

    fn next(&mut self) -> usize {
        self.last = self.current;
        self.detect_email_or_url();
        self.current = if self.in_email_or_url {
            self.find_next_break_in_email_or_url()
        } else {
            self.iterator_next()
        };
        self.current
    }

    /// The current word's start: leading OP and QU punctuation (UAX #14) skipped.
    fn word_start(&self) -> usize {
        if self.in_email_or_url {
            return self.last;
        }
        let mut result = self.last;
        while result < self.current {
            let Some(c) = next_char(self.text, result) else {
                break;
            };
            // OPEN_PUNCTUATION 20, QUOTATION 23
            let lb = char::from_u32(c).map_or(0, icu::line_break_class);
            if !(lb == 20 || lb == 23) {
                break;
            }
            result += if c >= 0x10000 { 2 } else { 1 };
        }
        result
    }

    /// The current word's end: trailing spaces, punctuation and controls skipped.
    fn word_end(&self) -> usize {
        if self.in_email_or_url {
            return self.last;
        }
        let mut result = self.current.min(self.text.len());
        while result > self.last {
            let Some((c, ix)) = prev_char(self.text, self.last, result) else {
                break;
            };
            // Zs 12, Cc 15, P*: 19..=23, 28, 29
            let gc = char::from_u32(c).map_or(0, icu::category);
            if !matches!(gc, 12 | 15 | 19..=23 | 28 | 29) {
                break;
            }
            result = ix;
        }
        result
    }

    /// 1 inside an e-mail address or URL (a penalized break), else 0.
    fn break_badness(&self) -> bool {
        self.in_email_or_url && self.current < self.scan_offset
    }
}

impl Drop for WordBreaker<'_> {
    fn drop(&mut self) {
        if let Some(slot) = self.slot.take() {
            release(slot);
        }
    }
}

fn to_offset(b: i32) -> usize {
    if b < 0 { DONE } else { b as usize }
}

fn is_emoji(c: u32) -> bool {
    char::from_u32(c).is_some_and(icu::is_emoji)
}

/// Chicago Manual of Style: break after these in URLs and e-mail addresses.
fn break_after(c: u16) -> bool {
    matches!(c, 0x3A | 0x3D | 0x26) // : = &
}

/// Chicago Manual of Style: break before these in URLs and e-mail addresses.
fn break_before(c: u16) -> bool {
    // ~ . , - _ ? # % = &
    matches!(
        c,
        0x7E | 0x2E | 0x2C | 0x2D | 0x5F | 0x3F | 0x23 | 0x25 | 0x3D | 0x26
    )
}

/// The code point ending at `i` (U16_PREV, not before `start`) and its offset.
fn prev_char(text: &[u16], start: usize, i: usize) -> Option<(u32, usize)> {
    if i <= start {
        return None;
    }
    let lo = text[i - 1];
    if (0xDC00..0xE000).contains(&lo) && i - 1 > start {
        let hi = text[i - 2];
        if (0xD800..0xDC00).contains(&hi) {
            let c = 0x10000 + (((hi as u32) - 0xD800) << 10) + ((lo as u32) - 0xDC00);
            return Some((c, i - 2));
        }
    }
    Some((lo as u32, i - 1))
}

/// The code point starting at `i` (U16_NEXT).
fn next_char(text: &[u16], i: usize) -> Option<u32> {
    let hi = *text.get(i)?;
    if (0xD800..0xDC00).contains(&hi)
        && let Some(&lo) = text.get(i + 1)
        && (0xDC00..0xE000).contains(&lo)
    {
        return Some(0x10000 + (((hi as u32) - 0xD800) << 10) + ((lo as u32) - 0xDC00));
    }
    Some(hi as u32)
}

/// A run of the paragraph with its own breaking options: its end (paragraph-relative), the
/// paint's text style extras id (locales), the `LineBreakConfig` line break style (0-5) and
/// word style (0-2), and whether its words may be hyphenated.
pub(crate) struct Run {
    pub end: usize,
    pub extras: i32,
    pub style: u8,
    pub word: u8,
    pub hyphenate: bool,
}

/// A line break opportunity: the line before it ends at `offset`; `bad` inside an e-mail
/// address or URL (penalized); the word before it is `word_start..word_end`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Break {
    pub offset: usize,
    pub bad: bool,
    pub word_start: usize,
    pub word_end: usize,
}

/// The line break opportunities of `text[from..]` (a paragraph) into `breaks`, run by run as
/// minikin's line breakers walk them, the last one ending the last run; with `hyphens`, the
/// hyphenation points of each word of a hyphenating run that lies inside the run, as
/// `offset << 4 | HyphenationType`. `force_phrase` resolves `Auto` word styles to phrase.
/// The words' ranges are filled in only with `word_ranges` (else 0). Returns whether an `Auto`
/// word style asks for a retry with `force_phrase` (Japanese: the caller keeps phrase breaks
/// if both results have fewer than 5 lines).
pub(crate) fn word_breaks(
    text: &[u16],
    from: usize,
    runs: &[Run],
    force_phrase: bool,
    word_ranges: bool,
    breaks: &mut Vec<Break>,
    mut hyphens: Option<&mut Vec<u32>>,
) -> bool {
    breaks.clear();
    if let Some(h) = hyphens.as_deref_mut() {
        h.clear();
    }
    let mut breaker = WordBreaker::new(text);
    let mut retry = false;
    let mut tracker: Option<(i32, u8, u8)> = None;
    let mut locale: Option<Rc<BreakLocale>> = None;
    let mut next = DONE;
    let mut types = Vec::new();
    let mut start = from;
    let mut prev_break = from;
    for run in runs {
        let end = run.end.min(text.len());
        if start >= end {
            continue;
        }
        if tracker != Some((run.extras, run.style, run.word)) {
            tracker = Some((run.extras, run.style, run.word));
            let l = break_locale(run.extras);
            // ICULineBreakerPool::acquire: Auto is strict for Japanese, else none.
            let style = if run.style == STYLE_AUTO {
                if &*l.key.script == "Jpan" {
                    STYLE_STRICT
                } else {
                    STYLE_NONE
                }
            } else {
                run.style
            };
            // resolveWordStyleAuto.
            let word = if run.word == WORD_AUTO {
                if force_phrase || l.korean {
                    WORD_PHRASE
                } else {
                    retry = l.japanese;
                    WORD_NONE
                }
            } else {
                retry = false;
                run.word
            };
            next = breaker.following_with_locale(&l, style, word, start);
            locale = Some(l);
        }
        while next != DONE && next <= end {
            if next > start {
                let context_in_run = prev_break >= start;
                prev_break = next;
                let (word_start, word_end) = if word_ranges {
                    (breaker.word_start(), breaker.word_end())
                } else {
                    (0, 0)
                };
                breaks.push(Break {
                    offset: next,
                    bad: breaker.break_badness(),
                    word_start,
                    word_end,
                });
                // As minikin, only words whose context (from the previous break) lies in
                // the run.
                if run.hyphenate
                    && context_in_run
                    && let Some(h) = hyphens.as_deref_mut()
                    && let Some(l) = &locale
                {
                    let (ws, we) = (breaker.word_start(), breaker.word_end());
                    if ws < we {
                        l.hyphenator.hyphenate_text(&text[ws..we], &mut types);
                        for (i, t) in types.iter().enumerate() {
                            if *t != HyphenationType::DontBreak {
                                h.push(((ws + i) as u32) << 4 | *t as u32);
                            }
                        }
                    }
                }
            }
            if next == end && end == text.len() {
                next = DONE;
                break;
            }
            next = breaker.next();
        }
        start = end;
    }
    retry
}

#[cfg(test)]
mod tests {
    use super::*;

    fn breaks_of(text: &str, style: u8, word: u8, locales: &str) -> Vec<(usize, bool)> {
        let units: Vec<u16> = text.encode_utf16().collect();
        let extras = super::super::shape::extras_id("", locales, 0.0);
        let runs = [Run {
            end: units.len(),
            extras,
            style,
            word,
            hyphenate: false,
        }];
        let mut out = Vec::new();
        word_breaks(&units, 0, &runs, false, true, &mut out, None);
        out.iter().map(|b| (b.offset, b.bad)).collect()
    }

    fn offsets(v: &[(usize, bool)]) -> Vec<usize> {
        v.iter().map(|b| b.0).collect()
    }

    #[test]
    fn words_and_hyphens() {
        // No break after a hyphen (hyphenation's job), as minikin.
        assert_eq!(
            offsets(&breaks_of("well-known fact", 0, 0, "en-US")),
            [11, 15]
        );
        assert_eq!(
            offsets(&breaks_of("Hello world, again", 0, 0, "en-US")),
            [6, 13, 18]
        );
    }

    #[test]
    fn urls_break_by_the_chicago_manual() {
        let b = breaks_of("see http://a.com/b?c=d now", 0, 0, "en-US");
        // "see " then the URL: after "http:" and "//", before ".com", "/b", "?" and "=",
        // after "="; its end is not penalized.
        assert_eq!(
            b,
            [
                (4, false),
                (9, true),
                (11, true),
                (12, true),
                (16, true),
                (18, true),
                (20, true),
                (21, true),
                (23, false),
                (26, false)
            ]
        );
        let e = breaks_of("mail a.b@c.org", 0, 0, "en-US");
        assert_eq!(e, [(5, false), (6, true), (10, true), (14, false)]);
    }

    #[test]
    fn locale_tags_with_options() {
        let k = LocaleKey::parse("ja-Jpan-JP");
        assert_eq!(
            k.tag_with_options(STYLE_STRICT, WORD_PHRASE),
            "ja-Jpan-JP-u-lb-strict-lw-phrase"
        );
        assert_eq!(
            LocaleKey::parse("de-Latn-DE-1901").tag_with_options(0, 0),
            "de-Latn-DE-1901"
        );
        assert_eq!(
            LocaleKey::default().tag_with_options(STYLE_LOOSE, 0),
            "und-u-lb-loose"
        );
        assert!(!LocaleKey::parse("EN").is_supported());
    }

    #[test]
    fn no_break_style() {
        assert_eq!(
            offsets(&breaks_of("a b c", STYLE_NO_BREAK, 0, "en-US")),
            [5]
        );
    }
}
