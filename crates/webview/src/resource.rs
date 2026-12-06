//! What happens to each request a page makes, decided once when CEF asks (on its IO thread):
//!
//! - responses the app serves instead of the network: the page `loadDataWithBaseURL` put at
//!   its base URL, and `file:///android_asset/` and `file:///android_res/` URLs, which name
//!   files in the APK (asked from the app with [`Event::AssetRequest`]);
//! - refused requests: other `file:` URLs unless the app allows file access
//!   (`setAllowFileAccess`, off by default from targetSdk 30 as on Android); network requests
//!   without the renderer sandbox (`sandbox`), and those `blockNetworkLoads`/
//!   `blockNetworkImage` block. They get a 403 page saying why and a
//!   line in the app's log (`diagnostics`); a refused main-frame navigation is reported to
//!   the app as a load error;
//! - the extra headers `loadUrl` gave, or the body `postUrl` gave (the navigation then is a
//!   POST), applied to the main-frame navigation that follows;
//! - `X-Requested-With: <the app's package>` (from `DROIDUIN_WEBVIEW_PACKAGE`) on navigations
//!   and on same-origin subresources whose mode is `no-cors` or `same-origin` by default,
//!   unless the page set it, as Android's WebView sends it. There every request gets it
//!   (frames and subresources, XHR and `fetch` too), as a CORS-exempt header, unless the
//!   request already has one (`AwProxyingURLLoaderFactory::SetRequestedWithHeader`,
//!   `android_webview/browser/network_service/aw_proxying_url_loader_factory.cc` @ Chromium
//!   158.0.8127.18, the version of our CEF; the androidx allow-list,
//!   `setRequestedWithHeaderOriginAllowList`, no longer does anything). The name is on the
//!   network context's CORS-exempt list in our Chromium too
//!   (`StoragePartitionImpl::InitNetworkContext`), but CEF's request handler sets only
//!   ordinary headers (`CefRequestImpl::Get` writes `ResourceRequest::headers`, never
//!   `cors_exempt_headers`), in front of CORS: on a cross-origin request in CORS mode it makes
//!   a preflight the server may refuse, which Android never sends. So it goes only where CORS
//!   never looks at it ([`sends_requested_with`]): CEF tells neither a request's mode nor its
//!   initiator (only its frame), and calls the handler again at a navigation's redirect but
//!   not at a subresource's, so the header cannot come off when a same-origin `fetch`
//!   redirects to another origin (a sign-in flow's XHR does);
//! - everything else goes to the network untouched.
//!
//! With detailed logs on (`diagnostics::enabled`), every request also reports its outcome to
//! `diagnostics`: each XHR/`fetch` (when sent, then its outcome), other subresources that
//! fail, and the names of the cookies a navigation's (a frame's too) or an XHR's response or
//! redirect sets. Off, requests the helper has nothing to do with get no handler.

use std::sync::{Arc, Mutex, OnceLock};

use webview::protocol::{Event, Request, settings};

use crate::{
    browser::{NextLoad, View},
    cef::{CefStr, Object, Ref, call, clear_string, lib, string, userfree, *},
    diagnostics::{self, Url},
    sandbox,
    server::helper,
};

/// A response body with its type.
pub struct Page {
    status: i32,
    data: Vec<u8>,
    mime: String,
    charset: String,
}

impl Page {
    pub fn new(data: Vec<u8>, mime: String, charset: String) -> Page {
        Page {
            status: 200,
            data,
            mime: if mime.is_empty() {
                "text/html".into()
            } else {
                mime
            },
            charset,
        }
    }

    /// The page shown instead of refused content.
    fn refused(url: &str, why: &str) -> Page {
        let mut html = String::from(
            "<!DOCTYPE html><html><head><meta charset=utf-8><title>Webpage not available</title>\
             <meta name=viewport content=\"width=device-width\"></head><body \
             style=\"font-family:sans-serif;margin:24px\"><h2>Webpage not available</h2><p>",
        );
        escape(url, &mut html);
        html.push_str(" was not loaded: ");
        escape(why, &mut html);
        html.push_str(".</p></body></html>");
        Page {
            status: 403,
            data: html.into_bytes(),
            mime: "text/html".into(),
            charset: "utf-8".into(),
        }
    }
}

/// Appends `s` as HTML text.
fn escape(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '&' => out.push_str("&amp;"),
            '"' => out.push_str("&quot;"),
            c => out.push(c),
        }
    }
}

