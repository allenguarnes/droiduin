//! The clock's system broadcasts, as AOSP's `AlarmManagerService` sends them:
//! `TIME_SET` when the wall clock was set (the wall-clock alarm timer reports it, `alarms`),
//! `TIMEZONE_CHANGED` with the zone's ID (`time-zone`) when the host's zone changes, and
//! `DATE_CHANGED` at local midnight. The first two carry
//! `FLAG_RECEIVER_INCLUDE_BACKGROUND`, as on Android, where they are exempt from the limit on
//! implicit broadcasts: they start apps whose manifest receivers want them. `DATE_CHANGED`
//! isn't exempt, so it reaches running apps only, and the broker wakes for midnight only
//! while some installed app has a receiver for it. Before `TIMEZONE_CHANGED`, every attached
//! process is told the new zone ([`SCHEDULE_TIME_ZONE`](super::SCHEDULE_TIME_ZONE)), as
//! AOSP's `ActivityThread.updateTimeZone`, so `TimeZone.getDefault()` follows it everywhere.
//!
//! The host's zone is the link `/etc/localtime` (systemd's `timedatectl` and every
//! distribution's tooling replace it), watched with inotify on its directory
//! ([`TIME_ZONE_WATCH`]); `DROIDUIN_LOCALTIME` names another link in its place (tests, which
//! never change the host's zone). A copied file rather than a link names no zone: its
//! changes are not sent. All of this lasts while the broker runs (apps run or alarms are
//! set): nothing here keeps it running.

use std::{
    env, fs,
    os::fd::{AsFd as _, OwnedFd},
    path::{Path, PathBuf},
};

use rustix::{event::epoll, fs::inotify};
use system::intent::Intent;

use super::{SCHEDULE_TIME_ZONE, broadcasts::FLAG_RECEIVER_INCLUDE_BACKGROUND, parcel::Writer};
use crate::broker::Broker;

/// The epoll data of the zone watch (connections use their id, never this).
pub(crate) const TIME_ZONE_WATCH: u64 = u64::MAX - 3;
const TIME_SET: &str = "android.intent.action.TIME_SET";
const TIMEZONE_CHANGED: &str = "android.intent.action.TIMEZONE_CHANGED";
pub(super) const DATE_CHANGED: &str = "android.intent.action.DATE_CHANGED";
/// `Intent.EXTRA_TIMEZONE`.
const EXTRA_TIMEZONE: &str = "time-zone";

#[derive(Default)]
pub(crate) struct Time {
    /// The zone link and the watch on its directory.
    path: PathBuf,
    watch: Option<OwnedFd>,
    /// The zone's ID when last looked at.
    zone: Option<String>,
    /// The local midnight the wall-clock timer is set for (ms), when anyone wants
    /// `DATE_CHANGED`.
    pub midnight: Option<i64>,
}

impl Broker {
    /// Starts watching the host's zone, and sets the wall-clock timer, which reports clock
    /// sets while it is armed.
    pub(in crate::broker) fn am_time_start(&mut self) {
        let path = env::var_os("DROIDUIN_LOCALTIME")
            .map_or_else(|| PathBuf::from("/etc/localtime"), PathBuf::from);
        self.am.time.watch = path.parent().and_then(|dir| self.am_zone_watch(dir).ok());
        self.am.time.zone = zone_id(&path);
        self.am.time.path = path;
        self.am_alarms_arm();
    }

    fn am_zone_watch(&self, dir: &Path) -> rustix::io::Result<OwnedFd> {
        let fd = inotify::init(inotify::CreateFlags::CLOEXEC | inotify::CreateFlags::NONBLOCK)?;
        let events = inotify::WatchFlags::CREATE
            | inotify::WatchFlags::MOVED_TO
            | inotify::WatchFlags::CLOSE_WRITE
            | inotify::WatchFlags::ONLYDIR;
        inotify::add_watch(&fd, dir, events)?;
        epoll::add(
            &self.epoll,
            fd.as_fd(),
            epoll::EventData::new_u64(TIME_ZONE_WATCH),
            epoll::EventFlags::IN,
        )?;
        Ok(fd)
    }

