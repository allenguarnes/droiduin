//! The alarm manager: Android's `AlarmManagerService`, which keeps every app's alarms in the
//! system server so they fire after the app's process exited. An alarm here has a
//! `PendingIntent` record (`pending`), whose token the broker holds while the alarm is set,
//! so the record outlives its creator's process; when the alarm is due the broker sends the
//! record as the app that set the alarm ([`Broker::am_pending_fire`]): a broadcast or service
//! goes to the creator's process, started in the background when it doesn't run, an activity
//! starts under the background start rules. Listener alarms (`OnAlarmListener`) stay in their
//! process, as on Android, where they die with it.
//!
//! Identity is the record's, as Android's (`PendingIntent.equals`): setting an alarm for a
//! record replaces its alarm, and an equal `PendingIntent` made again in a later process
//! finds the same record, so it cancels the alarm a process before it set. Canceling the
//! record drops its alarms. An app cancels only alarms it set. A force stop, an uninstall or
//! clearing an app's data drops its alarms ([`FORCE_STOP`](system::am::FORCE_STOP), as
//! AlarmManagerService's `PACKAGE_RESTARTED` and `PACKAGE_REMOVED`).
//!
//! Clocks: `RTC`/`RTC_WAKEUP` alarms are wall-clock times, `ELAPSED_REALTIME(_WAKEUP)` ones are
//! `SystemClock.elapsedRealtime()`, which the framework reads from `CLOCK_MONOTONIC`. Each clock
//! has one timer descriptor in the broker's epoll ([`ALARM_TIMER`]), set to its earliest alarm
//! with an absolute time: no polling, and a wall-clock alarm due during suspend fires on resume
//! (the wall-clock timer also wakes when the clock is set, and is set again; it stays armed
//! while the broker runs, for `time`'s `TIME_SET` and `DATE_CHANGED`). Nothing wakes the
//! machine (`_WAKEUP` is the same as without). Every alarm is exact; windows and idle allowances
//! don't matter. A repeating alarm's missed periods collapse into one delivery, as on Android, whose
//! `Intent.EXTRA_ALARM_COUNT` counts them (1 for an alarm on time); intervals are at least
//! [`MIN_INTERVAL`].
//!
//! Lifetime: the broker stays while alarms are set ([`Am::waiting`](super::Am::waiting)). Alarms
//! live in memory and end with the broker, as Android's end with a reboot; apps set them again
//! on `BOOT_COMPLETED` ([`BOOT_COMPLETED`](super::BOOT_COMPLETED), at the session's start).
//!
//! `getNextAlarmClock` answers the earliest alarm clock of every app, as Android's for the user.

use std::{
    os::fd::{AsFd as _, OwnedFd},
    time::{SystemTime, UNIX_EPOCH},
};

use rustix::{
    event::epoll,
    time::{
        ClockId, Itimerspec, TimerfdClockId, TimerfdFlags, TimerfdTimerFlags, Timespec,
        clock_gettime, timerfd_create, timerfd_settime,
    },
};
use system::protocol::{self, Frame};

use super::{Caller, RESULT_DENIED, RESULT_FAILED, RESULT_NOT_FOUND, RESULT_OK, parcel::Reader};
use crate::broker::{Broker, Id};

// Calls to the activity manager: `system::am`.
pub(crate) use system::am::{ALARM_CANCEL, ALARM_SET, NEXT_ALARM_CLOCK};

/// The epoll data of the alarm timers (connections use their id, never this).
pub(crate) const ALARM_TIMER: u64 = u64::MAX - 2;
/// Most alarms one uid has set (AOSP `MAX_ALARMS_PER_UID`).
const ALARMS_MAX: usize = 500;
/// Shortest repeat interval, ms (AOSP `MIN_INTERVAL`).
const MIN_INTERVAL: i64 = 60_000;
/// The wall-clock timer's time with nothing due (ms; year 2255, below the kernel's limit).
const FAR: i64 = 9_000_000_000_000;

/// An alarm's clock: wall-clock or elapsed (the index of its timer).
#[derive(Clone, Copy, PartialEq, Eq)]
enum Clock {
    Rtc = 0,
    Elapsed = 1,
}

impl Clock {
    /// The clock of `AlarmManager` type `t`.
    fn of(t: i32) -> Option<Clock> {
        match t {
            0 | 1 => Some(Clock::Rtc),
            2 | 3 => Some(Clock::Elapsed),
            _ => None,
        }
    }

    /// Now, in ms of this clock.
    fn now(self) -> i64 {
        match self {
            Clock::Rtc => SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |d| d.as_millis() as i64),
            Clock::Elapsed => {
                let t = clock_gettime(ClockId::Monotonic);
                t.tv_sec * 1000 + t.tv_nsec / 1_000_000
            }
        }
    }
}

pub(crate) struct Alarm {
    /// The `PendingIntent` record it sends, and its token, held.
    pub record: Id,
    token: Id,
    /// Who set it: the record is sent for them.
    setter: Caller,
    clock: Clock,
    /// When, in ms of its clock.
    trigger: i64,
    /// Repeat interval in ms; 0 for none.
    interval: i64,
    /// For an alarm clock (`setAlarmClock`): its show intent's token, held (`None`: none).
    show: Option<Option<Id>>,
}

