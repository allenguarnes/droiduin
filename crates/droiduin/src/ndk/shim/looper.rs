//! `ALooper` (libandroid): a per-thread epoll loop with fd callbacks or idents and a wake
//! eventfd, with the semantics of Android's native `Looper` (`system/core/libutils/
//! Looper.cpp`): `pollOnce` first returns the idents of fds that fired without a callback,
//! one per call, then waits; fds with a callback have it run from inside the poll, and a
//! callback returning 0 unregisters its fd.
//!
//! A thread gets its looper from `ALooper_prepare` (kept in a thread-local that holds one
//! reference until the thread exits). On Android a thread that runs a Java `Looper` (the
//! main thread, a `HandlerThread`) has its native looper already, the one its
//! `MessageQueue` polls: `ALooper_forThread` returns it. Here such a thread gets one on
//! first use ([`java_thread_looper`]): its epoll fd is watched by the thread's
//! `MessageQueue` loop, which runs [`dispatch_current`] when it is readable, so its
//! callbacks run on that thread between Java messages, as on Android. Flutter's engine runs
//! Dart on the main thread this way (its platform task runner is an `ALooper` timerfd).
//! A thread whose native code prepared its looper before it became a Java `Looper` thread
//! (Lynx's message loops) has the `MessageQueue` made then watch it ([`current_epoll_fd`]),
//! as AOSP's `NativeMessageQueue` takes the thread's native looper.
//!
//! Spec reference: NDK `android/looper.h` @ android-15.0.0_r36.

use std::{
    cell::Cell,
    ffi::{c_int, c_void},
    io,
    os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd},
    ptr,
    sync::{
        Mutex, MutexGuard,
        atomic::{AtomicU64, AtomicUsize, Ordering},
    },
    time::{Duration, Instant},
};

pub(super) const POLL_WAKE: c_int = -1;
pub(super) const POLL_CALLBACK: c_int = -2;
pub(super) const POLL_TIMEOUT: c_int = -3;
pub(super) const POLL_ERROR: c_int = -4;
pub(super) const EVENT_INPUT: c_int = 1;
const EVENT_OUTPUT: c_int = 2;
const EVENT_ERROR: c_int = 4;
const EVENT_HANGUP: c_int = 8;
const PREPARE_ALLOW_NON_CALLBACKS: c_int = 1;

/// epoll user data of the wake eventfd; registered fds use their fd number.
const WAKE_TOKEN: u64 = u64::MAX;
const MAX_EVENTS: usize = 16;

/// `ALooper_callbackFunc`.
pub(super) type Callback = unsafe extern "C" fn(c_int, c_int, *mut c_void) -> c_int;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ALooper_forThread" => for_thread as *const () as usize,
        b"ALooper_prepare" => prepare as *const () as usize,
        b"ALooper_acquire" => acquire as *const () as usize,
        b"ALooper_release" => release as *const () as usize,
        b"ALooper_pollOnce" => poll_once as *const () as usize,
        b"ALooper_pollAll" => poll_all as *const () as usize,
        b"ALooper_wake" => wake as *const () as usize,
        b"ALooper_addFd" => add_fd as *const () as usize,
        b"ALooper_removeFd" => remove_fd as *const () as usize,
        _ => return None,
    })
}

/// A registered fd.
#[derive(Clone, Copy)]
struct Request {
    fd: RawFd,
    ident: c_int,
    callback: Option<Callback>,
    data: *mut c_void,
    /// Tells a re-registration of the same fd apart, so a callback's 0 return removes
    /// only its own registration.
    seq: u64,
}

/// A fired fd, kept until `pollOnce` returns it or runs its callback.
struct Response {
    events: c_int,
    request: Request,
}

/// An `ALooper*`.
pub(super) struct Looper {
    refs: AtomicUsize,
    epoll: OwnedFd,
    wake_fd: OwnedFd,
    allow_non_callbacks: bool,
    seq: AtomicU64,
    requests: Mutex<Vec<Request>>,
    /// The polling thread's responses and the next to return.
    responses: Mutex<(Vec<Response>, usize)>,
}

