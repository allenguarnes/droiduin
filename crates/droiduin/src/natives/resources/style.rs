//! Themes and attribute resolution: `obtainStyledAttributes` in Rust.
//!
//! Mirrors AOSP `libs/androidfw` at android-15.0.0_r36: `AssetManager2::
//! GetResource`/`ResolveReference`, `Theme::ApplyStyle`/`GetAttribute`/
//! `ResolveAttributeReference`, and `AttributeResolution.cpp` `ApplyStyle` and
//! `RetrieveAttributes`. Output rows use `TypedArray`'s layout
//! ([`STYLE_NUM_ENTRIES`] ints per attribute).
//!
//! Beyond AOSP: a theme caches the fully resolved value of each of its
//! attributes (attribute chain plus reference chain), so repeated lookups of
//! the same theme attribute are one binary search. Style bags are merged with
//! their parents once per configuration ([`Tables::bag`]).

use std::sync::Arc;

use apk::{ResolvedBag, ResolvedBagEntry, Value, XmlParser};

use super::assets::Tables;

/// Ints per attribute in `TypedArray.mData`.
pub(crate) const STYLE_NUM_ENTRIES: usize = 7;
const STYLE_TYPE: usize = 0;
const STYLE_DATA: usize = 1;
const STYLE_ASSET_COOKIE: usize = 2;
const STYLE_RESOURCE_ID: usize = 3;
const STYLE_CHANGING_CONFIGURATIONS: usize = 4;
const STYLE_DENSITY: usize = 5;
const STYLE_SOURCE_RESOURCE_ID: usize = 6;

/// Bound on attribute and reference chains, as AOSP's `kMaxIterations`.
const MAX_ITERATIONS: u32 = 20;

/// A value and where it came from (AOSP `AssetManager2::SelectedValue`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct Selected {
    pub ty: u8,
    pub data: u32,
    /// Table index (APK cookie) the value came from; -1 for none (e.g. XML).
    pub cookie: i32,
    /// `ResTable_typeSpec` configuration-change flags.
    pub flags: u32,
    /// Resource id the value was finally read from; 0 when not from a lookup.
    pub resid: u32,
    /// Density of the configuration the value was defined for.
    pub density: u16,
}

impl Selected {
    pub const NULL: Selected = Selected {
        ty: Value::TYPE_NULL,
        data: Value::DATA_NULL_UNDEFINED,
        cookie: -1,
        flags: 0,
        resid: 0,
        density: 0,
    };

    fn from_bag(bag: &ResolvedBag, e: &ResolvedBagEntry) -> Selected {
        Selected {
            ty: e.value.data_type,
            data: e.value.data,
            cookie: e.table as i32,
            flags: bag.type_spec_flags,
            ..Selected::NULL
        }
    }

    fn is_null(&self) -> bool {
        self.ty == Value::TYPE_NULL
    }

    fn is_empty(&self) -> bool {
        self.ty == Value::TYPE_NULL && self.data == Value::DATA_NULL_EMPTY
    }

    /// Cookie as Java sees it: APK index + 1, or -1 for none.
    pub fn java_cookie(&self) -> i32 {
        if self.cookie >= 0 {
            self.cookie + 1
        } else {
            -1
        }
    }

    /// Writes one `TypedArray` row.
    fn write(&self, out: &mut [i32], source_resid: u32) {
        out[STYLE_TYPE] = self.ty as i32;
        out[STYLE_DATA] = self.data as i32;
        out[STYLE_ASSET_COOKIE] = self.java_cookie();
        out[STYLE_RESOURCE_ID] = self.resid as i32;
        out[STYLE_CHANGING_CONFIGURATIONS] = self.flags as i32;
        out[STYLE_DENSITY] = self.density as i32;
        out[STYLE_SOURCE_RESOURCE_ID] = source_resid as i32;
    }
}

fn is_undefined(ty: u8, data: u32) -> bool {
    ty == Value::TYPE_NULL && data != Value::DATA_NULL_EMPTY
}

/// The best value of resource `resid`. A bag reads as a reference to
/// itself when `may_be_bag`, else as missing.
pub(crate) fn get_resource(tables: &Tables, resid: u32, may_be_bag: bool) -> Option<Selected> {
    get_resource_for_density(tables, resid, may_be_bag, 0)
}

