//! Blocking calls the broker made on an app's socket and answers only once the socket is
//! ready: a `connect()` whose connection is being made ([`super::connect`]), one through
//! the SOCKS proxy ([`super::socks`], whose handshake reads and writes), and a send that
//! would have blocked ([`super::send`]). The broker serves every process of the app, so it
//! never blocks in one: it starts the call non-blocking, polls the socket (for `POLLOUT`, or
//! what the handshake waits for), and answers then, or at the socket's send timeout
//! (`SO_SNDTIMEO`) as the kernel's blocking call would; a proxied connection at
//! [`super::socks::TIMEOUT`] at the latest, failing with `ETIMEDOUT`. A Unix `connect()` to a
//! server whose backlog is full has nothing to poll for (room in a backlog wakes no poller):
//! it is tried again every [`UNIX_RETRY`]. A call the activity log follows is logged with its
//! answer ([`super::activity`]).

use std::{
    os::fd::{AsRawFd as _, OwnedFd},
    time::{Duration, Instant},
};

use super::{
    activity::{Activity, Destination},
    connect,
    seccomp::{self, Outcome},
    send::Send,
    socks::{self, Handshake, Progress},
};

/// What a notification gets: its answer now, or once its socket is writable.
pub(super) enum Step {
    Done(Outcome),
    Wait(Pending),
}

/// What the call does once the socket is writable.
enum Then {
    /// Answers with how the connection went.
    Connected,
    /// Sends (the rest of) the data.
    Send(Send),
    /// Goes on with the SOCKS handshake on the broker's socket, waiting for these events;
    /// then puts it in the app's socket's place.
    Socks(Box<(Handshake, socks::Place)>, i16),
    /// Tries a Unix `connect()` to `address` again when [`Pending::retry`] comes (`file`:
    /// the socket file it names, open meanwhile).
    UnixConnect {
        address: Vec<u8>,
        _file: Option<OwnedFd>,
    },
}

/// How often a Unix `connect()` to a full backlog is tried again.
const UNIX_RETRY: Duration = Duration::from_millis(20);

/// A call waiting for its socket (see the module docs).
pub(super) struct Pending {
    listener: OwnedFd,
    id: u64,
    socket: OwnedFd,
    deadline: Option<Instant>,
    then: Then,
    /// Where it goes, for the activity log, and whether the app has network access.
    log: Option<(Destination, bool)>,
    /// When to try again (a Unix `connect()`), whatever the socket says.
    retry: Option<Instant>,
}

impl Pending {
    /// A connection being made on `socket` for notification `id`.
    pub(super) fn connect(listener: &OwnedFd, id: u64, socket: OwnedFd) -> Result<Pending, i32> {
        Pending::new(listener, id, socket, Then::Connected)
    }

    /// A blocking Unix `connect()` of `socket` to `address` whose server's backlog is full.
    pub(super) fn unix_connect(
        listener: &OwnedFd,
        id: u64,
        socket: OwnedFd,
        address: Vec<u8>,
        file: Option<OwnedFd>,
    ) -> Result<Pending, i32> {
        let then = Then::UnixConnect {
            address,
            _file: file,
        };
        let mut p = Pending::new(listener, id, socket, then)?;
        p.retry = Some(Instant::now() + UNIX_RETRY);
        Ok(p)
    }

    /// A send on `socket` that would block.
    pub(super) fn send(
        listener: &OwnedFd,
        id: u64,
        socket: OwnedFd,
        send: Send,
    ) -> Result<Pending, i32> {
        Pending::new(listener, id, socket, Then::Send(send))
    }

    /// A connection through the SOCKS proxy on the broker's `socket`, `handshake` waiting
    /// for `events`, for the app's socket at `place`.
    pub(super) fn socks(
        listener: &OwnedFd,
        id: u64,
        socket: OwnedFd,
        handshake: Handshake,
        place: socks::Place,
        events: i16,
    ) -> Result<Pending, i32> {
        let mut p = Pending::new(
            listener,
            id,
            socket,
            Then::Socks(Box::new((handshake, place)), events),
        )?;
        let latest = Instant::now() + socks::TIMEOUT;
        p.deadline = Some(p.deadline.map_or(latest, |d| d.min(latest)));
        Ok(p)
    }

    fn new(listener: &OwnedFd, id: u64, socket: OwnedFd, then: Then) -> Result<Pending, i32> {
        Ok(Pending {
            listener: listener.try_clone().map_err(|_| libc::ENOMEM)?,
            id,
            deadline: send_timeout(&socket).map(|t| Instant::now() + t),
            socket,
            then,
            log: None,
            retry: None,
        })
    }

