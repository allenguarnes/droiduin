//! An `AAudioStream`: the app's handle is an `Arc<AStream>` turned into a raw pointer; the
//! callback thread holds its own reference.
//!
//! State machine as AOSP's `AudioStream` (`systemStart`, `systemPause`, `safeFlush`,
//! `safeStop_l`, `safeRelease`), with the legacy path's transitions: start, pause and flush
//! complete at once (STARTED, PAUSED, FLUSHED), an output stop is STOPPING until the backend
//! has played what was queued (checked whenever the state is read), an input stop is
//! STOPPED. A lost device shows as DISCONNECTED over any state. Pause and flush are
//! output-only (`AAUDIO_ERROR_UNIMPLEMENTED` on inputs); control calls from the callback
//! thread are refused with `AAUDIO_ERROR_INVALID_STATE`.
//!
//! Sizes: a burst is 5 ms (LOW_LATENCY), 10 ms (NONE) or 20 ms (POWER_SAVING) and is the
//! PipeWire quantum the stream asks for; the capacity is the requested one (at least two
//! callbacks' worth), else 8 bursts; the buffer size (how much an output keeps queued)
//! starts at 2 bursts for LOW_LATENCY and the capacity otherwise, and never below what the
//! backend pulls per period. Positions: an output's frames read are the backend's position
//! plus what earlier stops and flushes caught up to (AOSP's `catchUpTo`); an input's frames
//! written are the capture's count plus where the recording started.

use std::{
    ffi::c_void,
    sync::{
        Arc, Mutex, Weak,
        atomic::{AtomicBool, AtomicI32, AtomicI64, AtomicU32, Ordering},
    },
    thread,
    time::{Duration, Instant},
};

use super::{
    ALLOW_CAPTURE_BY_ALL, Builder, CHANNEL_MONO, CHANNEL_STEREO, CONTENT_TYPE_MUSIC,
    DIRECTION_INPUT, ERROR_DISCONNECTED, ERROR_ILLEGAL_ARGUMENT, ERROR_INTERNAL,
    ERROR_INVALID_STATE, ERROR_NULL, ERROR_TIMEOUT, ERROR_UNIMPLEMENTED, INPUT_PRESET_CAMCORDER,
    INPUT_PRESET_VOICE_COMMUNICATION, INPUT_PRESET_VOICE_RECOGNITION, OK,
    PERFORMANCE_MODE_LOW_LATENCY, PERFORMANCE_MODE_POWER_SAVING, Res, SESSION_ID_ALLOCATE,
    SESSION_ID_NONE, SPATIALIZATION_BEHAVIOR_AUTO, UNSPECIFIED, USAGE_MEDIA, callback::Worker,
    new_session_id, pcm::Pcm, stream_type,
};
use crate::{
    audio::{
        self,
        capture::{self, Capture},
        ring::ByteRing,
        stream::{self as out, Format, Source, Stream},
    },
    ndk::shim::microphone::{self, Access},
};

pub(super) const STATE_OPEN: i32 = 2;
pub(super) const STATE_STARTING: i32 = 3;
pub(super) const STATE_STARTED: i32 = 4;
const STATE_PAUSING: i32 = 5;
const STATE_PAUSED: i32 = 6;
const STATE_FLUSHING: i32 = 7;
const STATE_FLUSHED: i32 = 8;
const STATE_STOPPING: i32 = 9;
const STATE_STOPPED: i32 = 10;
const STATE_CLOSING: i32 = 11;
pub(super) const STATE_CLOSED: i32 = 12;
const STATE_DISCONNECTED: i32 = 13;

/// `AAudioStream_dataCallback`.
pub(super) type DataCallback = unsafe extern "C" fn(*const AStream, usize, *mut c_void, i32) -> i32;
/// `AAudioStream_errorCallback`.
type ErrorCallback = unsafe extern "C" fn(*const AStream, usize, i32);

pub(super) enum Io {
    Output(Arc<Stream>),
    Input {
        capture: Arc<Capture>,
        /// Held while reading the capture and around restarting it: its ring has one
        /// consumer at a time.
        reading: Mutex<()>,
    },
}