/// As [`get_resource`], picked for a device of `density` dpi (0: the configured one), as
/// `AssetManager2::GetResource`'s density override.
pub(crate) fn get_resource_for_density(
    tables: &Tables,
    resid: u32,
    may_be_bag: bool,
    density: u16,
) -> Option<Selected> {
    let t = tables.table();
    if let Some((ty, data)) = tables.value_override(resid) {
        return Some(Selected {
            ty,
            data,
            cookie: 0,
            flags: t.spec_flags(resid).unwrap_or(0),
            resid,
            density: 0,
        });
    }
    let entry = t.entry_for_density(resid, density).ok()??;
    let (ty, data) = match entry.value() {
        Some(v) => (v.data_type, v.data),
        None if may_be_bag => (Value::TYPE_REFERENCE, resid),
        None => return None,
    };
    Some(Selected {
        ty,
        data,
        cookie: entry.table_index() as i32,
        flags: t.spec_flags(resid).unwrap_or(0),
        resid,
        density: entry.config().density,
    })
}

/// Follows a `TYPE_REFERENCE` chain to its final value. On a missing
/// resource, `v` keeps the last value that resolved.
pub(crate) fn resolve_reference(tables: &Tables, v: &mut Selected) {
    if v.ty != Value::TYPE_REFERENCE || v.data == 0 {
        return;
    }
    let original_flags = v.flags;
    let mut combined_flags = 0;
    let mut resid = v.data;
    for i in 0.. {
        let Some(r) = get_resource(tables, resid, true) else {
            v.resid = resid;
            return;
        };
        *v = r;
        v.flags |= combined_flags;
        if r.ty != Value::TYPE_REFERENCE
            || r.data == Value::DATA_NULL_UNDEFINED
            || r.data == resid
            || i == MAX_ITERATIONS
        {
            v.flags |= original_flags;
            return;
        }
        combined_flags = r.flags;
        resid = r.data;
    }
}

/// Item `key` of bag `resid` (e.g. a plurals quantity, `ResTable_map::ATTR_ONE`), references
/// resolved (AOSP `AssetManager2::GetBag` + `ResolveReference`); `None` when `resid` is not a
/// bag or lacks the item.
pub(crate) fn bag_value(tables: &Tables, resid: u32, key: u32) -> Option<Selected> {
    let bag = tables.bag(resid)?;
    let mut v = Selected::from_bag(&bag, bag.find(key)?);
    resolve_reference(tables, &mut v);
    Some(v)
}

/// The items of array resource `resid` (`<array>`, `<string-array>`,
/// `<integer-array>`), references resolved, as `TypedArray` rows written to
/// `out` (AOSP `AssetManager::GetResourceArray`). False when `resid` is not a bag.
pub(crate) fn resource_array(tables: &Tables, resid: u32, out: &mut Vec<i32>) -> bool {
    let Some(bag) = tables.bag(resid) else {
        return false;
    };
    out.resize(bag.entries.len() * STYLE_NUM_ENTRIES, 0);
    let (rows, _) = out.as_chunks_mut::<STYLE_NUM_ENTRIES>();
    for (e, row) in bag.entries.iter().zip(rows) {
        let mut v = Selected::from_bag(&bag, e);
        resolve_reference(tables, &mut v);
        if v.ty == Value::TYPE_REFERENCE && v.data == 0 {
            v = Selected::NULL;
        }
        v.write(row, 0);
    }
    true
}

#[derive(Debug, Clone, Copy)]
struct ThemeEntry {
    ty: u8,
    data: u32,
    cookie: i32,
    flags: u32,
}

/// A theme's resolved value of one attribute, computed on first use.
#[derive(Debug, Clone, Copy)]
enum Cached {
    Unknown,
    Missing,
    Value(Selected),
}

/// Applied styles merged into one attribute map (AOSP `Theme`).
#[derive(Debug, Clone)]
pub(crate) struct Theme {
    /// Sorted attribute ids; `entries` and `resolved` are parallel to it.
    keys: Vec<u32>,
    entries: Vec<ThemeEntry>,
    resolved: Vec<Cached>,
    type_spec_flags: u32,
    /// Styles applied so far, replayed after a configuration change.
    applied: Vec<(u32, bool)>,
    generation: u64,
}

impl Theme {
    pub fn new(tables: &Tables) -> Theme {
        Theme {
            keys: Vec::new(),
            entries: Vec::new(),
            resolved: Vec::new(),
            type_spec_flags: 0,
            applied: Vec::new(),
            generation: tables.generation(),
        }
    }

    pub fn type_spec_flags(&self) -> u32 {
        self.type_spec_flags
    }

