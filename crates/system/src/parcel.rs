//! The few `android.os.Parcel` items the broker's activity manager (and host-side clients of
//! it, as `accounts`) read and write themselves: 32- and 64-bit integers, strings (UTF-16 with a
//! length prefix, NUL-terminated, padded to 4 bytes) and object references (an index into the
//! frame's object entries, -1 for null). Everything else in a request (the intent's own
//! parcel, which always comes last) is forwarded untouched.

/// Reads items from parcel data; a short or malformed parcel reads as `None`.
pub struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    pub fn new(data: &'a [u8]) -> Reader<'a> {
        Reader { data, pos: 0 }
    }

    /// Where the next item starts.
    pub fn pos(&self) -> usize {
        self.pos
    }

    /// Moves to `pos`, at or after the current position and within the data.
    pub fn skip_to(&mut self, pos: usize) -> Option<()> {
        if pos < self.pos || pos > self.data.len() {
            return None;
        }
        self.pos = pos;
        Some(())
    }

    pub fn int(&mut self) -> Option<i32> {
        let b = self.data.get(self.pos..self.pos + 4)?;
        self.pos += 4;
        Some(i32::from_le_bytes(b.try_into().ok()?))
    }

    pub fn long(&mut self) -> Option<i64> {
        let b = self.data.get(self.pos..self.pos + 8)?;
        self.pos += 8;
        Some(i64::from_le_bytes(b.try_into().ok()?))
    }

    /// A string; `Some(None)` for a null one.
    pub fn string(&mut self) -> Option<Option<String>> {
        let n = self.int()?;
        if n < 0 {
            return Some(None);
        }
        let n = n as usize;
        let bytes = (n + 1).checked_mul(2)?;
        let b = self.data.get(self.pos..self.pos.checked_add(bytes)?)?;
        self.pos += bytes.next_multiple_of(4);
        let units = b[..n * 2]
            .as_chunks::<2>()
            .0
            .iter()
            .map(|c| u16::from_le_bytes(*c));
        Some(Some(
            char::decode_utf16(units)
                .map(|c| c.unwrap_or('\u{fffd}'))
                .collect(),
        ))
    }

    /// An object reference: its entry index, `None` for null (`Some` of the outer option
    /// means the read itself worked).
    pub fn object(&mut self) -> Option<Option<usize>> {
        let i = self.int()?;
        Some((i >= 0).then_some(i as usize))
    }
}

/// Writes parcel items.
pub struct Writer {
    pub data: Vec<u8>,
}

impl Default for Writer {
    fn default() -> Writer {
        Writer::new()
    }
}

impl Writer {
    pub fn new() -> Writer {
        Writer {
            data: Vec::with_capacity(128),
        }
    }

    pub fn int(&mut self, v: i32) -> &mut Writer {
        self.data.extend_from_slice(&v.to_le_bytes());
        self
    }

    pub fn long(&mut self, v: i64) -> &mut Writer {
        self.data.extend_from_slice(&v.to_le_bytes());
        self
    }

    pub fn string(&mut self, s: Option<&str>) -> &mut Writer {
        let Some(s) = s else {
            return self.int(-1);
        };
        let start = self.data.len();
        self.int(0);
        let mut n = 0i32;
        for unit in s.encode_utf16() {
            self.data.extend_from_slice(&unit.to_le_bytes());
            n += 1;
        }
        self.data[start..start + 4].copy_from_slice(&n.to_le_bytes());
        self.data.extend_from_slice(&[0, 0]);
        while !self.data.len().is_multiple_of(4) {
            self.data.push(0);
        }
        self
    }

    /// A `Bundle` of strings, as `Parcel.writeBundle` writes one: its length, the magic,
    /// the count, then each key and value (`VAL_STRING`).
    pub fn string_bundle(&mut self, entries: &[(&str, &str)]) -> &mut Writer {
        const VAL_STRING: i32 = 0;
        self.bundle(entries, |w, v| _ = w.int(VAL_STRING).string(Some(v)))
    }

    /// A `Bundle` of booleans, as [`Writer::string_bundle`] (`VAL_BOOLEAN`).
    pub fn bool_bundle(&mut self, entries: &[(&str, bool)]) -> &mut Writer {
        const VAL_BOOLEAN: i32 = 9;
        self.bundle(entries, |w, v| _ = w.int(VAL_BOOLEAN).int((*v).into()))
    }

    /// A `Bundle` of ints, as [`Writer::string_bundle`] (`VAL_INTEGER`).
    pub fn int_bundle(&mut self, entries: &[(&str, i32)]) -> &mut Writer {
        const VAL_INTEGER: i32 = 1;
        self.bundle(entries, |w, v| _ = w.int(VAL_INTEGER).int(*v))
    }

    /// A `Bundle`: its length, the magic, the count, then each key and its value as `value`
    /// writes it (the type, then the value).
    fn bundle<T>(&mut self, entries: &[(&str, T)], value: impl Fn(&mut Writer, &T)) -> &mut Writer {
        const BUNDLE_MAGIC: i32 = 0x4C44_4E42;
        let length_at = self.data.len();
        self.int(-1).int(BUNDLE_MAGIC);
        let start = self.data.len();
        self.int(entries.len() as i32);
        for (k, v) in entries {
            self.string(Some(k));
            value(self, v);
        }
        let length = (self.data.len() - start) as i32;
        self.data[length_at..length_at + 4].copy_from_slice(&length.to_le_bytes());
        self
    }

    /// An object reference to entry `index` (`None`: null).
    pub fn object(&mut self, index: Option<usize>) -> &mut Writer {
        self.int(index.map_or(-1, |i| i as i32))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trips() {
        let mut w = Writer::new();
        w.int(7)
            .long(-1 << 40)
            .string(Some("héllo"))
            .string(None)
            .string(Some(""))
            .object(Some(2));
        let mut r = Reader::new(&w.data);
        assert_eq!(r.int(), Some(7));
        assert_eq!(r.long(), Some(-1 << 40));
        assert_eq!(r.string(), Some(Some("héllo".into())));
        assert_eq!(r.string(), Some(None));
        assert_eq!(r.string(), Some(Some(String::new())));
        assert_eq!(r.object(), Some(Some(2)));
        assert_eq!(r.int(), None);
        // A length past the end reads as nothing.
        let mut r = Reader::new(&[9, 0, 0, 0, b'a', 0]);
        assert_eq!(r.string(), None);
    }
}
