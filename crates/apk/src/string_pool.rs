//! `ResStringPool`: the string table shared by AXML files, resource tables,
//! and each package's type and key names.
//!
//! Strings are UTF-8 (`UTF8_FLAG`) or UTF-16, each prefixed by its length and
//! NUL-terminated. Style spans (`ResStringPool_span`) follow the strings. See
//! `ResStringPool_header` in AOSP `ResourceTypes.h`.

use std::fmt;

use crate::chunk::{Chunk, u16_at, u32_at};
use crate::{Error, Result};

const UTF8_FLAG: u32 = 1 << 8;
/// Index meaning "no string" (`ResStringPool_ref` of -1).
pub(crate) const NO_STRING: u32 = 0xFFFF_FFFF;

/// A parsed string pool borrowing the input bytes. Strings decode on access.
#[derive(Clone, Copy)]
pub struct StringPool<'a> {
    utf8: bool,
    count: u32,
    style_count: u32,
    /// `count` u32 offsets into `strings`, then `style_count` offsets into `styles`.
    offsets: &'a [u8],
    strings: &'a [u8],
    styles: &'a [u8],
    /// Absolute offset of `strings`, for errors.
    strings_offset: usize,
}

impl<'a> StringPool<'a> {
    pub(crate) fn parse(c: Chunk<'a>) -> Result<StringPool<'a>> {
        let h = c.header();
        let field = |off| u32_at(h, off).ok_or(c.err("truncated string pool header"));
        let count = field(8)?;
        let style_count = field(12)?;
        let flags = field(16)?;
        let strings_start = field(20)? as usize;
        let styles_start = field(24)? as usize;
        let n_offsets = count as usize + style_count as usize;
        let offsets = c
            .data
            .get(c.header_size..)
            .and_then(|d| d.get(..n_offsets.checked_mul(4)?))
            .ok_or(c.err("string pool offsets past chunk end"))?;
        let end = c.data.len();
        let (strings, styles) = if count == 0 {
            (&c.data[..0], &c.data[..0])
        } else {
            let strings_end = if style_count > 0 { styles_start } else { end };
            if strings_start < c.header_size + offsets.len() || strings_start > strings_end {
                return Err(c.err("bad string pool strings start"));
            }
            let strings = c
                .data
                .get(strings_start..strings_end)
                .ok_or(c.err("bad string pool styles start"))?;
            let styles = if style_count > 0 {
                &c.data[styles_start..]
            } else {
                &c.data[..0]
            };
            (strings, styles)
        };
        Ok(StringPool {
            utf8: flags & UTF8_FLAG != 0,
            count,
            style_count,
            offsets,
            strings,
            styles,
            strings_offset: c.offset + strings_start,
        })
    }

    /// An empty pool, for files that carry none.
    pub(crate) fn empty() -> StringPool<'static> {
        StringPool {
            utf8: true,
            count: 0,
            style_count: 0,
            offsets: &[],
            strings: &[],
            styles: &[],
            strings_offset: 0,
        }
    }

    pub fn len(&self) -> usize {
        self.count as usize
    }

    pub fn is_empty(&self) -> bool {
        self.count == 0
    }

    pub fn is_utf8(&self) -> bool {
        self.utf8
    }

    fn err(&self, what: &'static str, off: usize) -> Error {
        Error::new(what, self.strings_offset + off)
    }

