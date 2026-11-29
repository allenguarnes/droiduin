//! The broker's side of the network activity log (`settings::netlog`): while the user has the
//! app's log on, the connections and addressed sends the broker makes ([`super::connect`],
//! [`super::send`], [`super::pending`]), the sockets it refuses for want of network access
//! ([`super::seccomp`]) and the app's DNS queries to Droiduin's resolver ([`super::dns`])
//! are counted here, and appended to the app's log file every [`FLUSH`] (and when the app
//! ends), never on the path of the app's call.
//!
//! A connection's host name is the name whose answer gave its address, from the app's own
//! queries through the resolver ([`Names`]: two bounded generations, so recent names stay
//! and memory doesn't grow). Turning the log off drops what is buffered and the names, and
//! deletes the app's file (the hub deletes it too: whichever comes last leaves nothing).
//!
//! Off, every call here returns at its first test: no address parsed, no allocation.

use std::{
    cell::{Cell, RefCell},
    collections::HashMap,
    net::IpAddr,
    path::PathBuf,
    time::{Duration, Instant, SystemTime},
};

use settings::{
    firewall::{BlockRule, Transport},
    netlog::{self, Aggregate, Answer, Key, Outcome, Via},
};

use super::{destination::inet_address, host_local, seccomp};

/// How long entries wait in memory before they are appended.
const FLUSH: Duration = Duration::from_secs(2);
/// The most distinct entries buffered: more are appended at once.
const MAX_BUFFERED: usize = 2048;
/// The most addresses one generation of [`Names`] holds.
const NAMES_PER_GENERATION: usize = 2048;

/// The host names the app's lookups gave, by address.
#[derive(Default)]
struct Names {
    current: HashMap<IpAddr, String>,
    previous: HashMap<IpAddr, String>,
}

impl Names {
    fn insert(&mut self, ip: IpAddr, name: &str) {
        if self.current.len() >= NAMES_PER_GENERATION {
            self.previous = std::mem::take(&mut self.current);
        }
        self.current.insert(ip, name.to_owned());
    }

    fn get(&self, ip: IpAddr) -> &str {
        self.current
            .get(&ip)
            .or_else(|| self.previous.get(&ip))
            .map_or("", String::as_str)
    }
}

/// Where a connection or send went, for its entry once its outcome is known.
#[derive(Debug, Clone, Copy)]
pub(super) struct Destination {
    transport: Option<Transport>,
    ip: IpAddr,
    port: u16,
    via: Via,
}

/// The app's activity, buffered (see the module docs).
pub(super) struct Activity {
    on: Cell<bool>,
    dir: PathBuf,
    package: String,
    buffer: RefCell<Aggregate>,
    names: RefCell<Names>,
    /// When the buffer is next appended (`None`: empty).
    flush_at: Cell<Option<Instant>>,
}

impl Activity {
    /// The activity of `package` of `prefix`, recorded when `on`.
    pub(super) fn new(prefix: &std::path::Path, package: &str, on: bool) -> Activity {
        Activity {
            on: Cell::new(on),
            dir: netlog::dir(prefix),
            package: package.to_owned(),
            buffer: RefCell::default(),
            names: RefCell::default(),
            flush_at: Cell::new(None),
        }
    }

    /// Follows the app's setting; turned off, forgets everything and deletes the app's log.
    pub(super) fn set(&self, on: bool) {
        if self.on.replace(on) == on || on {
            return;
        }
        self.buffer.borrow_mut().take();
        *self.names.borrow_mut() = Names::default();
        self.flush_at.set(None);
        if let Err(e) = netlog::clear(&self.dir, &self.package) {
            eprintln!("W/droiduin: network activity log not deleted: {e}");
        }
    }

    /// When the buffer is next appended, for the broker's poll.
    pub(super) fn deadline(&self) -> Option<Instant> {
        self.flush_at.get()
    }

    /// Appends the buffer when it is due, or `now` (the app ended).
    pub(super) fn flush(&self, now: bool) {
        let due = self.flush_at.get().is_some_and(|at| Instant::now() >= at);
        if !(due || now && !self.buffer.borrow().is_empty()) {
            return;
        }
        self.flush_at.set(None);
        let entries = self.buffer.borrow_mut().take();
        if let Err(e) = netlog::append(&self.dir, &self.package, &entries, unix_now()) {
            eprintln!("W/droiduin: network activity not recorded: {e}");
        }
    }

