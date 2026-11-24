//! Whether a link an app's own filters don't take has somewhere else to go: a desktop
//! program other than the app's own entry, as Android asks whether another installed app
//! takes the intent.
//!
//! The desktop knows link handlers by scheme only (`x-scheme-handler/<scheme>`), but Android
//! delivers a VIEW intent only to activities whose filters take the whole URI
//! (`IntentFilter.matchData`: the scheme, then the authority, then the path). Another
//! Droiduin app's entry therefore counts only when one of that app's VIEW filters
//! ([`LinkFilter`], read from its installed `base.apk`) takes the URI; any other desktop
//! program counts by scheme. Without this, the Facebook SDK in one app saw a second app's
//! `fbconnect://cct.<its package>` redirect filter as a competitor for its own
//! `fbconnect://cct.<package>` and refused the browser (Custom Tab) login.

use prefix::{
    Prefix,
    mimeapps::{self, Dirs},
};

use crate::manifest::{self, Manifest};

/// The data of one VIEW + DEFAULT intent filter of an enabled, exported activity that takes
/// links (schemes, no MIME types), as `IntentFilter` keeps it.
#[derive(Debug, Default, PartialEq)]
pub struct LinkFilter {
    /// Lower case.
    pub schemes: Vec<String>,
    /// `host` (a leading `*` matches any prefix) and `port` of each `<data android:host>`.
    pub authorities: Vec<(String, Option<i32>)>,
    pub paths: Vec<PathMatcher>,
    /// Whether it has `ssp*` data, which this doesn't match: such a filter counts as
    /// taking any URI of its schemes.
    pub opaque: bool,
}

/// One of a filter's `android:path*` attributes (`PatternMatcher`).
#[derive(Debug, PartialEq)]
pub enum PathMatcher {
    Literal(String),
    Prefix(String),
    Suffix(String),
    /// `pathPattern`: `PatternMatcher.PATTERN_SIMPLE_GLOB`.
    Glob(String),
    /// `pathAdvancedPattern`, which this doesn't match: it takes any path.
    Advanced,
}

impl LinkFilter {
    /// Whether this filter takes a typeless VIEW intent of `uri`.
    pub fn takes(&self, uri: &Uri) -> bool {
        if !self.schemes.contains(&uri.scheme) {
            return false;
        }
        if self.opaque || self.authorities.is_empty() {
            return true;
        }
        let Some(host) = uri.host else {
            return false;
        };
        let authority = self.authorities.iter().any(|(h, port)| {
            let host_matches = match h.strip_prefix('*') {
                Some(suffix) => {
                    host.len() >= suffix.len()
                        && host.as_bytes()[host.len() - suffix.len()..]
                            .eq_ignore_ascii_case(suffix.as_bytes())
                }
                None => host.eq_ignore_ascii_case(h),
            };
            host_matches && port.is_none_or(|p| p == uri.port)
        });
        authority && (self.paths.is_empty() || self.paths.iter().any(|p| p.takes(uri.path)))
    }
}

impl PathMatcher {
    fn takes(&self, path: &str) -> bool {
        match self {
            PathMatcher::Literal(p) => path == p,
            PathMatcher::Prefix(p) => path.starts_with(p.as_str()),
            PathMatcher::Suffix(p) => path.ends_with(p.as_str()),
            PathMatcher::Glob(p) => glob(p.as_bytes(), path.as_bytes()),
            PathMatcher::Advanced => true,
        }
    }
}

/// `PATTERN_SIMPLE_GLOB`: `.` is any character, `*` repeats the one before it zero or more
/// times, `\` escapes. This backtracks where Android's greedy matcher doesn't, so it may
/// take a path Android refuses: the filter then counts as a handler, which errs toward the
/// desktop.
fn glob(pattern: &[u8], s: &[u8]) -> bool {
    let (c, escaped, rest) = match pattern {
        [] => return s.is_empty(),
        [b'\\', c, rest @ ..] => (*c, true, rest),
        [c, rest @ ..] => (*c, false, rest),
    };
    let one = |b: u8| (!escaped && c == b'.') || b == c;
    if let [b'*', rest @ ..] = rest {
        let mut i = 0;
        loop {
            if glob(rest, &s[i..]) {
                return true;
            }
            if i < s.len() && one(s[i]) {
                i += 1;
            } else {
                return false;
            }
        }
    }
    matches!(s, [b, tail @ ..] if one(*b) && glob(rest, tail))
}

/// The parts of a URI intent filters look at, as `android.net.Uri` gives them.
#[derive(Debug, PartialEq)]
pub struct Uri<'a> {
    /// Lower case.
    pub scheme: String,
    /// None for an opaque URI (`scheme:` without `//`).
    pub host: Option<&'a str>,
    /// -1 when none.
    pub port: i32,
    /// Empty when none; not percent-decoded.
    pub path: &'a str,
}

