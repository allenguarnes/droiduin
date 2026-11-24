//! libmediandk's codec half: `AMediaFormat_*` (a typed key/value map, kept natively) and
//! `AMediaCodec_*` over the framework's `android.media.MediaCodec` through JNI (FFmpeg
//! codecs; the same codecs, buffers and states as from Java):
//! - a format turns into a Java `MediaFormat` at `configure` and back at
//!   `getOutputFormat` (ints, longs, floats, strings, byte buffers; sizes as longs,
//!   doubles as floats, rectangles not carried);
//! - input and output buffers are the codec's direct `ByteBuffer`s: their address and
//!   capacity, valid until the buffer is queued or released, as on Android;
//! - output to a native window is not supported (`configure` with a window fails with
//!   `AMEDIA_ERROR_UNSUPPORTED`), nor are crypto, async callbacks and the extractor/muxer.
//!
//! Every call runs inside its own JNI local frame, so decode loops on the app's native
//! threads (attached once, permanently) do not pile up local references.
//!
//! Spec reference: NDK `media/NdkMediaFormat.h`, `media/NdkMediaCodec.h`,
//! `media/NdkMediaError.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    fmt::Write as _,
    ptr,
};

use jni::{
    JNIEnv,
    errors::Error,
    objects::{GlobalRef, JByteBuffer, JObject, JObjectArray, JString, JValue},
};

use super::android::VM;

type Status = i32;
const OK: Status = 0;
const ERROR_UNKNOWN: Status = -10000;
const ERROR_UNSUPPORTED: Status = -10002;
const ERROR_INVALID_OBJECT: Status = -10003;
const ERROR_INVALID_PARAMETER: Status = -10004;

/// Java `MediaFormat.TYPE_*`.
const TYPE_INTEGER: i32 = 1;
const TYPE_LONG: i32 = 2;
const TYPE_FLOAT: i32 = 3;
const TYPE_STRING: i32 = 4;
const TYPE_BYTE_BUFFER: i32 = 5;

const MEDIA_CODEC: &str = "android/media/MediaCodec";
const MEDIA_FORMAT: &str = "android/media/MediaFormat";