    fn record(&self, key: Key, detail: &str) {
        let full = {
            let mut buffer = self.buffer.borrow_mut();
            buffer.record(key, detail, unix_now());
            buffer.len() >= MAX_BUFFERED
        };
        if self.flush_at.get().is_none() {
            self.flush_at.set(Some(Instant::now() + FLUSH));
        }
        if full {
            self.flush(true);
        }
    }

    /// Where a socket of `transport` connects or sends: `address` (a `sockaddr_in`/`_in6`)
    /// by way of `via`; `None` while the log is off or for another family.
    pub(super) fn destination(
        &self,
        address: &[u8],
        transport: Option<Transport>,
        via: Via,
    ) -> Option<Destination> {
        if !self.on.get() {
            return None;
        }
        let (ip, port) = inet_address(address)?;
        Some(Destination {
            transport,
            ip: host_local::canonical(ip),
            port,
            via,
        })
    }

    /// The call to `to` was answered `result`: in progress (a non-blocking connect, a send
    /// that timed out) counts as allowed. Without network access (`internet` false: a UDP
    /// socket of the app's own namespace, which reaches nothing) it counts as that.
    pub(super) fn outcome(
        &self,
        to: Option<Destination>,
        result: &seccomp::Outcome,
        internet: bool,
    ) {
        let Some(to) = to else {
            return;
        };
        let outcome = match result {
            _ if !internet => Outcome::NoAccess,
            Ok(_) | Err(libc::EINPROGRESS | libc::EALREADY | libc::EAGAIN) => Outcome::Allowed,
            Err(e) => Outcome::Failed(errno_name(*e)),
        };
        self.connection(to, outcome);
    }

    /// The destination check refused `address` with `errno` (`super::destination`): a block
    /// rule (the first of `rules` that matches), else the host's own services.
    pub(super) fn refused(
        &self,
        address: &[u8],
        transport: Option<Transport>,
        rules: &[BlockRule],
        errno: i32,
    ) {
        let Some(to) = self.destination(address, transport, Via::Direct) else {
            return;
        };
        let outcome = match errno {
            libc::EHOSTUNREACH => rules
                .iter()
                .find(|r| r.matches(to.ip, to.port, transport))
                .map_or(Outcome::Host, |r| Outcome::Rule(r.to_string())),
            _ => Outcome::Host,
        };
        self.connection(to, outcome);
    }

    fn connection(&self, to: Destination, outcome: Outcome) {
        let key = Key::Connection {
            transport: to.transport,
            ip: Some(to.ip),
            port: to.port,
            outcome,
            via: to.via,
        };
        let names = self.names.borrow();
        let host = names.get(to.ip);
        // Borrowed for the call: `record` doesn't touch the names.
        self.record(key, host);
    }

    /// A socket of `transport` refused: the app has no network access.
    pub(super) fn no_access(&self, transport: Option<Transport>) {
        if !self.on.get() {
            return;
        }
        let key = Key::Connection {
            transport,
            ip: None,
            port: 0,
            outcome: Outcome::NoAccess,
            via: Via::Direct,
        };
        self.record(key, "");
    }

    /// Whether DNS queries are recorded (to skip parsing answers otherwise).
    pub(super) fn on(&self) -> bool {
        self.on.get()
    }

    /// The app's query for `name` (`qtype`) got `answer`, with `addresses`; the addresses
    /// name it from now on.
    pub(super) fn query(&self, name: &str, qtype: u16, answer: Answer, addresses: &[IpAddr]) {
        if !self.on.get() {
            return;
        }
        if !name.is_empty() {
            let mut names = self.names.borrow_mut();
            for ip in addresses {
                names.insert(host_local::canonical(*ip), name);
            }
        }
        let key = Key::Query {
            name: name.to_owned(),
            qtype,
            answer,
        };
        self.record(key, &netlog::addresses_detail(addresses));
    }
}

