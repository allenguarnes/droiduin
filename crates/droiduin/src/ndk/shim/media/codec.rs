//! `AMediaCodec_*` over the framework's `android.media.MediaCodec` through JNI:
//! - input and output buffers are the codec's direct `ByteBuffer`s: their address and
//!   capacity, valid until the buffer is queued or released, as on Android;
//! - output to a native window is not supported (`configure` with a window fails with
//!   `AMEDIA_ERROR_UNSUPPORTED`), nor are crypto and async callbacks.
//!
//! Every call runs inside its own JNI local frame, so decode loops on the app's native
//! threads (attached once, permanently) do not pile up local references.
//!
//! Spec reference: NDK `media/NdkMediaCodec.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_void},
    ptr,
};

use jni::{
    JNIEnv,
    errors::Error,
    objects::{GlobalRef, JByteBuffer, JObject, JString, JValue},
};

use super::super::android::VM;
use super::{
    ERROR_INVALID_OBJECT, ERROR_INVALID_PARAMETER, ERROR_UNKNOWN, ERROR_UNSUPPORTED, OK, Status,
    format,
};

const MEDIA_CODEC: &str = "android/media/MediaCodec";

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AMediaCodec_createDecoderByType" => create_decoder as *const () as usize,
        b"AMediaCodec_createEncoderByType" => create_encoder as *const () as usize,
        b"AMediaCodec_createCodecByName" => create_by_name as *const () as usize,
        b"AMediaCodec_delete" => codec_delete as *const () as usize,
        b"AMediaCodec_configure" => configure as *const () as usize,
        b"AMediaCodec_start" => start as *const () as usize,
        b"AMediaCodec_stop" => stop as *const () as usize,
        b"AMediaCodec_flush" => flush as *const () as usize,
        b"AMediaCodec_dequeueInputBuffer" => dequeue_input as *const () as usize,
        b"AMediaCodec_getInputBuffer" => get_input_buffer as *const () as usize,
        b"AMediaCodec_queueInputBuffer" => queue_input as *const () as usize,
        b"AMediaCodec_dequeueOutputBuffer" => dequeue_output as *const () as usize,
        b"AMediaCodec_getOutputBuffer" => get_output_buffer as *const () as usize,
        b"AMediaCodec_getOutputFormat" => get_output_format as *const () as usize,
        b"AMediaCodec_releaseOutputBuffer" => release_output as *const () as usize,
        b"AMediaCodec_releaseOutputBufferAtTime" => release_output_at as *const () as usize,
        _ => return None,
    })
}

/// An `AMediaCodec*`: the Java codec and a reused `MediaCodec.BufferInfo`.
struct Codec {
    codec: GlobalRef,
    info: GlobalRef,
}

/// `AMediaCodecBufferInfo`.
#[repr(C)]
struct BufferInfo {
    offset: i32,
    size: i32,
    presentation_time_us: i64,
    flags: u32,
}

/// Runs `f` with the calling thread's `JNIEnv` (attached permanently on first use) inside
/// a local frame; a Java exception (an unknown codec, a call in the wrong state) is cleared
/// and logged in one line, and returns `None` like any JNI failure.
fn with_env<T>(f: impl FnOnce(&mut JNIEnv) -> Result<T, Error>) -> Option<T> {
    let mut env = VM.get()?.attach_current_thread_permanently().ok()?;
    let r = env.with_local_frame(16, |env| f(env));
    if r.is_err() {
        log_exception(&mut env);
    }
    r.ok()
}

