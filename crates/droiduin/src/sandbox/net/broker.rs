//! The broker: part of the sandbox's `run` process (in the host's network namespace; its
//! waiting loop polls the broker's descriptors with its own). It answers the app processes'
//! seccomp notifications ([`super::seccomp`]) and the framework's questions about the host
//! network, and keeps `wlan0` ([`super::link`]) in step with the host, telling the
//! framework's watches after each change.
//!
//! Messages on the channel: `init` from PID 1 with the app namespace's rtnetlink, IPv4 and
//! IPv6 sockets (answered `ok` once its links are set up, or with the error); `app` from
//! each app process with its seccomp listener and its question socket. On a question
//! socket: `watch` with a descriptor to write to after each change, or a question for
//! `natives::network::answer`.
//!
//! It also keeps the app's resolver configuration (a copy of the host's without its search
//! domains, `host_local::app_resolv_conf`, or the VPN's servers and domains while a VPN
//! covers the app) and what [`super::host_local`] knows of the host current after each
//! change, answers blocking `connect()`s once their connection is made ([`Pending`]), and
//! follows the prefix's VPN ([`Tunnel`]), showing it as `tun0` while it covers the app.
//!
//! It follows the app's network settings in `permissions.toml` ([`Network`]): whether the
//! app has network access (the INTERNET permission its manifest declares, unless the user
//! took it away in the hub) and the IP block rules that apply to it, read again whenever the
//! file changes, so new sockets, connections and sends follow them at once. Taking the
//! access away also stops the app (the sandbox host does, as for any permission taken back);
//! giving it back applies to the sockets made from then on.

use std::{
    ffi::OsStr,
    fs, io,
    mem::MaybeUninit,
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
use settings::{Permissions, firewall::BlockRule};

use crate::natives::network::{self, netlink::Subscription};

use super::{
    host_local::{self, HostLocal, Listeners},
    link::{self, HostLink, Mirror},
    pending::Pending,
    seccomp::{self, Context, Sockets},
    vpn::{Tunnel, config::Config},
};

/// How long a burst of host changes may pause and still count as one change.
const SETTLE: Duration = Duration::from_millis(100);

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
            path,
            watch,
        };
        network.read(package);
        network
    }

    /// Reads the settings of `package` again.
    fn read(&mut self, package: &str) {
        let p = Permissions::load(&self.path)
            .inspect_err(|e| eprintln!("W/droiduin: network settings: {e}"))
            .unwrap_or_default();
        self.internet = self.declared && p.network_allowed(package);
        self.blocked = p.blocked_for(package).copied().collect();
    }

    /// Drains the watch; whether the settings file changed.
    fn changed(&self) -> bool {
        let Some(fd) = &self.watch else {
            return false;
        };
        let name = self.path.file_name().unwrap_or_default();
        let mut buf = [MaybeUninit::uninit(); 4096];
        let mut reader = inotify::Reader::new(fd, &mut buf);
        let mut hit = false;
        while let Ok(event) = reader.next() {
            hit |= event
                .file_name()
                .is_some_and(|n| OsStr::from_bytes(n.to_bytes()) == name);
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
            watches: Vec::new(),
            local: HostLocal::read(),
            apps: Listeners::new(apps),
            pending: Vec::new(),
            resolv,
            tunnel: network
                .internet
                .then(|| Tunnel::new(prefix, package))
                .flatten(),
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
            events: libc::POLLOUT,
            revents: 0,
        }));
        fds
    }

    /// The poll timeout (ms, -1 for none): when a burst of host changes is over, or a
    /// pending connection times out.
    pub(in crate::sandbox) fn timeout(&self) -> i32 {
        let deadlines = self.pending.iter().filter_map(Pending::deadline);
        self.settle
            .into_iter()
            .chain(deadlines)
            .min()
            .map_or(-1, |at| {
                at.saturating_duration_since(Instant::now()).as_millis() as i32 + 1
            })
    }

    /// Handles what `fds` (from [`Broker::poll_fds`], polled) report.
    pub(in crate::sandbox) fn serve(&mut self, fds: &[libc::pollfd]) {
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
                        },
                    ),
                    None => Err(io::Error::other("no app namespace")),
                };
                match answered {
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
        }
        // Polled before this round's new ones were added.
        let ready: Vec<bool> = fds.map(|f| f.revents != 0).collect();
        let now = Instant::now();
        let pending = std::mem::take(&mut self.pending);
        for (i, p) in pending.into_iter().enumerate() {
            let ready = ready.get(i).copied().unwrap_or(false);
            if ready {
                self.pending.extend(p.ready());
            } else if p.deadline().is_some_and(|d| now >= d) {
                p.expire();
            } else if p.waiting() {
                self.pending.push(p);
            }
        }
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
                let reply = match (next(), next(), next()) {
                    (Some(rtnl), Some(inet), Some(inet6)) => match self.init(rtnl, inet, inet6) {
                        Ok(()) => "ok".to_owned(),
                        Err(e) => e.to_string(),
                    },
                    _ => "no sockets".to_owned(),
                };
                if let Some(channel) = &self.channel {
                    let _ = super::send(channel, reply.as_bytes(), &[]);
                }
            }
            b"app" => {
                if let (Some(listener), Some(questions)) = (next(), next()) {
                    self.listeners.push(listener);
                    self.questions.push(questions);
                }
            }
            b"" => {
                self.apps.clear();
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
        if self.network.internet != had {
            eprintln!(
                "I/droiduin: network access {}",
                if self.network.internet { "on" } else { "off" }
            );
        }
        if self.network.internet && self.tunnel.is_none() {
            self.tunnel = Tunnel::new(&self.prefix, &self.package);
            if self.sockets.is_some() {
                self.refresh();
            }
        }
    }

    /// Sets up the app's namespace from PID 1's sockets in it.
    fn init(&mut self, rtnl: OwnedFd, inet: OwnedFd, inet6: OwnedFd) -> io::Result<()> {
        self.sockets = Some(Sockets { inet, inet6 });
        self.mirror = Some(Mirror::new(rtnl.into())?);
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
        let conf = match vpn.filter(|v| !v.dns.is_empty()) {
            Some(vpn) => vpn_resolv_conf(vpn),
            None => host_local::app_resolv_conf(
                &fs::read_to_string("/etc/resolv.conf").unwrap_or_default(),
            ),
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
        let reply = if msg == b"watch" {
            self.watches.extend(fds.pop());
            Vec::new()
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

fn pollfd(fd: &impl std::os::fd::AsFd) -> libc::pollfd {
    libc::pollfd {
        fd: fd.as_fd().as_raw_fd(),
        events: libc::POLLIN,
        revents: 0,
    }
}
