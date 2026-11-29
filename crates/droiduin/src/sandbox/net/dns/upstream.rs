//! The resolver's questions to upstream DNS servers: which servers and how ([`Mode`]), and
//! the exchanges in flight, all non-blocking in the broker's loop.
//!
//! - **Servers**: the network's (the covering VPN's DNS servers, else the custom ones, else
//!   the host's resolv.conf's), tried in order; each attempt has [`ATTEMPT`] (UDP) or
//!   [`ATTEMPT_TCP`] (TCP, TLS) and a query [`DEADLINE`] in all, after which the app gets
//!   SERVFAIL. A server's SERVFAIL, REFUSED or NOTIMP moves on to the next (the last one's
//!   answer goes to the app). Plain queries go over UDP, one fresh socket (so a random
//!   source port) and a random ID each; over TCP when the app asked over TCP, or for the
//!   resolver's own questions when an answer is truncated (an app asking over UDP gets the
//!   truncated answer and asks again over TCP, as from any server).
//! - **Private DNS** ([`super::tls`]): automatic mode asks a server over TLS (port 853) once
//!   a probe found it answering there, and in plain text otherwise or when TLS fails (a
//!   failed probe is retried after [`RETRY_PROBE`] or a network change). Host name mode
//!   looks the provider's addresses up in plain text with the network's servers (cached for
//!   their TTL, at least [`MIN_TTL`]) and asks only them, over TLS checked against the name:
//!   when none answers, the app gets SERVFAIL, as Android's strict mode fails lookups.
//! - **Where the sockets are**: the host's network, or, for an app a VPN covers, the VPN's
//!   namespace when its routes take the server ([`super::super::vpn::Tunnel::dns_socket`]),
//!   so the VPN carries the app's DNS (Private DNS's connection too, as on Android).
//!
//! Specs: RFC 1035 section 4.2 (UDP and TCP), RFC 7766, RFC 5452 (ID and port randomness),
//! RFC 7858, AOSP DnsResolver (PrivateDnsConfiguration, res_send.cpp).

use std::{
    io::{self, Read as _, Write as _},
    net::{IpAddr, SocketAddr, TcpStream, UdpSocket},
    os::fd::{AsRawFd as _, OwnedFd},
    time::{Duration, Instant},
};

use super::{
    Origin,
    message::{self, Question, SERVFAIL},
    tls::{Configs, Conn},
};
use crate::sandbox::net::{host_local::HostLocal, relocate, vpn::Tunnel};

/// One UDP attempt's time.
const ATTEMPT: Duration = Duration::from_millis(1500);
/// One TCP or TLS attempt's time (connection and handshake included).
const ATTEMPT_TCP: Duration = Duration::from_secs(3);
/// A query's time in all (glibc's resolver gives up after 5 s).
const DEADLINE: Duration = Duration::from_millis(4500);
/// How long an idle TLS connection stays open.
const IDLE: Duration = Duration::from_secs(30);
/// When a server that failed the TLS probe is probed again.
const RETRY_PROBE: Duration = Duration::from_secs(3600);
/// The least time the provider's addresses are kept.
const MIN_TTL: u32 = 60;
/// The most queries in flight; more are answered SERVFAIL.
const MAX_QUERIES: usize = 256;
/// The DNS over TLS port.
const DOT_PORT: u16 = 853;

/// How the servers are asked (from the Private DNS setting).
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) enum Mode {
    Plain,
    Opportunistic,
    /// The provider's host name and port.
    Strict(String, u16),
}

/// Where the upstream sockets are made.
pub(in crate::sandbox::net) struct Env<'a> {
    pub tunnel: Option<&'a Tunnel>,
    pub local: &'a HostLocal,
}

/// One attempt's way to a server.
#[derive(Debug, Clone, PartialEq)]
enum Target {
    Plain(SocketAddr),
    /// Over TLS: the address and the host name to check (`None`: opportunistic).
    Tls(SocketAddr, Option<String>),
}

