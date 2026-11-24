//! One input stream (AudioRecord): captured PCM handed from the audio thread to a Java reader.
//!
//! A live capture is a PipeWire input stream (`pipewire.rs`) whose real-time callback pushes
//! whole frames into a [`ByteRing`]; the reader copies them out, so samples move once each
//! way. A silent capture ("Allow privately", or no PipeWire) has no audio thread and never
//! opens a device: the reader hands out zeros as fast as the stream's rate says they were
//! captured since recording started, so it is paced like a real microphone. When the reader
//! falls behind by more than the buffer, a live capture drops the newest frames (an overrun)
//! and a silent one the oldest.
//!
//! Java serializes readers and holds the read lock across [`Capture::start`], so the reader is
//! the ring's single consumer; the audio thread is its single producer.

use std::{
    sync::atomic::{AtomicBool, AtomicI64, AtomicU8, AtomicU32, AtomicU64, Ordering},
    thread,
    time::Duration,
};

use super::{
    monotonic_nanos,
    ring::ByteRing,
    stream::{Clock, Format},
};

/// Record states; the first two match `AudioRecord.RECORDSTATE_*`.
pub(crate) const STOPPED: u8 = 1;
pub(crate) const RECORDING: u8 = 3;
const RELEASED: u8 = 5;

/// Zeros for silent reads, aligned so typed views of them are valid.
#[repr(C, align(16))]
struct Zeros([u8; 4096]);
static ZEROS: Zeros = Zeros([0; 4096]);

/// `AudioManager.setMicrophoneMute`: live captures record silence while set.
static MUTED: AtomicBool = AtomicBool::new(false);

pub(crate) fn set_muted(muted: bool) {
    MUTED.store(muted, Ordering::Relaxed);
}

pub(crate) struct Capture {
    pub(crate) id: u32,
    pub(crate) format: Format,
    /// Frames per PipeWire quantum the stream asks for.
    pub(crate) latency_frames: u32,
    /// A PipeWire capture; otherwise silence.
    pub(crate) live: bool,
    /// Voice communication (`media.role` Communication).
    pub(crate) communication: bool,
    ring: ByteRing,
    state: AtomicU8,
    /// Bumped by stop/release to wake a blocked reader.
    epoch: AtomicU32,
    /// Frames captured since recording started (live: pushed, dropped ones included; silent:
    /// handed out or skipped).
    captured: AtomicU64,
    /// When recording started (silent pacing).
    started: AtomicI64,
    /// Live: frames captured by the last callback and its time.
    clock: Clock,
}

impl Capture {
    pub(crate) fn new(
        id: u32,
        format: Format,
        buffer_bytes: usize,
        latency_frames: u32,
        live: bool,
        communication: bool,
    ) -> Self {
        let fb = format.frame_bytes();
        Self {
            id,
            format,
            latency_frames,
            live,
            communication,
            ring: ByteRing::new((buffer_bytes / fb).max(16) * fb),
            state: AtomicU8::new(STOPPED),
            epoch: AtomicU32::new(0),
            captured: AtomicU64::new(0),
            started: AtomicI64::new(0),
            clock: Clock::new(),
        }
    }

    pub(crate) fn state(&self) -> u8 {
        self.state.load(Ordering::SeqCst)
    }

    fn capacity_frames(&self) -> u64 {
        (self.ring.capacity() / self.format.frame_bytes()) as u64
    }

    // ---- producer (live: the PipeWire data thread) ----

    /// Queues captured bytes (whole frames are kept) taken at `now_nanos`.
    pub(crate) fn push(&self, data: &[u8], now_nanos: i64) {
        if self.state.load(Ordering::SeqCst) != RECORDING {
            return;
        }
        let fb = self.format.frame_bytes();
        let whole = data.len() / fb * fb;
        // A full ring drops the rest (an overrun).
        if MUTED.load(Ordering::Relaxed) {
            let chunk = ZEROS.0.len() / fb * fb;
            let mut left = whole;
            while left > 0 {
                let k = left.min(chunk);
                self.ring.push(&ZEROS.0[..k]);
                left -= k;
            }
        } else {
            self.ring.push(&data[..whole]);
        }
        let frames = (whole / fb) as u64;
        let total = self.captured.fetch_add(frames, Ordering::Relaxed) + frames;
        self.clock.write(total, now_nanos);
    }

    // ---- reader (Java) ----

