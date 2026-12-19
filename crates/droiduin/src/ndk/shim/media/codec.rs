//! `AMediaCodec_*` over the framework's `android.media.MediaCodec` through JNI:
//! - input and output buffers are the codec's direct `ByteBuffer`s: their address and
//!   capacity, valid until the buffer is queued or released, as on Android;
//! - output to a native window is not supported (`configure` with a window fails with
//!   `AMEDIA_ERROR_UNSUPPORTED`), nor is crypto;
//! - async callbacks (`setAsyncNotifyCallback`) come from `droiduin.ndk.NativeCodecCallback`,
//!   the Java codec's callback, on a thread of the codec's own (as the NDK's codec looper);
//! - an encoder's input surface is the Java codec's, as an `ANativeWindow`.
//! - parameters (`setParameters`) reach the Java codec as a `Bundle` of the format's entries.
//!
//! Every call runs inside its own JNI local frame, so decode loops on the app's native
//! threads (attached once, permanently) do not pile up local references.
//!
//! Spec reference: NDK `media/NdkMediaCodec.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    ptr,
    sync::Mutex,
};

use jni::{
    JNIEnv, NativeMethod,
    errors::Error,
    objects::{GlobalRef, JByteBuffer, JClass, JObject, JString, JValue},
    sys::{jint, jlong},
};

use super::super::{android::VM, window};
use super::{
    ERROR_INVALID_OBJECT, ERROR_INVALID_PARAMETER, ERROR_UNKNOWN, ERROR_UNSUPPORTED, OK, Status,
    format,
};

const MEDIA_CODEC: &str = "android/media/MediaCodec";
const NATIVE_CALLBACK: &str = "droiduin/ndk/NativeCodecCallback";

/// `AMEDIACODEC_ERROR_INSUFFICIENT_RESOURCE`, `AMEDIACODEC_ERROR_RECLAIMED`: as Java's codes.
const ERROR_INSUFFICIENT_RESOURCE: i32 = 1100;
const ERROR_RECLAIMED: i32 = 1101;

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
        b"AMediaCodec_getInputFormat" => get_input_format as *const () as usize,
        b"AMediaCodec_getBufferFormat" => get_buffer_format as *const () as usize,
        b"AMediaCodec_setParameters" => set_parameters as *const () as usize,
        b"AMediaCodec_releaseOutputBuffer" => release_output as *const () as usize,
        b"AMediaCodec_releaseOutputBufferAtTime" => release_output_at as *const () as usize,
        b"AMediaCodec_getName" => get_name as *const () as usize,
        b"AMediaCodec_releaseName" => release_name as *const () as usize,
        b"AMediaCodec_signalEndOfInputStream" => signal_eos as *const () as usize,
        b"AMediaCodec_createInputSurface" => create_input_surface as *const () as usize,
        b"AMediaCodec_setAsyncNotifyCallback" => set_async_callback as *const () as usize,
        _ => return None,
    })
}

/// Binds `NativeCodecCallback`'s natives.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    env.register_native_methods(
        NATIVE_CALLBACK,
        &[
            NativeMethod {
                name: "nInput".into(),
                sig: "(JI)V".into(),
                fn_ptr: on_input as *mut c_void,
            },
            NativeMethod {
                name: "nOutput".into(),
                sig: "(JIIIJI)V".into(),
                fn_ptr: on_output as *mut c_void,
            },
            NativeMethod {
                name: "nFormat".into(),
                sig: "(JLandroid/media/MediaFormat;)V".into(),
                fn_ptr: on_format as *mut c_void,
            },
            NativeMethod {
                name: "nError".into(),
                sig: "(JIILjava/lang/String;)V".into(),
                fn_ptr: on_error as *mut c_void,
            },
        ],
    )
}

/// An `AMediaCodec*`: the Java codec and a reused `MediaCodec.BufferInfo`, and the async
/// callbacks once set.
struct Codec {
    codec: GlobalRef,
    info: GlobalRef,
    callback: Mutex<Option<Async>>,
}

/// `AMediaCodecOnAsyncNotifyCallback`.
#[repr(C)]
#[derive(Clone, Copy)]
struct AsyncCallbacks {
    on_input: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, i32)>,
    on_output: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, i32, *mut BufferInfo)>,
    on_format: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, *mut c_void)>,
    on_error: Option<unsafe extern "C" fn(*mut c_void, *mut c_void, Status, i32, *const c_char)>,
}

