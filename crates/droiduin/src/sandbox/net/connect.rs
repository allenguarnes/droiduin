//! `connect()` of an app process, made by the broker ([`super::seccomp`]).
//!
//! The broker takes the app's socket (`pidfd_getfd`: the same socket) and a copy of the
//! address, decides on that copy and connects the socket itself, so what it checked is what
//! connects: letting the kernel run the app's call instead (`SECCOMP_USER_NOTIF_FLAG_CONTINUE`)
//! would let another thread of the app swap the address or the descriptor in between.
//! - IPv4/IPv6: a connection to Droiduin's DNS resolver goes to it in the app's namespace
//!   ([`super::dns`]); any other destination is checked ([`super::destination`]: the
//!   metadata service, the user's block rules, the host's own services). While a VPN
//!   covers the app, the socket then moves to the network namespace the destination's path
//!   takes ([`super::vpn`]), or the call fails with `ENETUNREACH` when the VPN blocks it. A
//!   TCP connection that leaves through the host's network goes through the user's SOCKS
//!   proxy when one is set ([`super::socks`]); a UDP or ping socket's connection then fails
//!   with `ENETUNREACH` while the user blocks what the proxy can't carry ([`unproxied`]). On a blocking socket the connection is started non-blocking (the broker serves every
//!   process of the app) and the answer waits for it ([`Pending`]), up to the socket's send
//!   timeout as the kernel's would.
//! - `AF_UNIX` with a path: the path is resolved as the app sees it (its root or working
//!   directory, symlinks kept inside: `openat2` with `RESOLVE_IN_ROOT`) to the socket file,
//!   which the broker then connects to through its descriptor (`/proc/self/fd/<n>`); a path
//!   through one of the app's own descriptors (`/proc/self/fd/<n>/<name>`) is resolved
//!   beneath that descriptor. systemd-resolved's socket ([`RESOLVED`]) is refused with
//!   `ENOENT` while Droiduin's resolver serves the app, or a VPN with DNS servers covers it:
//!   nss-resolve then gives way to the resolv.conf naming them.
//!   Abstract and unnamed addresses, and other families (netlink), are the socket's own
//!   namespace's, so they connect as given. The server sees the broker as the connecting
//!   process (`SO_PEERCRED`'s pid), of the same user. The connection is made non-blocking:
//!   on a blocking socket, a server whose backlog is full has the answer wait, retried, up
//!   to the socket's send timeout (`EAGAIN` then, as the kernel's).
//!
//! Specs: connect(2), unix(7), openat2(2), seccomp_unotify(2).

use std::{
    ffi::CString,
    net::SocketAddr,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
    os::unix::{ffi::OsStrExt as _, fs::MetadataExt as _},
};

use settings::{firewall::Transport, netlog::Via};

use super::{
    activity::Destination,
    destination::{self, inet_address},
    host_local,
    pending::{Pending, Step},
    relocate::{self, Target},
    seccomp::{self, Context, Memory, Outcome},
    socks::{self, Proxy},
};

/// systemd-resolved's resolver socket, on the host (the view shows it at the same path).
const RESOLVED: &[u8] = b"/run/systemd/resolve/io.systemd.Resolve";

/// The longest address the kernel takes (`struct sockaddr_storage`).
pub(super) const MAX_ADDRESS: usize = 128;

/// `connect(fd, addr, len)` of the notification `req` (see the module docs).
pub(super) fn connect(listener: &OwnedFd, req: &libc::seccomp_notif, cx: &Context) -> Step {
    let [fd, at, len, ..] = req.data.args;
    match prepare(
        listener,
        req,
        fd as RawFd,
        at,
        len,
        refuse_resolved(cx),
        true,
    ) {
        Ok(Prepared::Inet(socket, address, transport)) => {
            let target = Target {
                listener,
                req,
                fd: fd as RawFd,
            };
            let (socket, ours) = match to_resolver(&target, cx, socket, &address) {
                Ok(moved) => moved,
                Err(errno) => return Step::Done(Err(errno)),
            };
            if ours {
                // Logged as the query it carries (`super::dns`).
                return start(listener, req.id, socket, &address);
            }
            if let Err(errno) = cx.policy().check(&address, transport) {
                cx.activity.refused(&address, transport, cx.blocked, errno);
                return Step::Done(Err(errno));
            }
            let socket = match route(&target, cx, socket, &address) {
                Ok(socket) => socket,
                Err(errno) => {
                    let to = cx.activity.destination(&address, transport, Via::Vpn);
                    cx.activity.outcome(to, &Err(errno), cx.internet);
                    return Step::Done(Err(errno));
                }
            };
            if transport != Some(Transport::Tcp) && unproxied(cx, &socket, &address) {
                let to = cx.activity.destination(&address, transport, Via::Direct);
                cx.activity
                    .outcome(to, &Err(libc::ENETUNREACH), cx.internet);
                return Step::Done(Err(libc::ENETUNREACH));
            }
            let proxy = proxy_for(cx, &socket, &address, transport);
            let via = match (&proxy, cx.tunnel.is_some_and(|t| t.carries(&socket))) {
                (Some(_), _) => Via::Socks,
                (None, true) => Via::Vpn,
                (None, false) => Via::Direct,
            };
            let to = cx.activity.destination(&address, transport, via);
            let step = match proxy {
                Some((proxy, at)) => socks::connect(&target, socket, at, proxy),
                None => start(listener, req.id, socket, &address),
            };
            log_step(cx, to, step)
        }
        // `file` keeps a resolved Unix socket file open for the call.
        Ok(Prepared::Other(socket, address, file)) => {
            start_other(listener, req.id, socket, address, file)
        }
        Err(errno) => Step::Done(Err(errno)),
    }
}

