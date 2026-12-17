//! Gives a cached process's memory back on machines with little RAM, as Android's
//! `CachedAppOptimizer` compacts the processes it caches: the process keeps running with
//! nothing to do, and its private pages go to swap (zram on most desktops), from where the
//! next work faults back what it touches.
//!
//! Trimming alone frees next to nothing by then: [`crate::heap_trim`] already returned what
//! malloc kept and Skia's CPU caches are near empty, so what is resident is live (the VM's
//! heap and metadata, and the AOT cache's pages it relocated).
//!
//! Not for a hidden window, which AOSP doesn't compact either: the first frame after showing
//! it again took 67 ms instead of 4 (NewPipe, worst 118, zram), and more from a swap disk.
//!
//! Spec reference: AOSP `services/core/java/com/android/server/am/CachedAppOptimizer.java`
//! and `services/core/jni/com_android_server_am_CachedAppOptimizer.cpp` @ android-15.0.0_r36.

use std::{
    fs,
    ops::Range,
    sync::{Mutex, OnceLock},
    thread,
};

/// The most RAM of a machine that has little, in MB.
const LOW_RAM_MB: u64 = 8 << 10;

/// Anonymous memory below which paging out isn't worth it (AOSP's
/// `DEFAULT_COMPACT_FULL_RSS_THROTTLE_KB`).
const LEAST: usize = 12_000 << 10;

/// What anonymous memory must have changed by since the last time (AOSP's
/// `DEFAULT_COMPACT_FULL_DELTA_RSS_THROTTLE_KB`): a process woken often for little work
/// doesn't write the same pages to swap over and over.
const LEAST_CHANGE: usize = 8_000 << 10;

/// Resident anonymous bytes after the last [`page_out`]. Locked while one runs.
static AFTER_LAST: Mutex<Option<usize>> = Mutex::new(None);

/// Whether this machine has little RAM ([`LOW_RAM_MB`]).
pub(crate) fn low_ram() -> bool {
    static LOW: OnceLock<bool> = OnceLock::new();
    *LOW.get_or_init(|| settings::heap::ram_mb().is_some_and(|mb| mb <= LOW_RAM_MB))
}

/// This process was cached (`droiduin.app.AppThread`): on a machine with little RAM, pages it
/// out on a thread of its own (0.2-0.6 s of work).
pub(crate) fn cached() {
    if !low_ram() {
        return;
    }
    let spawned = thread::Builder::new()
        .name("mem-trim".into())
        .spawn(page_out);
    if let Err(e) = spawned {
        eprintln!("W/droiduin: cached process not paged out: {e}");
    }
}

fn page_out() {
    let mut last = AFTER_LAST.lock().unwrap_or_else(|e| e.into_inner());
    let Some(before) = anonymous() else {
        return;
    };
    if !worth(before, *last) {
        return;
    }
    // What can be freed need not go to swap.
    skia_safe::graphics::purge_all_caches();
    // SAFETY: malloc_trim only takes the allocator's own locks; 0 keeps no padding.
    unsafe { libc::malloc_trim(0) };
    let maps = match fs::read_to_string("/proc/self/maps") {
        Ok(maps) => maps,
        Err(e) => return eprintln!("W/droiduin: cached process not paged out: {e}"),
    };
    for range in maps.lines().filter_map(private_memory) {
        // SAFETY: MADV_PAGEOUT never changes what memory holds, whatever is mapped there by
        // now. It fails where it doesn't apply (device memory, a mapping gone since).
        unsafe { libc::madvise(range.start as *mut _, range.len(), libc::MADV_PAGEOUT) };
    }
    *last = anonymous();
    if crate::run::verbose() {
        eprintln!(
            "I/droiduin: cached: paged out, anonymous memory {} -> {} MB",
            before >> 20,
            last.unwrap_or(0) >> 20
        );
    }
}

/// Whether paging out `now` resident anonymous bytes is worth it, with `last` after the last
/// time.
fn worth(now: usize, last: Option<usize>) -> bool {
    now >= LEAST && last.is_none_or(|last| now.abs_diff(last) >= LEAST_CHANGE)
}

/// The addresses of a `/proc/<pid>/maps` line's mapping if it holds the process's own memory:
/// private, and either anonymous or a file mapped to be written to (the AOT cache, whose
/// pages the VM relocated). Other file pages are page cache, which the kernel reclaims.
fn private_memory(line: &str) -> Option<Range<usize>> {
    let mut fields = line.split_ascii_whitespace();
    let (range, perms) = (fields.next()?, fields.next()?);
    let inode = fields.nth(2)?;
    let private = perms.ends_with('p') && !perms.starts_with("---");
    if !private || (inode != "0" && !perms.contains('w')) {
        return None;
    }
    let (start, end) = range.split_once('-')?;
    let address = |s| usize::from_str_radix(s, 16).ok();
    Some(address(start)?..address(end)?)
}

/// Resident anonymous bytes of this process.
fn anonymous() -> Option<usize> {
    let status = fs::read_to_string("/proc/self/status").ok()?;
    let kb = status.lines().find_map(|l| l.strip_prefix("RssAnon:"))?;
    let kb: usize = kb.trim().strip_suffix("kB")?.trim().parse().ok()?;
    Some(kb << 10)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pages_out_private_memory_only() {
        let range = |line| private_memory(line).map(|r| (r.start, r.end));
        let own = Some((0x1000, 0x3000));
        assert_eq!(range("1000-3000 rw-p 00000000 00:00 0"), own);
        assert_eq!(range("1000-3000 rw-p 00000000 00:00 0    [heap]"), own);
        assert_eq!(range("1000-3000 rw-p 00001000 fe:01 42   /a/aot.aot"), own);
        assert_eq!(range("1000-3000 r-xp 00001000 fe:01 42   /lib/a.so"), None);
        assert_eq!(range("1000-3000 rw-s 00000000 00:05 7    /dev/dri/x"), None);
        assert_eq!(range("1000-3000 ---p 00000000 00:00 0"), None);
        assert_eq!(range(""), None);
    }

    #[test]
    fn skips_small_processes_and_small_changes() {
        let mb = |n: usize| n << 20;
        assert!(worth(mb(100), None));
        assert!(!worth(mb(5), None));
        assert!(!worth(mb(15), Some(mb(12))));
        assert!(worth(mb(40), Some(mb(12))));
    }

    #[test]
    fn reads_own_anonymous_memory() {
        assert!(anonymous().is_some_and(|bytes| bytes > 0));
    }
}
