//! `Bitmap.Config.HARDWARE` pixels: kept only on the GPU, as AOSP keeps them only in a
//! graphics buffer (`Bitmap::allocateHardwareBitmap`, `HardwareBitmapUploader`).
//!
//! A HARDWARE bitmap starts with CPU pixels (decoded, copied or drawn); the render thread
//! uploads them into a texture of its GPU context as soon as it has one ([`serve`]), and the
//! bitmap then frees its CPU pixels and draws the texture. Replay records the texture image
//! itself into frames, so Ganesh draws it without looking up or rewrapping a cached upload per
//! frame. Reading the pixels back (`copy`, `compress`, a software canvas drawing it) asks the
//! render thread to read the texture ([`read_back`]), as AOSP reads its buffer back.
//!
//! Ganesh objects are not thread-safe: a texture image may be referenced from any thread
//! (the bitmap, recorded pictures, kept render nodes), but its last reference must go on the
//! render thread. The registry here keeps one reference to every texture it made and drops it
//! on the render thread only once it is the last ([`serve`], [`sweep`]). When the GPU context
//! goes (a renderer failure, or quitting: [`detach`]), every texture is read back into its
//! bitmap first; textures still referenced elsewhere then outlive an abandoned context, which
//! frees nothing on the GPU when they finally go.
//!
//! Without a GPU renderer (raster, headless, before the GPU backend takes over) HARDWARE
//! bitmaps keep their CPU pixels and draw from them, as they would before any upload.

use std::sync::atomic::{AtomicI64, Ordering::Relaxed};
use std::sync::mpsc::{SyncSender, sync_channel};
use std::sync::{Mutex, MutexGuard, Weak};
use std::time::Duration;

use skia_safe::gpu::DirectContext;
use skia_safe::{Bitmap, ConditionallySend, Image, ImageInfo};

use super::bitmap::NativeBitmap;

/// How long a read-back waits for the render thread before giving up (it is then
/// transparent).
const READ_BACK_WAIT: Duration = Duration::from_secs(5);

/// A texture image the registry holds, made and released only on the render thread.
struct Texture {
    bitmap: Weak<NativeBitmap>,
    image: Image,
}

impl Drop for Texture {
    fn drop(&mut self) {
        GPU_BYTES.fetch_sub(bytes(&self.image), Relaxed);
    }
}

/// Bytes of the textures the registry holds (native statistics).
static GPU_BYTES: AtomicI64 = AtomicI64::new(0);

fn bytes(image: &Image) -> i64 {
    image.image_info().compute_min_byte_size() as i64
}

/// Bytes of HARDWARE bitmaps' textures (`droiduin.runtime.NativeStats`).
pub(crate) fn gpu_bytes() -> i64 {
    GPU_BYTES.load(Relaxed)
}

/// A read-back the render thread owes a waiting thread.
struct ReadBack {
    image: Image,
    info: ImageInfo,
    reply: SyncSender<Option<Bitmap>>,
}

#[derive(Default)]
struct Registry {
    /// HARDWARE bitmaps still on the CPU, for the next GPU context.
    waiting: Vec<Weak<NativeBitmap>>,
    textures: Vec<Texture>,
    read_backs: Vec<ReadBack>,
    /// Wakes the render thread to [`serve`]; set while it has a GPU context.
    wake: Option<Box<dyn Fn() + Send>>,
}

// SAFETY: the texture images in it are only made, read and dropped by the render thread (other
// threads only move them in and out under the lock: a reference count change, never the last
// one); the bitmaps and senders are `Send`.
unsafe impl Send for Registry {}

static REGISTRY: Mutex<Option<Registry>> = Mutex::new(None);

fn registry() -> MutexGuard<'static, Option<Registry>> {
    REGISTRY.lock().unwrap_or_else(|e| e.into_inner())
}

fn with<R>(f: impl FnOnce(&mut Registry) -> R) -> R {
    f(registry().get_or_insert_with(Registry::default))
}

/// A new HARDWARE bitmap: uploaded by the render thread when it has a GPU context.
pub(super) fn queue(bitmap: Weak<NativeBitmap>) {
    with(|r| {
        r.waiting.push(bitmap);
        if let Some(wake) = &r.wake {
            wake();
        }
    });
}

