//! The native libraries an app's APKs carry per ABI (`lib/<abi>/lib<name>.so`), and whether
//! those for this device's ABI ([`crate::device::ABI`]) are there and complete.
//!
//! - **No matching ABI**: native libraries, none for this device's ABI. Android refuses the
//!   app (`INSTALL_FAILED_NO_MATCHING_ABIS`, `NativeLibraryHelper.findSupportedAbi` over the
//!   base and its splits), and so does every install. (In development, behind a developer
//!   switch: `arm64-v8a` code alone runs through the arm64 bridge, `crate::arm64_bridge`.)
//! - **Incomplete**: this device's ABI has fewer libraries than the app's ARM code. Apps are
//!   built for ARM first; on an x86_64 PC, an app whose ARM ABI (`arm64-v8a`, else
//!   `armeabi-v7a`) has a library its `x86_64` dir lacks would fail loading it
//!   (`UnsatisfiedLinkError`) when it gets there. Which library the code loads, and when, is
//!   not knowable statically, so the rule is the plain set difference: any library missing
//!   refuses the install. The user may install it anyway (`install --allow-missing-native`).
//!   An app store passes only the splits for this device: with an ABI split for ours and no
//!   ARM libraries to compare, the evidence is the code itself, the libraries it loads by a
//!   constant name (`System.loadLibrary("twittermedia")`,
//!   [`dex2class::dex::loaded_libraries`]), less the system's
//!   ([`crate::ndk::shim::system_lib`]). That is weaker evidence: apps call `loadLibrary` for
//!   optional libraries they ship for no ABI (Instagram, Threads and Viber from Play each
//!   lack one such, and run). So it refuses only when our ABI has none of the libraries the
//!   code loads: its split holds a shared runtime at most. (X from Play: its x86_64 split
//!   holds `libc++_shared.so` only, while its code loads `libtwittermedia.so`,
//!   `libcrashlytics.so` and others built for ARM only.) Neither check applies on an ARM
//!   device.

use std::{
    collections::{BTreeMap, BTreeSet},
    fmt::Write as _,
    path::PathBuf,
};

use crate::{
    Result,
    apk_set::{ApkSet, SPLIT_PREFIX, app_apks},
    device::ABI,
};

/// The ARM ABIs whose libraries this device's are compared with, in order of preference.
pub(crate) const ARM_ABIS: [&str; 2] = ["arm64-v8a", "armeabi-v7a"];

/// At most this many missing libraries are named in a refusal.
const LISTED: usize = 4;

/// What an app's APKs have for each ABI.
pub(crate) struct NativeLibs {
    /// Library file names (`libyoga.so`) per ABI.
    abis: BTreeMap<String, BTreeSet<String>>,
    /// The libraries (`libyoga.so`) the app's code loads by a constant name, when looked at:
    /// an ABI split for this device but no ARM libraries (see the module comment).
    loaded: Option<BTreeSet<String>>,
}

/// Where the libraries this device's ABI lacks come from.
#[derive(Debug, PartialEq)]
enum Evidence<'a> {
    /// That ARM ABI has them.
    Abi(&'a str),
    /// The app's code loads them.
    Code,
}

impl NativeLibs {
    /// Reads the libraries of `set` (with the installed splits it keeps), plus `other_abis`:
    /// those of ABI splits a bundle has but doesn't install (`crate::bundle::Bundle`).
    pub(crate) fn read(set: &ApkSet, other_abis: &[(String, Vec<String>)]) -> Result<NativeLibs> {
        let mut apks: Vec<PathBuf> = vec![set.base.clone()];
        apks.extend(set.splits.iter().map(|(_, apk)| apk.clone()));
        if set.keep_other_splits {
            let new: Vec<String> = (set.splits.iter())
                .map(|(name, _)| format!("{SPLIT_PREFIX}{name}.apk"))
                .collect();
            apks.extend(app_apks(&set.base)?.into_iter().skip(1).filter(|a| {
                !new.iter()
                    .any(|n| a.file_name().is_some_and(|f| f == n.as_str()))
            }));
        }
        let mut libs = NativeLibs {
            abis: BTreeMap::new(),
            loaded: None,
        };
        let mut abi_split = false;
        let mut dexes = Vec::new();
        for (i, apk) in apks.iter().enumerate() {
            let zip = crate::apk_set::zip(apk)?;
            for name in zip.file_names().flatten() {
                if let Some((abi, file)) = lib_entry(&name) {
                    abi_split |= i > 0 && abi == ABI;
                    libs.abis
                        .entry(abi.to_owned())
                        .or_default()
                        .insert(file.to_owned());
                }
            }
            let names = crate::translate::dex_names(&zip);
            if !names.is_empty() {
                dexes.push((apk, names));
            }
        }
        for (abi, files) in other_abis {
            libs.abis
                .entry(abi.clone())
                .or_default()
                .extend(files.iter().cloned());
        }
        if abi_split && !ARM_ABIS.contains(&ABI) && libs.arm().is_none() {
            let mut loaded = BTreeSet::new();
            for (apk, names) in dexes {
                let mut zip = crate::apk_set::zip(apk)?;
                for name in names {
                    let data = crate::apk_set::read_entry(&mut zip.by_name(&name)?)?;
                    let found = dex2class::dex::loaded_libraries(&data)
                        .map_err(|e| format!("{}: {name}: {e}", apk.display()))?;
                    loaded.extend(
                        (found.into_iter().map(|n| format!("lib{n}.so")))
                            .filter(|f| crate::ndk::shim::system_lib(f).is_none()),
                    );
                }
            }
            libs.loaded = Some(loaded);
        }
        Ok(libs)
    }