pub(super) struct AStream {
    pub(super) direction: i32,
    pub(super) pcm: Pcm,
    pub(super) channels: u32,
    pub(super) mask: u32,
    pub(super) rate: u32,
    pub(super) performance: i32,
    pub(super) usage: i32,
    pub(super) content: i32,
    pub(super) spatialization: i32,
    pub(super) spatialized: bool,
    pub(super) preset: i32,
    pub(super) capture_policy: i32,
    pub(super) privacy: bool,
    pub(super) session: i32,
    pub(super) burst: u32,
    pub(super) capacity: u32,
    /// `setFramesPerDataCallback`, 0 when unspecified.
    pub(super) frames_per_callback: u32,
    pub(super) data_callback: Option<DataCallback>,
    pub(super) data_user: usize,
    error_callback: Option<ErrorCallback>,
    error_user: usize,
    pub(super) io: Io,
    state: AtomicI32,
    buffer_size: AtomicU32,
    /// Output: frames the app wrote. Input: the last frames-written answer.
    pub(super) frames_written: AtomicI64,
    /// Input: frames the app read.
    pub(super) frames_read: AtomicI64,
    /// Output: frames read before the backend's position last restarted. Input: frames
    /// written before the capture last restarted.
    base: AtomicI64,
    /// Serializes control calls (AOSP's stream lock).
    control: Mutex<()>,
    /// The data callback's thread, when there is a data callback.
    pub(super) worker: Option<Worker>,
    error_told: AtomicBool,
}

impl AStream {
    /// Opens a stream for a validated builder; the app's handle.
    pub(super) fn open(b: &Builder) -> Result<*const AStream, Res> {
        let pcm = Pcm::from_aaudio(b.format);
        let channels = if b.mask == 0 { 2 } else { b.channels() };
        let rate = if b.rate == UNSPECIFIED {
            48_000
        } else {
            b.rate as u32
        };
        let burst = match b.performance {
            PERFORMANCE_MODE_LOW_LATENCY => rate / 200,
            PERFORMANCE_MODE_POWER_SAVING => rate / 50,
            _ => rate / 100,
        }
        .max(16);
        let frames_per_callback = b.frames_per_callback.max(0) as u32;
        let least = 2 * burst.max(frames_per_callback);
        let capacity = if b.capacity > 0 {
            (b.capacity as u32).clamp(least, rate * 4)
        } else {
            (8 * burst).max(least)
        };
        let buffer_size = if b.performance == PERFORMANCE_MODE_LOW_LATENCY {
            (2 * burst).max(frames_per_callback).min(capacity)
        } else {
            capacity
        };
        let format = Format {
            encoding: pcm.encoding(),
            channels,
            rate,
        };
        let preset = if b.preset == UNSPECIFIED {
            INPUT_PRESET_VOICE_RECOGNITION
        } else {
            b.preset
        };
        let usage = if b.usage == UNSPECIFIED {
            USAGE_MEDIA
        } else {
            b.usage
        };
        let io = if b.direction == DIRECTION_INPUT {
            let access = microphone::access();
            if access == Access::Denied {
                eprintln!("E/AAudio: openStream: RECORD_AUDIO not granted");
                return Err(ERROR_INTERNAL);
            }
            // Only an app allowed to record ever connects to PipeWire for it.
            let live = access == Access::Allowed && audio::can_capture();
            Io::Input {
                capture: Arc::new(Capture::new(
                    audio::next_id(),
                    format,
                    capacity as usize * format.frame_bytes(),
                    burst,
                    live,
                    preset,
                )),
                reading: Mutex::new(()),
            }
        } else {
            Io::Output(Arc::new(Stream::new(
                audio::next_id(),
                format,
                stream_type(usage),
                Source::Ring(ByteRing::new(capacity as usize * format.frame_bytes())),
                burst,
            )))
        };
        let session = match b.session {
            SESSION_ID_NONE => SESSION_ID_NONE,
            SESSION_ID_ALLOCATE => new_session_id(),
            id => id,
        };
        let data_callback = (b.data_callback != 0).then(|| {
            // SAFETY: the app's AAudioStream_dataCallback.
            unsafe { std::mem::transmute::<usize, DataCallback>(b.data_callback) }
        });
        let stream = Arc::new(AStream {
            direction: b.direction,
            pcm,
            channels,
            mask: match (b.mask, channels) {
                (0, 1) => CHANNEL_MONO,
                (0, _) => CHANNEL_STEREO,
                (m, _) => m,
            },
            rate,
            performance: b.performance,
            usage,
            content: if b.content == UNSPECIFIED {
                CONTENT_TYPE_MUSIC
            } else {
                b.content
            },
            spatialization: if b.spatialization == UNSPECIFIED {
                SPATIALIZATION_BEHAVIOR_AUTO
            } else {
                b.spatialization
            },
            spatialized: b.spatialized,
            preset,
            capture_policy: if b.capture_policy == UNSPECIFIED {
                ALLOW_CAPTURE_BY_ALL
            } else {
                b.capture_policy
            },
            privacy: b.privacy.unwrap_or(
                preset == INPUT_PRESET_VOICE_COMMUNICATION || preset == INPUT_PRESET_CAMCORDER,
            ),
            session,
            burst,
            capacity,
            frames_per_callback,
            data_callback,
            data_user: b.data_user,
            error_callback: (b.error_callback != 0).then(|| {
                // SAFETY: the app's AAudioStream_errorCallback.
                unsafe { std::mem::transmute::<usize, ErrorCallback>(b.error_callback) }
            }),
            error_user: b.error_user,
            io,
            state: AtomicI32::new(STATE_OPEN),
            buffer_size: AtomicU32::new(buffer_size),
            frames_written: AtomicI64::new(0),
            frames_read: AtomicI64::new(0),
            base: AtomicI64::new(0),
            control: Mutex::new(()),
            worker: data_callback.map(|_| Worker::new()),
            error_told: AtomicBool::new(false),
        });
        if let Some(w) = &stream.worker {
            w.spawn(&stream);
        }
        let weak = Arc::downgrade(&stream);
        let hook = Box::new(move || lost(&weak));
        match &stream.io {
            Io::Output(s) => {
                audio::fx::attach(s, session);
                s.disconnect.on_lost(hook)
            }
            Io::Input { capture, .. } => capture.disconnect.on_lost(hook),
        }
        Ok(Arc::into_raw(stream))
    }

