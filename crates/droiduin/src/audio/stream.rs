//! One output stream: the state shared by its Java producer and the audio-thread consumer.
//!
//! A stream's source is a [`ByteRing`] (AudioTrack `MODE_STREAM`, MediaPlayer), a static
//! buffer (`MODE_STATIC`, with loop points) or a SoundPool [`Pool`]. The consumer
//! ([`Stream::render`]) copies frames out with the stream and stream-type volume applied and
//! records a presentation timestamp; it never allocates or locks.
//!
//! Producer operations that touch consumer-owned state (flush, static rewinds) first leave the
//! playing state and wait for the consumer to leave `render` (`busy`), a Dekker handshake on
//! `SeqCst` atomics. Activation follows the same pattern on `running`: the consumer clears it
//! when it runs dry and re-checks for work, the producer sets it after queueing work and asks
//! the backend to (re)start the stream only when it was clear.
//!
//! Writers waiting for room sleep on a futex over `reads`, which the consumer bumps after each
//! render that took frames from a ring (a wake syscall only while someone waits), so they
//! refill as soon as room appears instead of after a fixed sleep.

use std::{
    cell::UnsafeCell,
    hint,
    sync::{
        Mutex,
        atomic::{AtomicBool, AtomicI32, AtomicI64, AtomicU8, AtomicU32, AtomicU64, Ordering},
    },
    thread,
    time::Duration,
};

