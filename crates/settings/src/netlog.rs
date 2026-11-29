//! The network activity log: what each Droiduin app reached over the network and the names
//! it looked up, recorded by its sandbox's network broker while the user turns the log on in
//! the hub's Networking page (for every app, `[network] activity_log = "true"` in
//! `permissions.toml`, or for one, its table's `activity_log = "true"`), and shown there.
//!
//! - **What an entry is.** A connection or an unconnected UDP send ([`Connection`]: the
//!   transport, the destination address and port, the host name the app's own lookups through
//!   Droiduin's resolver gave for that address, the [`Outcome`] and whether it went through a
//!   VPN tunnel or the SOCKS proxy, [`Via`]), a socket refused for want of network access,
//!   or a DNS query ([`Query`]: the name, its type, and whether it was answered, with the
//!   addresses, blocked, unknown or failed). Repeats are aggregated ([`Key`]): one entry per
//!   app and destination (and outcome), with a count and the first and last time, never one
//!   per packet or connection.
//! - **Where.** One file per app in the prefix's `data/system/netlog/` ([`dir`]), the
//!   directory `0700` and the files `0600`: outside every app's view of `data/system` (a
//!   sandboxed app sees only the files Droiduin puts in its own view), so no app reads its own
//!   log or another's. Text, one entry per line ([`Entry::line`]), tab-separated.
//! - **Who writes.** Each broker (one per running app sandbox) buffers in memory and appends
//!   its aggregated entries every few seconds ([`append`]): one `write` of whole lines with
//!   `O_APPEND` under an exclusive `flock` on the directory's `.lock`, so brokers of several
//!   sandboxes (and the hub clearing a log) never interleave. A file that grew past
//!   [`COMPACT_AT`] is rewritten by the appender then, under the same lock: aggregated, entries
//!   older than [`KEEP_SECS`] dropped, at most [`MAX_ENTRIES`] kept (the latest), replaced by
//!   a rename.
//! - **Who reads.** The hub ([`read`]): it aggregates the lines again, so appended deltas and
//!   a compacted file read alike; a line cut short by a concurrent append is skipped.
//! - **Turning it off deletes.** The hub deletes an app's file when its log stops ([`clear`]),
//!   and a running broker does the same when it sees its setting go off, dropping what it
//!   buffered, so whichever comes last leaves nothing behind.

use std::{
    collections::HashMap,
    fmt::Write as _,
    fs::{self, File, OpenOptions},
    io::{self, Write as _},
    net::IpAddr,
    os::unix::fs::{DirBuilderExt as _, OpenOptionsExt as _},
    path::{Path, PathBuf},
};

use crate::firewall::Transport;

/// How long an entry is kept after it was last seen.
pub const KEEP_SECS: u64 = 7 * 24 * 60 * 60;
/// The most entries kept per app (the latest).
pub const MAX_ENTRIES: usize = 2000;
/// The file size past which an appender compacts the file.
pub const COMPACT_AT: u64 = 256 * 1024;
/// The longest host name or rule text kept.
const MAX_TEXT: usize = 253;
/// The most addresses an answered query keeps.
const MAX_ADDRESSES: usize = 4;

/// What happened to a connection or send.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum Outcome {
    Allowed,
    /// Blocked by this IP block rule (its text).
    Rule(String),
    /// Refused: the host's own services, or the cloud metadata service.
    Host,
    /// The app has no network access (no socket was made).
    NoAccess,
    /// It failed, with this errno name (`ECONNREFUSED`, ...).
    Failed(String),
}

/// How it left.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Via {
    Direct,
    /// Through the covering VPN app's tunnel.
    Vpn,
    /// Through the SOCKS proxy.
    Socks,
}

/// What a DNS query got.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Answer {
    /// An answer (its addresses, possibly none, are the entry's detail).
    Answered,
    /// A blocked domain: answered `0.0.0.0` and `::`.
    Blocked,
    /// No such name (NXDOMAIN).
    NoName,
    /// Failed (SERVFAIL, no server reached, ...).
    Failed,
}

