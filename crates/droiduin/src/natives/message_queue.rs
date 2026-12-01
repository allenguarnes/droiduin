//! `android.os.MessageQueue` natives: the Looper's blocking poll, as in Android's
//! native `Looper` (`system/core/libutils/Looper.cpp`).
//!
//! Each queue owns an [`EventLoop`]: an epoll instance plus an eventfd that
//! `nativeWake` signals. The Java handle (`MessageQueue.mPtr`) is the
//! `Box<EventLoop>` pointer. A queue made on a thread whose native code already prepared an
//! `ALooper` (`ndk::shim`) watches that looper, as AOSP's queue uses the thread's native
//! looper. Other fds (the Wayland display) register with
//! [`EventLoop::add_fd`]; their callbacks run on the looper thread from inside
//! `nativePollOnce`, so they can call into Java with the poller's `JNIEnv`.
//! A before-wait hook ([`EventLoop::set_before_wait`]) runs ahead of every
//! wait, for work that must happen before sleeping (Wayland's flush and
//! dispatch of events another thread already read). Polling allocates nothing.

use std::{
    cell::RefCell,
    ffi::c_void,
    io,
    os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd},
    sync::atomic::{AtomicBool, Ordering},
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject},
    sys::{jboolean, jint, jlong},
};

/// epoll user data of the wake eventfd; registered fds use their slot index.
const WAKE_TOKEN: u64 = u64::MAX;
/// Events read per `epoll_wait`; more stay queued for the next poll.
const MAX_EVENTS: usize = 16;
const EMPTY_EVENT: libc::epoll_event = libc::epoll_event { events: 0, u64: 0 };