    /// Frames each data callback gets.
    pub(super) fn callback_frames(&self) -> u32 {
        if self.frames_per_callback > 0 {
            self.frames_per_callback
        } else {
            self.burst
        }
    }

    pub(super) fn lost(&self) -> bool {
        match &self.io {
            Io::Output(s) => s.disconnect.lost(),
            Io::Input { capture, .. } => capture.disconnect.lost(),
        }
    }

    /// Frames an output keeps queued: the buffer size, and at least the backend's period.
    pub(super) fn fill_target(&self, s: &Stream) -> usize {
        let size = self.buffer_size.load(Ordering::Relaxed);
        size.max(s.pull_frames()).min(self.capacity) as usize
    }

    /// The internal state, after completing a drained stop.
    pub(super) fn internal_state(&self) -> i32 {
        let state = self.state.load(Ordering::SeqCst);
        if state == STATE_STOPPING
            && let Io::Output(s) = &self.io
            && s.state() == out::STOPPED
        {
            let _ = self.state.compare_exchange(
                STATE_STOPPING,
                STATE_STOPPED,
                Ordering::SeqCst,
                Ordering::SeqCst,
            );
            return STATE_STOPPED;
        }
        state
    }

    /// `getState`: DISCONNECTED once the device is lost.
    pub(super) fn external_state(&self) -> i32 {
        if self.lost() {
            STATE_DISCONNECTED
        } else {
            self.internal_state()
        }
    }