use super::{
    Disconnect,
    fx::StreamFx,
    mixer::Pool,
    ring::{AlignedBuf, ByteRing},
};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Encoding {
    S16,
    F32,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct Format {
    pub(crate) encoding: Encoding,
    pub(crate) channels: u32,
    pub(crate) rate: u32,
}

impl Format {
    pub(crate) fn sample_bytes(self) -> usize {
        match self.encoding {
            Encoding::S16 => 2,
            Encoding::F32 => 4,
        }
    }

    pub(crate) fn frame_bytes(self) -> usize {
        self.sample_bytes() * self.channels as usize
    }
}

/// Play states; the first three match `AudioTrack.PLAYSTATE_*`.
pub(crate) const STOPPED: u8 = 1;
pub(crate) const PAUSED: u8 = 2;
pub(crate) const PLAYING: u8 = 3;
/// `stop()` on a streaming track: play what was written, then become `STOPPED`.
pub(crate) const STOPPING: u8 = 4;
pub(crate) const RELEASED: u8 = 5;

/// Stream types (`AudioManager.STREAM_*`); each has a gain set by `setStreamVolume`.
pub(crate) const STREAM_TYPES: usize = 12;
static TYPE_GAIN: [AtomicU32; STREAM_TYPES] = [const { AtomicU32::new(0x3f80_0000) }; STREAM_TYPES];

pub(crate) fn set_type_gain(stream_type: usize, gain: f32) {
    if let Some(g) = TYPE_GAIN.get(stream_type) {
        g.store(gain.to_bits(), Ordering::Relaxed);
    }
}

fn type_gain(stream_type: usize) -> f32 {
    f32::from_bits(TYPE_GAIN[stream_type].load(Ordering::Relaxed))
}

pub(crate) enum Source {
    Ring(ByteRing),
    Static(StaticBuffer),
    Pool(Pool),
}

/// `MODE_STATIC` data with its play position and loop points (all in frames).
pub(crate) struct StaticBuffer {
    data: AlignedBuf,
    len: AtomicU64,
    pos: AtomicU64,
    loop_start: AtomicU64,
    loop_end: AtomicU64,
    loop_count: AtomicI32,
}

impl StaticBuffer {
    pub(crate) fn new(bytes: usize) -> Self {
        Self {
            data: AlignedBuf::zeroed(bytes),
            len: AtomicU64::new(0),
            pos: AtomicU64::new(0),
            loop_start: AtomicU64::new(0),
            loop_end: AtomicU64::new(0),
            loop_count: AtomicI32::new(0),
        }
    }
}

/// A frame position and the `CLOCK_MONOTONIC` time it was presented, behind a seqlock.
pub(crate) struct Clock {
    seq: AtomicU32,
    frames: AtomicU64,
    nanos: AtomicI64,
}

impl Clock {
    pub(crate) const fn new() -> Self {
        Self {
            seq: AtomicU32::new(0),
            frames: AtomicU64::new(0),
            nanos: AtomicI64::new(0),
        }
    }

    /// Writers must not overlap.
    pub(crate) fn write(&self, frames: u64, nanos: i64) {
        let s = self.seq.load(Ordering::Relaxed);
        self.seq.store(s.wrapping_add(1), Ordering::Relaxed);
        std::sync::atomic::fence(Ordering::Release);
        self.frames.store(frames, Ordering::Relaxed);
        self.nanos.store(nanos, Ordering::Relaxed);
        self.seq.store(s.wrapping_add(2), Ordering::Release);
    }

    pub(crate) fn read(&self) -> (u64, i64) {
        loop {
            let s = self.seq.load(Ordering::Acquire);
            if s & 1 == 0 {
                let frames = self.frames.load(Ordering::Relaxed);
                let nanos = self.nanos.load(Ordering::Relaxed);
                std::sync::atomic::fence(Ordering::Acquire);
                if self.seq.load(Ordering::Relaxed) == s {
                    return (frames, nanos);
                }
            }
            hint::spin_loop();
        }
    }
}

/// Bytes of a frame the producer received without the rest of it.
struct Carry {
    bytes: [u8; 64],
    len: usize,
}

pub(crate) struct Stream {
    pub(crate) id: u32,
    pub(crate) format: Format,
    /// Frames per PipeWire quantum the stream asks for.
    pub(crate) latency_frames: u32,
    pub(crate) stream_type: usize,
    pub(crate) source: Source,
    state: AtomicU8,
    busy: AtomicBool,
    /// Whether the backend should be pulling from this stream.
    pub(crate) running: AtomicBool,
    volume: [AtomicU32; 2],
    /// Source frames rendered since the last reset.
    consumed: AtomicU64,
    /// Whether data has flowed since `play`, so a later shortfall is an underrun.
    flowing: AtomicBool,
    underruns: AtomicU32,
    clock: Clock,
    /// Bumped by stop/flush/release to wake blocked writers.
    epoch: AtomicU32,
    /// Bumped by the consumer after it took frames from a ring, and by `epoch` changes; the
    /// futex word of writers waiting for room.
    reads: AtomicU32,
    /// Writers sleeping on `reads`.
    waiters: AtomicU32,
    /// Frames the consumer asked for in its last render.
    pull_frames: AtomicU32,
    /// Set when the backend lost the stream's device.
    pub(crate) disconnect: Disconnect,
    carry: Mutex<Carry>,
    /// Mixing scratch for pool streams (consumer only).
    scratch: UnsafeCell<Box<[f32]>>,
    /// Audio effects of the stream's session and the global output mix.
    pub(crate) fx: StreamFx,
}

// SAFETY: the UnsafeCells are partitioned between producer and consumer by the handshakes
// described in the module docs.
unsafe impl Sync for Stream {}

/// Result of [`Stream::render`].
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Render {
    /// Keep pulling.
    Active,
    /// Nothing to play until the producer restarts the stream; `running` is clear.
    Idle,
}

const SCRATCH_FRAMES: usize = 1024;

impl Stream {
    pub(crate) fn new(
        id: u32,
        format: Format,
        stream_type: usize,
        source: Source,
        latency_frames: u32,
    ) -> Self {
        // A pool is always playing; it runs while its voices sound.
        let (scratch, state) = match source {
            Source::Pool(_) => (vec![0.0; SCRATCH_FRAMES * 2].into(), PLAYING),
            _ => (Box::default(), STOPPED),
        };
        Self {
            id,
            format,
            latency_frames,
            stream_type: stream_type.min(STREAM_TYPES - 1),
            source,
            state: AtomicU8::new(state),
            busy: AtomicBool::new(false),
            running: AtomicBool::new(false),
            volume: [const { AtomicU32::new(0x3f80_0000) }; 2],
            consumed: AtomicU64::new(0),
            flowing: AtomicBool::new(false),
            underruns: AtomicU32::new(0),
            clock: Clock::new(),
            epoch: AtomicU32::new(0),
            reads: AtomicU32::new(0),
            waiters: AtomicU32::new(0),
            pull_frames: AtomicU32::new(0),
            disconnect: Disconnect::new(),
            carry: Mutex::new(Carry {
                bytes: [0; 64],
                len: 0,
            }),
            scratch: UnsafeCell::new(scratch),
            fx: StreamFx::new(),
        }
    }

    pub(crate) fn state(&self) -> u8 {
        self.state.load(Ordering::SeqCst)
    }

    pub(crate) fn set_volume(&self, left: f32, right: f32) {
        self.volume[0].store(left.max(0.0).to_bits(), Ordering::Relaxed);
        self.volume[1].store(right.max(0.0).to_bits(), Ordering::Relaxed);
    }

    pub(crate) fn underruns(&self) -> u32 {
        self.underruns.load(Ordering::Relaxed)
    }

    pub(crate) fn pool(&self) -> Option<&Pool> {
        match &self.source {
            Source::Pool(pool) => Some(pool),
            _ => None,
        }
    }

    // ---- consumer ----

    /// Fills `out` (whole frames in the stream's format) for presentation `delay_frames`
    /// after `now_nanos`. Called only from the backend's audio thread.
    pub(crate) fn render(&self, out: &mut [u8], now_nanos: i64, delay_frames: u64) -> Render {
        self.busy.store(true, Ordering::SeqCst);
        let state = self.state.load(Ordering::SeqCst);
        let result = if state == PLAYING || state == STOPPING {
            let frames = match &self.source {
                Source::Ring(ring) => self.render_ring(ring, out, state),
                Source::Static(buffer) => self.render_static(buffer, out),
                Source::Pool(pool) => self.render_pool(pool, out),
            };
            self.fx.process(out, self.format, self.id, now_nanos);
            if let Source::Ring(_) = self.source {
                crate::playback::audible(out, now_nanos);
            }
            let consumed = self.consumed.fetch_add(frames, Ordering::Relaxed) + frames;
            self.clock
                .write(consumed.saturating_sub(delay_frames), now_nanos);
            if frames > 0 {
                Render::Active
            } else {
                self.try_idle()
            }
        } else {
            out.fill(0);
            self.try_idle()
        };
        self.busy.store(false, Ordering::SeqCst);
        result
    }

    /// Clears `running` unless the producer queued work meanwhile.
    fn try_idle(&self) -> Render {
        self.running.store(false, Ordering::SeqCst);
        let work = match self.state.load(Ordering::SeqCst) {
            PLAYING => match &self.source {
                Source::Ring(_) => true,
                Source::Static(buffer) => {
                    let end = buffer.len.load(Ordering::Acquire) / self.format.frame_bytes() as u64;
                    buffer.pos.load(Ordering::Relaxed) < end
                }
                Source::Pool(pool) => pool.has_commands(),
            },
            STOPPING => true,
            _ => false,
        };
        if work {
            self.running.store(true, Ordering::SeqCst);
            Render::Active
        } else {
            Render::Idle
        }
    }

    fn gains(&self) -> (f32, f32) {
        let g = type_gain(self.stream_type);
        (
            f32::from_bits(self.volume[0].load(Ordering::Relaxed)) * g,
            f32::from_bits(self.volume[1].load(Ordering::Relaxed)) * g,
        )
    }

    fn render_ring(&self, ring: &ByteRing, out: &mut [u8], state: u8) -> u64 {
        let fb = self.format.frame_bytes();
        let want = out.len();
        let have = ring.available() / fb * fb;
        let n = want.min(have);
        self.pull_frames
            .store((want / fb) as u32, Ordering::Relaxed);
        // SAFETY: the audio thread is the ring's only consumer.
        let (a, b) = unsafe { ring.read_slices(n) };
        let gains = self.gains();
        self.copy_scaled(a, &mut out[..a.len()], gains);
        self.copy_scaled(b, &mut out[a.len()..n], gains);
        ring.commit_read(n);
        out[n..].fill(0);
        if n > 0 {
            self.flowing.store(true, Ordering::Relaxed);
            self.notify();
        }
        if n < want {
            if state == STOPPING {
                let _ = self.state.compare_exchange(
                    STOPPING,
                    STOPPED,
                    Ordering::SeqCst,
                    Ordering::SeqCst,
                );
            } else if self.flowing.swap(false, Ordering::Relaxed) {
                self.underruns.fetch_add(1, Ordering::Relaxed);
            }
        }
        (n / fb) as u64
    }

    fn render_static(&self, buffer: &StaticBuffer, out: &mut [u8]) -> u64 {
        let fb = self.format.frame_bytes();
        // SAFETY: the producer writes the data only while the consumer is quiescent.
        let data = unsafe { std::slice::from_raw_parts(buffer.data.as_ptr(), buffer.data.len()) };
        let end = buffer.len.load(Ordering::Acquire) / fb as u64;
        let mut pos = buffer.pos.load(Ordering::Relaxed);
        let (start, stop) = (
            buffer.loop_start.load(Ordering::Relaxed),
            buffer.loop_end.load(Ordering::Relaxed),
        );
        let gains = self.gains();
        let total = out.len() / fb;
        let mut done = 0;
        while done < total {
            let mut count = buffer.loop_count.load(Ordering::Relaxed);
            let looping = count != 0 && stop > start && stop <= end && pos <= stop;
            let limit = if looping { stop } else { end };
            if pos >= limit {
                if looping {
                    pos = start;
                    if count > 0 {
                        count -= 1;
                        buffer.loop_count.store(count, Ordering::Relaxed);
                    }
                    continue;
                }
                break;
            }
            let n = ((limit - pos) as usize).min(total - done);
            let src = &data[pos as usize * fb..(pos as usize + n) * fb];
            self.copy_scaled(src, &mut out[done * fb..(done + n) * fb], gains);
            pos += n as u64;
            done += n;
        }
        out[done * fb..].fill(0);
        buffer.pos.store(pos, Ordering::Relaxed);
        done as u64
    }

    fn render_pool(&self, pool: &Pool, out: &mut [u8]) -> u64 {
        // SAFETY: the scratch belongs to the consumer.
        let scratch = unsafe { &mut *self.scratch.get() };
        let gains = self.gains();
        let mut sounding = false;
        for chunk in out.chunks_mut(SCRATCH_FRAMES * 8) {
            let mix = &mut scratch[..chunk.len() / 4];
            // SAFETY: the audio thread is the pool's only consumer.
            sounding |= unsafe { pool.render(mix) };
            for (frame, dst) in mix
                .as_chunks::<2>()
                .0
                .iter()
                .zip(chunk.as_chunks_mut::<8>().0)
            {
                let l = (frame[0] * gains.0).clamp(-1.0, 1.0);
                let r = (frame[1] * gains.1).clamp(-1.0, 1.0);
                dst[..4].copy_from_slice(&l.to_le_bytes());
                dst[4..].copy_from_slice(&r.to_le_bytes());
            }
        }
        if sounding { (out.len() / 8) as u64 } else { 0 }
    }

    /// Copies whole frames, applying the left gain to channel 0, right to 1, and their mean to
    /// the rest.
    fn copy_scaled(&self, src: &[u8], dst: &mut [u8], (left, right): (f32, f32)) {
        if left == 1.0 && right == 1.0 {
            dst.copy_from_slice(src);
            return;
        }
        let ch = self.format.channels as usize;
        let mid = (left + right) * 0.5;
        let gain = |i: usize| match i % ch {
            0 => left,
            1 => right,
            _ => mid,
        };
        match self.format.encoding {
            Encoding::S16 => {
                for (i, (s, d)) in src
                    .as_chunks::<2>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<2>().0)
                    .enumerate()
                {
                    let v = f32::from(i16::from_le_bytes([s[0], s[1]])) * gain(i);
                    d.copy_from_slice(&(v.clamp(-32768.0, 32767.0) as i16).to_le_bytes());
                }
            }
            Encoding::F32 => {
                for (i, (s, d)) in src
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .zip(dst.as_chunks_mut::<4>().0)
                    .enumerate()
                {
                    let v = f32::from_le_bytes([s[0], s[1], s[2], s[3]]) * gain(i);
                    d.copy_from_slice(&v.to_le_bytes());
                }
            }
        }
    }

    // ---- producer ----

    /// Waits until the consumer is outside `render`. The caller has already left `PLAYING`.
    fn quiesce(&self) {
        while self.busy.load(Ordering::SeqCst) {
            thread::yield_now();
        }
    }

    /// Starts or resumes playback; returns whether the backend must (re)start pulling.
    pub(crate) fn play(&self) -> bool {
        // A track still draining after stop() keeps its data, but restarts like a stopped one
        // (AOSP's start() after stop): parked first so the consumer leaves the counters alone.
        let draining = self
            .state
            .compare_exchange(STOPPING, PAUSED, Ordering::SeqCst, Ordering::SeqCst)
            .is_ok();
        if draining || self.state() == STOPPED {
            // A fresh start counts from zero; the consumer doesn't touch the counters while
            // stopped, but may still be finishing the render that stopped it.
            self.quiesce();
            self.consumed.store(0, Ordering::Relaxed);
            self.clock.write(0, 0);
        }
        self.flowing.store(false, Ordering::Relaxed);
        self.state.store(PLAYING, Ordering::SeqCst);
        self.wake()
    }

    /// Producer: marks `running` and reports whether the backend must start the stream.
    pub(crate) fn wake(&self) -> bool {
        !self.running.swap(true, Ordering::SeqCst)
    }

    pub(crate) fn pause(&self) {
        let _ = self
            .state
            .compare_exchange(PLAYING, PAUSED, Ordering::SeqCst, Ordering::SeqCst);
        let _ = self
            .state
            .compare_exchange(STOPPING, PAUSED, Ordering::SeqCst, Ordering::SeqCst);
    }

    /// `stop()`: a streaming track drains what was written; others stop at once and rewind.
    pub(crate) fn stop(&self) {
        let prev = self.state.load(Ordering::SeqCst);
        if prev == RELEASED {
            return;
        }
        match &self.source {
            Source::Ring(_) if prev == PLAYING => {
                self.state.store(STOPPING, Ordering::SeqCst);
            }
            Source::Static(buffer) => {
                self.state.store(STOPPED, Ordering::SeqCst);
                self.quiesce();
                // As AOSP: stopping a static track clears its position and loop.
                buffer.pos.store(0, Ordering::Relaxed);
                buffer.loop_count.store(0, Ordering::Relaxed);
                self.consumed.store(0, Ordering::Relaxed);
            }
            _ => self.state.store(STOPPED, Ordering::SeqCst),
        }
        self.epoch.fetch_add(1, Ordering::SeqCst);
        self.notify();
    }

    /// Drops queued data of a paused or stopped streaming track and rewinds its position. A
    /// track still draining after `stop()` is stopped as far as the app can tell (AOSP's client
    /// state is `STATE_STOPPED`), so its undrained data goes too: players seek with
    /// `stop(); flush()`.
    pub(crate) fn flush(&self) {
        let _ = self
            .state
            .compare_exchange(STOPPING, STOPPED, Ordering::SeqCst, Ordering::SeqCst);
        if self.state() == PLAYING {
            return;
        }
        self.quiesce();
        if let Source::Ring(ring) = &self.source {
            // SAFETY: the consumer is quiescent and won't read until the state is PLAYING.
            unsafe { ring.clear() };
        }
        self.carry.lock().unwrap_or_else(|e| e.into_inner()).len = 0;
        self.consumed.store(0, Ordering::Relaxed);
        self.clock.write(0, 0);
        self.epoch.fetch_add(1, Ordering::SeqCst);
        self.notify();
    }

    /// Wakes blocked writers for good.
    pub(crate) fn release(&self) {
        self.state.store(RELEASED, Ordering::SeqCst);
        self.epoch.fetch_add(1, Ordering::SeqCst);
        self.notify();
        self.quiesce();
    }

    /// The backend lost the stream's device: marks it and wakes waiting writers.
    pub(crate) fn lose(&self) {
        self.disconnect.fire();
        self.notify();
    }

    /// Bumps `reads` and wakes the writers sleeping on it, if any (a `SeqCst` pair with
    /// [`Stream::wait_read`]'s registration, so a writer either sees the bump or is woken).
    fn notify(&self) {
        self.reads.fetch_add(1, Ordering::SeqCst);
        if self.waiters.load(Ordering::SeqCst) > 0 {
            futex::wake(&self.reads);
        }
    }

    /// The consumer's read count, to pass to [`Stream::wait_read`].
    pub(crate) fn reads(&self) -> u32 {
        self.reads.load(Ordering::SeqCst)
    }

    /// Sleeps until the consumer reads again after `seen` was taken (or the stream stops,
    /// flushes, is released or lost), at most `timeout`.
    pub(crate) fn wait_read(&self, seen: u32, timeout: Duration) {
        self.waiters.fetch_add(1, Ordering::SeqCst);
        if self.reads.load(Ordering::SeqCst) == seen {
            futex::wait(&self.reads, seen, timeout);
        }
        self.waiters.fetch_sub(1, Ordering::SeqCst);
    }

    /// Frames the consumer asked for in its last render (its period), 0 before the first.
    pub(crate) fn pull_frames(&self) -> u32 {
        self.pull_frames.load(Ordering::Relaxed)
    }

    /// Frames presented by `now_nanos`, extrapolated from the last callback. A stopped
    /// streaming track reports 0 at once, while it still drains, as AOSP's `getPosition`.
    pub(crate) fn position(&self, now_nanos: i64) -> u64 {
        let state = self.state();
        if (state == STOPPED || state == STOPPING) && matches!(self.source, Source::Ring(_)) {
            return 0;
        }
        let (frames, at) = self.clock.read();
        let consumed = self.consumed.load(Ordering::Relaxed);
        if state == PLAYING && at > 0 && now_nanos > at {
            let ahead = (now_nanos - at) as u128 * u128::from(self.format.rate) / 1_000_000_000;
            (frames + ahead as u64).min(consumed)
        } else {
            frames.min(consumed)
        }
    }

    /// Frames taken from the source that are not presented by `now_nanos`: the output's
    /// latency behind the ring.
    pub(crate) fn unpresented_frames(&self, now_nanos: i64) -> u64 {
        self.consumed
            .load(Ordering::Relaxed)
            .saturating_sub(self.position(now_nanos))
    }

    /// The last presentation timestamp, once frames have played.
    pub(crate) fn timestamp(&self) -> Option<(u64, i64)> {
        let (frames, at) = self.clock.read();
        (at > 0 && frames > 0).then_some((frames, at))
    }

    /// Copies Java data into the ring via `fill(dst, src_offset)` (byte offsets into the
    /// caller's data, whole frames only), blocking for room when asked. Returns bytes accepted.
    pub(crate) fn write(
        &self,
        len: usize,
        blocking: bool,
        mut fill: impl FnMut(&mut [u8], usize),
    ) -> usize {
        let Source::Ring(ring) = &self.source else {
            return 0;
        };
        let fb = self.format.frame_bytes();
        let epoch = self.epoch.load(Ordering::SeqCst);
        let mut seen = self.reads();
        let mut carry = self.carry.lock().unwrap_or_else(|e| e.into_inner());
        let mut done = 0;
        // Complete a frame left over from the previous write.
        if carry.len > 0 {
            let need = (fb - carry.len).min(len);
            let start = carry.len;
            fill(&mut carry.bytes[start..start + need], 0);
            carry.len += need;
            done = need;
            if carry.len < fb {
                return done;
            }
            while ring.push(&carry.bytes[..fb]) == 0 {
                if !self.wait(blocking, epoch, fb, &mut seen) {
                    carry.len = fb;
                    return done;
                }
            }
            carry.len = 0;
        }
        loop {
            let whole = (len - done) / fb * fb;
            if whole > 0 {
                // SAFETY: producers are serialized by the carry lock.
                let (a, b) = unsafe { ring.write_slices(whole) };
                // The capacity is a whole number of frames and every commit is whole frames,
                // so both runs are frame-aligned.
                debug_assert!(a.len() % fb == 0 && b.len() % fb == 0);
                let a_len = a.len();
                fill(a, done);
                fill(b, done + a_len);
                let n = a_len + b.len();
                ring.commit_write(n);
                done += n;
            }
            if (len - done) < fb {
                break;
            }
            if !self.wait(blocking, epoch, len - done, &mut seen) {
                return done;
            }
        }
        // Keep a trailing partial frame for the next write.
        let rest = len - done;
        if rest > 0 {
            fill(&mut carry.bytes[..rest], done);
            carry.len = rest;
            done += rest;
        }
        done
    }

    /// Sleeps until the consumer reads after `seen` (updated), at most about as long as
    /// `bytes` take to play; false when the writer should give up.
    fn wait(&self, blocking: bool, epoch: u32, bytes: usize, seen: &mut u32) -> bool {
        if !blocking || self.epoch.load(Ordering::SeqCst) != epoch || self.state() == RELEASED {
            return false;
        }
        let frames = (bytes / self.format.frame_bytes()).max(1) as u64;
        let micros = (frames * 1_000_000 / u64::from(self.format.rate)).clamp(1_000, 20_000);
        self.wait_read(*seen, Duration::from_micros(micros));
        *seen = self.reads();
        true
    }

    /// Copies Java data into a static buffer at its start (`MODE_STATIC` writes replace the
    /// data). Only while not playing; returns bytes accepted.
    pub(crate) fn write_static(&self, len: usize, fill: impl FnOnce(&mut [u8])) -> Option<usize> {
        let Source::Static(buffer) = &self.source else {
            return None;
        };
        if self.state() == PLAYING {
            return None;
        }
        self.quiesce();
        // SAFETY: the consumer is quiescent and reads only while PLAYING.
        let data =
            unsafe { std::slice::from_raw_parts_mut(buffer.data.as_ptr(), buffer.data.len()) };
        let fb = self.format.frame_bytes();
        let n = len.min(data.len()) / fb * fb;
        fill(&mut data[..n]);
        buffer.len.store(n as u64, Ordering::Release);
        buffer.pos.store(0, Ordering::Relaxed);
        Some(n)
    }

    /// `setLoopPoints`; false when not a static stream or out of range.
    pub(crate) fn set_loop(&self, start: u64, end: u64, count: i32) -> bool {
        let Source::Static(buffer) = &self.source else {
            return false;
        };
        let frames = buffer.len.load(Ordering::Acquire) / self.format.frame_bytes() as u64;
        if self.state() == PLAYING || (count != 0 && (start >= end || end > frames)) {
            return false;
        }
        self.quiesce();
        buffer.loop_start.store(start, Ordering::Relaxed);
        buffer.loop_end.store(end, Ordering::Relaxed);
        buffer.loop_count.store(count, Ordering::Relaxed);
        true
    }

    /// `setPlaybackHeadPosition` / `reloadStaticData` for static streams.
    pub(crate) fn set_static_position(&self, frame: u64) -> bool {
        let Source::Static(buffer) = &self.source else {
            return false;
        };
        let frames = buffer.len.load(Ordering::Acquire) / self.format.frame_bytes() as u64;
        if self.state() == PLAYING || frame > frames {
            return false;
        }
        self.quiesce();
        buffer.pos.store(frame, Ordering::Relaxed);
        true
    }

    /// Ring capacity in frames (0 for other sources).
    pub(crate) fn capacity_frames(&self) -> usize {
        match &self.source {
            Source::Ring(ring) => ring.capacity() / self.format.frame_bytes(),
            Source::Static(buffer) => buffer.data.len() / self.format.frame_bytes(),
            Source::Pool(_) => 0,
        }
    }

    /// Frames written but not yet rendered (streaming tracks).
    pub(crate) fn queued_frames(&self) -> usize {
        match &self.source {
            Source::Ring(ring) => ring.available() / self.format.frame_bytes(),
            _ => 0,
        }
    }
}

