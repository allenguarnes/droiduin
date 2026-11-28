//! Native side of `android.graphics.BitmapRegionDecoder`: decodes one rectangle of an encoded
//! image at a smaller output size without holding the whole image (AOSP does this with
//! `SkAndroidCodec::getAndroidPixels` and `fSubset`, which skia-safe does not wrap).
//!
//! - WebP decodes the subset straight to the output size (libwebp crops and scales).
//! - Codecs with a scanline decoder (JPEG, PNG, top-down BMP, WBMP) decode at the codec's
//!   nearest native scale (JPEG: 1/8 steps), cropped to the subset's columns, skipping the rows
//!   the output does not sample: memory is the output plus one row.
//! - Anything else (GIF, bottom-up BMP, ICO) decodes the whole image at its native scale, once
//!   per call, and samples from it.
//!
//! Sampling past the native scale takes the nearest source pixel, as AOSP's `SkSampledCodec`.
//!
//! A handle is a `Box<Data>` pointer holding the encoded bytes, freed by `nFree`.

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JIntArray};
use jni::sys::{jboolean, jint, jlong};
use skia_safe::codec::{Options, Result as CodecResult, ScanlineOrder};
use skia_safe::{
    AlphaType, Bitmap, Codec, ColorSpace, Contains, Data, EncodedImageFormat, IRect, ISize,
    ImageInfo,
};

use super::bitmap::{
    ARGB_8888, Decoded, NativeBitmap, alloc, decoders, hand_over_reused, retained,
};

/// `nCreate(data)`: a handle over a copy of `data` (0 if it is not a supported image), with
/// `outSize` = `[width, height]`.
pub(super) extern "system" fn create<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    data: JByteArray<'l>,
    out: JIntArray<'l>,
) -> jlong {
    let Ok(bytes) = env.convert_byte_array(&data) else {
        return 0;
    };
    let data = Data::new_copy(&bytes);
    let Some(codec) = Codec::from_data_with_decoders(data.clone(), &decoders()) else {
        return 0;
    };
    let size = codec.dimensions();
    let _ = env.set_int_array_region(&out, 0, &[size.width, size.height]);
    Box::into_raw(Box::new(data)) as jlong
}

/// `nDecodeRegion(handle, left, top, right, bottom, outWidth, outHeight, mutable, reuse,
/// outInfo)`: a bitmap handle of the rectangle (inside the image) scaled to the output size,
/// or 0. `reuse` is a bitmap handle Java retained for this call (0 for none): when the output
/// fits in that bitmap as N32, it is written at its top left and `reuse` is returned.
#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn decode_region<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
    out_width: jint,
    out_height: jint,
    mutable: jboolean,
    reuse: jlong,
    out: JIntArray<'l>,
) -> jlong {
    // SAFETY: Java passes a live handle from `create` (it frees it only once, after use).
    let data = unsafe { &*(h as *const Data) };
    // SAFETY: Java retained `reuse` for this call.
    let reused = unsafe { retained(reuse) };
    let rect = IRect::new(left, top, right, bottom);
    let size = ISize::new(out_width, out_height);
    let decoded = region(data, rect, size, reused.as_deref()).map(|(bitmap, opaque)| Decoded {
        width: out_width,
        height: out_height,
        opaque,
        origin: 1,
        config: ARGB_8888,
        color_space: None,
        bitmap: bitmap.map(|b| std::sync::Arc::new(NativeBitmap::new(b, None, mutable == 0))),
    });
    hand_over_reused(
        &mut env,
        decoded,
        reused.as_deref().map(|b| (b, reuse)),
        &out,
    )
}

pub(super) extern "system" fn free<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong) {
    // SAFETY: Java frees each handle from `create` exactly once.
    drop(unsafe { Box::from_raw(h as *mut Data) });
}

/// Decodes `rect` of the image in `data` to N32 pixels of `out` size: at the top left of
/// `reuse` when they fit there ([`NativeBitmap::decode_window`]; no bitmap is returned then),
/// else in a new bitmap. Also whether the image is opaque. `None` if `rect` is not a non-empty
/// part of the image or decoding fails.
fn region(
    data: &Data,
    rect: IRect,
    out: ISize,
    reuse: Option<&NativeBitmap>,
) -> Option<(Option<Bitmap>, bool)> {
    let mut codec = Codec::from_data_with_decoders(data.clone(), &decoders())?;
    let full = codec.dimensions();
    if rect.is_empty() || out.is_empty() || !IRect::from_size(full).contains(rect) {
        return None;
    }
    let opaque = codec.info().alpha_type() == AlphaType::Opaque;
    let alpha = if opaque {
        AlphaType::Opaque
    } else {
        AlphaType::Premul
    };
    let mut decode = |dst: &mut Bitmap| {
        if codec.encoded_format() == EncodedImageFormat::WEBP {
            webp(&mut codec, rect, alpha, dst)
        } else {
            scanlines(&mut codec, rect, alpha, dst)
                .unwrap_or_else(|| whole(&mut codec, rect, alpha, dst))
        }
    };
    if reuse.is_some_and(|r| r.decode_window(out, alpha, &mut decode)) {
        return Some((None, opaque));
    }
    let mut bitmap = alloc(&ImageInfo::new_n32(out, alpha, None))?;
    decode(&mut bitmap).then_some((Some(bitmap), opaque))
}

