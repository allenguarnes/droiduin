//! `AImageDecoder` (libjnigraphics, API 30; animation API 31) over Skia's codecs, the ones
//! `BitmapFactory` decodes with.
//!
//! A decoder owns a copy of the encoded bytes and writes into the caller's memory in the
//! NDK's layouts (`RGBA_8888` is R, G, B, A in memory, not Skia's N32). A decode at the
//! image's own size, or one the codec scales to itself (JPEG, WebP), goes straight into the
//! caller's buffer; any other target size or a crop decodes into a temporary bitmap first.
//! Frames of an animation are decoded with every frame they depend on, so the caller's
//! buffer needs no earlier frame in it.
//!
//! Spec reference: NDK `android/imagedecoder.h`, AOSP
//! `frameworks/base/native/graphics/jni/imagedecoder.cpp` @ android-15.0.0_r36.

use std::ffi::{c_char, c_int, c_void};

use skia_safe::codec::{Options, Result as CodecResult, codec_animation};
use skia_safe::{
    AlphaType, Bitmap, Codec, ColorSpace, ColorType, EncodedImageFormat, FilterMode, IRect, ISize,
    ImageInfo, MipmapMode, SamplingOptions, named_primaries::CicpId as PrimariesId,
    named_transfer_fn::CicpId as TransferId,
};

use super::{android::asset_rest, platform};

const SUCCESS: c_int = 0;
const INCOMPLETE: c_int = -1;
const ERROR: c_int = -2;
const INVALID_CONVERSION: c_int = -3;
const INVALID_SCALE: c_int = -4;
const BAD_PARAMETER: c_int = -5;
const SEEK_ERROR: c_int = -7;
const INTERNAL_ERROR: c_int = -8;
const UNSUPPORTED_FORMAT: c_int = -9;
const FINISHED: c_int = -10;
const INVALID_STATE: c_int = -11;

/// `ANDROID_IMAGE_DECODER_INFINITE`.
const INFINITE: i32 = i32::MAX;

// ANDROID_BITMAP_FORMAT_*
const FORMAT_RGBA_8888: i32 = 1;
const FORMAT_RGB_565: i32 = 4;
const FORMAT_A_8: i32 = 8;
const FORMAT_RGBA_F16: i32 = 9;
const FORMAT_RGBA_1010102: i32 = 10;

