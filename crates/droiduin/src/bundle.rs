//! Split-APK bundle files from APK sites and tools: `.apkm` (APKMirror), `.apks` (SAI, or
//! bundletool `build-apks` output, whose splits sit under `splits/`) and `.xapk` (APKPure).
//! Each is a zip of a base APK and its split APKs; `install` takes one in place of the APKs.
//!
//! [`Bundle::open`] picks the APKs Android's installer would install on this device and
//! extracts them to a temporary dir in the prefix, for [`crate::apk_set::ApkSet`] to check
//! as any split set:
//! - ABI splits (`split_config.arm64_v8a.apk`, `config.x86_64.apk`, `base-x86_64.apk`):
//!   only the one for our ABI ([`ABI`], the host's). A bundle with ABI splits but none for
//!   ours is refused, naming the ABIs it has: the app's native code would not load. The ARM
//!   split is installed too when ARM translation is usable and ours lacks libraries it has
//!   (`crate::arm64_bridge`). The ARM
//!   splits' library names are read, for `crate::native_libs` to tell whether ours is
//!   complete.
//! - Every other split: all densities, as the display density follows the output the window
//!   is on and can change while the app runs (Play installs one, for a phone's fixed
//!   density); all languages, as per-app languages can be changed in the hub later (they are
//!   small); every feature and asset-pack split.
//! - Never bundletool's `standalones/` (pre-split Android) or `instant/` APKs; its
//!   `universal.apk` only when there is nothing else.
//!
//! An `.xapk`'s expansion files (`Android/obb/<package>/*.obb`) go to the app's OBB dir
//! (`Context.getObbDir`: `Android/obb/<package>` in `data/media/0`, shown to the app in
//! every storage mode).
//! Older `.apkm` files are encrypted: their APKs are not zips, which is refused with a hint.

use std::{
    fs::{self, File},
    io::Read,
    path::{Path, PathBuf},
};

use prefix::Prefix;
use zip::ZipArchive;

use crate::{
    Result,
    apk_set::{copy_entry, copy_exact},
    device::ABI,
    native_libs::{ARM_ABIS, lib_entry},
};

/// Android's ABIs. Split names spell them with `_` for `-` (`config.arm64_v8a`).
const ABIS: [&str; 8] = [
    "armeabi",
    "armeabi-v7a",
    "arm64-v8a",
    "x86",
    "x86_64",
    "mips",
    "mips64",
    "riscv64",
];

/// Whether `path` is a bundle file, by its extension.
pub(crate) fn is_bundle(path: &str) -> bool {
    Path::new(path)
        .extension()
        .and_then(|e| e.to_str())
        .is_some_and(|e| {
            ["apkm", "apks", "xapk"]
                .iter()
                .any(|b| e.eq_ignore_ascii_case(b))
        })
}

/// A bundle's chosen APKs, extracted; the dir goes when this is dropped.
pub(crate) struct Bundle {
    path: PathBuf,
    dir: PathBuf,
    pub(crate) apks: Vec<String>,
    /// The ARM ABI splits' libraries (`crate::native_libs::ARM_ABIS`), which it doesn't
    /// install on another ABI: ABI and library file names, for `crate::native_libs`.
    pub(crate) other_abis: Vec<(String, Vec<String>)>,
    /// Zip index and file name of each expansion file.
    obbs: Vec<(usize, String)>,
}

