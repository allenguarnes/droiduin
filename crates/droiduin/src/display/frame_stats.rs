//! Frame times of an app's EGL swaps on a SurfaceView surface ([`Subsurface::swap`]), printed
//! about once a second with `DROIDUIN_FRAME_STATS=1`, to tell where dropped frames come from:
//! the app, the wait for the compositor, or the driver.
//!
//! Recording a frame allocates nothing: samples go into buffers made with the surface's first
//! swap and reused from report to report.
//!
//! [`Subsurface::swap`]: super::Subsurface::swap

use std::{
    sync::OnceLock,
    time::{Duration, Instant},
};

const PERIOD: Duration = Duration::from_secs(1);
/// Most frames in one report: a surface swapping faster (swap interval 0) reports early, so
/// the buffers never grow.
const CAPACITY: usize = 4096;
/// Frame intervals above these count as hitches, µs.
const HITCH: u32 = 25_000;
const LONG_HITCH: u32 = 50_000;

/// Whether `DROIDUIN_FRAME_STATS` is on (set, and neither empty nor `0`); read once.
pub(super) fn enabled() -> bool {
    static ENABLED: OnceLock<bool> = OnceLock::new();
    *ENABLED.get_or_init(|| {
        std::env::var_os("DROIDUIN_FRAME_STATS").is_some_and(|v| !v.is_empty() && v != "0")
    })
}

/// Runs `f` and, with `on`, measures it; without, reads no clock and returns zero.
pub(super) fn timed<R>(on: bool, f: impl FnOnce() -> R) -> (R, Duration) {
    let start = on.then(Instant::now);
    let r = f();
    (r, start.map_or(Duration::ZERO, |t| t.elapsed()))
}

/// One swap's times.
pub(super) struct Swap {
    pub(super) entry: Instant,
    pub(super) exit: Instant,
    /// Waiting for the previous frame's callback.
    pub(super) wait: Duration,
    /// In `eglSwapBuffers`.
    pub(super) driver: Duration,
}

/// One surface's frames since the last report, µs.
pub(super) struct FrameStats {
    /// When this period started: the exit of the last swap reported.
    since: Instant,
    last_exit: Instant,
    /// From one swap's exit to the next's.
    total: Vec<u32>,
    /// From one swap's exit to the next's entry.
    app: Vec<u32>,
    wait: Vec<u32>,
    driver: Vec<u32>,
}

impl FrameStats {
    /// Starts measuring at `exit`, the end of the surface's first swap.
    pub(super) fn new(exit: Instant) -> FrameStats {
        let samples = || Vec::with_capacity(CAPACITY);
        FrameStats {
            since: exit,
            last_exit: exit,
            total: samples(),
            app: samples(),
            wait: samples(),
            driver: samples(),
        }
    }

    /// Records a swap. Returns the report line when a period has passed, and starts the next.
    pub(super) fn record(&mut self, swap: &Swap) -> Option<String> {
        self.total.push(us(swap.exit - self.last_exit));
        self.app.push(us(swap.entry - self.last_exit));
        self.wait.push(us(swap.wait));
        self.driver.push(us(swap.driver));
        self.last_exit = swap.exit;
        let elapsed = swap.exit - self.since;
        if elapsed < PERIOD && self.total.len() < CAPACITY {
            return None;
        }
        let line = self.report(elapsed);
        self.since = swap.exit;
        for samples in self.all() {
            samples.clear();
        }
        Some(line)
    }

    fn all(&mut self) -> [&mut Vec<u32>; 4] {
        [
            &mut self.total,
            &mut self.app,
            &mut self.wait,
            &mut self.driver,
        ]
    }