/// What the codec decodes to: sRGB, so an image with an ICC profile is converted into the
/// untagged (sRGB) output, which draws as AOSP's region decode in the image's own space does.
fn decode_info(size: ISize, alpha: AlphaType) -> ImageInfo {
    ImageInfo::new_n32(size, alpha, ColorSpace::new_srgb())
}

/// WebP: decodes the subset at about the output's scale in one call. libwebp crops at even
/// coordinates only, so an odd edge widens the subset by a pixel, sampled away after.
fn webp(codec: &mut Codec, rect: IRect, alpha: AlphaType, dst: &mut Bitmap) -> bool {
    let out = dst.dimensions();
    let subset = IRect::new(rect.left & !1, rect.top & !1, rect.right, rect.bottom);
    let size = ISize::new(
        scaled(subset.width(), out.width, rect.width()),
        scaled(subset.height(), out.height, rect.height()),
    );
    let options = Options {
        subset: Some(subset),
        ..Options::default()
    };
    if subset == rect {
        return decode_into(codec, &decode_info(size, alpha), dst, &options);
    }
    let mut tmp = Bitmap::new();
    if !tmp.try_alloc_pixels_info(&decode_info(size, alpha), None)
        || !decode_into(codec, &tmp.info().clone(), &mut tmp, &options)
    {
        return false;
    }
    // `tmp` is the subset alone: shift `rect` to the subset's origin.
    let xs = points(
        out.width,
        rect.left - subset.left,
        rect.width(),
        subset.width(),
        size.width,
        0,
        size.width,
    );
    let ys = points(
        out.height,
        rect.top - subset.top,
        rect.height(),
        subset.height(),
        size.height,
        0,
        size.height,
    );
    sample(&tmp, &xs, &ys, dst);
    true
}

/// Scanline decoders: the subset's columns at the codec's nearest native scale, reading only
/// the rows the output samples. `None` if the codec has no top-down scanline decoder.
fn scanlines(codec: &mut Codec, rect: IRect, alpha: AlphaType, dst: &mut Bitmap) -> Option<bool> {
    let full = codec.dimensions();
    let out = dst.dimensions();
    let native = native_size(codec, rect, out);
    // The subset's columns in native-scale coordinates, rounded outward.
    let left = (rect.left as i64 * native.width as i64 / full.width as i64) as i32;
    let right = ((rect.right as u64 * native.width as u64).div_ceil(full.width as u64) as i32)
        .min(native.width);
    let options = Options {
        subset: Some(IRect::new(left, 0, right, native.height)),
        ..Options::default()
    };
    let info = decode_info(native, alpha);
    if codec.start_scanline_decode(&info, &options) != CodecResult::Success
        || codec.scanline_order() != ScanlineOrder::TopDown
    {
        return None;
    }
    // A column `x` of the native-scale image is at `x - left` in the row.
    let xs = points(
        out.width,
        rect.left,
        rect.width(),
        full.width,
        native.width,
        left,
        right - left,
    );
    let ys = points(
        out.height,
        rect.top,
        rect.height(),
        full.height,
        native.height,
        0,
        native.height,
    );
    let row_bytes = (right - left) as usize * 4;
    let mut row = vec![0u8; row_bytes];
    let mut next = 0; // the next scanline the codec returns
    for (i, &y) in ys.iter().enumerate() {
        if y + 1 != next {
            if y > next && !codec.skip_scanlines(y - next) {
                return Some(false);
            }
            // A short read leaves the codec's fill color: as a whole decode of truncated data.
            codec.get_scanlines(&mut row, 1, row_bytes);
            next = y + 1;
        }
        put_row(dst, i, &row, &xs);
    }
    Some(true)
}

