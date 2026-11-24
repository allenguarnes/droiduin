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
//!
//! Also where a link from the desktop goes ([`route`]). Every app's entry claims the schemes
//! of its filters, so the desktop launches whichever claims a link's scheme (its default, or
//! its own pick), and that app's `run` hands a link its filters don't take to the installed
//! app whose filters do, as Android's resolver would: Facebook's login redirect
//! `fbconnect://cct.<package>` back from the browser reaches the app it names, whichever
//! app's entry the desktop chose.

use std::process::{Command, Stdio};

use prefix::{
    Prefix,
    mimeapps::{self, Dirs},
    packages,
};

use crate::{
    Result, desktop,
    manifest::{self, Manifest},
};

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

/// Where a link the desktop launched an app with goes.
#[derive(Debug, PartialEq)]
pub enum Route {
    /// The app the desktop launched: its filters take the link, or nothing else does
    /// (its launcher then says no activity handles it and raises the app).
    Own,
    /// Another installed app whose filters take the link.
    App(String),
    /// A desktop program that is not Droiduin's (its desktop file id).
    Desktop(String),
}

/// Where `uri`, which the desktop launched `package` (whose link filters are `own`) with,
/// goes: `package` when one of `own` takes it, else the installed app with a launcher
/// activity whose filters take it (the desktop's default for the scheme, which the hub's
/// Links page sets, when it is one of them; else the first by package name), else the
/// first program but Droiduin's apps that opens the scheme, else `package` all the same.
pub fn route(uri: &str, package: &str, own: &[LinkFilter], prefix: &Prefix) -> Route {
    let Some(parsed) = Uri::parse(uri).filter(|u| !matches!(u.scheme.as_str(), "file" | "content"))
    else {
        return Route::Own;
    };
    if own.iter().any(|f| f.takes(&parsed)) {
        return Route::Own;
    }
    let takers: Vec<String> = packages::read(&prefix.packages_list())
        .unwrap_or_default()
        .into_iter()
        .filter(|p| p.name != package)
        .filter(|p| {
            Manifest::read(std::path::Path::new(&p.apk))
                .is_ok_and(|m| m.activity.is_some() && m.links.iter().any(|f| f.takes(&parsed)))
        })
        .map(|p| p.name)
        .collect();
    let dirs = Dirs::from_env();
    let mime = mimeapps::scheme_type(&parsed.scheme);
    if !takers.is_empty() {
        let default = dirs.default_app(&mime);
        let chosen = takers
            .iter()
            .find(|p| default.as_deref() == Some(mimeapps::desktop_id(p).as_str()))
            .unwrap_or(&takers[0]);
        return Route::App(chosen.clone());
    }
    match dirs.handler(&mime, |id| !id.starts_with("droiduin-")) {
        Some(id) => Route::Desktop(id),
        None => Route::Own,
    }
}

/// Opens `uri` with desktop file id `id`, as the desktop would: its `Exec` command line,
/// detached (it keeps running after this process ends).
pub fn open_with(id: &str, uri: &str) -> Result<()> {
    let exec = Dirs::from_env()
        .app_exec(id)
        .ok_or_else(|| format!("{id}: no Exec"))?;
    let args = desktop::command(&exec, uri).ok_or_else(|| format!("{id}: bad Exec {exec:?}"))?;
    Command::new(&args[0])
        .args(&args[1..])
        .stdin(Stdio::null())
        .spawn()
        .map_err(|e| format!("{id}: {}: {e}", args[0]))?;
    Ok(())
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