/// What entries aggregate by.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub enum Key {
    /// A connection or an addressed send; `ip` `None` for a socket refused without network
    /// access.
    Connection {
        transport: Option<Transport>,
        ip: Option<IpAddr>,
        port: u16,
        outcome: Outcome,
        via: Via,
    },
    Query {
        name: String,
        qtype: u16,
        answer: Answer,
    },
}

/// One aggregated entry.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    pub key: Key,
    /// A connection's host name, a query's addresses (comma-separated); empty for none.
    pub detail: String,
    /// When it was first and last seen (Unix seconds).
    pub first: u64,
    pub last: u64,
    pub count: u64,
}

impl Entry {
    /// Whether it was blocked (by a rule, a blocked domain, for the host's sake or for want
    /// of network access).
    pub fn blocked(&self) -> bool {
        match &self.key {
            Key::Connection { outcome, .. } => {
                matches!(
                    outcome,
                    Outcome::Rule(_) | Outcome::Host | Outcome::NoAccess
                )
            }
            Key::Query { answer, .. } => *answer == Answer::Blocked,
        }
    }

    /// Takes in `other` (of the same key): counts add up, the times widen, the latest
    /// detail wins.
    fn merge(&mut self, other: Entry) {
        self.count = self.count.saturating_add(other.count);
        self.first = self.first.min(other.first);
        if other.last >= self.last && !other.detail.is_empty() {
            self.detail = other.detail;
        }
        self.last = self.last.max(other.last);
    }

    /// Its line in the file, with the final newline.
    pub fn line(&self) -> String {
        let mut out = String::with_capacity(96);
        match &self.key {
            Key::Connection {
                transport,
                ip,
                port,
                outcome,
                via,
            } => {
                let transport = match transport {
                    Some(Transport::Tcp) => "tcp",
                    Some(Transport::Udp) => "udp",
                    None => "other",
                };
                let ip = ip.map_or_else(|| "-".to_owned(), |ip| ip.to_string());
                let outcome = match outcome {
                    Outcome::Allowed => "allowed".to_owned(),
                    Outcome::Rule(rule) => format!("rule:{}", clean(rule)),
                    Outcome::Host => "host".to_owned(),
                    Outcome::NoAccess => "no-access".to_owned(),
                    Outcome::Failed(e) => format!("failed:{}", clean(e)),
                };
                let via = match via {
                    Via::Direct => "direct",
                    Via::Vpn => "vpn",
                    Via::Socks => "socks",
                };
                let _ = write!(
                    out,
                    "c\t{}\t{}\t{}\t{transport}\t{ip}\t{port}\t{outcome}\t{via}",
                    self.first, self.last, self.count
                );
            }
            Key::Query {
                name,
                qtype,
                answer,
            } => {
                let answer = match answer {
                    Answer::Answered => "answered",
                    Answer::Blocked => "blocked",
                    Answer::NoName => "no-name",
                    Answer::Failed => "failed",
                };
                let _ = write!(
                    out,
                    "q\t{}\t{}\t{}\t{qtype}\t{}\t{answer}",
                    self.first,
                    self.last,
                    self.count,
                    clean(name)
                );
            }
        }
        let detail = clean(&self.detail);
        out.push('\t');
        out.push_str(if detail.is_empty() { "-" } else { &detail });
        out.push('\n');
        out
    }

