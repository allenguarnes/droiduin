//! D-Bus message encoding (little-endian only) of method calls, replies, errors and signals
//! whose arguments are basic types, arrays, structs, variants and dicts, and
//! signature-driven decoding of any message body.
//!
//! Spec: <https://dbus.freedesktop.org/doc/dbus-specification.html#message-protocol-marshaling>.
//! Unix fds (`h`) are indexes into the fds that came with the message ([`Message::fds`]).

use std::io;

/// A decoded D-Bus value. Integers of every width are widened to `i64`/`u64`.
#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Bool(bool),
    Int(i64),
    Uint(u64),
    Double(f64),
    /// `s`, `o` and `g`.
    Str(String),
    Array(Vec<Value>),
    /// Structs, and dict entries as two-element structs.
    Struct(Vec<Value>),
    Variant(Box<Value>),
}

impl Value {
    /// Looks through variants.
    pub fn inner(&self) -> &Value {
        match self {
            Value::Variant(v) => v.inner(),
            v => v,
        }
    }
}

pub(crate) const METHOD_CALL: u8 = 1;
pub(crate) const METHOD_RETURN: u8 = 2;
pub(crate) const ERROR: u8 = 3;
pub(crate) const SIGNAL: u8 = 4;

/// Header field codes.
const PATH: u8 = 1;
const INTERFACE: u8 = 2;
const MEMBER: u8 = 3;
const ERROR_NAME: u8 = 4;
const REPLY_SERIAL: u8 = 5;
const DESTINATION: u8 = 6;
const SENDER: u8 = 7;
const SIGNATURE: u8 = 8;
const UNIX_FDS: u8 = 9;

