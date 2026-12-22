//! Which apps' alarms may run now: App Standby (AOSP `AppStandbyController` and
//! `AlarmManagerService.adjustDeliveryTimeBasedOnBucketLocked`) and the user's background
//! restriction (AOSP `AppStateTracker`, the app op `RUN_ANY_IN_BACKGROUND` that Android's
//! "Allow background usage" switch denies). `alarms` asks both each time it sets its timers
//! and before each delivery.
//!
//! App Standby: an app's bucket comes from how long ago the user last used it, its last
//! foreground use: a window of it shown or hidden, or a user action on it (`background`'s
//! `VISIBILITY`; AOSP's `ACTIVITY_RESUMED`, `ACTIVITY_PAUSED` and `USER_INTERACTION` usage
//! events). The time is kept in the prefix ([`Prefix::app_usage`]), as AOSP keeps its usage
//! history across reboots; an app with none recorded counts as used when it was installed.
//! Within 12 hours it is Active, then Working set, Frequent (24 hours), Rare (48 hours) and
//! Restricted (8 days): AOSP's `DEFAULT_ELAPSED_TIME_THRESHOLDS` (its screen-on thresholds
//! are taken as met: a desktop has no screen-off time to subtract). An app in use now is
//! Active. Droiduin's system packages (preinstalled, microG) are exempted, as AOSP's system
//! and allowlisted apps; an app that declares an exact-alarm permission is at least Working
//! set and one holding background location at least Frequent (`getAppMinBucket`). There is
//! no usage prediction: AOSP without one (no Adaptive Battery) buckets the same way.
//!
//! A bucket allows so many alarm deliveries per hour (`DEFAULT_APP_STANDBY_QUOTAS`: Active
//! 720, Working set 10, Frequent 2, Rare 1; Restricted 1 a day); an alarm due over its app's
//! quota waits until the delivery that used the quota's first slot is an hour (a day) old.
//! Alarm clocks, allow-while-idle alarms and the system's are exempt
//! (`isExemptFromAppStandby`); the framework keeps `FLAG_ALLOW_WHILE_IDLE` only on the exact
//! alarms of apps holding an exact-alarm permission, as AOSP's alarm service does
//! (`android.app.AlarmManager`). Deliveries are counted in memory, as AOSP's
//! `AppWakeupHistory`.
//!
//! Background restriction: the user's "Background activity" choice for the app, else the
//! default for apps (`settings::Permissions::background_restricted`, read when asked). While
//! an app is restricted and not in use, its alarms wait (alarm clocks and activity alarms excepted, as
//! AOSP's `isBackgroundRestricted`) and go off when the user opens it, and the broker starts
//! none of its processes for broadcasts, service starts, `PendingIntent`s
//! ([`Broker::am_background_start_blocked`]) or ungranted `ContentProvider` queries from
//! other apps (`providers`); activity starts, bindings and URI-granted providers still start
//! it. An app's own work while it runs is its own, until its last window
//! is gone: then the app's supervisor ends its processes, after the same grace the broker
//! counts it in use for (`droiduin`'s `supervisor`).

use std::{
    collections::{HashMap, VecDeque},
    fs, io,
    path::Path,
    time::{SystemTime, UNIX_EPOCH},
};

use super::{SCHEDULE_RECEIVER, SCHEDULE_SEND_PENDING, SCHEDULE_START_SERVICE, key_parts};
use crate::broker::Broker;

const HOUR: i64 = 3_600_000;
const DAY: i64 = 24 * HOUR;
/// An app's alarms wait for good: its bucket allows none.
pub(super) const NEVER: i64 = i64::MAX;

/// App Standby buckets (`UsageStatsManager.STANDBY_BUCKET_*`), most allowed first.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
enum Bucket {
    Exempted,
    Active,
    WorkingSet,
    Frequent,
    Rare,
    Restricted,
    Never,
}

