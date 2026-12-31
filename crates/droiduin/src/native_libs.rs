//! The native libraries an app's APKs carry per ABI (`lib/<abi>/lib<name>.so`), and whether
//! those for this device's ABI ([`crate::device::ABI`]) are there and complete.
//!
//! - **No matching ABI**: native libraries, none for this device's ABI. Android refuses the
//!   app (`INSTALL_FAILED_NO_MATCHING_ABIS`, `NativeLibraryHelper.findSupportedAbi` over the
//!   base and its splits), and so does every install, unless ARM translation is on
//!   (`crate::arm64_bridge`) and the code is `arm64-v8a`'s: it then runs through the bridge.
//! - **Incomplete**: this device's ABI has fewer libraries than the app's ARM code. Apps are
//!   built for ARM first; on an x86_64 PC, an app whose ARM ABI (`arm64-v8a`, else
//!   `armeabi-v7a`) has a library its `x86_64` dir lacks would fail loading it
//!   (`UnsatisfiedLinkError`) when it gets there. Which library the code loads, and when, is
//!   not knowable statically, so the rule is the plain set difference: any library missing
//!   refuses the install. The user may install it anyway (`install --allow-missing-native`).
//!   With ARM translation on, the missing `arm64-v8a` libraries are installed too and run
//!   through the bridge, beside the x86_64 ones ([`plan`]).
//!   An app store passes only the splits for this device: with an ABI split for ours and no
//!   ARM libraries to compare, the evidence is the code itself, the libraries it loads by a
//!   constant name (`System.loadLibrary("twittermedia")`,
//!   [`dex2class::dex::loaded_libraries`]), less the system's
//!   ([`crate::ndk::shim::system_lib`]). That is weaker evidence: apps call `loadLibrary` for
//!   optional libraries they ship for no ABI (Instagram, Threads and Viber from Play each
//!   lack one such, and run). So it refuses only when our ABI has none of the libraries the
//!   code loads: its split holds a shared runtime at most. (X from Play: its x86_64 split
//!   holds `libc++_shared.so` only, while its code loads `libtwittermedia.so`,
//!   `libcrashlytics.so` and others built for ARM only.) Translation can't help then: the ARM
//!   libraries are not there. Play picks one ABI split per device, the first ABI of the
//!   device's list the app has any split for (bundletool's `AbiMatcher`), and Android installs
//!   it without a look at what it holds (`findSupportedAbi` takes the first ABI with a
//!   library dir), so an x86 device with a native bridge gets the incomplete x86_64 split and
//!   the app crashes there. The refusal says what does help: the app's ARM build, which a
//!   store delivers to an ARM device profile, or an `arm64-v8a` or universal file. Neither
//!   check applies on an ARM device.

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
    /// The APKs read.
    apks: Vec<PathBuf>,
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
            apks: Vec::new(),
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
        libs.apks = apks;
        Ok(libs)
    }

    /// The protection libraries among those of every ABI (`prefix::protection`).
    pub(crate) fn protection(&self) -> Vec<&'static str> {
        prefix::protection::detect(self.abis.values().flatten().map(String::as_str))
    }

    /// Whether the arm64 libraries cover this device's: what an app needs to run as on a phone
    /// profile's arm64 (`crate::install::extract_native_libs`).
    pub(crate) fn arm64_covers_ours(&self) -> bool {
        let arm_abi = crate::arm64_bridge::ABI;
        let arm = self.abis.get(arm_abi);
        ABI != arm_abi
            && (self.abis.get(ABI)).is_none_or(|ours| arm.is_some_and(|a| ours.is_subset(a)))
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

    /// Refuses native code for other ABIs only (see the module comment); `bridge`: ARM
    /// translation is usable (`crate::arm64_bridge::installed`).
    pub(crate) fn check_matching(&self, bridge: bool) -> Result<()> {
        let bridged = bridge && self.abis.contains_key(crate::arm64_bridge::ABI);
        match self.abis.is_empty() || self.abis.contains_key(ABI) || bridged {
            true => Ok(()),
            false => Err(no_matching_abis(&self.abis.keys().collect::<Vec<_>>()).into()),
        }
    }

    /// Refuses native code this device's ABI has incompletely (see the module comment),
    /// unless ARM translation is usable (`bridge`) and the app has the rest for `arm64-v8a`.
    pub(crate) fn check_complete(&self, bridge: bool) -> Result<()> {
        let Some((evidence, missing)) = self.missing() else {
            return Ok(());
        };
        // A few names; `inspect` lists them all.
        let mut lacks = missing[..missing.len().min(LISTED)].join(", ");
        if missing.len() > LISTED {
            let _ = write!(lacks, " and {} more", missing.len() - LISTED);
        }
        let (from, needs) = match evidence {
            Evidence::Abi(abi) if abi == crate::arm64_bridge::ABI => {
                if bridge {
                    // Before anything is installed: whether the two sets can be used.
                    let arm = &self.abis[abi];
                    return plan(&self.abis[ABI], arm, &mut |abi, file| {
                        read_library(&self.apks, abi, file)
                    })
                    .map(|_| ());
                }
                (format!("the app has for {abi}"), TURN_ON)
            }
            Evidence::Abi(abi) => (
                format!("the app has for {abi}"),
                "the app needs translation of 32-bit ARM code, which Droiduin doesn't support",
            ),
            Evidence::Code => ("the app's code loads".to_owned(), ARM_BUILD),
        };
        Err(format!(
            "native code incomplete for this PC ({ABI}, this device's ABI): it lacks {lacks}, \
             which {from}; {needs}"
        )
        .into())
    }

    /// What an install with ARM translation usable or not (`bridge`) runs the app's native
    /// code as: `None` without native code, else the [`Plan`] that
    /// `crate::install::extract_native_libs` takes; an error when the install is refused
    /// ([`NativeLibs::check_matching`], [`NativeLibs::check_complete`]).
    pub(crate) fn plan(&self, bridge: bool) -> Result<Option<Plan>> {
        self.check_matching(bridge)?;
        self.check_complete(bridge)?;
        if self.abis.is_empty() {
            return Ok(None);
        }
        let arm_abi = crate::arm64_bridge::ABI;
        let none = BTreeSet::new();
        let ours = self.abis.get(ABI).unwrap_or(&none);
        match self.abis.get(arm_abi) {
            // As the install: the arm64 libraries count only when ours lack some.
            Some(arm) if bridge && ABI != arm_abi && !arm.is_subset(ours) => {
                plan(ours, arm, &mut |abi, file| {
                    read_library(&self.apks, abi, file)
                })
                .map(Some)
            }
            _ => Ok(Some(Plan::Native)),
        }
    }

    /// `inspect`'s lines: `native-libs <abi> <file>...` per ABI, `native-loads <file>...`
    /// when the code was looked at, and `native-missing <file>...` (see
    /// [`NativeLibs::check_complete`], which `bridge` is for).
    pub(crate) fn describe(&self, bridge: bool) -> String {
        let mut out = String::new();
        for (abi, files) in &self.abis {
            let _ = writeln!(out, "native-libs {abi} {}", join(files));
        }
        if let Some(loaded) = &self.loaded {
            let _ = writeln!(out, "native-loads {}", join(loaded));
        }
        if let Some((_, missing)) = self.missing()
            && self.check_complete(bridge).is_err()
        {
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

/// What an app with `arm64-v8a` code needs while ARM translation is not usable.
const TURN_ON: &str = "the app needs ARM translation: turn it on in the Hub (Advanced → \
    Experimental → ARM translation), then install again";

/// What an app needs whose x86_64 files are incomplete and whose ARM libraries were not given
/// (a store's x86_64 split: see the module comment).
const ARM_BUILD: &str = "this x86_64 build of the app is incomplete, so install its ARM \
    (arm64-v8a) build with ARM translation on (Hub: Advanced → Experimental): an arm64-v8a \
    or universal file, or from a store set to an ARM-only device profile";

/// Why an app with native code for `abis` only is refused (Android's
/// `INSTALL_FAILED_NO_MATCHING_ABIS`, which a `PackageInstaller` session reports).
pub(crate) fn no_matching_abis(abis: &[impl AsRef<str>]) -> String {
    let abis: Vec<&str> = abis.iter().map(AsRef::as_ref).collect();
    let arm = match abis.contains(&crate::arm64_bridge::ABI) && !ARM_ABIS.contains(&ABI) {
        true => ", or turn on ARM translation in the Hub (Advanced → Experimental)",
        false => "",
    };
    format!(
        "native code for {} only, not {ABI} (this device's ABI): look for an {ABI} or \
         universal download{arm}",
        abis.join(", ")
    )
}

/// What [`plan`] reads of library `file` of `abi` in `apks` (the last that has it, which is
/// the one installed).
pub(crate) fn read_library(apks: &[PathBuf], abi: &str, file: &str) -> Result<Needs> {
    let name = format!("lib/{abi}/{file}");
    for apk in apks.iter().rev() {
        let mut zip = crate::apk_set::zip(apk)?;
        let Ok(mut entry) = zip.by_name(&name) else {
            continue;
        };
        let data = crate::apk_set::read_entry(&mut entry)?;
        return Ok(crate::arm64_bridge::library(&data)
            .ok_or_else(|| format!("{name}: not a 64-bit ELF library"))?);
    }
    Err(format!("{name}: in no APK").into())
}

/// What [`plan`] reads of a library: the libraries it needs, and whether Java binds to it.
type Needs = (Vec<String>, bool);

/// How an install lays out an app's native libraries when ARM translation is usable.
#[derive(Debug, PartialEq)]
pub(crate) enum Plan {
    /// This device's libraries alone: they are complete.
    Native,
    /// The `arm64-v8a` libraries alone, all through the bridge.
    Bridged,
    /// This device's libraries, and these `arm64-v8a` ones through the bridge: those the
    /// device's set lacks and what they need.
    Hybrid(BTreeSet<String>),
}

/// Chooses the [`Plan`] for an app with the libraries `ours` for this device's ABI and `arm`
/// for `arm64-v8a` (file names). `read` gives what a library needs (`DT_NEEDED`) and whether
/// Java binds to it (`crate::arm64_bridge::library`), by ABI and file name.
///
/// This device's libraries are preferred whenever they are complete. Else the `arm64-v8a`
/// ones the set lacks are added with the `arm64-v8a` libraries they need (each side links
/// within its own ABI: every app has `libc++_shared.so` for both). That works only while the
/// two sides are apart: no library may need one the app has for the other ABI only, and none
/// that Java binds to may be loaded for both (its natives and state would be two). When they
/// are not apart, the whole `arm64-v8a` set runs through the bridge if it has every library,
/// as an x86 Android with a native bridge runs an ARM app; else the install is refused.
pub(crate) fn plan(
    ours: &BTreeSet<String>,
    arm: &BTreeSet<String>,
    read: &mut dyn FnMut(&str, &str) -> Result<Needs>,
) -> Result<Plan> {
    let arm_abi = crate::arm64_bridge::ABI;
    if arm.is_subset(ours) {
        return Ok(Plan::Native);
    }
    if ours.is_empty() {
        return Ok(Plan::Bridged);
    }
    let mut conflict = None;
    let mut taken: BTreeSet<String> = arm.difference(ours).cloned().collect();
    let mut queue: Vec<String> = taken.iter().cloned().collect();
    while let Some(file) = queue.pop() {
        let (needed, jni) = read(arm_abi, &file)?;
        if jni && ours.contains(&file) {
            conflict = Some(format!(
                "{file} would be loaded for both {ABI} and {arm_abi}"
            ));
        }
        for n in needed {
            if arm.contains(&n) {
                if taken.insert(n.clone()) {
                    queue.push(n);
                }
            } else if ours.contains(&n) {
                conflict = Some(format!(
                    "{file} ({arm_abi}) needs {n}, which the app has for {ABI} only"
                ));
            }
        }
    }
    for file in ours {
        for n in read(ABI, file)?.0 {
            if !ours.contains(&n) && arm.contains(&n) {
                conflict = Some(format!(
                    "{file} ({ABI}) needs {n}, which the app has for {arm_abi} only"
                ));
            }
        }
    }
    match conflict {
        None => Ok(Plan::Hybrid(taken)),
        Some(_) if ours.is_subset(arm) => Ok(Plan::Bridged),
        Some(why) => Err(format!(
            "native code is neither complete for {ABI} nor for {arm_abi}, and can't be split \
             between them: {why}"
        )
        .into()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn libs(abis: &[(&str, &[&str])], loaded: Option<&[&str]>) -> NativeLibs {
        let set = |l: &[&str]| l.iter().map(|s| s.to_string()).collect();
        NativeLibs {
            abis: abis.iter().map(|(a, l)| (a.to_string(), set(l))).collect(),
            loaded: loaded.map(set),
            apks: Vec::new(),
        }
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn arm64_covers_ours_needs_every_library() {
        let covers = |abis: &[(&str, &[&str])]| libs(abis, None).arm64_covers_ours();
        let (x86, arm) = ("x86_64", "arm64-v8a");
        assert!(covers(&[]));
        assert!(covers(&[(arm, &["liba.so"])]));
        assert!(covers(&[
            (x86, &["liba.so"]),
            (arm, &["liba.so", "libb.so"])
        ]));
        assert!(!covers(&[(x86, &["liba.so"])]));
        assert!(!covers(&[
            (x86, &["liba.so", "libb.so"]),
            (arm, &["liba.so"])
        ]));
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
        assert_eq!(l.check_matching(false).is_ok(), ABI == "arm64-v8a");
        assert!(l.check_matching(true).is_ok());
        assert_eq!(
            no_matching_abis(&["armeabi-v7a"]),
            format!(
                "native code for armeabi-v7a only, not {ABI} (this device's ABI): look for an \
                 {ABI} or universal download"
            )
        );
        // 32-bit ARM code is not translated.
        let v7 = libs(&[("armeabi-v7a", &["liba.so"])], None);
        assert_eq!(v7.check_matching(true).is_ok(), ABI == "armeabi-v7a");
        assert!(libs(&[], None).check_matching(false).is_ok());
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
        let e = l.check_complete(false).unwrap_err().to_string();
        assert_eq!(
            e,
            "native code incomplete for this PC (x86_64, this device's ABI): it lacks \
             libb.so, libc.so, which the app has for arm64-v8a; the app needs ARM \
             translation: turn it on in the Hub (Advanced → Experimental → ARM \
             translation), then install again"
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
        let e = many.check_complete(false).unwrap_err().to_string();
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
        assert!(
            v7.check_complete(true).is_err(),
            "32-bit ARM is not translated"
        );
        // x86_64 with more than ARM, or the same: complete.
        let more = libs(
            &[
                ("arm64-v8a", &["liba.so"]),
                ("x86_64", &["liba.so", "libb.so"]),
            ],
            None,
        );
        assert!(more.check_complete(false).is_ok());
        // No x86_64 at all is the other refusal, not this one.
        assert!(
            libs(&[("arm64-v8a", &["liba.so"])], None)
                .check_complete(false)
                .is_ok()
        );
        // Other ABIs don't count.
        let x86 = libs(&[("x86", &["liba.so"]), ("x86_64", &[])], None);
        assert!(x86.check_complete(false).is_ok());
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
        // ARM translation or not: the ARM libraries are not there to translate.
        for bridge in [false, true] {
            let e = x.check_complete(bridge).unwrap_err().to_string();
            assert!(
                e.contains("which the app's code loads; this x86_64 build of the app is")
                    && e.contains("install its ARM (arm64-v8a) build"),
                "{e}"
            );
        }
        assert_eq!(
            x.describe(false),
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
        assert!(optional.check_complete(false).is_ok());
        assert!(!optional.describe(false).contains("native-missing"));
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn the_install_plan_follows_the_refusals() {
        let (x, a) = ("x86_64", "arm64-v8a");
        let plan_of = |l: &NativeLibs, bridge| l.plan(bridge).map_err(|e| e.to_string());
        assert_eq!(plan_of(&libs(&[], None), false), Ok(None));
        let native = libs(&[(x, &["liba.so"]), (a, &["liba.so"])], None);
        assert_eq!(plan_of(&native, true), Ok(Some(Plan::Native)));
        // ARM only: translated, or refused while translation is off.
        let arm = libs(&[(a, &["liba.so"])], None);
        assert_eq!(plan_of(&arm, true), Ok(Some(Plan::Bridged)));
        assert!(plan_of(&arm, false).is_err());
        // 32-bit ARM only: refused either way.
        let v7 = libs(&[("armeabi-v7a", &["liba.so"])], None);
        assert!(plan_of(&v7, true).is_err() && plan_of(&v7, false).is_err());
        // Other ABIs beside ours don't count.
        let x86 = libs(&[("x86", &["liba.so", "libb.so"]), (x, &["liba.so"])], None);
        assert_eq!(plan_of(&x86, false), Ok(Some(Plan::Native)));
    }

    /// [`plan`] over libraries given as (ABI, file, needed, jni).
    #[cfg(target_arch = "x86_64")]
    fn planned(libs: &[(&str, &str, &[&str], bool)]) -> Result<Plan> {
        let of = |abi: &str| -> BTreeSet<String> {
            (libs.iter().filter(|l| l.0 == abi))
                .map(|l| l.1.to_owned())
                .collect()
        };
        plan(&of("x86_64"), &of("arm64-v8a"), &mut |abi, file| {
            let l = libs.iter().find(|l| l.0 == abi && l.1 == file).unwrap();
            Ok((l.2.iter().map(|n| (*n).to_owned()).collect(), l.3))
        })
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn plans_prefer_x86_64_then_fill_in_arm64() {
        let (x, a) = ("x86_64", "arm64-v8a");
        let set = |names: &[&str]| names.iter().map(|n| (*n).to_owned()).collect();
        // Complete for x86_64 (more than ARM has, even): native.
        let native = [(x, "liba.so", &[][..], true), (a, "liba.so", &[], true)];
        assert_eq!(planned(&native).unwrap(), Plan::Native);
        assert_eq!(planned(&native[..1]).unwrap(), Plan::Native);
        // ARM only: all through the bridge.
        assert_eq!(planned(&native[1..]).unwrap(), Plan::Bridged);
        // libyoga for arm64 only: it comes with the arm64 runtime it needs, while x86_64
        // keeps its own; libc.so is the system's.
        let hybrid = [
            (x, "libmain.so", &["libc++_shared.so", "libc.so"][..], true),
            (x, "libc++_shared.so", &[], false),
            (a, "libmain.so", &["libc++_shared.so"], true),
            (a, "libc++_shared.so", &[], false),
            (a, "libyoga.so", &["libc++_shared.so", "libc.so"], true),
        ];
        assert_eq!(
            planned(&hybrid).unwrap(),
            Plan::Hybrid(set(&["libc++_shared.so", "libyoga.so"]))
        );
        // An x86_64 library needing one that is ARM's only can't link: the whole arm64 set,
        // which is complete.
        let mut cross = hybrid.to_vec();
        cross[0].2 = &["libyoga.so"];
        assert_eq!(planned(&cross).unwrap(), Plan::Bridged);
        // A library Java binds to, needed by the ARM side too, would be loaded twice.
        let mut twice = hybrid.to_vec();
        twice[4].2 = &["libmain.so"];
        assert_eq!(planned(&twice).unwrap(), Plan::Bridged);
        // Neither set complete: refused, saying why.
        cross.push((x, "libx86only.so", &[], false));
        let e = planned(&cross).unwrap_err().to_string();
        assert_eq!(
            e,
            "native code is neither complete for x86_64 nor for arm64-v8a, and can't be \
             split between them: libmain.so (x86_64) needs libyoga.so, which the app has for \
             arm64-v8a only"
        );
        // An ARM library needing one that is x86_64's only.
        let needs_x86 = [
            (x, "libx.so", &[][..], false),
            (a, "liby.so", &["libx.so"], false),
        ];
        assert!(planned(&needs_x86).is_err());
    }
}
