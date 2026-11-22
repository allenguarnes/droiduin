//! `android.webkit.WebViewHost` natives: the Java face of [`crate::webview`] (the
//! `droiduin-webview` helper and its connection). Requests map one to one onto
//! `webview::protocol::Request`; events come back through `WebViewHost.onEvent(view, kind, a,
//! b, s1, s2)` on the reader thread, `kind` being the protocol's event number (see
//! [`deliver`] for the fields).

use std::{ffi::c_void, sync::OnceLock};

use ::webview::protocol::{Event, Request, Settings};
use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{JByteArray, JClass, JObject, JString, JValue},
    sys::{jboolean, jfloat, jint, jlong, jstring},
};
use skia_safe::{AlphaType, ColorType, ImageInfo};

use super::graphics::bitmap::from_handle;
use crate::webview;

const CLASS: &str = "android/webkit/WebViewHost";

static VM: OnceLock<JavaVM> = OnceLock::new();

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    if let Ok(vm) = env.get_java_vm() {
        _ = VM.set(vm);
    }
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nVersion", "()Ljava/lang/String;", version as *mut c_void),
            native(
                "nStart",
                "(Ljava/lang/String;)Ljava/lang/String;",
                start as *mut c_void,
            ),
            native(
                "nCreate",
                "(IIIFZZLjava/lang/String;)V",
                create as *mut c_void,
            ),
            native("nResize", "(IIIF)V", resize as *mut c_void),
            native("nClose", "(I)V", close as *mut c_void),
            native(
                "nLoadUrl",
                "(ILjava/lang/String;)V",
                load_url as *mut c_void,
            ),
            native(
                "nLoadData",
                "(I[BLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
                load_data as *mut c_void,
            ),
            native("nNavigate", "(II)V", navigate as *mut c_void),
            native(
                "nEvaluate",
                "(IILjava/lang/String;)V",
                evaluate as *mut c_void,
            ),
            native(
                "nConfigure",
                "(IZZLjava/lang/String;)V",
                configure as *mut c_void,
            ),
            native("nMouse", "(IIIIIIIII)V", mouse as *mut c_void),
            native("nKey", "(IIIIIZ)V", key as *mut c_void),
            native("nFocus", "(IZ)V", focus as *mut c_void),
            native("nFrameSize", "(I)J", frame_size as *mut c_void),
            native("nCopyFrame", "(IJ)Z", copy_frame as *mut c_void),
            native("nReply", "(IZ)V", reply as *mut c_void),
            native(
                "nAssetReply",
                "(I[BLjava/lang/String;)V",
                asset_reply as *mut c_void,
            ),
            native(
                "nSetCookie",
                "(Ljava/lang/String;Ljava/lang/String;)V",
                set_cookie as *mut c_void,
            ),
            native(
                "nGetCookies",
                "(Ljava/lang/String;)Ljava/lang/String;",
                get_cookies as *mut c_void,
            ),
            native(
                "nRemoveAllCookies",
                "()V",
                remove_all_cookies as *mut c_void,
            ),
            native("nFlushCookies", "()V", flush_cookies as *mut c_void),
        ],
    )
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn new_string(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// The installed CEF component's Chromium version (for the default user agent), or null when
/// WebView is unavailable.
extern "system" fn version(mut env: JNIEnv, _: JClass) -> jstring {
    match webview::installed_version() {
        Some(v) => {
            let chromium = v.rsplit_once("+chromium-").map_or(&v[..], |(_, c)| c);
            new_string(&mut env, chromium)
        }
        None => std::ptr::null_mut(),
    }
}

/// Starts the helper with its profile in `dataDir`; null, or why it could not start.
extern "system" fn start(mut env: JNIEnv, _: JClass, data_dir: JString) -> jstring {
    let dir = string(&mut env, &data_dir);
    match webview::start(std::path::Path::new(&dir), deliver) {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => new_string(&mut env, &e),
    }
}

#[allow(clippy::too_many_arguments)]
extern "system" fn create(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    width: jint,
    height: jint,
    scale: jfloat,
    javascript: jboolean,
    dom_storage: jboolean,
    user_agent: JString,
) {
    let settings = Settings {
        javascript: javascript != 0,
        dom_storage: dom_storage != 0,
        user_agent: string(&mut env, &user_agent),
    };
    webview::send(&Request::Create {
        view: view as u32,
        width: width.max(1) as u32,
        height: height.max(1) as u32,
        scale,
        settings,
    });
}

extern "system" fn resize(
    _: JNIEnv,
    _: JClass,
    view: jint,
    width: jint,
    height: jint,
    scale: jfloat,
) {
    webview::send(&Request::Resize {
        view: view as u32,
        width: width.max(1) as u32,
        height: height.max(1) as u32,
        scale,
    });
}

extern "system" fn close(_: JNIEnv, _: JClass, view: jint) {
    webview::frames::remove(view as u32);
    webview::send(&Request::Close { view: view as u32 });
}

extern "system" fn load_url(mut env: JNIEnv, _: JClass, view: jint, url: JString) {
    let url = string(&mut env, &url);
    webview::send(&Request::LoadUrl {
        view: view as u32,
        url,
    });
}

extern "system" fn load_data(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    data: JByteArray,
    mime: JString,
    encoding: JString,
    base_url: JString,
) {
    let data = env.convert_byte_array(&data).unwrap_or_default();
    let (mime, encoding, base_url) = (
        string(&mut env, &mime),
        string(&mut env, &encoding),
        string(&mut env, &base_url),
    );
    webview::send(&Request::LoadData {
        view: view as u32,
        data,
        mime,
        encoding,
        base_url,
    });
}

extern "system" fn navigate(_: JNIEnv, _: JClass, view: jint, op: jint) {
    webview::send(&Request::Navigate {
        view: view as u32,
        op: op as u8,
    });
}

extern "system" fn evaluate(mut env: JNIEnv, _: JClass, view: jint, id: jint, script: JString) {
    let script = string(&mut env, &script);
    webview::send(&Request::Evaluate {
        view: view as u32,
        id: id as u32,
        script,
    });
}

extern "system" fn configure(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    javascript: jboolean,
    dom_storage: jboolean,
    user_agent: JString,
) {
    let settings = Settings {
        javascript: javascript != 0,
        dom_storage: dom_storage != 0,
        user_agent: string(&mut env, &user_agent),
    };
    webview::send(&Request::Configure {
        view: view as u32,
        settings,
    });
}

#[allow(clippy::too_many_arguments)]
extern "system" fn mouse(
    _: JNIEnv,
    _: JClass,
    view: jint,
    kind: jint,
    x: jint,
    y: jint,
    button: jint,
    clicks: jint,
    meta: jint,
    dx: jint,
    dy: jint,
) {
    webview::send(&Request::Mouse {
        view: view as u32,
        kind: kind as u8,
        x,
        y,
        button: button as u8,
        clicks: clicks.max(0) as u32,
        meta: meta as u32,
        dx,
        dy,
    });
}

extern "system" fn key(
    _: JNIEnv,
    _: JClass,
    view: jint,
    kind: jint,
    key_code: jint,
    character: jint,
    meta: jint,
    repeat: jboolean,
) {
    webview::send(&Request::Key {
        view: view as u32,
        kind: kind as u8,
        key_code: key_code as u32,
        character: character.max(0) as u32,
        meta: meta as u32,
        repeat: repeat != 0,
    });
}

extern "system" fn focus(_: JNIEnv, _: JClass, view: jint, focused: jboolean) {
    webview::send(&Request::Focus {
        view: view as u32,
        focused: focused != 0,
    });
}

/// The view's frame size, `width << 32 | height`, or 0 before the first frame.
extern "system" fn frame_size(_: JNIEnv, _: JClass, view: jint) -> jlong {
    webview::frames::size(view as u32).map_or(0, |(w, h)| (w as jlong) << 32 | h as jlong)
}

/// Copies the view's changed pixels into the bitmap `bitmap` (the frame's size) and lets the
/// helper paint the next frame. True if pixels changed.
extern "system" fn copy_frame(_: JNIEnv, _: JClass, view: jint, bitmap: jlong) -> jboolean {
    if bitmap == 0 {
        return 0;
    }
    // SAFETY: the Java Bitmap holds its handle across this call.
    let target = unsafe { from_handle(bitmap) };
    let copied = webview::frames::copy_into(view as u32, |pixels, stride, (x, y, w, h)| {
        let info = ImageInfo::new(
            (w as i32, h as i32),
            ColorType::BGRA8888,
            AlphaType::Premul,
            None,
        );
        target
            .draw(|canvas| canvas.write_pixels(&info, pixels, stride, (x as i32, y as i32)))
            .unwrap_or(false)
    });
    jboolean::from(copied)
}

extern "system" fn reply(_: JNIEnv, _: JClass, id: jint, cancel: jboolean) {
    webview::send(&Request::OverrideReply {
        id: id as u32,
        cancel: cancel != 0,
    });
}

extern "system" fn asset_reply(
    mut env: JNIEnv,
    _: JClass,
    id: jint,
    data: JByteArray,
    mime: JString,
) {
    let data = (!data.is_null()).then(|| env.convert_byte_array(&data).unwrap_or_default());
    let mime = string(&mut env, &mime);
    webview::send(&Request::AssetReply {
        id: id as u32,
        data,
        mime,
    });
}

extern "system" fn set_cookie(mut env: JNIEnv, _: JClass, url: JString, value: JString) {
    let (url, value) = (string(&mut env, &url), string(&mut env, &value));
    webview::send(&Request::SetCookie { url, value });
}

extern "system" fn get_cookies(mut env: JNIEnv, _: JClass, url: JString) -> jstring {
    let url = string(&mut env, &url);
    let value = webview::cookies(&url);
    new_string(&mut env, &value)
}

extern "system" fn remove_all_cookies(_: JNIEnv, _: JClass) {
    webview::send(&Request::RemoveAllCookies {});
}

extern "system" fn flush_cookies(_: JNIEnv, _: JClass) {
    webview::send(&Request::FlushCookies {});
}

/// Hands an event to `WebViewHost.onEvent(view, kind, a, b, s1, s2)` (reader thread):
///
/// | kind | event | a | b | s1 | s2 |
/// |---|---|---|---|---|---|
/// | 1 | Ready | | | error (null if none) | |
/// | 3 | Frame | | | | |
/// | 4, 5 | PageStarted, PageFinished | | | url | |
/// | 6 | Progress | percent | | | |
/// | 7 | Title | | | title | |
/// | 8 | State | loading 1, back 2, forward 4 | | url | |
/// | 9 | LoadError | code | main frame | url | description |
/// | 10 | ShouldOverride | id | main 1, gesture 2, redirect 4 | url | method |
/// | 11 | JsResult | id | | json | |
/// | 12 | Console | level | line | message | source |
/// | 13 | AssetRequest | id | | url | |
fn deliver(event: Event) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    let flags = |bits: &[bool]| {
        bits.iter()
            .enumerate()
            .fold(0, |f, (i, &b)| f | (i32::from(b) << i))
    };
    let (view, kind, a, b, s1, s2): (u32, i32, i32, i32, Option<&str>, &str) = match &event {
        Event::Ready { error } => (0, 1, 0, 0, (!error.is_empty()).then_some(&error[..]), ""),
        Event::Frame { view, .. } => (*view, 3, 0, 0, None, ""),
        Event::PageStarted { view, url } => (*view, 4, 0, 0, Some(url), ""),
        Event::PageFinished { view, url } => (*view, 5, 0, 0, Some(url), ""),
        Event::Progress { view, percent } => (*view, 6, *percent as i32, 0, None, ""),
        Event::Title { view, title } => (*view, 7, 0, 0, Some(title), ""),
        Event::State {
            view,
            url,
            loading,
            can_back,
            can_forward,
        } => (
            *view,
            8,
            flags(&[*loading, *can_back, *can_forward]),
            0,
            Some(url),
            "",
        ),
        Event::LoadError {
            view,
            url,
            code,
            description,
            main_frame,
        } => (
            *view,
            9,
            *code,
            i32::from(*main_frame),
            Some(url),
            description,
        ),
        Event::ShouldOverride {
            view,
            id,
            url,
            method,
            main_frame,
            gesture,
            redirect,
        } => (
            *view,
            10,
            *id as i32,
            flags(&[*main_frame, *gesture, *redirect]),
            Some(url),
            method,
        ),
        Event::JsResult { view, id, json } => (*view, 11, *id as i32, 0, Some(json), ""),
        Event::Console {
            view,
            level,
            message,
            source,
            line,
        } => (
            *view,
            12,
            i32::from(*level),
            *line as i32,
            Some(message),
            source,
        ),
        Event::AssetRequest { id, url } => (0, 13, *id as i32, 0, Some(url), ""),
        Event::Buffer { .. } | Event::Cookies { .. } => return,
    };
    let result = (|| -> jni::errors::Result<()> {
        let s1 = match s1 {
            Some(s) => JObject::from(env.new_string(s)?),
            None => JObject::null(),
        };
        let s2 = JObject::from(env.new_string(s2)?);
        env.call_static_method(
            CLASS,
            "onEvent",
            "(IIIILjava/lang/String;Ljava/lang/String;)V",
            &[
                JValue::Int(view as i32),
                JValue::Int(kind),
                JValue::Int(a),
                JValue::Int(b),
                JValue::Object(&s1),
                JValue::Object(&s2),
            ],
        )?;
        env.delete_local_ref(s1)?;
        env.delete_local_ref(s2)?;
        Ok(())
    })();
    if result.is_err() {
        if env.exception_check().unwrap_or(false) {
            _ = env.exception_describe();
            _ = env.exception_clear();
        }
        eprintln!("webview: delivering an event to Java failed");
    }
}
