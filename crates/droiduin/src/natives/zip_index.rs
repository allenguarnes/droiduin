//! A compact index of a mapped zip file's entries: APKs (`resources`) and translated class
//! jars (`class_jar`).
//!
//! A general zip reader keeps a parsed record per entry (name, times, extra fields, offsets:
//! some 200-400 bytes each): 1.3 MB for framework-res.apk's 8,226 entries, up to 2 MB more
//! for a large app's APK and 2.5-3.5 MB for its classes.jar (11,500-16,300 entries), in every
//! app process. The file stays mapped while it is open, so [`ZipIndex`] keeps 8 bytes per
//! entry, a hash of its name and where its central directory record is, sorted by hash, and
//! reads the rest from the mapped central directory on each lookup (a page or two of the
//! file, shared by every process that maps it). [`ZipIndex::new_local`] keys entries by their
//! local file header instead, which lies just before the entry's data: a lookup then reads
//! no central directory page, which a class jar (looked up thousands of times at startup,
//! its pages released after reads) would otherwise fault back in, 1-2 MB of it.
//!
//! As Android's `libziparchive`, names are compared as bytes, and of entries with the same
//! name the last one counts. Stored and deflated entries can be read; an encrypted entry or
//! another method is an error at read. Checksums are not verified: an installed APK was
//! verified against its signature.
//!
//! Format: PKWARE APPNOTE.TXT 6.3.10, sections 4.3.7 (local file header), 4.3.12 (central
//! directory header), 4.3.14-4.3.16 (end of central directory, with zip64) and 4.5.3 (zip64
//! extended information).

use std::io::{self, Read};
use std::ops::Range;

use flate2::read::DeflateDecoder;

const LOCAL_HEADER: u32 = 0x0403_4b50;
const CENTRAL_HEADER: u32 = 0x0201_4b50;
const END: u32 = 0x0605_4b50;
const END64_LOCATOR: u32 = 0x0706_4b50;
const END64: u32 = 0x0606_4b50;
const END_LEN: usize = 22;
const CENTRAL_LEN: usize = 46;
const LOCAL_LEN: usize = 30;
const ZIP64_EXTRA: u16 = 1;
const STORED: u16 = 0;
const DEFLATED: u16 = 8;

/// The entries of one zip file; every method takes the file's bytes again.
pub(super) struct ZipIndex {
    /// `(name hash, record offset within the central directory)`, sorted; with `local`,
    /// `(name hash, local file header offset in the file)`.
    entries: Box<[(u32, u32)]>,
    /// The central directory's records in the file.
    directory: Range<usize>,
    local: bool,
}

/// One entry, from its central directory record.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) struct Entry {
    method: u16,
    encrypted: bool,
    compressed: u64,
    /// The uncompressed size.
    pub size: u64,
    /// Where its local file header is.
    header: u64,
}

fn u16_at(b: &[u8], at: usize) -> Option<u16> {
    Some(u16::from_le_bytes(b.get(at..at + 2)?.try_into().ok()?))
}

fn u32_at(b: &[u8], at: usize) -> Option<u32> {
    Some(u32::from_le_bytes(b.get(at..at + 4)?.try_into().ok()?))
}

fn u64_at(b: &[u8], at: usize) -> Option<u64> {
    Some(u64::from_le_bytes(b.get(at..at + 8)?.try_into().ok()?))
}

/// FNV-1a.
fn hash(name: &[u8]) -> u32 {
    name.iter().fold(0x811c_9dc5, |h, &b| {
        (h ^ u32::from(b)).wrapping_mul(0x0100_0193)
    })
}

