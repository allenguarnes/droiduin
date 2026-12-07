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
//! Advances follow minikin (AOSP `frameworks/minikin/libs/minikin/LayoutCore.cpp`, `Layout.cpp`)
//! over hwui's Skia, @ android-15.0.0_r36:
//! - text lays out at the paint's size truncated to whole pixels unless it is linear text
//!   (hwui `MinikinUtils.cpp` 41-42, [`fonts::layout_size`]), at the paint's scale X and skew;
//! - HarfBuzz is scaled to `size × scaleX` by `size` (`LayoutCore.cpp` 355-356) and takes each
//!   glyph's advance from Skia (`harfbuzzGetGlyphHorizontalAdvances`, 71-94, through hwui's
//!   `MinikinSkia.cpp` `GetHorizontalAdvances`: `SkFont::getWidths` at the size, scale X, skew
//!   and font flags), hinted or not by Skia's rule ([`fonts::hint_widths`]), converted to
//!   HarfBuzz's 24.8 fixed point by truncation (`HbUtils.h` `HBFloatToFixed`, [`hb_fixed`]);
//!   color bitmap fonts (emoji) take HarfBuzz's own advances instead (`getFontFuncsForEmoji`);
//! - a glyph advances by that plus HarfBuzz's kerning at the scaled size (462, summed at 492),
//!   and a mark's offset leans with the skew, `x += y × skewX` (455-458).
//!
//! Letter spacing gives each cluster `spacing` px more advance with its glyphs centered in it,
//! except control characters and scripts that don't letter-space (Arabic, Devanagari, ...); a
//! run marked as a line edge (`Paint.TEXT_RUN_FLAG_LEFT_EDGE`/`RIGHT_EDGE`) drops the half
//! spacing outside its first and last character. Optional ligatures (`liga`, `clig`) are off
//! above 0.03 em of spacing, `chws` is on unless the settings set it or `halt`/`palt`, word
//! spacing widens every space, and the shaping language is the paint's first locale that writes
//! the run's script (else its first).

use std::cell::{OnceCell, RefCell};
use std::collections::HashMap;
use std::hash::{BuildHasherDefault, Hasher};
use std::rc::Rc;
use std::sync::{Arc, Mutex};

use skia_safe::shaper::run_handler::{Buffer, RunInfo};
use skia_safe::shaper::{Feature, RunHandler};
use skia_safe::shapers::hb;
use skia_safe::shapers::primitive::{primitive_text, trivial_bidi_run_iterator};
use skia_safe::{Font, GlyphId, Point, Rect, Shaper, TextBlob, TextBlobBuilder};

use super::fonts::{self, FontKey};
use super::{fallback, icu};

// android.graphics.Paint run flags: the run starts or ends a line (letter spacing edges).
const LEFT_EDGE: i32 = 0x2000;
const RIGHT_EDGE: i32 = 0x4000;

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
    /// Text style extras id from [`extras_id`] (features, locales, word spacing), 0 for none.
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
            && self.edges() == o.edges()
    }

    /// The run's line edge flags; they only matter with letter spacing.
    fn edges(&self) -> i32 {
        if self.spacing == 0.0 {
            0
        } else {
            self.font.flags & (LEFT_EDGE | RIGHT_EDGE)
        }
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
    /// The size the run laid out at ([`fonts::layout_size`]); the run fonts are at the paint's.
    layout_size: f32,
    /// What a right line edge takes off the ink bounds' right side (minikin's
    /// `adjustBoundsLetterSpacingEdge`: half the letter spacing).
    right_trim: f32,
    blob: OnceCell<Option<TextBlob>>,
    /// Replay's blob of the fake-bold runs, built on first draw (`replay::fake_bold`).
    pub bold_blob: RefCell<Option<BoldBlob>>,
}

/// The fake-bold runs of a [`Shaped`] placed for one fractional device origin (glyph origins
/// round to whole device pixels), and the strength they embolden by.
pub(crate) struct BoldBlob {
    pub frac: Point,
    pub blob: TextBlob,
    pub strength: f32,
}

impl Shaped {
    /// The run's glyphs as a text blob positioned like [`pos`](Self::pos), except fake-bold
    /// runs (replay draws those as Android emboldens them); `None` for no such glyphs.
    pub fn blob(&self) -> Option<&TextBlob> {
        self.blob
            .get_or_init(|| {
                let mut b = TextBlobBuilder::new();
                for r in self.runs.iter().filter(|r| !r.font.is_embolden()) {
                    let (glyphs, pos) = b.alloc_run_pos(&r.font, r.end - r.start, None);
                    glyphs.copy_from_slice(&self.glyphs[r.start..r.end]);
                    pos.copy_from_slice(&self.pos[r.start..r.end]);
                }
                b.make()
            })
            .as_ref()
    }

