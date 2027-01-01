//! The helper in Chromium's renderer processes (CEF's render process handler, inside the
//! sandbox): the page side of `addJavascriptInterface` and of the DOM storage setting.
//!
//! At every new script context (a frame's document, main frame and subframes alike, as on
//! Android) the renderer asks the app over the bridge (`webview::bridge`, design there) what
//! the context gets ([`BridgeRequest::Context`]): the injected objects with their
//! `@JavascriptInterface` methods, the web message listeners for its origin (`web_message`), and
//! whether DOM storage is on. Each object becomes a global
//! whose methods are native functions; a call converts its arguments, blocks on the bridge
//! until the app's JavaBridge thread answers, and returns the value or throws. Changes on the
//! app side take effect at the next page load, as on Android. With DOM storage off,
//! `localStorage` and `sessionStorage` are null. Without multiple-window support, the context
//! first runs `single_window.js`, which makes new-window requests load in the view as Blink
//! does on Android.
//!
//! The renderer learns which app view a browser belongs to, and the view's bridge key, from
//! the browser's `extra_info` (`{"view": id, "bridge_key": hex}`, set by `browser`); the key
//! is what lets this renderer's connection reach the view's objects (`webview::bridge`). The zygote opens the broker connection
//! ([`connect_broker`]) before it is sandboxed; renderers inherit it and open their own bridge
//! socket on first use. Every context also gets `webauthn`'s request guard.

use std::{
    collections::{HashMap, hash_map::Entry},
    os::fd::{AsFd, OwnedFd},
    sync::{Mutex, OnceLock},
};

use webview::{
    bridge::{self, Client},
    protocol::{BridgeReply, BridgeRequest, JsValue},
};

use crate::{
    cef::{self, CefStr, Object, Ref, call, set_string, userfree, *},
    web_message,
};

/// The `extra_info` key naming a browser's view.
pub const VIEW_KEY: &str = "view";
/// The `extra_info` key naming a native popup's pending id until claimed.
pub const POPUP_KEY: &str = "popup";
/// The `extra_info` key of the view's bridge key (32 hex digits).
pub const BRIDGE_KEY: &str = "bridge_key";

static BROKER: OnceLock<OwnedFd> = OnceLock::new();

#[derive(Clone, Copy)]
enum BrowserTarget {
    View(u32),
    Popup(u32),
}

/// A browser with pages in this process.
struct Hosted {
    target: BrowserTarget,
    bridge_key: u128,
    /// CEF's objects for it here. A page that replaces another within the process comes with
    /// its own, created before the old page's is destroyed.
    instances: u32,
}

#[derive(Default)]
struct Renderer {
    /// By CEF browser id.
    views: HashMap<i32, Hosted>,
    /// This renderer's bridge socket, opened on first use.
    client: Option<Client>,
}

static RENDERER: Mutex<Option<Renderer>> = Mutex::new(None);

fn with<R>(f: impl FnOnce(&mut Renderer) -> R) -> R {
    let mut guard = RENDERER.lock().unwrap_or_else(|e| e.into_inner());
    f(guard.get_or_insert_with(Renderer::default))
}

/// In the zygote, before Chromium runs: connects to the app's bridge socket, if it named one.
pub fn connect_broker() {
    let Some(path) = std::env::var_os(bridge::ENV).filter(|p| !p.is_empty()) else {
        return;
    };
    match bridge::connect(path.as_ref()) {
        Ok(fd) => _ = BROKER.set(fd),
        Err(e) => eprintln!("webview: cannot reach the app's JavaScript bridge: {e}"),
    }
}

/// Calls the app over this renderer's bridge socket.
fn call(request: &BridgeRequest) -> Result<BridgeReply, String> {
    with(|r| {
        if r.client.is_none() {
            let broker = BROKER.get().ok_or("the JavaScript bridge is unavailable")?;
            r.client = Some(Client::open(broker.as_fd()).map_err(|e| e.to_string())?);
        }
        let client = r.client.as_mut().expect("opened above");
        client.call(request).map_err(|e| {
            r.client = None;
            format!("the JavaScript bridge failed: {e}")
        })
    })
}

