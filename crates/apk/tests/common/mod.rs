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

/// Test APKs signed with `apksigner` under `target/`: [`SignedApks`].
pub fn signed_apks() -> &'static SignedApks {
    static APKS: OnceLock<SignedApks> = OnceLock::new();
    APKS.get_or_init(SignedApks::build)
}

/// An unsigned one-file APK signed v1-only, v2-only, with a rotation from key `a` to key `b`
/// (lineage a → b) with RSA keys (in a v3 block for every SDK, and targeted at SDK 33 as
/// apksigner does by default: `b` in a v3.1 block, `a` in the v3 block for SDK 28-32), and
/// v2-only with EC (P-256) key `c`; v1-only and v2-only with 1024-bit DSA key `d`, and
/// rotated from `d` to `a` in a v3.1 block as WhatsApp is; with each key's certificate (DER)
/// as `keytool` exports it.
pub struct SignedApks {
    pub v1: PathBuf,
    pub v2: PathBuf,
    pub v3: PathBuf,
    pub v31: PathBuf,
    pub v2_ec: PathBuf,
    pub v1_dsa: PathBuf,
    pub v2_dsa: PathBuf,
    pub v31_dsa: PathBuf,
    pub cert_a: Vec<u8>,
    pub cert_b: Vec<u8>,
    pub cert_c: Vec<u8>,
    pub cert_d: Vec<u8>,
}

impl SignedApks {
    fn build() -> Self {
        let dir = work_dir().join(format!("signed-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let mut certs = Vec::new();
        for (k, alg) in [("a", "RSA"), ("b", "RSA"), ("c", "EC"), ("d", "DSA")] {
            let ks = dir.join(format!("{k}.p12"));
            run(Command::new("keytool")
                .args([
                    "-genkeypair",
                    "-storetype",
                    "PKCS12",
                    "-storepass",
                    "droiduin",
                ])
                .args(["-alias", k, "-keyalg", alg])
                .args(match alg {
                    "RSA" => ["-keysize", "2048"],
                    "DSA" => ["-keysize", "1024"],
                    _ => ["-groupname", "secp256r1"],
                })
                .args(["-validity", "10000", "-dname"])
                .arg(format!("CN=Droiduin Test {k}"))
                .arg("-keystore")
                .arg(&ks));
            let der = dir.join(format!("{k}.der"));
            run(Command::new("keytool")
                .args(["-exportcert", "-storepass", "droiduin", "-alias", k])
                .arg("-keystore")
                .arg(&ks)
                .arg("-file")
                .arg(&der));
            certs.push(std::fs::read(der).unwrap());
        }
        let unsigned = dir.join("unsigned.apk");
        std::fs::write(dir.join("x.txt"), "x\n").unwrap();
        run(Command::new("zip")
            .current_dir(&dir)
            .args(["-q", "unsigned.apk", "x.txt"]));
        let apksigner = sdk().join("build-tools/36.0.0/apksigner");
        let ks = |k: &str| ["--ks".into(), dir.join(format!("{k}.p12")).into_os_string()];
        let pass = ["--ks-pass", "pass:droiduin"];
        let rotate = |old: &str, new: &str| {
            let lineage = dir.join(format!("lineage-{old}{new}"));
            run(Command::new(&apksigner)
                .args(["rotate", "--out"])
                .arg(&lineage)
                .arg("--old-signer")
                .args(ks(old))
                .args(pass)
                .arg("--new-signer")
                .args(ks(new))
                .args(pass));
            lineage
        };
        let next_signer = |new: &str, lineage: PathBuf| {
            let mut next: Vec<std::ffi::OsString> = vec!["--next-signer".into()];
            next.extend(ks(new));
            next.extend(pass.map(Into::into));
            next.extend(["--lineage".into(), lineage.into_os_string()]);
            next
        };
        let sign = |name: &str, key: &str, scheme: u32, extra: &[std::ffi::OsString]| {
            let out = dir.join(name);
            let on = |v| if v == scheme { "true" } else { "false" };
            run(Command::new(&apksigner)
                .arg("sign")
                .args(ks(key))
                .args(pass)
                .args(extra)
                .args(["--min-sdk-version", if scheme == 1 { "21" } else { "28" }])
                .args(["--v1-signing-enabled", on(1), "--v2-signing-enabled", on(2)])
                .args([
                    "--v3-signing-enabled",
                    on(3),
                    "--v4-signing-enabled",
                    "false",
                ])
                .arg("--out")
                .arg(&out)
                .arg(&unsigned));
            out
        };
        let next = next_signer("b", rotate("a", "b"));
        let mut untargeted = next.clone();
        untargeted.extend(["--rotation-min-sdk-version".into(), "28".into()]);
        let cert_d = certs.pop().unwrap();
        let cert_c = certs.pop().unwrap();
        let cert_b = certs.pop().unwrap();
        SignedApks {
            v1: sign("v1.apk", "a", 1, &[]),
            v2: sign("v2.apk", "a", 2, &[]),
            v3: sign("v3.apk", "a", 3, &untargeted),
            v31: sign("v31.apk", "a", 3, &next),
            v2_ec: sign("v2-ec.apk", "c", 2, &[]),
            v1_dsa: sign("v1-dsa.apk", "d", 1, &[]),
            v2_dsa: sign("v2-dsa.apk", "d", 2, &[]),
            v31_dsa: sign("v31-dsa.apk", "d", 3, &next_signer("a", rotate("d", "a"))),
            cert_a: certs.pop().unwrap(),
            cert_b,
            cert_c,
            cert_d,
        }
    }
}

/// Whether `apksigner` and `keytool` exist; tests print a notice and pass when not.
pub fn have_apksigner() -> bool {
    let ok = sdk().join("build-tools/36.0.0/apksigner").exists()
        && Command::new("keytool").arg("-help").output().is_ok();
    if !ok {
        eprintln!("skipping: apksigner (build-tools 36.0.0) or keytool not found");
    }
    ok
}
