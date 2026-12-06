//! The camera the WebView helper's Chromium captures from: the app's own camera
//! (`crate::camera`), never a device of Chromium's.
//!
//! Chromium's file capture device (`--use-file-for-fake-video-capture`, see the helper's
//! `capture`) reads a Y4M file and loops over its frames, reading each one again at the
//! file's rate. Ours has a single frame, in a memfd of this process, which a feeder thread
//! overwrites with each new camera frame while a page captures ([`capture`]); Chromium so
//! sees the camera live. When no page captures, the frame is black. The helper and its children
//! open it through a link at `<profile>/camera.y4m` to `/proc/<pid>/fd/<n>`, a descriptor
//! of the memfd in the process that started the helper (this one, or its launcher:
//! `super::launcher`), which they can read.
//!
//! Which camera feeds it is decided by the app's camera answer when a capture starts, as for
//! the app's own camera use: the webcam through the portal for Allow, else the placeholder
//! camera. A page can capture only after the app granted it (`WebChromeClient`), and only
//! while the app holds the camera permission (Java's `WebPermissionRequest`).
//!
//! Every frame is [`WIDTH`] x [`HEIGHT`] at [`FPS`] (a Y4M file has one format): the
//! camera's picture is center-cropped to it and scaled. Chromium may read a frame while it
//! is rewritten and then shows rows of two neighbouring frames once.

use std::{
    fs::File,
    io,
    os::{
        fd::{AsRawFd, OwnedFd},
        unix::fs::FileExt,
    },
    path::{Path, PathBuf},
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::Duration,
};

use crate::camera::{
    Feed, Next, Session,
    convert::{self, View},
};

const WIDTH: u32 = 1280;
const HEIGHT: u32 = 720;
const FPS: u32 = 30;

/// The camera file: its memfd and where the frame starts.
struct CameraFile {
    file: File,
    frame_at: u64,
}

static FILE: OnceLock<Option<CameraFile>> = OnceLock::new();

/// The Y4M header and frame marker before the frame.
fn header() -> String {
    format!("YUV4MPEG2 W{WIDTH} H{HEIGHT} F{FPS}:1 Ip A1:1 C420\nFRAME\n")
}

/// Black (limited range), at the file's size: what Chromium reads while no camera runs.
fn black() -> Vec<u8> {
    let (w, h) = (WIDTH as usize, HEIGHT as usize);
    let mut data = vec![128; convert::i420_len(w, h)];
    data[..w * h].fill(16);
    data
}

/// A descriptor of the camera file (made on first use) for a helper's starter to keep open
/// and [`link`]; `None` when the file can't be made.
pub(super) fn descriptor() -> Option<OwnedFd> {
    let made = FILE.get_or_init(|| {
        make()
            .inspect_err(|e| eprintln!("webview: no camera file: {e}"))
            .ok()
    });
    made.as_ref()?
        .file
        .try_clone()
        .inspect_err(|e| eprintln!("webview: no camera file: {e}"))
        .ok()
        .map(OwnedFd::from)
}

/// Links `<profile>/camera.y4m` to `camera`, a descriptor of the camera file this process
/// keeps open while the helper it starts runs; returns the link.
pub(super) fn link(profile: &Path, camera: &OwnedFd) -> Option<PathBuf> {
    let link = profile.join("camera.y4m");
    let target = format!("/proc/{}/fd/{}", std::process::id(), camera.as_raw_fd());
    // A previous process's link names its own descriptor.
    _ = std::fs::remove_file(&link);
    std::os::unix::fs::symlink(&target, &link)
        .inspect_err(|e| eprintln!("webview: no camera file: {}: {e}", link.display()))
        .ok()?;
    Some(link)
}

fn make() -> io::Result<CameraFile> {
    let fd = rustix::fs::memfd_create("droiduin-webview-camera", rustix::fs::MemfdFlags::CLOEXEC)?;
    let file = File::from(fd);
    let header = header();
    file.write_all_at(header.as_bytes(), 0)?;
    let frame_at = header.len() as u64;
    file.write_all_at(&black(), frame_at)?;
    Ok(CameraFile { file, frame_at })
}

