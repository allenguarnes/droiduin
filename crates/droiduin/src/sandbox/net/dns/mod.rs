//! Droiduin's DNS resolver for a sandboxed app, served by its network broker: every lookup
//! the app makes (glibc's resolver under the JVM and native code, the WebView helper's own
//! resolver) goes through it, so the user's DNS settings (`settings::dns`, the hub's
//! Networking page) hold for all of them.
//!
//! - **Where it is.** The app's resolv.conf names `127.0.0.53` ([`ADDRESS`]), and nothing
//!   else ([`resolv_conf`]; systemd-resolved's socket, which nss-resolve would ask instead,
//!   is refused, `super::connect`). Its UDP socket and TCP listener live on port 53 in the
//!   app's own network namespace ([`super::inside`]). An app's sockets are the host's, so the
//!   broker moves one that connects or sends to the resolver into the app's namespace first
//!   ([`Resolver::redirect`]), and one there that goes anywhere else back to the host's: the
//!   app's resolver then talks to it as to any name server.
//! - **One per app, in its broker** (not one per prefix): the broker already knows the app
//!   (its exemption from the blocklists, whether a VPN covers it and through which
//!   namespace its DNS goes) and follows its settings live, and a lookup costs no hop to
//!   another process. What the apps share is in files: the blocklists the hub compiled
//!   (`settings::blocklist`), mapped read-only, so the page cache holds one copy.
//! - **What it answers.** A query for a blocked name (the manual rules, the subscription
//!   lists; not for an exempted app) gets `0.0.0.0` or `::` ([`message::blocked`]) with a
//!   2-second TTL, as AdAway-style and Pi-hole's default blockers answer (and so does an
//!   answer whose CNAME chain goes through a blocked name, [`message::cname_targets`]): apps fail at once
//!   (the broker refuses connections there), never retry other search domains or servers
//!   as NXDOMAIN or a failure would make some do, and unblocking applies within seconds.
//!   Everything else goes upstream ([`upstream`]): the covering VPN's DNS servers, else the
//!   custom servers, else the host's (its resolv.conf, read again at each network change),
//!   in plain text or over TLS as Private DNS says. A Private DNS host name applies over a
//!   VPN too (its connection goes through the tunnel), as on Android.
//! - **Only with network access.** While the app has none (no INTERNET permission, or the
//!   user took it away), every query is refused ([`Resolver::set_internet`]).
//! - **Live.** Settings and blocklists apply from the next query (the broker follows
//!   `permissions.toml` and the compiled lists).
//! - **Logged.** While the app's activity log is on, each query and what it got go to it
//!   ([`super::activity`]), and the answers' addresses name the app's connections there.
//!
//! Without seccomp user notification (Linux < 5.9) or `SO_NETNS_COOKIE` (5.14) there is
//! no resolver: the app's resolv.conf is the host's servers, as before.
//!
//! Specs: RFC 1035, RFC 7766, resolv.conf(5).

mod message;
mod tls;
mod upstream;

use std::{
    io::{self, Read as _, Write as _},
    net::{IpAddr, Ipv4Addr, SocketAddr, SocketAddrV6, TcpListener, TcpStream, UdpSocket},
    os::fd::{AsRawFd as _, OwnedFd},
    path::Path,
    time::{Duration, Instant},
};

use settings::{
    blocklist::{self, Compiled},
    dns::{DnsSettings, DomainRule, PrivateDnsMode},
    netlog::Answer,
};

pub(super) use self::upstream::Env;
use self::upstream::{Mode, Upstream};
use super::{
    activity::Activity,
    destination::inet_address,
    host_local,
    inside::Inside,
    relocate::{self, Target},
    vpn::config::Config,
};

/// The resolver's address in the app's namespace, as resolv.conf names it.
pub(super) const ADDRESS: Ipv4Addr = Ipv4Addr::new(127, 0, 0, 53);
const PORT: u16 = 53;
/// The most TCP clients at once (the oldest goes).
const MAX_CLIENTS: usize = 64;
/// How long a TCP client may stay idle.
const CLIENT_IDLE: Duration = Duration::from_secs(10);
/// The most answers a TCP client may leave unread (bytes): one that sends queries and never
/// reads would otherwise grow the broker's memory without end. Past it, it is dropped.
const CLIENT_BACKLOG: usize = 256 * 1024;

