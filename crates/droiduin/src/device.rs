//! The device identity this app process presents (`settings::Identity`): Droiduin's own,
//! or the phone profile chosen for the app in the hub. `run` resolves it once, after the
//! settings load and before the framework starts, so `android.os.Build`'s static fields
//! and every system property read agree for the whole run; `live_settings` stops the app
//! when the choice changes.
//!
//! [`property`] answers system property reads from Java (`android.os.SystemProperties`,
//! from which `Build` takes its fields) and from native code (`__system_property_get`):
//! the profile's value, else Droiduin's own ([`BASE`]), else one derived from those
//! ([`Device::derived`]: the build date from the security patch), so a profile's values stay
//! consistent. The time zone and locale properties native code reads are the app's VM's
//! ([`from_vm`]): its default zone and locale, which the JVM and the framework resolve (the
//! host's zone; the app's own language, else the user's). Partition variants
//! (`ro.product.vendor.model`, `ro.system.build.fingerprint`, ...) read as the plain
//! property, as they agree on a real phone. Boot and security state is a retail phone's:
//! verified boot green, bootloader locked, `ro.secure` 1.
//!
//! [`all`] lists them as `getprop` does on a phone, with the partition copies a phone has
//! ([`MIRRORED`]); [`Device::properties`] lists an app's before its process has a device or
//! a VM, for the sandbox's `/system/bin/getprop` (`crate::sandbox`).
//!
//! The ABI properties follow ARM translation ([`init`]'s `arm`): this device's ABI alone
//! without it, and with it usable `x86_64,arm64-v8a` ([`WITH_ARM`]), x86_64 first, as an x86
//! Android device with a native bridge lists them: stores then deliver x86_64 builds where an
//! app has them. A process whose app runs wholly through the arm64 bridge gets `Build.CPU_ABI`
//! and `os.arch` as ART's native bridge sets them (`droiduin.app_abi`, `crate::run`); the
//! properties stay the device's, unless it presents a phone profile: then they are that
//! arm64 phone's ([`CPU_ABIS`]).

use std::{
    collections::BTreeMap,
    sync::{Mutex, OnceLock},
};

use jni::{
    JNIEnv, JavaVM,
    objects::{JObject, JString},
};
use settings::{Identity, Profile};

/// The Android ABI apps' native code must be built for: the host's (`lib/<ABI>/` in an APK).
#[cfg(target_arch = "x86_64")]
pub(crate) const ABI: &str = "x86_64";
#[cfg(target_arch = "aarch64")]
pub(crate) const ABI: &str = "arm64-v8a";
#[cfg(not(any(target_arch = "x86_64", target_arch = "aarch64")))]
compile_error!("no Android ABI for this target architecture");
/// [`ABI`]'s instruction set (`VMRuntime.getInstructionSet`), the name of the dir its
/// libraries are extracted to (`prefix::native_code`).
#[cfg(target_arch = "x86_64")]
pub(crate) const ISA: &str = "x86_64";
#[cfg(target_arch = "aarch64")]
pub(crate) const ISA: &str = prefix::native_code::ARM64_ISA;

/// The kernel an app sees, an Android 15 GKI one: `uname`'s release and version
/// (`crate::ndk::shim`'s `uname`) and `/proc/version` ([`proc_version`]), never the host's.
pub(crate) const KERNEL_RELEASE: &str = "6.6.30-android15-8-g000000000000";
pub(crate) const KERNEL_VERSION: &str = "#1 SMP PREEMPT Thu Jan  1 00:00:00 UTC 2026";

/// `/proc/version` of [`KERNEL_RELEASE`] and [`KERNEL_VERSION`], as a GKI build prints it.
pub(crate) fn proc_version() -> String {
    format!(
        "Linux version {KERNEL_RELEASE} (build-user@build-host) (Android (11368308, +pgo, \
         +bolt, +lto, +mlgo, based on r510928) clang version 18.0.0) {KERNEL_VERSION}\n"
    )
}

/// The device an app sees: what its properties but the VM's ([`FROM_VM`]) come from.
#[derive(Clone, Copy, Default)]
pub(crate) struct Device {
    profile: Option<&'static Profile>,
    /// Whether ARM translation is usable (`crate::arm64_bridge::installed`).
    arm: bool,
    /// Whether this process runs wholly as a bridged arm64 app.
    bridged: bool,
}