    fn on_callback_thread(&self) -> bool {
        self.worker.as_ref().is_some_and(Worker::is_current)
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, ()> {
        self.control.lock().unwrap_or_else(|e| e.into_inner())
    }

    pub(super) fn start(&self) -> Res {
        if self.on_callback_thread() {
            return ERROR_INVALID_STATE;
        }
        let _g = self.lock();
        if self.lost() {
            return ERROR_INVALID_STATE;
        }
        match self.internal_state() {
            STATE_OPEN | STATE_PAUSING | STATE_PAUSED | STATE_STOPPING | STATE_STOPPED
            | STATE_FLUSHING | STATE_FLUSHED => {}
            _ => return ERROR_INVALID_STATE,
        }
        match &self.io {
            Io::Output(s) => {
                if s.play() {
                    audio::start(s);
                }
            }
            Io::Input { capture, reading } => {
                let _r = reading.lock().unwrap_or_else(|e| e.into_inner());
                // Restarting drops what the last recording left unread: reading catches up.
                let read = self
                    .frames_read
                    .load(Ordering::SeqCst)
                    .max(self.frames_written.load(Ordering::SeqCst));
                self.frames_read.store(read, Ordering::SeqCst);
                self.base.store(read, Ordering::SeqCst);
                if capture.start() {
                    audio::start_capture(capture);
                    microphone::record_access();
                }
            }
        }
        self.state.store(STATE_STARTED, Ordering::SeqCst);
        if let Some(w) = &self.worker {
            w.enable(true);
        }
        OK
    }

    pub(super) fn pause(&self) -> Res {
        let Io::Output(s) = &self.io else {
            return ERROR_UNIMPLEMENTED;
        };
        if self.on_callback_thread() {
            return ERROR_INVALID_STATE;
        }
        let _g = self.lock();
        match self.internal_state() {
            STATE_STARTING | STATE_STARTED => {
                if let Some(w) = &self.worker {
                    w.enable(false);
                }
                s.pause();
                s.running.store(false, Ordering::SeqCst);
                audio::pause(s);
            }
            STATE_OPEN | STATE_STOPPED | STATE_FLUSHED => {}
            STATE_PAUSING | STATE_PAUSED => return OK,
            _ => return ERROR_INVALID_STATE,
        }
        self.state.store(STATE_PAUSED, Ordering::SeqCst);
        OK
    }

    pub(super) fn flush(&self) -> Res {
        let Io::Output(s) = &self.io else {
            return ERROR_UNIMPLEMENTED;
        };
        if self.on_callback_thread() {
            return ERROR_INVALID_STATE;
        }
        let _g = self.lock();
        match self.internal_state() {
            STATE_OPEN | STATE_PAUSED | STATE_STOPPED | STATE_FLUSHED => {}
            _ => return ERROR_INVALID_STATE,
        }
        s.flush();
        // What was queued counts as read (AOSP's incrementFramesRead).
        self.base
            .store(self.frames_written.load(Ordering::SeqCst), Ordering::SeqCst);
        self.state.store(STATE_FLUSHED, Ordering::SeqCst);
        OK
    }

    pub(super) fn stop(&self) -> Res {
        if self.on_callback_thread() {
            return ERROR_INVALID_STATE;
        }
        let _g = self.lock();
        self.stop_locked()
    }

    /// A data callback returned `AAUDIO_CALLBACK_RESULT_STOP` (on the callback thread).
    pub(super) fn stop_from_callback(&self) {
        let _g = self.lock();
        self.stop_locked();
    }

    fn stop_locked(&self) -> Res {
        match self.internal_state() {
            STATE_STARTING | STATE_STARTED => {}
            STATE_OPEN | STATE_PAUSED | STATE_FLUSHED => {
                self.state.store(STATE_STOPPED, Ordering::SeqCst);
                return OK;
            }
            STATE_STOPPING | STATE_STOPPED => return OK,
            _ => return ERROR_INVALID_STATE,
        }
        if let Some(w) = &self.worker {
            w.enable(false);
        }
        match &self.io {
            Io::Output(s) => {
                // What was written counts as read now (AOSP's catchUpTo); the backend plays
                // it out, then the state becomes STOPPED.
                self.base
                    .store(self.frames_written.load(Ordering::SeqCst), Ordering::SeqCst);
                s.stop();
                self.state.store(STATE_STOPPING, Ordering::SeqCst);
            }
            Io::Input { capture, .. } => {
                self.frames_written
                    .store(self.input_written(capture), Ordering::SeqCst);
                capture.stop();
                if capture.live {
                    audio::stop_capture(capture);
                }
                self.state.store(STATE_STOPPED, Ordering::SeqCst);
            }
        }
        OK
    }

    /// `AAudioStream_release`: stops the callbacks and frees the backend stream; the handle
    /// keeps answering getters (CLOSING) until closed.
    pub(super) fn release(&self) -> Res {
        if self.on_callback_thread() {
            return ERROR_INVALID_STATE;
        }
        {
            let _g = self.lock();
            if self.state.load(Ordering::SeqCst) >= STATE_CLOSING {
                return OK;
            }
            if let Some(w) = &self.worker {
                w.quit();
            }
        }
        // Without the lock: a callback returning STOP takes it.
        if let Some(w) = &self.worker {
            w.join();
        }
        let _g = self.lock();
        match &self.io {
            Io::Output(s) => {
                s.release();
                audio::remove(s);
            }
            Io::Input { capture, .. } => {
                if self.internal_state() == STATE_STARTED {
                    self.frames_written
                        .store(self.input_written(capture), Ordering::SeqCst);
                }
                capture.stop();
                capture.release();
                if capture.live {
                    audio::stop_capture(capture);
                    audio::remove_capture(capture);
                }
            }
        }
        self.state.store(STATE_CLOSING, Ordering::SeqCst);
        OK
    }

    pub(super) fn wait_for_state_change(
        &self,
        current: i32,
        next: *mut i32,
        timeout_nanos: i64,
    ) -> Res {
        let deadline = Instant::now() + Duration::from_nanos(timeout_nanos.max(0) as u64);
        loop {
            let state = self.external_state();
            if state != current || Instant::now() >= deadline {
                if !next.is_null() {
                    // SAFETY: a non-null out-pointer from the app.
                    unsafe { *next = state };
                }
                return if state == current { ERROR_TIMEOUT } else { OK };
            }
            let left = deadline.saturating_duration_since(Instant::now());
            thread::sleep(left.min(Duration::from_millis(1)));
        }
    }

    /// `AAudioStream_close` after a release: the handle is given back.
    pub(super) fn mark_closed(&self) {
        self.state.store(STATE_CLOSED, Ordering::SeqCst);
    }

    /// Reports `error` to the app's error callback, if any, once per stream.
    pub(super) fn tell_error(self: &Arc<AStream>, error: Res) {
        if !self.error_told.swap(true, Ordering::SeqCst)
            && let Some(cb) = self.error_callback
        {
            // SAFETY: the app's error callback with its stream and user data.
            unsafe { cb(Arc::as_ptr(self), self.error_user, error) };
        }
    }

    /// Whether the loss of the device was reported (or there was nobody to tell).
    pub(super) fn error_told(&self) -> bool {
        self.error_told.load(Ordering::SeqCst)
    }

    /// Writes `frames` app frames from `buf` into the output, waiting up to `timeout` for
    /// room below the buffer size; frames accepted.
    pub(super) fn write(&self, buf: *const u8, frames: usize, timeout: Duration) -> Res {
        let Io::Output(s) = &self.io else {
            return ERROR_UNIMPLEMENTED;
        };
        if self.lost() {
            return ERROR_DISCONNECTED;
        }
        if self.internal_state() >= STATE_CLOSING {
            return ERROR_INVALID_STATE;
        }
        let afb = self.pcm.sample_bytes() * self.channels as usize;
        let bfb = s.format.frame_bytes();
        let deadline = Instant::now() + timeout;
        let mut done = 0;
        loop {
            let seen = s.reads();
            let room = self.fill_target(s).saturating_sub(s.queued_frames());
            let n = room.min(frames - done);
            if n > 0 {
                let at = done * afb;
                // SAFETY: the app's buffer holds `frames` frames.
                let src = unsafe { std::slice::from_raw_parts(buf.add(at), (frames - done) * afb) };
                let wrote = s.write(n * bfb, false, |dst, off| {
                    self.pcm.to_backend(&src[self.pcm.app_bytes(off)..], dst);
                }) / bfb;
                self.frames_written
                    .fetch_add(wrote as i64, Ordering::SeqCst);
                done += wrote;
            }
            let now = Instant::now();
            if done == frames || now >= deadline || self.lost() {
                break;
            }
            let period =
                Duration::from_micros(u64::from(self.burst) * 1_000_000 / u64::from(self.rate));
            s.wait_read(
                seen,
                (deadline - now).min(period.max(Duration::from_millis(1))),
            );
        }
        done as Res
    }

    /// Reads up to `frames` app frames into `buf`, waiting up to `timeout` while recording.
    pub(super) fn read(&self, buf: *mut u8, frames: usize, timeout: Duration) -> Res {
        let Io::Input { capture, reading } = &self.io else {
            return ERROR_UNIMPLEMENTED;
        };
        if self.lost() {
            return ERROR_DISCONNECTED;
        }
        if self.internal_state() >= STATE_CLOSING {
            return ERROR_INVALID_STATE;
        }
        let afb = self.pcm.sample_bytes() * self.channels as usize;
        let bfb = capture.format.frame_bytes();
        // SAFETY: the app's buffer holds `frames` frames.
        let dst = unsafe { std::slice::from_raw_parts_mut(buf, frames * afb) };
        let deadline = Instant::now() + timeout;
        let mut done = 0;
        loop {
            let n = {
                let _r = reading.lock().unwrap_or_else(|e| e.into_inner());
                let at = done * afb;
                capture.read((frames - done) * bfb, false, |src, off| {
                    self.pcm
                        .to_app(src, &mut dst[at + self.pcm.app_bytes(off)..]);
                }) / bfb
            };
            done += n;
            self.frames_read.fetch_add(n as i64, Ordering::SeqCst);
            let now = Instant::now();
            if done == frames
                || now >= deadline
                || capture.state() != capture::RECORDING
                || self.lost()
            {
                break;
            }
            let need =
                ((frames - done) as u64 * 1_000_000 / u64::from(self.rate)).clamp(1_000, 10_000);
            thread::sleep((deadline - now).min(Duration::from_micros(need)));
        }
        done as Res
    }

    /// An input's frames written: the capture's count since its start, after the base.
    fn input_written(&self, capture: &Capture) -> i64 {
        let captured = capture.timestamp().map_or(0, |(f, _)| f as i64);
        (self.base.load(Ordering::SeqCst) + captured).max(self.frames_read.load(Ordering::SeqCst))
    }

    pub(super) fn frames_written(&self) -> i64 {
        match &self.io {
            Io::Output(_) => self.frames_written.load(Ordering::SeqCst),
            Io::Input { capture, .. } => {
                if self.internal_state() == STATE_STARTED {
                    let w = self.input_written(capture);
                    self.frames_written.fetch_max(w, Ordering::SeqCst);
                }
                self.frames_written.load(Ordering::SeqCst)
            }
        }
    }

    pub(super) fn frames_read(&self) -> i64 {
        match &self.io {
            Io::Output(s) => {
                let played = s.position(audio::monotonic_nanos()) as i64;
                (self.base.load(Ordering::SeqCst) + played)
                    .min(self.frames_written.load(Ordering::SeqCst))
            }
            Io::Input { .. } => self.frames_read.load(Ordering::SeqCst),
        }
    }

    pub(super) fn timestamp(&self, clock: i32, position: *mut i64, nanos: *mut i64) -> Res {
        if position.is_null() || nanos.is_null() {
            return ERROR_NULL;
        }
        if clock != libc::CLOCK_MONOTONIC && clock != libc::CLOCK_BOOTTIME {
            return ERROR_ILLEGAL_ARGUMENT;
        }
        if self.external_state() != STATE_STARTED {
            return ERROR_INVALID_STATE;
        }
        let stamp = match &self.io {
            Io::Output(s) => s.timestamp(),
            Io::Input { capture, .. } => capture.timestamp(),
        };
        let Some((frames, at)) = stamp else {
            return ERROR_INVALID_STATE;
        };
        let at = if clock == libc::CLOCK_BOOTTIME {
            at + clock_nanos(libc::CLOCK_BOOTTIME) - audio::monotonic_nanos()
        } else {
            at
        };
        // SAFETY: non-null out-pointers from the app.
        unsafe {
            *position = self.base.load(Ordering::SeqCst) + frames as i64;
            *nanos = at;
        }
        OK
    }

    pub(super) fn set_buffer_size(&self, frames: i32) -> Res {
        if self.direction == DIRECTION_INPUT {
            return self.capacity as Res;
        }
        let n = (frames.max(0) as u32).clamp(self.burst, self.capacity);
        self.buffer_size.store(n, Ordering::Relaxed);
        n as Res
    }

    pub(super) fn buffer_size(&self) -> i32 {
        if self.direction == DIRECTION_INPUT {
            self.capacity as i32
        } else {
            self.buffer_size.load(Ordering::Relaxed) as i32
        }
    }
}

/// The backend lost the device (PipeWire loop thread): the callback thread tells the app,
/// or a thread of its own does when there is none (callbacks never run on PipeWire's
/// threads).
fn lost(weak: &Weak<AStream>) {
    let Some(stream) = weak.upgrade() else {
        return;
    };
    eprintln!("W/AAudio: stream lost its device; disconnected");
    match &stream.worker {
        Some(w) => w.wake(),
        None if stream.error_callback.is_some() => {
            let _ = thread::Builder::new()
                .name("AAudioError".into())
                .spawn(move || stream.tell_error(ERROR_DISCONNECTED));
        }
        None => {}
    }
}

fn clock_nanos(clock: libc::clockid_t) -> i64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: `ts` is a valid out-pointer.
    unsafe { libc::clock_gettime(clock, &mut ts) };
    ts.tv_sec * 1_000_000_000 + ts.tv_nsec
}

