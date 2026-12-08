//! Render nodes and Z: `DRAW_RENDER_NODE` (the node's prologue in the drawing list's context,
//! then its list with fresh paint slots, or through its kept layer), reorder sections
//! (`REORDER_BEGIN`/`REORDER_END`, nodes sorted by Z as hwui's reorder barriers draw them),
//! elevation shadows (`DRAW_SHADOW`) and backward projection (`PROJECTION`).
//!
//! A section's casters (nodes of positive Z) draw as hwui's `EndReorderBarrierDrawable`:
//! shadows and casters mostly in Z order, but the shadows of casters whose Z is within
//! [`SHADOW_DELTA`] of the previous one draw together, before those casters, so neither
//! of two adjacent cards at the same elevation shades the other.
//!
//! Projection follows hwui's `RenderNodeDrawable`: a node marked to project backwards (a
//! borderless ripple's background node) is not drawn where it is recorded. Instead, a list
//! that draws a projection receiver (a view's background node) and has such nodes below its
//! direct children draws them right after that receiver, under the list's own matrix and
//! clipped to its node's outline: the ripple of a toolbar icon spreads over the toolbar's
//! background, not cut to the icon. Finding where a projected node sits takes the recorded
//! matrices of the nodes between, which replay learns by walking those lists' ops on a canvas
//! with no pixels ([`Replayer::walk`]), only on frames that have projected nodes.

use std::mem;

use skia_safe::utils::shadow_utils::{self, ShadowFlags};
use skia_safe::{Canvas, ClipOp, Color, M44, Matrix, Path, Point, Point3, RRect, Rect};

use super::reader::{Bad, R, Reader, pick, read_path};
use super::{Light, List, MAX_DEPTH, Replayer, Scope, op};

/// hwui's `MathUtils::isZero` tolerance for Z.
pub(super) const Z_EPSILON: f32 = 0.001;

/// hwui's `SHADOW_DELTA`: casters this close in Z cast their shadows together.
const SHADOW_DELTA: f32 = 0.1;

/// `PROJECTION` flags (`Op.java`).
const PROJECT_BACKWARDS: i32 = 1;
const PROJECTION_RECEIVER: i32 = 2;
const PROJECTION_OUTLINE: i32 = 4;

/// Per frame list bits of [`Projection`].
const BACKWARDS: u8 = 1;
const RECEIVER: u8 = 2;
/// The list draws a projection receiver.
const DRAWS_RECEIVER: u8 = 4;
const VISITED: u8 = 8;
/// Projected nodes below the list reach further up (hwui `hasBackwardProjectedNodes`).
const PROJECTS_UP: u8 = 16;

/// Side of the walk canvas; it has no pixels, so the size only bounds its clip.
const WALK_SIDE: i32 = 1 << 20;

/// A render node drawn in a reorder section: its frame list, Z and recorded matrix.
pub(super) struct Reordered {
    target: i32,
    z: f32,
    matrix: Matrix,
}

/// What a frame projects (hwui `SkiaDisplayList::prepareListAndChildren`), worked out when a
/// root replay starts.
#[derive(Default)]
pub(super) struct Projection {
    /// Bits per frame list; empty when no node in the frame projects backwards.
    bits: Vec<u8>,
    /// (receiver, list): list's projected nodes draw after it draws that receiver.
    receivers: Vec<(i32, usize)>,
    /// A projected node is being drawn where it projects to, not where it is recorded.
    drawing: bool,
}

impl Projection {
    /// Works out `frame`'s projections.
    pub(super) fn prepare(&mut self, frame: &[List]) {
        self.bits.clear();
        self.receivers.clear();
        self.drawing = false;
        if !frame
            .iter()
            .any(|l| projection_flags(l.prologue) & PROJECT_BACKWARDS != 0)
        {
            return;
        }
        self.bits.extend(frame.iter().map(|l| {
            let f = projection_flags(l.prologue);
            let mut b = 0;
            if f & PROJECT_BACKWARDS != 0 {
                b |= BACKWARDS;
            }
            if f & PROJECTION_RECEIVER != 0 {
                b |= RECEIVER;
            }
            b
        }));
        self.visit(frame, 0, 0);
    }