// SAFETY: the raw `data` pointers are the app's, handed back to it unchanged; the rest is
// atomics, fds and mutexes.
unsafe impl Send for Looper {}
// SAFETY: as above.
unsafe impl Sync for Looper {}

/// Releases the thread's looper reference when the thread exits.
struct Current(Cell<*const Looper>);

impl Drop for Current {
    fn drop(&mut self) {
        let l = self.0.get();
        if !l.is_null() {
            // SAFETY: the thread-local's own reference.
            unsafe { release(l.cast_mut()) };
        }
    }
}

thread_local! {
    static CURRENT: Current = const { Current(Cell::new(ptr::null())) };
}

impl Looper {
    fn new(allow_non_callbacks: bool) -> io::Result<Looper> {
        // SAFETY: plain syscalls; the fds are owned from here on.
        let (epoll, wake_fd) = unsafe {
            (
                owned(::libc::epoll_create1(::libc::EPOLL_CLOEXEC))?,
                owned(::libc::eventfd(
                    0,
                    ::libc::EFD_NONBLOCK | ::libc::EFD_CLOEXEC,
                ))?,
            )
        };
        let l = Looper {
            refs: AtomicUsize::new(1),
            epoll,
            wake_fd,
            allow_non_callbacks,
            seq: AtomicU64::new(0),
            requests: Mutex::new(Vec::new()),
            responses: Mutex::new((Vec::new(), 0)),
        };
        l.ctl(
            ::libc::EPOLL_CTL_ADD,
            l.wake_fd.as_raw_fd(),
            ::libc::EPOLLIN as u32,
            WAKE_TOKEN,
        )?;
        Ok(l)
    }

    fn requests(&self) -> MutexGuard<'_, Vec<Request>> {
        self.requests.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn ctl(&self, op: c_int, fd: RawFd, events: u32, token: u64) -> io::Result<()> {
        let mut ev = ::libc::epoll_event { events, u64: token };
        // SAFETY: a valid epoll fd and event.
        if unsafe { ::libc::epoll_ctl(self.epoll.as_raw_fd(), op, fd, &mut ev) } < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }

    /// `ALooper_addFd`: 1, or -1 on error.
    pub(super) fn add(
        &self,
        fd: RawFd,
        ident: c_int,
        events: c_int,
        callback: Option<Callback>,
        data: *mut c_void,
    ) -> c_int {
        let ident = if callback.is_some() {
            POLL_CALLBACK
        } else if !self.allow_non_callbacks || ident < 0 {
            return -1;
        } else {
            ident
        };
        let mut mask = 0;
        if events & EVENT_INPUT != 0 {
            mask |= ::libc::EPOLLIN as u32;
        }
        if events & EVENT_OUTPUT != 0 {
            mask |= ::libc::EPOLLOUT as u32;
        }
        let request = Request {
            fd,
            ident,
            callback,
            data,
            seq: self.seq.fetch_add(1, Ordering::Relaxed),
        };
        let mut requests = self.requests();
        let op = match requests.iter_mut().find(|r| r.fd == fd) {
            Some(r) => {
                *r = request;
                ::libc::EPOLL_CTL_MOD
            }
            None => {
                requests.push(request);
                ::libc::EPOLL_CTL_ADD
            }
        };
        match self.ctl(op, fd, mask, fd as u64) {
            Ok(()) => 1,
            Err(_) => {
                requests.retain(|r| r.fd != fd);
                -1
            }
        }
    }

