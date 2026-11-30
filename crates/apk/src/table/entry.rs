//! Type chunks (`ResTable_type`) and the entries they hold: dense, offset16,
//! and sparse entry indexes; full, compact, and complex (`ResTable_map_entry`)
//! entries. See AOSP `ResourceTypes.h`.

use crate::chunk::{Chunk, u8_at, u16_at, u32_at};
use crate::config::Config;
use crate::string_pool::{PoolStr, StringPool};
use crate::value::Value;
use crate::{Error, Result};

pub(super) const FLAG_SPARSE: u8 = 0x01;
pub(super) const FLAG_OFFSET16: u8 = 0x02;
pub(super) const NO_ENTRY: u32 = 0xffff_ffff;
pub(super) const NO_ENTRY16: u16 = 0xffff;

const ENTRY_FLAG_COMPLEX: u16 = 0x0001;
pub(super) const ENTRY_FLAG_COMPACT: u16 = 0x0008;

/// One `ResTable_type` chunk: the entries of one type for one configuration.
/// Holds offsets, not borrows: the table passes the chunk's bytes to each
/// method, so the thousands of these in a table (one per type and
/// configuration) take 24 bytes each.
pub(crate) struct TypeChunk {
    /// Offset of the chunk in its `resources.arsc`.
    pub start: u32,
    pub len: u32,
    entries_start: u32,
    entry_count: u32,
    /// Start of the entry index (the header size).
    index_start: u16,
    /// Index of the configuration in the table's distinct configurations.
    pub config: u16,
    /// Index of the package chunk whose key pool names these entries.
    pub chunk: u16,
    flags: u8,
}

