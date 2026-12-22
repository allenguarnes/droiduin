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
//! machine (`_WAKEUP` is the same as without). A repeating alarm's missed periods collapse into
//! one delivery, as on Android, whose `Intent.EXTRA_ALARM_COUNT` counts them (1 for an alarm on
//! time); intervals are at least [`MIN_INTERVAL`].
//!
//! Windows, as AOSP's `setImpl`: an exact alarm (`setExact*`, `setAlarmClock`) has none; an
//! inexact one (`set`, `setRepeating` and `setInexactRepeating` for apps targeting API 19+,
//! `setAndAllowWhileIdle`) may go off up to 75% of its interval, or of its time from now, later
//! ([`max_trigger_time`]: none under 10 s, at most an hour for a one-time alarm); `setWindow`'s
//! own window is at most a day and, for apps targeting API 31+, at least the smaller of 10
//! minutes and 75% of the time from now. Alarms are delivered as AOSP's `LazyAlarmStore`
//! batches them ([`next_delivery`]): at the end of the earliest alarm's window, or earlier
//! where the windows of the alarms that start by then end, with every alarm whose window has
//! started. Times compare on the elapsed clock, the wall-clock ones converted.
//!
//! An app's alarms also wait for App Standby (an app the user hasn't used lately gets fewer
//! an hour) and for the user's background restriction of the app (until it is opened):
//! `standby`. Both are asked when the timers are set and again before each delivery.
//!
//! Lifetime: the broker stays while alarms are set ([`Am::waiting`](super::Am::waiting)). The
//! alarm table outlives the broker: it is written to the prefix whenever it changes
//! ([`Prefix::alarms`](prefix::Prefix::alarms), see [`encode`]), and a broker restores it when
//! it starts, records and all (`pending`'s [`Saved`]), so a broker restart (`droiduin setup`
//! after an update, a crash) is no boot and apps don't set their alarms again. Alarms end as
//! Android's with a reboot: at the session's start ([`BOOT_COMPLETED`](super::BOOT_COMPLETED)
//! drops every alarm before apps set theirs again), and a table written before the machine
//! booted is not restored (its boot id differs). An alarm whose intents carry a binder or a
//! descriptor ends with the broker (rare: they can't outlive their process).
//!
//! `getNextAlarmClock` answers the earliest alarm clock of every app, as Android's for the user.

