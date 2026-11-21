//! `ResChunk_header` walking and bounds-checked little-endian reads.
//!
//! Every resource file is a tree of chunks: a type, a header size, and a total
//! size. See `ResChunk_header` in AOSP `ResourceTypes.h`.

use crate::{Error, Result};

pub(crate) const RES_STRING_POOL_TYPE: u16 = 0x0001;
pub(crate) const RES_TABLE_TYPE: u16 = 0x0002;
pub(crate) const RES_XML_TYPE: u16 = 0x0003;
pub(crate) const RES_XML_START_ELEMENT_TYPE: u16 = 0x0102;
pub(crate) const RES_XML_END_ELEMENT_TYPE: u16 = 0x0103;
pub(crate) const RES_XML_CDATA_TYPE: u16 = 0x0104;
pub(crate) const RES_XML_RESOURCE_MAP_TYPE: u16 = 0x0180;
pub(crate) const RES_TABLE_PACKAGE_TYPE: u16 = 0x0200;
pub(crate) const RES_TABLE_TYPE_TYPE: u16 = 0x0201;
pub(crate) const RES_TABLE_TYPE_SPEC_TYPE: u16 = 0x0202;

pub(crate) fn u8_at(d: &[u8], off: usize) -> Option<u8> {
    d.get(off).copied()
}

pub(crate) fn u16_at(d: &[u8], off: usize) -> Option<u16> {
    match d.get(off..off.checked_add(2)?) {
        Some(&[a, b]) => Some(u16::from_le_bytes([a, b])),
        _ => None,
    }
}

pub(crate) fn u32_at(d: &[u8], off: usize) -> Option<u32> {
    match d.get(off..off.checked_add(4)?) {
        Some(&[a, b, c, e]) => Some(u32::from_le_bytes([a, b, c, e])),
        _ => None,
    }
}

/// One chunk: `data` spans the whole chunk, header included.
#[derive(Clone, Copy)]
pub(crate) struct Chunk<'a> {
    pub ty: u16,
    pub header_size: usize,
    pub data: &'a [u8],
    /// Absolute offset of the chunk in the input, for error messages.
    pub offset: usize,
}

impl<'a> Chunk<'a> {
    /// Parses the chunk at the start of `d`, whose absolute offset is `offset`.
    pub fn parse(d: &'a [u8], offset: usize) -> Result<Chunk<'a>> {
        let err = |what| Error::new(what, offset);
        let ty = u16_at(d, 0).ok_or(err("truncated chunk header"))?;
        let header_size = u16_at(d, 2).ok_or(err("truncated chunk header"))? as usize;
        let size = u32_at(d, 4).ok_or(err("truncated chunk header"))? as usize;
        if header_size < 8 || header_size > size {
            return Err(err("bad chunk header size"));
        }
        let data = d.get(..size).ok_or(err("chunk extends past its parent"))?;
        Ok(Chunk {
            ty,
            header_size,
            data,
            offset,
        })
    }

    pub fn header(&self) -> &'a [u8] {
        &self.data[..self.header_size]
    }

    pub fn err(&self, what: &'static str) -> Error {
        Error::new(what, self.offset)
    }

    /// Child chunks after the header.
    pub fn children(&self) -> Chunks<'a> {
        Chunks::new(self.data, self.header_size, self.offset)
    }
}

/// Iterator over consecutive chunks; yields one `Err` and then stops.
pub(crate) struct Chunks<'a> {
    data: &'a [u8],
    pos: usize,
    base: usize,
}

impl<'a> Chunks<'a> {
    /// Chunks in `data[pos..]`, where `data` starts at absolute offset `base`.
    pub fn new(data: &'a [u8], pos: usize, base: usize) -> Self {
        Chunks { data, pos, base }
    }

    /// Offset of the next chunk within `data`.
    pub fn pos(&self) -> usize {
        self.pos
    }
}

impl<'a> Iterator for Chunks<'a> {
    type Item = Result<Chunk<'a>>;

    fn next(&mut self) -> Option<Self::Item> {
        let rest = self.data.get(self.pos..).filter(|r| !r.is_empty())?;
        match Chunk::parse(rest, self.base + self.pos) {
            Ok(c) => {
                self.pos += c.data.len();
                Some(Ok(c))
            }
            Err(e) => {
                self.pos = self.data.len();
                Some(Err(e))
            }
        }
    }
}
