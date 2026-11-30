//! Moving an app's IPv4/IPv6 socket to another network namespace before it connects or
//! listens: a new socket is made there, given what the app set on the old one
//! ([`carry_over`]), and put at the app's descriptor in its place ([`Target::replace`]). The
//! VPN's routing ([`super::vpn`]) moves sockets between the host's namespace and the VPN's,
//! and the DNS resolver ([`super::dns`]) moves the sockets that reach it into the app's own.
//!
//! Specs: socket(7), seccomp_unotify(2) (`SECCOMP_IOCTL_NOTIF_ADDFD`).

use std::{
    fs, io,
    net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr},
    os::fd::{AsRawFd as _, OwnedFd, RawFd},
};

use super::seccomp;

/// The cookie of `socket`'s network namespace (`SO_NETNS_COOKIE`, Linux 5.14; anyone may
/// read it, unlike `SIOCGSKNS`, which wants the namespace's administrator: the broker is in
/// the sandbox's user namespace, not above the VPN's).
pub(super) fn namespace(socket: &OwnedFd) -> Option<u64> {
    seccomp::sockopt_u64(socket, libc::SO_NETNS_COOKIE)
}

/// A socket like `socket` that `make` makes (from a domain, type and protocol) elsewhere.
pub(super) fn like(
    socket: &OwnedFd,
    make: impl FnOnce(i32, i32, i32) -> Result<OwnedFd, i32>,
) -> Result<OwnedFd, i32> {
    let (domain, kind, protocol) = shape(socket)?;
    let new = make(domain, kind | libc::SOCK_CLOEXEC, protocol)?;
    carry_over(socket, &new)?;
    bind_like(socket, &new)?;
    Ok(new)
}

/// A socket of `domain` like `socket` (its options and non-blocking mode) but unbound, in
/// the broker's (the host's) namespace: one the broker works on before it takes the app's
/// place (`socket` keeps its bound port meanwhile).
pub(super) fn unbound_like(socket: &OwnedFd, domain: i32) -> Result<OwnedFd, i32> {
    let (_, kind, protocol) = shape(socket)?;
    let new = super::socket(domain, kind, protocol).map_err(|e| errno(&e))?;
    carry_over(socket, &new)?;
    Ok(new)
}

/// A socket on the host like `socket`.
pub(super) fn host_like(socket: &OwnedFd) -> Result<OwnedFd, i32> {
    like(socket, |d, k, p| {
        super::socket(d, k, p).map_err(|e| errno(&e))
    })
}

/// The errno of `e` (`EIO` when it has none).
pub(super) fn errno(e: &io::Error) -> i32 {
    e.raw_os_error().unwrap_or(libc::EIO)
}

/// `socket`'s domain, type and protocol.
fn shape(socket: &OwnedFd) -> Result<(i32, i32, i32), i32> {
    let get = |name| seccomp::sockopt(socket, libc::SOL_SOCKET, name).ok_or(libc::EBADF);
    Ok((
        get(libc::SO_DOMAIN)?,
        get(libc::SO_TYPE)?,
        get(libc::SO_PROTOCOL)?,
    ))
}

/// Whether `socket` has a peer (a connected socket keeps its path, as on Android).
pub(super) fn connected(socket: &OwnedFd) -> bool {
    rustix::net::getpeername(socket).is_ok_and(|p| p.is_some())
}

/// The socket options an app may have set before `connect()`/`listen()`, copied to a
/// replacement as they are (`SO_RCVBUF`/`SO_SNDBUF` are left out: the kernel doubles what
/// it is given).
const OPTIONS: [(i32, i32); 24] = [
    (libc::SOL_SOCKET, libc::SO_REUSEADDR),
    (libc::SOL_SOCKET, libc::SO_REUSEPORT),
    (libc::SOL_SOCKET, libc::SO_KEEPALIVE),
    (libc::SOL_SOCKET, libc::SO_BROADCAST),
    (libc::SOL_SOCKET, libc::SO_OOBINLINE),
    (libc::SOL_SOCKET, libc::SO_LINGER),
    (libc::SOL_SOCKET, libc::SO_RCVTIMEO),
    (libc::SOL_SOCKET, libc::SO_SNDTIMEO),
    (libc::SOL_SOCKET, libc::SO_PRIORITY),
    (libc::SOL_SOCKET, libc::SO_TIMESTAMP),
    (libc::IPPROTO_TCP, libc::TCP_NODELAY),
    (libc::IPPROTO_TCP, libc::TCP_KEEPIDLE),
    (libc::IPPROTO_TCP, libc::TCP_KEEPINTVL),
    (libc::IPPROTO_TCP, libc::TCP_KEEPCNT),
    (libc::IPPROTO_TCP, libc::TCP_USER_TIMEOUT),
    (libc::IPPROTO_IP, libc::IP_TOS),
    (libc::IPPROTO_IP, libc::IP_TTL),
    (libc::IPPROTO_IP, libc::IP_RECVERR),
    (libc::IPPROTO_IP, libc::IP_PKTINFO),
    (libc::IPPROTO_IPV6, libc::IPV6_V6ONLY),
    (libc::IPPROTO_IPV6, libc::IPV6_TCLASS),
    (libc::IPPROTO_IPV6, libc::IPV6_RECVERR),
    (libc::IPPROTO_IPV6, libc::IPV6_RECVPKTINFO),
    (libc::IPPROTO_IPV6, libc::IPV6_UNICAST_HOPS),
];

