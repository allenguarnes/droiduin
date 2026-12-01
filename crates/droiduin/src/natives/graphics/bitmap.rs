//! Native bitmaps behind `android.graphics.Bitmap`: pixel storage, decoding through Skia's
//! codecs (PNG, JPEG, BMP, GIF, ICO, WBMP; no WebP in the pinned prebuilt), density scaling at
//! decode time (AOSP `BitmapFactory.cpp`), nine-patch chunks, and a process-wide cache of
//! decoded resource images. A mutable bitmap's allocation can be laid out again in place
//! (AOSP `Bitmap::reconfigure`), which is how a decode writes into an existing bitmap
//! (`BitmapFactory.Options.inBitmap`).
//!
//! Color spaces follow AOSP: a decode keeps the image's embedded ICC space (or
//! `inPreferredColorSpace`, converting into it), as `SkAndroidCodec::computeOutputColorSpace`,
//! and pixels are tagged with it. Drawing converts a tagged bitmap into sRGB, the space every
//! surface here is in, as hwui draws into its sRGB surfaces; `getPixel(s)` read sRGB too.
//!
//! A handle is an `Arc<NativeBitmap>` pointer (`Arc::into_raw`); each Java `Bitmap` owns one
//! strong count and drops it in `nFree` (recycle or cleaner). Replay never copies pixels per
//! frame: [`NativeBitmap::image`] hands out a shared `SkImage` over the pixels, rebuilt only
//! after a mutation, and a GPU backend uploads it once per image id. A HARDWARE bitmap's
//! pixels move to a texture of the render thread's GPU context instead ([`hardware`]).

use std::collections::HashMap;
use std::io::{Read, Seek};
use std::sync::{Arc, LazyLock, Mutex, Weak};

use jni::JNIEnv;
use jni::objects::{JByteArray, JByteBuffer, JClass, JFloatArray, JIntArray, JObject};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use skia_safe::codec::codecs::Decoder;
use skia_safe::codec::{
    bmp_decoder, gif_decoder, ico_decoder, jpeg_decoder, png_decoder, wbmp_decoder, webp_decoder,
};
use skia_safe::{
    AlphaType, Bitmap, Codec, Color, ColorSpace, ColorType, Data, EncodedImageFormat, FilterMode,
    IRect, ISize, Image, ImageInfo, MipmapMode, SamplingOptions, images,
};

use super::{color_space, hardware, ninepatch, source};
use crate::natives::resources::asset_stream::{self, AssetStream};

/// `Bitmap.Config` ordinal to Skia color type (AOSP order: ALPHA_8, RGB_565, ARGB_4444,
/// ARGB_8888, RGBA_F16, HARDWARE, RGBA_1010102). HARDWARE bitmaps are plain N32 here.
const CONFIGS: [ColorType; 7] = [
    ColorType::Alpha8,
    ColorType::RGB565,
    ColorType::ARGB4444,
    ColorType::N32,
    ColorType::RGBAF16,
    ColorType::N32,
    ColorType::RGBA1010102,
];

/// Pixels plus the image replay draws, built lazily and dropped by every mutation.
struct Pixels {
    bitmap: Bitmap,
    image: Option<Image>,
    /// The first allocation, once the pixels were laid out again ([`Pixels::reconfigure`]):
    /// `bitmap` is then a view of its memory.
    backing: Option<Bitmap>,
    /// Serialized nine-patch chunk (see [`ninepatch`]), scaled like the pixels.
    chunk: Option<Box<[u8]>>,
    /// `Bitmap.Config.HARDWARE`: the pixels go to the GPU once the render thread has one.
    hardware: bool,
    /// The GPU copy of a HARDWARE bitmap's pixels ([`hardware`]); `bitmap` then has none of
    /// its own (only its layout) and replay draws this.
    texture: Option<Image>,
}

impl Pixels {
    /// AOSP `Bitmap::reconfigure`: lays the allocation out as `info` with tight rows, in
    /// place. The pixels are whatever the memory held. False, with nothing changed, if the
    /// bitmap is immutable or `info` needs more bytes than the first allocation has.
    fn reconfigure(&mut self, info: &ImageInfo) -> bool {
        if self.bitmap.is_immutable() || info.is_empty() {
            return false;
        }
        let owner = self.backing.as_ref().unwrap_or(&self.bitmap);
        let row_bytes = info.min_row_bytes();
        if info.compute_byte_size(row_bytes) > owner.compute_byte_size() {
            return false;
        }
        let mut view = Bitmap::new();
        // SAFETY: `info` fits in `owner`'s pixel memory (checked above), which `backing` keeps
        // allocated for as long as `bitmap` views it. The view stays mutable, so images of
        // it are copies and never outlive the memory.
        if !unsafe { view.install_pixels(info, owner.pixmap().addr().cast_mut(), row_bytes) } {
            return false;
        }
        let first = std::mem::replace(&mut self.bitmap, view);
        self.backing.get_or_insert(first);
        self.image = None;
        true
    }
}

// SAFETY: an `SkBitmap` is a pixel pointer plus an atomically refcounted pixel ref. It is only
// reached through the `Mutex`, so it is never used from two threads at once.
unsafe impl Send for Pixels {}

pub(crate) struct NativeBitmap {
    pixels: Mutex<Pixels>,
}

