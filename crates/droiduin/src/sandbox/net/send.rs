//! Sends with an address of an app process, made by the broker ([`super::seccomp`]):
//! `sendto()` with one, and `sendmsg()`/`sendmmsg()` whose messages name one on an IPv4/IPv6
//! datagram socket. An unconnected UDP (or ping) socket reaches a destination this way
//! without `connect()`, so the destination is checked here as `connect()` checks it
//! ([`super::destination`]: the address's family, the metadata service, the user's block
//! rules, the host's own services; then a covering VPN's routes and, with the SOCKS proxy
//! set, the user's block of what it can't carry: `connect::unproxied`), and a datagram to
//! Droiduin's DNS resolver goes to it ([`super::dns`]).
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
//! `sendmsg()`/`sendmmsg()` ([`sendmsg`]) are notified whole, as their addresses are in the
//! app's memory ([`super::message`]): when Landlock holds the app ([`super::landlock`]), only
//! on the broker's datagram sockets (`super::seccomp::DGRAM_FDS`), else every one. The broker
//! reads the message headers, and lets the kernel run the call when none names an address,
//! or when the socket is no IPv4/IPv6 datagram socket (a Unix datagram's path resolves in the
//! app's own view then; TCP ignores the address). Otherwise it sends each message as
//! `sendto()` does, its safe control messages with it (`super::message`), and writes back the
//! lengths `sendmmsg()` reports; `sendmmsg()` messages go without waiting (a blocking socket
//! that would block sends what it can, `EAGAIN` for none). Letting the kernel run a call is
//! decided on memory and a descriptor the app's other threads could change before the kernel
//! reads them again: under Landlock the kernel then refuses an address on a TCP or UDP
//! socket itself; without it (kernels before Landlock ABI 10), such a swap goes unchecked.
//!
//! Specs: send(2), sendmsg(2), sendmmsg(2), udp(7), seccomp_unotify(2).

use std::os::fd::{AsRawFd as _, OwnedFd, RawFd};

use settings::{firewall::Transport, netlog::Via};

use super::{
    activity::Destination,
    connect::{self, Prepared},
    destination,
    message::{self, Header},
    pending::{self, Pending, Step},
    relocate::Target,
    seccomp::{self, Context, Memory, Outcome, Writer},
};

/// The most data one call has the broker copy.
const MAX_DATA: usize = 1 << 20;

/// A send the broker makes, kept while it waits for its socket.
pub(super) struct Send {
    data: Vec<u8>,
    sent: usize,
    address: Vec<u8>,
    /// Control messages (`sendmsg()`'s).
    control: Vec<u8>,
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

    /// One non-blocking sendmsg(2) of what is left (with its control messages the first
    /// time).
    fn attempt(&mut self, socket: &OwnedFd) -> Result<(), i32> {
        let rest = &self.data[self.sent..];
        let flags = self.flags | libc::MSG_DONTWAIT | libc::MSG_NOSIGNAL;
        let mut iov = libc::iovec {
            iov_base: rest.as_ptr() as *mut libc::c_void,
            iov_len: rest.len(),
        };
        // SAFETY: a zeroed msghdr is valid; it names `iov` and our copies, which outlive it.
        let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
        if !self.address.is_empty() {
            msg.msg_name = self.address.as_mut_ptr().cast();
            msg.msg_namelen = self.address.len() as libc::socklen_t;
        }
        msg.msg_iov = &mut iov;
        msg.msg_iovlen = 1;
        if self.sent == 0 && !self.control.is_empty() {
            msg.msg_control = self.control.as_mut_ptr().cast();
            msg.msg_controllen = self.control.len();
        }
        // SAFETY: sendmsg(2) with the msghdr above.
        let n = unsafe { libc::sendmsg(socket.as_raw_fd(), &msg, flags) };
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
                    (socket, to) = datagram(&target, cx, socket, &address, transport)?;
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
        control: Vec::new(),
        flags: flags as i32,
        stream,
        _file: file,
    };
    Ok((socket, send, to))
}

/// A datagram from the app's IPv4/IPv6 `socket` to `address` (its family checked): the
/// socket to send it on (moved for Droiduin's resolver, `connect::to_resolver`, or, after
/// the destination check, to the namespace a covering VPN's routes take it, `connect::route`:
/// `ENETUNREACH` where they block it), and where the activity log records it (`None` for the resolver, whose
/// queries are logged as such).
fn datagram(
    target: &Target,
    cx: &Context,
    socket: OwnedFd,
    address: &[u8],
    transport: Option<Transport>,
) -> Result<(OwnedFd, Option<Destination>), i32> {
    let (moved, ours) = connect::to_resolver(target, cx, socket, address)?;
    if ours {
        return Ok((moved, None));
    }
    if let Err(errno) = cx.policy().check(address, transport) {
        cx.activity.refused(address, transport, cx.blocked, errno);
        return Err(errno);
    }
    // The VPN's routing, as for `connect()` (a socket the resolver had is on the host now).
    let moved = connect::route(target, cx, moved, address).inspect_err(|errno| {
        let to = cx.activity.destination(address, transport, Via::Vpn);
        cx.activity.outcome(to, &Err(*errno), cx.internet);
    })?;
    if connect::unproxied(cx, &moved, address) {
        let to = cx.activity.destination(address, transport, Via::Direct);
        cx.activity
            .outcome(to, &Err(libc::ENETUNREACH), cx.internet);
        return Err(libc::ENETUNREACH);
    }
    let via = match cx.tunnel.is_some_and(|t| t.carries(&moved)) {
        true => Via::Vpn,
        false => Via::Direct,
    };
    Ok((moved, cx.activity.destination(address, transport, via)))
}

