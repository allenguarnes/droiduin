//! Fake bold text as Android's Skia draws it. Android's Skia is built with
//! `SK_USE_FREETYPE_EMBOLDEN` and emboldens glyph outlines with FreeType
//! (`SkScalerContext_FreeType::emboldenIfNeeded`, `FT_Outline_Embolden`; AOSP external/skia @
//! android-15.0.0_r36); the host's Skia strokes them by a size-interpolated width
//! (`SkScalerContextRec::useStrokeForFakeBold`), thicker and centered. Replay draws the glyphs
//! unemboldened with a stroke as wide as FreeType's strength
//! ([`fonts::embolden_strength`]), which moves every edge out by half of it as
//! `FT_Outline_EmboldenXY` does, and moves the glyphs half the strength right and up, as it moves
//! the outline. On Android that move is inside the glyph image, whose origin is still rounded to
//! a whole pixel; here the glyphs are placed at the whole device pixel Skia would round their
//! origin to, plus the move, with subpixel positioning on both axes to keep it (to a quarter
//! pixel, Skia's subpixel step).

use skia_safe::{Canvas, Font, GlyphId, Paint, PaintJoin, PaintStyle, Point};

use super::super::text::fonts;

/// The miter limit of the stroke. `FT_Outline_EmboldenXY` moves a vertex out along its
/// bisector (a miter) unless the contour turns by more than about 160 degrees (cosine below
/// -0.9375): a miter of 1 / cos(80°), 4√2.
const MITER_LIMIT: f32 = 5.656_854;

/// Draws `glyphs` of the fake-bold `font` at `origin + pos` with `p`; `scratch` holds the
/// positions drawn.
pub(super) fn draw(
    canvas: &Canvas,
    glyphs: &[GlyphId],
    pos: &[Point],
    origin: Point,
    font: &Font,
    p: &Paint,
    scratch: &mut Vec<Point>,
) {
    let strength = fonts::embolden_strength(font.size());
    let shift = Point::new(strength / 2.0, -strength / 2.0);
    let mut plain = font.clone();
    plain
        .set_embolden(false)
        .set_subpixel(true)
        .set_baseline_snap(false);
    scratch.clear();
    let m = canvas.local_to_device_as_3x3();
    match m.invert().filter(|_| m.is_scale_translate()) {
        Some(inv) => {
            // Skia's glyph origins: rounded to whole pixels, or x to its subpixel step (which
            // it still applies) with subpixel text.
            let round_x = !font.is_subpixel();
            scratch.extend(pos.iter().map(|&q| {
                let d = m.map_point(origin + q);
                let x = if round_x { (d.x + 0.5).floor() } else { d.x };
                inv.map_point(Point::new(x, (d.y + 0.5).floor())) + shift
            }));
        }
        None => scratch.extend(pos.iter().map(|&q| origin + q + shift)),
    }
    canvas.draw_glyphs_at(
        glyphs,
        scratch.as_slice(),
        Point::default(),
        &plain,
        &paint(p, strength),
    );
}

/// `p` grown by `strength`: filled text strokes and fills with a stroke that wide; stroked text
/// widens its stroke, as Skia's own fake bold does.
fn paint(p: &Paint, strength: f32) -> Paint {
    let mut bold = p.clone();
    if p.style() == PaintStyle::Fill {
        bold.set_style(PaintStyle::StrokeAndFill)
            .set_stroke_width(strength)
            .set_stroke_join(PaintJoin::Miter)
            .set_stroke_miter(MITER_LIMIT);
    } else {
        bold.set_stroke_width(p.stroke_width() + strength);
    }
    bold
}

#[cfg(test)]
mod tests {
    use skia_safe::{AlphaType, Color, ColorType, ImageInfo, surfaces};

    use super::super::super::text::{self, FontKey};
    use super::*;

    /// `Paint.ANTI_ALIAS_FLAG | FAKE_BOLD_TEXT_FLAG`.
    const FAKE_BOLD: i32 = 1 | 32;

    /// Left and right edges of the first ink run in row `y` of black-on-white RGBA pixels,
    /// partial coverage counting as part of a pixel.
    fn edges(pixels: &[u8], width: usize, y: usize) -> (f32, f32) {
        let cov: Vec<f32> = (0..width)
            .map(|x| f32::from(255 - pixels[(y * width + x) * 4]) / 255.0)
            .collect();
        let first = cov.iter().position(|&c| c > 0.0).unwrap();
        let mut last = first;
        while last + 1 < width && cov[last + 1] > 0.0 {
            last += 1;
        }
        (first as f32 + 1.0 - cov[first], last as f32 + cov[last])
    }

    /// The edges of an "l" stem drawn at 48 px through the replay's text path, fake bold or not.
    fn stem(flags: i32) -> (f32, f32) {
        let key = FontKey {
            typeface: text::typeface_id("sans-serif", 400, false).unwrap(),
            size: 48.0,
            scale_x: 1.0,
            skew_x: 0.0,
            flags,
        };
        let font = text::font(key).unwrap();
        let glyphs = font.str_to_glyphs_vec("l");
        let (w, h) = (80, 80);
        let info = ImageInfo::new((w, h), ColorType::RGBA8888, AlphaType::Premul, None);
        let mut surface = surfaces::raster(&info, None, None).unwrap();
        let canvas = surface.canvas();
        canvas.clear(Color::WHITE);
        let mut p = Paint::default();
        p.set_anti_alias(true).set_color(Color::BLACK);
        let (at, pos) = (Point::new(20.0, 60.0), [Point::default()]);
        if font.is_embolden() {
            draw(canvas, &glyphs, &pos, at, &font, &p, &mut Vec::new());
        } else {
            canvas.draw_glyphs_at(&glyphs, &pos[..], at, &font, &p);
        }
        let mut pixels = vec![0u8; (w * h * 4) as usize];
        assert!(surface.read_pixels(&info, &mut pixels, w as usize * 4, (0, 0)));
        edges(&pixels, w as usize, 45)
    }

    #[test]
    fn grows_right_by_the_strength() {
        // 48 px: 3072 / 34 = 90 in 26.6.
        let s = fonts::embolden_strength(48.0);
        assert_eq!(s, 1.406_25);
        let (l0, r0) = stem(1);
        let (l1, r1) = stem(FAKE_BOLD);
        // The left edge stays and the right one moves by the strength, as on Android (to
        // Skia's quarter-pixel subpixel step and the edges' antialiasing).
        assert!((l1 - l0).abs() < 0.2, "left {l0} -> {l1}");
        assert!((r1 - r0 - s).abs() < 0.2, "right {r0} -> {r1}");
    }
}