/// An argument of an outgoing message.
#[derive(Debug, Clone)]
pub enum Arg<'a> {
    Byte(u8),
    Bool(bool),
    I32(i32),
    U32(u32),
    I64(i64),
    U64(u64),
    F64(f64),
    Str(&'a str),
    /// `o`.
    ObjectPath(&'a str),
    StrArray(&'a [&'a str]),
    /// `ay`.
    Bytes(&'a [u8]),
    Struct(Vec<Arg<'a>>),
    /// `a{sv}`: each value is sent in a variant.
    Dict(Vec<(&'a str, Arg<'a>)>),
    /// `v`.
    Variant(Box<Arg<'a>>),
    /// An array of values of the element signature given (`a(so)`, `au`, `a{ss}`, ...); the
    /// signature also types an empty array.
    Array(&'a str, Vec<Arg<'a>>),
    /// A dict entry `{kv}`: an element of an [`Arg::Array`] whose signature is `{..}`.
    Entry(Box<(Arg<'a>, Arg<'a>)>),
    /// `h`: an index into the fds sent with the message.
    Fd(u32),
}

impl Arg<'_> {
    fn signature(&self, out: &mut String) {
        match self {
            Arg::Byte(_) => out.push('y'),
            Arg::Bool(_) => out.push('b'),
            Arg::I32(_) => out.push('i'),
            Arg::U32(_) => out.push('u'),
            Arg::Fd(_) => out.push('h'),
            Arg::I64(_) => out.push('x'),
            Arg::U64(_) => out.push('t'),
            Arg::F64(_) => out.push('d'),
            Arg::Str(_) => out.push('s'),
            Arg::ObjectPath(_) => out.push('o'),
            Arg::StrArray(_) => out.push_str("as"),
            Arg::Bytes(_) => out.push_str("ay"),
            Arg::Struct(fields) => {
                out.push('(');
                for f in fields {
                    f.signature(out);
                }
                out.push(')');
            }
            Arg::Dict(_) => out.push_str("a{sv}"),
            Arg::Variant(_) => out.push('v'),
            Arg::Array(element, _) => {
                out.push('a');
                out.push_str(element);
            }
            Arg::Entry(entry) => {
                out.push('{');
                entry.0.signature(out);
                entry.1.signature(out);
                out.push('}');
            }
        }
    }
}

/// A received message: the header fields this client needs, and the decoded body.
#[derive(Debug)]
pub(crate) struct Message {
    pub kind: u8,
    pub serial: u32,
    pub reply_serial: Option<u32>,
    pub path: Option<String>,
    pub interface: Option<String>,
    pub member: Option<String>,
    pub error_name: Option<String>,
    pub sender: Option<String>,
    pub destination: Option<String>,
    pub body: Vec<Value>,
    /// How many fds came with the message (`UNIX_FDS`).
    pub unix_fds: u32,
    /// Those fds, in order (filled by the connection).
    pub fds: Vec<std::os::fd::OwnedFd>,
}

/// The header of an outgoing message; `None` fields are left out.
#[derive(Default)]
pub(crate) struct Header<'a> {
    pub kind: u8,
    pub serial: u32,
    pub path: Option<&'a str>,
    pub interface: Option<&'a str>,
    pub member: Option<&'a str>,
    pub destination: Option<&'a str>,
    pub error_name: Option<&'a str>,
    pub sender: Option<&'a str>,
    pub reply_serial: Option<u32>,
    /// Fds sent with the message; 0 leaves the field out.
    pub unix_fds: u32,
}

struct Writer {
    buf: Vec<u8>,
}

impl Writer {
    fn pad(&mut self, align: usize) {
        while !self.buf.len().is_multiple_of(align) {
            self.buf.push(0);
        }
    }

    fn u32(&mut self, v: u32) {
        self.pad(4);
        self.buf.extend_from_slice(&v.to_le_bytes());
    }

    fn u64(&mut self, v: u64) {
        self.pad(8);
        self.buf.extend_from_slice(&v.to_le_bytes());
    }

    fn str(&mut self, s: &str) {
        self.u32(s.len() as u32);
        self.buf.extend_from_slice(s.as_bytes());
        self.buf.push(0);
    }

    fn sig(&mut self, s: &str) {
        self.buf.push(s.len() as u8);
        self.buf.extend_from_slice(s.as_bytes());
        self.buf.push(0);
    }

    /// An array: the length, padding to the element alignment (not counted), the elements.
    fn array(&mut self, align: usize, elements: impl FnOnce(&mut Writer)) {
        self.u32(0);
        let len_at = self.buf.len() - 4;
        self.pad(align);
        let start = self.buf.len();
        elements(self);
        let len = (self.buf.len() - start) as u32;
        self.buf[len_at..len_at + 4].copy_from_slice(&len.to_le_bytes());
    }

    fn arg(&mut self, arg: &Arg) {
        match arg {
            Arg::Byte(b) => self.buf.push(*b),
            Arg::Bool(b) => self.u32(*b as u32),
            Arg::I32(i) => self.u32(*i as u32),
            Arg::U32(u) | Arg::Fd(u) => self.u32(*u),
            Arg::I64(i) => self.u64(*i as u64),
            Arg::U64(u) => self.u64(*u),
            Arg::F64(d) => self.u64(d.to_bits()),
            Arg::Str(s) | Arg::ObjectPath(s) => self.str(s),
            Arg::StrArray(items) => self.array(4, |w| items.iter().for_each(|s| w.str(s))),
            Arg::Bytes(bytes) => self.array(1, |w| w.buf.extend_from_slice(bytes)),
            Arg::Struct(fields) => {
                self.pad(8);
                fields.iter().for_each(|f| self.arg(f));
            }
            Arg::Dict(entries) => self.array(8, |w| {
                for (key, value) in entries {
                    w.pad(8);
                    w.str(key);
                    w.variant(value);
                }
            }),
            Arg::Variant(value) => self.variant(value),
            Arg::Array(element, items) => {
                let align = element.as_bytes().first().map_or(1, |&c| alignment(c));
                self.array(align, |w| items.iter().for_each(|item| w.arg(item)));
            }
            Arg::Entry(entry) => {
                self.pad(8);
                self.arg(&entry.0);
                self.arg(&entry.1);
            }
        }
    }

    fn variant(&mut self, value: &Arg) {
        let mut sig = String::new();
        value.signature(&mut sig);
        self.sig(&sig);
        self.arg(value);
    }

    /// A header field `(y v)` with a string-like variant.
    fn field(&mut self, code: u8, sig: &str, value: &str) {
        self.pad(8);
        self.buf.push(code);
        self.sig(sig);
        if sig == "g" {
            self.sig(value);
        } else {
            self.str(value);
        }
    }
}

/// Encodes a message.
pub(crate) fn encode(header: &Header, args: &[Arg]) -> Vec<u8> {
    let mut body = Writer { buf: Vec::new() };
    let mut signature = String::new();
    for arg in args {
        body.arg(arg);
        arg.signature(&mut signature);
    }

    let mut w = Writer {
        buf: Vec::with_capacity(128 + body.buf.len()),
    };
    w.buf.extend_from_slice(&[b'l', header.kind, 0, 1]);
    w.u32(body.buf.len() as u32);
    w.u32(header.serial);
    w.u32(0); // header fields array length, patched below
    let fields_start = w.buf.len();
    let strings = [
        (PATH, "o", header.path),
        (DESTINATION, "s", header.destination),
        (SENDER, "s", header.sender),
        (INTERFACE, "s", header.interface),
        (MEMBER, "s", header.member),
        (ERROR_NAME, "s", header.error_name),
    ];
    for (code, sig, value) in strings {
        if let Some(value) = value {
            w.field(code, sig, value);
        }
    }
    if let Some(serial) = header.reply_serial {
        w.pad(8);
        w.buf.push(REPLY_SERIAL);
        w.sig("u");
        w.u32(serial);
    }
    if header.unix_fds > 0 {
        w.pad(8);
        w.buf.push(UNIX_FDS);
        w.sig("u");
        w.u32(header.unix_fds);
    }
    if !signature.is_empty() {
        w.field(SIGNATURE, "g", &signature);
    }
    let fields_len = (w.buf.len() - fields_start) as u32;
    w.buf[12..16].copy_from_slice(&fields_len.to_le_bytes());
    w.pad(8);
    w.buf.extend_from_slice(&body.buf);
    w.buf
}

/// Total length of the message starting at `buf`, once its 16-byte fixed header is there.
pub(crate) fn message_len(buf: &[u8]) -> io::Result<Option<usize>> {
    if buf.len() < 16 {
        return Ok(None);
    }
    let endian = buf[0];
    let u32_at = |i: usize| {
        let b = [buf[i], buf[i + 1], buf[i + 2], buf[i + 3]];
        if endian == b'B' {
            u32::from_be_bytes(b)
        } else {
            u32::from_le_bytes(b)
        }
    };
    if endian != b'l' && endian != b'B' {
        return Err(invalid("bad endianness byte"));
    }
    let body = u32_at(4) as usize;
    let fields = u32_at(12) as usize;
    let total = (16 + fields).next_multiple_of(8) + body;
    if total > 1 << 27 {
        return Err(invalid("message too large"));
    }
    Ok(Some(total))
}

/// Decodes one complete message.
pub(crate) fn decode(buf: &[u8]) -> io::Result<Message> {
    decode_parts(buf, true)
}

/// Like [`decode`], without the body (left empty): for routing messages it passes on.
pub(crate) fn decode_header(buf: &[u8]) -> io::Result<Message> {
    decode_parts(buf, false)
}

fn decode_parts(buf: &[u8], with_body: bool) -> io::Result<Message> {
    let mut r = Reader {
        buf,
        pos: 0,
        big_endian: buf[0] == b'B',
    };
    r.pos = 1;
    let kind = r.byte()?;
    r.pos = 8;
    let serial = r.u32()?;
    r.pos = 12;
    let fields = r.value_of_sig("a(yv)")?;
    let mut msg = Message {
        kind,
        serial,
        reply_serial: None,
        path: None,
        interface: None,
        member: None,
        error_name: None,
        sender: None,
        destination: None,
        body: Vec::new(),
        unix_fds: 0,
        fds: Vec::new(),
    };
    let mut signature = String::new();
    if let Value::Array(fields) = fields {
        for field in fields {
            let Value::Struct(f) = field else { continue };
            let (Some(Value::Uint(code)), Some(value)) = (f.first(), f.get(1)) else {
                continue;
            };
            match (*code as u8, value.inner()) {
                (REPLY_SERIAL, Value::Uint(s)) => msg.reply_serial = Some(*s as u32),
                (UNIX_FDS, Value::Uint(n)) => msg.unix_fds = *n as u32,
                (PATH, Value::Str(s)) => msg.path = Some(s.clone()),
                (INTERFACE, Value::Str(s)) => msg.interface = Some(s.clone()),
                (SENDER, Value::Str(s)) => msg.sender = Some(s.clone()),
                (DESTINATION, Value::Str(s)) => msg.destination = Some(s.clone()),
                (MEMBER, Value::Str(s)) => msg.member = Some(s.clone()),
                (ERROR_NAME, Value::Str(s)) => msg.error_name = Some(s.clone()),
                (SIGNATURE, Value::Str(s)) => signature = s.clone(),
                _ => {}
            }
        }
    }
    if !with_body {
        return Ok(msg);
    }
    r.align(8)?;
    let mut sig = signature.as_bytes();
    while !sig.is_empty() {
        let (one, rest) = split_single(sig)?;
        msg.body.push(r.value(one)?);
        sig = rest;
    }
    Ok(msg)
}

fn invalid(msg: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, format!("D-Bus: {msg}"))
}

