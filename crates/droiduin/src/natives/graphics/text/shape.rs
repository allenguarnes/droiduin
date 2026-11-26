//! Text shaping through Skia's HarfBuzz shaper (`SkShaper` with ICU bidi and script runs), one
//! call per run of one font ([`fallback`]: emoji and characters the face lacks) and one bidi
//! level, plus a per-thread LRU of shaped runs.
//!
//! Android re-measures the same strings constantly (onMeasure, layout, draw, every frame); here
//! a run is shaped once per (text, font, letter spacing, features, bidi mode) and repeats cost
//! a hash lookup. An entry holds visual-order glyphs and positions, the font runs (fallback
//! fonts included), per-UTF-16-unit advances in logical order (a cluster's advance on its first
//! unit, as in Android), and a `TextBlob` built on first draw that replay hands to Skia by
//! reference, so a redrawn string copies no glyphs. Eviction is CLOCK (second chance), an LRU
//! approximation with O(1) hits and amortized O(1) misses.
//!
//! Letter spacing follows minikin: each cluster gets `spacing` px more advance with the glyphs
//! centered in it, and optional ligatures (`liga`, `clig`) are off while spacing is non-zero.

use std::cell::{OnceCell, RefCell};
use std::collections::HashMap;
use std::hash::{BuildHasherDefault, Hasher};
use std::rc::Rc;
use std::sync::Mutex;

use skia_safe::shaper::run_handler::{Buffer, RunInfo};
use skia_safe::shaper::{Feature, RunHandler, RunIterator};
use skia_safe::shapers::hb;
use skia_safe::shapers::primitive::{primitive_text, trivial_bidi_run_iterator};
use skia_safe::{Font, GlyphId, Point, Rect, Shaper, TextBlob, TextBlobBuilder};

use super::fallback;
use super::fonts::{self, FontKey};

// android.graphics.Paint bidi flags (hidden API, as minikin takes them); 0 is BIDI_LTR.
pub(crate) const BIDI_RTL: i32 = 1;
pub(crate) const BIDI_DEFAULT_LTR: i32 = 2;
pub(crate) const BIDI_DEFAULT_RTL: i32 = 3;
pub(crate) const BIDI_FORCE_LTR: i32 = 4;
pub(crate) const BIDI_FORCE_RTL: i32 = 5;

/// Cached runs per thread. Entries are small (about 30 bytes per character plus ~300 bytes),
/// so 512 entries of UI strings stay well under a megabyte.
const CAPACITY: usize = 512;
/// Longer runs (whole paragraphs) are shaped per call and not cached.
const MAX_CACHED_UNITS: usize = 1024;

/// What a run is shaped with, besides its text.
#[derive(Clone, Copy, Debug)]
pub(crate) struct Style {
    pub font: FontKey,
    /// Android letter spacing in ems.
    pub spacing: f32,
    /// Feature list id from [`features_id`], 0 for none.
    pub features: i32,
    /// One of the `BIDI_*` modes.
    pub bidi: i32,
}

impl Style {
    fn same(&self, o: &Style) -> bool {
        self.font.same(&o.font)
            && self.spacing.to_bits() == o.spacing.to_bits()
            && self.features == o.features
            && self.bidi == o.bidi
    }
}

/// One font's share of a shaped run (a fallback font gets its own).
pub(crate) struct FontRun {
    pub font: Font,
    /// Glyph index range.
    pub start: usize,
    pub end: usize,
}

/// A shaped run, glyphs in visual order left to right.
pub(crate) struct Shaped {
    pub advance: f32,
    pub glyphs: Vec<GlyphId>,
    /// Glyph origins relative to the run origin (the left edge on the baseline).
    pub pos: Vec<Point>,
    pub runs: Vec<FontRun>,
    /// Advance per UTF-16 unit in logical order: a cluster's on its first unit, 0 on the rest.
    pub unit_adv: Vec<f32>,
    /// Whether each unit starts a cluster.
    pub cluster_start: Vec<bool>,
    blob: OnceCell<Option<TextBlob>>,
}

