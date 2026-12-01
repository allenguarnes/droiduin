//! Returns the C library heap's free memory to the OS (`malloc_trim`) after the app was busy,
//! never while it sits idle. Replaces HotSpot's `-XX:TrimNativeHeapInterval`, whose thread
//! trims every interval for the life of the process: about half a wakeup a second in an app
//! that does nothing, which keeps a laptop's CPU from its deep idle states.
//!
//! Activity is a looper poll (`MessageQueue.nativePollOnce`, any thread's looper): every
//! message, frame, input event and Handler timer passes through one. The first poll after a
//! quiet spell wakes the trimmer; it trims [`AFTER`] later, again every [`AFTER`] while polls
//! keep coming (as the HotSpot thread did), and sleeps without a timeout once a whole
//! [`AFTER`] passed without one. What was freed after the last trim of a busy spell (C2's
//! compiler arenas, Skia's caches, the heap shrink on hide) is returned [`AFTER`] to twice that
//! after the spell's last poll. Native memory freed by threads that never poll a looper while
//! all loopers stay quiet waits for the next activity.

use std::{
    sync::{
        Condvar, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
    thread,
    time::Duration,
};

/// Delay from activity to the trim, and between trims while activity goes on (HotSpot's
/// interval before, measured for settled RSS: see `run::VM_FLAGS`).
const AFTER: Duration = Duration::from_secs(5);

/// Set by [`activity`], cleared by the trimmer when it starts a wait.
static ACTIVE: AtomicBool = AtomicBool::new(false);

struct Trimmer {
    /// True while the trimmer sleeps without a timeout, waiting for activity.
    parked: Mutex<bool>,
    wake: Condvar,
}

static TRIMMER: OnceLock<Trimmer> = OnceLock::new();

/// Records activity: the trimmer trims [`AFTER`] from now (or at its next interval). Cheap
/// when already recorded: one relaxed load, no lock, no allocation.
pub(crate) fn activity() {
    if ACTIVE.load(Ordering::Relaxed) || ACTIVE.swap(true, Ordering::AcqRel) {
        return;
    }
    let trimmer = TRIMMER.get_or_init(start);
    let parked = trimmer.parked.lock().unwrap_or_else(|e| e.into_inner());
    if *parked {
        trimmer.wake.notify_one();
    }
}

fn start() -> Trimmer {
    let spawned = thread::Builder::new().name("heap-trim".into()).spawn(run);
    if let Err(e) = spawned {
        eprintln!("W/droiduin: native heap trimmer not started: {e}");
    }
    Trimmer {
        parked: Mutex::new(false),
        wake: Condvar::new(),
    }
}

fn run() {
    let trimmer = TRIMMER.wait();
    loop {
        // Activity arrived (or continued): wait out the interval, then trim.
        ACTIVE.store(false, Ordering::Release);
        thread::sleep(AFTER);
        trim();
        let mut parked = trimmer.parked.lock().unwrap_or_else(|e| e.into_inner());
        // A poll during the interval: trim again after the next one. Otherwise sleep until
        // one comes; `activity` sets ACTIVE before it takes the lock, so none is missed.
        while !ACTIVE.load(Ordering::Acquire) {
            *parked = true;
            parked = trimmer.wake.wait(parked).unwrap_or_else(|e| e.into_inner());
        }
        *parked = false;
    }
}

fn trim() {
    // SAFETY: malloc_trim only takes the allocator's own locks; 0 keeps no padding.
    unsafe { libc::malloc_trim(0) };
}
