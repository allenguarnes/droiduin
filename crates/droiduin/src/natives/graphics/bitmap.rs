//! Native bitmaps behind `android.graphics.Bitmap`: pixel storage, decoding through Skia's
//! codecs (PNG, JPEG, BMP, GIF, ICO, WBMP; no WebP in the pinned prebuilt), density scaling at
//! decode time (AOSP `BitmapFactory.cpp`), nine-patch chunks, and a process-wide cache of
//! decoded resource images.
//!
//! A handle is an `Arc<NativeBitmap>` pointer (`Arc::into_raw`); each Java `Bitmap` owns one
//! strong count and drops it in `nFree` (recycle or cleaner). Replay never copies pixels per
//! frame: [`NativeBitmap::image`] hands out a shared `SkImage` over the pixels, rebuilt only
//! after a mutation, and a GPU backend uploads it once per image id.

use std::collections::HashMap;
use std::sync::{Arc, LazyLock, Mutex, Weak};

use jni::JNIEnv;
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jboolean, jbyteArray, jint, jlong};
use skia_safe::codec::codecs::Decoder;
use skia_safe::codec::{
    bmp_decoder, gif_decoder, ico_decoder, jpeg_decoder, png_decoder, wbmp_decoder, webp_decoder,
};
use skia_safe::{
    AlphaType, Bitmap, Codec, Color, ColorType, Data, FilterMode, IRect, ISize, Image, ImageInfo,
    MipmapMode, SamplingOptions, images,
};

use super::ninepatch;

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
}

// SAFETY: an `SkBitmap` is a pixel pointer plus an atomically refcounted pixel ref. It is only
// reached through the `Mutex`, so it is never used from two threads at once.
unsafe impl Send for Pixels {}

