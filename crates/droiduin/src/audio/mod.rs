//! Audio for `android.media`: output (AudioTrack, SoundPool, MediaPlayer) and capture
//! (AudioRecord).
//!
//! Each Java player owns one [`Stream`](stream::Stream): a lock-free source (PCM ring, static
//! buffer or SoundPool mixer) that an audio thread pulls from. The backend is chosen once, the
//! first time anything plays, so apps that never play sound never connect:
//! - PipeWire (`pipewire.rs`): one connection per process on its own thread, one PipeWire
//!   stream per player in the player's own format; PipeWire resamples and mixes.
//! - Null sink (`null.rs`): consumes every playing stream at real-time rate on a thread that
//!   sleeps while nothing plays, so position and timestamp APIs still advance. Used when
//!   PipeWire is unreachable (logged once) or `DROIDUIN_AUDIO=null` (tests).
//!
//! A [`Capture`](capture::Capture) is a PipeWire input stream from the default source, or
//! paced silence when the app may only record privately or the backend is the null sink.

pub(crate) mod capture;
pub(crate) mod decode;
pub(crate) mod mixer;
mod null;
mod pipewire;
pub(crate) mod ring;
pub(crate) mod stream;

use std::sync::{Arc, OnceLock, atomic::AtomicU32, atomic::Ordering};

use capture::Capture;
use stream::Stream;

enum Backend {
    PipeWire(pipewire::Output),
    Null(null::Output),
}

static BACKEND: OnceLock<Backend> = OnceLock::new();

fn backend() -> &'static Backend {
    BACKEND.get_or_init(|| {
        if std::env::var_os("DROIDUIN_AUDIO").is_some_and(|v| v == "null") {
            return Backend::Null(null::Output::spawn());
        }
        match pipewire::Output::connect() {
            Ok(output) => Backend::PipeWire(output),
            Err(e) => {
                eprintln!("W/droiduin: audio: PipeWire unavailable ({e}); using a null sink");
                Backend::Null(null::Output::spawn())
            }
        }
    })
}

/// Asks the backend to pull from `stream` (after [`Stream::play`] or [`Stream::wake`] said so).
pub(crate) fn start(stream: &Arc<Stream>) {
    match backend() {
        Backend::PipeWire(output) => output.start(stream.clone()),
        Backend::Null(output) => output.start(stream.clone()),
    }
}

/// Asks the backend to stop pulling from a paused stream.
pub(crate) fn pause(stream: &Arc<Stream>) {
    if let Some(Backend::PipeWire(output)) = BACKEND.get() {
        output.pause(stream.id);
    }
}

/// Drops the backend's reference to `stream` (its PipeWire stream, if any).
pub(crate) fn remove(stream: &Stream) {
    match BACKEND.get() {
        Some(Backend::PipeWire(output)) => output.remove(stream.id),
        Some(Backend::Null(output)) => output.remove(stream.id),
        None => {}
    }
}

/// Whether a capture can record the real microphone: PipeWire is reachable (connects on
/// first use, so only call this for an app allowed to record).
pub(crate) fn can_capture() -> bool {
    matches!(backend(), Backend::PipeWire(_))
}

/// Starts or resumes a live capture.
pub(crate) fn start_capture(capture: &Arc<Capture>) {
    if let Some(Backend::PipeWire(output)) = BACKEND.get() {
        output.start_capture(capture.clone());
    }
}

/// Deactivates a live capture's PipeWire stream.
pub(crate) fn stop_capture(capture: &Capture) {
    if let Some(Backend::PipeWire(output)) = BACKEND.get() {
        output.stop_capture(capture.id);
    }
}

/// Drops the backend's reference to a live capture.
pub(crate) fn remove_capture(capture: &Capture) {
    if let Some(Backend::PipeWire(output)) = BACKEND.get() {
        output.remove(capture.id);
    }
}

/// A process-unique stream id.
pub(crate) fn next_id() -> u32 {
    static NEXT: AtomicU32 = AtomicU32::new(1);
    NEXT.fetch_add(1, Ordering::Relaxed)
}

/// `CLOCK_MONOTONIC` in nanoseconds (the base of `System.nanoTime` and PipeWire times).
pub(crate) fn monotonic_nanos() -> i64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: `ts` is a valid out-pointer.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) };
    ts.tv_sec * 1_000_000_000 + ts.tv_nsec
}
