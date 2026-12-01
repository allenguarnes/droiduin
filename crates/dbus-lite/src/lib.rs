//! dbus-lite: a minimal blocking D-Bus client: SASL `EXTERNAL`
//! authentication over a Unix socket, method calls, signal delivery, and just enough of the
//! serving side for small services: well-known names, incoming calls, replies and errors,
//! emitted signals, and `PropertiesChanged` (the service answers
//! `org.freedesktop.DBus.Properties` calls itself).
//!
//! It exists so that the portal settings and desktop notifications do not pull an async
//! runtime into the binaries that use it. No bus activation of its own, little-endian output.
//! Unix fds are negotiated (`NEGOTIATE_UNIX_FD`): replies carry them ([`Connection::call_fds`],
//! [`Connection::reply_fds`]); fds that come with signals or calls are closed.
//!
//! Spec: <https://dbus.freedesktop.org/doc/dbus-specification.html>.

pub mod relay;
mod wire;

use std::{
    collections::VecDeque,
    env,
    io::{self, Read, Write},
    os::{
        fd::{AsFd, AsRawFd, BorrowedFd, FromRawFd, OwnedFd},
        linux::net::SocketAddrExt,
        unix::fs::MetadataExt,
        unix::net::{SocketAddr, UnixStream},
    },
    path::PathBuf,
    time::Duration,
};

pub use wire::{Arg, Value};
use wire::{ERROR, Header, METHOD_CALL, METHOD_RETURN, Message, SIGNAL};

const BUS: &str = "org.freedesktop.DBus";
const BUS_PATH: &str = "/org/freedesktop/DBus";

/// The standard properties interface (`Get`, `GetAll`, `Set`, `PropertiesChanged`).
pub const PROPERTIES: &str = "org.freedesktop.DBus.Properties";

/// How long a method call may block. Portal activation on first use can take a moment.
const CALL_TIMEOUT: Duration = Duration::from_secs(3);

/// A received signal.
#[derive(Debug)]
pub struct Signal {
    /// The emitting object.
    pub path: Option<String>,
    pub interface: String,
    pub member: String,
    pub body: Vec<Value>,
}

/// A method call received by a connection that serves an object.
#[derive(Debug)]
pub struct MethodCall {
    pub serial: u32,
    pub sender: Option<String>,
    pub path: Option<String>,
    pub interface: Option<String>,
    pub member: String,
    pub body: Vec<Value>,
    /// The fds that came with the call (its `h` values index them).
    pub fds: Vec<OwnedFd>,
}

pub struct Connection {
    stream: UnixStream,
    /// Bytes read but not yet decoded.
    buf: Vec<u8>,
    signals: VecDeque<Signal>,
    calls: VecDeque<MethodCall>,
    serial: u32,
    /// The name the bus gave this connection (`Hello`).
    unique_name: String,
    /// Fds received and not yet claimed by a message.
    fds: VecDeque<OwnedFd>,
}

impl Connection {
    /// Connects to the session bus from `$DBUS_SESSION_BUS_ADDRESS`, else
    /// `$XDG_RUNTIME_DIR/bus`, and says `Hello`.
    pub fn session() -> io::Result<Connection> {
        let address = env::var("DBUS_SESSION_BUS_ADDRESS").ok().or_else(|| {
            let dir = env::var_os("XDG_RUNTIME_DIR")?;
            Some(format!(
                "unix:path={}",
                PathBuf::from(dir).join("bus").display()
            ))
        });
        let address = address.ok_or_else(|| {
            io::Error::new(io::ErrorKind::NotFound, "no D-Bus session bus address")
        })?;
        Connection::open(&address)
    }