// ADATASPACE_*
const DATASPACE_UNKNOWN: i32 = 0;
const DATASPACE_SRGB: i32 = 142_671_872;
const DATASPACE_SRGB_LINEAR: i32 = 138_477_568;
const DATASPACE_SCRGB: i32 = 411_107_328;
const DATASPACE_SCRGB_LINEAR: i32 = 406_913_024;
const DATASPACE_DISPLAY_P3: i32 = 143_261_696;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AImageDecoder_createFromAAsset" => create_from_asset as *const () as usize,
        b"AImageDecoder_createFromFd" => create_from_fd as *const () as usize,
        b"AImageDecoder_createFromBuffer" => create_from_buffer as *const () as usize,
        b"AImageDecoder_delete" => delete as *const () as usize,
        b"AImageDecoder_setAndroidBitmapFormat" => set_format as *const () as usize,
        b"AImageDecoder_setUnpremultipliedRequired" => set_unpremultiplied as *const () as usize,
        b"AImageDecoder_setDataSpace" => set_data_space as *const () as usize,
        b"AImageDecoder_setTargetSize" => set_target_size as *const () as usize,
        b"AImageDecoder_computeSampledSize" => compute_sampled_size as *const () as usize,
        b"AImageDecoder_setCrop" => set_crop as *const () as usize,
        // An `AImageDecoderHeaderInfo*` is the decoder itself.
        b"AImageDecoder_getHeaderInfo" => header_info as *const () as usize,
        b"AImageDecoderHeaderInfo_getWidth" => header_width as *const () as usize,
        b"AImageDecoderHeaderInfo_getHeight" => header_height as *const () as usize,
        b"AImageDecoderHeaderInfo_getMimeType" => header_mime as *const () as usize,
        b"AImageDecoderHeaderInfo_getAndroidBitmapFormat" => header_format as *const () as usize,
        b"AImageDecoderHeaderInfo_getAlphaFlags" => header_alpha as *const () as usize,
        b"AImageDecoderHeaderInfo_getDataSpace" => header_data_space as *const () as usize,
        b"AImageDecoder_getMinimumStride" => minimum_stride as *const () as usize,
        b"AImageDecoder_decodeImage" => decode_image as *const () as usize,
        b"AImageDecoder_isAnimated" => is_animated as *const () as usize,
        b"AImageDecoder_getRepeatCount" => repeat_count as *const () as usize,
        b"AImageDecoder_advanceFrame" => advance_frame as *const () as usize,
        b"AImageDecoder_rewind" => rewind as *const () as usize,
        b"AImageDecoder_setInternallyHandleDisposePrevious" => {
            set_handle_dispose_previous as *const () as usize
        }
        b"AImageDecoder_resultToString" => result_to_string as *const () as usize,
        b"AImageDecoderFrameInfo_create" => frame_info_create as *const () as usize,
        b"AImageDecoderFrameInfo_delete" => frame_info_delete as *const () as usize,
        b"AImageDecoder_getFrameInfo" => frame_info as *const () as usize,
        b"AImageDecoderFrameInfo_getDuration" => frame_duration as *const () as usize,
        b"AImageDecoderFrameInfo_getFrameRect" => frame_rect as *const () as usize,
        b"AImageDecoderFrameInfo_hasAlphaWithinBounds" => frame_has_alpha as *const () as usize,
        b"AImageDecoderFrameInfo_getDisposeOp" => frame_dispose_op as *const () as usize,
        b"AImageDecoderFrameInfo_getBlendOp" => frame_blend_op as *const () as usize,
        _ => return None,
    })
}

/// `ARect`.
#[repr(C)]
#[derive(Clone, Copy)]
struct Rect {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
}

/// An `AImageDecoder*`.
struct Decoder {
    codec: Codec<'static>,
    /// The image's own size, and whether it has no alpha.
    size: ISize,
    opaque: bool,
    color_type: ColorType,
    unpremultiplied: bool,
    color_space: Option<ColorSpace>,
    target: ISize,
    crop: Option<IRect>,
    /// The frame the next decode gives, and how many the image has (1 when not animated).
    frame: usize,
    frames: usize,
}

impl Decoder {
    fn new(data: &[u8]) -> Option<Box<Self>> {
        let mut codec = (platform()?.image_codec)(data)?;
        let info = codec.info();
        let size = codec.dimensions();
        Some(Box::new(Self {
            size,
            opaque: info.alpha_type() == AlphaType::Opaque,
            color_type: if codec.has_high_bit_depth_encoded_data() {
                ColorType::RGBAF16
            } else {
                ColorType::RGBA8888
            },
            unpremultiplied: false,
            color_space: info.color_space(),
            target: size,
            crop: None,
            frame: 0,
            frames: codec.get_frame_count().max(1),
            codec,
        }))
    }

    fn alpha_type(&self) -> AlphaType {
        if self.opaque {
            AlphaType::Opaque
        } else if self.unpremultiplied {
            AlphaType::Unpremul
        } else {
            AlphaType::Premul
        }
    }

    fn info(&self, size: ISize) -> ImageInfo {
        ImageInfo::new(
            size,
            self.color_type,
            self.alpha_type(),
            self.color_space.clone(),
        )
    }

    /// The size the codec decodes at for target size `target`: `target` itself when the
    /// codec can scale to it, else a size to scale down from.
    fn decode_size(&self, target: ISize) -> ISize {
        if target == self.size || target.width > self.size.width || target.height > self.size.height
        {
            return self.size;
        }
        let scale = (target.width as f32 / self.size.width as f32)
            .max(target.height as f32 / self.size.height as f32);
        let scaled = self.codec.get_scaled_dimensions(scale);
        if scaled.width >= target.width && scaled.height >= target.height {
            scaled
        } else {
            self.size
        }
    }

