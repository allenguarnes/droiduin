//! The PC's webcams behind Android's camera APIs (`android.hardware.camera2` and the old
//! `android.hardware.Camera`; natives in `natives/camera.rs`).
//!
//! Cameras come from xdg-desktop-portal's Camera interface ([`portal`]): `IsCameraPresent`
//! says whether the PC has a webcam, `AccessCamera` asks
//! the desktop's consent, and `OpenPipeWireRemote` gives a PipeWire connection that shows only
//! camera nodes. In the sandbox the host process makes those calls, after checking that the
//! app's camera answer is Allow, and passes the remote's fd in, so the app's own process never
//! reaches the portal.
//!
//! What an app sees, by its camera answer:
//! - Allow: one camera per PipeWire camera node of the remote, with the sizes and frame rates
//!   the node offers, raw or MJPEG, whichever is faster per size ([`capture`]), less the sizes
//!   that can't stream smoothly ([`streamable`]);
//! - Allow privately: one stand-in camera with the same API surface, showing a plain
//!   placeholder picture at whatever size and rate the app asks ([`placeholder`]), without
//!   opening the portal or the device;
//! - Don't allow: the stand-in's description (Android lists cameras without the permission);
//!   opening is refused by the framework.
//!
//! A phone always has a camera, so when the PC has no webcam (or no camera portal) every app
//! gets the stand-in, Allow included. The stand-in focuses by itself (its picture is always
//! sharp); a webcam does when its node lists an autofocus control ([`capture`]).
//!
//! The first camera faces the front (a PC webcam faces the user, and video call apps look for
//! a front camera); any other is external. Sensor orientation is 0: frames are upright on a
//! landscape screen.
//!
//! Frames: a source converts what it gets into I420 in a [`Feed`] (three buffers that rotate,
//! no allocation once sized); the consumer (the framework's capture thread) takes the newest
//! frame, so a busy consumer drops frames rather than holding up the source, and converts it
//! once per output ([`convert`]). Each stage is timed ([`perf`]).

mod capture;
pub(crate) mod convert;
pub(crate) mod perf;
mod placeholder;
pub(crate) mod portal;

use std::{
    io,
    sync::{Arc, Condvar, Mutex, MutexGuard, OnceLock},
    time::Duration,
};

/// A camera as apps see it.
#[derive(Debug, Clone)]
pub(crate) struct Camera {
    pub(crate) name: String,
    /// The PipeWire node's `object.serial` (real cameras).
    node: Option<u32>,
    pub(crate) modes: Vec<Mode>,
    /// It focuses by itself (continuous autofocus).
    pub(crate) autofocus: bool,
}

/// A size the camera streams at, with its frame rates (ascending).
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Mode {
    pub(crate) width: u32,
    pub(crate) height: u32,
    pub(crate) fps: Vec<u32>,
    /// How the camera sends it (real cameras).
    layout: Option<convert::Layout>,
}

/// The lowest top rate of a size apps are offered: camera2 counts a size whose minimum frame
/// duration is above 1/20 s as one that can't keep up a stream (`StreamConfigurationMap`'s
/// `DURATION_20FPS_NS`, which moves such sizes out of `getOutputSizes`).
const MIN_STREAMING_FPS: u32 = 20;

/// Drops the modes that can't reach [`MIN_STREAMING_FPS`] (a USB 2 webcam's raw sizes past
/// MJPEG's largest, at 2 to 5 fps), from every output: the camera streams at the largest
/// output's size and stills are taken from that stream, so even a JPEG-only slow size would
/// slow the preview down. A camera with no mode that fast keeps its fastest ones.
fn streamable(modes: &mut Vec<Mode>) {
    let top = |m: &Mode| m.fps.last().copied().unwrap_or(0);
    let floor = modes
        .iter()
        .map(top)
        .max()
        .unwrap_or(0)
        .min(MIN_STREAMING_FPS);
    modes.retain(|m| top(m) >= floor);
}

/// The stand-in camera's sizes; any is served at 15 or 30 frames per second.
const STAND_IN_SIZES: [(u32, u32); 4] = [(1280, 720), (640, 480), (640, 360), (320, 240)];

fn stand_in() -> Camera {
    Camera {
        name: "Camera".into(),
        node: None,
        modes: STAND_IN_SIZES
            .iter()
            .map(|&(width, height)| Mode {
                width,
                height,
                fps: vec![15, 30],
                layout: None,
            })
            .collect(),
        autofocus: true,
    }
}

/// Whether the PC has a camera (the portal's `IsCameraPresent`), asked once per run.
fn present() -> bool {
    static PRESENT: OnceLock<bool> = OnceLock::new();
    *PRESENT.get_or_init(|| {
        portal::present().unwrap_or_else(|e| {
            eprintln!("I/droiduin: camera: no camera portal ({e})");
            false
        })
    })
}

