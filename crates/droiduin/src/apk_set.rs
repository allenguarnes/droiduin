//! The APKs of one app: a base APK and its splits (config splits for densities, languages and
//! ABIs; feature splits with code). [`ApkSet`] checks a set handed to `install` as Android
//! does; [`app_apks`] finds an installed app's splits beside its `base.apk`.

use std::{
    fs::{self, File},
    io::BufReader,
    path::{Path, PathBuf},
};

use zip::ZipArchive;

use prefix::Prefix;

use crate::{
    Result,
    manifest::{self, Manifest},
    signers::{signer_lines, signers_text},
};

/// The APKs one `install` takes: a base APK and its splits, checked as Android checks a
/// split install (`ApkLiteParseUtils.composePackageLiteFromApks`): one base, the same package
/// and version code throughout, unique split names, the base's signers. With splits alone,
/// the base is the installed one (of the same version code), and its other splits stay
/// (`pm install -p`).
pub(crate) struct ApkSet {
    /// The base APK's manifest.
    pub(crate) manifest: Manifest,
    pub(crate) base: PathBuf,
    /// Split name and APK, sorted by name.
    pub(crate) splits: Vec<(String, PathBuf)>,
    /// Whether the installed splits not in `splits` stay: there was no base.
    pub(crate) keep_other_splits: bool,
}

impl ApkSet {
    pub(crate) fn read(prefix: &Prefix, args: &[String]) -> Result<ApkSet> {
        let mut base = None;
        let mut splits = Vec::new();
        for apk in args {
            let apk = PathBuf::from(apk);
            let manifest = Manifest::read(&apk)?;
            match manifest.split.clone() {
                None if base.is_some() => {
                    return Err(format!("{}: a second base APK", apk.display()).into());
                }
                None => base = Some((manifest, apk)),
                Some(name) => splits.push((name, apk, manifest)),
            }
        }
        let keep_other_splits = base.is_none();
        let (manifest, base) = match base {
            Some(b) => b,
            None => {
                let package = &splits[0].2.package;
                let installed = prefix.app_dir(package).join("base.apk");
                if !manifest::is_valid_package(package) || !installed.is_file() {
                    return Err(format!("no base APK, and {package} is not installed").into());
                }
                (Manifest::read(&installed)?, installed)
            }
        };
        let base_signers = signers_text(&base)?;
        let base_signers = base_signers.as_deref().map(signer_lines);
        splits.sort_by(|a, b| a.0.cmp(&b.0));
        for (i, (name, apk, split)) in splits.iter().enumerate() {
            let at = apk.display();
            if split.package != manifest.package {
                return Err(format!(
                    "{at}: a split of {}, not {}",
                    split.package, manifest.package
                )
                .into());
            }
            if split.version_code != manifest.version_code {
                return Err(format!(
                    "{at}: version code {}, the base has {}",
                    split.version_code, manifest.version_code
                )
                .into());
            }
            // The name becomes the file name `split_<name>.apk`.
            let valid = !name.starts_with('.')
                && name
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b));
            if !valid {
                return Err(format!("{at}: invalid split name {name:?}").into());
            }
            if i > 0 && splits[i - 1].0 == *name {
                return Err(format!("{at}: split {name} given twice").into());
            }
            let signers = signers_text(apk)?;
            if signers.as_deref().map(signer_lines) != base_signers {
                return Err(format!("{at}: signed differently than the base APK").into());
            }
        }
        Ok(ApkSet {
            manifest,
            base,
            splits: splits.into_iter().map(|(n, apk, _)| (n, apk)).collect(),
            keep_other_splits,
        })
    }
}

/// `apk` and, when it is an installed app's `base.apk`, the splits installed beside it
/// (`split_<name>.apk`, by name): the APKs the app's code, resources and native libraries
/// come from.
pub(crate) fn app_apks(apk: &Path) -> Result<Vec<PathBuf>> {
    let mut apks = vec![apk.to_owned()];
    let Some(dir) = apk
        .parent()
        .filter(|_| apk.file_name().is_some_and(|n| n == "base.apk"))
    else {
        return Ok(apks);
    };
    let start = apks.len();
    for entry in fs::read_dir(dir)? {
        let name = entry?.file_name();
        if name
            .to_str()
            .is_some_and(|n| n.starts_with(SPLIT_PREFIX) && n.ends_with(".apk"))
        {
            apks.push(dir.join(name));
        }
    }
    apks[start..].sort();
    Ok(apks)
}

/// Installed splits are `split_<name>.apk` beside `base.apk`, as on Android.
/// An APK's zip archive, read through a buffer.
pub(crate) type Zip = ZipArchive<BufReader<File>>;

/// Opens `apk`'s zip archive. Buffered: the zip crate reads each central directory entry
/// with a few small reads, a syscall each from a bare `File`; every launch reads the APK's
/// directory for the manifest, the code's stamp and the native libraries (NewPipe: XX -> YY
/// ms in all, release).
pub(crate) fn zip(apk: &Path) -> Result<Zip> {
    Ok(ZipArchive::new(BufReader::new(File::open(apk)?))?)
}

pub(crate) const SPLIT_PREFIX: &str = "split_";
