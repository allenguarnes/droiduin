//! T2 malformed-input sweep on real aapt2 output: every truncation of the
//! hello APK's `resources.arsc` and manifest, and byte flips in the framework
//! table's index structures, must give `Err` or a usable result, never a panic.

mod common;

use apk::{Config, Event, ResourceTable, XmlParser};

/// Touches every public lookup path; errors are fine, panics are not.
fn walk_table(t: &mut ResourceTable<'_>) {
    t.set_config(&Config {
        ui_mode: Config::UI_MODE_NIGHT_YES,
        sdk_version: 35,
        ..Config::default()
    });
    let pkgs: Vec<u8> = t.packages().map(|p| p.id).collect();
    for p in pkgs {
        let types: Vec<(u8, u32)> = t
            .types(p)
            .filter_map(Result::ok)
            .map(|ty| (ty.id, ty.entry_count))
            .collect();
        for (ty, n) in types {
            for idx in 0..n.min(0x1_0000) {
                let id = (p as u32) << 24 | (ty as u32) << 16 | idx;
                let _ = t.entry(id);
                for e in t.candidates(id).filter_map(Result::ok) {
                    let _ = e.key();
                    if let Some(v) = e.value() {
                        let _ = e.string(v);
                    }
                    if let Some(b) = e.bag() {
                        b.iter().count();
                    }
                }
                let _ = t.resource_name(id);
            }
        }
    }
}

fn walk_xml(d: &[u8]) {
    let Ok(mut p) = XmlParser::new(d) else { return };
    while let Ok(ev) = p.next() {
        if ev == Event::EndDocument {
            break;
        }
        let _ = (p.name(), p.namespace(), p.text());
        for i in 0..p.attribute_count() {
            let a = p.attribute(i).unwrap();
            let _ = (a.name(), a.namespace(), a.raw_value(), a.resource_id());
        }
    }
}

/// `d[..n]`, and the same with the root chunk's size patched to `n` so the
/// truncation reaches inner chunks instead of failing at the root.
fn truncations(d: &[u8]) -> impl Iterator<Item = Vec<u8>> + '_ {
    (0..d.len()).flat_map(move |n| {
        let mut patched = d[..n].to_vec();
        if n >= 8 {
            patched[4..8].copy_from_slice(&(n as u32).to_le_bytes());
        }
        [d[..n].to_vec(), patched]
    })
}

#[test]
fn hello_truncations() {
    if !common::have_sdk() {
        return;
    }
    let apk = common::hello_apk();
    let arsc = common::unzip(apk, "resources.arsc");
    for cut in truncations(&arsc) {
        if let Ok(mut t) = ResourceTable::new(&[&cut]) {
            walk_table(&mut t);
        }
    }
    for file in ["AndroidManifest.xml", "res/layout/activity_main.xml"] {
        truncations(&common::unzip(apk, file)).for_each(|cut| walk_xml(&cut));
    }
}

#[test]
fn framework_byte_flips() {
    if !common::have_sdk() {
        return;
    }
    let fw = common::framework_arsc();
    // Skip the 15 MB global string pool: flips there only corrupt string text.
    let pool_size = u32::from_le_bytes(fw[16..20].try_into().unwrap()) as usize;
    let start = 12 + pool_size;
    let mut rng = 0x9e37_79b9_7f4a_7c15u64;
    for _ in 0..4 {
        rng ^= rng << 13;
        rng ^= rng >> 7;
        rng ^= rng << 17;
        let at = start + (rng as usize) % (fw.len() - start);
        let mut c = fw.to_vec();
        c[at] ^= 1 << (rng >> 60 & 7);
        if let Ok(mut t) = ResourceTable::new(&[&c]) {
            walk_table(&mut t);
        }
    }
}