/// Where a query came from, for its answer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Origin {
    /// The app over UDP, from this address.
    Udp(SocketAddr),
    /// The app over TCP, on client connection `id`.
    Tcp(u64),
    /// The resolver itself: the Private DNS provider's addresses.
    Provider,
}

/// resolv.conf as the app sees it while the resolver serves it: the resolver, and the
/// covering VPN's search domains.
pub(super) fn resolv_conf(vpn: Option<&Config>) -> String {
    let mut conf = format!("# Droiduin's DNS resolver\nnameserver {ADDRESS}\n");
    if let Some(vpn) = vpn.filter(|v| !v.search.is_empty()) {
        conf.push_str(&format!("search {}\n", vpn.search.join(" ")));
    }
    conf
}

/// A TCP connection from the app.
struct Client {
    id: u64,
    stream: TcpStream,
    got: Vec<u8>,
    out: Vec<u8>,
    last: Instant,
    /// It sent its end.
    eof: bool,
    /// Its queries not answered yet.
    waiting: usize,
    failed: bool,
}

/// A compiled blocklist, mapped.
struct Mapping {
    ptr: *mut std::ffi::c_void,
    len: usize,
}

impl Mapping {
    fn open(path: &Path) -> io::Result<Mapping> {
        let file = std::fs::File::open(path)?;
        let len = file.metadata()?.len() as usize;
        if len == 0 {
            return Ok(Mapping {
                ptr: std::ptr::null_mut(),
                len: 0,
            });
        }
        // SAFETY: a read-only shared mapping of a whole file; the hub replaces these files
        // by rename, never in place, so the mapped bytes don't change under it.
        let ptr = unsafe {
            rustix::mm::mmap(
                std::ptr::null_mut(),
                len,
                rustix::mm::ProtFlags::READ,
                rustix::mm::MapFlags::SHARED,
                &file,
                0,
            )
        }?;
        Ok(Mapping { ptr, len })
    }

    fn bytes(&self) -> &[u8] {
        match self.len {
            0 => &[],
            // SAFETY: the mapping is `len` readable bytes while `self` lives.
            len => unsafe { std::slice::from_raw_parts(self.ptr.cast(), len) },
        }
    }
}

impl Drop for Mapping {
    fn drop(&mut self) {
        if self.len > 0 {
            // SAFETY: unmaps what `open` mapped.
            let _ = unsafe { rustix::mm::munmap(self.ptr, self.len) };
        }
    }
}

/// What the app may not look up.
#[derive(Default)]
struct Filter {
    /// The blocklists apply to the app.
    on: bool,
    rules: Vec<DomainRule>,
    lists: Vec<Mapping>,
}

impl Filter {
    fn blocks(&self, name: &str) -> bool {
        self.on
            && !name.is_empty()
            && (self.rules.iter().any(|r| r.matches(name))
                || self.lists.iter().any(|l| Compiled(l.bytes()).blocks(name)))
    }
}

pub(in crate::sandbox) struct Resolver {
    inside: Inside,
    udp: UdpSocket,
    tcp: TcpListener,
    clients: Vec<Client>,
    next_client: u64,
    upstream: Upstream,
    filter: Filter,
    settings: DnsSettings,
    /// The host's name servers.
    host_servers: Vec<SocketAddr>,
    /// The covering VPN's DNS servers.
    vpn_servers: Vec<SocketAddr>,
    /// The covering VPN's search domains.
    vpn_search: Vec<String>,
    /// The app has network access: without it, queries are refused.
    internet: bool,
}

impl Resolver {
    /// The resolver on port 53 of [`ADDRESS`] in the app's namespace (its `lo` up).
    pub(super) fn new(inside: Inside) -> io::Result<Resolver> {
        let address = SocketAddr::from((ADDRESS, PORT));
        let made = |kind| {
            inside
                .socket(libc::AF_INET, kind | libc::SOCK_NONBLOCK)
                .map_err(io::Error::from_raw_os_error)
        };
        let udp = made(libc::SOCK_DGRAM)?;
        rustix::net::bind(&udp, &address)?;
        let tcp = made(libc::SOCK_STREAM)?;
        rustix::net::sockopt::set_socket_reuseaddr(&tcp, true)?;
        rustix::net::bind(&tcp, &address)?;
        rustix::net::listen(&tcp, 64)?;
        Ok(Resolver {
            inside,
            udp: UdpSocket::from(udp),
            tcp: TcpListener::from(tcp),
            clients: Vec::new(),
            next_client: 0,
            upstream: Upstream::new(),
            filter: Filter::default(),
            settings: DnsSettings::default(),
            host_servers: Vec::new(),
            vpn_servers: Vec::new(),
            vpn_search: Vec::new(),
            internet: false,
        })
    }

