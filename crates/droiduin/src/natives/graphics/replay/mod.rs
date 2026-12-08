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
//! shadow (in its prologue) is drawn only when the node is drawn in a reorder section, under
//! the frame's [`Light`].
//!
//! `REORDER_BEGIN` / `REORDER_END` bound a reorder section (`Canvas.enableZ`), drawn as hwui's
//! reorder barriers: the end op lists the section's nodes with their recorded matrices; nodes
//! of negative Z draw at the begin op sorted by Z, those of non-zero Z are skipped in order,
//! and those of positive Z draw at the end op sorted by Z (ties in recording order), shadows of
//! casters at about the same Z first. `PROJECTION` (first in a node's prologue) marks nodes
//! drawn backwards onto an ancestor's background ([`nodes`]).
//!
//! Paint draws follow hwui's `SkiaCanvas::applyLooper`: a paint with a shadow layer draws the
//! same thing first, offset, with the shadow paint (`BlurDrawLooper`: the shadow color replaces
//! the paint's, and a blur mask filter). `MODULATE_ALPHA` (a view or render node without
//! overlapping rendering) multiplies the alpha of every draw's paint until the canvas restores
//! below it, as hwui's `AlphaFilterCanvas` does instead of a layer; layers' paints and elevation
//! shadows are not multiplied.
//!
//! A bitmap canvas (and a software layer) replays as Android's software canvas does: an
//! alpha-only bitmap drawn with a blur mask filter blurs the bitmap's alpha (the framework's
//! `SK_SUPPORT_LEGACY_ALPHA_BITMAP_AS_COVERAGE`). Elsewhere a bitmap's mask filter blurs its
//! destination rect, the image clipped to it, as Ganesh (hwui's renderer) and Skia's raster
//! backend both do.
//!
//! `SAVE_LAYER_EFFECT` is a render effect: a layer composited with an alpha, blend mode and
//! color filter through an image filter tree (`RenderEffect`). `LAYER`, the last op of a node's
//! prologue, draws the node through a compositing layer kept between frames ([`layers`]).
//!
//! `PUNCH_HOLE` erases a round rect (a SurfaceView's, hwui `SkiaCanvas::punchHole`); `HOLES`,
//! first in a node's prologue, says the node's list punches holes, which a compositing layer
//! around it punches into what it is drawn onto first ([`layers`]).
//!
//! Modules: `reader` (the record format), `paint` (paint, shader, filter and effect records),
//! `nodes` (render nodes, reorder sections and shadows), `layers` (kept layers); the op
//! dispatch is here.

mod fake_bold;
mod layers;
mod nodes;
mod paint;
mod reader;
#[cfg(test)]
mod tests;

use std::cell::RefCell;
use std::fmt;

use skia_safe::canvas::{PointMode, SaveLayerRec, SrcRectConstraint, lattice::Lattice};
use skia_safe::vertices::{Builder as VerticesBuilder, BuilderFlags, VertexMode};
use skia_safe::{
    BlendMode, BlurStyle, Canvas, ClipOp, Color, Color4f, ColorType, FilterMode, Font, Image,
    ImageFilter, M44, Matrix, OwnedCanvas, Paint, PaintStyle, Point, Point3, RRect, Rect, TileMode,
    image_filters,
};

use super::text::{self, Style};
pub(crate) use layers::stats as layer_stats;
use nodes::{Cull, Projection, Reordered, Z_EPSILON, draw_shadow, node_z, skip_projection};
use paint::{
    BLEND_MODES, STRIKE_THRU_TEXT_FLAG, Slot, UNDERLINE_TEXT_FLAG, read_color_filter, read_effect,
    sampling,
};
use reader::{Bad, R, Reader, pick, read_path};
pub(super) use reader::{read_one_path, read_two_paths};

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
    pub const CLIP_SHADER: u8 = 33;
    pub const DRAW_VERTICES: u8 = 34;
    pub const DRAW_GLYPHS: u8 = 35;
    pub const LAYER: u8 = 36;
    pub const MODULATE_ALPHA: u8 = 37;
    pub const CONCAT_44: u8 = 38;
    pub const PROJECTION: u8 = 39;
    pub const CLIP_RRECT: u8 = 40;
    pub const PUNCH_HOLE: u8 = 41;
    pub const HOLES: u8 = 42;
}