    /// Rebuilds from the applied styles if the configuration changed since
    /// the theme was built. Call before every lookup.
    pub fn sync(&mut self, tables: &Tables) {
        if self.generation == tables.generation() {
            return;
        }
        self.generation = tables.generation();
        self.keys.clear();
        self.entries.clear();
        self.type_spec_flags = 0;
        self.resolved.clear();
        for (resid, force) in std::mem::take(&mut self.applied) {
            self.apply_style(tables, resid, force);
        }
    }

    /// Merges style `resid` (with its parents) into the theme. Without
    /// `force`, attributes the theme already has are kept. Returns false if
    /// `resid` is not a style.
    pub fn apply_style(&mut self, tables: &Tables, resid: u32, force: bool) -> bool {
        self.sync(tables);
        let Some(bag) = tables.bag(resid) else {
            return false;
        };
        self.applied.push((resid, force));
        self.type_spec_flags |= bag.type_spec_flags;
        // One merge of two sorted lists into tables of exactly the merged size, rather than
        // an insert per attribute (a theme holds over a thousand).
        debug_assert!(bag.entries.is_sorted_by_key(|e| e.key));
        let cap = self.keys.len() + bag.entries.len();
        let (mut keys, mut entries) = (Vec::with_capacity(cap), Vec::with_capacity(cap));
        let mut old = 0;
        let mut wrote_undefined = false;
        for e in &bag.entries {
            let undefined = is_undefined(e.value.data_type, e.value.data);
            if !force && undefined {
                continue;
            }
            let entry = ThemeEntry {
                ty: e.value.data_type,
                data: e.value.data,
                cookie: e.table as i32,
                flags: bag.type_spec_flags,
            };
            let below = self.keys[old..].partition_point(|&k| k <= e.key);
            keys.extend_from_slice(&self.keys[old..old + below]);
            entries.extend_from_slice(&self.entries[old..old + below]);
            old += below;
            if keys.last() == Some(&e.key) {
                let last = entries.last_mut().expect("parallel to keys");
                if force || is_undefined(last.ty, last.data) {
                    *last = entry;
                    wrote_undefined |= undefined;
                }
            } else if !undefined {
                keys.push(e.key);
                entries.push(entry);
            }
        }
        keys.extend_from_slice(&self.keys[old..]);
        entries.extend_from_slice(&self.entries[old..]);
        if wrote_undefined {
            let mut kept = 0;
            for i in 0..keys.len() {
                if !is_undefined(entries[i].ty, entries[i].data) {
                    keys[kept] = keys[i];
                    entries[kept] = entries[i];
                    kept += 1;
                }
            }
            keys.truncate(kept);
            entries.truncate(kept);
        }
        keys.shrink_to_fit();
        entries.shrink_to_fit();
        self.resolved = vec![Cached::Unknown; keys.len()];
        self.keys = keys;
        self.entries = entries;
        true
    }

    /// Makes this theme a copy of `other`.
    pub fn set_to(&mut self, other: &Theme) {
        self.clone_from(other);
    }

    /// Attribute `attr` from the theme, following `?attr` chains but not
    /// references (AOSP `Theme::GetAttribute`).
    pub fn get_attribute(&self, attr: u32) -> Option<Selected> {
        let mut flags = 0;
        let mut resid = attr;
        for _ in 0..=MAX_ITERATIONS {
            let i = self.keys.binary_search(&resid).ok()?;
            let e = self.entries[i];
            if is_undefined(e.ty, e.data) {
                return None;
            }
            flags |= e.flags;
            if e.ty == Value::TYPE_ATTRIBUTE {
                resid = e.data;
                continue;
            }
            return Some(Selected {
                ty: e.ty,
                data: e.data,
                cookie: e.cookie,
                flags,
                ..Selected::NULL
            });
        }
        None
    }

    /// Attribute `attr` resolved to its final value, cached per theme.
    pub fn resolved_attribute(&mut self, tables: &Tables, attr: u32) -> Option<Selected> {
        let i = self.keys.binary_search(&attr).ok()?;
        match self.resolved[i] {
            Cached::Value(v) => return Some(v),
            Cached::Missing => return None,
            Cached::Unknown => {}
        }
        let v = self.get_attribute(attr).map(|mut v| {
            resolve_reference(tables, &mut v);
            v
        });
        self.resolved[i] = v.map_or(Cached::Missing, Cached::Value);
        v
    }

