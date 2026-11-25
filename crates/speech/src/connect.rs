//! Finding the prefix's one `droiduin-speech` helper, and starting it when none runs.
//!
//! The helper listens on `<prefix>/speech.sock`. Clients connect while holding an exclusive
//! `flock` on `<prefix>/speech.lock`: when nobody listens, the client binds the socket itself
//! and starts the helper with the listening socket inherited (`--listen-fd`), so its own
//! connection waits in the backlog and no client ever races the helper's startup. The helper
//! leaves only under the same lock ([`lock`]), after it finds nothing in the backlog and
//! removes the socket, so a client never connects to a helper that is on its way out.
//!
//! The helper is started detached (its own session, stdio to `<prefix>/speech.log`), so it
//! outlives the process that started it and serves every app of the prefix. Paths go through
//! `/proc/self/fd/<dir fd>/` so the `sun_path` limit never applies to the prefix's path.

use std::{
    fs::{self, File, OpenOptions},
    io,
    os::{
        fd::{AsRawFd as _, BorrowedFd},
        unix::{
            net::{UnixListener, UnixStream},
            process::CommandExt as _,
        },
    },
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

/// The helper's socket in the prefix.
pub const SOCKET: &str = "speech.sock";
const LOCK: &str = "speech.lock";
const LOG: &str = "speech.log";
/// The helper binary, beside the program that starts it.
pub const BINARY: &str = "droiduin-speech";

/// Connects to `prefix`'s helper, starting the `droiduin-speech` beside this executable when
/// none runs.
pub fn connect(prefix: &Path) -> io::Result<UnixStream> {
    let exe = std::env::current_exe()?;
    let helper = exe
        .parent()
        .map(|d| d.join(BINARY))
        .filter(|p| p.is_file())
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "no droiduin-speech binary"))?;
    connect_with(prefix, &helper)
}

/// [`connect`] with the helper binary given.
pub fn connect_with(prefix: &Path, helper: &Path) -> io::Result<UnixStream> {
    let lock = lock(prefix)?;
    let socket = socket_path(&lock.dir);
    if let Ok(stream) = UnixStream::connect(&socket) {
        return Ok(stream);
    }
    // Nobody listens (never started, or a crashed helper's leftover socket).
    let _ = fs::remove_file(&socket);
    let listener = UnixListener::bind(&socket)?;
    start(helper, prefix, &listener)?;
    UnixStream::connect(&socket)
}

/// The prefix's helper lock, held until dropped.
pub struct Lock {
    _file: File,
    dir: File,
}

impl Lock {
    /// The socket's path (through the prefix's directory descriptor).
    pub fn socket(&self) -> PathBuf {
        socket_path(&self.dir)
    }
}

/// Takes `prefix`'s helper lock, waiting for another holder.
pub fn lock(prefix: &Path) -> io::Result<Lock> {
    fs::create_dir_all(prefix)?;
    let dir = File::open(prefix)?;
    let file = OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(prefix.join(LOCK))?;
    rustix::fs::flock(&file, rustix::fs::FlockOperation::LockExclusive)?;
    Ok(Lock { _file: file, dir })
}

fn socket_path(dir: &File) -> PathBuf {
    PathBuf::from(format!("/proc/self/fd/{}/{SOCKET}", dir.as_raw_fd()))
}

/// Starts `helper` serving `listener`, detached.
fn start(helper: &Path, prefix: &Path, listener: &UnixListener) -> io::Result<()> {
    let log = File::create(prefix.join(LOG))?;
    let fd = listener.as_raw_fd();
    let mut command = Command::new(helper);
    command
        .arg("--listen-fd")
        .arg(fd.to_string())
        .arg("--prefix")
        .arg(prefix)
        .stdin(Stdio::null())
        .stdout(log.try_clone()?)
        .stderr(log);
    // SAFETY: only async-signal-safe calls (setsid, fcntl) between fork and exec.
    unsafe {
        command.pre_exec(move || {
            rustix::process::setsid()?;
            let listener = BorrowedFd::borrow_raw(fd);
            rustix::io::fcntl_setfd(listener, rustix::io::FdFlags::empty())?;
            Ok(())
        });
    }
    let mut child = command.spawn()?;
    // Reap it if it exits while this process lives (it normally outlives us).
    std::thread::Builder::new()
        .name("speech-reaper".into())
        .spawn(move || child.wait())?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_second_client_finds_the_first_ones_socket() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/speech-tests")
            .join(format!("connect-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        // A running helper (our listener) is found, not started again.
        let lock = lock(&dir).unwrap();
        let listener = UnixListener::bind(lock.socket()).unwrap();
        drop(lock);
        let client = connect_with(&dir, Path::new("/bin/true")).unwrap();
        let (_server, _) = listener.accept().unwrap();
        drop(client);
        drop(listener);
        // Nobody listens any more: the stale socket is replaced and a helper started (`true`
        // stands in; the connection waits in the new socket's backlog).
        let again = connect_with(&dir, Path::new("/bin/true"));
        assert!(again.is_ok());
        fs::remove_dir_all(&dir).unwrap();
    }
}
