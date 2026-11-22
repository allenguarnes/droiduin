//! D-Bus message encoding (little-endian only) for the few messages the portal client sends,
//! and signature-driven decoding of any reply body.
//!
//! Spec: <https://dbus.freedesktop.org/doc/dbus-specification.html#message-protocol-marshaling>.
//! Unix fd passing is not supported (`h` decodes as its index).

use std::io;

/// A decoded D-Bus value. Integers of every width are widened to `i64`/`u64`.
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Value {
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
    pub(crate) fn inner(&self) -> &Value {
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
const SIGNATURE: u8 = 8;

/// An argument of an outgoing method call.
pub(crate) enum Arg<'a> {
    Str(&'a str),
    StrArray(&'a [&'a str]),
}

impl Arg<'_> {
    fn signature(&self) -> &'static str {
        match self {
            Arg::Str(_) => "s",
            Arg::StrArray(_) => "as",
        }
    }
}

/// A received message: the header fields this client needs, and the decoded body.
#[derive(Debug)]
pub(crate) struct Message {
    pub kind: u8,
    pub reply_serial: Option<u32>,
    pub interface: Option<String>,
    pub member: Option<String>,
    pub error_name: Option<String>,
    pub body: Vec<Value>,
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

    fn arg(&mut self, arg: &Arg) {
        match arg {
            Arg::Str(s) => self.str(s),
            Arg::StrArray(items) => {
                self.u32(0);
                let len_at = self.buf.len() - 4;
                let start = self.buf.len(); // strings align to 4, already aligned
                for s in *items {
                    self.str(s);
                }
                let len = (self.buf.len() - start) as u32;
                self.buf[len_at..len_at + 4].copy_from_slice(&len.to_le_bytes());
            }
        }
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

/// Encodes a method call.
pub(crate) fn method_call(
    serial: u32,
    destination: &str,
    path: &str,
    interface: &str,
    member: &str,
    args: &[Arg],
) -> Vec<u8> {
    let mut body = Writer { buf: Vec::new() };
    for arg in args {
        body.arg(arg);
    }
    let signature: String = args.iter().map(Arg::signature).collect();

    let mut w = Writer {
        buf: Vec::with_capacity(128 + body.buf.len()),
    };
    w.buf.extend_from_slice(&[b'l', METHOD_CALL, 0, 1]);
    w.u32(body.buf.len() as u32);
    w.u32(serial);
    w.u32(0); // header fields array length, patched below
    let fields_start = w.buf.len();
    w.field(PATH, "o", path);
    w.field(DESTINATION, "s", destination);
    w.field(INTERFACE, "s", interface);
    w.field(MEMBER, "s", member);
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
    let mut r = Reader {
        buf,
        pos: 0,
        big_endian: buf[0] == b'B',
    };
    r.pos = 1;
    let kind = r.byte()?;
    r.pos = 12;
    let fields = r.value_of_sig("a(yv)")?;
    let mut msg = Message {
        kind,
        reply_serial: None,
        interface: None,
        member: None,
        error_name: None,
        body: Vec::new(),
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
                (INTERFACE, Value::Str(s)) => msg.interface = Some(s.clone()),
                (MEMBER, Value::Str(s)) => msg.member = Some(s.clone()),
                (ERROR_NAME, Value::Str(s)) => msg.error_name = Some(s.clone()),
                (SIGNATURE, Value::Str(s)) => signature = s.clone(),
                _ => {}
            }
        }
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

    #[test]
    fn method_call_round_trips() {
        let msg = method_call(
            7,
            "org.freedesktop.portal.Desktop",
            "/org/freedesktop/portal/desktop",
            "org.freedesktop.portal.Settings",
            "ReadAll",
            &[Arg::StrArray(&["org.freedesktop.appearance", "x"])],
        );
        assert_eq!(message_len(&msg).unwrap(), Some(msg.len()));
        let decoded = decode(&msg).unwrap();
        assert_eq!(decoded.kind, METHOD_CALL);
        assert_eq!(decoded.member.as_deref(), Some("ReadAll"));
        assert_eq!(
            decoded.body,
            [Value::Array(vec![
                Value::Str("org.freedesktop.appearance".into()),
                Value::Str("x".into())
            ])]
        );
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
