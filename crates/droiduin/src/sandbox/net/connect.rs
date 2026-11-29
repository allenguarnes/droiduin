//! `connect()` of an app process, made by the broker ([`super::seccomp`]).
//!
//! The broker takes the app's socket (`pidfd_getfd`: the same socket) and a copy of the
//! address, decides on that copy and connects the socket itself, so what it checked is what
//! connects: letting the kernel run the app's call instead (`SECCOMP_USER_NOTIF_FLAG_CONTINUE`)
//! would let another thread of the app swap the address or the descriptor in between.
//! - IPv4/IPv6: a destination of the host's own ([`super::host_local`]) is refused with
//!   `ECONNREFUSED` (as if nothing listened) unless it is the host's DNS or (TCP) servers of
//!   sandboxed apps; the cloud metadata service with `ENETUNREACH`; anything else connects.
//!   While a VPN covers the app, the socket first moves to the network namespace the
//!   destination's path takes ([`super::vpn`]), or the call fails with `ENETUNREACH` when
//!   the VPN blocks it. On a blocking socket the connection is started non-blocking (the
//!   broker serves every process of the app) and the answer waits for it ([`Pending`]), up
//!   to the socket's send timeout as the kernel's would.
//! - `AF_UNIX` with a path: the path is resolved as the app sees it (its root or working
//!   directory, symlinks kept inside: `openat2` with `RESOLVE_IN_ROOT`) to the socket file,
//!   which the broker then connects to through its descriptor (`/proc/self/fd/<n>`); a path
//!   through one of the app's own descriptors (`/proc/self/fd/<n>/<name>`) is resolved
//!   beneath that descriptor. systemd-resolved's socket ([`RESOLVED`]) is refused with
//!   `ENOENT` while a VPN with DNS servers covers the app: nss-resolve then gives way to the
//!   resolv.conf naming the VPN's servers.
//!   Abstract and unnamed addresses, and other families (netlink), are the socket's own
//!   namespace's, so they connect as given. The server sees the broker as the connecting
//!   process (`SO_PEERCRED`'s pid), of the same user.
//!
//! Specs: connect(2), unix(7), openat2(2), seccomp_unotify(2).

use std::{
    ffi::CString,
    net::IpAddr,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
    time::{Duration, Instant},
};

use super::{
    host_local::{self, HostLocal, Listeners},
    seccomp::{self, Context, Memory, Outcome},
    vpn::Target,
};

/// systemd-resolved's resolver socket, as the view shows it.
const RESOLVED: &[u8] = b"/run/systemd/resolve/io.systemd.Resolve";

/// What a `connect()` notification gets: its answer now, or once the connection is made.
pub(super) enum Step {
    Done(Outcome),
    Wait(Pending),
}

/// A connection the broker started for a blocking `connect()`, answered when the socket is
/// writable (made or failed) or at its send timeout.
pub(super) struct Pending {
    listener: OwnedFd,
    id: u64,
    socket: OwnedFd,
    deadline: Option<Instant>,
}

impl Pending {
    /// The socket to poll for `POLLOUT`.
    pub(super) fn socket(&self) -> &OwnedFd {
        &self.socket
    }

    pub(super) fn deadline(&self) -> Option<Instant> {
        self.deadline
    }

    /// Answers with how the connection went (the socket is writable).
    pub(super) fn finish(self) {
        let result = match seccomp::sockopt(&self.socket, libc::SOL_SOCKET, libc::SO_ERROR) {
            Some(0) => Ok(Some(0)),
            Some(e) => Err(e),
            None => Err(libc::EBADF),
        };
        seccomp::respond(&self.listener, self.id, result);
    }

    /// Answers at the send timeout: still in progress, as the kernel says then.
    pub(super) fn expire(self) {
        seccomp::respond(&self.listener, self.id, Err(libc::EINPROGRESS));
    }

    /// Whether the waiting thread still waits (not interrupted, alive).
    pub(super) fn waiting(&self) -> bool {
        seccomp::valid(&self.listener, self.id)
    }
}

/// The longest address the kernel takes (`struct sockaddr_storage`).
const MAX_ADDRESS: usize = 128;

/// `connect(fd, addr, len)` of the notification `req` (see the module docs).
pub(super) fn connect(listener: &OwnedFd, req: &libc::seccomp_notif, cx: &Context) -> Step {
    let vpn_dns = cx
        .tunnel
        .and_then(|t| t.active())
        .is_some_and(|v| !v.dns.is_empty());
    match prepare(listener, req, cx.local, cx.listeners, vpn_dns) {
        Ok(Prepared::Inet(socket, address)) => match route(listener, req, cx, socket, &address) {
            Ok(socket) => start(listener, req.id, socket, &address),
            Err(errno) => Step::Done(Err(errno)),
        },
        // `_file` keeps a resolved Unix socket file open for the call.
        Ok(Prepared::Other(socket, address, _file)) => Step::Done(plain(&socket, &address)),
        Err(errno) => Step::Done(Err(errno)),
    }
}