#[cfg(test)]
mod tests {
    //! Inputs record paced silence here (no VM: "Allow privately") and outputs are never
    //! started, so nothing connects to an audio server; the end-to-end test plays on the
    //! null sink.

    use std::sync::atomic::AtomicUsize;

    use super::*;
    use crate::ndk::shim::aaudio::{
        DIRECTION_OUTPUT, ERROR_ILLEGAL_ARGUMENT, FORMAT_PCM_I16, FORMAT_PCM_I24_PACKED,
    };

    fn open(b: &Builder) -> Arc<AStream> {
        assert_eq!(b.validate(), OK);
        // SAFETY: the handle `open` returned, owned by the test from here.
        unsafe { Arc::from_raw(AStream::open(b).unwrap()) }
    }

    fn input(rate: i32) -> Builder {
        let mut b = Builder::new();
        b.direction = DIRECTION_INPUT;
        b.rate = rate;
        b.format = FORMAT_PCM_I16;
        b.mask = CHANNEL_MONO;
        b
    }

    #[test]
    fn a_blocking_input_reads_paced_silence_with_positions() {
        let s = open(&input(8000));
        assert_eq!(s.external_state(), STATE_OPEN);
        assert_eq!(s.pause(), ERROR_UNIMPLEMENTED, "inputs don't pause");
        assert_eq!(s.flush(), ERROR_UNIMPLEMENTED);
        assert_eq!(s.start(), OK);
        assert_eq!(s.start(), ERROR_INVALID_STATE, "already started");
        let mut buf = [0x55u8; 800];
        let t = Instant::now();
        // 400 frames at 8 kHz: 50 ms.
        assert_eq!(s.read(buf.as_mut_ptr(), 400, Duration::from_secs(1)), 400);
        let ms = t.elapsed().as_millis();
        assert!((40..500).contains(&ms), "paced: {ms} ms");
        assert!(buf.iter().all(|&b| b == 0));
        assert_eq!(s.frames_read(), 400);
        assert!(s.frames_written() >= 400);
        let (mut pos, mut at) = (0, 0);
        assert_eq!(s.timestamp(libc::CLOCK_MONOTONIC, &mut pos, &mut at), OK);
        assert!(pos >= 400 && at > 0);
        assert_eq!(
            s.timestamp(libc::CLOCK_REALTIME, &mut pos, &mut at),
            ERROR_ILLEGAL_ARGUMENT
        );
        assert_eq!(s.stop(), OK);
        assert_eq!(s.external_state(), STATE_STOPPED);
        assert_eq!(
            s.timestamp(libc::CLOCK_MONOTONIC, &mut pos, &mut at),
            ERROR_INVALID_STATE
        );
        // A timed-out read of a stopped input returns what is there, at once.
        assert_eq!(s.read(buf.as_mut_ptr(), 400, Duration::from_secs(1)), 0);
        assert_eq!(s.release(), OK);
        assert_eq!(s.external_state(), STATE_CLOSING);
        assert_eq!(s.start(), ERROR_INVALID_STATE);
    }

