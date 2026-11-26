//! Render nodes and Z: `DRAW_RENDER_NODE` (the node's prologue in the drawing list's context,
//! then its list with fresh paint slots, or through its kept layer), reorder sections (`REORDER_BEGIN`/`REORDER_END`,
//! nodes sorted by Z as hwui's reorder barriers draw them) and elevation shadows
//! (`DRAW_SHADOW`).

use skia_safe::utils::shadow_utils::{self, ShadowFlags};
use skia_safe::{Canvas, Color, M44, Matrix, Path, Point, Point3, RRect};

use super::reader::{Bad, R, Reader, pick, read_path};
use super::{List, MAX_DEPTH, Replayer, Scope, op};

/// hwui's `MathUtils::isZero` tolerance for Z.
pub(super) const Z_EPSILON: f32 = 0.001;

/// A render node drawn in a reorder section: its frame list, Z and recorded matrix.
pub(super) struct Reordered {
    target: i32,
    z: f32,
    matrix: Matrix,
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
    pub(super) fn draw_reordered(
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
    pub(super) fn draw_node(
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
        self.in_prologue = true;
        self.layer = None;
        while result.is_ok() && rd.pos < node.prologue.len() {
            // `LAYER` comes last.
            if self.layer.is_some() {
                result = Err(Bad);
                break;
            }
            result = self.op(&mut rd, frame, list, canvas, save, initial);
        }
        self.z_section = false;
        self.in_prologue = false;
        let layer = self.layer.take();
        if result.is_ok() {
            result = match layer {
                Some(layer) => self.draw_layer(frame, target as usize, node, layer, canvas),
                None => self.run_nested(frame, node, canvas),
            };
        }
        canvas.restore_to_count(save);
        self.end_alphas(canvas);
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
}

/// The Z of frame list `target`'s node (0 for none).
pub(super) fn node_z(frame: &[List], target: i32) -> f32 {
    usize::try_from(target)
        .ok()
        .and_then(|i| frame.get(i))
        .map_or(0.0, |l| l.z)
}

/// `DRAW_SHADOW`: the ambient and spot shadow of an outline at height `z` under a light in
/// device space, as hwui draws elevation shadows (`SkShadowUtils::DrawShadow`, analytic for
/// round rects). In a kept layer being rendered, `light_map` maps the light into it.
/// Not drawn (read only) unless `draw`.
pub(super) fn draw_shadow(
    rd: &mut Reader,
    canvas: &Canvas,
    draw: bool,
    light_map: Option<&Matrix>,
) -> R<()> {
    let mut light = Point3::new(rd.f()?, rd.f()?, rd.f()?);
    if let Some(m) = light_map {
        let p = m.map_point(Point::new(light.x, light.y));
        (light.x, light.y) = (p.x, p.y);
    }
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