/// Called on the looper thread with the poller's `JNIEnv` and the ready
/// `EPOLL*` event mask.
pub(crate) type FdCallback = Box<dyn FnMut(&mut JNIEnv<'_>, u32)>;

struct Watch {
    fd: RawFd,
    /// `None` while the callback runs or after the slot is freed.
    callback: Option<FdCallback>,
    /// Bumped when the slot is freed, so a callback that removes its own fd is
    /// not put back.
    generation: u32,
    live: bool,
}

/// An epoll set with a wake eventfd and fd callbacks. Lives on its looper
/// thread (it is not `Sync`); other threads reach only its [`Waker`].
pub(crate) struct EventLoop {
    epoll: OwnedFd,
    waker: Waker,
    watches: RefCell<Vec<Watch>>,
    /// Runs before each wait (mask 0); taken out while it runs.
    before_wait: RefCell<Option<FdCallback>>,
}

/// The part of an [`EventLoop`] that any thread may use.
pub(crate) struct Waker {
    wake_fd: OwnedFd,
    polling: AtomicBool,
}

impl EventLoop {
    pub(crate) fn new() -> io::Result<EventLoop> {
        // SAFETY: plain syscalls; each returned fd is checked, then owned.
        let epoll = unsafe { owned(libc::epoll_create1(libc::EPOLL_CLOEXEC))? };
        let wake_fd = unsafe { owned(libc::eventfd(0, libc::EFD_CLOEXEC | libc::EFD_NONBLOCK))? };
        let lp = EventLoop {
            epoll,
            waker: Waker {
                wake_fd,
                polling: AtomicBool::new(false),
            },
            watches: RefCell::new(Vec::new()),
            before_wait: RefCell::new(None),
        };
        let wake_fd = lp.waker.wake_fd.as_raw_fd();
        lp.ctl(
            libc::EPOLL_CTL_ADD,
            wake_fd,
            libc::EPOLLIN as u32,
            WAKE_TOKEN,
        )?;
        Ok(lp)
    }

    /// Watches `fd` for `events` (`EPOLLIN`, ...) and runs `callback` when it is
    /// ready. Returns the id for [`EventLoop::remove_fd`]. The caller keeps `fd` open
    /// until it is removed.
    pub(crate) fn add_fd(&self, fd: RawFd, events: u32, callback: FdCallback) -> io::Result<usize> {
        let mut watches = self.watches.borrow_mut();
        let slot = watches
            .iter()
            .position(|w| !w.live)
            .unwrap_or(watches.len());
        self.ctl(libc::EPOLL_CTL_ADD, fd, events, slot as u64)?;
        let watch = Watch {
            fd,
            callback: Some(callback),
            generation: watches.get(slot).map_or(0, |w| w.generation),
            live: true,
        };
        match watches.get_mut(slot) {
            Some(w) => *w = watch,
            None => watches.push(watch),
        }
        Ok(slot)
    }

    /// Stops watching the fd registered as `id`. Safe to call from its own callback.
    pub(crate) fn remove_fd(&self, id: usize) -> io::Result<()> {
        let mut watches = self.watches.borrow_mut();
        let w = watches
            .get_mut(id)
            .filter(|w| w.live)
            .ok_or_else(|| io::Error::from(io::ErrorKind::NotFound))?;
        w.live = false;
        w.callback = None;
        w.generation = w.generation.wrapping_add(1);
        let fd = w.fd;
        drop(watches);
        self.ctl(libc::EPOLL_CTL_DEL, fd, 0, 0)
    }

    /// Sets the hook run (with mask 0) before every wait; `None` removes it.
    pub(crate) fn set_before_wait(&self, hook: Option<FdCallback>) {
        *self.before_wait.borrow_mut() = hook;
    }

    /// Waits up to `timeout_ms` (`-1`: forever, `0`: don't block) for a wake or a
    /// watched fd, then runs the callbacks of ready fds. Stops early if a callback
    /// leaves a Java exception pending, so it propagates out of `nativePollOnce`.
    pub(crate) fn poll_once(&self, env: &mut JNIEnv<'_>, timeout_ms: i32) {
        crate::heap_trim::activity();
        // Taken out while it runs, so it may install a replacement.
        let hook = self.before_wait.borrow_mut().take();
        if let Some(mut hook) = hook {
            hook(env, 0);
            let mut slot = self.before_wait.borrow_mut();
            if slot.is_none() {
                *slot = Some(hook);
            }
            drop(slot);
            if env.exception_check().unwrap_or(true) {
                return;
            }
        }
        let mut events = [EMPTY_EVENT; MAX_EVENTS];
        for ev in self.wait(timeout_ms, &mut events) {
            let (token, mask) = (ev.u64, ev.events);
            if token == WAKE_TOKEN {
                self.waker.drain();
            } else {
                self.dispatch(token as usize, |callback| callback(env, mask));
                if env.exception_check().unwrap_or(true) {
                    return;
                }
            }
        }
    }

    /// `epoll_wait` into `events`; returns the ready ones (none on timeout or
    /// `EINTR`, after which MessageQueue just polls again).
    fn wait<'e>(
        &self,
        timeout_ms: i32,
        events: &'e mut [libc::epoll_event; MAX_EVENTS],
    ) -> &'e [libc::epoll_event] {
        self.waker.polling.store(true, Ordering::Release);
        // SAFETY: `events` is a writable buffer of MAX_EVENTS entries.
        let n = unsafe {
            libc::epoll_wait(
                self.epoll.as_raw_fd(),
                events.as_mut_ptr(),
                MAX_EVENTS as i32,
                timeout_ms,
            )
        };
        self.waker.polling.store(false, Ordering::Release);
        &events[..n.max(0) as usize]
    }

    /// Runs `run` on the callback of `slot`, if live.
    fn dispatch(&self, slot: usize, run: impl FnOnce(&mut FdCallback)) {
        // Take the callback out so it may add or remove fds while it runs.
        let taken = self
            .watches
            .borrow_mut()
            .get_mut(slot)
            .filter(|w| w.live)
            .and_then(|w| Some((w.callback.take()?, w.generation)));
        let Some((mut callback, generation)) = taken else {
            return;
        };
        run(&mut callback);
        if let Some(w) = self.watches.borrow_mut().get_mut(slot)
            && w.live
            && w.generation == generation
        {
            w.callback = Some(callback);
        }
    }

    fn ctl(&self, op: i32, fd: RawFd, events: u32, token: u64) -> io::Result<()> {
        let mut ev = libc::epoll_event { events, u64: token };
        // SAFETY: `ev` outlives the call; the kernel copies it.
        let rc = unsafe { libc::epoll_ctl(self.epoll.as_raw_fd(), op, fd, &mut ev) };
        if rc < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }
}

impl Waker {
    /// Wakes a blocked [`EventLoop::poll_once`]. Callable from any thread.
    pub(crate) fn wake(&self) {
        let one = 1u64.to_ne_bytes();
        // SAFETY: writes 8 bytes from a live buffer. EAGAIN (counter saturated)
        // means a wake is already pending, which is all we need.
        unsafe { libc::write(self.wake_fd.as_raw_fd(), one.as_ptr().cast(), one.len()) };
    }

