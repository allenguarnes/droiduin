//! `resources.arsc`: resource tables of one or more packages, indexed lazily.
//!
//! [`ResourceTable::new`] walks only chunk headers: each package's type and
//! key pools, type specs, and type chunks (with their decoded configuration).
//! Entries are decoded on lookup through the type chunk's entry index. A
//! resource id `0xPPTTEEEE` reaches its type in O(1) through per-package
//! type slots. The index borrows the arsc bytes and holds offsets into them:
//! one flat array of type chunks (24 bytes each) grouped by type, and each
//! distinct configuration once (framework-res has ~4100 type chunks but ~10x
//! fewer configurations). See `ResTable_header`, `ResTable_package`, `ResTable_typeSpec`
//! in AOSP `ResourceTypes.h`, and `AssetManager2::FindEntry` for selection.

mod entry;
mod resolved_bag;

use std::collections::HashMap;
use std::fmt;
use std::hash::{BuildHasherDefault, Hasher};
use std::ops::Range;

use crate::chunk::{
    Chunk, RES_STRING_POOL_TYPE, RES_TABLE_PACKAGE_TYPE, RES_TABLE_TYPE, RES_TABLE_TYPE_SPEC_TYPE,
    RES_TABLE_TYPE_TYPE, u8_at, u32_at,
};
use crate::config::Config;
use crate::string_pool::{PoolStr, StringPool};
use crate::{Error, Result};
use entry::TypeChunk;
pub use entry::{Bag, BagItem, Entry, EntryData};
pub use resolved_bag::{ResolvedBag, ResolvedBagEntry};

/// Resource tables loaded together (e.g. framework `0x01` and app `0x7f`),
/// borrowing the callers' `resources.arsc` bytes.
pub struct ResourceTable<'a> {
    /// Each loaded arsc, in [`new`](Self::new) order.
    arscs: Vec<&'a [u8]>,
    /// Global string pool of each loaded arsc.
    pools: Vec<StringPool<'a>>,
    chunks: Vec<PackageChunk<'a>>,
    packages: Vec<Package>,
    /// Package id to index + 1 into `packages`; 0 when absent.
    package_slots: [u8; 256],
    groups: Vec<TypeGroup<'a>>,
    /// Type chunks of every group, each group's contiguous and in file order.
    types: Vec<TypeChunk>,
    /// Distinct configurations of `types`.
    configs: Vec<Config>,
    /// Whether `configs[i]` matches the device.
    config_matches: Vec<bool>,
    /// Indices into `types` whose configuration matches the device, per
    /// group (`TypeGroup::matching`).
    matching: Vec<u32>,
    device: Config,
}

/// One `ResTable_package` chunk. A package id may span several chunks (the
/// SDK's android.jar splits staged types out), each with its own pools.
struct PackageChunk<'a> {
    pool: u16,
    type_strings: StringPool<'a>,
    key_strings: StringPool<'a>,
    type_id_offset: u32,
}

struct Package {
    id: u8,
    name: String,
    /// Type id to index + 1 into `groups`; 0 when absent.
    type_slots: [u16; 256],
}

/// All type chunks of one type id in one package.
struct TypeGroup<'a> {
    id: u8,
    /// Package chunk that names this type.
    chunk: u16,
    /// `ResTable_typeSpec` flags, one u32 per entry.
    spec_flags: &'a [u8],
    /// Range of `ResourceTable::types`.
    types: Range<u32>,
    /// Range of `ResourceTable::matching`.
    matching: Range<u32>,
}

/// State used only while [`ResourceTable::new`] runs.
#[derive(Default)]
struct Builder<'a> {
    /// `(group, type chunk)` in file order.
    types: Vec<(u16, TypeChunk)>,
    /// `ResTable_config` bytes seen to their index in `ResourceTable::configs`:
    /// cheaper to hash than a parsed [`Config`], and a repeat is not parsed.
    configs: HashMap<&'a [u8], u16, BuildHasherDefault<WordHasher>>,
}

/// FxHash-style hasher, 8 bytes per step: SipHash over the ~4000 config
/// keys of framework-res doubled the time of [`ResourceTable::new`]. The keys
/// come from the file, so a crafted one can only make the build slower.
#[derive(Default)]
struct WordHasher(u64);

impl Hasher for WordHasher {
    fn write(&mut self, bytes: &[u8]) {
        let (words, rest) = bytes.as_chunks::<8>();
        let mut tail = [0; 8];
        tail[..rest.len()].copy_from_slice(rest);
        for w in words.iter().chain([&tail]) {
            self.0 = (self.0.rotate_left(5) ^ u64::from_le_bytes(*w))
                .wrapping_mul(0x51_7c_c1_b7_27_22_0a_95);
        }
    }

