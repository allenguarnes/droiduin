//! Paint records (`Paint.write`) into a list's paint slots: color, flags, stroke, blend mode,
//! font, and the nested records a paint carries: shader (gradients, `BitmapShader`,
//! `ComposeShader`), color
//! filter, shadow layer, path effect and mask filter (blur). Also render effect records (`RenderEffect.write`),
//! the image filter of `SAVE_LAYER_EFFECT` layers.

use skia_safe::gradient::{Colors, Gradient, Interpolation, shaders};
use skia_safe::image_filters;
use skia_safe::path_1d_path_effect;
use skia_safe::{
    BlendMode, BlurStyle, Color, Color4f, ColorFilter, FilterMode, Font, Image, ImageFilter,
    MaskFilter, MipmapMode, Paint, PaintCap, PaintJoin, PaintStyle, PathEffect, Point,
    SamplingOptions, Shader, TileMode, color_filters,
};

use super::super::text::{self, FontKey, Style};
use super::reader::{Bad, R, Reader, pick, read_path};
use super::{Replayer, object};

/// Render effect nesting limit (`RenderEffect` chains); deeper records are malformed.
pub(super) const MAX_EFFECT_DEPTH: u32 = 16;

/// `Paint.FILTER_BITMAP_FLAG`.
const FILTER_BITMAP_FLAG: i32 = 2;
pub(super) const UNDERLINE_TEXT_FLAG: i32 = 8;
pub(super) const STRIKE_THRU_TEXT_FLAG: i32 = 16;

/// Shader record kind of `BitmapShader`.
const SHADER_IMAGE: i32 = 4;
/// Shader record kind of `ComposeShader`.
const SHADER_COMPOSE: i32 = 5;
/// `ComposeShader` nesting limit; deeper records are malformed.
const MAX_SHADER_DEPTH: u32 = 16;
const TILE_MODES: [TileMode; 4] = [
    TileMode::Clamp,
    TileMode::Repeat,
    TileMode::Mirror,
    TileMode::Decal,
];

/// `SkBlendMode` by ordinal (`android.graphics.BlendMode` uses the same order).
pub(super) const BLEND_MODES: [BlendMode; 29] = [
    BlendMode::Clear,
    BlendMode::Src,
    BlendMode::Dst,
    BlendMode::SrcOver,
    BlendMode::DstOver,
    BlendMode::SrcIn,
    BlendMode::DstIn,
    BlendMode::SrcOut,
    BlendMode::DstOut,
    BlendMode::SrcATop,
    BlendMode::DstATop,
    BlendMode::Xor,
    BlendMode::Plus,
    BlendMode::Modulate,
    BlendMode::Screen,
    BlendMode::Overlay,
    BlendMode::Darken,
    BlendMode::Lighten,
    BlendMode::ColorDodge,
    BlendMode::ColorBurn,
    BlendMode::HardLight,
    BlendMode::SoftLight,
    BlendMode::Difference,
    BlendMode::Exclusion,
    BlendMode::Multiply,
    BlendMode::Hue,
    BlendMode::Saturation,
    BlendMode::Color,
    BlendMode::Luminosity,
];

pub(super) struct Slot {
    pub(super) paint: Paint,
    pub(super) font: Option<Font>,
    /// Shaping parameters; `bidi` is set per draw.
    pub(super) text: Style,
    /// 0 left, 1 center, 2 right.
    pub(super) align: u8,
    /// `UNDERLINE_TEXT_FLAG`, `STRIKE_THRU_TEXT_FLAG`.
    pub(super) decorations: i32,
    /// Bilinear bitmap sampling (`FILTER_BITMAP_FLAG`).
    pub(super) filter: bool,
}

impl Default for Slot {
    fn default() -> Self {
        Slot {
            paint: Paint::default(),
            font: None,
            text: Style {
                font: FontKey {
                    typeface: 0,
                    size: 0.0,
                    scale_x: 1.0,
                    skew_x: 0.0,
                    flags: 0,
                },
                spacing: 0.0,
                features: 0,
                bidi: 0,
            },
            align: 0,
            decorations: 0,
            filter: false,
        }
    }
}