impl<'a> Uri<'a> {
    pub fn parse(uri: &'a str) -> Option<Uri<'a>> {
        let (scheme, rest) = uri.split_once(':')?;
        let scheme = scheme.to_ascii_lowercase();
        let Some(rest) = rest.strip_prefix("//") else {
            return Some(Uri {
                scheme,
                host: None,
                port: -1,
                path: "",
            });
        };
        let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
        let authority = &rest[..end];
        let host_port = authority.rsplit_once('@').map_or(authority, |(_, h)| h);
        let (host, port) = match host_port.rsplit_once(':') {
            Some((h, p)) if !p.contains(']') => (h, p.parse().unwrap_or(-1)),
            _ => (host_port, -1),
        };
        let rest = &rest[end..];
        let path = &rest[..rest.find(['?', '#']).unwrap_or(rest.len())];
        Some(Uri {
            scheme,
            host: Some(host),
            port,
            path,
        })
    }
}

/// Whether a desktop program other than `package`'s own entry opens `uri`: an entry
/// claiming or associated with its scheme (`prefix::mimeapps`) that is not another
/// Droiduin app whose filters don't take it.
pub fn desktop_opens(uri: &str, package: &str, prefix: &Prefix) -> bool {
    let Some(parsed) = Uri::parse(uri) else {
        return false;
    };
    Dirs::from_env().has_handler(
        &mimeapps::scheme_type(&parsed.scheme),
        &mimeapps::desktop_id(package),
        |id| app_takes(prefix, id, &parsed),
    )
}

/// Whether desktop file id `id` may open `uri`: true unless it is the entry of an app
/// installed in `prefix` none of whose link filters take it. An entry of an app this prefix
/// lacks (another prefix's) or can't read counts by scheme, as other programs do.
fn app_takes(prefix: &Prefix, id: &str, uri: &Uri) -> bool {
    let Some(package) = id
        .strip_prefix("droiduin-")
        .and_then(|s| s.strip_suffix(".desktop"))
        .filter(|p| manifest::is_valid_package(p))
    else {
        return true;
    };
    match Manifest::read(&prefix.app_dir(package).join("base.apk")) {
        Ok(m) => m.links.iter().any(|f| f.takes(uri)),
        Err(_) => true,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn uri(s: &str) -> Uri<'_> {
        Uri::parse(s).unwrap()
    }

    fn filter(schemes: &[&str], authorities: &[(&str, Option<i32>)]) -> LinkFilter {
        LinkFilter {
            schemes: schemes.iter().map(|s| s.to_string()).collect(),
            authorities: authorities
                .iter()
                .map(|(h, p)| (h.to_string(), *p))
                .collect(),
            ..LinkFilter::default()
        }
    }

    #[test]
    fn parses_uris() {
        assert_eq!(
            uri("FbConnect://cct.com.a.b?x=1#f"),
            Uri {
                scheme: "fbconnect".into(),
                host: Some("cct.com.a.b"),
                port: -1,
                path: ""
            }
        );
        assert_eq!(
            uri("s://user@h:8080/p/q?x"),
            Uri {
                scheme: "s".into(),
                host: Some("h"),
                port: 8080,
                path: "/p/q"
            }
        );
        assert_eq!(uri("s://[::1]/p").host, Some("[::1]"));
        assert_eq!(uri("market:details").host, None);
        assert!(Uri::parse("no-scheme").is_none());
    }

    #[test]
    fn matches_authorities_like_intent_filters() {
        // The Facebook SDK's redirect: each app takes only its own host.
        let own = filter(&["fbconnect"], &[("cct.com.spotify.music", None)]);
        assert!(own.takes(&uri("fbconnect://cct.com.spotify.music")));
        assert!(own.takes(&uri("fbconnect://CCT.com.spotify.music/?x#y")));
        assert!(!own.takes(&uri("fbconnect://cct.com.zhiliaoapp.musically")));
        assert!(!own.takes(&uri("other://cct.com.spotify.music")));
        assert!(!own.takes(&uri("fbconnect:cct.com.spotify.music")));
        // No authority: any URI of the scheme.
        assert!(filter(&["s"], &[]).takes(&uri("s:anything")));
        let wild = filter(&["s"], &[("*.example.org", Some(80))]);
        assert!(wild.takes(&uri("s://a.example.org:80")));
        assert!(!wild.takes(&uri("s://a.example.org")));
        assert!(!wild.takes(&uri("s://example.net:80")));
    }

    #[test]
    fn matches_paths() {
        let mut f = filter(&["s"], &[("h", None)]);
        f.paths = vec![
            PathMatcher::Literal("/a".into()),
            PathMatcher::Prefix("/b/".into()),
            PathMatcher::Suffix(".pdf".into()),
            PathMatcher::Glob("/g/.*/x\\.y*".into()),
        ];
        for ok in ["/a", "/b/c", "/d.pdf", "/g/1/2/x.", "/g//x.yyy"] {
            assert!(f.takes(&uri(&format!("s://h{ok}"))), "{ok}");
        }
        for bad in ["/a/", "/bc", "/g/x.y", "/g/1/xzy", ""] {
            assert!(!f.takes(&uri(&format!("s://h{bad}"))), "{bad}");
        }
        f.paths.push(PathMatcher::Advanced);
        assert!(f.takes(&uri("s://h/anything")));
    }
}