/// The alarms and the timers that fire them.
#[derive(Default)]
pub(crate) struct Alarms {
    list: Vec<Alarm>,
    /// Per [`Clock`], made on first use.
    timers: [Option<OwnedFd>; 2],
}

impl Alarm {
    /// The package that set it.
    pub fn setter_package(&self) -> &str {
        &self.setter.package
    }
}

impl Alarms {
    pub fn any(&self) -> bool {
        !self.list.is_empty()
    }
}

impl Broker {
    /// `ALARM_SET(operation, type, triggerAtMillis, intervalMillis, isAlarmClock,
    /// [showIntent])`: status (`RESULT_NOT_FOUND`: not a `PendingIntent` record, which the
    /// app keeps in its process; `RESULT_FAILED`: canceled; `RESULT_DENIED`: too many).
    pub(super) fn am_alarm_set(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let operation = r.object()?;
        let clock = Clock::of(r.int()?)?;
        let trigger = r.long()?;
        let interval = r.long()?;
        let show = match r.int()? {
            0 => None,
            _ => Some(r.object()?),
        };
        let status = |s: i32| Some(super::Writer::new().int(s).data.clone());
        let Some(record) = self.am_record_of(caller.conn, frame, operation) else {
            return status(RESULT_NOT_FOUND);
        };
        let Some(token) = self.am_pending_live(record) else {
            return status(RESULT_FAILED);
        };
        let uid = caller.uid;
        self.am_alarms_remove(|a| a.record == record && a.setter.uid == uid);
        if self
            .am
            .alarms
            .list
            .iter()
            .filter(|a| a.setter.uid == uid)
            .count()
            >= ALARMS_MAX
        {
            return status(RESULT_DENIED);
        }
        let show = show.map(|i| {
            let node = self
                .am_record_of(caller.conn, frame, i)
                .and_then(|x| self.am_pending_live(x));
            node.inspect(|&n| self.am_hold(n))
        });
        self.am_hold(token);
        if crate::verbose() {
            eprintln!(
                "I/droiduin-system: {} sets an alarm at {trigger} ({} clock, every {interval} ms)",
                caller.package,
                if clock == Clock::Rtc {
                    "wall"
                } else {
                    "elapsed"
                }
            );
        }
        self.am.alarms.list.push(Alarm {
            record,
            token,
            setter: caller.clone(),
            clock,
            trigger,
            interval: if interval > 0 {
                interval.max(MIN_INTERVAL)
            } else {
                0
            },
            show,
        });
        self.am_alarms_arm();
        status(RESULT_OK)
    }

    /// `ALARM_CANCEL(operation)`: the caller's alarms of that record go, all its alarms for
    /// a null one (`cancelAll`); status (`RESULT_NOT_FOUND`: not a record).
    pub(super) fn am_alarm_cancel(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let operation = r.object()?;
        let uid = caller.uid;
        let status = match operation.map(|_| self.am_record_of(caller.conn, frame, operation)) {
            None => {
                self.am_alarms_remove(|a| a.setter.uid == uid);
                RESULT_OK
            }
            Some(Some(record)) => {
                self.am_alarms_remove(|a| a.record == record && a.setter.uid == uid);
                RESULT_OK
            }
            Some(None) => RESULT_NOT_FOUND,
        };
        Some(super::Writer::new().int(status).data.clone())
    }

    /// `NEXT_ALARM_CLOCK()`: 1, the trigger time and the show intent of the earliest alarm
    /// clock; 0 for none.
    pub(super) fn am_next_alarm_clock(&mut self, caller: &Caller, txn: u64) {
        let next = self
            .am
            .alarms
            .list
            .iter()
            .filter_map(|a| a.show.map(|s| (a.trigger, s)))
            .min_by_key(|(t, _)| *t);
        let mut w = super::Writer::new();
        let object = match next {
            Some((trigger, show)) => {
                w.int(1).long(trigger).object(show.map(|_| 0));
                show.map(|n| self.object_for(caller.conn, n))
            }
            None => {
                w.int(0);
                None
            }
        };
        self.result(caller.conn, txn, protocol::OK, object, &w.data);
    }