pub(super) fn sampling(filter: bool) -> SamplingOptions {
    let mode = if filter {
        FilterMode::Linear
    } else {
        FilterMode::Nearest
    };
    SamplingOptions::new(mode, MipmapMode::None)
}

impl Replayer {
    /// Decodes a paint record (`Paint.write`) into slot `s`.
    pub(super) fn read_paint(
        &mut self,
        rd: &mut Reader,
        images: &[Option<Image>],
        s: usize,
    ) -> R<()> {
        let color = rd.i()? as u32;
        let flags = rd.i()?;
        let packed = rd.i()?;
        let stroke_width = rd.f()?;
        let miter = rd.f()?;
        let key = FontKey {
            size: rd.f()?,
            scale_x: rd.f()?,
            skew_x: rd.f()?,
            typeface: {
                let spacing = rd.f()?;
                self.scopes[self.depth].slots[s].text.spacing = spacing;
                rd.i()?
            },
            flags,
        };
        let features = rd.i()?;
        let style = pick(
            &[
                PaintStyle::Fill,
                PaintStyle::Stroke,
                PaintStyle::StrokeAndFill,
            ],
            packed & 3,
        )?;
        let cap = pick(
            &[PaintCap::Butt, PaintCap::Round, PaintCap::Square],
            packed >> 2 & 3,
        )?;
        let join = pick(
            &[PaintJoin::Miter, PaintJoin::Round, PaintJoin::Bevel],
            packed >> 4 & 3,
        )?;
        let align = packed >> 6 & 3;
        if align > 2 || packed >> 16 != 0 {
            return Err(Bad);
        }
        let blend = match packed >> 8 & 0xFF {
            0 => BlendMode::SrcOver,
            b => pick(&BLEND_MODES, b - 1)?,
        };
        let shader = self.read_shader(rd, images, 0)?;
        let filter = read_color_filter(rd)?;
        let shadow = read_shadow(rd)?;
        let path_effect = read_path_effect(rd, 0)?;
        let mask_filter = read_mask_filter(rd)?;
        let font = text::font(key).ok_or(Bad)?;

        let slot = &mut self.scopes[self.depth].slots[s];
        slot.text.font = key;
        slot.text.features = features;
        slot.decorations = flags & (UNDERLINE_TEXT_FLAG | STRIKE_THRU_TEXT_FLAG);
        slot.align = align as u8;
        slot.filter = flags & FILTER_BITMAP_FLAG != 0;
        slot.font = Some(font);
        let p = &mut slot.paint;
        p.reset();
        p.set_color(Color::new(color))
            .set_anti_alias(flags & 1 != 0)
            .set_dither(flags & 4 != 0)
            .set_style(style)
            .set_stroke_cap(cap)
            .set_stroke_join(join)
            .set_stroke_width(stroke_width)
            .set_stroke_miter(miter)
            .set_blend_mode(blend)
            .set_shader(shader)
            .set_color_filter(filter)
            .set_image_filter(shadow)
            .set_path_effect(path_effect)
            .set_mask_filter(mask_filter);
        Ok(())
    }