    /// Whether a thread is blocked in (or entering) [`EventLoop::poll_once`].
    pub(crate) fn is_polling(&self) -> bool {
        self.polling.load(Ordering::Acquire)
    }

    fn drain(&self) {
        let mut buf = [0u8; 8];
        // SAFETY: reads at most 8 bytes into a live buffer; nonblocking.
        unsafe { libc::read(self.wake_fd.as_raw_fd(), buf.as_mut_ptr().cast(), buf.len()) };
    }
}

/// Wraps a syscall's fd result.
///
/// # Safety
/// `fd`, if non-negative, must be a newly created fd that nothing else owns.
unsafe fn owned(fd: RawFd) -> io::Result<OwnedFd> {
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: per the caller's contract.
    Ok(unsafe { OwnedFd::from_raw_fd(fd) })
}

/// The loop behind a `MessageQueue.mPtr` handle.
///
/// # Safety
/// `ptr` must come from `nativeInit`, not yet passed to `nativeDestroy`, and
/// the caller must be on the queue's looper thread.
pub(crate) unsafe fn event_loop<'a>(ptr: jlong) -> &'a EventLoop {
    // SAFETY: per the caller's contract, `ptr` is a live `Box<EventLoop>`.
    unsafe { &*(ptr as *const EventLoop) }
}

/// The [`Waker`] behind a `MessageQueue.mPtr` handle, from any thread.
///
/// # Safety
/// `ptr` must come from `nativeInit` and not yet be passed to `nativeDestroy`.
unsafe fn waker<'a>(ptr: jlong) -> &'a Waker {
    // SAFETY: per the caller's contract, `ptr` is a live `Box<EventLoop>`. Only
    // the `Sync` waker field is borrowed, never the looper-thread state.
    unsafe { &(*(ptr as *const EventLoop)).waker }
}

/// Binds the natives, if `android.os.MessageQueue` is on the classpath (`droiduin
/// exec` may run without framework.jar).
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class("android/os/MessageQueue") {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nativeInit", "()J", native_init as *mut c_void),
            native("nativeDestroy", "(J)V", native_destroy as *mut c_void),
            native("nativePollOnce", "(JI)V", native_poll_once as *mut c_void),
            native("nativeWake", "(J)V", native_wake as *mut c_void),
            native("nativeIsPolling", "(J)Z", native_is_polling as *mut c_void),
        ],
    )
}

extern "system" fn native_init(mut env: JNIEnv, _: JClass) -> jlong {
    match EventLoop::new() {
        Ok(lp) => {
            // The thread's native looper, if native code prepared one: AOSP's queue polls it
            // (it is the queue's own looper there).
            if let Some(fd) = crate::ndk::shim::looper_epoll_fd()
                && let Err(e) = lp.add_fd(
                    fd,
                    libc::EPOLLIN as u32,
                    Box::new(|_, _| crate::ndk::shim::dispatch_looper()),
                )
            {
                eprintln!("W/droiduin: MessageQueue: can't watch the thread's ALooper: {e}");
            }
            Box::into_raw(Box::new(lp)) as jlong
        }
        Err(e) => {
            let _ = env.throw_new(
                "java/lang/RuntimeException",
                format!("MessageQueue init: {e}"),
            );
            0
        }
    }
}

extern "system" fn native_destroy(_: JNIEnv, _: JClass, ptr: jlong) {
    if ptr != 0 {
        // SAFETY: MessageQueue.dispose passes its handle once, then zeroes it.
        drop(unsafe { Box::from_raw(ptr as *mut EventLoop) });
    }
}

extern "system" fn native_poll_once(mut env: JNIEnv, _: JObject, ptr: jlong, timeout_ms: jint) {
    // SAFETY: MessageQueue.next polls a live handle on its looper thread.
    unsafe { event_loop(ptr) }.poll_once(&mut env, timeout_ms);
}

extern "system" fn native_wake(_: JNIEnv, _: JClass, ptr: jlong) {
    // SAFETY: MessageQueue wakes only while not quitting, so the handle is live.
    unsafe { waker(ptr) }.wake();
}

