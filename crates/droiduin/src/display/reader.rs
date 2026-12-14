//! The socket reader thread: reads the Wayland connection as soon as it turns readable, so
//! the compositor's queue to this client never fills while the main thread is busy (a full
//! queue gets the client disconnected, which would close every window). Events land in their
//! queues; handling stays with each queue's thread. After a read that moved events, the
//! reader signals the display's wake eventfd ([`super::Display::wake_fd`]), which the main
//! Looper watches.
//!
//! The main thread never reads the socket itself: in libwayland, a read joins the reads other
//! threads have prepared, so it would block while this thread waits in `poll`. Other threads
//! (subsurface producers, the GPU drivers) poll before they read, which is safe.
//!
//! "Not responding": when the main thread has left woken-up events undispatched for
//! [`ANR_AFTER`], the reader logs `W/droiduin: <pkg> not responding (main thread busy N s)`
//! once per stall, the counterpart of Android's input ANR, followed by the main thread's
//! stack (`natives::display::log_main_stack`); a click on the window then brings up
//! Droiduin's prompt (`hang`), which reads the stall through a [`Stall`].
//!
//! Until the app has started ([`Reader::startup_done`]: its `Application.onCreate` and first
//! activity ran, behind the starting window), the threshold is [`STARTUP_ANR_AFTER`]: a heavy
//! app's first cold start can keep the main thread from the display for longer than
//! [`ANR_AFTER`] without hanging.
//!
//! The thread has no periodic tick: it sleeps in `poll` until the socket turns readable, and
//! only while a stall is pending does it wake when the stall would reach the threshold.

use std::{
    io,
    os::fd::{AsFd, AsRawFd, FromRawFd, OwnedFd},
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, AtomicU64, Ordering},
    },
    thread::{self, JoinHandle},
    time::{Duration, Instant},
};

use wayland_client::{Connection, backend::WaylandError};

/// How long the main thread may leave events undispatched before the stall is logged.
pub(super) const ANR_AFTER: Duration = Duration::from_secs(5);
/// The same while the app starts ([`Reader::startup_done`]).
pub(super) const STARTUP_ANR_AFTER: Duration = Duration::from_secs(30);
pub(super) struct Reader {
    shared: Arc<Shared>,
    /// Signalled to stop the thread.
    stop: OwnedFd,
    thread: Option<JoinHandle<()>>,
}

struct Shared {
    /// Signalled after reads that moved events (the main thread's wake fd).
    wake: Arc<OwnedFd>,
    /// Signalled when another thread's read starts a stall, so the reader times it.
    timer: OwnedFd,
    /// When the oldest wake the main thread has not dispatched was sent, in ms since
    /// `epoch` + 1; 0 when the main thread is caught up.
    pending_since: AtomicU64,
    epoch: Instant,
    /// The app has not started yet ([`Reader::startup_done`]).
    starting: AtomicBool,
    /// The read error that ended the thread, set before `failed`.
    error: Mutex<Option<WaylandError>>,
    failed: AtomicBool,
}

impl Reader {
    pub(super) fn spawn(conn: Connection, wake: Arc<OwnedFd>) -> io::Result<Reader> {
        let stop = eventfd()?;
        let shared = Arc::new(Shared {
            wake,
            pending_since: AtomicU64::new(0),
            timer: eventfd()?,
            epoch: Instant::now(),
            starting: AtomicBool::new(true),
            error: Mutex::new(None),
            failed: AtomicBool::new(false),
        });
        let thread = {
            let shared = shared.clone();
            let stop = stop.try_clone()?;
            thread::Builder::new()
                .name("wayland-reader".into())
                .spawn(move || run(&conn, &shared, &stop))?
        };
        Ok(Reader {
            shared,
            stop,
            thread: Some(thread),
        })
    }

    /// A handle that tells other threads how long the main thread has been stalled.
    pub(super) fn stall(&self) -> Stall {
        Stall(self.shared.clone())
    }

    /// The app has started: from now on a stall counts from here and is logged after
    /// [`ANR_AFTER`]. Main thread, right before its Looper runs.
    pub(super) fn startup_done(&self) {
        self.shared.startup_done();
        signal(&self.shared.timer); // the reader times a pending stall anew
    }

    /// The main thread is about to dispatch everything read so far. Returns the error that
    /// stopped the reader, if any (the connection is gone).
    pub(super) fn caught_up(&self) -> Option<WaylandError> {
        self.shared.pending_since.store(0, Ordering::Release);
        if self.shared.failed.load(Ordering::Acquire) {
            return self
                .shared
                .error
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .clone();
        }
        None
    }
}