/// What a frame is replayed for.
#[derive(Clone, Copy, PartialEq, Debug)]
pub(crate) enum Target {
    /// A window's frame (and PNG renders): drawn as hwui's renderer draws.
    Window,
    /// A bitmap's pixels: drawn as Android's software canvas draws.
    Bitmap,
    /// A frame dump: as `Window`, with every layer drawn in place (none kept or composited
    /// from an image, so the picture holds all of the drawing).
    Dump,
}

/// A malformed op buffer: the byte offset of the root list's op that failed to decode, and
/// when the failure was in a render node it draws, where in that node.
#[derive(Debug, PartialEq)]
pub(crate) struct Malformed {
    pub offset: usize,
    pub node: Option<Fault>,
}

/// The innermost op that failed in a render node's list or its property prologue: the
/// list's id (`DisplayList` id), the op code and its byte offset there.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Fault {
    pub list: i32,
    pub op: u8,
    pub at: usize,
    pub prologue: bool,
}

impl fmt::Display for Malformed {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        write!(f, "malformed display list at byte {}", self.offset)?;
        if let Some(n) = self.node {
            let part = if n.prologue { "'s properties" } else { "" };
            write!(
                f,
                " (in render node list {}{part}: op {} at byte {})",
                n.list, n.op, n.at
            )?;
        }
        Ok(())
    }
}

/// The light render nodes' shadows are cast from (`droiduin.graphics.ShadowLight`'s frame
/// light): its position and radius in device px, and the ambient and spot shadow alpha
/// (0..255) that scale the nodes' shadow colors.
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Light {
    pub pos: Point3,
    pub radius: f32,
    pub ambient_alpha: i32,
    pub spot_alpha: i32,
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
    /// The `DisplayList`'s id, and its recording's version: keys of kept layers.
    pub id: i32,
    pub version: i32,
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
            slots: std::array::from_fn(|_| Slot::default()),
            defined: 0,
            section: Vec::new(),
            in_section: false,
        }
    }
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
    /// Glyph positions of fake-bold text draws ([`fake_bold::draw`]).
    bold_pos: RefCell<Vec<Point>>,
    /// Whether the node whose prologue is being replayed is drawn in a reorder section.
    z_section: bool,
    /// Whether a node's prologue is being replayed, and the `LAYER` op it ended with.
    in_prologue: bool,
    layer: Option<layers::Layer>,
    layers: layers::Layers,
    /// While a kept layer renders: the frame's device px to the layer's (shadow lights).
    light: Option<Matrix>,
    /// The frame's light; render nodes cast no shadows without one.
    frame_light: Option<Light>,
    /// The `MODULATE_ALPHA` multiplier of draws' paints, and the open multipliers: the save
    /// count each was set at (it ends when the canvas restores below) and the one before.
    alpha: f32,
    alphas: Vec<(usize, f32)>,
    /// Software canvas semantics (`Target::Bitmap`, software layers).
    software: bool,
    /// Layers drawn in place, not kept (`Target::Dump`).
    dumping: bool,
    /// A layer's holes pre-pass ([`layers`]): draws go to `void`, every other op to the
    /// canvas, so only the holes are drawn there.
    punching: bool,
    /// A canvas with no pixels, made once.
    void: Option<OwnedCanvas<'static>>,
    /// The frame's backward projections.
    projection: Projection,
    /// Off-screen nodes culled in a row.
    cull: Cull,
    /// The innermost failure in a render node this replay met, for [`Malformed`].
    fault: Option<Fault>,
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
            bold_pos: RefCell::new(Vec::new()),
            z_section: false,
            in_prologue: false,
            layer: None,
            layers: layers::Layers::default(),
            light: None,
            frame_light: None,
            alpha: 1.0,
            alphas: Vec::new(),
            software: false,
            dumping: false,
            punching: false,
            void: None,
            projection: Projection::default(),
            cull: Cull::default(),
            fault: None,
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
    target: Target,
) -> Result<(), Malformed> {
    let list = List {
        ops,
        images,
        nodes: &[],
        prologue: &[],
        z: 0.0,
        id: 0,
        version: 0,
    };
    replay_frame(&[list], canvas, target, None)
}