impl Shaped {
    /// The run as a text blob positioned like [`pos`](Self::pos); `None` for no glyphs.
    pub fn blob(&self) -> Option<&TextBlob> {
        self.blob
            .get_or_init(|| {
                let mut b = TextBlobBuilder::new();
                for r in &self.runs {
                    let (glyphs, pos) = b.alloc_run_pos(&r.font, r.end - r.start, None);
                    glyphs.copy_from_slice(&self.glyphs[r.start..r.end]);
                    pos.copy_from_slice(&self.pos[r.start..r.end]);
                }
                b.make()
            })
            .as_ref()
    }

    /// Union of the glyph ink bounds, relative to the run origin.
    pub fn ink_bounds(&self) -> Rect {
        let mut out = Rect::new_empty();
        let mut bounds = Vec::new();
        for r in &self.runs {
            let glyphs = &self.glyphs[r.start..r.end];
            bounds.clear();
            bounds.resize(glyphs.len(), Rect::default());
            r.font.get_bounds(glyphs, &mut bounds, None);
            for (b, p) in bounds.iter().zip(&self.pos[r.start..r.end]) {
                if !b.is_empty() {
                    out.join(b.with_offset(*p));
                }
            }
        }
        out
    }

    /// How many units fit in `max` measuring forwards or backwards, and their width. Never
    /// splits a cluster.
    pub fn fit(&self, max: f32, forwards: bool) -> (usize, f32) {
        let n = self.unit_adv.len();
        let (mut taken, mut width) = (0, 0.0);
        if forwards {
            while taken < n {
                // The whole cluster starting at `taken`.
                let mut end = taken + 1;
                while end < n && !self.cluster_start[end] {
                    end += 1;
                }
                let w = self.unit_adv[taken];
                if width + w > max {
                    break;
                }
                width += w;
                taken = end;
            }
        } else {
            let mut end = n;
            while end > 0 {
                let mut start = end - 1;
                while start > 0 && !self.cluster_start[start] {
                    start -= 1;
                }
                let w = self.unit_adv[start];
                if width + w > max {
                    break;
                }
                width += w;
                end = start;
            }
            taken = n - end;
        }
        (taken, width)
    }

    /// Approximate heap bytes, for the cache budget report.
    #[cfg(test)]
    fn bytes(&self) -> usize {
        self.glyphs.len() * (2 + 8)
            + self.runs.len() * std::mem::size_of::<FontRun>()
            + self.unit_adv.len() * 5
            + self
                .blob
                .get()
                .map_or(0, |b| b.as_ref().map_or(0, |_| 64 + self.glyphs.len() * 10))
    }
}

/// Collects SkShaper's runs (logical order, each positioned from 0) into flat glyph arrays.
#[derive(Default)]
struct Collect {
    glyphs: Vec<GlyphId>,
    pos: Vec<Point>,
    clusters: Vec<u32>,
    runs: Vec<FontRun>,
    /// Per run: advance and bidi level.
    advances: Vec<f32>,
    levels: Vec<u8>,
}

impl RunHandler for Collect {
    fn begin_line(&mut self) {}
    fn run_info(&mut self, _: &RunInfo) {}
    fn commit_run_info(&mut self) {}
    fn run_buffer(&mut self, info: &RunInfo) -> Buffer<'_> {
        let start = self.glyphs.len();
        let end = start + info.glyph_count;
        self.glyphs.resize(end, 0);
        self.pos.resize(end, Point::default());
        self.clusters.resize(end, 0);
        self.runs.push(FontRun {
            font: info.font.clone(),
            start,
            end,
        });
        self.advances.push(info.advance.x);
        self.levels.push(info.bidi_level);
        Buffer {
            glyphs: &mut self.glyphs[start..],
            positions: &mut self.pos[start..],
            offsets: None,
            clusters: Some(&mut self.clusters[start..]),
            point: Point::default(),
        }
    }
    fn commit_run_buffer(&mut self, _: &RunInfo) {}
    fn commit_line(&mut self) {}
}

