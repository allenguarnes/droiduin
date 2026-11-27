//! App Links: which web domains an app may open links of directly, as Android 12+'s
//! `DomainVerificationManager` decides. An app declares its domains in `android:autoVerify`
//! web filters ([`declared`]); each one is verified against the site's Digital Asset Links
//! file (`https://<domain>/.well-known/assetlinks.json`, fetched by `droiduin`: at install,
//! and again when an entry is [`Domains::due`]), and the result kept in the app dir's
//! `domains` file ([`Domains`]). The user's "Open by default" choices
//! (`settings::AppPermissions`: link handling on or off, hosts chosen without verification)
//! complete the picture: [`approval`] gives an app's level for a host, and the broker opens a
//! web link from another app in the approved app with the highest level, else in the browser.
//!
//! The file, written by rename (readers never see half of it):
//!
//! ```text
//! droiduin-domains 1
//! <host>\t<pending|verified|unverified>\t<next check, Unix seconds>
//! ```
//!
//! A `pending` host got no answer yet (offline, timeout, server error); `unverified` got a
//! definite one (no file, no statement for the app's certificate). Verified hosts are checked
//! again after [`VERIFIED_FOR`]; a check without an answer keeps them verified.
//!
//! Spec: AOSP `services/core/java/com/android/server/pm/verify/domain/`
//! (`DomainVerificationCollector`, `DomainVerificationService.approvalLevelForDomain` and
//! `filterToApprovedApp`, `DomainVerificationManagerInternal.APPROVAL_LEVEL_*`).

use std::{
    fs, io,
    path::Path,
    time::{SystemTime, UNIX_EPOCH},
};

use crate::{
    index::{Index, Kind},
    intent::Intent,
};

/// The file's name in the app dir.
pub const FILE: &str = "domains";
const MAGIC: &str = "droiduin-domains 1";

/// How long a verification holds before it is checked again.
pub const VERIFIED_FOR: u64 = 7 * 24 * 3600;
/// When a host whose site said no is asked again.
pub const RETRY_REFUSED: u64 = 24 * 3600;
/// When a host whose site gave no answer is asked again.
pub const RETRY_NO_ANSWER: u64 = 600;

/// `APPROVAL_LEVEL_SELECTION`: the user chose the app for the host.
pub const SELECTED: u8 = 3;
/// `APPROVAL_LEVEL_VERIFIED`: the host's site names the app.
pub const VERIFIED: u8 = 4;

/// `targetSdkVersion` from which only `autoVerify` filters' hosts are verified
/// (`RESTRICT_DOMAINS`, Android 12).
const RESTRICT_DOMAINS_SDK: u32 = 31;

const VIEW: &str = "android.intent.action.VIEW";
const DEFAULT: &str = "android.intent.category.DEFAULT";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum State {
    Pending,
    Verified,
    Unverified,
}

impl State {
    fn name(self) -> &'static str {
        match self {
            State::Pending => "pending",
            State::Verified => "verified",
            State::Unverified => "unverified",
        }
    }

    fn parse(s: &str) -> Option<State> {
        Some(match s {
            "pending" => State::Pending,
            "verified" => State::Verified,
            "unverified" => State::Unverified,
            _ => return None,
        })
    }
}

/// What a check of one host's site found.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Answer {
    /// Its statement list delegates link handling to the app's certificate.
    Yes,
    /// A definite no (no such file, a redirect, no statement for the app).
    No,
    /// No answer (offline, timeout, server error): asked again later.
    None,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Entry {
    /// Lower case; `*.` for a wildcard host.
    pub host: String,
    pub state: State,
    /// When to check it again (Unix seconds).
    pub next: u64,
}

/// An app's domains and their verification states.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Domains {
    pub entries: Vec<Entry>,
}

impl Domains {
    /// `hosts`, none checked yet (due now).
    pub fn new(hosts: impl IntoIterator<Item = String>) -> Domains {
        Domains {
            entries: hosts
                .into_iter()
                .map(|host| Entry {
                    host,
                    state: State::Pending,
                    next: 0,
                })
                .collect(),
        }
    }

    /// Reads `app_dir`'s file; empty when there is none.
    pub fn read(app_dir: &Path) -> Domains {
        fs::read_to_string(app_dir.join(FILE))
            .map(|t| Domains::parse(&t))
            .unwrap_or_default()
    }

    pub fn parse(text: &str) -> Domains {
        let mut lines = text.lines();
        if lines.next() != Some(MAGIC) {
            return Domains::default();
        }
        let entries = lines
            .filter_map(|line| {
                let mut f = line.split('\t');
                Some(Entry {
                    host: f.next()?.to_owned(),
                    state: State::parse(f.next()?)?,
                    next: f.next()?.parse().ok()?,
                })
            })
            .collect();
        Domains { entries }
    }

    pub fn to_text(&self) -> String {
        let mut out = format!("{MAGIC}\n");
        for e in &self.entries {
            out.push_str(&format!("{}\t{}\t{}\n", e.host, e.state.name(), e.next));
        }
        out
    }