/// Replays the root list of `frame` (and the nodes it draws) into `canvas`, render nodes'
/// shadows under `light`. The list's save count 1 and identity matrix map to the canvas state
/// on entry, which is restored on return, success or not. A malformed nested list fails the
/// root op that draws it. One frame of the root list's kept layers ([`layers`]), except for a
/// dump.
pub(crate) fn replay_frame(
    frame: &[List],
    canvas: &Canvas,
    target: Target,
    light: Option<Light>,
) -> Result<(), Malformed> {
    let Some(root) = frame.first() else {
        return Ok(());
    };
    REPLAYER.with_borrow_mut(|r| {
        r.depth = 0;
        r.scopes[0].defined = 0;
        r.in_prologue = false;
        r.layer = None;
        r.light = None;
        r.frame_light = light;
        r.alpha = 1.0;
        r.alphas.clear();
        r.software = target == Target::Bitmap;
        r.dumping = target == Target::Dump;
        r.punching = false;
        r.projection.prepare(frame);
        r.cull.reset();
        r.fault = None;
        if !r.dumping {
            r.layers.begin(root.id);
        }
        let result = r.run(frame, root, canvas).map_err(|offset| Malformed {
            offset,
            node: r.fault,
        });
        if !r.dumping {
            r.layers.end();
        }
        result
    })
}

