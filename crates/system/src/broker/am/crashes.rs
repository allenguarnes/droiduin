//! Crashed processes: AOSP's bad-process rule (`AppErrors.handleAppCrashLSPB`,
//! `ProcessList.startProcessLocked`), so a process that keeps crashing can't spin.
//!
//! A process that is crashing says so first ([`APP_CRASHED`], one-way: its framework's
//! uncaught exception handler, or for a native crash the launcher's VM abort hook), and its
//! connection closing then counts as a crash of its process (by key, `super::proc_key`);
//! deaths it didn't announce (a kill) don't count, as Android tells crashes from deaths. A
//! crash within [`MIN_CRASH_INTERVAL`] of that process's last one, or its
//! [`CRASH_COUNT_LIMIT`]th within [`CRASH_COUNT_RESET`], makes it a bad process: its bound
//! services are not restarted, their bindings die (`onBindingDied`), and starts the system
//! makes on its own (a manifest receiver's broadcast, a binding's restart: AOSP's
//! `FLAG_FROM_BACKGROUND` starts) are refused. A start someone asked for (a service started or
//! bound, a provider, an activity, the user launching the process: one the broker didn't
//! start) clears its crash record and makes it good again, as Android's explicit starts do;
//! a force stop clears its package's crash times. Isolated processes have no lasting identity
//! and are not tracked, as on Android. The record lives as long as the broker, as Android's
//! until reboot.

use std::{
    collections::{HashMap, HashSet},
    time::{Duration, Instant},
};

use super::{Caller, key_parts};
use crate::broker::Broker;

pub(crate) use system::am::APP_CRASHED;

/// AOSP `ActivityManagerConstants.MIN_CRASH_INTERVAL` (`DEFAULT_MIN_CRASH_INTERVAL`, 2 min).
const MIN_CRASH_INTERVAL: Duration = Duration::from_secs(2 * 60);
/// AOSP `PROCESS_CRASH_COUNT_RESET_INTERVAL` and `PROCESS_CRASH_COUNT_LIMIT`.
const CRASH_COUNT_RESET: Duration = Duration::from_secs(12 * 60 * 60);
const CRASH_COUNT_LIMIT: u32 = 12;

/// Crash records by process key.
#[derive(Default)]
pub(crate) struct Crashes {
    /// When each process last crashed (AOSP `mProcessCrashTimes`).
    last: HashMap<String, Instant>,
    /// Since when each process counts crashes, and how many (AOSP `mProcessCrashCounts`).
    counts: HashMap<String, (Instant, u32)>,
    /// The bad processes (AOSP `mBadProcesses`).
    bad: HashSet<String>,
}

/// Why a crash made its process bad.
#[derive(Debug, PartialEq, Eq)]
pub(super) enum Bad {
    CrashedQuickly,
    OverCrashLimit,
}

impl Crashes {
    /// Records a crash of process `key` at `now`; `Some` when that makes it bad.
    fn crashed(&mut self, key: &str, now: Instant) -> Option<Bad> {
        let quick = self
            .last
            .get(key)
            .is_some_and(|&t| now < t + MIN_CRASH_INTERVAL);
        let over = self
            .counts
            .get(key)
            .is_some_and(|&(since, n)| now < since + CRASH_COUNT_RESET && n >= CRASH_COUNT_LIMIT);
        if quick || over {
            self.bad.insert(key.to_owned());
            self.last.remove(key);
            self.counts.remove(key);
            return Some(match quick {
                true => Bad::CrashedQuickly,
                false => Bad::OverCrashLimit,
            });
        }
        self.last.insert(key.to_owned(), now);
        let count = self.counts.entry(key.to_owned()).or_insert((now, 0));
        if now >= count.0 + CRASH_COUNT_RESET {
            *count = (now, 0);
        }
        count.1 += 1;
        None
    }

    fn is_bad(&self, key: &str) -> bool {
        self.bad.contains(key)
    }

    /// Process `key` is started on request: its crash record goes and it is good again
    /// (AOSP `resetProcessCrashTime`, `clearBadProcess`). Whether it was bad.
    fn reset(&mut self, key: &str) -> bool {
        self.last.remove(key);
        self.counts.remove(key);
        self.bad.remove(key)
    }

    /// `package` was force stopped: its processes' crash times go (AOSP
    /// `forceStopPackageLocked`), not their badness.
    fn reset_package(&mut self, package: &str) {
        self.last.retain(|k, _| key_parts(k).0 != package);
        self.counts.retain(|k, _| key_parts(k).0 != package);
    }
}