    /// Writes the file to `app_dir` (replaced by rename), or removes it when there are no
    /// domains.
    pub fn write(&self, app_dir: &Path) -> io::Result<()> {
        let path = app_dir.join(FILE);
        if self.entries.is_empty() {
            return match fs::remove_file(&path) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
                _ => Ok(()),
            };
        }
        let tmp = app_dir.join(format!(".{FILE}.{}", std::process::id()));
        fs::write(&tmp, self.to_text())?;
        fs::rename(tmp, path)
    }

    /// The hosts due for a check at `now`.
    pub fn due(&self, now: u64) -> impl Iterator<Item = &str> {
        self.entries
            .iter()
            .filter(move |e| e.next <= now)
            .map(|e| e.host.as_str())
    }

    /// Records `answer` for `host` checked at `now`, and when to check it next.
    pub fn record(&mut self, host: &str, answer: Answer, now: u64) {
        let Some(e) = self.entries.iter_mut().find(|e| e.host == host) else {
            return;
        };
        (e.state, e.next) = match (answer, e.state) {
            (Answer::Yes, _) => (State::Verified, now + VERIFIED_FOR),
            (Answer::No, _) => (State::Unverified, now + RETRY_REFUSED),
            // A verified host stays so until its site says otherwise.
            (Answer::None, State::Verified) => (State::Verified, now + RETRY_NO_ANSWER),
            (Answer::None, _) => (State::Pending, now + RETRY_NO_ANSWER),
        };
    }

    /// Whether `host` (lower case) is verified, itself or by a verified wildcard.
    pub fn verified(&self, host: &str) -> bool {
        self.entries
            .iter()
            .any(|e| e.state == State::Verified && host_matches(&e.host, host))
    }
}

/// Whether declared `pattern` (`*.` for a wildcard, which also takes the domain itself, as
/// AOSP's suffix test does) covers `host`.
pub fn host_matches(pattern: &str, host: &str) -> bool {
    match pattern.strip_prefix("*.") {
        Some(domain) => {
            host == domain
                || host
                    .strip_suffix(domain)
                    .is_some_and(|rest| rest.ends_with('.'))
        }
        None => pattern == host,
    }
}

/// The site whose statement list verifies declared `host`: a wildcard's domain.
pub fn site(host: &str) -> &str {
    host.strip_prefix("*.").unwrap_or(host)
}

/// The hosts an app asks to verify (`DomainVerificationCollector.collectValidAutoVerifyDomains`):
/// from Android 12 targets, those of its activities' `autoVerify` filters that take only web
/// links (`VIEW`, `BROWSABLE`, `DEFAULT`, `http`/`https`); for older targets, when any filter
/// is such an `autoVerify` one, every host of every web filter. Lower case, without repeats,
/// valid domain names only (a wildcard `*.` allowed).
pub fn declared(index: &Index) -> Vec<String> {
    let filters = || {
        index
            .components
            .iter()
            .filter(|c| c.kind == Kind::Activity)
            .flat_map(|c| &c.filters)
    };
    let verifiable = |f: &&crate::intent::Filter| {
        f.auto_verify && f.has_category(DEFAULT) && f.handles_web_uris(true)
    };
    let restrict = index.target_sdk >= RESTRICT_DOMAINS_SDK;
    let mut out: Vec<String> = Vec::new();
    let chosen: Vec<_> = match restrict {
        true => filters().filter(verifiable).collect(),
        false if filters().any(|f| verifiable(&f)) => {
            filters().filter(|f| f.handles_web_uris(false)).collect()
        }
        false => Vec::new(),
    };
    for f in chosen {
        for (host, _) in &f.hosts {
            let host = host.to_ascii_lowercase();
            if valid_host(&host) && !out.contains(&host) {
                out.push(host);
            }
        }
    }
    out
}

/// A domain name (`Patterns.DOMAIN_NAME`, loosely), possibly behind `*.`.
fn valid_host(host: &str) -> bool {
    let name = site(host);
    !name.is_empty()
        && !name.starts_with(['.', '-'])
        && !name.ends_with(['.', '-'])
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'.')
}

/// An app's approval level for `host` (`approvalLevelForDomain`): 0 when the user turned its
/// link handling off (`allowed` false) or nothing approves it, [`VERIFIED`] for a verified
/// host, [`SELECTED`] for one the user chose (`selected`).
pub fn approval(domains: &Domains, allowed: bool, selected: &[String], host: &str) -> u8 {
    let host = host.to_ascii_lowercase();
    if !allowed {
        0
    } else if domains.verified(&host) {
        VERIFIED
    } else if selected.iter().any(|p| host_matches(p, &host)) {
        SELECTED
    } else {
        0
    }
}

