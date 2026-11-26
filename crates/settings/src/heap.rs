//! An app's memory limit: the most its Java heap may grow to (the VM's `-Xmx`). Every app
//! gets [`DEFAULT_MB`], Android's `largeHeap` size, which phones give only to apps that ask
//! (others get 192-256 MB); the user may raise it per app ([`crate::Permissions`]'
//! `max_heap`), read at the app's next launch. The choices stop at a quarter of the
//! machine's RAM, the JVM's own default limit.

use std::fs;

/// The limit of apps without their own choice, in MB.
pub const DEFAULT_MB: u32 = 512;

/// The limits a user may choose, in MB.
pub const CHOICES_MB: [u32; 4] = [DEFAULT_MB, 1024, 2048, 4096];

/// The machine's RAM in MB (`MemTotal` in `/proc/meminfo`); `None` when unreadable.
pub fn ram_mb() -> Option<u64> {
    let info = fs::read_to_string("/proc/meminfo").ok()?;
    let line = info.lines().find(|l| l.starts_with("MemTotal:"))?;
    let kb: u64 = line.split_whitespace().nth(1)?.parse().ok()?;
    Some(kb >> 10)
}

/// The largest limit a machine with `ram_mb` allows: a quarter of it, never below the
/// default; any choice when the RAM is unknown.
fn ceiling(ram_mb: Option<u64>) -> u64 {
    ram_mb.map_or(u64::MAX, |ram| (ram / 4).max(DEFAULT_MB.into()))
}

/// The [`CHOICES_MB`] a machine with `ram_mb` allows (the default always).
pub fn choices(ram_mb: Option<u64>) -> impl Iterator<Item = u32> {
    let ceiling = ceiling(ram_mb);
    CHOICES_MB
        .into_iter()
        .filter(move |&mb| u64::from(mb) <= ceiling)
}

/// The limit an app that chose `chosen_mb` runs with on a machine with `ram_mb`: the
/// largest allowed choice up to it (a choice made on a bigger machine shrinks).
pub fn limit(chosen_mb: u32, ram_mb: Option<u64>) -> u32 {
    choices(ram_mb)
        .filter(|&mb| mb <= chosen_mb)
        .last()
        .unwrap_or(DEFAULT_MB)
}

/// "512 MB", "2 GB".
pub fn label(mb: u32) -> String {
    match mb % 1024 {
        0 => format!("{} GB", mb / 1024),
        _ => format!("{mb} MB"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn choices_stop_at_a_quarter_of_ram() {
        let all: Vec<_> = choices(None).collect();
        assert_eq!(all, CHOICES_MB);
        assert_eq!(choices(Some(64 << 10)).collect::<Vec<_>>(), CHOICES_MB);
        assert_eq!(
            choices(Some(8 << 10)).collect::<Vec<_>>(),
            [512, 1024, 2048]
        );
        // A 2 GB machine (or smaller) still gets the default.
        assert_eq!(choices(Some(1 << 10)).collect::<Vec<_>>(), [512]);
    }

    #[test]
    fn limit_shrinks_to_what_the_machine_allows() {
        assert_eq!(limit(DEFAULT_MB, Some(64 << 10)), 512);
        assert_eq!(limit(4096, Some(64 << 10)), 4096);
        assert_eq!(limit(4096, Some(8 << 10)), 2048);
        assert_eq!(limit(1024, None), 1024);
        // A value no choice matches (hand-edited) takes the next one down.
        assert_eq!(limit(1500, None), 1024);
        assert_eq!(limit(100, None), 512);
    }

    #[test]
    fn labels() {
        assert_eq!(label(512), "512 MB");
        assert_eq!(label(2048), "2 GB");
    }

    #[test]
    fn ram_is_read() {
        assert!(ram_mb().is_some_and(|mb| mb > 0));
    }
}