/// The pixels of GPU-only `image` (laid out as `info`), read back by the render thread; `None`
/// if it has no GPU context any more or does not answer in time.
pub(super) fn read_back(image: Image, info: ImageInfo) -> Option<Bitmap> {
    let (reply, answer) = sync_channel(1);
    let asked = with(|r| {
        let wake = r.wake.as_ref()?;
        r.read_backs.push(ReadBack { image, info, reply });
        wake();
        Some(())
    });
    asked?;
    answer.recv_timeout(READ_BACK_WAIT).ok().flatten()
}

/// Render thread: a GPU context is current from now on; `wake` makes the render thread call
/// [`serve`] soon.
pub(crate) fn attach(wake: Box<dyn Fn() + Send>) {
    with(|r| r.wake = Some(wake));
}

/// Render thread, with its GPU context current: uploads the waiting bitmaps, answers the
/// read-backs and drops the textures nothing else uses any more.
pub(crate) fn serve(ctx: &mut DirectContext) {
    let (waiting, read_backs) = with(|r| {
        (
            std::mem::take(&mut r.waiting),
            std::mem::take(&mut r.read_backs),
        )
    });
    let mut made = Vec::new();
    for weak in waiting {
        if let Some(bitmap) = weak.upgrade()
            && let Some(image) = bitmap.upload(ctx)
        {
            GPU_BYTES.fetch_add(bytes(&image), Relaxed);
            made.push(Texture {
                bitmap: weak,
                image,
            });
        }
    }
    with(|r| r.textures.extend(made));
    sweep();
    for rb in read_backs {
        let pixels = read(ctx, &rb.image, &rb.info);
        let _ = rb.reply.send(pixels);
    }
}

/// Render thread: drops textures nothing uses any more (their bitmaps are gone and no frame
/// draws them). Cheap when there are none.
pub(crate) fn sweep() {
    // A texture whose bitmap is gone and that nothing else references: `can_send` is true
    // only for the last reference, and no other thread can make a new one from nothing.
    let gone: Vec<Texture> = with(|r| {
        r.textures
            .extract_if(.., |t| t.bitmap.strong_count() == 0 && t.image.can_send())
            .collect()
    });
    // Released here, on the render thread, outside the lock.
    drop(gone);
}

/// Render thread, before its GPU context goes: every texture back into its bitmap's CPU
/// pixels (queued again for the next context). If any texture is still referenced elsewhere
/// (a recorded frame, a kept render node), `ctx` is abandoned, so those references free
/// nothing on the GPU wherever they go.
pub(crate) fn detach(ctx: &mut DirectContext) {
    let (textures, read_backs) = with(|r| {
        r.wake = None;
        (
            std::mem::take(&mut r.textures),
            std::mem::take(&mut r.read_backs),
        )
    });
    for rb in read_backs {
        let pixels = read(ctx, &rb.image, &rb.info);
        let _ = rb.reply.send(pixels);
    }
    let mut requeue = Vec::new();
    for t in &textures {
        if let Some(bitmap) = t.bitmap.upgrade() {
            bitmap.download(|image, info| read(ctx, image, info));
            requeue.push(t.bitmap.clone());
        }
    }
    with(|r| r.waiting.extend(requeue));
    if let Some(t) = textures.iter().find(|t| !t.image.can_send()) {
        // One reference is never released: an image holds its context, and a Vulkan
        // context frees its allocator's memory when it goes (`GrVkGpu::~GrVkGpu`, abandoned
        // or not), which crashes in the driver when it happens on another thread after the
        // device is gone. One small object per context that goes with textures still drawn.
        std::mem::forget(t.image.clone());
        ctx.abandon();
    }
    drop(textures);
}

/// `image`'s pixels as `info` lays them out; `None` if the GPU cannot read them.
fn read(ctx: &mut DirectContext, image: &Image, info: &ImageInfo) -> Option<Bitmap> {
    let bitmap = super::bitmap::alloc(info)?;
    let mut pm = bitmap.peek_pixels()?;
    let row = pm.row_bytes();
    let ok = pm.bytes_mut().is_some_and(|px| {
        image.read_pixels_with_context(
            &mut *ctx,
            info,
            px,
            row,
            (0, 0),
            skia_safe::image::CachingHint::Disallow,
        )
    });
    ok.then_some(bitmap)
}
