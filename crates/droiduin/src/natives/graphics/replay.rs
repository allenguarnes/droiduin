//! Replays a `droiduin.graphics.DisplayList` op buffer into a Skia canvas.
//!
//! The format is defined in `framework/src/droiduin/graphics/Op.java` (op layouts) and
//! `Paint.write` / `Shader.writeGradient` / `BitmapShader.write` / `Path.write` (records).
//! Every read is bounds- and range-checked, so a malformed buffer yields [`Malformed`] and never
//! a panic. Replay allocates nothing besides Skia objects (paths, shaders); paint slots and
//! scratch buffers are reused.
//!
//! Bitmaps come from the list's object table: ops name an index into `images`, which the JNI
//! entry fills from the bitmap handles once per replay (an image refcount each, no pixel copy).
//! `None` is a bitmap recycled after recording; its draws are skipped.
//!
//! A frame (`droiduin.graphics.Frame`) is a root list plus the lists of the render nodes drawn
//! from it, transitively. `DRAW_RENDER_NODE` replays the node's property prologue (transform,
//! clips, alpha layer: ordinary ops) in the drawing list's context, then the node's list with
//! its own object table and paint slots, nested up to [`MAX_DEPTH`].
//!
//! `DRAW_SHADOW` is a view's or render node's elevation shadow: `SkShadowUtils::DrawShadow`
//! with the light in device space, as hwui's `EndReorderBarrierDrawable::drawShadow`. A node's
//! shadow (in its prologue) is drawn only when the node is drawn in a reorder section.
//!
//! `REORDER_BEGIN` / `REORDER_END` bound a reorder section (`Canvas.enableZ`), drawn as hwui's
//! reorder barriers: the end op lists the section's nodes with their recorded matrices; nodes
//! of negative Z draw at the begin op sorted by Z, those of non-zero Z are skipped in order,
//! and those of positive Z draw at the end op sorted by Z (ties in recording order).
//!
//! `SAVE_LAYER_EFFECT` is a render effect or compositing-layer paint: a layer composited with
//! an alpha, blend mode and color filter through an image filter tree (`RenderEffect`).

use std::cell::RefCell;
use std::fmt;

use skia_safe::canvas::{PointMode, SaveLayerRec, SrcRectConstraint, lattice::Lattice};
use skia_safe::gradient::{Colors, Gradient, Interpolation, shaders};
use skia_safe::image_filters;
use skia_safe::path_1d_path_effect;
use skia_safe::utils::shadow_utils::{self, ShadowFlags};
use skia_safe::{
    BlendMode, Canvas, ClipOp, Color, Color4f, ColorFilter, FilterMode, Font, Image, ImageFilter,
    M44, Matrix, MipmapMode, Paint, PaintCap, PaintJoin, PaintStyle, Path, PathBuilder, PathEffect,
    PathFillType, Point, Point3, RRect, Rect, SamplingOptions, Shader, TileMode, color_filters,
};

use super::text::{self, FontKey, Style};

/// Paint slots a list may use (`DisplayList.PAINT_SLOTS`).
const SLOTS: usize = 16;

/// Render node nesting limit; deeper node draws (a node drawing itself) are skipped.
const MAX_DEPTH: usize = 64;

mod op {
    pub const SAVE: u8 = 1;
    pub const SAVE_LAYER: u8 = 2;
    pub const SAVE_LAYER_ALPHA: u8 = 3;
    pub const RESTORE: u8 = 4;
    pub const RESTORE_TO_COUNT: u8 = 5;
    pub const TRANSLATE: u8 = 6;
    pub const SCALE: u8 = 7;
    pub const ROTATE: u8 = 8;
    pub const SKEW: u8 = 9;
    pub const CONCAT: u8 = 10;
    pub const SET_MATRIX: u8 = 11;
    pub const CLIP_RECT: u8 = 12;
    pub const CLIP_PATH: u8 = 13;
    pub const DRAW_COLOR: u8 = 14;
    pub const DRAW_PAINT: u8 = 15;
    pub const DRAW_RECT: u8 = 16;
    pub const DRAW_RRECT: u8 = 17;
    pub const DRAW_OVAL: u8 = 18;
    pub const DRAW_CIRCLE: u8 = 19;
    pub const DRAW_ARC: u8 = 20;
    pub const DRAW_LINE: u8 = 21;
    pub const DRAW_POINTS: u8 = 22;
    pub const DRAW_PATH: u8 = 23;
    pub const DRAW_TEXT: u8 = 24;
    pub const PAINT: u8 = 25;
    pub const DRAW_IMAGE_RECT: u8 = 26;
    pub const DRAW_IMAGE_LATTICE: u8 = 27;
    pub const DRAW_RENDER_NODE: u8 = 28;
    pub const DRAW_SHADOW: u8 = 29;
    pub const SAVE_LAYER_EFFECT: u8 = 30;
    pub const REORDER_BEGIN: u8 = 31;
    pub const REORDER_END: u8 = 32;
}

/// Render effect nesting limit (`RenderEffect` chains); deeper records are malformed.
const MAX_EFFECT_DEPTH: u32 = 16;

/// `Paint.FILTER_BITMAP_FLAG`.
const FILTER_BITMAP_FLAG: i32 = 2;
const UNDERLINE_TEXT_FLAG: i32 = 8;
const STRIKE_THRU_TEXT_FLAG: i32 = 16;

/// Underline and strike-through of a text run `advance` px wide drawn at `at`, as filled
/// rects in the text's paint (hwui `drawTextDecorations`).
fn draw_decorations(canvas: &Canvas, slot: &Slot, font: &Font, at: Point, advance: f32) {
    let [under_pos, under_thick, strike_pos, strike_thick] = text::decorations(font);
    let mut paint = slot.paint.clone();
    paint.set_style(PaintStyle::Fill);
    let line = |pos: f32, thick: f32| {
        let top = at.y + pos;
        canvas.draw_rect(Rect::new(at.x, top, at.x + advance, top + thick), &paint);
    };
    if slot.decorations & UNDERLINE_TEXT_FLAG != 0 {
        line(under_pos, under_thick);
    }
    if slot.decorations & STRIKE_THRU_TEXT_FLAG != 0 {
        line(strike_pos, strike_thick);
    }
}
/// Shader record kind of `BitmapShader`.
const SHADER_IMAGE: i32 = 4;
const TILE_MODES: [TileMode; 4] = [
    TileMode::Clamp,
    TileMode::Repeat,
    TileMode::Mirror,
    TileMode::Decal,
];