impl Replayer {
    /// Replays `list` at the current depth (fresh paint slots); `Err` is the failing op's offset.
    fn run(&mut self, frame: &[List], list: &List, canvas: &Canvas) -> Result<(), usize> {
        self.scopes[self.depth].in_section = false;
        self.cull.reset();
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
                if self.depth > 0 {
                    self.note_fault(list.id, list.ops, at, false);
                }
                result = Err(at);
                break;
            }
        }
        canvas.restore_to_count(base);
        self.end_alphas(canvas);
        result
    }

    /// Notes the op at `at` of `ops` (render node list `list`, or its prologue) as the failure,
    /// unless one nested deeper was noted first.
    fn note_fault(&mut self, list: i32, ops: &[u8], at: usize, prologue: bool) {
        if self.fault.is_none() {
            self.fault = Some(Fault {
                list,
                op: ops.get(at).copied().unwrap_or(0),
                at,
                prologue,
            });
        }
    }

    /// Ends the `MODULATE_ALPHA` multipliers set at save counts the canvas restored below.
    fn end_alphas(&mut self, canvas: &Canvas) {
        let count = canvas.save_count();
        while let Some(&(at, before)) = self.alphas.last() {
            if count >= at {
                break;
            }
            self.alpha = before;
            self.alphas.pop();
        }
    }

    /// Draws with `paint`, its alpha multiplied under `MODULATE_ALPHA` (hwui's
    /// `AlphaFilterCanvas::onFilter`, truncating).
    fn modulated<T>(&self, paint: &Paint, draw: impl Fn(&Paint) -> T) {
        if self.alpha < 1.0 {
            let mut p = paint.clone();
            p.set_alpha((paint.alpha() as f32 * self.alpha) as u8);
            draw(&p);
        } else {
            draw(paint);
        }
    }

    /// Draws with `slot`'s paint as hwui's `applyLooper`: the shadow layer first (offset, with
    /// the shadow paint), then the paint, each [`Self::modulated`].
    fn looped<T>(&self, canvas: &Canvas, slot: &Slot, draw: impl Fn(&Paint) -> T) {
        self.looped_masked(canvas, slot, |p, _| {
            draw(p);
        });
    }

    /// [`Self::looped`], also passing the blur (sigma, style) of each paint's mask filter.
    fn looped_masked(
        &self,
        canvas: &Canvas,
        slot: &Slot,
        draw: impl Fn(&Paint, Option<(f32, BlurStyle)>),
    ) {
        if let Some(offset) = slot.shadow {
            canvas.save();
            canvas.translate(offset);
            let mask = Some((slot.shadow_sigma, BlurStyle::Normal));
            self.modulated(&slot.shadow_paint, |p| draw(p, mask));
            canvas.restore();
        }
        self.modulated(&slot.paint, |p| draw(p, slot.mask));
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
        if self.punching && rd.buf.get(rd.pos).is_some_and(|&code| draws(code)) {
            // hwui's `TransformCanvas` forwards matrices, clips and layers and drops draws.
            let void = match self.void.take() {
                Some(void) => void,
                None => Canvas::new((1, 1), None).ok_or(Bad)?,
            };
            let result = self.op_on(rd, frame, list, &void, base, initial);
            self.void = Some(void);
            return result;
        }
        self.op_on(rd, frame, list, canvas, base, initial)
    }

    /// [`Self::op`] on `canvas`, whatever it draws.
    fn op_on(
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
                    self.end_alphas(canvas);
                }
            }
            op::RESTORE_TO_COUNT => {
                let n = usize::try_from(rd.i()?).map_err(|_| Bad)?;
                canvas.restore_to_count(base + n.max(1));
                self.end_alphas(canvas);
            }
            op::MODULATE_ALPHA => {
                let a = rd.f()?;
                if !(0.0..=1.0).contains(&a) {
                    return Err(Bad);
                }
                self.alphas.push((canvas.save_count(), self.alpha));
                self.alpha *= a;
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
            op::CONCAT_44 => {
                let mut v = [0.0; 16];
                for x in &mut v {
                    *x = rd.f()?;
                }
                canvas.concat_44(&M44::row_major(&v));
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
            op::CLIP_RRECT => {
                // hwui's outline clip (`clipOutline`): Skia's anti-aliased round-rect clip,
                // analytic on the GPU, where a path clip of the same shape is not.
                let r = rd.rect()?;
                let radius = rd.f()?;
                canvas.clip_rrect(
                    RRect::new_rect_xy(r, radius, radius),
                    ClipOp::Intersect,
                    true,
                );
            }
            op::PUNCH_HOLE => {
                // hwui `SkiaCanvas::punchHole`, and its `TransformCanvas` in a layer's holes
                // pre-pass.
                let r = rd.rect()?;
                let (rx, ry, alpha) = (rd.f()?, rd.f()?, rd.f()?);
                let mut paint = Paint::default();
                paint
                    .set_alpha_f((alpha * self.alpha).clamp(0.0, 1.0))
                    .set_blend_mode(BlendMode::DstOut);
                canvas.draw_rrect(RRect::new_rect_xy(r, rx, ry), &paint);
            }
            op::HOLES if self.in_prologue => {}
            op::CLIP_SHADER => {
                let op = clip_op(rd)?;
                // A shader Droiduin can't draw (a recycled bitmap's) leaves the clip as is.
                if let Some(shader) = self.read_shader(rd, images, 0, false)? {
                    canvas.clip_shader(shader, op);
                }
            }
            op::DRAW_VERTICES => self.draw_vertices(rd, images, arg, canvas)?,
            op::DRAW_COLOR => {
                let mut color = Color::new(rd.i()? as u32);
                let mode = pick(&BLEND_MODES, rd.i()?)?;
                if self.alpha < 1.0 {
                    color = color.with_a((color.a() as f32 * self.alpha) as u8);
                }
                canvas.draw_color(color, mode);
            }
            op::DRAW_PAINT => {
                // hwui draws paints without the shadow layer.
                self.modulated(&self.slot(arg)?.paint, |p| canvas.draw_paint(p));
            }
            op::DRAW_RECT => {
                let r = rd.rect()?;
                self.looped(canvas, self.slot(arg)?, |p| canvas.draw_rect(r, p));
            }
            op::DRAW_OVAL => {
                let r = rd.rect()?;
                self.looped(canvas, self.slot(arg)?, |p| canvas.draw_oval(r, p));
            }
            op::DRAW_RRECT => {
                let r = rd.rect()?;
                let (rx, ry) = (rd.f()?, rd.f()?);
                let rr = RRect::new_rect_xy(r, rx, ry);
                self.looped(canvas, self.slot(arg)?, |p| canvas.draw_rrect(rr, p));
            }
            op::DRAW_CIRCLE => {
                let c = rd.point()?;
                let radius = rd.f()?;
                self.looped(canvas, self.slot(arg)?, |p| {
                    canvas.draw_circle(c, radius, p)
                });
            }
            op::DRAW_ARC => {
                let r = rd.rect()?;
                let (start, sweep) = (rd.f()?, rd.f()?);
                let center = rd.bool()?;
                self.looped(canvas, self.slot(arg)?, |p| {
                    canvas.draw_arc(r, start, sweep, center, p);
                });
            }
            op::DRAW_LINE => {
                let (a, b) = (rd.point()?, rd.point()?);
                self.looped(canvas, self.slot(arg)?, |p| canvas.draw_line(a, b, p));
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
                self.looped(canvas, self.slot(arg)?, |p| {
                    canvas.draw_points(mode, &self.points, p);
                });
            }
            op::DRAW_PATH => {
                let path = read_path(rd)?;
                self.looped(canvas, self.slot(arg)?, |p| canvas.draw_path(&path, p));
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
                let blob = shaped.blob();
                let bold = shaped.runs.iter().any(|r| r.font.is_embolden());
                if blob.is_some() || bold {
                    self.looped(canvas, slot, |p| {
                        if let Some(blob) = blob {
                            canvas.draw_text_blob(blob, at, p);
                        }
                        if bold {
                            let scratch = &mut self.bold_pos.borrow_mut();
                            fake_bold::draw_shaped(canvas, &shaped, at, p, scratch);
                        }
                    });
                }
                if slot.decorations != 0 {
                    self.draw_decorations(canvas, slot, font, at, shaped.advance);
                }
            }
            op::DRAW_GLYPHS => {
                let typeface = rd.i()?;
                let n = rd.count(2 + 8)?;
                let ids = rd.bytes(2 * n)?;
                self.units.clear();
                self.units.extend(
                    ids.as_chunks::<2>()
                        .0
                        .iter()
                        .map(|c| u16::from_le_bytes([c[0], c[1]])),
                );
                self.points.clear();
                for _ in 0..n {
                    self.points.push(rd.point()?);
                }
                let slot = self.slot(arg)?;
                // The paint's size, scale, skew and flags on the given font (per-thread cache).
                let key = text::FontKey {
                    typeface,
                    ..slot.text.font
                };
                let font = text::font(key).ok_or(Bad)?;
                self.looped(canvas, slot, |p| {
                    if font.is_embolden() {
                        let scratch = &mut self.bold_pos.borrow_mut();
                        fake_bold::draw(
                            canvas,
                            &self.units,
                            &self.points,
                            Point::default(),
                            &font,
                            p,
                            scratch,
                        );
                    } else {
                        canvas.draw_glyphs_at(
                            &self.units,
                            self.points.as_slice(),
                            Point::default(),
                            &font,
                            p,
                        );
                    }
                });
            }
            op::DRAW_IMAGE_RECT => {
                let image = object(images, rd.i()?)?;
                let (src, dst) = (rd.rect()?, rd.rect()?);
                let slot = self.image_paint(arg)?;
                if let Some(image) = image {
                    let sampling = sampling(slot.is_some_and(|s| s.filter));
                    let draw = |p: &Paint| {
                        canvas.draw_image_rect_with_sampling_options(
                            image,
                            Some((&src, SrcRectConstraint::Fast)),
                            dst,
                            sampling,
                            p,
                        );
                    };
                    match slot {
                        None => self.modulated(&self.plain, draw),
                        Some(s) if self.software && image.color_type() == ColorType::Alpha8 => {
                            self.looped_masked(canvas, s, |p, mask| match mask {
                                Some(blur) if p.color_filter().is_none() => {
                                    let mut p = p.clone();
                                    p.set_mask_filter(None);
                                    p.set_image_filter(alpha_blur(blur));
                                    draw(&p);
                                }
                                _ => draw(p),
                            });
                        }
                        Some(s) => self.looped(canvas, s, draw),
                    }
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
                    let draw = |p: &Paint| {
                        canvas.draw_image_lattice(image, &lattice, dst, filter, Some(p));
                    };
                    match slot {
                        Some(s) => self.looped(canvas, s, draw),
                        None => self.modulated(&self.plain, draw),
                    }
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
                    let at = Some((rd.pos - 8, rd.pos));
                    self.draw_node(frame, list, target, arg == 1, at, canvas, initial)?;
                }
            }
            op::REORDER_BEGIN => self.reorder_begin(rd, frame, list, canvas, initial)?,
            op::REORDER_END => {
                let n = rd.count(40)?;
                rd.pos += 40 * n;
                let scope = &mut self.scopes[self.depth];
                if scope.in_section {
                    scope.in_section = false;
                    self.reorder_end(frame, list, canvas, initial)?;
                }
            }
            op::DRAW_SHADOW => draw_shadow(
                rd,
                canvas,
                arg,
                arg == 0 || self.z_section,
                self.light.as_ref(),
                self.frame_light.as_ref(),
            )?,
            op::PROJECTION => skip_projection(rd)?,
            op::SAVE_LAYER_EFFECT => {
                let bounds = rd.rect()?;
                let paint = read_layer_paint(rd)?;
                layers::save_effect_layer(canvas, &bounds, &paint);
            }
            op::LAYER => {
                let bounds = rd.rect()?;
                let mut paint = read_layer_paint(rd)?;
                if !self.in_prologue || bounds.left != 0.0 || bounds.top != 0.0 || arg > 3 {
                    return Err(Bad);
                }
                // hwui draws the layer's image with a paint, which a multiplier applies to.
                if self.alpha < 1.0 {
                    paint.set_alpha((paint.alpha() as f32 * self.alpha) as u8);
                }
                self.layer = Some(layers::Layer {
                    width: bounds.right,
                    height: bounds.bottom,
                    paint,
                    software: arg == 2,
                    keep: arg != 3 && !self.dumping,
                });
            }
            _ => return Err(Bad),
        }
        Ok(())
    }
}