    /// Resolves `?attr` through the theme and `@ref` chains. Returns false
    /// (leaving `v` as is) when the theme lacks the attribute.
    fn resolve_attribute_reference(&mut self, tables: &Tables, v: &mut Selected) -> bool {
        if v.ty != Value::TYPE_ATTRIBUTE {
            resolve_reference(tables, v);
            return true;
        }
        match self.resolved_attribute(tables, v.data) {
            Some(mut r) => {
                r.flags |= v.flags;
                *v = r;
                true
            }
            None => false,
        }
    }

    /// Bag of the style a theme attribute or reference names (AOSP `ResolveBag`).
    fn style_bag(&self, tables: &Tables, v: Selected) -> Option<Arc<ResolvedBag>> {
        (v.ty == Value::TYPE_REFERENCE)
            .then(|| tables.bag(v.data))
            .flatten()
    }
}

/// The start tag whose attributes feed a resolution, and the resource id of
/// its document (reported as the source of XML values).
#[derive(Clone, Copy)]
pub(crate) struct XmlAttrs<'p, 'a> {
    pub parser: &'p XmlParser<'a>,
    pub source_resid: u32,
}

/// Caller-owned buffers reused across calls, so resolution does not allocate.
#[derive(Default)]
pub(crate) struct Scratch {
    /// (attribute resource id, index) of the current tag's attributes.
    xml_ids: Vec<(u32, usize)>,
}

impl Scratch {
    fn load_xml(&mut self, xml: Option<XmlAttrs<'_, '_>>) {
        self.xml_ids.clear();
        if let Some(x) = xml {
            let p = x.parser;
            self.xml_ids
                .extend((0..p.attribute_count()).filter_map(|i| {
                    p.attribute(i)
                        .and_then(|a| a.resource_id())
                        .map(|id| (id, i))
                }));
        }
    }

    fn find_xml(&self, attr: u32) -> Option<usize> {
        self.xml_ids
            .iter()
            .find(|&&(id, _)| id == attr)
            .map(|&(_, i)| i)
    }
}

/// `TypedArray` rows for `attrs` (AOSP `ApplyStyle`). Precedence: XML
/// attribute, the tag's `style=`, `def_style_attr` (through the theme), else
/// `def_style_res`, then the theme. `out_values` holds
/// `attrs.len() * STYLE_NUM_ENTRIES` ints; `out_indices[0]` receives the
/// count of defined attributes, followed by their indices.
#[expect(clippy::too_many_arguments, reason = "mirrors AOSP ApplyStyle")]
pub(crate) fn apply_style(
    theme: &mut Theme,
    tables: &Tables,
    xml: Option<XmlAttrs<'_, '_>>,
    def_style_attr: u32,
    def_style_res: u32,
    attrs: &[u32],
    out_values: &mut [i32],
    out_indices: &mut [i32],
    scratch: &mut Scratch,
) {
    theme.sync(tables);

    // Default style from the theme attribute, else from the resource id.
    let mut def_style_flags = 0;
    let mut def_style = None;
    if def_style_attr != 0
        && let Some(v) = theme.get_attribute(def_style_attr)
    {
        def_style_flags |= v.flags;
        def_style = theme.style_bag(tables, v);
    }
    if def_style.is_none() && def_style_res != 0 {
        def_style = tables.bag(def_style_res);
    }

    // The tag's `style=` attribute. As in AOSP, its theme flags are added to
    // the default style's flags.
    let xml_style_flags = 0;
    let xml_style = xml.and_then(|x| {
        let p = x.parser;
        let v = p.attribute(p.style_attribute()?)?.value;
        match v.data_type {
            Value::TYPE_ATTRIBUTE => {
                let r = theme.get_attribute(v.data)?;
                def_style_flags |= r.flags;
                theme.style_bag(tables, r)
            }
            Value::TYPE_REFERENCE => tables.bag(v.data),
            _ => None,
        }
    });

    scratch.load_xml(xml);
    let mut n_indices = 0;
    for (ii, (&attr, row)) in attrs
        .iter()
        .zip(out_values.as_chunks_mut::<STYLE_NUM_ENTRIES>().0.iter_mut())
        .enumerate()
    {
        let mut v = Selected::NULL;
        let mut source = 0;

        if let (Some(x), Some(i)) = (xml, scratch.find_xml(attr))
            && let Some(a) = x.parser.attribute(i)
        {
            v.ty = a.value.data_type;
            v.data = a.value.data;
            source = x.source_resid;
        }
        for (bag, flags) in [(&xml_style, xml_style_flags), (&def_style, def_style_flags)] {
            if v.is_null()
                && !v.is_empty()
                && let Some(bag) = bag
                && let Some(e) = bag.find(attr)
            {
                v = Selected::from_bag(bag, e);
                v.flags |= flags;
                source = e.style;
            }
        }

        if !v.is_null() {
            theme.resolve_attribute_reference(tables, &mut v);
        } else if !v.is_empty()
            && let Some(t) = theme.resolved_attribute(tables, attr)
        {
            v = t;
        }

        finish(&mut v);
        v.write(row, source);
        if !v.is_null() || v.is_empty() {
            n_indices += 1;
            out_indices[n_indices] = ii as i32;
        }
    }
    out_indices[0] = n_indices as i32;
}