/// The time since its last use from which an app is in each bucket (AOSP
/// `DEFAULT_ELAPSED_TIME_THRESHOLDS` and `THRESHOLD_BUCKETS`).
const THRESHOLDS: [(i64, Bucket); 5] = [
    (0, Bucket::Active),
    (12 * HOUR, Bucket::WorkingSet),
    (DAY, Bucket::Frequent),
    (2 * DAY, Bucket::Rare),
    (8 * DAY, Bucket::Restricted),
];

/// AOSP `APP_STANDBY_WINDOW`: the quotas count deliveries in the last hour.
const WINDOW: i64 = HOUR;
/// AOSP `APP_STANDBY_RESTRICTED_WINDOW`: a Restricted app gets one a day.
const RESTRICTED_WINDOW: i64 = DAY;

/// Deliveries allowed per [`WINDOW`] (AOSP `DEFAULT_APP_STANDBY_QUOTAS`).
fn quota(bucket: Bucket) -> usize {
    match bucket {
        Bucket::Exempted | Bucket::Active => 720,
        Bucket::WorkingSet => 10,
        Bucket::Frequent => 2,
        Bucket::Rare | Bucket::Restricted => 1,
        Bucket::Never => 0,
    }
}

/// The bucket of an app last used `idle` ms ago (`None`: never).
fn bucket_after(idle: Option<i64>) -> Bucket {
    let Some(idle) = idle else {
        return Bucket::Never;
    };
    THRESHOLDS
        .iter()
        .rev()
        .find(|(t, _)| idle >= *t)
        .map_or(Bucket::Active, |(_, b)| *b)
}

/// The earliest elapsed time an alarm of an app in `bucket` may go off, after its quota's
/// `deliveries` (elapsed ms, oldest first); `None`: now ([`NEVER`]: not while in `bucket`).
fn floor(bucket: Bucket, deliveries: &VecDeque<i64>, now: i64) -> Option<i64> {
    if bucket == Bucket::Exempted {
        return None;
    }
    if bucket == Bucket::Restricted {
        return deliveries
            .back()
            .filter(|t| now - **t < RESTRICTED_WINDOW)
            .map(|t| t + RESTRICTED_WINDOW);
    }
    let quota = quota(bucket);
    let recent = deliveries.iter().rev().take_while(|t| now - **t < WINDOW);
    if recent.count() < quota {
        return None;
    }
    if quota == 0 {
        return Some(NEVER);
    }
    // The quota's first slot frees an hour after the quota-th last delivery.
    Some(deliveries[deliveries.len() - quota] + WINDOW)
}

/// Wall-clock now, ms.
fn wall_now() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as i64)
}

/// The App Standby state.
#[derive(Default)]
pub(crate) struct Standby {
    /// Each package's last foreground use (wall-clock ms), read from the prefix when first
    /// needed.
    used: Option<HashMap<String, i64>>,
    /// The deliveries counted against each package's quota (elapsed ms, oldest first), at
    /// most a day's.
    deliveries: HashMap<String, VecDeque<i64>>,
}

/// Reads a usage file: `<package>\t<ms>` lines.
fn read_usage(path: &Path) -> HashMap<String, i64> {
    let text = fs::read_to_string(path).unwrap_or_default();
    text.lines()
        .filter_map(|l| {
            let (p, t) = l.split_once('\t')?;
            Some((p.to_owned(), t.parse().ok()?))
        })
        .collect()
}

fn write_usage(path: &Path, used: &HashMap<String, i64>) -> io::Result<()> {
    let mut lines: Vec<String> = used.iter().map(|(p, t)| format!("{p}\t{t}\n")).collect();
    lines.sort();
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, lines.concat())?;
    fs::rename(tmp, path)
}