/// Per-thread shaper state and scratch.
struct Shaping {
    shaper: Shaper,
    utf8: String,
    /// UTF-16 index of each UTF-8 byte offset that starts a character.
    to_utf16: Vec<u32>,
    features: Vec<Feature>,
    /// Font runs (end byte offset, font) and bidi runs (end byte offset, level).
    items: Vec<(usize, Font)>,
    levels: Vec<(usize, u8)>,
}

impl Shaping {
    fn new() -> Self {
        skia_safe::icu::init();
        Shaping {
            // Runs come back in logical order and are reordered here: a third of the cost of
            // the wrapping shaper, which opens an ICU line break iterator per call.
            shaper: hb::shape_dont_wrap_or_reorder(None).unwrap_or_else(primitive_text),
            utf8: String::new(),
            to_utf16: Vec::new(),
            features: Vec::new(),
            items: Vec::new(),
            levels: Vec::new(),
        }
    }

    fn shape(&mut self, units: &[u16], style: &Style) -> Option<Shaped> {
        // Skia's HarfBuzz shaper applies a font's scale X twice (in the glyph advances it gives
        // HarfBuzz, then again on HarfBuzz's positions): shape unscaled and scale once below.
        let scale_x = style.font.scale_x;
        let key = FontKey {
            scale_x: 1.0,
            ..style.font
        };
        let font = fonts::font(key)?;
        self.utf8.clear();
        self.to_utf16.clear();
        let mut u = 0u32;
        for c in char::decode_utf16(units.iter().copied()) {
            let c = c.unwrap_or(char::REPLACEMENT_CHARACTER);
            let at = self.utf8.len();
            self.utf8.push(c);
            self.to_utf16.resize(self.utf8.len(), u);
            self.to_utf16[at] = u;
            u += c.len_utf16() as u32;
        }
        let spacing = style.spacing * style.font.size * style.font.scale_x;
        self.features.clear();
        features(style.features, &mut self.features);
        if spacing != 0.0 {
            for tag in [b"liga", b"clig"] {
                self.features.push(feature(tag, 0));
            }
        }

        let text = self.utf8.as_str();
        let len = text.len();
        self.items.clear();
        fallback::itemize(text, key, &font, &mut self.items);
        let level = match style.bidi {
            BIDI_RTL | BIDI_FORCE_RTL => 1,
            BIDI_DEFAULT_LTR => 0xFE,
            BIDI_DEFAULT_RTL => 0xFF,
            _ => 0,
        };
        // Bidi runs over the whole paragraph; forced directions, or an iterator ICU refused,
        // give one run at the paragraph level.
        self.levels.clear();
        // Below U+0590 nothing is right-to-left: an LTR paragraph is all level 0, no ICU needed.
        let ltr = level == 0 || level == 0xFE;
        let icu_bidi = match style.bidi {
            BIDI_FORCE_LTR | BIDI_FORCE_RTL => None,
            _ if ltr && units.iter().all(|&u| u < 0x590) => None,
            _ => Shaper::new_icu_bidi_run_iterator(text, level),
        };
        match icu_bidi {
            Some(mut it) => {
                while !it.at_end() {
                    it.consume();
                    self.levels
                        .push((it.end_of_current_run(), it.current_level()));
                }
            }
            None => self.levels.push((len, level & 1)),
        }

        // Each piece of one font and one bidi level is shaped on its own; runs come back in
        // logical order.
        let mut out = Collect::default();
        let (mut at, mut f, mut b) = (0, 0, 0);
        while at < len && f < self.items.len() && b < self.levels.len() {
            let (font_end, ref font) = self.items[f];
            let (level_end, level) = self.levels[b];
            let end = font_end.min(level_end).min(len);
            let piece = &text[at..end];
            let first = out.glyphs.len();
            let mut fonts = Shaper::new_trivial_font_run_iterator(font, piece.len());
            let mut bidi = trivial_bidi_run_iterator(level, piece.len());
            let mut scripts = hb::script_run_iterator(piece, None);
            let mut langs = Shaper::new_trivial_language_run_iterator("en", piece.len());
            self.shaper.shape_with_iterators_and_features(
                piece,
                &mut fonts,
                &mut bidi,
                &mut scripts,
                &mut langs,
                &self.features,
                f32::MAX,
                &mut out,
            );
            for c in &mut out.clusters[first..] {
                *c += at as u32;
            }
            at = end;
            f += usize::from(font_end == end);
            b += usize::from(level_end == end);
        }

        let mut out = visual(out);
        if scale_x != 1.0 {
            for p in &mut out.pos {
                p.x *= scale_x;
            }
            for a in &mut out.advances {
                *a *= scale_x;
            }
            for r in &mut out.runs {
                r.font.set_scale_x(scale_x);
            }
        }
        let n = out.glyphs.len();
        let mut advance = out.advances.iter().sum::<f32>();
        // Letter spacing: cluster k (visual order) moves right by k * spacing + spacing / 2.
        let mut starts = 0usize;
        let mut prev = u32::MAX;
        for i in 0..n {
            if out.clusters[i] != prev || i == 0 {
                starts += 1;
                prev = out.clusters[i];
            }
            out.pos[i].x += (starts - 1) as f32 * spacing + spacing / 2.0;
        }
        advance += starts as f32 * spacing;

        // Cluster advances, each on its cluster's first logical unit.
        let mut unit_adv = vec![0.0; units.len()];
        let mut cluster_start = vec![false; units.len()];
        let mut i = 0;
        while i < n {
            let c = out.clusters[i];
            let mut j = i + 1;
            while j < n && out.clusters[j] == c {
                j += 1;
            }
            let x0 = out.pos[i].x - spacing / 2.0;
            let x1 = if j < n {
                out.pos[j].x - spacing / 2.0
            } else {
                advance
            };
            if let Some(&u) = self.to_utf16.get(c as usize) {
                unit_adv[u as usize] += x1 - x0;
                cluster_start[u as usize] = true;
            }
            i = j;
        }
        if let Some(first) = cluster_start.first_mut() {
            *first = true;
        }
        Some(Shaped {
            advance,
            glyphs: out.glyphs,
            pos: out.pos,
            runs: out.runs,
            unit_adv,
            cluster_start,
            blob: OnceCell::new(),
        })
    }
}