    /// Decodes a shader record (`Shader.writeGradient`, `BitmapShader.write`,
    /// `ComposeShader.write`, or kind 0 for none).
    fn read_shader(
        &mut self,
        rd: &mut Reader,
        images: &[Option<Image>],
        depth: u32,
    ) -> R<Option<Shader>> {
        let kind = rd.i()?;
        if kind == 0 {
            return Ok(None);
        }
        if kind == SHADER_COMPOSE {
            if depth >= MAX_SHADER_DEPTH {
                return Err(Bad);
            }
            let mode = pick(&BLEND_MODES, rd.i()?)?;
            let matrix = if rd.bool()? { Some(rd.matrix()?) } else { None };
            // A child Droiduin can't draw (a recycled bitmap's) composes as transparent.
            let dst = self.read_shader(rd, images, depth + 1)?;
            let src = self.read_shader(rd, images, depth + 1)?;
            let blend = skia_safe::shaders::blend(
                mode,
                dst.unwrap_or_else(skia_safe::shaders::empty),
                src.unwrap_or_else(skia_safe::shaders::empty),
            );
            return Ok(Some(match matrix {
                Some(m) => blend.with_local_matrix(&m),
                None => blend,
            }));
        }
        if kind == SHADER_IMAGE {
            let image = object(images, rd.i()?)?;
            let tiles = (pick(&TILE_MODES, rd.i()?)?, pick(&TILE_MODES, rd.i()?)?);
            let filter = rd.bool()?;
            let matrix = if rd.bool()? { Some(rd.matrix()?) } else { None };
            return Ok(image.and_then(|i| i.to_shader(tiles, sampling(filter), matrix.as_ref())));
        }
        let tile = pick(&TILE_MODES, rd.i()?)?;
        let n = rd.count(4)?;
        let g = [rd.f()?, rd.f()?, rd.f()?, rd.f()?];
        let matrix = if rd.bool()? { Some(rd.matrix()?) } else { None };
        self.colors.clear();
        for _ in 0..n {
            self.colors.push(Color4f::from(Color::new(rd.i()? as u32)));
        }
        let has_pos = rd.bool()?;
        self.floats.clear();
        if has_pos {
            if rd.buf.len() - rd.pos < 4 * n {
                return Err(Bad);
            }
            for _ in 0..n {
                self.floats.push(rd.f()?);
            }
        }
        if n < 2 {
            return Err(Bad);
        }
        let pos = has_pos.then_some(self.floats.as_slice());
        let g2 = Gradient::new(
            Colors::new(&self.colors, pos, tile, None),
            Interpolation::default(),
        );
        let m = matrix.as_ref();
        Ok(match kind {
            1 => shaders::linear_gradient((Point::new(g[0], g[1]), Point::new(g[2], g[3])), &g2, m),
            2 => shaders::radial_gradient(((g[0], g[1]), g[2]), &g2, m),
            3 => shaders::sweep_gradient((g[0], g[1]), (0.0, 360.0), &g2, m),
            _ => return Err(Bad),
        })
    }
}

/// Decodes a paint's shadow layer (f radius, 0 for none; else f dx dy, i argb) as a drop
/// shadow under the draw, with hwui's radius-to-sigma conversion.
fn read_shadow(rd: &mut Reader) -> R<Option<ImageFilter>> {
    let radius = rd.f()?;
    if radius == 0.0 {
        return Ok(None);
    }
    let offset = rd.point()?;
    let color = Color::new(rd.i()? as u32);
    if !(radius > 0.0 && radius.is_finite()) {
        return Err(Bad);
    }
    let sigma = 0.57735 * radius + 0.5;
    Ok(image_filters::drop_shadow(
        offset,
        (sigma, sigma),
        color,
        None,
        None,
        None,
    ))
}

/// Decodes an effect record (`RenderEffect.write`) into an image filter; `None` is the layer's
/// own content. Blur radii convert to sigma as hwui does.
pub(super) fn read_effect(rd: &mut Reader, depth: u32) -> R<Option<ImageFilter>> {
    if depth > MAX_EFFECT_DEPTH {
        return Err(Bad);
    }
    match rd.i()? {
        0 => Ok(None),
        1 => {
            let (rx, ry) = (rd.f()?, rd.f()?);
            let tile = pick(
                &[
                    TileMode::Clamp,
                    TileMode::Repeat,
                    TileMode::Mirror,
                    TileMode::Decal,
                ],
                rd.i()?,
            )?;
            let input = read_effect(rd, depth + 1)?;
            if !(rx >= 0.0 && ry >= 0.0 && rx.is_finite() && ry.is_finite()) {
                return Err(Bad);
            }
            let sigma = |r: f32| if r > 0.0 { 0.57735 * r + 0.5 } else { 0.0 };
            Ok(image_filters::blur(
                (sigma(rx), sigma(ry)),
                tile,
                input,
                None,
            ))
        }
        2 => {
            let offset = rd.point()?;
            let input = read_effect(rd, depth + 1)?;
            Ok(image_filters::offset(offset, input, None))
        }
        3 => {
            let filter = read_color_filter(rd)?;
            let input = read_effect(rd, depth + 1)?;
            Ok(match filter {
                Some(f) => image_filters::color_filter(f, input, None),
                None => input,
            })
        }
        4 => {
            let outer = read_effect(rd, depth + 1)?;
            let inner = read_effect(rd, depth + 1)?;
            Ok(match (outer, inner) {
                (Some(o), Some(i)) => image_filters::compose(o, i),
                (o, i) => o.or(i),
            })
        }
        5 => read_effect(rd, depth + 1),
        _ => Err(Bad),
    }
}

