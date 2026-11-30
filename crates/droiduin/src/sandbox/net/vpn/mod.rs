//! Android VPNs (`VpnService`) for Droiduin's apps: one VPN app's tunnel carries the other
//! apps' traffic, never the host's.
//!
//! - **The VPN's namespace.** `establish()` has the VPN app's sandbox host (or the app's own
//!   process, for an app with Full access) start a holder ([`holder`], `droiduin vpn-net`):
//!   a process outside every sandbox that enters a user and network namespace of its own
//!   (unprivileged: the user namespace makes it that namespace's administrator, nothing on
//!   the host changes), makes the TUN device `tun0` there (`IFF_TUN | IFF_NO_PI`, as
//!   Android's), gives it the Builder's addresses, MTU and routes (an excluded route as
//!   unreachable), and hands its descriptor back to the app ([`owner`]). The holder lives
//!   as long as the VPN: until the app closes the descriptor (`tun0` goes away), the app
//!   ends, or the VPN is revoked.
//! - **Finding it.** The holder listens on `<prefix>/vpn.sock` ([`registry`]), one per
//!   prefix (one VPN at a time, as on Android). The network broker of every sandboxed app
//!   of the prefix watches the prefix for it ([`Tunnel`]) and asks it for the
//!   configuration (`config`) when it appears; its end of file means the VPN is gone.
//! - **Routing a covered app.** A covered app's IPv4/IPv6 sockets are still made by its
//!   broker (`super::seccomp`), but in the VPN's namespace when its family goes into the
//!   tunnel by default (`config::Config::tunnel_first`; for an IPv6 socket, which also
//!   carries IPv4 as the JDK's do, both families): the holder makes them there
//!   (`socket`) and passes them over. At `connect()` the broker checks where the
//!   destination goes ([`config::Path`]): the host's own addresses always stay on the
//!   host; a socket in the wrong namespace is replaced in the app by a new one in the
//!   right one, with the old one's options, flags and bound port ([`Tunnel::route`]; which
//!   namespace a socket is in, `SO_NETNS_COOKIE` tells, from Linux 5.14). So
//!   the kernel of the VPN's namespace does TCP/IP for the tunnel's traffic, and the VPN
//!   app reads and writes its packets; everything else leaves through the host as without
//!   the VPN. A listening (stream) socket moves to the host's namespace (`listen()`), where
//!   other apps' connections reach it. Sockets connected before the VPN came up keep their
//!   path, as on Android. An unconnected send (`super::send`) is routed as a `connect()`:
//!   its socket moves to the namespace its destination's path takes first.
//! - **What the app sees.** Its namespace shows `tun0` with the VPN's addresses
//!   (`super::link`), the framework reports the VPN as the default network
//!   (`TRANSPORT_VPN` over the host's transport, `NET_CAPABILITY_NOT_VPN` absent) and its
//!   callbacks fire, and its resolv.conf names the VPN's DNS servers and search domains;
//!   systemd-resolved's socket (nss-resolve, which would ask the host's servers) refuses
//!   it meanwhile (`super::connect`). The WebView helper is a process of the app: the same
//!   broker serves it.
//! - **The VPN app** is never covered by its own VPN, so its sockets are the host's and
//!   `protect()` has nothing to undo (Android routes its unprotected sockets into its own
//!   tunnel unless it excludes itself; VPN apps protect the sockets that carry the tunnel,
//!   so they see no difference).
//! - Apps run without the sandbox (Full access) have no broker: no VPN covers them.
//!
//! Specs: network_namespaces(7), user_namespaces(7), Documentation/networking/tuntap.rst,
//! AOSP VpnService.java and Vpn.java.

pub(crate) mod config;
pub(crate) mod holder;
pub(crate) mod owner;

use std::{
    fs::{File, OpenOptions},
    io,
    net::IpAddr,
    os::fd::{AsRawFd as _, OwnedFd},
    path::{Path as FsPath, PathBuf},
    time::Duration,
};

use rustix::{
    fs::inotify,
    net::{AddressFamily, SocketAddrUnix, SocketFlags, SocketType},
};

use self::config::{Config, Path};
use super::relocate::{self, Target, connected, host_like, namespace};

/// The holder's socket in the prefix.
const SOCKET: &str = "vpn.sock";
/// Held while a VPN starts or is taken over.
const LOCK: &str = "vpn.lock";
/// How long the broker waits for the holder's answer.
const ANSWER_TIMEOUT: Duration = Duration::from_secs(2);

/// The prefix's VPN socket, through `dir` (the prefix's directory), so the `sun_path` limit
/// never applies to the prefix's path.
fn registry(dir: &File) -> PathBuf {
    PathBuf::from(format!("/proc/self/fd/{}/{SOCKET}", dir.as_raw_fd()))
}

/// The prefix's VPN lock, held until dropped.
struct Lock {
    _file: File,
}

fn lock(prefix: &FsPath) -> io::Result<Lock> {
    let file = OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(prefix.join(LOCK))?;
    rustix::fs::flock(&file, rustix::fs::FlockOperation::LockExclusive)?;
    Ok(Lock { _file: file })
}