/// True for URLs the app's APK serves.
fn is_asset(url: &str) -> bool {
    url.starts_with("file:///android_asset/") || url.starts_with("file:///android_res/")
}

/// True for URLs that reach the network.
fn is_network(url: &str) -> bool {
    let scheme = url.split_once(':').map_or("", |(s, _)| s);
    ["http", "https", "ws", "wss", "ftp"]
        .iter()
        .any(|n| scheme.eq_ignore_ascii_case(n))
}

/// True for `file:` URLs.
fn is_file(url: &str) -> bool {
    url.split_once(':')
        .is_some_and(|(s, _)| s.eq_ignore_ascii_case("file"))
}

/// Why a request (not of the APK's assets) must not go out, if it must not: a `file:` URL
/// while the app doesn't allow file access, or a network one with no sandbox, or that the
/// view's settings (`flags`) block.
fn refusal(url: &str, flags: u32, image: bool) -> Option<&'static str> {
    if is_file(url) && flags & settings::ALLOW_FILE_ACCESS == 0 {
        Some("the app doesn't allow file access (setAllowFileAccess)")
    } else if !is_network(url) {
        None
    } else if !sandbox::remote_allowed() {
        Some(
            "remote web content needs Chromium's sandbox, which this system does not support (unprivileged user namespaces are disabled)",
        )
    } else if flags & settings::BLOCK_NETWORK_LOADS != 0 {
        Some("the app blocks network loads")
    } else if image && flags & settings::BLOCK_NETWORK_IMAGE != 0 {
        Some("the app blocks network images")
    } else {
        None
    }
}

enum Source {
    /// The body, or none (404).
    Ready(Option<Arc<Page>>),
    Asset(String),
}

/// What one request gets (see the module comment).
struct Route {
    source: Mutex<Option<Source>>,
    next: Option<NextLoad>,
    /// The app's package, for `X-Requested-With`; network requests only.
    requested_with: Option<&'static str>,
    /// For the log: the view and the request's resource type.
    view: u32,
    kind: cef_resource_type_t,
}

/// The app's package name, if the app named it.
fn package() -> Option<&'static str> {
    static PACKAGE: OnceLock<String> = OnceLock::new();
    let p = PACKAGE.get_or_init(|| std::env::var("DROIDUIN_WEBVIEW_PACKAGE").unwrap_or_default());
    (!p.is_empty()).then_some(p.as_str())
}

pub unsafe extern "C" fn get_resource_request_handler(
    this: *mut cef_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    is_navigation: i32,
    _: i32,
    _: *const cef_string_t,
    _: *mut i32,
) -> *mut cef_resource_request_handler_t {
    // SAFETY: the request handler is an `Object<_, Arc<View>>`.
    let view = unsafe { Object::<cef_request_handler_t, Arc<View>>::state(this) };
    let main_navigation = is_navigation != 0 && !frame.is_null() && call!(frame, is_main) != 0;
    let url = userfree(call!(request, get_url));
    let kind = call!(request, get_resource_type);
    let image = kind == RT_IMAGE;
    // A subresource's initiator, as far as CEF tells it: its frame's document, when that has
    // a site for cookies (none for an opaque origin: a sandboxed frame's requests are
    // cross-origin even to its own server).
    let initiator = (is_navigation == 0 && !frame.is_null())
        .then(|| {
            let site = userfree(call!(request, get_first_party_for_cookies));
            (!site.is_empty()).then(|| userfree(call!(frame, get_url)))
        })
        .flatten();
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
    }
    let mut next = None;
    let mut requested_with = None;
    let source = if let Some(page) = view.page(&url) {
        Some(Source::Ready(Some(page)))
    } else if is_asset(&url) {
        Some(Source::Asset(url))
    } else if let Some(why) = refusal(&url, view.flags(), image) {
        diagnostics::log(view.id, format_args!("refused {}: {why}", Url(&url)));
        if main_navigation {
            if !sandbox::remote_allowed() {
                eprintln!(
                    "webview: refusing remote content without a renderer sandbox: {}",
                    Url(&url)
                );
            }
            helper().send(&Event::LoadError {
                view: view.id,
                url: url.clone(),
                code: ERR_BLOCKED_BY_CLIENT,
                description: why.into(),
                main_frame: true,
            });
        }
        Some(Source::Ready(Some(Arc::new(Page::refused(&url, why)))))
    } else {
        next = main_navigation.then(|| view.take_next_load()).flatten();
        requested_with = package()
            .filter(|_| sends_requested_with(is_navigation != 0, kind, initiator.as_deref(), &url));
        // Without diagnostics, nothing to do: CEF handles the request alone.
        if next.is_none() && requested_with.is_none() && !diagnostics::enabled() {
            return std::ptr::null_mut();
        }
        None
    };
    // The outcome callbacks only log.
    let logged = diagnostics::enabled();
    Object::create(
        cef_resource_request_handler_t {
            on_before_resource_load: Some(on_before_resource_load),
            get_resource_handler: Some(get_resource_handler),
            on_resource_redirect: logged.then_some(on_resource_redirect),
            on_resource_response: logged.then_some(on_resource_response),
            on_resource_load_complete: logged.then_some(on_resource_load_complete),
            ..Default::default()
        },
        Route {
            source: Mutex::new(source),
            next,
            requested_with,
            view: view.id,
            kind,
        },
    )
}