/// `SkBlendMode` by ordinal (`android.graphics.BlendMode` uses the same order).
const BLEND_MODES: [BlendMode; 29] = [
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

/// A malformed op buffer: the byte offset of the op that failed to decode.
#[derive(Debug, PartialEq)]
pub(crate) struct Malformed {
    pub offset: usize,
}

impl fmt::Display for Malformed {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        write!(f, "malformed display list at byte {}", self.offset)
    }
}

/// A decode failure inside the current op; [`replay`] turns it into [`Malformed`].
struct Bad;

type R<T> = Result<T, Bad>;

struct Reader<'a> {
    buf: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn word(&mut self) -> R<[u8; 4]> {
        let w = self.buf.get(self.pos..self.pos + 4).ok_or(Bad)?;
        self.pos += 4;
        Ok([w[0], w[1], w[2], w[3]])
    }

    fn i(&mut self) -> R<i32> {
        self.word().map(i32::from_le_bytes)
    }

    fn f(&mut self) -> R<f32> {
        self.word().map(f32::from_le_bytes)
    }

    fn bool(&mut self) -> R<bool> {
        match self.i()? {
            0 => Ok(false),
            1 => Ok(true),
            _ => Err(Bad),
        }
    }

    fn rect(&mut self) -> R<Rect> {
        Ok(Rect::new(self.f()?, self.f()?, self.f()?, self.f()?))
    }

    fn point(&mut self) -> R<Point> {
        Ok(Point::new(self.f()?, self.f()?))
    }

    fn matrix(&mut self) -> R<Matrix> {
        let mut v = [0.0; 9];
        for x in &mut v {
            *x = self.f()?;
        }
        Ok(Matrix::new_all(
            v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8],
        ))
    }

    /// A count of `elem`-byte items that must fit in the rest of the buffer.
    fn count(&mut self, elem: usize) -> R<usize> {
        let n = usize::try_from(self.i()?).map_err(|_| Bad)?;
        if n.checked_mul(elem).ok_or(Bad)? > self.buf.len() - self.pos {
            return Err(Bad);
        }
        Ok(n)
    }

    /// `n` bytes, then padding to 4.
    fn bytes(&mut self, n: usize) -> R<&'a [u8]> {
        let padded = n.checked_add(3).ok_or(Bad)? & !3;
        let end = self.pos.checked_add(padded).ok_or(Bad)?;
        let b = self.buf.get(self.pos..end).ok_or(Bad)?;
        self.pos = end;
        Ok(&b[..n])
    }
}

fn pick<T: Copy>(table: &[T], i: i32) -> R<T> {
    usize::try_from(i)
        .ok()
        .and_then(|i| table.get(i))
        .copied()
        .ok_or(Bad)
}

struct Slot {
    paint: Paint,
    font: Option<Font>,
    /// Shaping parameters; `bidi` is set per draw.
    text: Style,
    /// 0 left, 1 center, 2 right.
    align: u8,
    /// `UNDERLINE_TEXT_FLAG`, `STRIKE_THRU_TEXT_FLAG`.
    decorations: i32,
    /// Bilinear bitmap sampling (`FILTER_BITMAP_FLAG`).
    filter: bool,
}

/// One list of a frame.
#[derive(Clone, Copy)]
pub(crate) struct List<'a> {
    pub ops: &'a [u8],
    /// The list's object table.
    pub images: &'a [Option<Image>],
    /// The frame list of each node table entry; 0 (the root, never a node) draws nothing.
    pub nodes: &'a [i32],
    /// For a node's list, the ops applying the node's properties.
    pub prologue: &'a [u8],
    /// For a node's list, the node's Z (elevation + translationZ).
    pub z: f32,
}

/// hwui's `MathUtils::isZero` tolerance for Z.
const Z_EPSILON: f32 = 0.001;

/// A render node drawn in a reorder section: its frame list, Z and recorded matrix.
struct Reordered {
    target: i32,
    z: f32,
    matrix: Matrix,
}

/// The paint slots of one list being replayed.
struct Scope {
    slots: [Slot; SLOTS],
    defined: u16,
    /// The open reorder section's nodes sorted by Z, while `in_section`.
    section: Vec<Reordered>,
    in_section: bool,
}

impl Default for Scope {
    fn default() -> Self {
        Scope {
            slots: std::array::from_fn(|_| Slot {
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
            }),
            defined: 0,
            section: Vec::new(),
            in_section: false,
        }
    }
}

fn sampling(filter: bool) -> SamplingOptions {
    let mode = if filter {
        FilterMode::Linear
    } else {
        FilterMode::Nearest
    };
    SamplingOptions::new(mode, MipmapMode::None)
}

/// Paint slots and scratch buffers, reused across replays on a thread.
struct Replayer {
    /// Paint slots per render node nesting level; `depth` is the list being replayed.
    scopes: Vec<Scope>,
    depth: usize,
    colors: Vec<Color4f>,
    floats: Vec<f32>,
    points: Vec<Point>,
    divs: Vec<i32>,
    /// The paint of image ops recorded without one.
    plain: Paint,
    units: Vec<u16>,
    /// Whether the node whose prologue is being replayed is drawn in a reorder section.
    z_section: bool,
}

impl Default for Replayer {
    fn default() -> Self {
        Replayer {
            scopes: vec![Scope::default()],
            depth: 0,
            colors: Vec::new(),
            floats: Vec::new(),
            points: Vec::new(),
            divs: Vec::new(),
            plain: Paint::default(),
            units: Vec::new(),
            z_section: false,
        }
    }
}

thread_local! {
    static REPLAYER: RefCell<Replayer> = RefCell::default();
}

/// Replays `ops` into `canvas`, with `images` as the list's object table: a frame of one list
/// that draws no render nodes.
pub(crate) fn replay(
    ops: &[u8],
    images: &[Option<Image>],
    canvas: &Canvas,
) -> Result<(), Malformed> {
    let list = List {
        ops,
        images,
        nodes: &[],
        prologue: &[],
        z: 0.0,
    };
    replay_frame(&[list], canvas)
}