/// `TypedArray` rows for `attrs` from XML attributes only, references
/// resolved without a theme (AOSP `RetrieveAttributes`).
pub(crate) fn retrieve_attributes(
    tables: &Tables,
    xml: XmlAttrs<'_, '_>,
    attrs: &[u32],
    out_values: &mut [i32],
    out_indices: &mut [i32],
    scratch: &mut Scratch,
) {
    scratch.load_xml(Some(xml));
    let mut n_indices = 0;
    for (ii, (&attr, row)) in attrs
        .iter()
        .zip(out_values.as_chunks_mut::<STYLE_NUM_ENTRIES>().0.iter_mut())
        .enumerate()
    {
        let mut v = Selected::NULL;
        if let Some(a) = scratch.find_xml(attr).and_then(|i| xml.parser.attribute(i)) {
            v.ty = a.value.data_type;
            v.data = a.value.data;
            resolve_reference(tables, &mut v);
        }
        finish(&mut v);
        v.write(row, 0);
        if !v.is_null() || v.is_empty() {
            n_indices += 1;
            out_indices[n_indices] = ii as i32;
        }
    }
    out_indices[0] = n_indices as i32;
}

/// `@null` (a reference to 0) reads as undefined.
fn finish(v: &mut Selected) {
    if v.ty == Value::TYPE_REFERENCE && v.data == 0 {
        v.ty = Value::TYPE_NULL;
        v.data = Value::DATA_NULL_UNDEFINED;
        v.cookie = -1;
    }
}

#[cfg(test)]
mod tests {
    //! Run against the real framework-res.apk and the hello test APK; each
    //! test is skipped when they have not been built
    //! (`framework/res/build.sh`, `tests/apks/hello/build.sh`).

    use std::path::Path;

    use apk::Event;

    use super::super::assets::Assets;
    use super::super::xml::XmlState;
    use super::*;

    const TEXT_APPEARANCE: u32 = 0x0101_0034;
    const TEXT_SIZE: u32 = 0x0101_0095;
    const TEXT_COLOR: u32 = 0x0101_0098;
    const TEXT: u32 = 0x0101_014f;
    const PADDING_START: u32 = 0x0101_03b3;
    const TEXT_VIEW_STYLE: u32 = 0x0101_0084;
    const COLOR_ACCENT: u32 = 0x0101_0435;
    const TEXT_COLOR_LINK: u32 = 0x0101_009b;
    const COLOR_FOREGROUND: u32 = 0x0101_0030;

    fn assets() -> Option<Assets> {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
        let paths = [
            root.join("target/framework/framework-res.apk"),
            root.join("tests/apks/hello/build/hello.apk"),
        ];
        if let Some(p) = paths.iter().find(|p| !p.exists()) {
            eprintln!("skipped: {} not built", p.display());
            return None;
        }
        let paths: Vec<String> = paths.iter().map(|p| p.display().to_string()).collect();
        Some(Assets::open(&paths).unwrap())
    }

    fn id(tables: &Tables, name: &str) -> u32 {
        tables.table().find(name).unwrap().unwrap()
    }

    fn material_light(tables: &Tables) -> Theme {
        let mut theme = Theme::new(tables);
        assert!(theme.apply_style(
            tables,
            id(tables, "android:style/Theme.Material.Light"),
            true
        ));
        theme
    }