    fn bits(&self, k: usize) -> u8 {
        self.bits.get(k).copied().unwrap_or(0)
    }

    /// Visits frame list `k`; returns whether projected nodes below it reach further up.
    fn visit(&mut self, frame: &[List], k: usize, depth: usize) -> bool {
        if self.bits[k] & VISITED != 0 || depth >= MAX_DEPTH {
            return self.bits[k] & PROJECTS_UP != 0;
        }
        self.bits[k] |= VISITED;
        let (mut here, mut below, mut receiver) = (false, false, None);
        for &c in frame[k].nodes {
            let Some(c) = usize::try_from(c)
                .ok()
                .filter(|&c| c > 0 && c < frame.len())
            else {
                continue;
            };
            here |= self.bits[c] & BACKWARDS != 0;
            below |= self.visit(frame, c, depth + 1);
            if self.bits[c] & RECEIVER != 0 {
                // hwui's receiver is the last one recorded.
                receiver = Some(c);
            }
        }
        let up = match receiver {
            Some(r) => {
                self.bits[k] |= DRAWS_RECEIVER;
                if below {
                    self.receivers.push((r as i32, k));
                }
                here
            }
            None => here || below,
        };
        if up {
            self.bits[k] |= PROJECTS_UP;
        }
        up
    }

    /// The frame list that projects onto receiver `target` when `list` draws it.
    fn onto(&self, target: i32, frame: &[List], list: &List) -> Option<usize> {
        self.receivers
            .iter()
            .find(|&&(r, k)| r == target && std::ptr::eq(frame[k].ops, list.ops))
            .map(|&(_, k)| k)
    }
}

/// The alpha multipliers of the real canvas while a walk replays ops on its own.
struct Outer {
    alpha: f32,
    alphas: Vec<(usize, f32)>,
}

