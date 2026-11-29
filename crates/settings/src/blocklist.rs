//! Domain blocklist subscriptions: lists the hub downloads (never apps), compiled into one
//! file each that every sandboxed app's DNS resolver reads, and how a name is looked up in
//! them.
//!
//! A list is text in hosts format (`0.0.0.0 ads.example.com`, as AdAway's and StevenBlack's
//! lists; each name blocked exactly, as a hosts file means it) or plain-domain format, one
//! entry per line: `ads.example.com` (that name), `*.example.com` (the name and every name
//! under it, as wildcard lists write it) or `||example.com^` (the same, AdGuard's domain
//! rule). `#` and `!` start comments; the names a hosts file gives the machine itself
//! (`localhost`, `broadcasthost`, ...) are skipped; every other line that isn't one of those
//! counts as an error (the first is kept to show). A list may hold at most [`MAX_ENTRIES`]
//! names, and a download at most [`MAX_BYTES`].
//!
//! The compiled file (`<prefix>/data/system/blocklist-<hash of the URL>.txt`, written
//! atomically, so a resolver that maps it keeps a consistent copy) holds the entries, lower
//! case, in their rule form (`name` or `*.name`), one per line, sorted bytewise, with header
//! lines that start with `#` (which sort first): the URL, when it was fetched and how many
//! lines were skipped. A resolver looks a name up with binary searches over the bytes
//! ([`Compiled::blocks`]), without parsing or holding a copy of its own.

use std::{
    fs, io,
    path::{Path, PathBuf},
};

use crate::dns::valid_hostname;

/// The most names one list may hold.
pub const MAX_ENTRIES: usize = 1_000_000;
/// The largest download read.
pub const MAX_BYTES: u64 = 32 << 20;
/// How old a list may get before the hub fetches it again.
pub const REFRESH_SECS: u64 = 24 * 60 * 60;
/// The prefix of the compiled files' names in `data/system`.
pub const FILE_PREFIX: &str = "blocklist-";

/// A list's text, parsed.
#[derive(Debug, Default, PartialEq)]
pub struct Parsed {
    /// Its entries in rule form (`name` or `*.name`), lower case, possibly repeated.
    pub entries: Vec<String>,
    /// How many lines were neither an entry nor a comment.
    pub skipped: usize,
    /// The first such line: its number (from 1) and text.
    pub first_error: Option<(usize, String)>,
}

/// Names hosts files give the machine itself.
const OWN_NAMES: [&str; 8] = [
    "localhost",
    "localhost.localdomain",
    "local",
    "broadcasthost",
    "ip6-localhost",
    "ip6-loopback",
    "ip6-allnodes",
    "ip6-allrouters",
];

/// Reads a list (see the module docs); `Err` past [`MAX_ENTRIES`].
pub fn parse(text: &str) -> Result<Parsed, String> {
    let mut out = Parsed::default();
    for (n, line) in text.lines().enumerate() {
        let line = line.split(['#', '!']).next().unwrap_or("").trim();
        if line.is_empty() {
            continue;
        }
        let mut words = line.split_whitespace();
        let first = words.next().unwrap_or("");
        let ok = if first.parse::<std::net::IpAddr>().is_ok() {
            let mut any = false;
            for name in words {
                let name = name.to_ascii_lowercase();
                any = true;
                if OWN_NAMES.contains(&name.as_str()) {
                    continue;
                }
                match valid_hostname(&name) {
                    true => out.entries.push(name.trim_end_matches('.').to_owned()),
                    false => {
                        any = false;
                        break;
                    }
                }
            }
            any
        } else if words.next().is_none() {
            let lower = first.to_ascii_lowercase();
            let (name, wild) = match lower.strip_prefix("||").and_then(|r| r.strip_suffix('^')) {
                Some(name) => (name, true),
                None => match lower.strip_prefix("*.") {
                    Some(name) => (name, true),
                    None => (lower.as_str(), false),
                },
            };
            let name = name.trim_end_matches('.');
            let ok = valid_hostname(name);
            if ok {
                out.entries.push(match wild {
                    true => format!("*.{name}"),
                    false => name.to_owned(),
                });
            }
            ok
        } else {
            false
        };
        if !ok {
            out.skipped += 1;
            if out.first_error.is_none() {
                out.first_error = Some((n + 1, line.chars().take(80).collect()));
            }
        }
        if out.entries.len() > MAX_ENTRIES {
            return Err(format!("more than {MAX_ENTRIES} names"));
        }
    }
    Ok(out)
}

/// The compiled file of the list at `url` in `system_dir` (`<prefix>/data/system`).
pub fn path(system_dir: &Path, url: &str) -> PathBuf {
    // FNV-1a: a stable file name per URL.
    let hash = url.bytes().fold(0xcbf2_9ce4_8422_2325u64, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3)
    });
    system_dir.join(format!("{FILE_PREFIX}{hash:016x}.txt"))
}

/// What a compiled file's header says.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Info {
    pub url: String,
    /// When it was fetched (Unix seconds).
    pub fetched: u64,
    pub entries: usize,
    pub skipped: usize,
    /// The first skipped line, as `line <n>: <text>`.
    pub first_error: Option<String>,
}

/// Writes the compiled file of `parsed` from `url`, fetched at `fetched`, to `path`.
pub fn write(path: &Path, url: &str, parsed: &Parsed, fetched: u64) -> io::Result<()> {
    let mut lines: Vec<&str> = parsed.entries.iter().map(String::as_str).collect();
    lines.sort_unstable();
    lines.dedup();
    let mut header = vec![
        format!("#entries {}", lines.len()),
        format!("#fetched {fetched}"),
        format!("#skipped {}", parsed.skipped),
        // A URL with a line break would end the header line early: never one of those.
        format!("#url {}", url.replace(['\n', '\r'], "")),
    ];
    if let Some((n, text)) = &parsed.first_error {
        header.push(format!(
            "#error line {n}: {}",
            text.replace(['\n', '\r'], "")
        ));
    }
    header.sort();
    let mut text = String::with_capacity(lines.iter().map(|l| l.len() + 1).sum::<usize>() + 256);
    for line in header.iter().map(String::as_str).chain(lines) {
        text.push_str(line);
        text.push('\n');
    }
    crate::store::write_atomic(path, &text)
}

