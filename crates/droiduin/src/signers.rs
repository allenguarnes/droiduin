//! An APK's signer certificates (v1 JAR signatures, or the v2/v3/v3.1 signing block) as
//! `data/app/<pkg>/signatures` text, where the framework's PackageManager reads them.
//! Signatures are verified (`apk::signing`, `apk::jar`): an APK whose signatures don't verify
//! ([`Broken`]) fails to install, so no app can claim another's certificate (its updates, its
//! signature permissions, microG's trust in Google's apps). Also the install-time rule for
//! microG's and the preinstalled packages' reserved names (`prefix::microg`,
//! `prefix::preinstalled`).
//!
//! The user, never an app, may override two refusals for one install ([`Overrides`]): install
//! an APK whose signature doesn't verify as unsigned ([`strip`]: no certificate stored, so it
//! claims no identity), and replace an installed package signed by others while keeping its
//! data. There is no global switch.

use std::{
    fmt,
    fs::{self, File},
    io::{self, BufReader},
    path::Path,
};

use prefix::{microg, preinstalled};
use sha2::{Digest as _, Sha256};
use zip::ZipArchive;

use crate::Result;

/// Writes the signer certificates of `apk` to `app_dir/signatures`, one per line as
/// `<kind> <hex DER>`: a `scheme <n>` line (1, 2 or 3), then `signer` lines (one per signer,
/// its first certificate) and, for a v3 key rotation, `history` lines (original first). A
/// v3.1/v3/v2 signing block wins over v1 (`META-INF/*.RSA|DSA|EC`); either must verify. An
/// unsigned APK gets no file.
pub(crate) fn store_signers(apk: &Path, app_dir: &Path) -> Result<()> {
    let path = app_dir.join("signatures");
    let Some(out) = signers_text(apk)? else {
        eprintln!("W/droiduin: {}: unsigned APK", apk.display());
        return match fs::remove_file(&path) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(e.into()),
            _ => Ok(()),
        };
    };
    let tmp = app_dir.join("signatures.tmp");
    fs::write(&tmp, out)?;
    fs::rename(&tmp, &path)?;
    Ok(())
}

/// Refuses to replace the package installed in `app_dir` with `apk` when its signer
/// certificates differ (Android's `INSTALL_FAILED_UPDATE_INCOMPATIBLE`), whoever installs it:
/// a look-alike APK of the same package name must not take over the app's data with code of
/// its own. Changing signers takes an uninstall, or the user's `replace_signers`
/// ([`Overrides`]), which an app's install (`by_app`) never has. An unsigned build may replace
/// an unsigned one (a developer's own), unless an app installs it: an app's installs never
/// replace an unsigned package.
pub(crate) fn check_same_signers(
    apk: &Path,
    app_dir: &Path,
    by_app: bool,
    replace_signers: bool,
) -> Result<()> {
    if !app_dir.join("base.apk").exists() || (replace_signers && !by_app) {
        return Ok(());
    }
    let installed = fs::read_to_string(app_dir.join("signatures")).unwrap_or_default();
    let new = signers_text(apk)?;
    let unsigned = signer_lines(&installed).is_empty();
    match (unsigned, new) {
        (true, None) if !by_app => Ok(()),
        (true, _) if by_app => {
            Err("the installed package is unsigned: it can't be replaced".into())
        }
        (false, Some(new)) if may_replace(&installed, &new) => Ok(()),
        _ => Err(format!(
            "{}: signed differently than the installed package (update incompatible): \
             uninstall it first to install this one{}",
            apk.display(),
            match by_app {
                true => "",
                false => ", or replace it keeping its data with --replace-signers",
            }
        )
        .into()),
    }
}

/// What the user allowed for one install (`install --as-unsigned`, `--replace-signers`, the
/// hub's install prompt after its two-step confirmation; `--allow-missing-native`). An app's
/// install never has any.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub(crate) struct Overrides {
    /// Install APKs whose signatures don't verify as unsigned ([`strip`]).
    pub(crate) as_unsigned: bool,
    /// Replace an installed package signed by others, keeping its data
    /// ([`check_same_signers`]).
    pub(crate) replace_signers: bool,
    /// Install an app whose native libraries for this device are incomplete
    /// (`crate::native_libs`).
    pub(crate) allow_missing_native: bool,
}

