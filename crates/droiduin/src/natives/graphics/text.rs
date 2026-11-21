//! Typefaces, fonts and the text layout shared by `Paint` measurement and replay.
//!
//! Typefaces live in a process-wide table indexed by the id `android.graphics.Typeface` keeps;
//! a family/weight/slant is matched once through the system font manager (fontconfig). Fonts
//! are cached per thread by (typeface, size, scaleX, skewX, font flags) so a measure call or a
//! paint definition neither locks the table nor builds a font when the key repeats. Layout is
//! one glyph per code point with advances plus Android letter spacing (no shaping yet), so
//! `measureText` and `drawText` agree exactly.

use std::cell::RefCell;
use std::sync::Mutex;

use skia_safe::font::Edging;
use skia_safe::font_style::{Slant, Weight, Width};
use skia_safe::{Font, FontMgr, FontStyle, GlyphId, Point, Rect, Typeface};

// android.graphics.Paint flags that change glyphs or metrics.
const ANTI_ALIAS: i32 = 1;
const FAKE_BOLD: i32 = 32;
const LINEAR_TEXT: i32 = 64;
const SUBPIXEL_TEXT: i32 = 128;
const FONT_FLAGS: i32 = ANTI_ALIAS | FAKE_BOLD | LINEAR_TEXT | SUBPIXEL_TEXT;

/// Font cache entries per thread; a UI uses a few text styles at a time.
const FONT_CACHE: usize = 8;

struct Face {
    family: Box<str>,
    weight: i32,
    italic: bool,
    typeface: Typeface,
}

static FACES: Mutex<Vec<Face>> = Mutex::new(Vec::new());

/// Table ids 0..4, which `Typeface`'s static initializer assumes without a native call (JNI
/// `FindClass` initializes the class before its natives are registered).
const SEEDED: [(&str, i32); 4] = [
    ("sans-serif", 400),
    ("sans-serif", 700),
    ("serif", 400),
    ("monospace", 400),
];

/// The table index of `family` at `weight`/`italic`, matching it on first use. A family the
/// system does not know falls back to the default typeface.
pub(super) fn typeface_id(family: &str, weight: i32, italic: bool) -> Option<i32> {
    let mut faces = FACES.lock().unwrap_or_else(|e| e.into_inner());
    if faces.is_empty() {
        for (family, weight) in SEEDED {
            let typeface = match_face(family, weight, false)?;
            faces.push(Face {
                family: family.into(),
                weight,
                italic: false,
                typeface,
            });
        }
    }
    if let Some(i) = faces
        .iter()
        .position(|f| &*f.family == family && f.weight == weight && f.italic == italic)
    {
        return Some(i as i32);
    }
    let typeface = match_face(family, weight, italic)?;
    faces.push(Face {
        family: family.into(),
        weight,
        italic,
        typeface,
    });
    Some(faces.len() as i32 - 1)
}

fn match_face(family: &str, weight: i32, italic: bool) -> Option<Typeface> {
    let slant = if italic {
        Slant::Italic
    } else {
        Slant::Upright
    };
    let style = FontStyle::new(Weight::from(weight), Width::NORMAL, slant);
    let mgr = FontMgr::new();
    mgr.match_family_style(family, style)
        .or_else(|| mgr.legacy_make_typeface(None, style))
}

/// Font parameters as `Paint` passes them.
#[derive(Clone, Copy, PartialEq)]
pub(super) struct FontKey {
    pub typeface: i32,
    pub size: f32,
    pub scale_x: f32,
    pub skew_x: f32,
    pub flags: i32,
}

impl FontKey {
    fn same(&self, o: &FontKey) -> bool {
        // Bitwise, so NaN keys still hit.
        self.typeface == o.typeface
            && self.size.to_bits() == o.size.to_bits()
            && self.scale_x.to_bits() == o.scale_x.to_bits()
            && self.skew_x.to_bits() == o.skew_x.to_bits()
            && (self.flags ^ o.flags) & FONT_FLAGS == 0
    }
}