    /// The size of the decoded output: the crop's, else the target's.
    fn out_size(&self) -> ISize {
        self.crop.map_or(self.target, |c| c.size())
    }

    fn min_stride(&self) -> usize {
        self.info(self.out_size()).min_row_bytes()
    }

    fn decode(&mut self, pixels: &mut [u8], stride: usize) -> c_int {
        let options = Options {
            frame_index: self.frame,
            // ponytail: each frame decodes the frames it depends on again (quadratic over a
            // chain of dependent frames); keep the last decoded frame if apps play long
            // animations through this API.
            prior_frame: None,
            ..Options::default()
        };
        let decode_size = self.decode_size(self.target);
        let result = if decode_size == self.target && self.crop.is_none() {
            let info = self.info(self.target);
            self.codec
                .get_pixels_with_options(&info, pixels, stride, Some(&options))
        } else {
            let info = self.info(decode_size);
            let mut bitmap = Bitmap::new();
            if !bitmap.try_alloc_pixels_info(&info, None) {
                return INTERNAL_ERROR;
            }
            let result = {
                let Some(mut pm) = bitmap.peek_pixels() else {
                    return INTERNAL_ERROR;
                };
                let row_bytes = pm.row_bytes();
                let Some(bytes) = pm.bytes_mut() else {
                    return INTERNAL_ERROR;
                };
                self.codec
                    .get_pixels_with_options(&info, bytes, row_bytes, Some(&options))
            };
            if decode_size != self.target {
                let mut scaled = Bitmap::new();
                if !scaled.try_alloc_pixels_info(&self.info(self.target), None) {
                    return INTERNAL_ERROR;
                }
                let Some(mut dst) = scaled.peek_pixels() else {
                    return INTERNAL_ERROR;
                };
                let sampling = SamplingOptions::new(FilterMode::Linear, MipmapMode::None);
                if !bitmap.pixmap().scale_pixels(&mut dst, sampling) {
                    return INTERNAL_ERROR;
                }
                bitmap = scaled;
            }
            let origin = self.crop.map_or((0, 0), |c| (c.left, c.top));
            let out = self.info(self.out_size());
            if !bitmap.pixmap().read_pixels(&out, pixels, stride, origin) {
                return INTERNAL_ERROR;
            }
            result
        };
        match result {
            CodecResult::Success => SUCCESS,
            CodecResult::IncompleteInput => INCOMPLETE,
            CodecResult::ErrorInInput => ERROR,
            CodecResult::InvalidConversion => INVALID_CONVERSION,
            CodecResult::InvalidScale => INVALID_SCALE,
            CodecResult::InvalidParameters => BAD_PARAMETER,
            CodecResult::InvalidInput => -6, // ANDROID_IMAGE_DECODER_INVALID_INPUT
            CodecResult::CouldNotRewind => SEEK_ERROR,
            CodecResult::Unimplemented => UNSUPPORTED_FORMAT,
            _ => INTERNAL_ERROR,
        }
    }
}

/// # Safety
/// `d` is null or a live decoder.
unsafe fn decoder<'a>(d: *mut Decoder) -> Option<&'a mut Decoder> {
    // SAFETY: per the contract.
    unsafe { d.as_mut() }
}

/// Makes a decoder of `data` in `*out`.
///
/// # Safety
/// `out` is writable.
unsafe fn create(data: &[u8], out: *mut *mut Decoder) -> c_int {
    let d = Decoder::new(data);
    let result = if d.is_some() {
        SUCCESS
    } else {
        UNSUPPORTED_FORMAT
    };
    // SAFETY: per the contract.
    unsafe { *out = d.map_or(std::ptr::null_mut(), Box::into_raw) };
    result
}