    /// Connects to the bus at a D-Bus server `address` and says `Hello`.
    pub fn open(address: &str) -> io::Result<Connection> {
        let stream = connect(address)?;
        stream.set_read_timeout(Some(CALL_TIMEOUT))?;
        stream.set_write_timeout(Some(CALL_TIMEOUT))?;
        let mut conn = Connection {
            stream,
            buf: Vec::new(),
            signals: VecDeque::new(),
            calls: VecDeque::new(),
            serial: 0,
            unique_name: String::new(),
            fds: VecDeque::new(),
        };
        authenticate(&mut conn.stream, true)?;
        if let Some(Value::Str(name)) = conn.call(BUS, BUS_PATH, BUS, "Hello", &[])?.pop() {
            conn.unique_name = name;
        }
        Ok(conn)
    }

    /// The unique name the bus gave this connection (`:1.42`), for object references other
    /// peers resolve back to it.
    pub fn unique_name(&self) -> &str {
        &self.unique_name
    }

    /// Calls a method and returns the reply body. Signals and calls that arrive meanwhile
    /// are queued.
    pub fn call(
        &mut self,
        destination: &str,
        path: &str,
        interface: &str,
        member: &str,
        args: &[Arg],
    ) -> io::Result<Vec<Value>> {
        self.call_fds(destination, path, interface, member, args)
            .map(|(body, _)| body)
    }

    /// [`Connection::call`], also returning the fds the reply carries (its `h` values index
    /// them).
    pub fn call_fds(
        &mut self,
        destination: &str,
        path: &str,
        interface: &str,
        member: &str,
        args: &[Arg],
    ) -> io::Result<(Vec<Value>, Vec<OwnedFd>)> {
        self.call_with_fds(destination, path, interface, member, args, &[])
    }

    /// [`Connection::call_fds`], sending `fds` with the call (its `h` arguments index them).
    pub fn call_with_fds(
        &mut self,
        destination: &str,
        path: &str,
        interface: &str,
        member: &str,
        args: &[Arg],
        fds: &[BorrowedFd],
    ) -> io::Result<(Vec<Value>, Vec<OwnedFd>)> {
        let serial = self.send_fds(
            Header {
                kind: METHOD_CALL,
                path: Some(path),
                interface: Some(interface),
                member: Some(member),
                destination: Some(destination),
                ..Header::default()
            },
            args,
            fds,
        )?;
        loop {
            let reply = self
                .next_message(true)?
                .ok_or(io::ErrorKind::UnexpectedEof)?;
            match reply.kind {
                METHOD_RETURN | ERROR if reply.reply_serial == Some(serial) => {
                    if reply.kind == ERROR {
                        let detail = match reply.body.first() {
                            Some(Value::Str(s)) => s.as_str(),
                            _ => "",
                        };
                        return Err(io::Error::other(format!(
                            "{}: {detail}",
                            reply.error_name.as_deref().unwrap_or("D-Bus error")
                        )));
                    }
                    return Ok((reply.body, reply.fds));
                }
                _ => self.queue(reply),
            }
        }
    }

    /// Sends a message with the next serial and returns that serial.
    fn send(&mut self, header: Header, args: &[Arg]) -> io::Result<u32> {
        self.send_fds(header, args, &[])
    }

    /// [`Connection::send`] with `fds` attached (`SCM_RIGHTS` on the message's first byte).
    fn send_fds(
        &mut self,
        mut header: Header,
        args: &[Arg],
        fds: &[BorrowedFd],
    ) -> io::Result<u32> {
        self.serial += 1;
        header.serial = self.serial;
        header.unix_fds = fds.len() as u32;
        let msg = wire::encode(&header, args);
        if fds.is_empty() {
            self.stream.write_all(&msg)?;
        } else {
            let sent = send_with_fds(&self.stream, &msg, fds)?;
            self.stream.write_all(&msg[sent..])?;
        }
        Ok(self.serial)
    }