    /// A run font at the layout size, as minikin measures glyph bounds and extents.
    fn layout_font(&self, r: &FontRun) -> Font {
        let mut f = r.font.clone();
        f.set_size(self.layout_size);
        f
    }

    /// Union of the glyph ink bounds at the layout size, relative to the run origin.
    pub fn ink_bounds(&self) -> Rect {
        // Per-glyph bounds, reused: text is measured for every bound view. A long text's
        // buffer is not kept.
        thread_local! {
            static BOUNDS: std::cell::RefCell<Vec<Rect>> = const { std::cell::RefCell::new(Vec::new()) };
        }
        BOUNDS.with_borrow_mut(|bounds| {
            let r = self.ink_bounds_in(bounds);
            bounds.clear();
            bounds.shrink_to(1024);
            r
        })
    }

    fn ink_bounds_in(&self, bounds: &mut Vec<Rect>) -> Rect {
        let mut out = Rect::new_empty();
        for r in &self.runs {
            let glyphs = &self.glyphs[r.start..r.end];
            bounds.clear();
            bounds.resize(glyphs.len(), Rect::default());
            fonts::widths_bounds(&self.layout_font(r), glyphs, None, bounds);
            for (b, p) in bounds.iter().zip(&self.pos[r.start..r.end]) {
                if !b.is_empty() {
                    out.join(b.with_offset(*p));
                }
            }
        }
        if !out.is_empty() {
            out.right -= self.right_trim;
        }
        out
    }