impl NativeBitmap {
    pub(super) fn new(
        mut bitmap: Bitmap,
        chunk: Option<Box<[u8]>>,
        immutable: bool,
    ) -> NativeBitmap {
        if immutable {
            // An immutable bitmap's image shares its pixels instead of copying them.
            bitmap.set_immutable();
        }
        NativeBitmap {
            pixels: Mutex::new(Pixels {
                bitmap,
                image: None,
                backing: None,
                chunk,
                hardware: false,
                texture: None,
            }),
        }
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Pixels> {
        self.pixels.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// The image replay draws: shares the pixels of an immutable bitmap; a mutable one is
    /// snapshotted once per mutation. A bitmap in another color space than sRGB is converted
    /// to sRGB here, once, as hwui's draw into an sRGB surface converts it.
    pub fn image(&self) -> Option<Image> {
        let mut p = self.lock();
        if let Some(t) = &p.texture {
            return Some(t.clone());
        }
        if p.image.is_none() {
            let image = images::raster_from_bitmap(&p.bitmap);
            p.image = match p.bitmap.color_space() {
                Some(_) => image.and_then(|i| {
                    i.make_color_space(None, ColorSpace::new_srgb(), Default::default())
                }),
                None => image,
            };
        }
        p.image.clone()
    }

    /// [`Self::image`] for a GPU frame (`gpu`), else [`Self::cpu_image`].
    pub(crate) fn replay_image(&self, gpu: bool) -> Option<Image> {
        if gpu { self.image() } else { self.cpu_image() }
    }

    /// [`Self::image`] for drawing on the CPU (a bitmap's canvas, a PNG): a GPU-only bitmap's
    /// pixels read back from its texture.
    pub(crate) fn cpu_image(&self) -> Option<Image> {
        let p = self.lock();
        if p.texture.is_none() {
            drop(p);
            return self.image();
        }
        drop(p);
        let image = self.with_pixels(images::raster_from_bitmap)??;
        match image.color_space() {
            Some(_) => image.make_color_space(None, ColorSpace::new_srgb(), Default::default()),
            None => Some(image),
        }
    }

    /// Runs `f` on the pixels: the bitmap's own (under its lock), or those of a GPU-only
    /// bitmap read back from its texture. `None` if they could not be read back.
    pub(super) fn with_pixels<R>(&self, f: impl FnOnce(&Bitmap) -> R) -> Option<R> {
        let p = self.lock();
        let Some(texture) = p.texture.clone() else {
            return Some(f(&p.bitmap));
        };
        let info = p.bitmap.info().clone();
        let cs = p.bitmap.color_space();
        // Unlocked while the render thread reads: it locks bitmaps to upload them.
        drop(p);
        let mut pixels = hardware::read_back(texture, info)?;
        pixels.set_color_space(cs);
        Some(f(&pixels))
    }

    /// Makes this a HARDWARE bitmap (immutable from now on): its pixels go to the GPU.
    pub(super) fn set_hardware(self: &Arc<Self>) {
        let mut p = self.lock();
        if p.hardware {
            return;
        }
        p.hardware = true;
        p.bitmap.set_immutable();
        drop(p);
        hardware::queue(Arc::downgrade(self));
    }

    /// Render thread: a HARDWARE bitmap's pixels into a texture of `ctx`, then freed. The
    /// texture image, for [`hardware`]'s registry; `None` if nothing was uploaded.
    pub(super) fn upload(&self, ctx: &mut skia_safe::gpu::DirectContext) -> Option<Image> {
        let mut p = self.lock();
        if !p.hardware || p.texture.is_some() {
            return None;
        }
        let raster = images::raster_from_bitmap(&p.bitmap)?;
        // Made at once on a direct context: the pixels are copied into the texture (or its
        // staging buffer) by the time this returns, and the texture keeps no reference to them.
        let texture = skia_safe::gpu::images::texture_from_image(
            ctx,
            &raster,
            skia_safe::gpu::Mipmapped::No,
            skia_safe::gpu::Budgeted::No,
        )?;
        drop(raster);
        let mut layout = Bitmap::new();
        if !layout.set_info(p.bitmap.info(), None) {
            return None;
        }
        p.bitmap = layout;
        p.backing = None;
        p.image = None;
        p.texture = Some(texture.clone());
        Some(texture)
    }

    /// Render thread, before the texture's context goes: the pixels back on the CPU, from
    /// `read` (transparent if it fails). The texture is dropped here.
    pub(super) fn download(&self, read: impl FnOnce(&Image, &ImageInfo) -> Option<Bitmap>) {
        let mut p = self.lock();
        let Some(texture) = p.texture.take() else {
            return;
        };
        let info = p.bitmap.info().clone();
        let cs = p.bitmap.color_space();
        let Some(mut pixels) = read(&texture, &info).or_else(|| {
            let b = alloc(&info)?;
            b.erase_color(Color::TRANSPARENT);
            Some(b)
        }) else {
            return;
        };
        pixels.set_color_space(cs);
        pixels.set_immutable();
        p.bitmap = pixels;
        p.image = None;
    }

    /// Runs `f` on a raster canvas over the pixels, as a mutation; `None` if the pixels cannot
    /// be drawn into.
    pub fn draw<R>(&self, f: impl FnOnce(&skia_safe::Canvas) -> R) -> Option<R> {
        self.mutate(|bitmap| {
            skia_safe::Canvas::from_bitmap(bitmap, Some(&super::surface_props())).map(|c| f(&c))
        })
    }

    /// Makes `image`, of the bitmap's size with its pixels kept elsewhere (a WebView frame in
    /// shared memory, a TextureView frame), what replay draws until the next mutation or image.
    /// False if the size differs.
    pub fn show(&self, image: Image) -> bool {
        let mut p = self.lock();
        if (image.width(), image.height()) != (p.bitmap.width(), p.bitmap.height()) {
            return false;
        }
        p.image = Some(image);
        true
    }

    /// Runs `f` on the pixels as a mutation: replay's cached image is dropped.
    pub(super) fn mutate<R>(&self, f: impl FnOnce(&Bitmap) -> R) -> R {
        let mut p = self.lock();
        p.image = None;
        let r = f(&p.bitmap);
        p.bitmap.notify_pixels_changed();
        r
    }
}

impl NativeBitmap {
    /// Copies a `size` frame of BGRA premultiplied rows (`data`) into the pixels, as a
    /// mutation, with alpha forced to opaque when `opaque`. False unless the bitmap is N32
    /// (BGRA here) of exactly that size.
    pub fn write_frame(&self, data: &[u8], size: (i32, i32), opaque: bool) -> bool {
        let row = size.0 as usize * 4;
        if data.len() < row * size.1 as usize {
            return false;
        }
        let mut p = self.lock();
        let b = &mut p.bitmap;
        if (b.width(), b.height()) != size
            || b.color_type() != ColorType::BGRA8888
            || b.pixels().is_null()
        {
            return false;
        }
        p.image = None;
        let b = &mut p.bitmap;
        let stride = b.row_bytes();
        let base = b.pixels().cast::<u8>();
        for (y, src) in data.chunks_exact(row).take(size.1 as usize).enumerate() {
            // SAFETY: row `y` of the bitmap's own pixel memory, `row <= stride` bytes, which
            // the bitmap's lock keeps from being used elsewhere.
            let dst = unsafe { std::slice::from_raw_parts_mut(base.add(y * stride), row) };
            dst.copy_from_slice(src);
            if opaque {
                for px in dst.as_chunks_mut::<4>().0 {
                    px[3] = 0xff;
                }
            }
        }
        b.notify_pixels_changed();
        true
    }

    /// A region decode into this bitmap (AOSP `RecyclingClippingPixelAllocator`): it keeps its
    /// size and becomes N32 with alpha type `alpha`, and `f` writes a `size` N32 window at its
    /// top left. False, with the layout unchanged, if the bitmap is immutable, smaller than
    /// `size` or too small for N32, or if `f` fails.
    pub(super) fn decode_window(
        &self,
        size: ISize,
        alpha: AlphaType,
        f: impl FnOnce(&mut Bitmap) -> bool,
    ) -> bool {
        let mut p = self.lock();
        let old = p.bitmap.info().clone();
        if size.width > old.width() || size.height > old.height() {
            return false;
        }
        let info = ImageInfo::new_n32(old.dimensions(), alpha, None);
        if !p.reconfigure(&info) {
            return false;
        }
        let mut window = Bitmap::new();
        // SAFETY: the window is the top left of the pixels just laid out (same row bytes, no
        // larger), which the lock keeps in place while `f` runs.
        let ok = unsafe {
            window.install_pixels(
                &info.with_dimensions(size),
                p.bitmap.pixels(),
                p.bitmap.row_bytes(),
            )
        } && f(&mut window);
        if ok {
            p.chunk = None;
        } else {
            p.reconfigure(&old);
        }
        p.bitmap.notify_pixels_changed();
        ok
    }
}

/// A decode result: the header info Java needs, and the pixels unless only bounds were asked.
pub(crate) struct Decoded {
    pub width: i32,
    pub height: i32,
    pub opaque: bool,
    /// EXIF orientation (`SkEncodedOrigin`, 1 = as stored); `ImageDecoder` applies it.
    pub origin: i32,
    /// `Bitmap.Config` ordinal of the pixels.
    pub config: i32,
    /// The pixels' color space (`None` for sRGB): Java's `outColorSpace`.
    pub color_space: Option<ColorSpace>,
    /// New pixels; `None` for a bounds-only decode and for one into an existing bitmap.
    pub bitmap: Option<Arc<NativeBitmap>>,
}

/// `Bitmap.Config` ordinals a decode produces.
const RGB_565: i32 = 1;
pub(super) const ARGB_8888: i32 = 3;

impl Decoded {
    /// Writes `[width, height, opaque, chunk length, origin, config]` into Java's `outInfo`
    /// (as much as it has room for); `reused` is the bitmap decoded into, if any.
    fn write_info(&self, env: &mut JNIEnv, out: &JIntArray, reused: Option<&NativeBitmap>) {
        let chunk = self
            .bitmap
            .as_deref()
            .or(reused)
            .and_then(|b| b.lock().chunk.as_ref().map(|c| c.len() as jint))
            .unwrap_or(0);
        let info = [
            self.width,
            self.height,
            jint::from(self.opaque),
            chunk,
            self.origin,
            self.config,
        ];
        let room = env.get_array_length(out).unwrap_or(0) as usize;
        let _ = env.set_int_array_region(out, 0, &info[..room.min(info.len())]);
    }

    /// The Java handle: one strong count for the Java `Bitmap`, or 0 for a bounds-only decode.
    fn into_handle(self) -> jlong {
        self.bitmap.map_or(0, |b| Arc::into_raw(b) as jlong)
    }
}

pub(super) fn decoders() -> [Decoder; 7] {
    [
        png_decoder::decoder(),
        jpeg_decoder::decoder(),
        bmp_decoder::decoder(),
        gif_decoder::decoder(),
        ico_decoder::decoder(),
        wbmp_decoder::decoder(),
        webp_decoder::decoder(),
    ]
}

/// A codec for a copy of `data`, if it is an image of a supported format.
pub(crate) fn codec(data: &[u8]) -> Option<Codec<'static>> {
    Codec::from_data_with_decoders(Data::new_copy(data), &decoders())
}

/// What a decode asks for (`BitmapFactory.Options`).
#[derive(Clone, Default)]
pub(crate) struct Request {
    /// `inSampleSize`; below 1 is 1.
    pub sample: i32,
    /// The decoded size scales by `target_density / in_density` when both are non-zero.
    pub in_density: i32,
    pub target_density: i32,
    pub bounds_only: bool,
    pub mutable: bool,
    /// `inPreferredConfig` is RGB_565: an opaque image without a nine-patch chunk decodes to
    /// it, as AOSP. Anything else is N32.
    pub rgb565: bool,
    /// `inPreferredColorSpace`; without it the image's own space (sRGB if it has none).
    pub color_space: Option<ColorSpace>,
}

/// AOSP's decoded size for `inSampleSize`: `SkAndroidCodec::getSampledDimensions` (JPEG
/// rounds up at its native 1/2, 1/4 and 1/8, WebP rounds to nearest, others round down), then
/// `BitmapFactory.cpp`'s fine scale to `size / sample` when that is off by more than a pixel.
fn sampled_size(codec: &Codec, sample: i32) -> ISize {
    let dims = codec.dimensions();
    if sample <= 1 {
        return dims;
    }
    let div =
        |size: ISize, by: i32| ISize::new((size.width / by).max(1), (size.height / by).max(1));
    let native = |by: i32| codec.get_scaled_dimensions(1.0 / by as f32);
    let size = match codec.encoded_format() {
        EncodedImageFormat::WEBP => native(sample),
        EncodedImageFormat::JPEG => match [8, 4, 2].into_iter().find(|by| sample % by == 0) {
            Some(by) => div(native(by), sample / by),
            None => div(dims, sample),
        },
        _ => div(dims, sample),
    };
    let fine = |full: i32, got: i32| {
        let exact = full / sample;
        (full % sample == 0 && exact != got) || (exact + 1 != got && exact != got)
    };
    if fine(dims.width, size.width) || fine(dims.height, size.height) {
        div(dims, sample)
    } else {
        size
    }
}

/// Decodes `data` as `req` asks: sampled by `inSampleSize`, then scaled by the density ratio
/// (rounded as AOSP: `int(size * scale + 0.5)`). With `reuse`, the pixels go into that
/// bitmap's allocation, laid out again at the decoded size and config, and the result has no
/// bitmap of its own. `None` if the data is not a supported image, or if `reuse` is immutable
/// or its allocation is too small (it is then unchanged).
pub(crate) fn decode(data: &[u8], req: &Request, reuse: Option<&NativeBitmap>) -> Option<Decoded> {
    let mut codec = codec(data)?;
    let plan = Plan::new(&codec, req, || ninepatch::find(data));
    if req.bounds_only {
        return Some(plan.decoded);
    }
    plan.decode(&mut codec, req, reuse)
}

/// The bounds-only decode of `req` (`req.bounds_only` set) from `src`, from its position:
/// reads what the codec needs for the header (all of a WebP or ICO), and a PNG's chunk headers
/// when RGB_565 is asked. `None` if it is not a supported image.
pub(super) fn decode_bounds(src: &mut (impl Read + Seek), req: &Request) -> Option<Decoded> {
    let chunk = if req.rgb565 {
        let chunk = ninepatch::find_in(src);
        src.rewind().ok()?;
        chunk
    } else {
        None
    };
    let codec = Codec::from_stream(src, &decoders(), None).ok()?;
    Some(Plan::new(&codec, req, || chunk).decoded)
}

/// What a decode of a codec's image gives for a [`Request`], before any pixel is decoded.
struct Plan {
    decoded: Decoded,
    /// The encoded size, and the decoded one, sampled then scaled by `scale`.
    dims: ISize,
    scaled: ISize,
    scale: f32,
    color_type: ColorType,
    /// The space the codec converts into.
    target: ColorSpace,
    chunk: Option<ninepatch::Chunk>,
}

impl Plan {
    /// The plan for `codec`; `chunk` gives the image's nine-patch chunk, asked only when it
    /// matters (decoding pixels, or RGB_565 asked of an opaque image).
    fn new(codec: &Codec, req: &Request, chunk: impl FnOnce() -> Option<ninepatch::Chunk>) -> Plan {
        let dims = codec.dimensions();
        let sample = req.sample.max(1);
        let sampled = sampled_size(codec, sample);
        let (in_density, target_density) = (req.in_density, req.target_density);
        let scale = if in_density > 0 && target_density > 0 && in_density != target_density {
            target_density as f32 / in_density as f32
        } else {
            1.0
        };
        let scaled = if scale != 1.0 {
            ISize::new(
                ((sampled.width as f32 * scale + 0.5) as i32).max(1),
                ((sampled.height as f32 * scale + 0.5) as i32).max(1),
            )
        } else {
            sampled
        };
        let opaque = codec.info().alpha_type() == AlphaType::Opaque;
        let want_565 = req.rgb565 && opaque;
        let chunk = if want_565 || !req.bounds_only {
            chunk()
        } else {
            None
        };
        let (config, color_type) = if want_565 && chunk.is_none() {
            (RGB_565, ColorType::RGB565)
        } else {
            (ARGB_8888, ColorType::N32)
        };
        // AOSP `SkAndroidCodec::computeOutputColorSpace`: the preferred space, else the encoded
        // one (an ICC profile Skia can't represent as a space reads as none here: sRGB). The
        // codec converts into `target`; the pixels keep it as their tag, none for sRGB.
        let target = req
            .color_space
            .clone()
            .or_else(|| codec.info().color_space())
            .unwrap_or_else(ColorSpace::new_srgb);
        let cs = color_space::normalized(Some(target.clone()));
        Plan {
            decoded: Decoded {
                width: scaled.width,
                height: scaled.height,
                opaque,
                origin: codec.origin() as i32,
                config,
                color_space: cs,
                bitmap: None,
            },
            dims,
            scaled,
            scale,
            color_type,
            target,
            chunk,
        }
    }

