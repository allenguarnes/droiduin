//! The data-callback thread of an AAudio stream: one per stream with a data callback, made at
//! open and parked until the stream starts, `SCHED_FIFO` (priority 2, reset on fork) when
//! the process may, else at normal priority.
//!
//! Output: each time the backend has read from the stream's ring (a futex wake, see
//! [`Stream::wait_read`]), or after a burst at most, the thread calls the app for fixed-size
//! blocks (`framesPerDataCallback`, else a burst) until the ring holds the buffer size (and
//! at least the backend's period), copying each block in with [`Pcm::to_backend`]. Input:
//! it blocks reading one block from the capture, then hands it to the app. The block buffer
//! is allocated once when the thread starts: nothing on the callback path allocates or
//! takes a contended lock. A callback returning `AAUDIO_CALLBACK_RESULT_STOP` stops the
//! stream as `requestStop` would; a lost device stops the callbacks and calls the error
//! callback (`AAUDIO_ERROR_DISCONNECTED`) from this thread, as AOSP's legacy path does.
//!
//! [`Stream::wait_read`]: crate::audio::stream::Stream::wait_read
//! [`Pcm::to_backend`]: super::pcm::Pcm::to_backend

use std::{
    sync::{
        Arc, Condvar, Mutex,
        atomic::{AtomicBool, AtomicI32, Ordering},
    },
    thread,
    time::Duration,
};

use super::{
    ERROR_DISCONNECTED,
    stream::{AStream, Io},
};
use crate::audio::{capture, stream::Stream};

/// `AAUDIO_CALLBACK_RESULT_CONTINUE`.
const CONTINUE: i32 = 0;
/// `SCHED_FIFO` priority of callback threads (AOSP asks for 2–3 for fast tracks).
const PRIORITY: i32 = 2;

pub(super) struct Worker {
    /// The app should get callbacks (started, and not stopped by a callback).
    enabled: AtomicBool,
    quit: AtomicBool,
    /// Wakes a parked thread on enable, quit and loss.
    park: Mutex<()>,
    cond: Condvar,
    thread: Mutex<Option<thread::JoinHandle<()>>>,
    /// The thread's tid, so control calls from the callback can be refused.
    tid: AtomicI32,
}

impl Worker {
    pub(super) fn new() -> Worker {
        Worker {
            enabled: AtomicBool::new(false),
            quit: AtomicBool::new(false),
            park: Mutex::new(()),
            cond: Condvar::new(),
            thread: Mutex::new(None),
            tid: AtomicI32::new(0),
        }
    }

    pub(super) fn spawn(&self, stream: &Arc<AStream>) {
        let stream = stream.clone();
        let handle = thread::Builder::new()
            .name("AAudioCallback".into())
            .spawn(move || run(&stream));
        match handle {
            Ok(h) => *self.thread.lock().unwrap_or_else(|e| e.into_inner()) = Some(h),
            Err(e) => eprintln!("E/AAudio: no callback thread: {e}"),
        }
    }

    pub(super) fn is_current(&self) -> bool {
        // SAFETY: gettid has no preconditions.
        self.tid.load(Ordering::Relaxed) == unsafe { libc::gettid() }
    }

    pub(super) fn enable(&self, on: bool) {
        self.enabled.store(on, Ordering::SeqCst);
        if on {
            self.wake();
        }
    }

    pub(super) fn quit(&self) {
        self.enabled.store(false, Ordering::SeqCst);
        self.quit.store(true, Ordering::SeqCst);
        self.wake();
    }

    /// Waits for the thread to end (after [`Worker::quit`]).
    pub(super) fn join(&self) {
        let handle = self.thread.lock().unwrap_or_else(|e| e.into_inner()).take();
        if let Some(h) = handle {
            let _ = h.join();
        }
    }

    pub(super) fn wake(&self) {
        // Taking the lock orders the change before a parking thread's check-then-wait.
        drop(self.park.lock().unwrap_or_else(|e| e.into_inner()));
        self.cond.notify_all();
    }

    fn running(&self) -> bool {
        self.enabled.load(Ordering::SeqCst) && !self.quit.load(Ordering::SeqCst)
    }
}

