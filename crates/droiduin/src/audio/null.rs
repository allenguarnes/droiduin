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
        let (tx, rx) = mpsc::channel();
        thread::Builder::new()
            .name("droiduin-audio-null".into())
            .spawn(move || run(&rx))
            .expect("spawn null audio thread");
        Self { tx }
    }

    pub(super) fn start(&self, stream: Arc<Stream>) {
        let _ = self.tx.send(Command::Start(stream));
    }

    pub(super) fn remove(&self, id: u32) {
        let _ = self.tx.send(Command::Remove(id));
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
    }
}

fn run(rx: &Receiver<Command>) {
    let mut running: Vec<Running> = Vec::new();
    let mut scratch = vec![0u8; 64 * 1024];
    loop {
        if running.is_empty() {
            match rx.recv() {
                Ok(command) => apply(command, &mut running),
                Err(_) => return,
            }
        }
        match rx.recv_timeout(TICK) {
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