    /// Asks the bus for a well-known name (`RequestName`, flag `DO_NOT_QUEUE`); fails unless
    /// this connection became its primary owner.
    pub fn request_name(&mut self, name: &str) -> io::Result<()> {
        let reply = self.call(
            BUS,
            BUS_PATH,
            BUS,
            "RequestName",
            &[Arg::Str(name), Arg::U32(4)],
        )?;
        match reply.first() {
            Some(Value::Uint(1)) => Ok(()),
            _ => Err(io::Error::new(
                io::ErrorKind::AddrInUse,
                format!("D-Bus name {name} is taken"),
            )),
        }
    }

    /// Gives up a well-known name (`ReleaseName`).
    pub fn release_name(&mut self, name: &str) -> io::Result<()> {
        self.call(BUS, BUS_PATH, BUS, "ReleaseName", &[Arg::Str(name)])
            .map(drop)
    }

    /// The next method call addressed to this connection, waiting up to the call timeout
    /// (then `Err` with `WouldBlock` or `TimedOut`).
    pub fn next_call(&mut self) -> io::Result<MethodCall> {
        loop {
            if let Some(call) = self.calls.pop_front() {
                return Ok(call);
            }
            let msg = self
                .next_message(true)?
                .ok_or(io::ErrorKind::UnexpectedEof)?;
            self.queue(msg);
        }
    }

    /// Replies to `call` with `args`.
    pub fn reply(&mut self, call: &MethodCall, args: &[Arg]) -> io::Result<()> {
        self.send(
            Header {
                kind: METHOD_RETURN,
                destination: call.sender.as_deref(),
                reply_serial: Some(call.serial),
                ..Header::default()
            },
            args,
        )
        .map(drop)
    }

    /// Replies to `call` with `args` and `fds` (which `Arg::Fd` values index).
    pub fn reply_fds(
        &mut self,
        call: &MethodCall,
        args: &[Arg],
        fds: &[BorrowedFd],
    ) -> io::Result<()> {
        self.send_fds(
            Header {
                kind: METHOD_RETURN,
                destination: call.sender.as_deref(),
                reply_serial: Some(call.serial),
                ..Header::default()
            },
            args,
            fds,
        )
        .map(drop)
    }

    /// Replies to `call` with the error `name` (e.g.
    /// `org.freedesktop.DBus.Error.UnknownMethod`) and a message.
    pub fn reply_error(&mut self, call: &MethodCall, name: &str, message: &str) -> io::Result<()> {
        self.send(
            Header {
                kind: ERROR,
                destination: call.sender.as_deref(),
                error_name: Some(name),
                reply_serial: Some(call.serial),
                ..Header::default()
            },
            &[Arg::Str(message)],
        )
        .map(drop)
    }

    /// Emits `org.freedesktop.DBus.Properties.PropertiesChanged` for `interface` at `path`
    /// with the new values of `changed`; `invalidated` names properties whose values are not
    /// sent.
    pub fn emit_properties_changed(
        &mut self,
        path: &str,
        interface: &str,
        changed: Vec<(&str, Arg)>,
        invalidated: &[&str],
    ) -> io::Result<()> {
        self.emit(
            None,
            path,
            PROPERTIES,
            "PropertiesChanged",
            &[
                Arg::Str(interface),
                Arg::Dict(changed),
                Arg::StrArray(invalidated),
            ],
        )
    }

    /// Emits a signal, to `destination` only when given (else to every matching rule).
    pub fn emit(
        &mut self,
        destination: Option<&str>,
        path: &str,
        interface: &str,
        member: &str,
        args: &[Arg],
    ) -> io::Result<()> {
        self.send(
            Header {
                kind: SIGNAL,
                path: Some(path),
                interface: Some(interface),
                member: Some(member),
                destination,
                ..Header::default()
            },
            args,
        )
        .map(drop)
    }

    /// Subscribes to signals matching a match rule (`AddMatch`).
    pub fn add_match(&mut self, rule: &str) -> io::Result<()> {
        self.call(BUS, BUS_PATH, BUS, "AddMatch", &[Arg::Str(rule)])
            .map(drop)
    }

