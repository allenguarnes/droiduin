//! Animated images (GIF, WebP) through Skia's codec, each frame composited over the frame the
//! codec says it depends on ([`decode_frame`]).
//!
//! `android.graphics.Movie` decodes every frame up front, so Java only picks the frame bitmap
//! for a time and draws it like any bitmap (record and replay).
//!
//! `AnimatedImageDrawable` keeps the codec ([`Animated`]) and decodes on demand into one
//! mutable bitmap the drawable owns: [`seek`] decodes the frames a target frame depends on,
//! starting from the one already in the bitmap when the chain reaches it, so playing in order
//! decodes each frame once and memory stays at one frame plus the encoded data. Replay
//! snapshots the bitmap once per new frame, like any mutated bitmap.
//!
//! The drawable's codec reads its source where it is, never through a Java array: a file (or
//! a range of one) mapped, a stored asset from the mapped APK, a deflated one inflated once
//! into native memory. Skia's GIF codec needs a seekable stream with a length to count frames,
//! which a Rust stream can't be, so a file is mapped rather than streamed (AOSP's
//! `SkFILEStream`); a mapping's pages are the page cache's, read as frames are decoded.

use std::ops::Range;
use std::ptr::null_mut;
use std::sync::Arc;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JIntArray, JObject};
use jni::sys::{jboolean, jint, jintArray, jlong, jlongArray};
use skia_safe::codec::{Options, Result as CodecResult};
use skia_safe::{AlphaType, Bitmap, Codec, Color, Data, ImageInfo};

use super::bitmap;
use super::source;
use crate::natives::mapping::{Mapped, Mapping};
use crate::natives::resources::asset_stream;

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
    let Some(bytes) = read(&env, &data, offset, length) else {
        return null_mut();
    };
    let Some((frames, durations, image)) = decode_frames(&bytes) else {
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

/// `data[offset..offset + length]`, or `None` for a bad range.
fn read(env: &JNIEnv, data: &JByteArray, offset: jint, length: jint) -> Option<Vec<u8>> {
    let len = usize::try_from(length).ok()?;
    let mut bytes = vec![0i8; len];
    env.get_byte_array_region(data, offset, &mut bytes).ok()?;
    // i8 to u8: same layout; the copy is the one `Data` would make anyway.
    Some(bytes.into_iter().map(|b| b as u8).collect())
}

/// The frame frame `i` is composited over, if any.
fn required(codec: &mut Codec, i: usize) -> Option<usize> {
    codec
        .get_frame_info(i)
        .and_then(|f| usize::try_from(f.required_frame).ok())
        .filter(|&p| p < i)
}

/// Decodes frame `i` into `pixels`, which hold frame `prior` (cleared first when `None`).
/// False if the codec fails outright; a truncated frame still counts.
fn decode_frame(
    codec: &mut Codec,
    info: &ImageInfo,
    pixels: &Bitmap,
    i: usize,
    prior: Option<usize>,
) -> bool {
    if prior.is_none() {
        pixels.erase_color(Color::TRANSPARENT);
    }
    let options = Options {
        frame_index: i,
        prior_frame: prior,
        ..Options::default()
    };
    let Some(mut pm) = pixels.peek_pixels() else {
        return false;
    };
    let row_bytes = pm.row_bytes();
    let Some(bytes) = pm.bytes_mut() else {
        return false;
    };
    matches!(
        codec.get_pixels_with_options(info, bytes, row_bytes, Some(&options)),
        CodecResult::Success | CodecResult::IncompleteInput | CodecResult::ErrorInInput
    )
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
        let prior = required(&mut codec, i);
        let bitmap = bitmap::alloc(&info)?;
        if let Some(p) = prior {
            let src = frames[p].pixmap().bytes()?;
            bitmap.peek_pixels()?.bytes_mut()?.copy_from_slice(src);
        }
        if !decode_frame(&mut codec, &info, &bitmap, i, prior) {
            if i == 0 {
                return None;
            }
            break;
        }
        frames.push(bitmap);
        durations.push(codec.get_frame_info(i).map_or(0, |f| f.duration.max(0)));
    }
    Some((frames, durations, info))
}

/// An `AnimatedImageDrawable`'s codec and which frame its bitmap holds.
struct Animated {
    codec: Codec<'static>,
    info: ImageInfo,
    current: Option<usize>,
}

/// `AnimatedImageDrawable.nOpen(data, offset, length, info)`: a handle (a `Box<Animated>`
/// pointer, freed by `nFree`), with `info = [width, height, frames, repetitions (-1 infinite),
/// opaque]`; 0 if `data` is no image Skia decodes.
pub(super) extern "system" fn open<'l>(
    env: JNIEnv<'l>,
    _: JClass<'l>,
    data: JByteArray<'l>,
    offset: jint,
    length: jint,
    info: JIntArray<'l>,
) -> jlong {
    let Some(bytes) = read(&env, &data, offset, length) else {
        return 0;
    };
    let codec = Codec::from_data_with_decoders(Data::new_copy(&bytes), &bitmap::decoders());
    drop(bytes);
    codec.map_or(0, |codec| into_handle(&env, codec, &info))
}