extern "system" fn native_is_polling(_: JNIEnv, _: JClass, ptr: jlong) -> jboolean {
    // SAFETY: MessageQueue checks `mQuitting` (handle live) before asking.
    unsafe { waker(ptr) }.is_polling().into()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{
        cell::Cell,
        rc::Rc,
        thread,
        time::{Duration, Instant},
    };

    /// The ready (token, mask) pairs, as `poll_once` sees them.
    fn wait(lp: &EventLoop, timeout_ms: i32) -> Vec<(u64, u32)> {
        let mut events = [EMPTY_EVENT; MAX_EVENTS];
        lp.wait(timeout_ms, &mut events)
            .iter()
            .map(|e| (e.u64, e.events))
            .collect()
    }

    fn pipe() -> (OwnedFd, OwnedFd) {
        let mut fds = [0; 2];
        assert_eq!(unsafe { libc::pipe2(fds.as_mut_ptr(), libc::O_CLOEXEC) }, 0);
        unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) }
    }

    #[test]
    fn times_out_without_events() {
        let lp = EventLoop::new().unwrap();
        let t = Instant::now();
        assert!(wait(&lp, 20).is_empty());
        assert!(t.elapsed() >= Duration::from_millis(15));
    }

    #[test]
    fn wake_from_another_thread_unblocks_and_drains() {
        let lp = EventLoop::new().unwrap();
        let waker = &lp.waker;
        thread::scope(|s| {
            s.spawn(|| {
                thread::sleep(Duration::from_millis(10));
                waker.wake();
                waker.wake();
            });
            let t = Instant::now();
            assert_eq!(wait(&lp, 5_000), vec![(WAKE_TOKEN, libc::EPOLLIN as u32)]);
            assert!(t.elapsed() < Duration::from_secs(1));
        });
        lp.waker.drain();
        assert!(wait(&lp, 0).is_empty(), "two wakes collapse into one drain");
    }

    #[test]
    fn registered_fd_reports_its_slot_and_can_be_removed() {
        let lp = EventLoop::new().unwrap();
        let (r, w) = pipe();
        let hits = Rc::new(Cell::new(0));
        let h = Rc::clone(&hits);
        let id = lp
            .add_fd(
                r.as_raw_fd(),
                libc::EPOLLIN as u32,
                Box::new(move |_, _| h.set(h.get() + 1)),
            )
            .unwrap();
        assert!(wait(&lp, 0).is_empty());
        assert_eq!(
            unsafe { libc::write(w.as_raw_fd(), b"x".as_ptr().cast(), 1) },
            1
        );
        assert_eq!(wait(&lp, 0), vec![(id as u64, libc::EPOLLIN as u32)]);

        lp.remove_fd(id).unwrap();
        assert!(wait(&lp, 0).is_empty());
        assert!(lp.remove_fd(id).is_err());
        // The freed slot is reused with a new generation.
        let (r2, _w2) = pipe();
        assert_eq!(
            lp.add_fd(r2.as_raw_fd(), libc::EPOLLIN as u32, Box::new(|_, _| {}))
                .unwrap(),
            id
        );
        assert_eq!(lp.watches.borrow()[id].generation, 1);
        assert_eq!(hits.get(), 0, "callbacks only run from poll_once");
    }

    #[test]
    fn callback_removing_its_own_fd_is_not_restored() {
        let lp = EventLoop::new().unwrap();
        let (r, _w) = pipe();
        let (r2, _w2) = pipe();
        let id = lp
            .add_fd(r.as_raw_fd(), libc::EPOLLIN as u32, Box::new(|_, _| {}))
            .unwrap();
        let mut ran = false;
        lp.dispatch(id, |_| {
            ran = true;
            lp.remove_fd(id).unwrap();
            // Re-adding inside the callback reuses the slot under a new generation.
            lp.add_fd(r2.as_raw_fd(), libc::EPOLLIN as u32, Box::new(|_, _| {}))
                .unwrap();
        });
        assert!(ran);
        let watches = lp.watches.borrow();
        assert!(watches[id].live && watches[id].callback.is_some() && watches[id].generation == 1);
        drop(watches);

        // A callback that keeps its fd is put back.
        lp.dispatch(id, |_| {});
        assert!(lp.watches.borrow()[id].callback.is_some());
        lp.remove_fd(id).unwrap();
        lp.dispatch(id, |_| panic!("removed slot must not dispatch"));
    }

    #[test]
    fn handle_round_trips() {
        let ptr = Box::into_raw(Box::new(EventLoop::new().unwrap())) as jlong;
        assert!(!unsafe { waker(ptr) }.is_polling());
        unsafe { waker(ptr) }.wake();
        assert_eq!(wait(unsafe { event_loop(ptr) }, 0).len(), 1);
        drop(unsafe { Box::from_raw(ptr as *mut EventLoop) });
    }
}
