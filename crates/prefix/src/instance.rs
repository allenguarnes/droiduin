//! Single-instance processes: the app processes of `droiduin run` (one per package) and the
//! hub (one per prefix).
//!
//! The first process to lock `<dir>/<name>.lock` is the primary: it listens on
//! `<dir>/<name>.sock` for as long as it runs (the lock goes with the process). A later process
//! connects instead, sends its message (a list of strings) and gets one reply line back. A
//! process that finds the lock taken but no one listening yet (the primary is still starting)
//! retries until the primary listens or the lock is free again.
//!
//! Sockets are bound and connected through `/proc/self/fd/<dir fd>/<name>.sock`, so the
//! `sun_path` limit (108 bytes) never applies to `dir`. The socket is mode 0600.
//!
//! Wire format: the strings, each followed by a NUL, then end of stream (the client shuts down
//! its write side); the reply is a line of text, then end of stream.
//!
//! The primary writes its pid into the lock file ([`holder`] reads it back, checked against
//! the process's open files), for a forced stop that finds the primary unresponsive. A primary
//! that is ending (its windows gone, taking no more messages, but still holding the lock while
//! its exit work runs) adds a second line, `ending` ([`Primary::set_ending`], read by
//! [`ending`]), so what shows apps as running can follow what the user sees.

use std::{
    fs::{self, File},
    io::{self, BufRead, BufReader, Read, Write},
    os::{
        fd::AsRawFd,
        unix::{
            fs::{OpenOptionsExt, PermissionsExt},
            net::{UnixListener, UnixStream},
        },
    },
    path::Path,
    thread,
    time::{Duration, Instant},
};

/// How long a later process waits for the primary to listen and reply.
const WAIT: Duration = Duration::from_secs(10);
/// The lock file's line after the pid while the primary is ending.
const ENDING: &[u8] = b"ending\n";

/// How [`claim`] went.
pub enum Instance {
    /// This process is the primary: serve messages with [`Primary::accept`].
    Primary(Primary),
    /// Another process is the primary and took the message; its reply.
    Forwarded(String),
}

/// The primary's lock and listening socket.
pub struct Primary {
    lock: File,
    /// The length of the lock file's pid line.
    pid_line: u64,
    listener: UnixListener,
}

/// One message from a later process. Reply with [`Request::reply`].
pub struct Request {
    pub message: Vec<String>,
    stream: UnixStream,
}

/// Becomes the primary for `<dir>/<name>`, or hands `message` to the running one.
pub fn claim(dir: &Path, name: &str, message: &[String]) -> io::Result<Instance> {
    fs::create_dir_all(dir)?;
    let dir_fd = File::open(dir)?;
    let sock = format!("/proc/self/fd/{}/{name}.sock", dir_fd.as_raw_fd());
    // Never through a link the app left there (its data dir is its own to write).
    let lock = File::options()
        .create(true)
        .truncate(false)
        .write(true)
        .custom_flags(libc::O_NOFOLLOW)
        .open(dir.join(format!("{name}.lock")))?;
    let deadline = Instant::now() + WAIT;
    loop {
        match lock.try_lock() {
            Ok(()) => {
                // Who holds it, for `holder`.
                let mut lock = lock;
                lock.set_len(0)?;
                let pid_line = format!("{}\n", std::process::id());
                lock.write_all(pid_line.as_bytes())?;
                // A socket left by a primary that ended is stale.
                match fs::remove_file(&sock) {
                    Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
                    _ => {}
                }
                let listener = UnixListener::bind(&sock)?;
                fs::set_permissions(&sock, fs::Permissions::from_mode(0o600))?;
                return Ok(Instance::Primary(Primary {
                    lock,
                    pid_line: pid_line.len() as u64,
                    listener,
                }));
            }
            Err(fs::TryLockError::WouldBlock) => {}
            Err(fs::TryLockError::Error(e)) => return Err(e),
        }
        // Not listening yet, or it ended before replying: try again.
        if let Ok(reply) = forward(&sock, message) {
            return Ok(Instance::Forwarded(reply));
        }
        if Instant::now() > deadline {
            return Err(io::Error::new(
                io::ErrorKind::TimedOut,
                format!("{}: the running instance does not answer", dir.display()),
            ));
        }
        thread::sleep(Duration::from_millis(50));
    }
}