/// Splits the first complete type off a signature.
fn split_single(sig: &[u8]) -> io::Result<(&[u8], &[u8])> {
    let end = single_len(sig)?;
    Ok(sig.split_at(end))
}

fn single_len(sig: &[u8]) -> io::Result<usize> {
    match sig.first() {
        Some(b'a') => Ok(1 + single_len(&sig[1..])?),
        Some(&open @ (b'(' | b'{')) => {
            let close = if open == b'(' { b')' } else { b'}' };
            let mut i = 1;
            while sig.get(i) != Some(&close) {
                if i >= sig.len() {
                    return Err(invalid("unterminated signature"));
                }
                i += single_len(&sig[i..])?;
            }
            Ok(i + 1)
        }
        Some(_) => Ok(1),
        None => Err(invalid("empty signature")),
    }
}

struct Reader<'a> {
    buf: &'a [u8],
    pos: usize,
    big_endian: bool,
}

impl Reader<'_> {
    fn align(&mut self, align: usize) -> io::Result<()> {
        self.pos = self.pos.next_multiple_of(align);
        if self.pos > self.buf.len() {
            return Err(invalid("truncated message"));
        }
        Ok(())
    }

    fn take<const N: usize>(&mut self) -> io::Result<[u8; N]> {
        self.align(N)?;
        let bytes = self
            .buf
            .get(self.pos..self.pos + N)
            .ok_or_else(|| invalid("truncated message"))?;
        self.pos += N;
        let mut out: [u8; N] = bytes.try_into().unwrap();
        if self.big_endian {
            out.reverse();
        }
        Ok(out)
    }

    fn byte(&mut self) -> io::Result<u8> {
        Ok(self.take::<1>()?[0])
    }

    fn u32(&mut self) -> io::Result<u32> {
        Ok(u32::from_le_bytes(self.take()?))
    }

    fn bytes_str(&mut self, len: usize) -> io::Result<String> {
        let bytes = self
            .buf
            .get(self.pos..self.pos + len)
            .ok_or_else(|| invalid("truncated string"))?;
        self.pos += len + 1; // trailing NUL
        String::from_utf8(bytes.to_vec()).map_err(|_| invalid("string is not UTF-8"))
    }

    fn value_of_sig(&mut self, sig: &str) -> io::Result<Value> {
        self.value(sig.as_bytes())
    }

    fn value(&mut self, sig: &[u8]) -> io::Result<Value> {
        Ok(match sig[0] {
            b'y' => Value::Uint(self.byte()? as u64),
            b'b' => Value::Bool(self.u32()? != 0),
            b'n' => Value::Int(i16::from_le_bytes(self.take()?) as i64),
            b'q' => Value::Uint(u16::from_le_bytes(self.take()?) as u64),
            b'i' => Value::Int(i32::from_le_bytes(self.take()?) as i64),
            b'u' | b'h' => Value::Uint(self.u32()? as u64),
            b'x' => Value::Int(i64::from_le_bytes(self.take()?)),
            b't' => Value::Uint(u64::from_le_bytes(self.take()?)),
            b'd' => Value::Double(f64::from_le_bytes(self.take()?)),
            b's' | b'o' => {
                let len = self.u32()? as usize;
                Value::Str(self.bytes_str(len)?)
            }
            b'g' => {
                let len = self.byte()? as usize;
                Value::Str(self.bytes_str(len)?)
            }
            b'v' => {
                let len = self.byte()? as usize;
                let inner = self.bytes_str(len)?;
                let (one, rest) = split_single(inner.as_bytes())?;
                if !rest.is_empty() {
                    return Err(invalid("variant holds more than one type"));
                }
                Value::Variant(Box::new(self.value(one)?))
            }
            b'a' => {
                let len = self.u32()? as usize;
                let elem = &sig[1..];
                self.align(alignment(elem[0]))?;
                let end = self.pos + len;
                if end > self.buf.len() {
                    return Err(invalid("truncated array"));
                }
                let mut items = Vec::new();
                while self.pos < end {
                    items.push(self.value(elem)?);
                }
                Value::Array(items)
            }
            b'(' | b'{' => {
                self.align(8)?;
                let mut fields = Vec::new();
                let mut inner = &sig[1..single_len(sig)? - 1];
                while !inner.is_empty() {
                    let (one, rest) = split_single(inner)?;
                    fields.push(self.value(one)?);
                    inner = rest;
                }
                Value::Struct(fields)
            }
            other => return Err(invalid(&format!("unsupported type '{}'", other as char))),
        })
    }
}

