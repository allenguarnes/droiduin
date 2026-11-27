//! Null sink: consumes playing streams at real-time rate and discards the audio.
//!
//! One thread for all streams. While none is running it blocks on its command channel (no
//! wakeups); otherwise it ticks every 10 ms and renders each stream exactly as many frames as
//! its rate says have elapsed since it started, so positions don't drift.

use std::{
    sync::{
        Arc,
        mpsc::{self, Receiver, RecvTimeoutError, Sender},
    },
    thread,
    time::Duration,
};

use super::{
    monotonic_nanos,
    stream::{Render, Stream},
};

const TICK: Duration = Duration::from_millis(10);
/// Largest catch-up after a stall, in milliseconds.
const MAX_CATCH_UP_MS: u64 = 100;

enum Command {
    Start(Arc<Stream>),
    Remove(u32),
    /// Removes a stream and says when it is no longer rendered.
    Hand(u32, Sender<()>),
}

pub(super) struct Output {
    tx: Sender<Command>,
}

struct Running {
    stream: Arc<Stream>,
    since: i64,
    done: u64,
}

impl Output {
    pub(super) fn spawn() -> Self {
        Self::with_tick(TICK)
    }

    fn with_tick(tick: Duration) -> Self {
        let (tx, rx) = mpsc::channel();
        thread::Builder::new()
            .name("droiduin-audio-null".into())
            .spawn(move || run(&rx, tick))
            .expect("spawn null audio thread");
        Self { tx }
    }

    pub(super) fn start(&self, stream: Arc<Stream>) {
        let _ = self.tx.send(Command::Start(stream));
    }

    pub(super) fn remove(&self, id: u32) {
        let _ = self.tx.send(Command::Remove(id));
    }

    /// Removes a stream and returns once this sink no longer renders it, so another consumer
    /// may take it over (a stream has one consumer at a time).
    pub(super) fn hand_over(&self, id: u32) {
        let (done, wait) = mpsc::channel();
        if self.tx.send(Command::Hand(id, done)).is_ok() {
            let _ = wait.recv();
        }
    }
}

fn apply(command: Command, running: &mut Vec<Running>) {
    match command {
        Command::Start(stream) => {
            if !running.iter().any(|r| r.stream.id == stream.id) {
                running.push(Running {
                    stream,
                    since: monotonic_nanos(),
                    done: 0,
                });
            }
        }
        Command::Remove(id) => running.retain(|r| r.stream.id != id),
        Command::Hand(id, done) => {
            running.retain(|r| r.stream.id != id);
            let _ = done.send(());
        }
    }
}

fn run(rx: &Receiver<Command>, tick_every: Duration) {
    let mut running: Vec<Running> = Vec::new();
    let mut scratch = vec![0u8; 64 * 1024];
    loop {
        if running.is_empty() {
            match rx.recv() {
                Ok(command) => apply(command, &mut running),
                Err(_) => return,
            }
        }
        match rx.recv_timeout(tick_every) {
            Ok(command) => {
                apply(command, &mut running);
                while let Ok(command) = rx.try_recv() {
                    apply(command, &mut running);
                }
            }
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => return,
        }
        let now = monotonic_nanos();
        running.retain_mut(|r| tick(r, now, &mut scratch));
    }
}

/// Renders the frames due by `now`; false once the stream went idle.
fn tick(r: &mut Running, now: i64, scratch: &mut [u8]) -> bool {
    let rate = u64::from(r.stream.format.rate);
    let elapsed = (now - r.since).max(0) as u64;
    let mut due = (u128::from(elapsed) * u128::from(rate) / 1_000_000_000) as u64 - r.done;
    let cap = rate * MAX_CATCH_UP_MS / 1000;
    if due > cap {
        r.done += due - cap;
        due = cap;
    }
    let fb = r.stream.format.frame_bytes();
    let per = scratch.len() / fb;
    while due > 0 {
        let n = (due as usize).min(per);
        if r.stream.render(&mut scratch[..n * fb], now, 0) == Render::Idle {
            return false;
        }
        due -= n as u64;
        r.done += n as u64;
    }
    true
}

#[cfg(test)]
mod tests {
    use std::{sync::atomic::Ordering, time::Instant};

    use super::*;
    use crate::audio::{
        ring::ByteRing,
        stream::{Encoding, Format, STOPPED, Source},
    };

    /// AudioTrack's `pause; flush; write(NON_BLOCKING); play; stop` while the sink is ticking:
    /// the stop must drain what was written and reach `STOPPED`.
    #[test]
    fn stop_after_pause_flush_replay_drains() {
        let output = Output::with_tick(Duration::from_micros(50));
        let format = Format {
            encoding: Encoding::S16,
            channels: 1,
            rate: 1_000_000,
        };
        let stream = Arc::new(Stream::new(
            1,
            format,
            3,
            Source::Ring(ByteRing::new(256)),
            0,
        ));
        let data = [1u8; 1024];
        let write = |len: usize, blocking: bool| {
            stream.write(len, blocking, |dst, off| {
                dst.copy_from_slice(&data[off..off + dst.len()])
            })
        };
        let mut seed = 0x9e37_79b9_u32;
        let mut jitter = || {
            seed ^= seed << 13;
            seed ^= seed >> 17;
            seed ^= seed << 5;
            Duration::from_micros(u64::from(seed % 200))
        };
        for i in 0..200 {
            if stream.play() {
                output.start(stream.clone());
            }
            // Blocking writes keep the ring full while the sink plays it.
            assert_eq!(write(384, true), 384);
            // Pause with the ring full, part-drained or underrunning.
            thread::sleep(jitter());
            // What the AudioTrack natives do.
            stream.pause();
            stream.running.store(false, Ordering::SeqCst);
            stream.flush();
            assert_eq!(write(1024, false), 256, "non-blocking write fills the ring");
            if stream.play() {
                output.start(stream.clone());
            }
            stream.stop();
            let start = Instant::now();
            while stream.state() != STOPPED {
                assert!(
                    start.elapsed() < Duration::from_secs(1),
                    "iteration {i}: stuck at head {} with {} frames queued",
                    stream.position(monotonic_nanos()),
                    stream.queued_frames()
                );
                thread::yield_now();
            }
        }
    }
}