/// The exchange an attempt is in.
enum Via {
    /// Waiting for the strict provider's addresses.
    Provider,
    Udp(UdpSocket),
    Tcp(Stream),
    /// On TLS connection `conns[i]`'s ID (the connection's `id`).
    Tls(u64),
}

/// A plain TCP exchange: one query, one answer.
struct Stream {
    stream: TcpStream,
    connecting: bool,
    out: Vec<u8>,
    sent: usize,
    got: Vec<u8>,
}

struct Query {
    origin: Origin,
    /// The query as sent upstream (its ID ours).
    msg: Vec<u8>,
    /// The app's ID.
    client_id: u16,
    question: Question,
    /// The most a UDP answer to the app may hold (`usize::MAX`: TCP).
    limit: usize,
    /// Plain attempts go over TCP.
    tcp: bool,
    targets: Vec<Target>,
    next: usize,
    via: Option<Via>,
    deadline: Instant,
    attempt_end: Instant,
    /// A failure answer kept in case no other server does better.
    last: Option<Vec<u8>>,
    /// Its TLS connection closed under it once (it was asked again on a new one).
    retried: bool,
}

/// A server's DNS over TLS support, for automatic mode.
#[derive(Clone, Copy, PartialEq)]
enum Probe {
    Running,
    Yes,
    /// No, until then.
    No(Instant),
}

/// The strict provider's addresses.
struct Provider {
    host: String,
    port: u16,
    addrs: Vec<SocketAddr>,
    expires: Instant,
    /// Its own address queries still out.
    resolving: usize,
    found: Vec<IpAddr>,
    ttl: u32,
}

struct TlsConn {
    id: u64,
    conn: Conn,
    opened: Instant,
    last: Instant,
    /// Our query IDs on it and the queries' slots.
    inflight: Vec<(u16, usize)>,
}

pub(super) struct Upstream {
    mode: Mode,
    servers: Vec<SocketAddr>,
    queries: Vec<Option<Query>>,
    conns: Vec<TlsConn>,
    next_conn: u64,
    probes: Vec<(SocketAddr, Probe)>,
    provider: Option<Provider>,
    configs: Configs,
    /// Answers ready for the app.
    done: Vec<(Origin, Vec<u8>)>,
}

/// A random `u16` (getrandom(2); the clock's bits if that fails).
fn random_id() -> u16 {
    let mut b = [0u8; 2];
    // SAFETY: getrandom(2) into a 2-byte buffer.
    let n = unsafe { libc::getrandom(b.as_mut_ptr().cast(), 2, 0) };
    if n != 2 {
        let t = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.subsec_nanos());
        return (t ^ std::process::id()) as u16;
    }
    u16::from_ne_bytes(b)
}

impl Upstream {
    pub(super) fn new() -> Upstream {
        Upstream {
            mode: Mode::Plain,
            servers: Vec::new(),
            queries: Vec::new(),
            conns: Vec::new(),
            next_conn: 0,
            probes: Vec::new(),
            provider: None,
            configs: Configs::default(),
            done: Vec::new(),
        }
    }

    /// Sets how and whom to ask; queries in flight finish as they started.
    pub(super) fn set(&mut self, mode: Mode, servers: Vec<SocketAddr>) {
        if self.mode != mode || self.servers != servers {
            if let Mode::Strict(host, port) = &mode
                && self
                    .provider
                    .as_ref()
                    .is_some_and(|p| (&p.host, p.port) != (host, *port))
            {
                self.provider = None;
            }
            if self.servers != servers {
                self.provider = None;
            }
            self.mode = mode;
            self.servers = servers;
        }
    }

    /// The host's network changed: TLS connections and what probes found are forgotten,
    /// and the provider looked up again.
    pub(super) fn network_changed(&mut self) {
        for c in &mut self.conns {
            c.conn
                .closed
                .get_or_insert_with(|| "network changed".into());
        }
        self.probes.clear();
        if let Some(p) = &mut self.provider {
            p.expires = Instant::now();
        }
    }

    /// The answers ready for the app since the last call.
    pub(super) fn take_done(&mut self) -> Vec<(Origin, Vec<u8>)> {
        std::mem::take(&mut self.done)
    }