    /// The stored bytes of string `index` (UTF-8, or UTF-16LE), unvalidated.
    fn raw(&self, index: u32) -> Result<&'a [u8]> {
        if index >= self.count {
            return Err(self.err("string index out of range", 0));
        }
        let off = u32_at(self.offsets, index as usize * 4).unwrap_or(u32::MAX) as usize;
        let d = self.strings;
        let bytes = if self.utf8 {
            // UTF-16 length, then UTF-8 byte length; each 1 or 2 bytes.
            let (_, p) = len8(d, off).ok_or(self.err("truncated string", off))?;
            let (n, p) = len8(d, p).ok_or(self.err("truncated string", off))?;
            d.get(p..p + n)
        } else {
            let (n, p) = len16(d, off).ok_or(self.err("truncated string", off))?;
            n.checked_mul(2).and_then(|b| d.get(p..p.checked_add(b)?))
        };
        bytes.ok_or(self.err("string past pool end", off))
    }

    /// String `index`. Errors when the index or the encoded string is out of bounds; UTF-8
    /// that is not valid decodes leniently (see [`PoolStr::Mutf8`]).
    pub fn get(&self, index: u32) -> Result<PoolStr<'a>> {
        let bytes = self.raw(index)?;
        if !self.utf8 {
            return Ok(PoolStr::Utf16(bytes));
        }
        // Older aapt wrote supplementary characters as two 3-byte surrogates (CESU-8),
        // which only the lenient decoder reads.
        Ok(match std::str::from_utf8(bytes) {
            Ok(s) => PoolStr::Utf8(s),
            Err(_) => PoolStr::Mutf8(bytes),
        })
    }

    /// Index of the first string equal to `s` (linear scan, no allocation).
    pub fn find(&self, s: &str) -> Option<u32> {
        if self.utf8 {
            (0..self.count).find(|&i| self.raw(i).is_ok_and(|b| b == s.as_bytes()))
        } else {
            (0..self.count).find(|&i| self.raw(i).is_ok_and(|b| PoolStr::Utf16(b) == *s))
        }
    }

    /// Style spans of string `index`; empty when the string has no style.
    pub fn spans(&self, index: u32) -> Result<Spans<'a>> {
        if index >= self.style_count {
            return Ok(Spans { data: &[], pos: 0 });
        }
        let at = (self.count + index) as usize * 4;
        let off = u32_at(self.offsets, at).unwrap_or(u32::MAX) as usize;
        if off > self.styles.len() {
            return Err(self.err("style offset past pool end", 0));
        }
        Ok(Spans {
            data: self.styles,
            pos: off,
        })
    }
}

fn len8(d: &[u8], p: usize) -> Option<(usize, usize)> {
    let b0 = *d.get(p)? as usize;
    if b0 & 0x80 != 0 {
        let b1 = *d.get(p + 1)? as usize;
        Some((((b0 & 0x7f) << 8) | b1, p + 2))
    } else {
        Some((b0, p + 1))
    }
}

fn len16(d: &[u8], p: usize) -> Option<(usize, usize)> {
    let w0 = u16_at(d, p)? as usize;
    if w0 & 0x8000 != 0 {
        let w1 = u16_at(d, p + 2)? as usize;
        Some((((w0 & 0x7fff) << 16) | w1, p + 4))
    } else {
        Some((w0, p + 2))
    }
}

/// A styled run of a string: tag name (a string index, e.g. `b` or
/// `font;size=12`) and the inclusive UTF-16 character range it covers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Span {
    pub name: u32,
    pub first_char: u32,
    pub last_char: u32,
}

/// Iterator over a string's [`Span`]s; yields one `Err` and stops on truncation.
pub struct Spans<'a> {
    data: &'a [u8],
    pos: usize,
}

impl Iterator for Spans<'_> {
    type Item = Result<Span>;

    fn next(&mut self) -> Option<Result<Span>> {
        if self.data.is_empty() {
            return None;
        }
        let p = self.pos;
        let name = u32_at(self.data, p);
        if name == Some(NO_STRING) {
            self.data = &[];
            return None;
        }
        let span = (|| {
            Some(Span {
                name: name?,
                first_char: u32_at(self.data, p + 4)?,
                last_char: u32_at(self.data, p + 8)?,
            })
        })();
        match span {
            Some(s) => {
                self.pos += 12;
                Some(Ok(s))
            }
            None => {
                self.data = &[];
                Some(Err(Error::new("truncated style span", p)))
            }
        }
    }
}