    /// Reads one line (without its newline); `None` when malformed.
    pub fn parse(line: &str) -> Option<Entry> {
        let mut f = line.split('\t');
        let kind = f.next()?;
        let first = f.next()?.parse().ok()?;
        let last = f.next()?.parse().ok()?;
        let count = f.next()?.parse().ok()?;
        let key = match kind {
            "c" => {
                let transport = match f.next()? {
                    "tcp" => Some(Transport::Tcp),
                    "udp" => Some(Transport::Udp),
                    "other" => None,
                    _ => return None,
                };
                let ip = match f.next()? {
                    "-" => None,
                    ip => Some(ip.parse().ok()?),
                };
                let port = f.next()?.parse().ok()?;
                let outcome = match f.next()? {
                    "allowed" => Outcome::Allowed,
                    "host" => Outcome::Host,
                    "no-access" => Outcome::NoAccess,
                    o => match (o.strip_prefix("rule:"), o.strip_prefix("failed:")) {
                        (Some(rule), _) => Outcome::Rule(rule.to_owned()),
                        (_, Some(e)) => Outcome::Failed(e.to_owned()),
                        _ => return None,
                    },
                };
                let via = match f.next()? {
                    "direct" => Via::Direct,
                    "vpn" => Via::Vpn,
                    "socks" => Via::Socks,
                    _ => return None,
                };
                Key::Connection {
                    transport,
                    ip,
                    port,
                    outcome,
                    via,
                }
            }
            "q" => {
                let qtype = f.next()?.parse().ok()?;
                let name = f.next()?.to_owned();
                let answer = match f.next()? {
                    "answered" => Answer::Answered,
                    "blocked" => Answer::Blocked,
                    "no-name" => Answer::NoName,
                    "failed" => Answer::Failed,
                    _ => return None,
                };
                Key::Query {
                    name,
                    qtype,
                    answer,
                }
            }
            _ => return None,
        };
        let detail = match f.next()? {
            "-" => String::new(),
            d => d.to_owned(),
        };
        if f.next().is_some() {
            return None;
        }
        Some(Entry {
            key,
            detail,
            first,
            last,
            count,
        })
    }
}

/// `text` safe for a field: printable ASCII but tab, at most [`MAX_TEXT`] bytes (names come
/// from apps' queries, so anything).
fn clean(text: &str) -> String {
    text.chars()
        .take(MAX_TEXT)
        .map(|c| match c {
            ' '..='~' => c,
            _ => '?',
        })
        .collect()
}

/// A query's addresses as an entry's detail.
pub fn addresses_detail(addresses: &[IpAddr]) -> String {
    let mut out = String::new();
    for ip in addresses.iter().take(MAX_ADDRESSES) {
        if !out.is_empty() {
            out.push(',');
        }
        let _ = write!(out, "{ip}");
    }
    out
}

/// Entries aggregated by key (the broker's buffer, and what [`read`] builds).
#[derive(Debug, Default)]
pub struct Aggregate {
    entries: Vec<Entry>,
    index: HashMap<Key, usize>,
}

impl Aggregate {
    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    /// Counts one more `key` seen at `now`, with its `detail` (empty keeps the last one).
    pub fn record(&mut self, key: Key, detail: &str, now: u64) {
        if let Some(&i) = self.index.get(&key) {
            let e = &mut self.entries[i];
            e.count = e.count.saturating_add(1);
            e.last = e.last.max(now);
            if !detail.is_empty() && e.detail != detail {
                detail.clone_into(&mut e.detail);
            }
            return;
        }
        self.add(Entry {
            key,
            detail: detail.to_owned(),
            first: now,
            last: now,
            count: 1,
        });
    }

    /// Takes in a whole entry.
    pub fn add(&mut self, entry: Entry) {
        match self.index.get(&entry.key) {
            Some(&i) => self.entries[i].merge(entry),
            None => {
                self.index.insert(entry.key.clone(), self.entries.len());
                self.entries.push(entry);
            }
        }
    }

    /// The entries, latest first, those last seen before `now - KEEP_SECS` dropped, at most
    /// [`MAX_ENTRIES`].
    pub fn finish(self, now: u64) -> Vec<Entry> {
        let oldest = now.saturating_sub(KEEP_SECS);
        let mut out: Vec<Entry> = self
            .entries
            .into_iter()
            .filter(|e| e.last >= oldest)
            .collect();
        out.sort_by(|a, b| b.last.cmp(&a.last).then(b.count.cmp(&a.count)));
        out.truncate(MAX_ENTRIES);
        out
    }

