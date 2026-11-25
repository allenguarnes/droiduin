//! The device identity this app process presents (`settings::Identity`): Droiduin's own,
//! or the phone profile chosen for the app in the hub. `run` resolves it once, after the
//! settings load and before the framework starts, so `android.os.Build`'s static fields
//! and every system property read agree for the whole run; `live_settings` stops the app
//! when the choice changes.
//!
//! [`property`] answers system property reads from Java (`android.os.SystemProperties`,
//! from which `Build` takes its fields) and from native code (`__system_property_get`):
//! the profile's value, else Droiduin's own ([`BASE`]). Partition variants
//! (`ro.product.vendor.model`, `ro.system.build.fingerprint`, ...) read as the plain
//! property, as they agree on a real phone.

use std::sync::OnceLock;

use settings::{Identity, Profile};

/// The Android ABI apps' native code must be built for: the host's (`lib/<ABI>/` in an APK).
#[cfg(target_arch = "x86_64")]
pub(crate) const ABI: &str = "x86_64";
#[cfg(target_arch = "aarch64")]
pub(crate) const ABI: &str = "arm64-v8a";
#[cfg(not(any(target_arch = "x86_64", target_arch = "aarch64")))]
compile_error!("no Android ABI for this target architecture");

static PROFILE: OnceLock<Option<&'static Profile>> = OnceLock::new();

/// Droiduin's own properties (`PROP_VALUE_MAX` is 92); a profile overrides the identity
/// ones, never the release, SDK or ABIs.
const BASE: &[(&str, &str)] = &[
    ("ro.build.version.sdk", "35"),
    ("ro.build.version.release", "15"),
    ("ro.build.version.release_or_codename", "15"),
    ("ro.build.version.codename", "REL"),
    ("ro.build.version.incremental", "0"),
    ("ro.build.version.security_patch", "2026-11-01"),
    ("ro.build.version.base_os", ""),
    ("ro.build.id", "AP4A"),
    ("ro.build.display.id", "droiduin"),
    (
        "ro.build.fingerprint",
        "droiduin/droiduin/droiduin:15/AP4A/0:user/release-keys",
    ),
    ("ro.build.type", "user"),
    ("ro.build.tags", "release-keys"),
    ("ro.build.user", "droiduin"),
    ("ro.build.host", "localhost"),
    ("ro.product.brand", "droiduin"),
    ("ro.product.manufacturer", "Droiduin"),
    ("ro.product.model", "Droiduin"),
    ("ro.product.device", "droiduin"),
    ("ro.product.name", "droiduin"),
    ("ro.product.board", "droiduin"),
    ("ro.hardware", "droiduin"),
    ("ro.bootloader", "unknown"),
    ("ro.soc.manufacturer", "unknown"),
    ("ro.soc.model", "unknown"),
    ("ro.product.cpu.abi", ABI),
    ("ro.product.cpu.abilist", ABI),
    ("ro.product.cpu.abilist64", ABI),
    ("ro.debuggable", "0"),
];

/// Partitions whose `ro.product.<p>.*` and `ro.<p>.build.*` copies mirror the plain ones.
const PARTITIONS: &[&str] = &[
    "system",
    "vendor",
    "odm",
    "product",
    "system_ext",
    "bootimage",
];

/// Fixes the identity for this process; later calls keep the first.
pub(crate) fn init(identity: Identity) {
    let _ = PROFILE.set(identity.profile());
    if let Some(p) = identity.profile() {
        eprintln!("I/droiduin: device identity: {} ({})", p.name, p.id);
    }
}

/// The value of system property `name`; `None` when it is not set.
pub(crate) fn property(name: &str) -> Option<&'static str> {
    let name = plain(name).unwrap_or(name);
    let profile = PROFILE.get().copied().flatten();
    profile
        .and_then(|p| p.property(name))
        .or_else(|| BASE.iter().find(|(k, _)| *k == name).map(|&(_, v)| v))
}

/// `ro.product.vendor.model` → `ro.product.model`, `ro.vendor.build.id` → `ro.build.id`.
fn plain(name: &str) -> Option<&str> {
    PARTITIONS.iter().find_map(|p| {
        if let Some(rest) = name
            .strip_prefix("ro.product.")
            .and_then(|r| r.strip_prefix(p))
            .and_then(|r| r.strip_prefix('.'))
        {
            return BASE
                .iter()
                .map(|(k, _)| *k)
                .find(|k| k.strip_prefix("ro.product.") == Some(rest));
        }
        let rest = name
            .strip_prefix("ro.")?
            .strip_prefix(p)?
            .strip_prefix(".build.")?;
        BASE.iter()
            .map(|(k, _)| *k)
            .find(|k| k.strip_prefix("ro.build.") == Some(rest))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base_answers_and_partitions_mirror() {
        assert_eq!(property("ro.build.version.sdk"), Some("35"));
        assert_eq!(
            property("ro.product.vendor.model"),
            property("ro.product.model")
        );
        assert_eq!(
            property("ro.system.build.fingerprint"),
            property("ro.build.fingerprint")
        );
        assert_eq!(property("ro.product.vendor.nope"), None);
        assert_eq!(property("nope"), None);
        for (k, v) in BASE {
            assert!(v.len() < 92, "{k}");
        }
    }
}
