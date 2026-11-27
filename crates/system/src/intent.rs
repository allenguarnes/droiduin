//! Intents as the broker's activity manager resolves them: an intent's matchable parts
//! ([`Intent`]) and `<intent-filter>`s ([`Filter`]), matched as AOSP
//! `android.content.IntentFilter.match` does (action, then data and type, then categories).
//!
//! Spec: AOSP `frameworks/base/core/java/android/content/IntentFilter.java` (`match`,
//! `matchData`, `matchCategories`, `AuthorityEntry.match`) and `PatternMatcher` (the
//! `pathPattern` glob: `.` any character, `x*` zero or more of `x`, `.*` anything, `\` escape).

/// What an intent resolves by. Strings are as the app set them; the URI is parsed here.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Intent {
    pub action: Option<String>,
    /// The data URI.
    pub data: Option<String>,
    /// The MIME type (`Intent.resolveType`).
    pub mime: Option<String>,
    pub categories: Vec<String>,
    /// `setPackage`: only this package's components.
    pub package: Option<String>,
    /// `setComponent`: `<package>/<class>` (class fully qualified).
    pub component: Option<(String, String)>,
    pub flags: u32,
}

/// `Intent.FILL_IN_ACTION`, `_DATA`, `_CATEGORIES`, `_COMPONENT`, `_PACKAGE`.
pub const FILL_IN_ACTION: u32 = 1;
pub const FILL_IN_DATA: u32 = 2;
pub const FILL_IN_CATEGORIES: u32 = 4;
pub const FILL_IN_COMPONENT: u32 = 8;
pub const FILL_IN_PACKAGE: u32 = 16;

impl Intent {
    /// `Intent.filterEquals`: the same action, data, type, package, component and
    /// categories (extras and flags don't count).
    pub fn filter_equals(&self, other: &Intent) -> bool {
        let same_categories = self.categories.len() == other.categories.len()
            && self.categories.iter().all(|c| other.categories.contains(c));
        self.action == other.action
            && self.data == other.data
            && self.mime == other.mime
            && self.package == other.package
            && self.component == other.component
            && same_categories
    }

    /// `Intent.fillIn(other, flags)` on the parts the broker knows (the framework fills in
    /// the rest, extras included, from the parcels): a part is taken from `other` when it is
    /// unset here or `flags` allows overriding it; the component only with
    /// [`FILL_IN_COMPONENT`]; flags are combined.
    pub fn fill_in(&mut self, other: &Intent, flags: u32) {
        if other.action.is_some() && (self.action.is_none() || flags & FILL_IN_ACTION != 0) {
            self.action.clone_from(&other.action);
        }
        let other_data = other.data.is_some() || other.mime.is_some();
        let own_data = self.data.is_some() || self.mime.is_some();
        if other_data && (!own_data || flags & FILL_IN_DATA != 0) {
            self.data.clone_from(&other.data);
            self.mime.clone_from(&other.mime);
        }
        if !other.categories.is_empty()
            && (self.categories.is_empty() || flags & FILL_IN_CATEGORIES != 0)
        {
            self.categories.clone_from(&other.categories);
        }
        if other.package.is_some() && (self.package.is_none() || flags & FILL_IN_PACKAGE != 0) {
            self.package.clone_from(&other.package);
        }
        if other.component.is_some() && flags & FILL_IN_COMPONENT != 0 {
            self.component.clone_from(&other.component);
        }
        self.flags |= other.flags;
    }
}

/// The parts of a URI filters look at.
#[derive(Debug, Default, PartialEq, Eq)]
pub struct Uri<'a> {
    pub scheme: Option<&'a str>,
    /// The scheme-specific part: between `:` and `#`.
    pub ssp: &'a str,
    pub host: Option<&'a str>,
    pub port: i32,
    pub path: Option<&'a str>,
}

