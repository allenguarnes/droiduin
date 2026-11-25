//! The stand-in camera of "Allow privately": a thread that publishes the placeholder picture
//! ([`super::convert::placeholder`]) at the asked size and rate, timestamped like a camera.

use std::{
    io,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    thread,
    time::Duration,
};

use super::{Feed, Frame, convert};
use crate::audio::monotonic_nanos;

pub(super) struct Source {
    stop: Arc<AtomicBool>,
    thread: thread::JoinHandle<()>,
}

impl Source {
    pub(super) fn start((w, h): (u32, u32), fps: u32, feed: Arc<Feed>) -> io::Result<Source> {
        let stop = Arc::new(AtomicBool::new(false));
        let stopped = stop.clone();
        let thread = thread::Builder::new()
            .name("droiduin-camera".into())
            .spawn(move || {
                let mut picture = Frame::default();
                picture.resize(w, h);
                convert::placeholder(&mut picture);
                let mut work = Frame::default();
                let period = 1_000_000_000 / i64::from(fps.max(1));
                let mut due = monotonic_nanos();
                while !stopped.load(Ordering::Acquire) {
                    let start = monotonic_nanos();
                    work.resize(w, h);
                    work.data.copy_from_slice(&picture.data);
                    work.timestamp = monotonic_nanos();
                    work.cost_ns = (work.timestamp - start) as u32;
                    feed.publish(&mut work);
                    due += period;
                    let wait = due - monotonic_nanos();
                    if wait > 0 {
                        thread::park_timeout(Duration::from_nanos(wait as u64));
                    } else {
                        due = monotonic_nanos();
                    }
                }
            })?;
        Ok(Source { stop, thread })
    }

    pub(super) fn stop(self) {
        self.stop.store(true, Ordering::Release);
        self.thread.thread().unpark();
        let _ = self.thread.join();
    }
}
