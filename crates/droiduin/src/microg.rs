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
    fs, io,
    os::fd::OwnedFd,
    thread,
    time::{Duration, Instant},
};

use prefix::{Prefix, microg, packages};
use system::{
    client,
    parcel::{Reader, Writer},
    protocol::{self, Frame, HEADER_LEN, Header},
};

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

/// The activity manager's `START_SERVICE` call (handle 0) and its reply's statuses
/// (`system`'s `broker/am`, `droiduin.app.AmClient`).
const START_SERVICE: u32 = 3;
const RESULT_OK: i32 = 0;
/// `Parcel`'s value type of a boolean, and a bundle's magic.
const VAL_BOOLEAN: i32 = 9;
const BUNDLE_MAGIC: i32 = 0x4C44_4E42;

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
    let status = start_service(&conn, &provision_intent(on))?;
    if status != RESULT_OK {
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

/// The request to start `ProvisionService` with [`EXTRAS`] set to `on`: the intent's summary
/// for the broker, then the intent as `Intent.writeToParcel` writes it.
fn provision_intent(on: bool) -> Vec<u8> {
    let mut w = Writer::new();
    // Summary: action, data, type, package, component, flags, categories, no fill-in.
    w.string(None).string(None).string(None).string(None);
    w.string(Some(GMS)).string(Some(PROVISION_SERVICE));
    w.int(0).int(0).int(-1);
    // Intent: action, data (a null Uri), type, identifier, flags, package, component, no
    // source bounds, categories, selector or clip data, then the extras.
    w.string(None).int(0).string(None).string(None).int(0);
    w.string(None)
        .string(Some(GMS))
        .string(Some(PROVISION_SERVICE));
    w.int(0).int(0).int(0).int(0);
    let length_at = w.data.len();
    w.int(-1).int(BUNDLE_MAGIC);
    let start = w.data.len();
    w.int(EXTRAS.len() as i32);
    for key in EXTRAS {
        w.string(Some(key)).int(VAL_BOOLEAN).int(on.into());
    }
    let length = (w.data.len() - start) as i32;
    w.data[length_at..length_at + 4].copy_from_slice(&length.to_le_bytes());
    w.data
}

/// `START_SERVICE` with `request`: the reply's status.
fn start_service(conn: &OwnedFd, request: &[u8]) -> io::Result<i32> {
    let header = Header {
        kind: protocol::TRANSACT,
        handle: 0,
        code: START_SERVICE,
        thread: 1,
        txn: 1,
        data_len: request.len() as u32,
        ..Header::default()
    };
    let mut head = [0; HEADER_LEN];
    header.encode(&mut head);
    client::send(conn, &mut head, request, &[])?;
    let bad = || io::Error::new(io::ErrorKind::InvalidData, "bad reply from droiduin-system");
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    loop {
        let n = client::recv(conn, &mut buf, &mut fds)?;
        let frame = Frame::parse(&buf[..n], fds.len()).map_err(|_| bad())?;
        if frame.header.kind != protocol::REPLIED {
            continue;
        }
        if frame.header.status != protocol::OK {
            return Err(io::Error::other(format!(
                "droiduin-system refused to start microG's setup service: {}",
                frame.header.status
            )));
        }
        return Reader::new(frame.data).int().ok_or_else(bad);
    }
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

    #[test]
    fn the_request_names_the_service_and_both_extras() {
        let data = provision_intent(true);
        let mut r = Reader::new(&data);
        for _ in 0..4 {
            assert_eq!(r.string(), Some(None));
        }
        assert_eq!(r.string(), Some(Some(GMS.to_owned())));
        assert_eq!(r.string(), Some(Some(PROVISION_SERVICE.to_owned())));
        assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(0), Some(-1)));
        // The intent parcel, up to its extras.
        assert_eq!(r.string(), Some(None));
        assert_eq!(r.int(), Some(0));
        assert_eq!((r.string(), r.string()), (Some(None), Some(None)));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.string(), Some(None));
        assert_eq!(r.string(), Some(Some(GMS.to_owned())));
        assert_eq!(r.string(), Some(Some(PROVISION_SERVICE.to_owned())));
        for _ in 0..4 {
            assert_eq!(r.int(), Some(0));
        }
        let length = r.int().unwrap() as usize;
        assert_eq!(r.int(), Some(BUNDLE_MAGIC));
        assert_eq!(length, data.len() - r.pos());
        assert_eq!(r.int(), Some(2));
        for key in EXTRAS {
            assert_eq!(r.string(), Some(Some(key.to_owned())));
            assert_eq!((r.int(), r.int()), (Some(VAL_BOOLEAN), Some(1)));
        }
    }
}
