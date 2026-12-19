//! `AMediaFormat_*`: a format is a typed key/value map in insertion order, kept natively;
//! the `AMEDIAFORMAT_KEY_*` data symbols point at the key strings. It turns into a Java
//! `MediaFormat` when a codec is configured and back for its output format (ints, longs,
//! floats, strings, byte buffers; sizes as longs, doubles as floats).
//!
//! Spec reference: NDK `media/NdkMediaFormat.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, CString, c_char, c_void},
    fmt::Write as _,
    ptr,
};

use jni::{
    JNIEnv,
    errors::Error,
    objects::{JObject, JObjectArray, JString, JValue},
};

use super::{ERROR_INVALID_OBJECT, ERROR_INVALID_PARAMETER, OK, Status};

/// Java `MediaFormat.TYPE_*`.
const TYPE_INTEGER: i32 = 1;
const TYPE_LONG: i32 = 2;
const TYPE_FLOAT: i32 = 3;
const TYPE_STRING: i32 = 4;
const TYPE_BYTE_BUFFER: i32 = 5;

const MEDIA_FORMAT: &str = "android/media/MediaFormat";

/// The `AMEDIAFORMAT_KEY_*` data symbols and their strings.
const KEYS: [(&[u8], &CStr); 44] = [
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
    (b"AMEDIAFORMAT_KEY_LATENCY", c"latency"),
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
    (b"AMEDIAFORMAT_KEY_SLICE_HEIGHT", c"slice-height"),
    (b"AMEDIAFORMAT_KEY_STRIDE", c"stride"),
    (b"AMEDIAFORMAT_KEY_TEMPORAL_LAYER_ID", c"temporal-layer-id"),
    (b"AMEDIAFORMAT_KEY_TEMPORAL_LAYERING", c"ts-schema"),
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
        _ => return None,
    })
}

#[derive(Clone, Debug, PartialEq)]
pub(super) enum Value {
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
pub(super) struct Format {
    entries: Vec<(CString, Value)>,
    text: CString,
}

impl Format {
    pub(super) fn get(&self, key: &CStr) -> Option<&Value> {
        self.entries
            .iter()
            .find(|(k, _)| k.as_c_str() == key)
            .map(|(_, v)| v)
    }

    pub(super) fn set(&mut self, key: &CStr, value: Value) {
        match self.entries.iter_mut().find(|(k, _)| k.as_c_str() == key) {
            Some(e) => e.1 = value,
            None => self.entries.push((key.to_owned(), value)),
        }
    }
}

/// # Safety
/// `f` is null or a live `AMediaFormat*`.
pub(super) unsafe fn format<'a>(f: *mut c_void) -> Option<&'a mut Format> {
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
pub(super) fn to_java<'a>(env: &mut JNIEnv<'a>, f: &Format) -> Result<JObject<'a>, Error> {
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

/// A `Bundle` of `f`'s entries, for `MediaCodec.setParameters`: each value under its own
/// type (sizes as longs, buffers as byte arrays), as `AMessage` parameters reach a codec.
pub(super) fn to_bundle<'a>(env: &mut JNIEnv<'a>, f: &Format) -> Result<JObject<'a>, Error> {
    let bundle = env.new_object("android/os/Bundle", "()V", &[])?;
    for (k, v) in &f.entries {
        let key = JObject::from(env.new_string(k.to_string_lossy())?);
        let key = JValue::Object(&key);
        let object;
        let (method, sig, value) = match v {
            Value::Int32(n) => ("putInt", "(Ljava/lang/String;I)V", JValue::Int(*n)),
            Value::Int64(n) => ("putLong", "(Ljava/lang/String;J)V", JValue::Long(*n)),
            Value::Size(n) => ("putLong", "(Ljava/lang/String;J)V", JValue::Long(*n as i64)),
            Value::Float(n) => ("putFloat", "(Ljava/lang/String;F)V", JValue::Float(*n)),
            Value::Double(n) => ("putDouble", "(Ljava/lang/String;D)V", JValue::Double(*n)),
            Value::Str(s) => {
                object = JObject::from(env.new_string(s.to_string_lossy())?);
                let sig = "(Ljava/lang/String;Ljava/lang/String;)V";
                ("putString", sig, JValue::Object(&object))
            }
            Value::Buffer(b) => {
                object = JObject::from(env.byte_array_from_slice(b)?);
                (
                    "putByteArray",
                    "(Ljava/lang/String;[B)V",
                    JValue::Object(&object),
                )
            }
        };
        env.call_method(&bundle, method, sig, &[key, value])?;
    }
    Ok(bundle)
}

/// A new format holding the entries of the Java `MediaFormat` `java`.
pub(super) fn from_java(env: &mut JNIEnv, java: &JObject) -> Result<Format, Error> {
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
