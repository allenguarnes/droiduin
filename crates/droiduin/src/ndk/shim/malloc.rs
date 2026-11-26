//! Live-byte accounting of the app's native allocations, for the native memory statistics
//! (`droiduin.native_stats`, `natives/native_stats.rs`).
//!
//! Off by default, and then free: [`lookup`] answers nothing, so `malloc` and friends bind
//! straight to glibc's (`super::lookup` forwards them). On ([`track`], before any app library
//! loads), they bind to the wrappers here, which call glibc's and add or subtract
//! `malloc_usable_size(3)` of the block. No header is added, so blocks stay interchangeable
//! with glibc's: memory glibc itself allocates for the app (`strdup` is wrapped, but
//! `asprintf`, `getline`, `realpath(p, NULL)` are not) and the app then frees is subtracted
//! without having been added, and blocks the app hands to Droiduin or the host libraries to
//! free stay counted. Both are small next to what apps allocate, but the figure is an
//! estimate, and can drift either way over a long run.
//!
//! Counters are per-thread shards on separate cache lines, so threads that allocate at the
//! same time do not contend; [`live_bytes`] sums them.

use std::{
    cell::Cell,
    ffi::{c_char, c_int, c_void},
    sync::atomic::{AtomicBool, AtomicI64, AtomicUsize, Ordering::Relaxed},
};

static TRACK: AtomicBool = AtomicBool::new(false);

/// Number of counter shards (threads share one when there are more threads).
const SHARDS: usize = 64;

#[repr(align(64))]
struct Shard(AtomicI64);

static COUNTS: [Shard; SHARDS] = [const { Shard(AtomicI64::new(0)) }; SHARDS];
static NEXT_SHARD: AtomicUsize = AtomicUsize::new(0);

thread_local! {
    /// This thread's shard plus one (0: not assigned yet). No destructor, no allocation.
    static SHARD: Cell<usize> = const { Cell::new(0) };
}

/// Binds app libraries loaded from now on to the counting wrappers.
pub(crate) fn track() {
    TRACK.store(true, Relaxed);
}

/// Live bytes the app's native code has allocated through the shim, or `None` when not
/// tracking.
pub(crate) fn live_bytes() -> Option<i64> {
    TRACK
        .load(Relaxed)
        .then(|| COUNTS.iter().map(|s| s.0.load(Relaxed)).sum())
}

/// The counting wrapper for `name`, when tracking.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    if !TRACK.load(Relaxed) {
        return None;
    }
    Some(match name {
        b"malloc" => malloc as *const () as usize,
        b"calloc" => calloc as *const () as usize,
        b"realloc" => realloc as *const () as usize,
        b"reallocarray" => reallocarray as *const () as usize,
        b"free" => free as *const () as usize,
        b"memalign" => memalign as *const () as usize,
        b"aligned_alloc" => aligned_alloc as *const () as usize,
        b"posix_memalign" => posix_memalign as *const () as usize,
        b"valloc" => valloc as *const () as usize,
        b"pvalloc" => pvalloc as *const () as usize,
        b"strdup" => strdup as *const () as usize,
        b"strndup" => strndup as *const () as usize,
        _ => return None,
    })
}

fn add(bytes: i64) {
    let i = SHARD.with(|s| {
        let i = s.get();
        if i != 0 {
            return i - 1;
        }
        let i = NEXT_SHARD.fetch_add(1, Relaxed) % SHARDS;
        s.set(i + 1);
        i
    });
    COUNTS[i].0.fetch_add(bytes, Relaxed);
}

/// Counts a new block; returns it.
fn added(p: *mut c_void) -> *mut c_void {
    if !p.is_null() {
        // SAFETY: a live block glibc's allocator returned.
        add(unsafe { libc::malloc_usable_size(p) } as i64);
    }
    p
}

fn removed(p: *mut c_void) {
    if !p.is_null() {
        // SAFETY: the caller's live block (glibc's allocator's, as every block here is).
        add(-(unsafe { libc::malloc_usable_size(p) } as i64));
    }
}

unsafe extern "C" fn malloc(size: usize) -> *mut c_void {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::malloc(size) })
}

unsafe extern "C" fn calloc(n: usize, size: usize) -> *mut c_void {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::calloc(n, size) })
}

unsafe extern "C" fn realloc(p: *mut c_void, size: usize) -> *mut c_void {
    // SAFETY: `p` is null or the app's live block.
    let old = if p.is_null() {
        0
    } else {
        unsafe { libc::malloc_usable_size(p) }
    };
    // SAFETY: forwards the app's call.
    let q = unsafe { libc::realloc(p, size) };
    // A failed realloc leaves `p` alone; realloc(p, 0) frees it and returns null.
    if !q.is_null() || size == 0 {
        add(-(old as i64));
    }
    added(q)
}

unsafe extern "C" fn reallocarray(p: *mut c_void, n: usize, size: usize) -> *mut c_void {
    let Some(bytes) = n.checked_mul(size) else {
        // SAFETY: errno is thread-local.
        unsafe { *libc::__errno_location() = libc::ENOMEM };
        return std::ptr::null_mut();
    };
    // SAFETY: forwards the app's call.
    unsafe { realloc(p, bytes) }
}

unsafe extern "C" fn free(p: *mut c_void) {
    removed(p);
    // SAFETY: forwards the app's call.
    unsafe { libc::free(p) }
}

unsafe extern "C" fn memalign(align: usize, size: usize) -> *mut c_void {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::memalign(align, size) })
}

unsafe extern "C" fn aligned_alloc(align: usize, size: usize) -> *mut c_void {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::aligned_alloc(align, size) })
}

unsafe extern "C" fn posix_memalign(out: *mut *mut c_void, align: usize, size: usize) -> c_int {
    // SAFETY: forwards the app's call.
    let r = unsafe { libc::posix_memalign(out, align, size) };
    if r == 0 {
        // SAFETY: on success glibc stored the block in `*out`.
        added(unsafe { *out });
    }
    r
}

/// x86_64's page size, which `valloc` and `pvalloc` align to.
const PAGE: usize = 4096;

unsafe extern "C" fn valloc(size: usize) -> *mut c_void {
    // SAFETY: forwards the app's call; valloc is memalign to the page size.
    added(unsafe { libc::memalign(PAGE, size) })
}

unsafe extern "C" fn pvalloc(size: usize) -> *mut c_void {
    // SAFETY: as valloc, of the size rounded up to whole pages.
    added(unsafe { libc::memalign(PAGE, size.div_ceil(PAGE).max(1) * PAGE) })
}

unsafe extern "C" fn strdup(s: *const c_char) -> *mut c_char {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::strdup(s) }.cast()).cast()
}

unsafe extern "C" fn strndup(s: *const c_char, n: usize) -> *mut c_char {
    // SAFETY: forwards the app's call.
    added(unsafe { libc::strndup(s, n) }.cast()).cast()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn counts_live_bytes() {
        track();
        let before = live_bytes().unwrap();
        // SAFETY: plain allocator calls on blocks this test owns.
        unsafe {
            let a = malloc(1000);
            let b = calloc(10, 100);
            let c = realloc(a, 5000);
            let mut d = std::ptr::null_mut();
            assert_eq!(posix_memalign(&mut d, 64, 300), 0);
            let s = strdup(c"hello".as_ptr());
            assert!(live_bytes().unwrap() - before >= 1000 + 5000 + 300 + 6);
            for p in [b, c, d, s.cast()] {
                free(p);
            }
        }
        // Other tests in this process may allocate through the wrappers too, but never here.
        assert_eq!(live_bytes().unwrap(), before);
    }
}