/// Reorders logical runs visually (UAX #9 L2: from the highest level down to the lowest odd
/// one, reverse every maximal sequence of runs at that level or above) and places them left to
/// right.
fn visual(mut c: Collect) -> Collect {
    let n = c.runs.len();
    let mut order: Vec<usize> = (0..n).collect();
    let max = c.levels.iter().copied().max().unwrap_or(0);
    let min_odd = c.levels.iter().copied().filter(|l| l & 1 == 1).min();
    if let Some(min_odd) = min_odd {
        for level in (min_odd..=max).rev() {
            let mut k = 0;
            while k < n {
                if c.levels[order[k]] < level {
                    k += 1;
                    continue;
                }
                let mut m = k;
                while m < n && c.levels[order[m]] >= level {
                    m += 1;
                }
                order[k..m].reverse();
                k = m;
            }
        }
    }
    if order.iter().enumerate().all(|(i, &r)| i == r) {
        let mut pen = 0.0;
        for (r, adv) in c.runs.iter().zip(&c.advances) {
            for p in &mut c.pos[r.start..r.end] {
                p.x += pen;
            }
            pen += adv;
        }
        return c;
    }
    let mut v = Collect {
        glyphs: Vec::with_capacity(c.glyphs.len()),
        pos: Vec::with_capacity(c.glyphs.len()),
        clusters: Vec::with_capacity(c.glyphs.len()),
        runs: Vec::with_capacity(n),
        advances: Vec::with_capacity(n),
        levels: Vec::new(),
    };
    let mut pen = 0.0;
    for &r in &order {
        let run = &c.runs[r];
        let start = v.glyphs.len();
        v.glyphs.extend_from_slice(&c.glyphs[run.start..run.end]);
        v.clusters
            .extend_from_slice(&c.clusters[run.start..run.end]);
        v.pos.extend(
            c.pos[run.start..run.end]
                .iter()
                .map(|p| *p + Point::new(pen, 0.0)),
        );
        v.runs.push(FontRun {
            font: run.font.clone(),
            start,
            end: v.glyphs.len(),
        });
        v.advances.push(c.advances[r]);
        pen += c.advances[r];
    }
    v
}