    static FRAMES: AtomicUsize = AtomicUsize::new(0);
    static STOP_RESULT: AtomicI32 = AtomicI32::new(1);

    /// Counts frames; on the 5th block tries to stop from the callback (refused), then asks
    /// to stop by its result.
    unsafe extern "C" fn record(s: *const AStream, _: usize, data: *mut c_void, n: i32) -> i32 {
        // SAFETY: a block of `n` I24 mono frames.
        let block = unsafe { std::slice::from_raw_parts(data.cast::<u8>(), n as usize * 3) };
        assert!(block.iter().all(|&b| b == 0));
        let total = FRAMES.fetch_add(n as usize, Ordering::SeqCst) + n as usize;
        if total >= 5 * n as usize {
            // SAFETY: the stream handle the callback got.
            STOP_RESULT.store(unsafe { &*s }.stop(), Ordering::SeqCst);
            return 1;
        }
        0
    }

    #[test]
    fn an_input_callback_gets_fixed_blocks_and_stops_by_its_result() {
        let mut b = input(16_000);
        b.format = FORMAT_PCM_I24_PACKED;
        b.data_callback = record as *const () as usize;
        b.frames_per_callback = 160;
        let s = open(&b);
        assert_eq!(s.capacity, 8 * 160, "8 bursts of 10 ms");
        assert_eq!(s.start(), OK);
        let mut next = 0;
        let t = Instant::now();
        assert_eq!(
            s.wait_for_state_change(STATE_STARTED, &mut next, 2_000_000_000),
            OK
        );
        assert_eq!(next, STATE_STOPPED);
        // 5 blocks of 10 ms.
        assert!(
            t.elapsed() >= Duration::from_millis(40),
            "{:?}",
            t.elapsed()
        );
        assert_eq!(FRAMES.load(Ordering::SeqCst), 800);
        assert_eq!(s.frames_read(), 800);
        assert_eq!(STOP_RESULT.load(Ordering::SeqCst), ERROR_INVALID_STATE);
        let mut buf = [0u8; 3];
        assert_eq!(s.read(buf.as_mut_ptr(), 1, Duration::ZERO), 0);
        assert_eq!(
            s.wait_for_state_change(STATE_STOPPED, &mut next, 1_000_000),
            ERROR_TIMEOUT
        );
        assert_eq!(s.release(), OK);
    }