/// This process's device ([`init`]).
static DEVICE: OnceLock<Device> = OnceLock::new();

/// `ro.product.cpu.abilist` and `abilist64` with ARM translation usable (the bridge exists for
/// x86_64 hosts only).
const WITH_ARM: &str = "x86_64,arm64-v8a";

/// The ABI properties a wholly bridged app reads as arm64 only under a phone profile.
const CPU_ABIS: [&str; 3] = [
    "ro.product.cpu.abi",
    "ro.product.cpu.abilist",
    "ro.product.cpu.abilist64",
];

/// The app's VM, which [`from_vm`] asks.
static VM: OnceLock<JavaVM> = OnceLock::new();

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
    ("ro.board.platform", "droiduin"),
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

/// `ro.hardware.egl`, the name of the device's EGL driver: as on Android's emulator, EGL
/// calls go to the host's GPU driver. Chromium reads this name to learn that it can't show
/// its frames through `ASurfaceControl` (`ndk/shim/surface_control.rs` has none to give) and
/// must draw into its window with EGL. Unset under a profile, whose phone has another driver.
const EGL_DRIVER: (&str, &str) = ("ro.hardware.egl", "emulation");

/// Properties [`Device::derived`] from others.
const DERIVED: [&str; 2] = ["ro.boot.hardware", "ro.build.date.utc"];

/// Properties the app's VM answers ([`from_vm`]): Android's system time zone and locale, and
/// the build's default locale, which Google's native libraries and Rust time zone crates read
/// (then falling back to `/etc/localtime` or UTC).
const FROM_VM: [&str; 3] = [
    "persist.sys.locale",
    "persist.sys.timezone",
    "ro.product.locale",
];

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

/// Fixes the identity for this process, and whether ARM translation is usable (`arm`:
/// `crate::arm64_bridge::installed`); later calls keep the first.
pub(crate) fn init(identity: Identity, arm: bool, bridged: bool) {
    let _ = DEVICE.set(Device::new(identity, arm).bridged(bridged));
    if let Some(p) = identity.profile() {
        eprintln!("I/droiduin: device identity: {} ({})", p.name, p.id);
    }
}

/// Whether `package` under `root` has a phone profile: such an app runs as on that phone,
/// an arm64 one (`crate::install::extract_native_libs`).
pub(crate) fn has_phone_profile(root: &std::path::Path, package: &str) -> bool {
    settings::Permissions::load(&settings::permissions_path(root))
        .is_ok_and(|p| p.device(package).profile().is_some())
}

/// This process's device; Droiduin's own before [`init`].
fn current() -> Device {
    DEVICE.get().copied().unwrap_or_default()
}

/// Lets [`from_vm`] ask the app's VM; later calls keep the first.
pub(crate) fn set_vm(vm: JavaVM) {
    let _ = VM.set(vm);
}

/// The value of system property `name`; `None` when it is not set.
pub(crate) fn property(name: &str) -> Option<&'static str> {
    if FROM_VM.contains(&name) {
        return from_vm(name);
    }
    current().property(name)
}

impl Device {
    /// The device of `identity`, with ARM translation usable or not.
    pub(crate) fn new(identity: Identity, arm: bool) -> Device {
        Device {
            profile: identity.profile(),
            arm,
            bridged: false,
        }
    }

    /// The device of a process whose app runs wholly through the bridge, when `bridged`.
    pub(crate) fn bridged(self, bridged: bool) -> Device {
        Device { bridged, ..self }
    }

