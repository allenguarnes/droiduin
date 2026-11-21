//! Corpus test: dexes d8.jar with d8, then parses every dex, decodes every method,
//! and infers its register types, reporting counts and time per stage.
//! Run with `cargo test -p dex2class --release --test corpus -- --ignored --nocapture`.
//!
//! The corpus dex is built under `CARGO_TARGET_TMPDIR` and reused while it is
//! newer than d8.jar.

mod common;

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, Instant};

use dex2class::dex::{Dex, decode};
use dex2class::translate::types::infer;

/// Directory holding d8's output for `jar`, rebuilt only when missing or stale.
fn corpus_dir(d8: &Path, jar: &Path) -> PathBuf {
    let dir = Path::new(env!("CARGO_TARGET_TMPDIR")).join("corpus-d8");
    let modified = |p: &Path| std::fs::metadata(p).and_then(|m| m.modified()).ok();
    let fresh = modified(&dir.join("classes.dex")).zip(modified(jar));
    if fresh.is_some_and(|(dex, jar)| dex > jar) {
        return dir;
    }
    let tmp = dir.with_extension("tmp");
    let _ = std::fs::remove_dir_all(&tmp);
    std::fs::create_dir_all(&tmp).unwrap();
    let status = Command::new(d8)
        .args(["--min-api", "26", "--release", "--output"])
        .arg(&tmp)
        .arg(jar)
        .status()
        .unwrap();
    assert!(status.success(), "d8 failed");
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::rename(&tmp, &dir).unwrap();
    dir
}

/// Infer error message without its address prefix, with register numbers erased.
fn error_group(msg: &str) -> String {
    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
    msg.split(' ')
        .map(|w| {
            if w.starts_with('v') && w[1..].chars().all(|c| c.is_ascii_digit()) {
                "vN"
            } else {
                w
            }
        })
        .collect::<Vec<_>>()
        .join(" ")
}

#[test]
#[ignore = "slow: runs d8 on d8.jar"]
fn d8_jar_corpus() {
    let (Some(d8), Some(jar)) = (common::build_tool("d8"), common::build_tool("lib/d8.jar")) else {
        eprintln!("build-tools 36.0.0 not found, skipping");
        return;
    };
    let dir = corpus_dir(&d8, &jar);
    let files: Vec<(PathBuf, Vec<u8>)> = std::fs::read_dir(&dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| p.extension().is_some_and(|e| e == "dex"))
        .map(|p| {
            let data = std::fs::read(&p).unwrap();
            (p, data)
        })
        .collect();
    assert!(!files.is_empty());
    let bytes: usize = files.iter().map(|f| f.1.len()).sum();

    let t = Instant::now();
    let dexes: Vec<Dex> = files
        .iter()
        .map(|(p, data)| Dex::parse(data).unwrap_or_else(|e| panic!("{}: {e}", p.display())))
        .collect();
    let parse_time = t.elapsed();

    let (mut classes, mut methods, mut insns, mut failed) = (0, 0, 0, 0);
    let (mut decode_time, mut infer_time) = (Duration::ZERO, Duration::ZERO);
    let mut groups: HashMap<String, (usize, String)> = HashMap::new();
    for ((path, _), dex) in files.iter().zip(&dexes) {
        classes += dex.classes.len();
        for c in &dex.classes {
            for m in common::methods(c) {
                let Some(code) = &m.code else { continue };
                methods += 1;
                let t = Instant::now();
                let d = decode(&code.insns)
                    .unwrap_or_else(|e| panic!("{}: method {}: {e}", path.display(), m.method));
                let t1 = Instant::now();
                let r = infer(dex, c.ty, m, &d);
                infer_time += t1.elapsed();
                decode_time += t1 - t;
                insns += d.len();
                if let Err(e) = r {
                    failed += 1;
                    groups.entry(error_group(&e.0)).or_insert((0, e.0)).0 += 1;
                }
            }
        }
    }

    eprintln!(
        "corpus: {} dex files ({} KiB), {classes} classes, {methods} methods with code, {insns} instructions",
        files.len(),
        bytes / 1024
    );
    eprintln!("  parse  {parse_time:>10.2?}");
    eprintln!("  decode {decode_time:>10.2?}");
    eprintln!("  infer  {infer_time:>10.2?}  ({failed} failed)");
    let mut g: Vec<_> = groups.into_iter().collect();
    g.sort_by(|a, b| b.1.0.cmp(&a.1.0));
    for (k, (n, example)) in g.iter().take(20) {
        eprintln!("{n:6}  {k}\n        e.g. {example}");
    }
    assert_eq!(failed, 0);
}