impl Replayer {
    /// `REORDER_BEGIN`: reads the section's nodes from its end op, draws those of negative Z
    /// and opens the section. A section never ended (offset -1) draws its nodes in order.
    pub(super) fn reorder_begin(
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
                let z = node_z(frame, target);
                if z.abs() <= Z_EPSILON {
                    // Drawn in place, at its DRAW_RENDER_NODE: a long list's rows.
                    er.pos += 36;
                    continue;
                }
                section.push(Reordered {
                    target,
                    z,
                    matrix: er.matrix()?,
                });
            }
            Ok(())
        };
        let mut result = read();
        if result.is_ok() {
            // Stable: equal Z keeps recording order.
            section.sort_by(|a, b| a.z.total_cmp(&b.z));
            // hwui's start barrier: negative Z, without shadows.
            for node in section.iter().take_while(|n| n.z < -Z_EPSILON) {
                result = self.draw_reordered(node, false, frame, list, canvas, initial);
                if result.is_err() {
                    break;
                }
            }
        }
        let scope = &mut self.scopes[self.depth];
        scope.section = section;
        scope.in_section = result.is_ok();
        result
    }

    /// `REORDER_END` of an open section: its casters (positive Z) and their shadows, as
    /// hwui's `EndReorderBarrierDrawable` (see the module docs).
    pub(super) fn reorder_end(
        &mut self,
        frame: &[List],
        list: &List,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        let section = std::mem::take(&mut self.scopes[self.depth].section);
        let first = section.partition_point(|n| n.z <= Z_EPSILON);
        let casters = &section[first..];
        let (mut drawn, mut shadowed, mut last_z) = (0, 0, 0.0);
        let mut result = Ok(());
        while result.is_ok() && (shadowed < casters.len() || drawn < casters.len()) {
            if shadowed < casters.len() {
                let z = casters[shadowed].z;
                if shadowed == drawn || z - last_z < SHADOW_DELTA {
                    result =
                        self.draw_reordered(&casters[shadowed], true, frame, list, canvas, initial);
                    last_z = z;
                    shadowed += 1;
                    continue;
                }
            }
            result = self.draw_reordered(&casters[drawn], false, frame, list, canvas, initial);
            drawn += 1;
        }
        self.scopes[self.depth].section = section;
        result
    }

    /// Draws `node` of a section (or only its `shadow`) under the list's initial matrix times
    /// its recorded one.
    fn draw_reordered(
        &mut self,
        node: &Reordered,
        shadow: bool,
        frame: &[List],
        list: &List,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        let save = canvas.save();
        canvas.set_matrix(&M44::concat(initial, &M44::from(&node.matrix)));
        let result = if shadow {
            self.draw_node_shadow(frame, node.target, canvas)
        } else {
            self.draw_node(frame, list, node.target, false, None, canvas, initial)
        };
        canvas.restore_to_count(save);
        result
    }

    /// The elevation shadow of frame list `target`'s node: its prologue's transforms, then its
    /// `DRAW_SHADOW` if it has one (hwui `EndReorderBarrierDrawable::drawShadow`).
    fn draw_node_shadow(&mut self, frame: &[List], target: i32, canvas: &Canvas) -> R<()> {
        let Some(node) = usize::try_from(target).ok().and_then(|i| frame.get(i)) else {
            return Err(Bad);
        };
        if target == 0 || self.projection.bits(target as usize) & BACKWARDS != 0 {
            return Ok(());
        }
        let mut rd = Reader {
            buf: node.prologue,
            pos: 0,
        };
        prologue_transforms(&mut rd, canvas)?;
        if peek(&rd) == Some(op::DRAW_SHADOW) {
            let arg = (rd.i()? as u32 >> 8) as usize;
            draw_shadow(
                &mut rd,
                canvas,
                arg,
                !self.punching,
                self.light.as_ref(),
                self.frame_light.as_ref(),
            )?;
        }
        Ok(())
    }

    /// `DRAW_RENDER_NODE` of frame list `target` from `list`; `at` is where the op starts and
    /// ends in `list` when it is one of its ops, replayed in order ([`Cull`]).
    #[allow(clippy::too_many_arguments)]
    pub(super) fn draw_node(
        &mut self,
        frame: &[List],
        list: &List,
        target: i32,
        z_section: bool,
        at: Option<(usize, usize)>,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        if target == 0 {
            return Ok(());
        }
        let index = usize::try_from(target).map_err(|_| Bad)?;
        let node = frame.get(index).ok_or(Bad)?;
        let projecting = mem::replace(&mut self.projection.drawing, false);
        let bits = self.projection.bits(index);
        if self.depth + 1 >= MAX_DEPTH || (bits & BACKWARDS != 0 && !projecting) {
            return Ok(());
        }
        if self.culled(node.prologue, list, at, canvas) {
            // Nothing of it shows: not even its prologue goes into the frame, in a reorder
            // section too (a node with a shadow there is never culled: its shadow comes
            // before its clip). Projection onto it still draws (hwui `forceDraw`).
            return if bits & RECEIVER != 0
                && let Some(k) = self.projection.onto(target, frame, list)
            {
                self.draw_projected(frame, k, canvas, initial)
            } else {
                Ok(())
            };
        }
        let save = canvas.save();
        let mut rd = Reader {
            buf: node.prologue,
            pos: 0,
        };
        let mut result = Ok(());
        self.z_section = z_section;
        self.in_prologue = true;
        self.layer = None;
        while result.is_ok() && rd.pos < node.prologue.len() {
            // `LAYER` comes last.
            if self.layer.is_some() {
                result = Err(Bad);
                break;
            }
            let at = rd.pos;
            result = self.op(&mut rd, frame, list, canvas, save, initial);
            if result.is_err() {
                self.note_fault(node.id, node.prologue, at, true);
            }
        }
        self.z_section = false;
        self.in_prologue = false;
        let layer = self.layer.take();
        // hwui `RenderNodeDrawable::drawContent`: a node clipped to its bounds (the prologue's
        // clip) wholly outside the clip draws nothing: a long scrolled list replays only the
        // rows on screen.
        if result.is_ok() && !canvas.is_clip_empty() {
            result = match layer {
                Some(layer) => self.draw_layer(frame, index, node, layer, canvas),
                None => self.run_nested(frame, node, canvas),
            };
        }
        canvas.restore_to_count(save);
        self.end_alphas(canvas);
        if result.is_ok()
            && bits & RECEIVER != 0
            && let Some(k) = self.projection.onto(target, frame, list)
        {
            result = self.draw_projected(frame, k, canvas, initial);
        }
        result
    }

    /// Replays a node's list one nesting level down, with fresh paint slots.
    pub(super) fn run_nested(&mut self, frame: &[List], node: &List, canvas: &Canvas) -> R<()> {
        self.depth += 1;
        if self.scopes.len() == self.depth {
            self.scopes.push(Scope::default());
        }
        self.scopes[self.depth].defined = 0;
        let result = self.run(frame, node, canvas).map_err(|_| Bad);
        self.depth -= 1;
        result
    }

    /// Draws the nodes projected onto frame list `k`'s receiver, just drawn: under the list's
    /// `initial` matrix, clipped to its node's outline (hwui `RenderNodeDrawable::forceDraw`).
    fn draw_projected(
        &mut self,
        frame: &[List],
        k: usize,
        canvas: &Canvas,
        initial: &M44,
    ) -> R<()> {
        let Some(walker) = Canvas::new((WALK_SIDE, WALK_SIDE), None) else {
            return Ok(());
        };
        let save = canvas.save();
        canvas.set_matrix(initial);
        let mut result = projection_outline(frame[k].prologue).map(|outline| {
            if let Some(path) = outline {
                // hwui clips without anti-aliasing here (SkCanvas::clipPath default).
                canvas.clip_path(&path, ClipOp::Intersect, false);
            }
        });
        walker.set_matrix(initial);
        // The walk replays ops that draw nothing; its multipliers are its own.
        let mut outer = Outer {
            alpha: mem::replace(&mut self.alpha, 1.0),
            alphas: mem::take(&mut self.alphas),
        };
        if result.is_ok() {
            result = self.walk(frame, k, 0, canvas, &walker, &mut outer);
        }
        self.alpha = outer.alpha;
        self.alphas = outer.alphas;
        canvas.restore_to_count(save);
        self.end_alphas(canvas);
        result
    }

    /// hwui `drawBackwardsProjectedNodes`: replays frame list `k` on `walker` (no pixels) to
    /// learn its nodes' recorded matrices; nodes projecting backwards below the list's
    /// direct children draw on `canvas` there. Paint slots one level down, as a nested list.
    fn walk(
        &mut self,
        frame: &[List],
        k: usize,
        nest: u32,
        canvas: &Canvas,
        walker: &Canvas,
        outer: &mut Outer,
    ) -> R<()> {
        let list = frame.get(k).ok_or(Bad)?;
        if self.depth + 1 >= MAX_DEPTH {
            return Ok(());
        }
        self.depth += 1;
        if self.scopes.len() == self.depth {
            self.scopes.push(Scope::default());
        }
        self.scopes[self.depth].defined = 0;
        self.scopes[self.depth].in_section = false;
        let base = walker.save();
        let initial = walker.local_to_device();
        let mut rd = Reader {
            buf: list.ops,
            pos: 0,
        };
        let mut result = Ok(());
        while result.is_ok() && rd.pos < list.ops.len() {
            result = match peek(&rd) {
                Some(op::DRAW_RENDER_NODE) => rd
                    .i()
                    .and_then(|_| pick(list.nodes, rd.i()?))
                    .and_then(|c| self.walk_node(frame, k, c, nest, canvas, walker, outer)),
                // Nodes are walked where they are recorded, whatever their Z.
                Some(op::REORDER_BEGIN) => rd.i().and_then(|_| rd.i()).map(drop),
                Some(op::REORDER_END) => rd.i().and_then(|_| {
                    let n = rd.count(40)?;
                    rd.pos += 40 * n;
                    Ok(())
                }),
                _ => self.op(&mut rd, frame, list, walker, base, &initial),
            };
        }
        walker.restore_to_count(base);
        self.depth -= 1;
        result
    }

    /// A node met by [`Self::walk`] in frame list `k` at depth `nest`: drawn on `canvas` if it
    /// projects backwards (not onto its own parent), then walked into unless `k` draws a
    /// receiver of its own, which those below project onto instead.
    #[allow(clippy::too_many_arguments)]
    fn walk_node(
        &mut self,
        frame: &[List],
        k: usize,
        target: i32,
        nest: u32,
        canvas: &Canvas,
        walker: &Canvas,
        outer: &mut Outer,
    ) -> R<()> {
        let Some(index) = usize::try_from(target).ok().filter(|&i| i > 0) else {
            return if target == 0 { Ok(()) } else { Err(Bad) };
        };
        let node = frame.get(index).ok_or(Bad)?;
        if nest > 0 && self.projection.bits(index) & BACKWARDS != 0 {
            let save = canvas.save();
            let m = walker.local_to_device();
            canvas.set_matrix(&m);
            let walk_alpha = mem::replace(&mut self.alpha, outer.alpha);
            let walk_alphas = mem::replace(&mut self.alphas, mem::take(&mut outer.alphas));
            self.projection.drawing = true;
            let result = self.draw_node(frame, &frame[k], target, false, None, canvas, &m);
            self.projection.drawing = false;
            canvas.restore_to_count(save);
            self.end_alphas(canvas);
            outer.alpha = mem::replace(&mut self.alpha, walk_alpha);
            outer.alphas = mem::replace(&mut self.alphas, walk_alphas);
            result?;
        }
        if nest == 0 || self.projection.bits(k) & DRAWS_RECEIVER == 0 {
            let save = walker.save();
            let mut rd = Reader {
                buf: node.prologue,
                pos: 0,
            };
            let result = prologue_transforms(&mut rd, walker)
                .and_then(|()| self.walk(frame, index, nest + 1, canvas, walker, outer));
            walker.restore_to_count(save);
            result?;
        }
        Ok(())
    }
}

