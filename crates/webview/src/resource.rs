//! Responses the app serves instead of the network: the page `loadDataWithBaseURL` put at its
//! base URL, and `file:///android_asset/` and `file:///android_res/` URLs, which name files in
//! the APK (asked from the app with [`Event::AssetRequest`]). CEF calls these on its IO thread.

use std::sync::{Arc, Mutex};

use webview::protocol::{Event, Request};

use crate::{
    browser::View,
    cef::{CefStr, Object, Ref, call, userfree, *},
    server::helper,
};

/// A response body with its type.
pub struct Page {
    data: Vec<u8>,
    mime: String,
    charset: String,
}

impl Page {
    pub fn new(data: Vec<u8>, mime: String, charset: String) -> Page {
        Page {
            data,
            mime: if mime.is_empty() {
                "text/html".into()
            } else {
                mime
            },
            charset,
        }
    }
}

/// True for URLs the app's APK serves.
fn is_asset(url: &str) -> bool {
    url.starts_with("file:///android_asset/") || url.starts_with("file:///android_res/")
}

/// What a request gets: the view's data page, an asset, or the default handling.
fn source(view: &View, request: *mut cef_request_t) -> Option<Source> {
    let url = userfree(call!(request, get_url));
    if let Some(page) = view.page(&url) {
        return Some(Source::Ready(Some(page)));
    }
    is_asset(&url).then_some(Source::Asset(url))
}

enum Source {
    /// The body, or none (404).
    Ready(Option<Arc<Page>>),
    Asset(String),
}

pub unsafe extern "C" fn get_resource_request_handler(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    _: i32,
    _: i32,
    _: *const cef_string_t,
    _: *mut i32,
) -> *mut cef_resource_request_handler_t {
    // SAFETY: the request handler is an `Object<_, Arc<View>>`.
    let view = unsafe { Object::<cef_request_handler_t, Arc<View>>::state(this) }.clone();
    let ours = source(&view, request).is_some();
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
    }
    if !ours {
        return std::ptr::null_mut();
    }
    Object::create(
        cef_resource_request_handler_t {
            get_resource_handler: Some(get_resource_handler),
            ..Default::default()
        },
        view,
    )
}

unsafe extern "C" fn get_resource_handler(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
) -> *mut cef_resource_handler_t {
    // SAFETY: as above.
    let view = unsafe { Object::<cef_resource_request_handler_t, Arc<View>>::state(this) };
    let source = source(view, request);
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
    }
    let Some(source) = source else {
        return std::ptr::null_mut();
    };
    Object::create(
        cef_resource_handler_t {
            open: Some(open),
            get_response_headers: Some(get_response_headers),
            read: Some(read),
            cancel: Some(cancel),
            ..Default::default()
        },
        Arc::new(Mutex::new(Body { source, offset: 0 })),
    )
}

struct Body {
    source: Source,
    offset: usize,
}

type Handler = Object<cef_resource_handler_t, Arc<Mutex<Body>>>;

fn body<'a>(this: *mut cef_resource_handler_t) -> &'a Arc<Mutex<Body>> {
    // SAFETY: resource handlers are `Handler`s, alive while CEF calls them.
    unsafe { Handler::state(this) }
}

unsafe extern "C" fn open(
    this: *mut cef_resource_handler_t,
    request: *mut cef_request_t,
    handle_request: *mut i32,
    callback: *mut cef_callback_t,
) -> i32 {
    // SAFETY: callback arguments carry one reference each, ours.
    let (request, callback) = unsafe { (Ref::own(request), Ref::own(callback)) };
    drop(request);
    let body = body(this).clone();
    let url = match &body.lock().unwrap().source {
        Source::Ready(_) => None,
        Source::Asset(url) => Some(url.clone()),
    };
    let Some(url) = url else {
        // SAFETY: CEF passes a flag to set.
        unsafe { *handle_request = 1 };
        return 1;
    };
    // Asynchronous: continue once the app answered.
    // SAFETY: as above.
    unsafe { *handle_request = 0 };
    let id = helper().expect_reply(Box::new(move |reply| {
        let page = match reply {
            Request::AssetReply {
                data: Some(data),
                mime,
                ..
            } => Some(Arc::new(Page::new(data, mime, String::new()))),
            _ => None,
        };
        body.lock().unwrap().source = Source::Ready(page);
        if let Some(callback) = &callback {
            call!(callback.get(), cont);
        }
    }));
    helper().send(&Event::AssetRequest { id, url });
    1
}

unsafe extern "C" fn get_response_headers(
    this: *mut cef_resource_handler_t,
    response: *mut cef_response_t,
    length: *mut i64,
    _: *mut cef_string_t,
) {
    let body = body(this).lock().unwrap();
    let page = match &body.source {
        Source::Ready(Some(page)) => Some(page.clone()),
        _ => None,
    };
    drop(body);
    let (status, mime, charset, len) = match &page {
        Some(p) => (200, &p.mime[..], &p.charset[..], p.data.len() as i64),
        None => (404, "text/plain", "", 0),
    };
    let mime = CefStr::new(mime);
    let charset = CefStr::new(charset);
    call!(response, set_status, status);
    call!(response, set_mime_type, mime.as_ptr());
    call!(response, set_charset, charset.as_ptr());
    // SAFETY: CEF passes a length to fill.
    unsafe { *length = len };
}

unsafe extern "C" fn read(
    this: *mut cef_resource_handler_t,
    out: *mut std::ffi::c_void,
    capacity: i32,
    bytes_read: *mut i32,
    callback: *mut cef_resource_read_callback_t,
) -> i32 {
    // SAFETY: a callback argument; we answer synchronously and release it.
    drop(unsafe { Ref::own(callback) });
    let mut body = body(this).lock().unwrap();
    let offset = body.offset;
    let chunk = match &body.source {
        Source::Ready(Some(page)) => {
            let rest = &page.data[offset.min(page.data.len())..];
            let n = rest.len().min(capacity.max(0) as usize);
            // SAFETY: CEF's buffer holds `capacity` bytes.
            unsafe { std::ptr::copy_nonoverlapping(rest.as_ptr(), out.cast(), n) };
            n
        }
        _ => 0,
    };
    body.offset += chunk;
    // SAFETY: CEF passes a count to fill.
    unsafe { *bytes_read = chunk as i32 };
    i32::from(chunk > 0)
}

unsafe extern "C" fn cancel(_: *mut cef_resource_handler_t) {}