    /// The value of system property `name`, never one of [`FROM_VM`].
    fn property(self, name: &str) -> Option<&'static str> {
        let name = plain(name).unwrap_or(name);
        if self.bridged && self.profile.is_some() && CPU_ABIS.contains(&name) {
            return Some(crate::arm64_bridge::ABI);
        }
        if self.arm && matches!(name, "ro.product.cpu.abilist" | "ro.product.cpu.abilist64") {
            return Some(WITH_ARM);
        }
        self.profile
            .and_then(|p| p.property(name))
            .or_else(|| BASE.iter().find(|(k, _)| *k == name).map(|&(_, v)| v))
            .or_else(|| (self.profile.is_none() && name == EGL_DRIVER.0).then_some(EGL_DRIVER.1))
            .or_else(|| self.derived(name))
    }

    /// A property derived from others: the build's date (`Build.TIME`) is its security patch
    /// date's midnight UTC (a phone's build predates its patch level by days), and the boot
    /// loader's hardware name is `ro.hardware`, which Android's init takes from it.
    fn derived(self, name: &str) -> Option<&'static str> {
        match name {
            "ro.boot.hardware" => self.property("ro.hardware"),
            "ro.build.date.utc" => {
                let patch = self.property("ro.build.version.security_patch");
                let date = epoch_seconds(patch.unwrap_or_default()).unwrap_or(0);
                Some(intern(&date.to_string()))
            }
            _ => None,
        }
    }

    /// Every property set but the VM's ([`FROM_VM`]), sorted by name: what is known of the
    /// app's before its VM starts, which the sandbox's `/system/bin/getprop` answers.
    pub(crate) fn properties(self) -> Vec<(String, &'static str)> {
        let mut names: Vec<String> = keys().map(Into::into).collect();
        names.extend(
            self.profile
                .into_iter()
                .flat_map(|p| p.properties.iter().map(|(k, _)| k.clone())),
        );
        for p in PARTITIONS {
            names.extend(MIRRORED[0].iter().map(|f| format!("ro.product.{p}.{f}")));
            names.extend(MIRRORED[1].iter().map(|f| format!("ro.{p}.build.{f}")));
        }
        let all: BTreeMap<String, &'static str> = names
            .into_iter()
            .filter_map(|n| self.property(&n).map(|v| (n, v)))
            .collect();
        all.into_iter().collect()
    }
}

/// One of [`FROM_VM`], asked of the app's VM from any thread (attached for the call when it
/// is not): the zone the JVM resolved at its start (`user.timezone`, which
/// `TimeZone.setDefault` leaves as it is, as Android's property; the default zone's ID if it
/// is unset), or the default locale's language tag (the framework's `LocaleList.setDefault`
/// sets it: the app's own language, else the user's). `None` without a VM (no framework) or
/// when the call fails.
fn from_vm(name: &str) -> Option<&'static str> {
    let vm = VM.get()?;
    let mut env = vm.attach_current_thread().ok()?;
    let value = env
        .with_local_frame(8, |env| -> jni::errors::Result<Option<String>> {
            match name {
                "persist.sys.timezone" => time_zone(env),
                _ => {
                    let locale = env
                        .call_static_method(
                            "java/util/Locale",
                            "getDefault",
                            "()Ljava/util/Locale;",
                            &[],
                        )?
                        .l()?;
                    let tag = env
                        .call_method(&locale, "toLanguageTag", "()Ljava/lang/String;", &[])?
                        .l()?;
                    string(env, tag)
                }
            }
        })
        .ok()
        .flatten();
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
    // bionic's PROP_VALUE_MAX, with the NUL.
    value.filter(|v| v.len() < 92).map(|v| intern(&v))
}

/// `persist.sys.timezone`'s value (see [`from_vm`]).
fn time_zone(env: &mut JNIEnv) -> jni::errors::Result<Option<String>> {
    let zone = env
        .call_static_method(
            "java/util/TimeZone",
            "getDefault",
            "()Ljava/util/TimeZone;",
            &[],
        )?
        .l()?;
    let key = env.new_string("user.timezone")?;
    let id = env
        .call_static_method(
            "java/lang/System",
            "getProperty",
            "(Ljava/lang/String;)Ljava/lang/String;",
            &[(&key).into()],
        )?
        .l()?;
    match string(env, id)? {
        Some(id) if !id.is_empty() => Ok(Some(id)),
        _ => {
            let id = env
                .call_method(&zone, "getID", "()Ljava/lang/String;", &[])?
                .l()?;
            string(env, id)
        }
    }
}

/// A Java string's text; `None` for null.
fn string(env: &mut JNIEnv, s: JObject) -> jni::errors::Result<Option<String>> {
    if s.is_null() {
        return Ok(None);
    }
    Ok(Some(env.get_string(&JString::from(s))?.into()))
}