/// A connection to the prefix's VPN holder, `None` when none listens.
fn connect(dir: &File) -> Option<OwnedFd> {
    let socket = rustix::net::socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )
    .ok()?;
    let address = SocketAddrUnix::new(registry(dir)).ok()?;
    rustix::net::connect(&socket, &address).ok()?;
    Some(socket)
}

/// A message's NUL-separated fields.
fn fields(msg: &[u8]) -> impl Iterator<Item = &str> {
    msg.split(|&b| b == 0)
        .filter(|f| !f.is_empty())
        .map(|f| std::str::from_utf8(f).unwrap_or(""))
}

/// Asks holder connection `conn` for its configuration and namespace (its cookie).
fn ask_config(conn: &OwnedFd) -> io::Result<(Config, u64)> {
    super::send(conn, b"config", &[])?;
    let (reply, _) = super::receive(conn)?;
    let mut f = fields(&reply);
    let ns = f
        .next()
        .and_then(|n| n.strip_prefix("ns "))
        .and_then(|n| n.parse().ok())
        .ok_or_else(|| io::Error::other("no VPN namespace"))?;
    let config = Config::parse(f).map_err(io::Error::other)?;
    Ok((config, ns))
}

/// The broker's view of the prefix's VPN (see the module docs).
pub(super) struct Tunnel {
    package: String,
    /// The prefix's directory.
    dir: File,
    /// Changes in the prefix's directory (the holder's socket appearing).
    watch: Option<OwnedFd>,
    vpn: Option<Vpn>,
}

/// A VPN the broker is connected to.
struct Vpn {
    conn: OwnedFd,
    config: Config,
    /// Its network namespace's cookie.
    ns: u64,
}

impl Tunnel {
    /// The VPN view of `package`'s broker in `prefix`; `None` when the prefix can't be
    /// watched.
    pub(super) fn new(prefix: &FsPath, package: &str) -> Option<Tunnel> {
        let dir = File::open(prefix)
            .inspect_err(|e| eprintln!("W/droiduin: no VPN for this app: {e}"))
            .ok()?;
        let watch = inotify::init(inotify::CreateFlags::CLOEXEC | inotify::CreateFlags::NONBLOCK)
            .and_then(|fd| {
                let events = inotify::WatchFlags::CREATE | inotify::WatchFlags::MOVED_TO;
                inotify::add_watch(&fd, prefix, events).map(|_| fd)
            })
            .inspect_err(|e| eprintln!("W/droiduin: a VPN started later is not seen: {e}"))
            .ok();
        let mut tunnel = Tunnel {
            package: package.to_owned(),
            dir,
            watch,
            vpn: None,
        };
        tunnel.join();
        Some(tunnel)
    }

    /// The descriptors to poll for input.
    pub(super) fn poll_fds(&self) -> impl Iterator<Item = &OwnedFd> {
        self.watch.iter().chain(self.vpn.as_ref().map(|v| &v.conn))
    }

    /// Handles the readiness `ready` of [`Tunnel::poll_fds`] (in order); whether the VPN
    /// this app sees changed.
    pub(super) fn serve(&mut self, ready: &[bool]) -> bool {
        let mut ready = ready.iter().copied();
        let covered = self.active().cloned();
        if self.watch.is_some() && ready.next() == Some(true) {
            if let Some(watch) = &self.watch {
                let mut buf = [0u8; 1024];
                while rustix::io::read(watch, &mut buf).is_ok_and(|n| n > 0) {}
            }
            if self.vpn.is_none() {
                self.join();
            }
        }
        // The holder never speaks first: readable is its end.
        if self.vpn.is_some() && ready.next() == Some(true) {
            self.vpn = None;
            self.join();
        }
        self.active() != covered.as_ref()
    }

    /// Connects to the prefix's VPN, if one runs.
    fn join(&mut self) {
        let Some(conn) = connect(&self.dir) else {
            return;
        };
        let timeout = rustix::net::sockopt::set_socket_timeout(
            &conn,
            rustix::net::sockopt::Timeout::Recv,
            Some(ANSWER_TIMEOUT),
        );
        match timeout
            .map_err(io::Error::from)
            .and_then(|()| ask_config(&conn))
        {
            Ok((config, ns)) => {
                if config.covers(&self.package) {
                    eprintln!("I/droiduin: the VPN of {} covers this app", config.owner);
                }
                self.vpn = Some(Vpn { conn, config, ns });
            }
            Err(e) => eprintln!("W/droiduin: the VPN did not answer: {e}"),
        }
    }

    /// The VPN covering this app, if any.
    pub(super) fn active(&self) -> Option<&Config> {
        self.vpn
            .as_ref()
            .map(|v| &v.config)
            .filter(|c| c.covers(&self.package))
    }

    /// The covering VPN's connection and namespace.
    fn covering(&self) -> Option<&Vpn> {
        self.vpn.as_ref().filter(|v| v.config.covers(&self.package))
    }