/// The op code at the reader's position.
fn peek(rd: &Reader) -> Option<u8> {
    rd.buf.get(rd.pos).copied()
}

/// The canvas matrix and device clip bounds that a run of node draws culled one after another
/// all see: a long list's off-screen children (hwui culls them as cheaply, on its render
/// thread). Valid for the op of a list at a nesting depth that starts where the last culled
/// one ended; any other op or list replayed in between breaks the run.
#[derive(Default)]
pub(super) struct Cull {
    /// The list's ops (address), the depth and the op position the run continues at.
    key: Option<(usize, usize, usize)>,
    matrix: Matrix,
    clip: Rect,
}

impl Cull {
    /// Ends the run (a list starts replaying, a new frame).
    pub(super) fn reset(&mut self) {
        self.key = None;
    }
}

impl Replayer {
    /// Whether a node with `prologue` drawn from `list` (by its op at `at`) draws nothing on
    /// `canvas`: [`outside_clip`].
    fn culled(
        &mut self,
        prologue: &[u8],
        list: &List,
        at: Option<(usize, usize)>,
        canvas: &Canvas,
    ) -> bool {
        let ops = list.ops.as_ptr() as usize;
        let cull = &mut self.cull;
        if at.is_none() || cull.key != at.map(|(start, _)| (ops, self.depth, start)) {
            cull.matrix = canvas.local_to_device_as_3x3();
            cull.clip = Rect::from(canvas.device_clip_bounds().unwrap_or_default());
        }
        let out = outside_clip(prologue, &cull.matrix, &cull.clip);
        cull.key = at.filter(|_| out).map(|(_, end)| (ops, self.depth, end));
        out
    }
}

