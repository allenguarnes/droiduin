//! Building blocks for a filtering proxy that sits between a client and a bus: the server
//! side of the SASL handshake for the client, an authenticated bus connection that has not
//! said `Hello` (the client's own `Hello` goes through), raw message framing, header
//! decoding for routing decisions, and error replies the proxy makes up itself.
//!
//! Messages pass through as the bytes they arrived as; only refusals are encoded here. Unix
//! fd passing is refused during the handshake (`NEGOTIATE_UNIX_FD` gets `ERROR`), so no
//! message carries descriptors.

use std::{
    io::{self, Read, Write},
    os::unix::{fs::MetadataExt, net::UnixStream},
};

pub use crate::wire::Value;
use crate::wire::{self, ERROR, Header, METHOD_CALL, METHOD_RETURN, SIGNAL};

/// The bus driver's name, as the sender of refusals.
pub const BUS: &str = "org.freedesktop.DBus";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Call,
    Return,
    Error,
    Signal,
}

/// The header fields that route a message.
#[derive(Debug)]
pub struct Routing {
    pub kind: Kind,
    pub serial: u32,
    pub reply_serial: Option<u32>,
    pub destination: Option<String>,
    pub sender: Option<String>,
    pub path: Option<String>,
    pub interface: Option<String>,
    pub member: Option<String>,
}

/// The routing fields of the raw message `raw`; errors on a malformed or unknown message.
pub fn routing(raw: &[u8]) -> io::Result<Routing> {
    let m = wire::decode_header(raw)?;
    let kind = match m.kind {
        METHOD_CALL => Kind::Call,
        METHOD_RETURN => Kind::Return,
        ERROR => Kind::Error,
        SIGNAL => Kind::Signal,
        _ => {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "unknown message type",
            ));
        }
    };
    Ok(Routing {
        kind,
        serial: m.serial,
        reply_serial: m.reply_serial,
        destination: m.destination,
        sender: m.sender,
        path: m.path,
        interface: m.interface,
        member: m.member,
    })
}

/// The decoded body of the raw message `raw`.
pub fn body(raw: &[u8]) -> io::Result<Vec<Value>> {
    wire::decode(raw).map(|m| m.body)
}

/// An error reply from the bus driver to the call `reply_serial` of `destination`.
pub fn error_reply(
    serial: u32,
    reply_serial: u32,
    destination: Option<&str>,
    name: &str,
    message: &str,
) -> Vec<u8> {
    wire::encode(
        &Header {
            kind: ERROR,
            serial,
            destination,
            sender: Some(BUS),
            error_name: Some(name),
            reply_serial: Some(reply_serial),
            ..Header::default()
        },
        &[wire::Arg::Str(message)],
    )
}

/// Connects to the bus at `address` and authenticates, without `Hello` and without fd
/// passing (the relay passes bytes only).
pub fn connect(address: &str) -> io::Result<UnixStream> {
    let mut stream = crate::connect(address)?;
    crate::authenticate(&mut stream, false)?;
    Ok(stream)
}

/// Splits a byte stream into whole raw messages.
pub struct Framer {
    buf: Vec<u8>,
}

impl Framer {
    /// A framer that starts with `buf` (bytes already read past the handshake).
    pub fn new(buf: Vec<u8>) -> Framer {
        Framer { buf }
    }

    /// The next whole message from `stream`; `Ok(None)` at end of stream.
    pub fn next(&mut self, stream: &mut UnixStream) -> io::Result<Option<Vec<u8>>> {
        loop {
            if let Some(len) = wire::message_len(&self.buf)?
                && self.buf.len() >= len
            {
                let rest = self.buf.split_off(len);
                return Ok(Some(std::mem::replace(&mut self.buf, rest)));
            }
            let mut chunk = [0u8; 16384];
            match stream.read(&mut chunk) {
                Ok(0) => return Ok(None),
                Ok(n) => self.buf.extend_from_slice(&chunk[..n]),
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(e) => return Err(e),
            }
        }
    }
}