impl Replayer {
    /// `DRAW_VERTICES` (see `Op.java`), blended as hwui's `drawVertices` / `drawBitmapMesh`.
    fn draw_vertices(
        &mut self,
        rd: &mut Reader,
        images: &[Option<Image>],
        arg: usize,
        canvas: &Canvas,
    ) -> R<()> {
        let mode = pick(
            &[
                VertexMode::Triangles,
                VertexMode::TriangleStrip,
                VertexMode::TriangleFan,
            ],
            rd.i()?,
        )?;
        let n = rd.count(8)?;
        let n_indices = rd.count(2)?;
        let flags = rd.i()?;
        let obj = rd.i()?;
        let (has_texs, has_colors) = (flags & 1 != 0, flags & 2 != 0);
        if flags & !3 != 0 {
            return Err(Bad);
        }
        let mut bf = BuilderFlags::empty();
        bf.set(BuilderFlags::HAS_TEX_COORDS, has_texs);
        bf.set(BuilderFlags::HAS_COLORS, has_colors);
        let mut b = VerticesBuilder::new(mode, n, n_indices, bf);
        for p in b.positions() {
            *p = rd.point()?;
        }
        if let Some(texs) = b.tex_coords() {
            for p in texs {
                *p = rd.point()?;
            }
        }
        if let Some(colors) = b.colors() {
            for c in colors {
                *c = Color::new(rd.i()? as u32);
            }
        }
        let raw = rd.bytes(2 * n_indices)?;
        if let Some(indices) = b.indices() {
            for (i, c) in indices.iter_mut().zip(raw.as_chunks::<2>().0) {
                *i = u16::from_le_bytes(*c);
                if *i as usize >= n {
                    return Err(Bad);
                }
            }
        }
        let vertices = b.detach();
        let slot = self.image_paint(arg)?;
        let image = if obj >= 0 {
            let Some(image) = object(images, obj)? else {
                return Ok(());
            };
            let filter = slot.is_some_and(|s| s.filter);
            image.to_shader((TileMode::Clamp, TileMode::Clamp), sampling(filter), None)
        } else {
            None
        };
        let draw = |base: &Paint| {
            let mut paint = base.clone();
            if obj >= 0 {
                paint.set_shader(image.clone());
            } else if !has_texs {
                // Legacy Skia behavior hwui keeps: no texture coordinates, no shader.
                paint.set_shader(None);
            }
            let blend = if paint.shader().is_some() {
                BlendMode::Modulate
            } else {
                BlendMode::Dst
            };
            canvas.draw_vertices(&vertices, blend, &paint);
        };
        match slot {
            Some(s) => self.looped(canvas, s, draw),
            None => self.modulated(&self.plain, draw),
        }
        Ok(())
    }
}

