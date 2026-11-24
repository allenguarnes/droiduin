//! `android.media.NativeEncoder` natives: MediaCodec encoders and their MediaCodecList
//! entries over `crate::ffmpeg::encode`.
//!
//! Handles are boxed [`Encoder`]s owned by the Java codec, which serializes calls per handle
//! (input Surface frames included) and frees each once. Input comes straight from the codec's
//! direct input buffers, or from the last frame of an input Surface's texture surface; output
//! goes straight into its direct output buffers.

use std::ffi::c_void;

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteBuffer, JClass, JIntArray, JLongArray, JString},
    sys::{jboolean, jfloat, jint, jlong, jobjectArray},
};

use super::{
    codec::{byte_arrays, string_array, throw},
    surface::subsurface,
};
use crate::ffmpeg::{
    encode::{Config, Encoder, Layout, Output},
    encoders,
};

const CLASS: &str = "android/media/NativeEncoder";
const CODEC_EXCEPTION: &str = "android/media/MediaCodec$CodecException";

/// Binds the natives, if `android.media.NativeEncoder` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native(
                "nEncoders",
                "()[Ljava/lang/String;",
                encoders as *mut c_void,
            ),
            native(
                "nCreate",
                "(Ljava/lang/String;[IFF)J",
                create as *mut c_void,
            ),
            native("nCsd", "(J)[[B", csd as *mut c_void),
            native(
                "nQueue",
                "(JLjava/nio/ByteBuffer;IIJI)Z",
                queue as *mut c_void,
            ),
            native("nQueueSurface", "(JJJ)V", queue_surface as *mut c_void),
            native("nEndOfStream", "(J)V", end_of_stream as *mut c_void),
            native("nRequestKeyFrame", "(J)V", request_key_frame as *mut c_void),
            native("nSetBitrate", "(JI)V", set_bitrate as *mut c_void),
            native("nReceive", "(J[J)I", receive as *mut c_void),
            native("nCopy", "(JLjava/nio/ByteBuffer;)I", copy as *mut c_void),
            native("nFlush", "(J)V", flush as *mut c_void),
            native("nFree", "(J)V", free as *mut c_void),
        ],
    )
}

/// `[short, mime, ffmpeg name, accel ("nvenc", "vulkan", "vaapi", "qsv") or "sw", bitrate
/// modes, min width, min height, max side, ...]` for every encoder that works here (worked
/// out on the first call, see `ffmpeg::encoder_cache`).
extern "system" fn encoders(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let list: Vec<String> = encoders::available()
        .iter()
        .flat_map(|b| {
            [
                b.short.to_owned(),
                b.mime.to_owned(),
                b.ffmpeg.to_string_lossy().into_owned(),
                b.family.accel().unwrap_or("sw").to_owned(),
                b.modes.to_string(),
                b.min[0].to_string(),
                b.min[1].to_string(),
                b.max.to_string(),
            ]
        })
        .collect();
    string_array(&mut env, &list)
}

fn encoder<'a>(handle: jlong) -> &'a mut Encoder {
    // SAFETY: a live handle from `create`; Java serializes calls per codec.
    unsafe { &mut *(handle as *mut Encoder) }
}

/// `nCreate` parameter indices.
const P_WIDTH: usize = 0;
const P_HEIGHT: usize = 1;
/// -1 none (Surface input), 0 I420, 1 NV12.
const P_LAYOUT: usize = 2;
const P_BITRATE: usize = 3;
const P_MODE: usize = 4;
const P_QUALITY: usize = 5;
const P_PROFILE: usize = 6;
const P_LEVEL: usize = 7;
const P_RATE: usize = 8;
const P_CHANNELS: usize = 9;
const P_FLOAT: usize = 10;
/// `KEY_PRIORITY` (-1 unset) and `KEY_LOW_LATENCY`.
const P_PRIORITY: usize = 11;
const P_LOW_LATENCY: usize = 12;
const PARAMS: usize = 13;

/// An open encoder `ffmpeg` (a name `nEncoders` listed) for `params`; throws
/// IllegalArgumentException with the reason it can't be configured.
extern "system" fn create(
    mut env: JNIEnv,
    _: JClass,
    name: JString,
    params: JIntArray,
    fps: jfloat,
    key_interval: jfloat,
) -> jlong {
    let result = (|| -> Result<Encoder, String> {
        let name: String = env.get_string(&name).map_err(|e| e.to_string())?.into();
        let backend = encoders::by_name(&name).ok_or_else(|| format!("no encoder {name}"))?;
        let mut p = [0; PARAMS];
        env.get_int_array_region(&params, 0, &mut p)
            .map_err(|e| e.to_string())?;
        let config = Config {
            width: p[P_WIDTH],
            height: p[P_HEIGHT],
            layout: match p[P_LAYOUT] {
                0 => Some(Layout::I420),
                1 => Some(Layout::Nv12),
                _ => None,
            },
            fps,
            key_interval,
            bitrate: p[P_BITRATE].into(),
            mode: p[P_MODE],
            quality: p[P_QUALITY],
            profile: p[P_PROFILE],
            level: p[P_LEVEL],
            rate: p[P_RATE],
            channels: p[P_CHANNELS],
            float: p[P_FLOAT] != 0,
            priority: p[P_PRIORITY],
            low_latency: p[P_LOW_LATENCY] != 0,
        };
        Encoder::new(backend, &config)
    })();
    match result {
        Ok(e) => Box::into_raw(Box::new(e)) as jlong,
        Err(e) => {
            throw(&mut env, "java/lang/IllegalArgumentException", &e);
            0
        }
    }
}