/// `value`, kept for the process's life: [`from_vm`]'s values change only with the app's
/// language and [`Device::derived`]'s with the device, so the set stays small.
fn intern(value: &str) -> &'static str {
    static VALUES: Mutex<Vec<&'static str>> = Mutex::new(Vec::new());
    let mut values = VALUES.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(v) = values.iter().find(|v| **v == value) {
        return v;
    }
    let v: &'static str = Box::leak(value.into());
    values.push(v);
    v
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
    let mut all = current().properties();
    all.extend(
        FROM_VM
            .iter()
            .filter_map(|n| from_vm(n).map(|v| ((*n).to_owned(), v))),
    );
    all.sort_unstable();
    all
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

/// The names [`BASE`], [`Device::derived`] and [`EGL_DRIVER`] answer.
fn keys() -> impl Iterator<Item = &'static str> {
    BASE.iter()
        .map(|(k, _)| *k)
        .chain(DERIVED)
        .chain([EGL_DRIVER.0])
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
        assert_eq!(property("ro.board.platform"), Some("droiduin"));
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
        // Not bridged (no process here is): the host's ABI alone.
        assert_eq!(property("ro.product.cpu.abi"), Some(ABI));
        assert_eq!(property("ro.product.cpu.abilist"), Some(ABI));
    }

    /// A device's list is of its own profile and ABIs, whatever this process's device is,
    /// and leaves the VM's properties out.
    #[test]
    fn properties_of_a_profile() {
        let get = |d: Device, k: &str| {
            let all = d.properties();
            all.iter().find(|(n, _)| n == k).map(|&(_, v)| v)
        };
        let pixel = Device::new(Identity::from_key("pixel_9").unwrap(), true);
        assert_eq!(get(pixel, "ro.product.model"), Some("Pixel 9"));
        assert_eq!(get(pixel, "ro.product.vendor.model"), Some("Pixel 9"));
        assert_eq!(get(pixel, "ro.build.version.sdk"), Some("35"));
        assert_eq!(get(pixel, "ro.product.cpu.abilist"), Some(WITH_ARM));
        let patch = get(pixel, "ro.build.version.security_patch").unwrap();
        let date = epoch_seconds(patch).unwrap().to_string();
        assert_eq!(get(pixel, "ro.build.date.utc"), Some(date.as_str()));
        assert_eq!(get(pixel, "ro.hardware.egl"), None);
        let own = Device::new(Identity::Droiduin, false);
        assert_eq!(get(own, "ro.product.model"), Some("Droiduin"));
        assert_eq!(get(own, "ro.build.date.utc"), Some("1793491200"));
        assert_eq!(get(own, "ro.hardware.egl"), Some("emulation"));
        for name in FROM_VM {
            assert_eq!(get(own, name), None, "{name}");
        }
    }

    /// Only a phone profile turns a wholly bridged app's ABI properties into arm64's.
    #[test]
    fn bridged_abis() {
        let pixel = Identity::from_key("pixel_9").unwrap();
        let abi = |d: Device| CPU_ABIS.map(|name| d.property(name));
        let arm64 = Some(crate::arm64_bridge::ABI);
        let spoofed = Device::new(pixel, true).bridged(true);
        assert_eq!(abi(spoofed), [arm64; 3]);
        assert_eq!(spoofed.property("ro.product.vendor.cpu.abi"), arm64);
        let both = [Some(ABI), Some(WITH_ARM), Some(WITH_ARM)];
        assert_eq!(abi(Device::new(pixel, true)), both);
        let own = Device::new(Identity::Droiduin, true).bridged(true);
        assert_eq!(abi(own), both);
    }

    #[test]
    fn boot_hardware_follows_hardware() {
        let pixel = Device::new(Identity::from_key("pixel_9").unwrap(), false);
        assert_eq!(pixel.property("ro.boot.hardware"), Some("tokay"));
        let own = Device::new(Identity::Droiduin, false);
        assert_eq!(
            own.property("ro.boot.hardware"),
            own.property("ro.hardware")
        );
    }

    /// The VM's properties go to the VM, never to a profile or a partition copy: without one
    /// (no framework) they are unset.
    #[test]
    fn vm_properties_without_a_vm() {
        for name in FROM_VM {
            assert_eq!(property(name), None, "{name}");
        }
        assert_eq!(property("ro.product.vendor.locale"), None);
        assert!(std::ptr::eq(intern("Europe/Paris"), intern("Europe/Paris")));
    }
}
