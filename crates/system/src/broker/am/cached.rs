//! Cached processes: Android keeps an app process that nothing needs any more running, as a
//! cached process in an LRU list (AOSP `ProcessList`, `OomAdjuster`), so the next broadcast,
//! provider request or launch finds it warm; the oldest go when the list is full or memory
//! runs low. Here a background process that asks to exit with nothing under way
//! ([`DETACH_IDLE`]) is told to stay ([`DETACH_CACHED`]) and is cached: it counts as idle for
//! its package's other processes ([`Proc::idle`](super::Proc)), and the next work sent to it
//! takes it out of the list. A cached process is evicted ([`SCHEDULE_EXIT`]: it asks to exit
//! again, [`DETACH_EXIT`], and goes) when it has been cached for the empty time, when more
//! than the most cached processes are, the oldest first, and all of them when memory is low.
//! Isolated processes are never cached, as on Android, nor is a process whose activity task
//! ended: it asks to exit with [`DETACH_EXIT`] at once, as Android kills an app's processes
//! when the user removes its task (closing its window here).
//!
//! Off by default (each cached process is a whole JVM): the hub's Background caching
//! switch turns it on, with the most processes and how long each stays
//! ([`settings::BackgroundCaching`]); off, a process that asks to exit goes. `Settings.Global
//! "activity_manager_constants"` `max_cached_processes` (AOSP's key; 0 turns caching off, more
//! turns it on) and `max_empty_time_millis` take precedence (AOSP 15 no longer ends empty
//! processes by time, but its low-memory killer has a phone's memory pressure to go by).
//! Memory is low below [`LOW_MEMORY`] of `MemAvailable`.

use std::time::{Duration, Instant};

use settings::{BackgroundCaching, Namespace};

use super::SCHEDULE_EXIT;
use crate::broker::Broker;

/// `DETACH`'s argument: busy again, idle (may be cached), exiting (evicted, or its task
/// ended: not to be cached).
pub(super) const DETACH_BUSY: i32 = 0;
pub(super) const DETACH_IDLE: i32 = 1;
pub(super) const DETACH_EXIT: i32 = 2;
/// `DETACH`'s answers: stay (work is under way), exit, stay cached.
pub(super) const DETACH_STAY: i32 = 0;
pub(super) const DETACH_GRANTED: i32 = 1;
pub(super) const DETACH_CACHED: i32 = 2;

/// `MemAvailable` below which nothing is cached.
const LOW_MEMORY: u64 = 2 << 30;

/// The cache's limits: the most processes (0: caching is off), and how long each stays; from
/// `caching`, overridden by the `activity_manager_constants` `constants`.
fn limits(caching: BackgroundCaching, constants: Option<&str>) -> (usize, Duration) {
    let mut max = match caching.on {
        true => caching.processes as usize,
        false => 0,
    };
    let mut time = Duration::from_secs(u64::from(caching.minutes) * 60);
    for pair in constants.unwrap_or_default().split(',') {
        let Some((k, v)) = pair.split_once('=') else {
            continue;
        };
        let Ok(v) = v.trim().parse::<u64>() else {
            continue;
        };
        match k.trim() {
            "max_cached_processes" => max = usize::try_from(v).unwrap_or(usize::MAX),
            "max_empty_time_millis" => time = Duration::from_millis(v),
            _ => {}
        }
    }
    (max, time)
}

/// Whether memory is low: `MemAvailable` of `meminfo` (`/proc/meminfo`) under [`LOW_MEMORY`].
fn low_memory(meminfo: &str) -> bool {
    let available = meminfo.lines().find_map(|l| {
        let kb = l.strip_prefix("MemAvailable:")?.trim().strip_suffix("kB")?;
        kb.trim().parse::<u64>().ok()
    });
    available.is_some_and(|kb| kb * 1024 < LOW_MEMORY)
}