/// Nesting limit of compose and sum path effects.
const MAX_PATH_EFFECT_DEPTH: usize = 16;

/// Decodes a path effect record (`PathEffect.write`): kind 0 none, 1 dash (i count, f
/// intervals, f phase), 2 corner (f radius), 3 discrete (f segment, f deviation), 4 path dash
/// (path record, f advance, f phase, i style), 5 compose (outer, inner), 6 sum (first, second).
/// Effects Skia rejects (bad dash intervals, a zero radius) draw without one, as in hwui.
fn read_path_effect(rd: &mut Reader, depth: usize) -> R<Option<PathEffect>> {
    if depth > MAX_PATH_EFFECT_DEPTH {
        return Err(Bad);
    }
    Ok(match rd.i()? {
        0 => None,
        1 => {
            let n = rd.count(4)?;
            let mut intervals = Vec::with_capacity(n);
            for _ in 0..n {
                intervals.push(rd.f()?);
            }
            PathEffect::dash(&intervals, rd.f()?)
        }
        2 => PathEffect::corner_path(rd.f()?),
        3 => {
            let (segment, deviation) = (rd.f()?, rd.f()?);
            PathEffect::discrete(segment, deviation, None)
        }
        4 => {
            let shape = read_path(rd)?;
            let (advance, phase) = (rd.f()?, rd.f()?);
            let style = pick(
                &[
                    path_1d_path_effect::Style::Morph,
                    path_1d_path_effect::Style::Rotate,
                    path_1d_path_effect::Style::Translate,
                ],
                rd.i()?,
            )?;
            PathEffect::path_1d(&shape, advance, phase, style)
        }
        kind @ (5 | 6) => {
            let a = read_path_effect(rd, depth + 1)?;
            let b = read_path_effect(rd, depth + 1)?;
            match (a, b) {
                (Some(a), Some(b)) if kind == 5 => Some(PathEffect::compose(a, b)),
                (Some(a), Some(b)) => Some(PathEffect::sum(a, b)),
                (a, b) => a.or(b),
            }
        }
        _ => return Err(Bad),
    })
}

/// Decodes a mask filter record (`MaskFilter.write`): kind 0 none, 1 blur (f sigma, i
/// SkBlurStyle).
fn read_mask_filter(rd: &mut Reader) -> R<Option<MaskFilter>> {
    Ok(match rd.i()? {
        0 => None,
        1 => {
            let sigma = rd.f()?;
            let style = pick(
                &[
                    BlurStyle::Normal,
                    BlurStyle::Solid,
                    BlurStyle::Outer,
                    BlurStyle::Inner,
                ],
                rd.i()?,
            )?;
            MaskFilter::blur(style, sigma, false)
        }
        _ => return Err(Bad),
    })
}

/// Decodes a color filter record (kind 0 none, 1 blend color + mode, 2 a row-major 4x5 color
/// matrix as `ColorMatrix` holds it, translations in 0..255).
pub(super) fn read_color_filter(rd: &mut Reader) -> R<Option<ColorFilter>> {
    match rd.i()? {
        0 => Ok(None),
        1 => {
            let color = Color::new(rd.i()? as u32);
            let mode = pick(&BLEND_MODES, rd.i()?)?;
            Ok(color_filters::blend(color, mode))
        }
        2 => {
            let mut m = [0f32; 20];
            for v in &mut m {
                *v = rd.f()?;
            }
            // Skia's translation column is normalized (0..1); Android's is 0..255 (as hwui).
            for t in [4, 9, 14, 19] {
                m[t] /= 255.0;
            }
            Ok(Some(color_filters::matrix_row_major(&m, None)))
        }
        _ => Err(Bad),
    }
}