/// Identity hasher for keys that are already hashes.
#[derive(Default)]
struct Prehashed(u64);

impl Hasher for Prehashed {
    fn finish(&self) -> u64 {
        self.0
    }
    fn write(&mut self, _: &[u8]) {
        unreachable!("only u64 keys")
    }
    fn write_u64(&mut self, v: u64) {
        self.0 = v;
    }
}

struct Entry {
    hash: u64,
    units: Box<[u16]>,
    style: Style,
    /// Used since the clock hand last passed.
    referenced: bool,
    shaped: Rc<Shaped>,
}

struct Cache {
    index: HashMap<u64, usize, BuildHasherDefault<Prehashed>>,
    entries: Vec<Entry>,
    hand: usize,
    shaping: Option<Shaping>,
}

thread_local! {
    static CACHE: RefCell<Cache> = RefCell::new(Cache {
        index: HashMap::default(),
        entries: Vec::new(),
        hand: 0,
        shaping: None,
    });
}

/// FxHash-style mix: fast for the short strings UI text is.
fn hash(units: &[u16], style: &Style) -> u64 {
    const K: u64 = 0x517c_c1b7_2722_0a95;
    let mut h = 0u64;
    let mut mix = |v: u64| h = (h.rotate_left(5) ^ v).wrapping_mul(K);
    for c in units.chunks(4) {
        let mut v = 0u64;
        for &u in c {
            v = v << 16 | u as u64;
        }
        mix(v);
    }
    for b in style.font.bits() {
        mix(b as u64);
    }
    mix(style.spacing.to_bits() as u64 | (style.features as u64) << 32);
    mix(style.bidi as u64 ^ (units.len() as u64) << 8);
    h
}

/// The shaped run of `units`, from the cache or shaped now; `None` for an unknown typeface.
pub(crate) fn shape(units: &[u16], style: &Style) -> Option<Rc<Shaped>> {
    CACHE.with_borrow_mut(|c| {
        let h = hash(units, style);
        if let Some(&i) = c.index.get(&h) {
            let e = &mut c.entries[i];
            if *e.units == *units && e.style.same(style) {
                e.referenced = true;
                return Some(e.shaped.clone());
            }
        }
        let shaped = Rc::new(
            c.shaping
                .get_or_insert_with(Shaping::new)
                .shape(units, style)?,
        );
        if units.len() > MAX_CACHED_UNITS {
            return Some(shaped);
        }
        let entry = Entry {
            hash: h,
            units: units.into(),
            style: *style,
            referenced: false,
            shaped: shaped.clone(),
        };
        let slot = if c.entries.len() < CAPACITY {
            c.entries.push(entry);
            c.entries.len() - 1
        } else {
            // Second chance: skip (and clear) entries used since the hand last passed.
            let mut i = c.hand;
            while std::mem::take(&mut c.entries[i].referenced) {
                i = (i + 1) % CAPACITY;
            }
            c.hand = (i + 1) % CAPACITY;
            let old = std::mem::replace(&mut c.entries[i], entry);
            if c.index.get(&old.hash) == Some(&i) {
                c.index.remove(&old.hash);
            }
            i
        };
        c.index.insert(h, slot);
        Some(shaped)
    })
}

/// Cache entries and approximate heap bytes on this thread.
#[cfg(test)]
pub(crate) fn cache_stats() -> (usize, usize) {
    CACHE.with_borrow(|c| {
        let bytes = c
            .entries
            .iter()
            .map(|e| e.units.len() * 2 + std::mem::size_of::<Entry>() + e.shaped.bytes())
            .sum();
        (c.entries.len(), bytes)
    })
}