    /// The ARM ABI this device's libraries are compared with, and its libraries.
    fn arm(&self) -> Option<(&str, &BTreeSet<String>)> {
        (ARM_ABIS.iter()).find_map(|a| self.abis.get_key_value(*a).map(|(a, l)| (a.as_str(), l)))
    }

    /// The libraries this device's ABI lacks, and where they come from; none on an ARM
    /// device, without native code for this device's ABI, or when it has any of the
    /// libraries the code loads (see the module comment).
    fn missing(&self) -> Option<(Evidence<'_>, Vec<&str>)> {
        let ours = self.abis.get(ABI)?;
        if ARM_ABIS.contains(&ABI) {
            return None;
        }
        let (evidence, theirs) = match (self.arm(), &self.loaded) {
            (Some((abi, libs)), _) => (Evidence::Abi(abi), libs),
            (None, Some(loaded)) => (Evidence::Code, loaded),
            (None, None) => return None,
        };
        if evidence == Evidence::Code && theirs.intersection(ours).next().is_some() {
            return None;
        }
        let missing: Vec<&str> = theirs.difference(ours).map(String::as_str).collect();
        (!missing.is_empty()).then_some((evidence, missing))
    }

    /// Refuses native code for other ABIs only (see the module comment).
    pub(crate) fn check_matching(&self) -> Result<()> {
        // ARM-only native code runs through the arm64 bridge, when that is there.
        let bridged = || {
            self.abis.contains_key(crate::arm64_bridge::ABI)
                && crate::arm64_bridge::installed().is_some()
        };
        match self.abis.is_empty() || self.abis.contains_key(ABI) || bridged() {
            true => Ok(()),
            false => Err(no_matching_abis(&self.abis.keys().collect::<Vec<_>>()).into()),
        }
    }

    /// Refuses native code this device's ABI has incompletely (see the module comment).
    pub(crate) fn check_complete(&self) -> Result<()> {
        let Some((evidence, missing)) = self.missing() else {
            return Ok(());
        };
        let from = match evidence {
            Evidence::Abi(abi) => format!("the app has for {abi}"),
            Evidence::Code => "the app's code loads".to_owned(),
        };
        // A few names; `inspect` lists them all.
        let mut lacks = missing[..missing.len().min(LISTED)].join(", ");
        if missing.len() > LISTED {
            let _ = write!(lacks, " and {} more", missing.len() - LISTED);
        }
        Err(format!(
            "native code incomplete for this PC ({ABI}, this device's ABI): it lacks {lacks}, \
             which {from}; the app needs ARM translation, which Droiduin doesn't support yet"
        )
        .into())
    }

    /// `inspect`'s lines: `native-libs <abi> <file>...` per ABI, `native-loads <file>...`
    /// when the code was looked at, and `native-missing <file>...` (see
    /// [`NativeLibs::check_complete`]).
    pub(crate) fn describe(&self) -> String {
        let mut out = String::new();
        for (abi, files) in &self.abis {
            let _ = writeln!(out, "native-libs {abi} {}", join(files));
        }
        if let Some(loaded) = &self.loaded {
            let _ = writeln!(out, "native-loads {}", join(loaded));
        }
        if let Some((_, missing)) = self.missing() {
            let _ = writeln!(out, "native-missing {}", missing.join(" "));
        }
        out
    }
}

fn join(files: &BTreeSet<String>) -> String {
    files
        .iter()
        .map(String::as_str)
        .collect::<Vec<_>>()
        .join(" ")
}

/// The ABI and file name of `name` (an APK entry) when it is a native library:
/// `lib/<abi>/lib<name>.so`, as Android's `NativeLibrariesIterator` counts them.
pub(crate) fn lib_entry(name: &str) -> Option<(&str, &str)> {
    let (abi, file) = name.strip_prefix("lib/")?.split_once('/')?;
    (!abi.is_empty() && file.starts_with("lib") && file.ends_with(".so") && !file.contains('/'))
        .then_some((abi, file))
}