/// # Safety
/// `asset` is null or a live `AAsset`; `out` null or writable.
unsafe extern "C" fn create_from_asset(asset: *mut c_void, out: *mut *mut Decoder) -> c_int {
    if asset.is_null() || out.is_null() {
        return BAD_PARAMETER;
    }
    // SAFETY: per the contract.
    unsafe { create(asset_rest(asset), out) }
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn create_from_fd(fd: c_int, out: *mut *mut Decoder) -> c_int {
    if out.is_null() {
        return BAD_PARAMETER;
    }
    // SAFETY: `out` is writable; fstat, lseek and pread on the caller's descriptor, which
    // stays the caller's (its offset is left where it was).
    unsafe {
        *out = std::ptr::null_mut();
        let mut st: ::libc::stat = std::mem::zeroed();
        if ::libc::fstat(fd, &mut st) != 0 {
            return BAD_PARAMETER;
        }
        let start = ::libc::lseek(fd, 0, ::libc::SEEK_CUR);
        if start < 0 {
            return SEEK_ERROR;
        }
        let mut data = vec![0u8; (st.st_size - start).max(0) as usize];
        let mut read = 0;
        while read < data.len() {
            let n = ::libc::pread(
                fd,
                data[read..].as_mut_ptr().cast(),
                data.len() - read,
                start + read as ::libc::off_t,
            );
            if n <= 0 {
                break;
            }
            read += n as usize;
        }
        create(&data[..read], out)
    }
}

/// # Safety
/// `buffer` is null or `length` readable bytes; `out` null or writable.
unsafe extern "C" fn create_from_buffer(
    buffer: *const u8,
    length: usize,
    out: *mut *mut Decoder,
) -> c_int {
    if buffer.is_null() || length == 0 || out.is_null() {
        return BAD_PARAMETER;
    }
    // SAFETY: per the contract.
    unsafe { create(std::slice::from_raw_parts(buffer, length), out) }
}

/// # Safety
/// `d` is null or a decoder no longer used.
unsafe extern "C" fn delete(d: *mut Decoder) {
    if !d.is_null() {
        // SAFETY: per the contract; made by `Box::into_raw` in `create`.
        drop(unsafe { Box::from_raw(d) });
    }
}

/// # Safety
/// `d` is null or a live decoder (as for every function below taking one).
unsafe extern "C" fn set_format(d: *mut Decoder, format: i32) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if !(1..=FORMAT_RGBA_1010102).contains(&format) {
        return BAD_PARAMETER;
    }
    if d.frame != 0 {
        return INVALID_STATE;
    }
    d.color_type = match format {
        FORMAT_RGBA_8888 => ColorType::RGBA8888,
        FORMAT_RGB_565 if d.opaque => ColorType::RGB565,
        FORMAT_A_8 if d.codec.info().color_type() == ColorType::Gray8 => ColorType::Gray8,
        FORMAT_RGBA_F16 => ColorType::RGBAF16,
        FORMAT_RGBA_1010102 => ColorType::RGBA1010102,
        _ => return INVALID_CONVERSION,
    };
    SUCCESS
}

unsafe extern "C" fn set_unpremultiplied(d: *mut Decoder, required: bool) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if d.frame != 0 {
        return INVALID_STATE;
    }
    // Scaling unpremultiplied pixels is not supported, as on Android.
    if required && !d.opaque && d.decode_size(d.target) != d.target {
        return INVALID_CONVERSION;
    }
    d.unpremultiplied = required;
    SUCCESS
}

/// The color space of an `ADataSpace`, for the ones images are asked in.
fn color_space(data_space: i32) -> Option<ColorSpace> {
    Some(match data_space {
        DATASPACE_SRGB | DATASPACE_SCRGB => ColorSpace::new_srgb(),
        DATASPACE_SRGB_LINEAR | DATASPACE_SCRGB_LINEAR => ColorSpace::new_srgb_linear(),
        DATASPACE_DISPLAY_P3 => {
            ColorSpace::new_cicp(PrimariesId::SMPTE_EG_432_1, TransferId::IEC61966_2_1)?
        }
        _ => return None,
    })
}

unsafe extern "C" fn set_data_space(d: *mut Decoder, data_space: i32) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    // ponytail: sRGB, linear sRGB and Display P3; add BT.2020 and the HDR spaces with a
    // decoder for images that carry them.
    let Some(cs) = color_space(data_space) else {
        return BAD_PARAMETER;
    };
    if d.frame != 0 {
        return INVALID_STATE;
    }
    d.color_space = Some(cs);
    SUCCESS
}