/// Replays the root list of `frame` (and the nodes it draws) into `canvas`. The list's save
/// count 1 and identity matrix map to the canvas state on entry, which is restored on return,
/// success or not. A malformed nested list fails the root op that draws it.
pub(crate) fn replay_frame(frame: &[List], canvas: &Canvas) -> Result<(), Malformed> {
    let Some(root) = frame.first() else {
        return Ok(());
    };
    REPLAYER.with_borrow_mut(|r| {
        r.depth = 0;
        r.scopes[0].defined = 0;
        r.run(frame, root, canvas)
            .map_err(|offset| Malformed { offset })
    })
}

impl Replayer {
    /// Replays `list` at the current depth (fresh paint slots); `Err` is the failing op's offset.
    fn run(&mut self, frame: &[List], list: &List, canvas: &Canvas) -> Result<(), usize> {
        self.scopes[self.depth].in_section = false;
        let base = canvas.save();
        let initial = canvas.local_to_device();
        let mut rd = Reader {
            buf: list.ops,
            pos: 0,
        };
        let mut result = Ok(());
        while rd.pos < list.ops.len() {
            let at = rd.pos;
            if self
                .op(&mut rd, frame, list, canvas, base, &initial)
                .is_err()
            {
                result = Err(at);
                break;
            }
        }
        canvas.restore_to_count(base);
        result
    }

    /// `REORDER_BEGIN`: reads the section's nodes from its end op, draws those of negative Z
    /// and opens the section. A section never ended (offset -1) draws its nodes in order.
    fn reorder_begin(
        &mut self,
        rd: &mut Reader,
        frame: &[List],
        list: &List,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        let end = rd.i()?;
        if end < 0 {
            return Ok(());
        }
        let end = usize::try_from(end).map_err(|_| Bad)?;
        if end < rd.pos || end >= list.ops.len() {
            return Err(Bad);
        }
        let mut er = Reader {
            buf: list.ops,
            pos: end,
        };
        if er.i()? as u8 != op::REORDER_END {
            return Err(Bad);
        }
        let n = er.count(40)?;
        let mut section = std::mem::take(&mut self.scopes[self.depth].section);
        section.clear();
        let mut read = || -> R<()> {
            for _ in 0..n {
                let target = pick(list.nodes, er.i()?)?;
                let matrix = er.matrix()?;
                section.push(Reordered {
                    target,
                    z: node_z(frame, target),
                    matrix,
                });
            }
            Ok(())
        };
        let mut result = read();
        if result.is_ok() {
            // Stable: equal Z keeps recording order.
            section.sort_by(|a, b| a.z.total_cmp(&b.z));
            result = self.draw_reordered(
                &section,
                |z| z < -Z_EPSILON,
                false,
                frame,
                list,
                canvas,
                initial,
            );
        }
        let scope = &mut self.scopes[self.depth];
        scope.section = section;
        scope.in_section = result.is_ok();
        result
    }

    /// Draws the nodes of `section` whose Z is `want`ed, each under the list's initial matrix
    /// times its recorded one; `shadows` as `DRAW_RENDER_NODE`'s reorder flag.
    #[allow(clippy::too_many_arguments)]
    fn draw_reordered(
        &mut self,
        section: &[Reordered],
        want: impl Fn(f32) -> bool,
        shadows: bool,
        frame: &[List],
        list: &List,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        for node in section.iter().filter(|n| want(n.z)) {
            let save = canvas.save();
            canvas.set_matrix(&M44::concat(initial, &M44::from(&node.matrix)));
            let result = self.draw_node(frame, list, node.target, shadows, canvas, initial);
            canvas.restore_to_count(save);
            result?;
        }
        Ok(())
    }

    /// `DRAW_RENDER_NODE` of frame list `target` from `list`.
    fn draw_node(
        &mut self,
        frame: &[List],
        list: &List,
        target: i32,
        z_section: bool,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        if target == 0 {
            return Ok(());
        }
        let node = usize::try_from(target)
            .ok()
            .and_then(|i| frame.get(i))
            .ok_or(Bad)?;
        if self.depth + 1 >= MAX_DEPTH {
            return Ok(());
        }
        let save = canvas.save();
        let mut rd = Reader {
            buf: node.prologue,
            pos: 0,
        };
        let mut result = Ok(());
        self.z_section = z_section;
        while result.is_ok() && rd.pos < node.prologue.len() {
            result = self.op(&mut rd, frame, list, canvas, save, initial);
        }
        self.z_section = false;
        if result.is_ok() {
            self.depth += 1;
            if self.scopes.len() == self.depth {
                self.scopes.push(Scope::default());
            }
            self.scopes[self.depth].defined = 0;
            result = self.run(frame, node, canvas).map_err(|_| Bad);
            self.depth -= 1;
        }
        canvas.restore_to_count(save);
        result
    }

    fn slot(&self, s: usize) -> R<&Slot> {
        let scope = &self.scopes[self.depth];
        if s < SLOTS && scope.defined & (1 << s) != 0 {
            Ok(&scope.slots[s])
        } else {
            Err(Bad)
        }
    }

    /// The paint of an image op's `slot + 1` header arg (0: none).
    fn image_paint(&self, arg: usize) -> R<Option<&Slot>> {
        if arg == 0 {
            Ok(None)
        } else {
            self.slot(arg - 1).map(Some)
        }
    }