    /// Starts recording from now, dropping anything left from a previous recording. Returns
    /// whether the backend must start pulling (a live capture).
    pub(crate) fn start(&self) -> bool {
        // SAFETY: the caller is the ring's consumer and holds the read lock.
        unsafe { self.ring.clear() };
        self.captured.store(0, Ordering::Relaxed);
        self.clock.write(0, 0);
        self.started.store(monotonic_nanos(), Ordering::Relaxed);
        self.state.store(RECORDING, Ordering::SeqCst);
        self.live
    }

    /// Stops recording and wakes a blocked reader; a live ring keeps what it holds.
    pub(crate) fn stop(&self) {
        let _ = self
            .state
            .compare_exchange(RECORDING, STOPPED, Ordering::SeqCst, Ordering::SeqCst);
        self.epoch.fetch_add(1, Ordering::SeqCst);
    }

    /// Wakes a blocked reader for good.
    pub(crate) fn release(&self) {
        self.state.store(RELEASED, Ordering::SeqCst);
        self.epoch.fetch_add(1, Ordering::SeqCst);
    }

    /// Silent frames due by `now` that the reader has not taken; skips what overflowed.
    fn silent_due(&self, now: i64) -> u64 {
        let elapsed = (now - self.started.load(Ordering::Relaxed)).max(0) as u128;
        let total = (elapsed * u128::from(self.format.rate) / 1_000_000_000) as u64;
        let taken = self.captured.load(Ordering::Relaxed);
        let due = total.saturating_sub(taken);
        let cap = self.capacity_frames();
        if due > cap {
            self.captured.store(total - cap, Ordering::Relaxed);
            return cap;
        }
        due
    }

    /// Reads up to `len` bytes (whole frames) through `sink(bytes, offset)`, where `offset` is
    /// the byte offset into the caller's data. Blocking reads wait until `len` is read or
    /// recording stops; a stopped capture returns what it still holds. Returns bytes read.
    pub(crate) fn read(
        &self,
        len: usize,
        blocking: bool,
        mut sink: impl FnMut(&[u8], usize),
    ) -> usize {
        let fb = self.format.frame_bytes();
        let want = len / fb * fb;
        let epoch = self.epoch.load(Ordering::SeqCst);
        let mut done = 0;
        while done < want {
            let state = self.state();
            if state == RELEASED {
                break;
            }
            if self.live {
                let n = (self.ring.available() / fb * fb).min(want - done);
                // SAFETY: the reader is the ring's only consumer (Java's read lock).
                let (a, b) = unsafe { self.ring.read_slices(n) };
                if !a.is_empty() {
                    sink(a, done);
                }
                if !b.is_empty() {
                    sink(b, done + a.len());
                }
                self.ring.commit_read(n);
                done += n;
            } else if state == RECORDING {
                let n = (self.silent_due(monotonic_nanos()) as usize * fb).min(want - done);
                // Chunks are a multiple of 4 bytes, so typed sinks see whole samples.
                let mut at = 0;
                while at < n {
                    let k = (n - at).min(ZEROS.0.len());
                    sink(&ZEROS.0[..k], done + at);
                    at += k;
                }
                self.captured.fetch_add((n / fb) as u64, Ordering::Relaxed);
                done += n;
            }
            if done == want
                || !blocking
                || state != RECORDING
                || self.epoch.load(Ordering::SeqCst) != epoch
            {
                break;
            }
            let frames = ((want - done) / fb) as u64;
            let micros = (frames * 1_000_000 / u64::from(self.format.rate)).clamp(1_000, 20_000);
            thread::sleep(Duration::from_micros(micros));
        }
        done
    }

    /// `{frames captured, CLOCK_MONOTONIC nanos}` of the newest frame, while recording.
    pub(crate) fn timestamp(&self) -> Option<(u64, i64)> {
        if self.state() != RECORDING {
            return None;
        }
        if self.live {
            let (frames, at) = self.clock.read();
            return (at > 0).then_some((frames, at));
        }
        let now = monotonic_nanos();
        let elapsed = (now - self.started.load(Ordering::Relaxed)).max(0) as u128;
        Some((
            (elapsed * u128::from(self.format.rate) / 1_000_000_000) as u64,
            now,
        ))
    }
}

#[cfg(test)]
mod tests {
    use std::{sync::Arc, time::Instant};

    use super::*;
    use crate::audio::stream::Encoding;

    /// Held by tests that push live data: the mute flag is process-wide.
    static PUSHING: std::sync::Mutex<()> = std::sync::Mutex::new(());