impl TypeChunk {
    /// The chunk and its `ResTable_config` bytes (from its size field, not yet
    /// validated); `config` is filled in by the caller.
    pub fn parse<'a>(c: Chunk<'a>, chunk: u16) -> Result<(TypeChunk, &'a [u8])> {
        let h = c.header();
        let truncated = || c.err("truncated ResTable_type header");
        let flags = u8_at(h, 9).ok_or_else(truncated)?;
        let entry_count = u32_at(h, 12).ok_or_else(truncated)?;
        let entries_start = u32_at(h, 16).ok_or_else(truncated)?;
        let config = h.get(20..).ok_or_else(truncated)?;
        let config = config
            .get(..u32_at(config, 0).ok_or_else(truncated)? as usize)
            .ok_or(c.err("ResTable_config past chunk end"))?;
        let width = if flags & FLAG_OFFSET16 != 0 && flags & FLAG_SPARSE == 0 {
            2
        } else {
            4
        };
        let index_end = (entry_count as usize)
            .checked_mul(width)
            .and_then(|n| n.checked_add(c.header_size));
        if index_end.is_none_or(|e| e > entries_start as usize)
            || entries_start as usize > c.data.len()
        {
            return Err(c.err("ResTable_type entry index past entries start"));
        }
        let (Ok(start), Ok(len), Ok(index_start)) = (
            u32::try_from(c.offset),
            u32::try_from(c.data.len()),
            u16::try_from(c.header_size),
        ) else {
            return Err(c.err("ResTable_type too large"));
        };
        let t = TypeChunk {
            start,
            len,
            entries_start,
            entry_count,
            index_start,
            config: 0,
            chunk,
            flags,
        };
        Ok((t, config))
    }

    fn err(&self, what: &'static str, off: usize) -> Error {
        Error::new(what, self.start as usize + off)
    }

    /// Offset (within the chunk) of entry `idx`, or `None` when this
    /// configuration has no such entry.
    pub fn entry_offset(&self, data: &[u8], idx: u16) -> Result<Option<usize>> {
        let base = self.index_start as usize;
        let rel = if self.flags & FLAG_SPARSE != 0 {
            // Sorted (index u16, offset/4 u16) pairs.
            let (mut lo, mut hi) = (0usize, self.entry_count as usize);
            let mut found = None;
            while lo < hi {
                let mid = (lo + hi) / 2;
                let at = base + mid * 4;
                let i = u16_at(data, at).unwrap_or(0);
                if i == idx {
                    found = Some(u16_at(data, at + 2).unwrap_or(0) as usize * 4);
                    break;
                } else if i < idx {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            match found {
                Some(r) => r,
                None => return Ok(None),
            }
        } else if idx as u32 >= self.entry_count {
            return Ok(None);
        } else if self.flags & FLAG_OFFSET16 != 0 {
            match u16_at(data, base + idx as usize * 2).unwrap_or(NO_ENTRY16) {
                NO_ENTRY16 => return Ok(None),
                r => r as usize * 4,
            }
        } else {
            match u32_at(data, base + idx as usize * 4).unwrap_or(NO_ENTRY) {
                NO_ENTRY => return Ok(None),
                r => r as usize,
            }
        };
        let off = (self.entries_start as usize)
            .checked_add(rel)
            .filter(|&o| o < data.len());
        off.map(Some)
            .ok_or(self.err("entry offset past chunk end", 0))
    }

    /// `(entry index, offset)` of every entry present in this configuration.
    pub fn entries<'d>(
        &'d self,
        data: &'d [u8],
    ) -> impl Iterator<Item = Result<(u16, usize)>> + 'd {
        let base = self.index_start as usize;
        let sparse = self.flags & FLAG_SPARSE != 0;
        let n = if sparse {
            self.entry_count
        } else {
            self.entry_count.min(0x1_0000)
        };
        (0..n).filter_map(move |i| {
            let idx = if sparse {
                u16_at(data, base + i as usize * 4).unwrap_or(0)
            } else {
                i as u16
            };
            self.entry_offset(data, idx)
                .transpose()
                .map(|r| r.map(|off| (idx, off)))
        })
    }

    /// One past the highest entry index this chunk can hold.
    pub fn id_limit(&self, data: &[u8]) -> u32 {
        if self.flags & FLAG_SPARSE != 0 {
            match self.entry_count.checked_sub(1) {
                Some(last) => u16_at(data, self.index_start as usize + last as usize * 4)
                    .map_or(0, |i| i as u32 + 1),
                None => 0,
            }
        } else {
            self.entry_count
        }
    }

    /// Key-pool index of the entry at `off`, without decoding its value.
    pub fn key_at(&self, d: &[u8], off: usize) -> Result<u32> {
        let flags = u16_at(d, off + 2).ok_or(self.err("truncated entry", off))?;
        let key = if flags & ENTRY_FLAG_COMPACT != 0 {
            u16_at(d, off).map(u32::from)
        } else {
            u32_at(d, off + 4)
        };
        key.ok_or(self.err("truncated entry", off))
    }

    /// Decodes the entry at `off`; `table` is the index of the arsc whose
    /// global pool is `strings`.
    pub fn entry<'t>(
        &self,
        d: &'t [u8],
        config: &'t Config,
        off: usize,
        keys: &'t StringPool<'t>,
        strings: &'t StringPool<'t>,
        table: u16,
    ) -> Result<Entry<'t>> {
        let trunc = || self.err("truncated entry", off);
        let flags = u16_at(d, off + 2).ok_or_else(trunc)?;
        let (key, data) = if flags & ENTRY_FLAG_COMPACT != 0 {
            let key = u16_at(d, off).ok_or_else(trunc)? as u32;
            let value = Value {
                data_type: (flags >> 8) as u8,
                data: u32_at(d, off + 4).ok_or_else(trunc)?,
            };
            (key, EntryData::Value(value))
        } else {
            let size = u16_at(d, off).ok_or_else(trunc)? as usize;
            let key = u32_at(d, off + 4).ok_or_else(trunc)?;
            if flags & ENTRY_FLAG_COMPLEX != 0 {
                if size < 16 {
                    return Err(self.err("map entry header too small", off));
                }
                let parent = u32_at(d, off + 8).ok_or_else(trunc)?;
                let count = u32_at(d, off + 12).ok_or_else(trunc)? as usize;
                let maps = count
                    .checked_mul(12)
                    .and_then(|n| d.get(off + size..(off + size).checked_add(n)?));
                let maps = maps.ok_or(self.err("map entries past chunk end", off))?;
                (key, EntryData::Bag(Bag { parent, maps }))
            } else {
                (
                    key,
                    EntryData::Value(Value::parse(d, off + size, self.start as usize)?),
                )
            }
        };
        Ok(Entry {
            config,
            flags,
            key,
            data,
            keys,
            strings,
            table,
        })
    }
}