/// The main thread's stall, readable from any thread.
#[derive(Clone)]
pub(super) struct Stall(Arc<Shared>);

impl Stall {
    /// How long the main thread has left woken-up events undispatched; `None` when it is
    /// caught up.
    pub(super) fn busy_for(&self) -> Option<Duration> {
        let since = self.0.pending_since.load(Ordering::Acquire);
        (since != 0).then(|| Duration::from_millis(self.0.now_ms().saturating_sub(since)))
    }

    /// How long a stall lasts before the main thread counts as not responding.
    pub(super) fn anr_after(&self) -> Duration {
        self.0.anr_after()
    }

    /// Whether another thread may answer the compositor's `xdg_wm_base.ping` for the main
    /// thread: only while the app starts and is not stalled past [`STARTUP_ANR_AFTER`].
    /// Otherwise only the main thread answers, so that a compositor sees it hang.
    pub(super) fn answers_pings(&self) -> bool {
        self.0.starting.load(Ordering::Acquire)
            && self.busy_for().is_none_or(|b| b < STARTUP_ANR_AFTER)
    }

    /// Another thread read the socket: events may wait for the main thread, as after one of
    /// the reader's own reads.
    pub(super) fn read_done(&self) {
        if self.0.woke() {
            signal(&self.0.timer);
        }
    }
}

