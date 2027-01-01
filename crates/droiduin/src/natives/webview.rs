//! `android.webkit.WebViewHost` natives: the Java face of [`crate::webview`] (the
//! `droiduin-webview` helper and its connection). Requests map one to one onto
//! `webview::protocol::Request`; events come back through `WebViewHost.onEvent(view, kind, a,
//! b, s1, s2)` on the reader thread, `kind` being the protocol's event number (see
//! [`deliver`] for the fields). `WebViewHost`'s copies of the protocol's numbers are checked
//! against it by a test here.
//!
//! `nBridgeServe` is the JavaBridge thread's body: it serves the JavaScript bridge's socket
//! (`webview::bridge`) and calls `WebViewHost.bridgeContext`/`bridgeCall` for each request.
//! Values cross as `null`, `Boolean`, `Double`, `String` and `WebViewHost.UNDEFINED`; a Java
//! exception becomes a JavaScript one with its message.

use std::{
    collections::HashMap,
    ffi::c_void,
    io::Write as _,
    os::fd::{BorrowedFd, OwnedFd},
    sync::{Mutex, OnceLock},
};

use super::graphics::bitmap::{self, from_handle};
use crate::webview::{
    self,
    frames::{self, Taken},
};
use ::webview::protocol::{
    BridgeReply, BridgeRequest, Event, FontFamilies, JsObject, JsValue, Request, Settings,
};
use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{
        GlobalRef, JByteArray, JClass, JIntArray, JMethodID, JObject, JObjectArray,
        JStaticMethodID, JString, JValue,
    },
    signature::{Primitive, ReturnType},
    sys::{jboolean, jfloat, jint, jlong, jstring, jvalue},
};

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
                "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
                start as *mut c_void,
            ),
            native(
                "nCreate",
                "(IIIFI[I[Ljava/lang/String;Ljava/lang/String;I)V",
                create as *mut c_void,
            ),
            native("nResize", "(IIIF)V", resize as *mut c_void),
            native("nClose", "(I)V", close as *mut c_void),
            native("nClosePopup", "(I)V", close_popup as *mut c_void),
            native(
                "nLoadUrl",
                "(ILjava/lang/String;Ljava/lang/String;)V",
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
                "(II[I[Ljava/lang/String;Ljava/lang/String;)V",
                configure as *mut c_void,
            ),
            native("nMouse", "(IIIIIIIII)V", mouse as *mut c_void),
            native("nTouch", "(IIIFFI)V", touch as *mut c_void),
            native("nKey", "(IIIIIZ)V", key as *mut c_void),
            native("nFocus", "(IZ)V", focus as *mut c_void),
            native("nShowFrame", "(IJII)J", show_frame as *mut c_void),
            native("nFrameBitmap", "(II)J", frame_bitmap as *mut c_void),
            native("nReply", "(IZ)V", reply as *mut c_void),
            native(
                "nAssetReply",
                "(I[BLjava/lang/String;)V",
                asset_reply as *mut c_void,
            ),
            native(
                "nInterceptReply",
                "(IZZILjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V",
                intercept_reply as *mut c_void,
            ),
            native(
                "nSetCookie",
                "(Ljava/lang/String;Ljava/lang/String;)Z",
                set_cookie as *mut c_void,
            ),
            native(
                "nGetCookies",
                "(Ljava/lang/String;)Ljava/lang/String;",
                get_cookies as *mut c_void,
            ),
            native(
                "nRemoveAllCookies",
                "()Z",
                remove_all_cookies as *mut c_void,
            ),
            native("nFlushCookies", "()V", flush_cookies as *mut c_void),
            native("nHasCookies", "()Z", has_cookies as *mut c_void),
            native("nClearCache", "(I)V", clear_cache as *mut c_void),
            native("nClearHistory", "(I)V", clear_history as *mut c_void),
            native("nPause", "(IZ)V", pause as *mut c_void),
            native("nPauseTimers", "(Z)V", pause_timers as *mut c_void),
            native("nPrintPdf", "(IIIFFFFFF)V", print_pdf as *mut c_void),
            native("nBridgeServe", "()V", bridge_serve as *mut c_void),
            native(
                "nPostUrl",
                "(ILjava/lang/String;[B)V",
                post_url as *mut c_void,
            ),
            native("nFind", "(ILjava/lang/String;ZZ)V", find as *mut c_void),
            native("nEdit", "(IILjava/lang/String;)V", edit as *mut c_void),
            native(
                "nPostWebReply",
                "(ILjava/lang/String;ILjava/lang/String;Ljava/lang/String;)V",
                post_web_reply as *mut c_void,
            ),
            native("nStopFinding", "(IZ)V", stop_finding as *mut c_void),
            native("nZoom", "(IF)V", zoom as *mut c_void),
            native(
                "nDialogReply",
                "(IZLjava/lang/String;)V",
                dialog_reply as *mut c_void,
            ),
            native("nSslReply", "(IZ)V", ssl_reply as *mut c_void),
            native("nPermissionReply", "(IZ)V", permission_reply as *mut c_void),
            native("nCameraCapture", "(ZZ)V", camera_capture as *mut c_void),
            native(
                "nAuthReply",
                "(ILjava/lang/String;Ljava/lang/String;)V",
                auth_reply as *mut c_void,
            ),
            native(
                "nClearSslPreferences",
                "()V",
                clear_ssl_preferences as *mut c_void,
            ),
            native(
                "nDeleteStorage",
                "(Ljava/lang/String;)V",
                delete_storage as *mut c_void,
            ),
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

