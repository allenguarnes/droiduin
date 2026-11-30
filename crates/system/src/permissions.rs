//! Install-time permissions: whether a third-party app holds a permission it requests that
//! is no runtime one (those are the user's answers per group, `settings::Group`). The app's
//! own checks (`droiduin.app.Permissions`, through the launcher's natives) and the broker's
//! (`checkPermission` for another app's uid, the permissions guarding components and
//! broadcasts) both decide here, so every process gives the same answer.
//!
//! What a permission grants depends on its definer: the platform (framework-res's
//! `<permission>` elements, [`Platform`]), which wins over any app's redefinition, else the
//! installed app defining it (its component index): the app whose component it guards, when
//! that one defines it, else the first registration ([`registration_rank`]). As AOSP
//! `PermissionManagerServiceImpl.restorePermissionState` and
//! `shouldGrantPermissionBySignature` for an app that is neither the platform's nor
//! preinstalled: normal (and dangerous app-defined) permissions are granted; signature ones
//! only when the app is signed by the definer's key, which no app shares with the platform;
//! the platform's internal ones never; pre23 signature ones also to apps targeting API 22 or
//! lower. A permission nobody defines is not granted.
//! Spec: AOSP `services/core/java/com/android/server/pm/permission/
//! PermissionManagerServiceImpl.java` @ android-15.0.0_r36.

use std::{collections::HashMap, fs, io::Read as _, path::Path};

use apk::{Event, Typed, XmlParser};

/// `PermissionInfo.PROTECTION_MASK_BASE` and the values and flags the rule reads.
const PROTECTION_MASK_BASE: u32 = 0xf;
const PROTECTION_SIGNATURE: u32 = 2;
const PROTECTION_SIGNATURE_OR_SYSTEM: u32 = 3;
const PROTECTION_INTERNAL: u32 = 4;
const PROTECTION_FLAG_PRE23: u32 = 0x80;
/// `Build.VERSION_CODES.M`, where runtime permissions began.
const M: u32 = 23;

const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";
const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_PROTECTION_LEVEL: u32 = 0x0101_0009;

/// The platform's permissions and their `android:protectionLevel`s.
#[derive(Debug, Default)]
pub struct Platform(HashMap<String, u32>);

impl Platform {
    /// Those of framework-res's binary manifest `axml`.
    pub fn from_manifest(axml: &[u8]) -> Result<Platform, apk::Error> {
        let mut p = XmlParser::new(axml)?;
        let mut levels = HashMap::new();
        loop {
            match p.next()? {
                Event::EndDocument => return Ok(Platform(levels)),
                Event::StartTag
                    if p.depth() == 2 && p.name()?.is_some_and(|n| n == "permission") =>
                {
                    let name = match attr(&p, ATTR_NAME, "name")? {
                        Some(i) => p.attribute(i).and_then(|a| match a.raw_value() {
                            Ok(Some(s)) => Some(s.to_string()),
                            _ => match a.value.typed() {
                                Typed::String(s) => p.strings().get(s).ok().map(|s| s.to_string()),
                                _ => None,
                            },
                        }),
                        None => None,
                    };
                    let level = match attr(&p, ATTR_PROTECTION_LEVEL, "protectionLevel")? {
                        Some(i) => match p.attribute(i).map(|a| a.value.typed()) {
                            Some(Typed::IntHex(v)) => v,
                            Some(Typed::IntDec(v)) => v as u32,
                            _ => 0,
                        },
                        None => 0,
                    };
                    if let Some(name) = name {
                        levels.insert(name, level);
                    }
                }
                _ => {}
            }
        }
    }

    /// Those of `framework-res.apk` in `framework`; none (with a warning) when it can't be
    /// read.
    pub fn read(framework: &Path) -> Platform {
        let apk = framework.join("framework-res.apk");
        let read = || -> Result<Platform, Box<dyn std::error::Error>> {
            let mut zip = zip::ZipArchive::new(fs::File::open(&apk)?)?;
            let mut entry = zip.by_name("AndroidManifest.xml")?;
            let mut axml = Vec::with_capacity(entry.size() as usize);
            entry.read_to_end(&mut axml)?;
            Ok(Platform::from_manifest(&axml)?)
        };
        read().unwrap_or_else(|e| {
            eprintln!(
                "W/droiduin: {}: the platform's permissions: {e}",
                apk.display()
            );
            Platform::default()
        })
    }
}

impl FromIterator<(String, u32)> for Platform {
    fn from_iter<I: IntoIterator<Item = (String, u32)>>(iter: I) -> Platform {
        Platform(iter.into_iter().collect())
    }
}

/// Attribute `android:<name>` of the current tag, by resource id, else by name.
fn attr(p: &XmlParser, id: u32, name: &str) -> Result<Option<usize>, apk::Error> {
    match p.find_attribute_by_id(id) {
        Some(i) => Ok(Some(i)),
        None => p.find_attribute(Some(ANDROID_NS), name),
    }
}

/// Whether a third-party app targeting `target_sdk` that requests install-time
/// `permission` holds it. `app_defined` gives, when the platform doesn't define it, the
/// protection level an installed app defines it with and whether the requester is signed
/// by that app's key (an app's own permissions: always). Without the platform's table (no
/// framework-res), platform-looking names are granted, as before it was read.
pub fn holds(
    platform: &Platform,
    permission: &str,
    target_sdk: u32,
    app_defined: impl FnOnce() -> Option<(u32, bool)>,
) -> bool {
    if let Some(&level) = platform.0.get(permission) {
        return match level & PROTECTION_MASK_BASE {
            PROTECTION_SIGNATURE | PROTECTION_SIGNATURE_OR_SYSTEM | PROTECTION_INTERNAL => {
                pre23(level, target_sdk)
            }
            _ => true,
        };
    }
    match app_defined() {
        Some((level, same_signers)) => match level & PROTECTION_MASK_BASE {
            PROTECTION_SIGNATURE | PROTECTION_SIGNATURE_OR_SYSTEM => {
                same_signers || pre23(level, target_sdk)
            }
            // ponytail: app-defined dangerous permissions are held once requested: there is
            // no runtime grant for them yet.
            _ => true,
        },
        None => platform.0.is_empty() && permission.starts_with("android."),
    }
}

