//! Material You: the effective accent's system palette and Material 3 role colors
//! (`settings::Palette`, `settings::DynamicColors`) replace framework-res's `system_*` color
//! resources, as SystemUI's theme overlay does on Android.
//!
//! One process-wide override table, sorted `(resid, argb)` pairs. The names are resolved to
//! ids once, from the first framework-res table seen (its ids are the same in every
//! AssetManager). Each AssetManager's [`super::assets::Tables`] holds the table current at
//! its last refresh and refreshes when [`generation`] moves; without an accent there is no
//! table, and a lookup pays one `Option` check.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use apk::ResourceTable;
use settings::Effective;

/// Sorted by resource id.
pub(crate) type Overrides = Arc<[(u32, u32)]>;

#[derive(Default)]
struct State {
    /// `(accent, contrast)` the colors were made from; `None` for no overrides.
    seed: Option<(u32, f32)>,
    /// framework-res color name and ARGB.
    named: Vec<(String, u32)>,
    /// framework-res `system_*` color ids by name, once known.
    ids: Option<HashMap<String, u32>>,
    /// `named` by id, built on first use after each install.
    table: Option<Overrides>,
}

static STATE: Mutex<State> = Mutex::new(State {
    seed: None,
    named: Vec::new(),
    ids: None,
    table: None,
});
/// Bumped by every [`install`] that changes the colors.
static GENERATION: AtomicU64 = AtomicU64::new(0);

/// Makes `effective`'s palette the override set; AssetManagers pick it up on their next
/// lookup. A no-op when the accent and contrast are unchanged.
pub(crate) fn install(effective: &Effective) {
    let seed = effective.accent.map(|a| (a, effective.contrast));
    let mut s = STATE.lock().unwrap_or_else(|e| e.into_inner());
    if s.seed == seed {
        return;
    }
    s.seed = seed;
    s.named = match (effective.palette(), effective.dynamic_colors()) {
        (Some(p), Some(d)) => p.named().chain(d.named()).collect(),
        _ => Vec::new(),
    };
    s.table = None;
    GENERATION.fetch_add(1, Ordering::Release);
}

pub(crate) fn generation() -> u64 {
    GENERATION.load(Ordering::Acquire)
}

/// The current overrides, with ids from `table` (which holds framework-res); `None`
/// without an accent, or while no table with framework-res was seen.
pub(crate) fn overrides(table: &ResourceTable) -> Option<Overrides> {
    let mut s = STATE.lock().unwrap_or_else(|e| e.into_inner());
    if s.named.is_empty() {
        return None;
    }
    if let Some(t) = &s.table {
        return Some(t.clone());
    }
    if s.ids.is_none() {
        s.ids = system_color_ids(table);
    }
    let ids = s.ids.as_ref()?;
    let mut by_id: Vec<(u32, u32)> = s
        .named
        .iter()
        .filter_map(|(name, argb)| Some((*ids.get(name)?, *argb)))
        .collect();
    by_id.sort_unstable();
    let t: Overrides = by_id.into();
    s.table = Some(t.clone());
    Some(t)
}

/// framework-res's `android:color/system_*` ids by entry name; `None` without framework-res.
fn system_color_ids(table: &ResourceTable) -> Option<HashMap<String, u32>> {
    let ty = table
        .types(0x01)
        .filter_map(Result::ok)
        .find(|t| t.name == "color")?;
    let mut ids = HashMap::new();
    for e in 0..ty.entry_count {
        let id = 0x0100_0000 | (ty.id as u32) << 16 | e;
        if let Ok(Some(name)) = table.resource_name(id) {
            let entry = name.entry.to_string();
            if entry.starts_with("system_") {
                ids.insert(entry, id);
            }
        }
    }
    Some(ids)
}

/// The override of `resid` in `overrides`.
pub(crate) fn lookup(overrides: &[(u32, u32)], resid: u32) -> Option<u32> {
    if resid >> 24 != 0x01 {
        return None;
    }
    overrides
        .binary_search_by_key(&resid, |&(id, _)| id)
        .ok()
        .map(|i| overrides[i].1)
}