fn route<'a>(this: *mut cef_resource_request_handler_t) -> &'a Route {
    // SAFETY: our resource request handlers are `Object<_, Route>`s, alive while CEF calls.
    unsafe { Object::<cef_resource_request_handler_t, Route>::state(this) }
}

unsafe extern "C" fn on_before_resource_load(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    callback: *mut cef_callback_t,
) -> cef_return_value_t {
    let route = route(this);
    match &route.next {
        Some(NextLoad::Headers(headers)) => {
            for (name, value) in headers.lines().filter_map(|l| l.split_once(':')) {
                set_header(request, name.trim(), value.trim(), true);
            }
        }
        Some(NextLoad::Post(data)) => post(request, data),
        None => {}
    }
    if let Some(package) = route.requested_with {
        set_header(request, "X-Requested-With", package, false);
    }
    // Sent XHRs too, so one that never gets an answer still shows.
    if route.kind == RT_XHR && diagnostics::enabled() {
        let method = userfree(call!(request, get_method));
        let url = userfree(call!(request, get_url));
        diagnostics::log(route.view, format_args!("xhr {method} {} sent", Url(&url)));
    }
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
        drop(Ref::own(callback));
    }
    RV_CONTINUE
}

unsafe extern "C" fn on_resource_redirect(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
    _: *mut cef_string_t,
) {
    log_response(route(this), request, response, ", redirected");
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe { release(browser, frame, request, response) };
}

unsafe extern "C" fn on_resource_response(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
) -> i32 {
    log_response(route(this), request, response, "");
    // SAFETY: as above.
    unsafe { release(browser, frame, request, response) };
    0
}

/// Logs requests that end without a response, or are cancelled (not for frames, whose
/// failures are load errors, nor aborted requests other than XHRs: the page moved on). CEF
/// may skip this when the page navigates away first, so responses are logged as they arrive.
unsafe extern "C" fn on_resource_load_complete(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
    status: cef_urlrequest_status_t,
    _: i64,
) {
    let route = route(this);
    let error = if response.is_null() {
        ERR_NONE
    } else {
        call!(response, get_error)
    };
    let quiet = matches!(route.kind, RT_MAIN_FRAME | RT_SUB_FRAME | RT_FAVICON)
        || (error == ERR_ABORTED && route.kind != RT_XHR);
    if status != UR_SUCCESS && !quiet {
        let method = userfree(call!(request, get_method));
        let url = userfree(call!(request, get_url));
        let what = if status == UR_CANCELED {
            "cancelled"
        } else {
            "failed"
        };
        diagnostics::log(
            route.view,
            format_args!(
                "{} {method} {} {what} (net error {error})",
                diagnostics::resource_kind(route.kind),
                Url(&url)
            ),
        );
    }
    // SAFETY: as above.
    unsafe { release(browser, frame, request, response) };
}

/// Releases the references callback arguments carry.
///
/// # Safety
/// Each argument is null or carries one reference the caller owns.
unsafe fn release(
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
) {
    // SAFETY: per the contract.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
        drop(Ref::own(response));
    }
}