enum Prepared {
    /// An IPv4/IPv6 socket and an address it may connect to.
    Inet(OwnedFd, Vec<u8>),
    /// Another socket, the address to connect it to (a Unix path rewritten) and the socket
    /// file the rewritten one names.
    Other(OwnedFd, Vec<u8>, Option<OwnedFd>),
}

/// The checked socket and address; `vpn_dns`: a VPN's DNS servers resolve for the app.
fn prepare(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    local: &HostLocal,
    listeners: &Listeners,
    vpn_dns: bool,
) -> Result<Prepared, i32> {
    let [fd, at, len, ..] = req.data.args;
    let len = len as u32 as usize;
    if len > MAX_ADDRESS {
        return Err(libc::EINVAL);
    }
    let socket = seccomp::their_fd(listener, req, fd as RawFd)?;
    let Some(domain) = seccomp::domain(&socket) else {
        return Err(libc::ENOTSOCK);
    };
    let mut address = vec![0u8; len];
    let memory = Memory {
        pid: req.pid as libc::pid_t,
    };
    memory.read(at, &mut address)?;
    // What was read is the notifying thread's only if it still waits.
    if !seccomp::valid(listener, req.id) {
        return Err(libc::ESRCH);
    }
    match domain {
        libc::AF_INET | libc::AF_INET6 => {
            let kind = seccomp::sockopt(&socket, libc::SOL_SOCKET, libc::SO_TYPE).unwrap_or(0);
            check(&address, kind == libc::SOCK_STREAM, local, listeners)?;
            Ok(Prepared::Inet(socket, address))
        }
        libc::AF_UNIX => {
            let Some(path) = unix_path(&address) else {
                return Ok(Prepared::Other(socket, address, None));
            };
            if vpn_dns && path == RESOLVED {
                return Err(libc::ENOENT);
            }
            let (address, file) = resolve(listener, req, &path)?;
            Ok(Prepared::Other(socket, address, Some(file)))
        }
        _ => Ok(Prepared::Other(socket, address, None)),
    }
}

/// Whether an IPv4/IPv6 socket may connect to `address` (a `sockaddr_in`/`sockaddr_in6`;
/// other families and short ones are the kernel's to refuse).
fn check(
    address: &[u8],
    stream: bool,
    local: &HostLocal,
    listeners: &Listeners,
) -> Result<(), i32> {
    let Some((ip, port)) = inet_address(address) else {
        return Ok(());
    };
    let ip = host_local::canonical(ip);
    if host_local::metadata(ip) {
        return Err(libc::ENETUNREACH);
    }
    let reachable = !local.is_local(ip)
        || local.is_dns(ip, port)
        || (stream && host_local::reaches_apps(ip, port, listeners));
    match reachable {
        true => Ok(()),
        false => Err(libc::ECONNREFUSED),
    }
}

/// The socket to connect to `address` while a VPN may cover the app (see the module docs).
fn route(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    cx: &Context,
    socket: OwnedFd,
    address: &[u8],
) -> Result<OwnedFd, i32> {
    let (Some(tunnel), Some((ip, _))) = (cx.tunnel, inet_address(address)) else {
        return Ok(socket);
    };
    let ip = host_local::canonical(ip);
    let fd = req.data.args[0] as RawFd;
    let target = Target { listener, req, fd };
    tunnel.route(&target, socket, ip, cx.local.is_local(ip))
}

/// The IP address and port of a `sockaddr_in`/`sockaddr_in6`.
fn inet_address(address: &[u8]) -> Option<(IpAddr, u16)> {
    let family = u16::from_ne_bytes(address.get(..2)?.try_into().ok()?);
    let port = u16::from_be_bytes(address.get(2..4)?.try_into().ok()?);
    let ip = match family as libc::c_int {
        libc::AF_INET => IpAddr::V4(<[u8; 4]>::try_from(address.get(4..8)?).ok()?.into()),
        libc::AF_INET6 if address.len() >= 24 => {
            IpAddr::V6(<[u8; 16]>::try_from(address.get(8..24)?).ok()?.into())
        }
        _ => return None,
    };
    Some((ip, port))
}

