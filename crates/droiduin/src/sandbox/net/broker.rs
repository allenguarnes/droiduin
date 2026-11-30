//! The broker: part of the sandbox's `run` process (in the host's network namespace; its
//! waiting loop polls the broker's descriptors with its own). It answers the app processes'
//! seccomp notifications ([`super::seccomp`]) and the framework's questions about the host
//! network, and keeps `wlan0` ([`super::link`]) in step with the host, telling the
//! framework's watches after each change.
//!
//! Messages on the channel: `init` from PID 1 with the app namespace's rtnetlink, IPv4 and
//! IPv6 sockets (answered `ok` once its links are set up, or with the error); `app` from
//! each app process with a pidfd of itself and its question socket. On a question socket:
//! first `listener <fd>`, its seccomp listener's number, which the broker takes from the
//! process (answered `ok`; see `super::enter`), then `watch` with a descriptor to write to
//! after each change, or a question for `natives::network::answer`.
//!
//! It serves the app's DNS ([`Resolver`], `super::dns`; once PID 1's helper in the app's
//! namespace is there) and keeps the app's resolv.conf naming it (with the covering VPN's
//! search domains), the resolver's upstream servers (the host's, or the covering VPN's) and
//! what [`super::host_local`] knows of the host current after each change; without the
//! resolver, resolv.conf is a copy of the host's without its search domains
//! (`host_local::app_resolv_conf`), or the VPN's servers and domains while a VPN covers the
//! app. It answers blocking `connect()`s once their connection is made ([`Pending`]; at most
//! [`MAX_PENDING`] wait at once, and [`MAX_WATCHES`] watches, so an app can't run the run
//! process out of descriptors), and follows the prefix's VPN ([`Tunnel`]), showing it as
//! `tun0` while it covers the app.
//!
//! It follows the app's network settings in `permissions.toml` ([`Network`]): whether the
//! app has network access (the INTERNET permission its manifest declares, unless the user
//! took it away in the hub), the IP block rules that apply to it, the DNS settings and the
//! proxies (with the SOCKS login beside the file), read again whenever the file (or a
//! compiled blocklist or the login beside it) changes, so new sockets, connections, sends
//! and lookups follow them at once (a file that can't be read keeps the settings in force).
//! Proxy host names are resolved then, on the host. Taking the
//! access away also stops the app (the sandbox host does, as for any permission taken back);
//! giving it back applies to the sockets made from then on. It keeps the app's network
//! activity log while the user has it on ([`Activity`]), appending it on its timer and when
//! the app ends ([`Broker::finish`]).