/// Gives `new` what the app set on `old`: its options ([`OPTIONS`], those the family has)
/// and non-blocking mode.
fn carry_over(old: &OwnedFd, new: &OwnedFd) -> Result<(), i32> {
    for (level, name) in OPTIONS {
        let mut value = [0u8; 16];
        let mut len = value.len() as libc::socklen_t;
        // SAFETY: getsockopt(2)/setsockopt(2) with a buffer and its length.
        unsafe {
            if libc::getsockopt(
                old.as_raw_fd(),
                level,
                name,
                value.as_mut_ptr().cast(),
                &mut len,
            ) == 0
            {
                libc::setsockopt(new.as_raw_fd(), level, name, value.as_ptr().cast(), len);
            }
        }
    }
    // SAFETY: fcntl(2) F_GETFL/F_SETFL on descriptors we hold.
    unsafe {
        let flags = libc::fcntl(old.as_raw_fd(), libc::F_GETFL);
        if flags >= 0 {
            libc::fcntl(new.as_raw_fd(), libc::F_SETFL, flags & libc::O_NONBLOCK);
        }
    }
    Ok(())
}

/// Binds `new` where `old` is bound (else the wildcard address with its port, the address
/// being another namespace's).
fn bind_like(old: &OwnedFd, new: &OwnedFd) -> Result<(), i32> {
    let bound = rustix::net::getsockname(old)
        .ok()
        .and_then(|a| SocketAddr::try_from(a).ok())
        .filter(|a| a.port() != 0 || !a.ip().is_unspecified());
    if let Some(address) = bound {
        let any = match address.ip() {
            IpAddr::V4(_) => IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            IpAddr::V6(_) => IpAddr::V6(Ipv6Addr::UNSPECIFIED),
        };
        rustix::net::bind(new, &address)
            .or_else(|_| rustix::net::bind(new, &SocketAddr::new(any, address.port())))
            .map_err(|e| e.raw_os_error())?;
    }
    Ok(())
}

/// The app's descriptor a notification names, for replacing it.
pub(super) struct Target<'a> {
    pub listener: &'a OwnedFd,
    pub req: &'a libc::seccomp_notif,
    pub fd: RawFd,
}

impl Target<'_> {
    /// Puts `new` at the app's descriptor in place of `old` (`EBADF` when the app closed or
    /// replaced it meanwhile), close-on-exec as it was; `new`, to connect.
    pub(super) fn replace(&self, old: &OwnedFd, new: OwnedFd) -> Result<OwnedFd, i32> {
        let now = seccomp::their_fd(self.listener, self.req, self.fd)?;
        if !same_socket(&now, old) {
            return Err(libc::EBADF);
        }
        let cloexec = fs::read_to_string(format!("/proc/{}/fdinfo/{}", self.req.pid, self.fd))
            .ok()
            .and_then(|info| {
                let flags = info.lines().find_map(|l| l.strip_prefix("flags:"))?;
                u32::from_str_radix(flags.trim(), 8).ok()
            })
            .is_some_and(|f| f & libc::O_CLOEXEC as u32 != 0);
        seccomp::add_fd(self.listener, self.req.id, &new, cloexec, Some(self.fd))?;
        Ok(new)
    }
}

/// Whether two descriptors name the same socket.
fn same_socket(a: &OwnedFd, b: &OwnedFd) -> bool {
    let cookie = |fd| seccomp::sockopt_u64(fd, libc::SO_COOKIE);
    cookie(a).is_some() && cookie(a) == cookie(b)
}
