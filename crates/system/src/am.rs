//! The activity manager's wire contract (the broker serves it at handle 0, in
//! `src/broker/am`): its call codes and reply statuses, how an intent is written for it, and
//! the host's own synchronous client of it, for what trusted host code does on a connection
//! it opened (`accounts`; `droiduin microg`, which starts a service in an app as that app).
//!
//! Mirrored in `framework/src/droiduin/app/AmClient.java` (codes, statuses, the intent
//! summary) and `android.content.Intent.writeToParcel` (the intent parcel).

use std::{io, os::fd::OwnedFd, time::Duration};

use crate::{
    client,
    intent::Intent,
    parcel::{Reader, Writer},
    protocol::{self, Frame, HEADER_LEN, Header},
};

// Calls to the activity manager (handle 0).
pub const ATTACH: u32 = 1;
pub const DETACH: u32 = 2;
pub const START_SERVICE: u32 = 3;
pub const STOP_SERVICE: u32 = 4;
pub const BIND_SERVICE: u32 = 5;
pub const UNBIND_SERVICE: u32 = 6;
pub const PUBLISH_SERVICE: u32 = 7;
pub const REGISTER_RECEIVER: u32 = 8;
pub const UNREGISTER_RECEIVER: u32 = 9;
pub const BROADCAST: u32 = 10;
pub const FINISH_RECEIVER: u32 = 11;
pub const GET_PROVIDER: u32 = 12;
pub const PUBLISH_PROVIDER: u32 = 13;
pub const CHECK_PROVIDER: u32 = 14;
pub const GRANT_URI: u32 = 15;
pub const START_ACTIVITY: u32 = 16;
pub const ACTIVITY_RESULT: u32 = 17;
pub const CHECK_PERMISSION: u32 = 18;
pub const BINDER_OWNER: u32 = 19;
pub const REVOKE_URI: u32 = 20;
pub const PENDING_REGISTER: u32 = 21;
pub const PENDING_SEND: u32 = 22;
pub const PENDING_INFO: u32 = 23;
pub const PENDING_CANCEL: u32 = 24;
// 25 to 34, 38 and 39: the account manager's (`crate::accounts`).
pub const RELEASE_PROVIDER: u32 = 35;
pub const VISIBILITY: u32 = 36;
pub const MAY_START_ACTIVITY: u32 = 37;
// 38 to 40: the account manager's.
/// `SET_COMPONENT_STATES(n, then n times class, state)`: the calling app's own components'
/// enabled states (`crate::component_states`); the reply's status.
pub const SET_COMPONENT_STATES: u32 = 41;
/// Content observers across apps (the broker's `observers`):
/// `REGISTER_OBSERVER(observer, uri, descendants)` and `UNREGISTER_OBSERVER(observer)`, and
/// the one-way `NOTIFY_CHANGE(uri, flags)`.
pub const REGISTER_OBSERVER: u32 = 42;
pub const UNREGISTER_OBSERVER: u32 = 43;
pub const NOTIFY_CHANGE: u32 = 44;
/// The alarm manager (the broker's `alarms`): `ALARM_SET(operation, type, triggerAtMillis,
/// intervalMillis, isAlarmClock, [showIntent], windowMillis, flags)` (the window as
/// `AlarmManager`'s `setImpl` passes it: 0 exact, -1 heuristic, else its length; the
/// `AlarmManager.FLAG_*`; both missing from an older framework: exact) and `ALARM_CANCEL(operation)` (null: all the
/// caller's), answered with a status; `NEXT_ALARM_CLOCK()`, answered with 1, the trigger time and the show intent (or
/// 0 for none).
pub const ALARM_SET: u32 = 45;
pub const ALARM_CANCEL: u32 = 46;
pub const NEXT_ALARM_CLOCK: u32 = 47;
/// `BOOT_COMPLETED()`: the user's session started (the system's alone, `droiduin
/// boot-completed`): `LOCKED_BOOT_COMPLETED` and `BOOT_COMPLETED` go to the apps that receive
/// them; the status.
pub const BOOT_COMPLETED: u32 = 48;
/// `FORCE_STOP(package)`: the package was force stopped, uninstalled or its data cleared (the
/// system's alone, `droiduin stop`, `uninstall` and `clear-data`): its alarms and
/// `PendingIntent` records go, as Android's; the status.
pub const FORCE_STOP: u32 = 49;
/// `PACKAGE_REPLACED(package)`: the package was updated (the system's alone, `droiduin
/// install`): `MY_PACKAGE_REPLACED` goes to its receivers, as Android's; the status.
pub const PACKAGE_REPLACED: u32 = 50;
/// `APP_CRASHED()` (one-way): the calling process is crashing (AOSP
/// `handleApplicationCrash`; its uncaught exception handler, or for a native crash the VM's
/// abort hook, sends it before the process dies), so its death counts as a crash (the
/// broker's `crashes`).
pub const APP_CRASHED: u32 = 51;
/// `CHECK_OP(permission, uid)`: whether the caller may hand app uid `uid` what runtime
/// `permission` guards, as an app-op check for another app asks (`AppOpsManager`; microG
/// checks its clients' location so): 0 yes, -1 no (`Packages::may_pass`).
pub const CHECK_OP: u32 = 52;
/// `Intent.ACTION_MY_PACKAGE_REPLACED`.
pub const MY_PACKAGE_REPLACED: &str = "android.intent.action.MY_PACKAGE_REPLACED";