fn feature(tag: &[u8; 4], value: u32) -> Feature {
    Feature {
        tag: u32::from_be_bytes(*tag),
        value,
        start: 0,
        end: usize::MAX,
    }
}

/// Interned `font-feature-settings` strings; id `i + 1` is entry `i`.
/// A parsed feature: tag and value.
type Setting = ([u8; 4], u32);

static FEATURES: Mutex<Vec<(String, Vec<Setting>)>> = Mutex::new(Vec::new());

/// The id of a CSS `font-feature-settings` value (`"smcp", "liga" 0, 'tnum' on`), 0 for none.
/// Malformed items are skipped, as Android does.
pub(crate) fn features_id(settings: &str) -> i32 {
    let parsed = parse_features(settings);
    if parsed.is_empty() {
        return 0;
    }
    let mut table = FEATURES.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(i) = table.iter().position(|(s, _)| s == settings) {
        return i as i32 + 1;
    }
    table.push((settings.to_owned(), parsed));
    table.len() as i32
}

fn features(id: i32, out: &mut Vec<Feature>) {
    if id <= 0 {
        return;
    }
    let table = FEATURES.lock().unwrap_or_else(|e| e.into_inner());
    if let Some((_, list)) = table.get(id as usize - 1) {
        out.extend(list.iter().map(|(tag, v)| feature(tag, *v)));
    }
}

