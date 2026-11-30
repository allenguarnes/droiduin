//! `bind()` of an app process, made by the broker ([`super::seccomp`]) for IPv4/IPv6
//! sockets: on the host's namespace, a UDP socket with `SO_REUSEADDR` may share a port
//! another socket holds, and the later one bound to the more specific address takes its
//! unicast datagrams. So a bind of such a socket to a specific address and a port a UDP
//! socket already holds there (or on a wildcard address) fails with `EADDRINUSE`, as without
//! `SO_REUSEADDR`: an app can't take a share of a host service's traffic (a DNS server, a
//! development server on the host's loopback). A wildcard or multicast address stays
//! shareable, as multicast and broadcast receivers (mDNS, SSDP) share their port by design:
//! there the earlier-bound host service and the app each get the datagrams for its own
//! group, and unicast goes to whichever bound last, as between apps and system services on
//! Android. `SO_REUSEPORT`, which would share a TCP listener too, the filter refuses.
//!
//! The broker binds the app's socket itself, on its copy of the address. Other families
//! (a Unix path, which the kernel resolves in the app's own view) bind as the app asked:
//! under Landlock ([`super::landlock`]) the kernel refuses the app's own TCP/UDP `bind()`,
//! so a socket swapped in meanwhile fails with `EACCES`.
//!
//! Specs: bind(2), socket(7) (`SO_REUSEADDR`), udp(7).

use std::{net::IpAddr, os::fd::AsRawFd as _, os::fd::OwnedFd, os::fd::RawFd};

use settings::firewall::Transport;

use super::{
    connect::MAX_ADDRESS,
    destination::{self, inet_address},
    host_local,
    seccomp::{self, Memory, Outcome},
};

/// `bind(fd, addr, len)` of the notification `req` (see the module docs).
pub(super) fn bind(listener: &OwnedFd, req: &libc::seccomp_notif) -> Outcome {
    let [fd, at, len, ..] = req.data.args;
    let socket = seccomp::their_fd(listener, req, fd as RawFd)?;
    if !matches!(
        seccomp::domain(&socket),
        Some(libc::AF_INET | libc::AF_INET6)
    ) {
        return Ok(None);
    }
    let len = len as u32 as usize;
    if len > MAX_ADDRESS {
        return Err(libc::EINVAL);
    }
    let mut address = vec![0u8; len];
    let memory = Memory {
        pid: req.pid as libc::pid_t,
    };
    memory.read(at, &mut address)?;
    if !seccomp::valid(listener, req.id) {
        return Err(libc::ESRCH);
    }
    if shares_a_held_port(&socket, &address) {
        return Err(libc::EADDRINUSE);
    }
    // SAFETY: bind(2) with a buffer of the given length.
    let r = unsafe {
        libc::bind(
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

/// Whether binding `socket` to `address` would share a UDP port another socket holds (see
/// the module docs).
fn shares_a_held_port(socket: &OwnedFd, address: &[u8]) -> bool {
    let Some((ip, port)) = inet_address(address) else {
        return false;
    };
    let ip = host_local::canonical(ip);
    let reuse = seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_REUSEADDR) == Some(1);
    let shared = |ip: IpAddr| ip.is_unspecified() || ip.is_multicast();
    if !reuse || port == 0 || shared(ip) || destination::transport(socket) != Some(Transport::Udp) {
        return false;
    }
    host_local::udp_taken(ip, port).unwrap_or_else(|e| {
        eprintln!("W/droiduin: bound sockets not read: {e}");
        true
    })
}