/// The cameras the app sees: the real ones through the portal with `real` (the answer is
/// Allow), else, or when the PC has none, the stand-in.
pub(crate) fn cameras(real: bool) -> io::Result<Vec<Camera>> {
    if real && present() {
        let mut cameras = capture::cameras()?;
        for camera in &mut cameras {
            streamable(&mut camera.modes);
        }
        if !cameras.is_empty() {
            return Ok(cameras);
        }
    }
    Ok(vec![stand_in()])
}

/// One frame in I420 (Y plane, then U, then V; chroma at half size, rounded up).
#[derive(Debug, Default)]
pub(crate) struct Frame {
    pub(crate) data: Vec<u8>,
    pub(crate) width: u32,
    pub(crate) height: u32,
    /// When it was captured, `CLOCK_MONOTONIC` ns (`System.nanoTime`).
    pub(crate) timestamp: i64,
    /// What making it cost the source thread (decode, conversion), ns.
    pub(crate) cost_ns: u32,
}

/// What [`Feed::take`] found.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Next {
    Frame,
    /// Nothing new in time, or woken by [`Feed::interrupt`].
    Timeout,
    /// The camera went away (unplugged, or the desktop took access back).
    Closed,
}

/// The newest frame of a source, handed from its thread to the consumer.
#[derive(Default)]
pub(crate) struct Feed {
    slot: Mutex<Slot>,
    changed: Condvar,
}

#[derive(Default)]
struct Slot {
    frame: Frame,
    /// Frames published so far.
    published: u64,
    fresh: bool,
    closed: bool,
    woken: bool,
}

impl Feed {
    fn lock(&self) -> MutexGuard<'_, Slot> {
        self.slot.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Hands `work` (a complete frame) over; `work` gets an older buffer back to fill next.
    pub(crate) fn publish(&self, work: &mut Frame) {
        let mut slot = self.lock();
        std::mem::swap(&mut slot.frame, work);
        slot.published += 1;
        slot.fresh = true;
        drop(slot);
        self.changed.notify_all();
    }

    /// How many frames the source published so far.
    pub(crate) fn published(&self) -> u64 {
        self.lock().published
    }

    /// The source is gone for good.
    pub(crate) fn close(&self) {
        self.lock().closed = true;
        self.changed.notify_all();
    }

    /// Wakes a consumer waiting in [`Feed::take`].
    pub(crate) fn interrupt(&self) {
        self.lock().woken = true;
        self.changed.notify_all();
    }

    /// Waits up to `timeout` for a frame newer than the last one taken and swaps it into
    /// `into` (whose buffer goes back to the source).
    pub(crate) fn take(&self, into: &mut Frame, timeout: Duration) -> Next {
        let slot = self.lock();
        let (mut slot, _) = self
            .changed
            .wait_timeout_while(slot, timeout, |s| !s.fresh && !s.closed && !s.woken)
            .unwrap_or_else(|e| e.into_inner());
        slot.woken = false;
        if slot.fresh {
            std::mem::swap(&mut slot.frame, into);
            slot.fresh = false;
            return Next::Frame;
        }
        if slot.closed {
            return Next::Closed;
        }
        Next::Timeout
    }
}

/// An open camera: a source feeding frames while started.
pub(crate) struct Session {
    camera: Camera,
    feed: Arc<Feed>,
    source: Option<Source>,
    /// The frame outputs read, the newest taken.
    pub(crate) frame: Frame,
    pub(crate) perf: perf::Perf,
}

enum Source {
    Capture(capture::Stream),
    Placeholder(placeholder::Source),
}

impl Session {
    /// Opens camera `index` of [`cameras`]`(real)`.
    pub(crate) fn open(real: bool, index: usize) -> io::Result<Session> {
        let camera = cameras(real)?
            .into_iter()
            .nth(index)
            .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "no such camera"))?;
        Ok(Session {
            camera,
            feed: Arc::default(),
            source: None,
            frame: Frame::default(),
            perf: perf::Perf::default(),
        })
    }

    /// Starts streaming the mode closest to `width` x `height` at `fps`, or switches to it;
    /// returns the size streamed.
    pub(crate) fn start(&mut self, width: u32, height: u32, fps: u32) -> io::Result<(u32, u32)> {
        self.stop();
        let feed = self.feed.clone();
        let (source, size) = match self.camera.node {
            Some(node) => {
                let mode = closest(&self.camera.modes, width, height);
                let rate = closest_rate(&mode.fps, fps);
                let size = (mode.width, mode.height);
                let layout = mode.layout.unwrap_or(convert::Layout::I420);
                let stream = capture::Stream::start(node, size, rate, layout, feed)?;
                (Source::Capture(stream), size)
            }
            None => {
                let rate = closest_rate(&[15, 30], fps);
                let size = (width.clamp(2, 4096) & !1, height.clamp(2, 4096) & !1);
                (
                    Source::Placeholder(placeholder::Source::start(size, rate, feed)?),
                    size,
                )
            }
        };
        self.source = Some(source);
        Ok(size)
    }

    /// Stops streaming (the frame last taken stays).
    pub(crate) fn stop(&mut self) {
        match self.source.take() {
            Some(Source::Capture(s)) => s.stop(),
            Some(Source::Placeholder(s)) => s.stop(),
            None => {}
        }
    }

    /// Waits up to `timeout` for a new frame into [`Session::frame`].
    pub(crate) fn next(&mut self, timeout: Duration) -> Next {
        self.perf.waiting();
        let next = self.feed.take(&mut self.frame, timeout);
        if next == Next::Frame {
            self.perf.taken(self.frame.cost_ns);
            let size = (self.frame.width, self.frame.height);
            self.perf.report(self.feed.published(), size);
        }
        next
    }

    pub(crate) fn feed(&self) -> &Arc<Feed> {
        &self.feed
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        self.stop();
    }
}

