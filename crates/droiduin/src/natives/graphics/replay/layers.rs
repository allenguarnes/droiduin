//! Kept layers (`LAYER`): a render node drawn through a compositing layer (a view's
//! `setLayerType`, `RenderNode.setUseCompositingLayer`) keeps its rendering between frames, as
//! hwui's layers do, and is rendered again only when its content changes. Property changes
//! (the node's transform, alpha, clips, layer paint) composite the kept image again.
//!
//! Replay runs on the main thread into the frame's `Picture`, which the render thread draws
//! later. A hardware layer is kept as a picture-backed image (`Image::deferred_from_picture`):
//! the frame picture only draws that image, and Ganesh renders it into a texture the first time
//! it is drawn and keeps the texture in its resource cache under the image's unique id
//! (budgeted, purged least recently used first, and freed once the image is gone); the raster
//! backend keeps its pixels in Skia's resource cache the same way. A software layer
//! (`View.LAYER_TYPE_SOFTWARE`) is rasterized here, on the CPU, into a bitmap image, which a GPU
//! backend uploads once. While a layer is unchanged, neither thread replays its content.
//!
//! A layer is keyed by its node's list id and holds a signature of its content: the versions
//! (one per recording) and sizes of the node's list and, transitively, the lists of the nodes it
//! draws, those nodes' property prologues and Z, the unique ids of every list's bitmaps (a
//! bitmap's image changes with its pixels), and the frame's light (their shadows'). The layer's own prologue (its transform, alpha and
//! paint) is not part of it. Content that changes every frame is not kept: a layer whose
//! signature changed is drawn in place through a `saveLayer`, as without caching, and only a
//! signature seen again on the next frame renders the kept image.
//!
//! Memory: a frame's root list owns the layers it drew last; when it draws a frame without one
//! (its view hidden, detached or scrolled away), the layer is dropped. Layers no frame drew for
//! [`STALE`] frames are dropped too, and kept images are capped at [`BUDGET`] bytes (estimated
//! as 4 per pixel), least recently drawn first.
//!
//! Elevation shadows inside a kept layer use the light where the layer was when it was
//! rendered, as hwui's.
//!
//! Holes (`PUNCH_HOLE`, a SurfaceView's): hwui punches a hole found in a layer's content into
//! what the layer is drawn onto as well, before it draws the layer there
//! (`RenderNodeDrawable::drawContent`, `TransformCanvas`), through every layer around it, so
//! the surface below the window shows. Here the holes of a layer's content are collected
//! while it replays ([`Holes`]: each hole's shape in the layer's px, cut to the bounds of the
//! clip it was punched under; hwui replays the clips themselves, so a round clip rounds the
//! hole there and not here), kept with the kept image, and punched into the canvas the layer
//! is composited on, which collects them in turn when it is a layer's. A layer drawn in
//! place learns of its holes only while it draws, too late for the canvas under it: the
//! first frame of a layer with a hole leaves that canvas whole, and from the next one such a
//! layer renders into an image first, every frame.
//!
//! With `-Ddroiduin.no_layer_cache=1` (`droiduin.graphics.Debug.KEEP_LAYERS`) the `LAYER` op
//! says not to keep (slot 3), and every layer is drawn in place, as before caching.

use std::collections::HashMap;
use std::collections::hash_map::Entry as Slot;
use std::sync::Once;
use std::sync::atomic::{AtomicU64, Ordering};

use skia_safe::canvas::SaveLayerRec;
use skia_safe::image::BitDepth;
use skia_safe::{
    BlendMode, Canvas, ColorSpace, FilterMode, IRect, Image, Matrix, MipmapMode, Paint, Path,
    PathOp, PictureRecorder, Rect, SamplingOptions, TileMode, image_filters, images, surfaces,
};

use super::reader::R;
use super::{Light, List, MAX_DEPTH, Replayer};

/// Bytes of kept images (4 per pixel) before the least recently drawn are dropped. Also the
/// floor of Skia's resource cache, where the raster backend keeps rendered hardware layers.
const BUDGET: usize = 96 << 20;

/// Frames (root replays) a layer no frame drew is kept for.
const STALE: u64 = 600;

/// Largest kept layer side; larger layers are drawn in place every frame.
const MAX_SIDE: i32 = 8192;

/// Lists a signature reads before giving up (the layer is then drawn in place).
const MAX_SIGNED: usize = 4096;