    #[test]
    fn an_output_queues_writes_up_to_its_buffer_size_and_follows_the_state_machine() {
        let mut b = Builder::new();
        b.direction = DIRECTION_OUTPUT;
        b.rate = 48_000;
        b.performance = PERFORMANCE_MODE_LOW_LATENCY;
        b.format = FORMAT_PCM_I16;
        let s = open(&b);
        assert_eq!((s.burst, s.capacity, s.buffer_size()), (240, 1920, 480));
        assert_eq!(s.set_buffer_size(10), 240, "at least a burst");
        assert_eq!(s.set_buffer_size(1 << 20), 1920, "at most the capacity");
        assert_eq!(s.set_buffer_size(960), 960);
        let data = vec![0u8; 2000 * 4];
        // Primes before start, without blocking past the buffer size.
        let t = Instant::now();
        assert_eq!(s.write(data.as_ptr(), 2000, Duration::from_millis(30)), 960);
        assert!(t.elapsed() >= Duration::from_millis(30));
        assert_eq!(s.frames_written(), 960);
        assert_eq!(s.frames_read(), 0);
        let (mut pos, mut at) = (0, 0);
        assert_eq!(
            s.timestamp(libc::CLOCK_MONOTONIC, &mut pos, &mut at),
            ERROR_INVALID_STATE,
            "not started"
        );
        assert_eq!(s.pause(), OK);
        assert_eq!(s.external_state(), STATE_PAUSED);
        assert_eq!(s.flush(), OK);
        assert_eq!(s.external_state(), STATE_FLUSHED);
        assert_eq!(s.frames_read(), 960, "flushed frames count as read");
        assert_eq!(s.stop(), OK);
        assert_eq!(s.external_state(), STATE_STOPPED);
        assert_eq!(s.flush(), OK);
        let mut buf = [0u8; 4];
        assert_eq!(
            s.read(buf.as_mut_ptr(), 1, Duration::ZERO),
            ERROR_UNIMPLEMENTED
        );
        assert_eq!(s.release(), OK);
        assert_eq!(
            s.write(data.as_ptr(), 1, Duration::ZERO),
            ERROR_INVALID_STATE
        );
    }

