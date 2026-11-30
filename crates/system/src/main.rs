//! `droiduin-system`: the per-user broker that carries Binder transactions between app
//! processes (`broker` for the object model and threat model, `system::protocol` for the
//! wire format).
//!
//! The listening socket comes from systemd socket activation (`LISTEN_FDS`/`LISTEN_PID`,
//! the `droiduin-system.socket` unit `droiduin setup` installs), else `--fd <n>` (the
//! fallback start by the first app, `system::client`), else `--socket <path>` (bound here;
//! tests and debugging).
//!
//! Resource use: one thread, blocked in `epoll_wait` with no timeout while apps are
//! connected (or until the activity manager's next deadline: an app start or a receiver
//! timing out); frames are read into one reused buffer and forwarded without parsing parcel
//! data, larger parcels as a descriptor. Apps' alarms wake it through timer descriptors in
//! the same epoll (`broker::ALARM_TIMER`), the host's time zone changes through an inotify
//! watch (`broker::TIME_ZONE_WATCH`). With no app connected and no alarm set for
//! [`IDLE`], it exits; systemd (or the next app) starts it again on the next connection.
//!
//! It also exits once its socket's path no longer leads to it ([`SocketWatch`]): the runtime
//! directory was removed (a test's, or the session's at logout), or another broker listens
//! there now. Apps find the broker by that path, so a broker no one can reach would keep
//! its apps from the one new apps reach: the processes it starts would attach to the other
//! one, and its own clients would wait for them in vain. Its apps connect again to the
//! broker at the path, as after any broker exit.
//!
//! The prefix is the one `DROIDUIN_ROOT` names (the user's own without it), as for every
//! `droiduin` command; apps it starts run with the `droiduin` executable beside it.

mod broker;

use std::{
    env,
    ffi::OsString,
    fs, io,
    os::{
        fd::{AsRawFd as _, FromRawFd as _, OwnedFd},
        unix::{ffi::OsStringExt as _, fs::MetadataExt as _},
    },
    path::{Path, PathBuf},
    process::ExitCode,
    time::{Duration, Instant},
};

use rustix::{
    event::epoll,
    fs::inotify,
    net::{AddressFamily, SocketAddrUnix, SocketFlags, SocketType},
};
use system::client;

use crate::broker::{ALARM_TIMER, Broker, Id, TIME_ZONE_WATCH};

/// How long the broker lingers with no app connected.
const IDLE: Duration = Duration::from_secs(10);
/// The epoll data of the listening socket and of the watch on its path (connections use
/// their id, never these).
const LISTENER: u64 = u64::MAX;
const SOCKET_WATCH: u64 = u64::MAX - 1;
/// Messages read from one connection per wakeup, so one busy app can't starve the others.
const BATCH: usize = 64;

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("E/droiduin-system: {e}");
            ExitCode::FAILURE
        }
    }
}