thread_local! {
    static FONTS: RefCell<(Vec<(FontKey, Font)>, usize)> =
        RefCell::new((Vec::with_capacity(FONT_CACHE), 0));
}

/// The font for `key`, or `None` for an unknown typeface id.
pub(super) fn font(key: FontKey) -> Option<Font> {
    FONTS.with_borrow_mut(|(fonts, next)| {
        if let Some((_, f)) = fonts.iter().find(|(k, _)| k.same(&key)) {
            return Some(f.clone());
        }
        if FACES.lock().unwrap_or_else(|e| e.into_inner()).is_empty() {
            typeface_id(SEEDED[0].0, SEEDED[0].1, false)?;
        }
        let typeface = {
            let faces = FACES.lock().unwrap_or_else(|e| e.into_inner());
            faces
                .get(usize::try_from(key.typeface).ok()?)?
                .typeface
                .clone()
        };
        let mut f = Font::from_typeface(typeface, key.size);
        f.set_scale_x(key.scale_x)
            .set_skew_x(key.skew_x)
            .set_embolden(key.flags & FAKE_BOLD != 0)
            .set_linear_metrics(key.flags & LINEAR_TEXT != 0)
            .set_subpixel(key.flags & SUBPIXEL_TEXT != 0)
            .set_edging(if key.flags & ANTI_ALIAS != 0 {
                Edging::AntiAlias
            } else {
                Edging::Alias
            });
        if fonts.len() < FONT_CACHE {
            fonts.push((key, f.clone()));
        } else {
            fonts[*next] = (key, f.clone());
            *next = (*next + 1) % FONT_CACHE;
        }
        Some(f)
    })
}

/// Reused buffers for one text run.
#[derive(Default)]
pub(super) struct Layout {
    /// UTF-16 input; unpaired surrogates are replaced so Skia accepts the run.
    pub units: Vec<u16>,
    pub glyphs: Vec<GlyphId>,
    pub widths: Vec<f32>,
    pub bounds: Vec<Rect>,
    /// Glyph origins relative to the run origin.
    pub pos: Vec<Point>,
    per_unit: Vec<f32>,
}

impl Layout {
    /// Lays out `units` with `font`: glyphs, their advances (each plus `spacing` px) and
    /// positions. Returns the total advance. With `want_bounds`, fills per-glyph ink bounds.
    pub fn run(&mut self, font: &Font, spacing: f32, want_bounds: bool) -> f32 {
        sanitize(&mut self.units);
        let n = self.units.len();
        self.glyphs.resize(n, 0);
        // SAFETY: `units` is well-formed UTF-16 after `sanitize`.
        let text = unsafe { skia_safe::as_utf16_unchecked(&self.units) };
        let count = font.text_to_glyphs(text, &mut self.glyphs);
        self.glyphs.truncate(count);
        self.widths.resize(count, 0.0);
        if want_bounds {
            self.bounds.resize(count, Rect::default());
            font.get_widths_bounds(
                &self.glyphs,
                Some(&mut self.widths),
                Some(&mut self.bounds),
                None,
            );
        } else {
            font.get_widths(&self.glyphs, &mut self.widths);
        }
        self.pos.clear();
        // Android letter spacing: half before and half after each glyph.
        let mut x = spacing / 2.0;
        for w in &mut self.widths {
            self.pos.push(Point::new(x, 0.0));
            *w += spacing;
            x += *w;
        }
        self.widths.iter().sum()
    }

    /// Per-UTF-16-unit advances after [`run`](Self::run): a surrogate pair's advance goes to
    /// its first unit and 0 to the second, as in Android.
    pub fn unit_widths(&mut self) -> &[f32] {
        let n = self.units.len();
        self.per_unit.clear();
        self.per_unit.resize(n, 0.0);
        let (mut i, mut g) = (0, 0);
        while i < n {
            self.per_unit[i] = self.widths.get(g).copied().unwrap_or(0.0);
            i += if is_high(self.units[i]) && i + 1 < n {
                2
            } else {
                1
            };
            g += 1;
        }
        &self.per_unit
    }

