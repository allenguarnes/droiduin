//! An APK's signer certificates (v1 JAR signatures, or the v2/v3/v3.1 signing block) as
//! `data/app/<pkg>/signatures` text, where the framework's PackageManager reads them.
//! Signatures are parsed, never verified: the installed APK is trusted. Also the install-time
//! rule for microG's reserved package names (`prefix::microg`).

use std::{
    fs::{self, File},
    io::Read,
    path::Path,
};

use prefix::microg;
use sha2::{Digest as _, Sha256};
use zip::ZipArchive;

use crate::Result;

/// Writes the signer certificates of `apk` to `app_dir/signatures`, one per line as
/// `<kind> <hex DER>`: a `scheme <n>` line (1, 2 or 3), then `signer` lines (one per signer,
/// its first certificate) and, for a v3 key rotation, `history` lines (original first). A
/// v3.1/v3/v2 signing block wins over v1 (`META-INF/*.RSA|DSA|EC`). Nothing is verified:
/// the installed APK is trusted. An unsigned APK gets no file.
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
/// certificates differ (Android's `INSTALL_FAILED_UPDATE_INCOMPATIBLE`): an app installing
/// packages must not take over another app's data with code of its own.
pub(crate) fn check_same_signers(apk: &Path, app_dir: &Path) -> Result<()> {
    let Ok(installed) = fs::read_to_string(app_dir.join("signatures")) else {
        return match app_dir.join("base.apk").exists() {
            true => Err("the installed package is unsigned: it can't be replaced".into()),
            false => Ok(()),
        };
    };
    match signers_text(apk)? {
        Some(new) if signer_lines(&new) == signer_lines(&installed) => Ok(()),
        _ => Err("signatures do not match the installed package (update incompatible)".into()),
    }
}

/// Refuses microG's package names (`prefix::microg`) unless the hub's Components page
/// installs them (`installer` is [`microg::INSTALLER`]) and `apk` has one signer, microG's
/// pinned certificate; and refuses that installer for any other package.
pub(crate) fn check_reserved(package: &str, installer: Option<&str>, apk: &Path) -> Result<()> {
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

/// The [`store_signers`] text of `apk`, `None` when it is unsigned.
pub(crate) fn signers_text(apk: &Path) -> Result<Option<String>> {
    let mut file = File::open(apk)?;
    let signers = match apk::signing::find_signing_block(&mut file)? {
        Some(block) => apk::signing::block_signers(&block)
            .map_err(|e| format!("{}: APK signing block: {e}", apk.display()))?,
        None => None,
    };
    let signers = match signers {
        Some(s) => s,
        None => {
            let mut zip = ZipArchive::new(file)?;
            let mut names = Vec::new();
            for name in zip.file_names() {
                let name = name?;
                if name.strip_prefix("META-INF/").is_some_and(|f| {
                    !f.contains('/') && [".RSA", ".DSA", ".EC"].iter().any(|e| f.ends_with(e))
                }) {
                    names.push(name.into_owned());
                }
            }
            names.sort();
            let mut certs = Vec::new();
            for name in names {
                let mut der = Vec::new();
                zip.by_name(&name)?.read_to_end(&mut der)?;
                let found = apk::signing::pkcs7_certificates(&der)
                    .map_err(|e| format!("{}: {name}: {e}", apk.display()))?;
                if let Some(cert) = found.first() {
                    certs.push(cert.to_vec());
                }
            }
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
