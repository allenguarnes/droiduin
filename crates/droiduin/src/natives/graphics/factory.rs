//! `android.graphics.BitmapFactory`'s natives: each reads the request Java packs into its
//! `info` array, decodes its source (an array, a descriptor or a range of one, a Java stream,
//! an asset) through [`decode`], and hands the result back. A bounds-only decode
//! reads only the header ([`decode_bounds`] over a [`source`] stream), as AOSP hands
//! `SkCodec` a stream.

use std::io::{Read, Seek};
use std::sync::Arc;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JObject};
use jni::sys::{jboolean, jint, jlong};

use super::bitmap::{
    NativeBitmap, Request, decode, decode_bounds, hand_over, hand_over_reused, retained,
};
use super::{color_space, source};
use crate::natives::resources::asset_stream;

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
    let Some(bytes) = source::read_asset(&mut env, stream) else {
        return 0;
    };
    decode_for_java(&mut env, &bytes, &req, reused, reuse, &out)
}

/// Where a `BitmapFactory` native writes its result: `info` (it also holds the request) and
/// the decoded color space.
struct Out<'a, 'l> {
    info: &'a JIntArray<'l>,
    color_space: &'a JFloatArray<'l>,
}

/// The request in `info`, `[inSampleSize, inDensity, targetDensity, flags]` (flags: 1 bounds
/// only, 2 mutable, 4 RGB_565, 8 ALPHA_8), with the preferred space `color_space`.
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
        alpha8: flags & 8 != 0,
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