/// The central directory's range and entry count, from the end record (the last one whose
/// comment ends the file) or its zip64 counterpart.
fn directory(bytes: &[u8]) -> Option<(Range<usize>, u64)> {
    let last = bytes.len().checked_sub(END_LEN)?;
    let first = last.saturating_sub(usize::from(u16::MAX));
    let end = (first..=last).rev().find(|&at| {
        u32_at(bytes, at) == Some(END)
            && u16_at(bytes, at + 20)
                .is_some_and(|comment| at + END_LEN + usize::from(comment) == bytes.len())
    })?;
    let mut count = u64::from(u16_at(bytes, end + 10)?);
    let mut size = u64::from(u32_at(bytes, end + 12)?);
    let mut start = u64::from(u32_at(bytes, end + 16)?);
    if count == u64::from(u16::MAX) || size == u64::from(u32::MAX) || start == u64::from(u32::MAX) {
        let locator = end.checked_sub(20)?;
        if u32_at(bytes, locator)? != END64_LOCATOR {
            return None;
        }
        let end64 = usize::try_from(u64_at(bytes, locator + 8)?).ok()?;
        if u32_at(bytes, end64)? != END64 {
            return None;
        }
        count = u64_at(bytes, end64 + 32)?;
        size = u64_at(bytes, end64 + 40)?;
        start = u64_at(bytes, end64 + 48)?;
    }
    let start = usize::try_from(start).ok()?;
    let stop = start.checked_add(usize::try_from(size).ok()?)?;
    (stop <= end && size <= u64::from(u32::MAX)).then_some((start..stop, count))
}

/// The length of the record at `at` of the central directory `dir`, and its name.
fn record(dir: &[u8], at: usize) -> Option<(usize, &[u8])> {
    if u32_at(dir, at)? != CENTRAL_HEADER {
        return None;
    }
    let name = usize::from(u16_at(dir, at + 28)?);
    let extra = usize::from(u16_at(dir, at + 30)?);
    let comment = usize::from(u16_at(dir, at + 32)?);
    let len = CENTRAL_LEN + name + extra + comment;
    dir.get(at..at + len)?;
    Some((len, &dir[at + CENTRAL_LEN..at + CENTRAL_LEN + name]))
}

impl ZipIndex {
    /// Indexes the zip file `bytes`.
    pub(super) fn new(bytes: &[u8]) -> Result<ZipIndex, &'static str> {
        let (directory, count) = directory(bytes).ok_or("no zip central directory")?;
        let dir = &bytes[directory.clone()];
        // Each record takes at least its fixed part: a lying count can't size the index.
        let mut entries = Vec::with_capacity(
            usize::try_from(count)
                .unwrap_or(0)
                .min(dir.len() / CENTRAL_LEN),
        );
        let mut at = 0;
        for _ in 0..count {
            let (len, name) = record(dir, at).ok_or("bad zip central directory record")?;
            entries.push((hash(name), at as u32));
            at += len;
        }
        entries.sort_unstable();
        Ok(ZipIndex {
            entries: entries.into_boxed_slice(),
            directory,
            local: false,
        })
    }

    /// Indexes the zip file `bytes` by local file headers, when each entry's local header
    /// has its name and sizes (no data descriptor, no zip64) and agrees with its central
    /// directory record; else as [`new`](Self::new).
    pub(super) fn new_local(bytes: &[u8]) -> Result<ZipIndex, &'static str> {
        let mut index = ZipIndex::new(bytes)?;
        let dir = &bytes[index.directory.clone()];
        let local: Option<Vec<(u32, u32)>> = index
            .entries
            .iter()
            .map(|&(h, at)| {
                let (_, name) = record(dir, at as usize)?;
                let entry = Entry::read(dir, at as usize)?;
                let header = u32::try_from(entry.header).ok()?;
                let found = Entry::read_local(bytes, header as usize, name)?;
                (found == entry && u16_at(bytes, header as usize + 6)? & 8 == 0)
                    .then_some((h, header))
            })
            .collect();
        if let Some(local) = local {
            index.entries = local.into_boxed_slice();
            index.local = true;
        }
        Ok(index)
    }

    /// The entry called `name`: the last one of that name.
    pub(super) fn find(&self, bytes: &[u8], name: &str) -> Option<Entry> {
        let wanted = hash(name.as_bytes());
        let first = self.entries.partition_point(|&(h, _)| h < wanted);
        let same = self.entries[first..]
            .iter()
            .take_while(|&&(h, _)| h == wanted);
        if self.local {
            return same
                .filter_map(|&(_, at)| Entry::read_local(bytes, at as usize, name.as_bytes()))
                .last();
        }
        let dir = bytes.get(self.directory.clone())?;
        same.filter(|&&(_, at)| record(dir, at as usize).is_some_and(|(_, n)| n == name.as_bytes()))
            .last()
            .and_then(|&(_, at)| Entry::read(dir, at as usize))
    }

    /// Every entry's name, in the central directory's order.
    pub(super) fn names<'a>(&self, bytes: &'a [u8]) -> impl Iterator<Item = &'a [u8]> {
        let dir = bytes.get(self.directory.clone()).unwrap_or_default();
        let mut at = 0;
        std::iter::from_fn(move || {
            let (len, name) = record(dir, at)?;
            at += len;
            Some(name)
        })
        .take(self.entries.len())
    }
}

