//! Bags with their parent chain merged in: what styles and themes read.
//!
//! A `ResTable_map_entry` names a parent bag and lists only its own items.
//! [`ResourceTable::resolved_bag`] walks the parent chain (each link selected
//! under the device configuration) and merges it into one list sorted by key,
//! the child's items overriding inherited ones. Mirrors AOSP
//! `AssetManager2::GetBag` (`libs/androidfw/AssetManager2.cpp`), including its
//! cycle guard: a parent already on the chain ends the walk.

use super::ResourceTable;
use crate::Result;
use crate::value::Value;

/// A bag merged with its ancestors, sorted by key.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ResolvedBag {
    pub entries: Vec<ResolvedBagEntry>,
    /// `ResTable_typeSpec` flags of the bag and all its ancestors, OR-ed.
    pub type_spec_flags: u32,
}

/// One item of a [`ResolvedBag`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResolvedBagEntry {
    /// Item name: an attribute id for styles.
    pub key: u32,
    pub value: Value,
    /// [`Entry::table_index`](super::Entry::table_index) of the bag that defines the item.
    pub table: u16,
    /// Id of the bag (the style) that defines the item.
    pub style: u32,
}

impl ResolvedBag {
    /// The item named `key`.
    pub fn find(&self, key: u32) -> Option<&ResolvedBagEntry> {
        self.entries
            .binary_search_by_key(&key, |e| e.key)
            .ok()
            .map(|i| &self.entries[i])
    }
}

impl ResourceTable<'_> {
    /// Bag `id` with its parents merged in, or `None` when `id` is not a
    /// bag under the device configuration or a parent is missing.
    pub fn resolved_bag(&self, id: u32) -> Result<Option<ResolvedBag>> {
        let mut chain = Vec::new();
        let mut bag = self.resolve_bag(id, &mut chain)?;
        // Each merge reserves for both lists, but a child mostly overrides its parents'
        // items (Theme.Material.Light: 355 items in room for 633); callers keep bags.
        if let Some(b) = &mut bag {
            b.entries.shrink_to_fit();
        }
        Ok(bag)
    }

    fn resolve_bag(&self, id: u32, chain: &mut Vec<u32>) -> Result<Option<ResolvedBag>> {
        let Some(entry) = self.entry(id)? else {
            return Ok(None);
        };
        let Some(bag) = entry.bag() else {
            return Ok(None);
        };
        chain.push(id);
        let flags = self.spec_flags(id).unwrap_or(0);
        let table = entry.table_index();
        let mut own: Vec<ResolvedBagEntry> = bag
            .iter()
            .map(|it| ResolvedBagEntry {
                key: it.name,
                value: it.value,
                table,
                style: id,
            })
            .collect();
        // aapt2 writes items sorted; sort only if a producer did not.
        if !own.is_sorted_by_key(|e| e.key) {
            own.sort_by_key(|e| e.key);
        }
        if bag.parent == 0 || chain.contains(&bag.parent) {
            return Ok(Some(ResolvedBag {
                entries: own,
                type_spec_flags: flags,
            }));
        }
        let Some(parent) = self.resolve_bag(bag.parent, chain)? else {
            return Ok(None);
        };
        let mut entries = Vec::with_capacity(own.len() + parent.entries.len());
        let (mut c, mut p) = (own.iter().peekable(), parent.entries.iter().peekable());
        loop {
            match (c.peek(), p.peek()) {
                (Some(ce), Some(pe)) => {
                    if ce.key <= pe.key {
                        if ce.key == pe.key {
                            p.next();
                        }
                        entries.push(**ce);
                        c.next();
                    } else {
                        entries.push(**pe);
                        p.next();
                    }
                }
                (Some(_), None) => entries.extend(c.by_ref().copied()),
                (None, Some(_)) => entries.extend(p.by_ref().copied()),
                (None, None) => break,
            }
        }
        Ok(Some(ResolvedBag {
            entries,
            type_spec_flags: flags | parent.type_spec_flags,
        }))
    }
}
