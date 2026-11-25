//! droiduin-speech: the text-to-speech helper behind `android.speech.tts.TextToSpeech`, one per
//! prefix, shared by every app of it.
//!
//! ```text
//! droiduin-speech --listen-fd <n> --prefix <dir>    serve on inherited listening socket <n>
//! ```
//!
//! Clients start it through `speech::connect` (the app process, or the sandbox's host process
//! for a sandboxed app, which passes the app its connection) and talk `speech::protocol`. It
//! finds the engines this machine has once at start ([`engine::available`]), runs one queue
//! per engine ([`queue`]), and leaves a few minutes after its last client ([`server`]).
//! Diagnostic lines follow `DROIDUIN_VERBOSE=1`, inherited from the process that started it.

mod engine;
mod queue;
mod server;

use std::{
    os::{fd::FromRawFd as _, unix::net::UnixListener},
    path::PathBuf,
    process::ExitCode,
};

const USAGE: &str = "usage: droiduin-speech --listen-fd <n> --prefix <dir>";

/// Whether diagnostic lines are on (`DROIDUIN_VERBOSE=1`).
fn verbose() -> bool {
    static VERBOSE: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *VERBOSE.get_or_init(|| std::env::var_os("DROIDUIN_VERBOSE").is_some_and(|v| v == "1"))
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let (fd, prefix) = match &args[..] {
        [l, fd, p, prefix] if l == "--listen-fd" && p == "--prefix" => match fd.parse::<i32>() {
            Ok(fd) if fd > 2 => (fd, PathBuf::from(prefix)),
            _ => return usage(),
        },
        _ => return usage(),
    };
    close_inherited(fd);
    // SAFETY: the starter passed us this listening socket, which nothing else here owns.
    let listener = unsafe { UnixListener::from_raw_fd(fd) };
    if let Err(e) = rustix::io::fcntl_setfd(&listener, rustix::io::FdFlags::CLOEXEC) {
        eprintln!("droiduin-speech: {e}");
        return ExitCode::FAILURE;
    }
    let engines = engine::available();
    if verbose() {
        for e in &engines {
            eprintln!(
                "I/droiduin-speech: engine {} ({} voices)",
                e.id(),
                e.voices().len()
            );
        }
    }
    match server::serve(listener, &prefix, engines) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("droiduin-speech: {e}");
            ExitCode::FAILURE
        }
    }
}

/// Closes every descriptor but stdio and `keep`: the process that started us (the sandbox's
/// host process among them) may have left its own sockets open across exec, and this helper
/// outlives it.
fn close_inherited(keep: i32) {
    let Ok(dir) = std::fs::read_dir("/proc/self/fd") else {
        return;
    };
    let fds: Vec<i32> = dir
        .flatten()
        .filter_map(|e| e.file_name().to_str()?.parse().ok())
        .filter(|fd| *fd > 2 && *fd != keep)
        .collect();
    for fd in fds {
        // SAFETY: single-threaded here; the listing's own descriptor, closed by now, is
        // skipped by the check.
        unsafe {
            if rustix::io::fcntl_getfd(std::os::fd::BorrowedFd::borrow_raw(fd)).is_ok() {
                drop(std::os::fd::OwnedFd::from_raw_fd(fd));
            }
        }
    }
}

fn usage() -> ExitCode {
    eprintln!("{USAGE}");
    ExitCode::from(2)
}