/// Why an app with native code for `abis` only is refused (Android's
/// `INSTALL_FAILED_NO_MATCHING_ABIS`, which a `PackageInstaller` session reports).
pub(crate) fn no_matching_abis(abis: &[impl AsRef<str>]) -> String {
    let abis: Vec<&str> = abis.iter().map(AsRef::as_ref).collect();
    format!(
        "native code for {} only, not {ABI} (this device's ABI): look for an {ABI} or \
         universal download",
        abis.join(", ")
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn libs(abis: &[(&str, &[&str])], loaded: Option<&[&str]>) -> NativeLibs {
        let set = |l: &[&str]| l.iter().map(|s| s.to_string()).collect();
        NativeLibs {
            abis: abis.iter().map(|(a, l)| (a.to_string(), set(l))).collect(),
            loaded: loaded.map(set),
        }
    }

    #[test]
    fn lib_entry_takes_libraries_only() {
        let names = [
            "lib/arm64-v8a/libmain.so",
            "lib/armeabi-v7a/libmain.so",
            "lib/x86/readme.txt",
            "lib/x86_64/notalib.so",
            "lib/mips/sub/libdeep.so",
            "lib/libtop.so",
            "assets/lib/x86/libasset.so",
        ];
        assert_eq!(
            names.into_iter().filter_map(lib_entry).collect::<Vec<_>>(),
            [("arm64-v8a", "libmain.so"), ("armeabi-v7a", "libmain.so")]
        );
    }

    #[test]
    fn no_matching_abis_names_them() {
        let l = libs(
            &[("arm64-v8a", &["liba.so"]), ("armeabi-v7a", &["liba.so"])],
            None,
        );
        assert_eq!(l.check_matching().is_ok(), ABI == "arm64-v8a");
        assert_eq!(
            no_matching_abis(&["arm64-v8a", "armeabi-v7a"]),
            format!(
                "native code for arm64-v8a, armeabi-v7a only, not {ABI} (this device's ABI): \
                 look for an {ABI} or universal download"
            )
        );
        assert!(libs(&[], None).check_matching().is_ok());
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn incomplete_is_the_set_difference_with_arm() {
        // arm64-v8a first, else armeabi-v7a.
        let l = libs(
            &[
                ("arm64-v8a", &["liba.so", "libb.so", "libc.so"]),
                ("armeabi-v7a", &["liba.so", "libz.so"]),
                ("x86_64", &["liba.so", "libextra.so"]),
            ],
            None,
        );
        assert_eq!(
            l.missing(),
            Some((Evidence::Abi("arm64-v8a"), vec!["libb.so", "libc.so"]))
        );
        let e = l.check_complete().unwrap_err().to_string();
        assert_eq!(
            e,
            "native code incomplete for this PC (x86_64, this device's ABI): it lacks \
             libb.so, libc.so, which the app has for arm64-v8a; the app needs ARM \
             translation, which Droiduin doesn't support yet"
        );
        let many = libs(
            &[
                (
                    "arm64-v8a",
                    &[
                        "lib1.so", "lib2.so", "lib3.so", "lib4.so", "lib5.so", "lib6.so",
                    ],
                ),
                ("x86_64", &["lib1.so"]),
            ],
            None,
        );
        let e = many.check_complete().unwrap_err().to_string();
        assert!(
            e.contains("it lacks lib2.so, lib3.so, lib4.so, lib5.so and 1 more, which"),
            "{e}"
        );
        let v7 = libs(
            &[("armeabi-v7a", &["liba.so"]), ("x86_64", &["libb.so"])],
            None,
        );
        assert_eq!(
            v7.missing(),
            Some((Evidence::Abi("armeabi-v7a"), vec!["liba.so"]))
        );
        // x86_64 with more than ARM, or the same: complete.
        let more = libs(
            &[
                ("arm64-v8a", &["liba.so"]),
                ("x86_64", &["liba.so", "libb.so"]),
            ],
            None,
        );
        assert!(more.check_complete().is_ok());
        // No x86_64 at all is the other refusal, not this one.
        assert!(
            libs(&[("arm64-v8a", &["liba.so"])], None)
                .check_complete()
                .is_ok()
        );
        // Other ABIs don't count.
        let x86 = libs(&[("x86", &["liba.so"]), ("x86_64", &[])], None);
        assert!(x86.check_complete().is_ok());
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn without_arm_libraries_the_code_decides() {
        let x = libs(
            &[("x86_64", &["libc++_shared.so"])],
            Some(&["libtwittermedia.so", "libcrashlytics.so"]),
        );
        assert_eq!(
            x.missing(),
            Some((
                Evidence::Code,
                vec!["libcrashlytics.so", "libtwittermedia.so"]
            ))
        );
        assert!(
            x.check_complete()
                .unwrap_err()
                .to_string()
                .contains("which the app's code loads")
        );
        assert_eq!(
            x.describe(),
            "native-libs x86_64 libc++_shared.so\n\
             native-loads libcrashlytics.so libtwittermedia.so\n\
             native-missing libcrashlytics.so libtwittermedia.so\n"
        );
        // Any of them there: an optional library missing (Instagram's, Viber's) is no
        // evidence.
        let optional = libs(
            &[("x86_64", &["liba.so", "libb.so"])],
            Some(&["liba.so", "liboptional.so"]),
        );
        assert!(optional.check_complete().is_ok());
        assert!(!optional.describe().contains("native-missing"));
    }
}
