//! Corpus test: dexes d8.jar with d8 and infers register types for every method.
//! Run with `cargo test -p dex2class --test types_corpus -- --ignored --nocapture`.

use std::collections::HashMap;
use std::path::PathBuf;
use std::process::Command;

use dex2class::dex::{Dex, decode};
use dex2class::translate::types::infer;

#[test]
#[ignore = "slow: runs d8 on d8.jar"]
fn d8_jar_types() {
    let tools =
        PathBuf::from(std::env::var("HOME").unwrap()).join("Android/Sdk/build-tools/36.0.0");
    let (d8, jar) = (tools.join("d8"), tools.join("lib/d8.jar"));
    if !d8.exists() || !jar.exists() {
        eprintln!("build-tools 36.0.0 not found, skipping");
        return;
    }
    let out = std::env::temp_dir().join(format!("dex2class-types-{}", std::process::id()));
    std::fs::create_dir_all(&out).unwrap();
    let status = Command::new(&d8)
        .args(["--min-api", "26", "--release", "--output"])
        .arg(&out)
        .arg(&jar)
        .status()
        .unwrap();
    assert!(status.success());

    let (mut total, mut failed) = (0, 0);
    let mut groups: HashMap<String, (usize, String)> = HashMap::new();
    for entry in std::fs::read_dir(&out).unwrap() {
        let path = entry.unwrap().path();
        if path.extension().is_none_or(|e| e != "dex") {
            continue;
        }
        let dex = Dex::parse(&std::fs::read(&path).unwrap()).unwrap();
        for c in &dex.classes {
            for m in c.direct_methods.iter().chain(&c.virtual_methods) {
                let Some(code) = &m.code else { continue };
                total += 1;
                let insns = decode(&code.insns).unwrap();
                if let Err(e) = infer(&dex, c.ty, m, &insns) {
                    failed += 1;
                    // Group by the message after the address, with register numbers erased.
                    let msg = e.0.split_once(": ").map_or(&*e.0, |p| p.1);
                    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
                    let key: String = msg
                        .split(' ')
                        .map(|w| {
                            if w.starts_with('v') && w[1..].chars().all(|c| c.is_ascii_digit()) {
                                "vN"
                            } else {
                                w
                            }
                        })
                        .collect::<Vec<_>>()
                        .join(" ");
                    groups.entry(key).or_insert((0, e.0.clone())).0 += 1;
                }
            }
        }
    }
    std::fs::remove_dir_all(&out).unwrap();
    eprintln!("types corpus: {total} methods, {failed} failed");
    let mut g: Vec<_> = groups.into_iter().collect();
    g.sort_by(|a, b| b.1.0.cmp(&a.1.0));
    for (k, (n, example)) in g.iter().take(20) {
        eprintln!("{n:6}  {k}\n        e.g. {example}");
    }
    assert!(total > 0);
    assert_eq!(failed, 0);
}
