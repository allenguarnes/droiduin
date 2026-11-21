//! Helpers shared by the integration tests: Android build-tools paths, fixture
//! loading, method iteration, and running classes on the host JVM.

// Each test binary compiles this module separately and uses only part of it.
#![allow(dead_code)]

use std::path::{Path, PathBuf};
use std::process::Command;

use dex2class::dex::{ClassDef, Dex, Method};

/// A file under `~/Android/Sdk/build-tools/36.0.0`, if it exists.
pub fn build_tool(rel: &str) -> Option<PathBuf> {
    let p = PathBuf::from(std::env::var("HOME").ok()?)
        .join("Android/Sdk/build-tools/36.0.0")
        .join(rel);
    p.exists().then_some(p)
}

/// Path of a checked-in fixture under `tests/fixtures`.
pub fn fixture_path(name: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures")
        .join(name)
}

/// Parses a checked-in fixture; returns its path too.
pub fn fixture(name: &str) -> (PathBuf, Dex) {
    let path = fixture_path(name);
    let dex = Dex::parse(&std::fs::read(&path).unwrap()).unwrap();
    (path, dex)
}

/// Direct then virtual methods of `c`.
pub fn methods(c: &ClassDef) -> impl Iterator<Item = &Method> {
    c.direct_methods.iter().chain(&c.virtual_methods)
}

/// Runs `main` from classpath `dir` with local bytecode verification; returns stdout.
pub fn run_java(dir: &Path, main: &str) -> String {
    let out = Command::new("java")
        .args([
            "-XX:+UnlockDiagnosticVMOptions",
            "-XX:+BytecodeVerificationLocal",
            "-cp",
        ])
        .arg(dir)
        .arg(main)
        .output()
        .expect("java on PATH");
    let stdout = String::from_utf8_lossy(&out.stdout).into_owned();
    assert!(
        out.status.success(),
        "java {main} failed:\n{}\n{stdout}",
        String::from_utf8_lossy(&out.stderr)
    );
    stdout
}