fn run() -> io::Result<()> {
    let listener = listener()?;
    rustix::io::ioctl_fionbio(&listener, true)?;
    // An inherited listener (systemd's, a client's) is not close-on-exec: the apps the broker
    // starts must not keep it, or connections made after the broker ended would wait in a
    // socket nobody accepts from.
    rustix::io::fcntl_setfd(&listener, rustix::io::FdFlags::CLOEXEC)?;
    let epoll = epoll::create(epoll::CreateFlags::CLOEXEC)?;
    epoll::add(
        &epoll,
        &listener,
        epoll::EventData::new_u64(LISTENER),
        epoll::EventFlags::IN,
    )?;
    let watch = SocketWatch::new(&listener);
    if let Some(w) = &watch {
        if !w.leads_here() {
            eprintln!("I/droiduin-system: its socket is gone already: exiting");
            return Ok(());
        }
        epoll::add(
            &epoll,
            &w.inotify,
            epoll::EventData::new_u64(SOCKET_WATCH),
            epoll::EventFlags::IN,
        )?;
    }
    // Apps it starts reap themselves: no zombies, no SIGCHLD handling.
    // SAFETY: setting a signal disposition; no handler runs.
    unsafe { libc::signal(libc::SIGCHLD, libc::SIG_IGN) };
    let prefix = prefix::Prefix::from_env()
        .inspect_err(|e| eprintln!("W/droiduin-system: no prefix, no activity manager: {e}"))
        .ok();
    let droiduin = env::current_exe()
        .ok()
        .and_then(|e| Some(e.parent()?.join("droiduin")))
        .filter(|d| d.exists());
    let mut broker = Broker::new(epoll.try_clone()?, prefix, droiduin);
    // SAFETY: getuid(2) has no failure and no memory effects.
    let me = unsafe { libc::getuid() };
    let mut buf = Vec::new();
    let mut fds = Vec::with_capacity(protocol_fds());
    let mut events = Vec::with_capacity(64);
    let idle = rustix::event::Timespec {
        tv_sec: IDLE.as_secs() as i64,
        tv_nsec: 0,
    };
    loop {
        events.clear();
        let deadline = broker.deadline();
        let until = deadline.map(|d| {
            let left = d.saturating_duration_since(Instant::now());
            rustix::event::Timespec {
                tv_sec: left.as_secs() as i64,
                tv_nsec: i64::from(left.subsec_nanos()),
            }
        });
        let timeout = match (broker.idle(), &until) {
            (_, Some(t)) => Some(t),
            (true, None) => Some(&idle),
            (false, None) => None,
        };
        match epoll::wait(&epoll, rustix::buffer::spare_capacity(&mut events), timeout) {
            Ok(_) => {}
            Err(rustix::io::Errno::INTR) => continue,
            Err(e) => return Err(e.into()),
        }
        if deadline.is_some_and(|d| d <= Instant::now()) {
            broker.expire(Instant::now());
        }
        if events.is_empty() && deadline.is_none() && broker.idle() {
            // Connections that raced the timeout still get served by the next broker.
            return Ok(());
        }
        for event in &events {
            let data = event.data.u64();
            if data == LISTENER {
                accept(&listener, &mut broker, me);
                continue;
            }
            if data == ALARM_TIMER {
                broker.alarms_due();
                continue;
            }
            if data == TIME_ZONE_WATCH {
                broker.time_zone_changed();
                continue;
            }
            if data == SOCKET_WATCH {
                if watch.as_ref().is_some_and(|w| !w.leads_here()) {
                    eprintln!(
                        "I/droiduin-system: its socket was removed or replaced: exiting, so \
                         its apps reach the broker there"
                    );
                    return Ok(());
                }
                continue;
            }
            let conn = Id::from_u64(data);
            let flags = event.flags;
            if flags.contains(epoll::EventFlags::OUT) {
                broker.writable(conn);
            }
            if flags.intersects(
                epoll::EventFlags::IN
                    | epoll::EventFlags::HUP
                    | epoll::EventFlags::RDHUP
                    | epoll::EventFlags::ERR,
            ) {
                read(&mut broker, conn, &mut buf, &mut fds);
            }
        }
    }
}

/// Whether detailed logs are on (`DROIDUIN_VERBOSE=1`, as `droiduin run --verbose` sets).
pub(crate) fn verbose() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| env::var_os("DROIDUIN_VERBOSE").is_some_and(|v| v == "1"))
}

fn protocol_fds() -> usize {
    system::protocol::MAX_FDS + 1
}

/// Reads up to [`BATCH`] messages of `conn`; closes it at end of stream or on an error.
fn read(broker: &mut Broker, conn: Id, buf: &mut Vec<u8>, fds: &mut Vec<OwnedFd>) {
    for _ in 0..BATCH {
        let Some(fd) = broker.fd(conn) else { return };
        match client::recv(fd, buf, fds) {
            Ok(n) => {
                // The buffer is taken out so the broker can borrow it while changing itself.
                let msg = std::mem::take(buf);
                broker.message(conn, &msg[..n], fds);
                *buf = msg;
            }
            Err(e) if e.kind() == io::ErrorKind::WouldBlock => return,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
            Err(_) => {
                broker.close(conn);
                return;
            }
        }
    }
}

/// Accepts every waiting connection from the user's own processes.
fn accept(listener: &OwnedFd, broker: &mut Broker, me: u32) {
    loop {
        let conn = match rustix::net::accept_with(
            listener,
            SocketFlags::CLOEXEC | SocketFlags::NONBLOCK,
        ) {
            Ok(c) => c,
            Err(rustix::io::Errno::INTR) => continue,
            Err(_) => return,
        };
        match rustix::net::sockopt::socket_peercred(&conn) {
            Ok(cred) if cred.uid.as_raw() == me => {}
            _ => continue, // another Linux user: never
        }
        if let Err(e) = broker.add(conn) {
            eprintln!("W/droiduin-system: connection not added: {e}");
        }
    }
}

/// The path the broker listens at, and the file there when it started, watched through
/// inotify on its directory (an event, never a poll), so the broker knows when the path
/// leads elsewhere (see the module docs).
struct SocketWatch {
    inotify: OwnedFd,
    path: PathBuf,
    /// The socket file's device and inode.
    file: (u64, u64),
}