/// Whether a node's prologue clips it to a rect (its bounds) wholly outside the device `clip`,
/// under `matrix` (the canvas's) and the prologue's transforms before that clip: the node would
/// draw nothing. False for any other op first, such as the node's shadow, which may fall
/// outside its bounds.
fn outside_clip(prologue: &[u8], matrix: &Matrix, clip: &Rect) -> bool {
    let mut m = *matrix;
    // Leading translations (a node's position) are summed, then applied to the clip rect.
    let mut offset = Point::default();
    let mut rd = Reader {
        buf: prologue,
        pos: 0,
    };
    let mut read = || -> R<bool> {
        loop {
            match peek(&rd) {
                Some(op::HOLES) => {
                    rd.i()?;
                }
                Some(op::PROJECTION) => {
                    rd.i()?;
                    skip_projection(&mut rd)?;
                }
                Some(op::TRANSLATE) => {
                    rd.i()?;
                    offset += rd.point()?;
                }
                Some(op::CONCAT) => {
                    rd.i()?;
                    m.pre_translate(mem::take(&mut offset));
                    m.pre_concat(&rd.matrix()?);
                }
                Some(op::CLIP_RECT) => {
                    rd.i()?;
                    let r = rd.rect()?.with_offset(offset);
                    // Skia's perspective test, without a call into it.
                    if rd.i()? != 1 || m.persp_x() != 0.0 || m.persp_y() != 0.0 || m[8] != 1.0 {
                        return Ok(false);
                    }
                    return Ok(!map_rect(&m, &r).intersects(clip));
                }
                _ => return Ok(false),
            }
        }
    };
    read().unwrap_or(false)
}