unsafe extern "C" fn set_target_size(d: *mut Decoder, width: i32, height: i32) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if width <= 0 || height <= 0 {
        return INVALID_SCALE;
    }
    if d.frame != 0 {
        return INVALID_STATE;
    }
    let target = ISize::new(width, height);
    if (width as usize)
        .checked_mul(height as usize)
        .and_then(|n| n.checked_mul(d.info(target).bytes_per_pixel()))
        .is_none_or(|n| n > i32::MAX as usize)
    {
        return INVALID_SCALE;
    }
    if d.unpremultiplied && !d.opaque && d.decode_size(target) != target {
        return INVALID_SCALE;
    }
    if let Some(c) = d.crop
        && (c.right > width || c.bottom > height)
    {
        return INVALID_SCALE;
    }
    d.target = target;
    SUCCESS
}

/// # Safety
/// `width` and `height` are null or writable.
unsafe extern "C" fn compute_sampled_size(
    d: *mut Decoder,
    sample_size: c_int,
    width: *mut i32,
    height: *mut i32,
) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if width.is_null() || height.is_null() || sample_size < 1 {
        return BAD_PARAMETER;
    }
    // What the codec scales to itself, else plain subsampling (as SkAndroidCodec).
    let native = d.codec.get_scaled_dimensions(1.0 / sample_size as f32);
    let size = if native == d.size {
        ISize::new(
            (d.size.width / sample_size).max(1),
            (d.size.height / sample_size).max(1),
        )
    } else {
        native
    };
    // SAFETY: per the contract.
    unsafe {
        *width = size.width;
        *height = size.height;
    }
    SUCCESS
}

unsafe extern "C" fn set_crop(d: *mut Decoder, crop: Rect) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if d.frame != 0 {
        return INVALID_STATE;
    }
    let r = IRect::new(crop.left, crop.top, crop.right, crop.bottom);
    if r == IRect::new_empty() {
        d.crop = None;
        return SUCCESS;
    }
    if r.is_empty()
        || r.left < 0
        || r.top < 0
        || r.right > d.target.width
        || r.bottom > d.target.height
    {
        return BAD_PARAMETER;
    }
    d.crop = Some(r);
    SUCCESS
}

extern "C" fn header_info(d: *mut Decoder) -> *mut Decoder {
    d
}

unsafe extern "C" fn header_width(d: *mut Decoder) -> i32 {
    // SAFETY: per the contract.
    unsafe { decoder(d) }.map_or(0, |d| d.size.width)
}

unsafe extern "C" fn header_height(d: *mut Decoder) -> i32 {
    // SAFETY: per the contract.
    unsafe { decoder(d) }.map_or(0, |d| d.size.height)
}

unsafe extern "C" fn header_mime(d: *mut Decoder) -> *const c_char {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return std::ptr::null();
    };
    match d.codec.encoded_format() {
        EncodedImageFormat::PNG => c"image/png",
        EncodedImageFormat::JPEG => c"image/jpeg",
        EncodedImageFormat::WEBP => c"image/webp",
        EncodedImageFormat::GIF => c"image/gif",
        EncodedImageFormat::BMP => c"image/bmp",
        EncodedImageFormat::ICO => c"image/x-ico",
        EncodedImageFormat::WBMP => c"image/vnd.wap.wbmp",
        _ => return std::ptr::null(),
    }
    .as_ptr()
}

unsafe extern "C" fn header_format(d: *mut Decoder) -> i32 {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return 0; // ANDROID_BITMAP_FORMAT_NONE
    };
    match d.color_type {
        ColorType::RGB565 => FORMAT_RGB_565,
        ColorType::Gray8 => FORMAT_A_8,
        ColorType::RGBAF16 => FORMAT_RGBA_F16,
        ColorType::RGBA1010102 => FORMAT_RGBA_1010102,
        _ => FORMAT_RGBA_8888,
    }
}

unsafe extern "C" fn header_alpha(d: *mut Decoder) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    // ANDROID_BITMAP_FLAGS_ALPHA_PREMUL, _OPAQUE, _UNPREMUL
    match d.alpha_type() {
        AlphaType::Opaque => 1,
        AlphaType::Unpremul => 2,
        _ => 0,
    }
}

