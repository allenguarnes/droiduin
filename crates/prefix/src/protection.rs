//! Protection libraries (anti-tamper, anti-cheat, app shielding) an app ships, found by
//! their native libraries' file names (`lib/<abi>/<file>`, any ABI, base and splits), which
//! install and `inspect` read anyway. Only for a notice: their terms of service may not
//! allow running the app outside a phone. Nothing installs or runs differently.
//!
//! `droiduin install` records the products found in `data/app/<pkg>/protection`, one name
//! per line (no file when none), beside `lib/` (which a reinstall replaces whole), so the hub
//! reads them without scanning the APKs again; `droiduin inspect` prints them for the
//! install prompt.

use std::{fs, io, path::Path};

/// A product and its library file names; `*` stands for any run of characters. Markers are
/// exact names from a public source each, never guesses, to avoid false positives.
struct Product {
    name: &'static str,
    libs: &'static [&'static str],
}

const PRODUCTS: &[Product] = &[
    // Google Play's automatic integrity protection (PairIP): com.pairip.VMRunner's native
    // executeVM is in libpairipcore.so (github.com/Solaree/pairipcore, a public analysis;
    // Google documents no names); seen in Surfshark's Play build.
    Product {
        name: "Google PairIP",
        libs: &["libpairipcore.so"],
    },
    // NetEase Yidun's game protection (HTProtect): its integration guide says the package
    // "must include lib/xxx/libNetHTProtect.so" (support.dun.163.com/documents/
    // 761315885761396736); seen in com.run.tower.defense.
    Product {
        name: "NetEase Yidun",
        libs: &["libNetHTProtect.so"],
    },
    // Supercell's own anti-tamper, in each game's main library (libsupercell_<game>.so):
    // seen in Clash of Clans (libsupercell_clashofclans.so), which checks /proc/self/maps
    // and calls exit(101).
    Product {
        name: "Supercell anti-tamper",
        libs: &["libsupercell_*.so"],
    },
    // Tencent Legu: its first stage is "usually named libshella (ARM) or libshellx (x86)",
    // with a version suffix (blog.quarkslab.com/qbdi-070.html).
    Product {
        name: "Tencent Legu",
        libs: &["libshella-*.so", "libshellx-*.so"],
    },
    // Bangcle (SecNeo): lib/armeabi/libsecexe.so and libsecmain.so (Virus Bulletin 2014,
    // virusbulletin.com/uploads/pdf/conference/vb2014/VB2014-Yu.pdf, table 1). Newer:
    // libDexHelper (blog.quarkslab.com/dji-the-art-of-obfuscation.html; its x86 build,
    // hybrid-analysis.com sample d008f944a42a).
    Product {
        name: "Bangcle",
        libs: &[
            "libsecexe.so",
            "libsecmain.so",
            "libDexHelper.so",
            "libDexHelper-x86.so",
        ],
    },
    // ijiami: lib/armeabi/libexecmain.so (same paper; its libexec.so is too common a name).
    Product {
        name: "ijiami",
        libs: &["libexecmain.so"],
    },
    // No row, no public source for a library name: Promon Shield, DexGuard (iXGuard is iOS
    // only), Arxan/Digital.ai, AppSealing and LIAPP name or encrypt theirs per build;
    // Qihoo Jiagu keeps its loader in assets/ and Talsec freeRASP has only Java packages.
];

/// The products whose libraries are among `files` (library file names, `libfoo.so`), in
/// the table's order, each once.
pub fn detect<'a>(files: impl IntoIterator<Item = &'a str> + Clone) -> Vec<&'static str> {
    (PRODUCTS.iter())
        .filter(|p| {
            (files.clone().into_iter()).any(|f| p.libs.iter().any(|pattern| matches(pattern, f)))
        })
        .map(|p| p.name)
        .collect()
}

/// Whether `file` is `pattern`, where one `*` stands for any run of characters.
fn matches(pattern: &str, file: &str) -> bool {
    match pattern.split_once('*') {
        None => pattern == file,
        Some((head, tail)) => {
            file.len() >= head.len() + tail.len() && file.starts_with(head) && file.ends_with(tail)
        }
    }
}