/// The output format's csd buffers (csd-0, csd-1, ...).
extern "system" fn csd(mut env: JNIEnv, _: JClass, handle: jlong) -> jobjectArray {
    let csd = encoder(handle).csd.clone();
    byte_arrays(&mut env, &csd)
}

/// Sends `size` bytes at `offset` of a direct input buffer. False: the encoder is full
/// (receive first). Throws CodecException.
extern "system" fn queue(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    buffer: JByteBuffer,
    offset: jint,
    size: jint,
    pts: jlong,
    flags: jint,
) -> jboolean {
    let data = if size <= 0 {
        &[][..]
    } else {
        match env.get_direct_buffer_address(&buffer) {
            // SAFETY: the codec's own direct input buffer; Java checked offset + size against
            // its capacity and doesn't touch it during this call.
            Ok(p) => unsafe {
                std::slice::from_raw_parts(p.add(offset.max(0) as usize), size as usize)
            },
            Err(_) => {
                throw(&mut env, CODEC_EXCEPTION, "input buffer is not direct");
                return 0;
            }
        }
    };
    match encoder(handle).queue(data, pts, flags) {
        Ok(accepted) => accepted.into(),
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            0
        }
    }
}

/// Encodes the last frame of the input Surface's native surface `surface` at `pts` µs.
/// Throws CodecException.
extern "system" fn queue_surface(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    surface: jlong,
    pts: jlong,
) {
    let Some(sub) = subsurface(surface) else {
        return;
    };
    let enc = encoder(handle);
    let result = sub.read_frame(|data, (w, h), _| {
        enc.queue_bgra(data, (w.max(0) as usize, h.max(0) as usize), pts)
    });
    if let Some(Err(e)) = result {
        throw(&mut env, CODEC_EXCEPTION, &e);
    }
}

/// `signalEndOfInputStream`. Throws CodecException.
extern "system" fn end_of_stream(mut env: JNIEnv, _: JClass, handle: jlong) {
    if let Err(e) = encoder(handle).end_input() {
        throw(&mut env, CODEC_EXCEPTION, &e);
    }
}

extern "system" fn request_key_frame(_: JNIEnv, _: JClass, handle: jlong) {
    encoder(handle).request_key_frame();
}

extern "system" fn set_bitrate(_: JNIEnv, _: JClass, handle: jlong, bitrate: jint) {
    encoder(handle).set_bitrate(bitrate.into());
}

/// `nReceive` results (as `NativeCodec`'s).
const FRAME: jint = 0;
const FORMAT: jint = 1;
const AGAIN: jint = 2;
const END: jint = 3;

/// The next output event. FRAME: out = {pts µs, size, buffer flags}; FORMAT: the output
/// format (csd from `nCsd`) is known. Throws CodecException.
extern "system" fn receive(mut env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) -> jint {
    let (code, values) = match encoder(handle).receive() {
        Ok(Output::Buffer {
            pts_us,
            size,
            flags,
        }) => (FRAME, [pts_us, size as jlong, flags.into()]),
        Ok(Output::Format) => (FORMAT, [0; 3]),
        Ok(Output::Again) => (AGAIN, [0; 3]),
        Ok(Output::End) => (END, [0; 3]),
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            return END;
        }
    };
    let _ = env.set_long_array_region(&out, 0, &values);
    code
}

/// Writes the held buffer into a direct buffer (from position 0); returns its size. Throws
/// CodecException.
extern "system" fn copy(mut env: JNIEnv, _: JClass, handle: jlong, buffer: JByteBuffer) -> jint {
    let dst = match (
        env.get_direct_buffer_address(&buffer),
        env.get_direct_buffer_capacity(&buffer),
    ) {
        // SAFETY: the codec's own direct output buffer, not in the app's hands during this call.
        (Ok(p), Ok(cap)) => unsafe { std::slice::from_raw_parts_mut(p, cap) },
        _ => {
            throw(&mut env, CODEC_EXCEPTION, "output buffer is not direct");
            return 0;
        }
    };
    match encoder(handle).copy(dst) {
        Ok(n) => n as jint,
        Err(e) => {
            throw(&mut env, CODEC_EXCEPTION, &e);
            0
        }
    }
}

extern "system" fn flush(_: JNIEnv, _: JClass, handle: jlong) {
    encoder(handle).flush();
}

extern "system" fn free(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: from `create`, freed exactly once by Java.
    drop(unsafe { Box::from_raw(handle as *mut Encoder) });
}
