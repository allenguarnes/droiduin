//! `droiduin.runtime.NativeStats` natives: who holds the process's native memory, for the
//! `droiduin.native_stats` diagnostic. Off by default; with the property set (read once, at
//! registration, before any app library loads) the app's own native allocations are counted
//! (`ndk::shim::malloc`) and the render thread publishes its GPU cache size
//! ([`publish_gpu_cache`]). Off, nothing here runs.
//!
//! The figures come from glibc (`mallinfo2(3)`: what all arenas obtained from the kernel, what
//! is in use, what is free but kept), Skia (its CPU resource and glyph caches, the GPU context's
//! resource cache, HARDWARE bitmaps' textures), the WebView frame buffers, and the kernel (`/proc/self/status` resident
//! anonymous, file and shared memory; `/proc/self/smaps` for how much of the arenas is
//! resident, since glibc still counts free memory it has returned to the kernel, with
//! `malloc_trim(3)` or by itself, as free and kept). Java adds bitmap pixels and the JVM's own
//! native memory tracking.

use std::{
    ffi::c_void,
    fs::File,
    os::unix::fs::FileExt,
    sync::atomic::{AtomicBool, AtomicI64, Ordering::Relaxed},
    time::Instant,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JLongArray},
    sys::jlong,
};

use crate::ndk::shim;

static ON: AtomicBool = AtomicBool::new(false);
/// The GPU context's resource cache bytes, as of the last frame (-1: no GPU context yet).
static GPU_CACHE: AtomicI64 = AtomicI64::new(-1);

/// Whether the diagnostic is on (the render thread publishes its GPU cache only then).
pub(crate) fn on() -> bool {
    ON.load(Relaxed)
}

/// The render thread's GPU resource cache size in bytes, after a frame or purge.
pub(crate) fn publish_gpu_cache(bytes: usize) {
    GPU_CACHE.store(bytes as i64, Relaxed);
}

/// Binds `NativeStats`'s natives and, with `droiduin.native_stats` set, starts counting;
/// nothing when the class path has no framework.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("droiduin/runtime/NativeStats") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let key = env.new_string("droiduin.native_stats")?;
    let value = env
        .call_static_method(
            "java/lang/System",
            "getProperty",
            "(Ljava/lang/String;)Ljava/lang/String;",
            &[(&key).into()],
        )?
        .l()?;
    if !value.is_null() {
        let value: String = env.get_string(&value.into())?.into();
        if !value.is_empty() && value != "0" {
            ON.store(true, Relaxed);
            shim::track_malloc();
        }
    }
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nSnapshot".into(),
                sig: "([J)V".into(),
                fn_ptr: snapshot as *mut c_void,
            },
            NativeMethod {
                name: "nTrim".into(),
                sig: "()J".into(),
                fn_ptr: trim as *mut c_void,
            },
        ],
    )
}

/// Fills `out` in `NativeStats.Field` order (bytes; -1 for a figure not available).
extern "system" fn snapshot<'l>(env: JNIEnv<'l>, _: JClass<'l>, out: JLongArray<'l>) {
    // SAFETY: mallinfo2(3) takes no arguments and returns a plain struct.
    let mi = unsafe { libc::mallinfo2() };
    let (anon, file, shmem) = resident();
    let figures = [
        shim::malloc_live_bytes().unwrap_or(-1),
        mi.arena as i64,
        mi.hblkhd as i64,
        mi.uordblks as i64,
        mi.fordblks as i64,
        mi.keepcost as i64,
        skia_safe::graphics::resource_cache_total_bytes_used() as i64,
        skia_safe::graphics::font_cache_used() as i64,
        GPU_CACHE.load(Relaxed),
        crate::webview::frames::mapped_bytes() as i64,
        anon,
        file,
        shmem,
        arenas_resident().unwrap_or(-1),
        super::graphics::hardware::gpu_bytes(),
    ];
    // A null or short array leaves its exception pending.
    let _ = env.set_long_array_region(&out, 0, &figures);
}

/// Runs `malloc_trim(0)`, returning the nanoseconds it took.
extern "system" fn trim<'l>(_: JNIEnv<'l>, _: JClass<'l>) -> jlong {
    let start = Instant::now();
    // SAFETY: malloc_trim(3) only returns free memory to the kernel.
    unsafe { libc::malloc_trim(0) };
    start.elapsed().as_nanos() as jlong
}

/// Resident anonymous, file-backed and shared memory in bytes (-1 each when unreadable).
fn resident() -> (i64, i64, i64) {
    let Ok(status) = std::fs::read_to_string("/proc/self/status") else {
        return (-1, -1, -1);
    };
    let field = |name: &str| {
        status
            .lines()
            .find_map(|l| l.strip_prefix(name))
            .and_then(|v| v.trim().strip_suffix("kB"))
            .and_then(|v| v.trim().parse::<i64>().ok())
            .map_or(-1, |kb| kb * 1024)
    };
    (field("RssAnon:"), field("RssFile:"), field("RssShmem:"))
}