/// `step` of a call to `to`, logged once its outcome is known: now, or when its socket is
/// ready ([`Pending`]).
pub(super) fn log_step(cx: &Context, to: Option<Destination>, step: Step) -> Step {
    match step {
        Step::Done(result) => {
            cx.activity.outcome(to, &result, cx.internet);
            Step::Done(result)
        }
        Step::Wait(pending) => Step::Wait(pending.logged(to, cx.internet)),
    }
}

/// Whether systemd-resolved's socket is refused: the app has Droiduin's resolver, or a
/// VPN with DNS servers covers it.
pub(super) fn refuse_resolved(cx: &Context) -> bool {
    cx.resolver.is_some()
        || cx
            .tunnel
            .and_then(|t| t.active())
            .is_some_and(|v| !v.dns.is_empty())
}

/// The app's `socket` moved where `address` needs it for Droiduin's resolver (see
/// `super::dns::Resolver::redirect`), and whether it goes to the resolver.
pub(super) fn to_resolver(
    target: &Target,
    cx: &Context,
    socket: OwnedFd,
    address: &[u8],
) -> Result<(OwnedFd, bool), i32> {
    match cx.resolver {
        Some(resolver) => resolver.redirect(target, socket, address),
        None => Ok((socket, false)),
    }
}

pub(super) enum Prepared {
    /// An IPv4/IPv6 socket, the address (not checked yet) and the socket's transport.
    Inet(OwnedFd, Vec<u8>, Option<Transport>),
    /// Another socket, the address to connect it to (a Unix path rewritten) and the socket
    /// file the rewritten one names.
    Other(OwnedFd, Vec<u8>, Option<OwnedFd>),
}

/// The app's socket `fd` and a copy of the address at `at` (`len` bytes) of notification
/// `req`, a Unix path resolved as the app sees it; `refuse_resolved`: systemd-resolved's
/// socket is refused ([`refuse_resolved`]); `connect`: for `connect()` (else a send), which
/// takes an IPv4/IPv6 address of other families ([`destination::family_check`]).
pub(super) fn prepare(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    fd: RawFd,
    at: u64,
    len: u64,
    refuse_resolved: bool,
    connect: bool,
) -> Result<Prepared, i32> {
    let len = len as u32 as usize;
    if len > MAX_ADDRESS {
        return Err(libc::EINVAL);
    }
    let socket = seccomp::their_fd(listener, req, fd)?;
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
            destination::family_check(domain, &address, connect)?;
            let transport = destination::transport(&socket);
            Ok(Prepared::Inet(socket, address, transport))
        }
        libc::AF_UNIX => {
            let Some(path) = unix_path(&address) else {
                return Ok(Prepared::Other(socket, address, None));
            };
            let (address, file) = resolve(listener, req, &path, refuse_resolved)?;
            Ok(Prepared::Other(socket, address, Some(file)))
        }
        _ => Ok(Prepared::Other(socket, address, None)),
    }
}

/// The socket to connect or send to `address` while a VPN may cover the app (see the module
/// docs).
pub(super) fn route(
    target: &Target,
    cx: &Context,
    socket: OwnedFd,
    address: &[u8],
) -> Result<OwnedFd, i32> {
    let (Some(tunnel), Some((ip, _))) = (cx.tunnel, inet_address(address)) else {
        return Ok(socket);
    };
    let ip = host_local::canonical(ip);
    tunnel.route(target, socket, ip, cx.local.is_local(ip))
}