impl Drop for Reader {
    fn drop(&mut self) {
        signal(&self.stop);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

fn run(conn: &Connection, shared: &Shared, stop: &OwnedFd) {
    // The stall currently being reported (its `pending_since`), so each is logged once.
    let mut reported = 0;
    loop {
        let Some(guard) = conn.prepare_read() else {
            // Events another thread read wait in the shared inner queue: move them on.
            match conn.backend().dispatch_inner_queue() {
                Ok(n) if n > 0 => {
                    shared.woke();
                }
                Ok(_) => {}
                Err(e) => return shared.fail(e),
            }
            continue;
        };
        let mut fds = [
            libc::pollfd {
                fd: guard.connection_fd().as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: stop.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: shared.timer.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        let timeout = shared.until_stall(reported);
        // SAFETY: three valid pollfds over open fds (the socket lives as long as `conn`).
        let n = unsafe { libc::poll(fds.as_mut_ptr(), 3, timeout) };
        if fds[1].revents != 0 {
            return; // dropping the guard cancels the read
        }
        if fds[2].revents != 0 {
            drain(&shared.timer);
        }
        if n > 0 && fds[0].revents != 0 {
            match guard.read() {
                Ok(n) if n > 0 => {
                    shared.woke();
                }
                Ok(_) => {}
                Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => {}
                Err(e) => return shared.fail(e),
            }
        } else {
            drop(guard); // timeout or EINTR
        }
        reported = shared.check_stall(reported);
    }
}

impl Shared {
    fn now_ms(&self) -> u64 {
        self.epoch.elapsed().as_millis() as u64 + 1
    }

    /// Wakes the main thread, starting the stall clock if it was caught up; returns whether
    /// it did.
    fn woke(&self) -> bool {
        let started = self
            .pending_since
            .compare_exchange(0, self.now_ms(), Ordering::AcqRel, Ordering::Relaxed)
            .is_ok();
        signal(&self.wake);
        started
    }

    fn anr_after(&self) -> Duration {
        if self.starting.load(Ordering::Acquire) {
            STARTUP_ANR_AFTER
        } else {
            ANR_AFTER
        }
    }

    /// Ends startup; a pending stall restarts its clock, so the time the app took to start
    /// never counts toward [`ANR_AFTER`].
    fn startup_done(&self) {
        self.starting.store(false, Ordering::Release);
        let now = self.now_ms();
        let _ = self
            .pending_since
            .try_update(Ordering::AcqRel, Ordering::Acquire, |s| {
                (s != 0).then_some(now)
            });
    }

    /// The `poll` timeout until a pending stall not yet `reported` reaches the threshold, in
    /// ms; -1 (none) when the main thread is caught up or the stall was logged.
    fn until_stall(&self, reported: u64) -> i32 {
        let since = self.pending_since.load(Ordering::Acquire);
        if since == 0 || since == reported {
            return -1;
        }
        let busy = self.now_ms().saturating_sub(since);
        (self.anr_after().as_millis() as u64).saturating_sub(busy) as i32
    }

    fn fail(&self, e: WaylandError) {
        *self.error.lock().unwrap_or_else(|e| e.into_inner()) = Some(e);
        self.failed.store(true, Ordering::Release);
        signal(&self.wake);
    }

    /// Logs a stall that reached the threshold and was not reported yet; returns the stall
    /// now reported.
    fn check_stall(&self, reported: u64) -> u64 {
        let since = self.pending_since.load(Ordering::Acquire);
        if since == 0 || since == reported {
            return reported;
        }
        let busy = self.now_ms().saturating_sub(since);
        if busy < self.anr_after().as_millis() as u64 {
            return reported;
        }
        eprintln!(
            "W/droiduin: {} not responding (main thread busy {} s)",
            crate::live_settings::package().unwrap_or("app"),
            busy / 1000
        );
        crate::natives::display::log_main_stack();
        since
    }
}

/// Clears an eventfd's count.
pub(super) fn drain(fd: &impl AsFd) {
    let mut count = [0u8; 8];
    // SAFETY: an 8-byte read from an open, non-blocking eventfd into an 8-byte buffer.
    unsafe {
        libc::read(
            fd.as_fd().as_raw_fd(),
            count.as_mut_ptr().cast(),
            count.len(),
        )
    };
}

pub(super) fn eventfd() -> io::Result<OwnedFd> {
    // SAFETY: plain syscall; the result is checked before it is owned.
    let fd = unsafe { libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK) };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: `fd` is a fresh fd nothing else owns.
    Ok(unsafe { OwnedFd::from_raw_fd(fd) })
}

/// Adds one to an eventfd; EAGAIN means a signal is already pending.
pub(super) fn signal(fd: &impl AsFd) {
    let one = 1u64.to_ne_bytes();
    // SAFETY: an 8-byte write to an open eventfd.
    unsafe { libc::write(fd.as_fd().as_raw_fd(), one.as_ptr().cast(), one.len()) };
}

#[cfg(test)]
mod tests {
    use super::*;

    fn shared() -> Shared {
        Shared {
            wake: Arc::new(eventfd().unwrap()),
            timer: eventfd().unwrap(),
            pending_since: AtomicU64::new(0),
            epoch: Instant::now() - Duration::from_secs(60),
            starting: AtomicBool::new(false),
            error: Mutex::new(None),
            failed: AtomicBool::new(false),
        }
    }

    #[test]
    fn stall_is_reported_once_after_the_threshold() {
        let s = shared();
        assert_eq!(s.until_stall(0), -1, "caught up: no timeout");
        assert!(s.woke());
        let first = s.pending_since.load(Ordering::Relaxed);
        assert_eq!(s.check_stall(0), 0, "fresh wake is no stall");
        assert!((1..=ANR_AFTER.as_millis() as i32).contains(&s.until_stall(0)));
        // A second wake keeps the start of the stall.
        assert!(!s.woke());
        assert_eq!(s.pending_since.load(Ordering::Relaxed), first);
        s.pending_since
            .store(first - ANR_AFTER.as_millis() as u64, Ordering::Relaxed);
        let reported = s.check_stall(0);
        assert_ne!(reported, 0);
        assert_eq!(s.check_stall(reported), reported, "logged once");
        assert_eq!(s.until_stall(reported), -1, "logged: no timeout");
        // Caught up, then a new stall.
        s.pending_since.store(0, Ordering::Relaxed);
        assert_eq!(s.check_stall(reported), reported);
    }

    #[test]
    fn startup_has_a_longer_threshold_and_ends_with_a_fresh_clock() {
        let s = shared();
        s.starting.store(true, Ordering::Relaxed);
        let stall = Stall(Arc::new(s));
        let s = &*stall.0;
        assert!(stall.answers_pings(), "caught up while starting");
        assert!(s.woke());
        let six_s_ago = s.now_ms() - 6000;
        s.pending_since.store(six_s_ago, Ordering::Relaxed);
        assert_eq!(s.check_stall(0), 0, "6 s into startup is no stall");
        assert!(
            s.until_stall(0) > 20_000,
            "timed against the startup threshold"
        );
        assert!(stall.answers_pings());
        // Past the startup threshold: logged, and pings go unanswered.
        s.pending_since
            .store(s.now_ms() - 31_000, Ordering::Relaxed);
        assert!(!stall.answers_pings());
        assert_ne!(s.check_stall(0), 0);
        // Startup done while a stall is pending: the clock restarts at the normal threshold.
        s.pending_since.store(six_s_ago, Ordering::Relaxed);
        s.startup_done();
        assert_eq!(stall.anr_after(), ANR_AFTER);
        assert!(
            !stall.answers_pings(),
            "only the main thread answers once started"
        );
        assert_eq!(s.check_stall(0), 0, "startup time does not count");
        assert!(stall.busy_for().unwrap() < Duration::from_secs(1));
        s.pending_since.store(s.now_ms() - 5000, Ordering::Relaxed);
        assert_ne!(s.check_stall(0), 0, "5 s after startup is a stall");
    }
}
