//! Unnamed POSIX semaphores in bionic's 16-byte `sem_t` (glibc's is 32, so its `sem_init`
//! would write past the app's object): a futex word holding the count, a waiter count so
//! `sem_post` makes the wake syscall only when someone sleeps, and the process-shared
//! flag. Named semaphores fail with `ENOSYS`, as on Android.
//!
//! Spec references: POSIX `semaphore.h`; bionic `libc/include/semaphore.h`,
//! `libc/bionic/semaphore.cpp` (`SEM_VALUE_MAX`, `ENOSYS` for `sem_open`) @
//! android-15.0.0_r36; futex(2).

use std::{
    ffi::{c_int, c_long, c_void},
    sync::atomic::{AtomicU32, Ordering},
};

use ::libc::timespec;

/// Bionic's `sem_t`: `{unsigned count; int reserved[3]}`; we use three of its words.
#[repr(C)]
struct Sem {
    count: AtomicU32,
    waiters: AtomicU32,
    shared: u32,
    _reserved: u32,
}

/// Bionic's `SEM_VALUE_MAX`.
const VALUE_MAX: u32 = 0x3fff_ffff;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"sem_init" => sem_init as *const () as usize,
        b"sem_destroy" => sem_destroy as *const () as usize,
        b"sem_post" => sem_post as *const () as usize,
        b"sem_wait" => sem_wait as *const () as usize,
        b"sem_trywait" => sem_trywait as *const () as usize,
        b"sem_timedwait" => sem_timedwait as *const () as usize,
        b"sem_clockwait" => sem_clockwait as *const () as usize,
        b"sem_timedwait_monotonic_np" => sem_timedwait_monotonic as *const () as usize,
        b"sem_getvalue" => sem_getvalue as *const () as usize,
        b"sem_open" => sem_open as *const () as usize,
        b"sem_close" | b"sem_unlink" => sem_enosys as *const () as usize,
        _ => return None,
    })
}

fn fail(e: c_int) -> c_int {
    // SAFETY: the calling thread's errno.
    unsafe { *::libc::__errno_location() = e };
    -1
}

/// # Safety
/// `sem` points to a bionic `sem_t`.
unsafe fn sem<'a>(sem: *mut c_void) -> &'a Sem {
    // SAFETY: per the contract; `Sem` is 16 bytes of atomics and plain words.
    unsafe { &*(sem as *const Sem) }
}

/// # Safety
/// `s` points to a bionic `sem_t`.
unsafe extern "C" fn sem_init(s: *mut c_void, shared: c_int, value: u32) -> c_int {
    if value > VALUE_MAX {
        return fail(::libc::EINVAL);
    }
    // SAFETY: per the contract; nothing else uses an uninitialized semaphore.
    unsafe {
        s.cast::<Sem>().write(Sem {
            count: AtomicU32::new(value),
            waiters: AtomicU32::new(0),
            shared: (shared != 0) as u32,
            _reserved: 0,
        })
    };
    0
}

extern "C" fn sem_destroy(_s: *mut c_void) -> c_int {
    0
}

/// The futex operation flags for `s`.
fn private(s: &Sem) -> c_int {
    if s.shared != 0 {
        0
    } else {
        ::libc::FUTEX_PRIVATE_FLAG
    }
}

/// # Safety
/// `s` is an initialized semaphore.
unsafe extern "C" fn sem_post(s: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    let s = unsafe { sem(s) };
    let mut v = s.count.load(Ordering::Relaxed);
    loop {
        if v >= VALUE_MAX {
            return fail(::libc::EOVERFLOW);
        }
        match s
            .count
            .compare_exchange_weak(v, v + 1, Ordering::SeqCst, Ordering::Relaxed)
        {
            Ok(_) => break,
            Err(now) => v = now,
        }
    }
    if s.waiters.load(Ordering::SeqCst) > 0 {
        // SAFETY: FUTEX_WAKE on the count word.
        unsafe {
            ::libc::syscall(
                ::libc::SYS_futex,
                &s.count,
                ::libc::FUTEX_WAKE | private(s),
                1,
            )
        };
    }
    0
}

/// Takes one unit if the count is positive.
fn try_take(s: &Sem) -> bool {
    let mut v = s.count.load(Ordering::Relaxed);
    while v > 0 {
        match s
            .count
            .compare_exchange_weak(v, v - 1, Ordering::Acquire, Ordering::Relaxed)
        {
            Ok(_) => return true,
            Err(now) => v = now,
        }
    }
    false
}

