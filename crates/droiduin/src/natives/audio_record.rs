//! `android.media.NativeAudioRecord` natives: AudioRecord captures over `crate::audio`.
//!
//! Handles are boxed `Arc<Capture>` pointers owned by the Java object. Java serializes reads
//! (and `start`) under its read lock and frees a handle only after interrupting and waiting
//! out its reader (see `AudioRecord.release`), so a handle is valid for every call it reaches.
//! PCM goes from the capture's ring straight into Java arrays (`Set<Type>ArrayRegion`).

use std::{ffi::c_void, sync::Arc};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass, JFloatArray, JLongArray, JShortArray},
    sys::{jboolean, jint, jlong},
};

use crate::audio::{
    self,
    capture::Capture,
    stream::{Encoding, Format},
};

const CLASS: &str = "android/media/NativeAudioRecord";

/// Binds the natives, if `android.media.NativeAudioRecord` is on the classpath.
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
            native("nCreate", "(IIIIIZI)J", create as *mut c_void),
            native("nLive", "(J)Z", live as *mut c_void),
            native("nStart", "(J)V", start as *mut c_void),
            native("nStop", "(J)V", stop as *mut c_void),
            native("nInterrupt", "(J)V", interrupt as *mut c_void),
            native("nRelease", "(J)V", release as *mut c_void),
            native("nReadBytes", "(J[BIIZ)I", read_bytes as *mut c_void),
            native("nReadShorts", "(J[SIIZ)I", read_shorts as *mut c_void),
            native("nReadFloats", "(J[FIIZ)I", read_floats as *mut c_void),
            native(
                "nReadDirect",
                "(JLjava/nio/ByteBuffer;IZ)I",
                read_direct as *mut c_void,
            ),
            native("nTimestamp", "(J[J)Z", timestamp as *mut c_void),
            native("nSetMute", "(Z)V", set_mute as *mut c_void),
        ],
    )
}

fn capture<'a>(handle: jlong) -> &'a Arc<Capture> {
    // SAFETY: a live handle from `create` (see the module docs).
    unsafe { &*(handle as *const Arc<Capture>) }
}

/// A capture in `encoding` (0 = S16, 1 = F32) from audio `source` (`MediaRecorder.AudioSource`).
/// `real` asks for the real microphone (the app may record for real); without PipeWire it
/// records silence anyway.
#[allow(clippy::too_many_arguments)]
extern "system" fn create(
    _: JNIEnv,
    _: JClass,
    encoding: jint,
    channels: jint,
    rate: jint,
    buffer_bytes: jint,
    latency_frames: jint,
    real: jboolean,
    source: jint,
) -> jlong {
    let format = Format {
        encoding: if encoding == 1 {
            Encoding::F32
        } else {
            Encoding::S16
        },
        channels: channels.clamp(1, 8) as u32,
        rate: rate.max(1) as u32,
    };
    // Only an app allowed to record ever connects to PipeWire for it.
    let live = real != 0 && audio::can_capture();
    let capture = Capture::new(
        audio::next_id(),
        format,
        buffer_bytes.max(0) as usize,
        latency_frames.max(0) as u32,
        live,
        source,
    );
    Box::into_raw(Box::new(Arc::new(capture))) as jlong
}

/// `AudioManager.setMicrophoneMute`: silences every live capture of the process.
extern "system" fn set_mute(_: JNIEnv, _: JClass, muted: jboolean) {
    audio::capture::set_muted(muted != 0);
}

/// Whether the capture records the real microphone.
extern "system" fn live(_: JNIEnv, _: JClass, handle: jlong) -> jboolean {
    capture(handle).live.into()
}

extern "system" fn start(_: JNIEnv, _: JClass, handle: jlong) {
    let capture = capture(handle);
    if capture.start() {
        audio::start_capture(capture);
    }
}

extern "system" fn stop(_: JNIEnv, _: JClass, handle: jlong) {
    let capture = capture(handle);
    capture.stop();
    if capture.live {
        audio::stop_capture(capture);
    }
}

/// Marks the capture released and wakes a blocked reader; the handle stays valid.
extern "system" fn interrupt(_: JNIEnv, _: JClass, handle: jlong) {
    capture(handle).release();
}

/// Frees the handle (after [`interrupt`] and once no reader is inside).
extern "system" fn release(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the handle came from `create`; Java frees it exactly once.
    let capture = unsafe { Box::from_raw(handle as *mut Arc<Capture>) };
    capture.release();
    if capture.live {
        audio::remove_capture(&capture);
    }
}

/// `bytes` as samples of `T`. Ring spans and the zero buffer start on sample boundaries of a
/// 16-byte aligned buffer, so the view always covers every byte.
fn samples<T>(bytes: &[u8]) -> &[T] {
    // SAFETY: every bit pattern is a valid i16/f32.
    let (head, mid, tail) = unsafe { bytes.align_to::<T>() };
    debug_assert!(head.is_empty() && tail.is_empty());
    mid
}

extern "system" fn read_bytes(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JByteArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    capture(handle).read(len.max(0) as usize, blocking != 0, |src, at| {
        let _ = env.set_byte_array_region(&data, off + at as jint, samples::<i8>(src));
    }) as jint
}

extern "system" fn read_shorts(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JShortArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let n = capture(handle).read(len.max(0) as usize * 2, blocking != 0, |src, at| {
        let _ = env.set_short_array_region(&data, off + (at / 2) as jint, samples::<i16>(src));
    });
    (n / 2) as jint
}

extern "system" fn read_floats(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JFloatArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let n = capture(handle).read(len.max(0) as usize * 4, blocking != 0, |src, at| {
        let _ = env.set_float_array_region(&data, off + (at / 4) as jint, samples::<f32>(src));
    });
    (n / 4) as jint
}

/// Reads into a direct `ByteBuffer` from its start; -2 when it is not direct.
extern "system" fn read_direct(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    buffer: JByteBuffer,
    len: jint,
    blocking: jboolean,
) -> jint {
    let Ok(base) = env.get_direct_buffer_address(&buffer) else {
        return -2;
    };
    let len = len.max(0) as usize;
    // SAFETY: Java checked `len` against the buffer's capacity.
    let dst = unsafe { std::slice::from_raw_parts_mut(base, len) };
    capture(handle).read(len, blocking != 0, |src, at| {
        dst[at..at + src.len()].copy_from_slice(src);
    }) as jint
}

/// Fills `out` with {frames captured, CLOCK_MONOTONIC nanos}; false when not recording.
extern "system" fn timestamp(env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) -> jboolean {
    match capture(handle).timestamp() {
        Some((frames, nanos)) => env
            .set_long_array_region(&out, 0, &[frames as jlong, nanos])
            .is_ok()
            .into(),
        None => 0,
    }
}
