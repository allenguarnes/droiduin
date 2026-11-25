//! The unresolved-import scan: maps every `lib/<ABI>/*.so` of the compat APKs (mapped, not
//! relocated or initialized) and lists each strong import that would not bind, as the loader
//! binds it: the library's local group (its `DT_NEEDED` tree, breadth-first), where bionic
//! system libraries answer through the shim. Run with
//! `cargo test -p droiduin ndk::scan -- --ignored --nocapture`; it reads the APKs cached in
//! `target/apks/compat/` and extracts their libraries under `target/ndk-scan/`. With
//! `DROIDUIN_SCAN_DIR=<dir>`, `dir_imports_resolve` scans the libraries in that directory
//! instead (an app's unpacked libraries, such as SoLoader's `lib-compressed`).

use std::{
    collections::BTreeMap,
    fs::{self, File},
    path::{Path, PathBuf},
};

use super::{elf, library::Library, shim};

/// The strong imports of each library in `dir` that bind nowhere, by library file name.
fn unresolved(dir: &Path) -> BTreeMap<String, Vec<String>> {
    let mut libs: Vec<Library> = fs::read_dir(dir)
        .unwrap()
        .filter_map(|e| Library::map(&e.ok()?.path()).ok())
        .collect();
    libs.sort_by(|a, b| a.file_name.cmp(&b.file_name));
    let by_name = |n: &str| libs.iter().position(|l| l.soname == n || l.file_name == n);
    let mut out = BTreeMap::new();
    for lib in &libs {
        // The local group: app libraries by index, system libraries by name.
        let (mut group, mut system): (Vec<usize>, Vec<&'static shim::SystemLib>) =
            (vec![by_name(&lib.file_name).unwrap()], Vec::new());
        let mut missing = Vec::new();
        let mut i = 0;
        while i < group.len() {
            for name in &libs[group[i]].needed {
                if let Some(sys) = shim::system_lib(name) {
                    if !system.iter().any(|s| std::ptr::eq(*s, sys)) {
                        system.push(sys);
                    }
                } else if let Some(j) = by_name(name) {
                    if !group.contains(&j) {
                        group.push(j);
                    }
                } else if !missing.contains(name) {
                    missing.push(name.clone());
                }
            }
            i += 1;
        }
        let mut bad: Vec<String> = missing.iter().map(|n| format!("(library {n})")).collect();
        for name in lib.imports() {
            let (gnu, sysv) = (elf::gnu_hash(name), elf::sysv_hash(name));
            let found = group.iter().any(|&j| {
                libs[j].find(name, gnu, sysv).is_some()
                    || libs[j].find_tls(name, gnu, sysv).is_some()
            }) || system.iter().any(|s| shim::lookup(s, name).is_some());
            if !found {
                bad.push(String::from_utf8_lossy(name).into_owned());
            }
        }
        out.insert(lib.file_name.clone(), bad);
    }
    for lib in &libs {
        lib.unmap();
    }
    out
}

/// Extracts the libraries for our ABI ([`crate::device::ABI`]) of `apk` into `out`; false if it has none.
fn extract(apk: &Path, out: &Path) -> bool {
    let mut zip = zip::ZipArchive::new(File::open(apk).unwrap()).unwrap();
    let _ = fs::remove_dir_all(out);
    let mut any = false;
    let dir = format!("lib/{}/", crate::device::ABI);
    for i in 0..zip.len() {
        let mut f = zip.by_index(i).unwrap();
        let name = f.name().unwrap().into_owned();
        let Some(name) = name.strip_prefix(&dir).map(str::to_owned) else {
            continue;
        };
        if name.is_empty() || name.contains('/') {
            continue;
        }
        fs::create_dir_all(out).unwrap();
        std::io::copy(&mut f, &mut File::create(out.join(name)).unwrap()).unwrap();
        any = true;
    }
    any
}

#[test]
#[ignore = "reads the cached compat APKs; run on demand"]
fn compat_apk_imports_resolve() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    // Worktrees share the main checkout's APK cache.
    let cache = [
        root.join("target/apks/compat"),
        PathBuf::from(std::env::var("DROIDUIN_COMPAT_APKS").unwrap_or_default()),
    ]
    .into_iter()
    .find(|d| d.is_dir())
    .expect("no target/apks/compat (set DROIDUIN_COMPAT_APKS)");
    let mut apks: Vec<PathBuf> = fs::read_dir(&cache)
        .unwrap()
        .filter_map(|e| Some(e.ok()?.path()))
        .filter(|p| p.extension().is_some_and(|e| e == "apk"))
        .collect();
    apks.sort();
    let mut total = 0;
    for apk in &apks {
        let stem = apk.file_stem().unwrap().to_string_lossy();
        let dir = root.join("target/ndk-scan").join(&*stem);
        if !extract(apk, &dir) {
            continue;
        }
        let per_lib = unresolved(&dir);
        let n: usize = per_lib.values().map(Vec::len).sum();
        total += n;
        println!("{stem}: {n} unresolved");
        for (lib, names) in per_lib.iter().filter(|(_, v)| !v.is_empty()) {
            println!("  {lib}: {}", names.join(" "));
        }
    }
    println!("total: {total} unresolved");
}

#[test]
#[ignore = "scans $DROIDUIN_SCAN_DIR; run on demand"]
fn dir_imports_resolve() {
    let dir = PathBuf::from(std::env::var("DROIDUIN_SCAN_DIR").expect("set DROIDUIN_SCAN_DIR"));
    let per_lib = unresolved(&dir);
    for (lib, names) in per_lib.iter().filter(|(_, v)| !v.is_empty()) {
        println!("  {lib}: {}", names.join(" "));
    }
    let n: usize = per_lib.values().map(Vec::len).sum();
    println!("total: {n} unresolved in {} libraries", per_lib.len());
}
