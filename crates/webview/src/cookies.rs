//! `CookieManager` through CEF's global cookie manager: set a `Set-Cookie`-style string for a
//! URL, read a URL's cookies as a `Cookie` header value, remove all, flush to disk.

use std::sync::Mutex;

use webview::protocol::Event;

use crate::{
    cef::{self, CefStr, Object, Ref, call, clear_string, set_string, string, *},
    server::helper,
};

fn manager() -> Option<Ref<cef_cookie_manager_t>> {
    // SAFETY: returns a new reference, or null before the context is initialized.
    unsafe { Ref::own(cef::lib().cef_cookie_manager_get_global_manager(std::ptr::null_mut())) }
}

/// The parts of a `Set-Cookie` value that CEF's cookie takes.
#[derive(Debug, Default, PartialEq)]
struct Parsed {
    name: String,
    value: String,
    domain: String,
    path: String,
    secure: bool,
    http_only: bool,
    /// `Max-Age` in seconds.
    max_age: Option<i64>,
}

fn parse(text: &str) -> Option<Parsed> {
    let mut parts = text.split(';');
    let (name, value) = parts.next()?.split_once('=')?;
    let mut p = Parsed {
        name: name.trim().to_owned(),
        value: value.trim().to_owned(),
        ..Default::default()
    };
    if p.name.is_empty() {
        return None;
    }
    for attr in parts {
        let (k, v) = attr.split_once('=').unwrap_or((attr, ""));
        let v = v.trim();
        match k.trim().to_ascii_lowercase().as_str() {
            "domain" => p.domain = v.to_owned(),
            "path" => p.path = v.to_owned(),
            "secure" => p.secure = true,
            "httponly" => p.http_only = true,
            "max-age" => p.max_age = v.parse().ok(),
            _ => {}
        }
    }
    Some(p)
}

pub fn set(url: &str, text: &str) {
    let (Some(manager), Some(p)) = (manager(), parse(text)) else {
        return;
    };
    let mut cookie = cef_cookie_t {
        size: size_of::<cef_cookie_t>(),
        secure: i32::from(p.secure),
        httponly: i32::from(p.http_only),
        ..Default::default()
    };
    set_string(&mut cookie.name, &p.name);
    set_string(&mut cookie.value, &p.value);
    set_string(&mut cookie.domain, &p.domain);
    set_string(&mut cookie.path, &p.path);
    if let Some(age) = p.max_age {
        // cef_basetime_t: microseconds since 1601-01-01 (Windows epoch).
        const UNIX_TO_WINDOWS_US: i64 = 11_644_473_600_000_000;
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_micros() as i64);
        cookie.has_expires = 1;
        cookie.expires.val = now + UNIX_TO_WINDOWS_US + age * 1_000_000;
    }
    let url = CefStr::new(url);
    call!(
        manager.get(),
        set_cookie,
        url.as_ptr(),
        &cookie,
        std::ptr::null_mut()
    );
    for field in [
        &mut cookie.name,
        &mut cookie.value,
        &mut cookie.domain,
        &mut cookie.path,
    ] {
        clear_string(field);
    }
}

/// Collects visited cookies; answers the app when CEF drops the visitor (after the last
/// cookie, or at once when there are none).
struct Collector {
    id: u32,
    pairs: Mutex<Vec<String>>,
}

impl Drop for Collector {
    fn drop(&mut self) {
        let pairs = self.pairs.get_mut().unwrap_or_else(|e| e.into_inner());
        helper().send(&Event::Cookies {
            id: self.id,
            value: pairs.join("; "),
        });
    }
}

unsafe extern "C" fn visit(
    this: *mut cef_cookie_visitor_t,
    cookie: *const cef_cookie_t,
    _: i32,
    _: i32,
    _: *mut i32,
) -> i32 {
    // SAFETY: the visitor is an `Object<_, Collector>`; CEF passes a valid cookie.
    let (collector, cookie) = unsafe {
        (
            Object::<cef_cookie_visitor_t, Collector>::state(this),
            &*cookie,
        )
    };
    let pair = format!("{}={}", string(&cookie.name), string(&cookie.value));
    collector.pairs.lock().unwrap().push(pair);
    1
}

pub fn get(id: u32, url: &str) {
    let visitor = Object::create(
        cef_cookie_visitor_t {
            visit: Some(visit),
            ..Default::default()
        },
        Collector {
            id,
            pairs: Mutex::new(Vec::new()),
        },
    );
    match manager() {
        Some(manager) => {
            let url = CefStr::new(url);
            // CEF takes the visitor's reference.
            call!(manager.get(), visit_url_cookies, url.as_ptr(), 1, visitor);
        }
        // SAFETY: our reference; dropping it answers with no cookies.
        None => unsafe { Object::<cef_cookie_visitor_t, Collector>::unref(visitor) },
    }
}

pub fn remove_all() {
    if let Some(manager) = manager() {
        call!(
            manager.get(),
            delete_cookies,
            std::ptr::null(),
            std::ptr::null(),
            std::ptr::null_mut()
        );
    }
}

pub fn flush() {
    if let Some(manager) = manager() {
        call!(manager.get(), flush_store, std::ptr::null_mut());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_set_cookie_strings() {
        assert_eq!(
            parse("a = b; Path=/x; Secure; HttpOnly; Max-Age=60; domain=.e.org"),
            Some(Parsed {
                name: "a".into(),
                value: "b".into(),
                domain: ".e.org".into(),
                path: "/x".into(),
                secure: true,
                http_only: true,
                max_age: Some(60),
            })
        );
        assert_eq!(parse("novalue"), None);
        assert_eq!(parse("=v"), None);
    }
}