use std::{
    fs,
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

use super::{
    Caller, RESULT_DENIED, RESULT_FAILED, RESULT_NOT_FOUND, RESULT_OK,
    packages::SYSTEM_UID,
    parcel::{Reader, Writer},
    pending::Saved,
    standby::NEVER,
};
use crate::broker::{Broker, Id};

// Calls to the activity manager: `system::am`.
pub(crate) use system::am::{ALARM_CANCEL, ALARM_SET, NEXT_ALARM_CLOCK};

/// The epoll data of the alarm timers (connections use their id, never this).
pub(crate) const ALARM_TIMER: u64 = u64::MAX - 2;
/// Most alarms one uid has set (AOSP `MAX_ALARMS_PER_UID`).
const ALARMS_MAX: usize = 500;
/// Shortest repeat interval, ms (AOSP `MIN_INTERVAL`).
const MIN_INTERVAL: i64 = 60_000;
/// The shortest time ahead, or interval, an inexact alarm's window grows with (AOSP
/// `MIN_FUZZABLE_INTERVAL`).
const MIN_FUZZABLE_INTERVAL: i64 = 10_000;
/// The longest window `setWindow` gets, and the shortest it has for apps targeting API 31+ unless
/// 75% of its time ahead is shorter (AOSP `INTERVAL_DAY`, `MIN_WINDOW`).
const MAX_WINDOW: i64 = 86_400_000;
const MIN_WINDOW: i64 = 600_000;
const HOUR: i64 = 3_600_000;
/// `Build.VERSION_CODES.S`: from it the minimum window applies
/// (`ENFORCE_MINIMUM_WINDOW_ON_INEXACT_ALARMS`).
const SDK_S: u32 = 31;
/// `AlarmManager.FLAG_ALLOW_WHILE_IDLE` and `FLAG_ALLOW_WHILE_IDLE_UNRESTRICTED`: exempt from
/// App Standby.
const FLAGS_WHILE_IDLE: i32 = 1 << 2 | 1 << 3;
/// The wall-clock timer's time with nothing due (ms; year 2255, below the kernel's limit).
const FAR: i64 = 9_000_000_000_000;
/// The alarm table file's format ([`encode`]).
const TABLE_VERSION: i32 = 1;
/// [`encode`]'s show entry of an alarm that is no alarm clock, and of one with no show
/// intent.
const NO_CLOCK: i32 = -2;
const NO_SHOW: i32 = -1;

/// An alarm's clock: wall-clock or elapsed (the index of its timer).
#[derive(Clone, Copy, PartialEq, Eq)]
enum Clock {
    Rtc = 0,
    Elapsed = 1,
}

impl Clock {
    /// The clock of index `i` (its timer's).
    fn from_index(i: i32) -> Option<Clock> {
        match i {
            0 => Some(Clock::Rtc),
            1 => Some(Clock::Elapsed),
            _ => None,
        }
    }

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
    /// How much later it may go off, ms (0: exact).
    window: i64,
    /// Repeat interval in ms; 0 for none.
    interval: i64,
    /// `AlarmManager.FLAG_*`.
    flags: i32,
    /// For an alarm clock (`setAlarmClock`): its show intent's token, held (`None`: none).
    show: Option<Option<Id>>,
}

/// The alarms and the timers that fire them.
#[derive(Default)]
pub(crate) struct Alarms {
    list: Vec<Alarm>,
    /// Per [`Clock`], made on first use.
    timers: [Option<OwnedFd>; 2],
    /// The table as last written to the prefix ([`encode`]).
    written: Option<Vec<u8>>,
}

/// The machine's boot id: a table from another boot is not restored (its elapsed times
/// mean nothing now, and a boot ends alarms).
fn boot_id() -> String {
    fs::read_to_string("/proc/sys/kernel/random/boot_id")
        .unwrap_or_default()
        .trim()
        .to_owned()
}

/// One alarm as the table keeps it: the index of its record and of its show intent's.
struct SavedAlarm {
    record: usize,
    setter_uid: u32,
    setter: String,
    clock: Clock,
    trigger: i64,
    window: i64,
    interval: i64,
    flags: i32,
    /// [`NO_CLOCK`], [`NO_SHOW`], or the show intent record's index.
    show: i32,
}

/// The alarm table file: the format version, the boot id, the records (creator uid and
/// package, object count, and the registration's length and bytes, padded to 4), then the
/// alarms (record index, setter uid and package, clock index, trigger, window, interval,
/// flags, show), all in parcel encoding (little-endian ints and longs, UTF-16 strings).
fn encode(boot: &str, records: &[Saved], alarms: &[SavedAlarm]) -> Vec<u8> {
    let mut w = Writer::new();
    w.int(TABLE_VERSION).string(Some(boot));
    w.int(records.len() as i32);
    for x in records {
        w.int(x.creator_uid as i32)
            .string(Some(&x.creator))
            .int(x.objects as i32)
            .int(x.registration.len() as i32);
        w.data.extend_from_slice(&x.registration);
        while !w.data.len().is_multiple_of(4) {
            w.data.push(0);
        }
    }
    w.int(alarms.len() as i32);
    for a in alarms {
        w.int(a.record as i32)
            .int(a.setter_uid as i32)
            .string(Some(&a.setter))
            .int(a.clock as i32)
            .long(a.trigger)
            .long(a.window)
            .long(a.interval)
            .int(a.flags)
            .int(a.show);
    }
    w.data
}

/// Reads [`encode`]'s table, `None` when it doesn't read: its boot id, records and alarms.
fn decode(data: &[u8]) -> Option<(String, Vec<Saved>, Vec<SavedAlarm>)> {
    let mut r = Reader::new(data);
    if r.int()? != TABLE_VERSION {
        return None;
    }
    let boot = r.string()??;
    let count = |r: &mut Reader| usize::try_from(r.int()?).ok();
    let n = count(&mut r)?;
    let mut records = Vec::with_capacity(n.min(1024));
    for _ in 0..n {
        let creator_uid = r.int()? as u32;
        let creator = r.string()??;
        let objects = count(&mut r)?;
        let len = count(&mut r)?;
        let at = r.pos();
        let registration = data.get(at..at.checked_add(len)?)?.to_vec();
        r.skip_to((at + len).next_multiple_of(4))?;
        records.push(Saved {
            creator_uid,
            creator,
            objects,
            registration,
        });
    }
    let n = count(&mut r)?;
    let mut alarms = Vec::with_capacity(n.min(1024));
    for _ in 0..n {
        alarms.push(SavedAlarm {
            record: count(&mut r)?,
            setter_uid: r.int()? as u32,
            setter: r.string()??,
            clock: Clock::from_index(r.int()?)?,
            trigger: r.long()?,
            window: r.long()?,
            interval: r.long()?,
            flags: r.int()?,
            show: r.int()?,
        });
    }
    Some((boot, records, alarms))
}

impl Alarm {
    /// The package that set it.
    pub fn setter_package(&self) -> &str {
        &self.setter.package
    }

    /// Whether App Standby leaves it alone (AOSP `isExemptFromAppStandby`): an alarm clock,
    /// an allow-while-idle alarm, or the system's.
    fn standby_exempt(&self) -> bool {
        self.show.is_some() || self.flags & FLAGS_WHILE_IDLE != 0 || self.setter.uid == SYSTEM_UID
    }
}

/// The end of an inexact alarm's window at `trigger`, repeating every `interval` (0: once),
/// set at `now` (AOSP `maxTriggerTime`).
fn max_trigger_time(now: i64, trigger: i64, interval: i64) -> i64 {
    let futurity = match interval {
        0 => trigger - now,
        i => i,
    };
    let futurity = if futurity < MIN_FUZZABLE_INTERVAL {
        0
    } else {
        futurity
    };
    let end = trigger.saturating_add((0.75 * futurity as f64) as i64);
    match interval {
        0 => end.min(trigger.saturating_add(HOUR)),
        _ => end,
    }
}

/// The window of an alarm at `trigger` set at `now`, as asked (`AlarmManager.WINDOW_EXACT` 0,
/// `WINDOW_HEURISTIC` -1, or a length), for an app whose minimum window applies or not
/// (AOSP `setImpl`).
fn window_length(now: i64, trigger: i64, asked: i64, interval: i64, min_applies: bool) -> i64 {
    match asked {
        0 => 0,
        ..0 => max_trigger_time(now, trigger, interval) - trigger,
        MAX_WINDOW.. => MAX_WINDOW,
        _ => {
            let min = (((trigger - now) as f64 * 0.75) as i64).min(MIN_WINDOW);
            if min_applies && asked < min {
                min
            } else {
                asked
            }
        }
    }
}

/// When the next delivery is, from the alarms' windows (start, end), as AOSP's `LazyAlarmStore`
/// (`getNextDeliveryTime`): the end of the earliest-starting window, or earlier for the
/// windows that start by then.
fn next_delivery(windows: impl Iterator<Item = (i64, i64)>) -> Option<i64> {
    let mut all: Vec<(i64, i64)> = windows.collect();
    all.sort_unstable();
    let mut next = all.first()?.1;
    for &(start, end) in &all[1..] {
        if start > next {
            break;
        }
        next = next.min(end);
    }
    Some(next)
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
        // An older framework sends neither: exact.
        let asked_window = r.long().unwrap_or(0);
        let flags = r.int().unwrap_or(0);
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
        let interval = if interval > 0 {
            interval.max(MIN_INTERVAL)
        } else {
            0
        };
        let target_sdk = self
            .am
            .packages
            .by_uid(uid)
            .map_or(0, |p| p.index.target_sdk);
        let window = window_length(
            clock.now(),
            trigger,
            asked_window,
            interval,
            target_sdk >= SDK_S,
        );
        if crate::verbose() {
            let now = clock.now();
            eprintln!(
                "I/droiduin-system: {} sets an alarm at {trigger} ({} clock, in {} ms, window \
                 {asked_window} -> {window} ms, every {interval} ms, flags {flags:#x}{}): {}",
                caller.package,
                if clock == Clock::Rtc {
                    "wall"
                } else {
                    "elapsed"
                },
                trigger - now,
                if show.is_some() { ", alarm clock" } else { "" },
                self.am_pending_describe(record)
            );
        }
        self.am.alarms.list.push(Alarm {
            record,
            token,
            setter: caller.clone(),
            clock,
            trigger,
            window,
            interval,
            flags,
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
        let windows = self.am_alarm_windows(now);
        let elapsed = now[Clock::Elapsed as usize];
        let (due, rest): (Vec<_>, Vec<_>) = std::mem::take(&mut self.am.alarms.list)
            .into_iter()
            .zip(windows)
            .partition(|(_, w)| w.is_some_and(|(start, _)| start <= elapsed));
        self.am.alarms.list = rest.into_iter().map(|(a, _)| a).collect();
        for (mut a, _) in due {
            // Each delivery counts against the app's quota: the next may have to wait.
            if !a.standby_exempt() {
                let package = a.setter.package.clone();
                if self
                    .am_standby_floor(&package, elapsed)
                    .is_some_and(|f| f > elapsed)
                {
                    self.am.alarms.list.push(a);
                    continue;
                }
                self.am_standby_delivered(&package, elapsed);
            }
            if crate::verbose() {
                eprintln!(
                    "I/droiduin-system: an alarm of {} fires: {}",
                    a.setter.package,
                    self.am_pending_describe(a.record)
                );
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

    /// Sets both timers to the next delivery ([`next_delivery`]; the elapsed one disarmed
    /// with none). The wall-clock one stays armed, to report clock sets (`time`): for local
    /// midnight when `DATE_CHANGED` is wanted and earlier, else [`FAR`].
    pub(super) fn am_alarms_arm(&mut self) {
        let now = [Clock::Rtc.now(), Clock::Elapsed.now()];
        self.am.time.midnight = self.am_next_midnight(now[Clock::Rtc as usize]);
        let windows = self.am_alarm_windows(now);
        // On the elapsed clock; both timers are set for it, the wall-clock one so that a
        // delivery due during suspend comes on resume.
        let next = next_delivery(windows.into_iter().flatten());
        let offset = now[Clock::Rtc as usize] - now[Clock::Elapsed as usize];
        for clock in [Clock::Rtc, Clock::Elapsed] {
            let next = match clock {
                Clock::Rtc => Some(
                    next.map(|t| t.saturating_add(offset))
                        .into_iter()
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
        self.am_alarms_write();
    }

    /// Writes the alarm table to the prefix when it changed since it was last written (see
    /// the module docs).
    fn am_alarms_write(&mut self) {
        let Some(path) = self.am.packages.prefix().map(prefix::Prefix::alarms) else {
            return;
        };
        let mut records: Vec<Saved> = Vec::new();
        let mut ids: Vec<Id> = Vec::new();
        let mut index = |b: &Broker, id: Id| -> Option<usize> {
            if let Some(i) = ids.iter().position(|x| *x == id) {
                return Some(i);
            }
            records.push(b.am_pending_saved(id)?);
            ids.push(id);
            Some(ids.len() - 1)
        };
        let mut alarms = Vec::with_capacity(self.am.alarms.list.len());
        for a in &self.am.alarms.list {
            let Some(record) = index(self, a.record) else {
                continue;
            };
            let show = match a.show {
                None => NO_CLOCK,
                Some(None) => NO_SHOW,
                Some(Some(token)) => self
                    .nodes
                    .get(token)
                    .and_then(|n| n.record)
                    .and_then(|id| index(self, id))
                    .map_or(NO_SHOW, |i| i as i32),
            };
            alarms.push(SavedAlarm {
                record,
                setter_uid: a.setter.uid,
                setter: a.setter.package.clone(),
                clock: a.clock,
                trigger: a.trigger,
                window: a.window,
                interval: a.interval,
                flags: a.flags,
                show,
            });
        }
        let table = encode(&boot_id(), &records, &alarms);
        if self.am.alarms.written.as_ref() == Some(&table) {
            return;
        }
        let tmp = path.with_extension("tmp");
        let written = path
            .parent()
            .map_or(Ok(()), fs::create_dir_all)
            .and_then(|()| fs::write(&tmp, &table))
            .and_then(|()| fs::rename(&tmp, &path));
        if let Err(e) = written {
            eprintln!("W/droiduin-system: alarms not kept: {e}");
        }
        self.am.alarms.written = Some(table);
    }

    /// Restores the alarm table the broker before this one wrote (see the module docs), when
    /// the machine didn't boot since. The broker's start, before its timers are set.
    pub(in crate::broker) fn am_alarms_restore(&mut self) {
        let Some(path) = self.am.packages.prefix().map(prefix::Prefix::alarms) else {
            return;
        };
        let Ok(data) = fs::read(&path) else {
            return;
        };
        let Some((boot, saved, alarms)) = decode(&data) else {
            eprintln!("W/droiduin-system: the kept alarms don't read: they are dropped");
            return;
        };
        if boot != boot_id() {
            return;
        }
        let records: Vec<Option<Id>> = saved
            .into_iter()
            .map(|x| self.am_pending_restore(x))
            .collect();
        // A record's id and token.
        let live = |b: &Broker, i: usize| -> Option<(Id, Id)> {
            let id = records.get(i).copied().flatten()?;
            Some((id, b.am_pending_live(id)?))
        };
        let token = |b: &Broker, i: usize| live(b, i).map(|(_, node)| node);
        let mut restored = 0;
        for a in alarms {
            let Some((record, node)) = live(self, a.record) else {
                continue;
            };
            let show = match a.show {
                NO_CLOCK => None,
                i => Some(usize::try_from(i).ok().and_then(|i| token(self, i))),
            };
            self.am_hold(node);
            if let Some(Some(s)) = show {
                self.am_hold(s);
            }
            self.am.alarms.list.push(Alarm {
                record,
                token: node,
                setter: Caller {
                    conn: Id::from_u64(u64::MAX),
                    uid: a.setter_uid,
                    package: a.setter,
                },
                clock: a.clock,
                trigger: a.trigger,
                window: a.window,
                interval: a.interval,
                flags: a.flags,
                show,
            });
            restored += 1;
        }
        // Records no alarm took (it didn't read) go.
        for id in records.into_iter().flatten() {
            if let Some(node) = self.am_pending_live(id) {
                self.am_drop_unheld(node);
            }
        }
        // As read: written again only when it changes.
        self.am.alarms.written = Some(data);
        if restored > 0 {
            eprintln!("I/droiduin-system: {restored} alarms kept from the broker before");
        }
    }

    /// The session started (`BOOT_COMPLETED`): every alarm ends, as Android's with a reboot.
    pub(super) fn am_alarms_boot(&mut self) {
        self.am_alarms_remove(|_| true);
    }

    /// Each alarm's window (start, end) on the elapsed clock, `now` being each clock's now:
    /// its own, moved on by App Standby; `None` while it waits for its app to be opened
    /// (background restriction, or a bucket that allows none).
    fn am_alarm_windows(&mut self, now: [i64; 2]) -> Vec<Option<(i64, i64)>> {
        let offset = now[Clock::Rtc as usize] - now[Clock::Elapsed as usize];
        let elapsed = now[Clock::Elapsed as usize];
        let mut packages: Vec<String> = self
            .am
            .alarms
            .list
            .iter()
            .map(|a| a.setter.package.clone())
            .collect();
        packages.sort_unstable();
        packages.dedup();
        let names: Vec<&str> = packages.iter().map(String::as_str).collect();
        let restricted = self.am_background_restricted(&names);
        // Per package: held back by its background restriction, and App Standby's floor.
        let state: Vec<(bool, Option<i64>)> = packages
            .iter()
            .map(|p| {
                let held = restricted.contains(&p.as_str()) && !self.am_in_use(p);
                (held, self.am_standby_floor(p, elapsed))
            })
            .collect();
        let alarms = &self.am.alarms.list;
        alarms
            .iter()
            .map(|a| {
                let i = packages.binary_search(&a.setter.package).ok()?;
                let (held, floor) = state[i];
                // Alarm clocks and activities go off anyway (AOSP `isBackgroundRestricted`).
                if held && a.show.is_none() && !self.am_pending_is_activity(a.record) {
                    return None;
                }
                let floor = floor.filter(|_| !a.standby_exempt());
                if floor == Some(NEVER) {
                    return None;
                }
                let trigger = match a.clock {
                    Clock::Rtc => a.trigger.saturating_sub(offset),
                    Clock::Elapsed => a.trigger,
                };
                let start = trigger.max(floor.unwrap_or(i64::MIN));
                Some((start, trigger.saturating_add(a.window).max(start)))
            })
            .collect()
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

    #[test]
    fn inexact_windows_follow_aosp() {
        let now = 1_000_000;
        // Exact.
        assert_eq!(window_length(now, now + 90_000, 0, 0, true), 0);
        // Heuristic, once: 75% of the time ahead, at most an hour, none under 10 s ahead.
        assert_eq!(window_length(now, now + 90_000, -1, 0, true), 67_500);
        assert_eq!(window_length(now, now + 4 * HOUR, -1, 0, true), HOUR);
        assert_eq!(window_length(now, now + 9_000, -1, 0, true), 0);
        // Heuristic, repeating: 75% of the interval.
        assert_eq!(window_length(now, now, -1, 15 * 60_000, true), 675_000);
        // setWindow: at most a day; from API 31, at least min(10 min, 75% ahead).
        assert_eq!(window_length(now, now, 2 * MAX_WINDOW, 0, true), MAX_WINDOW);
        assert_eq!(window_length(now, now + HOUR, 1000, 0, true), MIN_WINDOW);
        assert_eq!(window_length(now, now + 60_000, 1000, 0, true), 45_000);
        assert_eq!(window_length(now, now + HOUR, 1000, 0, false), 1000);
    }

    #[test]
    fn deliveries_batch_as_the_lazy_alarm_store() {
        assert_eq!(next_delivery(std::iter::empty()), None);
        // One inexact alarm: at the end of its window.
        assert_eq!(next_delivery([(100, 175)].into_iter()), Some(175));
        // An exact one inside that window brings it forward; the inexact one goes with it.
        assert_eq!(
            next_delivery([(100, 175), (120, 120)].into_iter()),
            Some(120)
        );
        // One starting after the window doesn't.
        assert_eq!(
            next_delivery([(200, 200), (100, 175)].into_iter()),
            Some(175)
        );
    }
}