impl SocketWatch {
    /// The watch of `listener`'s path; none for a socket with no path, or with no inotify.
    fn new(listener: &OwnedFd) -> Option<SocketWatch> {
        let path = socket_path(listener)?;
        let inotify =
            inotify::init(inotify::CreateFlags::CLOEXEC | inotify::CreateFlags::NONBLOCK).ok()?;
        // Before reading the file's identity, so no change after it is missed.
        let events = inotify::WatchFlags::CREATE
            | inotify::WatchFlags::DELETE
            | inotify::WatchFlags::MOVED_FROM
            | inotify::WatchFlags::MOVED_TO
            | inotify::WatchFlags::DELETE_SELF
            | inotify::WatchFlags::MOVE_SELF
            | inotify::WatchFlags::ONLYDIR;
        inotify::add_watch(&inotify, path.parent()?, events).ok()?;
        let file = file_id(&path).unwrap_or_default();
        Some(SocketWatch {
            inotify,
            path,
            file,
        })
    }

    /// Takes the pending events; whether the path still leads to this broker's socket.
    fn leads_here(&self) -> bool {
        let mut buf = [0u8; 1024];
        while rustix::io::read(&self.inotify, &mut buf).is_ok_and(|n| n > 0) {}
        self.file != (0, 0) && file_id(&self.path) == Some(self.file)
    }
}

/// The path `listener` is bound to; none for an abstract or unnamed socket. (By hand:
/// rustix's `getsockname` panics on a path that fills `sun_path`.)
fn socket_path(listener: &OwnedFd) -> Option<PathBuf> {
    // SAFETY: an all-zero sockaddr_un is valid.
    let mut addr: libc::sockaddr_un = unsafe { std::mem::zeroed() };
    let mut len = std::mem::size_of::<libc::sockaddr_un>() as libc::socklen_t;
    // SAFETY: `addr` and `len` describe a writable sockaddr_un.
    let got = unsafe {
        libc::getsockname(
            listener.as_raw_fd(),
            (&raw mut addr).cast::<libc::sockaddr>(),
            &mut len,
        )
    };
    if got != 0 {
        return None;
    }
    let n = (len as usize)
        .checked_sub(std::mem::offset_of!(libc::sockaddr_un, sun_path))?
        .min(addr.sun_path.len());
    // Up to the terminating NUL, if the length counts one; empty for an abstract name.
    let bytes: Vec<u8> = addr.sun_path[..n]
        .iter()
        .map(|&c| c as u8)
        .take_while(|&b| b != 0)
        .collect();
    (!bytes.is_empty()).then(|| PathBuf::from(OsString::from_vec(bytes)))
}

fn file_id(path: &Path) -> Option<(u64, u64)> {
    let m = fs::symlink_metadata(path).ok()?;
    Some((m.dev(), m.ino()))
}

/// The listening socket: systemd's, `--fd`'s, or one bound at `--socket`.
fn listener() -> io::Result<OwnedFd> {
    let pid_matches = env::var("LISTEN_PID")
        .ok()
        .and_then(|p| p.parse::<u32>().ok())
        == Some(std::process::id());
    if pid_matches && env::var("LISTEN_FDS").as_deref() == Ok("1") {
        // SAFETY: systemd passed exactly one socket, at SD_LISTEN_FDS_START (3), to us.
        return Ok(unsafe { OwnedFd::from_raw_fd(3) });
    }
    let args: Vec<String> = env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["--fd", n] => {
            let n: i32 = n
                .parse()
                .map_err(|_| io::Error::other("--fd: not a number"))?;
            if n < 3 {
                return Err(io::Error::other("--fd: not a passed socket"));
            }
            // SAFETY: the starter passed its listening socket at this descriptor for us.
            Ok(unsafe { OwnedFd::from_raw_fd(n) })
        }
        ["--socket", path] => {
            let _ = std::fs::remove_file(path);
            let fd = rustix::net::socket_with(
                AddressFamily::UNIX,
                SocketType::SEQPACKET,
                SocketFlags::CLOEXEC,
                None,
            )?;
            rustix::net::bind(&fd, &SocketAddrUnix::new(path)?)?;
            rustix::net::listen(&fd, 128)?;
            Ok(fd)
        }
        _ => Err(io::Error::other(
            "usage: droiduin-system --fd <n> | --socket <path> (or systemd socket activation)",
        )),
    }
}
