//! Whether the app is playing media, across its processes: a hidden window of an app that
//! plays audio or video keeps its Activities started (`droiduin.app.ActivityTask`), as desktop
//! users keep music and videos playing in minimized windows.
//!
//! Two signals, either one enough:
//! - **Audible output**: a streaming player (AudioTrack `MODE_STREAM`, MediaPlayer, OpenSL ES,
//!   AAudio: a ring source, [`crate::audio::stream`]) rendered non-silent frames. Static
//!   AudioTracks and SoundPool (short UI and game sounds) don't count, nor do streams that
//!   only play silence (game engines keep theirs open) or play at volume zero. The audio
//!   thread stamps the time ([`audible`]).
//! - **A playing media session**: a `MediaSession` that is active with a `PlaybackState` whose
//!   `isActive()` holds (playing, buffering, seeking, skipping), so a network stall or a track
//!   change of a player with a session doesn't count as stopped ([`set_session`]).
//!
//! The state lives in one shared anonymous page that the supervisor maps before it forks the
//! app's processes ([`share`]), so a service process that plays tells the main process, which
//! owns the windows. Session claims are per process id, and a claim whose process is gone no
//! longer counts. Isolated processes ([`unshare`]) and processes started without a supervisor
//! keep a private copy.

use std::sync::{
    OnceLock,
    atomic::{AtomicI32, AtomicI64, Ordering},
};

/// Processes that can claim a playing session at once.
const SLOTS: usize = 16;
/// How often the audio thread restamps [`Shared::audible`] while it stays audible.
const STAMP_EVERY_NANOS: i64 = 100_000_000;

#[repr(C)]
struct Shared {
    /// `CLOCK_MONOTONIC` time of the last audible render; 0: never.
    audible: AtomicI64,
    /// Ids of processes with a playing session; 0: free.
    sessions: [AtomicI32; SLOTS],
}

impl Shared {
    const fn new() -> Self {
        Self {
            audible: AtomicI64::new(0),
            sessions: [const { AtomicI32::new(0) }; SLOTS],
        }
    }
}

static LOCAL: Shared = Shared::new();
static SHARED: OnceLock<&'static Shared> = OnceLock::new();

fn shared() -> &'static Shared {
    SHARED.get().copied().unwrap_or(&LOCAL)
}

/// Maps the page the app's processes share; called by the supervisor before its first fork.
/// Without it (the mapping failed) each process only knows its own playback.
pub(crate) fn share() {
    // SAFETY: a fresh anonymous mapping of the struct's size; zeroed memory is a valid
    // `Shared` (atomics only), and it is never unmapped ([`unshare`] replaces it in place).
    let page = unsafe {
        libc::mmap(
            std::ptr::null_mut(),
            size_of::<Shared>(),
            libc::PROT_READ | libc::PROT_WRITE,
            libc::MAP_SHARED | libc::MAP_ANONYMOUS,
            -1,
            0,
        )
    };
    if page == libc::MAP_FAILED {
        eprintln!(
            "W/droiduin: no shared playback state: {}",
            std::io::Error::last_os_error()
        );
        return;
    }
    // SAFETY: see above; the mapping lives for the rest of the process.
    let _ = SHARED.set(unsafe { &*page.cast::<Shared>() });
}

/// An isolated process (no access to the app's other processes) drops the shared page and
/// keeps its own state.
pub(crate) fn unshare() {
    if let Some(page) = SHARED.get() {
        // `SHARED` keeps pointing at the page, so it is replaced, not unmapped.
        // SAFETY: maps a private zero page over exactly the range `share` mapped, so `SHARED`
        // still points at valid zeroed memory, now this process's alone.
        unsafe {
            libc::mmap(
                std::ptr::from_ref::<Shared>(page).cast_mut().cast(),
                size_of::<Shared>(),
                libc::PROT_READ | libc::PROT_WRITE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS | libc::MAP_FIXED,
                -1,
                0,
            );
        }
    }
}

/// A streaming player rendered `frames` (in the output format, after volume and effects) at
/// `now_nanos`: stamps the time when any of them is not silent. Audio thread; no allocation,
/// no locks, and a shared write at most every [`STAMP_EVERY_NANOS`].
pub(crate) fn audible(frames: &[u8], now_nanos: i64) {
    shared().audible(frames, now_nanos);
}