impl Broker {
    /// The user used `package` now (shown, hidden, or acted on): recorded in the prefix.
    pub(super) fn am_standby_used(&mut self, package: &str) {
        let path = self.am.packages.prefix().map(prefix::Prefix::app_usage);
        let used = self
            .am
            .standby
            .used
            .get_or_insert_with(|| path.as_deref().map(read_usage).unwrap_or_default());
        used.insert(package.to_owned(), wall_now());
        // Shown: launched, so not stopped (`prefix::stopped`).
        self.am.packages.unstop(package);
        if let Some(path) = path
            && let Err(e) = write_usage(&path, used)
        {
            eprintln!("W/droiduin-system: {package}'s use not recorded: {e}");
        }
    }

    /// `package`'s App Standby bucket now.
    fn am_standby_bucket(&mut self, package: &str) -> Bucket {
        if self.am_in_use(package) {
            return Bucket::Active;
        }
        let path = self.am.packages.prefix().map(prefix::Prefix::app_usage);
        let used = self
            .am
            .standby
            .used
            .get_or_insert_with(|| path.as_deref().map(read_usage).unwrap_or_default())
            .get(package)
            .copied();
        // A package the broker doesn't know (no prefix) has nothing to go by.
        let Some(p) = self.am.packages.get(package) else {
            return Bucket::Exempted;
        };
        if p.system() {
            return Bucket::Exempted;
        }
        let uses = |permission: &str| p.index.uses.iter().any(|u| u == permission);
        let min = if uses("android.permission.SCHEDULE_EXACT_ALARM")
            || uses("android.permission.USE_EXACT_ALARM")
        {
            Bucket::WorkingSet
        } else if self.am.packages.holds(
            p.uid,
            Some("android.permission.ACCESS_BACKGROUND_LOCATION"),
            None,
        ) {
            Bucket::Frequent
        } else {
            Bucket::Never
        };
        let installed = Some(p.install_time_ms() as i64).filter(|t| *t > 0);
        let last = used.max(installed);
        bucket_after(last.map(|t| (wall_now() - t).max(0))).min(min)
    }

    /// The earliest elapsed time (ms) an alarm of `package` that App Standby doesn't exempt
    /// may go off, `now` being elapsed now; `None`: now ([`NEVER`]: not while its bucket
    /// stays).
    pub(super) fn am_standby_floor(&mut self, package: &str, now: i64) -> Option<i64> {
        let bucket = self.am_standby_bucket(package);
        let none = VecDeque::new();
        let deliveries = self.am.standby.deliveries.get(package).unwrap_or(&none);
        floor(bucket, deliveries, now)
    }

    /// An alarm of `package` that App Standby doesn't exempt went off at elapsed `now`.
    pub(super) fn am_standby_delivered(&mut self, package: &str, now: i64) {
        let d = self
            .am
            .standby
            .deliveries
            .entry(package.to_owned())
            .or_default();
        while d.front().is_some_and(|t| now - *t >= RESTRICTED_WINDOW) {
            d.pop_front();
        }
        // A day's worth at most: no bucket counts more.
        if d.len() >= quota(Bucket::Active) {
            d.pop_front();
        }
        d.push_back(now);
    }

