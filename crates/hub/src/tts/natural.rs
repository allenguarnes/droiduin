//! Natural voices (Kokoro) as a hub-managed component (`speech::engine::kokoro::component`):
//! its state, downloading it with the hub's HTTP client (cancellable), checking its files,
//! and the credits the page shows for what it downloads.

use std::{
    io::{self, Read},
    path::PathBuf,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
};

use prefix::components::Component;
use speech::engine::kokoro::component::{self as kokoro, Progress};

use crate::http;

/// What is installed.
#[derive(Debug, Clone, PartialEq)]
pub enum State {
    NotInstalled,
    /// The version this hub installs.
    Installed,
    /// An older version (this hub installs [`kokoro::VERSION`]).
    Outdated(String),
}

pub fn state(component: &Component) -> State {
    match component.current() {
        None => State::NotInstalled,
        Some(v) if v == kokoro::VERSION => State::Installed,
        Some(v) => State::Outdated(v),
    }
}

/// One credit: what, whose, its license and where to read it.
pub struct Credit {
    pub name: &'static str,
    pub by: &'static str,
    pub license: &'static str,
    pub url: &'static str,
}

/// What a download installs, with its licenses.
pub const CREDITS: [Credit; 3] = [
    Credit {
        name: "Kokoro-82M",
        by: "hexgrad; ONNX export by onnx-community",
        license: "Apache-2.0",
        url: "https://huggingface.co/hexgrad/Kokoro-82M",
    },
    Credit {
        name: "ONNX Runtime",
        by: "Microsoft",
        license: "MIT",
        url: "https://github.com/microsoft/onnxruntime/blob/main/LICENSE",
    },
    Credit {
        name: "CMU Pronouncing Dictionary",
        by: "Carnegie Mellon University",
        license: "BSD-2-Clause",
        url: "https://github.com/cmusphinx/cmudict/blob/master/LICENSE",
    },
];

/// A body that fails once `cancel` is set, which ends the install and cleans it up.
struct Cancellable {
    inner: Box<dyn Read>,
    cancel: Arc<AtomicBool>,
}

impl Read for Cancellable {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.cancel.load(Ordering::Relaxed) {
            return Err(io::Error::other(CANCELLED));
        }
        self.inner.read(buf)
    }
}

/// The error a cancelled install ends with.
pub const CANCELLED: &str = "cancelled";

/// Downloads, checks and activates this hub's version, then removes the version it replaced
/// (the page offers no rollback; each download was checked as it arrived). Returns the
/// removed version, if any.
pub fn install(
    component: &Component,
    cancel: Arc<AtomicBool>,
    progress: &mut dyn FnMut(Progress),
) -> Result<Option<String>, String> {
    install_with(component, cancel, progress, &mut http::open)
}

/// [`install`], with `open` fetching each URL.
fn install_with(
    component: &Component,
    cancel: Arc<AtomicBool>,
    progress: &mut dyn FnMut(Progress),
    open: &mut kokoro::Fetch<'_>,
) -> Result<Option<String>, String> {
    let mut fetch = |url: &str| -> Result<Box<dyn Read>, String> {
        let inner = open(url)?;
        Ok(Box::new(Cancellable {
            inner,
            cancel: cancel.clone(),
        }))
    };
    let result = kokoro::install(component, &mut fetch, progress);
    if cancel.load(Ordering::Relaxed) {
        return Err(CANCELLED.into());
    }
    result?;
    component.drop_previous().map_err(|e| e.to_string())
}

/// Checks the installed version's files (sizes and SHA-256).
pub fn verify(dir: PathBuf) -> Result<(), String> {
    kokoro::verify(&dir)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_cancelled_body_fails() {
        let cancel = Arc::new(AtomicBool::new(false));
        let mut body = Cancellable {
            inner: Box::new(io::Cursor::new(vec![1u8; 8])),
            cancel: cancel.clone(),
        };
        let mut buf = [0; 4];
        assert_eq!(body.read(&mut buf).unwrap(), 4);
        cancel.store(true, Ordering::Relaxed);
        assert!(body.read(&mut buf).is_err());
    }

    /// Serves a body of `len` bytes to every request, 64 KiB every 5 ms (the install reports
    /// progress every 4 MiB).
    fn throttled(len: u64) -> String {
        use std::{
            io::{BufRead as _, BufReader, Write as _},
            net::TcpListener,
        };
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let base = format!("http://{}", listener.local_addr().unwrap());
        std::thread::spawn(move || {
            for stream in listener.incoming() {
                let Ok(mut stream) = stream else { continue };
                std::thread::spawn(move || {
                    let mut reader = BufReader::new(stream.try_clone().unwrap());
                    while let Ok(n) = reader.read_line(&mut String::new())
                        && n > 2
                    {}
                    let head = format!(
                        "HTTP/1.1 200 OK\r\nContent-Length: {len}\r\nConnection: close\r\n\r\n"
                    );
                    _ = stream.write_all(head.as_bytes());
                    // Until the client hangs up (or long after the test needs it).
                    for _ in 0..len >> 16 {
                        if stream.write_all(&[0; 1 << 16]).is_err() {
                            break;
                        }
                        std::thread::sleep(std::time::Duration::from_millis(5));
                    }
                });
            }
        });
        base
    }

    #[test]
    fn a_cancelled_download_leaves_nothing() {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/hub-tests/natural-cancel-{}",
            std::process::id()
        ));
        _ = std::fs::remove_dir_all(&dir);
        let c = Component::new(dir.clone());
        let base = throttled(1 << 30);
        // Every pinned URL goes to the throttled server instead.
        let mut open = move |url: &str| {
            let name = url.rsplit('/').next().unwrap_or("");
            http::open(&format!("{base}/{name}"))
        };
        let cancel = Arc::new(AtomicBool::new(false));
        let mut partial = false;
        let result = install_with(
            &c,
            cancel.clone(),
            &mut |p| {
                if p.done > 0 && !cancel.load(Ordering::Relaxed) {
                    // Mid-way: something is on disk, in the hidden temporary directory.
                    partial = std::fs::read_dir(&dir)
                        .unwrap()
                        .flatten()
                        .any(|e| e.file_name().to_string_lossy().starts_with(".tmp-"));
                    cancel.store(true, Ordering::Relaxed);
                }
            },
            &mut open,
        );
        assert_eq!(result, Err(CANCELLED.into()));
        assert!(partial, "no partial download seen before cancelling");
        assert_eq!(state(&c), State::NotInstalled);
        let left: Vec<_> = std::fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .map(|e| e.file_name())
            .collect();
        assert!(left.is_empty(), "left behind: {left:?}");
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn knows_the_installed_version() {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/hub-tests/natural-{}",
            std::process::id()
        ));
        _ = std::fs::remove_dir_all(&dir);
        let c = Component::new(dir.clone());
        assert_eq!(state(&c), State::NotInstalled);
        std::fs::create_dir_all(c.version_dir("0.9")).unwrap();
        c.activate("0.9").unwrap();
        assert_eq!(state(&c), State::Outdated("0.9".into()));
        std::fs::create_dir_all(c.version_dir(kokoro::VERSION)).unwrap();
        c.activate(kokoro::VERSION).unwrap();
        assert_eq!(state(&c), State::Installed);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