    /// Decodes the pixels ([`decode`]).
    fn decode(
        self,
        codec: &mut Codec,
        req: &Request,
        reuse: Option<&NativeBitmap>,
    ) -> Option<Decoded> {
        let Plan {
            mut decoded,
            dims,
            scaled,
            scale,
            color_type,
            target,
            chunk,
        } = self;
        let sample = req.sample.max(1);
        let opaque = decoded.opaque;
        let alpha = if opaque {
            AlphaType::Opaque
        } else {
            AlphaType::Premul
        };
        // Downscaling (density, inSampleSize): JPEG and WebP decode straight to a smaller size
        // (JPEG in 1/8 steps); other codecs report `dims`.
        let fit = (scaled.width as f32 / dims.width as f32)
            .max(scaled.height as f32 / dims.height as f32);
        let decode_dims = if fit < 1.0 {
            codec.get_scaled_dimensions(fit)
        } else {
            dims
        };
        let info = ImageInfo::new(scaled, color_type, alpha, target);
        let chunk = chunk.map(|mut c| {
            if scale != 1.0 || sample != 1 {
                c.scale(scale / sample as f32);
            }
            c.serialize().into_boxed_slice()
        });
        if let Some(reuse) = reuse {
            let mut p = reuse.lock();
            let old = p.bitmap.info().clone();
            if !p.reconfigure(&info) {
                return None;
            }
            if !fill(codec, decode_dims, &p.bitmap) {
                p.reconfigure(&old);
                return None;
            }
            p.bitmap.set_color_space(decoded.color_space.clone());
            p.chunk = chunk;
            p.bitmap.notify_pixels_changed();
        } else {
            let mut bitmap = alloc(&info)?;
            if !fill(codec, decode_dims, &bitmap) {
                return None;
            }
            bitmap.set_color_space(decoded.color_space.clone());
            decoded.bitmap = Some(Arc::new(NativeBitmap::new(bitmap, chunk, !req.mutable)));
        }
        Some(decoded)
    }
}

/// Decodes the image at `decode_dims` (a size the codec offers) into every pixel of `dst`:
/// straight into its memory when the size matches and the codec writes its color type, else
/// through N32 pixels scaled (linear) or converted. Incomplete input counts as decoded.
fn fill(codec: &mut Codec, decode_dims: ISize, dst: &Bitmap) -> bool {
    use skia_safe::codec::Result as R;
    let decoded = |r: R| matches!(r, R::Success | R::IncompleteInput | R::ErrorInInput);
    let Some(mut dst_pm) = dst.peek_pixels() else {
        return false;
    };
    let info = dst.info();
    if decode_dims == info.dimensions() {
        let row_bytes = dst_pm.row_bytes();
        let direct = dst_pm
            .bytes_mut()
            .is_some_and(|b| decoded(codec.get_pixels_with_options(info, b, row_bytes, None)));
        if direct || info.color_type() == ColorType::N32 {
            return direct;
        }
    }
    let tmp_info = ImageInfo::new_n32(decode_dims, info.alpha_type(), info.color_space());
    let Some(tmp) = alloc(&tmp_info) else {
        return false;
    };
    let Some(mut tmp_pm) = tmp.peek_pixels() else {
        return false;
    };
    let row_bytes = tmp_pm.row_bytes();
    let ok = tmp_pm
        .bytes_mut()
        .is_some_and(|b| decoded(codec.get_pixels_with_options(&tmp_info, b, row_bytes, None)));
    let sampling = SamplingOptions::new(FilterMode::Linear, MipmapMode::None);
    ok && tmp.pixmap().scale_pixels(&mut dst_pm, sampling)
}

pub(super) fn alloc(info: &ImageInfo) -> Option<Bitmap> {
    let mut b = Bitmap::new();
    b.try_alloc_pixels_info(info, None).then_some(b)
}

/// The Java handle of new immutable pixels `bitmap` (one strong count).
pub(super) fn immutable_handle(bitmap: Bitmap) -> jlong {
    Arc::into_raw(Arc::new(NativeBitmap::new(bitmap, None, true))) as jlong
}

/// Key of a decoded resource image, shared by every AssetManager of the process.
#[derive(PartialEq, Eq, Hash)]
struct SharedKey {
    apk: Arc<str>,
    file: Box<str>,
    in_density: i32,
    target_density: i32,
}

static SHARED: LazyLock<Mutex<HashMap<SharedKey, Weak<NativeBitmap>>>> =
    LazyLock::new(Mutex::default);

/// Decodes file `file` of APK `apk` once per process and density pair: while any `Bitmap`
/// (or a recorded picture's image) holds the pixels, later decodes share them. `load` reads
/// the encoded bytes on a miss. Concurrent misses may both decode; the last one is kept.
pub(crate) fn decode_shared(
    apk: &Arc<str>,
    file: &str,
    in_density: i32,
    target_density: i32,
    load: impl FnOnce() -> Option<Arc<[u8]>>,
) -> Option<Decoded> {
    let key = SharedKey {
        apk: apk.clone(),
        file: file.into(),
        in_density,
        target_density,
    };
    let hit = SHARED
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(&key)
        .and_then(Weak::upgrade);
    if let Some(b) = hit {
        let p = b.lock();
        let (width, height) = (p.bitmap.width(), p.bitmap.height());
        let opaque = p.bitmap.alpha_type() == AlphaType::Opaque;
        let color_space = p.bitmap.color_space();
        drop(p);
        return Some(Decoded {
            width,
            height,
            opaque,
            origin: 1,
            config: ARGB_8888,
            color_space,
            bitmap: Some(b),
        });
    }
    let req = Request {
        in_density,
        target_density,
        ..Request::default()
    };
    let decoded = decode(&load()?, &req, None)?;
    if let Some(b) = &decoded.bitmap {
        let mut map = SHARED.lock().unwrap_or_else(|e| e.into_inner());
        map.retain(|_, w| w.strong_count() > 0);
        map.insert(key, Arc::downgrade(b));
    }
    Some(decoded)
}

/// Borrows the bitmap behind a Java handle.
///
/// # Safety
/// `h` must be a live handle from this module (Java keeps it until `nFree`).
pub(crate) unsafe fn from_handle<'a>(h: jlong) -> &'a NativeBitmap {
    // SAFETY: per the contract, `h` came from `Arc::into_raw` and its count is still held.
    unsafe { &*(h as *const NativeBitmap) }
}

// ---- JNI: android.graphics.Bitmap ----

pub(super) extern "system" fn create<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    width: jint,
    height: jint,
    config: jint,
    has_alpha: jboolean,
) -> jlong {
    new_bitmap(width, height, config, has_alpha != 0)
        .map_or(0, |b| Arc::into_raw(Arc::new(b)) as jlong)
}

