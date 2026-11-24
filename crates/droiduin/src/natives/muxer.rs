//! `android.media.NativeMuxer` natives: MediaMuxer over `crate::ffmpeg::mux`, with AOSP's
//! exceptions (`android_media_MediaMuxer.cpp`).
//!
//! Handles are boxed [`Muxer`]s owned by the Java muxer, which serializes calls and frees each
//! once. The muxer writes to its own duplicate of the app's file descriptor; samples are read
//! straight from the app's buffer.

use std::{ffi::c_void, fs::File, os::fd::FromRawFd};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JByteArray, JByteBuffer, JClass, JIntArray, JObject, JObjectArray, JString},
    sys::{jint, jlong},
};

use super::codec::{read_byte_arrays, throw};
use crate::ffmpeg::mux::{Container, Muxer, TrackFormat};

const CLASS: &str = "android/media/NativeMuxer";
const ISE: &str = "java/lang/IllegalStateException";
const IAE: &str = "java/lang/IllegalArgumentException";

/// Binds the natives, if `android.media.NativeMuxer` is on the classpath.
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
            native("nOpen", "(Ljava/io/FileDescriptor;I)J", open as *mut c_void),
            native(
                "nAddTrack",
                "(JLjava/lang/String;[[B[ILjava/lang/String;)I",
                add_track as *mut c_void,
            ),
            native("nSetOrientation", "(JI)V", set_orientation as *mut c_void),
            native("nSetLocation", "(JII)V", set_location as *mut c_void),
            native("nStart", "(J)V", start as *mut c_void),
            native(
                "nWrite",
                "(JILjava/nio/ByteBuffer;IIJI)V",
                write as *mut c_void,
            ),
            native("nWriteArray", "(JI[BIIJI)V", write_array as *mut c_void),
            native("nStop", "(J)V", stop as *mut c_void),
            native("nFree", "(J)V", free as *mut c_void),
        ],
    )
}

fn muxer<'a>(handle: jlong) -> &'a mut Muxer {
    // SAFETY: a live handle from `open`; Java serializes calls per muxer.
    unsafe { &mut *(handle as *mut Muxer) }
}

/// A muxer of `format` (a valid `OutputFormat`) on a duplicate of `fd`. Throws as AOSP's
/// `nativeSetup`: IllegalArgumentException for a bad descriptor or a muxer that can't be
/// made, IOException for a descriptor not open for writing.
extern "system" fn open(mut env: JNIEnv, _: JClass, fd: JObject, format: jint) -> jlong {
    let raw = env
        .get_field(&fd, "fd", "I")
        .and_then(|v| v.i())
        .unwrap_or(-1);
    // SAFETY: plain fcntl on a descriptor the app keeps open for this call.
    let flags = unsafe { libc::fcntl(raw, libc::F_GETFL) };
    if raw < 0 || flags == -1 {
        throw(&mut env, IAE, "Invalid file descriptor");
        return 0;
    }
    if flags & (libc::O_RDWR | libc::O_WRONLY) == 0 {
        throw(
            &mut env,
            "java/io/IOException",
            "File descriptor is not in read-write mode or write-only mode",
        );
        return 0;
    }
    let Some(container) = Container::from_android(format) else {
        throw(&mut env, IAE, "Muxer creation failed");
        return 0;
    };
    // SAFETY: dup of a descriptor the caller keeps open for this call; we own the copy.
    let dup = unsafe { libc::fcntl(raw, libc::F_DUPFD_CLOEXEC, 0) };
    if dup < 0 {
        throw(&mut env, IAE, "Invalid file descriptor");
        return 0;
    }
    // SAFETY: `dup` is a fresh descriptor owned by the File.
    let file = unsafe { File::from_raw_fd(dup) };
    match Muxer::new(file, container) {
        Ok(m) => Box::into_raw(Box::new(m)) as jlong,
        Err(e) => {
            eprintln!("W/droiduin: MediaMuxer: {e}");
            throw(&mut env, IAE, "Muxer creation failed");
            0
        }
    }
}

