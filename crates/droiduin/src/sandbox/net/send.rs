//! `sendto()` with an address of an app process, made by the broker ([`super::seccomp`]):
//! an unconnected UDP (or ping) socket reaches a destination this way without `connect()`,
//! so the destination is checked here as `connect()` checks it ([`super::destination`]:
//! the metadata service, the user's block rules, the host's own services), and a datagram
//! to Droiduin's DNS resolver goes to it ([`super::dns`]).
//!
//! As for `connect()`, the broker takes the app's socket (`pidfd_getfd`), copies the address
//! and the data, decides on its copy and sends itself, so what it checked is what is sent.
//! A Unix socket's path is resolved as the app sees it, as for `connect()`; other addresses
//! (netlink, abstract Unix) are the socket's own namespace's and go as given. A stream
//! socket's address is not checked: TCP ignores it (and without `MSG_FASTOPEN`, which the
//! filter refuses, never connects with it).
//!
//! The send runs non-blocking (`MSG_DONTWAIT`, and `MSG_NOSIGNAL`: the broker takes no
//! `SIGPIPE`); on a blocking socket, a send that would block waits for the socket to be
//! writable ([`Pending`]), and a stream socket's data goes in full, as the kernel's blocking
//! send does. At most [`MAX_DATA`] bytes are copied per call: a stream send of more sends
//! that much (a short count), a datagram of more fails with `EMSGSIZE`.
//!
//! `sendmsg()`/`sendmmsg()` keep their address in memory a filter can't read, and checking
//! them in the broker would put every send on Unix sockets (binder, Wayland, D-Bus) through
//! it: they run unchecked.
//!
//! Specs: send(2), udp(7), seccomp_unotify(2).

use std::os::fd::{AsRawFd as _, OwnedFd, RawFd};

use settings::{firewall::Transport, netlog::Via};

use super::{
    activity::Destination,
    connect::{self, Prepared},
    pending::{self, Pending, Step},
    relocate::Target,
    seccomp::{self, Context, Memory, Outcome},
};

/// The most data one call has the broker copy.
const MAX_DATA: usize = 1 << 20;

/// A send the broker makes, kept while it waits for its socket.
pub(super) struct Send {
    data: Vec<u8>,
    sent: usize,
    address: Vec<u8>,
    /// The app's flags.
    flags: i32,
    stream: bool,
    /// The Unix socket file a rewritten address names, open while the send is.
    _file: Option<OwnedFd>,
}

impl Send {
    /// Sends the rest once more (the socket is writable): the answer, or `None` to wait
    /// again.
    pub(super) fn resume(&mut self, socket: &OwnedFd) -> Option<Outcome> {
        match self.attempt(socket) {
            Err(libc::EAGAIN) => None,
            Err(_) if self.sent > 0 => Some(Ok(Some(self.sent as i64))),
            Err(e) => Some(Err(e)),
            Ok(()) if self.stream && self.sent < self.data.len() => None,
            Ok(()) => Some(Ok(Some(self.sent as i64))),
        }
    }

    /// The answer at the socket's send timeout.
    pub(super) fn timed_out(&self) -> Outcome {
        match self.sent {
            0 => Err(libc::EAGAIN),
            n => Ok(Some(n as i64)),
        }
    }

    /// One non-blocking sendto(2) of what is left.
    fn attempt(&mut self, socket: &OwnedFd) -> Result<(), i32> {
        let rest = &self.data[self.sent..];
        let flags = self.flags | libc::MSG_DONTWAIT | libc::MSG_NOSIGNAL;
        // SAFETY: sendto(2) with buffers of the given lengths.
        let n = unsafe {
            libc::sendto(
                socket.as_raw_fd(),
                rest.as_ptr().cast(),
                rest.len(),
                flags,
                self.address.as_ptr().cast(),
                self.address.len() as libc::socklen_t,
            )
        };
        match n {
            n if n >= 0 => {
                self.sent += n as usize;
                Ok(())
            }
            _ => Err(seccomp::errno()),
        }
    }
}

/// `sendto(fd, buf, len, flags, addr, addrlen)` of the notification `req` (see the module
/// docs); the filter notifies only those with an address.
pub(super) fn sendto(listener: &OwnedFd, req: &libc::seccomp_notif, cx: &Context) -> Step {
    match prepare(listener, req, cx) {
        Ok((socket, send, to)) => connect::log_step(cx, to, start(listener, req.id, socket, send)),
        Err(errno) => Step::Done(Err(errno)),
    }
}

/// The app's socket, checked, the send to make on it, and where it goes for the activity
/// log (a datagram to anywhere but Droiduin's resolver).
fn prepare(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    cx: &Context,
) -> Result<(OwnedFd, Send, Option<Destination>), i32> {
    let [fd, buf, len, flags, at, at_len] = req.data.args;
    let refuse = connect::refuse_resolved(cx);
    let mut to = None;
    let (socket, address, file, stream) =
        match connect::prepare(listener, req, fd as RawFd, at, at_len, refuse, false)? {
            Prepared::Inet(socket, address, transport) => {
                let stream = transport == Some(Transport::Tcp);
                let mut socket = socket;
                if !stream {
                    let target = Target {
                        listener,
                        req,
                        fd: fd as RawFd,
                    };
                    let (moved, ours) = connect::to_resolver(&target, cx, socket, &address)?;
                    if !ours {
                        if let Err(errno) = cx.policy().check(&address, transport) {
                            cx.activity.refused(&address, transport, cx.blocked, errno);
                            return Err(errno);
                        }
                        let via = match cx.tunnel.is_some_and(|t| t.carries(&moved)) {
                            true => Via::Vpn,
                            false => Via::Direct,
                        };
                        to = cx.activity.destination(&address, transport, via);
                    }
                    socket = moved;
                }
                (socket, address, None, stream)
            }
            Prepared::Other(socket, address, file) => {
                let kind = seccomp::sockopt(&socket, libc::SOL_SOCKET, libc::SO_TYPE);
                (socket, address, file, kind == Some(libc::SOCK_STREAM))
            }
        };
    let len = len as usize;
    if len > MAX_DATA && !stream {
        return Err(libc::EMSGSIZE);
    }
    let mut data = vec![0u8; len.min(MAX_DATA)];
    let memory = Memory {
        pid: req.pid as libc::pid_t,
    };
    memory.read(buf, &mut data)?;
    if !seccomp::valid(listener, req.id) {
        return Err(libc::ESRCH);
    }
    let send = Send {
        data,
        sent: 0,
        address,
        flags: flags as i32,
        stream,
        _file: file,
    };
    Ok((socket, send, to))
}

/// Makes `send` on `socket`; on a blocking socket, the answer waits when it would block.
fn start(listener: &OwnedFd, id: u64, socket: OwnedFd, mut send: Send) -> Step {
    let blocking = send.flags & libc::MSG_DONTWAIT == 0 && pending::blocking(&socket);
    let result = send.attempt(&socket);
    let more = send.stream && send.sent < send.data.len();
    let wait = match result {
        Err(libc::EAGAIN) => blocking,
        Ok(()) => blocking && more,
        Err(e) => return Step::Done(Err(e)),
    };
    match (wait, result) {
        (true, _) => match Pending::send(listener, id, socket, send) {
            Ok(p) => Step::Wait(p),
            Err(e) => Step::Done(Err(e)),
        },
        (false, Ok(())) => Step::Done(Ok(Some(send.sent as i64))),
        (false, Err(e)) => Step::Done(Err(e)),
    }
}
