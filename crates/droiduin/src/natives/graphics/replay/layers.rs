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
//! Holes (`PUNCH_HOLE`, a SurfaceView's), as hwui's (`RenderNodeDrawable::drawContent`,
//! `TransformCanvas`): a layer whose content punches holes (a list in it starts its node's
//! prologue with `HOLES`, hwui's `hasHolePunches`) first replays that content on the canvas it
//! is drawn onto, drawing nothing but the holes ([`Replayer::punching`]): under the content's
//! own matrices and clips, round ones too, so each hole is cut there exactly as where it was
//! punched, on every frame, the first included. A layer inside does the same in turn, so a
//! hole goes through every layer around it, down to the window, and the surface below shows.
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
    Canvas, ColorSpace, FilterMode, IRect, Image, Matrix, MipmapMode, Paint, PictureRecorder, Rect,
    SamplingOptions, TileMode, image_filters, images, surfaces,
};

use super::reader::R;
use super::{Light, List, MAX_DEPTH, Replayer, op};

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

/// One node's kept layer.
struct Kept {
    signature: u64,
    size: (i32, i32),
    software: bool,
    /// Rendered once the signature was seen on two frames.
    image: Option<Image>,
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
        if self.punching {
            // An enclosing layer's holes pre-pass: the holes go through this layer too.
            return self.run_nested(frame, node, canvas);
        }
        let (w, h) = (layer.width.ceil() as i32, layer.height.ceil() as i32);
        if w <= 0 || h <= 0 {
            return Ok(());
        }
        let scanned = scan(frame, target, self.frame_light, &mut self.layers.stack);
        let plan = match scanned {
            Some(scanned)
                if layer.keep
                    && w <= MAX_SIDE
                    && h <= MAX_SIDE
                    && (w as usize * h as usize * 4) <= BUDGET / 2 =>
            {
                self.layers
                    .plan(node.id, scanned.signature, (w, h), layer.software)
            }
            _ => Plan::InPlace,
        };
        // Content too large to scan may punch holes too.
        if scanned.is_none_or(|s| s.holes) {
            self.punch_through(frame, node, canvas)?;
        }
        let image = match plan {
            Plan::Reuse(image) => {
                REUSED.fetch_add(1, Ordering::Relaxed);
                image
            }
            Plan::InPlace => {
                RENDERED.fetch_add(1, Ordering::Relaxed);
                let bounds = Rect::from_wh(layer.width, layer.height);
                save_effect_layer(canvas, &bounds, &layer.paint);
                return self.run_nested(frame, node, canvas);
            }
            Plan::Render => {
                RENDERED.fetch_add(1, Ordering::Relaxed);
                let image = self.render_layer(frame, node, (w, h), layer.software, canvas)?;
                if let Some(k) = self.layers.kept.get_mut(&node.id) {
                    k.image = Some(image.clone());
                    self.layers.bytes += k.bytes();
                }
                image
            }
        };
        composite(canvas, &image, &layer.paint, (w, h));
        Ok(())
    }

    /// hwui's holes pre-pass (`TransformCanvas`): replays `node`'s content on `canvas`, in the
    /// node's context where its layer is about to be drawn, drawing only the holes it punches.
    fn punch_through(&mut self, frame: &[List], node: &List, canvas: &Canvas) -> R<()> {
        let outer = std::mem::replace(&mut self.punching, true);
        let result = self.run_nested(frame, node, canvas);
        self.punching = outer;
        result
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

/// What frame list `target`'s layer draws, read before it is drawn.
#[derive(Clone, Copy)]
struct Scanned {
    /// The content signature (see the module docs).
    signature: u64,
    /// A list in it punches holes.
    holes: bool,
}

/// Scans the content of frame list `target`'s layer; `None` when it draws more than
/// [`MAX_SIGNED`] lists.
fn scan(
    frame: &[List],
    target: usize,
    light: Option<Light>,
    stack: &mut Vec<(usize, usize)>,
) -> Option<Scanned> {
    let mut holes = false;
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
        holes |= l.prologue.first() == Some(&op::HOLES);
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
    Some(Scanned {
        signature: h.0,
        holes,
    })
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
