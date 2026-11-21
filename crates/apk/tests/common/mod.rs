//! Shared helpers for the integration tests: SDK tool paths, test inputs
//! generated under `target/` (never checked in), and aapt2 invocation.

#![allow(dead_code)]

use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::OnceLock;

pub fn sdk() -> PathBuf {
    std::env::var_os("ANDROID_HOME")
        .map(PathBuf::from)
        .unwrap_or_else(|| {
            PathBuf::from(std::env::var_os("HOME").expect("HOME")).join("Android/Sdk")
        })
}

pub fn aapt2() -> PathBuf {
    sdk().join("build-tools/36.0.0/aapt2")
}

pub fn android_jar() -> PathBuf {
    sdk().join("platforms/android-37.0/android.jar")
}

/// Whether the SDK inputs exist; tests print a notice and pass when not.
pub fn have_sdk() -> bool {
    let ok = aapt2().exists() && android_jar().exists();
    if !ok {
        eprintln!("skipping: Android SDK (build-tools 36.0.0, android-37.0) not found");
    }
    ok
}

fn work_dir() -> PathBuf {
    let d = Path::new(env!("CARGO_TARGET_TMPDIR")).join("apk");
    std::fs::create_dir_all(&d).unwrap();
    d
}

fn run(cmd: &mut Command) -> Vec<u8> {
    let out = cmd.output().unwrap_or_else(|e| panic!("{cmd:?}: {e}"));
    assert!(
        out.status.success(),
        "{cmd:?} failed: {}",
        String::from_utf8_lossy(&out.stderr)
    );
    out.stdout
}

/// One entry of a zip archive, via `unzip -p`.
pub fn unzip(archive: &Path, entry: &str) -> Vec<u8> {
    run(Command::new("unzip").arg("-p").arg(archive).arg(entry))
}

/// `aapt2 dump <sub> [--file <file>] <apk>` output.
pub fn aapt2_dump(sub: &str, file: Option<&str>, apk: &Path) -> String {
    let mut cmd = Command::new(aapt2());
    cmd.arg("dump").arg(sub);
    if let Some(f) = file {
        cmd.arg("--file").arg(f);
    }
    String::from_utf8(run(cmd.arg(apk))).unwrap()
}

/// `tests/apks/hello` resources linked into an APK under `target/` (no dex).
pub fn hello_apk() -> &'static Path {
    static APK: OnceLock<PathBuf> = OnceLock::new();
    APK.get_or_init(|| {
        let src = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../tests/apks/hello");
        let dir = work_dir().join(format!("hello-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let res = dir.join("res.zip");
        run(Command::new(aapt2())
            .arg("compile")
            .arg("--dir")
            .arg(src.join("res"))
            .arg("-o")
            .arg(&res));
        let apk = dir.join("hello.apk");
        run(Command::new(aapt2())
            .arg("link")
            .arg("-I")
            .arg(android_jar())
            .arg("--manifest")
            .arg(src.join("AndroidManifest.xml"))
            .args(["--min-sdk-version", "21", "--target-sdk-version", "35"])
            .args(["--version-code", "1", "--version-name", "1.0", "-o"])
            .arg(&apk)
            .arg(&res));
        apk
    })
}

/// The SDK's framework `resources.arsc` (about 19 MB), read once per test binary.
pub fn framework_arsc() -> &'static [u8] {
    static ARSC: OnceLock<Vec<u8>> = OnceLock::new();
    ARSC.get_or_init(|| unzip(&android_jar(), "resources.arsc"))
}