    /// Something changed in the zone link's directory: when the zone did, every process is
    /// told and `TIMEZONE_CHANGED` sent.
    pub(in crate::broker) fn am_zone_changed(&mut self) {
        let mut buf = [0u8; 1024];
        if let Some(w) = &self.am.time.watch {
            while rustix::io::read(w, &mut buf).is_ok_and(|n| n > 0) {}
        }
        let zone = zone_id(&self.am.time.path);
        if zone.is_none() || zone == self.am.time.zone {
            return;
        }
        self.am.time.zone = zone.clone();
        let zone = zone.unwrap_or_default();
        eprintln!("I/droiduin-system: the time zone is now {zone}");
        let mut head = Writer::new();
        head.string(Some(&zone));
        let threads: Vec<_> = self
            .am
            .procs
            .values()
            .filter_map(|p| Some((p.conn?, p.thread?)))
            .collect();
        for (conn, thread) in threads {
            self.am_send(conn, thread, SCHEDULE_TIME_ZONE, &head.data, &[], None);
        }
        self.am_clock_broadcast(TIMEZONE_CHANGED, &[(EXTRA_TIMEZONE, &zone)]);
        // Local midnight moved with it.
        self.am_alarms_arm();
    }

    /// The wall clock was set.
    pub(super) fn am_time_set(&mut self) {
        if crate::verbose() {
            eprintln!("I/droiduin-system: the clock was set: sending TIME_SET");
        }
        self.am_clock_broadcast(TIME_SET, &[]);
    }

    /// The next local midnight (ms) when an installed app or a running receiver wants
    /// `DATE_CHANGED`.
    pub(super) fn am_next_midnight(&self, now: i64) -> Option<i64> {
        let intent = Intent {
            action: Some(DATE_CHANGED.to_owned()),
            ..Intent::default()
        };
        self.am_has_receivers(&intent)
            .then(|| next_midnight(now))
            .flatten()
    }

    /// The wall clock reached `now`: `DATE_CHANGED` if it passed the midnight set.
    pub(super) fn am_date_due(&mut self, now: i64) {
        if self.am.time.midnight.is_some_and(|m| m <= now) {
            self.am.time.midnight = None;
            self.am_system_broadcast(DATE_CHANGED, &[]);
        }
    }

    /// Sends `action` from the system, starting apps that receive it.
    fn am_clock_broadcast(&mut self, action: &str, extras: &[(&str, &str)]) {
        let intent = Intent {
            action: Some(action.to_owned()),
            flags: FLAG_RECEIVER_INCLUDE_BACKGROUND,
            ..Intent::default()
        };
        self.am_system_send(&intent, None, false, extras);
    }
}

/// The zone ID link `path` names (`…/zoneinfo/Europe/Paris`: `Europe/Paris`).
fn zone_id(path: &Path) -> Option<String> {
    let target = fs::read_link(path).ok()?;
    let target = target.to_str()?;
    let (_, id) = target.rsplit_once("zoneinfo/")?;
    (!id.is_empty()).then(|| id.to_owned())
}

unsafe extern "C" {
    /// glibc's: rereads `/etc/localtime` when it changed (`TZ` unset).
    fn tzset();
}

/// The first local midnight after `now` (ms), in the host's zone.
fn next_midnight(now: i64) -> Option<i64> {
    let t: libc::time_t = now.div_euclid(1000);
    // SAFETY: an all-zero tm is valid; tzset, localtime_r and mktime read and write only
    // their arguments and libc's zone state (the broker has one thread).
    unsafe {
        let mut tm: libc::tm = std::mem::zeroed();
        tzset();
        if libc::localtime_r(&t, &mut tm).is_null() {
            return None;
        }
        tm.tm_mday += 1;
        tm.tm_hour = 0;
        tm.tm_min = 0;
        tm.tm_sec = 0;
        tm.tm_isdst = -1;
        let m = libc::mktime(&mut tm);
        (m != -1).then_some(i64::from(m) * 1000)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn zone_ids_come_from_the_link() {
        let dir = std::env::temp_dir().join(format!("droiduin-zone-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let link = dir.join("localtime");
        std::os::unix::fs::symlink("../usr/share/zoneinfo/Asia/Kathmandu", &link).unwrap();
        assert_eq!(zone_id(&link).as_deref(), Some("Asia/Kathmandu"));
        fs::write(dir.join("copy"), b"TZif").unwrap();
        assert_eq!(zone_id(&dir.join("copy")), None);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn midnight_is_ahead_within_a_day() {
        let now = 1_764_590_400_123; // 2025-12-01 12:00:00.123 UTC
        let m = next_midnight(now).unwrap();
        assert!(m > now && m - now <= 25 * 3_600_000, "{m}");
        assert_eq!(m % 1000, 0);
    }
}
