//! An APK's signer certificates (v1 JAR signatures, or the v2/v3/v3.1 signing block) as
//! `data/app/<pkg>/signatures` text, where the framework's PackageManager reads them.
//! Signatures are verified (`apk::signing`, `apk::jar`): an APK whose signatures don't verify
//! fails to install, so no app can claim another's certificate (its updates, its signature
//! permissions, microG's trust in Google's apps). Also the install-time rule for microG's
//! reserved package names (`prefix::microg`).

use std::{
    fs::{self, File},
    io::BufReader,
    path::Path,
};

use prefix::microg;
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
/// its own. Changing signers takes an uninstall. An unsigned build may replace an unsigned one
/// (a developer's own), unless an app installs it (`by_app`): an app's installs never replace
/// an unsigned package.
pub(crate) fn check_same_signers(apk: &Path, app_dir: &Path, by_app: bool) -> Result<()> {
    if !app_dir.join("base.apk").exists() {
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
             uninstall it first to install this one",
            apk.display()
        )
        .into()),
    }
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

/// Refuses system package names, and microG's (`prefix::microg`) unless the hub's Components page
/// installs them (`installer` is [`microg::INSTALLER`]) and `apk` has one signer, microG's
/// pinned certificate; and refuses that installer for any other package.
pub(crate) fn check_reserved(package: &str, installer: Option<&str>, apk: &Path) -> Result<()> {
    // The platform package and Droiduin's own system packages (the desktop's browser and
    // input method), which the framework answers for: an app must never pass for them.
    if package == "android" || package == "droiduin" || package.starts_with("droiduin.") {
        return Err(format!("{package} is the name of a system package").into());
    }
    if !microg::is_reserved(package) {
        return match installer == Some(microg::INSTALLER) {
            true => Err(format!(
                "{package}: installer {} is only for Google Play services (microG)",
                microg::INSTALLER
            )
            .into()),
            false => Ok(()),
        };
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

/// The [`store_signers`] text of `apk`, `None` when it is unsigned; an error when its
/// signatures do not verify (`apk::signing`, `apk::jar`).
pub(crate) fn signers_text(apk: &Path) -> Result<Option<String>> {
    let at = |e: std::io::Error| format!("{}: {e}", apk.display());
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
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/signers-{}",
            std::process::id()
        ));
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
        assert!(check_same_signers(&apk, &app_dir, true).is_ok());
        fs::write(app_dir.join("base.apk"), "").unwrap();
        assert!(check_same_signers(&apk, &app_dir, false).is_ok());
        assert!(check_same_signers(&apk, &app_dir, true).is_err());
        fs::write(app_dir.join("signatures"), "scheme 2\nsigner aa\n").unwrap();
        for by_app in [false, true] {
            let e = check_same_signers(&apk, &app_dir, by_app)
                .unwrap_err()
                .to_string();
            assert!(e.contains("update incompatible"), "{e}");
        }
        fs::remove_dir_all(&dir).unwrap();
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
        assert!(check_reserved("com.example.app", None, apk).is_ok());
        for system in ["android", "droiduin.browser", "droiduin.ime"] {
            let e = check_reserved(system, None, apk).unwrap_err().to_string();
            assert!(e.contains("system package"), "{e}");
        }
        assert!(check_reserved("com.example.app", Some("com.example.store"), apk).is_ok());
        for installer in [None, Some("com.example.store")] {
            let e = check_reserved(gms, installer, apk).unwrap_err().to_string();
            assert!(e.contains("reserved for Google Play services"), "{e}");
        }
        let e = check_reserved("com.example.app", Some(microg::INSTALLER), apk).unwrap_err();
        assert!(
            e.to_string().contains("only for Google Play services"),
            "{e}"
        );
        // The component's installer gets as far as reading the signer.
        assert!(check_reserved(gms, Some(microg::INSTALLER), apk).is_err());
    }
}