/// `Bitmap.nRetain(h)`: one more count on a live handle, for a decode into the bitmap
/// ([`decode_byte_array`], `region_decoder::decode_region`), which drops it.
pub(super) extern "system" fn retain<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong) {
    // SAFETY: Java passes its live handle, under the display list handle lock.
    unsafe { Arc::increment_strong_count(h as *const NativeBitmap) };
}

/// `Bitmap.nSetHardware(h)`: the bitmap is HARDWARE from now on (immutable, its pixels on the
/// GPU once the render thread has one).
pub(super) extern "system" fn set_hardware<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong) {
    // SAFETY: Java passes its live handle, under the display list handle lock.
    if let Some(b) = unsafe { keep(h) } {
        b.set_hardware();
    }
}

/// Takes over the count `Bitmap.nRetain` added to handle `h` (0 is none).
///
/// # Safety
/// A non-zero `h` must hold a count from [`retain`] that nothing else drops.
pub(super) unsafe fn retained(h: jlong) -> Option<Arc<NativeBitmap>> {
    // SAFETY: per the contract.
    (h != 0).then(|| unsafe { Arc::from_raw(h as *const NativeBitmap) })
}

/// `Bitmap.nReconfigure(h, width, height, config, hasAlpha)`: lays the allocation out again
/// in place ([`Pixels::reconfigure`]); false if it does not fit.
pub(super) extern "system" fn reconfigure<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    width: jint,
    height: jint,
    config: jint,
    has_alpha: jboolean,
) -> jboolean {
    // SAFETY: Java passes its live handle.
    let mut p = unsafe { from_handle(h) }.lock();
    // The color space stays, as AOSP's `Bitmap_reconfigure`.
    let info =
        config_info(width, height, config, has_alpha != 0).with_color_space(p.bitmap.color_space());
    let ok = p.reconfigure(&info);
    p.bitmap.notify_pixels_changed();
    jboolean::from(ok)
}

/// The pixel layout of a `width x height` bitmap of `Bitmap.Config` ordinal `config`.
fn config_info(width: i32, height: i32, config: i32, has_alpha: bool) -> ImageInfo {
    let ct = usize::try_from(config)
        .ok()
        .and_then(|c| CONFIGS.get(c))
        .copied()
        .unwrap_or(ColorType::N32);
    let alpha = if !has_alpha && ct != ColorType::Alpha8 {
        AlphaType::Opaque
    } else {
        AlphaType::Premul
    };
    ImageInfo::new((width, height), ct, alpha, None)
}

/// A transparent mutable bitmap; `None` if the size is invalid or allocation fails.
fn new_bitmap(width: i32, height: i32, config: i32, has_alpha: bool) -> Option<NativeBitmap> {
    let bitmap = alloc(&config_info(width, height, config, has_alpha))?;
    bitmap.erase_color(Color::TRANSPARENT);
    Some(NativeBitmap::new(bitmap, None, false))
}

/// The handle of a `width x height` N32 bitmap drawn from images kept elsewhere
/// ([`NativeBitmap::show`]). Its own pixels are allocated but not written, so they stay
/// untouched memory. 0 if the size is invalid.
pub(crate) fn external_handle(width: i32, height: i32) -> jlong {
    alloc(&ImageInfo::new_n32_premul((width, height), None)).map_or(0, |b| {
        Arc::into_raw(Arc::new(NativeBitmap::new(b, None, false))) as jlong
    })
}

pub(super) extern "system" fn free<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong) {
    // SAFETY: Java frees each handle once, under the display list handle lock.
    unsafe { release(h) }
}

/// Another count of handle `h`'s bitmap (`None` for 0), for a render node's list replay keeps
/// between frames: as hwui's display lists, it keeps drawing the pixels after the app
/// recycles the bitmap, until the node records again.
///
/// # Safety
/// As [`from_handle`].
pub(crate) unsafe fn keep(h: jlong) -> Option<Arc<NativeBitmap>> {
    (h != 0).then(|| {
        let p = h as *const NativeBitmap;
        // SAFETY: per the contract, `p` came from `Arc::into_raw` and its count is still held;
        // the new count is owned by the returned `Arc`.
        unsafe {
            Arc::increment_strong_count(p);
            Arc::from_raw(p)
        }
    })
}

/// Drops the Java count of handle `h` (0 is ignored).
///
/// # Safety
/// A non-zero `h` must be live and is invalid afterwards.
unsafe fn release(h: jlong) {
    if h != 0 {
        // SAFETY: per the contract, `h` came from `Arc::into_raw` and still holds its count.
        drop(unsafe { Arc::from_raw(h as *const NativeBitmap) });
    }
}