    /// `ALooper_removeFd` (only the registration numbered `seq`, if given): 1 if removed,
    /// 0 if the fd was not registered.
    pub(super) fn remove(&self, fd: RawFd, seq: Option<u64>) -> c_int {
        let mut requests = self.requests();
        let Some(i) = requests
            .iter()
            .position(|r| r.fd == fd && seq.is_none_or(|s| s == r.seq))
        else {
            return 0;
        };
        requests.swap_remove(i);
        // The fd may be closed already (EBADF): it left the epoll set with it.
        let _ = self.ctl(::libc::EPOLL_CTL_DEL, fd, 0, 0);
        1
    }

    pub(super) fn wake(&self) {
        let one = 1u64;
        // SAFETY: writes 8 bytes to our eventfd (EAGAIN only at the counter's maximum,
        // which is still readable).
        unsafe { ::libc::write(self.wake_fd.as_raw_fd(), (&raw const one).cast(), 8) };
    }

    /// `ALooper_pollOnce`.
    pub(super) fn poll_once(
        &self,
        timeout_ms: c_int,
        out_fd: *mut c_int,
        out_events: *mut c_int,
        out_data: *mut *mut c_void,
    ) -> c_int {
        let mut result = 0;
        loop {
            {
                let mut guard = self.responses.lock().unwrap_or_else(|e| e.into_inner());
                let (responses, next) = &mut *guard;
                while *next < responses.len() {
                    let r = &responses[*next];
                    *next += 1;
                    if r.request.ident >= 0 {
                        // SAFETY: each out pointer is null or writable (the API contract).
                        unsafe { set_out(out_fd, out_events, out_data, r) };
                        return r.request.ident;
                    }
                }
            }
            if result != 0 {
                // SAFETY: as above.
                unsafe {
                    for p in [out_fd, out_events] {
                        if !p.is_null() {
                            *p = 0;
                        }
                    }
                    if !out_data.is_null() {
                        *out_data = ptr::null_mut();
                    }
                }
                return result;
            }
            result = self.poll_inner(timeout_ms);
        }
    }

    fn poll_inner(&self, timeout_ms: c_int) -> c_int {
        let mut events = [::libc::epoll_event { events: 0, u64: 0 }; MAX_EVENTS];
        // SAFETY: epoll_wait into a local array of MAX_EVENTS entries.
        let n = unsafe {
            ::libc::epoll_wait(
                self.epoll.as_raw_fd(),
                events.as_mut_ptr(),
                MAX_EVENTS as c_int,
                timeout_ms,
            )
        };
        let mut result = POLL_WAKE;
        let mut fired = Vec::new();
        if n < 0 {
            if io::Error::last_os_error().raw_os_error() != Some(::libc::EINTR) {
                result = POLL_ERROR;
            }
        } else if n == 0 {
            result = POLL_TIMEOUT;
        } else {
            let requests = self.requests();
            for ev in &events[..n as usize] {
                let (token, mask) = (ev.u64, ev.events);
                if token == WAKE_TOKEN {
                    self.drain();
                    continue;
                }
                if let Some(r) = requests.iter().find(|r| r.fd as u64 == token) {
                    fired.push(Response {
                        events: looper_events(mask),
                        request: *r,
                    });
                }
            }
        }
        // Callbacks run without any lock held: they may add or remove fds.
        for r in fired.iter().filter(|r| r.request.ident == POLL_CALLBACK) {
            let req = r.request;
            let Some(cb) = req.callback else { continue };
            // SAFETY: the app's callback with the arguments it registered.
            if unsafe { cb(req.fd, r.events, req.data) } == 0 {
                self.remove(req.fd, Some(req.seq));
            }
            result = POLL_CALLBACK;
        }
        let mut guard = self.responses.lock().unwrap_or_else(|e| e.into_inner());
        fired.retain(|r| r.request.ident >= 0);
        *guard = (fired, 0);
        result
    }

    fn drain(&self) {
        let mut buf = 0u64;
        // SAFETY: reads 8 bytes from our nonblocking eventfd.
        unsafe { ::libc::read(self.wake_fd.as_raw_fd(), (&raw mut buf).cast(), 8) };
    }