/// A pool string, borrowed in its stored encoding.
#[derive(Clone, Copy, Debug)]
pub enum PoolStr<'a> {
    Utf8(&'a str),
    /// Little-endian UTF-16 code units, possibly with unpaired surrogates.
    Utf16(&'a [u8]),
    /// UTF-8 bytes that are not valid UTF-8, decoded as AOSP's `utf8_to_utf16` does:
    /// surrogates encoded as 3-byte sequences (CESU-8) pass through as UTF-16 units, and
    /// malformed bytes become U+FFFD.
    Mutf8(&'a [u8]),
}

impl<'a> PoolStr<'a> {
    /// The string as `&str` when stored as UTF-8.
    pub fn as_str(&self) -> Option<&'a str> {
        match *self {
            PoolStr::Utf8(s) => Some(s),
            PoolStr::Utf16(_) | PoolStr::Mutf8(_) => None,
        }
    }

    /// UTF-16 code units, in either encoding.
    pub fn utf16(&self) -> impl Iterator<Item = u16> + 'a {
        let (s, w, m) = match *self {
            PoolStr::Utf8(s) => (s, &[][..], &[][..]),
            PoolStr::Utf16(w) => ("", w, &[][..]),
            PoolStr::Mutf8(m) => ("", &[][..], m),
        };
        s.encode_utf16()
            .chain(
                w.as_chunks::<2>()
                    .0
                    .iter()
                    .map(|c| u16::from_le_bytes([c[0], c[1]])),
            )
            .chain(Mutf8Units {
                bytes: m,
                low: None,
            })
    }

    /// Characters; unpaired surrogates become U+FFFD.
    pub fn chars(&self) -> impl Iterator<Item = char> + 'a {
        char::decode_utf16(self.utf16()).map(|c| c.unwrap_or(char::REPLACEMENT_CHARACTER))
    }

    pub fn is_empty(&self) -> bool {
        match *self {
            PoolStr::Utf8(s) => s.is_empty(),
            PoolStr::Utf16(w) | PoolStr::Mutf8(w) => w.is_empty(),
        }
    }
}

impl PartialEq<str> for PoolStr<'_> {
    fn eq(&self, other: &str) -> bool {
        match *self {
            PoolStr::Utf8(s) => s == other,
            PoolStr::Utf16(w) => {
                w.len() <= other.len() * 2 && self.utf16().eq(other.encode_utf16())
            }
            PoolStr::Mutf8(_) => self.utf16().eq(other.encode_utf16()),
        }
    }
}

impl PartialEq<&str> for PoolStr<'_> {
    fn eq(&self, other: &&str) -> bool {
        *self == **other
    }
}

impl fmt::Display for PoolStr<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match *self {
            PoolStr::Utf8(s) => f.write_str(s),
            PoolStr::Utf16(_) | PoolStr::Mutf8(_) => {
                self.chars().try_for_each(|c| fmt::Write::write_char(f, c))
            }
        }
    }
}

/// UTF-16 units of [`PoolStr::Mutf8`] bytes.
struct Mutf8Units<'a> {
    bytes: &'a [u8],
    /// The low surrogate of a 4-byte sequence, due next.
    low: Option<u16>,
}