/// Copy of the pixels, resized to `width x height` (filtered if asked), mutable, N32.
pub(super) extern "system" fn copy<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    width: jint,
    height: jint,
    filter: jboolean,
) -> jlong {
    // SAFETY: Java passes its live handle.
    let src = unsafe { from_handle(h) };
    let mode = if filter != 0 {
        FilterMode::Linear
    } else {
        FilterMode::Nearest
    };
    let dst = src.with_pixels(|b| {
        let info = ImageInfo::new_n32((width, height), b.alpha_type(), b.color_space());
        let dst = alloc(&info)?;
        let mut pm = dst.peek_pixels()?;
        b.pixmap().scale_pixels(&mut pm, mode).then_some(())?;
        drop(pm);
        Some(dst)
    });
    match dst.flatten() {
        Some(dst) => Arc::into_raw(Arc::new(NativeBitmap::new(dst, None, false))) as jlong,
        None => 0,
    }
}

/// `Bitmap.nColorSpace(h, out)`: `[kind, float form]` of the pixels' color space (see
/// [`color_space::write`]).
pub(super) extern "system" fn get_color_space<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    out: JFloatArray<'l>,
) {
    // SAFETY: Java passes its live handle.
    let cs = unsafe { from_handle(h) }.lock().bitmap.color_space();
    color_space::write(&mut env, cs.as_ref(), &out);
}

/// `Bitmap.nSetColorSpace(h, cs)`: tags the pixels with `cs` (Java's float form; null for
/// sRGB) without changing them, as AOSP `Bitmap::setColorSpace`.
pub(super) extern "system" fn set_color_space<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    cs: JFloatArray<'l>,
) {
    let cs = color_space::normalized(color_space::read(&mut env, &cs));
    // SAFETY: Java passes its live handle.
    let b = unsafe { from_handle(h) };
    let mut p = b.lock();
    p.image = None;
    p.bitmap.set_color_space(cs);
}

pub(super) extern "system" fn get_pixel<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    x: jint,
    y: jint,
) -> jint {
    // SAFETY: Java passes its live handle and checks the coordinates.
    let b = unsafe { from_handle(h) };
    b.with_pixels(|b| {
        if b.color_space().is_some() {
            // Converted to sRGB, as AOSP's `Bitmap_getPixel`.
            let mut px = [0i32];
            b.pixmap().read_pixels(&argb_info(1, 1), &mut px, 4, (x, y));
            return px[0];
        }
        let c = b.get_color((x, y));
        (u32::from(c.a()) << 24 | u32::from(c.r()) << 16 | u32::from(c.g()) << 8 | u32::from(c.b()))
            as jint
    })
    .unwrap_or(0)
}

pub(super) extern "system" fn set_pixel<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    x: jint,
    y: jint,
    color: jint,
) {
    // SAFETY: Java passes its live handle and checks the coordinates.
    unsafe { from_handle(h) }
        .mutate(|b| b.erase(Color::new(color as u32), IRect::from_xywh(x, y, 1, 1)));
}

pub(super) extern "system" fn erase<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong, color: jint) {
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.mutate(|b| b.erase_color(Color::new(color as u32)));
}

/// Unpremultiplied sRGB ARGB ints, as `getPixel`, little-endian BGRA in memory.
fn argb_info(width: i32, height: i32) -> ImageInfo {
    ImageInfo::new(
        (width, height),
        ColorType::BGRA8888,
        AlphaType::Unpremul,
        ColorSpace::new_srgb(),
    )
}

/// `getPixels(out, offset, stride, x, y, w, h)`; Java checks every bound.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn get_pixels<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    out: JIntArray<'l>,
    offset: jint,
    stride: jint,
    x: jint,
    y: jint,
    width: jint,
    height: jint,
) {
    if width <= 0 || height <= 0 {
        return;
    }
    let mut row = vec![0i32; width as usize];
    let info = argb_info(width, 1);
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.with_pixels(|b| {
        for r in 0..height {
            if !b
                .pixmap()
                .read_pixels(&info, &mut row, 4 * width as usize, (x, y + r))
            {
                return;
            }
            if env
                .set_int_array_region(&out, offset + r * stride, &row)
                .is_err()
            {
                return;
            }
        }
    });
}

/// `setPixels(colors, offset, stride, x, y, w, h)`; Java checks every bound.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn set_pixels<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    colors: JIntArray<'l>,
    offset: jint,
    stride: jint,
    x: jint,
    y: jint,
    width: jint,
    height: jint,
) {
    if width <= 0 || height <= 0 {
        return;
    }
    let mut row = vec![0i32; width as usize];
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.mutate(|b| {
        for r in 0..height {
            if env
                .get_int_array_region(&colors, offset + r * stride, &mut row)
                .is_err()
            {
                return;
            }
            for (k, &c) in row.iter().enumerate() {
                b.erase(
                    Color::new(c as u32),
                    IRect::from_xywh(x + k as i32, y + r, 1, 1),
                );
            }
        }
    });
}

/// The pixels' layout as Android exposes it to `copyPixelsToBuffer`: the bitmap's own color
/// and alpha types, but ARGB_8888 as RGBA bytes (Android's `kN32`), with tight rows.
fn raw_info(b: &Bitmap) -> (ImageInfo, usize) {
    let ct = match b.color_type() {
        ColorType::BGRA8888 => ColorType::RGBA8888,
        ct => ct,
    };
    let info = ImageInfo::new(b.dimensions(), ct, b.alpha_type(), None);
    let row = info.min_row_bytes();
    (info, row)
}

/// `Bitmap.nCopyPixelsTo(h, out)`: the pixels in Android's memory layout into `out`, which
/// Java sized to `getByteCount()`.
pub(super) extern "system" fn copy_pixels_to<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    out: JByteArray<'l>,
) {
    // SAFETY: Java passes its live handle.
    let buf = unsafe { from_handle(h) }.with_pixels(|b| {
        let (info, row) = raw_info(b);
        let mut buf = vec![0u8; row * info.height() as usize];
        b.pixmap()
            .read_pixels(&info, &mut buf, row, (0, 0))
            .then_some(buf)
    });
    if let Some(buf) = buf.flatten() {
        // SAFETY: u8 and i8 share their layout.
        let signed = unsafe { std::slice::from_raw_parts(buf.as_ptr().cast(), buf.len()) };
        let _ = env.set_byte_array_region(&out, 0, signed);
    }
}

/// `Bitmap.nCopyPixelsFrom(h, src)`: replaces the pixels with `src`, in Android's memory
/// layout and at least `getByteCount()` long (Java checks).
pub(super) extern "system" fn copy_pixels_from<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    src: JByteArray<'l>,
) {
    let Ok(buf) = env.convert_byte_array(&src) else {
        return;
    };
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.mutate(|b| {
        let (info, row) = raw_info(b);
        if let Some(canvas) = skia_safe::Canvas::from_bitmap(b, Some(&super::surface_props())) {
            let _ = canvas.write_pixels(&info, &buf, row, (0, 0));
        }
    });
}

/// A direct buffer's bytes; Java checked it holds the whole bitmap.
fn direct<'a>(env: &JNIEnv, buf: &JByteBuffer) -> Option<&'a mut [u8]> {
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let len = env.get_direct_buffer_capacity(buf).ok()?;
    // SAFETY: the buffer is live for the call (Java holds it).
    Some(unsafe { std::slice::from_raw_parts_mut(ptr, len) })
}

/// `Bitmap.nReadDirect(h, dst)`: `nCopyPixelsTo` into a direct buffer, with no Java copy.
pub(super) extern "system" fn read_direct<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    dst: JByteBuffer<'l>,
) {
    let Some(out) = direct(&env, &dst) else {
        return;
    };
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.with_pixels(|b| {
        let (info, row) = raw_info(b);
        b.pixmap().read_pixels(&info, out, row, (0, 0));
    });
}

/// `Bitmap.nWriteDirect(h, src)`: `nCopyPixelsFrom` from a direct buffer.
pub(super) extern "system" fn write_direct<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    src: JByteBuffer<'l>,
) {
    let Some(buf) = direct(&env, &src) else {
        return;
    };
    // SAFETY: Java passes its live handle.
    unsafe { from_handle(h) }.mutate(|b| {
        let (info, row) = raw_info(b);
        if let Some(canvas) = skia_safe::Canvas::from_bitmap(b, Some(&super::surface_props())) {
            let _ = canvas.write_pixels(&info, buf, row, (0, 0));
        }
    });
}