/// Layer renders (drawn in place or into a kept image) and draws of a kept image, for tests.
static RENDERED: AtomicU64 = AtomicU64::new(0);
static REUSED: AtomicU64 = AtomicU64::new(0);

/// The process-wide layer counters: renders and reuses of kept images.
pub(crate) fn stats() -> [u64; 2] {
    [
        RENDERED.load(Ordering::Relaxed),
        REUSED.load(Ordering::Relaxed),
    ]
}

/// A `LAYER` op read from a node's prologue.
pub(super) struct Layer {
    pub(super) width: f32,
    pub(super) height: f32,
    pub(super) paint: Paint,
    pub(super) software: bool,
    /// False with layer caching off (`droiduin.no_layer_cache`): drawn in place every frame.
    pub(super) keep: bool,
}

/// A hole punched in a layer's content, in the layer's px.
pub(super) struct Hole {
    path: Path,
    alpha: f32,
}

/// The holes punched in the layer whose content is replaying.
#[derive(Default)]
pub(super) struct Holes {
    /// The replay canvas's device px to the layer's; `None` outside any layer.
    to_layer: Option<Matrix>,
    found: Vec<Hole>,
}

impl Holes {
    /// Starts a frame: no layer is open.
    pub(super) fn reset(&mut self) {
        self.to_layer = None;
        self.found.clear();
    }
}

/// One node's kept layer.
struct Kept {
    signature: u64,
    size: (i32, i32),
    software: bool,
    /// Rendered once the signature was seen on two frames.
    image: Option<Image>,
    /// The holes of the image's content.
    holes: Vec<Hole>,
    /// The root list that drew it last, and that frame's serial.
    owner: i32,
    drawn: u64,
}

/// A thread's kept layers.
#[derive(Default)]
pub(super) struct Layers {
    kept: HashMap<i32, Kept>,
    /// Bytes of the kept images.
    bytes: usize,
    /// Root replays so far, and the current one's root list.
    serial: u64,
    owner: i32,
    /// Signature traversal scratch: frame list, depth.
    stack: Vec<(usize, usize)>,
    /// The lists whose layer content had holes when it last rendered, and that frame's serial.
    holed: HashMap<i32, u64>,
}

impl Layers {
    /// Starts a frame (a root replay) of root list `owner`.
    pub(super) fn begin(&mut self, owner: i32) {
        self.serial += 1;
        self.owner = owner;
    }

    /// Ends the frame: drops the layers its root drew before but not now, stale ones, and
    /// images over the budget, least recently drawn first.
    pub(super) fn end(&mut self) {
        let (owner, serial) = (self.owner, self.serial);
        let mut bytes = self.bytes;
        self.kept.retain(|_, k| {
            let keep = (k.owner != owner || k.drawn == serial) && serial - k.drawn <= STALE;
            if !keep {
                bytes -= k.bytes();
            }
            keep
        });
        self.holed.retain(|_, drawn| serial - *drawn <= STALE);
        while bytes > BUDGET {
            let oldest = self
                .kept
                .iter()
                .filter(|(_, k)| k.image.is_some() && k.drawn != serial)
                .min_by_key(|(_, k)| k.drawn)
                .map(|(&id, _)| id);
            let Some(id) = oldest else { break };
            if let Some(k) = self.kept.remove(&id) {
                bytes -= k.bytes();
            }
        }
        self.bytes = bytes;
    }
}

impl Kept {
    fn bytes(&self) -> usize {
        if self.image.is_some() {
            self.size.0 as usize * self.size.1 as usize * 4
        } else {
            0
        }
    }
}

/// What a layer's draw does this frame.
enum Plan {
    /// Composite the kept image.
    Reuse(Image),
    /// Render the kept image, then composite it.
    Render,
    /// Draw the content in place through a layer (changed content, or not keepable).
    InPlace,
}

