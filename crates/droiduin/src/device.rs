//! The device identity this app process presents (`settings::Identity`): Droiduin's own,
//! or the phone profile chosen for the app in the hub. `run` resolves it once, after the
//! settings load and before the framework starts, so `android.os.Build`'s static fields
//! and every system property read agree for the whole run; `live_settings` stops the app
//! when the choice changes.
//!
//! [`property`] answers system property reads from Java (`android.os.SystemProperties`,
//! from which `Build` takes its fields) and from native code (`__system_property_get`):
//! the profile's value, else Droiduin's own ([`BASE`]), else one derived from those
//! ([`derived`]: the build date from the security patch, the board platform from the
//! hardware), so a profile's values stay consistent. Partition variants
//! (`ro.product.vendor.model`, `ro.system.build.fingerprint`, ...) read as the plain
//! property, as they agree on a real phone. Boot and security state is a retail phone's:
//! verified boot green, bootloader locked, `ro.secure` 1.
//!
//! [`all`] lists them as `getprop` does on a phone, with the partition copies a phone has
//! ([`MIRRORED`]).

use std::{collections::BTreeMap, sync::OnceLock};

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
    ("ro.secure", "1"),
    ("ro.boot.verifiedbootstate", "green"),
    ("ro.boot.flash.locked", "1"),
    ("ro.vendor.api_level", "35"),
];

/// Properties [`derived`] from others.
const DERIVED: [&str; 2] = ["ro.build.date.utc", "ro.board.platform"];

/// The `ro.product.*` and `ro.build.*` fields whose partition copies a phone lists
/// (`ro.product.vendor.model`, `ro.vendor.build.fingerprint`, ...); [`property`] answers the
/// copies of every field.
const MIRRORED: [&[&str]; 2] = [
    &["brand", "device", "manufacturer", "model", "name"],
    &[
        "date.utc",
        "fingerprint",
        "id",
        "tags",
        "type",
        "version.incremental",
        "version.release",
        "version.release_or_codename",
        "version.sdk",
    ],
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
        .or_else(|| derived(name))
}

/// A property derived from others: the build's date (`Build.TIME`) is its security patch
/// date's midnight UTC (a phone's build predates its patch level by days), the board
/// platform (the SoC family) the hardware name.
fn derived(name: &str) -> Option<&'static str> {
    static DATE: OnceLock<String> = OnceLock::new();
    match name {
        "ro.build.date.utc" => Some(DATE.get_or_init(|| {
            let patch = property("ro.build.version.security_patch").unwrap_or_default();
            epoch_seconds(patch).unwrap_or(0).to_string()
        })),
        "ro.board.platform" => property("ro.hardware"),
        _ => None,
    }
}

/// Seconds since the epoch at midnight UTC of `date` (`YYYY-MM-DD`), as `days_from_civil`
/// in Howard Hinnant's date algorithms counts days.
fn epoch_seconds(date: &str) -> Option<i64> {
    let mut parts = date.splitn(3, '-').map(str::parse::<i64>);
    let (y, m, d) = (
        parts.next()?.ok()?,
        parts.next()?.ok()?,
        parts.next()?.ok()?,
    );
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    Some((era * 146_097 + doe - 719_468) * 86_400)
}

/// Every property set, sorted by name: what plain `getprop` lists.
pub(crate) fn all() -> Vec<(String, &'static str)> {
    let profile = PROFILE.get().copied().flatten();
    let mut names: Vec<String> = keys().map(Into::into).collect();
    names.extend(
        profile
            .into_iter()
            .flat_map(|p| p.properties.iter().map(|(k, _)| k.clone())),
    );
    for p in PARTITIONS {
        names.extend(MIRRORED[0].iter().map(|f| format!("ro.product.{p}.{f}")));
        names.extend(MIRRORED[1].iter().map(|f| format!("ro.{p}.build.{f}")));
    }
    let all: BTreeMap<String, &'static str> = names
        .into_iter()
        .filter_map(|n| property(&n).map(|v| (n, v)))
        .collect();
    all.into_iter().collect()
}

/// `ro.product.vendor.model` → `ro.product.model`, `ro.vendor.build.id` → `ro.build.id`.
fn plain(name: &str) -> Option<&str> {
    PARTITIONS.iter().find_map(|p| {
        if let Some(rest) = name
            .strip_prefix("ro.product.")
            .and_then(|r| r.strip_prefix(p))
            .and_then(|r| r.strip_prefix('.'))
        {
            return keys().find(|k| k.strip_prefix("ro.product.") == Some(rest));
        }
        let rest = name
            .strip_prefix("ro.")?
            .strip_prefix(p)?
            .strip_prefix(".build.")?;
        keys().find(|k| k.strip_prefix("ro.build.") == Some(rest))
    })
}

/// The names [`BASE`] and [`derived`] answer.
fn keys() -> impl Iterator<Item = &'static str> {
    BASE.iter().map(|(k, _)| *k).chain(DERIVED)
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

    /// What apps check of a retail phone, and the build date and platform consistent with
    /// the rest.
    #[test]
    fn retail_state_and_derived() {
        assert_eq!(property("ro.boot.verifiedbootstate"), Some("green"));
        assert_eq!(property("ro.boot.flash.locked"), Some("1"));
        assert_eq!(property("ro.secure"), Some("1"));
        assert_eq!(
            property("ro.vendor.api_level"),
            property("ro.build.version.sdk")
        );
        // 2026-11-01T00:00:00Z.
        assert_eq!(property("ro.build.date.utc"), Some("1793491200"));
        assert_eq!(
            property("ro.vendor.build.date.utc"),
            property("ro.build.date.utc")
        );
        assert_eq!(property("ro.board.platform"), property("ro.hardware"));
        assert_eq!(
            property("ro.vendor.build.fingerprint"),
            property("ro.build.fingerprint")
        );
        assert_eq!(epoch_seconds("1970-01-01"), Some(0));
        assert_eq!(epoch_seconds("2000-03-01"), Some(951_868_800));
        assert_eq!(epoch_seconds("2026-13-01"), None);
    }

    /// `getprop`'s list: sorted, each value what a read gives, with partition copies.
    #[test]
    fn all_lists_every_property() {
        let all = all();
        assert!(all.windows(2).all(|w| w[0].0 < w[1].0));
        for (k, v) in &all {
            assert_eq!(property(k), Some(*v), "{k}");
        }
        let has = |k: &str| all.iter().any(|(n, _)| n == k);
        assert!(has("ro.build.fingerprint") && has("ro.board.platform"));
        assert!(has("ro.product.vendor.model") && has("ro.system.build.date.utc"));
        assert!(!has("ro.product.vendor.cpu.abi"));
    }
}