fn parse_features(settings: &str) -> Vec<Setting> {
    settings
        .split(',')
        .filter_map(|item| {
            let item = item.trim();
            let q = item.chars().next().filter(|&c| c == '"' || c == '\'')?;
            let rest = &item[1..];
            let close = rest.find(q)?;
            let tag: [u8; 4] = rest.as_bytes()[..close].try_into().ok()?;
            if !tag.iter().all(|b| (0x20..0x7F).contains(b)) {
                return None;
            }
            let value = match rest[close + 1..].trim() {
                "" | "on" => 1,
                "off" => 0,
                v => v.parse().ok()?,
            };
            Some((tag, value))
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::super::fonts::{ANTI_ALIAS, tests::bundled, typeface_id};
    use super::*;

    fn style(bidi: i32, spacing: f32) -> Style {
        Style {
            font: FontKey {
                typeface: typeface_id("sans-serif", 400, false).unwrap(),
                size: 20.0,
                scale_x: 1.0,
                skew_x: 0.0,
                flags: ANTI_ALIAS,
            },
            spacing,
            features: 0,
            bidi,
        }
    }

    fn units(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    #[test]
    fn kerning_and_widths() {
        let st = style(BIDI_DEFAULT_LTR, 0.0);
        let av = shape(&units("AV"), &st).unwrap();
        let a = shape(&units("A"), &st).unwrap().advance;
        let v = shape(&units("V"), &st).unwrap().advance;
        if bundled() {
            assert!(av.advance < a + v - 0.5, "AV {} vs {}", av.advance, a + v);
        }
        assert!((av.unit_adv.iter().sum::<f32>() - av.advance).abs() < 1e-3);
        let hello = shape(&units("Hello, world"), &st).unwrap();
        let (n, w) = hello.fit(hello.advance, true);
        assert_eq!(n, 12);
        assert!((w - hello.advance).abs() < 1e-3);
        let (n, _) = hello.fit(hello.advance / 2.0, false);
        assert!(n > 0 && n < 12);
        let b = hello.ink_bounds();
        assert!(b.top < 0.0 && b.right <= hello.advance + 1.0, "{b:?}");
    }

    #[test]
    fn scale_x_scales_advances_once() {
        let mut wide = style(BIDI_DEFAULT_LTR, 0.0);
        wide.font.scale_x = 2.0;
        let plain = shape(&units("scaled"), &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        let scaled = shape(&units("scaled"), &wide).unwrap();
        assert!(
            (scaled.advance - 2.0 * plain.advance).abs() < 0.5,
            "{} vs {}",
            scaled.advance,
            plain.advance
        );
        assert!((scaled.pos[1].x - 2.0 * plain.pos[1].x).abs() < 0.5);
        assert_eq!(scaled.runs[0].font.scale_x(), 2.0);
    }

    #[test]
    fn cache_hits_same_run() {
        let st = style(BIDI_DEFAULT_LTR, 0.0);
        let a = shape(&units("cached run"), &st).unwrap();
        let b = shape(&units("cached run"), &st).unwrap();
        assert!(Rc::ptr_eq(&a, &b));
        let c = shape(&units("cached run"), &style(BIDI_FORCE_RTL, 0.0)).unwrap();
        assert!(!Rc::ptr_eq(&a, &c));
        assert!(cache_stats().0 >= 2);
    }

    #[test]
    fn spacing_surrogates_and_clusters() {
        let text = units("a\u{1F600}b");
        let plain = shape(&text, &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        let spaced = shape(&text, &style(BIDI_DEFAULT_LTR, 0.1)).unwrap();
        // Three clusters, 2 px (0.1 em at 20 px) each.
        assert!((spaced.advance - plain.advance - 6.0).abs() < 1e-3);
        assert_eq!(plain.unit_adv[2], 0.0);
        assert!(!plain.cluster_start[2]);
        assert_eq!(plain.fit(f32::MAX, false).0, 4);
        // A lone surrogate shapes as U+FFFD.
        assert!(shape(&[0xD800], &style(BIDI_DEFAULT_LTR, 0.0)).is_some());
    }

    #[test]
    fn bidi_runs_are_visual() {
        // Hebrew alef, bet: the logically first letter ends up on the right.
        let he = units("\u{05D0}\u{05D1}");
        let alef = shape(&he[..1], &style(BIDI_DEFAULT_LTR, 0.0))
            .unwrap()
            .glyphs[0];
        let s = shape(&he, &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        assert_eq!(s.glyphs.len(), 2);
        assert!(s.pos[0].x < s.pos[1].x);
        assert_eq!(s.glyphs[1], alef, "alef is the right glyph");
        // Mixed: "ab" + Hebrew; under DEFAULT_LTR the Latin stays left.
        let mixed = units("ab \u{05D0}\u{05D1}");
        let m = shape(&mixed, &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        assert!(m.runs.len() >= 2, "Latin and Hebrew runs");
        // Forced LTR keeps logical order: alef on the left.
        let forced = shape(&he, &style(BIDI_FORCE_LTR, 0.0)).unwrap();
        assert_eq!(forced.glyphs[0], alef);
    }

    #[test]
    fn cache_is_bounded() {
        let st = style(BIDI_DEFAULT_LTR, 0.0);
        for i in 0..CAPACITY + 100 {
            let s = shape(&units(&format!("List item number {i:04}")), &st).unwrap();
            s.blob();
        }
        let (entries, bytes) = cache_stats();
        eprintln!("shaping cache: {entries} entries of 21 chars with blobs, {bytes} bytes");
        assert_eq!(entries, CAPACITY);
        assert!(bytes < 1 << 20, "{bytes}");
        // Evicted entries are gone; recent ones still hit.
        let recent = units(&format!("List item number {:04}", CAPACITY + 99));
        let a = shape(&recent, &st).unwrap();
        assert!(Rc::ptr_eq(&a, &shape(&recent, &st).unwrap()));
    }

    #[test]
    fn feature_settings() {
        assert_eq!(features_id(""), 0);
        assert_eq!(features_id("bogus"), 0);
        let id = features_id("\"smcp\", 'liga' 0, \"tnum\" on");
        assert!(id > 0);
        assert_eq!(features_id("\"smcp\", 'liga' 0, \"tnum\" on"), id);
        let mut out = Vec::new();
        features(id, &mut out);
        assert_eq!(out.len(), 3);
        assert_eq!(out[1].value, 0);
    }
}