fn unix_now() -> u64 {
    SystemTime::now()
        .duration_since(SystemTime::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

/// The name of a connection error, as the log shows it.
fn errno_name(errno: i32) -> String {
    let name = match errno {
        libc::ECONNREFUSED => "ECONNREFUSED",
        libc::ECONNRESET => "ECONNRESET",
        libc::ENETUNREACH => "ENETUNREACH",
        libc::EHOSTUNREACH => "EHOSTUNREACH",
        libc::ETIMEDOUT => "ETIMEDOUT",
        libc::EACCES => "EACCES",
        libc::EPERM => "EPERM",
        libc::EADDRNOTAVAIL => "EADDRNOTAVAIL",
        libc::EINVAL => "EINVAL",
        libc::EMSGSIZE => "EMSGSIZE",
        libc::EINTR => "EINTR",
        _ => return format!("errno {errno}"),
    };
    name.to_owned()
}

#[cfg(test)]
mod tests {
    use super::super::destination::tests::sockaddr;
    use super::*;
    use std::path::Path;

    fn prefix(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("activity-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        dir
    }

    #[test]
    fn off_records_nothing() {
        let root = prefix("off");
        let a = Activity::new(&root, "org.x", false);
        let tcp = Some(Transport::Tcp);
        assert!(
            a.destination(&sockaddr("192.0.2.7", 443), tcp, Via::Direct)
                .is_none()
        );
        a.no_access(tcp);
        a.query(
            "a.test",
            1,
            Answer::Answered,
            &["192.0.2.7".parse().unwrap()],
        );
        a.refused(&sockaddr("192.0.2.7", 443), tcp, &[], libc::ECONNREFUSED);
        assert!(a.deadline().is_none());
        a.flush(true);
        assert!(!netlog::dir(&root).exists());
    }

    #[test]
    fn records_names_outcomes_and_deletes_when_off() {
        let root = prefix("on");
        let a = Activity::new(&root, "org.x", true);
        let tcp = Some(Transport::Tcp);
        let ip: IpAddr = "192.0.2.7".parse().unwrap();
        a.query("a.test", 1, Answer::Answered, &[ip]);
        a.query("ads.test", 1, Answer::Blocked, &[]);
        let to = a.destination(&sockaddr("::ffff:192.0.2.7", 443), tcp, Via::Socks);
        a.outcome(to, &Err(libc::EINPROGRESS), true);
        a.outcome(to, &Ok(Some(0)), true);
        a.outcome(to, &Err(libc::ECONNREFUSED), true);
        let rules = settings::firewall::parse_rules("10.0.0.0/8, 192.0.2.0/24 tcp");
        a.refused(&sockaddr("192.0.2.9", 80), tcp, &rules, libc::EHOSTUNREACH);
        a.refused(&sockaddr("127.0.0.1", 631), tcp, &rules, libc::ECONNREFUSED);
        a.no_access(tcp);
        assert!(a.deadline().is_some());
        a.flush(false);
        // Not due yet.
        let dir = netlog::dir(&root);
        assert!(netlog::read(&dir, "org.x", unix_now()).unwrap().is_empty());
        a.flush(true);
        assert!(a.deadline().is_none());
        let entries = netlog::read(&dir, "org.x", unix_now()).unwrap();
        let find = |outcome: Outcome| {
            entries
                .iter()
                .find(|e| matches!(&e.key, Key::Connection { outcome: o, .. } if *o == outcome))
                .unwrap_or_else(|| panic!("{outcome:?} in {entries:?}"))
        };
        let allowed = find(Outcome::Allowed);
        assert_eq!((allowed.count, allowed.detail.as_str()), (2, "a.test"));
        assert!(matches!(
            allowed.key,
            Key::Connection { ip: Some(i), port: 443, via: Via::Socks, .. } if i == ip
        ));
        find(Outcome::Failed("ECONNREFUSED".into()));
        find(Outcome::Rule("192.0.2.0/24 tcp".into()));
        find(Outcome::Host);
        find(Outcome::NoAccess);
        assert!(entries.iter().any(|e| e.key
            == Key::Query {
                name: "ads.test".into(),
                qtype: 1,
                answer: Answer::Blocked
            }));
        a.set(false);
        assert!(netlog::packages(&dir).is_empty());
        a.no_access(tcp);
        assert!(a.deadline().is_none());
        std::fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn names_stay_bounded() {
        let mut names = Names::default();
        for i in 0..(3 * NAMES_PER_GENERATION as u32) {
            names.insert(IpAddr::from(i.to_be_bytes()), "n");
        }
        assert!(names.current.len() + names.previous.len() <= 2 * NAMES_PER_GENERATION);
        let last = IpAddr::from((3 * NAMES_PER_GENERATION as u32 - 1).to_be_bytes());
        assert_eq!(names.get(last), "n");
        assert_eq!(names.get(IpAddr::from(0u32.to_be_bytes())), "");
    }
}