impl Entry {
    /// The entry whose local file header is at `at`, if it is named `name` (sizes as the
    /// header has them: zero for an entry with a data descriptor).
    fn read_local(bytes: &[u8], at: usize, name: &[u8]) -> Option<Entry> {
        if u32_at(bytes, at)? != LOCAL_HEADER {
            return None;
        }
        let len = usize::from(u16_at(bytes, at + 26)?);
        (bytes.get(at + LOCAL_LEN..at + LOCAL_LEN + len)? == name).then_some(())?;
        Some(Entry {
            method: u16_at(bytes, at + 8)?,
            encrypted: u16_at(bytes, at + 6)? & 1 != 0,
            compressed: u64::from(u32_at(bytes, at + 18)?),
            size: u64::from(u32_at(bytes, at + 22)?),
            header: at as u64,
        })
    }

    /// The record at `at` of the central directory `dir` (checked by [`record`] before).
    fn read(dir: &[u8], at: usize) -> Option<Entry> {
        let name = usize::from(u16_at(dir, at + 28)?);
        let extra = usize::from(u16_at(dir, at + 30)?);
        let mut entry = Entry {
            method: u16_at(dir, at + 10)?,
            encrypted: u16_at(dir, at + 8)? & 1 != 0,
            compressed: u64::from(u32_at(dir, at + 20)?),
            size: u64::from(u32_at(dir, at + 24)?),
            header: u64::from(u32_at(dir, at + 42)?),
        };
        // Zip64: the fields that are all ones are in the extra field, in this order.
        let mut fields = dir.get(at + CENTRAL_LEN + name..at + CENTRAL_LEN + name + extra)?;
        while let (Some(id), Some(len)) = (u16_at(fields, 0), u16_at(fields, 2)) {
            let body = fields.get(4..4 + usize::from(len))?;
            if id == ZIP64_EXTRA {
                let mut next = 0;
                for value in [&mut entry.size, &mut entry.compressed, &mut entry.header] {
                    if *value == u64::from(u32::MAX) {
                        *value = u64_at(body, next)?;
                        next += 8;
                    }
                }
                break;
            }
            fields = &fields[4 + usize::from(len)..];
        }
        Some(entry)
    }

    /// Where the entry's data is in the file, when it is stored uncompressed.
    pub(super) fn stored(&self, bytes: &[u8]) -> Option<Range<usize>> {
        (self.method == STORED && !self.encrypted)
            .then(|| self.data(bytes))
            .flatten()
    }

    /// The entry's data as it is in the file: after its local header's name and extra field.
    fn data(&self, bytes: &[u8]) -> Option<Range<usize>> {
        let header = usize::try_from(self.header).ok()?;
        if u32_at(bytes, header)? != LOCAL_HEADER {
            return None;
        }
        let start = header
            + LOCAL_LEN
            + usize::from(u16_at(bytes, header + 26)?)
            + usize::from(u16_at(bytes, header + 28)?);
        let end = start.checked_add(usize::try_from(self.compressed).ok()?)?;
        (end <= bytes.len()).then_some(start..end)
    }

    /// The size of the entry's data in the file.
    pub(super) fn compressed_size(&self) -> u64 {
        self.compressed
    }