    /// Starts asking for the app's `msg` (its question `q`, from `origin`, which takes UDP
    /// answers of up to `limit` bytes; `usize::MAX`: TCP).
    pub(super) fn start(
        &mut self,
        mut msg: Vec<u8>,
        q: Question,
        origin: Origin,
        limit: usize,
        env: &Env,
    ) {
        let client_id = message::id(&msg).unwrap_or(0);
        if self.queries.iter().flatten().count() >= MAX_QUERIES {
            self.finish_failed(&msg, origin, client_id, limit);
            return;
        }
        message::set_id(&mut msg, random_id());
        let now = Instant::now();
        let query = Query {
            origin,
            msg,
            client_id,
            question: q,
            limit,
            tcp: limit == usize::MAX && !matches!(origin, Origin::Provider),
            targets: Vec::new(),
            next: 0,
            via: None,
            deadline: now + DEADLINE,
            attempt_end: now,
            last: None,
            retried: false,
        };
        let slot = match self.queries.iter().position(Option::is_none) {
            Some(i) => {
                self.queries[i] = Some(query);
                i
            }
            None => {
                self.queries.push(Some(query));
                self.queries.len() - 1
            }
        };
        self.plan(slot, env);
    }

    /// Chooses the query's targets from the mode, and starts the first.
    fn plan(&mut self, slot: usize, env: &Env) {
        let provider_query = matches!(self.query(slot).origin, Origin::Provider);
        let targets = match (&self.mode, provider_query) {
            (Mode::Strict(..), false) => match self.provider_addrs(env) {
                Some(addrs) => {
                    let host = self.provider.as_ref().map(|p| p.host.clone());
                    addrs
                        .into_iter()
                        .map(|a| Target::Tls(a, host.clone()))
                        .collect()
                }
                // Found at once (or not at all), or the query waits for it.
                None => match &self.provider {
                    Some(p) if p.resolving == 0 => {
                        let host = Some(p.host.clone());
                        p.addrs
                            .iter()
                            .map(|a| Target::Tls(*a, host.clone()))
                            .collect()
                    }
                    _ => {
                        self.query_mut(slot).via = Some(Via::Provider);
                        return;
                    }
                },
            },
            (Mode::Opportunistic, false) => {
                let mut targets = Vec::new();
                for server in self.servers.clone() {
                    let dot = SocketAddr::new(server.ip(), DOT_PORT);
                    match self.probe(dot, env) {
                        Some(Probe::Yes) => {
                            targets.push(Target::Tls(dot, None));
                            targets.push(Target::Plain(server));
                        }
                        _ => targets.push(Target::Plain(server)),
                    }
                }
                targets
            }
            _ => self.servers.iter().copied().map(Target::Plain).collect(),
        };
        self.query_mut(slot).targets = targets;
        self.attempt(slot, env);
    }

    /// What is known of `dot`'s TLS support; starts a probe when nothing is.
    fn probe(&mut self, dot: SocketAddr, env: &Env) -> Option<Probe> {
        let now = Instant::now();
        let known = self
            .probes
            .iter()
            .find(|(a, _)| *a == dot)
            .map(|(_, p)| *p)
            .filter(|p| !matches!(p, Probe::No(until) if *until <= now));
        if known.is_some() {
            return known;
        }
        self.probes.retain(|(a, _)| *a != dot);
        let probe = match self.connect(dot, None, env) {
            Some(_) => Probe::Running,
            None => Probe::No(now + RETRY_PROBE),
        };
        self.probes.push((dot, probe));
        Some(probe)
    }

    fn set_probe(&mut self, dot: SocketAddr, probe: Probe) {
        if let Some((_, p)) = self.probes.iter_mut().find(|(a, _)| *a == dot) {
            *p = probe;
        }
    }

