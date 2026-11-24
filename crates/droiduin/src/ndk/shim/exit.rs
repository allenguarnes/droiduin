//! Exit handlers of NDK libraries: `__cxa_atexit` (C++ static destructors), `atexit` and
//! `__cxa_finalize`. Android runs them in `exit()` on the thread that called it, which for
//! `System.exit` is an attached Java thread. glibc's list would run them in HotSpot's
//! `exit()` on the VM thread instead: a thread JNI can't attach, so destructors that reach
//! for JNI (`GetEnv`, then `AttachCurrentThread`, ignoring the error) fault, and the process
//! ends with SIGSEGV. So the libraries' handlers go to our own list, which
//! [`run_all`] runs from a JVM shutdown hook (`NativeLoader`) on an attached Java thread,
//! last registered first. A process ended without its shutdown hooks (`Runtime.halt`, as
//! the uncaught-exception handler does in place of Android's `killProcess`) skips them.
//!
//! Spec references: Itanium C++ ABI 3.3.6 (`__cxa_atexit`, `__cxa_finalize`); bionic
//! `libc/bionic/atexit.cpp`, `libc/arch-common/bionic/__dso_handle.h` @ android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    sync::Mutex,
};

type Handler = unsafe extern "C" fn(*mut c_void);

/// Registered handlers: function, argument, the registering library's `__dso_handle`.
static HANDLERS: Mutex<Vec<(Handler, usize, usize)>> = Mutex::new(Vec::new());

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__cxa_atexit" => cxa_atexit as *const () as usize,
        b"atexit" => atexit as *const () as usize,
        b"__cxa_finalize" => cxa_finalize as *const () as usize,
        _ => return None,
    })
}

unsafe extern "C" fn cxa_atexit(f: Option<Handler>, arg: *mut c_void, dso: *mut c_void) -> c_int {
    let Some(f) = f else { return -1 };
    HANDLERS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .push((f, arg as usize, dso as usize));
    0
}

/// Bionic's `atexit` is `__cxa_atexit(f, NULL, &__dso_handle)`; the extra argument is
/// ignored by a function taking none.
unsafe extern "C" fn atexit(f: Option<Handler>) -> c_int {
    // SAFETY: as bionic does.
    unsafe { cxa_atexit(f, std::ptr::null_mut(), std::ptr::null_mut()) }
}

/// Runs the handlers of the library whose `__dso_handle` is `dso`, or all for null.
unsafe extern "C" fn cxa_finalize(dso: *mut c_void) {
    run(dso as usize);
}

/// Runs every library's handlers, last registered first.
pub(crate) fn run_all() {
    run(0);
}

fn run(dso: usize) {
    loop {
        // Taken one at a time without the lock held: a handler may register another.
        let next = {
            let mut h = HANDLERS.lock().unwrap_or_else(|e| e.into_inner());
            h.iter()
                .rposition(|&(_, _, d)| dso == 0 || d == dso)
                .map(|i| h.remove(i))
        };
        let Some((f, arg, _)) = next else { return };
        // SAFETY: a handler and argument a library registered.
        unsafe { f(arg as *mut c_void) };
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    static ORDER: AtomicUsize = AtomicUsize::new(0);

    unsafe extern "C" fn record(arg: *mut c_void) {
        // Appends the argument's digit: 2 then 3 registered gives 32.
        let _ = ORDER.try_update(Ordering::SeqCst, Ordering::SeqCst, |o| {
            Some(o * 10 + arg as usize)
        });
    }

    #[test]
    fn handlers_run_last_first_and_by_library() {
        // SAFETY: test handlers with plain integer arguments.
        unsafe {
            cxa_atexit(Some(record), 2 as *mut c_void, 0x10 as *mut c_void);
            cxa_atexit(Some(record), 3 as *mut c_void, 0x10 as *mut c_void);
            cxa_atexit(Some(record), 4 as *mut c_void, 0x20 as *mut c_void);
            cxa_finalize(0x20 as *mut c_void);
        }
        assert_eq!(ORDER.load(Ordering::SeqCst), 4);
        run_all();
        assert_eq!(ORDER.load(Ordering::SeqCst), 432);
    }
}