/// Adds a track: `ints` = {width, height, sample rate, channels, bitrate}. Its index; throws
/// IllegalStateException when the container can't take it.
extern "system" fn add_track(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    mime: JString,
    csd: JObjectArray,
    ints: JIntArray,
    language: JString,
) -> jint {
    let format = (|| -> Result<TrackFormat, String> {
        let mime: String = env.get_string(&mime).map_err(|e| e.to_string())?.into();
        let mut v = [0; 5];
        env.get_int_array_region(&ints, 0, &mut v)
            .map_err(|e| e.to_string())?;
        let language = if language.is_null() {
            None
        } else {
            Some(env.get_string(&language).map_err(|e| e.to_string())?.into())
        };
        Ok(TrackFormat {
            mime,
            csd: read_byte_arrays(&mut env, &csd)?,
            width: v[0],
            height: v[1],
            rate: v[2],
            channels: v[3],
            bitrate: v[4].into(),
            language,
        })
    })();
    match format.and_then(|f| muxer(handle).add_track(&f)) {
        Ok(i) => i as jint,
        Err(e) => {
            eprintln!("W/droiduin: MediaMuxer: {e}");
            throw(&mut env, ISE, "Failed to add the track to the muxer");
            -1
        }
    }
}

extern "system" fn set_orientation(_: JNIEnv, _: JClass, handle: jlong, degrees: jint) {
    muxer(handle).set_orientation(degrees);
}

/// Throws IllegalStateException for a container without a location (not MP4, 3GP or HEIF).
extern "system" fn set_location(mut env: JNIEnv, _: JClass, handle: jlong, lat: jint, lon: jint) {
    if let Err(e) = muxer(handle).set_location(lat, lon) {
        eprintln!("W/droiduin: MediaMuxer: {e}");
        throw(&mut env, ISE, "Failed to set location");
    }
}

extern "system" fn start(mut env: JNIEnv, _: JClass, handle: jlong) {
    if let Err(e) = muxer(handle).start() {
        eprintln!("W/droiduin: MediaMuxer: {e}");
        throw(&mut env, ISE, "Failed to start the muxer");
    }
}

fn write_sample(env: &mut JNIEnv, result: Result<(), String>) {
    if let Err(e) = result {
        eprintln!("W/droiduin: MediaMuxer: {e}");
        throw(env, ISE, "writeSampleData returned an error");
    }
}

/// Writes `size` bytes at `offset` of a direct buffer (Java checked the bounds).
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn write(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    track: jint,
    buffer: JByteBuffer,
    offset: jint,
    size: jint,
    pts: jlong,
    flags: jint,
) {
    let Ok(p) = env.get_direct_buffer_address(&buffer) else {
        throw(&mut env, IAE, "byteArray is null");
        return;
    };
    // SAFETY: the app's direct buffer; Java checked offset + size against its capacity.
    let data =
        unsafe { std::slice::from_raw_parts(p.add(offset.max(0) as usize), size.max(0) as usize) };
    let result = muxer(handle).write(track.max(0) as usize, data, pts, flags);
    write_sample(&mut env, result);
}

/// As [`write`], from a heap buffer's backing array.
#[allow(clippy::too_many_arguments)] // JNI: one parameter per Java argument
extern "system" fn write_array(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    track: jint,
    array: JByteArray,
    offset: jint,
    size: jint,
    pts: jlong,
    flags: jint,
) {
    // SAFETY: the array is only read while the elements are held.
    let elements = unsafe { env.get_array_elements(&array, jni::objects::ReleaseMode::NoCopyBack) };
    let Ok(elements) = elements else {
        throw(&mut env, IAE, "byteArray is null");
        return;
    };
    let (off, len) = (offset.max(0) as usize, size.max(0) as usize);
    if off + len > elements.len() {
        drop(elements);
        throw(&mut env, IAE, "sample has a wrong size");
        return;
    }
    // SAFETY: i8 and u8 have the same layout.
    let data = unsafe { std::slice::from_raw_parts(elements.as_ptr().add(off).cast::<u8>(), len) };
    let result = muxer(handle).write(track.max(0) as usize, data, pts, flags);
    drop(elements);
    write_sample(&mut env, result);
}

extern "system" fn stop(mut env: JNIEnv, _: JClass, handle: jlong) {
    if let Err(e) = muxer(handle).stop() {
        eprintln!("W/droiduin: MediaMuxer: {e}");
        throw(
            &mut env,
            ISE,
            "Error during stop(), muxer would have stopped already",
        );
    }
}

extern "system" fn free(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: from `open`, freed exactly once by Java.
    drop(unsafe { Box::from_raw(handle as *mut Muxer) });
}
