//! `apigen`: generates Droiduin's `android.*` API stubs from AOSP API
//! signature files (metalava signature format 2.0): the non-updatable
//! framework's `frameworks/base/core/api/current.txt` plus the files of
//! libcore, ICU and the mainline modules that make up the public SDK.
//!
//! `apigen gen <framework/src> <out_dir> <api.txt>...` merges the files,
//! leaves out packages the host JDK supplies, and writes one Java file per
//! top-level class into `out_dir` (recreated on every run), skipping
//! classes that have a handwritten file under `framework/src`.
//!
//! `apigen check <framework/src> <classes_dir> <api.txt>...` runs after
//! javac: it lists the compiled handwritten classes with
//! `java/DumpMembers.java` and reports where they drift from the API (see
//! [`check`]). It fails on missing members and mismatches and warns on
//! extras.

mod check;
mod emit;
mod hierarchy;
mod lexer;
mod merge;
mod model;
mod parser;
mod prune;

use std::path::Path;
use std::process::{Command, ExitCode};
use std::time::Instant;

use model::Api;

const USAGE: &str = "usage: apigen gen <framework/src> <out_dir> <api.txt>...\n       \
                     apigen check <framework/src> <classes_dir> <api.txt>...";

/// Source of the member dump helper, run with the JDK's source launcher. Embedded: a path
/// would still name the old place when the checkout moves after this tool was built.
const DUMP_HELPER: &str = include_str!("../java/DumpMembers.java");

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [cmd, src, out, inputs @ ..] = args.as_slice() else {
        eprintln!("{USAGE}");
        return ExitCode::FAILURE;
    };
    let result = match cmd.as_str() {
        _ if inputs.is_empty() => Err(USAGE.to_string()),
        "gen" => generate(inputs, Path::new(src), Path::new(out)),
        "check" => check(inputs, Path::new(src), Path::new(out)),
        _ => Err(USAGE.to_string()),
    };
    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("apigen: {e}");
            ExitCode::FAILURE
        }
    }
}

fn read(inputs: &[String]) -> Result<Vec<String>, String> {
    inputs
        .iter()
        .map(|f| std::fs::read_to_string(f).map_err(|e| format!("{f}: {e}")))
        .collect()
}

/// Parses and merges the signature files `texts` read from `inputs`.
fn load<'a>(texts: &'a [String], inputs: &'a [String]) -> Result<Api<'a>, String> {
    let apis = texts
        .iter()
        .zip(inputs)
        .map(|(text, f)| parser::parse(text, f).map_err(|e| format!("{f}: {e}")))
        .collect::<Result<Vec<_>, _>>()?;
    merge::merge(apis)
}

fn generate(inputs: &[String], src_dir: &Path, out_dir: &Path) -> Result<(), String> {
    let t0 = Instant::now();
    let texts = read(inputs)?;
    let mut api = load(&texts, inputs)?;
    let t_parse = t0.elapsed();
    let dropped = prune::prune(&mut api);
    let stats = emit::emit(&api, src_dir, out_dir)?;
    let t_total = t0.elapsed();

    println!(
        "apigen: {} files, {} packages, {} classes in {} files ({} handwritten skipped, \
         {} host JDK classes left out), {} constructors, {} methods, {} fields",
        inputs.len(),
        api.packages.len(),
        stats.classes,
        stats.files,
        stats.handwritten,
        dropped.host_classes,
        stats.ctors,
        stats.methods,
        stats.fields
    );
    if dropped.members() > 0 || dropped.supertypes > 0 {
        println!(
            "apigen: dropped {} members and {} supertypes naming unavailable types:",
            dropped.members(),
            dropped.supertypes
        );
        for (pkg, (n, types)) in &dropped.by_package {
            let types: Vec<&str> = types.iter().map(String::as_str).collect();
            println!("  {pkg}: {n} members ({})", types.join(", "));
        }
    }
    println!(
        "apigen: parse+merge {:.0} ms, total {:.0} ms",
        t_parse.as_secs_f64() * 1e3,
        t_total.as_secs_f64() * 1e3
    );
    Ok(())
}

fn check(inputs: &[String], src_dir: &Path, classes: &Path) -> Result<(), String> {
    let t0 = Instant::now();
    let texts = read(inputs)?;
    let mut api = load(&texts, inputs)?;
    prune::prune(&mut api);
    let roots = check::handwritten(&api, src_dir);
    // Beside the classes, not among them: framework/build.sh jars that directory.
    let helper = classes.with_file_name("DumpMembers.java");
    std::fs::write(&helper, DUMP_HELPER).map_err(|e| format!("{}: {e}", helper.display()))?;
    let out = Command::new("java")
        .arg("-XX:TieredStopAtLevel=1")
        .arg("-cp")
        .arg(classes)
        .arg(&helper)
        .args(&roots)
        .output()
        .map_err(|e| format!("java: {e}"))?;
    if !out.status.success() {
        return Err(format!(
            "{} failed:\n{}",
            helper.display(),
            String::from_utf8_lossy(&out.stderr)
        ));
    }
    let dump = String::from_utf8(out.stdout).map_err(|e| format!("member dump: {e}"))?;
    let r = check::compare(&api, &roots, &dump)?;

    for (label, list) in [
        ("missing", &r.missing),
        ("mismatch", &r.mismatches),
        ("extra", &r.extras),
    ] {
        for line in list {
            println!("  {label:8} {line}");
        }
    }
    println!(
        "apigen check: {} handwritten classes, {} types, {} members ({} inherited): \
         {} missing, {} mismatched, {} extra (warning), {:.0} ms",
        roots.len(),
        r.types,
        r.members,
        r.inherited,
        r.missing.len(),
        r.mismatches.len(),
        r.extras.len(),
        t0.elapsed().as_secs_f64() * 1e3
    );
    if r.missing.is_empty() && r.mismatches.is_empty() {
        Ok(())
    } else {
        Err("handwritten classes drift from the API".to_string())
    }
}
