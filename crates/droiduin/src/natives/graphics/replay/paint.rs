//! Paint records (`Paint.write`) into a list's paint slots: color, flags, stroke, blend mode,
//! font, and the nested records a paint carries: shader (gradients, `BitmapShader`,
//! `ComposeShader`, `RuntimeShader`), color
//! filter, shadow layer, path effect and mask filter (blur). Also render effect records (`RenderEffect.write`),
//! the image filter of `SAVE_LAYER_EFFECT` layers.

use skia_safe::gradient::{Colors, Gradient, Interpolation, interpolation::InPremul, shaders};
use skia_safe::image_filters;
use skia_safe::path_1d_path_effect;
use skia_safe::runtime_effect::{ChildPtr, ChildType, RuntimeShaderBuilder, uniform};
use skia_safe::{
    BlendMode, Blender, BlurStyle, Color, Color4f, ColorFilter, Data, FilterMode, Font, Image,
    ImageFilter, MaskFilter, MipmapMode, Paint, PaintCap, PaintJoin, PaintStyle, PathEffect, Point,
    RuntimeEffect, SamplingOptions, Shader, TileMode, color_filters,
};

use super::super::runtime_effect::effect;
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
/// `BitmapShader` filter modes: the paint's `FILTER_BITMAP_FLAG`, nearest, bilinear.
const FILTER_MODE_DEFAULT: i32 = 0;
const FILTER_MODE_NEAREST: i32 = 1;
const FILTER_MODE_LINEAR: i32 = 2;
/// Shader record kind of `ComposeShader`.
const SHADER_COMPOSE: i32 = 5;
/// Shader record kind of a `BitmapShader` given to `RuntimeShader.setInputBuffer`: sampled
/// raw (no color conversion), as hwui's direct sampling.
const SHADER_IMAGE_RAW: i32 = 6;
/// Shader record kind of `RuntimeShader`.
const SHADER_RUNTIME: i32 = 7;
/// Gradient record kind of a two-point `RadialGradient`: two more geometry floats (end y and
/// end radius) after the usual four.
const SHADER_TWO_POINT_CONICAL: i32 = 8;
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
    /// The shadow layer's offset, when the paint has one; drawn first with `shadow_paint`.
    pub(super) shadow: Option<Point>,
    /// hwui's `BlurDrawLooper` paint: this paint with the shadow color and a blur mask filter.
    pub(super) shadow_paint: Paint,
    pub(super) shadow_sigma: f32,
    /// The mask filter's blur (sigma, style), for software draws of alpha-only bitmaps.
    pub(super) mask: Option<(f32, BlurStyle)>,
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
            shadow: None,
            shadow_paint: Paint::default(),
            shadow_sigma: 0.0,
            mask: None,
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
        let shader = self.read_shader(rd, images, 0, flags & FILTER_BITMAP_FLAG != 0)?;
        let filter = read_color_filter(rd)?;
        let shadow = read_shadow(rd)?;
        let path_effect = read_path_effect(rd, 0)?;
        let mask = read_mask_filter(rd)?;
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
            .set_path_effect(path_effect)
            .set_mask_filter(mask.and_then(|(sigma, style)| MaskFilter::blur(style, sigma, true)));
        slot.mask = mask;
        slot.shadow = shadow.map(|(offset, color, sigma)| {
            slot.shadow_sigma = sigma;
            let sp = &mut slot.shadow_paint;
            *sp = p.clone();
            sp.set_color(color)
                .set_mask_filter(MaskFilter::blur(BlurStyle::Normal, sigma, true));
            offset
        });
        Ok(())
    }

    /// Decodes a shader record (`Shader.writeGradient`, `BitmapShader.write`,
    /// `ComposeShader.write`, `RuntimeShader.write`, or kind 0 for none). `paint_filter` is the
    /// drawing paint's `FILTER_BITMAP_FLAG`, which a bitmap shader of `FILTER_MODE_DEFAULT`
    /// samples by; as in AOSP it reaches only the paint's own shader, never a compose or
    /// runtime shader's children (they take `getNativeInstance()`: nearest).
    pub(super) fn read_shader(
        &mut self,
        rd: &mut Reader,
        images: &[Option<Image>],
        depth: u32,
        paint_filter: bool,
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
            let dst = self.read_shader(rd, images, depth + 1, false)?;
            let src = self.read_shader(rd, images, depth + 1, false)?;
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
        if kind == SHADER_IMAGE || kind == SHADER_IMAGE_RAW {
            let image = object(images, rd.i()?)?;
            let tiles = (pick(&TILE_MODES, rd.i()?)?, pick(&TILE_MODES, rd.i()?)?);
            let filter = match rd.i()? {
                FILTER_MODE_DEFAULT => paint_filter,
                FILTER_MODE_NEAREST => false,
                FILTER_MODE_LINEAR => true,
                _ => return Err(Bad),
            };
            let aniso = rd.i()?;
            let matrix = if rd.bool()? { Some(rd.matrix()?) } else { None };
            // A max anisotropy replaces the filter mode (hwui's BitmapShader).
            let s = match aniso {
                0 => sampling(filter),
                1.. => SamplingOptions::from_aniso(aniso),
                _ => return Err(Bad),
            };
            let m = matrix.as_ref();
            return Ok(image.and_then(|i| match kind {
                SHADER_IMAGE => i.to_shader(tiles, s, m),
                _ => i.to_raw_shader(tiles, s, m),
            }));
        }
        if kind == SHADER_RUNTIME {
            if depth >= MAX_SHADER_DEPTH {
                return Err(Bad);
            }
            let effect = effect(rd.i()?).ok_or(Bad)?;
            let matrix = if rd.bool()? { Some(rd.matrix()?) } else { None };
            let uniforms = Data::new_copy(read_uniforms(rd, &effect)?);
            // Unset children sample as Skia's null children do: transparent, the input color,
            // source-over. (A transparent color shader, not an empty one: a program with an
            // empty shader child fails to build, dropping the whole draw.)
            let mut children = Vec::with_capacity(effect.children().len());
            for child in effect.children() {
                children.push(match child.ty() {
                    ChildType::Shader => ChildPtr::Shader(
                        self.read_shader(rd, images, depth + 1, false)?
                            .unwrap_or_else(|| skia_safe::shaders::color(Color::TRANSPARENT)),
                    ),
                    ChildType::ColorFilter => ChildPtr::ColorFilter(
                        read_color_filter(rd)?.unwrap_or_else(identity_filter),
                    ),
                    ChildType::Blender => ChildPtr::Blender(Blender::mode(BlendMode::SrcOver)),
                });
            }
            return Ok(effect.make_shader(uniforms, &children, matrix.as_ref()));
        }
        let tile = pick(&TILE_MODES, rd.i()?)?;
        let n = rd.count(4)?;
        let g = [rd.f()?, rd.f()?, rd.f()?, rd.f()?];
        let end = if kind == SHADER_TWO_POINT_CONICAL {
            (rd.f()?, rd.f()?)
        } else {
            (0.0, 0.0)
        };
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
        // Premultiplied, as hwui's Shader.cpp makes every gradient
        // (kInterpolateColorsInPremul_Flag): a fade from Color.TRANSPARENT (transparent black)
        // to an opaque color has no dark middle.
        let g2 = Gradient::new(
            Colors::new(&self.colors, pos, tile, None),
            Interpolation {
                in_premul: InPremul::Yes,
                ..Interpolation::default()
            },
        );
        let m = matrix.as_ref();
        Ok(match kind {
            1 => shaders::linear_gradient((Point::new(g[0], g[1]), Point::new(g[2], g[3])), &g2, m),
            2 => shaders::radial_gradient(((g[0], g[1]), g[2]), &g2, m),
            3 => shaders::sweep_gradient((g[0], g[1]), (0.0, 360.0), &g2, m),
            SHADER_TWO_POINT_CONICAL => shaders::two_point_conical_gradient(
                ((g[0], g[1]), g[2]),
                ((g[3], end.0), end.1),
                &g2,
                m,
            ),
            _ => return Err(Bad),
        })
    }
}

