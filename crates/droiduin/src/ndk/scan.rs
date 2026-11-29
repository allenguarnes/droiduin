//! The unresolved-import scan: maps an app's native libraries (mapped, not relocated or
//! initialized) and lists each strong import that would not bind, as the loader binds it:
//! the library's local group (its `DT_NEEDED` tree, breadth-first), where bionic system
//! libraries answer through the shim. A `DT_NEEDED` library that is neither a system library
//! nor in the directory is listed instead of the imports it would answer, and a file the
//! loader refuses to map with the reason. `tests/compat/ndk-scan.sh` collects a corpus of apps'
//! libraries and runs `corpus_imports_resolve`, which ranks what binds nowhere by how many
//! apps need it. With `DROIDUIN_SCAN_DIR=<dir>`, `dir_imports_resolve` scans one directory
//! of libraries (an app's unpacked libraries, such as SoLoader's `lib-compressed`).

use std::{
    collections::BTreeMap,
    fs,
    io::Read,
    path::{Path, PathBuf},
};

use super::{elf, library::Library, shim};

/// The strong imports of each library in `dir` that bind nowhere, by library file name.
fn unresolved(dir: &Path) -> BTreeMap<String, Vec<String>> {
    let mut out = BTreeMap::new();
    let mut libs: Vec<Library> = Vec::new();
    for path in fs::read_dir(dir)
        .unwrap()
        .filter_map(|e| Some(e.ok()?.path()))
    {
        // Not ELF: data apps ship as `lib*.so` to have it extracted (Seal's zipped tools).
        let mut magic = [0u8; 4];
        let elf = fs::File::open(&path).and_then(|mut f| f.read_exact(&mut magic));
        if elf.is_err() || magic != *b"\x7fELF" {
            continue;
        }
        match Library::map(&path) {
            Ok(l) => libs.push(l),
            Err(e) => {
                let name = path.file_name().unwrap().to_string_lossy().into_owned();
                out.insert(name, vec![format!("(cannot map: {e})")]);
            }
        }
    }
    libs.sort_by(|a, b| a.file_name.cmp(&b.file_name));
    let by_name = |n: &str| libs.iter().position(|l| l.soname == n || l.file_name == n);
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
        // A missing library would answer most of the rest: name only the library.
        for name in lib.imports().filter(|_| missing.is_empty()) {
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

/// Every app directory of the corpus at `$DROIDUIN_SCAN_CORPUS` (`<corpus>/<app>/*.so`, as
/// `tests/compat/ndk-scan.sh` collects it), scanned per app; prints each app's unresolved
/// imports, then the imports and libraries that bind nowhere, ranked by how many apps (and
/// libraries) need them.
#[test]
#[ignore = "scans $DROIDUIN_SCAN_CORPUS; run through tests/compat/ndk-scan.sh"]
fn corpus_imports_resolve() {
    let corpus =
        PathBuf::from(std::env::var("DROIDUIN_SCAN_CORPUS").expect("set DROIDUIN_SCAN_CORPUS"));
    let mut apps: Vec<PathBuf> = fs::read_dir(&corpus)
        .unwrap()
        .filter_map(|e| Some(e.ok()?.path()))
        .filter(|p| p.is_dir())
        .collect();
    apps.sort();
    // name -> (apps, libraries)
    let mut rank: BTreeMap<String, (usize, usize)> = BTreeMap::new();
    for app in &apps {
        let per_lib = unresolved(app);
        let mut seen: Vec<&str> = Vec::new();
        for names in per_lib.values() {
            for n in names {
                let e = rank.entry(n.clone()).or_default();
                e.1 += 1;
                if !seen.contains(&n.as_str()) {
                    seen.push(n);
                    e.0 += 1;
                }
            }
        }
        let name = app.file_name().unwrap().to_string_lossy();
        println!(
            "{name}: {} libraries, {} unresolved",
            per_lib.len(),
            seen.len()
        );
        for (lib, names) in per_lib.iter().filter(|(_, v)| !v.is_empty()) {
            println!("  {lib}: {}", names.join(" "));
        }
    }
    let mut ranked: Vec<_> = rank.into_iter().collect();
    ranked.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    println!("\nranked (apps libraries name):");
    for (name, (apps, libs)) in &ranked {
        println!("{apps:4} {libs:5} {name}");
    }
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
