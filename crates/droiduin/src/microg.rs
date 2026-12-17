//! `droiduin microg <setting> [on | off]`: the microG settings that are Droiduin Hub's
//! switches, each off until the user turns it on. Without an argument it prints `on` or
//! `off`. Both need Google device registration (`checkin_enable_service`: microG registers
//! with Google at once and from then on, and gets an Android ID), which goes on with either
//! and off with the last one:
//! - `device-check`: microG's Google device check, what its own settings call Google
//!   SafetyNet (`safetynet_enabled` and DroidGuard, `droidguard_enabled`: microG downloads
//!   and runs Google's checking code);
//! - `push`: Cloud Messaging (`gcm_enable_mcs_service`: microG stays connected to Google's
//!   push server, mtalk.google.com, registers apps that ask for push messages and delivers
//!   theirs, starting a closed app). The connection keeps microG running
//!   (`droiduin.app.Services.allowlisted`), and starts again at login (`BOOT_COMPLETED`).
//!
//! The change is made by microG itself: its `ProvisionService` (the service microG offers for
//! setting it up from outside, `am startservice --ez checkin_enabled ...` on a phone) is
//! started through droiduin-system, on a connection opened as microG's own package (the
//! service needs `org.microg.gms.PROVISION`, which no app holds), with the same extras. It
//! writes the settings through microG's settings provider, as microG's settings screens do, so
//! a running microG sees them at once. The state is read from microG's default shared
//! preferences, where that provider keeps them; `on` and `off` return once they are there.
//!
//! microG's source: `play-services-core/.../provision/ProvisionService.kt`,
//! `play-services-core/.../gcm/GcmPrefs.kt`,
//! `play-services-base/core/.../settings/SettingsProvider.kt`.

use std::{
    fs, thread,
    time::{Duration, Instant},
};

use prefix::{Prefix, microg, packages};
use system::{am, intent::Intent};

use crate::{Result, broker};

const USAGE: &str = "usage: droiduin microg (device-check | push) [on | off]";

const GMS: &str = microg::PACKAGES[0];
const PROVISION_SERVICE: &str = "org.microg.gms.provision.ProvisionService";

/// Device registration: `ProvisionService`'s extra, and what it sets in microG's default
/// shared preferences.
const CHECKIN_EXTRA: &str = "checkin_enabled";
const CHECKIN: &str = "checkin_enable_service";

/// One switch, beside the device registration it needs.
struct Setting {
    name: &'static str,
    /// `ProvisionService`'s extra.
    extra: &'static str,
    /// What the extra sets in microG's default shared preferences.
    keys: &'static [&'static str],
    /// The one of `keys` that says whether it works.
    needed: &'static str,
}

const SETTINGS: [Setting; 2] = [
    Setting {
        name: "device-check",
        extra: "safetynet_enabled",
        keys: &["safetynet_enabled", "droidguard_enabled"],
        needed: "droidguard_enabled",
    },
    Setting {
        name: "push",
        extra: "gcm_enabled",
        keys: &["gcm_enable_mcs_service"],
        needed: "gcm_enable_mcs_service",
    },
];

impl Setting {
    /// Whether it works by `xml`, microG's shared preferences.
    fn on(&self, xml: &str) -> bool {
        enabled(xml, CHECKIN) && enabled(xml, self.needed)
    }

    /// Whether device registration is to be on once this setting is `on`: for it, or for
    /// another one that works by `xml`.
    fn checkin(&self, on: bool, xml: &str) -> bool {
        on || SETTINGS.iter().any(|s| s.name != self.name && s.on(xml))
    }
}

/// How long microG may take to start in the background and store the settings.
const WAIT: Duration = Duration::from_secs(60);