/// Decodes a paint's shadow layer (f radius, 0 for none; else f dx dy, i argb): its offset,
/// color and blur sigma (hwui's radius-to-sigma conversion). hwui's `BlurDrawLooper` draws it
/// as the same draw first, offset, with the paint's color (alpha included) replaced by the
/// shadow color and a blur mask filter that follows the matrix.
fn read_shadow(rd: &mut Reader) -> R<Option<(Point, Color, f32)>> {
    let radius = rd.f()?;
    if radius == 0.0 {
        return Ok(None);
    }
    let offset = rd.point()?;
    let color = Color::new(rd.i()? as u32);
    if !(radius > 0.0 && radius.is_finite()) {
        return Err(Bad);
    }
    Ok(Some((offset, color, 0.57735 * radius + 0.5)))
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
        6 => {
            let effect = effect(rd.i()?).ok_or(Bad)?;
            let child = rd.i()?;
            let uniforms = read_uniforms(rd, &effect)?;
            let Some(child) = usize::try_from(child)
                .ok()
                .and_then(|i| effect.children().get(i))
                .map(|c| c.name().to_owned())
            else {
                return Ok(None);
            };
            let mut builder = RuntimeShaderBuilder::new(effect.clone());
            for u in effect.uniforms() {
                set_uniform(
                    &mut builder,
                    u,
                    &uniforms[u.offset()..][..u.size_in_bytes()],
                );
            }
            Ok(image_filters::runtime_shader(&builder, child, None))
        }
        _ => Err(Bad),
    }
}