    /// After [`run`](Self::run): how many units fit in `max` measuring forwards or backwards,
    /// and their width. Never splits a surrogate pair.
    pub fn fit(&self, max: f32, forwards: bool) -> (usize, f32) {
        let (mut units, mut width) = (0, 0.0);
        let n = self.widths.len();
        for k in 0..n {
            let g = if forwards { k } else { n - 1 - k };
            let w = self.widths[g];
            if width + w > max {
                break;
            }
            width += w;
            units += 1;
        }
        // Count UTF-16 units of the `units` glyphs taken from the chosen end.
        let mut taken = 0;
        let mut glyphs = 0;
        let len = self.units.len();
        while glyphs < units && taken < len {
            let i = if forwards { taken } else { len - 1 - taken };
            let pair = if forwards {
                is_high(self.units[i]) && i + 1 < len && is_low(self.units[i + 1])
            } else {
                is_low(self.units[i]) && i > 0 && is_high(self.units[i - 1])
            };
            taken += if pair { 2 } else { 1 };
            glyphs += 1;
        }
        (taken, width)
    }

    /// Union of the glyph ink bounds after [`run`](Self::run) with bounds.
    pub fn ink_bounds(&self) -> Rect {
        let mut r = Rect::new_empty();
        for (b, p) in self.bounds.iter().zip(&self.pos) {
            if !b.is_empty() {
                r.join(b.with_offset(*p));
            }
        }
        r
    }
}

fn is_high(u: u16) -> bool {
    (0xD800..0xDC00).contains(&u)
}

fn is_low(u: u16) -> bool {
    (0xDC00..0xE000).contains(&u)
}

/// Replaces unpaired surrogates with U+FFFD.
fn sanitize(units: &mut [u16]) {
    let mut i = 0;
    while i < units.len() {
        let u = units[i];
        if is_high(u) && i + 1 < units.len() && is_low(units[i + 1]) {
            i += 2;
            continue;
        }
        if is_high(u) || is_low(u) {
            units[i] = 0xFFFD;
        }
        i += 1;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn layout(text: &str) -> (Layout, Font) {
        let id = typeface_id("sans-serif", 400, false).expect("a system font");
        let font = font(FontKey {
            typeface: id,
            size: 20.0,
            scale_x: 1.0,
            skew_x: 0.0,
            flags: ANTI_ALIAS,
        })
        .unwrap();
        let mut l = Layout::default();
        l.units.extend(text.encode_utf16());
        (l, font)
    }

    #[test]
    fn widths_sum_to_advance_and_fit_agrees() {
        let (mut l, font) = layout("Hello, world");
        let adv = l.run(&font, 0.0, true);
        assert!(adv > 50.0, "{adv}");
        assert!((l.unit_widths().iter().sum::<f32>() - adv).abs() < 1e-3);
        let (n, fw) = l.fit(adv, true);
        assert_eq!(n, 12);
        assert!((fw - adv).abs() < 1e-3);
        let (n, _) = l.fit(adv / 2.0, false);
        assert!(n > 0 && n < 12);
        let b = l.ink_bounds();
        assert!(
            b.top < 0.0 && b.bottom >= 0.0 && b.right <= adv + 1.0,
            "{b:?}"
        );
    }

    #[test]
    fn spacing_and_surrogates() {
        let (mut l, font) = layout("a\u{1F600}b");
        l.units.push(0xD800);
        let plain = l.run(&font, 0.0, false);
        assert_eq!(l.glyphs.len(), 4);
        let spaced = l.run(&font, 2.0, false);
        assert!((spaced - plain - 8.0).abs() < 1e-3);
        assert_eq!(l.unit_widths()[2], 0.0);
        assert_eq!(l.fit(f32::MAX, false).0, 5);
    }
}