    fn finish(&self) -> u64 {
        self.0
    }
}

/// A loaded package.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PackageInfo<'t> {
    pub id: u8,
    pub name: &'t str,
}

/// A type of a loaded package.
#[derive(Debug, Clone, Copy)]
pub struct TypeInfo<'t> {
    pub id: u8,
    pub name: PoolStr<'t>,
    /// One past the highest entry index.
    pub entry_count: u32,
    /// Number of configurations (type chunks).
    pub config_count: usize,
}

/// `package:type/entry`.
#[derive(Debug, Clone, Copy)]
pub struct ResourceName<'t> {
    pub package: &'t str,
    pub type_name: PoolStr<'t>,
    pub entry: PoolStr<'t>,
}

impl fmt::Display for ResourceName<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}:{}/{}", self.package, self.type_name, self.entry)
    }
}

impl<'a> ResourceTable<'a> {
    /// Indexes the given `resources.arsc` files. Packages with the same id
    /// are merged. Lookups use the default (all-"any") configuration until
    /// [`set_config`](Self::set_config).
    pub fn new(arscs: &[&'a [u8]]) -> Result<ResourceTable<'a>> {
        let mut t = ResourceTable {
            arscs: arscs.to_vec(),
            pools: Vec::with_capacity(arscs.len()),
            chunks: Vec::new(),
            packages: Vec::new(),
            package_slots: [0; 256],
            groups: Vec::new(),
            types: Vec::new(),
            configs: Vec::new(),
            config_matches: Vec::new(),
            matching: Vec::new(),
            device: Config::default(),
        };
        let mut b = Builder::default();
        for arsc in arscs {
            t.add(arsc, &mut b)?;
        }
        // Group the type chunks (a group's chunks may come from several
        // package chunks); the sort is stable, so each stays in file order.
        b.types.sort_by_key(|&(g, _)| g);
        let mut at = 0;
        for (i, g) in t.groups.iter_mut().enumerate() {
            let n = b.types[at..]
                .iter()
                .take_while(|&&(gi, _)| gi as usize == i)
                .count();
            g.types = at as u32..(at + n) as u32;
            at += n;
        }
        t.types = Vec::with_capacity(b.types.len());
        t.types.extend(b.types.into_iter().map(|(_, tc)| tc));
        // Built one push at a time; the table lives as long as its AssetManager.
        t.configs.shrink_to_fit();
        t.groups.shrink_to_fit();
        t.chunks.shrink_to_fit();
        t.packages.shrink_to_fit();
        t.set_config(&Config::default());
        Ok(t)
    }

    fn add(&mut self, arsc: &'a [u8], b: &mut Builder<'a>) -> Result<()> {
        let root = Chunk::parse(arsc, 0)?;
        if root.ty != RES_TABLE_TYPE {
            return Err(root.err("not a resource table"));
        }
        let pool = u16::try_from(self.pools.len()).map_err(|_| root.err("too many tables"))?;
        let mut have_pool = false;
        for c in root.children() {
            let c = c?;
            match c.ty {
                RES_STRING_POOL_TYPE if !have_pool => {
                    self.pools.push(StringPool::parse(c)?);
                    have_pool = true;
                }
                RES_TABLE_PACKAGE_TYPE => {
                    if !have_pool {
                        self.pools.push(StringPool::empty());
                        have_pool = true;
                    }
                    self.add_package(c, pool, b)?;
                }
                _ => {}
            }
        }
        if !have_pool {
            self.pools.push(StringPool::empty());
        }
        Ok(())
    }

    fn add_package(&mut self, c: Chunk<'a>, pool: u16, b: &mut Builder<'a>) -> Result<()> {
        let h = c.header();
        let truncated = || c.err("truncated ResTable_package header");
        let id = u32_at(h, 8).ok_or_else(truncated)?;
        let id = u8::try_from(id).map_err(|_| c.err("package id out of range"))?;
        let name_bytes = h.get(12..12 + 256).ok_or_else(truncated)?;
        let type_strings = u32_at(h, 268).ok_or_else(truncated)? as usize;
        let key_strings = u32_at(h, 276).ok_or_else(truncated)? as usize;
        let type_id_offset = u32_at(h, 284).unwrap_or(0);
        let sub_pool = |off: usize| -> Result<StringPool<'a>> {
            if off == 0 {
                return Ok(StringPool::empty());
            }
            let d = c
                .data
                .get(off..)
                .ok_or(c.err("package pool offset past chunk end"))?;
            let pc = Chunk::parse(d, c.offset + off)?;
            if pc.ty != RES_STRING_POOL_TYPE {
                return Err(pc.err("expected a string pool"));
            }
            StringPool::parse(pc)
        };
        let chunk_idx = u16::try_from(self.chunks.len()).map_err(|_| c.err("too many packages"))?;
        self.chunks.push(PackageChunk {
            pool,
            type_strings: sub_pool(type_strings)?,
            key_strings: sub_pool(key_strings)?,
            type_id_offset,
        });

        let pkg = match self.package_slots[id as usize] {
            0 => {
                let units = name_bytes
                    .as_chunks::<2>()
                    .0
                    .iter()
                    .map(|b| u16::from_le_bytes([b[0], b[1]]))
                    .take_while(|&u| u != 0);
                let name = char::decode_utf16(units)
                    .map(|r| r.unwrap_or(char::REPLACEMENT_CHARACTER))
                    .collect();
                self.packages.push(Package {
                    id,
                    name,
                    type_slots: [0; 256],
                });
                self.package_slots[id as usize] = self.packages.len() as u8;
                self.packages.len() - 1
            }
            n => n as usize - 1,
        };

        for child in c.children() {
            let child = child?;
            match child.ty {
                RES_TABLE_TYPE_SPEC_TYPE => {
                    let type_id =
                        u8_at(child.header(), 8).ok_or(child.err("truncated ResTable_typeSpec"))?;
                    let count = u32_at(child.header(), 12)
                        .ok_or(child.err("truncated ResTable_typeSpec"))?
                        as usize;
                    let flags = count
                        .checked_mul(4)
                        .and_then(|n| {
                            child
                                .data
                                .get(child.header_size..child.header_size.checked_add(n)?)
                        })
                        .ok_or(child.err("type spec flags past chunk end"))?;
                    let g = self.group_mut(pkg, type_id, chunk_idx, child)?;
                    let g = &mut self.groups[g as usize];
                    if g.spec_flags.is_empty() {
                        g.spec_flags = flags;
                    }
                }
                RES_TABLE_TYPE_TYPE => {
                    let type_id =
                        u8_at(child.header(), 8).ok_or(child.err("truncated ResTable_type"))?;
                    let (mut tc, config) = TypeChunk::parse(child, chunk_idx)?;
                    let g = self.group_mut(pkg, type_id, chunk_idx, child)?;
                    tc.config = match b.configs.get(config) {
                        Some(&i) => i,
                        None => {
                            let i = u16::try_from(self.configs.len())
                                .map_err(|_| child.err("too many configurations"))?;
                            self.configs.push(Config::parse(config, child.offset + 20)?);
                            b.configs.insert(config, i);
                            i
                        }
                    };
                    b.types.push((g, tc));
                }
                _ => {}
            }
        }
        Ok(())
    }

    fn group_mut(&mut self, pkg: usize, type_id: u8, chunk: u16, c: Chunk<'_>) -> Result<u16> {
        if type_id == 0 {
            return Err(c.err("type id 0"));
        }
        let slot = &mut self.packages[pkg].type_slots[type_id as usize];
        if *slot == 0 {
            if self.groups.len() >= u16::MAX as usize {
                return Err(c.err("too many types"));
            }
            self.groups.push(TypeGroup {
                id: type_id,
                chunk,
                spec_flags: &[],
                types: 0..0,
                matching: 0..0,
            });
            *slot = self.groups.len() as u16;
        }
        Ok(*slot - 1)
    }

    /// Selects the device configuration used by [`entry`](Self::entry).
    pub fn set_config(&mut self, device: &Config) {
        self.device = *device;
        self.config_matches.clear();
        self.config_matches
            .extend(self.configs.iter().map(|c| c.matches(device)));
        self.matching.clear();
        for g in &mut self.groups {
            let start = self.matching.len() as u32;
            self.matching.extend(
                g.types
                    .clone()
                    .filter(|&i| self.config_matches[self.types[i as usize].config as usize]),
            );
            g.matching = start..self.matching.len() as u32;
        }
    }

    pub fn config(&self) -> &Config {
        &self.device
    }

    pub fn packages(&self) -> impl Iterator<Item = PackageInfo<'_>> {
        self.packages.iter().map(|p| PackageInfo {
            id: p.id,
            name: &p.name,
        })
    }