/// Logs a response (or redirect, `note`): each XHR's status, other subresources' HTTP errors
/// (not frames', which are load errors), and the names of the cookies it sets for
/// navigations (frames' too) and XHRs.
fn log_response(
    route: &Route,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
    note: &str,
) {
    if response.is_null() {
        return;
    }
    let code = call!(response, get_status);
    let kind = diagnostics::resource_kind(route.kind);
    let status = route.kind == RT_XHR
        || (code >= 400 && !matches!(route.kind, RT_MAIN_FRAME | RT_SUB_FRAME | RT_FAVICON));
    let cookies = matches!(route.kind, RT_MAIN_FRAME | RT_SUB_FRAME | RT_XHR);
    let names = if cookies {
        set_cookie_names(response)
    } else {
        Vec::new()
    };
    if !status && names.is_empty() {
        return;
    }
    let url = userfree(call!(request, get_url));
    if status {
        let method = userfree(call!(request, get_method));
        let error = if code >= 400 { " (an HTTP error)" } else { "" };
        diagnostics::log(
            route.view,
            format_args!("{kind} {method} {} HTTP {code}{error}{note}", Url(&url)),
        );
    }
    if !names.is_empty() {
        diagnostics::log(
            route.view,
            format_args!("{kind} {} sets cookies {}", Url(&url), names.join(", ")),
        );
    }
}

/// The names of the cookies `response`'s `Set-Cookie` headers set (any spelling of the header
/// name: HTTP/2 sends it lowercase).
fn set_cookie_names(response: *mut cef_response_t) -> Vec<String> {
    // SAFETY: a new map, ours to free below.
    let map = unsafe { lib().cef_string_multimap_alloc() };
    call!(response, get_header_map, map);
    let mut names = Vec::new();
    // SAFETY: `map` is valid until freed; `key`/`value` receive copies we clear.
    unsafe {
        for i in 0..lib().cef_string_multimap_size(map) {
            let mut key = cef_string_t::default();
            lib().cef_string_multimap_key(map, i, &mut key);
            let cookie = string(&key).eq_ignore_ascii_case("set-cookie");
            clear_string(&mut key);
            if cookie {
                let mut value = cef_string_t::default();
                lib().cef_string_multimap_value(map, i, &mut value);
                names.push(diagnostics::cookie_name(&string(&value)).to_owned());
                clear_string(&mut value);
            }
        }
        lib().cef_string_multimap_free(map);
    }
    names
}

/// Whether request `url` (a network URL) of type `kind` gets `X-Requested-With`, `initiator`
/// being the URL of the document that makes it (when known, and of a document with a site for
/// cookies: an opaque origin has none). CORS never checks it on these:
/// - navigations, which CORS does not check;
/// - same-origin requests whose mode is `no-cors` by default (images, classic scripts,
///   stylesheets, media, plugin objects, prefetches, the favicon): to their own origin they
///   are no CORS requests, and a redirect to another origin keeps them `no-cors`; worker
///   scripts, whose mode is `same-origin` (a redirect to another origin fails them anyway).
///
/// Not XHR and `fetch` (CORS mode): one that redirects to another origin would then need a
/// preflight for it, nor fonts and other CORS-mode types. A `crossorigin` element or module
/// script of one's own origin redirected to another would still ask for a preflight that
/// Android's does not (CEF does not tell the mode); everything else stays as it was.
fn sends_requested_with(
    navigation: bool,
    kind: cef_resource_type_t,
    initiator: Option<&str>,
    url: &str,
) -> bool {
    is_network(url)
        && (navigation
            || matches!(
                kind,
                RT_IMAGE
                    | RT_SCRIPT
                    | RT_STYLESHEET
                    | RT_MEDIA
                    | RT_OBJECT
                    | RT_PREFETCH
                    | RT_FAVICON
                    | RT_WORKER
                    | RT_SHARED_WORKER
                    | RT_SERVICE_WORKER
            ) && initiator.is_some_and(|i| same_origin(i, url)))
}

/// The origin of URL `url` as Chromium writes URLs (scheme and host in lower case, no default
/// port): its scheme and `host[:port]`, without user info; `None` without a host.
fn origin(url: &str) -> Option<(&str, &str)> {
    let (scheme, rest) = url.split_once("://")?;
    let authority = rest.split(['/', '?', '#']).next()?;
    let host = authority.rsplit_once('@').map_or(authority, |(_, h)| h);
    (!host.is_empty()).then_some((scheme, host))
}

/// Whether `url` has the origin of the document at `initiator` (both with a host).
fn same_origin(initiator: &str, url: &str) -> bool {
    origin(initiator).is_some_and(|o| origin(url) == Some(o))
}