/// The host of `intent` when it is a web intent domain verification applies to
/// (`Intent.isWebIntent`, implicit and for no one package): `VIEW` of an `http` or `https`
/// URI with a host. Lower case.
pub fn web_host(intent: &Intent) -> Option<String> {
    if intent.action.as_deref() != Some(VIEW)
        || intent.component.is_some()
        || intent.package.is_some()
    {
        return None;
    }
    let uri = crate::intent::Uri::parse(intent.data.as_deref()?);
    let scheme = uri.scheme?;
    if !scheme.eq_ignore_ascii_case("http") && !scheme.eq_ignore_ascii_case("https") {
        return None;
    }
    uri.host
        .filter(|h| !h.is_empty())
        .map(str::to_ascii_lowercase)
}

/// Unix seconds now.
pub fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        index::{Component, ENABLED, EXPORTED},
        intent::Filter,
    };

    fn web(hosts: &[&str], auto_verify: bool, schemes: &[&str]) -> Filter {
        Filter {
            actions: vec![VIEW.into()],
            categories: vec![DEFAULT.into(), "android.intent.category.BROWSABLE".into()],
            schemes: schemes.iter().map(|s| s.to_string()).collect(),
            hosts: hosts.iter().map(|h| (h.to_string(), -1)).collect(),
            auto_verify,
            ..Filter::default()
        }
    }

    fn index(target_sdk: u32, filters: Vec<Filter>) -> Index {
        Index {
            target_sdk,
            components: vec![Component {
                kind: Kind::Activity,
                name: "a.A".into(),
                flags: EXPORTED | ENABLED,
                permission: None,
                process: "a".into(),
                filters,
                authorities: Vec::new(),
                read_permission: None,
                write_permission: None,
                authenticator: None,
            }],
            ..Index::default()
        }
    }

    #[test]
    fn collects_declared_hosts_as_aosp() {
        let filters = || {
            vec![
                web(&["A.example", "*.b.example"], true, &["https"]),
                web(&["mixed.example"], true, &["https", "app"]),
                web(&["plain.example"], false, &["https"]),
                web(&["bad_host!"], true, &["http"]),
            ]
        };
        assert_eq!(
            declared(&index(35, filters())),
            ["a.example", "*.b.example"]
        );
        // Before Android 12, one autoVerify filter verifies every web filter's hosts.
        assert_eq!(
            declared(&index(30, filters())),
            ["a.example", "*.b.example", "mixed.example", "plain.example"]
        );
        assert!(declared(&index(30, vec![web(&["x.example"], false, &["https"])])).is_empty());
    }

    #[test]
    fn records_answers_and_due_checks() {
        let mut d = Domains::new(["a.example".to_owned(), "b.example".to_owned()]);
        assert_eq!(d.due(0).count(), 2);
        d.record("a.example", Answer::Yes, 100);
        d.record("b.example", Answer::None, 100);
        assert_eq!(d.due(101).collect::<Vec<_>>(), Vec::<&str>::new());
        assert_eq!(
            d.due(100 + RETRY_NO_ANSWER).collect::<Vec<_>>(),
            ["b.example"]
        );
        assert!(d.verified("a.example"));
        // No answer keeps a verified host; a refusal ends it.
        d.record("a.example", Answer::None, 200);
        assert!(d.verified("a.example"));
        assert_eq!(d.entries[0].next, 200 + RETRY_NO_ANSWER);
        d.record("a.example", Answer::No, 300);
        assert!(!d.verified("a.example"));
        assert_eq!(d.entries[0].next, 300 + RETRY_REFUSED);
        assert_eq!(Domains::parse(&d.to_text()), d);
        assert_eq!(
            Domains::parse("not domains\nx\tverified\t1\n"),
            Domains::default()
        );
    }

    #[test]
    fn approves_as_aosp() {
        let mut d = Domains::new(["*.w.example".to_owned(), "v.example".to_owned()]);
        d.record("*.w.example", Answer::Yes, 1);
        d.record("v.example", Answer::Yes, 1);
        let chosen = ["u.example".to_owned()];
        assert_eq!(approval(&d, true, &chosen, "V.example"), VERIFIED);
        assert_eq!(approval(&d, true, &chosen, "a.w.example"), VERIFIED);
        assert_eq!(approval(&d, true, &chosen, "w.example"), VERIFIED);
        assert_eq!(approval(&d, true, &chosen, "aw.example"), 0);
        assert_eq!(approval(&d, true, &chosen, "u.example"), SELECTED);
        assert_eq!(approval(&d, true, &chosen, "other.example"), 0);
        assert_eq!(approval(&d, false, &chosen, "v.example"), 0);
    }

    #[test]
    fn finds_web_intents() {
        let intent = |data: &str, package: Option<&str>| Intent {
            action: Some(VIEW.into()),
            data: Some(data.into()),
            package: package.map(str::to_owned),
            ..Intent::default()
        };
        assert_eq!(
            web_host(&intent("HTTPS://Links.Example/p?q", None)).as_deref(),
            Some("links.example")
        );
        assert_eq!(
            web_host(&intent("http://x.example", None)).as_deref(),
            Some("x.example")
        );
        assert_eq!(web_host(&intent("https://x.example/", Some("p"))), None);
        assert_eq!(web_host(&intent("app://x.example/", None)), None);
    }
}