    /// The strict provider's addresses when known and fresh; else starts looking them up
    /// (the query waits).
    fn provider_addrs(&mut self, env: &Env) -> Option<Vec<SocketAddr>> {
        let Mode::Strict(host, port) = self.mode.clone() else {
            return None;
        };
        let now = Instant::now();
        let p = self.provider.get_or_insert_with(|| Provider {
            host: host.clone(),
            port,
            addrs: Vec::new(),
            expires: now,
            resolving: 0,
            found: Vec::new(),
            ttl: u32::MAX,
        });
        if p.expires > now && !p.addrs.is_empty() {
            return Some(p.addrs.clone());
        }
        if p.resolving == 0 {
            p.resolving = 2;
            p.found.clear();
            p.ttl = u32::MAX;
            for qtype in [message::TYPE_A, message::TYPE_AAAA] {
                let msg = message::query(0, &host, qtype);
                if let Some(q) = message::question(&msg) {
                    self.start(msg, q, Origin::Provider, usize::MAX, env);
                }
            }
        }
        None
    }

    /// One of the provider's address queries ended with `answer` (`None`: failed).
    fn provider_answer(&mut self, answer: Option<&[u8]>, env: &Env) {
        let Some(p) = &mut self.provider else {
            return;
        };
        if let Some(answer) = answer {
            let (ips, ttl) = message::addresses(answer);
            if !ips.is_empty() {
                p.ttl = p.ttl.min(ttl);
            }
            p.found.extend(ips);
        }
        p.resolving = p.resolving.saturating_sub(1);
        if p.resolving > 0 {
            return;
        }
        p.addrs = p
            .found
            .iter()
            .map(|ip| SocketAddr::new(*ip, p.port))
            .collect();
        p.expires = Instant::now() + Duration::from_secs(u64::from(p.ttl.clamp(MIN_TTL, 86_400)));
        if p.addrs.is_empty() {
            eprintln!("W/droiduin: Private DNS: {} not found", p.host);
        }
        let waiting: Vec<usize> = (0..self.queries.len())
            .filter(|&i| {
                matches!(
                    self.queries[i].as_ref().map(|q| &q.via),
                    Some(Some(Via::Provider))
                )
            })
            .collect();
        let addrs = p.addrs.clone();
        let host = p.host.clone();
        for slot in waiting {
            let q = self.query_mut(slot);
            q.via = None;
            q.targets = addrs
                .iter()
                .map(|a| Target::Tls(*a, Some(host.clone())))
                .collect();
            self.attempt(slot, env);
        }
    }

    fn query(&self, slot: usize) -> &Query {
        self.queries[slot].as_ref().expect("a live query")
    }

    fn query_mut(&mut self, slot: usize) -> &mut Query {
        self.queries[slot].as_mut().expect("a live query")
    }

    /// Starts the query's next attempt, or ends it when none is left.
    fn attempt(&mut self, slot: usize, env: &Env) {
        loop {
            self.leave(slot);
            let q = self.query_mut(slot);
            let Some(target) = q.targets.get(q.next).cloned() else {
                self.fail(slot, env);
                return;
            };
            q.next += 1;
            let tcp = q.tcp;
            let started = match target {
                Target::Plain(addr) if tcp => upstream_socket(addr, libc::SOCK_STREAM, env)
                    .map(|s| (Via::Tcp(Stream::new(s, &self.query(slot).msg)), ATTEMPT_TCP)),
                Target::Plain(addr) => upstream_socket(addr, libc::SOCK_DGRAM, env).and_then(|s| {
                    let socket = UdpSocket::from(s);
                    match socket.send(&self.query(slot).msg) {
                        Ok(_) => Ok((Via::Udp(socket), ATTEMPT)),
                        Err(e) => Err(e.raw_os_error().unwrap_or(libc::EIO)),
                    }
                }),
                Target::Tls(addr, host) => match self.connect(addr, host.as_deref(), env) {
                    Some(i) => {
                        let q = self.queries[slot].as_mut().expect("a live query");
                        let c = &mut self.conns[i];
                        let mut id = random_id();
                        while c.inflight.iter().any(|(i, _)| *i == id) {
                            id = random_id();
                        }
                        message::set_id(&mut q.msg, id);
                        c.inflight.push((id, slot));
                        c.last = Instant::now();
                        c.conn.send(&q.msg);
                        Ok((Via::Tls(c.id), ATTEMPT_TCP))
                    }
                    None => Err(libc::ECONNREFUSED),
                },
            };
            if let Ok((via, time)) = started {
                let q = self.query_mut(slot);
                q.via = Some(via);
                q.attempt_end = Instant::now() + time;
                return;
            }
        }
    }

