//! `CookieManager` through CEF's global cookie manager: set a `Set-Cookie`-style string for a
//! URL, read a URL's cookies as a `Cookie` header value, remove all, flush to disk, whether
//! any is stored. Every request is answered once Chromium did it, so the app can wait as
//! Android's does; Chromium's cookie manager runs them in the order they come (one Mojo pipe
//! to the network service), so an answer has seen every earlier request. Before the app is
//! told the helper is ready, [`load`] waits for the cookie store. Expiry comes from
//! `Max-Age`, else `Expires` (parsed with RFC 6265's cookie-date algorithm, 5.1.1).

use std::sync::{
    Mutex,
    atomic::{AtomicBool, Ordering},
};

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
    /// `Expires`, in seconds since the Unix epoch.
    expires: Option<i64>,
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
            "expires" => p.expires = cookie_date(v),
            _ => {}
        }
    }
    Some(p)
}

/// A run of `min..=max` digits at the start of `t`, not followed by another digit: its value
/// and length.
fn leading_number(t: &str, min: usize, max: usize) -> Option<(i64, usize)> {
    let n = t.bytes().take_while(u8::is_ascii_digit).count();
    if !(min..=max).contains(&n) {
        return None;
    }
    Some((t[..n].parse().ok()?, n))
}

/// `hh:mm:ss` (one or two digits each; anything may follow the seconds).
fn time_of_day(token: &str) -> Option<(i64, i64, i64)> {
    let mut parts = token.splitn(3, ':');
    let whole = |p: &str| leading_number(p, 1, 2).filter(|&(_, n)| n == p.len());
    let h = whole(parts.next()?)?.0;
    let m = whole(parts.next()?)?.0;
    let s = leading_number(parts.next()?, 1, 2)?.0;
    Some((h, m, s))
}

/// The time a cookie date names, in seconds since the Unix epoch (RFC 6265 5.1.1).
fn cookie_date(text: &str) -> Option<i64> {
    const MONTHS: [&str; 12] = [
        "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec",
    ];
    let delimiter = |c: char| matches!(c, '\t' | ' '..='/' | ';'..='@' | '['..='`' | '{'..='~');
    let (mut time, mut day, mut month, mut year) = (None, None, None, None);
    for token in text.split(delimiter).filter(|t| !t.is_empty()) {
        if time.is_none()
            && let Some(t) = time_of_day(token)
        {
            time = Some(t);
        } else if day.is_none()
            && let Some((d, _)) = leading_number(token, 1, 2)
        {
            day = Some(d);
        } else if month.is_none()
            && let Some(m) = MONTHS
                .iter()
                .position(|m| token.get(..3).is_some_and(|t| t.eq_ignore_ascii_case(m)))
        {
            month = Some(m as i64 + 1);
        } else if year.is_none()
            && let Some((y, _)) = leading_number(token, 2, 4)
        {
            year = Some(match y {
                70..=99 => y + 1900,
                0..=69 => y + 2000,
                y => y,
            });
        }
    }
    let ((h, mi, s), d, mo, y) = (time?, day?, month?, year?);
    if !(1..=31).contains(&d) || y < 1601 || h > 23 || mi > 59 || s > 59 {
        return None;
    }
    // Days from 1970-01-01 to y-mo-d (proleptic Gregorian; Hinnant's days_from_civil).
    let y = if mo <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * ((mo + 9) % 12) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    Some(days * 86_400 + h * 3600 + mi * 60 + s)
}

/// Answers the app's cookie request `id` with [`Event::CookieDone`] when CEF drops the
/// callback (after it completed, or at once when CEF refused the request).
struct Answer {
    id: u32,
    ok: AtomicBool,
}

impl Answer {
    fn new(id: u32) -> Self {
        Answer {
            id,
            ok: AtomicBool::new(false),
        }
    }
}

impl Drop for Answer {
    fn drop(&mut self) {
        helper().send(&Event::CookieDone {
            id: self.id,
            ok: *self.ok.get_mut(),
        });
    }
}

unsafe extern "C" fn on_set(this: *mut cef_set_cookie_callback_t, success: i32) {
    // SAFETY: the callback is an `Object<_, Answer>`.
    let answer = unsafe { Object::<cef_set_cookie_callback_t, Answer>::state(this) };
    answer.ok.store(success != 0, Ordering::Relaxed);
}