    /// Takes the DNS settings (`filtered`: the blocklists apply to this app), and maps the
    /// compiled subscription lists in `system_dir` again.
    pub(super) fn configure(&mut self, settings: &DnsSettings, filtered: bool, system_dir: &Path) {
        self.filter.on = filtered;
        self.filter.rules = settings.blocked.clone();
        self.filter.lists = settings
            .lists
            .iter()
            .filter_map(
                |url| match Mapping::open(&blocklist::path(system_dir, url)) {
                    Ok(m) => Some(m),
                    Err(e) if e.kind() == io::ErrorKind::NotFound => None,
                    Err(e) => {
                        eprintln!("W/droiduin: blocklist {url}: {e}");
                        None
                    }
                },
            )
            .collect();
        self.settings = settings.clone();
        self.apply();
    }

    /// Whether the app has network access (its INTERNET permission, which the user can take
    /// away): without it the resolver answers every query `REFUSED`, asking no server, or
    /// its queries would carry data out (a DNS tunnel). The app's own UDP sockets, made in
    /// its namespace then, still reach the resolver there.
    pub(super) fn set_internet(&mut self, internet: bool) {
        self.internet = internet;
    }

    /// The network changed: the host's resolv.conf (`host_conf`) and the VPN covering the
    /// app (`vpn`).
    pub(super) fn network(&mut self, host_conf: &str, vpn: Option<&Config>) {
        self.host_servers = host_servers(host_conf);
        self.vpn_servers = vpn
            .map(|v| v.dns.iter().map(|ip| SocketAddr::new(*ip, 53)).collect())
            .unwrap_or_default();
        self.vpn_search = vpn.map(|v| v.search.clone()).unwrap_or_default();
        self.upstream.network_changed();
        self.apply();
    }

    /// The servers asked: the covering VPN's, else the custom ones, else the host's.
    fn servers(&self) -> &[SocketAddr] {
        [
            &self.vpn_servers,
            &self.settings.servers,
            &self.host_servers,
        ]
        .into_iter()
        .find(|s| !s.is_empty())
        .map_or(&[], |s| &s[..])
    }

    /// The app's link's DNS as the framework reports it (`natives::network`'s resolver
    /// fields): the search domains (the covering VPN's), then the servers asked.
    pub(super) fn link_dns(&self) -> Vec<Option<String>> {
        let servers = self.servers().iter().map(|s| Some(s.ip().to_string()));
        std::iter::once(Some(self.vpn_search.join(" ")))
            .chain(servers)
            .collect()
    }

    fn apply(&mut self) {
        let servers = self.servers().to_vec();
        let mode = match (self.settings.private_dns, self.settings.strict_provider()) {
            (PrivateDnsMode::Off, _) => Mode::Plain,
            (_, Some((host, port))) => Mode::Strict(host.to_owned(), port),
            _ => Mode::Opportunistic,
        };
        self.upstream.set(mode, servers);
    }

    /// Before the app's IPv4/IPv6 `socket` connects or sends to `address`: the socket to
    /// use (moved into the app's namespace when `address` is the resolver's, back to the
    /// host's when it is anything else), and whether it goes to the resolver.
    pub(super) fn redirect(
        &self,
        target: &Target,
        socket: OwnedFd,
        address: &[u8],
    ) -> Result<(OwnedFd, bool), i32> {
        let ours = inet_address(address).is_some_and(|(ip, port)| {
            host_local::canonical(ip) == IpAddr::V4(ADDRESS) && port == PORT
        });
        let inside = self.inside.holds(&socket);
        let moved = match (ours, inside) {
            // A connected stream stays: connect() fails as it would.
            (true, false) if !relocate::connected(&socket) || !stream(&socket) => {
                relocate::like(&socket, |d, k, _| self.inside.socket(d, k))?
            }
            (false, true) => relocate::host_like(&socket)?,
            _ => return Ok((socket, ours)),
        };
        Ok((target.replace(&socket, moved)?, ours))
    }

