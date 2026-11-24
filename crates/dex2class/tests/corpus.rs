//! Corpus test: dexes d8.jar with d8, then parses every dex, decodes every method,
//! infers its register types, and translates every class to a class file
//! (knowing no classes outside the dex), reporting counts and time per stage.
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
use dex2class::translate::{App, NoClassInfo, Translator};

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

/// Error message without its stage and method prefix (`types: Lc;->m()V @0x0001: `),
/// with register numbers erased.
fn error_group(msg: &str) -> String {
    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
    erase_registers(msg)
}

/// Translate error message without its class prefix, grouped like [`error_group`].
fn translate_group(msg: &str) -> String {
    let msg = msg.split_once(": ").map_or(msg, |p| p.1);
    if msg.starts_with("codegen: ") || msg.starts_with("types: ") {
        error_group(msg)
    } else {
        erase_registers(msg)
    }
}

fn erase_registers(msg: &str) -> String {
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
                // d8 output always verifies: a rejected instruction is an inference bug.
                let e = match r {
                    Err(e) => e.0,
                    Ok(t) => match t.rejected().first() {
                        Some((_, m)) => m.clone(),
                        None => continue,
                    },
                };
                failed += 1;
                groups.entry(error_group(&e)).or_insert((0, e)).0 += 1;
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
    print_groups(groups);

    let (mut tr_failed, mut out_bytes) = (0, 0);
    let mut groups: HashMap<String, (usize, String)> = HashMap::new();
    let t = Instant::now();
    let app = App::new(&dexes, &NoClassInfo);
    for (d, dex) in dexes.iter().enumerate() {
        let tr = Translator::new(&app, d);
        for i in 0..dex.classes.len() {
            match tr.translate_class(i) {
                Ok((_, bytes)) => out_bytes += bytes.len(),
                Err(e) => {
                    tr_failed += 1;
                    groups.entry(translate_group(&e.0)).or_insert((0, e.0)).0 += 1;
                }
            }
        }
    }
    let translate_time = t.elapsed();
    eprintln!(
        "  translate {translate_time:>7.2?}  ({classes} classes, {tr_failed} failed, {} KiB out)",
        out_bytes / 1024
    );
    print_groups(groups);
    assert_eq!(failed, 0);
    assert_eq!(tr_failed, 0);
}

/// Error groups, most frequent first, each with one full example.
fn print_groups(groups: HashMap<String, (usize, String)>) {
    let mut g: Vec<_> = groups.into_iter().collect();
    g.sort_by_key(|e| std::cmp::Reverse(e.1.0));
    for (k, (n, example)) in g.iter().take(20) {
        eprintln!("{n:6}  {k}\n        e.g. {example}");
    }
}
