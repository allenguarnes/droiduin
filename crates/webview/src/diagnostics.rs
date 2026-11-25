//! The helper's diagnostic lines in the app's log: `I/WebView: view <n>: <what>` on stderr,
//! which the app's log shares. They say what no app callback shows: main-frame navigations
//! (start, redirect, commit, finish with the HTTP status), load errors (aborted ones too),
//! new-window requests and what became of them, requests the helper refused or cancelled,
//! and prompts it denied, so a page that waits forever shows what it waits for.
//!
//! Logs hold no secrets: a URL appears as its scheme, host and path only ([`Url`]), never its
//! query, fragment or user info, and no cookie, header or body is ever printed.

use std::{
    fmt::{self, Display},
    io::Write,
};

/// Logs one line about view `view`, written in one piece so it never interleaves with the
/// app's own lines.
pub fn log(view: u32, what: fmt::Arguments) {
    let line = format!("I/WebView: view {view}: {what}\n");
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

#[cfg(test)]
mod tests {
    use super::Url;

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