    /// The descriptors to poll.
    pub(super) fn poll_fds(&self) -> Vec<libc::pollfd> {
        let mut fds = vec![
            pollfd(self.udp.as_raw_fd(), libc::POLLIN),
            pollfd(self.tcp.as_raw_fd(), libc::POLLIN),
        ];
        for c in &self.clients {
            let write = if c.out.is_empty() { 0 } else { libc::POLLOUT };
            fds.push(pollfd(c.stream.as_raw_fd(), libc::POLLIN | write));
        }
        self.upstream.poll_fds(&mut fds);
        fds
    }

    /// When something next times out.
    pub(super) fn deadline(&self) -> Option<Instant> {
        let idle = self.clients.iter().map(|c| c.last + CLIENT_IDLE);
        self.upstream.deadline().into_iter().chain(idle).min()
    }

    /// Handles what `fds` (from [`Resolver::poll_fds`], polled) report, and timeouts.
    pub(super) fn serve(&mut self, fds: &[libc::pollfd], env: &Env, log: &Activity) {
        let revents = |fd: i32| fds.iter().find(|p| p.fd == fd).map_or(0, |p| p.revents);
        if revents(self.udp.as_raw_fd()) != 0 {
            let mut buf = vec![0u8; 65_535];
            while let Ok((n, from)) = self.udp.recv_from(&mut buf) {
                self.query(buf[..n].to_vec(), Origin::Udp(from), env, log);
            }
        }
        if revents(self.tcp.as_raw_fd()) != 0 {
            self.accept();
        }
        let now = Instant::now();
        for i in 0..self.clients.len() {
            let ready = revents(self.clients[i].stream.as_raw_fd());
            if ready == 0 {
                continue;
            }
            let (id, queries) = {
                let c = &mut self.clients[i];
                c.last = now;
                c.flush();
                (c.id, c.read())
            };
            for q in queries {
                self.query(q, Origin::Tcp(id), env, log);
            }
        }
        self.upstream.serve(revents, env);
        self.deliver_done(log);
        self.clients.retain(|c| {
            let finished = c.eof && c.waiting == 0 && c.out.is_empty();
            let idle = c.waiting == 0 && now >= c.last + CLIENT_IDLE;
            !(c.failed || finished || idle)
        });
    }

    fn accept(&mut self) {
        while let Ok((stream, _)) = self.tcp.accept() {
            if stream.set_nonblocking(true).is_err() {
                continue;
            }
            if self.clients.len() >= MAX_CLIENTS {
                self.clients.remove(0);
            }
            self.next_client += 1;
            self.clients.push(Client {
                id: self.next_client,
                stream,
                got: Vec::new(),
                out: Vec::new(),
                last: Instant::now(),
                eof: false,
                waiting: 0,
                failed: false,
            });
        }
    }

    /// One query from the app.
    fn query(&mut self, msg: Vec<u8>, origin: Origin, env: &Env, log: &Activity) {
        if message::is_response(&msg) {
            return;
        }
        let Some(q) = message::question(&msg) else {
            return;
        };
        if let Origin::Tcp(id) = origin
            && let Some(c) = self.clients.iter_mut().find(|c| c.id == id)
        {
            c.waiting += 1;
        }
        let refused = match message::opcode(&msg) {
            _ if !self.internet => Some(message::REFUSED),
            0 => None,
            _ => Some(message::NOTIMP),
        };
        if let Some(rcode) = refused {
            if let Some(answer) = message::failure(&msg, rcode) {
                self.deliver(origin, answer);
            }
            return;
        }
        if self.filter.blocks(&q.name) {
            if crate::run::verbose() {
                eprintln!("D/droiduin: DNS: blocked {}", q.name);
            }
            log.query(&q.name, q.qtype, Answer::Blocked, &[]);
            let answer = message::blocked(&msg, &q);
            self.deliver(origin, answer);
            return;
        }
        let limit = match origin {
            Origin::Udp(_) => message::udp_limit(&msg),
            _ => usize::MAX,
        };
        self.upstream.start(msg, q, origin, limit, env);
        self.deliver_done(log);
    }