/// The smallest mode that covers `width` x `height`, else the largest. `modes` are a
/// camera's [`streamable`] ones, so a size only a slow mode covers falls back to the largest
/// fast one.
fn closest(modes: &[Mode], width: u32, height: u32) -> &Mode {
    let area = |m: &Mode| u64::from(m.width) * u64::from(m.height);
    modes
        .iter()
        .filter(|m| m.width >= width && m.height >= height)
        .min_by_key(|m| area(m))
        .or_else(|| modes.iter().max_by_key(|m| area(m)))
        .expect("a camera has modes")
}

/// The rate of `rates` nearest `fps`, the higher on a tie.
fn closest_rate(rates: &[u32], fps: u32) -> u32 {
    rates
        .iter()
        .copied()
        .min_by_key(|&r| (r.abs_diff(fps), u32::MAX - r))
        .unwrap_or(30)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn modes_and_rates() {
        let cam = stand_in();
        assert_eq!(closest(&cam.modes, 640, 480).width, 640);
        assert_eq!(closest(&cam.modes, 600, 400), &cam.modes[1]);
        assert_eq!(closest(&cam.modes, 1920, 1080).width, 1280);
        assert_eq!(closest_rate(&[15, 30], 24), 30);
        assert_eq!(closest_rate(&[15, 30], 20), 15);
    }

    #[test]
    fn slow_sizes_are_not_offered() {
        let mode = |width, height, fps: &[u32], layout| Mode {
            width,
            height,
            fps: fps.to_vec(),
            layout: Some(layout),
        };
        use convert::Layout::{Mjpeg, Yuy2};
        // A Logitech C922 as `capture` lists it: raw YUY2 only past 1080p, at 2 fps; MJPEG
        // up to 1080p at 30; raw where it is as fast.
        let mut modes = vec![
            mode(2304, 1536, &[2], Yuy2),
            mode(2304, 1296, &[2], Yuy2),
            mode(1920, 1080, &[5, 10, 15, 20, 24, 30], Mjpeg),
            mode(1600, 896, &[5, 10, 15, 20, 24, 30], Mjpeg),
            mode(1280, 720, &[5, 10, 15, 20, 24, 30], Mjpeg),
            mode(640, 480, &[5, 10, 15, 20, 24, 30], Yuy2),
        ];
        streamable(&mut modes);
        let sizes: Vec<_> = modes.iter().map(|m| (m.width, m.height)).collect();
        assert_eq!(sizes, [(1920, 1080), (1600, 896), (1280, 720), (640, 480)]);
        // Asking for a size only the slow raw modes had gets the fast 1080p.
        assert_eq!(closest(&modes, 2304, 1296).width, 1920);
        assert_eq!(closest(&modes, 1280, 720).layout, Some(Mjpeg));

        // A camera that never reaches 20 fps keeps its fastest modes.
        let mut slow = vec![
            mode(1920, 1080, &[5], Yuy2),
            mode(1280, 720, &[10], Yuy2),
            mode(640, 480, &[5, 10], Yuy2),
        ];
        streamable(&mut slow);
        let sizes: Vec<_> = slow.iter().map(|m| (m.width, m.height)).collect();
        assert_eq!(sizes, [(1280, 720), (640, 480)]);
    }

    #[test]
    fn feed_hands_over_the_newest_frame() {
        let feed = Feed::default();
        let mut work = Frame::default();
        let mut got = Frame::default();
        assert_eq!(feed.take(&mut got, Duration::ZERO), Next::Timeout);
        work.timestamp = 1;
        feed.publish(&mut work);
        work.timestamp = 2;
        feed.publish(&mut work);
        assert_eq!(feed.take(&mut got, Duration::ZERO), Next::Frame);
        assert_eq!(got.timestamp, 2);
        assert_eq!(feed.take(&mut got, Duration::ZERO), Next::Timeout);
        feed.close();
        assert_eq!(feed.take(&mut got, Duration::ZERO), Next::Closed);
    }
}