fn run(stream: &Arc<AStream>) {
    let Some(worker) = &stream.worker else {
        return;
    };
    // SAFETY: gettid has no preconditions.
    worker
        .tid
        .store(unsafe { libc::gettid() }, Ordering::Relaxed);
    raise_priority();
    let frames = stream.callback_frames() as usize;
    let mut block = vec![0u8; frames * stream.pcm.sample_bytes() * stream.channels as usize];
    loop {
        if worker.quit.load(Ordering::SeqCst) {
            return;
        }
        if stream.lost() && !stream.error_told() {
            worker.enabled.store(false, Ordering::SeqCst);
            stream.tell_error(ERROR_DISCONNECTED);
        }
        if !worker.running() || stream.lost() {
            // Until started, quit, or lost with the app not told yet.
            let guard = worker.park.lock().unwrap_or_else(|e| e.into_inner());
            let _guard = worker
                .cond
                .wait_while(guard, |_| {
                    let lost = stream.lost();
                    !(worker.quit.load(Ordering::SeqCst)
                        || (worker.enabled.load(Ordering::SeqCst) && !lost)
                        || (lost && !stream.error_told()))
                })
                .unwrap_or_else(|e| e.into_inner());
            continue;
        }
        let stop = match &stream.io {
            Io::Output(s) => output_cycle(stream, worker, s, &mut block, frames),
            Io::Input { capture, reading } => {
                input_cycle(stream, worker, capture, reading, &mut block, frames)
            }
        };
        if stop {
            stream.stop_from_callback();
        }
    }
}

/// Fills the output up to its target, then waits for the backend's next read. True when
/// the app asked to stop.
fn output_cycle(
    stream: &Arc<AStream>,
    worker: &Worker,
    s: &Stream,
    block: &mut [u8],
    frames: usize,
) -> bool {
    let seen = s.reads();
    let bfb = s.format.frame_bytes();
    let capacity = stream.capacity as usize;
    while worker.running() && !stream.lost() {
        let queued = s.queued_frames();
        if queued >= stream.fill_target(s) || queued + frames > capacity {
            break;
        }
        let result = call(stream, block, frames);
        let pcm = stream.pcm;
        let wrote = s.write(frames * bfb, false, |dst, off| {
            pcm.to_backend(&block[pcm.app_bytes(off)..], dst);
        });
        stream
            .frames_written
            .fetch_add((wrote / bfb) as i64, Ordering::SeqCst);
        if result != CONTINUE {
            return true;
        }
    }
    let period = u64::from(stream.burst) * 1_000_000 / u64::from(stream.rate);
    s.wait_read(seen, Duration::from_micros(period.max(1_000)));
    false
}

/// Reads one block from the capture and hands it to the app. True when the app asked to
/// stop.
fn input_cycle(
    stream: &Arc<AStream>,
    worker: &Worker,
    capture: &capture::Capture,
    reading: &Mutex<()>,
    block: &mut [u8],
    frames: usize,
) -> bool {
    let want = frames * capture.format.frame_bytes();
    let pcm = stream.pcm;
    let got = {
        let _r = reading.lock().unwrap_or_else(|e| e.into_inner());
        capture.read(want, true, |src, off| {
            pcm.to_app(src, &mut block[pcm.app_bytes(off)..]);
        })
    };
    if got < want || !worker.running() {
        // Stopped mid-block: the partial block is dropped, as a stopped AudioRecord's.
        if got < want && capture.state() == capture::RECORDING {
            thread::sleep(Duration::from_millis(1));
        }
        return false;
    }
    let result = call(stream, block, frames);
    stream
        .frames_read
        .fetch_add(frames as i64, Ordering::SeqCst);
    result != CONTINUE
}

/// Calls the app's data callback with `block`.
fn call(stream: &Arc<AStream>, block: &mut [u8], frames: usize) -> i32 {
    let Some(cb) = stream.data_callback else {
        return 1;
    };
    // SAFETY: the app's data callback with its stream, user data and a block of `frames`
    // frames in the stream's format.
    unsafe {
        cb(
            Arc::as_ptr(stream),
            stream.data_user,
            block.as_mut_ptr().cast(),
            frames as i32,
        )
    }
}

/// Makes the calling thread `SCHED_FIFO` when the process may (RLIMIT_RTPRIO or RTKit-like
/// grants); otherwise it stays at normal priority.
fn raise_priority() {
    let param = libc::sched_param {
        sched_priority: PRIORITY,
    };
    // SAFETY: pid 0 is the calling thread; `param` is valid.
    unsafe { libc::sched_setscheduler(0, libc::SCHED_FIFO | libc::SCHED_RESET_ON_FORK, &param) };
}
