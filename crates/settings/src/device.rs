//! Device identity: what an app reads as the phone it runs on. By default it is Droiduin's
//! own ([`Identity::Droiduin`]: `Build.MODEL` "Droiduin" and so on); per app, or as the
//! default for apps without a choice, the user can present a real phone [`Profile`]
//! instead (the `device` keys of `permissions.toml`, [`crate::Permissions::device`]).
//!
//! The profiles are data, `device_profiles.toml` beside this file, built into the crate so
//! the hub (their names) and `droiduin run` (their properties) share one list. A profile is
//! a set of Android system properties (`ro.product.model`, `ro.build.fingerprint`, ...):
//! the framework derives `android.os.Build` from them as Android does. Only Android 15
//! builds, so `Build.VERSION.SDK_INT` agrees with the fingerprint.
//!
//! A profile changes what apps read, not attestation: Play Integrity and other hardware
//! checks still fail.

use std::sync::OnceLock;

use crate::store::{is_bare_key, parse_entry};

/// A phone an app can see instead of Droiduin.
#[derive(Debug, PartialEq, Eq)]
pub struct Profile {
    /// The key in `permissions.toml` (`pixel_9`).
    pub id: String,
    /// The marketing name the hub shows (`Google Pixel 9`).
    pub name: String,
    /// System properties, by name.
    pub properties: Vec<(String, String)>,
}

impl Profile {
    /// The value of system property `name`, if the profile sets it.
    pub fn property(&self, name: &str) -> Option<&str> {
        self.properties
            .iter()
            .find(|(k, _)| k == name)
            .map(|(_, v)| v.as_str())
    }
}

/// The built-in profiles, in the data file's order.
pub fn profiles() -> &'static [Profile] {
    static PROFILES: OnceLock<Vec<Profile>> = OnceLock::new();
    PROFILES.get_or_init(|| parse(include_str!("device_profiles.toml")))
}

/// What an app sees: Droiduin itself, or a phone profile.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Identity {
    #[default]
    Droiduin,
    Profile(&'static Profile),
}

impl Identity {
    /// Droiduin, then each profile: the choices the hub offers.
    pub fn all() -> impl Iterator<Item = Identity> {
        std::iter::once(Identity::Droiduin).chain(profiles().iter().map(Identity::Profile))
    }

    /// The value in `permissions.toml`.
    pub fn key(self) -> &'static str {
        match self {
            Identity::Droiduin => "droiduin",
            Identity::Profile(p) => &p.id,
        }
    }

    /// `None` for an unknown key (a profile a later version dropped).
    pub fn from_key(key: &str) -> Option<Identity> {
        Identity::all().find(|i| i.key() == key)
    }

    /// The user-facing name.
    pub fn name(self) -> &'static str {
        match self {
            Identity::Droiduin => "Droiduin",
            Identity::Profile(p) => &p.name,
        }
    }

    /// The profile, unless it is Droiduin's own identity.
    pub fn profile(self) -> Option<&'static Profile> {
        match self {
            Identity::Droiduin => None,
            Identity::Profile(p) => Some(p),
        }
    }
}

fn parse(text: &str) -> Vec<Profile> {
    let mut out: Vec<Profile> = Vec::new();
    for line in text.lines().map(str::trim) {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if let Some(id) = line.strip_prefix('[').and_then(|l| l.strip_suffix(']')) {
            assert!(is_bare_key(id), "device profile id {id:?}");
            out.push(Profile {
                id: id.to_owned(),
                name: String::new(),
                properties: Vec::new(),
            });
            continue;
        }
        let (Some((key, value)), Some(profile)) = (parse_entry(line), out.last_mut()) else {
            panic!("device_profiles.toml: bad line {line:?}");
        };
        if key == "name" {
            profile.name = value;
        } else {
            profile.properties.push((key, value));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Every identity field `android.os.Build` and `Build.VERSION` read.
    const REQUIRED: &[&str] = &[
        "ro.product.brand",
        "ro.product.manufacturer",
        "ro.product.model",
        "ro.product.device",
        "ro.product.name",
        "ro.product.board",
        "ro.hardware",
        "ro.board.platform",
        "ro.bootloader",
        "ro.soc.manufacturer",
        "ro.soc.model",
        "ro.build.id",
        "ro.build.display.id",
        "ro.build.version.incremental",
        "ro.build.version.security_patch",
        "ro.build.fingerprint",
        "ro.build.type",
        "ro.build.tags",
        "ro.build.user",
        "ro.build.host",
    ];

    #[test]
    fn profiles_are_complete_android_15_builds() {
        let all = profiles();
        assert!((3..=5).contains(&all.len()), "{}", all.len());
        for p in all {
            assert!(!p.name.is_empty(), "{}", p.id);
            for key in REQUIRED {
                assert!(p.property(key).is_some(), "{} lacks {key}", p.id);
            }
            for (k, v) in &p.properties {
                // bionic's PROP_VALUE_MAX, with the NUL.
                assert!(v.len() < 92, "{}: {k} too long", p.id);
                assert!(
                    !k.starts_with("ro.build.version.sdk")
                        && !k.starts_with("ro.build.version.release")
                        && !k.starts_with("ro.product.cpu."),
                    "{}: {k} is fixed",
                    p.id
                );
            }
            let get = |k| p.property(k).unwrap();
            // brand/product/device:release/id/incremental:type/tags
            let fingerprint = format!(
                "{}/{}/{}:15/{}/{}:{}/{}",
                get("ro.product.brand"),
                get("ro.product.name"),
                get("ro.product.device"),
                get("ro.build.id"),
                get("ro.build.version.incremental"),
                get("ro.build.type"),
                get("ro.build.tags"),
            );
            assert_eq!(get("ro.build.fingerprint"), fingerprint, "{}", p.id);
        }
    }

    #[test]
    fn identities_round_trip_through_keys() {
        for i in Identity::all() {
            assert_eq!(Identity::from_key(i.key()), Some(i));
        }
        assert_eq!(Identity::from_key("pixel_1"), None);
        assert_eq!(
            Identity::from_key("pixel_9").map(Identity::name),
            Some("Google Pixel 9")
        );
    }
}