pub fn run(args: &[String]) -> Result<()> {
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let (name, on) = match args.as_slice() {
        [name] => (name, None),
        [name, "on"] => (name, Some(true)),
        [name, "off"] => (name, Some(false)),
        _ => return Err(USAGE.into()),
    };
    let setting = SETTINGS.iter().find(|s| s.name == *name).ok_or(USAGE)?;
    let prefix = Prefix::from_env()?;
    let installed = packages::read(&prefix.packages_list())?
        .iter()
        .any(|p| p.name == GMS && p.installer.as_deref() == Some(microg::INSTALLER));
    if !installed {
        return Err("microG is not installed".into());
    }
    let settings = read_settings(&prefix);
    let Some(on) = on else {
        println!("{}", word(setting.on(&settings)));
        return Ok(());
    };
    let checkin = setting.checkin(on, &settings);
    let conn = broker::open(&prefix, GMS)?;
    let intent = Intent {
        component: Some((GMS.to_owned(), PROVISION_SERVICE.to_owned())),
        ..Intent::default()
    };
    let extras = [(CHECKIN_EXTRA, checkin), (setting.extra, on)];
    let status = am::start_service(&conn, &intent, &extras)?;
    if status != am::RESULT_OK {
        return Err(
            format!("droiduin-system did not start microG's setup service ({status})").into(),
        );
    }
    let deadline = Instant::now() + WAIT;
    loop {
        let settings = read_settings(&prefix);
        if enabled(&settings, CHECKIN) == checkin
            && setting.keys.iter().all(|k| enabled(&settings, k) == on)
        {
            println!("{}", word(on));
            return Ok(());
        }
        if Instant::now() >= deadline {
            return Err("microG did not store the setting".into());
        }
        thread::sleep(Duration::from_millis(100));
    }
}

fn word(on: bool) -> &'static str {
    if on { "on" } else { "off" }
}

/// microG's default shared preferences (empty before microG first stores a setting).
fn read_settings(prefix: &Prefix) -> String {
    let file = prefix
        .data_dir(GMS)
        .join(format!("shared_prefs/{GMS}_preferences.xml"));
    fs::read_to_string(file).unwrap_or_default()
}

/// Whether boolean `key` is true in shared preferences XML (false when absent: microG's
/// default for every key here).
fn enabled(xml: &str, key: &str) -> bool {
    let name = format!("<boolean name=\"{key}\"");
    xml.split_once(&name)
        .and_then(|(_, rest)| rest.split_once("/>"))
        .is_some_and(|(attributes, _)| attributes.contains("value=\"true\""))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_boolean_settings() {
        let xml = "<map>\n    <boolean name=\"droidguard_enabled\" value=\"true\" />\n    \
            <boolean name=\"checkin_enable_service\" value=\"false\" />\n    \
            <boolean name=\"vending_licensing\" value=\"true\" />\n</map>";
        assert!(enabled(xml, "droidguard_enabled"));
        assert!(!enabled(xml, "checkin_enable_service"));
        assert!(!enabled(xml, "safetynet_enabled"));
        assert!(!enabled("", "droidguard_enabled"));
    }

    /// Device registration stays on until the last setting that needs it goes off.
    #[test]
    fn registration_is_shared() {
        let xml = |on: &[&str]| -> String {
            on.iter()
                .map(|k| format!("<boolean name=\"{k}\" value=\"true\" />"))
                .collect()
        };
        let [check, push] = &SETTINGS;
        let both = xml(&[CHECKIN, "droidguard_enabled", "gcm_enable_mcs_service"]);
        assert!(check.on(&both) && push.on(&both));
        assert!(check.checkin(false, &both) && push.checkin(false, &both));
        let pushing = xml(&[CHECKIN, "gcm_enable_mcs_service"]);
        assert!(!check.on(&pushing));
        assert!(check.checkin(false, &pushing));
        assert!(!push.checkin(false, &pushing));
        assert!(push.checkin(true, ""));
        // Registration turned off in microG's own settings: neither works.
        assert!(!push.on(&xml(&["gcm_enable_mcs_service"])));
    }
}