/// A runtime shader record's uniform block (`i n, i[n] words`), which must be the effect's
/// uniform size.
fn read_uniforms<'a>(rd: &mut Reader<'a>, effect: &RuntimeEffect) -> R<&'a [u8]> {
    let n = rd.count(4)?;
    if n * 4 != effect.uniform_size() {
        return Err(Bad);
    }
    rd.bytes(n * 4)
}

/// Sets uniform `u` of `builder` from its bytes in a uniform block.
// ponytail: skia-safe's builder takes 1-4, 9 or 16 floats or 1-4 ints per uniform; other
// array sizes stay zero in a RenderEffect. Write the builder's block directly if apps need them.
fn set_uniform(
    builder: &mut RuntimeShaderBuilder,
    u: &skia_safe::runtime_effect::Uniform,
    b: &[u8],
) {
    let words = b.as_chunks::<4>().0;
    let mut buf = [0u32; 16];
    let n = words.len();
    if n > buf.len() {
        return;
    }
    for (d, w) in buf.iter_mut().zip(words) {
        *d = u32::from_le_bytes(*w);
    }
    let int = matches!(
        u.ty(),
        uniform::Type::Int | uniform::Type::Int2 | uniform::Type::Int3 | uniform::Type::Int4
    );
    let _ = if int {
        builder.set_uniform_int(u.name(), &buf.map(|w| w as i32)[..n])
    } else {
        builder.set_uniform_float(u.name(), &buf.map(f32::from_bits)[..n])
    };
}

/// A color filter returning its input, for an unset color filter child.
fn identity_filter() -> ColorFilter {
    #[rustfmt::skip]
    let m = [
        1.0, 0.0, 0.0, 0.0, 0.0,
        0.0, 1.0, 0.0, 0.0, 0.0,
        0.0, 0.0, 1.0, 0.0, 0.0,
        0.0, 0.0, 0.0, 1.0, 0.0,
    ];
    color_filters::matrix_row_major(&m, None)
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
/// SkBlurStyle). Android's blur follows the matrix (`SkMaskFilter::MakeBlur`'s default).
fn read_mask_filter(rd: &mut Reader) -> R<Option<(f32, BlurStyle)>> {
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
            // As `SkMaskFilter::MakeBlur`: no filter for a sigma that blurs nothing.
            (sigma > 0.0 && sigma.is_finite()).then_some((sigma, style))
        }
        _ => return Err(Bad),
    })
}

/// Blend color filters made lately on this thread, newest at `next - 1`: a frame's paints
/// (an icon tint on every row) ask for the same few over and over. Filters are immutable, so a
/// paint may share one.
struct BlendFilters {
    entries: [Option<(Color, BlendMode, Option<ColorFilter>)>; 8],
    next: usize,
}

/// `SkColorFilters::Blend(color, mode)`, shared with an earlier one of the same arguments.
fn blend_filter(color: Color, mode: BlendMode) -> Option<ColorFilter> {
    thread_local! {
        static FILTERS: std::cell::RefCell<BlendFilters> = const {
            std::cell::RefCell::new(BlendFilters { entries: [const { None }; 8], next: 0 })
        };
    }
    FILTERS.with_borrow_mut(|c| {
        let hit = c
            .entries
            .iter()
            .flatten()
            .find(|e| e.0 == color && e.1 == mode);
        if let Some((_, _, filter)) = hit {
            return filter.clone();
        }
        let filter = color_filters::blend(color, mode);
        let n = c.entries.len();
        c.entries[c.next % n] = Some((color, mode, filter.clone()));
        c.next = (c.next + 1) % n;
        filter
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
            Ok(blend_filter(color, mode))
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