/// A resource value for one configuration.
#[derive(Clone, Copy)]
pub struct Entry<'t> {
    config: &'t Config,
    flags: u16,
    key: u32,
    data: EntryData<'t>,
    keys: &'t StringPool<'t>,
    strings: &'t StringPool<'t>,
    table: u16,
}

/// An entry's payload: one value, or a bag (style, array, plurals, attr...).
#[derive(Clone, Copy)]
pub enum EntryData<'t> {
    Value(Value),
    Bag(Bag<'t>),
}

impl<'t> Entry<'t> {
    /// The configuration this value belongs to.
    pub fn config(&self) -> &'t Config {
        self.config
    }

    /// Entry name, from the package's key pool.
    pub fn key(&self) -> Result<PoolStr<'t>> {
        self.keys.get(self.key)
    }

    /// `ResTable_entry` flags (`FLAG_COMPLEX`, `FLAG_PUBLIC`, `FLAG_WEAK`, `FLAG_COMPACT`).
    pub fn flags(&self) -> u16 {
        self.flags
    }

    pub fn data(&self) -> EntryData<'t> {
        self.data
    }

    /// The value of a simple entry.
    pub fn value(&self) -> Option<Value> {
        match self.data {
            EntryData::Value(v) => Some(v),
            EntryData::Bag(_) => None,
        }
    }

    /// The bag of a complex entry.
    pub fn bag(&self) -> Option<Bag<'t>> {
        match self.data {
            EntryData::Bag(b) => Some(b),
            EntryData::Value(_) => None,
        }
    }

    /// The string a `TYPE_STRING` value from this entry refers to.
    pub fn string(&self, v: Value) -> Result<Option<PoolStr<'t>>> {
        if v.data_type != Value::TYPE_STRING {
            return Ok(None);
        }
        self.strings.get(v.data).map(Some)
    }

    /// The global string pool of the table this entry came from (for style spans).
    pub fn strings(&self) -> &'t StringPool<'t> {
        self.strings
    }

    /// Index, in [`ResourceTable::new`](super::ResourceTable::new) order, of
    /// the `resources.arsc` this entry came from. Its `TYPE_STRING` values
    /// index that table's [`string_pool`](super::ResourceTable::string_pool).
    pub fn table_index(&self) -> u16 {
        self.table
    }
}

/// `ResTable_map_entry`: a parent reference and `(name, value)` pairs.
#[derive(Clone, Copy)]
pub struct Bag<'t> {
    /// Parent bag (`ResTable_ref`), 0 if none. Inherited items are not merged.
    pub parent: u32,
    maps: &'t [u8],
}

/// One `ResTable_map`: usually an attribute id and its value.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BagItem {
    pub name: u32,
    pub value: Value,
}

impl<'t> Bag<'t> {
    pub fn len(&self) -> usize {
        self.maps.len() / 12
    }

    pub fn is_empty(&self) -> bool {
        self.maps.is_empty()
    }

    pub fn get(&self, i: usize) -> Option<BagItem> {
        let o = i.checked_mul(12)?;
        let value = Value {
            data_type: u8_at(self.maps, o + 7)?,
            data: u32_at(self.maps, o + 8)?,
        };
        Some(BagItem {
            name: u32_at(self.maps, o)?,
            value,
        })
    }

    pub fn iter(&self) -> impl Iterator<Item = BagItem> + 't {
        let b = *self;
        (0..b.len()).filter_map(move |i| b.get(i))
    }

    /// Value of the item named `name` in this bag (parents not searched).
    pub fn find(&self, name: u32) -> Option<Value> {
        self.iter().find(|it| it.name == name).map(|it| it.value)
    }
}