/// `r` mapped by `m` (no perspective) to its bounds: in Rust for a scale and translation (a
/// view hierarchy's usual matrix), else Skia's.
fn map_rect(m: &Matrix, r: &Rect) -> Rect {
    if m.skew_x() != 0.0 || m.skew_y() != 0.0 {
        return m.map_rect(r).0;
    }
    let (sx, sy) = (m.scale_x(), m.scale_y());
    let (tx, ty) = (m.translate_x(), m.translate_y());
    let (x0, x1) = (r.left * sx + tx, r.right * sx + tx);
    let (y0, y1) = (r.top * sy + ty, r.bottom * sy + ty);
    Rect::new(x0.min(x1), y0.min(y1), x0.max(x1), y0.max(y1))
}

/// Applies the transforms a node's prologue starts with (its position, then its matrices),
/// stopping at its first other op.
fn prologue_transforms(rd: &mut Reader, canvas: &Canvas) -> R<()> {
    loop {
        match peek(rd) {
            Some(op::HOLES) => {
                rd.i()?;
            }
            Some(op::PROJECTION) => {
                rd.i()?;
                skip_projection(rd)?;
            }
            Some(op::TRANSLATE) => {
                rd.i()?;
                canvas.translate(rd.point()?);
            }
            Some(op::CONCAT) => {
                rd.i()?;
                canvas.concat(&rd.matrix()?);
            }
            _ => return Ok(()),
        }
    }
}

/// Where a node's `PROJECTION` op would be: first in its prologue, after `HOLES`.
fn projection_at(prologue: &[u8]) -> usize {
    if prologue.first() == Some(&op::HOLES) {
        4
    } else {
        0
    }
}

/// The flags of the `PROJECTION` op a node's prologue starts with, or 0.
fn projection_flags(prologue: &[u8]) -> i32 {
    let at = projection_at(prologue);
    match prologue.get(at..at + 8) {
        Some(w) if w[0] == op::PROJECTION => i32::from_le_bytes([w[4], w[5], w[6], w[7]]),
        _ => 0,
    }
}

/// The outline a node's `PROJECTION` op carries for the nodes projected onto its list.
fn projection_outline(prologue: &[u8]) -> R<Option<Path>> {
    if projection_flags(prologue) & PROJECTION_OUTLINE == 0 {
        return Ok(None);
    }
    let mut rd = Reader {
        buf: prologue,
        pos: projection_at(prologue) + 8,
    };
    read_outline(&mut rd).map(Some)
}

/// Reads past a `PROJECTION` op's words (after its header).
pub(super) fn skip_projection(rd: &mut Reader) -> R<()> {
    let flags = rd.i()?;
    if flags & !(PROJECT_BACKWARDS | PROJECTION_RECEIVER | PROJECTION_OUTLINE) != 0 {
        return Err(Bad);
    }
    if flags & PROJECTION_OUTLINE != 0 {
        skip_outline(rd)?;
    }
    Ok(())
}