unsafe extern "C" fn header_data_space(d: *mut Decoder) -> i32 {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    let Some(cs) = &d.color_space else {
        return DATASPACE_SRGB;
    };
    [DATASPACE_SRGB, DATASPACE_SRGB_LINEAR, DATASPACE_DISPLAY_P3]
        .into_iter()
        .find(|&ds| color_space(ds).is_some_and(|c| c == *cs))
        .unwrap_or(DATASPACE_UNKNOWN)
}

unsafe extern "C" fn minimum_stride(d: *mut Decoder) -> usize {
    // SAFETY: per the contract.
    unsafe { decoder(d) }.map_or(0, |d| d.min_stride())
}

/// # Safety
/// `pixels` is null or `size` writable bytes.
unsafe extern "C" fn decode_image(
    d: *mut Decoder,
    pixels: *mut u8,
    stride: usize,
    size: usize,
) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    let min_stride = d.min_stride();
    let rows = d.out_size().height as usize;
    let needed = stride
        .checked_mul(rows - 1)
        .and_then(|n| n.checked_add(min_stride));
    if pixels.is_null() || stride < min_stride || needed.is_none_or(|n| size < n) {
        return BAD_PARAMETER;
    }
    if d.frame >= d.frames {
        return FINISHED;
    }
    // SAFETY: per the contract.
    d.decode(
        unsafe { std::slice::from_raw_parts_mut(pixels, size) },
        stride,
    )
}

unsafe extern "C" fn is_animated(d: *mut Decoder) -> bool {
    // SAFETY: per the contract.
    unsafe { decoder(d) }.is_some_and(|d| d.frames > 1)
}

unsafe extern "C" fn repeat_count(d: *mut Decoder) -> i32 {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    d.codec
        .get_repetition_count()
        .map_or(INFINITE, |n| n.min(INFINITE as usize) as i32)
}

unsafe extern "C" fn advance_frame(d: *mut Decoder) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if d.frames <= 1 {
        return BAD_PARAMETER;
    }
    if d.frame >= d.frames {
        return FINISHED;
    }
    d.frame += 1;
    if d.frame >= d.frames {
        return FINISHED;
    }
    match d.codec.get_frame_info(d.frame) {
        Some(f) if !f.fully_received => INCOMPLETE,
        _ => SUCCESS,
    }
}

unsafe extern "C" fn rewind(d: *mut Decoder) -> c_int {
    // SAFETY: per the contract.
    let Some(d) = (unsafe { decoder(d) }) else {
        return BAD_PARAMETER;
    };
    if d.frames <= 1 {
        return BAD_PARAMETER;
    }
    d.frame = 0;
    SUCCESS
}

/// Frames disposed to "previous" are always handled here: every decode starts from the
/// frames it depends on, never from the caller's buffer.
extern "C" fn set_handle_dispose_previous(_d: *mut Decoder, _handle: bool) {}

extern "C" fn result_to_string(result: c_int) -> *const c_char {
    match result {
        SUCCESS => c"ANDROID_IMAGE_DECODER_SUCCESS",
        INCOMPLETE => c"ANDROID_IMAGE_DECODER_INCOMPLETE",
        ERROR => c"ANDROID_IMAGE_DECODER_ERROR",
        INVALID_CONVERSION => c"ANDROID_IMAGE_DECODER_INVALID_CONVERSION",
        INVALID_SCALE => c"ANDROID_IMAGE_DECODER_INVALID_SCALE",
        BAD_PARAMETER => c"ANDROID_IMAGE_DECODER_BAD_PARAMETER",
        -6 => c"ANDROID_IMAGE_DECODER_INVALID_INPUT",
        SEEK_ERROR => c"ANDROID_IMAGE_DECODER_SEEK_ERROR",
        INTERNAL_ERROR => c"ANDROID_IMAGE_DECODER_INTERNAL_ERROR",
        UNSUPPORTED_FORMAT => c"ANDROID_IMAGE_DECODER_UNSUPPORTED_FORMAT",
        FINISHED => c"ANDROID_IMAGE_DECODER_FINISHED",
        INVALID_STATE => c"ANDROID_IMAGE_DECODER_INVALID_STATE",
        _ => return std::ptr::null(),
    }
    .as_ptr()
}