impl Replayer {
    /// Draws frame list `target` (`node`) through its `layer`, in the node's prologue context
    /// on `canvas` (restored by the caller).
    pub(super) fn draw_layer(
        &mut self,
        frame: &[List],
        target: usize,
        node: &List,
        layer: Layer,
        canvas: &Canvas,
    ) -> R<()> {
        let (w, h) = (layer.width.ceil() as i32, layer.height.ceil() as i32);
        if w <= 0 || h <= 0 {
            return Ok(());
        }
        let plan = if layer.keep
            && w <= MAX_SIDE
            && h <= MAX_SIDE
            && (w as usize * h as usize * 4) <= BUDGET / 2
        {
            match signature(frame, target, self.frame_light, &mut self.layers.stack) {
                Some(signature) => self.layers.plan(node.id, signature, (w, h), layer.software),
                None => Plan::InPlace,
            }
        } else {
            Plan::InPlace
        };
        let image = match plan {
            Plan::Reuse(image) => {
                REUSED.fetch_add(1, Ordering::Relaxed);
                // The kept holes are lent to the punching, which may collect into another
                // layer's.
                let holes = match self.layers.kept.get_mut(&node.id) {
                    Some(k) => std::mem::take(&mut k.holes),
                    None => Vec::new(),
                };
                self.punch_holes(canvas, &holes);
                if let Some(k) = self.layers.kept.get_mut(&node.id) {
                    k.holes = holes;
                }
                image
            }
            Plan::InPlace if !self.layers.holed.contains_key(&node.id) => {
                RENDERED.fetch_add(1, Ordering::Relaxed);
                let bounds = Rect::from_wh(layer.width, layer.height);
                let to_layer = canvas.local_to_device_as_3x3().invert();
                save_effect_layer(canvas, &bounds, &layer.paint);
                let (result, holes) =
                    self.collecting_holes(to_layer, |r| r.run_nested(frame, node, canvas));
                self.layers.note_holes(node.id, &holes);
                return result;
            }
            Plan::InPlace | Plan::Render => {
                RENDERED.fetch_add(1, Ordering::Relaxed);
                let (image, holes) = self.collecting_holes(Some(Matrix::new_identity()), |r| {
                    r.render_layer(frame, node, (w, h), layer.software, canvas)
                });
                let image = image?;
                self.layers.note_holes(node.id, &holes);
                self.punch_holes(canvas, &holes);
                if matches!(plan, Plan::Render)
                    && let Some(k) = self.layers.kept.get_mut(&node.id)
                {
                    k.image = Some(image.clone());
                    k.holes = holes;
                    self.layers.bytes += k.bytes();
                }
                image
            }
        };
        composite(canvas, &image, &layer.paint, (w, h));
        Ok(())
    }

    /// `PUNCH_HOLE`: erases `hole` from `canvas` by `alpha` (hwui `SkiaCanvas::punchHole`) and,
    /// while a layer's content replays, notes it for the canvas the layer is drawn onto.
    pub(super) fn punch_hole(&mut self, canvas: &Canvas, hole: &Path, alpha: f32) {
        let alpha = (alpha * self.alpha).clamp(0.0, 1.0);
        let mut paint = Paint::default();
        paint.set_alpha_f(alpha).set_blend_mode(BlendMode::DstOut);
        canvas.draw_path(hole, &paint);
        let (Some(to_layer), Some(clip)) = (self.holes.to_layer, canvas.device_clip_bounds())
        else {
            return;
        };
        let (clip, _) = to_layer.map_rect(Rect::from_irect(clip));
        let hole =
            hole.with_transform(&Matrix::concat(&to_layer, &canvas.local_to_device_as_3x3()));
        if let Some(path) = hole.op(&Path::rect(clip, None), PathOp::Intersect)
            && !path.is_empty()
        {
            self.holes.found.push(Hole { path, alpha });
        }
    }

    /// Punches a layer's `holes` into `canvas`, in the layer's node context: before the layer
    /// is composited there.
    fn punch_holes(&mut self, canvas: &Canvas, holes: &[Hole]) {
        for hole in holes {
            self.punch_hole(canvas, &hole.path, hole.alpha);
        }
    }

    /// Runs `content`, the replay of a layer's content on a canvas whose device px `to_layer`
    /// maps to the layer's, and returns the holes it punched.
    fn collecting_holes<T>(
        &mut self,
        to_layer: Option<Matrix>,
        content: impl FnOnce(&mut Self) -> T,
    ) -> (T, Vec<Hole>) {
        let outer_map = std::mem::replace(&mut self.holes.to_layer, to_layer);
        let outer = std::mem::take(&mut self.holes.found);
        let result = content(self);
        let found = std::mem::replace(&mut self.holes.found, outer);
        self.holes.to_layer = outer_map;
        (result, found)
    }

