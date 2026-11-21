//! `apigen`: generates Droiduin's `android.*` API stubs from AOSP API
//! signature files (metalava signature format 2.0): the non-updatable
//! framework's `frameworks/base/core/api/current.txt` plus the files of
//! libcore, ICU and the mainline modules that make up the public SDK.
//!
//! `apigen gen <framework/src> <out_dir> <api.txt>...` merges the files,
//! leaves out packages the host JDK supplies, and writes one Java file per
//! top-level class into `out_dir` (recreated on every run), skipping
//! classes that have a handwritten file under `framework/src`.

mod emit;
mod hierarchy;
mod lexer;
mod merge;
mod model;
mod parser;
mod prune;

use std::path::Path;
use std::process::ExitCode;
use std::time::Instant;

const USAGE: &str = "usage: apigen gen <framework/src> <out_dir> <api.txt>...";

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [cmd, src, out, inputs @ ..] = args.as_slice() else {
        eprintln!("{USAGE}");
        return ExitCode::FAILURE;
    };
    if cmd != "gen" || inputs.is_empty() {
        eprintln!("{USAGE}");
        return ExitCode::FAILURE;
    }
    match generate(inputs, Path::new(src), Path::new(out)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("apigen: {e}");
            ExitCode::FAILURE
        }
    }
}

fn generate(inputs: &[String], src_dir: &Path, out_dir: &Path) -> Result<(), String> {
    let t0 = Instant::now();
    let texts = inputs
        .iter()
        .map(|f| std::fs::read_to_string(f).map_err(|e| format!("{f}: {e}")))
        .collect::<Result<Vec<_>, _>>()?;
    let apis = texts
        .iter()
        .zip(inputs)
        .map(|(text, f)| parser::parse(text, f).map_err(|e| format!("{f}: {e}")))
        .collect::<Result<Vec<_>, _>>()?;
    let mut api = merge::merge(apis)?;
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