/// Whether a primary holds `<dir>/<name>`, without becoming one or creating anything: a
/// shared lock tried for a moment (a [`claim`] racing it retries).
pub fn running(dir: &Path, name: &str) -> bool {
    File::open(dir.join(format!("{name}.lock")))
        .is_ok_and(|lock| matches!(lock.try_lock_shared(), Err(fs::TryLockError::WouldBlock)))
}

/// Whether the primary holding `<dir>/<name>` says it is ending ([`Primary::set_ending`]);
/// false when no one holds it.
pub fn ending(dir: &Path, name: &str) -> bool {
    let Ok(text) = fs::read(dir.join(format!("{name}.lock"))) else {
        return false;
    };
    let rest = text.splitn(2, |&b| b == b'\n').nth(1).unwrap_or_default();
    rest == ENDING && running(dir, name)
}

/// Hands `message` to the primary of `<dir>/<name>`, if one listens, and returns its reply,
/// waiting at most `timeout` for it; never becomes the primary.
pub fn send(dir: &Path, name: &str, message: &[String], timeout: Duration) -> io::Result<String> {
    let dir_fd = File::open(dir)?;
    let sock = format!("/proc/self/fd/{}/{name}.sock", dir_fd.as_raw_fd());
    forward_within(&sock, message, timeout)
}

/// The pid of the process holding `<dir>/<name>`'s lock, when it has the lock file open
/// (so a pid reused since is never returned); `None` when no one holds it.
pub fn holder(dir: &Path, name: &str) -> Option<i32> {
    let path = dir.join(format!("{name}.lock"));
    if !running(dir, name) {
        return None;
    }
    let text = fs::read_to_string(&path).ok()?;
    let pid: i32 = text.lines().next()?.trim().parse().ok()?;
    let lock = fs::canonicalize(&path).ok()?;
    let has_it = fs::read_dir(format!("/proc/{pid}/fd"))
        .ok()?
        .flatten()
        .any(|fd| fs::read_link(fd.path()).is_ok_and(|target| target == lock));
    has_it.then_some(pid)
}

fn forward(sock: &str, message: &[String]) -> io::Result<String> {
    forward_within(sock, message, WAIT)
}

fn forward_within(sock: &str, message: &[String], timeout: Duration) -> io::Result<String> {
    let mut stream = UnixStream::connect(sock)?;
    stream.set_read_timeout(Some(timeout))?;
    let mut out = Vec::new();
    for s in message {
        out.extend_from_slice(s.as_bytes());
        out.push(0);
    }
    stream.write_all(&out)?;
    stream.shutdown(std::net::Shutdown::Write)?;
    let mut reply = String::new();
    BufReader::new(stream).read_line(&mut reply)?;
    if reply.is_empty() {
        return Err(io::ErrorKind::UnexpectedEof.into());
    }
    Ok(reply.trim_end().to_owned())
}

impl Primary {
    /// Opens the lock file again in `dir`, where a process that entered a view of the file
    /// system finds it, in place of the descriptor it inherited, whose link in `/proc` names
    /// the host's path. The lock stays with the processes that keep the first descriptor
    /// (the `run` that waits for the app); this one still says whether the primary is ending
    /// ([`Primary::set_ending`]).
    pub fn reopen(&mut self, dir: &Path, name: &str) -> io::Result<()> {
        self.lock = File::options()
            .write(true)
            .custom_flags(libc::O_NOFOLLOW)
            .open(dir.join(format!("{name}.lock")))?;
        Ok(())
    }

    /// Says whether this primary is ending (see the module docs): every process sharing the
    /// lock (a forked child holds it too) writes the same file.
    pub fn set_ending(&self, ending: bool) -> io::Result<()> {
        use std::os::unix::fs::FileExt as _;
        self.lock.set_len(self.pid_line)?;
        if ending {
            self.lock.write_all_at(ENDING, self.pid_line)?;
        }
        Ok(())
    }

    /// Waits for the next message. A connection that sends a malformed message (not UTF-8)
    /// or not all of it within the wait of a later process is an error; the caller goes on
    /// accepting.
    pub fn accept(&self) -> io::Result<Request> {
        self.accept_within(WAIT)
    }