/// Our render process handler (one per process).
pub fn handler() -> *mut cef_render_process_handler_t {
    struct Handler(*mut cef_render_process_handler_t);
    // SAFETY: our own object, reference counted atomically.
    unsafe impl Send for Handler {}
    unsafe impl Sync for Handler {}
    static HANDLER: OnceLock<Handler> = OnceLock::new();
    let handler = HANDLER.get_or_init(|| {
        Handler(Object::create(
            cef_render_process_handler_t {
                on_browser_created: Some(on_browser_created),
                on_browser_destroyed: Some(on_browser_destroyed),
                on_context_created: Some(on_context_created),
                on_context_released: Some(on_context_released),
                on_process_message_received: Some(on_process_message_received),
                ..Default::default()
            },
            (),
        ))
    });
    // SAFETY: the static keeps one reference; CEF gets another.
    unsafe { Object::<_, ()>::share(handler.0) }
}

/// Drops the references CEF passed to a callback.
macro_rules! release {
    ($($p:expr),*) => {
        // SAFETY: callback arguments carry one reference each, ours to release.
        $(drop(unsafe { Ref::own($p) });)*
    };
}

unsafe extern "C" fn on_browser_created(
    _: *mut cef_render_process_handler_t,
    browser: *mut cef_browser_t,
    extra_info: *mut cef_dictionary_value_t,
) {
    let id = call!(browser, get_identifier);
    if !extra_info.is_null() {
        let (view, popup, key) = (
            CefStr::new(VIEW_KEY),
            CefStr::new(POPUP_KEY),
            CefStr::new(BRIDGE_KEY),
        );
        let raw_key = userfree(call!(extra_info, get_string, key.as_ptr()));
        if let Ok(key) = u128::from_str_radix(&raw_key, 16) {
            let target = if call!(extra_info, has_key, view.as_ptr()) != 0 {
                Some(BrowserTarget::View(
                    call!(extra_info, get_int, view.as_ptr()) as u32,
                ))
            } else if call!(extra_info, has_key, popup.as_ptr()) != 0 {
                Some(BrowserTarget::Popup(
                    call!(extra_info, get_int, popup.as_ptr()) as u32,
                ))
            } else {
                None
            };
            if let Some(target) = target {
                with(|r| {
                    let instances = r.views.get(&id).map_or(0, |h| h.instances) + 1;
                    let hosted = Hosted {
                        target,
                        bridge_key: key,
                        instances,
                    };
                    r.views.insert(id, hosted);
                });
            }
        }
    }
    release!(browser, extra_info);
}

unsafe extern "C" fn on_browser_destroyed(
    _: *mut cef_render_process_handler_t,
    browser: *mut cef_browser_t,
) {
    let id = call!(browser, get_identifier);
    release!(browser);
    with(|r| {
        if let Entry::Occupied(mut hosted) = r.views.entry(id) {
            hosted.get_mut().instances -= 1;
            if hosted.get().instances == 0 {
                hosted.remove();
            }
        }
    });
}

