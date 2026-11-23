//! An APK's signer certificates (v1 JAR signatures, or the v2/v3/v3.1 signing block) as
//! `data/app/<pkg>/signatures` text, where the framework's PackageManager reads them.
//! Signatures are parsed, never verified: the installed APK is trusted.

use std::{
    fs::{self, File},
    io::Read,
    path::Path,
};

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