    static ERRORS: AtomicI32 = AtomicI32::new(0);

    unsafe extern "C" fn on_error(_: *const AStream, user: usize, error: i32) {
        assert_eq!(user, 7);
        ERRORS.store(error, Ordering::SeqCst);
    }

    #[test]
    fn a_lost_device_disconnects_and_calls_the_error_callback() {
        let mut b = Builder::new();
        b.error_callback = on_error as *const () as usize;
        b.error_user = 7;
        let s = open(&b);
        let Io::Output(out) = &s.io else {
            unreachable!()
        };
        out.lose();
        let t = Instant::now();
        while ERRORS.load(Ordering::SeqCst) == 0 && t.elapsed() < Duration::from_secs(5) {
            thread::sleep(Duration::from_millis(1));
        }
        assert_eq!(ERRORS.load(Ordering::SeqCst), ERROR_DISCONNECTED);
        assert_eq!(s.external_state(), STATE_DISCONNECTED);
        assert_eq!(s.start(), ERROR_INVALID_STATE);
        let data = [0u8; 8];
        assert_eq!(
            s.write(data.as_ptr(), 1, Duration::ZERO),
            ERROR_DISCONNECTED
        );
        assert_eq!(s.stop(), OK, "stopping a lost stream is fine");
        assert_eq!(s.release(), OK);
    }
}