impl<'a> Uri<'a> {
    /// Splits `s` as `android.net.Uri.parse` does for hierarchical URIs (`scheme://
    /// authority/path?query#fragment`) and opaque ones (`scheme:ssp`).
    pub fn parse(s: &'a str) -> Uri<'a> {
        let s = s.split('#').next().unwrap_or("");
        let colon = s.find(':').filter(|&i| !s[..i].contains(['/', '?', '#']));
        let (scheme, ssp) = match colon {
            Some(i) => (Some(&s[..i]), &s[i + 1..]),
            None => (None, s),
        };
        let mut uri = Uri {
            scheme,
            ssp,
            host: None,
            port: -1,
            path: None,
        };
        let rest = ssp.split('?').next().unwrap_or("");
        if let Some(after) = rest.strip_prefix("//") {
            let end = after.find('/').unwrap_or(after.len());
            let authority = &after[..end];
            // user info is not part of the host
            let hostport = authority.rsplit('@').next().unwrap_or("");
            let (host, port) = match hostport.rfind(':') {
                Some(i) if !hostport.ends_with(']') => {
                    (&hostport[..i], hostport[i + 1..].parse().unwrap_or(-1))
                }
                _ => (hostport, -1),
            };
            uri.host = Some(host);
            uri.port = port;
            uri.path = Some(&after[end..]);
        } else if rest.starts_with('/') || scheme.is_none() {
            uri.path = Some(rest);
        }
        uri
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PathKind {
    Literal,
    Prefix,
    Glob,
    Suffix,
}

impl PathKind {
    pub(crate) fn name(self) -> &'static str {
        match self {
            PathKind::Literal => "literal",
            PathKind::Prefix => "prefix",
            PathKind::Glob => "glob",
            PathKind::Suffix => "suffix",
        }
    }

    pub(crate) fn parse(s: &str) -> Option<PathKind> {
        Some(match s {
            "literal" => PathKind::Literal,
            "prefix" => PathKind::Prefix,
            "glob" => PathKind::Glob,
            "suffix" => PathKind::Suffix,
            _ => return None,
        })
    }

    fn matches(self, pattern: &str, path: &str) -> bool {
        match self {
            PathKind::Literal => pattern == path,
            PathKind::Prefix => path.starts_with(pattern),
            PathKind::Suffix => path.ends_with(pattern),
            PathKind::Glob => glob(pattern.as_bytes(), path.as_bytes()),
        }
    }
}

/// `PatternMatcher.PATTERN_SIMPLE_GLOB`.
fn glob(p: &[u8], s: &[u8]) -> bool {
    // One element: a literal byte (or `\`-escaped one), or `.` (any byte); with a `*` after
    // it, zero or more of it.
    let Some((&first, rest)) = p.split_first() else {
        return s.is_empty();
    };
    let (any, lit, rest) = match (first, rest) {
        (b'\\', [c, rest @ ..]) => (false, *c, rest),
        (b'.', _) => (true, 0, rest),
        (c, _) => (false, c, rest),
    };
    let one = |c: &u8| any || *c == lit;
    if let [b'*', rest @ ..] = rest {
        // Shortest first, as a backtracking match.
        let mut s = s;
        loop {
            if glob(rest, s) {
                return true;
            }
            match s.split_first() {
                Some((c, tail)) if one(c) => s = tail,
                _ => return false,
            }
        }
    }
    match s.split_first() {
        Some((c, tail)) if one(c) => glob(rest, tail),
        _ => false,
    }
}

/// An `<intent-filter>`.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Filter {
    pub priority: i32,
    pub actions: Vec<String>,
    pub categories: Vec<String>,
    /// Lowercase.
    pub schemes: Vec<String>,
    /// Host (`*` alone or as a prefix: wildcards) and port (-1: any).
    pub hosts: Vec<(String, i32)>,
    pub paths: Vec<(PathKind, String)>,
    /// Lowercase MIME types (`image/*`, `*/*` allowed).
    pub types: Vec<String>,
    /// `android:autoVerify`: its web hosts are App Links to verify (`crate::domains`).
    pub auto_verify: bool,
}

impl Filter {
    /// `IntentFilter.handlesWebUris(onlyWebSchemes)`: a `VIEW` + `BROWSABLE` filter with an
    /// `http` or `https` scheme (with `only_web`, no other scheme).
    pub fn handles_web_uris(&self, only_web: bool) -> bool {
        let web = |s: &String| s == "http" || s == "https";
        self.actions
            .iter()
            .any(|a| a == "android.intent.action.VIEW")
            && self.has_category("android.intent.category.BROWSABLE")
            && !self.schemes.is_empty()
            && match only_web {
                true => self.schemes.iter().all(web),
                false => self.schemes.iter().any(web),
            }
    }

