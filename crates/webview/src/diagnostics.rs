//! The helper's diagnostic lines in the app's log: `I/WebView: view <n>: <what>` on stderr,
//! which the app's log shares. They say what no app callback shows: main-frame navigations
//! (start, redirect, commit, finish with the HTTP status, and `same-document <url>` for
//! `pushState`, `replaceState` and fragment changes), load errors (aborted ones too),
//! new-window requests and what became of them, requests the helper refused or cancelled,
//! prompts it denied, JavaScript dialogs and the app's answer, a renderer's end, every
//! XHR/`fetch` when sent and with its outcome (`xhr POST <url> sent`, `... HTTP 500`,
//! `... failed (net error -102)`), other subresources that fail, and the names of the
//! cookies a navigation's (a frame's too) or an XHR's response or redirect sets
//! (`navigation <url> sets cookies a, b`), so a page that waits forever shows what it waits
//! for. A new view says when its renderer had the page overrides and the app's requests
//! began (`ready: overrides applied in <n> ms`).
//!
//! They print only with detailed logs on: `DROIDUIN_VERBOSE=1`, which the app's
//! `droiduin run --verbose` (or the hub's Detailed logs) sets and this helper inherits.
//!
//! Logs hold no secrets: a URL appears as its scheme, host and path only ([`Url`]), never its
//! query, fragment or user info; a cookie by its name only ([`cookie_name`]), never its value;
//! no header, body or dialog text is ever printed.

use std::{
    fmt::{self, Display},
    io::Write,
    sync::OnceLock,
};

/// Whether detailed logs are on; callers skip work that only feeds [`log`] when they are off.
pub fn enabled() -> bool {
    static ON: OnceLock<bool> = OnceLock::new();
    *ON.get_or_init(|| std::env::var_os("DROIDUIN_VERBOSE").is_some_and(|v| v == "1"))
}

/// Logs one line about view `view`, written in one piece so it never interleaves with the
/// app's own lines; nothing unless [`enabled`].
pub fn log(view: u32, what: fmt::Arguments) {
    if enabled() {
        write('I', view, what);
    }
}

/// Logs a warning about view `view` (`W/WebView: view <n>: <what>`), detailed logs or not.
pub fn warn(view: u32, what: fmt::Arguments) {
    write('W', view, what);
}

fn write(level: char, view: u32, what: fmt::Arguments) {
    let line = format!("{level}/WebView: view {view}: {what}\n");
    _ = std::io::stderr().write_all(line.as_bytes());
}

/// A URL as the log shows it: `scheme://host/path` for hierarchical URLs, `scheme:` alone for
/// the others (`data:`, `mailto:`, `javascript:`; their rest is content).
pub struct Url<'a>(pub &'a str);

impl Display for Url<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let url = self.0;
        let Some((scheme, rest)) = url.split_once(':') else {
            return f.write_str(if url.is_empty() {
                "(none)"
            } else {
                "(not a URL)"
            });
        };
        let valid = !scheme.is_empty()
            && scheme
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'+' | b'-' | b'.'));
        if !valid {
            return f.write_str("(not a URL)");
        }
        let Some(rest) = rest.strip_prefix("//") else {
            return write!(f, "{scheme}:");
        };
        let rest = &rest[..rest.find(['?', '#']).unwrap_or(rest.len())];
        let (authority, path) = rest.split_at(rest.find('/').unwrap_or(rest.len()));
        let host = authority.rsplit_once('@').map_or(authority, |(_, h)| h);
        write!(f, "{scheme}://{host}{path}")
    }
}

/// The name of the cookie a `Set-Cookie` header value sets, never its value: what precedes
/// the first `=` of its first `;`-separated part (RFC 6265 section 5.2), or `(no name)`.
pub fn cookie_name(set_cookie: &str) -> &str {
    let pair = set_cookie.split(';').next().unwrap_or_default();
    match pair.split_once('=') {
        Some((name, _)) if !name.trim().is_empty() => name.trim(),
        _ => "(no name)",
    }
}

/// What the log calls a request of CEF resource type `kind`.
pub fn resource_kind(kind: crate::cef::cef_resource_type_t) -> &'static str {
    use crate::cef::*;
    match kind {
        RT_MAIN_FRAME => "navigation",
        RT_SUB_FRAME => "frame",
        RT_STYLESHEET => "stylesheet",
        RT_SCRIPT => "script",
        RT_IMAGE => "image",
        RT_FONT_RESOURCE => "font",
        RT_MEDIA => "media",
        RT_WORKER | RT_SHARED_WORKER | RT_SERVICE_WORKER => "worker",
        RT_XHR => "xhr",
        RT_PING => "ping",
        RT_CSP_REPORT => "csp report",
        RT_FAVICON => "favicon",
        _ => "subresource",
    }
}

#[cfg(test)]
mod tests {
    use super::{Url, cookie_name};

    #[test]
    fn cookie_names_without_values() {
        assert_eq!(
            cookie_name("oauth_token=s3cr3t; Path=/; Secure; HttpOnly"),
            "oauth_token"
        );
        assert_eq!(cookie_name(" SID = x=y"), "SID");
        assert_eq!(cookie_name("s3cr3t"), "(no name)");
        assert_eq!(cookie_name("s3cr3t; a=b"), "(no name)");
        assert_eq!(cookie_name("=s3cr3t"), "(no name)");
        assert_eq!(cookie_name(""), "(no name)");
    }

    fn shown(url: &str) -> String {
        Url(url).to_string()
    }

    #[test]
    fn urls_lose_queries_fragments_and_credentials() {
        assert_eq!(
            shown("https://accounts.google.com/o/android/auth?code=secret#frag"),
            "https://accounts.google.com/o/android/auth"
        );
        assert_eq!(
            shown("https://user:pw@example.org:8443/a/b?x"),
            "https://example.org:8443/a/b"
        );
        assert_eq!(shown("http://127.0.0.1:80#t=1"), "http://127.0.0.1:80");
        assert_eq!(
            shown("intent://scan/#Intent;scheme=zxing;end"),
            "intent://scan/"
        );
        assert_eq!(shown("data:text/html,<b>private</b>"), "data:");
        assert_eq!(shown("mailto:someone@example.org"), "mailto:");
        assert_eq!(shown("about:blank"), "about:");
        assert_eq!(shown(""), "(none)");
        assert_eq!(shown("no url here"), "(not a URL)");
        assert_eq!(shown("a b:c"), "(not a URL)");
    }
}
