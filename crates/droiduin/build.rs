//! Droiduin's version, for `droiduin --version` and the hub's About page (the hub builds with
//! this script too): the workspace version (`0.1.0`), and for a build from a git checkout
//! the short commit after it (`0.1.0-c0fbf8c`), unless the commit is that version's release
//! tag (`v0.1.0`). A build without git (a release tarball) gets the plain version.
//!
//! The version goes to `$OUT_DIR/version.rs` as a `VERSION` constant to `include!`, not to an
//! environment variable: the compiler cache keys on the files a crate reads, so a new commit
//! rebuilds what shows it. The script runs again when `HEAD` moves (a commit, a checkout).
//!
//! The `droiduin` executable also exports its `dladdr` (`ndk::shim::dl`), so that it takes
//! the place of glibc's for every library in the process: the JVM's fatal error report then
//! names the NDK libraries our own loader mapped. On AArch64 its TLS segment starts with
//! bionic's TLS slots (`ndk::tls`), through a linker script that adds one section.

use std::{env, fs, path::PathBuf, process::Command};

/// `git <args>` in this crate's directory: its trimmed output, or `None` when git is missing
/// or fails (no checkout).
fn git(args: &[&str]) -> Option<String> {
    let out = Command::new("git")
        .args(args)
        .current_dir(env::var_os("CARGO_MANIFEST_DIR")?)
        .output()
        .ok()?;
    let text = String::from_utf8(out.stdout).ok()?;
    (out.status.success() && !text.trim().is_empty()).then(|| text.trim().to_owned())
}

fn main() {
    if env::var("CARGO_PKG_NAME").as_deref() == Ok("droiduin") {
        println!("cargo:rustc-link-arg-bin=droiduin=-Wl,--export-dynamic-symbol=dladdr");
        if env::var("CARGO_CFG_TARGET_ARCH").as_deref() == Ok("aarch64") {
            // Bionic's TLS slots (`ndk::tls`) first in the executable's TLS segment.
            let script = PathBuf::from(env::var("OUT_DIR").unwrap()).join("bionic-tls.ld");
            fs::write(
                &script,
                "SECTIONS { .tbionic : { KEEP(*(.tbionic)) } } INSERT BEFORE .tdata;\n",
            )
            .expect("cannot write the TLS linker script");
            println!(
                "cargo:rustc-link-arg-bin=droiduin=-Wl,-T,{}",
                script.display()
            );
        }
    }
    let base = env::var("CARGO_PKG_VERSION").expect("cargo sets CARGO_PKG_VERSION");
    let version = match git(&["rev-parse", "--short", "HEAD"]) {
        Some(commit) => {
            // HEAD, and the branch it names, in this worktree and in the shared repository.
            for dir in [
                git(&["rev-parse", "--git-dir"]),
                git(&["rev-parse", "--git-common-dir"]),
            ]
            .into_iter()
            .flatten()
            {
                let dir = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap()).join(dir);
                let branch = git(&["symbolic-ref", "-q", "HEAD"]);
                // Only files that exist: cargo runs the script on every build for a missing one.
                for file in ["HEAD", "packed-refs"].into_iter().chain(branch.as_deref()) {
                    let path = dir.join(file);
                    if path.is_file() {
                        println!("cargo:rerun-if-changed={}", path.display());
                    }
                }
            }
            let tag = git(&["describe", "--tags", "--exact-match", "HEAD"]);
            match tag.as_deref() == Some(format!("v{base}").as_str()) {
                true => base,
                false => format!("{base}-{commit}"),
            }
        }
        None => base,
    };
    let path =
        PathBuf::from(env::var_os("OUT_DIR").expect("cargo sets OUT_DIR")).join("version.rs");
    let text =
        format!("/// Droiduin's version (see build.rs).\npub const VERSION: &str = {version:?};\n");
    // Rewritten only when it changes, so an unchanged version recompiles nothing.
    if fs::read_to_string(&path).ok().as_deref() != Some(text.as_str()) {
        fs::write(&path, text).expect("writing version.rs");
    }
}