/// The `AMEDIAFORMAT_KEY_*` data symbols and their strings.
const KEYS: [(&[u8], &CStr); 40] = [
    (b"AMEDIAFORMAT_KEY_AAC_PROFILE", c"aac-profile"),
    (b"AMEDIAFORMAT_KEY_BIT_RATE", c"bitrate"),
    (b"AMEDIAFORMAT_KEY_BITRATE_MODE", c"bitrate-mode"),
    (b"AMEDIAFORMAT_KEY_CHANNEL_COUNT", c"channel-count"),
    (b"AMEDIAFORMAT_KEY_CHANNEL_MASK", c"channel-mask"),
    (b"AMEDIAFORMAT_KEY_COLOR_FORMAT", c"color-format"),
    (b"AMEDIAFORMAT_KEY_COLOR_RANGE", c"color-range"),
    (b"AMEDIAFORMAT_KEY_COLOR_STANDARD", c"color-standard"),
    (b"AMEDIAFORMAT_KEY_COLOR_TRANSFER", c"color-transfer"),
    (b"AMEDIAFORMAT_KEY_COMPLEXITY", c"complexity"),
    (b"AMEDIAFORMAT_KEY_CSD", c"csd"),
    (b"AMEDIAFORMAT_KEY_CSD_0", c"csd-0"),
    (b"AMEDIAFORMAT_KEY_CSD_1", c"csd-1"),
    (b"AMEDIAFORMAT_KEY_CSD_2", c"csd-2"),
    (b"AMEDIAFORMAT_KEY_DISPLAY_HEIGHT", c"display-height"),
    (b"AMEDIAFORMAT_KEY_DISPLAY_WIDTH", c"display-width"),
    (b"AMEDIAFORMAT_KEY_DURATION", c"durationUs"),
    (b"AMEDIAFORMAT_KEY_ENCODER_DELAY", c"encoder-delay"),
    (b"AMEDIAFORMAT_KEY_ENCODER_PADDING", c"encoder-padding"),
    (
        b"AMEDIAFORMAT_KEY_FLAC_COMPRESSION_LEVEL",
        c"flac-compression-level",
    ),
    (b"AMEDIAFORMAT_KEY_FRAME_RATE", c"frame-rate"),
    (b"AMEDIAFORMAT_KEY_HEIGHT", c"height"),
    (b"AMEDIAFORMAT_KEY_I_FRAME_INTERVAL", c"i-frame-interval"),
    (b"AMEDIAFORMAT_KEY_IS_ADTS", c"is-adts"),
    (b"AMEDIAFORMAT_KEY_IS_SYNC_FRAME", c"is-sync-frame"),
    (b"AMEDIAFORMAT_KEY_LANGUAGE", c"language"),
    (b"AMEDIAFORMAT_KEY_LEVEL", c"level"),
    (b"AMEDIAFORMAT_KEY_LOW_LATENCY", c"low-latency"),
    (b"AMEDIAFORMAT_KEY_MAX_HEIGHT", c"max-height"),
    (b"AMEDIAFORMAT_KEY_MAX_INPUT_SIZE", c"max-input-size"),
    (b"AMEDIAFORMAT_KEY_MAX_WIDTH", c"max-width"),
    (b"AMEDIAFORMAT_KEY_MIME", c"mime"),
    (b"AMEDIAFORMAT_KEY_OPERATING_RATE", c"operating-rate"),
    (b"AMEDIAFORMAT_KEY_PCM_ENCODING", c"pcm-encoding"),
    (b"AMEDIAFORMAT_KEY_PRIORITY", c"priority"),
    (b"AMEDIAFORMAT_KEY_PROFILE", c"profile"),
    (b"AMEDIAFORMAT_KEY_ROTATION", c"rotation-degrees"),
    (b"AMEDIAFORMAT_KEY_SAMPLE_RATE", c"sample-rate"),
    (b"AMEDIAFORMAT_KEY_STRIDE", c"stride"),
    (b"AMEDIAFORMAT_KEY_WIDTH", c"width"),
];

/// A data symbol holding a pointer to a key string.
#[repr(transparent)]
struct Key(*const c_char);

// SAFETY: immutable pointers to immutable string literals.
unsafe impl Sync for Key {}