impl Broker {
    /// `APP_CRASHED()` (one-way): the caller's process is crashing; its death counts as a
    /// crash ([`Broker::am_crashes_died`]).
    pub(super) fn am_app_crashed(&mut self, caller: &Caller) -> Option<Vec<u8>> {
        if let Some(key) = self.am_attached_key(caller.conn)
            && let Some(p) = self.am.procs.get_mut(&key)
        {
            p.crashing = true;
        }
        Some(Vec::new())
    }

    /// Process `key`, which said it was crashing, died: records the crash; true when it is a
    /// bad process now (logged as AOSP logs it).
    pub(super) fn am_crashes_died(&mut self, key: &str) -> bool {
        if super::isolated_parts(key).is_some() {
            eprintln!("W/droiduin-system: {key} crashed");
            return false;
        }
        match self.am.crashes.crashed(key, Instant::now()) {
            None => {
                eprintln!("W/droiduin-system: {key} crashed");
                false
            }
            Some(why) => {
                let why = match why {
                    Bad::CrashedQuickly => "crashed quickly",
                    Bad::OverCrashLimit => "over process crash limit",
                };
                eprintln!(
                    "W/droiduin-system: Process {key} has crashed too many times ({why}): its \
                     services stay down and background starts are refused until it is started \
                     on request"
                );
                true
            }
        }
    }

    /// Whether a start of process `key` is allowed: one the system makes on its own
    /// (`background`) is refused for a bad process (logged); one asked for makes it good
    /// again.
    pub(super) fn am_crashes_may_start(&mut self, key: &str, background: bool) -> bool {
        if background {
            if self.am.crashes.is_bad(key) {
                eprintln!("W/droiduin-system: {key} not started: it is a bad process");
                return false;
            }
        } else {
            self.am_crashes_started(key);
        }
        true
    }

    /// Process `key` starts on request (see [`Broker::am_crashes_may_start`]), or attached
    /// without the broker starting it (the user launched it).
    pub(super) fn am_crashes_started(&mut self, key: &str) {
        if self.am.crashes.reset(key) {
            eprintln!("I/droiduin-system: {key} started on request: no longer a bad process");
        }
    }

    /// `package` was force stopped (`FORCE_STOP`).
    pub(super) fn am_crashes_force_stopped(&mut self, package: &str) {
        self.am.crashes.reset_package(package);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const KEY: &str = "com.example/com.example:crashy";

    #[test]
    fn a_second_crash_within_the_interval_makes_a_process_bad() {
        let mut c = Crashes::default();
        let t = Instant::now();
        assert_eq!(c.crashed(KEY, t), None);
        assert!(!c.is_bad(KEY));
        assert_eq!(
            c.crashed(KEY, t + Duration::from_secs(5)),
            Some(Bad::CrashedQuickly)
        );
        assert!(c.is_bad(KEY));
        // Its crash times went with it: after a start on request, one crash is not enough.
        assert!(c.reset(KEY));
        assert!(!c.is_bad(KEY));
        assert_eq!(c.crashed(KEY, t + Duration::from_secs(6)), None);
    }

    #[test]
    fn crashes_further_apart_count_toward_the_limit() {
        let mut c = Crashes::default();
        let t = Instant::now();
        let apart = MIN_CRASH_INTERVAL + Duration::from_secs(1);
        for i in 0..CRASH_COUNT_LIMIT {
            assert_eq!(c.crashed(KEY, t + apart * i), None, "crash {i}");
        }
        let next = t + apart * CRASH_COUNT_LIMIT;
        assert_eq!(c.crashed(KEY, next), Some(Bad::OverCrashLimit));
        // After the reset interval the count starts again.
        let mut c = Crashes::default();
        for i in 0..CRASH_COUNT_LIMIT {
            c.crashed(KEY, t + apart * i);
        }
        assert_eq!(c.crashed(KEY, t + CRASH_COUNT_RESET + apart * 2), None);
    }

    #[test]
    fn a_force_stop_clears_crash_times_not_badness() {
        let mut c = Crashes::default();
        let t = Instant::now();
        c.crashed(KEY, t);
        c.crashed("com.other", t);
        c.reset_package("com.example");
        assert_eq!(c.crashed(KEY, t + Duration::from_secs(1)), None);
        assert_eq!(
            c.crashed("com.other", t + Duration::from_secs(1)),
            Some(Bad::CrashedQuickly)
        );
        c.crashed(KEY, t + Duration::from_secs(2));
        c.reset_package("com.example");
        assert!(c.is_bad(KEY));
    }
}