/// `sendmsg(fd, msg, flags)` or `sendmmsg(fd, msgvec, vlen, flags)` of the notification `req`
/// (see the module docs): let run, or sent here.
pub(super) fn sendmsg(listener: &OwnedFd, req: &libc::seccomp_notif, cx: &Context) -> Step {
    let vector = req.data.nr as libc::c_long == libc::SYS_sendmmsg;
    let [fd, at, vlen, ..] = req.data.args;
    let flags = req.data.args[if vector { 3 } else { 2 }] as i32;
    let memory = Memory {
        pid: req.pid as libc::pid_t,
    };
    let headers = match message::headers(&memory, at, vector.then_some(vlen)) {
        Ok(h) => h,
        Err(errno) => return Step::Done(Err(errno)),
    };
    if !headers.iter().any(Header::named) {
        return Step::Done(Ok(None));
    }
    let socket = match seccomp::their_fd(listener, req, fd as RawFd) {
        Ok(s) => s,
        Err(errno) => return Step::Done(Err(errno)),
    };
    let domain = seccomp::domain(&socket).unwrap_or(0);
    let transport = destination::transport(&socket);
    if !matches!(domain, libc::AF_INET | libc::AF_INET6) || transport == Some(Transport::Tcp) {
        return Step::Done(Ok(None));
    }
    let target = Target {
        listener,
        req,
        fd: fd as RawFd,
    };
    let message = Datagrams {
        target: &target,
        cx,
        memory: &memory,
        domain,
        transport,
        flags,
    };
    match vector {
        false => match message.prepare(socket, &headers[0]) {
            Ok((socket, send, to)) => {
                connect::log_step(cx, to, start(listener, req.id, socket, send))
            }
            Err(errno) => Step::Done(Err(errno)),
        },
        true => Step::Done(message.send_all(socket, &headers, at)),
    }
}

/// Datagrams of a `sendmsg()`/`sendmmsg()` on an IPv4/IPv6 datagram socket.
struct Datagrams<'a> {
    target: &'a Target<'a>,
    cx: &'a Context<'a>,
    memory: &'a Memory,
    domain: i32,
    transport: Option<Transport>,
    flags: i32,
}

impl Datagrams<'_> {
    /// The message `header` describes, checked: the socket to send it on, the send, and
    /// where it goes for the activity log.
    fn prepare(
        &self,
        socket: OwnedFd,
        header: &Header,
    ) -> Result<(OwnedFd, Send, Option<Destination>), i32> {
        let msg = message::read(self.memory, header, MAX_DATA)?;
        if !seccomp::valid(self.target.listener, self.target.req.id) {
            return Err(libc::ESRCH);
        }
        let (socket, to) = match msg.name.is_empty() {
            // Unnamed: to the peer `connect()` checked.
            true => (socket, None),
            false => {
                destination::family_check(self.domain, &msg.name, false)?;
                datagram(self.target, self.cx, socket, &msg.name, self.transport)?
            }
        };
        let send = Send {
            data: msg.data,
            sent: 0,
            address: msg.name,
            control: msg.control,
            flags: self.flags,
            stream: false,
            _file: None,
        };
        Ok((socket, send, to))
    }

    /// Sends the messages `headers` describe, without waiting, writing each one's length
    /// back into the vector at `at`: how many went, or the first one's error.
    fn send_all(&self, mut socket: OwnedFd, headers: &[Header], at: u64) -> Outcome {
        let target = self.target;
        let writer = Writer::open(self.memory, target.listener, target.req.id)?;
        let mut sent = 0;
        for (i, header) in headers.iter().enumerate() {
            let result = self.prepare(socket, header).map(|(s, mut send, to)| {
                let result = send.attempt(&s).map(|()| send.sent);
                let outcome = result.map(|n| Some(n as i64));
                self.cx.activity.outcome(to, &outcome, self.cx.internet);
                (s, result)
            });
            let n = match result {
                Ok((s, Ok(n))) => {
                    socket = s;
                    n
                }
                Ok((_, Err(errno))) | Err(errno) if sent == 0 => return Err(errno),
                _ => break,
            };
            writer.write(message::sent_length_at(at, i), &(n as u32).to_ne_bytes())?;
            sent += 1;
        }
        Ok(Some(sent))
    }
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