    /// Types of package `package_id`, in type id order.
    pub fn types(&self, package_id: u8) -> impl Iterator<Item = Result<TypeInfo<'_>>> {
        let slots = match self.package_slots[package_id as usize] {
            0 => &[][..],
            n => &self.packages[n as usize - 1].type_slots[..],
        };
        slots.iter().filter(|&&s| s != 0).map(move |&s| {
            let g = &self.groups[s as usize - 1];
            let spec_count = (g.spec_flags.len() / 4) as u32;
            Ok(TypeInfo {
                id: g.id,
                name: self.type_name(g)?,
                entry_count: self
                    .group_types(g)
                    .iter()
                    .map(|t| t.id_limit(self.type_bytes(t)))
                    .fold(spec_count, u32::max),
                config_count: g.types.len(),
            })
        })
    }

    fn type_name(&self, g: &TypeGroup<'_>) -> Result<PoolStr<'_>> {
        let c = &self.chunks[g.chunk as usize];
        let idx = (g.id as u32 - 1)
            .checked_sub(c.type_id_offset)
            .ok_or(Error::new("type id below type id offset", 0))?;
        c.type_strings.get(idx)
    }

    fn group(&self, id: u32) -> Option<(&TypeGroup<'a>, u16)> {
        let pkg = self.package_slots[(id >> 24) as usize];
        let slot = *self
            .packages
            .get((pkg as usize).checked_sub(1)?)?
            .type_slots
            .get((id >> 16 & 0xff) as usize)?;
        Some((self.groups.get((slot as usize).checked_sub(1)?)?, id as u16))
    }

    fn group_types(&self, g: &TypeGroup<'_>) -> &[TypeChunk] {
        &self.types[g.types.start as usize..g.types.end as usize]
    }

    /// The bytes of type chunk `t`.
    fn type_bytes(&self, t: &TypeChunk) -> &'a [u8] {
        let arsc = self.arscs[self.chunks[t.chunk as usize].pool as usize];
        // In bounds: `TypeChunk::parse` took them from a chunk of this arsc.
        &arsc[t.start as usize..t.start as usize + t.len as usize]
    }

    fn make_entry<'t>(&'t self, t: &TypeChunk, off: usize) -> Result<Entry<'t>> {
        let c = &self.chunks[t.chunk as usize];
        let config = &self.configs[t.config as usize];
        t.entry(
            self.type_bytes(t),
            config,
            off,
            &c.key_strings,
            &self.pools[c.pool as usize],
            c.pool,
        )
    }

    /// Global string pool of the `index`-th `resources.arsc` passed to [`new`](Self::new).
    pub fn string_pool(&self, index: u16) -> Option<&StringPool<'a>> {
        self.pools.get(index as usize)
    }

    /// The value of resource `id` best matching the device configuration,
    /// or `None` when no matching configuration defines it.
    pub fn entry(&self, id: u32) -> Result<Option<Entry<'_>>> {
        self.entry_for(id, &self.device)
    }

    /// As [`entry`](Self::entry), picked for a device of `density` dpi instead of the
    /// configured one (`AssetManager2::GetResource`'s density override; 0 = the device's).
    /// Density never decides whether a value matches, only which is better.
    pub fn entry_for_density(&self, id: u32, density: u16) -> Result<Option<Entry<'_>>> {
        if density == 0 || density == self.device.density {
            return self.entry(id);
        }
        let device = Config {
            density,
            ..self.device
        };
        self.entry_for(id, &device)
    }

    fn entry_for(&self, id: u32, device: &Config) -> Result<Option<Entry<'_>>> {
        let Some((g, e)) = self.group(id) else {
            return Ok(None);
        };
        let mut best: Option<(&TypeChunk, usize)> = None;
        for &i in &self.matching[g.matching.start as usize..g.matching.end as usize] {
            let t = &self.types[i as usize];
            if let Some(off) = t.entry_offset(self.type_bytes(t), e)?
                && best.is_none_or(|(b, _)| {
                    self.configs[t.config as usize]
                        .is_better_than(&self.configs[b.config as usize], device)
                })
            {
                best = Some((t, off));
            }
        }
        best.map(|(t, off)| self.make_entry(t, off)).transpose()
    }

    /// Every configuration's value of resource `id`, in file order.
    pub fn candidates(&self, id: u32) -> impl Iterator<Item = Result<Entry<'_>>> {
        let (types, e) = match self.group(id) {
            Some((g, e)) => (self.group_types(g), e),
            None => (&[][..], 0),
        };
        types
            .iter()
            .filter_map(move |t| match t.entry_offset(self.type_bytes(t), e) {
                Ok(Some(off)) => Some(self.make_entry(t, off)),
                Ok(None) => None,
                Err(err) => Some(Err(err)),
            })
    }

    /// `ResTable_typeSpec` flags of resource `id` (configuration-change bits,
    /// `SPEC_PUBLIC` 0x40000000, `SPEC_STAGED_API` 0x20000000).
    pub fn spec_flags(&self, id: u32) -> Option<u32> {
        let (g, e) = self.group(id)?;
        u32_at(g.spec_flags, e as usize * 4)
    }

    /// `package:type/entry` of resource `id`.
    pub fn resource_name(&self, id: u32) -> Result<Option<ResourceName<'_>>> {
        let Some((g, e)) = self.group(id) else {
            return Ok(None);
        };
        for t in self.group_types(g) {
            let d = self.type_bytes(t);
            if let Some(off) = t.entry_offset(d, e)? {
                let keys = &self.chunks[t.chunk as usize].key_strings;
                let package =
                    &self.packages[self.package_slots[(id >> 24) as usize] as usize - 1].name;
                return Ok(Some(ResourceName {
                    package,
                    type_name: self.type_name(g)?,
                    entry: keys.get(t.key_at(d, off)?)?,
                }));
            }
        }
        Ok(None)
    }

    /// The id of `package:type/entry` (an optional leading `@` is accepted).
    /// Scans the type's key pool and entries: meant for occasional
    /// `getIdentifier` calls, not per-frame use.
    pub fn find(&self, name: &str) -> Result<Option<u32>> {
        let name = name.strip_prefix('@').unwrap_or(name);
        let Some((package, rest)) = name.split_once(':') else {
            return Ok(None);
        };
        let Some((type_name, entry)) = rest.split_once('/') else {
            return Ok(None);
        };
        let Some(pkg) = self.packages.iter().find(|p| p.name == package) else {
            return Ok(None);
        };
        for &slot in pkg.type_slots.iter().filter(|&&s| s != 0) {
            let g = &self.groups[slot as usize - 1];
            if self.type_name(g)? != type_name {
                continue;
            }
            // Key index per package chunk, looked up once.
            let mut key: Option<(u16, Option<u32>)> = None;
            for t in self.group_types(g) {
                let k = match key {
                    Some((c, k)) if c == t.chunk => k,
                    _ => {
                        let k = self.chunks[t.chunk as usize].key_strings.find(entry);
                        key = Some((t.chunk, k));
                        k
                    }
                };
                let Some(k) = k else { continue };
                let d = self.type_bytes(t);
                for e in t.entries(d) {
                    let (idx, off) = e?;
                    if t.key_at(d, off)? == k {
                        return Ok(Some(
                            (pkg.id as u32) << 24 | (g.id as u32) << 16 | idx as u32,
                        ));
                    }
                }
            }
        }
        Ok(None)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::string_pool::tests::build as pool;
    use crate::value::Value;
    use entry::{
        ENTRY_FLAG_COMPACT, FLAG_OFFSET16 as OFFSET16, FLAG_SPARSE as SPARSE, NO_ENTRY, NO_ENTRY16,
    };

    fn chunk(ty: u16, header: &[u8], body: &[u8]) -> Vec<u8> {
        let hs = 8 + header.len();
        let mut v = Vec::new();
        v.extend(ty.to_le_bytes());
        v.extend((hs as u16).to_le_bytes());
        v.extend(((hs + body.len()) as u32).to_le_bytes());
        v.extend(header);
        v.extend(body);
        v
    }

    fn le(ws: &[u32]) -> Vec<u8> {
        ws.iter().flat_map(|w| w.to_le_bytes()).collect()
    }

    fn config(f: impl FnOnce(&mut [u8])) -> Vec<u8> {
        let mut c = vec![0u8; 64];
        c[0] = 64;
        f(&mut c);
        c
    }

    enum E {
        Full(u32, u8, u32),
        Compact(u16, u8, u32),
        Bag(u32, u32, &'static [(u32, u8, u32)]),
    }

    fn encode(e: &E) -> Vec<u8> {
        match *e {
            E::Full(key, t, data) => {
                let mut v = vec![8, 0, 0, 0];
                v.extend(key.to_le_bytes());
                v.extend([8, 0, 0, t]);
                v.extend(data.to_le_bytes());
                v
            }
            E::Compact(key, t, data) => {
                let mut v = key.to_le_bytes().to_vec();
                v.extend(((t as u16) << 8 | ENTRY_FLAG_COMPACT).to_le_bytes());
                v.extend(data.to_le_bytes());
                v
            }
            E::Bag(key, parent, items) => {
                let mut v = vec![16, 0, 1, 0];
                v.extend(le(&[key, parent, items.len() as u32]));
                for &(name, t, data) in items {
                    v.extend(name.to_le_bytes());
                    v.extend([8, 0, 0, t]);
                    v.extend(data.to_le_bytes());
                }
                v
            }
        }
    }

    /// A type chunk; `entries[i]` is entry index i (None = absent).
    fn type_chunk(id: u8, flags: u8, cfg: Vec<u8>, entries: &[Option<E>]) -> Vec<u8> {
        let mut index = Vec::new();
        let mut data = Vec::new();
        let mut count = 0u32;
        for (i, e) in entries.iter().enumerate() {
            let off = data.len() as u32;
            match (e, flags) {
                (Some(e), SPARSE) => {
                    index.extend((i as u16).to_le_bytes());
                    index.extend(((off / 4) as u16).to_le_bytes());
                    data.extend(encode(e));
                    count += 1;
                }
                (None, SPARSE) => {}
                (Some(e), OFFSET16) => {
                    index.extend(((off / 4) as u16).to_le_bytes());
                    data.extend(encode(e));
                }
                (None, OFFSET16) => index.extend(NO_ENTRY16.to_le_bytes()),
                (Some(e), _) => {
                    index.extend(off.to_le_bytes());
                    data.extend(encode(e));
                }
                (None, _) => index.extend(NO_ENTRY.to_le_bytes()),
            }
        }
        if flags != SPARSE {
            count = entries.len() as u32;
        }
        let mut header = vec![id, flags, 0, 0];
        header.extend(count.to_le_bytes());
        header.extend((8 + 12 + cfg.len() as u32 + index.len() as u32).to_le_bytes());
        header.extend(cfg);
        index.extend(data);
        chunk(RES_TABLE_TYPE_TYPE, &header, &index)
    }

    /// Package 0x7f "com.test": string (type 1) with entries a, b, c and
    /// style (type 2) with one bag.
    fn sample() -> Vec<u8> {
        let night = config(|c| c[29] = 0x20);
        let sw600 = config(|c| c[30..32].copy_from_slice(&600u16.to_le_bytes()));
        let fr = config(|c| c[8..10].copy_from_slice(b"fr"));
        let mut body = Vec::new();
        let types = pool(&["string", "style"], true, &[]);
        let keys = pool(&["a", "b", "c", "Theme"], true, &[]);
        body.extend(&types);
        body.extend(&keys);
        let spec = |id: u8, flags: &[u32]| {
            let mut h = vec![id, 0, 0, 0];
            h.extend((flags.len() as u32).to_le_bytes());
            chunk(RES_TABLE_TYPE_SPEC_TYPE, &h, &le(flags))
        };
        body.extend(spec(1, &[0x4000_0000, 0, 0x200]));
        body.extend(type_chunk(
            1,
            0,
            config(|_| {}),
            &[
                Some(E::Full(0, Value::TYPE_STRING, 0)),
                None,
                Some(E::Compact(2, Value::TYPE_INT_DEC, 42)),
            ],
        ));
        body.extend(type_chunk(
            1,
            OFFSET16,
            night,
            &[Some(E::Full(0, Value::TYPE_STRING, 1))],
        ));
        body.extend(type_chunk(
            1,
            SPARSE,
            sw600,
            &[None, None, Some(E::Compact(2, Value::TYPE_INT_DEC, 600))],
        ));
        body.extend(type_chunk(
            1,
            0,
            fr,
            &[
                Some(E::Full(0, Value::TYPE_STRING, 2)),
                Some(E::Full(1, Value::TYPE_STRING, 2)),
            ],
        ));
        body.extend(spec(2, &[0]));
        body.extend(type_chunk(
            2,
            0,
            config(|_| {}),
            &[Some(E::Bag(
                3,
                0x0103_0000,
                &[
                    (0x0101_0000, Value::TYPE_INT_DEC, 1),
                    (0x0101_0001, Value::TYPE_REFERENCE, 0x7f01_0000),
                ],
            ))],
        ));
        let package = package(0x7f, "com.test", types.len(), &body);
        let mut tbody = pool(&["day", "night", "jour"], true, &[]);
        tbody.extend(package);
        chunk(RES_TABLE_TYPE, &le(&[1]), &tbody)
    }

    /// A `ResTable_package` chunk whose body starts with its type pool
    /// (`types_len` bytes) followed by its key pool.
    fn package(id: u32, name: &str, types_len: usize, body: &[u8]) -> Vec<u8> {
        let mut header = le(&[id]);
        let mut name_utf16 = [0u8; 256];
        for (i, u) in name.encode_utf16().enumerate() {
            name_utf16[i * 2..i * 2 + 2].copy_from_slice(&u.to_le_bytes());
        }
        header.extend(name_utf16);
        header.extend(le(&[288, 0, 288 + types_len as u32, 0, 0]));
        chunk(RES_TABLE_PACKAGE_TYPE, &header, body)
    }

    /// Package 0x7f with styles (type 1): 0 Base, 1 Mid (parent Base),
    /// 2 Leaf (parent Mid), 3 and 4 parents of each other, 5 parent missing.
    fn styles() -> Vec<u8> {
        let mut body = pool(&["style"], true, &[]);
        let types_len = body.len();
        body.extend(pool(
            &["Base", "Mid", "Leaf", "A", "B", "Orphan"],
            true,
            &[],
        ));
        const S: u32 = 0x7f01_0000;
        const INT: u8 = Value::TYPE_INT_DEC;
        body.extend(type_chunk(
            1,
            0,
            config(|_| {}),
            &[
                Some(E::Bag(
                    0,
                    0,
                    &[(0x0101_0001, INT, 1), (0x0101_0003, INT, 3)],
                )),
                Some(E::Bag(
                    1,
                    S,
                    &[(0x0101_0002, INT, 20), (0x0101_0003, INT, 30)],
                )),
                // Unsorted on purpose.
                Some(E::Bag(
                    2,
                    S + 1,
                    &[(0x0101_0004, INT, 400), (0x0101_0001, INT, 100)],
                )),
                Some(E::Bag(3, S + 4, &[(0x0101_0001, INT, 7)])),
                Some(E::Bag(4, S + 3, &[(0x0101_0002, INT, 8)])),
                Some(E::Bag(5, 0x7f01_0040, &[(0x0101_0001, INT, 9)])),
            ],
        ));
        let package = package(0x7f, "com.test", types_len, &body);
        let mut tbody = pool(&[], true, &[]);
        tbody.extend(package);
        chunk(RES_TABLE_TYPE, &le(&[1]), &tbody)
    }

    #[test]
    fn resolved_bags_merge_parent_chains() {
        let d = styles();
        let t = ResourceTable::new(&[&d]).unwrap();
        let items = |id| -> Option<Vec<(u32, u32, u32)>> {
            let bag = t.resolved_bag(id).unwrap()?;
            Some(
                bag.entries
                    .iter()
                    .map(|e| (e.key & 0xff, e.value.data, e.style & 0xff))
                    .collect(),
            )
        };
        assert_eq!(items(0x7f01_0000).unwrap(), [(1, 1, 0), (3, 3, 0)]);
        assert_eq!(
            items(0x7f01_0002).unwrap(),
            [(1, 100, 2), (2, 20, 1), (3, 30, 1), (4, 400, 2)]
        );
        // A cycle stops at the first repeated bag.
        assert_eq!(items(0x7f01_0003).unwrap(), [(1, 7, 3), (2, 8, 4)]);
        assert_eq!(items(0x7f01_0005), None);
        assert_eq!(items(0x7f01_0006), None);
        let leaf = t.resolved_bag(0x7f01_0002).unwrap().unwrap();
        assert_eq!(leaf.find(0x0101_0003).map(|e| e.value.data), Some(30));
        assert_eq!(leaf.find(0x0101_0005), None);
        assert_eq!(leaf.entries[0].table, 0);
    }

    fn text(t: &ResourceTable<'_>, id: u32) -> Option<String> {
        let e = t.entry(id).unwrap()?;
        Some(match e.string(e.value()?).unwrap() {
            Some(s) => s.to_string(),
            None => e.value()?.data.to_string(),
        })
    }

    #[test]
    fn lookup_across_encodings_and_configs() {
        let d = sample();
        let mut t = ResourceTable::new(&[&d]).unwrap();
        assert_eq!(
            t.packages().collect::<Vec<_>>(),
            [PackageInfo {
                id: 0x7f,
                name: "com.test"
            }]
        );
        let types: Vec<_> = t
            .types(0x7f)
            .map(|r| r.unwrap())
            .map(|ty| (ty.id, ty.name.to_string(), ty.entry_count, ty.config_count))
            .collect();
        assert_eq!(
            types,
            [(1, "string".into(), 3, 4), (2, "style".into(), 1, 1)]
        );

        assert_eq!(text(&t, 0x7f01_0000).as_deref(), Some("day"));
        assert_eq!(text(&t, 0x7f01_0001), None);
        assert_eq!(text(&t, 0x7f01_0002).as_deref(), Some("42"));
        assert_eq!(text(&t, 0x7f01_0003), None);
        assert_eq!(text(&t, 0x7f03_0000), None);
        assert_eq!(text(&t, 0x0101_0000), None);

        let mut dev = Config {
            ui_mode: Config::UI_MODE_NIGHT_YES,
            smallest_screen_width_dp: 720,
            ..Config::default()
        };
        t.set_config(&dev);
        assert_eq!(text(&t, 0x7f01_0000).as_deref(), Some("night"));
        assert_eq!(text(&t, 0x7f01_0002).as_deref(), Some("600"));
        dev.set_locale("fr-FR");
        t.set_config(&dev);
        assert_eq!(text(&t, 0x7f01_0000).as_deref(), Some("jour"));
        assert_eq!(text(&t, 0x7f01_0001).as_deref(), Some("jour"));

        let configs: Vec<String> = t
            .candidates(0x7f01_0002)
            .map(|e| e.unwrap().config().to_string())
            .collect();
        assert_eq!(configs, ["", "sw600dp"]);
        let e = t.candidates(0x7f01_0002).next().unwrap().unwrap();
        assert!(e.key().unwrap() == "c");
        assert_eq!(e.flags() & 0x0008, 0x0008);

        assert_eq!(t.spec_flags(0x7f01_0000), Some(0x4000_0000));
        assert_eq!(t.spec_flags(0x7f01_0002), Some(0x200));
        assert_eq!(t.spec_flags(0x7f01_0003), None);
        assert_eq!(
            t.resource_name(0x7f01_0002).unwrap().unwrap().to_string(),
            "com.test:string/c"
        );
        assert_eq!(t.find("com.test:string/b").unwrap(), Some(0x7f01_0001));
        assert_eq!(t.find("@com.test:style/Theme").unwrap(), Some(0x7f02_0000));
        assert_eq!(t.find("com.test:string/Theme").unwrap(), None);
    }

    #[test]
    fn bags() {
        let d = sample();
        let t = ResourceTable::new(&[&d]).unwrap();
        let bag = t.entry(0x7f02_0000).unwrap().unwrap().bag().unwrap();
        assert_eq!((bag.parent, bag.len()), (0x0103_0000, 2));
        assert_eq!(
            bag.get(1).unwrap().value,
            Value {
                data_type: Value::TYPE_REFERENCE,
                data: 0x7f01_0000
            }
        );
        assert_eq!(
            bag.find(0x0101_0000),
            Some(Value {
                data_type: Value::TYPE_INT_DEC,
                data: 1
            })
        );
        assert_eq!(bag.find(0x0101_0002), None);
        assert!(bag.get(2).is_none());
    }

    /// Exercises every lookup path, ignoring errors.
    fn walk(t: &mut ResourceTable<'_>) {
        let mut dev = Config::default();
        for night in [false, true] {
            dev.ui_mode = if night { Config::UI_MODE_NIGHT_YES } else { 0 };
            t.set_config(&dev);
            let pkgs: Vec<u8> = t.packages().map(|p| p.id).collect();
            for p in pkgs {
                let types: Vec<_> = t
                    .types(p)
                    .filter_map(|r| r.ok())
                    .map(|ty| (ty.id, ty.entry_count))
                    .collect();
                for (ty, n) in types {
                    for idx in 0..n.min(0x1_0000) {
                        let id = (p as u32) << 24 | (ty as u32) << 16 | idx;
                        let use_entry = |e: Entry<'_>| {
                            let _ = e.key();
                            if let Some(v) = e.value() {
                                let _ = e.string(v).map(|s| s.map(|s| s.to_string()));
                            }
                            if let Some(b) = e.bag() {
                                b.iter().count();
                            }
                        };
                        if let Ok(Some(e)) = t.entry(id) {
                            use_entry(e);
                        }
                        t.candidates(id).filter_map(|r| r.ok()).for_each(use_entry);
                        if let Ok(Some(n)) = t.resource_name(id) {
                            let _ = t.find(&n.to_string());
                        }
                        let _ = t.spec_flags(id);
                    }
                }
            }
        }
    }

    #[test]
    fn truncation_and_corruption_never_panic() {
        let d = sample();
        for n in 0..d.len() {
            let mut cut = d[..n].to_vec();
            if n >= 8 {
                cut[4..8].copy_from_slice(&(n as u32).to_le_bytes());
            }
            for input in [&d[..n], &cut[..]] {
                if let Ok(mut t) = ResourceTable::new(&[input]) {
                    walk(&mut t);
                }
            }
        }
        for i in 0..d.len() {
            for x in [0x01, 0x10, 0x80, 0xff] {
                let mut c = d.clone();
                c[i] ^= x;
                if let Ok(mut t) = ResourceTable::new(&[&c]) {
                    walk(&mut t);
                }
            }
        }
    }
}