pub(crate) struct NativeBitmap {
    pixels: Mutex<Pixels>,
    /// Serialized nine-patch chunk (see [`ninepatch`]), scaled like the pixels.
    chunk: Option<Box<[u8]>>,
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
            }),
            chunk,
        }
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Pixels> {
        self.pixels.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// The image replay draws: shares the pixels of an immutable bitmap; a mutable one is
    /// snapshotted once per mutation.
    pub fn image(&self) -> Option<Image> {
        let mut p = self.lock();
        if p.image.is_none() {
            p.image = images::raster_from_bitmap(&p.bitmap);
        }
        p.image.clone()
    }

    /// Runs `f` on a raster canvas over the pixels, as a mutation; `None` if the pixels cannot
    /// be drawn into.
    pub fn draw<R>(&self, f: impl FnOnce(&skia_safe::Canvas) -> R) -> Option<R> {
        self.mutate(|bitmap| skia_safe::Canvas::from_bitmap(bitmap, None).map(|c| f(&c)))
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
        if (b.width(), b.height()) != size || b.color_type() != ColorType::BGRA8888 {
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
}

/// A decode result: the header info Java needs, and the pixels unless only bounds were asked.
pub(crate) struct Decoded {
    pub width: i32,
    pub height: i32,
    pub opaque: bool,
    /// EXIF orientation (`SkEncodedOrigin`, 1 = as stored); `ImageDecoder` applies it.
    pub origin: i32,
    pub bitmap: Option<Arc<NativeBitmap>>,
}

impl Decoded {
    /// Writes `[width, height, opaque, chunk length, origin]` into Java's `outInfo`.
    fn write_info(&self, env: &mut JNIEnv, out: &JIntArray) {
        let chunk = self
            .bitmap
            .as_ref()
            .and_then(|b| b.chunk.as_ref())
            .map_or(0, |c| c.len() as jint);
        let _ = env.set_int_array_region(
            out,
            0,
            &[
                self.width,
                self.height,
                jint::from(self.opaque),
                chunk,
                self.origin,
            ],
        );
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

/// Decodes `data` to N32 pixels, scaled by `target_density / in_density` when both are
/// non-zero and differ (rounded as AOSP: `int(size * scale + 0.5)`). `None` if the data is not
/// a supported image.
pub(crate) fn decode(
    data: &[u8],
    in_density: i32,
    target_density: i32,
    bounds_only: bool,
    mutable: bool,
) -> Option<Decoded> {
    let mut codec = codec(data)?;
    let dims = codec.dimensions();
    let scale = if in_density > 0 && target_density > 0 && in_density != target_density {
        target_density as f32 / in_density as f32
    } else {
        1.0
    };
    let scaled = ISize::new(
        ((dims.width as f32 * scale + 0.5) as i32).max(1),
        ((dims.height as f32 * scale + 0.5) as i32).max(1),
    );
    let opaque = codec.info().alpha_type() == AlphaType::Opaque;
    let mut decoded = Decoded {
        width: scaled.width,
        height: scaled.height,
        opaque,
        origin: codec.origin() as i32,
        bitmap: None,
    };
    if bounds_only {
        return Some(decoded);
    }
    let alpha = if opaque {
        AlphaType::Opaque
    } else {
        AlphaType::Premul
    };
    // Downscaling (density, inSampleSize): JPEG and WebP decode straight to a smaller size
    // (JPEG in 1/8 steps, never below the target); other codecs report `dims`.
    let decode_dims = if scale < 1.0 {
        codec.get_scaled_dimensions(scale)
    } else {
        dims
    };
    let info = ImageInfo::new_n32(decode_dims, alpha, None);
    let mut bitmap = alloc(&info)?;
    {
        let mut pm = bitmap.peek_pixels()?;
        let row_bytes = pm.row_bytes();
        let bytes = pm.bytes_mut()?;
        use skia_safe::codec::Result as R;
        match codec.get_pixels_with_options(&info, bytes, row_bytes, None) {
            R::Success | R::IncompleteInput | R::ErrorInInput => {}
            _ => return None,
        }
    }
    if scaled != decode_dims {
        let dst = alloc(&info.with_dimensions(scaled))?;
        let mut dst_pm = dst.peek_pixels()?;
        let sampling = SamplingOptions::new(FilterMode::Linear, MipmapMode::None);
        if !bitmap.pixmap().scale_pixels(&mut dst_pm, sampling) {
            return None;
        }
        bitmap = dst;
    }
    let chunk = ninepatch::find(data).map(|mut c| {
        if scale != 1.0 {
            c.scale(scale);
        }
        c.serialize().into_boxed_slice()
    });
    decoded.bitmap = Some(Arc::new(NativeBitmap::new(bitmap, chunk, !mutable)));
    Some(decoded)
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
        drop(p);
        return Some(Decoded {
            width,
            height,
            opaque,
            origin: 1,
            bitmap: Some(b),
        });
    }
    let decoded = decode(&load()?, in_density, target_density, false, false)?;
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

/// A transparent mutable bitmap; `None` if the size is invalid or allocation fails.
fn new_bitmap(width: i32, height: i32, config: i32, has_alpha: bool) -> Option<NativeBitmap> {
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
    let bitmap = alloc(&ImageInfo::new((width, height), ct, alpha, None))?;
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
    let p = src.lock();
    let info = ImageInfo::new_n32((width, height), p.bitmap.alpha_type(), None);
    let Some(dst) = alloc(&info) else {
        return 0;
    };
    let Some(mut pm) = dst.peek_pixels() else {
        return 0;
    };
    let mode = if filter != 0 {
        FilterMode::Linear
    } else {
        FilterMode::Nearest
    };
    if !p.bitmap.pixmap().scale_pixels(&mut pm, mode) {
        return 0;
    }
    drop(p);
    Arc::into_raw(Arc::new(NativeBitmap::new(dst, None, false))) as jlong
}

pub(super) extern "system" fn get_pixel<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    x: jint,
    y: jint,
) -> jint {
    // SAFETY: Java passes its live handle and checks the coordinates.
    let c = unsafe { from_handle(h) }.lock().bitmap.get_color((x, y));
    (u32::from(c.a()) << 24 | u32::from(c.r()) << 16 | u32::from(c.g()) << 8 | u32::from(c.b()))
        as jint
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

/// Unpremultiplied ARGB ints, as `getPixel`, little-endian BGRA in memory.
fn argb_info(width: i32, height: i32) -> ImageInfo {
    ImageInfo::new(
        (width, height),
        ColorType::BGRA8888,
        AlphaType::Unpremul,
        None,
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
    // SAFETY: Java passes its live handle.
    let b = unsafe { from_handle(h) }.lock();
    let info = argb_info(width, 1);
    for r in 0..height {
        if !b
            .bitmap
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
    let p = unsafe { from_handle(h) }.lock();
    let (info, row) = raw_info(&p.bitmap);
    let mut buf = vec![0u8; row * info.height() as usize];
    if p.bitmap.pixmap().read_pixels(&info, &mut buf, row, (0, 0)) {
        drop(p);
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
        if let Some(canvas) = skia_safe::Canvas::from_bitmap(b, None) {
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
    let p = unsafe { from_handle(h) }.lock();
    let (info, row) = raw_info(&p.bitmap);
    p.bitmap.pixmap().read_pixels(&info, out, row, (0, 0));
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
        if let Some(canvas) = skia_safe::Canvas::from_bitmap(b, None) {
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
    match &unsafe { from_handle(h) }.chunk {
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
    let Some(image) = unsafe { from_handle(h) }.image() else {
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

/// Decodes `data[offset..offset + length]`; 0 (and no exception) if it is not an image or
/// only bounds were asked. `outInfo` gets `[width, height, opaque, chunk length]`.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_byte_array<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    data: JByteArray<'l>,
    offset: jint,
    length: jint,
    in_density: jint,
    target_density: jint,
    bounds_only: jboolean,
    mutable: jboolean,
    out: JIntArray<'l>,
) -> jlong {
    let Ok(n) = usize::try_from(length) else {
        return 0;
    };
    let mut bytes = vec![0i8; n];
    if env
        .get_byte_array_region(&data, offset, &mut bytes)
        .is_err()
    {
        return 0;
    }
    // SAFETY: i8 and u8 have the same layout.
    let bytes = unsafe { std::slice::from_raw_parts(bytes.as_ptr().cast::<u8>(), n) };
    let decoded = decode(
        bytes,
        in_density,
        target_density,
        bounds_only != 0,
        mutable != 0,
    );
    hand_over(&mut env, decoded, &out)
}

/// Writes a decode result to Java: `outInfo`, then the handle (0 for none).
pub(crate) fn hand_over(env: &mut JNIEnv, decoded: Option<Decoded>, out: &JIntArray) -> jlong {
    match decoded {
        Some(d) => {
            d.write_info(env, out);
            d.into_handle()
        }
        None => 0,
    }
}

/// Clones the images behind `handles` into `out` (`None` for a 0 handle, i.e. a recycled
/// bitmap), for one replay.
///
/// # Safety
/// Every non-zero handle must be live for the duration of the call.
pub(crate) unsafe fn collect_images(handles: &[jlong], out: &mut Vec<Option<Image>>) {
    out.clear();
    out.extend(handles.iter().map(|&h| {
        // SAFETY: per the contract.
        (h != 0)
            .then(|| unsafe { from_handle(h) }.image())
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
    fn decode_scales_by_density() {
        let data = png(10, 6, Color::RED);
        let d = decode(&data, 160, 320, false, false).unwrap();
        assert_eq!((d.width, d.height), (20, 12));
        let b = d.bitmap.unwrap();
        assert_eq!(b.lock().bitmap.dimensions(), ISize::new(20, 12));
        assert_eq!(b.lock().bitmap.get_color((19, 11)), Color::RED);
        // 1.5x rounds like AOSP: int(10 * 1.5 + 0.5) = 15, int(6 * 1.5 + 0.5) = 9.
        let d = decode(&data, 320, 480, true, false).unwrap();
        assert_eq!((d.width, d.height), (15, 9));
        assert!(d.bitmap.is_none(), "bounds only");
        assert!(decode(b"garbage", 0, 0, false, false).is_none());
        let jpeg = encoded(8, 8, Color::BLUE, EncodedImageFormat::JPEG);
        let d = decode(&jpeg, 0, 0, false, false).expect("JPEG decoder present");
        assert_eq!((d.width, d.height, d.opaque), (8, 8, true));
        // A JPEG downscale decodes at the reduced size directly.
        let jpeg = encoded(64, 40, Color::BLUE, EncodedImageFormat::JPEG);
        let d = decode(&jpeg, 640, 160, false, false).unwrap();
        assert_eq!((d.width, d.height), (16, 10));
        let c = d.bitmap.unwrap().lock().bitmap.get_color((8, 5));
        assert!(c.b() > 240 && c.r() < 16 && c.g() < 16, "{c:?}");
        let webp = encoded(8, 8, Color::BLUE, EncodedImageFormat::WEBP);
        let d = decode(&webp, 0, 0, false, false).expect("WebP decoder present");
        assert_eq!((d.width, d.height), (8, 8));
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
        unsafe { collect_images(&[h, 0], &mut images) };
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