impl Iterator for Mutf8Units<'_> {
    type Item = u16;

    fn next(&mut self) -> Option<u16> {
        if let Some(low) = self.low.take() {
            return Some(low);
        }
        let b = self.bytes;
        let lead = *b.first()?;
        let len = match lead {
            0x00..=0x7f => 1,
            0xc0..=0xdf => 2,
            0xe0..=0xef => 3,
            0xf0..=0xf7 => 4,
            _ => 0,
        };
        let cont = b
            .get(1..len)
            .filter(|c| c.iter().all(|&c| c & 0xc0 == 0x80));
        let Some(cont) = cont.filter(|_| len > 0) else {
            self.bytes = &b[1..];
            return Some(0xfffd);
        };
        self.bytes = &b[len..];
        let mut cp = u32::from(lead) & if len == 1 { 0x7f } else { 0x7f >> len };
        for &c in cont {
            cp = cp << 6 | u32::from(c & 0x3f);
        }
        if cp > 0xffff {
            let cp = cp - 0x10000;
            self.low = Some(0xdc00 | (cp & 0x3ff) as u16);
            return Some(0xd800 | (cp >> 10) as u16);
        }
        Some(cp as u16)
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Builds a string pool chunk. `styles[i]` lists spans of string `i`.
    pub(crate) fn build(strings: &[&str], utf8: bool, styles: &[&[(u32, u32, u32)]]) -> Vec<u8> {
        let mut data = Vec::new();
        let mut offs = Vec::new();
        for s in strings {
            offs.push(data.len() as u32);
            if utf8 {
                let n16 = s.encode_utf16().count();
                for n in [n16, s.len()] {
                    if n > 0x7f {
                        data.extend([0x80 | (n >> 8) as u8, n as u8]);
                    } else {
                        data.push(n as u8);
                    }
                }
                data.extend(s.as_bytes());
                data.push(0);
            } else {
                let w: Vec<u16> = s.encode_utf16().collect();
                assert!(w.len() <= 0x7fff);
                data.extend((w.len() as u16).to_le_bytes());
                w.iter().for_each(|c| data.extend(c.to_le_bytes()));
                data.extend([0, 0]);
            }
        }
        while data.len() % 4 != 0 {
            data.push(0);
        }
        let mut style_data = Vec::new();
        let mut style_offs = Vec::new();
        for spans in styles {
            style_offs.push(style_data.len() as u32);
            for &(n, a, b) in *spans {
                [n, a, b]
                    .iter()
                    .for_each(|v| style_data.extend(v.to_le_bytes()));
            }
            style_data.extend(NO_STRING.to_le_bytes());
        }
        if !styles.is_empty() {
            style_data.extend([0xff; 8]);
        }
        let header = 28u32;
        let n_off = (offs.len() + style_offs.len()) as u32 * 4;
        let strings_start = header + n_off;
        let styles_start = if styles.is_empty() {
            0
        } else {
            strings_start + data.len() as u32
        };
        let size = strings_start + data.len() as u32 + style_data.len() as u32;
        let mut out = Vec::new();
        out.extend(1u16.to_le_bytes());
        out.extend((header as u16).to_le_bytes());
        out.extend(size.to_le_bytes());
        out.extend((strings.len() as u32).to_le_bytes());
        out.extend((styles.len() as u32).to_le_bytes());
        out.extend((if utf8 { UTF8_FLAG } else { 0 }).to_le_bytes());
        out.extend(strings_start.to_le_bytes());
        out.extend(styles_start.to_le_bytes());
        offs.iter()
            .chain(&style_offs)
            .for_each(|o| out.extend(o.to_le_bytes()));
        out.extend(data);
        out.extend(style_data);
        out
    }

    fn parse(d: &[u8]) -> Result<StringPool<'_>> {
        StringPool::parse(Chunk::parse(d, 0)?)
    }

    #[test]
    fn utf8_and_utf16_round_trip() {
        let long = "x".repeat(300);
        let strings = ["", "hello", "héllo wörld", "😀", &long];
        for utf8 in [true, false] {
            let d = build(&strings, utf8, &[]);
            let p = parse(&d).unwrap();
            assert_eq!(p.len(), strings.len());
            assert_eq!(p.is_utf8(), utf8);
            for (i, s) in strings.iter().enumerate() {
                let got = p.get(i as u32).unwrap();
                assert!(got == *s, "{i}: {got}");
                assert_eq!(got.to_string(), *s);
            }
            assert_eq!(p.find("héllo wörld"), Some(2));
            assert_eq!(p.find("nope"), None);
            assert!(p.get(5).is_err());
        }
    }

    #[test]
    fn cesu8_strings_decode() {
        // "A™ 👋" with the emoji as two 3-byte surrogates (old aapt), then a stray byte.
        let s = PoolStr::Mutf8(b"A\xe2\x84\xa2 \xed\xa0\xbd\xed\xb1\x8b\xff");
        assert_eq!(s.to_string(), "A\u{2122} \u{1f44b}\u{fffd}");
        assert!(s == "A\u{2122} \u{1f44b}\u{fffd}");
        // A 4-byte sequence mixed in still decodes to its surrogate pair.
        assert_eq!(
            PoolStr::Mutf8(b"\xf0\x9f\x91\x8b\xc0").to_string(),
            "\u{1f44b}\u{fffd}"
        );
    }

    #[test]
    fn styles_parse() {
        let d = build(&["bold text", "plain", "b"], true, &[&[(2, 0, 3)], &[]]);
        let p = parse(&d).unwrap();
        let spans: Vec<Span> = p.spans(0).unwrap().map(|s| s.unwrap()).collect();
        assert_eq!(
            spans,
            [Span {
                name: 2,
                first_char: 0,
                last_char: 3
            }]
        );
        assert_eq!(p.spans(1).unwrap().count(), 0);
        assert_eq!(p.spans(2).unwrap().count(), 0);
    }

    #[test]
    fn truncation_never_panics() {
        let d = build(&["alpha", "beta", "gamma"], false, &[&[(0, 1, 2)]]);
        for n in 0..d.len() {
            if let Ok(p) = parse(&d[..n]) {
                for i in 0..4 {
                    let _ = p.get(i).map(|s| s.to_string());
                    let _ = p.spans(i).map(|s| s.count());
                }
            }
        }
    }
}
