//! Domain blocklist subscriptions for the Networking page: the hub downloads each list
//! (never an app), parses it and writes its compiled file, which every running app's DNS
//! resolver maps at once (`settings::blocklist`). A list is fetched when added, on the
//! user's "Refresh", and once it is a day old ([`stale`]: checked when the hub starts and
//! every hour while it runs). A failed download or a list with no domain keeps the last good
//! copy and reports why; lines that aren't entries are counted and the first one shown.

use std::{
    io::Read,
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

use settings::blocklist::{self, Info, MAX_BYTES, REFRESH_SECS};

/// What the page knows of a list.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct ListState {
    /// The compiled file's header, once fetched.
    pub info: Option<Info>,
    /// Why the last fetch failed.
    pub error: Option<String>,
    /// A fetch is running.
    pub busy: bool,
}

/// `<prefix>/data/system`, where the compiled lists are.
pub fn system_dir(prefix: &prefix::Prefix) -> PathBuf {
    let permissions = settings::permissions_path(&prefix.root);
    permissions
        .parent()
        .map(Path::to_owned)
        .unwrap_or(permissions)
}

fn now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

/// The state of `url`'s list from its compiled file.
pub fn read(dir: &Path, url: &str) -> ListState {
    ListState {
        info: blocklist::info(&blocklist::path(dir, url)).ok(),
        ..ListState::default()
    }
}

/// Whether `url`'s list is missing or a day old.
pub fn stale(dir: &Path, url: &str) -> bool {
    blocklist::info(&blocklist::path(dir, url))
        .map_or(true, |i| now().saturating_sub(i.fetched) >= REFRESH_SECS)
}

/// Whether `url` is one the hub fetches: https only, as a list fetched over plain HTTP could
/// be changed on the way (a network on the path blocking or unblocking what it likes).
pub fn valid_url(url: &str) -> bool {
    let rest = url.strip_prefix("https://");
    rest.is_some_and(|r| !r.is_empty() && !r.starts_with('/')) && !url.contains(char::is_whitespace)
}

/// What the hub says of a list it doesn't fetch over plain HTTP (one added before it
/// required HTTPS).
pub const HTTP_REFUSED: &str = "Not fetched over http://, which anyone on the way could change: use the list's https:// \
     address.";

/// Downloads, parses and compiles `url`'s list into `dir` (off the UI thread), over HTTPS
/// only; its header.
pub fn fetch(dir: &Path, url: &str) -> Result<Info, String> {
    if !url.starts_with("https://") {
        return Err(HTTP_REFUSED.into());
    }
    fetch_with(dir, url, crate::http::open_https)
}

fn fetch_with(
    dir: &Path,
    url: &str,
    open: fn(&str) -> Result<Box<dyn Read>, String>,
) -> Result<Info, String> {
    let mut body = Vec::new();
    open(url)?
        .take(MAX_BYTES + 1)
        .read_to_end(&mut body)
        .map_err(|e| format!("{url}: {e}"))?;
    if body.len() as u64 > MAX_BYTES {
        return Err(format!("larger than {} MB", MAX_BYTES >> 20));
    }
    let parsed = blocklist::parse(&String::from_utf8_lossy(&body))?;
    if parsed.entries.is_empty() {
        return Err(match &parsed.first_error {
            Some((n, line)) => format!("no domains in it (line {n}: {line})"),
            None => "no domains in it".into(),
        });
    }
    let path = blocklist::path(dir, url);
    blocklist::write(&path, url, &parsed, now()).map_err(|e| e.to_string())?;
    blocklist::info(&path).map_err(|e| e.to_string())
}

/// Deletes `url`'s compiled file (the list was removed).
pub fn remove(dir: &Path, url: &str) {
    let _ = std::fs::remove_file(blocklist::path(dir, url));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fetches_compiles_and_reports() {
        let dir = std::env::temp_dir().join(format!("hub-blocklists-{}", std::process::id()));
        let base = crate::http::serve(vec![
            (
                "/hosts".into(),
                b"# list\n0.0.0.0 ads.example\n0.0.0.0 bad..name\n".to_vec(),
            ),
            ("/empty".into(), b"# nothing\n<html>\n".to_vec()),
        ]);
        let url = format!("{base}/hosts");
        assert!(stale(&dir, &url));
        // The test server is plain HTTP, which the hub refuses.
        assert_eq!(fetch(&dir, &url).unwrap_err(), HTTP_REFUSED);
        assert!(crate::http::open_https(&url).is_err());
        let fetch = |dir: &Path, url: &str| fetch_with(dir, url, crate::http::open);
        let info = fetch(&dir, &url).unwrap();
        assert_eq!((info.entries, info.skipped), (1, 1));
        assert_eq!(read(&dir, &url).info, Some(info));
        assert!(!stale(&dir, &url));
        let empty = fetch(&dir, &format!("{base}/empty")).unwrap_err();
        assert!(
            empty.contains("no domains in it (line 2: <html>)"),
            "{empty}"
        );
        assert!(fetch(&dir, &format!("{base}/missing")).is_err());
        remove(&dir, &url);
        assert!(stale(&dir, &url));
        assert!(valid_url("https://example.com/hosts.txt"));
        for bad in [
            "http://example.com",
            "ftp://x/y",
            "https://",
            "https:///x",
            "example.com",
            "https://a b",
        ] {
            assert!(!valid_url(bad), "{bad}");
        }
        let _ = std::fs::remove_dir_all(dir);
    }
}