/// Clears a pending Java exception, logging its message.
fn log_exception(env: &mut JNIEnv) {
    let Ok(t) = env.exception_occurred() else {
        return;
    };
    if t.is_null() {
        return;
    }
    let _ = env.exception_clear();
    let text = env
        .call_method(&t, "toString", "()Ljava/lang/String;", &[])
        .and_then(|v| v.l())
        .and_then(|s| Ok(String::from(env.get_string(&JString::from(s))?)));
    let _ = env.exception_clear();
    let _ = env.delete_local_ref(t);
    eprintln!(
        "W/NdkMediaCodec: {}",
        text.as_deref().unwrap_or("exception")
    );
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe fn codec<'a>(c: *mut c_void) -> Option<&'a Codec> {
    // SAFETY: per the contract.
    unsafe { c.cast::<Codec>().as_ref() }
}

/// A new codec from `MediaCodec.<factory>(name)`; null when it throws (no such codec).
///
/// # Safety
/// `name` is null or a C string.
unsafe fn create(factory: &str, name: *const c_char) -> *mut c_void {
    if name.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }
        .to_string_lossy()
        .into_owned();
    let made = with_env(|env| {
        let name = JObject::from(env.new_string(&name)?);
        let codec = env
            .call_static_method(
                MEDIA_CODEC,
                factory,
                "(Ljava/lang/String;)Landroid/media/MediaCodec;",
                &[JValue::Object(&name)],
            )?
            .l()?;
        let info = env.new_object("android/media/MediaCodec$BufferInfo", "()V", &[])?;
        Ok(Codec {
            codec: env.new_global_ref(codec)?,
            info: env.new_global_ref(info)?,
        })
    });
    made.map_or(ptr::null_mut(), |c| Box::into_raw(Box::new(c)).cast())
}

/// # Safety
/// `mime` is null or a C string.
unsafe extern "C" fn create_decoder(mime: *const c_char) -> *mut c_void {
    // SAFETY: per the contract.
    unsafe { create("createDecoderByType", mime) }
}

/// # Safety
/// `mime` is null or a C string.
unsafe extern "C" fn create_encoder(mime: *const c_char) -> *mut c_void {
    // SAFETY: per the contract.
    unsafe { create("createEncoderByType", mime) }
}

/// # Safety
/// `name` is null or a C string.
unsafe extern "C" fn create_by_name(name: *const c_char) -> *mut c_void {
    // SAFETY: per the contract.
    unsafe { create("createByCodecName", name) }
}

/// Calls `method` (no arguments, void) on the codec: `AMEDIA_OK` or an error status.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe fn call_void(c: *mut c_void, method: &str) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    with_env(|env| env.call_method(&c.codec, method, "()V", &[]).map(|_| ()))
        .map_or(ERROR_UNKNOWN, |()| OK)
}