/// This process has a playing media session, or none any more.
pub(crate) fn set_session(playing: bool) {
    // SAFETY: getpid(2) has no preconditions.
    shared().set_session(unsafe { libc::getpid() }, playing);
}

/// Nanoseconds since the app last played media at `now_nanos`: 0 while a session of a live
/// process plays, `i64::MAX` if nothing ever played.
pub(crate) fn quiet_nanos(now_nanos: i64) -> i64 {
    shared().quiet_nanos(now_nanos)
}

impl Shared {
    fn audible(&self, frames: &[u8], now_nanos: i64) {
        if now_nanos - self.audible.load(Ordering::Relaxed) < STAMP_EVERY_NANOS {
            return;
        }
        if frames.iter().any(|&b| b != 0) {
            self.audible.store(now_nanos, Ordering::Relaxed);
        }
    }

    fn set_session(&self, pid: i32, playing: bool) {
        let mine = self
            .sessions
            .iter()
            .find(|s| s.load(Ordering::SeqCst) == pid);
        match (playing, mine) {
            (true, None) => {
                if !self.sessions.iter().any(|s| {
                    s.compare_exchange(0, pid, Ordering::SeqCst, Ordering::SeqCst)
                        .is_ok()
                }) {
                    eprintln!("W/droiduin: playback: no free session slot");
                }
            }
            (false, Some(slot)) => {
                let _ = slot.compare_exchange(pid, 0, Ordering::SeqCst, Ordering::SeqCst);
            }
            _ => {}
        }
    }

    fn quiet_nanos(&self, now_nanos: i64) -> i64 {
        for slot in &self.sessions {
            let pid = slot.load(Ordering::SeqCst);
            if pid == 0 {
                continue;
            }
            if alive(pid) {
                return 0;
            }
            // Gone without withdrawing its claim (it crashed or was killed).
            let _ = slot.compare_exchange(pid, 0, Ordering::SeqCst, Ordering::SeqCst);
        }
        match self.audible.load(Ordering::Relaxed) {
            0 => i64::MAX,
            at => (now_nanos - at).max(0),
        }
    }
}

fn alive(pid: i32) -> bool {
    // SAFETY: kill(2) with signal 0 only checks that the process exists.
    let found = unsafe { libc::kill(pid, 0) } == 0;
    found || std::io::Error::last_os_error().raw_os_error() == Some(libc::EPERM)
}

#[cfg(test)]
mod tests {
    use super::*;

    const S: i64 = 1_000_000_000;

    #[test]
    fn only_audible_frames_count_and_the_stamp_is_throttled() {
        let state = Shared::new();
        let base = 100 * S;
        assert_eq!(state.quiet_nanos(base), i64::MAX);
        state.audible(&[0; 64], base);
        assert_eq!(state.quiet_nanos(base), i64::MAX, "silence is not playing");
        let mut frames = [0u8; 64];
        frames[40] = 1;
        state.audible(&frames, base);
        assert_eq!(state.quiet_nanos(base + 2 * S), 2 * S);
        state.audible(&frames, base + STAMP_EVERY_NANOS / 2);
        assert_eq!(state.quiet_nanos(base + S), S);
        state.audible(&frames, base + S / 2);
        assert_eq!(state.quiet_nanos(base + S), S / 2);
    }

    #[test]
    fn a_playing_session_of_a_live_process_counts_until_withdrawn() {
        let state = Shared::new();
        let me = std::process::id() as i32;
        let claims = || {
            state
                .sessions
                .iter()
                .filter(|s| s.load(Ordering::SeqCst) != 0)
                .count()
        };
        state.set_session(me, true);
        state.set_session(me, true);
        assert_eq!(claims(), 1, "one claim per process");
        assert_eq!(state.quiet_nanos(9 * S), 0);
        state.set_session(me, false);
        assert_eq!(state.quiet_nanos(9 * S), i64::MAX);
        // A claim whose process is gone is dropped.
        state.set_session(i32::MAX, true);
        assert_eq!(state.quiet_nanos(9 * S), i64::MAX);
        assert_eq!(claims(), 0);
    }
}