    /// Opens layout `name` positioned at the first start tag `pick` accepts.
    fn open_layout(
        assets: &Assets,
        tables: &Tables,
        name: &str,
        pick: impl Fn(&XmlParser<'_>) -> bool,
    ) -> XmlState {
        let resid = id(tables, name);
        let v = get_resource(tables, resid, false).unwrap();
        assert_eq!(v.ty, Value::TYPE_STRING);
        let pool = tables.table().string_pool(v.cookie as u16).unwrap();
        let path = pool.get(v.data).unwrap().to_string();
        let mut state =
            XmlState::new(assets.file(v.cookie as usize, &path).unwrap(), resid).unwrap();
        loop {
            match state.next().unwrap() {
                Event::StartTag if pick(state.parser()) => return state,
                Event::EndDocument => panic!("no matching tag in {name}"),
                _ => {}
            }
        }
    }

    fn rows(values: &[i32]) -> Vec<[i32; STYLE_NUM_ENTRIES]> {
        values.as_chunks::<STYLE_NUM_ENTRIES>().0.to_vec()
    }

    #[test]
    fn theme_merges_parent_chain() {
        let Some(assets) = assets() else { return };
        let tables = assets.tables();
        let theme_id = id(&tables, "android:style/Theme.Material.Light");
        let bag = tables.bag(theme_id).unwrap();
        // Theme.Material.Light -> Theme.Light -> Theme: items from all three.
        let mut sources: Vec<u32> = bag.entries.iter().map(|e| e.style).collect();
        sources.sort_unstable();
        sources.dedup();
        assert_eq!(
            sources,
            [
                id(&tables, "android:style/Theme"),
                id(&tables, "android:style/Theme.Light"),
                theme_id,
            ]
        );
        let theme = material_light(&tables);
        // Overridden by the child: Material's text view style, not Theme's.
        let v = theme.get_attribute(TEXT_VIEW_STYLE).unwrap();
        assert_eq!(
            (v.ty, v.data),
            (
                Value::TYPE_REFERENCE,
                id(&tables, "android:style/Widget.Material.Light.TextView")
            )
        );
        // Inherited from the root: present in the theme with its value.
        let root_only = bag
            .entries
            .iter()
            .find(|e| e.style == id(&tables, "android:style/Theme") && e.value.data_type != 2)
            .unwrap();
        assert_eq!(
            theme.get_attribute(root_only.key).unwrap().data,
            root_only.value.data
        );
    }

    #[test]
    fn attribute_and_reference_chains_resolve() {
        let Some(assets) = assets() else { return };
        let tables = assets.tables();
        let mut theme = material_light(&tables);
        let teal = id(&tables, "android:color/material_deep_teal_500");
        // colorAccent = @color/accent_material_light = @color/material_deep_teal_500 (#ff008577, as aapt2 dumps it).
        let v = theme.resolved_attribute(&tables, COLOR_ACCENT).unwrap();
        assert_eq!(
            (v.ty, v.data, v.resid, v.cookie),
            (0x1c, 0xff00_8577, teal, 0)
        );
        // textColorLink = ?attr/colorAccent: the attribute chain alone stops
        // at colorAccent's reference; resolving follows it to the color.
        assert_eq!(
            theme.get_attribute(TEXT_COLOR_LINK).unwrap().data,
            id(&tables, "android:color/accent_material_light")
        );
        assert_eq!(
            theme
                .resolved_attribute(&tables, TEXT_COLOR_LINK)
                .unwrap()
                .resid,
            teal
        );
        // Unresolved form: the reference itself.
        let raw = theme.get_attribute(COLOR_ACCENT).unwrap();
        assert_eq!(
            (raw.ty, raw.data),
            (
                Value::TYPE_REFERENCE,
                id(&tables, "android:color/accent_material_light")
            )
        );
        // A later forced style overrides; a non-forced one keeps what is set.
        let dark = id(&tables, "android:style/Theme.Material");
        let mut t2 = theme.clone();
        t2.apply_style(&tables, dark, false);
        assert_eq!(
            t2.get_attribute(COLOR_FOREGROUND),
            theme.get_attribute(COLOR_FOREGROUND)
        );
        t2.apply_style(&tables, dark, true);
        assert_ne!(
            t2.get_attribute(COLOR_FOREGROUND),
            theme.get_attribute(COLOR_FOREGROUND)
        );
    }

    #[test]
    fn apply_style_merges_into_theme() {
        let Some(assets) = assets() else { return };
        let tables = assets.tables();
        let base = material_light(&tables);
        let table = |t: &Theme| -> Vec<(u32, u8, u32)> {
            t.keys
                .iter()
                .zip(&t.entries)
                .map(|(&k, e)| (k, e.ty, e.data))
                .collect()
        };
        for (name, force) in [
            (
                "android:style/Theme.DeviceDefault.Light.DarkActionBar",
                false,
            ),
            ("android:style/Theme.Material.Light.Dialog", true),
            ("android:style/Theme.Material", false),
            ("android:style/Theme.Material", true),
        ] {
            let resid = id(&tables, name);
            let mut theme = base.clone();
            assert!(theme.apply_style(&tables, resid, force));
            // Without force, attributes the theme has stay; with it, the style's win, and
            // an undefined value removes the attribute.
            let mut expected = table(&base);
            for e in &tables.bag(resid).unwrap().entries {
                let item = (e.key, e.value.data_type, e.value.data);
                let undefined = is_undefined(item.1, item.2);
                match expected.binary_search_by_key(&e.key, |x| x.0) {
                    Ok(i) if force => expected[i] = item,
                    Err(i) if !undefined => expected.insert(i, item),
                    _ => {}
                }
            }
            expected.retain(|&(_, ty, data)| !is_undefined(ty, data));
            assert_eq!(table(&theme), expected, "{name}");
            assert_eq!(theme.resolved.len(), theme.keys.len());
        }
    }

    #[test]
    fn apply_style_precedence() {
        let Some(assets) = assets() else { return };
        let tables = assets.tables();
        let mut theme = material_light(&tables);
        let mut scratch = Scratch::default();
        let attrs = [TEXT_APPEARANCE, TEXT_SIZE, TEXT_COLOR, TEXT];
        let mut values = [0; 4 * STYLE_NUM_ENTRIES];
        let mut indices = [0; 5];

        // hello.apk's TextView: textSize and text in XML, the rest from
        // textViewStyle (Widget.Material.Light.TextView -> ... -> Widget.TextView).
        let layout = id(&tables, "com.example.hello:layout/activity_main");
        let x = open_layout(
            &assets,
            &tables,
            "com.example.hello:layout/activity_main",
            |p| p.name().unwrap().unwrap() == "TextView",
        );
        apply_style(
            &mut theme,
            &tables,
            Some(x.attrs()),
            TEXT_VIEW_STYLE,
            0,
            &attrs,
            &mut values,
            &mut indices,
            &mut scratch,
        );
        let r = rows(&values);
        let widget = id(&tables, "android:style/Widget.TextView") as i32;
        let small = id(&tables, "android:style/TextAppearance.Material.Small") as i32;
        // textAppearance = ?attr/textAppearanceSmall from the default style,
        // resolved through the theme to a style (a bag reads as a reference).
        assert_eq!(
            (r[0][STYLE_TYPE], r[0][STYLE_DATA], r[0][STYLE_RESOURCE_ID]),
            (1, small, small)
        );
        assert_eq!(
            (r[0][STYLE_ASSET_COOKIE], r[0][STYLE_SOURCE_RESOURCE_ID]),
            (1, widget)
        );
        // textSize="24sp" from XML.
        assert_eq!(
            (r[1][STYLE_TYPE], r[1][STYLE_DATA], r[1][STYLE_ASSET_COOKIE]),
            (5, 0x1802, -1)
        );
        assert_eq!(r[1][STYLE_SOURCE_RESOURCE_ID], layout as i32);
        // textColor: nowhere (TextView reads it from the text appearance).
        assert_eq!(r[2][STYLE_TYPE], 0);
        // text="@string/hello": the reference resolved to the app's string.
        let hello = id(&tables, "com.example.hello:string/hello");
        assert_eq!(
            (
                r[3][STYLE_TYPE],
                r[3][STYLE_ASSET_COOKIE],
                r[3][STYLE_RESOURCE_ID]
            ),
            (3, 2, hello as i32)
        );
        assert_eq!(indices, [3, 0, 1, 3, 0]);

        // defStyleRes when no defStyleAttr: the same default style.
        apply_style(
            &mut theme,
            &tables,
            None,
            0,
            widget as u32,
            &attrs,
            &mut values,
            &mut indices,
            &mut scratch,
        );
        assert_eq!(rows(&values)[0][STYLE_SOURCE_RESOURCE_ID], widget);
        assert_eq!(indices[..2], [1, 0]);

        // The theme alone: obtainStyledAttributes(TextAppearance.Material.Small, ...).
        apply_style(
            &mut theme,
            &tables,
            None,
            0,
            small as u32,
            &attrs,
            &mut values,
            &mut indices,
            &mut scratch,
        );
        let r = rows(&values);
        let size = id(&tables, "android:dimen/text_size_small_material") as i32;
        assert_eq!(
            (r[1][STYLE_TYPE], r[1][STYLE_DATA], r[1][STYLE_RESOURCE_ID]),
            (5, 0x0e02, size)
        );
        // textColor = ?attr/textColorTertiary = @color/secondary_text_material_light (a file).
        let csl = id(&tables, "android:color/secondary_text_material_light") as i32;
        assert_eq!((r[2][STYLE_TYPE], r[2][STYLE_RESOURCE_ID]), (3, csl));
    }

    #[test]
    fn xml_style_beats_default_style() {
        let Some(assets) = assets() else { return };
        let tables = assets.tables();
        let mut theme = material_light(&tables);
        let mut scratch = Scratch::default();
        // alert_dialog_material's message: style="@style/TextAppearance.Material.Subhead",
        // paddingStart="?attr/dialogPreferredPadding".
        let x = open_layout(
            &assets,
            &tables,
            "android:layout/alert_dialog_material",
            |p| p.style_attribute().is_some() && p.name().unwrap().unwrap() == "TextView",
        );
        let attrs = [TEXT_APPEARANCE, TEXT_SIZE, PADDING_START];
        let mut values = [0; 3 * STYLE_NUM_ENTRIES];
        let mut indices = [0; 4];
        apply_style(
            &mut theme,
            &tables,
            Some(x.attrs()),
            TEXT_VIEW_STYLE,
            0,
            &attrs,
            &mut values,
            &mut indices,
            &mut scratch,
        );
        let r = rows(&values);
        let subhead = id(&tables, "android:style/TextAppearance.Material.Subhead") as i32;
        assert_eq!(
            r[0][STYLE_SOURCE_RESOURCE_ID],
            id(&tables, "android:style/Widget.TextView") as i32
        );
        assert_eq!(r[1][STYLE_SOURCE_RESOURCE_ID], subhead);
        let subhead_size = id(&tables, "android:dimen/text_size_subhead_material") as i32;
        assert_eq!(
            (r[1][STYLE_TYPE], r[1][STYLE_RESOURCE_ID]),
            (5, subhead_size)
        );
        // ?attr in XML resolves through the theme to the dimension.
        let padding = theme
            .resolved_attribute(&tables, id(&tables, "android:attr/dialogPreferredPadding"))
            .unwrap();
        assert_eq!(
            (r[2][STYLE_TYPE], r[2][STYLE_DATA], r[2][STYLE_RESOURCE_ID]),
            (5, padding.data as i32, padding.resid as i32)
        );
        assert_eq!(
            r[2][STYLE_SOURCE_RESOURCE_ID],
            x.attrs().source_resid as i32
        );
    }

    #[test]
    fn config_change_rebuilds_theme() {
        let Some(assets) = assets() else { return };
        let mut theme = material_light(&assets.tables());
        let before = theme.get_attribute(COLOR_ACCENT);
        let night = apk::Config {
            ui_mode: apk::Config::UI_MODE_NIGHT_YES,
            sdk_version: 35,
            ..apk::Config::default()
        };
        assets.set_config(&night);
        let tables = assets.tables();
        theme.sync(&tables);
        assert_eq!(theme.get_attribute(COLOR_ACCENT), before);
        assert_eq!(theme.applied.len(), 1);
    }

    /// Timing for an AOSP TextView-sized attribute set (`cargo test --release
    /// -- --ignored --nocapture timing`).
    #[test]
    #[ignore]
    fn timing() {
        let start = std::time::Instant::now();
        let Some(assets) = assets() else { return };
        eprintln!(
            "Assets::open: {:.2} ms",
            start.elapsed().as_secs_f64() * 1e3
        );
        let tables = assets.tables();
        let mut theme = material_light(&tables);
        let x = open_layout(
            &assets,
            &tables,
            "com.example.hello:layout/activity_main",
            |p| p.name().unwrap().unwrap() == "TextView",
        );
        // 90 framework attributes around the TextView range.
        let attrs: Vec<u32> = (0x0101_0034..0x0101_0034 + 90).collect();
        let mut values = vec![0; attrs.len() * STYLE_NUM_ENTRIES];
        let mut indices = vec![0; attrs.len() + 1];
        let mut scratch = Scratch::default();
        let n = 100_000;
        let start = std::time::Instant::now();
        for _ in 0..n {
            apply_style(
                &mut theme,
                &tables,
                Some(x.attrs()),
                TEXT_VIEW_STYLE,
                0,
                &attrs,
                &mut values,
                &mut indices,
                &mut scratch,
            );
        }
        let us = start.elapsed().as_secs_f64() * 1e6 / n as f64;
        eprintln!("apply_style, {} attrs: {us:.2} us/call", attrs.len());
    }
}