    /// Empties it, returning the entries in the order first seen.
    pub fn take(&mut self) -> Vec<Entry> {
        self.index.clear();
        std::mem::take(&mut self.entries)
    }
}

/// `<prefix>/data/system/netlog`.
pub fn dir(prefix: &Path) -> PathBuf {
    prefix.join("data/system/netlog")
}

/// The log file of `package` in `dir`; `None` for a name that isn't a package name (it would
/// leave the directory).
fn path(dir: &Path, package: &str) -> Option<PathBuf> {
    let ok = !package.is_empty()
        && !package.starts_with('.')
        && package
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'_');
    ok.then(|| dir.join(format!("{package}.log")))
}

fn invalid(package: &str) -> io::Error {
    io::Error::new(
        io::ErrorKind::InvalidInput,
        format!("not a package name: {package:?}"),
    )
}

/// The directory (made `0700`) locked for writing: held until the file returned closes.
fn lock(dir: &Path) -> io::Result<File> {
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(dir)?;
    let lock = OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(false)
        .mode(0o600)
        .custom_flags(nofollow())
        .open(dir.join(".lock"))?;
    lock.lock()?;
    Ok(lock)
}

/// `O_NOFOLLOW`: a planted symlink is never written through.
fn nofollow() -> i32 {
    rustix::fs::OFlags::NOFOLLOW.bits() as i32
}

/// Appends `entries` to `package`'s log in `dir` (see the module docs), compacting the file
/// once it is past [`COMPACT_AT`].
pub fn append(dir: &Path, package: &str, entries: &[Entry], now: u64) -> io::Result<()> {
    if entries.is_empty() {
        return Ok(());
    }
    let path = path(dir, package).ok_or_else(|| invalid(package))?;
    let text: String = entries.iter().map(Entry::line).collect();
    let _lock = lock(dir)?;
    let mut file = OpenOptions::new()
        .append(true)
        .create(true)
        .mode(0o600)
        .custom_flags(nofollow())
        .open(&path)?;
    file.write_all(text.as_bytes())?;
    if file.metadata()?.len() > COMPACT_AT {
        drop(file);
        compact(&path, now)?;
    }
    Ok(())
}

/// Rewrites the file at `path` aggregated and capped; the lock is held.
fn compact(path: &Path, now: u64) -> io::Result<()> {
    let entries = read_path(path, now)?;
    let text: String = entries.iter().map(Entry::line).collect();
    let tmp = path.with_extension("log.tmp");
    let _ = fs::remove_file(&tmp);
    let mut file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(0o600)
        .open(&tmp)?;
    file.write_all(text.as_bytes())?;
    drop(file);
    fs::rename(&tmp, path)
}

/// `package`'s entries in `dir`, aggregated, latest first, capped as [`Aggregate::finish`]
/// says; none when it has no log.
pub fn read(dir: &Path, package: &str, now: u64) -> io::Result<Vec<Entry>> {
    let path = path(dir, package).ok_or_else(|| invalid(package))?;
    read_path(&path, now)
}

fn read_path(path: &Path, now: u64) -> io::Result<Vec<Entry>> {
    let text = match fs::read(path) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(e) => return Err(e),
    };
    let text = String::from_utf8_lossy(&text);
    let mut all = Aggregate::default();
    // A last line without its newline is an append still being written.
    let whole = match text.rfind('\n') {
        Some(end) => &text[..end],
        None => "",
    };
    for entry in whole.lines().filter_map(Entry::parse) {
        all.add(entry);
    }
    Ok(all.finish(now))
}

