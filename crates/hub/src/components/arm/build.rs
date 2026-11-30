//! "Build ARM translation": runs `droiduin component build arm64-bridge`, which checks what
//! the build needs, builds the component and installs it, in a process group of its own, and
//! reports its output (stdout and stderr, in order) line by line from a thread. Cancel
//! ([`cancel`]) stops the whole group: the command, the scripts and the compilers.

use std::{
    io::{self, BufRead as _, BufReader},
    os::unix::process::CommandExt as _,
    process::{Command, Stdio},
};

use crate::paths;

pub enum Report {
    Line(String),
    /// The command ended: what it installed, or why it failed.
    Done(Result<String, String>),
}

/// Starts the build. Returns its process (group) id and its reports.
pub fn start() -> io::Result<(u32, async_channel::Receiver<Report>)> {
    let (reader, writer) = io::pipe()?;
    // The command (and with it its ends of the pipe) is dropped here, so the reader ends
    // when the build's processes do.
    let mut child = Command::new(paths::droiduin())
        .args(["component", "build", "arm64-bridge"])
        .stdin(Stdio::null())
        .stdout(writer.try_clone()?)
        .stderr(writer)
        .process_group(0)
        .spawn()?;
    let pid = child.id();
    let (tx, rx) = async_channel::unbounded();
    std::thread::spawn(move || {
        let (mut installed, mut error) = (None, None);
        for line in BufReader::new(reader).lines().map_while(Result::ok) {
            if line.starts_with("ARM translation ") && line.ends_with(" installed") {
                installed = Some(line.clone());
            } else if let Some(e) = line.strip_prefix("droiduin: ") {
                error = Some(e.to_owned());
            }
            _ = tx.send_blocking(Report::Line(line));
        }
        let result = match (child.wait(), installed) {
            (Ok(s), Some(line)) if s.success() => Ok(line),
            (Ok(s), _) => Err(error.unwrap_or_else(|| format!("the build ended ({s})"))),
            (Err(e), _) => Err(e.to_string()),
        };
        _ = tx.send_blocking(Report::Done(result));
    });
    Ok((pid, rx))
}

/// Stops the build started as `pid` and everything it started.
pub fn cancel(pid: u32) {
    // SAFETY: plain syscall; the group is the build's own (`process_group(0)`).
    unsafe { libc::kill(-(pid as i32), libc::SIGTERM) };
}