    pub fn has_category(&self, category: &str) -> bool {
        self.categories.iter().any(|c| c == category)
    }

    /// Whether `intent` matches, as `IntentFilter.match(action, type, scheme, data,
    /// categories)`; `default_only` also asks for `CATEGORY_DEFAULT` (implicit activity
    /// starts).
    pub fn matches(&self, intent: &Intent, default_only: bool) -> bool {
        let action_ok = match &intent.action {
            None => !self.actions.is_empty(),
            Some(a) => self.actions.iter().any(|x| x == a),
        };
        action_ok
            && self.matches_data(intent)
            && intent
                .categories
                .iter()
                .all(|c| self.categories.iter().any(|x| x == c))
            && (!default_only
                || self
                    .categories
                    .iter()
                    .any(|c| c == "android.intent.category.DEFAULT"))
    }

    fn matches_data(&self, intent: &Intent) -> bool {
        let uri = intent.data.as_deref().map(Uri::parse);
        let scheme = uri.as_ref().and_then(|u| u.scheme).unwrap_or("");
        if self.schemes.is_empty() && self.types.is_empty() {
            return intent.mime.is_none() && intent.data.is_none();
        }
        if !self.schemes.is_empty() {
            if !self.schemes.iter().any(|s| s.eq_ignore_ascii_case(scheme)) {
                return false;
            }
            if !self.hosts.is_empty() {
                let Some(uri) = &uri else { return false };
                let host = uri.host.unwrap_or("");
                let ok = self.hosts.iter().any(|(h, port)| {
                    let host_ok = match h.strip_prefix('*') {
                        Some(suffix) => {
                            host.len() >= suffix.len()
                                && host[host.len() - suffix.len()..].eq_ignore_ascii_case(suffix)
                        }
                        None => h.eq_ignore_ascii_case(host),
                    };
                    host_ok && (*port < 0 || *port == uri.port)
                });
                if !ok {
                    return false;
                }
                if !self.paths.is_empty() {
                    let path = uri.path.unwrap_or("");
                    if !self.paths.iter().any(|(k, p)| k.matches(p, path)) {
                        return false;
                    }
                }
            }
        } else if !matches!(scheme, "" | "content" | "file") {
            return false;
        }
        match (&intent.mime, self.types.is_empty()) {
            (None, true) => true,
            (Some(_), true) => false,
            (None, false) => false,
            (Some(t), false) => self.types.iter().any(|f| mime_matches(f, t)),
        }
    }
}

/// `IntentFilter.findMimeType`: `*/*` and `<base>/*` in the filter or the intent.
fn mime_matches(filter: &str, mime: &str) -> bool {
    let mime = mime.to_ascii_lowercase();
    if filter == mime || filter == "*/*" || filter == "*" || mime == "*/*" {
        return true;
    }
    let base = |t: &str| t.split('/').next().unwrap_or("").to_owned();
    match (filter.strip_suffix("/*"), mime.strip_suffix("/*")) {
        (Some(fb), _) => fb == base(&mime),
        (None, Some(mb)) => mb == "*" || mb == base(filter),
        _ => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fills_in_and_compares_as_android() {
        let base = Intent {
            action: Some("a".into()),
            categories: vec!["x".into(), "y".into()],
            component: Some(("p".into(), "p.C".into())),
            flags: 1,
            ..Intent::default()
        };
        let mut reordered = base.clone();
        reordered.categories.reverse();
        reordered.flags = 4;
        assert!(base.filter_equals(&reordered));
        let other = Intent {
            action: Some("b".into()),
            data: Some("content://h/1".into()),
            package: Some("q".into()),
            component: Some(("q".into(), "q.D".into())),
            flags: 2,
            ..Intent::default()
        };
        let mut filled = base.clone();
        filled.fill_in(&other, 0);
        // Set parts stay, unset ones are filled, the component only when allowed.
        assert_eq!(filled.action.as_deref(), Some("a"));
        assert_eq!(filled.data.as_deref(), Some("content://h/1"));
        assert_eq!(filled.package.as_deref(), Some("q"));
        assert_eq!(filled.component, base.component);
        assert_eq!(filled.flags, 3);
        assert!(!filled.filter_equals(&base));
        let mut forced = base.clone();
        forced.fill_in(&other, FILL_IN_ACTION | FILL_IN_COMPONENT);
        assert_eq!(forced.action.as_deref(), Some("b"));
        assert_eq!(forced.component, other.component);
    }

    fn intent(action: &str, data: Option<&str>, mime: Option<&str>) -> Intent {
        Intent {
            action: Some(action.into()),
            data: data.map(Into::into),
            mime: mime.map(Into::into),
            ..Intent::default()
        }
    }

    #[test]
    fn parses_uris() {
        let u = Uri::parse("https://user@Example.com:8080/a/b?q=1#f");
        assert_eq!(u.scheme, Some("https"));
        assert_eq!(u.host, Some("Example.com"));
        assert_eq!(u.port, 8080);
        assert_eq!(u.path, Some("/a/b"));
        let u = Uri::parse("mailto:me@example.com");
        assert_eq!(
            (u.scheme, u.ssp, u.host),
            (Some("mailto"), "me@example.com", None)
        );
        let u = Uri::parse("content://com.example.provider/items/3");
        assert_eq!(u.host, Some("com.example.provider"));
        assert_eq!(u.path, Some("/items/3"));
    }

    #[test]
    fn matches_actions_and_categories() {
        let f = Filter {
            actions: vec!["a".into()],
            categories: vec!["c".into(), "android.intent.category.DEFAULT".into()],
            ..Filter::default()
        };
        assert!(f.matches(&intent("a", None, None), false));
        assert!(!f.matches(&intent("b", None, None), false));
        let mut no_action = intent("a", None, None);
        no_action.action = None;
        assert!(f.matches(&no_action, true));
        let mut cat = intent("a", None, None);
        cat.categories = vec!["c".into()];
        assert!(f.matches(&cat, true));
        cat.categories.push("other".into());
        assert!(!f.matches(&cat, false));
        // Data the filter doesn't name: no match.
        assert!(!f.matches(&intent("a", Some("x:y"), None), false));
        assert!(!f.matches(&intent("a", None, Some("text/plain")), false));
    }

    #[test]
    fn matches_data() {
        let f = Filter {
            actions: vec!["v".into()],
            schemes: vec!["https".into()],
            hosts: vec![("*.example.com".into(), -1)],
            paths: vec![(PathKind::Glob, "/item/.*".into())],
            ..Filter::default()
        };
        assert!(f.matches(
            &intent("v", Some("https://www.example.com/item/3"), None),
            false
        ));
        assert!(!f.matches(
            &intent("v", Some("https://www.example.com/other"), None),
            false
        ));
        assert!(!f.matches(
            &intent("v", Some("https://example.org/item/3"), None),
            false
        ));
        assert!(!f.matches(
            &intent("v", Some("http://www.example.com/item/3"), None),
            false
        ));
        // Types alone take content: and file: data.
        let t = Filter {
            actions: vec!["v".into()],
            types: vec!["image/*".into()],
            ..Filter::default()
        };
        assert!(t.matches(
            &intent("v", Some("content://p/1"), Some("image/png")),
            false
        ));
        assert!(!t.matches(&intent("v", Some("https://p/1"), Some("image/png")), false));
        assert!(!t.matches(
            &intent("v", Some("content://p/1"), Some("text/plain")),
            false
        ));
        assert!(t.matches(&intent("v", None, Some("*/*")), false));
    }

    #[test]
    fn globs() {
        assert!(glob(b"a.*b", b"axxb"));
        assert!(glob(b"a*", b""));
        assert!(glob(b"/x\\.y", b"/x.y"));
        assert!(!glob(b"/x\\.y", b"/xzy"));
        assert!(glob(b".*", b"anything"));
    }
}