pub(super) extern "system" fn ninepatch_chunk<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
) -> jbyteArray {
    // SAFETY: Java passes its live handle.
    match &unsafe { from_handle(h) }.lock().chunk {
        Some(c) => env
            .byte_array_from_slice(c)
            .map_or(std::ptr::null_mut(), JByteArray::into_raw),
        None => std::ptr::null_mut(),
    }
}

/// `Bitmap.compress`: the pixels encoded as `format` (`CompressFormat` ordinal: JPEG, PNG,
/// WEBP, WEBP_LOSSY, WEBP_LOSSLESS) at `quality` (0..=100); null if encoding fails. As on
/// Android, the deprecated WEBP is lossless at quality 100, else lossy, and JPEG drops alpha.
pub(super) extern "system" fn compress<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    format: jint,
    quality: jint,
) -> jbyteArray {
    use skia_safe::{jpeg_encoder, png_encoder, webp_encoder};
    // SAFETY: Java passes its live handle under its handle lock.
    let Some(image) = unsafe { from_handle(h) }.cpu_image() else {
        return std::ptr::null_mut();
    };
    let q = quality.clamp(0, 100);
    let webp = |lossless: bool| {
        let compression = if lossless {
            webp_encoder::Compression::Lossless
        } else {
            webp_encoder::Compression::Lossy
        };
        let options = webp_encoder::Options {
            compression,
            quality: q as f32,
        };
        webp_encoder::encode_image(None, &image, &options)
    };
    let data = match format {
        0 => {
            let options = jpeg_encoder::Options {
                quality: q as u32,
                ..Default::default()
            };
            jpeg_encoder::encode_image(None, &image, &options)
        }
        1 => png_encoder::encode_image(None, &image, &Default::default()),
        2 => webp(q == 100),
        3 => webp(false),
        4 => webp(true),
        _ => None,
    };
    data.and_then(|d| env.byte_array_from_slice(d.as_bytes()).ok())
        .map_or(std::ptr::null_mut(), JByteArray::into_raw)
}

// ---- JNI: android.graphics.BitmapFactory ----
//
// Each native takes the request and returns as [`decode_for_java`]. A bounds-only decode of a
// descriptor, an asset or a stream reads only what the codec needs ([`bounds_for_java`]); a
// full one reads the whole source into memory first.