/// Whether datagram `socket`'s traffic to `address` (connected or sent) is refused as the
/// SOCKS proxy can't carry it ("Block traffic the proxy can't carry", `settings::proxy`):
/// while that is on, but in a VPN's tunnel and to the host's DNS (an app without Droiduin's
/// resolver; the resolver's own traffic goes directly too). Refused with `ENETUNREACH`.
pub(super) fn unproxied(cx: &Context, socket: &OwnedFd, address: &[u8]) -> bool {
    if !cx.block_unproxied || cx.tunnel.is_some_and(|t| t.carries(socket)) {
        return false;
    }
    let Some((ip, port)) = inet_address(address) else {
        return false;
    };
    !(cx.resolver.is_none() && cx.local.is_dns(host_local::canonical(ip), port))
}

/// The SOCKS proxy `socket` (TCP, routed) reaches `address` through, and the destination:
/// one is set, and the connection leaves through the host's network, to none of its own
/// addresses (see [`super::socks`]).
fn proxy_for<'a>(
    cx: &Context<'a>,
    socket: &OwnedFd,
    address: &[u8],
    transport: Option<Transport>,
) -> Option<(&'a Proxy, SocketAddr)> {
    let proxy = cx.socks?;
    let (ip, port) = inet_address(address)?;
    let tunneled = cx.tunnel.is_some_and(|t| t.carries(socket));
    let direct = transport != Some(Transport::Tcp)
        || cx.local.is_local(host_local::canonical(ip))
        || tunneled
        || relocate::connected(socket);
    (!direct).then_some((proxy, SocketAddr::new(ip, port)))
}

/// Connects IPv4/IPv6 `socket` to `address`: non-blocking whatever the app set, and on a
/// blocking socket the answer waits ([`Pending`]).
fn start(listener: &OwnedFd, id: u64, socket: OwnedFd, address: &[u8]) -> Step {
    let (blocking, result) = without_blocking(&socket, address);
    match result {
        Err(libc::EINPROGRESS | libc::EALREADY) if blocking => {
            match Pending::connect(listener, id, socket) {
                Ok(p) => Step::Wait(p),
                Err(e) => Step::Done(Err(e)),
            }
        }
        r => Step::Done(r),
    }
}

/// Connects another socket (Unix, netlink) to `address`, non-blocking whatever the app set,
/// so a server's full backlog never holds up the broker: a blocking Unix socket's call then
/// waits for room, retried ([`Pending::unix_connect`]; a backlog's room can't be polled for).
fn start_other(
    listener: &OwnedFd,
    id: u64,
    socket: OwnedFd,
    address: Vec<u8>,
    file: Option<OwnedFd>,
) -> Step {
    let (blocking, result) = without_blocking(&socket, &address);
    match result {
        Err(libc::EAGAIN) if blocking && seccomp::domain(&socket) == Some(libc::AF_UNIX) => {
            match Pending::unix_connect(listener, id, socket, address, file) {
                Ok(p) => Step::Wait(p),
                Err(e) => Step::Done(Err(e)),
            }
        }
        r => Step::Done(r),
    }
}

/// connect(2) of `socket` to `address` with `O_NONBLOCK` for the call (its open file
/// description is the app's: its flags are restored after); whether the app's socket blocks.
pub(super) fn without_blocking(socket: &OwnedFd, address: &[u8]) -> (bool, Outcome) {
    // SAFETY: fcntl(2) F_GETFL on a descriptor we own.
    let flags = unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_GETFL) };
    let blocking = flags >= 0 && flags & libc::O_NONBLOCK == 0;
    if blocking {
        // SAFETY: fcntl(2) F_SETFL with the flags just read and O_NONBLOCK.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags | libc::O_NONBLOCK) };
    }
    let result = plain(socket, address);
    if blocking {
        // SAFETY: fcntl(2) F_SETFL restoring the app's flags.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags) };
    }
    (blocking, result)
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
/// through that descriptor; `ENOENT` for systemd-resolved's socket by any path (a symlink
/// too) when `refuse_resolved`.
fn resolve(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    path: &[u8],
    refuse_resolved: bool,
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
    if refuse_resolved
        && std::fs::metadata(std::ffi::OsStr::from_bytes(RESOLVED))
            .is_ok_and(|m| (m.dev(), m.ino()) == (st.st_dev, st.st_ino))
    {
        return Err(libc::ENOENT);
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