/// A pre23 permission, granted to apps that predate runtime permissions.
fn pre23(level: u32, target_sdk: u32) -> bool {
    level & PROTECTION_FLAG_PRE23 != 0 && target_sdk < M
}

/// Where installed packages register one name (a permission, an account type, a provider
/// authority), the order their registrations take effect in, first wins (sort by this key):
/// the system packages first, microG's packages the hub installed and the preinstalled ones, as
/// Android's system image wins over any app (`prefix::microg`, `prefix::preinstalled`), then by
/// uid, which a package keeps from its first install, so the
/// first installed wins (AOSP keeps the first registration) and an update doesn't hand the
/// name to an app installed meanwhile. Never by package name: an app could pick its name to
/// come first.
pub fn registration_rank(package: &str, installer: Option<&str>, uid: u32) -> (bool, u32) {
    let microg =
        prefix::microg::is_reserved(package) && installer == Some(prefix::microg::INSTALLER);
    (
        !microg && !prefix::preinstalled::is(package, installer),
        uid,
    )
}

/// The signer certificate lines (`signer <hex DER>`) of the package installed in
/// `app_dir`, sorted: equal non-empty sets mean the same signing key.
pub fn signers(app_dir: &Path) -> Vec<String> {
    let mut out: Vec<String> = fs::read_to_string(app_dir.join("signatures"))
        .unwrap_or_default()
        .lines()
        .filter(|l| l.starts_with("signer "))
        .map(str::to_owned)
        .collect();
    out.sort();
    out
}

/// Whether two packages' [`signers`] are the same key (an unsigned package matches none).
pub fn same_signers(a: &[String], b: &[String]) -> bool {
    !a.is_empty() && a == b
}

#[cfg(test)]
mod tests {
    use super::*;

    const SIG: u32 = PROTECTION_SIGNATURE;

    #[test]
    fn platform_permissions() {
        let platform: Platform = [
            ("android.permission.INTERNET".into(), 0),
            ("android.permission.INSTALL_PACKAGES".into(), SIG),
            ("android.permission.MANAGE_X".into(), PROTECTION_INTERNAL),
            (
                "android.permission.WRITE_SETTINGS".into(),
                SIG | PROTECTION_FLAG_PRE23,
            ),
        ]
        .into_iter()
        .collect();
        let redefined = || Some((0, true));
        assert!(holds(&platform, "android.permission.INTERNET", 35, || None));
        assert!(!holds(
            &platform,
            "android.permission.INSTALL_PACKAGES",
            35,
            redefined
        ));
        assert!(!holds(
            &platform,
            "android.permission.INSTALL_PACKAGES",
            22,
            || None
        ));
        assert!(!holds(&platform, "android.permission.MANAGE_X", 35, || {
            None
        }));
        assert!(!holds(
            &platform,
            "android.permission.WRITE_SETTINGS",
            23,
            || None
        ));
        assert!(holds(
            &platform,
            "android.permission.WRITE_SETTINGS",
            22,
            || None
        ));
        assert!(!holds(
            &platform,
            "android.permission.UNDEFINED",
            35,
            || None
        ));
    }

    #[test]
    fn app_permissions() {
        let platform: Platform = [("android.permission.INTERNET".into(), 0)]
            .into_iter()
            .collect();
        assert!(holds(&platform, "d.NORMAL", 35, || Some((0, false))));
        assert!(holds(&platform, "d.SIG", 35, || Some((SIG, true))));
        assert!(!holds(&platform, "d.SIG", 35, || Some((SIG, false))));
        assert!(holds(&platform, "d.SIG23", 22, || Some((
            SIG | PROTECTION_FLAG_PRE23,
            false
        ))));
        assert!(!holds(&platform, "undefined.Y", 35, || None));
    }

    #[test]
    fn without_the_platform_table() {
        let none = Platform::default();
        assert!(holds(&none, "android.permission.X", 35, || None));
        assert!(!holds(&none, "undefined.Y", 35, || None));
    }

    #[test]
    fn registrations_go_by_first_install_with_system_packages_first() {
        let gms = prefix::microg::PACKAGES[0];
        const CALENDAR: &str = prefix::preinstalled::PACKAGES[0].0;
        let mut all = [
            ("a.squatter", None, 10_005),
            ("z.first", None, 10_001),
            (gms, Some(prefix::microg::INSTALLER), 10_009),
            // microG's name from anywhere else is no system package.
            (gms, Some("a.store"), 10_000),
            (CALENDAR, Some(prefix::preinstalled::INSTALLER), 10_010),
            (CALENDAR, Some("a.store"), 10_002),
        ];
        all.sort_by_key(|&(p, i, uid)| registration_rank(p, i, uid));
        let order: Vec<u32> = all.iter().map(|p| p.2).collect();
        assert_eq!(order, [10_009, 10_010, 10_000, 10_001, 10_002, 10_005]);
    }

    #[test]
    fn signer_sets() {
        let k1 = vec!["signer k1".to_string()];
        assert!(same_signers(&k1, &k1.clone()));
        assert!(!same_signers(&k1, &["signer k2".to_string()]));
        assert!(!same_signers(&[], &[]));
    }
}