unsafe extern "C" fn on_context_created(
    _: *mut cef_render_process_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    context: *mut cef_v8_context_t,
) {
    let id = call!(browser, get_identifier);
    release!(browser);
    // SAFETY: callback arguments; ours to release.
    let (Some(context), Some(frame)) = (unsafe { (Ref::own(context), Ref::own(frame)) }) else {
        return;
    };
    crate::webauthn::install(context.get());
    // Without a bridge (the app said why) the page gets nothing else injected.
    let Some((target, key)) = with(|r| r.views.get(&id).map(|h| (h.target, h.bridge_key)))
        .filter(|_| BROKER.get().is_some())
    else {
        return;
    };
    let origin = web_message::context_origin(context.get());
    let request = match target {
        BrowserTarget::View(view) => BridgeRequest::Context {
            view,
            key,
            origin: origin.clone(),
        },
        BrowserTarget::Popup(popup) => BridgeRequest::PopupContext {
            popup,
            key,
            origin: origin.clone(),
        },
    };
    let (view, dom_storage, multiple_windows, objects, listeners) = match call(&request) {
        Ok(BridgeReply::Context {
            view,
            dom_storage,
            multiple_windows,
            objects,
            listeners,
        }) => {
            if matches!(target, BrowserTarget::Popup(..)) {
                with(|r| {
                    if let Some(h) = r.views.get_mut(&id) {
                        h.target = BrowserTarget::View(view);
                    }
                });
            }
            (view, dom_storage, multiple_windows, objects, listeners)
        }
        Ok(_) => return,
        Err(e) => {
            eprintln!("webview: {e}");
            return;
        }
    };
    // SAFETY: get_global returns a new reference.
    let Some(global) = (unsafe { Ref::own(call!(context.get(), get_global)) }) else {
        return;
    };
    let g = global.get();
    if !multiple_windows {
        drop(eval(context.get(), include_str!("single_window.js")));
    }
    let fixed = V8_PROPERTY_ATTRIBUTE_READONLY | V8_PROPERTY_ATTRIBUTE_DONTDELETE;
    if !dom_storage {
        for name in ["localStorage", "sessionStorage"] {
            set(g, name, value(&JsValue::Null), fixed);
        }
    }
    web_message::install(&context, &frame, &origin, &listeners);
    for object in objects {
        // SAFETY: returns a new reference, owned by `target` until handed to CEF.
        let target = unsafe {
            cef::lib().cef_v8_value_create_object(std::ptr::null_mut(), std::ptr::null_mut())
        };
        if target.is_null() {
            continue;
        }
        let handler = Object::create(
            cef_v8_handler_t {
                execute: Some(execute),
                ..Default::default()
            },
            Target {
                view,
                object: object.name.clone(),
            },
        );
        for method in &object.methods {
            let name = CefStr::new(method);
            // SAFETY: CEF takes the handler reference `share` adds and returns a new one.
            let function = unsafe {
                cef::lib().cef_v8_value_create_function(
                    name.as_ptr(),
                    Object::<_, Target>::share(handler),
                )
            };
            if !function.is_null() {
                set(target, method, function, fixed);
            }
        }
        // SAFETY: the reference `create` gave us; the functions hold their own.
        unsafe { Object::<_, Target>::unref(handler) };
        set(g, &object.name, target, V8_PROPERTY_ATTRIBUTE_NONE);
    }
}

unsafe extern "C" fn on_context_released(
    _: *mut cef_render_process_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    context: *mut cef_v8_context_t,
) {
    release!(browser, frame);
    // SAFETY: a callback argument; ours to release.
    if let Some(context) = unsafe { Ref::own(context) } {
        web_message::released(&context);
    }
}

unsafe extern "C" fn on_process_message_received(
    _: *mut cef_render_process_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    _: cef_process_id_t,
    message: *mut cef_process_message_t,
) -> i32 {
    release!(browser, frame);
    // SAFETY: a callback argument; ours to release.
    let message = unsafe { Ref::own(message) };
    i32::from(message.is_some_and(|m| web_message::dispatch(m.get())))
}

/// Runs `code` in `context` and returns its value; says so on stderr if it threw.
pub fn eval(context: *mut cef_v8_context_t, code: &str) -> Option<Ref<cef_v8_value_t>> {
    let (code, url) = (CefStr::new(code), CefStr::new(""));
    let mut value = std::ptr::null_mut();
    let mut exception = std::ptr::null_mut();
    call!(
        context,
        eval,
        code.as_ptr(),
        url.as_ptr(),
        1,
        &mut value,
        &mut exception
    );
    // SAFETY: eval hands out a reference to each value it returns.
    let (value, exception) = unsafe { (Ref::own(value), Ref::own(exception)) };
    if exception.is_some() {
        eprintln!("webview: a renderer script threw");
    }
    value
}

