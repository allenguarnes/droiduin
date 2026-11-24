//! `android.graphics.Movie`: every frame of an animated image (GIF, WebP) decoded up front
//! through Skia's codec, each composited over the frame the codec says it depends on, so Java
//! only picks the frame bitmap for a time and draws it like any bitmap (record and replay).

use std::ptr::null_mut;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JIntArray};
use jni::sys::{jint, jlong, jlongArray};
use skia_safe::codec::{Options, Result as CodecResult};
use skia_safe::{AlphaType, Bitmap, Codec, Color, Data, ImageInfo};

use super::bitmap;

/// `Movie.nDecode(data, offset, length, info)`: `[handles of n frames, n durations in ms]`,
/// with `info = [width, height, opaque]`; null if `data` is no image Skia decodes.
pub(super) extern "system" fn decode<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    data: JByteArray<'l>,
    offset: jint,
    length: jint,
    info: JIntArray<'l>,
) -> jlongArray {
    let Ok(len) = usize::try_from(length) else {
        return null_mut();
    };
    let mut bytes = vec![0i8; len];
    if env
        .get_byte_array_region(&data, offset, &mut bytes)
        .is_err()
    {
        return null_mut();
    }
    // SAFETY: i8 and u8 share their layout.
    let bytes: &[u8] = unsafe { std::slice::from_raw_parts(bytes.as_ptr().cast(), len) };
    let Some((frames, durations, image)) = decode_frames(bytes) else {
        return null_mut();
    };
    let opaque = image.alpha_type() == AlphaType::Opaque;
    let _ = env.set_int_array_region(
        &info,
        0,
        &[image.width(), image.height(), jint::from(opaque)],
    );
    let mut out: Vec<jlong> = frames.into_iter().map(bitmap::immutable_handle).collect();
    out.extend(durations.iter().map(|&d| jlong::from(d)));
    let Ok(array) = env.new_long_array(out.len() as jint) else {
        return null_mut();
    };
    if env.set_long_array_region(&array, 0, &out).is_err() {
        return null_mut();
    }
    array.into_raw()
}

/// The frames, their durations and the frames' image info.
// ponytail: all frames stay decoded (frames x width x height x 4 bytes); decode on demand
// from the codec if apps play long animations through Movie.
fn decode_frames(bytes: &[u8]) -> Option<(Vec<Bitmap>, Vec<i32>, ImageInfo)> {
    let mut codec = Codec::from_data_with_decoders(Data::new_copy(bytes), &bitmap::decoders())?;
    let opaque = codec.info().alpha_type() == AlphaType::Opaque;
    let alpha = if opaque {
        AlphaType::Opaque
    } else {
        AlphaType::Premul
    };
    let info = ImageInfo::new_n32(codec.dimensions(), alpha, None);
    let n = codec.get_frame_count().max(1);
    let mut frames: Vec<Bitmap> = Vec::with_capacity(n);
    let mut durations = Vec::with_capacity(n);
    for i in 0..n {
        let frame = codec.get_frame_info(i);
        let prior = frame
            .as_ref()
            .and_then(|f| usize::try_from(f.required_frame).ok())
            .filter(|&p| p < i);
        let bitmap = bitmap::alloc(&info)?;
        match prior {
            Some(p) => {
                let src = frames[p].pixmap().bytes()?;
                bitmap.peek_pixels()?.bytes_mut()?.copy_from_slice(src);
            }
            None => bitmap.erase_color(Color::TRANSPARENT),
        }
        let options = Options {
            frame_index: i,
            prior_frame: prior,
            ..Options::default()
        };
        let mut pm = bitmap.peek_pixels()?;
        let row_bytes = pm.row_bytes();
        match codec.get_pixels_with_options(&info, pm.bytes_mut()?, row_bytes, Some(&options)) {
            CodecResult::Success | CodecResult::IncompleteInput | CodecResult::ErrorInInput => {}
            _ if i > 0 => break,
            _ => return None,
        }
        frames.push(bitmap);
        durations.push(frame.map_or(0, |f| f.duration.max(0)));
    }
    Some((frames, durations, info))
}