/// The packages with a log in `dir`.
pub fn packages(dir: &Path) -> Vec<String> {
    let Ok(entries) = fs::read_dir(dir) else {
        return Vec::new();
    };
    let mut out: Vec<String> = entries
        .filter_map(|e| {
            let name = e.ok()?.file_name().into_string().ok()?;
            let package = name.strip_suffix(".log")?;
            path(dir, package).map(|_| package.to_owned())
        })
        .collect();
    out.sort();
    out
}

/// Deletes `package`'s log in `dir`.
pub fn clear(dir: &Path, package: &str) -> io::Result<()> {
    let path = path(dir, package).ok_or_else(|| invalid(package))?;
    if !dir.exists() {
        return Ok(());
    }
    let _lock = lock(dir)?;
    match fs::remove_file(path) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt as _;

    fn conn(ip: &str, port: u16, outcome: Outcome) -> Key {
        Key::Connection {
            transport: Some(Transport::Tcp),
            ip: Some(ip.parse().unwrap()),
            port,
            outcome,
            via: Via::Direct,
        }
    }

    fn query(name: &str, answer: Answer) -> Key {
        Key::Query {
            name: name.into(),
            qtype: 1,
            answer,
        }
    }

    fn temp(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("netlog-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        dir
    }

    #[test]
    fn lines_round_trip() {
        let entries = [
            Entry {
                key: conn("192.0.2.7", 443, Outcome::Allowed),
                detail: "a.test".into(),
                first: 1,
                last: 5,
                count: 3,
            },
            Entry {
                key: conn("2001:db8::1", 53, Outcome::Rule("2001:db8::/32 udp".into())),
                detail: String::new(),
                first: 2,
                last: 2,
                count: 1,
            },
            Entry {
                key: Key::Connection {
                    transport: None,
                    ip: None,
                    port: 0,
                    outcome: Outcome::NoAccess,
                    via: Via::Direct,
                },
                detail: String::new(),
                first: 2,
                last: 9,
                count: 4,
            },
            Entry {
                key: Key::Connection {
                    transport: Some(Transport::Udp),
                    ip: Some("198.51.100.1".parse().unwrap()),
                    port: 9,
                    outcome: Outcome::Failed("ENETUNREACH".into()),
                    via: Via::Vpn,
                },
                detail: String::new(),
                first: 3,
                last: 3,
                count: 1,
            },
            Entry {
                key: query("a.test", Answer::Answered),
                detail: "192.0.2.7,2001:db8::7".into(),
                first: 1,
                last: 1,
                count: 1,
            },
            Entry {
                key: query("ads.test", Answer::Blocked),
                detail: String::new(),
                first: 1,
                last: 1,
                count: 2,
            },
        ];
        for e in &entries {
            let line = e.line();
            assert!(line.ends_with('\n') && line.matches('\n').count() == 1);
            assert_eq!(Entry::parse(line.trim_end()).as_ref(), Some(e), "{line}");
        }
        for bad in ["", "c\t1", "x\t1\t1\t1", "q\t1\t1\t1\t1\ta\tmaybe\t-"] {
            assert_eq!(Entry::parse(bad), None, "{bad}");
        }
    }

    #[test]
    fn names_from_apps_cannot_break_lines() {
        let e = Entry {
            key: query("evil\tname\nc\t1", Answer::NoName),
            detail: "x\ty".into(),
            first: 1,
            last: 1,
            count: 1,
        };
        let line = e.line();
        assert_eq!(line.matches('\n').count(), 1);
        let back = Entry::parse(line.trim_end()).unwrap();
        assert_eq!(back.key, query("evil?name?c?1", Answer::NoName));
        assert_eq!(back.detail, "x?y");
    }

    #[test]
    fn repeats_aggregate() {
        let mut agg = Aggregate::default();
        let k = conn("192.0.2.7", 443, Outcome::Allowed);
        agg.record(k.clone(), "", 10);
        agg.record(k.clone(), "a.test", 12);
        agg.record(k.clone(), "", 15);
        agg.record(conn("192.0.2.7", 80, Outcome::Allowed), "", 11);
        // A different outcome is another entry.
        agg.record(conn("192.0.2.7", 443, Outcome::Host), "", 11);
        assert_eq!(agg.len(), 3);
        let out = agg.finish(20);
        assert_eq!(out[0].key, k);
        assert_eq!((out[0].first, out[0].last, out[0].count), (10, 15, 3));
        assert_eq!(out[0].detail, "a.test");
    }

    #[test]
    fn caps_by_age_and_count() {
        let mut agg = Aggregate::default();
        let now = 100 * KEEP_SECS;
        agg.record(
            conn("192.0.2.1", 1, Outcome::Allowed),
            "",
            now - KEEP_SECS - 1,
        );
        agg.record(conn("192.0.2.2", 1, Outcome::Allowed), "", now - KEEP_SECS);
        for port in 0..MAX_ENTRIES as u16 + 10 {
            agg.record(conn("192.0.2.3", port, Outcome::Allowed), "", now - 5);
        }
        let out = agg.finish(now);
        assert_eq!(out.len(), MAX_ENTRIES);
        assert!(out.iter().all(|e| e.last == now - 5));
        let mut agg = Aggregate::default();
        agg.record(
            conn("192.0.2.1", 1, Outcome::Allowed),
            "",
            now - KEEP_SECS - 1,
        );
        agg.record(conn("192.0.2.2", 1, Outcome::Allowed), "", now - KEEP_SECS);
        let out = agg.finish(now);
        assert_eq!(out.len(), 1);
        assert_eq!(out[0].key, conn("192.0.2.2", 1, Outcome::Allowed));
    }

    #[test]
    fn files_append_read_compact_and_clear() {
        let dir = temp("files");
        let now = 1_000_000;
        let k = conn("192.0.2.7", 443, Outcome::Allowed);
        let delta = |count, detail: &str| Entry {
            key: k.clone(),
            detail: detail.into(),
            first: now,
            last: now,
            count,
        };
        append(&dir, "org.x", &[delta(2, "")], now).unwrap();
        append(&dir, "org.x", &[delta(3, "a.test")], now).unwrap();
        // A partial line from an append in progress is skipped.
        let path = path(&dir, "org.x").unwrap();
        let mut f = OpenOptions::new().append(true).open(&path).unwrap();
        f.write_all(b"c\t1\t2").unwrap();
        let out = read(&dir, "org.x", now).unwrap();
        assert_eq!(out, [delta(5, "a.test")]);
        let mode = |p: &Path| fs::metadata(p).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode(&dir), 0o700);
        assert_eq!(mode(&path), 0o600);
        assert_eq!(packages(&dir), ["org.x"]);
        assert!(read(&dir, "org.none", now).unwrap().is_empty());

        // Past the size cap, the next append compacts.
        let many: Vec<Entry> = (0..8000u16)
            .map(|port| Entry {
                key: conn("192.0.2.9", port, Outcome::Allowed),
                detail: String::new(),
                first: now,
                last: now + 1,
                count: 1,
            })
            .collect();
        append(&dir, "org.x", &many, now).unwrap();
        assert!(fs::metadata(&path).unwrap().len() < COMPACT_AT);
        assert_eq!(mode(&path), 0o600);
        let out = read(&dir, "org.x", now).unwrap();
        assert_eq!(out.len(), MAX_ENTRIES);

        assert!(append(&dir, "../x", &[delta(1, "")], now).is_err());
        assert!(read(&dir, ".lock", now).is_err());
        clear(&dir, "org.x").unwrap();
        clear(&dir, "org.x").unwrap();
        assert!(packages(&dir).is_empty());
        clear(&temp("none"), "org.x").unwrap();
        fs::remove_dir_all(&dir).unwrap();
    }
}