/// `BitmapFactory.nDecode`: decodes `data[offset..offset + length]`.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_byte_array<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    data: JByteArray<'l>,
    offset: jint,
    length: jint,
    color_space: JFloatArray<'l>,
    reuse: jlong,
    info: JIntArray<'l>,
    out_color_space: JFloatArray<'l>,
) -> jlong {
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let Ok(n) = usize::try_from(length) else {
        return 0;
    };
    let mut bytes = vec![0u8; n];
    // SAFETY: `u8` and `i8` have the same layout.
    let dst = unsafe { &mut *(&mut bytes[..] as *mut [u8] as *mut [i8]) };
    if env.get_byte_array_region(&data, offset, dst).is_err() {
        return 0;
    }
    let out = Out {
        info: &info,
        color_space: &out_color_space,
    };
    let Some(req) = request(&mut env, &info, &color_space) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// `BitmapFactory.nDecodeFd`: decodes `fd` from its offset to its end ([`source::read_rest`];
/// a bounds-only decode of a regular file reads its header, then moves the offset as a whole
/// read would).
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_fd<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    keep_offset: jboolean,
    color_space: JFloatArray<'l>,
    reuse: jlong,
    info: JIntArray<'l>,
    out_color_space: JFloatArray<'l>,
) -> jlong {
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let out = Out {
        info: &info,
        color_space: &out_color_space,
    };
    let Some(req) = request(&mut env, &info, &color_space) else {
        return 0;
    };
    if req.bounds_only {
        if let Some((mut file, range)) = source::fd_range(&mut env, &fd, -1, -1) {
            let h = bounds_for_java(
                &mut env,
                &mut source::Window::new(&*file, range),
                &req,
                &out,
            );
            if keep_offset == 0
                && let Err(e) = file.seek(std::io::SeekFrom::End(0))
            {
                return source::io_error(&mut env, e).unwrap_or(0);
            }
            return h;
        }
        if env.exception_check().unwrap_or(true) {
            return 0;
        }
    }
    let Some(bytes) = source::read_rest(&mut env, &fd, keep_offset != 0) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// `BitmapFactory.nDecodeFdRange`: decodes `fd`'s bytes `[offset, offset + length)` (to its
/// end for a negative `length`), leaving its offset alone ([`source::read_range`]).
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_fd_range<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    offset: jlong,
    length: jlong,
    color_space: JFloatArray<'l>,
    reuse: jlong,
    info: JIntArray<'l>,
    out_color_space: JFloatArray<'l>,
) -> jlong {
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let out = Out {
        info: &info,
        color_space: &out_color_space,
    };
    let Some(req) = request(&mut env, &info, &color_space) else {
        return 0;
    };
    if req.bounds_only && offset >= 0 {
        if let Some((file, range)) = source::fd_range(&mut env, &fd, offset, length) {
            return bounds_for_java(
                &mut env,
                &mut source::Window::new(&*file, range),
                &req,
                &out,
            );
        }
        if env.exception_check().unwrap_or(true) {
            return 0;
        }
    }
    let Some(bytes) = source::read_range(&mut env, &fd, offset, length) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// `BitmapFactory.nDecodeStream`: decodes the rest of `is`, read through `storage` (only the
/// header for a bounds-only decode, read through [`source::Replay`]).
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_stream<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    is: JObject<'l>,
    storage: JByteArray<'l>,
    color_space: JFloatArray<'l>,
    reuse: jlong,
    info: JIntArray<'l>,
    out_color_space: JFloatArray<'l>,
) -> jlong {
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let out = Out {
        info: &info,
        color_space: &out_color_space,
    };
    let Some(req) = request(&mut env, &info, &color_space) else {
        return 0;
    };
    if req.bounds_only {
        // SAFETY: both handles are this thread's env, used one at a time: the stream's while
        // the codec reads, the other's before and after.
        let mut stream_env = unsafe { env.unsafe_clone() };
        let mut stream = source::Replay::new(source::JavaStream {
            env: &mut stream_env,
            is: &is,
            storage: &storage,
        });
        return bounds_for_java(&mut env, &mut stream, &req, &out);
    }
    let Some(bytes) = source::read_stream(&mut env, &is, &storage) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// `BitmapFactory.nDecodeAsset`: decodes the rest of the `AssetInputStream` whose native
/// asset is `asset`, read natively (only the header for a bounds-only decode), as AOSP's
/// `nativeDecodeAsset`. Java holds the stream's lock and passes a live handle.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_asset<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    asset: jlong,
    color_space: JFloatArray<'l>,
    reuse: jlong,
    info: JIntArray<'l>,
    out_color_space: JFloatArray<'l>,
) -> jlong {
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let out = Out {
        info: &info,
        color_space: &out_color_space,
    };
    let Some(req) = request(&mut env, &info, &color_space) else {
        return 0;
    };
    // SAFETY: Java passes its stream's live handle and holds the stream's lock.
    let stream = unsafe { asset_stream::stream(asset) };
    if req.bounds_only {
        let range = stream.pos()..stream.size();
        let mut window = source::Window::new(stream, range);
        return bounds_for_java(&mut env, &mut window, &req, &out);
    }
    let Some(bytes) = read_asset(&mut env, stream) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// The rest of `stream`; `None` with an `IOException` pending on a read error.
pub(super) fn read_asset(env: &mut JNIEnv, stream: &mut AssetStream) -> Option<Vec<u8>> {
    let n = usize::try_from(stream.remaining()).unwrap_or(0);
    let mut bytes = vec![0; n];
    let mut done = 0;
    while done < n {
        match stream.read(&mut bytes[done..]) {
            Ok(0) => break,
            Ok(k) => done += k,
            Err(e) => return source::io_error(env, e),
        }
    }
    bytes.truncate(done);
    Some(bytes)
}

/// Where a `BitmapFactory` native writes its result: `info` (it also holds the request) and
/// the decoded color space.
struct Out<'a, 'l> {
    info: &'a JIntArray<'l>,
    color_space: &'a JFloatArray<'l>,
}

/// The request in `info`, `[inSampleSize, inDensity, targetDensity, flags]` (flags: 1 bounds
/// only, 2 mutable, 4 RGB_565), with the preferred space `color_space`.
fn request(env: &mut JNIEnv, info: &JIntArray, color_space: &JFloatArray) -> Option<Request> {
    let mut request = [0; 4];
    env.get_int_array_region(info, 0, &mut request).ok()?;
    let [sample, in_density, target_density, flags] = request;
    Some(Request {
        sample,
        in_density,
        target_density,
        bounds_only: flags & 1 != 0,
        mutable: flags & 2 != 0,
        rgb565: flags & 4 != 0,
        color_space: color_space::read(env, color_space),
    })
}

/// Decodes `bytes` for one of `BitmapFactory`'s natives: 0 (and no exception) if they are not
/// an image or only bounds were asked. `info` then gets `[width, height, opaque, chunk length,
/// origin, config]` (if decoded) and `info[6]` the sniffed MIME type ([`mime_type`]).
/// `reused` is the bitmap behind `reuse`, a handle Java retained for this call (0 for none):
/// the pixels go into it and its handle is returned, or 0 if it is too small.
fn decode_for_java(
    env: &mut JNIEnv,
    bytes: &[u8],
    req: &Request,
    reused: Option<Arc<NativeBitmap>>,
    reuse: jlong,
    out: &Out,
) -> jlong {
    let _ = env.set_int_array_region(out.info, 6, &[mime_type(bytes)]);
    // AOSP sizes the image without looking at the bitmap to reuse.
    let target = reused.as_deref().filter(|_| !req.bounds_only);
    let decoded = decode(bytes, req, target);
    if let Some(d) = &decoded {
        color_space::write(env, d.color_space.as_ref(), out.color_space);
    }
    hand_over_reused(env, decoded, target.map(|b| (b, reuse)), out.info)
}

/// [`decode_for_java`] of a bounds-only request from `src`, which is read from its start as
/// far as the codec needs ([`decode_bounds`]); always 0, with any exception a read of `src`
/// threw (a Java stream's) left pending and nothing written.
fn bounds_for_java(
    env: &mut JNIEnv,
    src: &mut (impl Read + Seek),
    req: &Request,
    out: &Out,
) -> jlong {
    let mut head = [0u8; 12];
    let n = src.read(&mut head).unwrap_or(0);
    let mime = mime_type(&head[..n]);
    let decoded = src.rewind().ok().and_then(|()| decode_bounds(src, req));
    if env.exception_check().unwrap_or(true) {
        return 0;
    }
    let _ = env.set_int_array_region(out.info, 6, &[mime]);
    if let Some(d) = &decoded {
        color_space::write(env, d.color_space.as_ref(), out.color_space);
    }
    hand_over(env, decoded, out.info)
}

/// The index of `data`'s MIME type in `BitmapFactory.MIME_TYPES` (PNG, JPEG, GIF, BMP, ICO,
/// WebP) from its signature, as AOSP's `getMimeType` names the codec's format; -1 for none.
fn mime_type(d: &[u8]) -> jint {
    match d {
        [0x89, b'P', b'N', _, _, _, _, _, ..] => 0,
        [0xFF, 0xD8, _, ..] => 1,
        [b'G', b'I', b'F', _, _, _, ..] => 2,
        [b'B', b'M', ..] => 3,
        [0, 0, 1, 0, ..] => 4,
        [b'R', b'I', _, _, _, _, _, _, b'W', b'E', _, _, ..] => 5,
        _ => -1,
    }
}

/// Writes a decode result to Java: `outInfo`, then the handle (0 for none).
pub(crate) fn hand_over(env: &mut JNIEnv, decoded: Option<Decoded>, out: &JIntArray) -> jlong {
    hand_over_reused(env, decoded, None, out)
}

/// [`hand_over`] for a decode that may have gone into `reused` (the bitmap and its Java
/// handle): a result without pixels of its own then returns that handle.
pub(super) fn hand_over_reused(
    env: &mut JNIEnv,
    decoded: Option<Decoded>,
    reused: Option<(&NativeBitmap, jlong)>,
    out: &JIntArray,
) -> jlong {
    let Some(d) = decoded else {
        return 0;
    };
    d.write_info(env, out, reused.map(|r| r.0));
    match (&d.bitmap, reused) {
        (None, Some((_, handle))) => handle,
        _ => d.into_handle(),
    }
}

/// Clones the images behind `handles` into `out` (`None` for a 0 handle, i.e. a recycled
/// bitmap), for one replay: for the render thread's GPU (`gpu`, a window's frame), or for
/// drawing on the CPU ([`NativeBitmap::cpu_image`]).
///
/// # Safety
/// Every non-zero handle must be live for the duration of the call.
pub(crate) unsafe fn collect_images(handles: &[jlong], out: &mut Vec<Option<Image>>, gpu: bool) {
    out.clear();
    out.extend(handles.iter().map(|&h| {
        // SAFETY: per the contract.
        (h != 0)
            .then(|| unsafe { from_handle(h) }.replay_image(gpu))
            .flatten()
    }));
}

#[cfg(test)]
mod tests {
    use super::*;
    use skia_safe::{EncodedImageFormat, surfaces};

    /// A `w x h` image of solid `color` encoded as `format`.
    fn encoded(w: i32, h: i32, color: Color, format: EncodedImageFormat) -> Vec<u8> {
        let mut s = surfaces::raster_n32_premul((w, h)).unwrap();
        s.canvas().clear(color);
        let data = s
            .image_snapshot()
            .encode(None, format, None)
            .expect("encode");
        data.as_bytes().to_vec()
    }

    fn png(w: i32, h: i32, color: Color) -> Vec<u8> {
        encoded(w, h, color, EncodedImageFormat::PNG)
    }

    #[test]
    fn bounds_from_a_stream_match_the_whole_decode() {
        use std::io::Cursor;
        let p3 = std::fs::read(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../tests/framework/graphics/display-p3.png"
        ))
        .unwrap();
        let mut inputs = vec![p3];
        for format in [
            EncodedImageFormat::PNG,
            EncodedImageFormat::JPEG,
            EncodedImageFormat::WEBP,
        ] {
            inputs.push(encoded(30, 20, Color::from_argb(0x80, 1, 2, 3), format));
            inputs.push(encoded(30, 20, Color::RED, format));
        }
        let req = Request {
            sample: 3,
            in_density: 160,
            target_density: 320,
            bounds_only: true,
            rgb565: true,
            ..Request::default()
        };
        let fields = |d: &Decoded| (d.width, d.height, d.opaque, d.origin, d.config);
        for data in &inputs {
            let whole = decode(data, &req, None).unwrap();
            // A stream read through `Replay`, a few bytes at a time, as a Java stream may be.
            struct Trickle<'a>(Cursor<&'a [u8]>);
            impl Read for Trickle<'_> {
                fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
                    let n = buf.len().min(7);
                    self.0.read(&mut buf[..n])
                }
            }
            let mut replay = source::Replay::new(Trickle(Cursor::new(data)));
            for streamed in [
                decode_bounds(&mut Cursor::new(data), &req).unwrap(),
                decode_bounds(&mut replay, &req).unwrap(),
            ] {
                assert_eq!(fields(&streamed), fields(&whole));
                assert_eq!(streamed.color_space, whole.color_space);
            }
        }
        assert!(decode_bounds(&mut Cursor::new(&[1u8, 2, 3][..]), &req).is_none());
    }

    #[test]
    fn decode_scales_by_density() {
        let data = png(10, 6, Color::RED);
        let density = |in_density, target_density, bounds_only| Request {
            in_density,
            target_density,
            bounds_only,
            ..Request::default()
        };
        let plain = Request::default();
        let d = decode(&data, &density(160, 320, false), None).unwrap();
        assert_eq!((d.width, d.height), (20, 12));
        let b = d.bitmap.unwrap();
        assert_eq!(b.lock().bitmap.dimensions(), ISize::new(20, 12));
        assert_eq!(b.lock().bitmap.get_color((19, 11)), Color::RED);
        // 1.5x rounds like AOSP: int(10 * 1.5 + 0.5) = 15, int(6 * 1.5 + 0.5) = 9.
        let d = decode(&data, &density(320, 480, true), None).unwrap();
        assert_eq!((d.width, d.height), (15, 9));
        assert!(d.bitmap.is_none(), "bounds only");
        assert!(decode(b"garbage", &plain, None).is_none());
        let jpeg = encoded(8, 8, Color::BLUE, EncodedImageFormat::JPEG);
        let d = decode(&jpeg, &plain, None).expect("JPEG decoder present");
        assert_eq!((d.width, d.height, d.opaque), (8, 8, true));
        // A JPEG downscale decodes at the reduced size directly.
        let jpeg = encoded(64, 40, Color::BLUE, EncodedImageFormat::JPEG);
        let d = decode(&jpeg, &density(640, 160, false), None).unwrap();
        assert_eq!((d.width, d.height), (16, 10));
        let c = d.bitmap.unwrap().lock().bitmap.get_color((8, 5));
        assert!(c.b() > 240 && c.r() < 16 && c.g() < 16, "{c:?}");
        let webp = encoded(8, 8, Color::BLUE, EncodedImageFormat::WEBP);
        let d = decode(&webp, &plain, None).expect("WebP decoder present");
        assert_eq!((d.width, d.height), (8, 8));
    }

    #[test]
    fn sample_size_rounds_as_aosp() {
        let size = |format, sample| {
            let data = encoded(101, 51, Color::BLUE, format);
            let req = Request {
                sample,
                ..Request::default()
            };
            let d = decode(&data, &req, None).unwrap();
            let dims = d.bitmap.unwrap().lock().bitmap.dimensions();
            assert_eq!((d.width, d.height), (dims.width, dims.height));
            (d.width, d.height)
        };
        // PNG rounds down, JPEG up at its native scales, WebP to nearest.
        assert_eq!(size(EncodedImageFormat::PNG, 2), (50, 25));
        assert_eq!(size(EncodedImageFormat::JPEG, 2), (51, 26));
        assert_eq!(size(EncodedImageFormat::JPEG, 3), (33, 17));
        assert_eq!(size(EncodedImageFormat::WEBP, 2), (51, 26));
        assert_eq!(size(EncodedImageFormat::PNG, 200), (1, 1));
        // Sampling, then density: int(50 * 1.5 + 0.5) = 75, int(25 * 1.5 + 0.5) = 38.
        let req = Request {
            sample: 2,
            in_density: 160,
            target_density: 240,
            bounds_only: true,
            ..Request::default()
        };
        let d = decode(&png(101, 51, Color::RED), &req, None).unwrap();
        assert_eq!((d.width, d.height), (75, 38));
    }

    #[test]
    fn decode_into_existing_allocation() {
        let reuse = new_bitmap(20, 10, ARGB_8888, true).unwrap();
        let first = reuse.lock().bitmap.pixmap().addr();
        let d = decode(&png(6, 4, Color::RED), &Request::default(), Some(&reuse)).unwrap();
        assert!(d.bitmap.is_none());
        {
            let p = reuse.lock();
            assert_eq!(p.bitmap.dimensions(), ISize::new(6, 4));
            assert_eq!(p.bitmap.pixmap().addr(), first, "same allocation");
            assert_eq!(p.bitmap.row_bytes(), 24);
            assert_eq!(p.bitmap.get_color((5, 3)), Color::RED);
        }
        // Larger than the decode before it, still inside the first allocation; RGB_565 for an
        // opaque image when asked.
        let req = Request {
            rgb565: true,
            ..Request::default()
        };
        let jpeg = encoded(20, 20, Color::BLUE, EncodedImageFormat::JPEG);
        let d = decode(&jpeg, &req, Some(&reuse)).unwrap();
        assert_eq!((d.width, d.height, d.config), (20, 20, RGB_565));
        {
            let p = reuse.lock();
            assert_eq!(p.bitmap.pixmap().addr(), first);
            assert_eq!(p.bitmap.color_type(), ColorType::RGB565);
            let c = p.bitmap.get_color((19, 19));
            assert!(c.b() > 240 && c.r() < 16 && c.g() < 16, "{c:?}");
        }
        assert!(reuse.image().is_some());
        // Too small (20x20 N32 in 800 bytes), not an image, immutable: unchanged.
        assert!(decode(&jpeg, &Request::default(), Some(&reuse)).is_none());
        assert!(decode(b"garbage", &req, Some(&reuse)).is_none());
        assert_eq!(reuse.lock().bitmap.color_type(), ColorType::RGB565);
        let fixed = decode(&png(2, 2, Color::RED), &Request::default(), None).unwrap();
        let small = png(1, 1, Color::RED);
        assert!(decode(&small, &Request::default(), fixed.bitmap.as_deref()).is_none());
    }

    #[test]
    fn region_window_keeps_the_size() {
        let b = new_bitmap(8, 8, 1, false).unwrap(); // RGB_565: 128 bytes
        assert!(!b.decode_window(ISize::new(2, 2), AlphaType::Premul, |_| true));
        let b = new_bitmap(8, 8, ARGB_8888, true).unwrap();
        assert!(!b.decode_window(ISize::new(9, 2), AlphaType::Opaque, |_| true));
        assert!(b.decode_window(ISize::new(3, 2), AlphaType::Opaque, |w| {
            w.erase_color(Color::GREEN);
            w.dimensions() == ISize::new(3, 2)
        }));
        let p = b.lock();
        assert_eq!(p.bitmap.dimensions(), ISize::new(8, 8));
        assert_eq!(p.bitmap.alpha_type(), AlphaType::Opaque);
        assert_eq!(p.bitmap.get_color((2, 1)), Color::GREEN);
        assert_ne!(p.bitmap.get_color((3, 1)), Color::GREEN);
    }

    #[test]
    fn handle_lifecycle() {
        let b = Arc::new(new_bitmap(4, 3, 3, true).unwrap());
        let weak = Arc::downgrade(&b);
        let h = Arc::into_raw(b) as jlong;
        // SAFETY: `h` is live until `free` below.
        let nb = unsafe { from_handle(h) };
        let first = nb.image().unwrap();
        assert_eq!(first.dimensions(), ISize::new(4, 3));
        assert_eq!(
            nb.image().unwrap().unique_id(),
            first.unique_id(),
            "the image is cached until a mutation"
        );
        nb.mutate(|b| b.erase(Color::BLUE, IRect::from_xywh(1, 1, 1, 1)));
        let second = nb.image().unwrap();
        assert_ne!(second.unique_id(), first.unique_id());
        let mut images = Vec::new();
        // SAFETY: `h` is live.
        unsafe { collect_images(&[h, 0], &mut images, true) };
        assert_eq!(
            images[0].as_ref().map(Image::unique_id),
            Some(second.unique_id())
        );
        assert!(images[1].is_none(), "0 is a recycled bitmap");
        // SAFETY: `h` is live and released once.
        unsafe { release(h) };
        assert!(weak.upgrade().is_none(), "free drops the Java count");
        // Images taken for replay keep their own pixels.
        assert_eq!(second.peek_pixels().unwrap().get_color((1, 1)), Color::BLUE);
    }

    #[test]
    fn shared_decode_reuses_pixels() {
        let apk: Arc<str> = "test.apk".into();
        let data: Arc<[u8]> = png(3, 3, Color::GREEN).into();
        let mut loads = 0;
        let get = |loads: &mut i32| {
            decode_shared(&apk, "res/drawable/a.png", 160, 320, || {
                *loads += 1;
                Some(data.clone())
            })
            .unwrap()
        };
        let a = get(&mut loads).bitmap.unwrap();
        let b = get(&mut loads);
        assert_eq!((b.width, b.height, loads), (6, 6, 1));
        assert!(Arc::ptr_eq(&a, b.bitmap.as_ref().unwrap()));
        drop((a, b));
        let _ = get(&mut loads);
        assert_eq!(loads, 2, "dropped images are decoded again");
    }

    #[test]
    fn compress_formats_round_trip() {
        use skia_safe::{jpeg_encoder, webp_encoder};
        let png = encoded(4, 4, Color::RED, EncodedImageFormat::PNG);
        let image = Image::from_encoded(Data::new_copy(&png)).expect("decode");
        let jpeg = jpeg_encoder::encode_image(None, &image, &Default::default()).expect("jpeg");
        assert_eq!(&jpeg.as_bytes()[..2], &[0xff, 0xd8]);
        let options = webp_encoder::Options {
            compression: webp_encoder::Compression::Lossless,
            quality: 100.0,
        };
        let webp = webp_encoder::encode_image(None, &image, &options).expect("webp");
        assert_eq!(&webp.as_bytes()[8..12], b"WEBP");
    }
}
