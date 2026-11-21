//! T2: public resource IDs of our `framework-res.apk` (built from AOSP by
//! `framework/res/build.sh`) against the SDK's API 35 `android.jar`, which
//! serves only as the oracle. Apps carry these IDs compiled in, so every
//! public resource of the API 35 surface must have the same ID in ours.
//!
//! Ignored by default: it needs the built apk and `platforms/android-35`.
//! Run with `cargo test -p apk --test framework_res -- --ignored --nocapture`.

mod common;

use std::collections::{BTreeMap, HashMap};
use std::path::{Path, PathBuf};

use apk::ResourceTable;

const SPEC_PUBLIC: u32 = 0x4000_0000;

fn framework_res_apk() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/framework/framework-res.apk")
}

fn android_35_jar() -> PathBuf {
    common::sdk().join("platforms/android-35/android.jar")
}

/// `type/entry` and public flag of every resource in package 0x01.
fn resources(t: &ResourceTable<'_>) -> BTreeMap<u32, (String, bool)> {
    let mut out = BTreeMap::new();
    for ty in t.types(0x01) {
        let ty = ty.unwrap();
        for idx in 0..ty.entry_count {
            let id = 0x0100_0000 | (ty.id as u32) << 16 | idx;
            if let Some(name) = t.resource_name(id).unwrap() {
                let public = t.spec_flags(id).unwrap_or(0) & SPEC_PUBLIC != 0;
                out.insert(id, (format!("{}/{}", name.type_name, name.entry), public));
            }
        }
    }
    out
}

/// Staged-to-final ID pairs from `aapt2 dump resources` (`STAGED_ID=`).
fn staged_aliases(apk: &Path) -> BTreeMap<u32, u32> {
    let hex = |s: &str| u32::from_str_radix(s.trim_start_matches("0x"), 16).unwrap();
    common::aapt2_dump("resources", None, apk)
        .lines()
        .filter_map(|l| {
            let rest = l.strip_prefix("    resource 0x")?;
            let staged = l.split_once("STAGED_ID=")?.1;
            Some((hex(staged.trim()), hex(rest.split(' ').next()?)))
        })
        .collect()
}

#[test]
#[ignore = "needs target/framework/framework-res.apk and platforms/android-35"]
fn public_ids_match_sdk_35() {
    let ours_apk = framework_res_apk();
    assert!(
        ours_apk.exists(),
        "{} missing: run framework/res/build.sh",
        ours_apk.display()
    );
    let jar = android_35_jar();
    assert!(
        jar.exists(),
        "{} missing: install platforms;android-35",
        jar.display()
    );

    let ours_arsc = common::unzip(&ours_apk, "resources.arsc");
    let sdk_arsc = common::unzip(&jar, "resources.arsc");
    let ours = resources(&ResourceTable::new(&[&ours_arsc]).unwrap());
    let sdk = resources(&ResourceTable::new(&[&sdk_arsc]).unwrap());

    // Finalized staged resources appear twice in both tables: at the final
    // ID and at the staged ID (for apps built against a preview SDK). The
    // staged-to-final pairs come from aapt2, which reads the alias chunk.
    let ours_aliases = staged_aliases(&ours_apk);
    let sdk_aliases = staged_aliases(&jar);

    let mut matched = 0;
    let mut mismatches = Vec::new();
    for (&id, (name, public)) in &sdk {
        if !public {
            continue;
        }
        match ours.get(&id) {
            Some((n, true)) if n == name => matched += 1,
            other => mismatches.push(format!("{id:#010x} {name}: ours {other:?}")),
        }
    }
    for (staged_id, final_id) in &sdk_aliases {
        if ours_aliases.get(staged_id) != Some(final_id) {
            mismatches.push(format!(
                "staged {staged_id:#010x} -> {final_id:#010x}: ours {:?}",
                ours_aliases.get(staged_id)
            ));
        }
    }

    // Public in ours but not in API 35: must be new names (post-35 staging),
    // never an API 35 name at another ID.
    let sdk_names: HashMap<&str, u32> = sdk.iter().map(|(&id, (n, _))| (n.as_str(), id)).collect();
    let mut added = Vec::new();
    for (&id, (name, public)) in &ours {
        if !public || sdk.get(&id).is_some_and(|(n, p)| *p && n == name) {
            continue;
        }
        match sdk_names.get(name.as_str()) {
            Some(&sdk_id) if sdk.get(&sdk_id).is_some_and(|e| e.1) => mismatches.push(format!(
                "{id:#010x} {name}: API 35 has it at {sdk_id:#010x}"
            )),
            _ => added.push(format!("{id:#010x} {name}")),
        }
    }

    let count = |m: &BTreeMap<u32, (String, bool)>| (m.len(), m.values().filter(|e| e.1).count());
    eprintln!(
        "ours:   {:?} (resources, public), {} staged aliases",
        count(&ours),
        ours_aliases.len()
    );
    eprintln!(
        "api 35: {:?} (resources, public), {} staged aliases",
        count(&sdk),
        sdk_aliases.len()
    );
    eprintln!("api 35 public with the same ID in ours: {matched}");
    eprintln!("public only in ours (after API 35): {}", added.len());
    for a in &added {
        eprintln!("  {a}");
    }
    assert!(
        mismatches.is_empty(),
        "{} mismatches:\n{}",
        mismatches.len(),
        mismatches.join("\n")
    );
}