/// The app's callbacks and their user data, and the Java callback forwarding to them.
struct Async {
    callbacks: AsyncCallbacks,
    data: usize,
    java: GlobalRef,
}

/// `AMediaCodecBufferInfo`.
#[repr(C)]
pub(super) struct BufferInfo {
    pub(super) offset: i32,
    pub(super) size: i32,
    pub(super) presentation_time_us: i64,
    pub(super) flags: u32,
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
            callback: Mutex::new(None),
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
    let codec = unsafe { Box::from_raw(c.cast::<Codec>()) };
    // No callback runs once this returns (one in progress on another thread finishes first).
    if let Some(a) = codec
        .callback
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .take()
    {
        with_env(|env| env.call_method(&a.java, "detach", "()V", &[]).map(|_| ()));
    }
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
        eprintln!("W/droiduin: AMediaCodec_configure: output windows and crypto are not supported");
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

/// A new `AMediaFormat*` from the codec's input format; null before it is configured.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn get_input_format(c: *mut c_void) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ptr::null_mut();
    };
    with_env(|env| {
        let java = env
            .call_method(
                &c.codec,
                "getInputFormat",
                "()Landroid/media/MediaFormat;",
                &[],
            )?
            .l()?;
        format::from_java(env, &java)
    })
    .map_or(ptr::null_mut(), |f| Box::into_raw(Box::new(f)).cast())
}

/// `AMediaCodec_getBufferFormat(codec, index)`: a new `AMediaFormat*` of output buffer
/// `index` (`MediaCodec.getOutputFormat(int)`); null when there is none.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn get_buffer_format(c: *mut c_void, index: usize) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ptr::null_mut();
    };
    with_env(|env| {
        let java = env
            .call_method(
                &c.codec,
                "getOutputFormat",
                "(I)Landroid/media/MediaFormat;",
                &[JValue::Int(index as i32)],
            )?
            .l()?;
        format::from_java(env, &java)
    })
    .map_or(ptr::null_mut(), |f| Box::into_raw(Box::new(f)).cast())
}

/// `AMediaCodec_setParameters(codec, params)`: `MediaCodec.setParameters` with the format's
/// entries.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`; `params` null or a live `AMediaFormat*`.
unsafe extern "C" fn set_parameters(c: *mut c_void, params: *const c_void) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    // SAFETY: per the contract.
    let Some(f) = (unsafe { format::format(params.cast_mut()) }) else {
        return ERROR_INVALID_PARAMETER;
    };
    with_env(|env| {
        let bundle = format::to_bundle(env, f)?;
        env.call_method(
            &c.codec,
            "setParameters",
            "(Landroid/os/Bundle;)V",
            &[JValue::Object(&bundle)],
        )
        .map(|_| ())
    })
    .map_or(ERROR_UNKNOWN, |()| OK)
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

/// The codec's name in `*out`, a C string for [`release_name`].
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`; `out` null or writable.
unsafe extern "C" fn get_name(c: *mut c_void, out: *mut *mut c_char) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    if out.is_null() {
        return ERROR_INVALID_PARAMETER;
    }
    let name = with_env(|env| {
        let s = env
            .call_method(&c.codec, "getName", "()Ljava/lang/String;", &[])?
            .l()?;
        Ok(String::from(env.get_string(&JString::from(s))?))
    });
    let Some(name) = name.and_then(|n| CString::new(n).ok()) else {
        return ERROR_UNKNOWN;
    };
    // SAFETY: per the contract.
    unsafe { *out = name.into_raw() };
    OK
}

/// # Safety
/// `name` is null or from [`get_name`], not used afterwards.
unsafe extern "C" fn release_name(_c: *mut c_void, name: *mut c_char) {
    if !name.is_null() {
        // SAFETY: per the contract; made by `CString::into_raw`.
        drop(unsafe { CString::from_raw(name) });
    }
}

/// # Safety
/// `c` is null or a live `AMediaCodec*`.
unsafe extern "C" fn signal_eos(c: *mut c_void) -> Status {
    // SAFETY: per the contract.
    unsafe { call_void(c, "signalEndOfInputStream") }
}

/// The encoder's input surface as a new `ANativeWindow*` in `*out` (the caller releases it).
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`; `out` null or writable.
unsafe extern "C" fn create_input_surface(c: *mut c_void, out: *mut *mut c_void) -> Status {
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    if out.is_null() {
        return ERROR_INVALID_PARAMETER;
    }
    let made = with_env(|env| {
        let surface = env
            .call_method(
                &c.codec,
                "createInputSurface",
                "()Landroid/view/Surface;",
                &[],
            )?
            .l()?;
        // SAFETY: the JNI environment of this thread and a live local reference.
        Ok(unsafe { window::from_surface(env.get_raw(), surface.as_raw()) })
    });
    match made {
        Some(w) if !w.is_null() => {
            // SAFETY: per the contract.
            unsafe { *out = w };
            OK
        }
        _ => ERROR_UNKNOWN,
    }
}