/// How long an app counts as in use after its last visible window (or a user action on it):
/// AOSP's grace after an app's last visible activity (`ACTIVITY_BG_START_GRACE_PERIOD_MS`).
/// The broker lets it start activities and background work for that long
/// (`broker::am::background`), and a restricted app's supervisor ends its processes after it
/// (`droiduin`'s `supervisor`).
pub const VISIBLE_GRACE: Duration = Duration::from_secs(10);

/// Android's isolated uids (`Process.FIRST_ISOLATED_UID`..`LAST_ISOLATED_UID`, user 0): the
/// broker gives one to each isolated service process it starts.
pub const FIRST_ISOLATED_UID: u32 = 99_000;
pub const LAST_ISOLATED_UID: u32 = 99_999;

/// Whether `uid` is an isolated process's.
pub fn is_isolated(uid: u32) -> bool {
    (FIRST_ISOLATED_UID..=LAST_ISOLATED_UID).contains(&uid)
}

// Reply statuses in the parcel (beside the frame status, which stays OK).
pub const RESULT_OK: i32 = 0;
pub const RESULT_NOT_FOUND: i32 = -1;
pub const RESULT_DENIED: i32 = -2;
pub const RESULT_FAILED: i32 = -3;

/// Writes an intent summary, which goes before the Intent parcel (what
/// `AmClient.writeIntent` writes, and the broker reads). `fill` announces a fill-in intent
/// after the Intent parcel: its `Intent.fillIn` flags and the index of its first object
/// entry (its parcel's own entries count from there); only the broker writes one.
pub fn write_intent(w: &mut Writer, intent: &Intent, fill: Option<(u32, usize)>) {
    let (component_package, component_class) = match &intent.component {
        Some((p, c)) => (Some(p.as_str()), Some(c.as_str())),
        None => (None, None),
    };
    w.string(intent.action.as_deref())
        .string(intent.data.as_deref())
        .string(intent.mime.as_deref())
        .string(intent.package.as_deref())
        .string(component_package)
        .string(component_class)
        .int(intent.flags as i32)
        .int(intent.categories.len() as i32);
    for c in &intent.categories {
        w.string(Some(c));
    }
    match fill {
        Some((flags, first_object)) => w.int(flags as i32).int(first_object as i32),
        None => w.int(-1),
    };
}

/// Writes `intent` as `Intent.writeToParcel` does, up to its extras, which the caller writes
/// next (a bundle, or -1 for none): action, data, type, identifier, flags, package,
/// component, no source bounds, categories, no selector, no clip data. For an intent
/// without a data URI (a `Uri` parcel is not written here: its place says null).
pub fn write_intent_parcel(w: &mut Writer, intent: &Intent) {
    debug_assert!(intent.data.is_none(), "an intent with a data URI");
    w.string(intent.action.as_deref())
        .int(0)
        .string(intent.mime.as_deref())
        .string(None)
        .int(intent.flags as i32)
        .string(intent.package.as_deref());
    match &intent.component {
        Some((package, class)) => w.string(Some(package)).string(Some(class)),
        None => w.string(None),
    };
    w.int(0).int(intent.categories.len() as i32);
    for c in &intent.categories {
        w.string(Some(c));
    }
    w.int(0).int(0);
}

