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
//!
//! The calls that end the process (`exit`, `_exit`, `_Exit`, `quick_exit`, `abort`) log the
//! call and where it was made (the library and offset of its return address) before they do
//! what the C library's do: a plain exit status otherwise says nothing of who ended it
//! (`jvm::report_ended_by`).
//!
//! Spec references: Itanium C++ ABI 3.3.6 (`__cxa_atexit`, `__cxa_finalize`); bionic
//! `libc/bionic/atexit.cpp`, `libc/arch-common/bionic/__dso_handle.h` @ android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    fmt::Write as _,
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
        b"exit" => exit as *const () as usize,
        b"_exit" | b"_Exit" => exit_now as *const () as usize,
        b"quick_exit" => quick_exit as *const () as usize,
        b"abort" => abort as *const () as usize,
        _ => return None,
    })
}

/// A function taking an `int` that jumps to `$to(that int, its return address)`: the
/// address its caller called it from, which Rust cannot read.
macro_rules! with_caller {
    ($name:ident => $to:path) => {
        #[unsafe(naked)]
        unsafe extern "C" fn $name(_: c_int) {
            // At entry, the return address is on the stack's top (x86-64) or in the link
            // register (AArch64); the second argument's register takes it.
            #[cfg(target_arch = "x86_64")]
            std::arch::naked_asm!("mov rsi, [rsp]", "jmp {to}", to = sym $to);
            #[cfg(target_arch = "aarch64")]
            std::arch::naked_asm!("mov x1, x30", "b {to}", to = sym $to);
        }
    };
}

with_caller!(exit => exit_from);
with_caller!(exit_now => exit_now_from);
with_caller!(quick_exit => quick_exit_from);
with_caller!(abort => abort_from);

unsafe extern "C" fn exit_from(status: c_int, caller: usize) -> ! {
    report(&format!("exit({status})"), status, caller);
    // SAFETY: the C library's exit, as the app called it.
    unsafe { libc::exit(status) }
}

unsafe extern "C" fn exit_now_from(status: c_int, caller: usize) -> ! {
    report(&format!("_exit({status})"), status, caller);
    // SAFETY: as the app called it.
    unsafe { libc::_exit(status) }
}

unsafe extern "C" fn quick_exit_from(status: c_int, caller: usize) -> ! {
    unsafe extern "C" {
        fn quick_exit(status: c_int) -> !;
    }
    report(&format!("quick_exit({status})"), status, caller);
    // SAFETY: the C library's quick_exit, as the app called it.
    unsafe { quick_exit(status) }
}

/// `abort` takes no argument: its `int` is whatever the register held.
unsafe extern "C" fn abort_from(_: c_int, caller: usize) -> ! {
    report("abort()", 128 + libc::SIGABRT, caller);
    // SAFETY: as the app called it.
    unsafe { libc::abort() }
}

/// Logs `call`, ending the process with `status`, made from the code before return address
/// `caller` ([`place`]).
fn report(call: &str, status: c_int, caller: usize) {
    crate::jvm::report_ended_by(status, call, &place(caller));
}

/// Where the code before return address `caller` is: `libfoo.so+0x1234 foo+0x12`, with the
/// nearest exported symbol when there is one (`dladdr`, which names the app's libraries and
/// the host's alike without waiting), else the bare address.
fn place(caller: usize) -> String {
    // The call itself: a call that does not return may be its function's last instruction.
    let pc = caller.wrapping_sub(1);
    // SAFETY: zeroed is a valid Dl_info; dladdr only writes it.
    let mut info: libc::Dl_info = unsafe { std::mem::zeroed() };
    // SAFETY: dladdr of an address, into a live Dl_info.
    let found = unsafe { libc::dladdr(pc as *const c_void, &mut info) } != 0;
    if !found || info.dli_fname.is_null() {
        return format!("{pc:#x}");
    }
    // SAFETY: dladdr gives NUL-terminated names, or null.
    let path = unsafe { std::ffi::CStr::from_ptr(info.dli_fname) }.to_string_lossy();
    let lib = path.rsplit('/').next().unwrap_or(&path);
    let mut place = format!("{lib}+{:#x}", pc - info.dli_fbase as usize);
    if !info.dli_sname.is_null() && !info.dli_saddr.is_null() {
        // SAFETY: as above.
        let sym = unsafe { std::ffi::CStr::from_ptr(info.dli_sname) }.to_string_lossy();
        let _ = write!(place, " {sym}+{:#x}", pc - info.dli_saddr as usize);
    }
    place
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

    static CALLED_FROM: AtomicUsize = AtomicUsize::new(0);

    extern "C" fn probe_to(status: c_int, caller: usize) {
        CALLED_FROM.store(caller + status as usize, Ordering::SeqCst);
    }

    with_caller!(probe => probe_to);

    #[test]
    #[inline(never)]
    fn exits_know_their_caller() {
        let here = exits_know_their_caller as *const () as usize;
        // SAFETY: the probe takes an int and returns to its caller.
        unsafe { probe(0) };
        let caller = CALLED_FROM.load(Ordering::SeqCst);
        assert!(
            caller > here && caller - here < 4096,
            "{caller:#x} {here:#x}"
        );
        // The test binary, by name; the offset of the call within it.
        let exe = std::env::current_exe().unwrap();
        let name = exe.file_name().unwrap().to_str().unwrap();
        let place = place(caller);
        assert!(place.starts_with(&format!("{name}+0x")), "{place}");
        assert_eq!(super::place(0), "0xffffffffffffffff");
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