    /// The socket, to wait for readability with `poll`.
    pub fn fd(&self) -> BorrowedFd<'_> {
        self.stream.as_fd()
    }

    /// Signals already received, then whatever the socket has without blocking (call after
    /// `poll` reports it readable). `Err` with `UnexpectedEof` when the bus went away.
    pub fn drain_signals(&mut self) -> io::Result<Vec<Signal>> {
        while let Some(msg) = self.next_message(false)? {
            self.queue(msg);
        }
        Ok(self.signals.drain(..).collect())
    }

    /// Method calls already received, then whatever the socket has without blocking (call
    /// after `poll` reports it readable). Signals that arrive meanwhile are dropped: a
    /// service that also wants them uses [`Connection::drain_signals`] first.
    /// `Err` with `UnexpectedEof` when the bus went away.
    pub fn drain_calls(&mut self) -> io::Result<Vec<MethodCall>> {
        while let Some(msg) = self.next_message(false)? {
            self.queue(msg);
        }
        self.signals.clear();
        Ok(self.calls.drain(..).collect())
    }

    /// Signals and method calls already received, then whatever the socket has without
    /// blocking, for a service that wants both: none is lost between them.
    pub fn drain(&mut self) -> io::Result<(Vec<Signal>, Vec<MethodCall>)> {
        while let Some(msg) = self.next_message(false)? {
            self.queue(msg);
        }
        Ok((
            self.signals.drain(..).collect(),
            self.calls.drain(..).collect(),
        ))
    }

    /// Keeps a signal or an incoming call for later; drops anything else (stray replies).
    fn queue(&mut self, msg: Message) {
        match (msg.kind, msg.member) {
            (SIGNAL, Some(member)) => {
                if let Some(interface) = msg.interface {
                    self.signals.push_back(Signal {
                        path: msg.path,
                        interface,
                        member,
                        body: msg.body,
                    });
                }
            }
            (METHOD_CALL, Some(member)) => self.calls.push_back(MethodCall {
                serial: msg.serial,
                sender: msg.sender,
                path: msg.path,
                interface: msg.interface,
                member,
                body: msg.body,
                fds: msg.fds,
            }),
            _ => {}
        }
    }

    /// The next complete message. Blocking reads wait (up to the call timeout); non-blocking
    /// reads return `None` once the socket is empty.
    fn next_message(&mut self, block: bool) -> io::Result<Option<Message>> {
        loop {
            if let Some(len) = wire::message_len(&self.buf)?
                && self.buf.len() >= len
            {
                let msg = wire::decode(&self.buf[..len]);
                self.buf.drain(..len);
                let mut msg = msg?;
                for _ in 0..msg.unix_fds {
                    let fd = self.fds.pop_front().ok_or_else(|| {
                        io::Error::new(io::ErrorKind::InvalidData, "message without its fds")
                    })?;
                    msg.fds.push(fd);
                }
                return Ok(Some(msg));
            }
            self.stream.set_nonblocking(!block)?;
            let mut chunk = [0u8; 4096];
            let read = recv_with_fds(&self.stream, &mut chunk, &mut self.fds);
            self.stream.set_nonblocking(false)?;
            match read {
                Ok(0) => return Err(io::ErrorKind::UnexpectedEof.into()),
                Ok(n) => self.buf.extend_from_slice(&chunk[..n]),
                Err(e) if !block && e.kind() == io::ErrorKind::WouldBlock => return Ok(None),
                Err(e) => return Err(e),
            }
        }
    }
}