impl Bundle {
    pub(crate) fn open(prefix: &Prefix, path: &str) -> Result<Bundle> {
        let shown = path;
        let path = PathBuf::from(path);
        let mut zip = ZipArchive::new(File::open(&path)?).map_err(|e| {
            format!("{shown}: not a zip ({e}); older .apkm files are encrypted: download it again")
        })?;
        let names = (0..zip.len())
            .map(|i| Ok(zip.by_index_raw(i)?.name()?.into_owned()))
            .collect::<Result<Vec<String>>>()?;
        let mut other_abis = split_libs(&mut zip, &names).map_err(|e| format!("{shown}: {e}"))?;
        let ours = (other_abis.iter().position(|(a, _)| a == ABI))
            .map(|i| other_abis.swap_remove(i).1)
            .unwrap_or_default();
        // With ARM translation, the arm64 split too when ours lacks libraries it has (or is
        // not there): `crate::native_libs::plan` then takes what it needs of both.
        let arm64 = (other_abis.iter())
            .any(|(a, libs)| a == BRIDGED && !libs.iter().all(|l| ours.contains(l)))
            && crate::arm64_bridge::installed().is_some();
        let chosen = select(&names, arm64).map_err(|e| format!("{shown}: {e}"))?;
        let obbs = names
            .iter()
            .enumerate()
            .filter_map(|(i, n)| {
                let file = n.strip_prefix("Android/obb/")?.split_once('/')?.1;
                (file.ends_with(".obb") && !file.contains('/')).then(|| (i, file.to_owned()))
            })
            .collect();

        // Beside the app dirs, which the APKs are copied to.
        let dir = prefix
            .root
            .join("data/app")
            .join(format!(".bundle-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir)?;
        let mut bundle = Bundle {
            path,
            dir,
            apks: Vec::new(),
            other_abis,
            obbs,
        };
        let sizes = chosen
            .iter()
            .chain(bundle.obbs.iter().map(|(i, _)| i))
            .map(|&i| Ok(zip.by_index_raw(i)?.size()))
            .collect::<Result<Vec<u64>>>()?;
        crate::apk_set::check_space(&bundle.dir, sizes.iter().sum())?;
        for i in chosen {
            let mut entry = zip.by_index(i)?;
            let size = entry.size();
            let name = &names[i];
            // `select` took `.apk` names; the file name alone, so nothing lands outside `dir`.
            let file = name.rsplit('/').next().unwrap_or(name);
            let to = bundle.dir.join(file);
            if to.exists() {
                return Err(format!("{shown}: two APKs named {file}").into());
            }
            let mut magic = [0; 4];
            let n = entry.read(&mut magic)?;
            if magic[..n] != *b"PK\x03\x04" {
                return Err(format!(
                    "{shown}: {name} is not an APK (encrypted? older .apkm files are: \
                     download it again)"
                )
                .into());
            }
            let mut out = File::create(&to)?;
            std::io::Write::write_all(&mut out, &magic)?;
            copy_exact(&mut entry, size.saturating_sub(n as u64), &mut out)?;
            bundle.apks.push(to.display().to_string());
        }
        Ok(bundle)
    }

    /// Copies the expansion files to `obb_dir`, which they replace; returns their names.
    pub(crate) fn install_obbs(&self, obb_dir: &Path) -> Result<Vec<String>> {
        if self.obbs.is_empty() {
            return Ok(Vec::new());
        }
        let mut zip = ZipArchive::new(File::open(&self.path)?)?;
        fs::create_dir_all(obb_dir)?;
        let mut names = Vec::new();
        for (i, file) in &self.obbs {
            let to = obb_dir.join(file);
            let tmp = obb_dir.join(format!("{file}.tmp"));
            copy_entry(&mut zip.by_index(*i)?, &mut File::create(&tmp)?)?;
            fs::rename(&tmp, &to)?;
            names.push(file.clone());
        }
        Ok(names)
    }
}

impl Drop for Bundle {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.dir);
    }
}

/// The libraries of the ARM ABI splits and ours among `names` (`zip`'s entries), unless this
/// device is ARM: ABI and file names. A split's APK is read whole, as its zip needs seeking.
fn split_libs(zip: &mut ZipArchive<File>, names: &[String]) -> Result<Vec<(String, Vec<String>)>> {
    if ARM_ABIS.contains(&ABI) {
        return Ok(Vec::new());
    }
    let mut out: Vec<(String, Vec<String>)> = Vec::new();
    for (i, name) in names.iter().enumerate() {
        let Some(abi) = abi(name).filter(|a| ARM_ABIS.contains(a) || *a == ABI) else {
            continue;
        };
        let data = crate::apk_set::read_entry(&mut zip.by_index(i)?)?;
        let Ok(split) = ZipArchive::new(std::io::Cursor::new(data)) else {
            continue; // not a zip: refused when it is chosen, else of no concern
        };
        let files = (split.file_names().flatten()).filter_map(|n| match lib_entry(&n) {
            Some((a, f)) if a == abi => Some(f.to_owned()),
            _ => None,
        });
        match out.iter_mut().find(|(a, _)| a == abi) {
            Some((_, libs)) => libs.extend(files),
            None => out.push((abi.to_owned(), files.collect())),
        }
    }
    Ok(out)
}

/// The ABI an APK file name is a split for: its last `.`/`-` part, when that names an ABI.
fn abi(name: &str) -> Option<&'static str> {
    let stem = name.rsplit('/').next()?.strip_suffix(".apk")?;
    let last = stem.rsplit(['.', '-']).next()?;
    ABIS.into_iter().find(|a| {
        a.len() == last.len()
            && a.bytes()
                .zip(last.bytes())
                .all(|(a, l)| a == l || a == b'-' && l == b'_')
    })
}

