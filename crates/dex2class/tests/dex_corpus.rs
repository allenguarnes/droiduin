//! Corpus test: dexes d8.jar itself with d8 and decodes every method.
//! Run with `cargo test -p dex2class --test dex_corpus -- --ignored --nocapture`.

use std::path::PathBuf;
use std::process::Command;

use dex2class::dex::{Dex, decode};

#[test]
#[ignore = "slow: runs d8 on d8.jar"]
fn d8_jar_corpus() {
    let tools =
        PathBuf::from(std::env::var("HOME").unwrap()).join("Android/Sdk/build-tools/36.0.0");
    let (d8, jar) = (tools.join("d8"), tools.join("lib/d8.jar"));
    if !d8.exists() || !jar.exists() {
        eprintln!("build-tools 36.0.0 not found, skipping");
        return;
    }
    let out = std::env::temp_dir().join(format!("dex2class-corpus-{}", std::process::id()));
    std::fs::create_dir_all(&out).unwrap();
    let status = Command::new(&d8)
        .args(["--min-api", "26", "--release", "--output"])
        .arg(&out)
        .arg(&jar)
        .status()
        .unwrap();
    assert!(status.success());

    let (mut files, mut classes, mut methods, mut insns) = (0, 0, 0, 0);
    for entry in std::fs::read_dir(&out).unwrap() {
        let path = entry.unwrap().path();
        if path.extension().is_none_or(|e| e != "dex") {
            continue;
        }
        let dex = Dex::parse(&std::fs::read(&path).unwrap()).unwrap();
        files += 1;
        classes += dex.classes.len();
        for c in &dex.classes {
            for m in c.direct_methods.iter().chain(&c.virtual_methods) {
                methods += 1;
                if let Some(code) = &m.code {
                    let d = decode(&code.insns)
                        .unwrap_or_else(|e| panic!("{}: method {}: {e}", path.display(), m.method));
                    insns += d.len();
                }
            }
        }
    }
    std::fs::remove_dir_all(&out).unwrap();
    eprintln!(
        "corpus: {files} dex files, {classes} classes, {methods} methods, {insns} instructions"
    );
    assert!(files > 0);
}