/// Starts the helper for app `packageName` with its profile in `dataDir`; null, or why it
/// could not start.
extern "system" fn start(
    mut env: JNIEnv,
    _: JClass,
    data_dir: JString,
    package: JString,
) -> jstring {
    let dir = string(&mut env, &data_dir);
    let package = string(&mut env, &package);
    match webview::start(std::path::Path::new(&dir), &package, deliver, microphone) {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => new_string(&mut env, &e),
    }
}

/// Settings from `WebViewHost`'s form: [`::webview::protocol::settings`] flags, the font
/// sizes (default, fixed, minimum, minimum logical), the font families (standard, fixed,
/// serif, sans-serif, cursive, fantasy) and the user agent.
fn settings(
    env: &mut JNIEnv,
    flags: jint,
    fonts: &JIntArray,
    families: &JObjectArray,
    user_agent: &JString,
) -> Settings {
    let mut sizes = [16, 13, 8, 8];
    if !fonts.is_null() {
        _ = env.get_int_array_region(fonts, 0, &mut sizes);
    }
    let size = |i: usize| sizes[i].max(1) as u32;
    Settings {
        flags: flags as u32,
        default_font_size: size(0),
        default_fixed_font_size: size(1),
        minimum_font_size: size(2),
        minimum_logical_font_size: size(3),
        user_agent: string(env, user_agent),
        font_families: font_families(env, families),
    }
}

/// The families of `WebViewHost`'s array; Android's default for any missing.
fn font_families(env: &mut JNIEnv, families: &JObjectArray) -> FontFamilies {
    let mut f = FontFamilies::default();
    if families.is_null() {
        return f;
    }
    let fields = [
        &mut f.standard,
        &mut f.fixed,
        &mut f.serif,
        &mut f.sans_serif,
        &mut f.cursive,
        &mut f.fantasy,
    ];
    for (i, field) in fields.into_iter().enumerate() {
        if let Ok(family) = env.get_object_array_element(families, i as i32) {
            let family = string(env, &JString::from(family));
            if !family.is_empty() {
                *field = family;
            }
        }
    }
    f
}

fn popup_keys() -> &'static Mutex<HashMap<u32, u128>> {
    static POPUP_KEYS: OnceLock<Mutex<HashMap<u32, u128>>> = OnceLock::new();
    POPUP_KEYS.get_or_init(|| Mutex::new(HashMap::new()))
}