    /// The alarm timers fired (or the wall clock was set): due alarms are sent, repeating
    /// ones set again, then `DATE_CHANGED` and `TIME_SET` when due (`time`).
    pub(in crate::broker) fn am_alarms_due(&mut self) {
        let mut buf = [0u8; 8];
        let mut set = false;
        for (i, t) in self.am.alarms.timers.iter().enumerate() {
            // The expiry count (or ECANCELED: the clock was set); the alarms say what is due.
            if let Some(t) = t {
                set |= rustix::io::read(t, &mut buf) == Err(rustix::io::Errno::CANCELED)
                    && i == Clock::Rtc as usize;
            }
        }
        let now = [Clock::Rtc.now(), Clock::Elapsed.now()];
        let (due, rest): (Vec<Alarm>, Vec<Alarm>) = std::mem::take(&mut self.am.alarms.list)
            .into_iter()
            .partition(|a| a.trigger <= now[a.clock as usize]);
        self.am.alarms.list = rest;
        for mut a in due {
            if crate::verbose() {
                eprintln!("I/droiduin-system: an alarm of {} fires", a.setter.package);
            }
            let now = now[a.clock as usize];
            let missed = match a.interval {
                0 => 0,
                interval => (now - a.trigger) / interval,
            };
            let count = i32::try_from(1 + missed).unwrap_or(i32::MAX);
            let sent = self.am_pending_fire(&a.setter, a.record, count) == RESULT_OK;
            if sent && a.interval > 0 && self.am_pending_live(a.record).is_some() {
                a.trigger += (missed + 1) * a.interval;
                self.am.alarms.list.push(a);
            } else {
                self.am_alarm_release(a);
            }
        }
        self.am_date_due(now[Clock::Rtc as usize]);
        if set {
            self.am_time_set();
        }
        self.am_alarms_arm();
    }

    /// Drops the alarms `matches` picks.
    pub(super) fn am_alarms_remove(&mut self, matches: impl Fn(&Alarm) -> bool) {
        if !self.am.alarms.list.iter().any(&matches) {
            return;
        }
        let (gone, kept): (Vec<Alarm>, Vec<Alarm>) = std::mem::take(&mut self.am.alarms.list)
            .into_iter()
            .partition(|a| matches(a));
        self.am.alarms.list = kept;
        for a in gone {
            self.am_alarm_release(a);
        }
        self.am_alarms_arm();
    }

    /// Lets go of what alarm `a` held.
    fn am_alarm_release(&mut self, a: Alarm) {
        if let Some(Some(show)) = a.show {
            self.unref(show);
        }
        self.unref(a.token);
    }

    /// Sets each clock's timer to its earliest alarm (the elapsed one disarmed with none).
    /// The wall-clock one stays armed, to report clock sets (`time`): for local midnight when
    /// `DATE_CHANGED` is wanted, else [`FAR`].
    pub(super) fn am_alarms_arm(&mut self) {
        self.am.time.midnight = self.am_next_midnight(Clock::Rtc.now());
        for clock in [Clock::Rtc, Clock::Elapsed] {
            let next = self
                .am
                .alarms
                .list
                .iter()
                .filter(|a| a.clock == clock)
                .map(|a| a.trigger)
                .min();
            let next = match clock {
                Clock::Rtc => Some(
                    next.into_iter()
                        .chain(self.am.time.midnight)
                        .min()
                        .unwrap_or(FAR),
                ),
                Clock::Elapsed => next,
            };
            let i = clock as usize;
            if next.is_none() && self.am.alarms.timers[i].is_none() {
                continue;
            }
            if self.am.alarms.timers[i].is_none() {
                match self.am_alarm_timer(clock) {
                    Ok(t) => self.am.alarms.timers[i] = Some(t),
                    Err(e) => {
                        eprintln!("W/droiduin-system: no alarm timer: {e}");
                        continue;
                    }
                }
            }
            // An absolute time of 0 disarms: a time already past is 1 ms after the epoch.
            let ms = next.map_or(0, |t| t.max(1));
            let value = Timespec {
                tv_sec: ms / 1000,
                tv_nsec: (ms % 1000) * 1_000_000,
            };
            let spec = Itimerspec {
                it_interval: Timespec {
                    tv_sec: 0,
                    tv_nsec: 0,
                },
                it_value: value,
            };
            let flags = match clock {
                Clock::Rtc => TimerfdTimerFlags::ABSTIME | TimerfdTimerFlags::CANCEL_ON_SET,
                Clock::Elapsed => TimerfdTimerFlags::ABSTIME,
            };
            if let Some(t) = &self.am.alarms.timers[i]
                && let Err(e) = timerfd_settime(t, flags, &spec)
            {
                eprintln!("W/droiduin-system: alarm timer not set: {e}");
            }
        }
    }

    /// A timer of `clock`, in the broker's epoll as [`ALARM_TIMER`].
    fn am_alarm_timer(&self, clock: Clock) -> rustix::io::Result<OwnedFd> {
        let id = match clock {
            Clock::Rtc => TimerfdClockId::Realtime,
            Clock::Elapsed => TimerfdClockId::Monotonic,
        };
        let t = timerfd_create(id, TimerfdFlags::CLOEXEC | TimerfdFlags::NONBLOCK)?;
        epoll::add(
            &self.epoll,
            t.as_fd(),
            epoll::EventData::new_u64(ALARM_TIMER),
            epoll::EventFlags::IN,
        )?;
        Ok(t)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn alarm_types_name_their_clock() {
        assert!(Clock::of(0) == Some(Clock::Rtc) && Clock::of(1) == Some(Clock::Rtc));
        assert!(Clock::of(2) == Some(Clock::Elapsed) && Clock::of(3) == Some(Clock::Elapsed));
        assert!(Clock::of(4).is_none());
        // The elapsed clock is the framework's (System.nanoTime: CLOCK_MONOTONIC).
        let a = Clock::Elapsed.now();
        assert!(a > 0 && Clock::Elapsed.now() >= a);
    }
}