/// `FUTEX_WAIT`/`FUTEX_WAKE` on a process-private word.
mod futex {
    use std::{sync::atomic::AtomicU32, time::Duration};

    /// Sleeps while `word` holds `value`, at most `timeout` (spurious wakeups allowed).
    pub(super) fn wait(word: &AtomicU32, value: u32, timeout: Duration) {
        let ts = libc::timespec {
            tv_sec: timeout.as_secs() as libc::time_t,
            tv_nsec: timeout.subsec_nanos().into(),
        };
        // SAFETY: a futex wait on a live, aligned u32 with a valid relative timeout.
        unsafe {
            libc::syscall(
                libc::SYS_futex,
                word.as_ptr(),
                libc::FUTEX_WAIT | libc::FUTEX_PRIVATE_FLAG,
                value,
                &ts,
            )
        };
    }

    /// Wakes every thread sleeping on `word`.
    pub(super) fn wake(word: &AtomicU32) {
        // SAFETY: a futex wake on a live, aligned u32.
        unsafe {
            libc::syscall(
                libc::SYS_futex,
                word.as_ptr(),
                libc::FUTEX_WAKE | libc::FUTEX_PRIVATE_FLAG,
                i32::MAX,
            )
        };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn s16(channels: u32) -> Format {
        Format {
            encoding: Encoding::S16,
            channels,
            rate: 1000,
        }
    }

    fn write(stream: &Stream, data: &[u8], blocking: bool) -> usize {
        stream.write(data.len(), blocking, |dst, off| {
            dst.copy_from_slice(&data[off..off + dst.len()])
        })
    }

    #[test]
    fn ring_stream_plays_counts_and_underruns() {
        let st = Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(8)), 0);
        assert_eq!(
            write(&st, &[1, 0, 2, 0, 3], false),
            5,
            "partial frame carried"
        );
        assert!(st.play());
        assert!(!st.play(), "already running");
        let mut out = [9u8; 6];
        assert_eq!(st.render(&mut out, 10, 0), Render::Active);
        assert_eq!(out, [1, 0, 2, 0, 0, 0]);
        assert_eq!(st.underruns(), 1);
        assert_eq!(write(&st, &[0], false), 1, "carry completes a frame");
        st.render(&mut out[..2], 20, 0);
        assert_eq!(out[..2], [3, 0]);
        assert_eq!(st.position(20), 3);
        assert_eq!(st.timestamp(), Some((3, 20)));
    }

    #[test]
    fn stop_drains_then_idles_and_rewinds() {
        let st = Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(16)), 0);
        write(&st, &[1, 0, 2, 0], false);
        st.play();
        st.stop();
        let mut out = [0u8; 8];
        assert_eq!(st.render(&mut out, 5, 0), Render::Active);
        assert_eq!(st.state(), STOPPED);
        assert_eq!(st.render(&mut out, 6, 0), Render::Idle);
        assert!(!st.running.load(Ordering::SeqCst));
        assert_eq!(st.position(7), 0, "stopped streaming tracks report 0");
    }

    #[test]
    fn flush_after_stop_drops_the_drain_and_rewinds() {
        let st = Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(16)), 0);
        write(&st, &[1, 0, 2, 0, 3, 0], false);
        st.play();
        let mut out = [0u8; 2];
        st.render(&mut out, 5, 0);
        assert_eq!(st.position(5), 1);
        st.stop();
        assert_eq!(st.position(6), 0, "stopped reads 0 while it drains");
        st.flush();
        assert_eq!(st.state(), STOPPED);
        assert_eq!(st.queued_frames(), 0);
        write(&st, &[7, 0], false);
        st.play();
        st.render(&mut out, 7, 0);
        assert_eq!(out, [7, 0], "the seek target plays, not the old tail");
        assert_eq!(st.position(7), 1);
    }

    #[test]
    fn play_while_draining_counts_from_zero() {
        let st = Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(16)), 0);
        write(&st, &[1, 0, 2, 0, 3, 0], false);
        st.play();
        let mut out = [0u8; 2];
        st.render(&mut out, 5, 0);
        st.stop();
        st.play();
        st.render(&mut out, 6, 0);
        assert_eq!(out, [2, 0], "written data still plays");
        assert_eq!(st.position(6), 1);
    }

    #[test]
    fn flush_only_when_not_playing() {
        let st = Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(16)), 0);
        write(&st, &[1, 0, 2, 0], false);
        st.play();
        st.flush();
        assert_eq!(st.queued_frames(), 2);
        st.pause();
        st.flush();
        assert_eq!(st.queued_frames(), 0);
    }

    #[test]
    fn blocking_write_waits_for_room_and_stop_unblocks() {
        let st = std::sync::Arc::new(Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(4)), 0));
        let writer = {
            let st = st.clone();
            thread::spawn(move || write(&st, &[1; 8], true))
        };
        // Stop only once the writer filled the ring and is blocked for room: a sleep alone
        // raced a slow-starting writer on a loaded machine, which then blocked forever.
        let Source::Ring(ring) = &st.source else {
            unreachable!()
        };
        while ring.available() < 4 {
            thread::sleep(Duration::from_millis(1));
        }
        thread::sleep(Duration::from_millis(5));
        st.stop();
        assert_eq!(writer.join().unwrap(), 4, "stop returns the partial count");
        st.play();
        let mut out = [0u8; 4];
        st.render(&mut out, 1, 0);
        assert_eq!(write(&st, &[2; 4], true), 4);
    }

    #[test]
    fn a_waiting_writer_wakes_on_the_next_read() {
        let st = std::sync::Arc::new(Stream::new(1, s16(1), 3, Source::Ring(ByteRing::new(4)), 0));
        write(&st, &[1; 4], false);
        st.play();
        let seen = st.reads();
        let waiter = {
            let st = st.clone();
            thread::spawn(move || {
                let t = std::time::Instant::now();
                st.wait_read(seen, Duration::from_secs(10));
                t.elapsed()
            })
        };
        while st.waiters.load(Ordering::SeqCst) == 0 {
            thread::yield_now();
        }
        let mut out = [0u8; 2];
        st.render(&mut out, 1, 0);
        assert!(waiter.join().unwrap() < Duration::from_secs(5));
        assert_eq!(st.pull_frames(), 1);
        // A read before the wait returns at once.
        st.render(&mut out, 2, 0);
        let t = std::time::Instant::now();
        st.wait_read(seen, Duration::from_secs(10));
        assert!(t.elapsed() < Duration::from_secs(5));
    }

    #[test]
    fn volume_and_type_gain_scale_samples() {
        let st = Stream::new(1, s16(2), 5, Source::Ring(ByteRing::new(16)), 0);
        st.set_volume(0.5, 0.25);
        set_type_gain(5, 0.5);
        write(&st, &[0, 0x40, 0, 0x40], false);
        st.play();
        let mut out = [0u8; 4];
        st.render(&mut out, 1, 0);
        set_type_gain(5, 1.0);
        assert_eq!(i16::from_le_bytes([out[0], out[1]]), 0x1000);
        assert_eq!(i16::from_le_bytes([out[2], out[3]]), 0x0800);
    }

    #[test]
    fn static_loops_then_holds_at_end() {
        let st = Stream::new(1, s16(1), 3, Source::Static(StaticBuffer::new(8)), 0);
        let data = [1, 0, 2, 0, 3, 0, 4, 0];
        assert_eq!(st.write_static(8, |d| d.copy_from_slice(&data)), Some(8));
        assert!(st.set_loop(1, 3, 1));
        assert!(!st.set_loop(2, 9, 1), "end past the data");
        st.play();
        let mut out = [0u8; 16];
        st.render(&mut out, 1, 0);
        let got: Vec<u8> = out.iter().step_by(2).copied().collect();
        assert_eq!(got, [1, 2, 3, 2, 3, 4, 0, 0]);
        assert_eq!(st.position(1), 6);
        assert_eq!(st.write_static(2, |_| {}), None, "no writes while playing");
        st.stop();
        assert_eq!(st.position(2), 0);
    }
}