/// Stores the cookie `text` for `url`; answers [`Event::CookieDone`] `id`.
pub fn set(id: u32, url: &str, text: &str) {
    let setter = Object::create(
        cef_set_cookie_callback_t {
            on_complete: Some(on_set),
            ..Default::default()
        },
        Answer::new(id),
    );
    let (Some(manager), Some(p)) = (manager(), parse(text)) else {
        // SAFETY: our reference; dropping it answers "not stored".
        unsafe { Object::<cef_set_cookie_callback_t, Answer>::unref(setter) };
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
    // cef_basetime_t: microseconds since 1601-01-01 (Windows epoch).
    const UNIX_TO_WINDOWS_US: i64 = 11_644_473_600_000_000;
    let now = || {
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_secs() as i64)
    };
    let expires = p.max_age.map(|age| now().saturating_add(age)).or(p.expires);
    if let Some(at) = expires {
        cookie.has_expires = 1;
        cookie.expires.val = at
            .saturating_mul(1_000_000)
            .saturating_add(UNIX_TO_WINDOWS_US);
    }
    let url = CefStr::new(url);
    // CEF takes the setter's reference.
    call!(manager.get(), set_cookie, url.as_ptr(), &cookie, setter);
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

unsafe extern "C" fn on_deleted(this: *mut cef_delete_cookies_callback_t, deleted: i32) {
    // SAFETY: the callback is an `Object<_, Answer>`.
    let answer = unsafe { Object::<cef_delete_cookies_callback_t, Answer>::state(this) };
    answer.ok.store(deleted > 0, Ordering::Relaxed);
}

/// Removes every cookie; answers [`Event::CookieDone`] `id`, `ok` if any was removed.
pub fn remove_all(id: u32) {
    let callback = Object::create(
        cef_delete_cookies_callback_t {
            on_complete: Some(on_deleted),
            ..Default::default()
        },
        Answer::new(id),
    );
    match manager() {
        // CEF takes the callback's reference.
        Some(manager) => {
            call!(
                manager.get(),
                delete_cookies,
                std::ptr::null(),
                std::ptr::null(),
                callback
            );
        }
        // SAFETY: our reference; dropping it answers "none removed".
        None => unsafe { Object::<cef_delete_cookies_callback_t, Answer>::unref(callback) },
    }
}

unsafe extern "C" fn on_flushed(this: *mut cef_completion_callback_t) {
    // SAFETY: the callback is an `Object<_, Answer>`.
    let answer = unsafe { Object::<cef_completion_callback_t, Answer>::state(this) };
    answer.ok.store(true, Ordering::Relaxed);
}

/// Writes the cookies to disk; answers [`Event::CookieDone`] `id`.
pub fn flush(id: u32) {
    let callback = Object::create(
        cef_completion_callback_t {
            on_complete: Some(on_flushed),
            ..Default::default()
        },
        Answer::new(id),
    );
    match manager() {
        // CEF takes the callback's reference.
        Some(manager) => {
            call!(manager.get(), flush_store, callback);
        }
        // SAFETY: our reference; dropping it answers "not flushed".
        None => unsafe { Object::<cef_completion_callback_t, Answer>::unref(callback) },
    }
}

unsafe extern "C" fn found(
    this: *mut cef_cookie_visitor_t,
    _: *const cef_cookie_t,
    _: i32,
    _: i32,
    _: *mut i32,
) -> i32 {
    // SAFETY: the visitor is an `Object<_, Answer>`.
    let answer = unsafe { Object::<cef_cookie_visitor_t, Answer>::state(this) };
    answer.ok.store(true, Ordering::Relaxed);
    // One is enough.
    0
}

/// Whether any cookie is stored; answers [`Event::CookieDone`] `id`.
pub fn any(id: u32) {
    let visitor = Object::create(
        cef_cookie_visitor_t {
            visit: Some(found),
            ..Default::default()
        },
        Answer::new(id),
    );
    match manager() {
        // CEF takes the visitor's reference.
        Some(manager) => {
            call!(manager.get(), visit_all_cookies, visitor);
        }
        // SAFETY: our reference; dropping it answers "none".
        None => unsafe { Object::<cef_cookie_visitor_t, Answer>::unref(visitor) },
    }
}

/// Runs `then` once the cookie store is loaded (on the UI thread, or at once without a cookie
/// manager), so that cookie requests after it are answered without waiting for the network
/// service to start.
pub fn load(then: impl FnOnce() + Send + 'static) {
    struct Loaded(Option<Box<dyn FnOnce() + Send>>);
    impl Drop for Loaded {
        fn drop(&mut self) {
            if let Some(then) = self.0.take() {
                then();
            }
        }
    }
    unsafe extern "C" fn stop(
        _: *mut cef_cookie_visitor_t,
        _: *const cef_cookie_t,
        _: i32,
        _: i32,
        _: *mut i32,
    ) -> i32 {
        0
    }
    let visitor = Object::create(
        cef_cookie_visitor_t {
            visit: Some(stop),
            ..Default::default()
        },
        Loaded(Some(Box::new(then))),
    );
    match manager() {
        // CEF takes the visitor's reference.
        Some(manager) => {
            call!(manager.get(), visit_all_cookies, visitor);
        }
        // SAFETY: our reference; dropping it runs `then`.
        None => unsafe { Object::<cef_cookie_visitor_t, Loaded>::unref(visitor) },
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
                expires: None,
            })
        );
        assert_eq!(
            parse("a=b; Expires=Wed, 21 Oct 2037 07:28:00 GMT").and_then(|p| p.expires),
            Some(2_139_722_880)
        );
        assert_eq!(parse("novalue"), None);
        assert_eq!(parse("=v"), None);
    }

    #[test]
    fn parses_cookie_dates() {
        assert_eq!(cookie_date("Thu, 01 Jan 1970 00:00:00 GMT"), Some(0));
        assert_eq!(
            cookie_date("Sun, 06 Nov 1994 08:49:37 GMT"),
            Some(784_111_777)
        );
        // RFC 850 and asctime forms, two-digit years, odd delimiters.
        assert_eq!(
            cookie_date("Sunday, 06-Nov-94 08:49:37 GMT"),
            Some(784_111_777)
        );
        assert_eq!(cookie_date("Sun Nov  6 08:49:37 1994"), Some(784_111_777));
        assert_eq!(
            cookie_date("Tue, 29 Feb 2028 23:59:59 GMT"),
            Some(1_835_481_599)
        );
        assert_eq!(cookie_date("06 Nov 2069 00:00:00"), Some(3_150_921_600));
        assert_eq!(cookie_date("06 Nov 1994"), None, "no time");
        assert_eq!(cookie_date("32 Nov 1994 00:00:00"), None);
        assert_eq!(cookie_date("06 Nov 1994 24:00:00"), None);
        assert_eq!(cookie_date("06 Nov 1600 00:00:00"), None);
    }
}