    /// A new IPv4/IPv6 socket for the app: in the VPN's namespace when the VPN covers it
    /// and takes the socket's families by default, else `None` (the broker makes it on the
    /// host).
    pub(super) fn socket(
        &self,
        domain: i32,
        kind: i32,
        protocol: i32,
    ) -> Option<Result<OwnedFd, i32>> {
        let vpn = self.covering()?;
        let v4 = vpn.config.tunnel_first(true);
        let first = match domain {
            libc::AF_INET => v4,
            _ => v4 && vpn.config.tunnel_first(false),
        };
        first.then(|| vpn.socket(domain, kind, protocol))
    }

    /// Before `connect()` of the app's socket `fd` (`socket`, ours) to `ip`: the socket to
    /// connect, replaced in the app by one in the namespace `ip`'s path takes when it is in
    /// the other one; `ENETUNREACH` when the VPN has no path there. `host_local`: `ip` is
    /// the host's own (it never goes into the tunnel).
    pub(super) fn route(
        &self,
        target: &Target,
        socket: OwnedFd,
        ip: IpAddr,
        host_local: bool,
    ) -> Result<OwnedFd, i32> {
        let Some(vpn) = self.covering() else {
            return Ok(socket);
        };
        let path = match host_local {
            true => Path::Host,
            false => vpn.config.path(ip),
        };
        let tunnel = match path {
            Path::Unreachable => return Err(libc::ENETUNREACH),
            p => p == Path::Tunnel,
        };
        if vpn.holds(&socket) == tunnel || connected(&socket) {
            return Ok(socket);
        }
        let replacement = match tunnel {
            true => vpn.like(&socket)?,
            false => host_like(&socket)?,
        };
        target.replace(&socket, replacement)
    }

    /// Whether `socket` is in the covering VPN's namespace: its traffic goes into the tunnel.
    pub(super) fn carries(&self, socket: &OwnedFd) -> bool {
        self.covering().is_some_and(|v| v.holds(socket))
    }

    /// Before `listen()` on the app's socket: a stream socket made in the VPN's namespace
    /// moves to the host's (other apps reach its servers there), bound where it was. Others
    /// stay ([`moves_to_listen`]): `listen()` fails on them, and a UDP socket moved would
    /// send outside the tunnel.
    pub(super) fn listen(&self, target: &Target, socket: OwnedFd) -> Result<(), i32> {
        match &self.vpn {
            Some(vpn) if vpn.holds(&socket) && moves_to_listen(&socket) => {
                target.replace(&socket, host_like(&socket)?).map(drop)
            }
            _ => Ok(()),
        }
    }
}

/// Whether `listen()` moves `socket` out of the VPN's namespace: a stream socket only.
fn moves_to_listen(socket: &OwnedFd) -> bool {
    super::seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_TYPE) == Some(libc::SOCK_STREAM)
}

impl Tunnel {
    /// A socket for the DNS resolver's own traffic to `ip` for this app (`kind` with its
    /// flags): in the VPN's namespace when the covering VPN's routes take `ip` there (the
    /// host's own addresses never), `ENETUNREACH` when they block it; `None`: on the host.
    pub(super) fn dns_socket(
        &self,
        ip: IpAddr,
        host_local: bool,
        domain: i32,
        kind: i32,
    ) -> Option<Result<OwnedFd, i32>> {
        let vpn = self.covering()?;
        match vpn.config.path(ip) {
            _ if host_local => None,
            Path::Host => None,
            Path::Unreachable => Some(Err(libc::ENETUNREACH)),
            Path::Tunnel => Some(vpn.socket(domain, kind, 0)),
        }
    }
}

impl Vpn {
    /// A socket the holder makes in the VPN's namespace.
    fn socket(&self, domain: i32, kind: i32, protocol: i32) -> Result<OwnedFd, i32> {
        let ask = format!("socket\0{domain}\0{kind}\0{protocol}");
        super::send(&self.conn, ask.as_bytes(), &[]).map_err(|_| libc::ENETDOWN)?;
        let (reply, mut fds) = super::receive(&self.conn).map_err(|_| libc::ENETDOWN)?;
        match (reply.as_slice(), fds.pop()) {
            (b"ok", Some(fd)) => Ok(fd),
            _ => Err(std::str::from_utf8(&reply)
                .ok()
                .and_then(|e| e.parse().ok())
                .unwrap_or(libc::ENETDOWN)),
        }
    }

    /// Whether `socket` lives in the VPN's namespace.
    fn holds(&self, socket: &OwnedFd) -> bool {
        namespace(socket) == Some(self.ns)
    }

    /// A socket in the VPN's namespace like `socket`.
    fn like(&self, socket: &OwnedFd) -> Result<OwnedFd, i32> {
        relocate::like(socket, |d, k, p| self.socket(d, k, p))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Only a stream socket leaves the VPN's namespace to listen: a UDP socket moved by a
    /// `listen()` (which then fails on it) would send outside the tunnel.
    #[test]
    fn only_stream_sockets_move_to_listen() {
        let make = |kind| super::super::socket(libc::AF_INET, kind, 0).unwrap();
        assert!(moves_to_listen(&make(libc::SOCK_STREAM)));
        assert!(!moves_to_listen(&make(libc::SOCK_DGRAM)));
    }
}