// ---- frame info ----

/// An `AImageDecoderFrameInfo*`.
struct Frame {
    /// Nanoseconds.
    duration: i64,
    rect: Rect,
    has_alpha: bool,
    dispose_op: i32,
    blend_op: i32,
}

extern "C" fn frame_info_create() -> *mut Frame {
    Box::into_raw(Box::new(Frame {
        duration: 0,
        rect: Rect {
            left: 0,
            top: 0,
            right: 0,
            bottom: 0,
        },
        has_alpha: false,
        dispose_op: 1,
        blend_op: 1,
    }))
}

/// # Safety
/// `f` is null or a frame info no longer used.
unsafe extern "C" fn frame_info_delete(f: *mut Frame) {
    if !f.is_null() {
        // SAFETY: per the contract; made by `frame_info_create`.
        drop(unsafe { Box::from_raw(f) });
    }
}

/// # Safety
/// `d` is null or a live decoder; `f` null or a live frame info (as for the getters below).
unsafe extern "C" fn frame_info(d: *mut Decoder, f: *mut Frame) -> c_int {
    // SAFETY: per the contract.
    let (Some(d), Some(f)) = (unsafe { decoder(d) }, unsafe { f.as_mut() }) else {
        return BAD_PARAMETER;
    };
    if d.frame >= d.frames {
        return FINISHED;
    }
    let whole = IRect::from_size(d.size);
    let info = d.codec.get_frame_info(d.frame);
    let rect = info.as_ref().map_or(whole, |i| i.rect);
    *f = Frame {
        duration: info
            .as_ref()
            .map_or(0, |i| i64::from(i.duration.max(0)) * 1_000_000),
        rect: Rect {
            left: rect.left,
            top: rect.top,
            right: rect.right,
            bottom: rect.bottom,
        },
        has_alpha: info
            .as_ref()
            .map_or(!d.opaque, |i| i.has_alpha_within_bounds),
        // ANDROID_IMAGE_DECODER_DISPOSE_OP_NONE, _BACKGROUND, _PREVIOUS
        dispose_op: match info.as_ref().map(|i| i.disposal_method) {
            Some(codec_animation::DisposalMethod::RestoreBGColor) => 2,
            Some(codec_animation::DisposalMethod::RestorePrevious) => 3,
            _ => 1,
        },
        // ANDROID_IMAGE_DECODER_BLEND_OP_SRC, _SRC_OVER
        blend_op: match info.as_ref().map(|i| i.blend) {
            Some(codec_animation::Blend::SrcOver) => 2,
            _ => 1,
        },
    };
    SUCCESS
}

unsafe extern "C" fn frame_duration(f: *const Frame) -> i64 {
    // SAFETY: per the contract.
    unsafe { f.as_ref() }.map_or(i64::from(BAD_PARAMETER), |f| f.duration)
}

unsafe extern "C" fn frame_rect(f: *const Frame) -> Rect {
    // SAFETY: per the contract.
    unsafe { f.as_ref() }.map_or(
        Rect {
            left: 0,
            top: 0,
            right: 0,
            bottom: 0,
        },
        |f| f.rect,
    )
}

unsafe extern "C" fn frame_has_alpha(f: *const Frame) -> bool {
    // SAFETY: per the contract.
    unsafe { f.as_ref() }.is_some_and(|f| f.has_alpha)
}

unsafe extern "C" fn frame_dispose_op(f: *const Frame) -> i32 {
    // SAFETY: per the contract.
    unsafe { f.as_ref() }.map_or(BAD_PARAMETER, |f| f.dispose_op)
}

unsafe extern "C" fn frame_blend_op(f: *const Frame) -> i32 {
    // SAFETY: per the contract.
    unsafe { f.as_ref() }.map_or(BAD_PARAMETER, |f| f.blend_op)
}
