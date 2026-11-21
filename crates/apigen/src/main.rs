//! `apigen`: generates Droiduin's `android.*` API stubs from AOSP
//! `frameworks/base/core/api/current.txt` (metalava signature format 2.0).
//!
//! `apigen gen <current.txt> <framework/src> <out_dir>` writes one Java file
//! per top-level class into `out_dir` (recreated on every run), skipping
//! classes that have a handwritten file under `framework/src`.

mod emit;
mod hierarchy;
mod lexer;
mod model;
mod parser;
mod prune;

use std::path::Path;
use std::process::ExitCode;
use std::time::Instant;

const USAGE: &str = "usage: apigen gen <current.txt> <framework/src> <out_dir>";

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [cmd, input, src, out] = args.as_slice() else {
        eprintln!("{USAGE}");
        return ExitCode::FAILURE;
    };
    if cmd != "gen" {
        eprintln!("{USAGE}");
        return ExitCode::FAILURE;
    }
    match generate(Path::new(input), Path::new(src), Path::new(out)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("apigen: {e}");
            ExitCode::FAILURE
        }
    }
}

fn generate(input: &Path, src_dir: &Path, out_dir: &Path) -> Result<(), String> {
    let t0 = Instant::now();
    let text = std::fs::read_to_string(input).map_err(|e| format!("{}: {e}", input.display()))?;
    let mut api = parser::parse(&text).map_err(|e| format!("{}: {e}", input.display()))?;
    let t_parse = t0.elapsed();
    let dropped = prune::prune(&mut api);
    let stats = emit::emit(&api, src_dir, out_dir)?;
    let t_total = t0.elapsed();

    println!(
        "apigen: {} packages, {} classes in {} files ({} handwritten skipped), \
         {} constructors, {} methods, {} fields",
        api.packages.len(),
        stats.classes,
        stats.files,
        stats.handwritten,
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
        "apigen: parse {:.0} ms, total {:.0} ms",
        t_parse.as_secs_f64() * 1e3,
        t_total.as_secs_f64() * 1e3
    );
    Ok(())
}
