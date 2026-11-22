//! dbus-lite: a minimal blocking D-Bus client: SASL `EXTERNAL`
//! authentication over a Unix socket, method calls, signal delivery, and just enough of the
//! serving side for small services: well-known names, incoming calls, replies and errors,
//! emitted signals, and `PropertiesChanged` (the service answers
//! `org.freedesktop.DBus.Properties` calls itself).
//!
//! It exists so that the portal settings and desktop notifications do not pull an async
//! runtime into the binaries that use it. std only: no fd passing, no bus activation of its
//! own, little-endian output.
//!
//! Spec: <https://dbus.freedesktop.org/doc/dbus-specification.html>.

mod wire;

use std::{
    collections::VecDeque,
    env,
    io::{self, Read, Write},
    os::{
        fd::{AsFd, BorrowedFd},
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
        };
        conn.authenticate()?;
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

    fn authenticate(&mut self) -> io::Result<()> {
        // Our uid without libc: /proc/self belongs to the process's (effective) uid, which
        // is what the bus reads from the socket's peer credentials.
        let uid = std::fs::metadata("/proc/self")?.uid().to_string();
        let hex: String = uid.bytes().map(|b| format!("{b:02x}")).collect();
        self.stream
            .write_all(format!("\0AUTH EXTERNAL {hex}\r\n").as_bytes())?;
        let line = self.read_line()?;
        if !line.starts_with("OK ") {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                format!("D-Bus authentication refused: {line}"),
            ));
        }
        self.stream.write_all(b"BEGIN\r\n")
    }

    /// One `\r\n`-terminated SASL line. Byte at a time: the server sends nothing after it
    /// until `BEGIN`, so nothing is over-read.
    fn read_line(&mut self) -> io::Result<String> {
        let mut line = Vec::new();
        let mut byte = [0u8];
        while !line.ends_with(b"\r\n") {
            if self.stream.read(&mut byte)? == 0 || line.len() > 512 {
                return Err(io::ErrorKind::UnexpectedEof.into());
            }
            line.push(byte[0]);
        }
        line.truncate(line.len() - 2);
        Ok(String::from_utf8_lossy(&line).into_owned())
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
        let serial = self.send(
            Header {
                kind: METHOD_CALL,
                path: Some(path),
                interface: Some(interface),
                member: Some(member),
                destination: Some(destination),
                ..Header::default()
            },
            args,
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
                    return Ok(reply.body);
                }
                _ => self.queue(reply),
            }
        }
    }

    /// Sends a message with the next serial and returns that serial.
    fn send(&mut self, mut header: Header, args: &[Arg]) -> io::Result<u32> {
        self.serial += 1;
        header.serial = self.serial;
        self.stream.write_all(&wire::encode(&header, args))?;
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
                return msg.map(Some);
            }
            self.stream.set_nonblocking(!block)?;
            let mut chunk = [0u8; 4096];
            let read = self.stream.read(&mut chunk);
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
    fn unescapes_address_values() {
        assert_eq!(unescape_address("/run/user/1000/bus"), "/run/user/1000/bus");
        assert_eq!(unescape_address("/tmp/a%20b%2c"), "/tmp/a b,");
    }
}
