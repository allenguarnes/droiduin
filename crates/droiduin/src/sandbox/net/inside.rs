//! Sockets in the app's own network namespace, for the DNS resolver ([`super::dns`]): its
//! sockets and the app's sockets that reach it live there, where `127.0.0.53` port 53 is the
//! resolver's alone (on the host it would need privileges, and the app's resolver checks
//! that answers come from the address and port it asked).
//!
//! The broker stays in the host's namespace and can't enter the app's and come back (that
//! needs the host's administrator), so a helper does: PID 1 forks it right after entering
//! the namespace ([`spawn`]), and it makes an IPv4/IPv6 TCP or UDP socket for each request
//! and passes it back ([`Inside::socket`]). The helper holds nothing but its end of the
//! socket pair: no capabilities, no other descriptors, `no_new_privs`, and a seccomp filter
//! that leaves it its few syscalls (`super::seccomp::install_helper`); it is killed with
//! PID 1 and ends when the broker closes its end. It is a process of the app's PID
//! namespace, which the app's processes may see (and stop, losing only their DNS).
//!
//! Specs: network_namespaces(7), unix(7) (`SCM_RIGHTS`).

use std::{
    io,
    os::fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd},
    time::Duration,
};

/// How long the broker waits for a socket.
const ANSWER_TIMEOUT: Duration = Duration::from_secs(1);

/// PID 1, in the app's namespace: forks the helper; the broker's end of its socket pair.
pub(super) fn spawn() -> io::Result<OwnedFd> {
    let (broker, helper) = super::seqpacket()?;
    // SAFETY: fork(2) in PID 1, which is single-threaded.
    match unsafe { libc::fork() } {
        -1 => Err(io::Error::last_os_error()),
        0 => {
            drop(broker);
            serve(helper)
        }
        _ => Ok(broker),
    }
}

/// The helper: answers requests on `conn` until it closes.
fn serve(conn: OwnedFd) -> ! {
    // Only `conn` (as descriptor 3) and the standard ones stay open.
    // SAFETY: dup2(2) and close_range(2) on descriptors of this process; prctl(2) with
    // integer arguments.
    let conn = unsafe {
        if conn.as_raw_fd() != 3 {
            libc::dup2(conn.as_raw_fd(), 3);
        }
        std::mem::forget(conn);
        libc::syscall(libc::SYS_close_range, 4u32, u32::MAX, 0u32);
        libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL);
        libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
        OwnedFd::from_raw_fd(3)
    };
    let confined =
        super::super::enter::drop_capabilities().and_then(|()| match super::seccomp::ARCH {
            Some(_) => super::seccomp::install_helper(),
            None => Ok(()),
        });
    if let Err(e) = confined {
        eprintln!("E/droiduin: DNS socket helper: {e}");
        std::process::exit(1);
    }
    loop {
        let msg = match super::receive(&conn) {
            Ok((msg, _)) if !msg.is_empty() => msg,
            _ => std::process::exit(0),
        };
        let reply = match request(&msg) {
            Some((domain, kind)) => super::socket(domain, kind, 0),
            None => Err(io::Error::from_raw_os_error(libc::EINVAL)),
        };
        let sent = match &reply {
            Ok(socket) => super::send(&conn, b"ok", &[socket.as_fd()]),
            Err(e) => super::send(
                &conn,
                &e.raw_os_error().unwrap_or(libc::EIO).to_ne_bytes(),
                &[],
            ),
        };
        if sent.is_err() {
            std::process::exit(0);
        }
    }
}

/// A request: the domain and type (with `SOCK_NONBLOCK` at most), IPv4/IPv6 TCP or UDP
/// only.
fn request(msg: &[u8]) -> Option<(i32, i32)> {
    let domain = i32::from_ne_bytes(msg.get(0..4)?.try_into().ok()?);
    let kind = i32::from_ne_bytes(msg.get(4..8)?.try_into().ok()?);
    let base = kind & !(libc::SOCK_NONBLOCK | libc::SOCK_CLOEXEC);
    let ok = matches!(domain, libc::AF_INET | libc::AF_INET6)
        && matches!(base, libc::SOCK_STREAM | libc::SOCK_DGRAM);
    ok.then_some((domain, kind & !libc::SOCK_CLOEXEC))
}

/// The broker's way into the app's namespace.
pub(super) struct Inside {
    conn: OwnedFd,
    /// The namespace's cookie.
    ns: u64,
}

impl Inside {
    /// The helper's connection `conn`, for the namespace `probe` (a socket of it) is in.
    pub(super) fn new(conn: OwnedFd, probe: &OwnedFd) -> io::Result<Inside> {
        let ns = super::relocate::namespace(probe)
            .ok_or_else(|| io::Error::other("no namespace cookie (Linux < 5.14)"))?;
        rustix::net::sockopt::set_socket_timeout(
            &conn,
            rustix::net::sockopt::Timeout::Recv,
            Some(ANSWER_TIMEOUT),
        )?;
        Ok(Inside { conn, ns })
    }

    /// A new socket in the app's namespace (`kind` may hold `SOCK_NONBLOCK`; the broker's
    /// copy is close-on-exec).
    pub(super) fn socket(&self, domain: i32, kind: i32) -> Result<OwnedFd, i32> {
        let mut msg = domain.to_ne_bytes().to_vec();
        msg.extend(kind.to_ne_bytes());
        super::send(&self.conn, &msg, &[]).map_err(|_| libc::ENETDOWN)?;
        let (reply, mut fds) = super::receive(&self.conn).map_err(|_| libc::ENETDOWN)?;
        match (reply.as_slice(), fds.pop()) {
            (b"ok", Some(fd)) => Ok(fd),
            (errno, _) => Err(errno
                .try_into()
                .map(i32::from_ne_bytes)
                .unwrap_or(libc::ENETDOWN)),
        }
    }

    /// Whether `socket` lives in the app's namespace.
    pub(super) fn holds(&self, socket: &OwnedFd) -> bool {
        super::relocate::namespace(socket) == Some(self.ns)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn requests() {
        let msg = |d: i32, k: i32| [d.to_ne_bytes(), k.to_ne_bytes()].concat();
        let udp = libc::SOCK_DGRAM | libc::SOCK_NONBLOCK;
        assert_eq!(
            request(&msg(libc::AF_INET, udp)),
            Some((libc::AF_INET, udp))
        );
        assert_eq!(
            request(&msg(libc::AF_INET6, libc::SOCK_STREAM | libc::SOCK_CLOEXEC)),
            Some((libc::AF_INET6, libc::SOCK_STREAM))
        );
        assert_eq!(request(&msg(libc::AF_UNIX, libc::SOCK_STREAM)), None);
        assert_eq!(request(&msg(libc::AF_INET, libc::SOCK_RAW)), None);
        assert_eq!(request(&[0; 4]), None);
    }
}