/// SASL `EXTERNAL` with our uid, with `fds` also `NEGOTIATE_UNIX_FD` (a bus that refuses
/// still works, without fds), then `BEGIN`.
fn authenticate(stream: &mut UnixStream, fds: bool) -> io::Result<()> {
    // Our uid without libc: /proc/self belongs to the process's (effective) uid, which
    // is what the bus reads from the socket's peer credentials.
    let uid = std::fs::metadata("/proc/self")?.uid().to_string();
    let hex: String = uid.bytes().map(|b| format!("{b:02x}")).collect();
    stream.write_all(format!("\0AUTH EXTERNAL {hex}\r\n").as_bytes())?;
    let line = read_line(stream)?;
    if !line.starts_with("OK ") {
        return Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            format!("D-Bus authentication refused: {line}"),
        ));
    }
    if fds {
        stream.write_all(b"NEGOTIATE_UNIX_FD\r\n")?;
        read_line(stream)?;
    }
    stream.write_all(b"BEGIN\r\n")
}

/// Most fds one read takes (more are closed by the kernel: `MSG_CTRUNC`).
const MAX_FDS: usize = 16;

/// `read` that also queues the fds (`SCM_RIGHTS`) that came with the bytes.
fn recv_with_fds(
    stream: &UnixStream,
    buf: &mut [u8],
    fds: &mut VecDeque<OwnedFd>,
) -> io::Result<usize> {
    // u64 words: aligned for `cmsghdr`.
    let mut control = [0u64; (MAX_FDS * 4 + 64) / 8];
    let mut iov = libc::iovec {
        iov_base: buf.as_mut_ptr().cast(),
        iov_len: buf.len(),
    };
    // SAFETY: an all-zero msghdr is valid; the pointers set below outlive the call.
    let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
    msg.msg_iov = &mut iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control.as_mut_ptr().cast();
    msg.msg_controllen = std::mem::size_of_val(&control);
    // SAFETY: recvmsg(2) into the buffers described by `msg`.
    let n = retry_eintr(|| unsafe {
        libc::recvmsg(stream.as_raw_fd(), &mut msg, libc::MSG_CMSG_CLOEXEC)
    })?;
    // SAFETY: walking the control messages recvmsg filled in, within `msg_controllen`.
    unsafe {
        let mut cmsg = libc::CMSG_FIRSTHDR(&msg);
        while !cmsg.is_null() {
            if (*cmsg).cmsg_level == libc::SOL_SOCKET && (*cmsg).cmsg_type == libc::SCM_RIGHTS {
                let data = libc::CMSG_DATA(cmsg).cast::<i32>();
                let count = ((*cmsg).cmsg_len - libc::CMSG_LEN(0) as usize) / 4;
                for i in 0..count {
                    fds.push_back(OwnedFd::from_raw_fd(data.add(i).read_unaligned()));
                }
            }
            cmsg = libc::CMSG_NXTHDR(&msg, cmsg);
        }
    }
    Ok(n as usize)
}

/// Sends `data` (as much as one `sendmsg` takes: the count is returned) with `fds`.
fn send_with_fds(stream: &UnixStream, data: &[u8], fds: &[BorrowedFd]) -> io::Result<usize> {
    if fds.len() > MAX_FDS {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "too many fds"));
    }
    let mut control = [0u64; (MAX_FDS * 4 + 64) / 8];
    let mut iov = libc::iovec {
        iov_base: data.as_ptr().cast_mut().cast(),
        iov_len: data.len(),
    };
    // SAFETY: an all-zero msghdr is valid; the pointers set below outlive the call.
    let mut msg: libc::msghdr = unsafe { std::mem::zeroed() };
    msg.msg_iov = &mut iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control.as_mut_ptr().cast();
    // SAFETY: CMSG_SPACE is a pure size computation.
    msg.msg_controllen = unsafe { libc::CMSG_SPACE((fds.len() * 4) as u32) } as usize;
    // SAFETY: one SCM_RIGHTS control message, inside `control` (sized for MAX_FDS).
    unsafe {
        let cmsg = libc::CMSG_FIRSTHDR(&msg);
        (*cmsg).cmsg_level = libc::SOL_SOCKET;
        (*cmsg).cmsg_type = libc::SCM_RIGHTS;
        (*cmsg).cmsg_len = libc::CMSG_LEN((fds.len() * 4) as u32) as usize;
        let data = libc::CMSG_DATA(cmsg).cast::<i32>();
        for (i, fd) in fds.iter().enumerate() {
            data.add(i).write_unaligned(fd.as_raw_fd());
        }
    }
    // SAFETY: sendmsg(2) of the buffers described by `msg`.
    let n = retry_eintr(|| unsafe { libc::sendmsg(stream.as_raw_fd(), &msg, libc::MSG_NOSIGNAL) })?;
    Ok(n as usize)
}