use std::{
    cell::Cell,
    ffi::OsStr,
    fs, io,
    mem::MaybeUninit,
    net::SocketAddr,
    os::{
        fd::{AsRawFd as _, OwnedFd},
        unix::ffi::OsStrExt as _,
    },
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use rustix::{
    fs::inotify::{self, CreateFlags, WatchFlags},
    net::{SendFlags, send as send_now},
};
use settings::{
    Permissions, blocklist,
    dns::DnsSettings,
    firewall::BlockRule,
    proxy::{self, Server, SocksLogin},
};

use crate::natives::network::{self, netlink::Subscription};

use super::{
    activity::Activity,
    dns::{self, Env, Resolver},
    host_local::{self, HostLocal, Listeners},
    inside::Inside,
    link::{self, HostLink, Mirror},
    pending::Pending,
    seccomp::{self, Context, Sockets},
    socks::{self, Proxy},
    vpn::{Tunnel, config::Config},
};

/// How long a burst of host changes may pause and still count as one change.
const SETTLE: Duration = Duration::from_millis(100);
/// The most calls that wait at once (each holds two descriptors): one more is answered as
/// at its socket's send timeout ([`Pending::expire`]).
const MAX_PENDING: usize = 512;
/// The most watches at once (one per app process is the framework's use).
const MAX_WATCHES: usize = 64;

/// The broker's state; `run` polls [`Broker::poll_fds`] and calls [`Broker::serve`].
pub(in crate::sandbox) struct Broker {
    /// Its end of the channel (`None` once every app process is gone).
    channel: Option<OwnedFd>,
    sockets: Option<Sockets>,
    mirror: Option<Mirror>,
    host: Option<HostLink>,
    /// The host's link, address and route changes.
    changes: Option<Subscription>,
    /// When the current burst of changes counts as over.
    settle: Option<Instant>,
    listeners: Vec<OwnedFd>,
    questions: Vec<OwnedFd>,
    /// For each question socket, its process (a pidfd) until it named its listener.
    joining: Vec<Option<OwnedFd>>,
    watches: Vec<OwnedFd>,
    /// The app's network settings.
    network: Network,
    local: HostLocal,
    apps: Listeners,
    /// Blocking `connect()`s whose connection is being made.
    pending: Vec<Pending>,
    /// The app's resolv.conf (bound over the view's), kept a copy of the host's.
    resolv: PathBuf,
    /// The prefix's VPN, for an app with the INTERNET permission.
    tunnel: Option<Tunnel>,
    /// Droiduin's DNS resolver for the app.
    resolver: Option<Resolver>,
    /// How many of the last [`Broker::poll_fds`] are the resolver's (the last ones).
    dns_polled: Cell<usize>,
    /// The app's network activity log.
    activity: Activity,
    prefix: PathBuf,
    package: String,
}

/// The app's network settings, from `permissions.toml`, and a watch on its directory.
struct Network {
    /// Whether the app's manifest declares the INTERNET permission.
    declared: bool,
    /// Whether it holds it now: declared, and the user left its network access on.
    internet: bool,
    /// The IP block rules that apply to it (every app's and its own).
    blocked: Vec<BlockRule>,
    dns: DnsSettings,
    /// The blocked domains apply to it.
    dns_filtered: bool,
    /// The SOCKS proxy, and the settings it was resolved from.
    socks: Option<(Proxy, Server, Option<SocksLogin>)>,
    /// The HTTP proxy's addresses, and its settings.
    http_proxy: (Vec<SocketAddr>, Option<Server>),
    /// Traffic the SOCKS proxy can't carry is refused (one is set, and the user blocks it).
    block_unproxied: bool,
    /// Its network activity is recorded.
    logged: bool,
    path: PathBuf,
    /// inotify on the file's directory (the file is replaced on each save).
    watch: Option<OwnedFd>,
}

impl Network {
    fn new(declared: bool, prefix: &Path, package: &str) -> Network {
        let path = settings::permissions_path(prefix);
        let watch = path.parent().and_then(|dir| {
            let fd = inotify::init(CreateFlags::CLOEXEC | CreateFlags::NONBLOCK).ok()?;
            let flags = WatchFlags::CLOSE_WRITE | WatchFlags::MOVED_TO;
            match inotify::add_watch(&fd, dir, flags) {
                Ok(_) => Some(fd),
                Err(e) => {
                    eprintln!("W/droiduin: network settings not followed: {e}");
                    None
                }
            }
        });
        let mut network = Network {
            declared,
            internet: false,
            blocked: Vec::new(),
            dns: DnsSettings::default(),
            dns_filtered: true,
            socks: None,
            http_proxy: (Vec::new(), None),
            block_unproxied: false,
            logged: false,
            path,
            watch,
        };
        network.read(package);
        network
    }

    /// Reads the settings of `package` again; when the file can't be read (the run process
    /// out of descriptors, say), the settings in force stay: none at all would be every
    /// block rule gone and network access given back.
    fn read(&mut self, package: &str) {
        let p = match Permissions::load(&self.path) {
            Ok(p) => p,
            Err(e) => {
                eprintln!("W/droiduin: network settings not read, the last ones stay: {e}");
                return;
            }
        };
        self.internet = self.declared && p.network_allowed(package);
        self.blocked = p.blocked_for(package).copied().collect();
        self.dns_filtered = p.dns_filtered(package);
        self.logged = p.activity_logged(package);
        self.dns = p.dns;
        self.block_unproxied = p.proxy.blocks_unproxied();
        // Resolved again only when changed: the file changes with every grant.
        self.socks = match (p.proxy.socks, self.socks.take()) {
            (None, _) => None,
            (Some(server), old) => {
                let login = SocksLogin::load(&self.system_dir().join(proxy::SOCKS_LOGIN_FILE))
                    .inspect_err(|e| eprintln!("W/droiduin: SOCKS login: {e}"))
                    .ok()
                    .flatten();
                match old {
                    Some(old) if old.1 == server && old.2 == login => Some(old),
                    _ => Some((
                        Proxy::new(socks::resolve(&server), login.clone()),
                        server,
                        login,
                    )),
                }
            }
        };
        if self.http_proxy.1 != p.proxy.http {
            let addresses = p
                .proxy
                .http
                .as_ref()
                .map(socks::resolve)
                .unwrap_or_default();
            self.http_proxy = (addresses, p.proxy.http);
        }
    }

    /// The directory of the settings and the compiled blocklists.
    fn system_dir(&self) -> &Path {
        self.path.parent().unwrap_or(Path::new("/"))
    }

    /// Drains the watch; whether the settings file or a compiled blocklist changed.
    fn changed(&self) -> bool {
        let Some(fd) = &self.watch else {
            return false;
        };
        let name = self.path.file_name().unwrap_or_default();
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut reader = inotify::Reader::new(fd, &mut buf);
        let mut hit = false;
        while let Ok(event) = reader.next() {
            hit |= event.file_name().is_some_and(|n| {
                let n = n.to_bytes();
                OsStr::from_bytes(n) == name
                    || n == proxy::SOCKS_LOGIN_FILE.as_bytes()
                    || n.starts_with(blocklist::FILE_PREFIX.as_bytes())
            });
        }
        hit
    }
}

impl Broker {
    /// A broker for `package` of `prefix`, whose manifest declares the INTERNET permission
    /// or not, whose resolv.conf is `resolv`, recording apps' listeners in `apps`.
    pub(in crate::sandbox) fn new(
        channel: OwnedFd,
        internet: bool,
        resolv: PathBuf,
        apps: PathBuf,
        prefix: &Path,
        package: &str,
    ) -> Broker {
        raise_fd_limit();
        let network = Network::new(internet, prefix, package);
        Broker {
            channel: Some(channel),
            sockets: None,
            mirror: None,
            host: None,
            changes: None,
            settle: None,
            listeners: Vec::new(),
            questions: Vec::new(),
            joining: Vec::new(),
            watches: Vec::new(),
            local: HostLocal::read(),
            apps: Listeners::new(apps),
            pending: Vec::new(),
            resolv,
            tunnel: network
                .internet
                .then(|| Tunnel::new(prefix, package))
                .flatten(),
            resolver: None,
            dns_polled: Cell::new(0),
            activity: Activity::new(prefix, package, network.logged),
            network,
            prefix: prefix.to_owned(),
            package: package.to_owned(),
        }
    }

    /// The descriptors to poll (for input), in the order [`Broker::serve`] takes them.
    pub(in crate::sandbox) fn poll_fds(&self) -> Vec<libc::pollfd> {
        let mut fds: Vec<libc::pollfd> = self.channel.iter().map(pollfd).collect();
        fds.extend(self.changes.as_ref().map(|c| pollfd(c.fd())));
        fds.extend(self.network.watch.as_ref().map(pollfd));
        fds.extend(self.tunnel.iter().flat_map(Tunnel::poll_fds).map(pollfd));
        fds.extend(self.listeners.iter().map(pollfd));
        fds.extend(self.questions.iter().map(pollfd));
        fds.extend(self.pending.iter().map(|p| libc::pollfd {
            fd: p.socket().as_raw_fd(),
            events: p.events(),
            revents: 0,
        }));
        let dns = self
            .resolver
            .as_ref()
            .map(Resolver::poll_fds)
            .unwrap_or_default();
        self.dns_polled.set(dns.len());
        fds.extend(dns);
        fds
    }

    /// The poll timeout (ms, -1 for none): when a burst of host changes is over, or a
    /// pending connection times out.
    pub(in crate::sandbox) fn timeout(&self) -> i32 {
        let deadlines = self.pending.iter().filter_map(Pending::wake);
        let dns = self.resolver.as_ref().and_then(Resolver::deadline);
        self.settle
            .into_iter()
            .chain(deadlines)
            .chain(dns)
            .chain(self.activity.deadline())
            .min()
            .map_or(-1, |at| {
                at.saturating_duration_since(Instant::now()).as_millis() as i32 + 1
            })
    }

    /// Handles what `fds` (from [`Broker::poll_fds`], polled) report.
    pub(in crate::sandbox) fn serve(&mut self, fds: &[libc::pollfd]) {
        // The resolver's come last; it finds its own by descriptor.
        let (fds, dns) = fds.split_at(fds.len().saturating_sub(self.dns_polled.get()));
        let mut fds = fds.iter();
        if self.channel.is_some()
            && fds.next().is_some_and(|f| f.revents != 0)
            && !self.channel_message()
        {
            self.channel = None;
        }
        if self.changes.is_some() && fds.next().is_some_and(|f| f.revents != 0) {
            if let Some(Err(e)) = self.changes.as_ref().map(Subscription::drain) {
                eprintln!("W/droiduin: host network changes no longer followed: {e}");
                self.changes = None;
            }
            self.settle = Some(Instant::now() + SETTLE);
        }
        if self.network.watch.is_some()
            && fds.next().is_some_and(|f| f.revents != 0)
            && self.network.changed()
        {
            self.network_changed();
        }
        if let Some(tunnel) = &mut self.tunnel {
            let n = tunnel.poll_fds().count();
            let ready: Vec<bool> = fds.by_ref().take(n).map(|f| f.revents != 0).collect();
            if tunnel.serve(&ready) && self.sockets.is_some() {
                self.refresh();
            }
        }
        if self.settle.is_some_and(|at| Instant::now() >= at) {
            self.settle = None;
            self.refresh();
        }
        let listeners: Vec<i16> = fds
            .by_ref()
            .take(self.listeners.len())
            .map(|f| f.revents)
            .collect();
        let mut gone = Vec::new();
        for (i, revents) in listeners.into_iter().enumerate() {
            if revents & libc::POLLIN != 0 {
                let answered = match &self.sockets {
                    Some(sockets) => seccomp::answer(
                        &self.listeners[i],
                        &mut Context {
                            sockets,
                            internet: self.network.internet,
                            local: &self.local,
                            listeners: &mut self.apps,
                            tunnel: self.tunnel.as_ref(),
                            blocked: &self.network.blocked,
                            resolver: self.resolver.as_ref(),
                            socks: self.network.socks.as_ref().map(|s| &s.0),
                            block_unproxied: self.network.block_unproxied,
                            http_proxy: &self.network.http_proxy.0,
                            activity: &self.activity,
                        },
                    ),
                    None => Err(io::Error::other("no app namespace")),
                };
                match answered {
                    Ok(Some(pending)) if self.pending.len() >= MAX_PENDING => {
                        pending.expire(&self.activity)
                    }
                    Ok(Some(pending)) => self.pending.push(pending),
                    Ok(None) => {}
                    Err(e) => {
                        eprintln!("W/droiduin: network broker: {e}");
                        gone.push(i);
                    }
                }
            } else if revents != 0 {
                gone.push(i);
            }
        }
        for i in gone.into_iter().rev() {
            self.listeners.remove(i);
        }
        let questions: Vec<i16> = fds
            .by_ref()
            .take(self.questions.len())
            .map(|f| f.revents)
            .collect();
        let mut gone = Vec::new();
        for (i, revents) in questions.into_iter().enumerate() {
            if revents != 0 && !self.question(i) {
                gone.push(i);
            }
        }
        for i in gone.into_iter().rev() {
            self.questions.remove(i);
            self.joining.remove(i);
        }
        // Polled before this round's new ones were added.
        let ready: Vec<bool> = fds.map(|f| f.revents != 0).collect();
        if let Some(resolver) = &mut self.resolver {
            let env = Env {
                tunnel: self.tunnel.as_ref(),
                local: &self.local,
            };
            resolver.serve(dns, &env, &self.activity);
        }
        let now = Instant::now();
        let pending = std::mem::take(&mut self.pending);
        for (i, p) in pending.into_iter().enumerate() {
            let ready = ready.get(i).copied().unwrap_or(false);
            if ready || p.retry_due(now) {
                self.pending.extend(p.ready(&self.activity));
            } else if p.deadline().is_some_and(|d| now >= d) {
                p.expire(&self.activity);
            } else if p.waiting() {
                self.pending.push(p);
            }
        }
        self.activity.flush(false);
    }

    /// The app ended: appends what its activity log still buffers.
    pub(in crate::sandbox) fn finish(&self) {
        self.activity.flush(true);
    }

    /// Handles a message on the channel; false at its end (every app process is gone).
    fn channel_message(&mut self) -> bool {
        let Some(channel) = &self.channel else {
            return false;
        };
        let Ok((msg, fds)) = super::receive(channel) else {
            return false;
        };
        let mut fds = fds.into_iter();
        let mut next = || fds.next();
        match msg.as_slice() {
            // Once: PID 1 sends it before any app process runs.
            b"init" if self.sockets.is_none() => {
                let reply = match (next(), next(), next(), next()) {
                    (Some(rtnl), Some(inet), Some(inet6), inside) => {
                        match self.init(rtnl, inet, inet6, inside) {
                            Ok(()) => "ok".to_owned(),
                            Err(e) => e.to_string(),
                        }
                    }
                    _ => "no sockets".to_owned(),
                };
                if let Some(channel) = &self.channel {
                    let _ = super::send(channel, reply.as_bytes(), &[]);
                }
            }
            // Its listener comes next, on the question socket (`super::enter`).
            b"app" => {
                if let (Some(process), Some(questions)) = (next(), next()) {
                    self.questions.push(questions);
                    self.joining.push(Some(process));
                }
            }
            b"" => {
                self.apps.clear();
                self.activity.flush(true);
                return false;
            }
            _ => eprintln!("W/droiduin: network broker: unexpected message"),
        }
        true
    }

    /// Reads the app's network settings again: the access and rules apply from the next
    /// socket, connection or send. Access given back follows the prefix's VPN from now on.
    fn network_changed(&mut self) {
        let had = self.network.internet;
        self.network.read(&self.package);
        self.activity.set(self.network.logged);
        if self.network.internet != had {
            eprintln!(
                "I/droiduin: network access {}",
                if self.network.internet { "on" } else { "off" }
            );
        }
        if let Some(resolver) = &mut self.resolver {
            let n = &self.network;
            resolver.configure(&n.dns, n.dns_filtered, n.system_dir());
            resolver.set_internet(n.internet);
        }
        if self.network.internet && self.tunnel.is_none() {
            self.tunnel = Tunnel::new(&self.prefix, &self.package);
            if self.sockets.is_some() {
                self.refresh();
            }
        }
    }

    /// Sets up the app's namespace from PID 1's sockets in it, and the resolver with its
    /// helper's connection `inside`.
    fn init(
        &mut self,
        rtnl: OwnedFd,
        inet: OwnedFd,
        inet6: OwnedFd,
        inside: Option<OwnedFd>,
    ) -> io::Result<()> {
        self.mirror = Some(Mirror::new(rtnl.into())?);
        // After `lo` is up: the resolver's address is on it.
        self.resolver = inside.and_then(|conn| {
            let made = Inside::new(conn, &inet).and_then(Resolver::new);
            let mut resolver = made
                .inspect_err(|e| eprintln!("W/droiduin: no DNS resolver for this app: {e}"))
                .ok()?;
            let n = &self.network;
            resolver.configure(&n.dns, n.dns_filtered, n.system_dir());
            resolver.set_internet(n.internet);
            Some(resolver)
        });
        self.sockets = Some(Sockets { inet, inet6 });
        self.changes = Subscription::open()
            .inspect_err(|e| eprintln!("W/droiduin: host network changes not followed: {e}"))
            .ok();
        self.refresh();
        Ok(())
    }

    /// Reads the host's default link, mirrors it (and the VPN covering the app), and tells
    /// the watches; brings the app's resolver configuration and the host's addresses up to
    /// date.
    fn refresh(&mut self) {
        self.local.refresh();
        let vpn = self.tunnel.as_ref().and_then(Tunnel::active);
        let vpn_dns = vpn.filter(|v| !v.dns.is_empty());
        let host_conf = fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
        let conf = match (&mut self.resolver, vpn_dns) {
            (Some(resolver), _) => {
                resolver.network(&host_conf, vpn_dns);
                dns::resolv_conf(vpn_dns)
            }
            (None, Some(vpn)) => vpn_resolv_conf(vpn),
            (None, None) => host_local::app_resolv_conf(&host_conf),
        };
        // Written in place: the view binds this very file.
        if fs::read_to_string(&self.resolv).is_ok_and(|old| old != conf) {
            let _ = fs::write(&self.resolv, conf);
        }
        let host = link::host_default();
        if let Some(mirror) = &mut self.mirror
            && host != self.host
            && let Err(e) = mirror.update(host.as_ref())
        {
            eprintln!("W/droiduin: {} not set up: {e}", super::APP_LINK);
        }
        self.host = host;
        let shown = vpn.map(|v| {
            let addresses = v.addresses.iter().map(|a| link::Address::new(a.ip, a.len));
            (addresses.collect(), if v.mtu > 0 { v.mtu } else { 1500 })
        });
        if let Some(mirror) = &mut self.mirror
            && let Err(e) = mirror.update_vpn(shown)
        {
            eprintln!("W/droiduin: {} not set up: {e}", super::VPN_LINK);
        }
        self.watches.retain(|w| {
            match send_now(w, b"c", SendFlags::DONTWAIT | SendFlags::NOSIGNAL) {
                Ok(_) | Err(rustix::io::Errno::AGAIN) => true,
                Err(_) => false,
            }
        });
    }

    /// Answers what question socket `i` sent; false when it is closed.
    fn question(&mut self, i: usize) -> bool {
        let socket = &self.questions[i];
        let Ok((msg, mut fds)) = super::receive(socket) else {
            return false;
        };
        if msg.is_empty() && fds.is_empty() {
            return false;
        }
        let reply = if let Some(process) = self.joining[i].take() {
            // The process's first message names its seccomp listener.
            let listener = std::str::from_utf8(&msg)
                .ok()
                .and_then(|m| m.strip_prefix("listener "))
                .and_then(|n| n.parse::<i32>().ok())
                .and_then(|n| {
                    // SAFETY: pidfd_getfd(2) with integer arguments; the result is checked.
                    let fd =
                        unsafe { libc::syscall(libc::SYS_pidfd_getfd, process.as_raw_fd(), n, 0) };
                    // SAFETY: a new descriptor nothing else owns.
                    (fd >= 0).then(|| unsafe {
                        <OwnedFd as std::os::fd::FromRawFd>::from_raw_fd(fd as i32)
                    })
                });
            match listener {
                Some(listener) => {
                    self.listeners.push(listener);
                    b"ok".to_vec()
                }
                None => {
                    eprintln!("W/droiduin: network broker: an app process's listener not taken");
                    return false;
                }
            }
        } else if msg == b"watch" {
            // Past the limit the descriptor is dropped: that watch ends at once.
            if self.watches.len() < MAX_WATCHES {
                self.watches.extend(fds.pop());
            }
            Vec::new()
        } else if let (b"resolver", Some(resolver)) = (msg.as_slice(), &self.resolver) {
            super::encode(&resolver.link_dns())
        } else {
            let question: Vec<String> = msg
                .split(|&b| b == 0)
                .map(|s| String::from_utf8_lossy(s).into_owned())
                .collect();
            let mirrored = self.host.as_ref().map(|h| h.name.as_str());
            let vpn = self.tunnel.as_ref().and_then(Tunnel::active).is_some();
            super::encode(&network::answer(&question, mirrored, vpn))
        };
        super::send(socket, &reply, &[]).is_ok()
    }
}

/// A resolv.conf naming `vpn`'s DNS servers and search domains, as Android's resolver uses
/// a VPN's for the apps it covers.
fn vpn_resolv_conf(vpn: &Config) -> String {
    let mut conf = String::from("# Droiduin: the DNS servers of this app's VPN\n");
    for server in &vpn.dns {
        conf.push_str(&format!("nameserver {server}\n"));
    }
    if !vpn.search.is_empty() {
        conf.push_str(&format!("search {}\n", vpn.search.join(" ")));
    }
    conf
}

/// Raises this (the run) process's soft limit on open descriptors to its hard limit: the
/// broker holds descriptors for every app process and waiting call, and an app that ran it
/// out would leave it unable to take its sockets or read its settings.
fn raise_fd_limit() {
    let mut limit = libc::rlimit {
        rlim_cur: 0,
        rlim_max: 0,
    };
    // SAFETY: getrlimit(2)/setrlimit(2) with a struct of the right type.
    unsafe {
        if libc::getrlimit(libc::RLIMIT_NOFILE, &mut limit) == 0 && limit.rlim_cur < limit.rlim_max
        {
            limit.rlim_cur = limit.rlim_max;
            libc::setrlimit(libc::RLIMIT_NOFILE, &limit);
        }
    }
}

fn pollfd(fd: &impl std::os::fd::AsFd) -> libc::pollfd {
    libc::pollfd {
        fd: fd.as_fd().as_raw_fd(),
        events: libc::POLLIN,
        revents: 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A settings file that can't be read (here a directory in its place; in the field, the
    /// run process out of descriptors) keeps the settings in force: never none at all.
    #[test]
    fn unreadable_settings_keep_the_last() {
        let prefix = std::env::temp_dir().join(format!("droiduin-broker-{}", std::process::id()));
        let path = settings::permissions_path(&prefix);
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(
            &path,
            "[network]\nblock = \"192.0.2.0/24\"\n\n[app.\"a.b\"]\nnetwork = \"false\"\n",
        )
        .unwrap();
        let mut network = Network::new(true, &prefix, "a.b");
        assert!(!network.internet);
        assert_eq!(network.blocked.len(), 1);
        fs::remove_file(&path).unwrap();
        fs::create_dir(&path).unwrap();
        network.read("a.b");
        assert!(
            !network.internet,
            "network access given back by a read error"
        );
        assert_eq!(network.blocked.len(), 1, "block rules lost to a read error");
        let _ = fs::remove_dir_all(&prefix);
    }
}