    /// The lowest ascent and highest descent over every font the run uses at the layout size
    /// (minikin's font extent), or `None` for no glyphs.
    pub fn extent(&self) -> Option<(f32, f32)> {
        if self.runs.is_empty() {
            return None;
        }
        let (mut ascent, mut descent) = (f32::INFINITY, f32::NEG_INFINITY);
        for r in &self.runs {
            let (_, m) = self.layout_font(r).metrics();
            ascent = ascent.min(m.ascent);
            descent = descent.max(m.descent);
        }
        Some((ascent, descent))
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
    /// Pen positions; [`hint`] adds the offsets, making them glyph origins.
    pos: Vec<Point>,
    /// HarfBuzz's glyph offsets from the pen (marks, cursive attachment).
    offsets: Vec<Point>,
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
        self.offsets.resize(end, Point::default());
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
            offsets: Some(&mut self.offsets[start..]),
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
    /// [`hint`]'s glyph widths, as shaped and at the paint's scale X.
    widths: Vec<f32>,
    scaled_widths: Vec<f32>,
    /// Font runs (end byte offset, font) and bidi runs (end byte offset, level).
    items: Vec<(usize, Font)>,
    levels: Vec<(usize, u8)>,
    unit_levels: Vec<u8>,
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
            widths: Vec::new(),
            scaled_widths: Vec::new(),
            items: Vec::new(),
            levels: Vec::new(),
            unit_levels: Vec::new(),
        }
    }

    fn shape(&mut self, units: &[u16], style: &Style) -> Option<Shaped> {
        // Skia's HarfBuzz shaper applies a font's scale X twice (in the glyph advances it gives
        // HarfBuzz, then again on HarfBuzz's positions): shape unscaled and scale once below.
        let scale_x = style.font.scale_x;
        let size = fonts::layout_size(&style.font);
        let key = FontKey {
            scale_x: 1.0,
            size,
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
        // minikin computes it in double precision.
        let spacing64 = style.spacing as f64 * size as f64 * scale_x as f64;
        let spacing = spacing64 as f32;
        let extras = extras(style.features);
        self.features.clear();
        if style.spacing.abs() > 0.03 {
            for tag in [b"liga", b"clig"] {
                self.features.push(feature(tag, 0));
            }
        }
        let mut chws = true;
        if let Some(e) = &extras {
            for &(tag, value) in &e.features {
                if &tag == b"chws" || (value != 0 && (&tag == b"halt" || &tag == b"palt")) {
                    chws = false;
                }
                self.features.push(feature(&tag, value));
            }
        }
        // It only changes CJK punctuation: left out for other text (no font change).
        if chws && units.iter().any(|&u| u >= 0x2E80) {
            self.features.push(feature(b"chws", 1));
        }

        let text = self.utf8.as_str();
        let len = text.len();
        self.items.clear();
        let locales = extras.as_ref().map_or(&[][..], |e| e.locales());
        fallback::itemize(text, key, &font, locales, &mut self.items);
        // SkShaper rounds a non-subpixel font's advances at the real size; [`hint`] rounds
        // them as Android does, so shaping sees them unrounded.
        let subpixel = font.is_subpixel();
        for (_, f) in &mut self.items {
            f.set_subpixel(true);
        }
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
        // (Skia's ICU run iterator keeps only the parity of a first-strong level.)
        let resolved = match style.bidi {
            BIDI_FORCE_LTR | BIDI_FORCE_RTL => None,
            _ if ltr && units.iter().all(|&u| u < 0x590) => None,
            _ => icu::bidi_levels(units, level, &mut self.unit_levels),
        };
        match resolved {
            Some(_) => {
                // Unit levels to runs over UTF-8 offsets.
                for (at, ch) in text.char_indices() {
                    let l = self.unit_levels[self.to_utf16[at] as usize];
                    match self.levels.last_mut() {
                        Some(last) if last.1 == l => last.0 = at + ch.len_utf8(),
                        _ => self.levels.push((at + ch.len_utf8(), l)),
                    }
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
            let lang = extras.as_ref().map_or("en", |e| e.language(piece));
            let mut langs = Shaper::new_trivial_language_run_iterator(lang, piece.len());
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

        merge_marks(&mut out.clusters, text);
        let mut out = visual(out);
        let scaled = (&mut self.widths, &mut self.scaled_widths, scale_x);
        let mut advance = hint(&mut out, scaled, style.font.skew_x, text);
        // Glyphs draw at the paint's size (hwui draws with the paint's font).
        for r in &mut out.runs {
            r.font.set_subpixel(subpixel).set_size(style.font.size);
        }
        let word_spacing = extras.as_ref().map_or(0.0, |e| e.word_spacing);
        let mut unit_adv = vec![0.0; units.len()];
        let mut cluster_start = vec![false; units.len()];
        if spacing == 0.0 && word_spacing == 0.0 {
            // Cluster advances, each on its cluster's first logical unit.
            let n = out.glyphs.len();
            let mut i = 0;
            while i < n {
                let c = out.clusters[i];
                let mut j = i + 1;
                while j < n && out.clusters[j] == c {
                    j += 1;
                }
                let end = if j < n { out.pos[j].x } else { advance };
                if let Some(&u) = self.to_utf16.get(c as usize) {
                    unit_adv[u as usize] += end - out.pos[i].x;
                    cluster_start[u as usize] = true;
                }
                i = j;
            }
        } else {
            let (clusters, spaced) = space(&mut out, text, spacing64, word_spacing, advance);
            advance = spaced;
            for (k, c) in clusters.iter().enumerate() {
                let end = clusters.get(k + 1).map_or(advance, |n| n.x);
                if let Some(&u) = self.to_utf16.get(c.cluster as usize) {
                    unit_adv[u as usize] += end - c.x;
                    cluster_start[u as usize] = true;
                }
            }
            if spacing != 0.0 {
                let edges = style.font.flags & (LEFT_EDGE | RIGHT_EDGE);
                // In f32, as minikin's edge adjustment computes it.
                let spacing = style.spacing * size * scale_x;
                let edged = (&clusters[..], &mut unit_adv[..], &mut advance);
                edge(&mut out, text, &self.to_utf16, edged, edges, spacing);
            }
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
            layout_size: size,
            right_trim: if style.edges() & RIGHT_EDGE != 0 {
                style.spacing * size * scale_x / 2.0
            } else {
                0.0
            },
            blob: OnceCell::new(),
            bold_blob: RefCell::new(None),
        })
    }
}

/// Rebuilds glyph positions with Android's advances (module docs) and adds HarfBuzz's offsets,
/// and gives the run fonts the paint's `scale_x`. `c` is shaped unscaled (Skia's HarfBuzz shaper
/// would scale twice); `widths` holds the shaping fonts' widths, `scaled` the run fonts'
/// advances. Each glyph advances by its advance plus HarfBuzz's adjustment to its shaped width
/// (kerning), scaled, or by nothing when HarfBuzz zeroed it (marks). Kerning with a glyph across
/// a word boundary is dropped: minikin shapes each word on its own (`LayoutSplitter`); HarfBuzz
/// puts a pair's kerning on the logically first glyph, the left one in a left-to-right run and
/// the right one in a right-to-left run. Offsets lean with the paint's `skew_x`. Returns the run
/// advance, summed as minikin sums it: per word piece, then the pieces (so that `measureText`'s
/// ceiling lands where Android's does).
fn hint(
    c: &mut Collect,
    (widths, scaled, scale_x): (&mut Vec<f32>, &mut Vec<f32>, f32),
    skew_x: f32,
    text: &str,
) -> f32 {
    let mut pen = 0.0f32;
    let mut run_start = 0.0f32;
    let (mut total, mut piece) = (0f32, 0f32);
    let mut prev: Option<(u32, u8)> = None;
    for (k, r) in c.runs.iter_mut().enumerate() {
        let glyphs = &c.glyphs[r.start..r.end];
        widths.clear();
        widths.resize(glyphs.len(), 0.0);
        fonts::widths(&r.font, glyphs, widths);
        scaled.clear();
        if scale_x == 1.0 {
            scaled.extend_from_slice(widths);
        } else {
            r.font.set_scale_x(scale_x);
            scaled.resize(glyphs.len(), 0.0);
            fonts::widths(&r.font, glyphs, scaled);
        }
        fonts::hint_widths(&r.font, scaled);
        // minikin's HarfBuzz callback, except for color bitmap fonts.
        let fixed = !fonts::is_color_bitmap(&r.font.typeface());
        let rtl = c.levels.get(k).is_some_and(|l| l & 1 == 1);
        let run_end = run_start + c.advances[k];
        // The pen positions are read ahead of being rewritten.
        let mut next_old = c.pos.get(r.start).map_or(run_end, |p| p.x);
        for (i, g) in (r.start..r.end).enumerate() {
            let old = next_old;
            next_old = if g + 1 < r.end {
                c.pos[g + 1].x
            } else {
                run_end
            };
            let advance = next_old - old;
            let partner = if rtl {
                g.checked_sub(1).filter(|&p| p >= r.start)
            } else {
                Some(g + 1).filter(|&p| p < r.end)
            };
            let kern = match partner {
                Some(p) if word_boundary(text, c.clusters[g], c.clusters[p]) => 0.0,
                _ => (advance - widths[i]) * scale_x,
            };
            let mut offset = c.offsets[g];
            if scale_x != 1.0 || skew_x != 0.0 {
                offset.x = offset.x * scale_x + offset.y * skew_x;
            }
            c.pos[g] = Point::new(pen, c.pos[g].y) + offset;
            let level = c.levels.get(k).copied().unwrap_or(0);
            let cluster = c.clusters[g];
            if let Some((q, l)) = prev
                && q != cluster
                && (l != level || word_boundary(text, q, cluster))
            {
                total += piece;
                piece = 0.0;
            }
            prev = Some((cluster, level));
            if advance != 0.0 {
                let a = if fixed {
                    hb_fixed(scaled[i])
                } else {
                    scaled[i]
                } + kern;
                pen += a;
                piece += a;
            }
        }
        run_start = run_end;
    }
    total + piece
}

/// `width` through HarfBuzz's 24.8 fixed point as minikin converts it (`HBFloatToFixed`: scaled
/// by 256, truncated to an integer; whole-pixel hinted widths pass unchanged).
fn hb_fixed(width: f32) -> f32 {
    (width * 256.0) as i32 as f32 / 256.0
}

/// Gives combining marks, joiners, variation selectors, emoji modifiers and tags the cluster of
/// the character before them, as HarfBuzz's default (grapheme) cluster level does for minikin
/// (SkShaper asks for character clusters).
fn merge_marks(clusters: &mut [u32], text: &str) {
    if text.is_ascii() {
        return;
    }
    let mut base = 0u32;
    let mut merged = Vec::new();
    for (at, ch) in text.char_indices() {
        let at = at as u32;
        if at > 0 && continues(ch) {
            merged.push((at, base));
        } else {
            base = at;
        }
    }
    if merged.is_empty() {
        return;
    }
    for c in clusters {
        if let Ok(i) = merged.binary_search_by_key(c, |m| m.0) {
            *c = merged[i].1;
        }
    }
}

/// Whether `ch` continues the grapheme before it for HarfBuzz's clusters.
fn continues(ch: char) -> bool {
    matches!(ch, '\u{200C}' | '\u{200D}' | '\u{FE00}'..='\u{FE0F}' | '\u{1F3FB}'..='\u{1F3FF}'
        | '\u{E0020}'..='\u{E007F}' | '\u{E0100}'..='\u{E01EF}')
        || icu::is_mark(ch)
}

/// Whether minikin shapes the characters at UTF-8 offsets `a` and `b` (adjacent clusters, in
/// either order) in separate pieces: a space breaks after itself and before the next character,
/// an ideograph before itself (`LayoutUtils.cpp` `isWordBreakAfter`/`Before`).
fn word_boundary(text: &str, a: u32, b: u32) -> bool {
    let breaks = |at: u32| {
        let c = char_at(text, at);
        is_word_space(c) || matches!(c, '\u{3400}'..='\u{9FFF}')
    };
    breaks(a) || breaks(b)
}

/// The character at UTF-8 offset `at` of `text` (a char boundary), ASCII without decoding.
fn char_at(text: &str, at: u32) -> char {
    match text.as_bytes().get(at as usize) {
        Some(&b) if b < 0x80 => b as char,
        _ => text[at as usize..].chars().next().unwrap_or_default(),
    }
}

/// The spaces minikin breaks words after (`isWordBreakAfter`).
fn is_word_space(c: char) -> bool {
    matches!(c, ' ' | '\u{2000}'..='\u{200A}' | '\u{3000}')
}

/// A cluster in visual order: its UTF-8 offset, first glyph, left edge, and the advance spacing
/// added (`letter` of it letter spacing, the glyphs centered in it).
struct Cluster {
    cluster: u32,
    glyph: usize,
    x: f32,
    letter: f32,
    extra: f32,
}

/// Applies letter spacing (`spacing` px per cluster, minikin's rules) and word spacing (`word`
/// px per space) to the glyph positions. `advance` is the run advance before spacing. Returns
/// the clusters in visual order with their left edges after spacing, and the run advance with
/// spacing, summed in minikin's order and precision so that `measureText`'s ceiling lands
/// where Android's does.
fn space(
    c: &mut Collect,
    text: &str,
    spacing: f64,
    word: f32,
    advance: f32,
) -> (Vec<Cluster>, f32) {
    let sp = spacing as f32;
    let ch = |cluster: u32| char_at(text, cluster);
    let mut out: Vec<Cluster> = Vec::new();
    // The script of the last cluster, for characters of common script (minikin spaces by the
    // script run, which they join).
    let mut capable = true;
    for i in 0..c.glyphs.len() {
        let cluster = c.clusters[i];
        if out.last().is_some_and(|l| l.cluster == cluster) {
            continue;
        }
        let ch = ch(cluster);
        let mut letter = 0.0;
        if sp != 0.0 && !icu::is_control(ch) {
            // A space is a word piece of its own for minikin, of common script: spaced.
            let spaced = match &icu::script(ch) {
                _ if is_word_space(ch) => true,
                b"Zyyy" | b"Zinh" | b"Zzzz" => capable,
                script => {
                    capable = spacing_capable(script);
                    capable
                }
            };
            if spaced {
                letter = sp;
            }
        }
        out.push(Cluster {
            cluster,
            glyph: i,
            x: c.pos[i].x,
            letter,
            extra: letter + if ch == ' ' { word } else { 0.0 },
        });
    }

    // minikin's sum (`LayoutCore`, `doLayoutWord`): per word piece, an f32 pen moved by
    // double-precision spacing halves and by glyph advances; the pieces' sums added up.
    let half = spacing * 0.5;
    let (mut total, mut piece) = (0f32, 0f32);
    let mut piece_space = false;
    for (k, cl) in out.iter().enumerate() {
        let prev = k.checked_sub(1).map(|p| &out[p]);
        match prev {
            Some(p) if !word_boundary(text, p.cluster, cl.cluster) => {
                let step = match (p.letter != 0.0, cl.letter != 0.0) {
                    (true, true) => spacing,
                    (false, false) => 0.0,
                    _ => half,
                };
                piece = (piece as f64 + step) as f32;
                piece_space = false;
            }
            _ => {
                if let Some(p) = prev {
                    total += close(piece, p, half, piece_space, word);
                }
                piece = if cl.letter != 0.0 { half as f32 } else { 0.0 };
                piece_space = ch(cl.cluster) == ' ';
            }
        }
        let end = out.get(k + 1).map_or(c.glyphs.len(), |n| n.glyph);
        for g in cl.glyph..end {
            let next = if g + 1 < c.glyphs.len() {
                c.pos[g + 1].x
            } else {
                advance
            };
            piece += next - c.pos[g].x;
        }
    }
    if let Some(last) = out.last() {
        total += close(piece, last, half, piece_space, word);
    }

    // Positions: each cluster moves by the spacing of the clusters before it, its glyphs
    // centered in its own letter spacing.
    let mut shift = 0.0;
    for k in 0..out.len() {
        let end = out.get(k + 1).map_or(c.glyphs.len(), |n| n.glyph);
        let center = shift + out[k].letter / 2.0;
        for p in &mut c.pos[out[k].glyph..end] {
            p.x += center;
        }
        out[k].x += shift;
        shift += out[k].extra;
    }
    (out, total)
}

/// A word piece's sum ended after cluster `last`: its trailing spacing half, and word spacing
/// for a piece that is a single space.
fn close(piece: f32, last: &Cluster, half: f64, single_space: bool, word: f32) -> f32 {
    let mut piece = piece;
    if last.letter != 0.0 {
        piece = (piece as f64 + half) as f32;
    }
    if single_space {
        piece += word;
    }
    piece
}

/// Minikin's line edges (`adjustGlyphLetterSpacingEdge`, `adjustAdvanceLetterSpacingEdge`):
/// a left edge moves the glyphs left by half the spacing and takes it off the leftmost
/// character, a right edge takes it off the rightmost one: from `unit_adv` and the run
/// `advance`.
fn edge(
    c: &mut Collect,
    text: &str,
    to_utf16: &[u32],
    (clusters, unit_adv, advance): (&[Cluster], &mut [f32], &mut f32),
    edges: i32,
    spacing: f32,
) {
    let half = spacing / 2.0;
    let ch = |cluster: u32| char_at(text, cluster);
    let capable = |ch: char| spacing_capable(&icu::script(ch));
    if edges & LEFT_EDGE != 0 {
        let first = (0..c.glyphs.len()).find(|&i| !icu::is_control(ch(c.clusters[i])));
        if let Some(first) = first {
            for i in first..c.glyphs.len() {
                if !capable(ch(c.clusters[i])) {
                    break;
                }
                c.pos[i].x -= half;
            }
        }
    }
    if edges & RIGHT_EDGE != 0 {
        let last = (0..c.glyphs.len())
            .rev()
            .find(|&i| !icu::is_control(ch(c.clusters[i])));
        if let Some(last) = last.filter(|&i| capable(ch(c.clusters[i]))) {
            for p in &mut c.pos[last + 1..] {
                p.x -= half;
            }
        }
    }
    // The outermost characters with an advance, in visual order.
    let mut take = |k: &Cluster| {
        let Some(&u) = to_utf16.get(k.cluster as usize) else {
            return false;
        };
        let ch = ch(k.cluster);
        if icu::is_control(ch) || unit_adv[u as usize] == 0.0 {
            return false;
        }
        if capable(ch) {
            unit_adv[u as usize] -= half;
            *advance -= half;
        }
        true
    };
    if edges & LEFT_EDGE != 0 {
        clusters.iter().find(|k| take(k));
    }
    if edges & RIGHT_EDGE != 0 {
        clusters.iter().rev().find(|k| take(k));
    }
}

/// Whether minikin letter-spaces a script (`isLetterSpacingCapableScript`): not the joining
/// and conjunct-forming ones.
fn spacing_capable(script: &[u8; 4]) -> bool {
    !matches!(
        script,
        b"Arab"
            | b"Nkoo"
            | b"Phlp"
            | b"Mand"
            | b"Mong"
            | b"Phag"
            | b"Deva"
            | b"Beng"
            | b"Guru"
            | b"Modi"
            | b"Shrd"
            | b"Sylo"
            | b"Tirh"
            | b"Ogam"
    )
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
        offsets: Vec::with_capacity(c.glyphs.len()),
        clusters: Vec::with_capacity(c.glyphs.len()),
        runs: Vec::with_capacity(n),
        advances: Vec::with_capacity(n),
        levels: Vec::with_capacity(n),
    };
    let mut pen = 0.0;
    for &r in &order {
        let run = &c.runs[r];
        let start = v.glyphs.len();
        v.glyphs.extend_from_slice(&c.glyphs[run.start..run.end]);
        v.clusters
            .extend_from_slice(&c.clusters[run.start..run.end]);
        v.offsets.extend_from_slice(&c.offsets[run.start..run.end]);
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
        v.levels.push(c.levels[r]);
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

/// A parsed feature: tag and value.
type Setting = ([u8; 4], u32);

/// What a paint adds to its text style beyond the font: `font-feature-settings`, the text
/// locales (BCP 47 tags, first preferred) and word spacing in px.
pub(crate) struct Extras {
    features: Vec<Setting>,
    locales: Vec<Box<str>>,
    word_spacing: f32,
}

impl Extras {
    /// The shaping language for `text`: the first locale that writes its script (minikin's
    /// `LocaleList::getHbLanguage` choice; only the CJK scripts tell locales apart here), else
    /// the first locale, else English.
    fn language(&self, text: &str) -> &str {
        let first = self.locales.first().map_or("en", |l| &**l);
        if text.is_ascii() {
            return first;
        }
        let script = text
            .chars()
            .map(icu::script)
            .find(|s| !matches!(s, b"Zyyy" | b"Zinh"));
        let langs: &[&str] = match script.as_ref() {
            Some(b"Hani") => &["ja", "zh", "ko", "yue"],
            Some(b"Hira" | b"Kana") => &["ja"],
            Some(b"Hang") => &["ko"],
            Some(b"Bopo") => &["zh"],
            _ => return first,
        };
        self.locales
            .iter()
            .find(|l| langs.contains(&l.split(['-', '_']).next().unwrap_or("")))
            .map_or(first, |l| &**l)
    }

    /// The text locales, first preferred.
    pub fn locales(&self) -> &[Box<str>] {
        &self.locales
    }
}

/// Interned extras by (feature settings, locale tags, word spacing bits); id `i + 1` is entry
/// `i`.
type ExtrasKey = (String, String, u32);
static EXTRAS: Mutex<Vec<(ExtrasKey, Arc<Extras>)>> = Mutex::new(Vec::new());

/// The id of a paint's text style extras ([`Extras`]): `features` in CSS
/// `font-feature-settings` syntax (`"smcp", "liga" 0, 'tnum' on`; malformed items are skipped,
/// as Android does), `locales` comma-separated BCP 47 tags. 0 when there are none.
pub(crate) fn extras_id(features: &str, locales: &str, word_spacing: f32) -> i32 {
    let parsed = parse_features(features);
    if parsed.is_empty() && locales.is_empty() && word_spacing == 0.0 {
        return 0;
    }
    let key = (
        features.to_owned(),
        locales.to_owned(),
        word_spacing.to_bits(),
    );
    let mut table = EXTRAS.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(i) = table.iter().position(|(k, _)| *k == key) {
        return i as i32 + 1;
    }
    let extras = Extras {
        features: parsed,
        locales: locales
            .split(',')
            .map(str::trim)
            .filter(|l| !l.is_empty())
            .map(Into::into)
            .collect(),
        word_spacing,
    };
    table.push((key, Arc::new(extras)));
    table.len() as i32
}

/// The extras of id `id`; `None` for 0 or an unknown id. The last one is kept per thread:
/// a paint's id repeats, and the table is behind a lock.
pub(crate) fn extras(id: i32) -> Option<Arc<Extras>> {
    thread_local! {
        static LAST: RefCell<Option<(i32, Arc<Extras>)>> = const { RefCell::new(None) };
    }
    if id <= 0 {
        return None;
    }
    LAST.with_borrow_mut(|last| {
        if let Some((i, e)) = last
            && *i == id
        {
            return Some(e.clone());
        }
        let table = EXTRAS.lock().unwrap_or_else(|e| e.into_inner());
        let e = table.get(id as usize - 1).map(|(_, e)| e.clone())?;
        *last = Some((id, e.clone()));
        Some(e)
    })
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
    use super::super::fonts::{ANTI_ALIAS, LINEAR_TEXT as LINEAR, tests::bundled, typeface_id};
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
        // Each glyph's advance rounds on its own: up to a pixel apart per glyph.
        assert!(
            (scaled.advance - 2.0 * plain.advance).abs() <= 6.0,
            "{} vs {}",
            scaled.advance,
            plain.advance
        );
        assert!((scaled.pos[1].x - 2.0 * plain.pos[1].x).abs() <= 1.0);
        assert_eq!(scaled.runs[0].font.scale_x(), 2.0);
    }

    #[test]
    fn advances_follow_minikin() {
        if !bundled() {
            return;
        }
        let run = |text: &str, size: f32, scale_x: f32, skew_x: f32, flags: i32| {
            let mut st = style(BIDI_DEFAULT_LTR, 0.0);
            st.font.size = size;
            st.font.scale_x = scale_x;
            st.font.skew_x = skew_x;
            st.font.flags = ANTI_ALIAS | flags;
            shape(&units(text), &st).unwrap()
        };
        // Roboto's 'n' (1131 of 2048 units). Hinted at the scaled size, with no residue of the
        // unscaled shaping: 1131 × 26 / 2048 = 14.358 rounds to 14; 10.4 px lays out at 10,
        // 13 px wide, 7.18 rounding to 7.
        assert_eq!(run("n", 20.0, 1.3, 0.0, 0).advance, 14.0);
        assert_eq!(run("n", 10.4, 1.3, 0.0, 0).advance, 7.0);
        assert_eq!(run("nnn", 10.4, 1.3, 0.0, 0).advance, 21.0);
        // Skewed: unhinted 11.044921875, through HarfBuzz's 24.8 fixed point (2827.5 / 256,
        // truncated).
        assert_eq!(run("n", 20.0, 1.0, -0.25, 0).advance, 2827.0 / 256.0);
        assert_eq!(run("n", 20.0, 1.0, 0.0, LINEAR).advance, 2827.0 / 256.0);
        // A natively hinted font (Droid Sans Mono has hinting bytecode) at scale X takes
        // FreeType's advance at the scaled size, not the unscaled one scaled.
        let mono = typeface_id("monospace", 400, false).unwrap();
        let mut st = style(BIDI_DEFAULT_LTR, 0.0);
        st.font.typeface = mono;
        st.font.size = 11.0;
        st.font.scale_x = 1.3;
        let f = fonts::font(st.font).unwrap();
        let mut w = [0.0];
        fonts::widths(&f, &[f.unichar_to_glyph('0' as i32)], &mut w);
        assert_eq!(shape(&units("0"), &st).unwrap().advance, w[0]);
        // A mark's offset leans with the skew (minikin's x += y × skewX): a stacked acute,
        // against the same unhinted advances unskewed (linear text).
        let lean = |s: &Shaped| s.pos[2].x - s.unit_adv[0];
        let upright = run("x\u{301}\u{301}", 20.0, 1.0, 0.0, LINEAR);
        let skewed = run("x\u{301}\u{301}", 20.0, 1.0, 0.5, 0);
        assert!(upright.pos[2].y < -1.0, "{:?}", upright.pos);
        assert!((lean(&skewed) - lean(&upright) - upright.pos[2].y * 0.5).abs() < 1e-3);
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
    fn minikin_spacing_rules() {
        let text = units("fit it");
        let at = |spacing: f32, flags: i32| {
            let mut st = style(BIDI_DEFAULT_LTR, spacing);
            st.font.flags |= flags;
            shape(&text, &st).unwrap()
        };
        // Whole pixels at 20 px (Roboto has no hinting bytecode: rounded advances).
        let plain = at(0.0, 0);
        assert_eq!(plain.advance, plain.advance.round());
        // Up to 0.03 em the "fi" ligature stays; above it each letter is spaced.
        if bundled() {
            assert!(at(0.02, 0).glyphs.len() < at(0.05, 0).glyphs.len());
        }
        // A line's edges drop the outer half spacing: one em of 0.1 em spacing at 20 px.
        let spaced = at(0.1, 0);
        let edged = at(0.1, LEFT_EDGE | RIGHT_EDGE);
        assert!((spaced.advance - edged.advance - 2.0).abs() < 1e-3);
        assert!((spaced.pos[0].x - edged.pos[0].x - 1.0).abs() < 1e-3);
        assert!((edged.unit_adv.iter().sum::<f32>() - edged.advance).abs() < 1e-3);
        // Word spacing widens the space.
        let mut wide = style(BIDI_DEFAULT_LTR, 0.0);
        wide.features = extras_id("", "", 5.0);
        let w = shape(&text, &wide).unwrap();
        assert!((w.advance - plain.advance - 5.0).abs() < 1e-3);
        assert!((w.unit_adv[3] - plain.unit_adv[3] - 5.0).abs() < 1e-3);
    }

    #[test]
    fn marks_join_their_base_cluster() {
        // Thai SARA AM-less "sawat": the mark U+0E31 has no advance of its own.
        let thai = units("\u{0E2A}\u{0E27}\u{0E31}\u{0E2A}");
        let s = shape(&thai, &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        assert_eq!(s.unit_adv[2], 0.0);
        assert!(!s.cluster_start[2]);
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
        // First strong: a Hebrew start makes the paragraph right-to-left, Latin on the left.
        let rtl = shape(&units("\u{05D0} ab"), &style(BIDI_DEFAULT_LTR, 0.0)).unwrap();
        assert_eq!(rtl.glyphs[3], alef);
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
    fn extras_settings() {
        assert_eq!(extras_id("", "", 0.0), 0);
        assert_eq!(extras_id("bogus", "", 0.0), 0);
        let id = extras_id("\"smcp\", 'liga' 0, \"tnum\" on", "", 0.0);
        assert!(id > 0);
        assert_eq!(extras_id("\"smcp\", 'liga' 0, \"tnum\" on", "", 0.0), id);
        let e = extras(id).unwrap();
        assert_eq!(e.features.len(), 3);
        assert_eq!(e.features[1].1, 0);
        let e = extras(extras_id("", "en-US,ja-JP", 0.0)).unwrap();
        assert_eq!(e.language("abc"), "en-US");
        assert_eq!(e.language("1 \u{65E5}\u{672C}"), "ja-JP");
    }
}