    /// The line for the samples of `elapsed`, at least one; sorts them.
    fn report(&mut self, elapsed: Duration) -> String {
        for samples in self.all() {
            samples.sort_unstable();
        }
        let n = self.total.len();
        let over = |limit: u32| n - self.total.partition_point(|&t| t <= limit);
        let part = |s: &[u32]| {
            let [p50, p95, max] = [50, 95, 100].map(|p| ms(percentile(s, p)));
            format!("{p50:.1}/{p95:.1}/{max:.1}")
        };
        let [p50, p95, p99, max] = [50, 95, 99, 100].map(|p| ms(percentile(&self.total, p)));
        format!(
            "I/droiduin: frame-stats fps={:.1} n={n} total={p50:.1}/{p95:.1}/{p99:.1}/{max:.1}ms \
             (app={} wait={} driver={}) hitches(>25ms)={} (>50ms)={}",
            n as f64 / elapsed.as_secs_f64(),
            part(&self.app),
            part(&self.wait),
            part(&self.driver),
            over(HITCH),
            over(LONG_HITCH),
        )
    }
}

/// The nearest-rank `p`th percentile of `sorted` (not empty): the smallest sample at least
/// `p` % of them don't exceed.
fn percentile(sorted: &[u32], p: usize) -> u32 {
    sorted[(sorted.len() * p).div_ceil(100).max(1) - 1]
}

fn us(d: Duration) -> u32 {
    d.as_micros().try_into().unwrap_or(u32::MAX)
}

fn ms(us: u32) -> f64 {
    f64::from(us) / 1e3
}

#[cfg(test)]
mod tests {
    use super::*;

    const fn us(n: u64) -> Duration {
        Duration::from_micros(n)
    }

    /// Records a swap `app` µs after the last one ended, with these wait and driver times.
    fn frame(s: &mut FrameStats, app: u64, wait: u64, driver: u64) -> Option<String> {
        let entry = s.last_exit + us(app);
        s.record(&Swap {
            entry,
            exit: entry + us(wait + driver),
            wait: us(wait),
            driver: us(driver),
        })
    }

    #[test]
    fn percentiles_are_nearest_rank() {
        let hundred: Vec<u32> = (1..=100).collect();
        assert_eq!(
            [50, 95, 99, 100].map(|p| percentile(&hundred, p)),
            [50, 95, 99, 100]
        );
        assert_eq!([50, 95, 100].map(|p| percentile(&[1, 2, 3], p)), [2, 3, 3]);
        assert_eq!(percentile(&[7], 50), 7);
    }

    #[test]
    fn reports_each_second_and_starts_over() {
        let mut s = FrameStats::new(Instant::now());
        // 47 frames of 20 ms, then one of 60 ms: exactly one second.
        for _ in 0..47 {
            assert_eq!(frame(&mut s, 4_000, 15_000, 1_000), None);
        }
        assert_eq!(
            frame(&mut s, 50_000, 8_000, 2_000).as_deref(),
            Some(
                "I/droiduin: frame-stats fps=48.0 n=48 total=20.0/20.0/60.0/60.0ms \
                 (app=4.0/4.0/50.0 wait=15.0/15.0/15.0 driver=1.0/1.0/2.0) \
                 hitches(>25ms)=1 (>50ms)=1"
            )
        );
        // The next report holds only the frames after it, here one long stall.
        let line = frame(&mut s, 1_980_000, 0, 20_000).unwrap();
        assert!(line.contains("fps=0.5 n=1 total=2000.0/"), "{line}");
    }

    #[test]
    fn hitches_are_frames_over_the_limits() {
        let mut s = FrameStats::new(Instant::now());
        for total in [25_000, 25_001, 50_000, 50_001] {
            assert_eq!(frame(&mut s, total, 0, 0), None);
        }
        let line = s.report(PERIOD);
        assert!(line.ends_with("hitches(>25ms)=3 (>50ms)=1"), "{line}");
    }

    #[test]
    fn a_full_buffer_reports_early_instead_of_growing() {
        let mut s = FrameStats::new(Instant::now());
        let capacity = s.total.capacity();
        for _ in 1..CAPACITY {
            assert_eq!(frame(&mut s, 10, 0, 10), None);
        }
        assert!(frame(&mut s, 10, 0, 10).is_some());
        assert!(s.total.is_empty());
        assert_eq!(s.total.capacity(), capacity);
    }
}