/// The fill equivalent of the path after the paint record at the start of `buf` (Skia's
/// `FillPathWithPaint`) and whether it is filled (false: a hairline). The paint is decoded
/// into the thread's top-level slot 0, which every replay redefines before use.
pub(crate) fn fill_path(buf: &[u8]) -> Option<(skia_safe::Path, bool)> {
    REPLAYER.with_borrow_mut(|r| {
        let mut rd = Reader { buf, pos: 0 };
        r.depth = 0;
        r.read_paint(&mut rd, &[], 0).ok()?;
        let path = read_path(&mut rd).ok()?;
        let mut b = skia_safe::PathBuilder::new();
        let fill = skia_safe::path_utils::fill_path_with_paint(
            &path,
            &r.scopes[0].slots[0].paint,
            &mut b,
            None,
            None,
        );
        Some((b.detach(), fill))
    })
}

/// A layer's paint record (`SAVE_LAYER_EFFECT`, `LAYER`): alpha, blend mode, color filter and
/// effect.
fn read_layer_paint(rd: &mut Reader) -> R<Paint> {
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
    Ok(paint)
}

/// Whether op `code` draws pixels (not a canvas state change, a node or a hole).
fn draws(code: u8) -> bool {
    matches!(
        code,
        op::DRAW_COLOR
            ..=op::DRAW_IMAGE_LATTICE | op::DRAW_SHADOW | op::DRAW_VERTICES | op::DRAW_GLYPHS
    ) && code != op::PAINT
}