fn alignment(code: u8) -> usize {
    match code {
        b'y' | b'g' | b'v' => 1,
        b'n' | b'q' => 2,
        b'x' | b't' | b'd' | b'(' | b'{' => 8,
        _ => 4,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(args: &[Arg]) -> Vec<u8> {
        encode(
            &Header {
                kind: METHOD_CALL,
                serial: 7,
                path: Some("/org/freedesktop/Notifications"),
                interface: Some("org.freedesktop.Notifications"),
                member: Some("Notify"),
                destination: Some("org.freedesktop.Notifications"),
                ..Header::default()
            },
            args,
        )
    }

    #[test]
    fn method_call_round_trips() {
        let msg = call(&[Arg::StrArray(&["org.freedesktop.appearance", "x"])]);
        assert_eq!(message_len(&msg).unwrap(), Some(msg.len()));
        let decoded = decode(&msg).unwrap();
        assert_eq!(decoded.kind, METHOD_CALL);
        assert_eq!(decoded.serial, 7);
        assert_eq!(decoded.member.as_deref(), Some("Notify"));
        assert_eq!(
            decoded.path.as_deref(),
            Some("/org/freedesktop/Notifications")
        );
        assert_eq!(
            decoded.body,
            [Value::Array(vec![
                Value::Str("org.freedesktop.appearance".into()),
                Value::Str("x".into())
            ])]
        );
    }

    #[test]
    fn notify_arguments_round_trip() {
        // `Notify`'s signature `susssasa{sv}i`, with every hint type it uses: a byte, a
        // bool, an int, a string and the `(iiibiiay)` image struct (2x1 RGBA pixels).
        let pixels = [1u8, 2, 3, 4, 5, 6, 7, 8];
        let image = Arg::Struct(vec![
            Arg::I32(2),
            Arg::I32(1),
            Arg::I32(8),
            Arg::Bool(true),
            Arg::I32(8),
            Arg::I32(4),
            Arg::Bytes(&pixels),
        ]);
        let msg = call(&[
            Arg::Str("app"),
            Arg::U32(3),
            Arg::Str(""),
            Arg::Str("title"),
            Arg::Str("body"),
            Arg::StrArray(&["default", "Open"]),
            Arg::Dict(vec![
                ("urgency", Arg::Byte(2)),
                ("resident", Arg::Bool(true)),
                ("value", Arg::I32(-5)),
                ("category", Arg::Str("im.received")),
                ("image-data", image),
            ]),
            Arg::I32(-1),
        ]);
        assert_eq!(message_len(&msg).unwrap(), Some(msg.len()));
        let body = decode(&msg).unwrap().body;
        let s = |v: &str| Value::Str(v.into());
        let entry = |k: &str, v: Value| Value::Struct(vec![s(k), Value::Variant(Box::new(v))]);
        let image = Value::Struct(vec![
            Value::Int(2),
            Value::Int(1),
            Value::Int(8),
            Value::Bool(true),
            Value::Int(8),
            Value::Int(4),
            Value::Array(pixels.iter().map(|&b| Value::Uint(b as u64)).collect()),
        ]);
        assert_eq!(
            body,
            [
                s("app"),
                Value::Uint(3),
                s(""),
                s("title"),
                s("body"),
                Value::Array(vec![s("default"), s("Open")]),
                Value::Array(vec![
                    entry("urgency", Value::Uint(2)),
                    entry("resident", Value::Bool(true)),
                    entry("value", Value::Int(-5)),
                    entry("category", s("im.received")),
                    entry("image-data", image),
                ]),
                Value::Int(-1),
            ]
        );
    }

    #[test]
    fn empty_containers_round_trip() {
        let msg = call(&[Arg::StrArray(&[]), Arg::Dict(vec![]), Arg::Byte(1)]);
        assert_eq!(
            decode(&msg).unwrap().body,
            [Value::Array(vec![]), Value::Array(vec![]), Value::Uint(1)]
        );
    }

    #[test]
    fn variants_and_wide_numbers_round_trip() {
        // MPRIS `Metadata` as a `Properties.Get` reply: a variant holding an `a{sv}` with an
        // object path, an `x` and a string array, then a `d` and an error name.
        let msg = encode(
            &Header {
                kind: ERROR,
                serial: 3,
                error_name: Some("org.freedesktop.DBus.Error.UnknownMethod"),
                reply_serial: Some(1),
                ..Header::default()
            },
            &[
                Arg::Variant(Box::new(Arg::Dict(vec![
                    ("mpris:trackid", Arg::ObjectPath("/t/1")),
                    ("mpris:length", Arg::I64(-3_000_000_000)),
                    ("xesam:artist", Arg::StrArray(&["a"])),
                ]))),
                Arg::F64(1.5),
            ],
        );
        let decoded = decode(&msg).unwrap();
        assert_eq!(
            decoded.error_name.as_deref(),
            Some("org.freedesktop.DBus.Error.UnknownMethod")
        );
        let s = |v: &str| Value::Str(v.into());
        let entry = |k: &str, v: Value| Value::Struct(vec![s(k), Value::Variant(Box::new(v))]);
        assert_eq!(
            decoded.body,
            [
                Value::Variant(Box::new(Value::Array(vec![
                    entry("mpris:trackid", s("/t/1")),
                    entry("mpris:length", Value::Int(-3_000_000_000)),
                    entry("xesam:artist", Value::Array(vec![s("a")])),
                ]))),
                Value::Double(1.5),
            ]
        );
    }

    #[test]
    fn typed_arrays_and_entries_round_trip() {
        // AT-SPI shapes: `a(so)`, an empty `au`, `a{ss}` and `a(ua(so))`.
        let reference = |path| Arg::Struct(vec![Arg::Str(":1.2"), Arg::ObjectPath(path)]);
        let msg = call(&[
            Arg::Array("(so)", vec![reference("/a"), reference("/b")]),
            Arg::Array("u", vec![]),
            Arg::Array(
                "{ss}",
                vec![Arg::Entry(Box::new((Arg::Str("k"), Arg::Str("v"))))],
            ),
            Arg::Array(
                "(ua(so))",
                vec![Arg::Struct(vec![
                    Arg::U32(2),
                    Arg::Array("(so)", vec![reference("/c")]),
                ])],
            ),
        ]);
        let s = |v: &str| Value::Str(v.into());
        let reference = |path| Value::Struct(vec![s(":1.2"), s(path)]);
        assert_eq!(
            decode(&msg).unwrap().body,
            [
                Value::Array(vec![reference("/a"), reference("/b")]),
                Value::Array(vec![]),
                Value::Array(vec![Value::Struct(vec![s("k"), s("v")])]),
                Value::Array(vec![Value::Struct(vec![
                    Value::Uint(2),
                    Value::Array(vec![reference("/c")]),
                ])]),
            ]
        );
    }

    #[test]
    fn reply_carries_reply_serial() {
        let msg = encode(
            &Header {
                kind: METHOD_RETURN,
                serial: 2,
                destination: Some(":1.5"),
                reply_serial: Some(41),
                ..Header::default()
            },
            &[Arg::U32(9)],
        );
        let decoded = decode(&msg).unwrap();
        assert_eq!(decoded.kind, METHOD_RETURN);
        assert_eq!(decoded.reply_serial, Some(41));
        assert_eq!(decoded.body, [Value::Uint(9)]);
    }

    #[test]
    fn decodes_nested_containers() {
        // Body of signature `a{sv}` holding {"c": (ddd) (0.5, 0.25, 1.0)} after a byte and
        // a u32, exercising alignment of arrays, dict entries and structs.
        let mut b = Writer { buf: Vec::new() };
        b.buf.push(3); // y
        b.u32(9); // u
        b.u32(0); // array length, patched
        let len_at = b.buf.len() - 4;
        b.pad(8);
        let start = b.buf.len();
        b.str("c");
        b.sig("(ddd)");
        b.pad(8);
        for d in [0.5f64, 0.25, 1.0] {
            b.buf.extend_from_slice(&d.to_le_bytes());
        }
        let len = (b.buf.len() - start) as u32;
        b.buf[len_at..len_at + 4].copy_from_slice(&len.to_le_bytes());

        let mut r = Reader {
            buf: &b.buf,
            pos: 0,
            big_endian: false,
        };
        assert_eq!(r.value(b"y").unwrap(), Value::Uint(3));
        assert_eq!(r.value(b"u").unwrap(), Value::Uint(9));
        let dict = r.value(b"a{sv}").unwrap();
        let expected = Value::Array(vec![Value::Struct(vec![
            Value::Str("c".into()),
            Value::Variant(Box::new(Value::Struct(vec![
                Value::Double(0.5),
                Value::Double(0.25),
                Value::Double(1.0),
            ]))),
        ])]);
        assert_eq!(dict, expected);
        assert_eq!(r.pos, b.buf.len());
    }

    #[test]
    fn rejects_truncated_input() {
        let mut r = Reader {
            buf: &[5, 0, 0, 0, b'a'],
            pos: 0,
            big_endian: false,
        };
        assert!(r.value(b"s").is_err());
    }
}
