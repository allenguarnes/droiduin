//! `droiduin microg device-check [on | off]`: microG's Google device check, for Droiduin Hub's
//! switch. On turns on what microG's own settings call Google SafetyNet (`safetynet_enabled`
//! and DroidGuard, `droidguard_enabled`: microG downloads and runs Google's checking code) and
//! Google device registration (`checkin_enable_service`: microG registers with Google at once
//! and from then on, and gets an Android ID); off turns all three off. Without an argument it
//! prints `on` or `off`.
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
//! `play-services-base/core/.../settings/SettingsProvider.kt`.

use std::{
    fs, thread,
    time::{Duration, Instant},
};

use prefix::{Prefix, microg, packages};
use system::{am, intent::Intent};

use crate::{Result, broker};

const USAGE: &str = "usage: droiduin microg device-check [on | off]";

const GMS: &str = microg::PACKAGES[0];
const PROVISION_SERVICE: &str = "org.microg.gms.provision.ProvisionService";
/// The extras `ProvisionService` reads: device registration; SafetyNet and DroidGuard.
const EXTRAS: [&str; 2] = ["checkin_enabled", "safetynet_enabled"];
/// What they set in microG's default shared preferences.
const SETTINGS: [&str; 3] = [
    "checkin_enable_service",
    "safetynet_enabled",
    "droidguard_enabled",
];
/// The device check works with these two: DroidGuard, with a registered device.
const NEEDED: [&str; 2] = ["checkin_enable_service", "droidguard_enabled"];

/// How long microG may take to start in the background and store the settings.
const WAIT: Duration = Duration::from_secs(60);

pub fn run(args: &[String]) -> Result<()> {
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    let on = match args.as_slice() {
        ["device-check"] => None,
        ["device-check", "on"] => Some(true),
        ["device-check", "off"] => Some(false),
        _ => return Err(USAGE.into()),
    };
    let prefix = Prefix::from_env()?;
    let installed = packages::read(&prefix.packages_list())?
        .iter()
        .any(|p| p.name == GMS && p.installer.as_deref() == Some(microg::INSTALLER));
    if !installed {
        return Err("microG is not installed".into());
    }
    let Some(on) = on else {
        let settings = read_settings(&prefix);
        let all = NEEDED.iter().all(|k| enabled(&settings, k));
        println!("{}", if all { "on" } else { "off" });
        return Ok(());
    };
    let conn = broker::open(&prefix, GMS)?;
    let intent = Intent {
        component: Some((GMS.to_owned(), PROVISION_SERVICE.to_owned())),
        ..Intent::default()
    };
    let status = am::start_service(&conn, &intent, &EXTRAS.map(|key| (key, on)))?;
    if status != am::RESULT_OK {
        return Err(
            format!("droiduin-system did not start microG's setup service ({status})").into(),
        );
    }
    let deadline = Instant::now() + WAIT;
    loop {
        let settings = read_settings(&prefix);
        if SETTINGS.iter().all(|k| enabled(&settings, k) == on) {
            println!("{}", if on { "on" } else { "off" });
            return Ok(());
        }
        if Instant::now() >= deadline {
            return Err("microG did not store the setting".into());
        }
        thread::sleep(Duration::from_millis(100));
    }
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
}
