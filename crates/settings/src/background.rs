//! Background caching: whether `droiduin-system` keeps idle background app processes running
//! for a while, as Android keeps its cached processes, so the next broadcast, alarm or
//! provider request finds them warm. Off by default: each cached process is a whole JVM.
//! The hub's Developer page sets it; the broker reads it each time it would cache a process.
//! `Settings.Global "activity_manager_constants"` `max_cached_processes` and
//! `max_empty_time_millis` take precedence over it (for tests and developers).
//!
//! Keys: `droiduin.background_caching` (`"on"`, absent when off),
//! `droiduin.background_cached_processes` and `droiduin.background_cache_minutes` (absent at
//! their defaults).

use std::ops::RangeInclusive;

use crate::{Namespace, Store};

const ON: (Namespace, &str) = (Namespace::Droiduin, "background_caching");
const PROCESSES: (Namespace, &str) = (Namespace::Droiduin, "background_cached_processes");
const MINUTES: (Namespace, &str) = (Namespace::Droiduin, "background_cache_minutes");

/// The most processes cached at once by default.
pub const DEFAULT_PROCESSES: u32 = 4;
/// How long a process stays cached by default, in minutes.
pub const DEFAULT_MINUTES: u32 = 10;
/// The numbers of processes a user may choose.
pub const PROCESSES_RANGE: RangeInclusive<u32> = 1..=8;
/// The times a user may choose, in minutes.
pub const MINUTES_RANGE: RangeInclusive<u32> = 1..=60;

/// The background caching settings.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BackgroundCaching {
    pub on: bool,
    /// The most processes cached at once, within [`PROCESSES_RANGE`].
    pub processes: u32,
    /// How long each stays cached, in minutes, within [`MINUTES_RANGE`].
    pub minutes: u32,
}

impl Default for BackgroundCaching {
    fn default() -> Self {
        BackgroundCaching {
            on: false,
            processes: DEFAULT_PROCESSES,
            minutes: DEFAULT_MINUTES,
        }
    }
}

/// `key`'s number in `store`, clamped to `range`; `default` when absent or not a number.
fn number(
    store: &Store,
    (ns, key): (Namespace, &str),
    range: RangeInclusive<u32>,
    default: u32,
) -> u32 {
    store
        .get(ns, key)
        .and_then(|v| v.trim().parse::<u32>().ok())
        .map_or(default, |v| v.clamp(*range.start(), *range.end()))
}

impl Store {
    /// The background caching settings (see the [module docs](self)).
    pub fn background_caching(&self) -> BackgroundCaching {
        BackgroundCaching {
            on: self.get(ON.0, ON.1) == Some("on"),
            processes: number(self, PROCESSES, PROCESSES_RANGE, DEFAULT_PROCESSES),
            minutes: number(self, MINUTES, MINUTES_RANGE, DEFAULT_MINUTES),
        }
    }

    pub fn set_background_caching(&mut self, c: BackgroundCaching) {
        let (on, processes, minutes) = (c.on.then(|| "on".to_owned()), c.processes, c.minutes);
        self.set_or_remove(ON, on);
        let processes = processes.clamp(*PROCESSES_RANGE.start(), *PROCESSES_RANGE.end());
        self.set_or_remove(
            PROCESSES,
            (processes != DEFAULT_PROCESSES).then(|| processes.to_string()),
        );
        let minutes = minutes.clamp(*MINUTES_RANGE.start(), *MINUTES_RANGE.end());
        self.set_or_remove(
            MINUTES,
            (minutes != DEFAULT_MINUTES).then(|| minutes.to_string()),
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn off_by_default_and_round_trips() {
        let mut store = Store::default();
        assert_eq!(store.background_caching(), BackgroundCaching::default());
        assert!(!store.background_caching().on);
        let c = BackgroundCaching {
            on: true,
            processes: 2,
            minutes: 30,
        };
        store.set_background_caching(c);
        assert_eq!(store.background_caching(), c);
        store.set_background_caching(BackgroundCaching::default());
        assert_eq!(store.entries(Namespace::Droiduin).count(), 0);
    }

    #[test]
    fn numbers_are_clamped() {
        let mut store = Store::default();
        store.set(Namespace::Droiduin, "background_cached_processes", "100");
        store.set(Namespace::Droiduin, "background_cache_minutes", "x");
        let c = store.background_caching();
        assert_eq!(
            (c.processes, c.minutes),
            (*PROCESSES_RANGE.end(), DEFAULT_MINUTES)
        );
    }
}