/// Waits until a unit is taken or the absolute `deadline` on `clock` passes (none: forever).
fn wait(s: &Sem, deadline: Option<(&timespec, c_int)>) -> c_int {
    if let Some((ts, _)) = deadline
        && !(0..1_000_000_000).contains(&ts.tv_nsec)
    {
        return fail(::libc::EINVAL);
    }
    loop {
        if try_take(s) {
            return 0;
        }
        let (op, ts, mask) = match deadline {
            // FUTEX_WAIT_BITSET takes an absolute time; FUTEX_CLOCK_REALTIME picks the clock.
            Some((ts, clock)) => (
                ::libc::FUTEX_WAIT_BITSET
                    | if clock == ::libc::CLOCK_REALTIME {
                        ::libc::FUTEX_CLOCK_REALTIME
                    } else {
                        0
                    },
                std::ptr::from_ref(ts),
                !0u32,
            ),
            None => (::libc::FUTEX_WAIT, std::ptr::null(), 0),
        };
        s.waiters.fetch_add(1, Ordering::SeqCst);
        // SAFETY: FUTEX_WAIT(_BITSET) on the count word while it is 0.
        let r: c_long = unsafe {
            ::libc::syscall(
                ::libc::SYS_futex,
                &s.count,
                op | private(s),
                0u32,
                ts,
                std::ptr::null::<u32>(),
                mask,
            )
        };
        s.waiters.fetch_sub(1, Ordering::SeqCst);
        if r == -1 {
            // SAFETY: the calling thread's errno.
            let e = unsafe { *::libc::__errno_location() };
            if e == ::libc::EINTR || e == ::libc::ETIMEDOUT {
                return fail(e);
            }
        }
    }
}

/// # Safety
/// `s` is an initialized semaphore.
unsafe extern "C" fn sem_wait(s: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    wait(unsafe { sem(s) }, None)
}

/// # Safety
/// `s` is an initialized semaphore.
unsafe extern "C" fn sem_trywait(s: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    if try_take(unsafe { sem(s) }) {
        0
    } else {
        fail(::libc::EAGAIN)
    }
}

/// # Safety
/// `s` is an initialized semaphore; `ts` an absolute `CLOCK_REALTIME` time.
unsafe extern "C" fn sem_timedwait(s: *mut c_void, ts: *const timespec) -> c_int {
    // SAFETY: per the contract.
    unsafe { sem_clockwait(s, ::libc::CLOCK_REALTIME, ts) }
}

/// # Safety
/// `s` is an initialized semaphore; `ts` an absolute `CLOCK_MONOTONIC` time.
unsafe extern "C" fn sem_timedwait_monotonic(s: *mut c_void, ts: *const timespec) -> c_int {
    // SAFETY: per the contract.
    unsafe { sem_clockwait(s, ::libc::CLOCK_MONOTONIC, ts) }
}

/// # Safety
/// `s` is an initialized semaphore; `ts` an absolute time on `clock`.
unsafe extern "C" fn sem_clockwait(s: *mut c_void, clock: c_int, ts: *const timespec) -> c_int {
    if clock != ::libc::CLOCK_REALTIME && clock != ::libc::CLOCK_MONOTONIC {
        return fail(::libc::EINVAL);
    }
    // SAFETY: per the contract.
    match unsafe { ts.as_ref() } {
        Some(ts) => wait(unsafe { sem(s) }, Some((ts, clock))),
        None => fail(::libc::EINVAL),
    }
}

/// # Safety
/// `s` is an initialized semaphore, `out` writable.
unsafe extern "C" fn sem_getvalue(s: *mut c_void, out: *mut c_int) -> c_int {
    // SAFETY: per the contract.
    unsafe { *out = sem(s).count.load(Ordering::Relaxed) as c_int };
    0
}

extern "C" fn sem_open(_name: *const i8, _flags: c_int) -> *mut c_void {
    fail(::libc::ENOSYS);
    std::ptr::null_mut() // SEM_FAILED
}

extern "C" fn sem_enosys(_arg: *mut c_void) -> c_int {
    fail(::libc::ENOSYS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn posts_wake_waiters_and_timeouts_expire() {
        let s = Box::leak(Box::new([0u64; 2])).as_mut_ptr() as usize;
        let p = || s as *mut c_void;
        // SAFETY: a 16-byte semaphore that lives forever.
        unsafe {
            assert_eq!(sem_init(p(), 0, 1), 0);
            assert_eq!(sem_trywait(p()), 0);
            assert_eq!(sem_trywait(p()), -1);
            let waiter = std::thread::spawn(move || sem_wait(s as *mut c_void));
            std::thread::sleep(std::time::Duration::from_millis(20));
            assert_eq!(sem_post(p()), 0);
            assert_eq!(waiter.join().unwrap(), 0);
            let mut now: timespec = std::mem::zeroed();
            ::libc::clock_gettime(::libc::CLOCK_MONOTONIC, &mut now);
            now.tv_nsec += 10_000_000;
            if now.tv_nsec >= 1_000_000_000 {
                now.tv_sec += 1;
                now.tv_nsec -= 1_000_000_000;
            }
            assert_eq!(sem_timedwait_monotonic(p(), &now), -1);
            assert_eq!(*::libc::__errno_location(), ::libc::ETIMEDOUT);
            let mut v = -1;
            sem_getvalue(p(), &mut v);
            assert_eq!(v, 0);
        }
    }
}
