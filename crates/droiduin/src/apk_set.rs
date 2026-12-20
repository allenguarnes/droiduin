//! The APKs of one app: a base APK and its splits (config splits for densities, languages and
//! ABIs; feature splits with code). [`ApkSet`] checks a set handed to `install` as Android
//! does; [`app_apks`] finds an installed app's splits beside its `base.apk`.

use std::{
    fs::{self, File},
    io::{self, BufReader, Read, Seek, SeekFrom, Write},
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
    /// The base APK's manifest, with the splits the app has after the install merged in
    /// ([`Manifest::merge_split`]).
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
            check_unique_names(&apk)?;
            let manifest = Manifest::read_apk(&apk)?;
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
                (Manifest::read_apk(&installed)?, installed)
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
        // The splits the app has after the install: these, and the installed ones they don't
        // replace when there is no base. By name, as `app_apks` lists them.
        let mut merged: Vec<(String, Manifest)> = Vec::new();
        if keep_other_splits {
            for apk in app_apks(&base)?.iter().skip(1) {
                let split = Manifest::read_apk(apk)?;
                let name = split.split.clone().unwrap_or_default();
                if !splits.iter().any(|(n, _, _)| *n == name) {
                    merged.push((name, split));
                }
            }
        }
        let mut manifest = manifest;
        let splits: Vec<(String, PathBuf)> = splits
            .into_iter()
            .map(|(n, apk, split)| {
                merged.push((n.clone(), split));
                (n, apk)
            })
            .collect();
        merged.sort_by(|a, b| a.0.cmp(&b.0));
        for (_, split) in merged {
            manifest.merge_split(split);
        }
        Ok(ApkSet {
            manifest,
            base,
            splits,
            keep_other_splits,
        })
    }
}

/// Refuses an APK with two zip entries of one name, as Android does: which one a reader
/// takes (ours, the app's own zip readers) would differ. The zip crate keeps one of them, so
/// they show as fewer entries than its end record counts.
fn check_unique_names(apk: &Path) -> Result<()> {
    let zip = zip(apk)?;
    let mut file = File::open(apk)?;
    let len = file.seek(SeekFrom::End(0))?;
    let tail_len = len.min(22 + 0xffff);
    file.seek(SeekFrom::Start(len - tail_len))?;
    let mut tail = vec![0; tail_len as usize];
    file.read_exact(&mut tail)?;
    let counted = (0..tail.len().saturating_sub(21))
        .rev()
        .find(|&i| tail[i..i + 4] == *b"PK\x05\x06")
        .map(|i| u16::from_le_bytes([tail[i + 10], tail[i + 11]]));
    match counted {
        // 0xffff: a zip64 record holds the count.
        Some(n) if n != 0xffff && n as usize != zip.len() => {
            Err(format!("{}: zip entries with the same name", apk.display()).into())
        }
        _ => Ok(()),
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

/// Copies a zip entry's contents to `out`: exactly its declared (central directory) size,
/// else an error, so a size that lies (a zip bomb's) never fills a disk or burns minutes of
/// CPU, and what an entry takes can be checked before ([`check_space`]). Returns the size.
pub(crate) fn copy_entry<R: Read>(
    entry: &mut zip::read::ZipFile<'_, R>,
    out: &mut dyn Write,
) -> io::Result<u64> {
    let size = entry.size();
    copy_exact(entry, size, out)
}

/// Copies exactly `size` bytes of `from` (to its end) to `out`; more or fewer is an error.
pub(crate) fn copy_exact(from: &mut impl Read, size: u64, out: &mut dyn Write) -> io::Result<u64> {
    let copied = io::copy(&mut from.take(size.saturating_add(1)), out)?;
    match copied == size {
        true => Ok(size),
        false => Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "a zip entry is not its declared size",
        )),
    }
}

/// The largest entry read whole into memory (manifests, resource tables, dex files).
const MAX_IN_MEMORY: u64 = 512 << 20;

/// A zip entry's contents (see [`copy_entry`]); entries over [`MAX_IN_MEMORY`] are refused.
pub(crate) fn read_entry<R: Read>(entry: &mut zip::read::ZipFile<'_, R>) -> io::Result<Vec<u8>> {
    let size = entry.size();
    if size > MAX_IN_MEMORY {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            format!("a zip entry of {size} bytes is too large"),
        ));
    }
    let mut out = Vec::with_capacity(size as usize);
    copy_entry(entry, &mut out)?;
    Ok(out)
}

/// What [`check_space`] leaves free.
pub(crate) const FREE_MARGIN: u64 = 256 << 20;

/// Refuses to write `bytes` more under `dir` (or its nearest existing ancestor) when that
/// would leave its file system with less than [`FREE_MARGIN`]: a small APK can unpack to
/// gigabytes.
pub(crate) fn check_space(dir: &Path, bytes: u64) -> io::Result<()> {
    let (existing, free) = free_space(dir)?;
    match bytes.saturating_add(FREE_MARGIN) <= free {
        true => Ok(()),
        false => Err(io::Error::new(
            io::ErrorKind::StorageFull,
            format!(
                "unpacking it takes {} MB, and {} has {} MB free",
                bytes >> 20,
                existing.display(),
                free >> 20
            ),
        )),
    }
}

/// The bytes free to this user on the file system of `dir`, or of its nearest existing
/// ancestor, which is returned with them.
pub(crate) fn free_space(dir: &Path) -> io::Result<(&Path, u64)> {
    let existing = dir.ancestors().find(|d| d.exists()).unwrap_or(dir);
    let st = rustix::fs::statvfs(existing)?;
    Ok((existing, st.f_bavail.saturating_mul(st.f_frsize)))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn copies_exactly_the_declared_size() {
        let mut out = Vec::new();
        assert_eq!(copy_exact(&mut &b"abc"[..], 3, &mut out).unwrap(), 3);
        assert_eq!(out, b"abc");
        // More than declared (a bomb) stops one byte past it; fewer is an error too.
        assert!(copy_exact(&mut io::repeat(0), 10, &mut io::sink()).is_err());
        assert!(copy_exact(&mut &b"ab"[..], 3, &mut io::sink()).is_err());
        assert!(check_space(Path::new("/nonexistent/dir"), u64::MAX / 2).is_err());
        assert!(check_space(Path::new("/"), 0).is_ok());
    }

    #[test]
    fn refuses_duplicate_entries() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/dup");
        fs::create_dir_all(&dir).unwrap();
        let apk = dir.join("dup.apk");
        let mut w = zip::ZipWriter::new(File::create(&apk).unwrap());
        for name in ["AndroidManifest.xml", "classes.dex", "classes.dey"] {
            w.start_file(name, zip::write::SimpleFileOptions::default())
                .unwrap();
            w.write_all(name.as_bytes()).unwrap();
        }
        w.finish().unwrap();
        assert!(check_unique_names(&apk).is_ok());
        // The third entry renamed after the second, in its local header and directory entry.
        let bytes = fs::read(&apk).unwrap();
        let mut text = bytes.clone();
        let mut at = 0;
        while let Some(i) = text[at..].windows(11).position(|w| w == b"classes.dey") {
            text[at + i + 10] = b'x';
            at += i + 11;
        }
        assert_ne!(text, bytes);
        fs::write(&apk, text).unwrap();
        let e = check_unique_names(&apk).unwrap_err().to_string();
        assert!(e.ends_with("zip entries with the same name"), "{e}");
    }
}