    fn deliver_done(&mut self, log: &Activity) {
        for (origin, answer) in self.upstream.take_done() {
            let answer = match origin {
                Origin::Provider => answer,
                _ => self.block_aliases(answer, log),
            };
            self.deliver(origin, answer);
        }
    }

    /// An upstream answer for the app, logged; blocked (as a blocked name's) when a name its
    /// CNAME chain goes through is blocked (a tracker behind a first-party alias).
    fn block_aliases(&self, answer: Vec<u8>, log: &Activity) -> Vec<u8> {
        let alias = match self.filter.on {
            true => message::cname_targets(&answer)
                .into_iter()
                .find(|n| self.filter.blocks(n)),
            false => None,
        };
        match (alias, message::question(&answer)) {
            (Some(alias), Some(q)) => {
                if crate::run::verbose() {
                    eprintln!("D/droiduin: DNS: blocked {} (alias of {})", alias, q.name);
                }
                log.query(&q.name, q.qtype, Answer::Blocked, &[]);
                message::blocked(&answer, &q)
            }
            _ => {
                if log.on() {
                    record(&answer, log);
                }
                answer
            }
        }
    }

    fn deliver(&mut self, origin: Origin, answer: Vec<u8>) {
        match origin {
            Origin::Udp(to) => {
                let _ = self.udp.send_to(&answer, to);
            }
            Origin::Tcp(id) => {
                if let Some(c) = self.clients.iter_mut().find(|c| c.id == id) {
                    c.waiting = c.waiting.saturating_sub(1);
                    c.queue(&answer);
                }
            }
            Origin::Provider => {}
        }
    }
}

impl Client {
    /// Reads what came; the whole queries in it.
    fn read(&mut self) -> Vec<Vec<u8>> {
        let mut buf = [0u8; 4096];
        loop {
            match self.stream.read(&mut buf) {
                Ok(0) => {
                    self.eof = true;
                    break;
                }
                Ok(n) => self.got.extend_from_slice(&buf[..n]),
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(_) => {
                    self.failed = true;
                    break;
                }
            }
            if self.got.len() > 2 * 65_537 {
                self.failed = true;
                break;
            }
        }
        let mut out = Vec::new();
        while self.got.len() >= 2 {
            let len = u16::from_be_bytes([self.got[0], self.got[1]]) as usize;
            if self.got.len() < 2 + len {
                break;
            }
            out.push(self.got[2..2 + len].to_vec());
            self.got.drain(..2 + len);
        }
        out
    }

    /// Queues `answer` (length-prefixed) and writes what it can; past [`CLIENT_BACKLOG`]
    /// unread, the client fails (and is dropped).
    fn queue(&mut self, answer: &[u8]) {
        self.out
            .extend_from_slice(&(answer.len() as u16).to_be_bytes());
        self.out.extend_from_slice(answer);
        self.flush();
        if self.out.len() > CLIENT_BACKLOG {
            self.failed = true;
            self.out = Vec::new();
        }
    }

    /// Writes what it can of the answers.
    fn flush(&mut self) {
        while !self.out.is_empty() {
            match self.stream.write(&self.out) {
                Ok(n) => {
                    self.out.drain(..n);
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(_) => {
                    self.failed = true;
                    break;
                }
            }
        }
    }
}

/// Logs the app's query `answer` answers.
fn record(answer: &[u8], log: &Activity) {
    let Some(q) = message::question(answer) else {
        return;
    };
    let (kind, addresses) = match message::rcode(answer) {
        message::NOERROR => (Answer::Answered, message::addresses(answer).0),
        message::NXDOMAIN => (Answer::NoName, Vec::new()),
        _ => (Answer::Failed, Vec::new()),
    };
    log.query(&q.name, q.qtype, kind, &addresses);
}

/// Whether `socket` is a stream socket.
fn stream(socket: &OwnedFd) -> bool {
    super::seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_TYPE) == Some(libc::SOCK_STREAM)
}