    /// Takes the query off its current exchange.
    fn leave(&mut self, slot: usize) {
        if let Some(Via::Tls(id)) = self.query_mut(slot).via.take()
            && let Some(c) = self.conns.iter_mut().find(|c| c.id == id)
        {
            c.inflight.retain(|(_, s)| *s != slot);
        }
    }

    /// An open (or opening) TLS connection to `addr` for `host`: its index in `conns`.
    fn connect(&mut self, addr: SocketAddr, host: Option<&str>, env: &Env) -> Option<usize> {
        if let Some(i) = self.conns.iter().position(|c| {
            c.conn.addr == addr && c.conn.host.as_deref() == host && c.conn.closed.is_none()
        }) {
            return Some(i);
        }
        let opened = upstream_socket(addr, libc::SOCK_STREAM, env)
            .map_err(|e| io::Error::from_raw_os_error(e).to_string())
            .and_then(|s| Conn::open(&mut self.configs, addr, host, s));
        match opened {
            Ok(conn) => {
                self.next_conn += 1;
                self.conns.push(TlsConn {
                    id: self.next_conn,
                    conn,
                    opened: Instant::now(),
                    last: Instant::now(),
                    inflight: Vec::new(),
                });
                Some(self.conns.len() - 1)
            }
            Err(e) => {
                eprintln!("W/droiduin: DNS over TLS to {addr}: {e}");
                None
            }
        }
    }

    /// The query ended without an answer worth more than its last failure.
    fn fail(&mut self, slot: usize, env: &Env) {
        let q = self.queries[slot].take().expect("a live query");
        if let Origin::Provider = q.origin {
            self.provider_answer(q.last.as_deref(), env);
            return;
        }
        match q.last {
            Some(answer) => self.deliver(q.origin, answer, q.client_id, q.limit),
            None => self.finish_failed(&q.msg, q.origin, q.client_id, q.limit),
        }
    }

    fn finish_failed(&mut self, msg: &[u8], origin: Origin, client_id: u16, limit: usize) {
        if let Some(answer) = message::failure(msg, SERVFAIL) {
            self.deliver(origin, answer, client_id, limit);
        }
    }

    fn deliver(&mut self, origin: Origin, mut answer: Vec<u8>, client_id: u16, limit: usize) {
        message::set_id(&mut answer, client_id);
        self.done.push((origin, message::fit(answer, limit)));
    }

    /// `answer` came for the query's current attempt.
    fn answered(&mut self, slot: usize, answer: Vec<u8>, env: &Env) {
        let q = self.query_mut(slot);
        let plain_udp = matches!(q.via, Some(Via::Udp(_)));
        let rcode = message::rcode(&answer);
        if matches!(rcode, SERVFAIL | message::REFUSED | message::NOTIMP)
            && q.next < q.targets.len()
        {
            q.last = Some(answer);
            self.attempt(slot, env);
            return;
        }
        if plain_udp && message::truncated(&answer) && matches!(q.origin, Origin::Provider) {
            // Again over TCP, to the same server.
            q.tcp = true;
            q.next -= 1;
            self.attempt(slot, env);
            return;
        }
        self.leave(slot);
        let q = self.queries[slot].take().expect("a live query");
        match q.origin {
            Origin::Provider => self.provider_answer(Some(&answer), env),
            origin => self.deliver(origin, answer, q.client_id, q.limit),
        }
    }

    /// The descriptors to poll.
    pub(super) fn poll_fds(&self, fds: &mut Vec<libc::pollfd>) {
        for q in self.queries.iter().flatten() {
            match &q.via {
                Some(Via::Udp(s)) => fds.push(pollfd(s.as_raw_fd(), libc::POLLIN)),
                Some(Via::Tcp(s)) => {
                    let write = s.connecting || s.sent < s.out.len();
                    let events = if write { libc::POLLOUT } else { libc::POLLIN };
                    fds.push(pollfd(s.stream.as_raw_fd(), events));
                }
                _ => {}
            }
        }
        fds.extend(self.conns.iter().map(|c| c.conn.pollfd()));
    }