/// Connects IPv4/IPv6 `socket` to `address`: non-blocking whatever the app set, and on a
/// blocking socket the answer waits ([`Pending`]).
fn start(listener: &OwnedFd, id: u64, socket: OwnedFd, address: &[u8]) -> Step {
    // SAFETY: fcntl(2) F_GETFL on a descriptor we own.
    let flags = unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_GETFL) };
    let blocking = flags >= 0 && flags & libc::O_NONBLOCK == 0;
    if blocking {
        // SAFETY: fcntl(2) F_SETFL with the flags just read and O_NONBLOCK.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags | libc::O_NONBLOCK) };
    }
    let result = plain(&socket, address);
    if blocking {
        // SAFETY: fcntl(2) F_SETFL restoring the app's flags.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags) };
    }
    match result {
        Err(libc::EINPROGRESS | libc::EALREADY) if blocking => {
            let Ok(listener) = listener.try_clone() else {
                return Step::Done(Err(libc::ENOMEM));
            };
            Step::Wait(Pending {
                listener,
                id,
                deadline: send_timeout(&socket).map(|t| Instant::now() + t),
                socket,
            })
        }
        r => Step::Done(r),
    }
}

/// The socket's `SO_SNDTIMEO` (`None` for none), which bounds a blocking connect.
fn send_timeout(socket: &OwnedFd) -> Option<Duration> {
    let mut tv = libc::timeval {
        tv_sec: 0,
        tv_usec: 0,
    };
    let mut len = size_of::<libc::timeval>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into a timeval of the given size.
    let r = unsafe {
        libc::getsockopt(
            socket.as_raw_fd(),
            libc::SOL_SOCKET,
            libc::SO_SNDTIMEO,
            (&raw mut tv).cast(),
            &mut len,
        )
    };
    let t = Duration::new(tv.tv_sec.max(0) as u64, tv.tv_usec.max(0) as u32 * 1000);
    (r == 0 && !t.is_zero()).then_some(t)
}

/// connect(2) of `socket` to `address` here.
fn plain(socket: &OwnedFd, address: &[u8]) -> Outcome {
    // SAFETY: connect(2) with a buffer of the given length.
    let r = unsafe {
        libc::connect(
            socket.as_raw_fd(),
            address.as_ptr().cast(),
            address.len() as libc::socklen_t,
        )
    };
    match r {
        0 => Ok(Some(0)),
        _ => Err(seccomp::errno()),
    }
}

/// A `sockaddr_un`'s path (`None`: abstract or unnamed).
fn unix_path(address: &[u8]) -> Option<Vec<u8>> {
    let path = address.get(2..)?;
    let end = path.iter().position(|&b| b == 0).unwrap_or(path.len());
    (end > 0).then(|| path[..end].to_vec())
}

/// The socket file at `path` as process `pid` sees it, and a `sockaddr_un` naming it
/// through that descriptor.
fn resolve(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    path: &[u8],
) -> Result<(Vec<u8>, OwnedFd), i32> {
    let file = match own_fd(path) {
        // One of the process's own descriptors (a directory, or the socket file itself),
        // then what lies beneath it.
        Some((fd, rest)) => {
            let theirs = seccomp::their_fd(listener, req, fd)?;
            match rest.is_empty() {
                true => theirs,
                false => open_path(
                    theirs.as_raw_fd(),
                    rest,
                    0,
                    libc::RESOLVE_BENEATH | libc::RESOLVE_NO_MAGICLINKS,
                )?,
            }
        }
        None => {
            let base = match path.first() {
                Some(b'/') => "root",
                _ => "cwd",
            };
            let dir = open_path(
                libc::AT_FDCWD,
                format!("/proc/{}/{base}", req.pid).as_bytes(),
                libc::O_DIRECTORY,
                0,
            )?;
            // The pid's root, opened while the notification (so that process) is there.
            if !seccomp::valid(listener, req.id) {
                return Err(libc::ESRCH);
            }
            open_path(
                dir.as_raw_fd(),
                path,
                0,
                libc::RESOLVE_IN_ROOT | libc::RESOLVE_NO_MAGICLINKS,
            )?
        }
    };
    // SAFETY: fstat(2) into a zeroed stat.
    let mut st: libc::stat = unsafe { std::mem::zeroed() };
    if unsafe { libc::fstat(file.as_raw_fd(), &mut st) } != 0 {
        return Err(seccomp::errno());
    }
    if st.st_mode & libc::S_IFMT != libc::S_IFSOCK {
        return Err(libc::ECONNREFUSED);
    }
    let name = format!("/proc/self/fd/{}", file.as_raw_fd());
    let mut address = (libc::AF_UNIX as u16).to_ne_bytes().to_vec();
    address.extend_from_slice(name.as_bytes());
    address.push(0);
    Ok((address, file))
}