    /// Of `packages`, those whose background activity is restricted, by the user's choice for
    /// them or by default (an app needs no entry in the permissions file for that).
    pub(super) fn am_background_restricted<'a>(&self, packages: &[&'a str]) -> Vec<&'a str> {
        let Some(prefix) = self.am.packages.prefix().filter(|_| !packages.is_empty()) else {
            return Vec::new();
        };
        let user = settings::Permissions::load(&settings::permissions_path(&prefix.root))
            .unwrap_or_default();
        let installer = |p| self.am.packages.get(p)?.installer.as_deref();
        packages
            .iter()
            .copied()
            .filter(|p| user.background_restricted(p, installer(p)))
            .collect()
    }

    /// Whether `package` has its background activity restricted
    /// ([`Self::am_background_restricted`]).
    pub(super) fn am_is_background_restricted(&self, package: &str) -> bool {
        !self.am_background_restricted(&[package]).is_empty()
    }

    /// Whether starting process `key` now would only run background work of an app whose
    /// background activity is restricted, while the user doesn't use it: its queue holds
    /// nothing but broadcasts, service starts and `PendingIntent` sends.
    pub(super) fn am_background_start_blocked(&self, key: &str) -> bool {
        let (package, _) = key_parts(key);
        let only_background = self.am.procs.get(key).is_some_and(|p| {
            !p.queue.is_empty()
                && p.queue.iter().all(|o| {
                    matches!(
                        o.code,
                        SCHEDULE_RECEIVER | SCHEDULE_START_SERVICE | SCHEDULE_SEND_PENDING
                    )
                })
        });
        only_background && !self.am_in_use(package) && self.am_is_background_restricted(package)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn buckets_follow_the_time_since_last_use() {
        assert_eq!(bucket_after(None), Bucket::Never);
        assert_eq!(bucket_after(Some(0)), Bucket::Active);
        assert_eq!(bucket_after(Some(12 * HOUR - 1)), Bucket::Active);
        assert_eq!(bucket_after(Some(12 * HOUR)), Bucket::WorkingSet);
        assert_eq!(bucket_after(Some(DAY)), Bucket::Frequent);
        assert_eq!(bucket_after(Some(2 * DAY)), Bucket::Rare);
        assert_eq!(bucket_after(Some(8 * DAY)), Bucket::Restricted);
        // A minimum bucket lifts it (`min`).
        assert_eq!(
            bucket_after(Some(3 * DAY)).min(Bucket::WorkingSet),
            Bucket::WorkingSet
        );
    }

    #[test]
    fn quotas_defer_to_an_hour_after_the_slot_they_need() {
        let at = |ts: &[i64]| ts.iter().copied().collect::<VecDeque<i64>>();
        let now = 10 * HOUR;
        // Working set: 10 an hour.
        let nine = at(&[now - 50 * 60_000; 9]);
        assert_eq!(floor(Bucket::WorkingSet, &nine, now), None);
        let mut ten: Vec<i64> = (0..10).map(|i| now - 50 * 60_000 + i * 1000).collect();
        assert_eq!(
            floor(Bucket::WorkingSet, &at(&ten), now),
            Some(now - 50 * 60_000 + WINDOW)
        );
        // Older deliveries don't count.
        ten[0] = now - 2 * HOUR;
        assert_eq!(floor(Bucket::WorkingSet, &at(&ten), now), None);
        // Rare: one an hour, after the last.
        let one = at(&[now - 10 * 60_000]);
        assert_eq!(floor(Bucket::Rare, &one, now), Some(now + 50 * 60_000));
        assert_eq!(floor(Bucket::Frequent, &one, now), None);
        // Restricted: one a day.
        assert_eq!(floor(Bucket::Restricted, &at(&[]), now), None);
        let earlier = at(&[now - 5 * HOUR]);
        assert_eq!(
            floor(Bucket::Restricted, &earlier, now),
            Some(now + 19 * HOUR)
        );
        // Never: none at all; Exempted and Active: no limit worth the name.
        assert_eq!(floor(Bucket::Never, &at(&[]), now), Some(NEVER));
        assert_eq!(
            floor(Bucket::Active, &ten.iter().copied().collect(), now),
            None
        );
        assert_eq!(floor(Bucket::Exempted, &at(&[now; 800]), now), None);
    }

    #[test]
    fn usage_round_trips_through_its_file() {
        let dir = std::env::temp_dir().join(format!("droiduin-usage-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("app_usage");
        let used = HashMap::from([("com.a".to_owned(), 5), ("com.b".to_owned(), 1_800_000)]);
        write_usage(&path, &used).unwrap();
        assert_eq!(read_usage(&path), used);
        assert_eq!(
            fs::read_to_string(&path).unwrap(),
            "com.a\t5\ncom.b\t1800000\n"
        );
        fs::remove_dir_all(&dir).unwrap();
        assert!(read_usage(&path).is_empty());
    }
}