    /// Renders `node`'s content into a new `size` image: a picture-backed one the renderer
    /// rasterizes, or for a `software` layer, a bitmap rasterized now. Elevation shadows inside
    /// use the frame's light mapped into the layer from `canvas`'s current matrix.
    fn render_layer(
        &mut self,
        frame: &[List],
        node: &List,
        (w, h): (i32, i32),
        software: bool,
        canvas: &Canvas,
    ) -> R<Image> {
        // The light is in the frame's device px: map it into the layer's px (through an
        // enclosing layer's map first).
        let outer = self.light.take();
        self.light = match (canvas.local_to_device_as_3x3().invert(), &outer) {
            (Some(inv), Some(o)) => Some(Matrix::concat(&inv, o)),
            (inv, _) => inv,
        };
        // The content renders on its own, as hwui's layers: without the multipliers of where
        // the layer is drawn, and a software layer as a software canvas.
        let outer_alpha = std::mem::replace(&mut self.alpha, 1.0);
        let outer_alphas = std::mem::take(&mut self.alphas);
        let outer_software = self.software;
        self.software |= software;
        let result = if software {
            match surfaces::raster(
                &skia_safe::ImageInfo::new_n32_premul((w, h), None),
                None,
                Some(&crate::natives::graphics::surface_props()),
            ) {
                Some(mut surface) => self
                    .run_nested(frame, node, surface.canvas())
                    .map(|()| surface.image_snapshot()),
                None => Err(super::reader::Bad),
            }
        } else {
            init_raster_budget();
            let mut rec = PictureRecorder::new();
            let content = rec.begin_recording(Rect::from_irect(IRect::from_wh(w, h)), false);
            self.run_nested(frame, node, content).and_then(|()| {
                let picture = rec
                    .finish_recording_as_picture(None)
                    .ok_or(super::reader::Bad)?;
                images::deferred_from_picture(
                    picture,
                    (w, h),
                    None,
                    None,
                    BitDepth::U8,
                    // Required; untagged colors and bitmaps are sRGB, so nothing converts.
                    ColorSpace::new_srgb(),
                    crate::natives::graphics::surface_props(),
                )
                .ok_or(super::reader::Bad)
            })
        };
        self.light = outer;
        self.alpha = outer_alpha;
        self.alphas = outer_alphas;
        self.software = outer_software;
        result
    }
}

impl Layers {
    /// Records whether the layer content of list `id`, just rendered, had `holes`.
    fn note_holes(&mut self, id: i32, holes: &[Hole]) {
        if holes.is_empty() {
            self.holed.remove(&id);
        } else {
            self.holed.insert(id, self.serial);
        }
    }

    /// This frame's plan for the layer of list `id`, recording that the frame drew it.
    fn plan(&mut self, id: i32, signature: u64, size: (i32, i32), software: bool) -> Plan {
        let (owner, serial) = (self.owner, self.serial);
        match self.kept.entry(id) {
            Slot::Occupied(mut o) => {
                let k = o.get_mut();
                k.owner = owner;
                k.drawn = serial;
                if k.signature == signature && k.size == size && k.software == software {
                    return match &k.image {
                        Some(image) => Plan::Reuse(image.clone()),
                        None => Plan::Render,
                    };
                }
                self.bytes -= k.bytes();
                k.image = None;
                k.holes.clear();
                k.signature = signature;
                k.size = size;
                k.software = software;
                Plan::InPlace
            }
            Slot::Vacant(v) => {
                v.insert(Kept {
                    signature,
                    size,
                    software,
                    image: None,
                    holes: Vec::new(),
                    owner,
                    drawn: serial,
                });
                Plan::InPlace
            }
        }
    }
}

/// Draws a kept layer image at the origin with the layer's paint: as restoring a layer of that
/// content would (alpha, blend mode, color filter), through the paint's image filter if any.
fn composite(canvas: &Canvas, image: &Image, paint: &Paint, (w, h): (i32, i32)) {
    // Under a translation alone, the image lands on whole device pixels and is copied
    // (nearest: a CPU blit, not a bilinear filter over the whole layer); under any other
    // transform it is filtered, as hwui's.
    let m = canvas.local_to_device_as_3x3();
    let save = canvas.save();
    let filter = if m.is_translate() {
        let (tx, ty) = (m.translate_x(), m.translate_y());
        canvas.translate((tx.round() - tx, ty.round() - ty));
        FilterMode::Nearest
    } else {
        FilterMode::Linear
    };
    let sampling = SamplingOptions::new(filter, MipmapMode::None);
    if paint.image_filter().is_some() {
        save_effect_layer(canvas, &Rect::from_iwh(w, h), paint);
        canvas.draw_image_with_sampling_options(image, (0, 0), sampling, None);
        canvas.restore();
    } else {
        canvas.draw_image_with_sampling_options(image, (0, 0), sampling, Some(paint));
    }
    canvas.restore_to_count(save);
}

