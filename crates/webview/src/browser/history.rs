//! A view's session history as the app sees it (`copyBackForwardList`, `getCertificate`):
//! CEF's navigation entries, read with a visitor and sent as [`Event::History`] whenever the
//! main frame's state or title changes. Plus the DER form of a certificate, which the app
//! turns into an `SslCertificate`.

use std::sync::{Arc, Mutex};

use webview::protocol::Event;

use crate::cef::{Object, Ref, call, userfree, *};

#[derive(Default)]
struct Entries {
    current: i32,
    urls: Vec<String>,
    original_urls: Vec<String>,
    titles: Vec<String>,
    certificate: Vec<u8>,
}

/// The history of `host`'s browser as an event for view `view`, without a first
/// `about:blank` entry if `boot_entry` (the browser's own first document, see `browser`; UI
/// thread).
pub(super) fn event(view: u32, host: *mut cef_browser_host_t, boot_entry: bool) -> Event {
    let entries = Arc::new(Mutex::new(Entries {
        current: -1,
        ..Default::default()
    }));
    let visitor = Object::create(
        cef_navigation_entry_visitor_t {
            visit: Some(visit),
            ..Default::default()
        },
        entries.clone(),
    );
    // On the UI thread the visitor runs before this returns; CEF takes its reference.
    call!(host, get_navigation_entries, visitor, 0);
    let mut e = std::mem::take(&mut *entries.lock().unwrap());
    let skip = usize::from(boot_entry && e.urls.first().is_some_and(|u| u == "about:blank"));
    let current = e.current - skip as i32;
    Event::History {
        view,
        current: if current < 0 { -1 } else { current },
        urls: e.urls.split_off(skip),
        original_urls: e.original_urls.split_off(skip),
        titles: e.titles.split_off(skip),
        certificate: if current < 0 {
            Vec::new()
        } else {
            e.certificate
        },
    }
}

unsafe extern "C" fn visit(
    this: *mut cef_navigation_entry_visitor_t,
    entry: *mut cef_navigation_entry_t,
    current: i32,
    index: i32,
    _total: i32,
) -> i32 {
    // SAFETY: the visitor is an `Object<_, Arc<Mutex<Entries>>>`; the entry argument carries
    // a reference we own.
    let (entries, entry) = unsafe {
        (
            Object::<_, Arc<Mutex<Entries>>>::state(this),
            Ref::own(entry),
        )
    };
    let Some(entry) = entry else {
        return 1;
    };
    let e = entry.get();
    let mut entries = entries.lock().unwrap();
    entries.urls.push(userfree(call!(e, get_url)));
    entries
        .original_urls
        .push(userfree(call!(e, get_original_url)));
    entries.titles.push(userfree(call!(e, get_title)));
    if current != 0 {
        entries.current = index;
        // SAFETY: both getters return a new reference (or null).
        let cert = unsafe { Ref::own(call!(e, get_sslstatus)) }
            .and_then(|status| unsafe { Ref::own(call!(status.get(), get_x509_certificate)) });
        entries.certificate = cert.map(|c| certificate_der(c.get())).unwrap_or_default();
    }
    1
}

/// The DER encoding of `cert` (empty if CEF has none).
pub(super) fn certificate_der(cert: *mut cef_x509_certificate_t) -> Vec<u8> {
    // SAFETY: get_derencoded returns a new reference (or null).
    let Some(der) = (unsafe { Ref::own(call!(cert, get_derencoded)) }) else {
        return Vec::new();
    };
    let size = call!(der.get(), get_size);
    let mut out = vec![0u8; size];
    let n = call!(der.get(), get_data, out.as_mut_ptr().cast(), size, 0);
    out.truncate(n);
    out
}