    fn capture(live: bool, rate: u32, buffer_frames: usize) -> Capture {
        let format = Format {
            encoding: Encoding::S16,
            channels: 2,
            rate,
        };
        Capture::new(1, format, buffer_frames * 4, 64, live, false)
    }

    fn read_all(c: &Capture, len: usize, blocking: bool) -> Vec<u8> {
        let mut out = vec![0xaa; len];
        let n = c.read(len, blocking, |src, at| {
            out[at..at + src.len()].copy_from_slice(src);
        });
        out.truncate(n);
        out
    }

    #[test]
    fn silent_capture_is_paced_zeros() {
        let c = capture(false, 8000, 8000);
        assert_eq!(read_all(&c, 400, true), [], "not recording");
        assert!(!c.start(), "silence needs no backend");
        let t = Instant::now();
        // 800 frames at 8 kHz: 100 ms.
        let got = read_all(&c, 3200, true);
        let ms = t.elapsed().as_millis();
        assert_eq!(got.len(), 3200);
        assert!(got.iter().all(|&b| b == 0));
        assert!((95..200).contains(&ms), "paced: {ms} ms");
        assert!(read_all(&c, 3200, false).len() < 400, "nothing piled up");
        let (frames, _) = c.timestamp().unwrap();
        assert!((800..1000).contains(&frames), "{frames}");
        c.stop();
        assert_eq!(read_all(&c, 400, true), []);
        assert!(c.timestamp().is_none());
    }

    #[test]
    fn silent_backlog_is_capped_at_the_buffer() {
        let c = capture(false, 8000, 80);
        c.start();
        thread::sleep(Duration::from_millis(50));
        // 400 frames are due, the buffer holds 80.
        assert_eq!(read_all(&c, 4000, false).len(), 320);
    }

    #[test]
    fn live_capture_keeps_whole_frames_in_order_and_drops_on_overflow() {
        let _pushing = PUSHING.lock().unwrap_or_else(|e| e.into_inner());
        let c = capture(true, 8000, 16);
        c.push(&[1; 8], 1);
        assert!(c.start(), "live needs the backend");
        assert_eq!(read_all(&c, 64, false), [], "pushed while stopped");
        let data: Vec<u8> = (0..42).collect();
        c.push(&data, 5);
        assert_eq!(c.timestamp(), Some((10, 5)));
        // Reads are whole frames too.
        assert_eq!(read_all(&c, 7, false), data[..4]);
        assert_eq!(read_all(&c, 64, false), data[4..40]);
        // 16 frames fit; the rest of 20 is dropped.
        let big: Vec<u8> = (0..80).collect();
        c.push(&big, 6);
        assert_eq!(read_all(&c, 400, false), big[..64]);
        c.push(&[7; 8], 7);
        c.stop();
        assert_eq!(read_all(&c, 400, true), [7; 8], "a stopped capture drains");
        c.start();
        c.push(&[9; 4], 8);
        c.stop();
        c.start();
        assert_eq!(read_all(&c, 400, false), [], "start drops what was left");
    }

    #[test]
    fn a_muted_live_capture_keeps_its_frames_as_silence() {
        let _pushing = PUSHING.lock().unwrap_or_else(|e| e.into_inner());
        let c = capture(true, 8000, 64);
        c.start();
        set_muted(true);
        c.push(&[7; 12], 1);
        set_muted(false);
        c.push(&[9; 4], 2);
        let mut want = vec![0; 12];
        want.extend([9; 4]);
        assert_eq!(read_all(&c, 64, false), want);
        assert_eq!(c.timestamp(), Some((4, 2)));
    }

    #[test]
    fn stop_and_release_wake_a_blocked_reader() {
        let _pushing = PUSHING.lock().unwrap_or_else(|e| e.into_inner());
        for release in [false, true] {
            let c = Arc::new(capture(true, 8000, 1000));
            c.start();
            let reader = {
                let c = c.clone();
                thread::spawn(move || read_all(&c, 4000, true).len())
            };
            thread::sleep(Duration::from_millis(30));
            c.push(&[3; 40], 1);
            // The reader took the bytes and is blocked for more (not just late to start).
            let deadline = std::time::Instant::now() + Duration::from_secs(10);
            while c.ring.available() > 0 && std::time::Instant::now() < deadline {
                thread::sleep(Duration::from_millis(1));
            }
            if release {
                c.release();
            } else {
                c.stop();
            }
            assert_eq!(reader.join().unwrap(), 40);
        }
    }
}
