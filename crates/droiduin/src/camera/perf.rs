//! Per-stage timings of an open camera, printed every two seconds with
//! `DROIDUIN_CAMERA_PERF=1` (`tests/framework/camera.sh` performance runs). Measuring is a
//! clock read per stage and always on; only printing is switched.
//!
//! Stages: `source` is the source thread's work per frame (MJPEG decode or raw copy into
//! I420), `surface`, `nv21` and `still` the consumer's conversions per output (a Surface
//! post, an ImageReader or preview callback frame, a still before its JPEG encoding, which
//! runs on another thread), `deliver` the capture thread's
//! whole turn per frame (outputs and the framework's Java around them). `dropped` counts
//! frames the source published that the consumer never took (it was busy).

use std::{
    sync::OnceLock,
    time::{Duration, Instant},
};

const PERIOD: Duration = Duration::from_secs(2);

fn enabled() -> bool {
    static ENABLED: OnceLock<bool> = OnceLock::new();
    *ENABLED.get_or_init(|| std::env::var_os("DROIDUIN_CAMERA_PERF").is_some_and(|v| v == "1"))
}

/// An output conversion, for [`Perf::output`].
#[derive(Debug, Clone, Copy)]
pub(crate) enum Output {
    Surface,
    Nv21,
    /// A still's conversion (its JPEG encoding runs on another thread).
    Still,
}

#[derive(Debug, Default, Clone, Copy)]
struct Stage {
    ns: u64,
    count: u32,
}

impl Stage {
    fn add(&mut self, ns: u64) {
        self.ns += ns;
        self.count += 1;
    }

    fn ms(&self) -> f64 {
        self.ns as f64 / 1e6 / f64::from(self.count.max(1))
    }
}

/// One camera's timings since the last report.
#[derive(Debug)]
pub(crate) struct Perf {
    since: Instant,
    /// The feed's count when this period started; `None` before the first frame.
    published: Option<u64>,
    taken: u32,
    source: Stage,
    outputs: [Stage; 3],
    deliver: Stage,
    /// When the last frame was taken; its turn ends at the next wait.
    turn: Option<Instant>,
}

impl Default for Perf {
    fn default() -> Perf {
        Perf {
            since: Instant::now(),
            published: None,
            taken: 0,
            source: Stage::default(),
            outputs: [Stage::default(); 3],
            deliver: Stage::default(),
            turn: None,
        }
    }
}

impl Perf {
    /// The capture thread waits for the next frame: the last frame's turn ended.
    pub(crate) fn waiting(&mut self) {
        if let Some(t) = self.turn.take() {
            self.deliver.add(t.elapsed().as_nanos() as u64);
        }
    }

    /// A frame was taken that cost the source `source_ns`.
    pub(crate) fn taken(&mut self, source_ns: u32) {
        self.taken += 1;
        self.source.add(u64::from(source_ns));
        self.turn = Some(Instant::now());
    }

    /// Output `o`'s conversion started at `start` and just ended.
    pub(crate) fn output(&mut self, o: Output, start: Instant) {
        self.outputs[o as usize].add(start.elapsed().as_nanos() as u64);
    }

    /// Prints (when enabled) once a period passed; `published` is the feed's count of frames
    /// so far, `size` the frame size.
    pub(crate) fn report(&mut self, published: u64, size: (u32, u32)) {
        let Some(base) = self.published else {
            // The first frame starts the first period.
            *self = Perf {
                published: Some(published),
                turn: self.turn,
                ..Perf::default()
            };
            return;
        };
        let elapsed = self.since.elapsed();
        if elapsed < PERIOD {
            return;
        }
        if enabled() {
            let [surface, nv21, still] = self.outputs;
            eprintln!(
                "I/droiduin: camera perf: {}x{} fps={:.1} dropped={} source={:.2}ms \
                 surface={:.2}ms/{} nv21={:.2}ms/{} still={:.2}ms/{} deliver={:.2}ms",
                size.0,
                size.1,
                f64::from(self.taken) / elapsed.as_secs_f64(),
                (published - base).saturating_sub(u64::from(self.taken)),
                self.source.ms(),
                surface.ms(),
                surface.count,
                nv21.ms(),
                nv21.count,
                still.ms(),
                still.count,
                self.deliver.ms(),
            );
        }
        *self = Perf {
            published: Some(published),
            turn: self.turn,
            ..Perf::default()
        };
    }
}