/// A path through one of the process's own descriptors (`/proc/self/fd/<n>[/rest]`, also
/// `thread-self` and `/dev/fd`), which the broker can't follow as the app does (it is no
/// process of the app's `/proc`): the descriptor and the rest.
fn own_fd(path: &[u8]) -> Option<(RawFd, &[u8])> {
    let after = [
        &b"/proc/self/fd/"[..],
        b"/proc/thread-self/fd/",
        b"/dev/fd/",
    ]
    .iter()
    .find_map(|p| path.strip_prefix(*p))?;
    let end = after.iter().position(|&b| b == b'/').unwrap_or(after.len());
    let fd = std::str::from_utf8(&after[..end]).ok()?.parse().ok()?;
    let rest = after[end..].strip_prefix(b"/").unwrap_or(&after[end..]);
    Some((fd, rest))
}

/// openat2(2) of `path` under `dir` as an `O_PATH` descriptor.
fn open_path(dir: RawFd, path: &[u8], flags: libc::c_int, resolve: u64) -> Result<OwnedFd, i32> {
    let path = CString::new(path).map_err(|_| libc::EINVAL)?;
    // SAFETY: open_how is plain data; all-zero is valid.
    let mut how: libc::open_how = unsafe { std::mem::zeroed() };
    how.flags = (libc::O_PATH | libc::O_CLOEXEC | flags) as u64;
    how.resolve = resolve;
    // SAFETY: openat2(2) with a NUL-terminated path and an open_how of the given size.
    let fd = unsafe {
        libc::syscall(
            libc::SYS_openat2,
            dir,
            path.as_ptr(),
            &how,
            size_of::<libc::open_how>(),
        )
    };
    if fd < 0 {
        return Err(seccomp::errno());
    }
    // SAFETY: a new descriptor nothing else owns.
    Ok(unsafe { OwnedFd::from_raw_fd(fd as RawFd) })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sockaddr(ip: &str, port: u16) -> Vec<u8> {
        let ip: IpAddr = ip.parse().unwrap();
        let mut a = Vec::new();
        match ip {
            IpAddr::V4(v4) => {
                a.extend((libc::AF_INET as u16).to_ne_bytes());
                a.extend(port.to_be_bytes());
                a.extend(v4.octets());
                a.extend([0; 8]);
            }
            IpAddr::V6(v6) => {
                a.extend((libc::AF_INET6 as u16).to_ne_bytes());
                a.extend(port.to_be_bytes());
                a.extend([0; 4]);
                a.extend(v6.octets());
                a.extend([0; 4]);
            }
        }
        a
    }

    #[test]
    fn destinations() {
        let local = HostLocal::read();
        let dir = std::env::temp_dir().join(format!("droiduin-connect-{}", std::process::id()));
        let listeners = Listeners::new(dir);
        let check = |ip: &str, port, stream| check(&sockaddr(ip, port), stream, &local, &listeners);
        for ip in [
            "127.0.0.1",
            "127.0.0.53",
            "0.0.0.0",
            "::1",
            "::",
            "::ffff:127.0.0.1",
        ] {
            assert_eq!(check(ip, 631, true), Err(libc::ECONNREFUSED), "{ip}");
            assert_eq!(check(ip, 5353, false), Err(libc::ECONNREFUSED), "{ip}");
        }
        assert_eq!(check("169.254.169.254", 80, true), Err(libc::ENETUNREACH));
        assert_eq!(
            check("::ffff:169.254.169.254", 80, true),
            Err(libc::ENETUNREACH)
        );
        for ip in ["93.184.216.34", "192.0.2.7", "2001:db8::7", "169.254.1.1"] {
            assert_eq!(check(ip, 443, true), Ok(()), "{ip}");
        }
        // AF_UNSPEC (disconnecting a UDP socket) and short addresses: the kernel's call.
        assert_eq!(super::check(&[0, 0], false, &local, &listeners), Ok(()));
    }

    #[test]
    fn unix_paths() {
        let mut a = (libc::AF_UNIX as u16).to_ne_bytes().to_vec();
        a.extend(b"/run/x\0junk");
        assert_eq!(unix_path(&a).as_deref(), Some(&b"/run/x"[..]));
        let abstract_ = [1, 0, 0, b'a'];
        assert_eq!(unix_path(&abstract_), None);
        assert_eq!(unix_path(&[1, 0]), None);
        assert_eq!(
            own_fd(b"/proc/self/fd/12/a/b.sock"),
            Some((12, &b"a/b.sock"[..]))
        );
        assert_eq!(own_fd(b"/dev/fd/3"), Some((3, &b""[..])));
        assert_eq!(own_fd(b"/proc/thread-self/fd/7/x"), Some((7, &b"x"[..])));
        assert_eq!(own_fd(b"/proc/self/fdx/1"), None);
        assert_eq!(own_fd(b"/data/sock"), None);
    }
}