    fn op(
        &mut self,
        rd: &mut Reader,
        frame: &[List],
        list: &List,
        canvas: &Canvas,
        base: usize,
        initial: &M44,
    ) -> R<()> {
        let images = list.images;
        let header = rd.i()? as u32;
        let code = header as u8;
        let arg = (header >> 8) as usize;
        match code {
            op::SAVE => {
                canvas.save();
            }
            op::SAVE_LAYER => {
                let bounds = rd.rect()?;
                let has_bounds = rd.bool()?;
                let mut rec = SaveLayerRec::default();
                if has_bounds {
                    rec = rec.bounds(&bounds);
                }
                if arg > 0 {
                    rec = rec.paint(&self.slot(arg - 1)?.paint);
                }
                canvas.save_layer(&rec);
            }
            op::SAVE_LAYER_ALPHA => {
                let bounds = rd.rect()?;
                let has_bounds = rd.bool()?;
                let alpha = rd.i()?;
                if !(0..=255).contains(&alpha) {
                    return Err(Bad);
                }
                canvas.save_layer_alpha(has_bounds.then_some(bounds), alpha as u32);
            }
            op::RESTORE => {
                if canvas.save_count() > base + 1 {
                    canvas.restore();
                }
            }
            op::RESTORE_TO_COUNT => {
                let n = usize::try_from(rd.i()?).map_err(|_| Bad)?;
                canvas.restore_to_count(base + n.max(1));
            }
            op::TRANSLATE => {
                canvas.translate(rd.point()?);
            }
            op::SCALE => {
                let (sx, sy) = (rd.f()?, rd.f()?);
                canvas.scale((sx, sy));
            }
            op::ROTATE => {
                canvas.rotate(rd.f()?, None);
            }
            op::SKEW => {
                let (sx, sy) = (rd.f()?, rd.f()?);
                canvas.skew((sx, sy));
            }
            op::CONCAT => {
                canvas.concat(&rd.matrix()?);
            }
            op::SET_MATRIX => {
                let m = M44::from(rd.matrix()?);
                canvas.set_matrix(&M44::concat(initial, &m));
            }
            op::CLIP_RECT => {
                let r = rd.rect()?;
                let op = clip_op(rd)?;
                canvas.clip_rect(r, op, false);
            }
            op::CLIP_PATH => {
                let op = clip_op(rd)?;
                canvas.clip_path(&read_path(rd)?, op, true);
            }
            op::DRAW_COLOR => {
                let color = Color::new(rd.i()? as u32);
                let mode = pick(&BLEND_MODES, rd.i()?)?;
                canvas.draw_color(color, mode);
            }
            op::DRAW_PAINT => {
                canvas.draw_paint(&self.slot(arg)?.paint);
            }
            op::DRAW_RECT => {
                let r = rd.rect()?;
                canvas.draw_rect(r, &self.slot(arg)?.paint);
            }
            op::DRAW_OVAL => {
                let r = rd.rect()?;
                canvas.draw_oval(r, &self.slot(arg)?.paint);
            }
            op::DRAW_RRECT => {
                let r = rd.rect()?;
                let (rx, ry) = (rd.f()?, rd.f()?);
                canvas.draw_rrect(RRect::new_rect_xy(r, rx, ry), &self.slot(arg)?.paint);
            }
            op::DRAW_CIRCLE => {
                let c = rd.point()?;
                let radius = rd.f()?;
                canvas.draw_circle(c, radius, &self.slot(arg)?.paint);
            }
            op::DRAW_ARC => {
                let r = rd.rect()?;
                let (start, sweep) = (rd.f()?, rd.f()?);
                let center = rd.bool()?;
                canvas.draw_arc(r, start, sweep, center, &self.slot(arg)?.paint);
            }
            op::DRAW_LINE => {
                let (a, b) = (rd.point()?, rd.point()?);
                canvas.draw_line(a, b, &self.slot(arg)?.paint);
            }
            op::DRAW_POINTS => {
                let mode = pick(&[PointMode::Points, PointMode::Lines], rd.i()?)?;
                let n = rd.count(4)?;
                if n % 2 != 0 {
                    return Err(Bad);
                }
                self.points.clear();
                for _ in 0..n / 2 {
                    self.points.push(rd.point()?);
                }
                canvas.draw_points(mode, &self.points, &self.slot(arg)?.paint);
            }
            op::DRAW_PATH => {
                let path = read_path(rd)?;
                canvas.draw_path(&path, &self.slot(arg)?.paint);
            }
            op::DRAW_TEXT => {
                let origin = rd.point()?;
                let bidi = rd.i()?;
                let n = rd.count(2)?;
                let units = rd.bytes(2 * n)?;
                self.units.clear();
                self.units.extend(
                    units
                        .as_chunks::<2>()
                        .0
                        .iter()
                        .map(|c| u16::from_le_bytes([c[0], c[1]])),
                );
                if !(0..=5).contains(&bidi) {
                    return Err(Bad);
                }
                let slot = self.slot(arg)?;
                let Some(font) = &slot.font else {
                    return Err(Bad);
                };
                let style = Style { bidi, ..slot.text };
                let shaped = text::shape(&self.units, &style).ok_or(Bad)?;
                let dx = match slot.align {
                    1 => -shaped.advance / 2.0,
                    2 => -shaped.advance,
                    _ => 0.0,
                };
                let at = origin + Point::new(dx, 0.0);
                if let Some(blob) = shaped.blob() {
                    canvas.draw_text_blob(blob, at, &slot.paint);
                }
                if slot.decorations != 0 {
                    draw_decorations(canvas, slot, font, at, shaped.advance);
                }
            }
            op::DRAW_IMAGE_RECT => {
                let image = object(images, rd.i()?)?;
                let (src, dst) = (rd.rect()?, rd.rect()?);
                let slot = self.image_paint(arg)?;
                if let Some(image) = image {
                    canvas.draw_image_rect_with_sampling_options(
                        image,
                        Some((&src, SrcRectConstraint::Fast)),
                        dst,
                        sampling(slot.is_some_and(|s| s.filter)),
                        slot.map_or(&self.plain, |s| &s.paint),
                    );
                }
            }
            op::DRAW_IMAGE_LATTICE => {
                let image = object(images, rd.i()?)?;
                let nx = rd.count(4)?;
                let ny = rd.count(4)?;
                let dst = rd.rect()?;
                self.divs.clear();
                for _ in 0..nx + ny {
                    self.divs.push(rd.i()?);
                }
                let slot = self.image_paint(arg)?;
                if let Some(image) = image {
                    let (x_divs, y_divs) = self.divs.split_at(nx);
                    let lattice = Lattice {
                        x_divs,
                        y_divs,
                        rect_types: None,
                        bounds: None,
                        colors: None,
                    };
                    let filter = if slot.is_some_and(|s| s.filter) {
                        FilterMode::Linear
                    } else {
                        FilterMode::Nearest
                    };
                    canvas.draw_image_lattice(image, &lattice, dst, filter, slot.map(|s| &s.paint));
                }
            }
            op::PAINT => {
                if arg >= SLOTS {
                    return Err(Bad);
                }
                self.read_paint(rd, images, arg)?;
                self.scopes[self.depth].defined |= 1 << arg;
            }
            op::DRAW_RENDER_NODE => {
                let target = pick(list.nodes, rd.i()?)?;
                // In a reorder section, a node off the Z plane draws at a barrier instead.
                if !(arg == 1
                    && self.scopes[self.depth].in_section
                    && node_z(frame, target).abs() > Z_EPSILON)
                {
                    self.draw_node(frame, list, target, arg == 1, canvas, initial)?;
                }
            }
            op::REORDER_BEGIN => self.reorder_begin(rd, frame, list, canvas, initial)?,
            op::REORDER_END => {
                let n = rd.count(40)?;
                rd.pos += 40 * n;
                let scope = &mut self.scopes[self.depth];
                if scope.in_section {
                    scope.in_section = false;
                    let section = std::mem::take(&mut scope.section);
                    let result = self.draw_reordered(
                        &section,
                        |z| z > Z_EPSILON,
                        true,
                        frame,
                        list,
                        canvas,
                        initial,
                    );
                    self.scopes[self.depth].section = section;
                    result?;
                }
            }
            op::DRAW_SHADOW => draw_shadow(rd, canvas, arg == 0 || self.z_section)?,
            op::SAVE_LAYER_EFFECT => {
                let bounds = rd.rect()?;
                let alpha = rd.i()?;
                if !(0..=255).contains(&alpha) {
                    return Err(Bad);
                }
                let mut paint = Paint::default();
                paint.set_alpha(alpha as u8);
                match rd.i()? {
                    0 => {}
                    b => {
                        paint.set_blend_mode(pick(&BLEND_MODES, b - 1)?);
                    }
                }
                paint.set_color_filter(read_color_filter(rd)?);
                paint.set_image_filter(read_effect(rd, 0)?);
                canvas.save_layer(&SaveLayerRec::default().bounds(&bounds).paint(&paint));
            }
            _ => return Err(Bad),
        }
        Ok(())
    }

