//! Modified UTF-8 (JVMS §4.4.7): NUL is `C0 80`, and supplementary characters are
//! encoded as a UTF-16 surrogate pair, each half as a 3-byte sequence.

/// A string in MUTF-8 encoding, as stored in `CONSTANT_Utf8_info`.
///
/// Build it from a `&str` (encoded here) or from raw MUTF-8 bytes such as dex
/// string data, which may contain lone surrogates that `&str` cannot hold.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct JStr(Vec<u8>);

impl JStr {
    /// Wrap bytes that are already MUTF-8. They are stored as given.
    pub fn from_mutf8(bytes: impl Into<Vec<u8>>) -> Self {
        JStr(bytes.into())
    }

    pub fn as_bytes(&self) -> &[u8] {
        &self.0
    }
}

impl From<&str> for JStr {
    fn from(s: &str) -> Self {
        JStr(encode(s))
    }
}

impl From<String> for JStr {
    fn from(s: String) -> Self {
        JStr(encode(&s))
    }
}

/// Encode a Rust string as MUTF-8.
pub fn encode(s: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(s.len());
    let mut units = [0u16; 2];
    for c in s.chars() {
        for &u in c.encode_utf16(&mut units).iter() {
            push_unit(&mut out, u);
        }
    }
    out
}

fn push_unit(out: &mut Vec<u8>, u: u16) {
    match u {
        0x0001..=0x007F => out.push(u as u8),
        0x0000 | 0x0080..=0x07FF => {
            out.push(0xC0 | (u >> 6) as u8);
            out.push(0x80 | (u & 0x3F) as u8);
        }
        _ => {
            out.push(0xE0 | (u >> 12) as u8);
            out.push(0x80 | ((u >> 6) & 0x3F) as u8);
            out.push(0x80 | (u & 0x3F) as u8);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ascii_passes_through() {
        assert_eq!(encode("abc"), b"abc");
    }

    #[test]
    fn nul_is_two_bytes() {
        assert_eq!(encode("a\0b"), [b'a', 0xC0, 0x80, b'b']);
    }

    #[test]
    fn bmp_matches_utf8() {
        assert_eq!(encode("é€"), "é€".as_bytes());
    }

    #[test]
    fn supplementary_is_surrogate_pair() {
        // U+1F600 = D83D DE00
        assert_eq!(encode("😀"), [0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80]);
    }
}