/// Reads the header of the compiled file at `path`.
pub fn info(path: &Path) -> io::Result<Info> {
    let mut info = Info::default();
    let text = fs::read(path)?;
    for line in text.split(|&b| b == b'\n') {
        let Some(line) = line.strip_prefix(b"#") else {
            break;
        };
        let line = String::from_utf8_lossy(line);
        let (key, value) = line.split_once(' ').unwrap_or((&line, ""));
        match key {
            "url" => info.url = value.to_owned(),
            "fetched" => info.fetched = value.parse().unwrap_or(0),
            "entries" => info.entries = value.parse().unwrap_or(0),
            "skipped" => info.skipped = value.parse().unwrap_or(0),
            "error" => info.first_error = Some(value.to_owned()),
            _ => {}
        }
    }
    Ok(info)
}

/// A compiled file's bytes (see the module docs).
pub struct Compiled<'a>(pub &'a [u8]);

impl Compiled<'_> {
    /// Whether the list blocks `name` (lower case, without a final dot): it holds the name,
    /// or `*.` before the name or any domain above it.
    pub fn blocks(&self, name: &str) -> bool {
        if self.contains(name.as_bytes()) {
            return true;
        }
        let mut key = Vec::with_capacity(name.len() + 2);
        let mut rest = name;
        loop {
            key.clear();
            key.extend_from_slice(b"*.");
            key.extend_from_slice(rest.as_bytes());
            if self.contains(&key) {
                return true;
            }
            match rest.split_once('.') {
                Some((_, parent)) if !parent.is_empty() => rest = parent,
                _ => return false,
            }
        }
    }

    /// Whether `key` is one of the sorted lines.
    fn contains(&self, key: &[u8]) -> bool {
        let data = self.0;
        let (mut lo, mut hi) = (0, data.len());
        while lo < hi {
            let mid = lo + (hi - lo) / 2;
            let start = data[lo..mid]
                .iter()
                .rposition(|&b| b == b'\n')
                .map_or(lo, |i| lo + i + 1);
            let end = data[start..hi]
                .iter()
                .position(|&b| b == b'\n')
                .map_or(hi, |i| start + i);
            match data[start..end].cmp(key) {
                std::cmp::Ordering::Equal => return true,
                std::cmp::Ordering::Less => lo = end + 1,
                std::cmp::Ordering::Greater => hi = start,
            }
        }
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_hosts_and_domain_lists() {
        let text = "# StevenBlack-like\n127.0.0.1 localhost\n0.0.0.0 Ads.Example.com tracker.test # inline\n\
                    ::1 ip6-localhost\n\n! adblock comment\nplain.test\n*.wild.test\n||adguard.test^\n\
                    not a domain line\n0.0.0.0 bad..name\n";
        let parsed = parse(text).unwrap();
        assert_eq!(
            parsed.entries,
            [
                "ads.example.com",
                "tracker.test",
                "plain.test",
                "*.wild.test",
                "*.adguard.test"
            ]
        );
        assert_eq!(parsed.skipped, 2);
        assert_eq!(parsed.first_error, Some((10, "not a domain line".into())));
    }

    #[test]
    fn too_many_names() {
        let text = "a.test\n".repeat(MAX_ENTRIES + 1);
        assert!(parse(&text).is_err());
    }

    #[test]
    fn compiled_files_round_trip_and_match() {
        let dir = std::env::temp_dir().join(format!("droiduin-blocklist-{}", std::process::id()));
        let url = "https://lists.example/hosts.txt";
        let file = path(&dir, url);
        assert!(
            file.file_name()
                .unwrap()
                .to_str()
                .unwrap()
                .starts_with(FILE_PREFIX)
        );
        assert_eq!(file, path(&dir, url));
        assert_ne!(file, path(&dir, "https://lists.example/other.txt"));
        let parsed = parse("0.0.0.0 b.test a.test\n*.wild.test\nb.test\nnonsense line\n").unwrap();
        write(&file, url, &parsed, 1_800_000_000).unwrap();
        let info = info(&file).unwrap();
        assert_eq!(
            info,
            Info {
                url: url.into(),
                fetched: 1_800_000_000,
                entries: 3,
                skipped: 1,
                first_error: Some("line 4: nonsense line".into()),
            }
        );
        let data = fs::read(&file).unwrap();
        let list = Compiled(&data);
        for name in [
            "a.test",
            "b.test",
            "wild.test",
            "x.wild.test",
            "a.b.wild.test",
        ] {
            assert!(list.blocks(name), "{name}");
        }
        for name in [
            "c.test",
            "x.a.test",
            "test",
            "wild.tes",
            "awild.test",
            "url",
            "",
        ] {
            assert!(!list.blocks(name), "{name}");
        }
        assert!(!Compiled(b"").blocks("a.test"));
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn binary_search_finds_every_line() {
        let mut names: Vec<String> = (0..500).map(|i| format!("n{i}.example")).collect();
        names.sort();
        let data = names.join("\n");
        let list = Compiled(data.as_bytes());
        for n in &names {
            assert!(list.contains(n.as_bytes()), "{n}");
        }
        assert!(!list.contains(b"n500.example"));
        assert!(!list.contains(b"m.example"));
    }
}