/// Sets header `name`, replacing a value the request has if `replace`.
fn set_header(request: *mut cef_request_t, name: &str, value: &str, replace: bool) {
    let (name, value) = (CefStr::new(name), CefStr::new(value));
    call!(
        request,
        set_header_by_name,
        name.as_ptr(),
        value.as_ptr(),
        i32::from(replace)
    );
}

/// Makes `request` a form POST of `data`, as `postUrl` does.
fn post(request: *mut cef_request_t, data: &[u8]) {
    // SAFETY: both return a new reference (or null).
    let (body, element) = unsafe {
        (
            Ref::own(lib().cef_post_data_create()),
            Ref::own(lib().cef_post_data_element_create()),
        )
    };
    let (Some(body), Some(element)) = (body, element) else {
        return;
    };
    call!(
        element.get(),
        set_to_bytes,
        data.len(),
        data.as_ptr().cast()
    );
    // Arguments carry a reference the callee takes.
    call!(body.get(), add_element, element.to_raw());
    let method = CefStr::new("POST");
    call!(request, set_method, method.as_ptr());
    call!(request, set_post_data, body.to_raw());
    set_header(
        request,
        "Content-Type",
        "application/x-www-form-urlencoded",
        true,
    );
}

unsafe extern "C" fn get_resource_handler(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
) -> *mut cef_resource_handler_t {
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
    }
    let Some(source) = route(this).source.lock().unwrap().take() else {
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
        Some(p) => (p.status, &p.mime[..], &p.charset[..], p.data.len() as i64),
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn network_urls_and_refusals() {
        assert!(is_network("HTTPS://x/") && is_network("ws://x") && !is_network("file:///a"));
        assert!(!is_network("data:text/html,x") && !is_network("about:blank"));
        // Sandbox state is false in unit tests: every network URL is refused.
        assert!(
            refusal("http://127.0.0.1/", 0, false)
                .unwrap()
                .contains("sandbox")
        );
        // Files only where the app allows file access (the APK's assets never get here).
        let file = "FILE:///data/user/0/a/files/x.html";
        assert!(refusal(file, 0, false).unwrap().contains("file access"));
        assert_eq!(refusal(file, settings::ALLOW_FILE_ACCESS, false), None);
        assert_eq!(refusal("content://a/b", 0, false), None);
        let mut html = String::new();
        escape("<a href=\"x\">&", &mut html);
        assert_eq!(html, "&lt;a href=&quot;x&quot;&gt;&amp;");
    }

    #[test]
    fn requested_with_only_where_cors_never_checks_it() {
        let page = Some("https://a.example/page");
        let own = "https://a.example/x";
        let other = "https://b.example/x";
        // Navigations, to any origin.
        assert!(sends_requested_with(true, RT_MAIN_FRAME, None, other));
        assert!(sends_requested_with(true, RT_SUB_FRAME, page, other));
        // Same-origin no-cors (and same-origin mode) types.
        for kind in [RT_IMAGE, RT_SCRIPT, RT_STYLESHEET, RT_MEDIA, RT_WORKER] {
            assert!(sends_requested_with(false, kind, page, own));
            assert!(!sends_requested_with(false, kind, page, other));
            // No known initiator, or an opaque one (a sandboxed frame).
            assert!(!sends_requested_with(false, kind, None, own));
        }
        // CORS-mode types, even to the page's own origin (a redirect could leave it).
        for kind in [RT_XHR, RT_FONT_RESOURCE, RT_PING, RT_SUB_RESOURCE] {
            assert!(!sends_requested_with(false, kind, page, own));
        }
        assert!(!sends_requested_with(
            true,
            RT_MAIN_FRAME,
            None,
            "data:text/html,x"
        ));
    }

    #[test]
    fn same_origin_requests() {
        let page = "https://u:p@a.example:8443/dir/page?q#f";
        assert!(same_origin(page, "https://a.example:8443/x.png"));
        assert!(same_origin(page, "https://a.example:8443?x"));
        assert!(!same_origin(page, "https://a.example/x.png"));
        assert!(!same_origin(page, "http://a.example:8443/"));
        assert!(!same_origin(page, "https://b.example:8443/"));
        assert!(!same_origin(page, "https://a.example:84430/"));
        // Documents without a host have no origin a request can share.
        assert!(!same_origin("about:blank", "about:blank"));
        assert!(!same_origin("file:///a.html", "file:///b.png"));
    }
}
