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

/// Downloads, checks and activates this hub's version.
pub fn install(
    component: &Component,
    cancel: Arc<AtomicBool>,
    progress: &mut dyn FnMut(Progress),
) -> Result<(), String> {
    let mut fetch = |url: &str| -> Result<Box<dyn Read>, String> {
        let inner = http::open(url)?;
        Ok(Box::new(Cancellable {
            inner,
            cancel: cancel.clone(),
        }))
    };
    let result = kokoro::install(component, &mut fetch, progress);
    match cancel.load(Ordering::Relaxed) {
        true => Err(CANCELLED.into()),
        false => result,
    }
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