/// The size and alignment of a heap of glibc's non-main arenas (`HEAP_MAX_SIZE`, 64-bit).
const HEAP_MAX: usize = 64 << 20;

/// Resident bytes of glibc's malloc arenas: the main arena's `[heap]` and the other arenas'
/// heaps, which are anonymous mappings at multiples of [`HEAP_MAX`] that start with glibc's
/// `heap_info` (checked, read through `/proc/self/mem` since another thread may unmap a heap
/// meanwhile). Blocks with their own mappings are not arenas and not counted. `None` when
/// the kernel's files are unreadable.
fn arenas_resident() -> Option<i64> {
    let smaps = std::fs::read_to_string("/proc/self/smaps").ok()?;
    let mem = File::open("/proc/self/mem").ok()?;
    let mut total = 0;
    let mut counted = false;
    for line in smaps.lines() {
        if let Some(kb) = line.strip_prefix("Rss:") {
            if std::mem::take(&mut counted) {
                let kb = kb.trim().strip_suffix("kB")?.trim();
                total += kb.parse::<i64>().ok()? * 1024;
            }
        } else if let Some((start, end, rest)) = mapping(line) {
            counted = rest.ends_with("[heap]")
                || (rest.starts_with("rw-p 00000000 00:00 0")
                    && rest.len() == "rw-p 00000000 00:00 0".len()
                    && is_arena_heap(&mem, start, end));
        }
    }
    Some(total)
}

/// The address range and the rest of an smaps mapping line (`start-end perms offset ...`).
fn mapping(line: &str) -> Option<(usize, usize, &str)> {
    let (range, rest) = line.split_once(' ')?;
    let (start, end) = range.split_once('-')?;
    let start = usize::from_str_radix(start, 16).ok()?;
    Some((start, usize::from_str_radix(end, 16).ok()?, rest.trim_end()))
}

/// Whether the writable anonymous mapping `start..end` is a heap of a non-main arena: its
/// `heap_info` (`ar_ptr`, `prev`, `size`, `mprotect_size`) says the heap is writable for
/// at least the mapping's length (glibc 2.44 leaves a page between the two, and the heap may
/// have grown since the kernel listed the mapping), or whole, when the next heap's mapping
/// follows and merged with it.
fn is_arena_heap(mem: &File, start: usize, end: usize) -> bool {
    if !start.is_multiple_of(HEAP_MAX) {
        return false;
    }
    let mut header = [0u8; 32];
    if mem.read_exact_at(&mut header, start as u64).is_err() {
        return false;
    }
    let word = |i: usize| usize::from_ne_bytes(header[i * 8..i * 8 + 8].try_into().unwrap());
    let (arena, prev, size, writable) = (word(0), word(1), word(2), word(3));
    let len = end - start;
    arena != 0
        && prev.is_multiple_of(HEAP_MAX)
        && size != 0
        && size <= writable
        && writable <= HEAP_MAX
        && (writable + (64 << 10) >= len || writable == HEAP_MAX)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn arenas_resident_follows_a_thread_arena() {
        // The figure is the whole process's, and which arena a new thread gets depends on
        // every other thread: the check runs alone, in a child process of this test binary.
        const ALONE: &str = "DROIDUIN_TEST_ARENAS_ALONE";
        if std::env::var_os(ALONE).is_none() {
            let status = std::process::Command::new(std::env::current_exe().unwrap())
                .args([
                    "--exact",
                    "natives::native_stats::tests::arenas_resident_follows_a_thread_arena",
                ])
                .args(["--test-threads=1", "--nocapture"])
                .env(ALONE, "1")
                .status()
                .unwrap();
            assert!(status.success());
            return;
        }
        // A thread other than the first allocates from an arena of its own; 32 MiB of small
        // blocks (below any mmap threshold) written to are resident there until freed and
        // trimmed.
        std::thread::spawn(|| {
            let blocks: Vec<Vec<u8>> = (0..32768).map(|_| vec![1u8; 1024]).collect();
            let held = arenas_resident().unwrap();
            drop(blocks);
            // SAFETY: malloc_trim(3) only returns free memory to the kernel.
            unsafe { libc::malloc_trim(0) };
            let trimmed = arenas_resident().unwrap();
            assert!(held - trimmed >= 16 << 20, "{held} -> {trimmed}");
        })
        .join()
        .unwrap();
    }

    #[test]
    fn mapping_lines() {
        let line = "7f1c00000000-7f1c00021000 rw-p 00000000 00:00 0 ";
        let (start, end, rest) = mapping(line).unwrap();
        assert_eq!((start, end), (0x7f1c_0000_0000, 0x7f1c_0002_1000));
        assert_eq!(rest, "rw-p 00000000 00:00 0");
        assert!(mapping("Rss:                 132 kB").is_none());
    }
}