    /// Where the entry's data is in the file, and whether it is deflated (else stored).
    pub(super) fn contents(&self, bytes: &[u8]) -> io::Result<(Range<usize>, bool)> {
        let data = self
            .data(bytes)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "bad zip local header"))?;
        match (self.method, self.encrypted) {
            (STORED, false) => Ok((data, false)),
            (DEFLATED, false) => Ok((data, true)),
            _ => Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "zip entry encrypted or of an unsupported method",
            )),
        }
    }

    /// A reader of the entry's uncompressed bytes.
    pub(super) fn reader<'a>(&self, bytes: &'a [u8]) -> io::Result<EntryReader<'a>> {
        let (data, deflated) = self.contents(bytes)?;
        let data = &bytes[data];
        Ok(match deflated {
            false => EntryReader::Stored(data),
            true => EntryReader::Deflated(DeflateDecoder::new(data).take(self.size)),
        })
    }
}

/// Reads an entry's uncompressed bytes ([`Entry::reader`]).
pub(super) enum EntryReader<'a> {
    Stored(&'a [u8]),
    Deflated(io::Take<DeflateDecoder<&'a [u8]>>),
}

impl Read for EntryReader<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        match self {
            EntryReader::Stored(data) => data.read(buf),
            EntryReader::Deflated(decoder) => decoder.read(buf),
        }
    }
}

#[cfg(test)]
mod tests {
    use std::io::{Cursor, Write};

    use zip::write::SimpleFileOptions;
    use zip::{CompressionMethod, ZipWriter};

    use super::*;

    fn archive(entries: &[(&str, &[u8], CompressionMethod)], large: bool) -> Vec<u8> {
        let mut w = ZipWriter::new(Cursor::new(Vec::new()));
        for (name, data, method) in entries {
            let options = SimpleFileOptions::default()
                .compression_method(*method)
                .large_file(large);
            w.start_file(*name, options).unwrap();
            w.write_all(data).unwrap();
        }
        w.finish().unwrap().into_inner()
    }

    fn contents(bytes: &[u8], index: &ZipIndex, name: &str) -> Option<Vec<u8>> {
        let mut out = Vec::new();
        index
            .find(bytes, name)?
            .reader(bytes)
            .unwrap()
            .read_to_end(&mut out)
            .unwrap();
        Some(out)
    }

    #[test]
    fn finds_and_reads_stored_and_deflated_entries() {
        let text = b"hello hello hello hello hello hello".repeat(40);
        let bytes = archive(
            &[
                ("res/a.xml", b"stored bytes", CompressionMethod::Stored),
                ("assets/dir/b.txt", &text, CompressionMethod::Deflated),
                ("empty", b"", CompressionMethod::Stored),
            ],
            false,
        );
        let index = ZipIndex::new(&bytes).unwrap();
        let local = ZipIndex::new_local(&bytes).unwrap();
        assert!(local.local);
        for name in [
            "res/a.xml",
            "assets/dir/b.txt",
            "empty",
            "res/a.xm",
            "missing",
        ] {
            assert_eq!(local.find(&bytes, name), index.find(&bytes, name));
        }
        assert_eq!(
            contents(&bytes, &index, "res/a.xml").unwrap(),
            b"stored bytes"
        );
        assert_eq!(contents(&bytes, &index, "assets/dir/b.txt").unwrap(), text);
        assert_eq!(contents(&bytes, &index, "empty").unwrap(), b"");
        assert_eq!(index.find(&bytes, "res/a.xm"), None);
        assert_eq!(index.find(&bytes, "missing"), None);
        let a = index.find(&bytes, "res/a.xml").unwrap();
        assert_eq!(&bytes[a.stored(&bytes).unwrap()], b"stored bytes");
        let b = index.find(&bytes, "assets/dir/b.txt").unwrap();
        assert_eq!(b.stored(&bytes), None);
        assert_eq!(b.size, text.len() as u64);
        assert!(b.compressed_size() < b.size);
        let names: Vec<&[u8]> = index.names(&bytes).collect();
        assert_eq!(names, [&b"res/a.xml"[..], b"assets/dir/b.txt", b"empty"]);
    }