/// `AnimatedImageDrawable.nOpenFd(fd, offset, length, info)`: [`open`] of `fd`'s bytes
/// `[offset, offset + length)` (to its end for a negative `length`), mapped: the mapping
/// outlives the descriptor. 0 with an `IOException` pending for a descriptor that is no
/// regular file (a pipe) or can't be mapped. A file truncated in place while mapped would fault
/// the next frame decode (SIGBUS); files are replaced by rename (caches) or left alone.
pub(super) extern "system" fn open_fd<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    fd: JObject<'l>,
    offset: jlong,
    length: jlong,
    info: JIntArray<'l>,
) -> jlong {
    let Some((file, range)) = source::fd_range(&mut env, &fd, offset.max(0), length) else {
        if !env.exception_check().unwrap_or(true) {
            super::throw(&mut env, "java/io/IOException", "not a regular file");
        }
        return 0;
    };
    let map = match Mapping::new(&file) {
        Ok(m) => Mapped(Arc::new(m)),
        Err(e) => return source::io_error(&mut env, e).unwrap_or(0),
    };
    // Within the file's size (`fd_range`), which fits the mapped address space.
    let range = range.start as usize..range.end as usize;
    let data = Data::new_with_owner(Stored(map, range));
    Codec::from_data_with_decoders(data, &bitmap::decoders())
        .map_or(0, |codec| into_handle(&env, codec, &info))
}

/// `AnimatedImageDrawable.nOpenAsset(asset, info)`: [`open`] of the rest of the
/// `AssetInputStream` whose native asset is `asset` (Java holds the stream's lock and passes
/// a live handle). A stored entry is read from the mapped APK, a deflated one inflated into
/// native memory. 0 with an `IOException` pending on a read error.
pub(super) extern "system" fn open_asset<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    asset: jlong,
    info: JIntArray<'l>,
) -> jlong {
    // SAFETY: Java passes its stream's live handle and holds the stream's lock.
    let stream = unsafe { asset_stream::stream(asset) };
    let data = match stream.stored() {
        Some((map, range)) => Data::new_with_owner(Stored(map, range)),
        None => match bitmap::read_asset(&mut env, stream) {
            Some(bytes) => Data::new_with_owner(bytes),
            None => return 0,
        },
    };
    Codec::from_data_with_decoders(data, &bitmap::decoders())
        .map_or(0, |codec| into_handle(&env, codec, &info))
}

/// Bytes of a mapped file, kept mapped while Skia holds them.
struct Stored(Mapped, Range<usize>);

impl AsRef<[u8]> for Stored {
    fn as_ref(&self) -> &[u8] {
        &self.0.as_ref()[self.1.clone()]
    }
}

/// The handle of an [`Animated`] over `codec`, its image's info written to `info` as [`open`]
/// describes.
fn into_handle(env: &JNIEnv, codec: Codec<'static>, info: &JIntArray) -> jlong {
    let opaque = codec.info().alpha_type() == AlphaType::Opaque;
    let image = ImageInfo::new_n32(codec.dimensions(), AlphaType::Premul, None);
    let mut codec = codec;
    let frames = codec.get_frame_count().max(1) as jint;
    let repeat = codec.get_repetition_count().map_or(-1, |n| n as jint);
    let _ = env.set_int_array_region(
        info,
        0,
        &[
            image.width(),
            image.height(),
            frames,
            repeat,
            jint::from(opaque),
        ],
    );
    Box::into_raw(Box::new(Animated {
        codec,
        info: image,
        current: None,
    })) as jlong
}

/// `AnimatedImageDrawable.nDurations(handle)`: each frame's duration in ms.
pub(super) extern "system" fn durations<'l>(env: JNIEnv<'l>, _: JClass<'l>, h: jlong) -> jintArray {
    // SAFETY: Java passes a live `open` handle, used by one thread at a time.
    let a = unsafe { &mut *(h as *mut Animated) };
    let n = a.codec.get_frame_count().max(1);
    let out: Vec<jint> = (0..n)
        .map(|i| a.codec.get_frame_info(i).map_or(0, |f| f.duration.max(0)))
        .collect();
    let Ok(array) = env.new_int_array(n as jint) else {
        return null_mut();
    };
    if env.set_int_array_region(&array, 0, &out).is_err() {
        return null_mut();
    }
    array.into_raw()
}

/// `AnimatedImageDrawable.nSeek(handle, bitmap, index)`: makes the bitmap (the drawable's own,
/// of the image's size) hold frame `index`. False if decoding failed.
pub(super) extern "system" fn seek<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    h: jlong,
    bitmap: jlong,
    index: jint,
) -> jboolean {
    // SAFETY: Java passes a live `open` handle, used by one thread at a time, and its own live
    // bitmap handle.
    let (a, target) = unsafe { (&mut *(h as *mut Animated), bitmap::from_handle(bitmap)) };
    let Ok(index) = usize::try_from(index) else {
        return 0;
    };
    if a.current == Some(index) {
        return 1;
    }
    // Frames to decode, last first: back through the required frames to one the bitmap holds
    // or one that needs none.
    let mut chain = vec![index];
    let mut base = required(&mut a.codec, index);
    while let Some(p) = base {
        if a.current == Some(p) {
            break;
        }
        chain.push(p);
        base = required(&mut a.codec, p);
    }
    a.current = None;
    let ok = target.mutate(|pixels| {
        if (pixels.width(), pixels.height()) != (a.info.width(), a.info.height())
            || pixels.color_type() != a.info.color_type()
        {
            return false;
        }
        chain.iter().rev().all(|&i| {
            let prior = required(&mut a.codec, i);
            decode_frame(&mut a.codec, &a.info, pixels, i, prior)
        })
    });
    if ok {
        a.current = Some(index);
    }
    jboolean::from(ok)
}

/// `AnimatedImageDrawable.nFree(handle)`.
pub(super) extern "system" fn free<'l>(_: JNIEnv<'l>, _: JClass<'l>, h: jlong) {
    if h != 0 {
        // SAFETY: a handle from `open`, freed once by Java.
        drop(unsafe { Box::from_raw(h as *mut Animated) });
    }
}