    /// The call, logged as going to `to` once answered (`internet`: the app has network
    /// access).
    pub(super) fn logged(mut self, to: Option<Destination>, internet: bool) -> Pending {
        self.log = to.map(|to| (to, internet));
        self
    }

    fn answer(&self, result: Outcome, activity: &Activity) {
        if let Some((to, internet)) = self.log {
            activity.outcome(Some(to), &result, internet);
        }
        seccomp::respond(&self.listener, self.id, result);
    }

    /// The socket to poll.
    pub(super) fn socket(&self) -> &OwnedFd {
        &self.socket
    }

    /// What to poll it for (nothing for a Unix `connect()`: it is retried).
    pub(super) fn events(&self) -> i16 {
        match &self.then {
            Then::Socks(_, events) => *events,
            Then::UnixConnect { .. } => 0,
            _ => libc::POLLOUT,
        }
    }

    pub(super) fn deadline(&self) -> Option<Instant> {
        self.deadline
    }

    /// When the broker next looks at it: its retry or its deadline.
    pub(super) fn wake(&self) -> Option<Instant> {
        self.retry.into_iter().chain(self.deadline).min()
    }

    /// Whether its retry is due at `now`.
    pub(super) fn retry_due(&self, now: Instant) -> bool {
        self.retry.is_some_and(|at| now >= at)
    }

    /// The socket is writable: answers, or (a send with more to go) waits again.
    pub(super) fn ready(mut self, activity: &Activity) -> Option<Pending> {
        let result = match &mut self.then {
            Then::Connected => {
                match seccomp::sockopt(&self.socket, libc::SOL_SOCKET, libc::SO_ERROR) {
                    Some(0) => Ok(Some(0)),
                    Some(e) => Err(e),
                    None => Err(libc::EBADF),
                }
            }
            Then::Send(send) => match send.resume(&self.socket) {
                None => return Some(self),
                Some(result) => result,
            },
            Then::Socks(socks, events) => match socks.0.advance(&self.socket) {
                Progress::Wait(next) => {
                    *events = next;
                    return Some(self);
                }
                Progress::Done(result) => {
                    socks::finish(&self.listener, &socks.1, &self.socket, result)
                }
            },
            Then::UnixConnect { address, .. } => {
                match connect::without_blocking(&self.socket, address).1 {
                    Err(libc::EAGAIN) => {
                        self.retry = Some(Instant::now() + UNIX_RETRY);
                        return Some(self);
                    }
                    result => result,
                }
            }
        };
        self.answer(result, activity);
        None
    }

    /// Answers at the send timeout: a connection still in progress, as the kernel says
    /// then; a send with what went, or `EAGAIN` when nothing did; a proxied connection
    /// failed.
    pub(super) fn expire(self, activity: &Activity) {
        let result = match &self.then {
            Then::Connected => Err(libc::EINPROGRESS),
            Then::Send(send) => send.timed_out(),
            Then::Socks(..) => Err(libc::ETIMEDOUT),
            Then::UnixConnect { .. } => Err(libc::EAGAIN),
        };
        self.answer(result, activity);
    }

    /// Whether the waiting thread still waits (not interrupted, alive). A proxied
    /// connection whose caller left goes with the broker's socket; the app's stays
    /// unconnected.
    pub(super) fn waiting(&self) -> bool {
        seccomp::valid(&self.listener, self.id)
    }
}

/// Whether `socket` blocks (no `O_NONBLOCK` on its open file description, which the app's
/// descriptor shares).
pub(super) fn blocking(socket: &OwnedFd) -> bool {
    // SAFETY: fcntl(2) F_GETFL on a descriptor we own.
    let flags = unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_GETFL) };
    flags >= 0 && flags & libc::O_NONBLOCK == 0
}

/// The socket's `SO_SNDTIMEO` (`None` for none), which bounds a blocking connect or send.
fn send_timeout(socket: &OwnedFd) -> Option<Duration> {
    let mut tv = libc::timeval {
        tv_sec: 0,
        tv_usec: 0,
    };
    let mut len = size_of::<libc::timeval>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into a timeval of the given size.
    let r = unsafe {
        libc::getsockopt(
            socket.as_raw_fd(),
            libc::SOL_SOCKET,
            libc::SO_SNDTIMEO,
            (&raw mut tv).cast(),
            &mut len,
        )
    };
    let t = Duration::new(tv.tv_sec.max(0) as u64, tv.tv_usec.max(0) as u32 * 1000);
    (r == 0 && !t.is_zero()).then_some(t)
}