/// Opens the layer a node of `bounds` draws into, restored with `paint`. The content is
/// limited to `bounds`, but what the paint's image filter (a `RenderEffect`) draws from it
/// is not: hwui filters the node-sized layer image and draws the result wherever it lands,
/// so a blur spreads past the node (Compose's unbounded `Modifier.blur`). Bounds given to
/// Skia's `saveLayer` would also cut the filter's output off there. The filter's source is
/// cropped to `bounds`, as that image is: its tile modes apply at the node's edges (a clamped
/// blur repeats them, Compose's default `Modifier.blur`, rather than fading out).
pub(super) fn save_effect_layer(canvas: &Canvas, bounds: &Rect, paint: &Paint) {
    if let Some(filter) = paint.image_filter() {
        let mut paint = paint.clone();
        if let Some(source) = image_filters::crop(bounds, TileMode::Decal, None) {
            paint.set_image_filter(image_filters::compose(filter, source));
        }
        canvas.save_layer(&SaveLayerRec::default().paint(&paint));
        canvas.clip_rect(bounds, None, false);
    } else {
        canvas.save_layer(&SaveLayerRec::default().bounds(bounds).paint(paint));
    }
}

/// Raises Skia's resource cache, where the raster backend keeps the pixels of drawn hardware
/// layers, to at least [`BUDGET`].
fn init_raster_budget() {
    static ONCE: Once = Once::new();
    ONCE.call_once(|| {
        if skia_safe::graphics::resource_cache_total_bytes_limit() < BUDGET {
            skia_safe::graphics::set_resource_cache_total_bytes_limit(BUDGET);
        }
    });
}

/// The content signature of frame list `target`'s layer (see the module docs); `None` when it
/// draws more than [`MAX_SIGNED`] lists.
fn signature(
    frame: &[List],
    target: usize,
    light: Option<Light>,
    stack: &mut Vec<(usize, usize)>,
) -> Option<u64> {
    let mut h = Mix(0);
    // Shadows of the nodes inside are drawn under the frame's light.
    if let Some(l) = light {
        for v in [l.pos.x, l.pos.y, l.pos.z, l.radius] {
            h.word(u64::from(v.to_bits()));
        }
        h.word(u64::from(l.ambient_alpha as u32) | u64::from(l.spot_alpha as u32) << 32);
    }
    stack.clear();
    stack.push((target, 0));
    let mut read = 0;
    while let Some((k, depth)) = stack.pop() {
        read += 1;
        if read > MAX_SIGNED {
            return None;
        }
        let l = frame.get(k)?;
        h.word(u64::from(l.id as u32) | u64::from(l.version as u32) << 32);
        h.word(l.ops.len() as u64);
        if k != target {
            h.bytes(l.prologue);
            h.word(u64::from(l.z.to_bits()));
        }
        for image in l.images {
            h.word(image.as_ref().map_or(0, |i| u64::from(i.unique_id())));
        }
        for &n in l.nodes {
            h.word(u64::from(n > 0));
            if n > 0 && depth + 1 < MAX_DEPTH {
                stack.push((n as usize, depth + 1));
            }
        }
    }
    Some(h.0)
}

/// A 64-bit mix: each step is a bijection of the state, injective in the word, so sequences
/// differing in one word always differ.
struct Mix(u64);

impl Mix {
    fn word(&mut self, v: u64) {
        self.0 = (self.0 ^ v)
            .wrapping_mul(0x9E37_79B9_7F4A_7C15)
            .rotate_left(29);
    }

    fn bytes(&mut self, b: &[u8]) {
        let (words, rest) = b.as_chunks::<8>();
        for w in words {
            self.word(u64::from_le_bytes(*w));
        }
        let mut tail = [0; 8];
        tail[..rest.len()].copy_from_slice(rest);
        self.word(u64::from_le_bytes(tail));
        self.word(b.len() as u64);
    }
}