static KEY_PTRS: [Key; KEYS.len()] = {
    let mut a = [const { Key(ptr::null()) }; KEYS.len()];
    let mut i = 0;
    while i < a.len() {
        a[i] = Key(KEYS[i].1.as_ptr());
        i += 1;
    }
    a
};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if name.starts_with(b"AMEDIAFORMAT_KEY_") {
        let i = KEYS.iter().position(|(n, _)| *n == name)?;
        return Some(ptr::from_ref(&KEY_PTRS[i]) as usize);
    }
    Some(match name {
        b"AMediaFormat_new" => format_new as *const () as usize,
        b"AMediaFormat_delete" => format_delete as *const () as usize,
        b"AMediaFormat_clear" => format_clear as *const () as usize,
        b"AMediaFormat_copy" => format_copy as *const () as usize,
        b"AMediaFormat_toString" => format_to_string as *const () as usize,
        b"AMediaFormat_getInt32" => get_int32 as *const () as usize,
        b"AMediaFormat_getInt64" => get_int64 as *const () as usize,
        b"AMediaFormat_getFloat" => get_float as *const () as usize,
        b"AMediaFormat_getDouble" => get_double as *const () as usize,
        b"AMediaFormat_getSize" => get_size as *const () as usize,
        b"AMediaFormat_getString" => get_string as *const () as usize,
        b"AMediaFormat_getBuffer" => get_buffer as *const () as usize,
        b"AMediaFormat_setInt32" => set_int32 as *const () as usize,
        b"AMediaFormat_setInt64" => set_int64 as *const () as usize,
        b"AMediaFormat_setFloat" => set_float as *const () as usize,
        b"AMediaFormat_setDouble" => set_double as *const () as usize,
        b"AMediaFormat_setSize" => set_size as *const () as usize,
        b"AMediaFormat_setString" => set_string as *const () as usize,
        b"AMediaFormat_setBuffer" => set_buffer as *const () as usize,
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

// ---- AMediaFormat ----

#[derive(Clone, Debug, PartialEq)]
enum Value {
    Int32(i32),
    Int64(i64),
    Float(f32),
    Double(f64),
    Size(usize),
    Str(CString),
    Buffer(Vec<u8>),
}

/// An `AMediaFormat*`: entries in insertion order, and the last `toString`.
#[derive(Default)]
struct Format {
    entries: Vec<(CString, Value)>,
    text: CString,
}

impl Format {
    fn get(&self, key: &CStr) -> Option<&Value> {
        self.entries
            .iter()
            .find(|(k, _)| k.as_c_str() == key)
            .map(|(_, v)| v)
    }

    fn set(&mut self, key: &CStr, value: Value) {
        match self.entries.iter_mut().find(|(k, _)| k.as_c_str() == key) {
            Some(e) => e.1 = value,
            None => self.entries.push((key.to_owned(), value)),
        }
    }
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`.
unsafe fn format<'a>(f: *mut c_void) -> Option<&'a mut Format> {
    // SAFETY: per the contract.
    unsafe { f.cast::<Format>().as_mut() }
}

extern "C" fn format_new() -> *mut c_void {
    Box::into_raw(Box::<Format>::default()).cast()
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`, not used afterwards.
unsafe extern "C" fn format_delete(f: *mut c_void) -> Status {
    if f.is_null() {
        return ERROR_INVALID_OBJECT;
    }
    // SAFETY: per the contract; made by `format_new` or `from_java`.
    drop(unsafe { Box::from_raw(f.cast::<Format>()) });
    OK
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`.
unsafe extern "C" fn format_clear(f: *mut c_void) {
    // SAFETY: per the contract.
    if let Some(f) = unsafe { format(f) } {
        f.entries.clear();
    }
}

/// # Safety
/// `to` and `from` are null or live `AMediaFormat*`s.
unsafe extern "C" fn format_copy(to: *mut c_void, from: *mut c_void) -> Status {
    // SAFETY: per the contract.
    let entries = match unsafe { format(from) } {
        Some(from) => from.entries.clone(),
        None => return ERROR_INVALID_PARAMETER,
    };
    // SAFETY: per the contract.
    match unsafe { format(to) } {
        Some(to) => {
            to.entries = entries;
            OK
        }
        None => ERROR_INVALID_PARAMETER,
    }
}

/// `key: type(value), ...`, as Android's `AMessage` prints a format; owned by the format.
///
/// # Safety
/// `f` is null or a live `AMediaFormat*`.
unsafe extern "C" fn format_to_string(f: *mut c_void) -> *const c_char {
    // SAFETY: per the contract.
    let Some(f) = (unsafe { format(f) }) else {
        return ptr::null();
    };
    let mut s = String::new();
    for (i, (k, v)) in f.entries.iter().enumerate() {
        if i > 0 {
            s.push_str(", ");
        }
        let k = k.to_string_lossy();
        let _ = match v {
            Value::Int32(n) => write!(s, "{k}: int32({n})"),
            Value::Int64(n) => write!(s, "{k}: int64({n})"),
            Value::Float(n) => write!(s, "{k}: float({n})"),
            Value::Double(n) => write!(s, "{k}: double({n})"),
            Value::Size(n) => write!(s, "{k}: size_t({n})"),
            Value::Str(t) => write!(s, "{k}: string({})", t.to_string_lossy()),
            Value::Buffer(b) => write!(s, "{k}: data({} bytes)", b.len()),
        };
    }
    f.text = CString::new(s).unwrap_or_default();
    f.text.as_ptr()
}

/// The entry of `key` in `f`, for the getters.
///
/// # Safety
/// `f` is null or a live `AMediaFormat*`; `key` null or a C string.
unsafe fn entry<'a>(f: *mut c_void, key: *const c_char) -> Option<&'a Value> {
    if key.is_null() {
        return None;
    }
    // SAFETY: per the contract.
    let (f, key) = (unsafe { format(f) }?, unsafe { CStr::from_ptr(key) });
    f.get(key)
}

macro_rules! getter {
    ($name:ident, $variant:ident, $ty:ty) => {
        /// # Safety
        /// `f` is null or a live `AMediaFormat*`, `key` a C string, `out` writable.
        unsafe extern "C" fn $name(f: *mut c_void, key: *const c_char, out: *mut $ty) -> bool {
            // SAFETY: per the contract.
            match unsafe { entry(f, key) } {
                Some(Value::$variant(v)) if !out.is_null() => {
                    // SAFETY: per the contract.
                    unsafe { *out = *v };
                    true
                }
                _ => false,
            }
        }
    };
}

getter!(get_int32, Int32, i32);
getter!(get_int64, Int64, i64);
getter!(get_float, Float, f32);
getter!(get_double, Double, f64);
getter!(get_size, Size, usize);

/// # Safety
/// `f` is null or a live `AMediaFormat*`, `key` a C string, `out` writable.
unsafe extern "C" fn get_string(
    f: *mut c_void,
    key: *const c_char,
    out: *mut *const c_char,
) -> bool {
    // SAFETY: per the contract.
    match unsafe { entry(f, key) } {
        Some(Value::Str(s)) if !out.is_null() => {
            // SAFETY: per the contract; the string lives as long as the entry.
            unsafe { *out = s.as_ptr() };
            true
        }
        _ => false,
    }
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`, `key` a C string, `data` and `size` writable.
unsafe extern "C" fn get_buffer(
    f: *mut c_void,
    key: *const c_char,
    data: *mut *mut c_void,
    size: *mut usize,
) -> bool {
    // SAFETY: per the contract.
    match unsafe { entry(f, key) } {
        Some(Value::Buffer(b)) if !data.is_null() && !size.is_null() => {
            // SAFETY: per the contract; the bytes live as long as the entry.
            unsafe {
                *data = b.as_ptr().cast_mut().cast();
                *size = b.len();
            }
            true
        }
        _ => false,
    }
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`; `key` null or a C string.
unsafe fn set(f: *mut c_void, key: *const c_char, value: Value) {
    if key.is_null() {
        return;
    }
    // SAFETY: per the contract.
    if let Some(f) = unsafe { format(f) } {
        // SAFETY: per the contract.
        f.set(unsafe { CStr::from_ptr(key) }, value);
    }
}

macro_rules! setter {
    ($name:ident, $variant:ident, $ty:ty) => {
        /// # Safety
        /// `f` is null or a live `AMediaFormat*`; `key` null or a C string.
        unsafe extern "C" fn $name(f: *mut c_void, key: *const c_char, value: $ty) {
            // SAFETY: per the contract.
            unsafe { set(f, key, Value::$variant(value)) }
        }
    };
}

setter!(set_int32, Int32, i32);
setter!(set_int64, Int64, i64);
setter!(set_float, Float, f32);
setter!(set_double, Double, f64);
setter!(set_size, Size, usize);

/// # Safety
/// `f` is null or a live `AMediaFormat*`; `key` and `value` null or C strings.
unsafe extern "C" fn set_string(f: *mut c_void, key: *const c_char, value: *const c_char) {
    if value.is_null() {
        return;
    }
    // SAFETY: per the contract.
    let value = unsafe { CStr::from_ptr(value) }.to_owned();
    // SAFETY: per the contract.
    unsafe { set(f, key, Value::Str(value)) }
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`; `key` null or a C string; `data` null or
/// `size` readable bytes.
unsafe extern "C" fn set_buffer(
    f: *mut c_void,
    key: *const c_char,
    data: *const c_void,
    size: usize,
) {
    let bytes = if data.is_null() || size == 0 {
        Vec::new()
    } else {
        // SAFETY: per the contract.
        unsafe { std::slice::from_raw_parts(data.cast::<u8>(), size) }.to_vec()
    };
    // SAFETY: per the contract.
    unsafe { set(f, key, Value::Buffer(bytes)) }
}

/// The Java `MediaFormat` for `f`.
fn to_java<'a>(env: &mut JNIEnv<'a>, f: &Format) -> Result<JObject<'a>, Error> {
    let java = env.new_object(MEDIA_FORMAT, "()V", &[])?;
    for (k, v) in &f.entries {
        let key = JObject::from(env.new_string(k.to_string_lossy())?);
        let key = JValue::Object(&key);
        match v {
            Value::Int32(n) => {
                env.call_method(
                    &java,
                    "setInteger",
                    "(Ljava/lang/String;I)V",
                    &[key, JValue::Int(*n)],
                )?;
            }
            Value::Int64(n) => {
                env.call_method(
                    &java,
                    "setLong",
                    "(Ljava/lang/String;J)V",
                    &[key, JValue::Long(*n)],
                )?;
            }
            Value::Size(n) => {
                let n = *n as i64;
                env.call_method(
                    &java,
                    "setLong",
                    "(Ljava/lang/String;J)V",
                    &[key, JValue::Long(n)],
                )?;
            }
            Value::Float(n) => {
                env.call_method(
                    &java,
                    "setFloat",
                    "(Ljava/lang/String;F)V",
                    &[key, JValue::Float(*n)],
                )?;
            }
            Value::Double(n) => {
                let n = *n as f32;
                env.call_method(
                    &java,
                    "setFloat",
                    "(Ljava/lang/String;F)V",
                    &[key, JValue::Float(n)],
                )?;
            }
            Value::Str(s) => {
                let s = JObject::from(env.new_string(s.to_string_lossy())?);
                env.call_method(
                    &java,
                    "setString",
                    "(Ljava/lang/String;Ljava/lang/String;)V",
                    &[key, JValue::Object(&s)],
                )?;
            }
            Value::Buffer(b) => {
                let bytes = JObject::from(env.byte_array_from_slice(b)?);
                let buf = env
                    .call_static_method(
                        "java/nio/ByteBuffer",
                        "wrap",
                        "([B)Ljava/nio/ByteBuffer;",
                        &[JValue::Object(&bytes)],
                    )?
                    .l()?;
                env.call_method(
                    &java,
                    "setByteBuffer",
                    "(Ljava/lang/String;Ljava/nio/ByteBuffer;)V",
                    &[key, JValue::Object(&buf)],
                )?;
            }
        }
    }
    Ok(java)
}

/// A new format holding the entries of the Java `MediaFormat` `java`.
fn from_java(env: &mut JNIEnv, java: &JObject) -> Result<Format, Error> {
    let keys = env
        .call_method(java, "getKeys", "()Ljava/util/Set;", &[])?
        .l()?;
    let keys = JObjectArray::from(
        env.call_method(&keys, "toArray", "()[Ljava/lang/Object;", &[])?
            .l()?,
    );
    let mut f = Format::default();
    for i in 0..env.get_array_length(&keys)? {
        let key = JString::from(env.get_object_array_element(&keys, i)?);
        let name: String = env.get_string(&key)?.into();
        let Ok(name) = CString::new(name) else {
            continue;
        };
        let k = JValue::Object(&key);
        let ty = env
            .call_method(java, "getValueTypeForKey", "(Ljava/lang/String;)I", &[k])?
            .i()?;
        let value = match ty {
            TYPE_INTEGER => Value::Int32(
                env.call_method(java, "getInteger", "(Ljava/lang/String;)I", &[k])?
                    .i()?,
            ),
            TYPE_LONG => Value::Int64(
                env.call_method(java, "getLong", "(Ljava/lang/String;)J", &[k])?
                    .j()?,
            ),
            TYPE_FLOAT => Value::Float(
                env.call_method(java, "getFloat", "(Ljava/lang/String;)F", &[k])?
                    .f()?,
            ),
            TYPE_STRING => {
                let s = env
                    .call_method(
                        java,
                        "getString",
                        "(Ljava/lang/String;)Ljava/lang/String;",
                        &[k],
                    )?
                    .l()?;
                let s: String = env.get_string(&JString::from(s))?.into();
                Value::Str(CString::new(s).unwrap_or_default())
            }
            TYPE_BYTE_BUFFER => {
                let buf = env
                    .call_method(
                        java,
                        "getByteBuffer",
                        "(Ljava/lang/String;)Ljava/nio/ByteBuffer;",
                        &[k],
                    )?
                    .l()?;
                let dup = env
                    .call_method(&buf, "duplicate", "()Ljava/nio/ByteBuffer;", &[])?
                    .l()?;
                let n = env.call_method(&dup, "remaining", "()I", &[])?.i()?;
                let bytes = env.new_byte_array(n)?;
                env.call_method(
                    &dup,
                    "get",
                    "([B)Ljava/nio/ByteBuffer;",
                    &[JValue::Object(&bytes)],
                )?;
                Value::Buffer(env.convert_byte_array(&bytes)?)
            }
            _ => continue,
        };
        f.entries.push((name, value));
    }
    Ok(f)
}

// ---- AMediaCodec ----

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
        self::format(format.cast_mut())
    }) else {
        return ERROR_INVALID_PARAMETER;
    };
    if !window.is_null() || !crypto.is_null() {
        eprintln!("droiduin: AMediaCodec_configure: output windows and crypto are not supported");
        return ERROR_UNSUPPORTED;
    }
    with_env(|env| {
        let java = to_java(env, f)?;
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
        from_java(env, &java)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_round_trips_typed_values() {
        let f = format_new();
        // SAFETY: a live format and C strings.
        unsafe {
            set_string(f, c"mime".as_ptr(), c"audio/raw".as_ptr());
            set_int32(f, c"sample-rate".as_ptr(), 44100);
            set_int32(f, c"sample-rate".as_ptr(), 48000);
            set_buffer(f, c"csd-0".as_ptr(), [1u8, 2, 3].as_ptr().cast(), 3);
            let mut n = 0;
            assert!(get_int32(f, c"sample-rate".as_ptr(), &mut n));
            assert_eq!(n, 48000);
            let mut l = 0i64;
            assert!(
                !get_int64(f, c"sample-rate".as_ptr(), &mut l),
                "types are strict"
            );
            let (mut data, mut size) = (ptr::null_mut(), 0);
            assert!(get_buffer(f, c"csd-0".as_ptr(), &mut data, &mut size));
            assert_eq!(
                std::slice::from_raw_parts(data.cast::<u8>(), size),
                [1, 2, 3]
            );
            let text = CStr::from_ptr(format_to_string(f)).to_str().unwrap();
            assert_eq!(
                text,
                "mime: string(audio/raw), sample-rate: int32(48000), csd-0: data(3 bytes)"
            );
            let copy = format_new();
            assert_eq!(format_copy(copy, f), OK);
            let mut s = ptr::null();
            assert!(get_string(copy, c"mime".as_ptr(), &mut s));
            assert_eq!(CStr::from_ptr(s), c"audio/raw");
            assert_eq!(format_delete(copy), OK);
            assert_eq!(format_delete(f), OK);
        }
    }

    #[test]
    fn key_symbols_point_at_their_strings() {
        let at = lookup(b"AMEDIAFORMAT_KEY_MIME").unwrap() as *const *const c_char;
        // SAFETY: a data symbol holding a string literal's address.
        assert_eq!(unsafe { CStr::from_ptr(*at) }, c"mime");
        assert!(lookup(b"AMEDIAFORMAT_KEY_NOPE").is_none());
    }
}