/// Entry `i` of the object table; `Ok(None)` for a recycled bitmap.
fn object(images: &[Option<Image>], i: i32) -> R<Option<&Image>> {
    usize::try_from(i)
        .ok()
        .and_then(|i| images.get(i))
        .map(Option::as_ref)
        .ok_or(Bad)
}

fn clip_op(rd: &mut Reader) -> R<ClipOp> {
    pick(&[ClipOp::Difference, ClipOp::Intersect], rd.i()?)
}

impl Replayer {
    /// Underline and strike-through of a text run `advance` px wide drawn at `at`, as filled
    /// rects in the text's paint (hwui `drawTextDecorations`, through `drawRect`'s looper).
    fn draw_decorations(&self, canvas: &Canvas, slot: &Slot, font: &Font, at: Point, advance: f32) {
        let [under_pos, under_thick, strike_pos, strike_thick] = text::decorations(font);
        self.looped(canvas, slot, |p| {
            let mut paint = p.clone();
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
        });
    }
}

/// The image filter that blurs a draw's alpha as a blur mask filter of `(sigma, style)` blurs
/// a mask (`SkBlurMask`): normal; solid, the draw over its blur; outer, the blur outside the
/// draw; inner, the blur inside it. The sigma follows the matrix, as Android's blurs.
fn alpha_blur((sigma, style): (f32, BlurStyle)) -> Option<ImageFilter> {
    let blur = image_filters::blur((sigma, sigma), None, None, None)?;
    match style {
        BlurStyle::Normal => Some(blur),
        BlurStyle::Solid => image_filters::blend(BlendMode::SrcOver, blur, None, None),
        BlurStyle::Outer => image_filters::blend(BlendMode::SrcOut, None, blur, None),
        BlurStyle::Inner => image_filters::blend(BlendMode::SrcIn, None, blur, None),
    }
}