/// The server side of the handshake with a client: accepts `EXTERNAL` for our own uid
/// (the socket only lets our uid in), refuses fd passing, and returns the bytes the client
/// sent after `BEGIN` (clients may pipeline their first messages).
pub fn accept(stream: &mut UnixStream, guid: &str) -> io::Result<Vec<u8>> {
    let uid = std::fs::metadata("/proc/self")?.uid().to_string();
    let hex: String = uid.bytes().map(|b| format!("{b:02x}")).collect();
    let mut buf = Vec::new();
    let mut nul = false;
    let mut authed = false;
    loop {
        let line = loop {
            if !nul && let Some(&b) = buf.first() {
                if b != 0 {
                    return Err(io::Error::new(io::ErrorKind::InvalidData, "no NUL byte"));
                }
                buf.remove(0);
                nul = true;
            }
            if let Some(at) = buf.windows(2).position(|w| w == b"\r\n") {
                let line = String::from_utf8_lossy(&buf[..at]).into_owned();
                buf.drain(..at + 2);
                break line;
            }
            if buf.len() > 4096 {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidData,
                    "SASL line too long",
                ));
            }
            let mut chunk = [0u8; 512];
            match stream.read(&mut chunk)? {
                0 => return Err(io::ErrorKind::UnexpectedEof.into()),
                n => buf.extend_from_slice(&chunk[..n]),
            }
        };
        let mut words = line.split(' ');
        let reply = match (words.next().unwrap_or(""), words.next(), words.next()) {
            ("AUTH", Some("EXTERNAL"), Some(id)) | ("DATA", Some(id), None) if !authed => {
                if id.is_empty() || id == hex {
                    authed = true;
                    format!("OK {guid}")
                } else {
                    "REJECTED EXTERNAL".into()
                }
            }
            ("AUTH", Some("EXTERNAL"), None) if !authed => "DATA".into(),
            ("DATA", None, None) if !authed => {
                authed = true;
                format!("OK {guid}")
            }
            ("AUTH" | "CANCEL", ..) => "REJECTED EXTERNAL".into(),
            ("BEGIN", None, None) if authed => return Ok(buf),
            _ => "ERROR".into(),
        };
        stream.write_all(format!("{reply}\r\n").as_bytes())?;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handshake_takes_pipelined_external_and_keeps_what_follows() {
        let (mut client, mut server) = UnixStream::pair().unwrap();
        let uid = std::fs::metadata("/proc/self").unwrap().uid().to_string();
        let hex: String = uid.bytes().map(|b| format!("{b:02x}")).collect();
        client
            .write_all(
                format!("\0AUTH EXTERNAL {hex}\r\nNEGOTIATE_UNIX_FD\r\nBEGIN\r\nl\x01").as_bytes(),
            )
            .unwrap();
        let rest = accept(&mut server, "0123456789abcdef0123456789abcdef").unwrap();
        assert_eq!(rest, b"l\x01");
        drop(server);
        let mut replies = String::new();
        client.read_to_string(&mut replies).unwrap();
        assert_eq!(replies, "OK 0123456789abcdef0123456789abcdef\r\nERROR\r\n");
    }

    #[test]
    fn handshake_refuses_another_uid() {
        let (mut client, mut server) = UnixStream::pair().unwrap();
        client
            .write_all(b"\0AUTH EXTERNAL 3939393939\r\nBEGIN\r\n")
            .unwrap();
        client.shutdown(std::net::Shutdown::Write).unwrap();
        assert!(accept(&mut server, "00").is_err());
    }

    #[test]
    fn error_reply_routes_back() {
        let raw = error_reply(7, 3, Some(":1.5"), "org.x.Denied", "no");
        let r = routing(&raw).unwrap();
        assert_eq!(r.kind, Kind::Error);
        assert_eq!((r.serial, r.reply_serial), (7, Some(3)));
        assert_eq!(r.destination.as_deref(), Some(":1.5"));
        assert_eq!(r.sender.as_deref(), Some(BUS));
        assert_eq!(body(&raw).unwrap(), vec![Value::Str("no".into())]);
        let mut framer = Framer::new([raw.clone(), raw.clone()].concat());
        let (mut a, _b) = UnixStream::pair().unwrap();
        assert_eq!(framer.next(&mut a).unwrap().unwrap(), raw);
        assert_eq!(framer.next(&mut a).unwrap().unwrap(), raw);
    }
}