impl Overrides {
    /// Refuses any override for an app's install (`by_app`): only the user may take these
    /// risks.
    pub(crate) fn check(self, by_app: bool) -> Result<()> {
        match by_app && self != Overrides::default() {
            true => Err(
                "only the user can install as unsigned, replace signers or allow missing \
                 native code"
                    .into(),
            ),
            false => Ok(()),
        }
    }
}

/// An APK whose signatures are there but don't verify: changed after it was signed (or signed
/// in a way Droiduin can't check). Installing it takes [`Overrides::as_unsigned`].
#[derive(Debug)]
pub(crate) struct Broken {
    pub(crate) apk: String,
    pub(crate) why: String,
}

impl fmt::Display for Broken {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "{}: its signature does not verify ({}): it was changed after it was signed; \
             --as-unsigned installs it without a certificate",
            self.apk, self.why
        )
    }
}

impl std::error::Error for Broken {}

/// The [`Broken`] error `e` is, if it is one.
pub(crate) fn broken<'a>(e: &'a (dyn std::error::Error + 'static)) -> Option<&'a Broken> {
    e.downcast_ref()
}

/// Writes `apk` without its signatures to `to`: its entries as they are but the v1 signature
/// files (`META-INF/*.SF|RSA|DSA|EC`), and no signing block (it lives outside the entries).
/// What an install as unsigned installs, so the installed APK claims no certificate wherever
/// it is read ([`signers_text`]).
pub(crate) fn strip(apk: &Path, to: &Path) -> Result<()> {
    let mut zip = ZipArchive::new(BufReader::new(File::open(apk)?))?;
    let mut out = zip::ZipWriter::new(io::BufWriter::new(File::create(to)?));
    for i in 0..zip.len() {
        let entry = zip.by_index_raw(i)?;
        if !is_v1_signature_file(&entry.name()?) {
            out.raw_copy_file(entry)?;
        }
    }
    out.finish()?
        .into_inner()
        .map_err(io::Error::from)?
        .sync_all()?;
    Ok(())
}

/// `apk::jar`'s signature files: `META-INF/<name>.SF` and its `.RSA`, `.DSA` or `.EC` block.
fn is_v1_signature_file(name: &str) -> bool {
    name.strip_prefix("META-INF/").is_some_and(|f| {
        !f.contains('/')
            && [".SF", ".RSA", ".DSA", ".EC"]
                .iter()
                .any(|e| f.ends_with(e))
    })
}

/// Whether an APK with signers `new` (a [`store_signers`] text) may replace a package
/// installed with `installed`: the same signers, or a key rotation whose (verified) lineage
/// has the installed signer, as Android's `checkCapability` lets a rotated key update.
pub(crate) fn may_replace(installed: &str, new: &str) -> bool {
    let (old, new_signers) = (signer_lines(installed), signer_lines(new));
    if old == new_signers {
        return true;
    }
    let [old] = old[..] else { return false };
    let cert = &old["signer ".len()..];
    new.lines()
        .filter_map(|l| l.strip_prefix("history "))
        .any(|h| h == cert)
}

/// Refuses system package names; the preinstalled ones (`prefix::preinstalled`) unless
/// Droiduin itself installs them (`installer` is [`preinstalled::INSTALLER`], see
/// `crate::preinstalled`); microG's (`prefix::microg`) unless the hub's Components page
/// installs them (`installer` is [`microg::INSTALLER`]) and `apk` has one signer, microG's
/// pinned certificate; and refuses those installers for any other package, except
/// `microg::INSTALLER` for a package of a component being installed (`component`, the
/// name `droiduin component install` passes with `--component`: its APKs get the same
/// installer, so the framework sees them as component packages too).
pub(crate) fn check_reserved(
    package: &str,
    installer: Option<&str>,
    component: Option<&str>,
    apk: &Path,
) -> Result<()> {
    // The platform package and Droiduin's own system packages (the desktop's browser and
    // input method), which the framework answers for: an app must never pass for them.
    if package == "android" || package == "droiduin" || package.starts_with("droiduin.") {
        return Err(format!("{package} is the name of a system package").into());
    }
    match (
        preinstalled::is_reserved(package),
        installer == Some(preinstalled::INSTALLER),
    ) {
        (true, true) => return Ok(()),
        (true, false) => {
            return Err(format!("{package} is the name of a system package").into());
        }
        (false, true) => {
            return Err(format!(
                "{package}: installer {} is only for Droiduin's own packages",
                preinstalled::INSTALLER
            )
            .into());
        }
        (false, false) => {}
    }
    if !microg::is_reserved(package) {
        if installer == Some(microg::INSTALLER) && component.is_none() {
            return Err(format!(
                "{package}: installer {} is only for Google Play services (microG)",
                microg::INSTALLER
            )
            .into());
        }
        return Ok(());
    }
    if installer != Some(microg::INSTALLER) {
        return Err(format!(
            "{package} is reserved for Google Play services (microG): get it on Droiduin Hub's \
             Components page"
        )
        .into());
    }
    let text = signers_text(apk)?.unwrap_or_default();
    let digests: Vec<String> = signer_lines(&text)
        .iter()
        .map(|l| certificate_sha256(&l["signer ".len()..]))
        .collect();
    match &digests[..] {
        [one] if *one == microg::cert_pin() => Ok(()),
        _ => Err(format!(
            "{package} is not signed with microG's certificate (signers: {})",
            match digests.is_empty() {
                true => "none".to_owned(),
                false => digests.join(" "),
            }
        )
        .into()),
    }
}

/// SHA-256 (lowercase hex) of a certificate given as hex DER; empty for bad hex.
pub(crate) fn certificate_sha256(hex: &str) -> String {
    let der: Option<Vec<u8>> = (0..hex.len())
        .step_by(2)
        .map(|i| u8::from_str_radix(hex.get(i..i + 2)?, 16).ok())
        .collect();
    der.map_or_else(String::new, |der| {
        Sha256::digest(der)
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect()
    })
}

/// The `signer` lines of a [`store_signers`] text: the signer set, without the scheme.
pub(crate) fn signer_lines(text: &str) -> Vec<&str> {
    text.lines().filter(|l| l.starts_with("signer ")).collect()
}

/// The [`store_signers`] text of `apk`, `None` when it is unsigned; a [`Broken`] error when
/// its signatures do not verify (`apk::signing`, `apk::jar`).
pub(crate) fn signers_text(apk: &Path) -> Result<Option<String>> {
    let at = |e: io::Error| -> Box<dyn std::error::Error> {
        match e.kind() {
            io::ErrorKind::InvalidData | io::ErrorKind::UnexpectedEof => Box::new(Broken {
                apk: apk.display().to_string(),
                why: e.to_string(),
            }),
            _ => format!("{}: {e}", apk.display()).into(),
        }
    };
    let mut file = File::open(apk)?;
    let signers = match apk::signing::signers(&mut file).map_err(at)? {
        Some(s) => s,
        None => {
            let mut zip = ZipArchive::new(BufReader::new(file))?;
            let names = (0..zip.len())
                .map(|i| Ok(zip.by_index_raw(i)?.name()?.into_owned()))
                .collect::<Result<Vec<String>>>()?;
            let mut read = |name: &str, out: &mut dyn std::io::Write| {
                let mut entry = zip.by_name(name).map_err(std::io::Error::other)?;
                crate::apk_set::copy_entry(&mut entry, out).map(drop)
            };
            let Some(certs) = apk::jar::signers(&names, &mut read).map_err(at)? else {
                return Ok(None);
            };
            apk::signing::Signers {
                scheme: 1,
                certs,
                history: Vec::new(),
            }
        }
    };
    if signers.certs.is_empty() {
        return Ok(None);
    }
    let mut out = format!("scheme {}\n", signers.scheme);
    let lines = signers.certs.iter().map(|c| ("signer", c));
    for (kind, der) in lines.chain(signers.history.iter().map(|c| ("history", c))) {
        out.push_str(kind);
        out.push(' ');
        for b in der {
            out.push_str(&format!("{b:02x}"));
        }
        out.push('\n');
    }
    Ok(Some(out))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replaces_with_the_same_signer_or_a_rotation_from_it() {
        let a = "scheme 2\nsigner aa\n";
        assert!(may_replace(a, "scheme 3\nsigner aa\n"));
        assert!(may_replace(
            a,
            "scheme 3\nsigner bb\nhistory aa\nhistory bb\n"
        ));
        assert!(!may_replace(a, "scheme 2\nsigner bb\n"));
        assert!(!may_replace(
            a,
            "scheme 3\nsigner bb\nhistory cc\nhistory bb\n"
        ));
        assert!(!may_replace(
            "signer aa\nsigner cc\n",
            "signer bb\nhistory aa\n"
        ));
    }

    /// A look-alike of an installed app, whoever installs it, never replaces it; an unsigned
    /// build replaces an unsigned one only when the user installs it.
    #[test]
    fn updates_keep_the_installed_signer() {
        let dir = work_dir("updates");
        let app_dir = dir.join("app");
        fs::create_dir_all(&app_dir).unwrap();
        let apk = dir.join("unsigned.apk");
        let mut w = zip::ZipWriter::new(File::create(&apk).unwrap());
        w.start_file(
            "AndroidManifest.xml",
            zip::write::SimpleFileOptions::default(),
        )
        .unwrap();
        w.finish().unwrap();
        // Nothing installed: anything goes.
        assert!(check_same_signers(&apk, &app_dir, true, false).is_ok());
        fs::write(app_dir.join("base.apk"), "").unwrap();
        assert!(check_same_signers(&apk, &app_dir, false, false).is_ok());
        // An app's install never replaces an unsigned package, overrides or not.
        assert!(check_same_signers(&apk, &app_dir, true, false).is_err());
        assert!(check_same_signers(&apk, &app_dir, true, true).is_err());
        fs::write(app_dir.join("signatures"), "scheme 2\nsigner aa\n").unwrap();
        for by_app in [false, true] {
            let e = check_same_signers(&apk, &app_dir, by_app, false)
                .unwrap_err()
                .to_string();
            assert!(e.contains("update incompatible"), "{e}");
        }
        fs::remove_dir_all(&dir).unwrap();
    }

    /// A test dir under `target/`.
    fn work_dir(name: &str) -> std::path::PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/signers-{name}-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn run(cmd: &mut std::process::Command) {
        let out = cmd.output().unwrap();
        assert!(out.status.success(), "{cmd:?}: {out:?}");
    }

    /// A one-entry APK (`x.txt`) signed v1 and v2 with key `a`, and v2 with key `b` (EC keys
    /// made with `keytool`, signed with `apksigner`); `None` without them.
    fn signed_apks(dir: &Path) -> Option<(std::path::PathBuf, std::path::PathBuf)> {
        let sdk = std::env::var_os("ANDROID_HOME").map_or_else(
            || Path::new(&std::env::var_os("HOME").unwrap()).join("Android/Sdk"),
            Into::into,
        );
        let apksigner = sdk.join("build-tools/36.0.0/apksigner");
        if !apksigner.exists() || std::process::Command::new("keytool").output().is_err() {
            eprintln!("skipping: apksigner (build-tools 36.0.0) or keytool not found");
            return None;
        }
        let unsigned = dir.join("unsigned.apk");
        let mut w = zip::ZipWriter::new(File::create(&unsigned).unwrap());
        let stored = zip::write::SimpleFileOptions::default()
            .compression_method(zip::CompressionMethod::Stored);
        w.start_file("x.txt", stored).unwrap();
        std::io::Write::write_all(&mut w, b"x\n").unwrap();
        w.finish().unwrap();
        let sign = |key: &str, v1: &str| {
            let ks = dir.join(format!("{key}.p12"));
            run(std::process::Command::new("keytool")
                .args([
                    "-genkeypair",
                    "-storetype",
                    "PKCS12",
                    "-storepass",
                    "droiduin",
                ])
                .args(["-alias", key, "-keyalg", "EC", "-groupname", "secp256r1"])
                .args(["-validity", "10000", "-dname", "CN=Droiduin Test"])
                .arg("-keystore")
                .arg(&ks));
            let out = dir.join(format!("{key}.apk"));
            run(std::process::Command::new(&apksigner)
                .arg("sign")
                .arg("--ks")
                .arg(&ks)
                .args(["--ks-pass", "pass:droiduin", "--min-sdk-version", "24"])
                .args(["--v1-signing-enabled", v1, "--v2-signing-enabled", "true"])
                .args([
                    "--v3-signing-enabled",
                    "false",
                    "--v4-signing-enabled",
                    "false",
                ])
                .arg("--out")
                .arg(&out)
                .arg(&unsigned));
            out
        };
        Some((sign("a", "true"), sign("b", "false")))
    }

    /// `apk` with entry `x.txt` rewritten after signing: a valid zip whose v1 signature no
    /// longer matches (and which loses its signing block, as re-zipping does).
    fn rezipped(apk: &Path, to: &Path) {
        let mut zip = ZipArchive::new(File::open(apk).unwrap()).unwrap();
        let mut w = zip::ZipWriter::new(File::create(to).unwrap());
        for i in 0..zip.len() {
            let entry = zip.by_index_raw(i).unwrap();
            if entry.name().unwrap() != "x.txt" {
                w.raw_copy_file(entry).unwrap();
            }
        }
        w.start_file("x.txt", zip::write::SimpleFileOptions::default())
            .unwrap();
        std::io::Write::write_all(&mut w, b"y\n").unwrap();
        w.finish().unwrap();
    }

    /// A broken signature is refused (as a [`Broken`] error), unless installed as unsigned:
    /// stripped, the APK has no signer and gets no signatures file.
    #[test]
    fn a_broken_signature_installs_only_as_unsigned() {
        let dir = work_dir("broken");
        let Some((a, _)) = signed_apks(&dir) else {
            return;
        };
        assert!(signers_text(&a).unwrap().is_some());
        let v1_broken = dir.join("v1-broken.apk");
        rezipped(&a, &v1_broken);
        // v2: an entry's bytes changed in place.
        let mut bytes = fs::read(&a).unwrap();
        let at = bytes.windows(2).position(|w| w == b"x\n").unwrap();
        bytes[at] = b'y';
        let v2_broken = dir.join("v2-broken.apk");
        fs::write(&v2_broken, bytes).unwrap();
        let app_dir = dir.join("app");
        fs::create_dir_all(&app_dir).unwrap();
        for apk in [&v1_broken, &v2_broken] {
            let e = signers_text(apk).unwrap_err();
            let b = broken(e.as_ref()).unwrap_or_else(|| panic!("not Broken: {e}"));
            assert_eq!(b.apk, apk.display().to_string());
            assert!(e.to_string().contains("--as-unsigned"), "{e}");
            assert!(store_signers(apk, &app_dir).is_err());
            let stripped = dir.join("stripped.apk");
            strip(apk, &stripped).unwrap();
            assert_eq!(signers_text(&stripped).unwrap(), None);
            let mut zip = ZipArchive::new(File::open(&stripped).unwrap()).unwrap();
            let names: Vec<String> = (0..zip.len())
                .map(|i| zip.by_index_raw(i).unwrap().name().unwrap().into_owned())
                .collect();
            assert!(!names.iter().any(|n| is_v1_signature_file(n)), "{names:?}");
            assert!(names.iter().any(|n| n == "x.txt"));
            fs::write(app_dir.join("signatures"), "scheme 2\nsigner aa\n").unwrap();
            store_signers(&stripped, &app_dir).unwrap();
            assert!(!app_dir.join("signatures").exists());
        }
        // Unsigned: no file either.
        store_signers(&dir.join("unsigned.apk"), &app_dir).unwrap();
        assert!(!app_dir.join("signatures").exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    /// An update by other signers replaces the app only with the user's `replace_signers`,
    /// never an app's install; its signatures file is then the new signer's.
    #[test]
    fn other_signers_replace_the_app_only_when_the_user_says() {
        let dir = work_dir("replace");
        let Some((a, b)) = signed_apks(&dir) else {
            return;
        };
        let app_dir = dir.join("app");
        fs::create_dir_all(&app_dir).unwrap();
        fs::write(app_dir.join("base.apk"), "").unwrap();
        store_signers(&a, &app_dir).unwrap();
        let installed = fs::read_to_string(app_dir.join("signatures")).unwrap();
        assert!(check_same_signers(&a, &app_dir, true, false).is_ok());
        assert!(check_same_signers(&b, &app_dir, false, false).is_err());
        assert!(check_same_signers(&b, &app_dir, true, true).is_err());
        assert!(check_same_signers(&b, &app_dir, false, true).is_ok());
        store_signers(&b, &app_dir).unwrap();
        let replaced = fs::read_to_string(app_dir.join("signatures")).unwrap();
        assert_eq!(Some(replaced), signers_text(&b).unwrap());
        assert_ne!(
            signer_lines(&installed),
            signer_lines(&signers_text(&b).unwrap().unwrap())
        );
        // A stripped (unsigned) build over a signed app is a change of signers too.
        let stripped = dir.join("stripped.apk");
        strip(&a, &stripped).unwrap();
        assert!(check_same_signers(&stripped, &app_dir, false, false).is_err());
        assert!(check_same_signers(&stripped, &app_dir, false, true).is_ok());
        fs::remove_dir_all(&dir).unwrap();
    }

    /// Only the user may override; microG's names stay reserved whatever the overrides.
    #[test]
    fn overrides_are_the_users_only() {
        let all = Overrides {
            as_unsigned: true,
            replace_signers: true,
            allow_missing_native: true,
        };
        for o in [
            all,
            Overrides {
                as_unsigned: true,
                ..Overrides::default()
            },
            Overrides {
                replace_signers: true,
                ..Overrides::default()
            },
            Overrides {
                allow_missing_native: true,
                ..Overrides::default()
            },
        ] {
            assert!(o.check(false).is_ok());
            let e = o.check(true).unwrap_err().to_string();
            assert!(e.contains("only the user"), "{e}");
        }
        assert!(Overrides::default().check(true).is_ok());
        // `check_reserved` takes no overrides: an unsigned look-alike of microG is refused.
        let apk = Path::new("/nonexistent.apk");
        assert!(check_reserved("com.google.android.gms", None, None, apk).is_err());
    }

    #[test]
    fn hashes_hex_certificates() {
        assert_eq!(
            certificate_sha256("616263"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        assert_eq!(certificate_sha256("6"), "");
        assert_eq!(certificate_sha256("zz"), "");
    }

    #[test]
    fn reserves_microg_names_for_the_component() {
        let apk = Path::new("/nonexistent.apk");
        let gms = "com.google.android.gms";
        assert!(check_reserved("com.example.app", None, None, apk).is_ok());
        for system in ["android", "droiduin.browser", "droiduin.ime"] {
            let e = check_reserved(system, None, None, apk)
                .unwrap_err()
                .to_string();
            assert!(e.contains("system package"), "{e}");
        }
        assert!(check_reserved("com.example.app", Some("com.example.store"), None, apk).is_ok());
        for installer in [None, Some("com.example.store")] {
            let e = check_reserved(gms, installer, None, apk)
                .unwrap_err()
                .to_string();
            assert!(e.contains("reserved for Google Play services"), "{e}");
        }
        let e = check_reserved("com.example.app", Some(microg::INSTALLER), None, apk).unwrap_err();
        assert!(
            e.to_string().contains("only for Google Play services"),
            "{e}"
        );
        // A component's own package takes the same installer, with the component named.
        assert!(
            check_reserved(
                "com.example.app",
                Some(microg::INSTALLER),
                Some("droiduin-integrity"),
                apk
            )
            .is_ok()
        );
        // The component's installer gets as far as reading the signer.
        assert!(check_reserved(gms, Some(microg::INSTALLER), None, apk).is_err());
    }

    #[test]
    fn reserves_preinstalled_names_for_droiduin() {
        let apk = Path::new("/nonexistent.apk");
        let calendar = preinstalled::PACKAGES[0].0;
        assert!(check_reserved(calendar, Some(preinstalled::INSTALLER), None, apk).is_ok());
        for installer in [None, Some("com.example.store"), Some(microg::INSTALLER)] {
            let e = check_reserved(calendar, installer, None, apk)
                .unwrap_err()
                .to_string();
            assert!(e.contains("system package"), "{e}");
        }
        let e = check_reserved("com.example.app", Some(preinstalled::INSTALLER), None, apk);
        assert!(
            e.unwrap_err()
                .to_string()
                .contains("only for Droiduin's own")
        );
        // A component install can't pass for a system package either.
        let e = check_reserved(
            calendar,
            Some(microg::INSTALLER),
            Some("droiduin-integrity"),
            apk,
        )
        .unwrap_err()
        .to_string();
        assert!(e.contains("system package"), "{e}");
    }
}