/// Any codec: the whole image at its nearest native scale, sampled.
fn whole(codec: &mut Codec, rect: IRect, alpha: AlphaType, dst: &mut Bitmap) -> bool {
    let full = codec.dimensions();
    let out = dst.dimensions();
    let native = native_size(codec, rect, out);
    let mut tmp = Bitmap::new();
    if !tmp.try_alloc_pixels_info(&decode_info(native, alpha), None)
        || !decode_into(codec, &tmp.info().clone(), &mut tmp, &Options::default())
    {
        return false;
    }
    let xs = points(
        out.width,
        rect.left,
        rect.width(),
        full.width,
        native.width,
        0,
        native.width,
    );
    let ys = points(
        out.height,
        rect.top,
        rect.height(),
        full.height,
        native.height,
        0,
        native.height,
    );
    sample(&tmp, &xs, &ys, dst);
    true
}

/// The smallest size the codec decodes to natively that is not below `out` for `rect`.
fn native_size(codec: &Codec, rect: IRect, out: ISize) -> ISize {
    let scale =
        (out.width as f32 / rect.width() as f32).max(out.height as f32 / rect.height() as f32);
    if scale < 1.0 {
        codec.get_scaled_dimensions(scale)
    } else {
        codec.dimensions()
    }
}

/// `len * num / den` rounded, clamped to `[1, len]`.
fn scaled(len: i32, num: i32, den: i32) -> i32 {
    ((len as i64 * num as i64 * 2 + den as i64) / (den as i64 * 2)).clamp(1, len as i64) as i32
}

/// Source indices for `n` outputs spanning `[lo, lo + span)` of an image `full` px across,
/// sampled at output pixel centers, in a copy of it scaled to `scaled` px, as indices from
/// `origin` (scaled coordinates) clamped to `[0, len)`.
fn points(n: i32, lo: i32, span: i32, full: i32, scaled: i32, origin: i32, len: i32) -> Vec<usize> {
    let k = scaled as f64 / full as f64;
    (0..n)
        .map(|i| {
            let x = (lo as f64 + (i as f64 + 0.5) * span as f64 / n as f64) * k;
            (x as i64 - origin as i64).clamp(0, len as i64 - 1) as usize
        })
        .collect()
}

/// Fills `dst` from the decoded `src`: output pixel `(x, y)` is `src` pixel `(xs[x], ys[y])`.
fn sample(src: &Bitmap, xs: &[usize], ys: &[usize], dst: &mut Bitmap) {
    let stride = src.row_bytes();
    let Some(bytes) = src.pixmap().bytes() else {
        return;
    };
    for (i, &y) in ys.iter().enumerate() {
        put_row(dst, i, &bytes[y * stride..], xs);
    }
}

/// Writes output row `i` of `dst`: pixel `x` is pixel `xs[x]` of the N32 row `src`.
fn put_row(dst: &mut Bitmap, i: usize, src: &[u8], xs: &[usize]) {
    let stride = dst.row_bytes();
    // SAFETY: row `i < height` of `dst`'s own pixels, `xs.len() * 4 <= stride` bytes; nothing
    // else uses the bitmap during the decode (new, or a window of a locked one).
    let out = unsafe {
        std::slice::from_raw_parts_mut(dst.pixels().cast::<u8>().add(i * stride), xs.len() * 4)
    };
    for (px, &x) in out.as_chunks_mut::<4>().0.iter_mut().zip(xs) {
        px.copy_from_slice(&src[x * 4..x * 4 + 4]);
    }
}