    /// The next time something times out.
    pub(super) fn deadline(&self) -> Option<Instant> {
        let queries = self.queries.iter().flatten().flat_map(|q| {
            let waiting = matches!(q.via, Some(Via::Provider));
            [Some(q.deadline), (!waiting).then_some(q.attempt_end)]
        });
        let idle = self.conns.iter().map(|c| match c.conn.established() {
            true => Some(c.last + IDLE),
            false => Some(c.opened + ATTEMPT_TCP),
        });
        queries.chain(idle).flatten().min()
    }

    /// Handles readiness (`revents` of a descriptor) and timeouts.
    pub(super) fn serve(&mut self, revents: impl Fn(i32) -> i16, env: &Env) {
        let now = Instant::now();
        for slot in 0..self.queries.len() {
            let Some(q) = self.queries[slot].as_mut() else {
                continue;
            };
            let got = match &mut q.via {
                Some(Via::Udp(s)) if revents(s.as_raw_fd()) != 0 => {
                    udp_answer(s, q.question.clone(), &q.msg)
                }
                Some(Via::Tcp(s)) if revents(s.stream.as_raw_fd()) != 0 => s.advance(),
                _ => Ok(None),
            };
            match got {
                Ok(Some(answer)) => self.answered(slot, answer, env),
                Ok(None) => {}
                Err(_) => self.attempt(slot, env),
            }
        }
        for i in 0..self.conns.len() {
            let fd = self.conns[i].conn.pollfd().fd;
            let ready = revents(fd);
            let answers = self.conns[i].conn.ready(ready);
            if !answers.is_empty() {
                self.conns[i].last = now;
            }
            let addr = self.conns[i].conn.addr;
            if self.conns[i].conn.established() && self.conns[i].conn.host.is_none() {
                self.set_probe(addr, Probe::Yes);
            }
            for answer in answers {
                let Some(id) = message::id(&answer) else {
                    continue;
                };
                let c = &mut self.conns[i];
                let Some(at) = c.inflight.iter().position(|(i, _)| *i == id) else {
                    continue;
                };
                let (_, slot) = c.inflight.remove(at);
                let matches = self.queries[slot]
                    .as_ref()
                    .is_some_and(|q| message::answers(&answer, &q.question));
                if matches {
                    self.query_mut(slot).via = None;
                    self.answered(slot, answer, env);
                }
            }
        }
        // Closed connections: their queries try their next target.
        let mut i = 0;
        while i < self.conns.len() {
            let c = &self.conns[i];
            let idle = c.inflight.is_empty() && now >= c.last + IDLE;
            let stalled = !c.conn.established() && now >= c.opened + ATTEMPT_TCP;
            if c.conn.closed.is_none() && !idle && !stalled {
                i += 1;
                continue;
            }
            let mut c = self.conns.remove(i);
            if stalled {
                c.conn.closed.get_or_insert_with(|| "timed out".into());
            }
            let established = c.conn.established();
            if c.conn.host.is_none() && !established {
                self.set_probe(c.conn.addr, Probe::No(now + RETRY_PROBE));
            }
            if let (Some(why), Some(host)) = (&c.conn.closed, &c.conn.host)
                && !c.conn.established()
            {
                eprintln!("W/droiduin: Private DNS: {host} at {}: {why}", c.conn.addr);
            }
            for (_, slot) in c.inflight {
                if let Some(q) = self.queries[slot].as_mut() {
                    q.via = None;
                    // A connection that worked closed (idle on the server's side): the
                    // same server once more, on a new one.
                    if established && !q.retried {
                        q.retried = true;
                        q.next -= 1;
                    }
                    self.attempt(slot, env);
                }
            }
        }
        // Timeouts.
        for slot in 0..self.queries.len() {
            let Some(q) = self.queries[slot].as_ref() else {
                continue;
            };
            if now >= q.deadline {
                self.leave(slot);
                self.fail(slot, env);
            } else if now >= q.attempt_end && !matches!(q.via, Some(Via::Provider) | None) {
                self.attempt(slot, env);
            }
        }
    }
}