    #[test]
    fn agrees_with_the_zip_crate_on_many_entries() {
        let names: Vec<String> = (0..3000)
            .map(|i| format!("res/layout/item_{i}.xml"))
            .collect();
        let entries: Vec<(&str, &[u8], CompressionMethod)> = names
            .iter()
            .enumerate()
            .map(|(i, n)| {
                let method = if i % 2 == 0 {
                    CompressionMethod::Stored
                } else {
                    CompressionMethod::Deflated
                };
                (n.as_str(), n.as_bytes(), method)
            })
            .collect();
        let bytes = archive(&entries, false);
        let index = ZipIndex::new(&bytes).unwrap();
        let local = ZipIndex::new_local(&bytes).unwrap();
        let mut zip = zip::ZipArchive::new(Cursor::new(&bytes)).unwrap();
        for name in &names {
            let entry = index.find(&bytes, name).unwrap();
            assert_eq!(local.find(&bytes, name), Some(entry));
            let theirs = zip.by_name(name).unwrap();
            assert_eq!(entry.size, theirs.size());
            assert_eq!(entry.compressed_size(), theirs.compressed_size());
            assert_eq!(
                entry.data(&bytes).map(|r| r.start as u64),
                theirs.data_start()
            );
            drop(theirs);
            assert_eq!(contents(&bytes, &index, name).unwrap(), name.as_bytes());
        }
        assert_eq!(index.names(&bytes).count(), names.len());
    }

    #[test]
    fn reads_zip64_sizes() {
        let bytes = archive(
            &[("big", b"zip64 extra field", CompressionMethod::Stored)],
            true,
        );
        let index = ZipIndex::new(&bytes).unwrap();
        assert_eq!(
            contents(&bytes, &index, "big").unwrap(),
            b"zip64 extra field"
        );
        // Zip64 local headers keep their sizes in an extra field: indexed by the central
        // directory instead.
        let local = ZipIndex::new_local(&bytes).unwrap();
        assert!(!local.local);
        assert_eq!(local.find(&bytes, "big"), index.find(&bytes, "big"));
    }

    #[test]
    fn data_descriptors_index_by_the_central_directory() {
        let mut bytes = archive(&[("a", b"described", CompressionMethod::Stored)], false);
        // Flag the entry's sizes as following its data (bit 3), as a streamed writer does.
        bytes[6] |= 8;
        let local = ZipIndex::new_local(&bytes).unwrap();
        assert!(!local.local);
        assert_eq!(contents(&bytes, &local, "a").unwrap(), b"described");
    }

    #[test]
    fn the_last_entry_of_a_name_counts() {
        let one = archive(&[("a", b"first", CompressionMethod::Stored)], false);
        let mut both = archive(
            &[
                ("a", b"first", CompressionMethod::Stored),
                ("b", b"second", CompressionMethod::Stored),
            ],
            false,
        );
        // Rename the second entry to "a" in its local and central headers.
        let positions: Vec<usize> = both
            .windows(1)
            .enumerate()
            .filter(|(_, w)| w == b"b")
            .map(|(i, _)| i)
            .collect();
        for at in positions {
            let local = at >= LOCAL_LEN && u32_at(&both, at - LOCAL_LEN) == Some(LOCAL_HEADER);
            let central =
                at >= CENTRAL_LEN && u32_at(&both, at - CENTRAL_LEN) == Some(CENTRAL_HEADER);
            if local || central {
                both[at] = b'a';
            }
        }
        let index = ZipIndex::new(&both).unwrap();
        assert_eq!(contents(&both, &index, "a").unwrap(), b"second");
        let local = ZipIndex::new_local(&both).unwrap();
        assert!(local.local);
        assert_eq!(contents(&both, &local, "a").unwrap(), b"second");
        assert!(ZipIndex::new(&one).is_ok());
    }

    #[test]
    fn rejects_what_is_not_a_zip() {
        assert!(ZipIndex::new(b"").is_err());
        assert!(ZipIndex::new(&[0; 100]).is_err());
        let mut bytes = archive(&[("a", b"x", CompressionMethod::Stored)], false);
        let (dir, _) = directory(&bytes).unwrap();
        bytes[dir.start] = 0;
        assert!(ZipIndex::new(&bytes).is_err());
    }
}