/// `START_SERVICE` of `intent` with boolean `extras`, on `conn`: the reply's status
/// ([`RESULT_OK`] when the service's process was told to start it).
pub fn start_service(conn: &OwnedFd, intent: &Intent, extras: &[(&str, bool)]) -> io::Result<i32> {
    let reply = call(conn, START_SERVICE, &start_service_request(intent, extras))?;
    Reader::new(&reply)
        .int()
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "bad start-service reply"))
}

fn start_service_request(intent: &Intent, extras: &[(&str, bool)]) -> Vec<u8> {
    let mut w = Writer::new();
    write_intent(&mut w, intent, None);
    write_intent_parcel(&mut w, intent);
    w.bool_bundle(extras);
    w.data
}

/// A synchronous call to the activity manager: the reply's data.
pub fn call(conn: &OwnedFd, code: u32, data: &[u8]) -> io::Result<Vec<u8>> {
    let header = Header {
        kind: protocol::TRANSACT,
        handle: 0,
        code,
        thread: 1,
        txn: 1,
        data_len: data.len() as u32,
        ..Header::default()
    };
    let mut head = [0; HEADER_LEN];
    header.encode(&mut head);
    client::send(conn, &mut head, data, &[])?;
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    loop {
        let n = client::recv(conn, &mut buf, &mut fds)?;
        let frame = Frame::parse(&buf[..n], fds.len())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "bad frame"))?;
        if frame.header.kind != protocol::REPLIED {
            continue;
        }
        if frame.header.status != protocol::OK {
            return Err(io::Error::other(format!(
                "droiduin-system refused call {code}: {}",
                frame.header.status
            )));
        }
        if frame.header.flags & protocol::FLAG_DATA_IN_FD != 0 {
            let mut out = Vec::new();
            let fd = fds.pop().ok_or(io::ErrorKind::InvalidData)?;
            client::read_data_fd(&fd, frame.header.data_len as usize, &mut out)?;
            return Ok(out);
        }
        return Ok(frame.data.to_vec());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_start_service_request_is_the_summary_the_intent_and_its_extras() {
        let intent = Intent {
            component: Some(("com.example".into(), "com.example.Setup".into())),
            ..Intent::default()
        };
        let data = start_service_request(&intent, &[("a", true), ("b", false)]);
        let mut r = Reader::new(&data);
        // The summary.
        for _ in 0..4 {
            assert_eq!(r.string(), Some(None));
        }
        assert_eq!(r.string(), Some(Some("com.example".to_owned())));
        assert_eq!(r.string(), Some(Some("com.example.Setup".to_owned())));
        assert_eq!((r.int(), r.int(), r.int()), (Some(0), Some(0), Some(-1)));
        // The intent parcel: action, a null Uri, type, identifier, flags, package, component.
        assert_eq!(r.string(), Some(None));
        assert_eq!(r.int(), Some(0));
        assert_eq!((r.string(), r.string()), (Some(None), Some(None)));
        assert_eq!(r.int(), Some(0));
        assert_eq!(r.string(), Some(None));
        assert_eq!(r.string(), Some(Some("com.example".to_owned())));
        assert_eq!(r.string(), Some(Some("com.example.Setup".to_owned())));
        // No bounds, categories, selector or clip data.
        for _ in 0..4 {
            assert_eq!(r.int(), Some(0));
        }
        // The extras: length, magic, count, then key, VAL_BOOLEAN, value.
        let length = r.int().unwrap() as usize;
        assert_eq!(r.int(), Some(0x4C44_4E42));
        assert_eq!(length, data.len() - r.pos());
        assert_eq!(r.int(), Some(2));
        assert_eq!(r.string(), Some(Some("a".to_owned())));
        assert_eq!((r.int(), r.int()), (Some(9), Some(1)));
        assert_eq!(r.string(), Some(Some("b".to_owned())));
        assert_eq!((r.int(), r.int()), (Some(9), Some(0)));
    }
}