    /// [`Primary::accept`] for a caller that has more to serve than this socket: a connection
    /// has `limit` to send its whole message (a client sends it at once as it connects, so a
    /// short limit only drops a stalled one; a [`claim`] dropped by it tries again).
    pub fn accept_within(&self, limit: Duration) -> io::Result<Request> {
        let (mut stream, _) = self.listener.accept()?;
        let deadline = Instant::now() + limit;
        let mut bytes = Vec::new();
        let mut buf = [0; 4096];
        loop {
            let left = deadline.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return Err(io::Error::new(
                    io::ErrorKind::TimedOut,
                    "the message did not arrive in time",
                ));
            }
            stream.set_read_timeout(Some(left))?;
            match stream.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => bytes.extend_from_slice(&buf[..n]),
                // The read timed out (the next turn reports it), or a signal came.
                Err(e)
                    if matches!(
                        e.kind(),
                        io::ErrorKind::WouldBlock
                            | io::ErrorKind::TimedOut
                            | io::ErrorKind::Interrupted
                    ) => {}
                Err(e) => return Err(e),
            }
        }
        let text = String::from_utf8(bytes)
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "message is not UTF-8"))?;
        let message = text.split_terminator('\0').map(str::to_owned).collect();
        Ok(Request { message, stream })
    }
}

/// The listening socket, for a process that only watches it (the app supervisor, while no
/// app process serves it).
impl std::os::fd::AsFd for Primary {
    fn as_fd(&self) -> std::os::fd::BorrowedFd<'_> {
        self.listener.as_fd()
    }
}

impl Request {
    /// Sends the reply line (without a newline in it) and closes the connection.
    pub fn reply(mut self, text: &str) -> io::Result<()> {
        writeln!(self.stream, "{text}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn second_claim_forwards_to_the_primary() {
        let dir = std::env::temp_dir().join(format!("prefix-instance-{}", std::process::id()));
        // A long directory: sun_path would not hold it.
        let dir = dir.join("d".repeat(120));
        assert!(!running(&dir, "app"));
        let Instance::Primary(primary) = claim(&dir, "app", &[]).unwrap() else {
            panic!("first claim is not the primary");
        };
        assert!(running(&dir, "app"));
        // The holder is this process, which has the lock file open.
        assert_eq!(holder(&dir, "app"), Some(std::process::id() as i32));
        // Ending, and back (twice: the mark is not added again), with the holder kept.
        assert!(!ending(&dir, "app"));
        primary.set_ending(true).unwrap();
        primary.set_ending(true).unwrap();
        assert!(ending(&dir, "app"));
        assert_eq!(holder(&dir, "app"), Some(std::process::id() as i32));
        primary.set_ending(false).unwrap();
        assert!(!ending(&dir, "app"));
        primary.set_ending(true).unwrap();
        let server = thread::spawn(move || {
            let request = primary.accept().unwrap();
            let got = request.message.clone();
            request.reply("ok").unwrap();
            got
        });
        let message = ["--action".to_owned(), String::new(), "a b".to_owned()];
        match claim(&dir, "app", &message).unwrap() {
            Instance::Forwarded(reply) => assert_eq!(reply, "ok"),
            Instance::Primary(_) => panic!("second claim is a primary"),
        }
        assert_eq!(server.join().unwrap(), message);
        assert!(!ending(&dir, "app"), "not ending once released");
        assert_eq!(holder(&dir, "app"), None, "released with the primary");
        fs::remove_dir_all(dir.parent().unwrap()).unwrap();
    }

    #[test]
    fn a_stalled_connection_is_dropped_within_the_limit() {
        let dir = std::env::temp_dir().join(format!("prefix-stall-{}", std::process::id()));
        let Instance::Primary(primary) = claim(&dir, "app", &[]).unwrap() else {
            panic!("first claim is not the primary");
        };
        // Connects, sends part of a message and never finishes it.
        let mut stalled = UnixStream::connect(dir.join("app.sock")).unwrap();
        stalled.write_all(b"--action").unwrap();
        let start = Instant::now();
        let err = primary.accept_within(Duration::from_millis(100)).err();
        assert_eq!(err.map(|e| e.kind()), Some(io::ErrorKind::TimedOut));
        assert!(
            start.elapsed() < Duration::from_secs(2),
            "bounded by the limit"
        );
        // The next client is served as usual.
        let server = thread::spawn(move || {
            let request = primary.accept_within(Duration::from_secs(5)).unwrap();
            let got = request.message.clone();
            request.reply("ok").unwrap();
            got
        });
        let message = ["--stop".to_owned()];
        assert_eq!(send(&dir, "app", &message, WAIT).unwrap(), "ok");
        assert_eq!(server.join().unwrap(), message);
        drop(stalled);
        fs::remove_dir_all(dir).unwrap();
    }
}