/// Starts or stops feeding the camera file: `on` while a page captures, from the real
/// camera with `real` (the app's camera answer is Allow). Returns at once: a thread of its
/// own opens and closes the camera (the portal and PipeWire take a while), in call order.
pub(crate) fn capture(on: bool, real: bool) {
    static CONTROL: Mutex<Option<mpsc::Sender<(bool, bool)>>> = Mutex::new(None);
    let Some(Some(camera)) = FILE.get() else {
        return;
    };
    let mut control = CONTROL.lock().unwrap_or_else(|e| e.into_inner());
    if control.is_none() {
        let (tx, rx) = mpsc::channel();
        let spawned = thread::Builder::new()
            .name("webview-camera-control".into())
            .spawn(move || control_loop(camera, rx));
        if let Err(e) = spawned {
            eprintln!("webview: cannot start the camera: {e}");
            return;
        }
        *control = Some(tx);
    }
    if let Some(tx) = control.as_ref() {
        _ = tx.send((on, real));
    }
}

fn control_loop(camera: &'static CameraFile, rx: mpsc::Receiver<(bool, bool)>) {
    let mut feeder: Option<(Feeder, bool)> = None;
    while let Ok((on, real)) = rx.recv() {
        if on && feeder.as_ref().is_some_and(|(_, r)| *r == real) {
            continue;
        }
        if let Some((old, _)) = feeder.take() {
            old.stop();
        }
        if on {
            match Feeder::start(camera, real) {
                Ok(f) => feeder = Some((f, real)),
                Err(e) => eprintln!("webview: cannot start the camera: {e}"),
            }
        }
    }
}

/// A thread copying the camera's frames into the file.
struct Feeder {
    stop: Arc<AtomicBool>,
    feed: Arc<Feed>,
    thread: thread::JoinHandle<()>,
}

impl Feeder {
    fn start(camera: &'static CameraFile, real: bool) -> io::Result<Feeder> {
        let mut session = Session::open(real, 0)?;
        session.start(WIDTH, HEIGHT, FPS)?;
        eprintln!(
            "webview: page camera started ({})",
            if real {
                "camera answer Allow"
            } else {
                "placeholder camera"
            }
        );
        let feed = session.feed().clone();
        let stop = Arc::new(AtomicBool::new(false));
        let stopped = stop.clone();
        let thread = thread::Builder::new()
            .name("webview-camera".into())
            .spawn(move || feed_file(session, camera, &stopped))?;
        Ok(Feeder { stop, feed, thread })
    }

    fn stop(self) {
        self.stop.store(true, Ordering::Release);
        self.feed.interrupt();
        _ = self.thread.join();
    }
}

fn feed_file(mut session: Session, camera: &CameraFile, stop: &AtomicBool) {
    let (w, h) = (WIDTH as usize, HEIGHT as usize);
    let mut out = vec![0; convert::i420_len(w, h)];
    let view = View {
        aspect: (w, h),
        turns: 0,
        mirror: false,
    };
    while !stop.load(Ordering::Acquire) {
        match session.next(Duration::from_millis(500)) {
            Next::Frame => {
                let frame = &session.frame;
                let data = if (frame.width, frame.height) == (WIDTH, HEIGHT) {
                    &frame.data[..]
                } else {
                    frame.to_i420(&mut out, w, h, view);
                    &out[..]
                };
                if let Err(e) = camera.file.write_all_at(data, camera.frame_at) {
                    eprintln!("webview: writing the camera file: {e}");
                    break;
                }
            }
            Next::Timeout => {}
            Next::Closed => {
                eprintln!("webview: page camera: the camera went away");
                break;
            }
        }
    }
    session.stop();
    _ = camera.file.write_all_at(&black(), camera.frame_at);
    eprintln!("webview: page camera stopped");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_file_is_one_y4m_frame() {
        let camera = make().unwrap();
        let len = camera.file.metadata().unwrap().len();
        assert_eq!(camera.frame_at as usize, header().len());
        assert_eq!(len - camera.frame_at, (WIDTH * HEIGHT * 3 / 2) as u64);
        let mut head = vec![0; camera.frame_at as usize];
        camera.file.read_exact_at(&mut head, 0).unwrap();
        // What Chromium's Y4M parser looks for: the size and rate tags, then the first frame
        // right after "FRAME\n".
        let head = String::from_utf8(head).unwrap();
        assert!(head.starts_with("YUV4MPEG2 W1280 H720 F30:1 "));
        assert_eq!(head.find("FRAME").unwrap() + 6, head.len());
    }
}