    /// `ALooper_pollAll`: polls until something other than callbacks happens.
    pub(super) fn poll_all(
        &self,
        timeout_ms: c_int,
        out_fd: *mut c_int,
        out_events: *mut c_int,
        out_data: *mut *mut c_void,
    ) -> c_int {
        if timeout_ms <= 0 {
            loop {
                let r = self.poll_once(timeout_ms, out_fd, out_events, out_data);
                if r != POLL_CALLBACK {
                    return r;
                }
            }
        }
        let end = Instant::now() + Duration::from_millis(timeout_ms as u64);
        loop {
            let left = end.saturating_duration_since(Instant::now());
            let r = self.poll_once(
                left.as_nanos().div_ceil(1_000_000).min(c_int::MAX as u128) as c_int,
                out_fd,
                out_events,
                out_data,
            );
            if r != POLL_CALLBACK {
                return r;
            }
            if Instant::now() >= end {
                return POLL_TIMEOUT;
            }
        }
    }
}

/// # Safety
/// Each pointer is null or writable.
unsafe fn set_out(
    out_fd: *mut c_int,
    out_events: *mut c_int,
    out_data: *mut *mut c_void,
    r: &Response,
) {
    // SAFETY: per the contract.
    unsafe {
        if !out_fd.is_null() {
            *out_fd = r.request.fd;
        }
        if !out_events.is_null() {
            *out_events = r.events;
        }
        if !out_data.is_null() {
            *out_data = r.request.data;
        }
    }
}

fn looper_events(mask: u32) -> c_int {
    let mut e = 0;
    if mask & ::libc::EPOLLIN as u32 != 0 {
        e |= EVENT_INPUT;
    }
    if mask & ::libc::EPOLLOUT as u32 != 0 {
        e |= EVENT_OUTPUT;
    }
    if mask & ::libc::EPOLLERR as u32 != 0 {
        e |= EVENT_ERROR;
    }
    if mask & ::libc::EPOLLHUP as u32 != 0 {
        e |= EVENT_HANGUP;
    }
    e
}

/// # Safety
/// `fd` is a new descriptor (or -1 with errno set).
unsafe fn owned(fd: RawFd) -> io::Result<OwnedFd> {
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: per the contract.
    Ok(unsafe { OwnedFd::from_raw_fd(fd) })
}

/// The calling thread's looper, or null.
pub(super) fn current() -> *const Looper {
    CURRENT.with(|c| c.0.get())
}

/// Makes a looper for the calling thread (non-callback idents allowed or not), unless it
/// has one; returns it.
fn prepare_current(allow_non_callbacks: bool) -> *const Looper {
    CURRENT.with(|c| {
        if c.0.get().is_null() {
            match Looper::new(allow_non_callbacks) {
                Ok(l) => c.0.set(Box::into_raw(Box::new(l))),
                Err(e) => eprintln!("E/droiduin: ALooper_prepare: {e}"),
            }
        }
        c.0.get()
    })
}

/// The epoll fd of the calling thread's looper, if it has one, for a `MessageQueue` being
/// made on this thread to watch (running [`dispatch_current`] when it is readable). AOSP's
/// `NativeMessageQueue` takes the thread's native looper when there is one
/// (`Looper::getForThread`), so native code that prepared an `ALooper` before the thread
/// became a Java `Looper` thread (Lynx's message loops do) has its callbacks run between
/// that thread's Java messages.
pub(crate) fn current_epoll_fd() -> Option<RawFd> {
    let l = current();
    // SAFETY: the thread-local's live looper.
    (!l.is_null()).then(|| unsafe { (*l).epoll.as_raw_fd() })
}

