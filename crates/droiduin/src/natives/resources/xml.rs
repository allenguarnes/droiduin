//! Natives of `android.content.res.XmlBlock.Parser`: an AXML pull parser that
//! lives in Rust while Java holds its address. Strings cross as pool indices;
//! Java decodes each index once per document (`nativeGetString`) into an array of
//! `nativeGetStringCount` entries its parsers share, as AOSP's `StringBlock` does. Event and error codes follow AOSP
//! `core/jni/android_util_XmlBlock.cpp`.

use std::ffi::c_void;
use std::ptr;
use std::sync::Arc;

use apk::{Event, Value, XmlParser};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::{JNIEnv, NativeMethod};

use super::{new_string, style::XmlAttrs};

/// `XmlPullParser` event codes.
const START_DOCUMENT: jint = 0;
const END_DOCUMENT: jint = 1;
const START_TAG: jint = 2;
const END_TAG: jint = 3;
const TEXT: jint = 4;
/// `-EINVAL`, returned by `nativeNext` on a corrupt document.
const BAD_DOCUMENT: jint = -22;

/// One open parser over a shared, immutable AXML document.
pub(crate) struct XmlState {
    /// Borrows `_bytes`: must be declared (and so dropped) before it.
    parser: XmlParser<'static>,
    source_resid: u32,
    _bytes: Arc<[u8]>,
}

impl XmlState {
    pub fn new(bytes: Arc<[u8]>, source_resid: u32) -> Result<XmlState, apk::Error> {
        // SAFETY: the slice is owned by the `Arc` stored next to the parser,
        // which is immutable and dropped after it (field order). The `'static`
        // borrow never leaves this type: `parser()` reborrows it for `&self`.
        let data: &'static [u8] = unsafe { &*Arc::as_ptr(&bytes) };
        Ok(XmlState {
            parser: XmlParser::new(data)?,
            source_resid,
            _bytes: bytes,
        })
    }

    pub fn parser(&self) -> &XmlParser<'_> {
        &self.parser
    }

    pub fn next(&mut self) -> apk::Result<Event> {
        self.parser.next()
    }

    pub fn attrs(&self) -> XmlAttrs<'_, '_> {
        XmlAttrs {
            parser: &self.parser,
            source_resid: self.source_resid,
        }
    }
}

/// Turns a Java parse-state handle into a reference; `None` for 0.
///
/// # Safety
/// `h` is 0 or a pointer from `Box::into_raw` in `AssetManager.nativeOpenXml`
/// that `nativeDestroyParseState` has not freed. Java uses one parser from one
/// thread at a time (the `XmlPullParser` contract), so no aliasing occurs.
pub(crate) unsafe fn state<'a>(h: jlong) -> Option<&'a mut XmlState> {
    // SAFETY: per the function contract.
    unsafe { (h as *mut XmlState).as_mut() }
}

pub(crate) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    macro_rules! m {
        ($name:literal, $sig:literal, $f:expr) => {
            NativeMethod {
                name: $name.into(),
                sig: $sig.into(),
                fn_ptr: $f as *mut c_void,
            }
        };
    }
    env.register_native_methods(
        "android/content/res/XmlBlock",
        &[
            m!("nativeDestroyParseState", "(J)V", destroy),
            m!("nativeNext", "(J)I", next),
            m!("nativeGetStringCount", "(J)I", get_string_count),
            m!("nativeGetNamespace", "(J)I", get_namespace),
            m!("nativeGetName", "(J)I", get_name),
            m!("nativeGetText", "(J)I", get_text),
            m!("nativeGetLineNumber", "(J)I", get_line_number),
            m!("nativeGetAttributeCount", "(J)I", get_attribute_count),
            m!(
                "nativeGetAttributeNamespace",
                "(JI)I",
                get_attribute_namespace
            ),
            m!("nativeGetAttributeName", "(JI)I", get_attribute_name),
            m!(
                "nativeGetAttributeResource",
                "(JI)I",
                get_attribute_resource
            ),
            m!(
                "nativeGetAttributeDataType",
                "(JI)I",
                get_attribute_data_type
            ),
            m!("nativeGetAttributeData", "(JI)I", get_attribute_data),
            m!(
                "nativeGetAttributeStringValue",
                "(JI)I",
                get_attribute_string_value
            ),
            m!(
                "nativeGetAttributeIndex",
                "(JLjava/lang/String;Ljava/lang/String;)I",
                get_attribute_index
            ),
            m!("nativeGetIdAttribute", "(J)I", get_id_attribute),
            m!("nativeGetClassAttribute", "(J)I", get_class_attribute),
            m!("nativeGetStyleAttribute", "(J)I", get_style_attribute),
            m!("nativeGetSourceResId", "(J)I", get_source_res_id),
            m!("nativeGetString", "(JI)Ljava/lang/String;", get_string),
            m!("nativeCreateParseState", "([B)J", create),
        ],
    )
}

/// Runs `f` on the parser behind handle `h`, or returns `none` for handle 0.
fn with<R>(h: jlong, none: R, f: impl FnOnce(&XmlState) -> R) -> R {
    // SAFETY: Java passes its live parse-state handle (see `state`).
    match unsafe { state(h) } {
        Some(s) => f(s),
        None => none,
    }
}