const FILE: &str = "protection";

/// Records `products` for the app installed at `app_dir` (`Prefix::app_dir`): removes the
/// record when there are none.
pub fn record(app_dir: &Path, products: &[&str]) -> io::Result<()> {
    let path = app_dir.join(FILE);
    if products.is_empty() {
        return match fs::remove_file(&path) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        };
    }
    let mut text = products.join("\n");
    text.push('\n');
    fs::write(path, text)
}

/// The products the install at `app_dir` recorded. An app installed before records were
/// kept has none: its extracted libraries (`lib/<isa>/`, or the older flat `lib/`) are
/// matched instead.
pub fn installed(app_dir: &Path) -> Vec<String> {
    match fs::read_to_string(app_dir.join(FILE)) {
        Ok(text) => text
            .lines()
            .filter(|l| !l.is_empty())
            .map(str::to_owned)
            .collect(),
        Err(_) => {
            let names = extracted(&app_dir.join("lib"));
            detect(names.iter().map(String::as_str))
                .into_iter()
                .map(str::to_owned)
                .collect()
        }
    }
}

/// The file names in `lib` and in its subdirectories, one level down.
fn extracted(lib: &Path) -> Vec<String> {
    let mut names = Vec::new();
    for entry in fs::read_dir(lib).into_iter().flatten().flatten() {
        let path = entry.path();
        if path.is_dir() {
            for sub in fs::read_dir(&path).into_iter().flatten().flatten() {
                names.extend(sub.file_name().to_str().map(str::to_owned));
            }
        } else {
            names.extend(entry.file_name().to_str().map(str::to_owned));
        }
    }
    names
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_install_without_a_record_matches_its_extracted_libraries() {
        let dir = std::env::temp_dir().join(format!("protection-{}", std::process::id()));
        fs::create_dir_all(dir.join("lib/x86_64")).unwrap();
        fs::write(dir.join("lib/x86_64/libpairipcore.so"), b"").unwrap();
        assert_eq!(installed(&dir), ["Google PairIP"]);
        record(&dir, &[]).unwrap();
        assert_eq!(
            installed(&dir),
            ["Google PairIP"],
            "an empty record writes no file"
        );
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn finds_products_by_exact_library_names() {
        let libs = [
            "libmain.so",
            "libpairipcore.so",
            "libsupercell_clashofclans.so",
        ];
        assert_eq!(
            detect(libs),
            ["Google PairIP", "Supercell anti-tamper"],
            "in the table's order"
        );
        assert_eq!(
            detect(["libNetHTProtect.so", "libNetHTProtect.so"]),
            ["NetEase Yidun"]
        );
        // Near misses are not markers.
        let near = [
            "libpairip.so",
            "libnethtprotect.so",
            "libsupercell.so",
            "libsupercell_",
        ];
        assert!(detect(near).is_empty());
        assert!(detect([]).is_empty());
        assert_eq!(
            detect(["libDexHelper.so", "libDexHelper-x86.so"]),
            ["Bangcle"]
        );
        assert!(detect(["libdexhelper.so"]).is_empty());
        assert_eq!(detect(["libshellx-2.10.3.0.so"]), ["Tencent Legu"]);
        assert!(detect(["libshellx.so", "libexec.so"]).is_empty());
    }

    #[test]
    fn every_marker_is_a_library_file_name() {
        for p in PRODUCTS {
            assert!(!p.libs.is_empty(), "{}", p.name);
            for lib in p.libs {
                assert!(lib.starts_with("lib") && lib.ends_with(".so"), "{lib}");
                assert!(lib.matches('*').count() <= 1, "{lib}");
            }
        }
    }

    #[test]
    fn records_and_reads_back_what_install_found() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/protection-test-{}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        assert!(installed(&dir).is_empty());
        record(&dir, &["Google PairIP", "NetEase Yidun"]).unwrap();
        assert_eq!(installed(&dir), ["Google PairIP", "NetEase Yidun"]);
        record(&dir, &[]).unwrap();
        assert!(installed(&dir).is_empty() && !dir.join(FILE).exists());
        record(&dir, &[]).unwrap();
        fs::remove_dir(&dir).unwrap();
    }
}