/// The calling thread's looper, or, on a thread that runs a Java `Looper` and has none
/// yet, a new one (callbacks only, as a Java looper's native looper) watched by the
/// thread's `MessageQueue`; null on other threads.
pub(super) fn java_thread_looper() -> *const Looper {
    let l = current();
    if !l.is_null() {
        return l;
    }
    let (Some(vm), Some(p)) = (super::android::VM.get(), super::platform()) else {
        return ptr::null();
    };
    // A thread the JVM doesn't know runs no Java Looper.
    let Ok(mut env) = vm.get_env() else {
        return ptr::null();
    };
    let has_looper = env
        .call_static_method(
            "android/os/Looper",
            "myLooper",
            "()Landroid/os/Looper;",
            &[],
        )
        .and_then(|l| l.l())
        .map(|l| !l.is_null());
    match has_looper {
        Ok(true) => {}
        Ok(false) => return ptr::null(),
        Err(_) => {
            let _ = env.exception_clear();
            return ptr::null();
        }
    }
    let l = prepare_current(false);
    // SAFETY: the thread-local's live looper.
    if !l.is_null()
        && !(p.watch_looper_fd)(
            &mut env,
            unsafe { (*l).epoll.as_raw_fd() },
            dispatch_current,
        )
    {
        eprintln!("W/droiduin: ALooper: the thread's MessageQueue can't watch its looper");
    }
    l
}

/// Runs the calling thread's ready callbacks without waiting (the thread's `MessageQueue`
/// saw its epoll fd readable).
pub(crate) fn dispatch_current() {
    let l = current();
    if !l.is_null() {
        // SAFETY: the thread-local's live looper.
        unsafe { (*l).poll_all(0, ptr::null_mut(), ptr::null_mut(), ptr::null_mut()) };
    }
}

/// # Safety
/// `l` is a live looper.
pub(super) unsafe fn looper<'a>(l: *const c_void) -> &'a Looper {
    // SAFETY: per the contract.
    unsafe { &*(l as *const Looper) }
}

extern "C" fn for_thread() -> *const Looper {
    java_thread_looper()
}

extern "C" fn prepare(opts: c_int) -> *const Looper {
    let l = java_thread_looper();
    if !l.is_null() {
        return l;
    }
    prepare_current(opts & PREPARE_ALLOW_NON_CALLBACKS != 0)
}

/// # Safety
/// `l` is a live looper.
unsafe extern "C" fn acquire(l: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { looper(l) }.refs.fetch_add(1, Ordering::Relaxed);
}

/// # Safety
/// `l` is a live looper; the caller gives up one reference.
unsafe extern "C" fn release(l: *mut Looper) {
    // SAFETY: per the contract.
    if unsafe { &*l }.refs.fetch_sub(1, Ordering::AcqRel) == 1 {
        // SAFETY: the last reference; it came from Box::into_raw.
        drop(unsafe { Box::from_raw(l) });
    }
}

extern "C" fn poll_once(
    timeout: c_int,
    out_fd: *mut c_int,
    out_events: *mut c_int,
    out_data: *mut *mut c_void,
) -> c_int {
    let l = current();
    if l.is_null() {
        return POLL_ERROR;
    }
    // SAFETY: the thread's live looper.
    unsafe { &*l }.poll_once(timeout, out_fd, out_events, out_data)
}

extern "C" fn poll_all(
    timeout: c_int,
    out_fd: *mut c_int,
    out_events: *mut c_int,
    out_data: *mut *mut c_void,
) -> c_int {
    let l = current();
    if l.is_null() {
        return POLL_ERROR;
    }
    // SAFETY: the thread's live looper.
    unsafe { &*l }.poll_all(timeout, out_fd, out_events, out_data)
}

/// # Safety
/// `l` is a live looper.
unsafe extern "C" fn wake(l: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { looper(l) }.wake();
}

/// # Safety
/// `l` is a live looper.
unsafe extern "C" fn add_fd(
    l: *mut c_void,
    fd: c_int,
    ident: c_int,
    events: c_int,
    callback: Option<Callback>,
    data: *mut c_void,
) -> c_int {
    if l.is_null() {
        return -1;
    }
    // SAFETY: per the contract.
    unsafe { looper(l) }.add(fd, ident, events, callback, data)
}