fn index(i: Option<u32>) -> jint {
    i.map_or(-1, |i| i as jint)
}

/// A parse state over a copy of `data` (an `XmlBlock` built from bytes), or 0 with
/// `IllegalArgumentException` thrown when it isn't compiled XML.
extern "system" fn create(mut env: JNIEnv, _: JClass, data: JByteArray) -> jlong {
    let Ok(bytes) = env.convert_byte_array(&data) else {
        return 0;
    };
    match XmlState::new(bytes.into(), 0) {
        Ok(s) => Box::into_raw(Box::new(s)) as jlong,
        Err(e) => {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                format!("not compiled XML: {e}"),
            );
            0
        }
    }
}

extern "system" fn destroy(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: Java calls this once per handle, then zeroes its copy.
        drop(unsafe { Box::from_raw(h as *mut XmlState) });
    }
}

extern "system" fn next(_: JNIEnv, _: JClass, h: jlong) -> jint {
    // SAFETY: Java passes its live parse-state handle (see `state`).
    let Some(s) = (unsafe { state(h) }) else {
        return END_DOCUMENT;
    };
    match s.next() {
        Ok(Event::StartDocument) => START_DOCUMENT,
        Ok(Event::EndDocument) => END_DOCUMENT,
        Ok(Event::StartTag) => START_TAG,
        Ok(Event::EndTag) => END_TAG,
        Ok(Event::Text) => TEXT,
        Err(_) => BAD_DOCUMENT,
    }
}

extern "system" fn get_namespace(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| index(s.parser().namespace_index()))
}

extern "system" fn get_name(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| index(s.parser().name_index()))
}

extern "system" fn get_text(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| index(s.parser().text_index()))
}

extern "system" fn get_line_number(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| s.parser().line_number() as jint)
}

extern "system" fn get_attribute_count(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, 0, |s| s.parser().attribute_count() as jint)
}

/// Pool index of the namespace of attribute `i`: -1 for none, -2 when `i`
/// is out of range.
extern "system" fn get_attribute_namespace(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, -2, |s| match s.parser().attribute(i as usize) {
        Some(a) => index(a.namespace_index()),
        None => -2,
    })
}

extern "system" fn get_attribute_name(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, -1, |s| {
        s.parser()
            .attribute(i as usize)
            .map_or(-1, |a| a.name_index() as jint)
    })
}

extern "system" fn get_attribute_resource(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, 0, |s| {
        s.parser()
            .attribute(i as usize)
            .and_then(|a| a.resource_id())
            .unwrap_or(0) as jint
    })
}

extern "system" fn get_attribute_data_type(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, Value::TYPE_NULL as jint, |s| {
        s.parser()
            .attribute(i as usize)
            .map_or(Value::TYPE_NULL, |a| a.value.data_type) as jint
    })
}

extern "system" fn get_attribute_data(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, 0, |s| {
        s.parser().attribute(i as usize).map_or(0, |a| a.value.data) as jint
    })
}

extern "system" fn get_attribute_string_value(_: JNIEnv, _: JClass, h: jlong, i: jint) -> jint {
    with(h, -1, |s| {
        index(
            s.parser()
                .attribute(i as usize)
                .and_then(|a| a.raw_value_index()),
        )
    })
}

extern "system" fn get_attribute_index(
    mut env: JNIEnv,
    _: JClass,
    h: jlong,
    ns: JString,
    name: JString,
) -> jint {
    if name.is_null() {
        return -1;
    }
    let ns: Option<String> = if ns.is_null() {
        None
    } else {
        env.get_string(&ns).ok().map(Into::into)
    };
    let Ok(name) = env.get_string(&name).map(String::from) else {
        return -1;
    };
    with(h, -1, |s| {
        match s.parser().find_attribute(ns.as_deref(), &name) {
            Ok(Some(i)) => i as jint,
            _ => -1,
        }
    })
}

fn special_attribute_string(s: &XmlState, i: Option<usize>) -> jint {
    index(
        i.and_then(|i| s.parser().attribute(i))
            .and_then(|a| a.raw_value_index()),
    )
}

extern "system" fn get_id_attribute(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| {
        special_attribute_string(s, s.parser().id_attribute())
    })
}

extern "system" fn get_class_attribute(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, -1, |s| {
        special_attribute_string(s, s.parser().class_attribute())
    })
}

extern "system" fn get_style_attribute(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, 0, |s| {
        let p = s.parser();
        match p.style_attribute().and_then(|i| p.attribute(i)) {
            Some(a)
                if matches!(
                    a.value.data_type,
                    Value::TYPE_REFERENCE | Value::TYPE_ATTRIBUTE
                ) =>
            {
                a.value.data as jint
            }
            _ => 0,
        }
    })
}

extern "system" fn get_source_res_id(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, 0, |s| s.source_resid as jint)
}

extern "system" fn get_string_count(_: JNIEnv, _: JClass, h: jlong) -> jint {
    with(h, 0, |s| s.parser().strings().len() as jint)
}

extern "system" fn get_string(env: JNIEnv, _: JClass, h: jlong, i: jint) -> jstring {
    with(h, ptr::null_mut(), |s| {
        match s.parser().strings().get(i as u32) {
            Ok(str) => new_string(&env, str),
            Err(_) => ptr::null_mut(),
        }
    })
}