/// A non-blocking socket of `kind` connecting to `addr`, where `env` says for this app.
fn upstream_socket(addr: SocketAddr, kind: i32, env: &Env) -> Result<OwnedFd, i32> {
    let domain = match addr.ip() {
        IpAddr::V4(_) => libc::AF_INET,
        IpAddr::V6(_) => libc::AF_INET6,
    };
    let kind = kind | libc::SOCK_NONBLOCK;
    let ip = crate::sandbox::net::host_local::canonical(addr.ip());
    let socket = match env
        .tunnel
        .and_then(|t| t.dns_socket(ip, env.local.is_local(ip), domain, kind))
    {
        Some(made) => made?,
        None => crate::sandbox::net::socket(domain, kind, 0).map_err(|e| relocate::errno(&e))?,
    };
    // SAFETY: fcntl(2) on a descriptor we own (the VPN's holder may drop the flag).
    unsafe {
        let flags = libc::fcntl(socket.as_raw_fd(), libc::F_GETFL);
        libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags | libc::O_NONBLOCK);
    }
    match rustix::net::connect(&socket, &addr) {
        Ok(()) | Err(rustix::io::Errno::INPROGRESS) => Ok(socket),
        Err(e) => Err(e.raw_os_error()),
    }
}

/// The answer on `socket` to `msg` (its question `q`), if one came; datagrams that don't
/// match (another ID or question: spoofed or stale) are dropped.
fn udp_answer(socket: &UdpSocket, q: Question, msg: &[u8]) -> io::Result<Option<Vec<u8>>> {
    let mut buf = vec![0u8; 65_535];
    loop {
        match socket.recv(&mut buf) {
            Ok(n) => {
                let answer = &buf[..n];
                if message::id(answer) == message::id(msg) && message::answers(answer, &q) {
                    return Ok(Some(answer.to_vec()));
                }
            }
            Err(e) if e.kind() == io::ErrorKind::WouldBlock => return Ok(None),
            Err(e) => return Err(e),
        }
    }
}

impl Stream {
    /// An exchange of `msg` over `socket` (its connection started).
    fn new(socket: OwnedFd, msg: &[u8]) -> Stream {
        let mut out = Vec::with_capacity(msg.len() + 2);
        out.extend_from_slice(&(msg.len() as u16).to_be_bytes());
        out.extend_from_slice(msg);
        Stream {
            stream: TcpStream::from(socket),
            connecting: true,
            out,
            sent: 0,
            got: Vec::new(),
        }
    }

    /// Moves the exchange on; the answer once it is whole.
    fn advance(&mut self) -> io::Result<Option<Vec<u8>>> {
        if self.connecting {
            if let Some(e) = self.stream.take_error()? {
                return Err(e);
            }
            self.connecting = false;
        }
        while self.sent < self.out.len() {
            match self.stream.write(&self.out[self.sent..]) {
                Ok(n) => self.sent += n,
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => return Ok(None),
                Err(e) => return Err(e),
            }
        }
        let mut buf = [0u8; 4096];
        loop {
            match self.stream.read(&mut buf) {
                Ok(0) => return Err(io::ErrorKind::UnexpectedEof.into()),
                Ok(n) => self.got.extend_from_slice(&buf[..n]),
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) => return Err(e),
            }
            if self.got.len() >= 2 {
                let len = u16::from_be_bytes([self.got[0], self.got[1]]) as usize;
                if self.got.len() >= 2 + len {
                    return Ok(Some(self.got[2..2 + len].to_vec()));
                }
            }
        }
        Ok(None)
    }
}

fn pollfd(fd: i32, events: i16) -> libc::pollfd {
    libc::pollfd {
        fd,
        events,
        revents: 0,
    }
}