/// The ABI whose splits are installed too when ARM translation needs them.
const BRIDGED: &str = crate::arm64_bridge::ABI;

/// The indices of `names` (a bundle's entries) to install (see the module comment); with
/// `arm64`, the `arm64-v8a` splits too.
fn select(names: &[String], arm64: bool) -> Result<Vec<usize>> {
    let apks: Vec<usize> = (0..names.len())
        .filter(|&i| {
            let n = &names[i];
            n.ends_with(".apk")
                && !n.starts_with("standalones/")
                && !n.starts_with("instant/")
                && n != "universal.apk"
        })
        .collect();
    if apks.is_empty() {
        return match names.iter().position(|n| n == "universal.apk") {
            Some(i) => Ok(vec![i]),
            None => Err("no APKs in it".into()),
        };
    }
    let mut abis: Vec<&str> = apks.iter().filter_map(|&i| abi(&names[i])).collect();
    abis.sort_unstable();
    abis.dedup();
    let arm64 = arm64 && abis.contains(&BRIDGED);
    if !abis.is_empty() && !abis.contains(&ABI) && !arm64 {
        return Err(crate::native_libs::no_matching_abis(&abis).into());
    }
    Ok(apks
        .into_iter()
        .filter(|&i| abi(&names[i]).is_none_or(|a| a == ABI || arm64 && a == BRIDGED))
        .collect())
}

// The selections expect an x86_64 build.
#[cfg(all(test, target_arch = "x86_64"))]
mod tests {
    use super::*;

    fn chosen(names: &[&str]) -> Result<Vec<&'static str>> {
        let owned: Vec<String> = names.iter().map(|n| n.to_string()).collect();
        let leaked: &'static [String] = Box::leak(owned.into_boxed_slice());
        Ok(select(leaked, false)?
            .into_iter()
            .map(|i| leaked[i].as_str())
            .collect())
    }

    #[test]
    fn apkm_keeps_x86_64_and_every_other_split() {
        let got = chosen(&[
            "info.json",
            "icon.png",
            "META-INF/MANIFEST.MF",
            "base.apk",
            "split_config.arm64_v8a.apk",
            "split_config.armeabi_v7a.apk",
            "split_config.x86.apk",
            "split_config.x86_64.apk",
            "split_config.xxhdpi.apk",
            "split_config.mdpi.apk",
            "split_config.de.apk",
            "split_feature.apk",
        ])
        .unwrap();
        assert_eq!(
            got,
            [
                "base.apk",
                "split_config.x86_64.apk",
                "split_config.xxhdpi.apk",
                "split_config.mdpi.apk",
                "split_config.de.apk",
                "split_feature.apk",
            ]
        );
    }

    #[test]
    fn bundletool_apks_skips_standalones() {
        let got = chosen(&[
            "toc.pb",
            "splits/base-master.apk",
            "splits/base-arm64_v8a.apk",
            "splits/base-x86_64.apk",
            "splits/base-xxhdpi.apk",
            "standalones/standalone-x86_64_xxhdpi.apk",
            "instant/instant-base-master.apk",
        ])
        .unwrap();
        assert_eq!(
            got,
            [
                "splits/base-master.apk",
                "splits/base-x86_64.apk",
                "splits/base-xxhdpi.apk"
            ]
        );
        assert_eq!(
            chosen(&["toc.pb", "universal.apk"]).unwrap(),
            ["universal.apk"]
        );
    }

    #[test]
    fn xapk_without_abi_splits_takes_all() {
        let got = chosen(&[
            "manifest.json",
            "com.example.apk",
            "config.en.apk",
            "Android/obb/com.example/main.1.com.example.obb",
        ])
        .unwrap();
        assert_eq!(got, ["com.example.apk", "config.en.apk"]);
    }

    #[test]
    fn refuses_other_abis_only() {
        let e = chosen(&[
            "base.apk",
            "split_config.armeabi_v7a.apk",
            "split_config.arm64_v8a.apk",
        ])
        .unwrap_err()
        .to_string();
        assert!(
            e.starts_with("native code for arm64-v8a, armeabi-v7a only, not x86_64"),
            "{e}"
        );
        assert_eq!(
            chosen(&["icon.png"]).unwrap_err().to_string(),
            "no APKs in it"
        );
    }

    #[test]
    fn bundle_extensions() {
        assert!(is_bundle("/a/App.APKM") && is_bundle("a.apks") && is_bundle("a.xapk"));
        assert!(!is_bundle("a.apk") && !is_bundle("apkm"));
    }
}