    /// Decodes a paint record (`Paint.write`) into slot `s`.
    fn read_paint(&mut self, rd: &mut Reader, images: &[Option<Image>], s: usize) -> R<()> {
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
        let shader = self.read_shader(rd, images)?;
        let filter = read_color_filter(rd)?;
        let shadow = read_shadow(rd)?;
        let path_effect = read_path_effect(rd, 0)?;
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
            .set_path_effect(path_effect);
        Ok(())
    }

    /// Decodes a shader record (`Shader.writeGradient`, `BitmapShader.write`, or kind 0 for
    /// none).
    fn read_shader(&mut self, rd: &mut Reader, images: &[Option<Image>]) -> R<Option<Shader>> {
        let kind = rd.i()?;
        if kind == 0 {
            return Ok(None);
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

/// The Z of frame list `target`'s node (0 for none).
fn node_z(frame: &[List], target: i32) -> f32 {
    usize::try_from(target)
        .ok()
        .and_then(|i| frame.get(i))
        .map_or(0.0, |l| l.z)
}

/// Entry `i` of the object table; `Ok(None)` for a recycled bitmap.
fn object(images: &[Option<Image>], i: i32) -> R<Option<&Image>> {
    usize::try_from(i)
        .ok()
        .and_then(|i| images.get(i))
        .map(Option::as_ref)
        .ok_or(Bad)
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

/// `DRAW_SHADOW`: the ambient and spot shadow of an outline at height `z` under a light in
/// device space, as hwui draws elevation shadows (`SkShadowUtils::DrawShadow`, analytic for
/// round rects).
/// Not drawn (read only) unless `draw`.
fn draw_shadow(rd: &mut Reader, canvas: &Canvas, draw: bool) -> R<()> {
    let light = Point3::new(rd.f()?, rd.f()?, rd.f()?);
    let light_radius = rd.f()?;
    let z = rd.f()?;
    let ambient = Color::new(rd.i()? as u32);
    let spot = Color::new(rd.i()? as u32);
    let flags = if rd.bool()? {
        ShadowFlags::TRANSPARENT_OCCLUDER
    } else {
        ShadowFlags::empty()
    };
    let path = match rd.i()? {
        0 => {
            let r = rd.rect()?;
            let radius = rd.f()?;
            Path::rrect(RRect::new_rect_xy(r, radius, radius), None)
        }
        1 => read_path(rd)?,
        _ => return Err(Bad),
    };
    if !draw {
        return Ok(());
    }
    shadow_utils::draw_shadow(
        canvas,
        &path,
        Point3::new(0.0, 0.0, z),
        light,
        light_radius,
        ambient,
        spot,
        flags,
    );
    Ok(())
}

/// Decodes an effect record (`RenderEffect.write`) into an image filter; `None` is the layer's
/// own content. Blur radii convert to sigma as hwui does.
fn read_effect(rd: &mut Reader, depth: u32) -> R<Option<ImageFilter>> {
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

fn clip_op(rd: &mut Reader) -> R<ClipOp> {
    pick(&[ClipOp::Difference, ClipOp::Intersect], rd.i()?)
}

/// Decodes two path records (`Path.write`) written back to back, as `Path.op` sends them.
pub(super) fn read_two_paths(buf: &[u8]) -> Option<(Path, Path)> {
    let mut rd = Reader { buf, pos: 0 };
    let a = read_path(&mut rd).ok()?;
    let b = read_path(&mut rd).ok()?;
    (rd.pos == buf.len()).then_some((a, b))
}

/// Decodes a path record (`Path.write`).
fn read_path(rd: &mut Reader) -> R<Path> {
    let fill = pick(
        &[
            PathFillType::Winding,
            PathFillType::EvenOdd,
            PathFillType::InverseWinding,
            PathFillType::InverseEvenOdd,
        ],
        rd.i()?,
    )?;
    let n_verbs = rd.count(1)?;
    let n_coords = rd.i()?;
    let verbs = rd.bytes(n_verbs)?;
    let coords_start = rd.pos;
    let mut b = PathBuilder::new();
    b.set_fill_type(fill);
    for &v in verbs {
        match v {
            0 => {
                b.move_to(rd.point()?);
            }
            1 => {
                b.line_to(rd.point()?);
            }
            2 => {
                let (p1, p2) = (rd.point()?, rd.point()?);
                b.quad_to(p1, p2);
            }
            3 => {
                let (p1, p2, w) = (rd.point()?, rd.point()?, rd.f()?);
                b.conic_to(p1, p2, w);
            }
            4 => {
                let (p1, p2, p3) = (rd.point()?, rd.point()?, rd.point()?);
                b.cubic_to(p1, p2, p3);
            }
            5 => {
                b.close();
            }
            _ => return Err(Bad),
        }
    }
    if i64::from(n_coords) * 4 != (rd.pos - coords_start) as i64 {
        return Err(Bad);
    }
    Ok(b.detach())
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

/// Decodes a color filter record (kind 0 none, 1 blend color + mode).
fn read_color_filter(rd: &mut Reader) -> R<Option<ColorFilter>> {
    match rd.i()? {
        0 => Ok(None),
        1 => {
            let color = Color::new(rd.i()? as u32);
            let mode = pick(&BLEND_MODES, rd.i()?)?;
            Ok(color_filters::blend(color, mode))
        }
        _ => Err(Bad),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use skia_safe::surfaces;

    /// Builds op buffers the way `DisplayList` does.
    #[derive(Default)]
    struct Ops(Vec<u8>);

    impl Ops {
        fn op(&mut self, code: u8, arg: u32) -> &mut Self {
            self.i((code as u32 | arg << 8) as i32)
        }
        fn i(&mut self, v: i32) -> &mut Self {
            self.0.extend(v.to_le_bytes());
            self
        }
        fn f(&mut self, v: f32) -> &mut Self {
            self.0.extend(v.to_le_bytes());
            self
        }
        /// A plain fill paint with `color` in `slot`, optionally with a 2-stop linear gradient.
        fn paint(&mut self, slot: u32, color: u32, gradient: Option<[f32; 4]>) -> &mut Self {
            let typeface = text::typeface_id("sans-serif", 400, false).unwrap();
            self.op(op::PAINT, slot)
                .i(color as i32)
                .i(1)
                .i(0)
                .f(0.0)
                .f(4.0);
            self.f(20.0).f(1.0).f(0.0).f(0.0).i(typeface).i(0);
            match gradient {
                None => self.i(0),
                Some(g) => {
                    self.i(1).i(0).i(2);
                    for v in g {
                        self.f(v);
                    }
                    self.i(0)
                        .i(0xFFFF0000u32 as i32)
                        .i(0xFF0000FFu32 as i32)
                        .i(0)
                }
            };
            self.i(0).f(0.0).i(0)
        }
    }

    /// Replays `ops` onto a 64x64 surface; returns the result and ARGB pixels.
    fn render(ops: &[u8]) -> (Result<(), Malformed>, Vec<u32>) {
        render_with(ops, &[])
    }

    fn render_with(ops: &[u8], images: &[Option<Image>]) -> (Result<(), Malformed>, Vec<u32>) {
        let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
        let r = replay(ops, images, s.canvas());
        assert_eq!(s.canvas().save_count(), 1, "replay must restore the canvas");
        let pm = s.peek_pixels().unwrap();
        let px = (0..64 * 64)
            .map(|i| {
                let c = pm.get_color((i % 64, i / 64));
                u32::from(c.a()) << 24
                    | u32::from(c.r()) << 16
                    | u32::from(c.g()) << 8
                    | u32::from(c.b())
            })
            .collect();
        (r, px)
    }

    fn sample() -> Ops {
        let mut o = Ops::default();
        o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
        o.paint(0, 0xFF00FF00, None);
        o.op(op::SAVE, 0);
        o.op(op::CLIP_RECT, 0).f(0.0).f(0.0).f(32.0).f(64.0).i(1);
        o.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(32.0);
        o.op(op::RESTORE, 0);
        o.op(op::TRANSLATE, 0).f(32.0).f(32.0);
        // A triangle path: move, line, line, close.
        o.paint(1, 0xFF0000FF, None);
        o.op(op::DRAW_PATH, 1).i(0).i(4).i(6);
        o.0.extend([0, 1, 1, 5]);
        for v in [0.0, 0.0, 32.0, 0.0, 0.0, 32.0] {
            o.f(v);
        }
        o.paint(2, 0xFF000000, Some([-32.0, 0.0, 0.0, 0.0]));
        o.op(op::DRAW_RECT, 2).f(-32.0).f(16.0).f(0.0).f(32.0);
        o.op(op::DRAW_TEXT, 1).f(-30.0).f(-20.0).i(2).i(1).i(0x41);
        o
    }

    #[test]
    fn round_trip() {
        let (r, pixels) = render(&sample().0);
        assert_eq!(r, Ok(()));
        let px = |x: usize, y: usize| pixels[y * 64 + x];
        assert_eq!(px(10, 10), 0xFF00FF00, "clipped green rect, inside");
        assert_eq!(
            px(50, 10),
            0xFFFFFFFF,
            "clipped green rect, outside the clip"
        );
        assert_eq!(px(36, 36), 0xFF0000FF, "translated path");
        assert_eq!(px(60, 60), 0xFFFFFFFF, "outside the path");
        let left = px(1, 56);
        let right = px(30, 56);
        assert!(
            left >> 16 & 0xFF > 0xC0 && right & 0xFF > 0xC0,
            "{left:08x} {right:08x}"
        );
    }

    /// A 4x4 image: left half red, right half blue.
    fn halves() -> Image {
        let mut s = surfaces::raster_n32_premul((4, 4)).unwrap();
        s.canvas().clear(Color::RED);
        let mut p = Paint::default();
        p.set_color(Color::BLUE);
        s.canvas().draw_rect(Rect::new(2.0, 0.0, 4.0, 4.0), &p);
        s.image_snapshot()
    }

    #[test]
    fn draws_images_from_the_object_table() {
        let mut o = Ops::default();
        // Nearest-sampled 8x scale-up into the top-left quadrant.
        o.op(op::DRAW_IMAGE_RECT, 0).i(0);
        for v in [0.0, 0.0, 4.0, 4.0, 0.0, 0.0, 32.0, 32.0] {
            o.f(v);
        }
        // A lattice with one stretchable column and row, 1 px fixed borders.
        o.op(op::DRAW_IMAGE_LATTICE, 0).i(0).i(2).i(2);
        o.f(32.0).f(32.0).f(64.0).f(64.0).i(1).i(3).i(1).i(3);
        // A recycled bitmap draws nothing.
        o.op(op::DRAW_IMAGE_RECT, 0).i(1);
        for v in [0.0, 0.0, 4.0, 4.0, 0.0, 32.0, 32.0, 64.0] {
            o.f(v);
        }
        let (red, blue) = (0xFFFF0000, 0xFF0000FF);
        let (r, px) = render_with(&o.0, &[Some(halves()), None]);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x];
        assert_eq!((at(4, 4), at(28, 28)), (red, blue));
        assert_eq!(
            (at(32, 32), at(63, 63)),
            (red, blue),
            "fixed lattice corners"
        );
        assert_eq!(
            (at(40, 48), at(56, 48)),
            (red, blue),
            "stretched middle column halves"
        );
        assert_eq!(at(10, 40), 0, "recycled bitmap skipped");

        let mut bad = Ops::default();
        bad.op(op::DRAW_IMAGE_RECT, 0).i(2);
        for _ in 0..8 {
            bad.f(0.0);
        }
        assert_eq!(render_with(&bad.0, &[None]).0, Err(Malformed { offset: 0 }));
    }

    /// Replays `frame` onto a 64x64 surface; returns the result and ARGB pixels.
    #[test]
    fn draws_node_shadows_only_in_reorder_sections() {
        // Root: white; draws node 0 outside a reorder section at x 0, inside one at x 32.
        let mut root = Ops::default();
        root.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
        root.op(op::DRAW_RENDER_NODE, 0).i(0);
        root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
        root.op(op::DRAW_RENDER_NODE, 1).i(0);
        // Node: draws nothing; its prologue casts the shadow of a 16x16 square at z 8.
        let node = Ops::default();
        let mut prologue = Ops::default();
        prologue.op(op::TRANSLATE, 0).f(8.0).f(16.0);
        prologue
            .op(op::DRAW_SHADOW, 1)
            .f(32.0)
            .f(-64.0)
            .f(200.0)
            .f(100.0)
            .f(8.0);
        prologue.i(0x40000000).i(0x80000000u32 as i32).i(1).i(0);
        prologue.f(0.0).f(0.0).f(16.0).f(16.0).f(0.0);
        let none = Ops::default();
        let (root_refs, node_refs) = ([1], []);
        let frame = [
            list(&root, &root_refs, &none),
            list(&node, &node_refs, &prologue),
        ];
        let (r, px) = render_frame(&frame);
        assert_eq!(r, Ok(()));
        let red = |x: usize, y: usize| px[y * 64 + x] >> 16 & 0xff;
        assert_eq!(red(16, 34), 0xff, "no shadow outside a reorder section");
        assert!(red(48, 34) < 0xff, "shadow in a reorder section");
    }

    #[test]
    fn replays_effect_layers() {
        // A red 8x8 square in a layer blurred by radius 4, offset by 16 and faded to half.
        let mut o = Ops::default();
        o.op(op::SAVE_LAYER_EFFECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
        o.i(128).i(0).i(0);
        o.i(4).i(2).f(16.0).f(0.0).i(0); // chain: outer offset (input: content) ...
        o.i(1).f(4.0).f(4.0).i(3).i(0); // ... of an inner blur, decal edges
        o.paint(0, 0xFFFF0000, None);
        o.op(op::DRAW_RECT, 0).f(8.0).f(28.0).f(16.0).f(36.0);
        o.op(op::RESTORE, 0);
        let (r, px) = render(&o.0);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x];
        assert_eq!(at(12, 32), 0, "moved right by the offset");
        let center = at(28, 32);
        assert!(
            center >> 24 > 0 && center >> 24 < 0x80,
            "blurred and faded: {center:08x}"
        );
        assert!(at(28, 25) >> 24 > 0, "blur spreads past the square");

        // Effect chains nest at most MAX_EFFECT_DEPTH deep.
        let mut deep = Ops::default();
        deep.op(op::SAVE_LAYER_EFFECT, 0)
            .f(0.0)
            .f(0.0)
            .f(8.0)
            .f(8.0);
        deep.i(255).i(0).i(0);
        for _ in 0..=MAX_EFFECT_DEPTH + 1 {
            deep.i(5);
        }
        deep.i(0);
        assert!(render(&deep.0).0.is_err());
    }

    fn render_frame(frame: &[List]) -> (Result<(), Malformed>, Vec<u32>) {
        let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
        let r = replay_frame(frame, s.canvas());
        assert_eq!(s.canvas().save_count(), 1, "replay must restore the canvas");
        let pm = s.peek_pixels().unwrap();
        let px = (0..64 * 64)
            .map(|i| {
                let c = pm.get_color((i % 64, i / 64));
                u32::from(c.a()) << 24
                    | u32::from(c.r()) << 16
                    | u32::from(c.g()) << 8
                    | u32::from(c.b())
            })
            .collect();
        (r, px)
    }

    fn list<'a>(ops: &'a Ops, nodes: &'a [i32], prologue: &'a Ops) -> List<'a> {
        List {
            ops: &ops.0,
            images: &[],
            nodes,
            prologue: &prologue.0,
            z: 0.0,
        }
    }

    #[test]
    fn sorts_reorder_sections_by_z() {
        // Root: a section drawing nodes of Z +1 (red), 0 (green) and -1 (blue) in that order,
        // overlapping, then (after the section) a node of Z +1 in order. Each node fills the
        // canvas from its recorded matrix: the green one recorded under a translation of 32.
        let mut root = Ops::default();
        root.op(op::REORDER_BEGIN, 0);
        let patch = root.0.len();
        root.i(-1);
        root.op(op::DRAW_RENDER_NODE, 1).i(0);
        root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
        root.op(op::DRAW_RENDER_NODE, 1).i(1);
        root.op(op::TRANSLATE, 0).f(-32.0).f(0.0);
        root.op(op::DRAW_RENDER_NODE, 1).i(2);
        let end = root.0.len() as i32;
        root.op(op::REORDER_END, 0).i(3);
        for (node, dx) in [(0, 0.0), (1, 32.0), (2, 0.0)] {
            root.i(node)
                .f(1.0)
                .f(0.0)
                .f(dx)
                .f(0.0)
                .f(1.0)
                .f(0.0)
                .f(0.0)
                .f(0.0)
                .f(1.0);
        }
        root.0[patch..patch + 4].copy_from_slice(&end.to_le_bytes());
        let node = |color: u32| {
            let mut n = Ops::default();
            n.paint(0, color, None);
            n.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(64.0).f(64.0);
            n
        };
        let (red, green, blue) = (node(0xFFFF0000), node(0xFF00FF00), node(0xFF0000FF));
        let none = Ops::default();
        let refs = [1, 2, 3];
        let leaf: [i32; 0] = [];
        let mut frame = [
            list(&root, &refs, &none),
            list(&red, &leaf, &none),
            list(&green, &leaf, &none),
            list(&blue, &leaf, &none),
        ];
        frame[1].z = 1.0;
        frame[3].z = -1.0;
        let (r, px) = render_frame(&frame);
        assert_eq!(r, Ok(()));
        // Blue first, green in order (from x 32), red last on top everywhere.
        assert_eq!(
            (px[10 * 64 + 8], px[10 * 64 + 40]),
            (0xFFFF0000, 0xFFFF0000)
        );

        // Red on the plane draws in order (first); blue still under it, green over it.
        frame[1].z = 0.0;
        let (r, px) = render_frame(&frame);
        assert_eq!(r, Ok(()));
        assert_eq!(
            (px[10 * 64 + 8], px[10 * 64 + 40]),
            (0xFFFF0000, 0xFF00FF00)
        );

        // A section never ended draws in order: blue last, on top.
        let mut open = Ops::default();
        open.op(op::REORDER_BEGIN, 0).i(-1);
        open.op(op::DRAW_RENDER_NODE, 1).i(0);
        open.op(op::DRAW_RENDER_NODE, 1).i(2);
        frame[0] = list(&open, &refs, &none);
        frame[1].z = 1.0;
        let (r, px) = render_frame(&frame);
        assert_eq!(r, Ok(()));
        assert_eq!(px[10 * 64 + 8], 0xFF0000FF);
    }

    #[test]
    fn replays_render_nodes() {
        // Root: slot 0 green; draws node 0 (frame list 1), moves right, draws it again, then
        // a green rect with its own slot 0, which the node's slot 0 must not have replaced.
        let mut root = Ops::default();
        root.paint(0, 0xFF00FF00, None);
        root.op(op::DRAW_RENDER_NODE, 0).i(0);
        root.op(op::TRANSLATE, 0).f(32.0).f(0.0);
        root.op(op::DRAW_RENDER_NODE, 0).i(0);
        root.op(op::DRAW_RENDER_NODE, 0).i(1);
        root.op(op::DRAW_RECT, 0).f(0.0).f(48.0).f(8.0).f(56.0);
        // Node: a red 16x16 square in its own slot 0, at (8, 8) by its prologue and clipped to
        // 8x8 there; it also draws itself (cut off by the nesting limit).
        let mut node = Ops::default();
        node.paint(0, 0xFFFF0000, None);
        node.op(op::DRAW_RECT, 0).f(0.0).f(0.0).f(16.0).f(16.0);
        node.op(op::DRAW_RENDER_NODE, 0).i(0);
        let mut prologue = Ops::default();
        prologue.op(op::TRANSLATE, 0).f(8.0).f(8.0);
        prologue
            .op(op::CLIP_RECT, 0)
            .f(0.0)
            .f(0.0)
            .f(8.0)
            .f(8.0)
            .i(1);
        let none = Ops::default();
        let (root_refs, node_refs) = ([1, 0], [1]);
        let frame = [
            list(&root, &root_refs, &none),
            list(&node, &node_refs, &prologue),
        ];
        let (r, px) = render_frame(&frame);
        assert_eq!(r, Ok(()));
        let at = |x: usize, y: usize| px[y * 64 + x];
        let red = 0xFFFF0000;
        assert_eq!((at(10, 10), at(42, 10)), (red, red), "node drawn twice");
        assert_eq!((at(18, 18), at(4, 4)), (0, 0), "node clip and position");
        assert_eq!(at(36, 50), 0xFF00FF00, "root slot 0 kept across the node");

        // A node reference past the frame fails the op that draws it.
        let mut bad = Ops::default();
        bad.op(op::DRAW_RENDER_NODE, 0).i(0);
        let bad_refs = [5];
        let frame = [list(&bad, &bad_refs, &none)];
        assert_eq!(render_frame(&frame).0, Err(Malformed { offset: 0 }));
    }

    #[test]
    fn draws_shadows_away_from_the_light() {
        let mut o = Ops::default();
        o.op(op::DRAW_COLOR, 0).i(0xFFFFFFFFu32 as i32).i(3);
        // Light above the canvas; a round rect at z 8 over y 16..40.
        o.op(op::DRAW_SHADOW, 0)
            .f(32.0)
            .f(-64.0)
            .f(200.0)
            .f(100.0)
            .f(8.0);
        o.i(0x40000000).i(0x80000000u32 as i32).i(0).i(0);
        o.f(16.0).f(16.0).f(48.0).f(40.0).f(4.0);
        let (r, px) = render(&o.0);
        assert_eq!(r, Ok(()));
        let red = |x: usize, y: usize| px[y * 64 + x] >> 16 & 0xff;
        let (above, below) = (red(32, 13), red(32, 43));
        assert!(
            below < above && above < 255,
            "above {above:x} below {below:x}"
        );
        assert_eq!(red(32, 63), 0xff, "far below stays clear");
    }

    #[test]
    fn rejects_malformed() {
        let typeface = text::typeface_id("sans-serif", 400, false).unwrap();
        let cases: Vec<Vec<u8>> = vec![
            Ops::default().op(99, 0).0.clone(),
            Ops::default()
                .op(op::DRAW_RECT, 3)
                .f(0.0)
                .f(0.0)
                .f(1.0)
                .f(1.0)
                .0
                .clone(),
            Ops::default().op(op::DRAW_COLOR, 0).i(0).i(29).0.clone(),
            Ops::default()
                .op(op::DRAW_POINTS, 0)
                .i(0)
                .i(i32::MAX)
                .0
                .clone(),
            Ops::default()
                .op(op::CLIP_PATH, 0)
                .i(1)
                .i(0)
                .i(1)
                .i(0)
                .i(9)
                .0
                .clone(),
            Ops::default().op(op::PAINT, 16).0.clone(),
            {
                let mut o = Ops::default();
                o.op(op::DRAW_SHADOW, 0).f(0.0).f(0.0).f(1.0).f(1.0).f(1.0);
                o.i(0).i(0).i(0).i(2);
                o.0
            },
            {
                let mut o = Ops::default();
                o.op(op::PAINT, 0).i(0).i(0).i(3).f(0.0).f(4.0);
                o.f(12.0).f(1.0).f(0.0).f(0.0).i(typeface).i(0).i(0).i(0);
                o.0
            },
        ];
        for (k, c) in cases.iter().enumerate() {
            assert_eq!(render(c).0, Err(Malformed { offset: 0 }), "case {k}");
        }
    }

    #[test]
    fn truncation_and_noise_never_panic() {
        let ops = sample().0;
        for n in 0..ops.len() {
            let _ = render(&ops[..n]);
        }
        let mut x = 0x2545F491u32;
        let mut noisy = ops.clone();
        for _ in 0..500 {
            x ^= x << 13;
            x ^= x >> 17;
            x ^= x << 5;
            let i = x as usize % noisy.len();
            noisy[i] = (x >> 8) as u8;
            let _ = render(&noisy);
        }
    }
}