/// # Safety
/// `l` is a live looper.
unsafe extern "C" fn remove_fd(l: *mut c_void, fd: c_int) -> c_int {
    if l.is_null() {
        return -1;
    }
    // SAFETY: per the contract.
    unsafe { looper(l) }.remove(fd, None)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn pipe() -> (OwnedFd, OwnedFd) {
        let mut fds = [0; 2];
        // SAFETY: pipe2 into a local array.
        assert_eq!(
            unsafe { ::libc::pipe2(fds.as_mut_ptr(), ::libc::O_CLOEXEC) },
            0
        );
        // SAFETY: two new fds.
        unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) }
    }

    fn poke(w: &OwnedFd) {
        // SAFETY: one byte to a pipe.
        assert_eq!(
            unsafe { ::libc::write(w.as_raw_fd(), b"x".as_ptr().cast(), 1) },
            1
        );
    }

    fn poll(l: &Looper, timeout: c_int) -> (c_int, c_int, usize) {
        let (mut fd, mut events, mut data) = (0, 0, ptr::null_mut());
        let r = l.poll_once(timeout, &mut fd, &mut events, &mut data);
        (r, fd, data as usize)
    }

    #[test]
    fn idents_wake_and_timeout() {
        let l = Looper::new(true).unwrap();
        assert_eq!(poll(&l, 0).0, POLL_TIMEOUT);
        let (r, w) = pipe();
        assert_eq!(
            l.add(r.as_raw_fd(), 7, EVENT_INPUT, None, 0x55 as *mut c_void),
            1
        );
        poke(&w);
        assert_eq!(poll(&l, 100), (7, r.as_raw_fd(), 0x55));
        l.wake();
        // The fd is still readable (level-triggered); the wake is drained with it.
        assert_eq!(poll(&l, 100).0, 7);
        assert_eq!(l.remove(r.as_raw_fd(), None), 1);
        assert_eq!(l.remove(r.as_raw_fd(), None), 0);
        l.wake();
        assert_eq!(poll(&l, 100).0, POLL_WAKE);
        // Without ALOOPER_PREPARE_ALLOW_NON_CALLBACKS, an ident needs a callback.
        assert_eq!(
            Looper::new(false)
                .unwrap()
                .add(r.as_raw_fd(), 1, EVENT_INPUT, None, ptr::null_mut()),
            -1
        );
    }

    #[test]
    fn callbacks_run_and_unregister_on_zero() {
        unsafe extern "C" fn cb(fd: c_int, events: c_int, data: *mut c_void) -> c_int {
            let mut b = [0u8; 8];
            // SAFETY: drains the test pipe.
            unsafe { ::libc::read(fd, b.as_mut_ptr().cast(), 8) };
            // SAFETY: data is the test's counter.
            let n = unsafe { &*(data as *const AtomicUsize) };
            assert_eq!(events, EVENT_INPUT);
            // Keep the fd the first time, drop it the second.
            (n.fetch_add(1, Ordering::Relaxed) == 0) as c_int
        }
        let l = Looper::new(false).unwrap();
        let (r, w) = pipe();
        let n = AtomicUsize::new(0);
        let data = (&raw const n).cast_mut().cast();
        assert_eq!(l.add(r.as_raw_fd(), 0, EVENT_INPUT, Some(cb), data), 1);
        poke(&w);
        assert_eq!(poll(&l, 100).0, POLL_CALLBACK);
        poke(&w);
        let all = l.poll_all(100, ptr::null_mut(), ptr::null_mut(), ptr::null_mut());
        assert_eq!((all, n.load(Ordering::Relaxed)), (POLL_TIMEOUT, 2));
        assert_eq!(l.remove(r.as_raw_fd(), None), 0);
    }
}