/// Sets `object[key] = value`, giving CEF the reference `value` carries.
pub fn set(
    object: *mut cef_v8_value_t,
    key: &str,
    value: *mut cef_v8_value_t,
    attribute: cef_v8_propertyattribute_t,
) {
    if value.is_null() {
        return;
    }
    let key = CefStr::new(key);
    call!(object, set_value_bykey, key.as_ptr(), value, attribute);
}

/// The injected object a method belongs to.
struct Target {
    view: u32,
    object: String,
}

unsafe extern "C" fn execute(
    this: *mut cef_v8_handler_t,
    name: *const cef_string_t,
    object: *mut cef_v8_value_t,
    count: usize,
    arguments: *const *mut cef_v8_value_t,
    retval: *mut *mut cef_v8_value_t,
    exception: *mut cef_string_t,
) -> i32 {
    release!(object);
    // SAFETY: the handler is an `Object<_, Target>`.
    let target = unsafe { Object::<cef_v8_handler_t, Target>::state(this) };
    let args: &[*mut cef_v8_value_t] = if count == 0 || arguments.is_null() {
        &[]
    } else {
        // SAFETY: CEF passes `count` arguments, each with a reference that is ours.
        unsafe { std::slice::from_raw_parts(arguments, count) }
    };
    let args: Vec<JsValue> = args
        .iter()
        .map(|&a| {
            // SAFETY: as above.
            let a = unsafe { Ref::own(a) };
            a.map_or(JsValue::Undefined, |a| js_value(a.get()))
        })
        .collect();
    let request = BridgeRequest::Call {
        view: target.view,
        object: target.object.clone(),
        method: cef::string(name),
        args,
    };
    let result = match call(&request) {
        Ok(BridgeReply::Value { value: v }) => Ok(v),
        Ok(BridgeReply::Error { message }) => Err(message),
        Ok(_) => Err("unexpected reply from the app".into()),
        Err(e) => Err(e),
    };
    match result {
        // SAFETY: CEF passes a slot for the return value and takes its reference.
        Ok(v) => unsafe { *retval = value(&v) },
        // SAFETY: CEF passes a string to fill; it throws it as an Error.
        Err(message) => set_string(unsafe { &mut *exception }, &message),
    }
    1
}

/// A V8 value as a bridge value: primitives and strings, everything else `undefined`.
fn js_value(v: *mut cef_v8_value_t) -> JsValue {
    if call!(v, is_null) != 0 {
        JsValue::Null
    } else if call!(v, is_bool) != 0 {
        JsValue::Bool(call!(v, get_bool_value) != 0)
    } else if call!(v, is_int) != 0 {
        JsValue::Number(f64::from(call!(v, get_int_value)))
    } else if call!(v, is_uint) != 0 {
        JsValue::Number(f64::from(call!(v, get_uint_value)))
    } else if call!(v, is_double) != 0 {
        JsValue::Number(call!(v, get_double_value))
    } else if call!(v, is_string) != 0 {
        JsValue::String(userfree(call!(v, get_string_value)))
    } else {
        JsValue::Undefined
    }
}

/// A new V8 value (one reference, for the caller to give away).
pub fn value(v: &JsValue) -> *mut cef_v8_value_t {
    let cef = cef::lib();
    // SAFETY: each returns a new value with one reference.
    unsafe {
        match v {
            JsValue::Undefined => cef.cef_v8_value_create_undefined(),
            JsValue::Null => cef.cef_v8_value_create_null(),
            JsValue::Bool(b) => cef.cef_v8_value_create_bool(i32::from(*b)),
            JsValue::Number(n) => cef.cef_v8_value_create_double(*n),
            JsValue::String(s) => {
                let s = CefStr::new(s);
                cef.cef_v8_value_create_string(s.as_ptr())
            }
        }
    }
}