/// Reads past an outline record ([`read_outline`]), building a path only for a path record (it
/// is checked as it is read); round rects, the common outline, allocate nothing.
fn skip_outline(rd: &mut Reader) -> R<()> {
    match rd.i()? {
        0 => {
            rd.rect()?;
            rd.f()?;
        }
        1 => {
            read_path(rd)?;
        }
        _ => return Err(Bad),
    }
    Ok(())
}

/// An outline record: i kind, 0 round rect (f l t r b radius), 1 path.
fn read_outline(rd: &mut Reader) -> R<Path> {
    match rd.i()? {
        0 => {
            let r = rd.rect()?;
            let radius = rd.f()?;
            Ok(Path::rrect(RRect::new_rect_xy(r, radius, radius), None))
        }
        1 => read_path(rd),
        _ => Err(Bad),
    }
}

/// The Z of frame list `target`'s node (0 for none).
pub(super) fn node_z(frame: &[List], target: i32) -> f32 {
    usize::try_from(target)
        .ok()
        .and_then(|i| frame.get(i))
        .map_or(0.0, |l| l.z)
}

/// `DRAW_SHADOW`: the ambient and spot shadow of an outline under a light in device space, as
/// hwui draws elevation shadows (`SkShadowUtils::DrawShadow`, analytic for round rects). The
/// outline is at height `z` under the op's own light (slot 0), or for a render node's (slot 1)
/// on the plane `z = a·x + b·y + c` (hwui's Z parameters, tilted by 3D rotations) under the
/// frame's `frame_light`, which also scales the colors' alpha (none: nothing drawn). In a kept
/// layer being rendered, `light_map` maps the light into it. Not drawn (read only) unless
/// `draw`.
pub(super) fn draw_shadow(
    rd: &mut Reader,
    canvas: &Canvas,
    slot: usize,
    draw: bool,
    light_map: Option<&Matrix>,
    frame_light: Option<&Light>,
) -> R<()> {
    let (light, z_params, ambient, spot, transparent) = match slot {
        0 => {
            let light = Point3::new(rd.f()?, rd.f()?, rd.f()?);
            let radius = rd.f()?;
            let z = Point3::new(0.0, 0.0, rd.f()?);
            let (ambient, spot) = (rd.i()? as u32, rd.i()? as u32);
            (Some((light, radius)), z, ambient, spot, rd.bool()?)
        }
        1 => {
            let z = Point3::new(rd.f()?, rd.f()?, rd.f()?);
            let caster_alpha = rd.f()?;
            let (ambient, spot) = (rd.i()? as u32, rd.i()? as u32);
            match frame_light {
                Some(l) => (
                    Some((l.pos, l.radius)),
                    z,
                    scale_alpha(ambient, l.ambient_alpha as f32 * caster_alpha),
                    scale_alpha(spot, l.spot_alpha as f32 * caster_alpha),
                    caster_alpha < 1.0,
                ),
                None => (None, z, 0, 0, false),
            }
        }
        _ => return Err(Bad),
    };
    let path = read_outline(rd)?;
    let Some((mut light, light_radius)) = light.filter(|_| draw) else {
        return Ok(());
    };
    if let Some(m) = light_map {
        let p = m.map_point(Point::new(light.x, light.y));
        (light.x, light.y) = (p.x, p.y);
    }
    let (ambient, spot) = (Color::new(ambient), Color::new(spot));
    let flags = if transparent {
        ShadowFlags::TRANSPARENT_OCCLUDER
    } else {
        ShadowFlags::empty()
    };
    shadow_utils::draw_shadow(
        canvas,
        &path,
        z_params,
        light,
        light_radius,
        ambient,
        spot,
        flags,
    );
    Ok(())
}

/// `color` with its alpha times `alpha255` / 255, truncated (hwui `multiplyAlpha`, as the
/// framework scaled it in float).
pub(super) fn scale_alpha(color: u32, alpha255: f32) -> u32 {
    let a = ((color >> 24) as f32 * alpha255 / 255.0) as u32;
    (color & 0x00FF_FFFF) | a << 24
}