/// resolv.conf's name servers, as socket addresses (port 53, a link-local one with its
/// interface's index).
fn host_servers(conf: &str) -> Vec<SocketAddr> {
    let mut out = Vec::new();
    for line in conf.lines() {
        let Some(value) = line.trim().strip_prefix("nameserver") else {
            continue;
        };
        let Some(value) = value.split_whitespace().next() else {
            continue;
        };
        let (ip, scope) = match value.split_once('%') {
            Some((ip, scope)) => (ip, Some(scope)),
            None => (value, None),
        };
        let server = match ip.parse::<IpAddr>() {
            Ok(IpAddr::V6(v6)) => {
                let index = scope
                    .and_then(|s| std::ffi::CString::new(s).ok())
                    // SAFETY: if_nametoindex(3) with a NUL-terminated name.
                    .map_or(0, |s| unsafe { libc::if_nametoindex(s.as_ptr()) });
                SocketAddr::V6(SocketAddrV6::new(v6, PORT, 0, index))
            }
            Ok(v4) => SocketAddr::new(v4, PORT),
            Err(_) => continue,
        };
        if !out.contains(&server) {
            out.push(server);
        }
    }
    out
}

fn pollfd(fd: i32, events: i16) -> libc::pollfd {
    libc::pollfd {
        fd,
        events,
        revents: 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolver_conf() {
        assert_eq!(
            resolv_conf(None),
            "# Droiduin's DNS resolver\nnameserver 127.0.0.53\n"
        );
        let vpn = Config::parse([
            "address 10.9.0.2/32",
            "dns 10.9.9.53",
            "search vpn.test",
            "search corp.test",
        ])
        .unwrap();
        assert!(resolv_conf(Some(&vpn)).ends_with("search vpn.test corp.test\n"));
        let servers = host_servers(
            "nameserver 127.0.0.53\nnameserver 9.9.9.9 # x\nnameserver fe80::1%lo\nsearch x\n\
             nameserver 9.9.9.9\nnameserver junk\n",
        );
        assert_eq!(servers.len(), 3);
        assert_eq!(servers[0], "127.0.0.53:53".parse().unwrap());
        match servers[2] {
            SocketAddr::V6(v6) => assert_eq!(v6.scope_id(), 1),
            _ => panic!(),
        }
    }

    /// A client that never reads its answers is dropped, its backlog freed.
    #[test]
    fn unread_answers_are_bounded() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let _peer = TcpStream::connect(listener.local_addr().unwrap()).unwrap();
        let (stream, _) = listener.accept().unwrap();
        stream.set_nonblocking(true).unwrap();
        let mut c = Client {
            id: 1,
            stream,
            got: Vec::new(),
            out: Vec::new(),
            last: Instant::now(),
            eof: false,
            waiting: 0,
            failed: false,
        };
        let answer = vec![0u8; 4096];
        for _ in 0..4096 {
            c.queue(&answer);
            if c.failed {
                break;
            }
        }
        assert!(
            c.failed,
            "16 MB of answers queued for a client that never reads"
        );
        assert!(c.out.is_empty());
    }

    #[test]
    fn filters() {
        let dir = std::env::temp_dir().join(format!("droiduin-filter-{}", std::process::id()));
        let url = "https://lists.test/a";
        let parsed = blocklist::parse("0.0.0.0 listed.test\n*.wide.test\n").unwrap();
        blocklist::write(&blocklist::path(&dir, url), url, &parsed, 0).unwrap();
        let settings = DnsSettings {
            blocked: settings::dns::parse_domains("manual.test, *.sub.test"),
            lists: vec![url.into(), "https://lists.test/not-fetched".into()],
            ..DnsSettings::default()
        };
        let mut filter = Filter {
            on: true,
            rules: settings.blocked.clone(),
            lists: vec![Mapping::open(&blocklist::path(&dir, url)).unwrap()],
        };
        for name in [
            "manual.test",
            "sub.test",
            "a.sub.test",
            "listed.test",
            "x.wide.test",
        ] {
            assert!(filter.blocks(name), "{name}");
        }
        for name in ["", "a.manual.test", "a.listed.test", "other.test"] {
            assert!(!filter.blocks(name), "{name}");
        }
        filter.on = false;
        assert!(!filter.blocks("manual.test"));
        let _ = std::fs::remove_dir_all(dir);
    }
}