/// Releases the Java codec, then the handle.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`, not used afterwards.
unsafe extern "C" fn codec_delete(c: *mut c_void) -> Status {
    if c.is_null() {
        return ERROR_INVALID_OBJECT;
    }
    // SAFETY: per the contract.
    unsafe { call_void(c, "release") };
    // SAFETY: per the contract; made by `create`.
    drop(unsafe { Box::from_raw(c.cast::<Codec>()) });
    OK
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`, `format` null or a live `AMediaFormat*`.
unsafe extern "C" fn configure(
    c: *mut c_void,
    format: *const c_void,
    window: *mut c_void,
    crypto: *mut c_void,
    flags: u32,
) -> Status {
    // SAFETY: per the contract.
    let (Some(c), Some(f)) = (unsafe { codec(c) }, unsafe {
        format::format(format.cast_mut())
    }) else {
        return ERROR_INVALID_PARAMETER;
    };
    if !window.is_null() || !crypto.is_null() {
        eprintln!("droiduin: AMediaCodec_configure: output windows and crypto are not supported");
        return ERROR_UNSUPPORTED;
    }
    with_env(|env| {
        let java = format::to_java(env, f)?;
        let null = JObject::null();
        env.call_method(
            &c.codec,
            "configure",
            "(Landroid/media/MediaFormat;Landroid/view/Surface;Landroid/media/MediaCrypto;I)V",
            &[
                JValue::Object(&java),
                JValue::Object(&null),
                JValue::Object(&null),
                JValue::Int(flags as i32),
            ],
        )
        .map(|_| ())
    })
    .map_or(ERROR_UNKNOWN, |()| OK)
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn start(c: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { call_void(c, "start") }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn stop(c: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { call_void(c, "stop") }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn flush(c: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { call_void(c, "flush") }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn dequeue_input(c: *mut c_void, timeout_us: i64) -> isize {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT as isize;
    };
    with_env(|env| {
        env.call_method(
            &c.codec,
            "dequeueInputBuffer",
            "(J)I",
            &[JValue::Long(timeout_us)],
        )?
        .i()
    })
    .map_or(ERROR_UNKNOWN as isize, |i| i as isize)
}

/// The address and capacity of the direct buffer `getter(index)` returns; null without one.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`; `size` null or writable.
unsafe fn buffer(c: *mut c_void, getter: &str, index: usize, size: *mut usize) -> *mut u8 {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ptr::null_mut();
    };
    let found = with_env(|env| {
        let buf = env
            .call_method(
                &c.codec,
                getter,
                "(I)Ljava/nio/ByteBuffer;",
                &[JValue::Int(index as i32)],
            )?
            .l()?;
        if buf.is_null() {
            return Ok(None);
        }
        let buf = JByteBuffer::from(buf);
        Ok(Some((
            env.get_direct_buffer_address(&buf)?,
            env.get_direct_buffer_capacity(&buf)?,
        )))
    })
    .flatten();
    let Some((address, capacity)) = found else {
        return ptr::null_mut();
    };
    if !size.is_null() {
        // SAFETY: per the contract.
        unsafe { *size = capacity };
    }
    address
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`; `size` null or writable.
unsafe extern "C" fn get_input_buffer(c: *mut c_void, index: usize, size: *mut usize) -> *mut u8 {
    // SAFETY: per the contract.
    unsafe { buffer(c, "getInputBuffer", index, size) }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`; `size` null or writable.
unsafe extern "C" fn get_output_buffer(c: *mut c_void, index: usize, size: *mut usize) -> *mut u8 {
    // SAFETY: per the contract.
    unsafe { buffer(c, "getOutputBuffer", index, size) }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn queue_input(
    c: *mut c_void,
    index: usize,
    offset: i64,
    size: usize,
    time_us: u64,
    flags: u32,
) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    with_env(|env| {
        env.call_method(
            &c.codec,
            "queueInputBuffer",
            "(IIIJI)V",
            &[
                JValue::Int(index as i32),
                JValue::Int(offset as i32),
                JValue::Int(size as i32),
                JValue::Long(time_us as i64),
                JValue::Int(flags as i32),
            ],
        )
        .map(|_| ())
    })
    .map_or(ERROR_UNKNOWN, |()| OK)
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`; `info` null or writable.
unsafe extern "C" fn dequeue_output(
    c: *mut c_void,
    info: *mut BufferInfo,
    timeout_us: i64,
) -> isize {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT as isize;
    };
    if info.is_null() {
        return ERROR_INVALID_PARAMETER as isize;
    }
    let got = with_env(|env| {
        let index = env
            .call_method(
                &c.codec,
                "dequeueOutputBuffer",
                "(Landroid/media/MediaCodec$BufferInfo;J)I",
                &[JValue::Object(&c.info), JValue::Long(timeout_us)],
            )?
            .i()?;
        let out = BufferInfo {
            offset: env.get_field(&c.info, "offset", "I")?.i()?,
            size: env.get_field(&c.info, "size", "I")?.i()?,
            presentation_time_us: env.get_field(&c.info, "presentationTimeUs", "J")?.j()?,
            flags: env.get_field(&c.info, "flags", "I")?.i()? as u32,
        };
        Ok((index, out))
    });
    match got {
        Some((index, out)) => {
            if index >= 0 {
                // SAFETY: per the contract.
                unsafe { *info = out };
            }
            index as isize
        }
        None => ERROR_UNKNOWN as isize,
    }
}

/// A new `AMediaFormat*` from the codec's output format; null when it has none yet.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn get_output_format(c: *mut c_void) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ptr::null_mut();
    };
    with_env(|env| {
        let java = env
            .call_method(
                &c.codec,
                "getOutputFormat",
                "()Landroid/media/MediaFormat;",
                &[],
            )?
            .l()?;
        format::from_java(env, &java)
    })
    .map_or(ptr::null_mut(), |f| Box::into_raw(Box::new(f)).cast())
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn release_output(c: *mut c_void, index: usize, render: bool) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    with_env(|env| {
        env.call_method(
            &c.codec,
            "releaseOutputBuffer",
            "(IZ)V",
            &[JValue::Int(index as i32), JValue::Bool(render.into())],
        )
        .map(|_| ())
    })
    .map_or(ERROR_UNKNOWN, |()| OK)
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn release_output_at(c: *mut c_void, index: usize, timestamp_ns: i64) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    with_env(|env| {
        env.call_method(
            &c.codec,
            "releaseOutputBuffer",
            "(IJ)V",
            &[JValue::Int(index as i32), JValue::Long(timestamp_ns)],
        )
        .map(|_| ())
    })
    .map_or(ERROR_UNKNOWN, |()| OK)
}
