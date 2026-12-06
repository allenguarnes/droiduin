//! The app's standard output and error when the run's go to a file: the app's processes
//! write a pipe instead, which the waiting `run` copies to the file ([`Relay`]). A process's
//! `/proc/<pid>/fd` links name what its descriptors lead to by the host's path, whatever its
//! view (`run > /home/<user>/x.log` would show the app that path); a pipe has no path. A
//! `run --log` or a launch from the desktop already writes a pipe.
//!
//! The waiting `run` outlives every process of the app (they are in the PID namespace of its
//! child), so it copies as the app writes and, once that child is gone, the rest up to the
//! pipe's end, before it exits: a script that waits for `run` reads the whole output.

use std::{
    fs, io,
    io::{Read as _, Write as _},
    mem::ManuallyDrop,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
    time::{Duration, Instant},
};

/// How long the copy waits, after the app's processes are gone, for the pipe's end (a
/// process outside the namespace holding it open).
const DRAIN_TIMEOUT: Duration = Duration::from_secs(2);

/// One pipe in place of the run's standard streams that go to files.
struct Stream {
    read: OwnedFd,
    /// Until [`Relay::child`] or [`Relay::parent`].
    write: Option<OwnedFd>,
    /// The run's descriptors (1, 2) it stands in for: one pipe for both when they share a
    /// file description (`> log 2>&1`), so their lines keep their order.
    targets: Vec<RawFd>,
    /// The pipe reached its end.
    ended: bool,
}

/// The pipes in place of the run's standard streams that go to files (none: nothing to do).
pub(super) struct Relay {
    streams: Vec<Stream>,
}

impl Relay {
    /// The pipes for those of the run's stdout and stderr that are regular files.
    pub(super) fn new() -> io::Result<Relay> {
        let mut streams: Vec<Stream> = Vec::new();
        for fd in [libc::STDOUT_FILENO, libc::STDERR_FILENO] {
            if !is_file(fd) {
                continue;
            }
            if let Some(s) = streams.iter_mut().find(|s| same_file(s.targets[0], fd)) {
                s.targets.push(fd);
                continue;
            }
            let (read, write) = io::pipe()?;
            streams.push(Stream {
                read: read.into(),
                write: Some(write.into()),
                targets: vec![fd],
                ended: false,
            });
        }
        Ok(Relay { streams })
    }

    /// In the child the app's processes descend from: its streams become the pipes.
    pub(super) fn child(self) -> io::Result<()> {
        for s in self.streams {
            let write = s.write.expect("before parent()");
            for &fd in &s.targets {
                // SAFETY: dup2(2) of a descriptor this process owns onto a standard stream.
                if unsafe { libc::dup2(write.as_raw_fd(), fd) } < 0 {
                    return Err(io::Error::last_os_error());
                }
            }
        }
        Ok(())
    }

    /// In the waiting `run`: only the app's processes hold the pipes' write ends.
    pub(super) fn parent(&mut self) {
        for s in &mut self.streams {
            s.write = None;
        }
    }

    /// The descriptors to poll for [`Self::serve`] (-1, which poll(2) skips, for a pipe at
    /// its end).
    pub(super) fn poll_fds(&self) -> impl Iterator<Item = libc::pollfd> + '_ {
        self.streams.iter().map(|s| libc::pollfd {
            fd: if s.ended { -1 } else { s.read.as_raw_fd() },
            events: libc::POLLIN,
            revents: 0,
        })
    }

    /// Copies what the pipes polled ready (`fds`, from [`Self::poll_fds`]) hold now.
    pub(super) fn serve(&mut self, fds: &[libc::pollfd]) {
        let mut buf = [0u8; 64 * 1024];
        for (s, p) in self.streams.iter_mut().zip(fds) {
            if p.revents & (libc::POLLIN | libc::POLLHUP) != 0 {
                s.ended = !copy(s, &mut buf);
            }
        }
    }

    /// Copies the rest, up to each pipe's end, once the app's processes are gone.
    pub(super) fn drain(&mut self) {
        let deadline = Instant::now() + DRAIN_TIMEOUT;
        let mut buf = [0u8; 64 * 1024];
        for s in self.streams.iter_mut().filter(|s| !s.ended) {
            loop {
                let left = deadline.saturating_duration_since(Instant::now());
                let mut p = libc::pollfd {
                    fd: s.read.as_raw_fd(),
                    events: libc::POLLIN,
                    revents: 0,
                };
                // SAFETY: poll(2) on one initialized pollfd.
                if unsafe { libc::poll(&mut p, 1, left.as_millis() as i32) } <= 0 {
                    break;
                }
                if !copy(s, &mut buf) {
                    break;
                }
            }
        }
    }
}

/// Copies one read of `s`'s pipe to its first target; false at the pipe's end (or a failed
/// read).
fn copy(s: &mut Stream, buf: &mut [u8]) -> bool {
    // SAFETY: the descriptors stay owned by `s` and by the process (1, 2); ManuallyDrop never
    // closes them.
    let mut pipe = ManuallyDrop::new(unsafe { fs::File::from_raw_fd(s.read.as_raw_fd()) });
    let mut out = ManuallyDrop::new(unsafe { fs::File::from_raw_fd(s.targets[0]) });
    match pipe.read(buf) {
        Ok(0) | Err(_) => false,
        Ok(n) => {
            let _ = out.write_all(&buf[..n]);
            true
        }
    }
}

/// Whether descriptor `fd` is open on a regular file.
fn is_file(fd: RawFd) -> bool {
    // SAFETY: fstat(2) into a zeroed stat; a closed descriptor just fails.
    let mut st: libc::stat = unsafe { std::mem::zeroed() };
    unsafe { libc::fstat(fd, &mut st) == 0 && st.st_mode & libc::S_IFMT == libc::S_IFREG }
}

/// Whether descriptors `a` and `b` of this process share their open file description.
fn same_file(a: RawFd, b: RawFd) -> bool {
    let pid = std::process::id();
    // SAFETY: kcmp(2) of two descriptors of this process (KCMP_FILE = 0).
    unsafe { libc::syscall(libc::SYS_kcmp, pid, pid, 0, a, b) == 0 }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn copies_everything_written_before_the_end() {
        let (read, write) = io::pipe().unwrap();
        // A pipe standing in for a file target: what the relay copies lands in it.
        let (target_read, target_write) = io::pipe().unwrap();
        let mut relay = Relay {
            streams: vec![Stream {
                read: read.into(),
                write: None,
                targets: vec![target_write.as_raw_fd()],
                ended: false,
            }],
        };
        let mut writer = fs::File::from(OwnedFd::from(write));
        writer.write_all(b"one\n").unwrap();
        let fds: Vec<_> = relay.poll_fds().collect();
        let mut ready = fds.clone();
        // SAFETY: poll(2) on a live array.
        unsafe { libc::poll(ready.as_mut_ptr(), ready.len() as _, 1000) };
        relay.serve(&ready);
        writer.write_all(b"last\n").unwrap();
        drop(writer);
        relay.drain();
        drop(target_write);
        let mut got = String::new();
        fs::File::from(OwnedFd::from(target_read))
            .read_to_string(&mut got)
            .unwrap();
        assert_eq!(got, "one\nlast\n");
    }
}