/// Runs a syscall wrapper until a signal doesn't interrupt it (EINTR), as std's own I/O
/// does: the count it returned, or its error.
fn retry_eintr(mut call: impl FnMut() -> isize) -> io::Result<isize> {
    loop {
        let n = call();
        if n >= 0 {
            return Ok(n);
        }
        let e = io::Error::last_os_error();
        if e.kind() != io::ErrorKind::Interrupted {
            return Err(e);
        }
    }
}

/// One `\r\n`-terminated SASL line. Byte at a time: the server sends nothing after it
/// until `BEGIN`, so nothing is over-read.
fn read_line(stream: &mut UnixStream) -> io::Result<String> {
    let mut line = Vec::new();
    let mut byte = [0u8];
    while !line.ends_with(b"\r\n") {
        if line.len() > 512 {
            return Err(io::ErrorKind::UnexpectedEof.into());
        }
        // read_exact retries EINTR and fails with UnexpectedEof at the end.
        stream.read_exact(&mut byte)?;
        line.push(byte[0]);
    }
    line.truncate(line.len() - 2);
    Ok(String::from_utf8_lossy(&line).into_owned())
}

fn connect(address: &str) -> io::Result<UnixStream> {
    let mut last = io::Error::new(io::ErrorKind::NotFound, "no usable unix: bus address");
    // Several addresses may be listed, separated by ';'; use the first that connects.
    for entry in address.split(';') {
        let Some(params) = entry.strip_prefix("unix:") else {
            continue;
        };
        let param = |name: &str| {
            params
                .split(',')
                .find_map(|kv| kv.strip_prefix(name)?.strip_prefix('='))
                .map(unescape_address)
        };
        let result = if let Some(path) = param("path") {
            UnixStream::connect(path)
        } else if let Some(name) = param("abstract") {
            SocketAddr::from_abstract_name(name.as_bytes())
                .and_then(|addr| UnixStream::connect_addr(&addr))
        } else {
            continue;
        };
        match result {
            Ok(stream) => return Ok(stream),
            Err(e) => last = e,
        }
    }
    Err(last)
}

/// D-Bus address values escape bytes as `%XX`.
fn unescape_address(value: &str) -> String {
    let bytes = value.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%'
            && let Some(b) = value
                .get(i + 1..i + 3)
                .and_then(|h| u8::from_str_radix(h, 16).ok())
        {
            out.push(b);
            i += 3;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fds_travel_with_their_bytes() {
        let (a, b) = UnixStream::pair().unwrap();
        let (passed, _keep) = UnixStream::pair().unwrap();
        assert_eq!(send_with_fds(&a, b"msg", &[passed.as_fd()]).unwrap(), 3);
        let mut buf = [0u8; 8];
        let mut fds = VecDeque::new();
        assert_eq!(recv_with_fds(&b, &mut buf, &mut fds).unwrap(), 3);
        assert_eq!(&buf[..3], b"msg");
        assert_eq!(fds.len(), 1);
        assert_ne!(fds[0].as_raw_fd(), passed.as_raw_fd());
    }

    #[test]
    fn unescapes_address_values() {
        assert_eq!(unescape_address("/run/user/1000/bus"), "/run/user/1000/bus");
        assert_eq!(unescape_address("/tmp/a%20b%2c"), "/tmp/a b,");
    }
}
