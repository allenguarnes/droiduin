//! What happens to each request a page makes, decided once when CEF asks (on its IO thread):
//!
//! - responses the app serves instead of the network: the page `loadDataWithBaseURL` put at
//!   its base URL, and `file:///android_asset/` and `file:///android_res/` URLs, which name
//!   files in the APK (asked from the app with [`Event::AssetRequest`]);
//! - when the app's `WebViewClient` overrides `shouldInterceptRequest` ([`settings::INTERCEPT`]),
//!   every other request but `data:` and the like ([`interceptable`]), before anything else
//!   (refusals included), is offered to it ([`Event::InterceptRequest`]) as Android's
//!   `InterceptedRequest` does (`aw_proxying_url_loader_factory.cc` @ Chromium 158.0.8127.18):
//!   the request waits (`RV_CONTINUE_ASYNC`, CEF's IO thread stays free) for the app's
//!   response, whose body the app streams through a socket that CEF's resource handler reads
//!   on its blocking-allowed thread; no response loads it as below. Requests that redirected
//!   are not offered again, as on Android;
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

use std::{
    io::Read as _,
    net::Shutdown,
    os::unix::net::UnixStream,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};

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

/// True for URLs the app's `shouldInterceptRequest` is asked about: not `data:` and other
/// URLs that never load from anywhere, nor the APK's own (which Android offers only when they
/// fail to load; ours never fall through).
fn interceptable(url: &str) -> bool {
    let scheme = url.split_once(':').map_or("", |(s, _)| s);
    !is_asset(url)
        && !["data", "blob", "about", "javascript", "chrome", "devtools"]
            .iter()
            .any(|n| scheme.eq_ignore_ascii_case(n))
}