impl Broker {
    /// Caches process `key`, which asked to exit with nothing under way; whether it was (not
    /// when it is isolated, the cache holds none or memory is low).
    pub(super) fn am_cache(&mut self, key: &str) -> bool {
        let (max, time) = self.am_cache_limits();
        let low = std::fs::read_to_string("/proc/meminfo").is_ok_and(|m| low_memory(&m));
        let Some(p) = self.am.procs.get_mut(key) else {
            return false;
        };
        if max == 0 || time.is_zero() || low || p.uid.is_some() {
            return false;
        }
        p.idle = true;
        p.detaching = false;
        p.cached = Some(Instant::now() + time);
        if crate::verbose() {
            eprintln!("I/droiduin-system: {key} is cached");
        }
        self.am_cache_trim(Instant::now());
        true
    }

    /// Evicts the cached processes past their time by `now`, then the oldest past the most
    /// there may be.
    pub(super) fn am_cache_trim(&mut self, now: Instant) {
        let (max, _) = self.am_cache_limits();
        let mut cached: Vec<(Instant, String)> = self
            .am
            .procs
            .iter()
            .filter_map(|(key, p)| p.cached.map(|until| (until, key.clone())))
            .collect();
        // Newest first: those past the most are the oldest.
        cached.sort_unstable_by_key(|c| std::cmp::Reverse(c.0));
        for (i, (until, key)) in cached.into_iter().enumerate() {
            if until <= now || i >= max {
                self.am_evict(&key);
            }
        }
    }

    /// The cache's limits now (the settings are read each time: they change rarely, and
    /// caching is rarer).
    fn am_cache_limits(&self) -> (usize, Duration) {
        let store = self
            .am
            .packages
            .prefix()
            .and_then(|p| settings::Store::load(&settings::store_path(&p.root)).ok());
        let store = store.as_ref();
        limits(
            store
                .map(settings::Store::background_caching)
                .unwrap_or_default(),
            store.and_then(|s| s.get(Namespace::Global, "activity_manager_constants")),
        )
    }

    /// Tells cached process `key` to go: it asks to exit again ([`DETACH_EXIT`]).
    fn am_evict(&mut self, key: &str) {
        let Some(p) = self.am.procs.get_mut(key) else {
            return;
        };
        p.cached = None;
        let (Some(conn), Some(thread)) = (p.conn, p.thread) else {
            return;
        };
        if crate::verbose() {
            eprintln!("I/droiduin-system: {key} is evicted from the cache");
        }
        self.am_send(conn, thread, SCHEDULE_EXIT, &[], &[], None);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn limits_come_from_the_setting_then_activity_manager_constants() {
        let off = BackgroundCaching::default();
        let on = BackgroundCaching { on: true, ..off };
        let ten = Duration::from_secs(600);
        assert_eq!(limits(off, None), (0, ten));
        assert_eq!(limits(on, None), (4, ten));
        let c = BackgroundCaching {
            processes: 2,
            minutes: 1,
            ..on
        };
        assert_eq!(limits(c, None), (2, Duration::from_secs(60)));
        assert_eq!(
            limits(
                off,
                Some(
                    "background_settle_time=2000, max_cached_processes=1,max_empty_time_millis=3000"
                )
            ),
            (1, Duration::from_millis(3000))
        );
        // The empty time alone doesn't turn caching on; 0 processes turns it off.
        assert_eq!(limits(off, Some("max_empty_time_millis=3000")).0, 0);
        assert_eq!(limits(on, Some("max_cached_processes=0")).0, 0);
        assert_eq!(limits(on, Some("max_cached_processes=x")), (4, ten));
    }

    #[test]
    fn memory_is_low_below_the_threshold() {
        let info = |kb: u64| format!("MemTotal: 32000000 kB\nMemAvailable:   {kb} kB\n");
        assert!(low_memory(&info(1024 * 1024)));
        assert!(!low_memory(&info(8 * 1024 * 1024)));
        assert!(!low_memory("MemTotal: 1 kB\n"));
    }
}