/// Puts the codec in async mode: `callbacks` with `data` from a thread of the codec's own.
///
/// # Safety
/// `c` is null or a live `AMediaCodec*`; the callbacks are null or valid functions.
unsafe extern "C" fn set_async_callback(
    c: *mut c_void,
    callbacks: AsyncCallbacks,
    data: *mut c_void,
) -> Status {
    let handle = c as jlong;
    // SAFETY: per the contract.
    let Some(c) = (unsafe { codec(c) }) else {
        return ERROR_INVALID_OBJECT;
    };
    let mut slot = c.callback.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(a) = slot.as_mut() {
        a.callbacks = callbacks;
        a.data = data as usize;
        return OK;
    }
    let java = with_env(|env| {
        let cb = env
            .call_static_method(
                NATIVE_CALLBACK,
                "attach",
                "(Landroid/media/MediaCodec;J)Ldroiduin/ndk/NativeCodecCallback;",
                &[JValue::Object(c.codec.as_obj()), JValue::Long(handle)],
            )?
            .l()?;
        env.new_global_ref(cb)
    });
    let Some(java) = java else {
        return ERROR_UNKNOWN;
    };
    *slot = Some(Async {
        callbacks,
        data: data as usize,
        java,
    });
    OK
}

/// The app's callbacks and user data for the codec `handle`, if set.
fn callbacks(handle: jlong) -> Option<(*mut c_void, AsyncCallbacks, *mut c_void)> {
    let c = handle as *mut c_void;
    // SAFETY: `NativeCodecCallback` passes the handle of a live codec: `codec_delete` detaches
    // it, waiting for a callback in progress, before freeing the codec.
    let codec = unsafe { codec(c) }?;
    let slot = codec.callback.lock().unwrap_or_else(|e| e.into_inner());
    slot.as_ref()
        .map(|a| (c, a.callbacks, a.data as *mut c_void))
}

extern "system" fn on_input(_env: JNIEnv, _class: JClass, handle: jlong, index: jint) {
    if let Some((c, cb, data)) = callbacks(handle)
        && let Some(f) = cb.on_input
    {
        // SAFETY: the app's callback, with the arguments the NDK passes.
        unsafe { f(c, data, index) };
    }
}

extern "system" fn on_output(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    index: jint,
    offset: jint,
    size: jint,
    time_us: jlong,
    flags: jint,
) {
    if let Some((c, cb, data)) = callbacks(handle)
        && let Some(f) = cb.on_output
    {
        let mut info = BufferInfo {
            offset,
            size,
            presentation_time_us: time_us,
            flags: flags as u32,
        };
        // SAFETY: the app's callback, with the arguments the NDK passes.
        unsafe { f(c, data, index, &mut info) };
    }
}

/// The new format goes to the app, which owns it (as `NdkMediaCodec.cpp` passes it).
extern "system" fn on_format(mut env: JNIEnv, _class: JClass, handle: jlong, java: JObject) {
    let Some((c, cb, data)) = callbacks(handle) else {
        return;
    };
    let Some(f) = cb.on_format else {
        return;
    };
    match format::from_java(&mut env, &java) {
        Ok(format) => {
            let format = Box::into_raw(Box::new(format)).cast();
            // SAFETY: the app's callback, with the arguments the NDK passes.
            unsafe { f(c, data, format) };
        }
        Err(_) => log_exception(&mut env),
    }
}

extern "system" fn on_error(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    error: jint,
    action: jint,
    detail: JString,
) {
    let Some((c, cb, data)) = callbacks(handle) else {
        return;
    };
    let Some(f) = cb.on_error else {
        return;
    };
    let status = match error {
        ERROR_INSUFFICIENT_RESOURCE | ERROR_RECLAIMED => error,
        _ => ERROR_UNKNOWN,
    };
    let detail = env
        .get_string(&detail)
        .ok()
        .and_then(|d| CString::new(String::from(d)).ok())
        .unwrap_or_default();
    // SAFETY: the app's callback, with the arguments the NDK passes.
    unsafe { f(c, data, status, action, detail.as_ptr()) };
}