enum Source {
    /// The body, or none (404).
    Ready(Option<Arc<Page>>),
    Asset(String),
    /// Must not load, for this reason (reported once its handler is made).
    Refused(&'static str),
    /// The app's `shouldInterceptRequest` response.
    Intercepted(Intercepted),
    /// The app's `shouldInterceptRequest` threw: the request fails with `ERR_UNEXPECTED`, as on
    /// Android (`InterceptedRequest::InterceptResponseReceived`).
    Failed,
}

/// A response the app gave (see [`Request::InterceptReply`]).
struct Intercepted {
    status: i32,
    reason: String,
    mime: String,
    charset: String,
    headers: String,
    /// The socket the app writes the body into; none for an empty body.
    body: Option<UnixStream>,
}

/// What one request gets (see the module comment).
struct Route {
    /// Shared with the app's answer to `shouldInterceptRequest`.
    source: Arc<Mutex<Option<Source>>>,
    /// The app's `shouldInterceptRequest` is asked first.
    intercept: bool,
    /// It redirected: Android asks the app only before the first load.
    redirected: AtomicBool,
    main_navigation: bool,
    next: Option<NextLoad>,
    /// The app's package, for `X-Requested-With`; network requests only.
    requested_with: Option<&'static str>,
    /// The owning view (used to hold requests of unclaimed popups until adoption).
    view_ref: Arc<View>,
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
    let mut intercept = false;
    let flags = view.flags();
    let source = if let Some(page) = view.page(&url) {
        Some(Source::Ready(Some(page)))
    } else if is_asset(&url) {
        Some(Source::Asset(url))
    } else {
        next = main_navigation.then(|| view.take_next_load()).flatten();
        intercept = flags & settings::INTERCEPT != 0 && interceptable(&url);
        if let Some(why) = refusal(&url, flags, image) {
            Some(Source::Refused(why))
        } else {
            requested_with = package().filter(|_| {
                sends_requested_with(is_navigation != 0, kind, initiator.as_deref(), &url)
            });
            // Without diagnostics, nothing to do: CEF handles the request alone
            // (except an unclaimed popup whose load waits until the app adopts or declines it).
            if view.id() != 0
                && next.is_none()
                && requested_with.is_none()
                && !intercept
                && !diagnostics::enabled()
            {
                return std::ptr::null_mut();
            }
            None
        }
    };
    // The outcome callbacks only log (and note redirects for the app's interception).
    let logged = diagnostics::enabled();
    Object::create(
        cef_resource_request_handler_t {
            on_before_resource_load: Some(on_before_resource_load),
            get_resource_handler: Some(get_resource_handler),
            on_resource_redirect: (logged || intercept).then_some(on_resource_redirect),
            on_resource_response: logged.then_some(on_resource_response),
            on_resource_load_complete: logged.then_some(on_resource_load_complete),
            ..Default::default()
        },
        Route {
            source: Arc::new(Mutex::new(source)),
            intercept,
            redirected: AtomicBool::new(false),
            main_navigation,
            next,
            requested_with,
            view_ref: view.clone(),
            view: view.id(),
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
    let callback = unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        Ref::own(callback)
    };
    let ask = if route.view_ref.id() == 0 {
        let url = userfree(call!(request, get_url));
        let method = userfree(call!(request, get_method));
        let headers = request_headers(request);
        let main_frame = route.kind == RT_MAIN_FRAME;
        let source = route.source.clone();
        let view_ref = route.view_ref.clone();
        let redirected = route.redirected.load(Ordering::Relaxed);
        route.view_ref.hold_load(Box::new(move |claimed| {
            if let Some(view) = claimed {
                let intercept = !redirected
                    && view_ref.flags() & settings::INTERCEPT != 0
                    && interceptable(&url);
                if intercept {
                    ask_app_captured(view, source, url, method, headers, main_frame, callback);
                } else if let Some(cb) = &callback {
                    call!(cb.get(), cont);
                }
            } else if let Some(cb) = &callback {
                call!(cb.get(), cancel);
            }
        }));
        true
    } else {
        let ask = route.intercept && !route.redirected.load(Ordering::Relaxed);
        if ask {
            ask_app(route, request, callback);
        }
        ask
    };
    // SAFETY: as above.
    drop(unsafe { Ref::own(request) });
    if ask { RV_CONTINUE_ASYNC } else { RV_CONTINUE }
}

fn request_headers(request: *mut cef_request_t) -> String {
    // Android's request headers carry the referrer (`ContinueRestartAfterCustomHeaders`).
    let mut headers = String::new();
    let referrer = userfree(call!(request, get_referrer_url));
    let mut has_referrer = false;
    // SAFETY: a new map, ours to free in `header_map`.
    let map = unsafe { lib().cef_string_multimap_alloc() };
    call!(request, get_header_map, map);
    for (name, value) in header_map(map) {
        has_referrer |= name.eq_ignore_ascii_case("referer");
        headers.push_str(&name);
        headers.push_str(": ");
        headers.push_str(&value);
        headers.push('\n');
    }
    if !has_referrer && !referrer.is_empty() {
        headers.push_str("Referer: ");
        headers.push_str(&referrer);
    }
    headers
}

/// Offers `request` to the app's `shouldInterceptRequest`; `callback` continues it once the
/// app answered, its response (if any) now the route's source.
fn ask_app(route: &Route, request: *mut cef_request_t, callback: Option<Ref<cef_callback_t>>) {
    ask_app_captured(
        route.view,
        route.source.clone(),
        userfree(call!(request, get_url)),
        userfree(call!(request, get_method)),
        request_headers(request),
        route.kind == RT_MAIN_FRAME,
        callback,
    );
}

fn ask_app_captured(
    view: u32,
    source: Arc<Mutex<Option<Source>>>,
    url: String,
    method: String,
    headers: String,
    main_frame: bool,
    callback: Option<Ref<cef_callback_t>>,
) {
    let logged = diagnostics::enabled().then(|| url.clone());
    let id = helper().expect_reply(Box::new(move |reply, body| {
        if let Request::InterceptReply {
            response,
            failed,
            status,
            reason,
            mime,
            charset,
            headers,
            ..
        } = reply
        {
            let answer = if failed {
                Some(Source::Failed)
            } else if response {
                Some(Source::Intercepted(Intercepted {
                    status: status as i32,
                    reason,
                    mime,
                    charset,
                    headers,
                    body: body.map(UnixStream::from),
                }))
            } else {
                None
            };
            if let Some(url) = logged {
                let outcome = match &answer {
                    Some(Source::Intercepted(r)) => format!("HTTP {}", r.status),
                    Some(_) => "threw".into(),
                    None => "null".into(),
                };
                diagnostics::log(
                    view,
                    format_args!("shouldInterceptRequest {}: {outcome}", Url(&url)),
                );
            }
            if answer.is_some() {
                *source.lock().unwrap() = answer;
            }
        }
        if let Some(callback) = &callback {
            call!(callback.get(), cont);
        }
    }));
    helper().send(&Event::InterceptRequest {
        view,
        id,
        url,
        method,
        headers,
        main_frame,
    });
}

unsafe extern "C" fn on_resource_redirect(
    this: *mut cef_resource_request_handler_t,
    browser: *mut cef_browser_t,
    frame: *mut cef_frame_t,
    request: *mut cef_request_t,
    response: *mut cef_response_t,
    _: *mut cef_string_t,
) {
    let route = route(this);
    route.redirected.store(true, Ordering::Relaxed);
    if diagnostics::enabled() {
        log_response(route, request, response, ", redirected");
    }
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
    // SAFETY: a new map, ours to free in `header_map`.
    let map = unsafe { lib().cef_string_multimap_alloc() };
    call!(response, get_header_map, map);
    header_map(map)
        .into_iter()
        .filter(|(name, _)| name.eq_ignore_ascii_case("set-cookie"))
        .map(|(_, value)| diagnostics::cookie_name(&value).to_owned())
        .collect()
}

/// The entries of header map `map` (a new map, which this frees).
fn header_map(map: cef_string_multimap_t) -> Vec<(String, String)> {
    let mut entries = Vec::new();
    // SAFETY: `map` is valid until freed; `key`/`value` receive copies we clear.
    unsafe {
        for i in 0..lib().cef_string_multimap_size(map) {
            let (mut key, mut value) = (cef_string_t::default(), cef_string_t::default());
            lib().cef_string_multimap_key(map, i, &mut key);
            lib().cef_string_multimap_value(map, i, &mut value);
            entries.push((string(&key), string(&value)));
            clear_string(&mut key);
            clear_string(&mut value);
        }
        lib().cef_string_multimap_free(map);
    }
    entries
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
    let route = route(this);
    let source = route.source.lock().unwrap().take();
    let source = match source {
        Some(Source::Refused(why)) => Some(refuse(route, &userfree(call!(request, get_url)), why)),
        source => source,
    };
    // SAFETY: callback arguments carry one reference each, ours to release.
    unsafe {
        drop(Ref::own(browser));
        drop(Ref::own(frame));
        drop(Ref::own(request));
    }
    let Some(mut source) = source else {
        return std::ptr::null_mut();
    };
    let stream = match &mut source {
        Source::Intercepted(response) => response.body.take(),
        _ => None,
    };
    Object::create(
        cef_resource_handler_t {
            open: Some(open),
            get_response_headers: Some(get_response_headers),
            read: Some(read),
            cancel: Some(cancel),
            ..Default::default()
        },
        Handle {
            body: Arc::new(Mutex::new(Body { source, offset: 0 })),
            stream,
        },
    )
}

/// Logs and reports a refused request (`url`, for `why`); the page it gets instead.
fn refuse(route: &Route, url: &str, why: &str) -> Source {
    diagnostics::log(route.view, format_args!("refused {}: {why}", Url(url)));
    if route.main_navigation {
        if !sandbox::remote_allowed() {
            eprintln!(
                "webview: refusing remote content without a renderer sandbox: {}",
                Url(url)
            );
        }
        helper().send(&Event::LoadError {
            view: route.view,
            url: url.to_owned(),
            code: ERR_BLOCKED_BY_CLIENT,
            description: why.into(),
            main_frame: true,
        });
    }
    Source::Ready(Some(Arc::new(Page::refused(url, why))))
}

struct Body {
    source: Source,
    offset: usize,
}

/// A resource handler's state: its body, and for an intercepted response the socket its
/// bytes come from (read without the lock, so `cancel` can end a read that waits on the app).
struct Handle {
    body: Arc<Mutex<Body>>,
    stream: Option<UnixStream>,
}

type Handler = Object<cef_resource_handler_t, Handle>;

fn handle<'a>(this: *mut cef_resource_handler_t) -> &'a Handle {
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
    let body = handle(this).body.clone();
    let url = match &body.lock().unwrap().source {
        Source::Asset(url) => Some(url.clone()),
        _ => None,
    };
    let Some(url) = url else {
        // SAFETY: CEF passes a flag to set.
        unsafe { *handle_request = 1 };
        return 1;
    };
    // Asynchronous: continue once the app answered.
    // SAFETY: as above.
    unsafe { *handle_request = 0 };
    let id = helper().expect_reply(Box::new(move |reply, _| {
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
    let handle = handle(this);
    let body = handle.body.lock().unwrap();
    let len = match &body.source {
        Source::Intercepted(r) => {
            let (reason, mime, charset) = (
                CefStr::new(&r.reason),
                CefStr::new(&r.mime),
                CefStr::new(&r.charset),
            );
            call!(response, set_status, r.status);
            call!(response, set_status_text, reason.as_ptr());
            call!(response, set_mime_type, mime.as_ptr());
            call!(response, set_charset, charset.as_ptr());
            let headers = r.headers.lines().filter_map(|l| l.split_once(':'));
            // As Android marks the responses `shouldInterceptRequest` gave.
            for (name, value) in headers.chain([("Client-Via", "shouldInterceptRequest")]) {
                let (name, value) = (CefStr::new(name.trim()), CefStr::new(value.trim()));
                call!(
                    response,
                    set_header_by_name,
                    name.as_ptr(),
                    value.as_ptr(),
                    1
                );
            }
            // The app streams the body: its length is unknown.
            if handle.stream.is_some() { -1 } else { 0 }
        }
        Source::Failed => {
            call!(response, set_error, ERR_UNEXPECTED);
            0
        }
        source => {
            let page = match source {
                Source::Ready(Some(page)) => Some(page),
                _ => None,
            };
            let (status, mime, charset, len) = match page {
                Some(p) => (p.status, &p.mime[..], &p.charset[..], p.data.len() as i64),
                None => (404, "text/plain", "", 0),
            };
            let mime = CefStr::new(mime);
            let charset = CefStr::new(charset);
            call!(response, set_status, status);
            call!(response, set_mime_type, mime.as_ptr());
            call!(response, set_charset, charset.as_ptr());
            len
        }
    };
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
    let handle = handle(this);
    let capacity = capacity.max(0) as usize;
    if let Some(mut stream) = handle.stream.as_ref() {
        // SAFETY: CEF's buffer holds `capacity` bytes.
        let out = unsafe { std::slice::from_raw_parts_mut(out.cast::<u8>(), capacity) };
        // CEF calls this on a thread that may block (not its IO thread), so this waits for
        // the app's bytes; `cancel` ends the wait.
        let n = loop {
            match stream.read(out) {
                Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
                Ok(n) => break n as i32,
                Err(_) => break ERR_FAILED,
            }
        };
        // SAFETY: CEF passes a count to fill.
        unsafe { *bytes_read = n };
        return i32::from(n > 0);
    }
    let mut body = handle.body.lock().unwrap();
    let offset = body.offset;
    let chunk = match &body.source {
        Source::Ready(Some(page)) => {
            let rest = &page.data[offset.min(page.data.len())..];
            let n = rest.len().min(capacity);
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

unsafe extern "C" fn cancel(this: *mut cef_resource_handler_t) {
    // Ends a read waiting on the app, whose writes now fail.
    if let Some(stream) = &handle(this).stream {
        _ = stream.shutdown(Shutdown::Both);
    }
}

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