/// Decodes into `dst` (of `info`'s size) with `options`; incomplete input counts as decoded.
fn decode_into(codec: &mut Codec, info: &ImageInfo, dst: &mut Bitmap, options: &Options) -> bool {
    let Some(mut pm) = dst.peek_pixels() else {
        return false;
    };
    let row_bytes = pm.row_bytes();
    let Some(bytes) = pm.bytes_mut() else {
        return false;
    };
    matches!(
        codec.get_pixels_with_options(info, bytes, row_bytes, Some(options)),
        CodecResult::Success | CodecResult::IncompleteInput | CodecResult::ErrorInInput
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use skia_safe::{Color, Paint, Rect, surfaces};

    const QUADRANTS: [Color; 4] = [Color::RED, Color::GREEN, Color::BLUE, Color::WHITE];

    /// A 64x64 image of four 32 px quadrants (red, green / blue, white) as `format`.
    fn encoded(format: EncodedImageFormat) -> Data {
        let mut s = surfaces::raster_n32_premul((64, 64)).unwrap();
        for (i, c) in QUADRANTS.into_iter().enumerate() {
            let (x, y) = ((i % 2) as f32 * 32.0, (i / 2) as f32 * 32.0);
            s.canvas().draw_rect(
                Rect::from_xywh(x, y, 32.0, 32.0),
                Paint::default().set_color(c),
            );
        }
        s.image_snapshot().encode(None, format, 100).unwrap()
    }

    /// The same quadrants as a 24-bit bottom-up BMP, which has no top-down scanline decoder.
    fn bmp() -> Data {
        let mut b = Vec::new();
        let size = 54 + 64 * 64 * 3;
        b.extend_from_slice(b"BM");
        for v in [size, 0, 54, 40, 64, 64] {
            b.extend_from_slice(&(v as u32).to_le_bytes());
        }
        b.extend_from_slice(&1u16.to_le_bytes());
        b.extend_from_slice(&24u16.to_le_bytes());
        b.extend_from_slice(&[0; 24]);
        for y in (0..64).rev() {
            for x in 0..64 {
                let c = QUADRANTS[(y / 32) * 2 + x / 32];
                b.extend_from_slice(&[c.b(), c.g(), c.r()]);
            }
        }
        Data::new_copy(&b)
    }

    /// Asserts pixel `p` of `b` is about `want` (JPEG and lossy WebP drift a little).
    fn near(b: &Bitmap, p: (i32, i32), want: Color) {
        let c = b.get_color(p);
        let d = [
            c.r().abs_diff(want.r()),
            c.g().abs_diff(want.g()),
            c.b().abs_diff(want.b()),
        ];
        assert!(d.iter().all(|&d| d < 24), "{p:?}: {c:?} want {want:?}");
    }

    fn fresh(data: &Data, rect: IRect, out: ISize) -> Bitmap {
        region(data, rect, out, None).unwrap().0.unwrap()
    }

    fn check(data: &Data) {
        // One quadrant at full size.
        let b = fresh(data, IRect::new(32, 0, 64, 32), ISize::new(32, 32));
        near(&b, (0, 0), Color::GREEN);
        near(&b, (27, 27), Color::GREEN);
        // The whole image at sample 4.
        let b = fresh(data, IRect::new(0, 0, 64, 64), ISize::new(16, 16));
        for (i, c) in QUADRANTS.into_iter().enumerate() {
            near(&b, ((i % 2) as i32 * 8 + 4, (i / 2) as i32 * 8 + 4), c);
        }
        // Odd edges across the center at sample 2: left/top half red-ish, bottom right white.
        let b = fresh(data, IRect::new(17, 17, 47, 47), ISize::new(15, 15));
        near(&b, (2, 2), Color::RED);
        near(&b, (12, 2), Color::GREEN);
        near(&b, (2, 12), Color::BLUE);
        near(&b, (12, 12), Color::WHITE);
    }

    #[test]
    fn regions_of_every_path() {
        check(&encoded(EncodedImageFormat::PNG)); // scanlines
        check(&encoded(EncodedImageFormat::JPEG)); // scanlines at a native 1/8 scale
        check(&encoded(EncodedImageFormat::WEBP)); // subset decode, odd edge widened
        check(&bmp()); // whole image
    }

    #[test]
    fn rejects_rectangles_outside() {
        let data = encoded(EncodedImageFormat::PNG);
        assert!(region(&data, IRect::new(60, 0, 70, 10), ISize::new(10, 10), None).is_none());
        assert!(region(&data, IRect::new(0, 0, 0, 10), ISize::new(1, 10), None).is_none());
    }

    #[test]
    fn region_into_an_existing_bitmap() {
        let data = encoded(EncodedImageFormat::PNG);
        let (rect, out) = (IRect::new(32, 0, 64, 32), ISize::new(16, 16));
        let reuse = NativeBitmap::new(
            alloc(&ImageInfo::new_n32_premul((20, 20), None)).unwrap(),
            None,
            false,
        );
        let (bitmap, _) = region(&data, rect, out, Some(&reuse)).unwrap();
        assert!(bitmap.is_none());
        let image = reuse.image().unwrap();
        assert_eq!(image.dimensions(), ISize::new(20, 20));
        let mut px = [0u8; 4];
        let info = ImageInfo::new_n32_premul((1, 1), None);
        assert!(image.read_pixels(
            &info,
            &mut px,
            4,
            (15, 15),
            skia_safe::image::CachingHint::Disallow
        ));
        assert_eq!(px, [0, 255, 0, 255], "green in BGRA and RGBA");
        // Too small for the output: a new bitmap.
        let small = NativeBitmap::new(
            alloc(&ImageInfo::new_n32_premul((8, 8), None)).unwrap(),
            None,
            false,
        );
        assert!(region(&data, rect, out, Some(&small)).unwrap().0.is_some());
    }
}