#[allow(clippy::too_many_arguments)]
extern "system" fn create(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    width: jint,
    height: jint,
    scale: jfloat,
    flags: jint,
    fonts: JIntArray,
    families: JObjectArray,
    user_agent: JString,
    popup: jint,
) {
    let settings = settings(&mut env, flags, &fonts, &families, &user_agent);
    let popup = popup as u32;
    let bridge_key = if popup != 0
        && let Some(key) = popup_keys().lock().unwrap().remove(&popup)
    {
        webview::bridge_keys().bind_popup(popup, view as u32, key);
        key
    } else {
        // Without a key (no randomness) the view's pages get no injected objects.
        webview::bridge_keys()
            .issue(view as u32)
            .inspect_err(|e| eprintln!("webview: no JavaScript bridge key: {e}"))
            .unwrap_or(0)
    };
    webview::send(&Request::Create {
        view: view as u32,
        popup,
        width: width.max(1) as u32,
        height: height.max(1) as u32,
        scale,
        settings,
        bridge_key,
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
    webview::bridge_keys().revoke(view as u32);
    webview::send(&Request::Close { view: view as u32 });
}

extern "system" fn close_popup(_: JNIEnv, _: JClass, id: jint) {
    popup_keys().lock().unwrap().remove(&(id as u32));
    webview::bridge_keys().decline_popup(id as u32);
    webview::send(&Request::ClosePopup { id: id as u32 });
}

/// `headers`: `Name: value` lines, or null.
extern "system" fn load_url(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    url: JString,
    headers: JString,
) {
    let url = string(&mut env, &url);
    let headers = string(&mut env, &headers);
    webview::send(&Request::LoadUrl {
        view: view as u32,
        url,
        headers,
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
    flags: jint,
    fonts: JIntArray,
    families: JObjectArray,
    user_agent: JString,
) {
    let settings = settings(&mut env, flags, &fonts, &families, &user_agent);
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

#[allow(clippy::too_many_arguments)]
extern "system" fn touch(
    _: JNIEnv,
    _: JClass,
    view: jint,
    kind: jint,
    id: jint,
    x: jfloat,
    y: jfloat,
    meta: jint,
) {
    webview::send(&Request::Touch {
        view: view as u32,
        kind: kind as u8,
        id: id as u32,
        x,
        y,
        meta: meta as u32,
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

/// Shows the view's newest frame in `bitmap`, a `width` x `height` bitmap from
/// [`frame_bitmap`] (0 for none yet), drawing it straight from the helper's buffer. Returns 0
/// once shown, -1 if there is no new frame, or the frame's size `width << 32 | height` when
/// `bitmap` does not fit it (the frame stays for a call with one that does).
extern "system" fn show_frame(
    _: JNIEnv,
    _: JClass,
    view: jint,
    bitmap: jlong,
    width: jint,
    height: jint,
) -> jlong {
    let (width, height) = if bitmap == 0 {
        (0, 0)
    } else {
        (width.max(0) as u32, height.max(0) as u32)
    };
    match frames::take(view as u32, width, height) {
        Taken::Image(_) if bitmap == 0 => -1,
        Taken::Image(image) => {
            // SAFETY: the Java Bitmap holds its handle across this call.
            let shown = unsafe { from_handle(bitmap) }.show(image);
            if shown { 0 } else { -1 }
        }
        Taken::Size(w, h) => (w as jlong) << 32 | h as jlong,
        Taken::Nothing => -1,
    }
}

/// A new `width` x `height` bitmap handle for [`show_frame`] (0 if the size is invalid).
extern "system" fn frame_bitmap(_: JNIEnv, _: JClass, width: jint, height: jint) -> jlong {
    bitmap::external_handle(width, height)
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

/// The app's `shouldInterceptRequest` answer; `fd` (taken over here, -1 for none) is the
/// read end of the socket the body is written into.
#[allow(clippy::too_many_arguments)]
extern "system" fn intercept_reply(
    mut env: JNIEnv,
    _: JClass,
    id: jint,
    response: jboolean,
    failed: jboolean,
    status: jint,
    reason: JString,
    mime: JString,
    charset: JString,
    headers: JString,
    fd: jint,
) {
    use std::os::fd::FromRawFd as _;
    // SAFETY: the caller detached `fd` from its owner and hands it over.
    let fd = (fd >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fd) });
    let request = Request::InterceptReply {
        id: id as u32,
        response: response != 0,
        failed: failed != 0,
        status: status as u32,
        reason: string(&mut env, &reason),
        mime: string(&mut env, &mime),
        charset: string(&mut env, &charset),
        headers: string(&mut env, &headers),
        body: fd.is_some(),
    };
    webview::send_fd(&request, fd);
}

/// Stores a cookie and waits until it is stored; true if it was.
extern "system" fn set_cookie(
    mut env: JNIEnv,
    _: JClass,
    url: JString,
    value: JString,
) -> jboolean {
    let (url, value) = (string(&mut env, &url), string(&mut env, &value));
    jboolean::from(webview::set_cookie(&url, &value))
}

extern "system" fn get_cookies(mut env: JNIEnv, _: JClass, url: JString) -> jstring {
    let url = string(&mut env, &url);
    let value = webview::cookies(&url);
    new_string(&mut env, &value)
}

/// Removes every cookie and waits until removed; true if any was.
extern "system" fn remove_all_cookies(_: JNIEnv, _: JClass) -> jboolean {
    jboolean::from(webview::remove_all_cookies())
}

/// Writes the cookies to disk and waits until written.
extern "system" fn flush_cookies(_: JNIEnv, _: JClass) {
    webview::flush_cookies();
}

extern "system" fn has_cookies(_: JNIEnv, _: JClass) -> jboolean {
    jboolean::from(webview::has_cookies())
}

extern "system" fn clear_cache(_: JNIEnv, _: JClass, view: jint) {
    webview::send(&Request::ClearCache { view: view as u32 });
}

extern "system" fn clear_history(_: JNIEnv, _: JClass, view: jint) {
    webview::send(&Request::ClearHistory { view: view as u32 });
}

extern "system" fn pause(_: JNIEnv, _: JClass, view: jint, paused: jboolean) {
    webview::send(&Request::Pause {
        view: view as u32,
        paused: paused != 0,
    });
}

extern "system" fn pause_timers(_: JNIEnv, _: JClass, paused: jboolean) {
    webview::send(&Request::PauseTimers {
        paused: paused != 0,
    });
}

extern "system" fn post_url(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    url: JString,
    data: JByteArray,
) {
    let url = string(&mut env, &url);
    let data = env.convert_byte_array(&data).unwrap_or_default();
    webview::send(&Request::PostUrl {
        view: view as u32,
        url,
        data,
    });
}

extern "system" fn edit(mut env: JNIEnv, _: JClass, view: jint, op: jint, text: JString) {
    let text = string(&mut env, &text);
    webview::send(&Request::Edit {
        view: view as u32,
        op: op as u8,
        text,
    });
}

extern "system" fn post_web_reply(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    frame: JString,
    document: jint,
    listener: JString,
    data: JString,
) {
    webview::send(&Request::PostWebReply {
        view: view as u32,
        frame: string(&mut env, &frame),
        document,
        listener: string(&mut env, &listener),
        data: string(&mut env, &data),
    });
}

extern "system" fn find(
    mut env: JNIEnv,
    _: JClass,
    view: jint,
    text: JString,
    forward: jboolean,
    find_next: jboolean,
) {
    let text = string(&mut env, &text);
    webview::send(&Request::Find {
        view: view as u32,
        text,
        forward: forward != 0,
        find_next: find_next != 0,
    });
}

extern "system" fn stop_finding(_: JNIEnv, _: JClass, view: jint, clear: jboolean) {
    webview::send(&Request::StopFinding {
        view: view as u32,
        clear: clear != 0,
    });
}

extern "system" fn zoom(_: JNIEnv, _: JClass, view: jint, page_scale: jfloat) {
    webview::send(&Request::Zoom {
        view: view as u32,
        page_scale,
    });
}

extern "system" fn dialog_reply(mut env: JNIEnv, _: JClass, id: jint, ok: jboolean, text: JString) {
    let text = string(&mut env, &text);
    webview::send(&Request::DialogReply {
        id: id as u32,
        ok: ok != 0,
        text,
    });
}

extern "system" fn ssl_reply(_: JNIEnv, _: JClass, id: jint, proceed: jboolean) {
    webview::send(&Request::SslReply {
        id: id as u32,
        proceed: proceed != 0,
    });
}

extern "system" fn permission_reply(_: JNIEnv, _: JClass, id: jint, granted: jboolean) {
    webview::send(&Request::PermissionReply {
        id: id as u32,
        granted: granted != 0,
    });
}

/// Feeds the pages' camera while `on`, from the real camera with `real`.
extern "system" fn camera_capture(_: JNIEnv, _: JClass, on: jboolean, real: jboolean) {
    webview::capture(on != 0, real != 0);
}

/// What a page's microphone records, decided as for the app's AudioRecord
/// (`WebViewHost.microphone`); the real microphone counts as a microphone access, as
/// `AudioRecord.startRecording` records one.
fn microphone() -> webview::Microphone {
    let Some(vm) = VM.get() else {
        return webview::Microphone::Denied;
    };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return webview::Microphone::Denied;
    };
    let result = (|| -> jni::errors::Result<webview::Microphone> {
        let answer = env
            .call_static_method(CLASS, "microphone", "()I", &[])?
            .i()?;
        Ok(match answer {
            2 if crate::audio::can_capture() => {
                env.with_local_frame(2, |env| -> jni::errors::Result<()> {
                    let group = env.new_string("microphone")?;
                    env.call_static_method(
                        "droiduin/app/Permissions",
                        "recordAccess",
                        "(Ljava/lang/String;)V",
                        &[JValue::Object(&group)],
                    )?;
                    Ok(())
                })?;
                webview::Microphone::Live
            }
            1 | 2 => webview::Microphone::Silence,
            _ => webview::Microphone::Denied,
        })
    })();
    result.unwrap_or_else(|_| {
        if env.exception_check().unwrap_or(false) {
            _ = env.exception_describe();
            _ = env.exception_clear();
        }
        eprintln!("webview: asking for the microphone answer failed");
        webview::Microphone::Denied
    })
}

/// A null `username` cancels.
extern "system" fn auth_reply(
    mut env: JNIEnv,
    _: JClass,
    id: jint,
    username: JString,
    password: JString,
) {
    let username = (!username.is_null()).then(|| string(&mut env, &username));
    let password = string(&mut env, &password);
    webview::send(&Request::AuthReply {
        id: id as u32,
        username,
        password,
    });
}

extern "system" fn clear_ssl_preferences(_: JNIEnv, _: JClass) {
    webview::send(&Request::ClearSslPreferences {});
}

/// An empty `origin` deletes every origin's storage.
extern "system" fn delete_storage(mut env: JNIEnv, _: JClass, origin: JString) {
    let origin = string(&mut env, &origin);
    webview::send(&Request::DeleteStorage { origin });
}

/// Where each `PrintPdf` (view, id) writes its PDF: a copy of the app's descriptor, until its
/// `Pdf` event.
static PRINTS: Mutex<Vec<(u32, u32, OwnedFd)>> = Mutex::new(Vec::new());

/// Asks for the page as a PDF, written to `fd` (the app's, borrowed for this call) when it
/// comes; the `Pdf` event says whether it was.
#[allow(clippy::too_many_arguments)]
extern "system" fn print_pdf(
    _: JNIEnv,
    _: JClass,
    view: jint,
    id: jint,
    fd: jint,
    width: jfloat,
    height: jfloat,
    top: jfloat,
    bottom: jfloat,
    left: jfloat,
    right: jfloat,
) {
    let (view, id) = (view as u32, id as u32);
    // SAFETY: the Java caller keeps its ParcelFileDescriptor open during the call.
    match unsafe { BorrowedFd::borrow_raw(fd) }.try_clone_to_owned() {
        Ok(fd) => PRINTS
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .push((view, id, fd)),
        Err(e) => {
            return deliver(Event::Pdf {
                view,
                id,
                data: Vec::new(),
                error: e.to_string(),
            });
        }
    }
    webview::send(&Request::PrintPdf {
        view,
        id,
        width,
        height,
        top,
        bottom,
        left,
        right,
    });
}

/// Writes the PDF of `PrintPdf` (view, id) to its descriptor: empty when written, else why
/// not.
fn write_pdf(view: u32, id: u32, data: &[u8], error: &str) -> String {
    let fd = {
        let mut prints = PRINTS.lock().unwrap_or_else(|e| e.into_inner());
        let at = prints.iter().position(|p| p.0 == view && p.1 == id);
        at.map(|i| prints.swap_remove(i).2)
    };
    let Some(fd) = fd else {
        return "no file to write the PDF to".into();
    };
    if !error.is_empty() {
        return error.to_owned();
    }
    match std::fs::File::from(fd).write_all(data) {
        Ok(()) => String::new(),
        Err(e) => e.to_string(),
    }
}

/// The classes and methods the bridge calls, looked up once (calls are a hot path: pages may
/// make thousands).
struct BridgeJni {
    host: GlobalRef,
    undefined: GlobalRef,
    object: GlobalRef,
    boolean: GlobalRef,
    double: GlobalRef,
    number: GlobalRef,
    string: GlobalRef,
    bridge_context: JStaticMethodID,
    bridge_call: JStaticMethodID,
    boolean_of: JStaticMethodID,
    double_of: JStaticMethodID,
    boolean_value: JMethodID,
    double_value: JMethodID,
}

impl BridgeJni {
    fn new(env: &mut JNIEnv) -> jni::errors::Result<BridgeJni> {
        let mut class = |name: &str| {
            let c = env.find_class(name)?;
            env.new_global_ref(c)
        };
        let (host, object, boolean, double, number, string) = (
            class(CLASS)?,
            class("java/lang/Object")?,
            class("java/lang/Boolean")?,
            class("java/lang/Double")?,
            class("java/lang/Number")?,
            class("java/lang/String")?,
        );
        let undefined = env
            .get_static_field(&host, "UNDEFINED", "Ljava/lang/Object;")?
            .l()?;
        Ok(BridgeJni {
            undefined: env.new_global_ref(undefined)?,
            bridge_context: env.get_static_method_id(
                &host,
                "bridgeContext",
                "(ILjava/lang/String;)Ljava/lang/String;",
            )?,
            bridge_call: env.get_static_method_id(
                &host,
                "bridgeCall",
                "(ILjava/lang/String;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;",
            )?,
            boolean_of: env.get_static_method_id(&boolean, "valueOf", "(Z)Ljava/lang/Boolean;")?,
            double_of: env.get_static_method_id(&double, "valueOf", "(D)Ljava/lang/Double;")?,
            boolean_value: env.get_method_id(&boolean, "booleanValue", "()Z")?,
            double_value: env.get_method_id(&number, "doubleValue", "()D")?,
            host,
            object,
            boolean,
            double,
            number,
            string,
        })
    }

    /// `class.method(args)`, a static method returning an object.
    ///
    /// # Safety
    /// `method` is a static method of `class` taking `args` and returning an object.
    unsafe fn call_static<'local>(
        env: &mut JNIEnv<'local>,
        class: &GlobalRef,
        method: JStaticMethodID,
        args: &[jvalue],
    ) -> jni::errors::Result<JObject<'local>> {
        // SAFETY: see above.
        unsafe { env.call_static_method_unchecked(class, method, ReturnType::Object, args) }?.l()
    }
}

/// The JavaBridge thread: serves the bridge until it fails (returns at once if the helper
/// never started or another thread serves it).
extern "system" fn bridge_serve(mut env: JNIEnv, _: JClass) {
    let Some(server) = webview::take_bridge() else {
        return;
    };
    let jni = match BridgeJni::new(&mut env) {
        Ok(j) => j,
        Err(e) => {
            _ = env.exception_clear();
            eprintln!("webview: no JavaScript bridge: {e}");
            return;
        }
    };
    let error = server.serve(|request| {
        let reply = env.with_local_frame(16, |env| {
            Ok::<_, jni::errors::Error>(bridge_request(env, &jni, request))
        });
        reply.unwrap_or_else(|e| BridgeReply::Error {
            message: e.to_string(),
        })
    });
    eprintln!("webview: the JavaScript bridge stopped: {error}");
}

/// Answers one bridge request through Java.
fn bridge_request(env: &mut JNIEnv, jni: &BridgeJni, request: BridgeRequest) -> BridgeReply {
    let result = match request {
        BridgeRequest::Context { view, origin, .. } => bridge_context(env, jni, view, &origin),
        BridgeRequest::Call {
            view,
            object,
            method,
            args,
        } => bridge_call(env, jni, view, &object, &method, &args)
            .map(|value| BridgeReply::Value { value }),
        BridgeRequest::Connect {} | BridgeRequest::PopupContext { .. } => {
            Err(jni::errors::Error::JavaException)
        }
    };
    result.unwrap_or_else(|_| BridgeReply::Error {
        message: java_exception(env).unwrap_or_else(|| "Java bridge failure".into()),
    })
}

/// `WebViewHost.bridgeContext(view, origin)`: a line of two flags, `1` or `0` for DOM storage
/// then for multiple windows, a line of the web message listeners' names for `origin`, then one
/// line per object, its name and methods; names are separated by tabs.
fn bridge_context(
    env: &mut JNIEnv,
    jni: &BridgeJni,
    view: u32,
    origin: &str,
) -> jni::errors::Result<BridgeReply> {
    let origin = env.new_string(origin)?;
    // SAFETY: bridgeContext(int, String) returns a String.
    let text = unsafe {
        BridgeJni::call_static(
            env,
            &jni.host,
            jni.bridge_context,
            &[jvalue { i: view as i32 }, jvalue { l: origin.as_raw() }],
        )
    }?;
    let text = string(env, &JString::from(text));
    let mut lines = text.lines();
    let flags = lines.next().unwrap_or_default().as_bytes();
    let (dom_storage, multiple_windows) =
        (flags.first() == Some(&b'1'), flags.get(1) == Some(&b'1'));
    let listeners = lines
        .next()
        .unwrap_or_default()
        .split('\t')
        .filter(|n| !n.is_empty())
        .map(str::to_owned)
        .collect();
    let objects = lines
        .filter_map(|line| {
            let mut parts = line.split('\t');
            let name = parts.next().filter(|n| !n.is_empty())?;
            Some(JsObject {
                name: name.to_owned(),
                methods: parts.map(str::to_owned).collect(),
            })
        })
        .collect();
    Ok(BridgeReply::Context {
        view,
        dom_storage,
        multiple_windows,
        objects,
        listeners,
    })
}

fn bridge_call(
    env: &mut JNIEnv,
    jni: &BridgeJni,
    view: u32,
    object: &str,
    method: &str,
    args: &[JsValue],
) -> jni::errors::Result<JsValue> {
    let array = env.new_object_array(args.len() as i32, &jni.object, JObject::null())?;
    for (i, arg) in args.iter().enumerate() {
        // SAFETY: valueOf(boolean) and valueOf(double) return their boxes.
        let value = match arg {
            JsValue::Undefined => env.new_local_ref(&jni.undefined)?,
            JsValue::Null => JObject::null(),
            JsValue::Bool(b) => unsafe {
                BridgeJni::call_static(
                    env,
                    &jni.boolean,
                    jni.boolean_of,
                    &[jvalue { z: u8::from(*b) }],
                )
            }?,
            JsValue::Number(n) => unsafe {
                BridgeJni::call_static(env, &jni.double, jni.double_of, &[jvalue { d: *n }])
            }?,
            JsValue::String(s) => env.new_string(s)?.into(),
        };
        env.set_object_array_element(&array, i as i32, value)?;
    }
    let (object, method) = (env.new_string(object)?, env.new_string(method)?);
    // SAFETY: bridgeCall(int, String, String, Object[]) returns an Object.
    let result = unsafe {
        BridgeJni::call_static(
            env,
            &jni.host,
            jni.bridge_call,
            &[
                jvalue { i: view as i32 },
                jvalue { l: object.as_raw() },
                jvalue { l: method.as_raw() },
                jvalue { l: array.as_raw() },
            ],
        )
    }?;
    js_value(env, jni, result)
}

/// A Java value as a bridge value: `UNDEFINED` (void), null, booleans, numbers and strings;
/// other objects are `undefined`.
fn js_value(env: &mut JNIEnv, jni: &BridgeJni, v: JObject) -> jni::errors::Result<JsValue> {
    Ok(if v.is_null() {
        JsValue::Null
    } else if env.is_same_object(&v, &jni.undefined)? {
        JsValue::Undefined
    } else if env.is_instance_of(&v, &jni.boolean)? {
        // SAFETY: booleanValue()Z of a Boolean.
        let b = unsafe {
            env.call_method_unchecked(
                &v,
                jni.boolean_value,
                ReturnType::Primitive(Primitive::Boolean),
                &[],
            )
        };
        JsValue::Bool(b?.z()?)
    } else if env.is_instance_of(&v, &jni.number)? {
        // SAFETY: doubleValue()D of a Number.
        let d = unsafe {
            env.call_method_unchecked(
                &v,
                jni.double_value,
                ReturnType::Primitive(Primitive::Double),
                &[],
            )
        };
        JsValue::Number(d?.d()?)
    } else if env.is_instance_of(&v, &jni.string)? {
        JsValue::String(string(env, &JString::from(v)))
    } else {
        JsValue::Undefined
    })
}

/// The message of the pending Java exception (cleared), if any.
fn java_exception(env: &mut JNIEnv) -> Option<String> {
    let throwable = env.exception_occurred().ok()?;
    if throwable.is_null() {
        return None;
    }
    _ = env.exception_clear();
    let message = env
        .call_method(&throwable, "getMessage", "()Ljava/lang/String;", &[])
        .and_then(|m| m.l());
    match message {
        Ok(m) if !m.is_null() => Some(string(env, &JString::from(m))),
        _ => {
            _ = env.exception_clear();
            Some("Java exception was raised during method invocation".into())
        }
    }
}

/// Hands an event to `WebViewHost.onEvent(view, kind, a, b, s1, s2)` (reader thread), `kind`
/// being [`Event::kind`]:
///
/// | event | a | b | s1 | s2 |
/// |---|---|---|---|---|
/// | Ready | | | error (null if none) | |
/// | Frame | | | | |
/// | PageStarted, PageFinished | | | url | |
/// | Progress | percent | | | |
/// | Title | | | title | |
/// | State | loading 1, back 2, forward 4 | | url | |
/// | LoadError | code | main frame | url | description |
/// | ShouldOverride | id | main 1, gesture 2, redirect 4 | url | method |
/// | JsResult | id | | json | |
/// | Console | level | line | message | source |
/// | AssetRequest | id | | url | |
/// | InterceptRequest | id | main frame | url | method, then a line per header |
/// | FindResult | ordinal | count << 1, 1 once done | | |
/// | JsDialog | id | kind | message | default text |
/// | HttpAuth | id | proxy | host | realm |
/// | Copied | | | text | |
/// | ContextMenu | flags | x << 16 \| y (clamped to 0..65535) | | |
/// | CreateWindow | dialog 1, gesture 2 | popup id | url | |
/// | CloseWindow | | | | |
/// | VisitedHistory | reload | | url | |
/// | PermissionRequest | id | resources | origin | |
/// | PermissionCanceled | id | | | |
/// | MediaAccess | video 1, audio 2 | | | |
/// | WebMessage | document | main frame | data | frame, origin and listener, a line each |
///
/// `SslError` and `History` carry bytes and lists: they go to `WebViewHost.onSslError` and
/// `onHistory` instead.
/// | Pdf | id | written | error (null if none) | |
fn deliver(event: Event) {
    let Some(vm) = VM.get() else { return };
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    match event {
        Event::SslError {
            view,
            id,
            url,
            error,
            certificate,
        } => {
            let result = env.with_local_frame(4, |env| -> jni::errors::Result<()> {
                let url = env.new_string(url)?;
                let cert = env.byte_array_from_slice(&certificate)?;
                env.call_static_method(
                    CLASS,
                    "onSslError",
                    "(IILjava/lang/String;I[B)V",
                    &[
                        JValue::Int(view as i32),
                        JValue::Int(id as i32),
                        JValue::Object(&url),
                        JValue::Int(error),
                        JValue::Object(&cert),
                    ],
                )?;
                Ok(())
            });
            return report_failure(&mut env, result);
        }
        Event::History {
            view,
            current,
            urls,
            original_urls,
            titles,
            certificate,
        } => {
            let result = env.with_local_frame(8, |env| -> jni::errors::Result<()> {
                let urls = string_array(env, &urls)?;
                let originals = string_array(env, &original_urls)?;
                let titles = string_array(env, &titles)?;
                let cert = env.byte_array_from_slice(&certificate)?;
                env.call_static_method(
                    CLASS,
                    "onHistory",
                    "(II[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[B)V",
                    &[
                        JValue::Int(view as i32),
                        JValue::Int(current),
                        JValue::Object(&urls),
                        JValue::Object(&originals),
                        JValue::Object(&titles),
                        JValue::Object(&cert),
                    ],
                )?;
                Ok(())
            });
            return report_failure(&mut env, result);
        }
        _ => {}
    }
    let flags = |bits: &[bool]| {
        bits.iter()
            .enumerate()
            .fold(0, |f, (i, &b)| f | (i32::from(b) << i))
    };
    let head = match &event {
        Event::InterceptRequest {
            method, headers, ..
        } => format!("{method}\n{headers}"),
        Event::WebMessage {
            frame,
            origin,
            listener,
            ..
        } => format!("{frame}\n{origin}\n{listener}"),
        _ => String::new(),
    };
    let pdf_error = match &event {
        Event::Pdf {
            view,
            id,
            data,
            error,
        } => write_pdf(*view, *id, data, error),
        _ => String::new(),
    };
    let (view, a, b, s1, s2): (u32, i32, i32, Option<&str>, &str) = match &event {
        Event::Ready { error } => (0, 0, 0, (!error.is_empty()).then_some(&error[..]), ""),
        Event::Frame { view, .. } => (*view, 0, 0, None, ""),
        Event::PageStarted { view, url } => (*view, 0, 0, Some(url), ""),
        Event::PageFinished { view, url } => (*view, 0, 0, Some(url), ""),
        Event::Progress { view, percent } => (*view, *percent as i32, 0, None, ""),
        Event::Title { view, title } => (*view, 0, 0, Some(title), ""),
        Event::State {
            view,
            url,
            loading,
            can_back,
            can_forward,
        } => (
            *view,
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
        } => (*view, *code, i32::from(*main_frame), Some(url), description),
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
            *id as i32,
            flags(&[*main_frame, *gesture, *redirect]),
            Some(url),
            method,
        ),
        Event::JsResult { view, id, json } => (*view, *id as i32, 0, Some(json), ""),
        Event::Console {
            view,
            level,
            message,
            source,
            line,
        } => (
            *view,
            i32::from(*level),
            *line as i32,
            Some(message),
            source,
        ),
        Event::AssetRequest { id, url } => (0, *id as i32, 0, Some(url), ""),
        Event::InterceptRequest {
            view,
            id,
            url,
            main_frame,
            ..
        } => (
            *view,
            *id as i32,
            i32::from(*main_frame),
            Some(url),
            &head[..],
        ),
        Event::Cursor { view, icon } => (*view, *icon, 0, None, ""),
        Event::Pdf { view, id, .. } => (
            *view,
            *id as i32,
            i32::from(pdf_error.is_empty()),
            (!pdf_error.is_empty()).then_some(&pdf_error[..]),
            "",
        ),
        Event::FindResult {
            view,
            ordinal,
            count,
            done,
        } => (
            *view,
            *ordinal as i32,
            (*count as i32) << 1 | i32::from(*done),
            None,
            "",
        ),
        Event::JsDialog {
            view,
            id,
            kind,
            message,
            default_text,
            ..
        } => (
            *view,
            *id as i32,
            i32::from(*kind),
            Some(message),
            default_text,
        ),
        Event::HttpAuth {
            view,
            id,
            host,
            realm,
            proxy,
        } => (*view, *id as i32, i32::from(*proxy), Some(host), realm),
        Event::Copied { view, text } => (*view, 0, 0, Some(text), ""),
        Event::VisitedHistory { view, url, reload } => {
            (*view, i32::from(*reload), 0, Some(url), "")
        }
        Event::CreateWindow {
            view,
            id,
            key,
            url,
            dialog,
            gesture,
        } => {
            popup_keys().lock().unwrap().insert(*id, *key);
            webview::bridge_keys().register_popup(*id, *key);
            (
                *view,
                flags(&[*dialog, *gesture]),
                *id as i32,
                Some(url),
                "",
            )
        }
        Event::CloseWindow { view } => (*view, 0, 0, None, ""),
        Event::PermissionRequest {
            view,
            id,
            origin,
            resources,
        } => (*view, *id as i32, *resources as i32, Some(origin), ""),
        Event::PermissionCanceled { view, id } => (*view, *id as i32, 0, None, ""),
        Event::MediaAccess { view, video, audio } => (*view, flags(&[*video, *audio]), 0, None, ""),
        Event::WebMessage {
            view,
            document,
            main_frame,
            data,
            ..
        } => (
            *view,
            *document,
            i32::from(*main_frame),
            Some(data),
            &head[..],
        ),
        Event::ContextMenu { view, x, y, flags } => {
            let c = |v: &i32| (*v).clamp(0, 0xffff);
            (*view, *flags as i32, c(x) << 16 | c(y), None, "")
        }
        Event::Buffer { .. }
        | Event::Cookies { .. }
        | Event::CookieDone { .. }
        | Event::SslError { .. }
        | Event::History { .. } => return,
    };
    let kind = i32::from(event.kind());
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
    report_failure(&mut env, result);
}

fn string_array<'local>(
    env: &mut JNIEnv<'local>,
    items: &[String],
) -> jni::errors::Result<JObject<'local>> {
    let array = env.new_object_array(items.len() as i32, "java/lang/String", JObject::null())?;
    for (i, item) in items.iter().enumerate() {
        let s = env.new_string(item)?;
        env.set_object_array_element(&array, i as i32, &s)?;
        env.delete_local_ref(s)?;
    }
    Ok(array.into())
}

fn report_failure(env: &mut JNIEnv, result: jni::errors::Result<()>) {
    if result.is_err() {
        if env.exception_check().unwrap_or(false) {
            _ = env.exception_describe();
            _ = env.exception_clear();
        }
        eprintln!("webview: delivering an event to Java failed");
    }
}

#[cfg(test)]
mod tests {
    use ::webview::protocol::{
        Event, dialog, edit, key, menu, mouse, nav, resource, settings, touch,
    };

    const JAVA: &str = include_str!("../../../../framework/src/android/webkit/WebViewHost.java");

    /// `WebViewHost`'s `static final int` constants: name and value.
    fn java_constants() -> Vec<(&'static str, u32)> {
        JAVA.lines()
            .filter_map(|l| l.trim().strip_prefix("static final int "))
            .filter_map(|l| {
                let (name, value) = l.strip_suffix(';')?.split_once(" = ")?;
                Some((name, value.parse().ok()?))
            })
            .collect()
    }

    #[test]
    fn webviewhost_mirrors_the_protocol() {
        let java = java_constants();
        // Every EV_* is the kind of the event of that name (EV_PAGE_STARTED: PageStarted).
        let events: Vec<_> = java.iter().filter(|(n, _)| n.starts_with("EV_")).collect();
        assert!(events.len() >= 11, "found {events:?}");
        for (name, value) in events {
            let camel: String = name[3..]
                .split('_')
                .map(|w| w[..1].to_owned() + &w[1..].to_ascii_lowercase())
                .collect();
            let kind = Event::KINDS.iter().find(|(_, n)| *n == camel);
            assert_eq!(kind.map(|k| u32::from(k.0)), Some(*value), "{name}");
        }
        let expected = [
            ("NAV_RELOAD", u32::from(nav::RELOAD)),
            ("NAV_STOP", u32::from(nav::STOP)),
            ("NAV_BACK", u32::from(nav::BACK)),
            ("NAV_FORWARD", u32::from(nav::FORWARD)),
            ("MOUSE_MOVE", u32::from(mouse::MOVE)),
            ("MOUSE_DOWN", u32::from(mouse::DOWN)),
            ("MOUSE_UP", u32::from(mouse::UP)),
            ("MOUSE_LEAVE", u32::from(mouse::LEAVE)),
            ("MOUSE_WHEEL", u32::from(mouse::WHEEL)),
            ("MOUSE_SWIPE_BEGIN", u32::from(mouse::SWIPE_BEGIN)),
            ("MOUSE_SWIPE", u32::from(mouse::SWIPE)),
            ("MOUSE_SWIPE_END", u32::from(mouse::SWIPE_END)),
            ("TOUCH_RELEASED", u32::from(touch::RELEASED)),
            ("TOUCH_PRESSED", u32::from(touch::PRESSED)),
            ("TOUCH_MOVED", u32::from(touch::MOVED)),
            ("TOUCH_CANCELLED", u32::from(touch::CANCELLED)),
            ("BUTTON_LEFT", u32::from(mouse::LEFT)),
            ("BUTTON_MIDDLE", u32::from(mouse::MIDDLE)),
            ("BUTTON_RIGHT", u32::from(mouse::RIGHT)),
            ("KEY_DOWN", u32::from(key::DOWN)),
            ("KEY_UP", u32::from(key::UP)),
            ("SET_JAVASCRIPT", settings::JAVASCRIPT),
            ("SET_DOM_STORAGE", settings::DOM_STORAGE),
            ("SET_LOAD_IMAGES", settings::LOAD_IMAGES),
            ("SET_BLOCK_NETWORK_IMAGE", settings::BLOCK_NETWORK_IMAGE),
            ("SET_BLOCK_NETWORK_LOADS", settings::BLOCK_NETWORK_LOADS),
            ("SET_MULTIPLE_WINDOWS", settings::MULTIPLE_WINDOWS),
            ("SET_DARK", settings::DARK),
            ("SET_FORCE_DARK", settings::FORCE_DARK),
            ("SET_INTERCEPT", settings::INTERCEPT),
            ("DIALOG_ALERT", u32::from(dialog::ALERT)),
            ("DIALOG_CONFIRM", u32::from(dialog::CONFIRM)),
            ("DIALOG_PROMPT", u32::from(dialog::PROMPT)),
            ("DIALOG_BEFORE_UNLOAD", u32::from(dialog::BEFORE_UNLOAD)),
            ("EDIT_CUT", u32::from(edit::CUT)),
            ("EDIT_COPY", u32::from(edit::COPY)),
            ("EDIT_PASTE", u32::from(edit::PASTE)),
            ("EDIT_SELECT_ALL", u32::from(edit::SELECT_ALL)),
            ("MENU_EDITABLE", menu::EDITABLE),
            ("MENU_SELECTION", menu::SELECTION),
            ("RESOURCE_VIDEO_CAPTURE", resource::VIDEO_CAPTURE),
            ("RESOURCE_AUDIO_CAPTURE", resource::AUDIO_CAPTURE),
            ("RESOURCE_PROTECTED_MEDIA_ID", resource::PROTECTED_MEDIA_ID),
        ];
        for (name, value) in expected {
            assert_eq!(
                java.iter().find(|(n, _)| *n == name).map(|c| c.1),
                Some(value),
                "{name}"
            );
        }
    }
}
