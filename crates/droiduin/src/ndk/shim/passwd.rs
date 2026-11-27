//! The user and group database (`getpwuid`, `getpwnam`, `getgrgid`, `getgrnam`) with
//! bionic's per-thread results: bionic keeps each thread's last entry in its own TLS
//! (`passwd_state_t`, `group_state_t`), where glibc's functions share one static buffer.
//! Apps rely on that and call them from several threads at once (Material Files looks up
//! file owners and groups on a thread pool); over glibc's shared buffer a thread read an
//! entry another thread was rewriting: a member list longer than counted, or a crash in
//! libc. The lookups go to glibc's reentrant `_r` functions (the host's database), each
//! thread's result kept until its next call. A missing entry returns null with `errno` set
//! to `ENOENT`, as bionic's. `struct passwd` and `struct group` have the same layout on
//! LP64 bionic and glibc.
//!
//! Spec reference: bionic `libc/bionic/grp_pwd.cpp`, `libc/private/bionic_tls.h`
//! @ android-15.0.0_r36.

use std::{
    cell::UnsafeCell,
    ffi::{c_char, c_int},
};

use ::libc::{gid_t, group, passwd, uid_t};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"getpwuid" => getpwuid as *const () as usize,
        b"getpwnam" => getpwnam as *const () as usize,
        b"getgrgid" => getgrgid as *const () as usize,
        b"getgrnam" => getgrnam as *const () as usize,
        _ => return None,
    })
}

/// A thread's last entry and the strings it points into.
struct Slot<T> {
    entry: T,
    buf: Vec<u8>,
}

impl<T> Slot<T> {
    fn new() -> UnsafeCell<Self> {
        // SAFETY: both structs are plain pointers and integers, for which zero is valid.
        UnsafeCell::new(Self {
            entry: unsafe { std::mem::zeroed() },
            buf: Vec::new(),
        })
    }
}

thread_local! {
    static PASSWD: UnsafeCell<Slot<passwd>> = Slot::new();
    static GROUP: UnsafeCell<Slot<group>> = Slot::new();
}

/// The first buffer size, and the largest one tried before giving up with `ERANGE`.
const BUF_START: usize = 1024;
const BUF_MAX: usize = 1 << 20;

/// A glibc `_r` lookup: `(entry, buffer, size, result)` to an error number.
type Lookup<'a, T> = dyn Fn(*mut T, *mut c_char, usize, *mut *mut T) -> c_int + 'a;

/// Runs the `_r` lookup `call` into `slot`, growing the buffer while it is too small: the
/// entry, or null with `errno` set.
fn fill<T>(slot: &mut Slot<T>, call: &Lookup<'_, T>) -> *mut T {
    if slot.buf.is_empty() {
        slot.buf.resize(BUF_START, 0);
    }
    loop {
        let mut result = std::ptr::null_mut();
        let r = call(
            &mut slot.entry,
            slot.buf.as_mut_ptr().cast(),
            slot.buf.len(),
            &mut result,
        );
        if r == ::libc::ERANGE && slot.buf.len() < BUF_MAX {
            let n = slot.buf.len() * 2;
            slot.buf.resize(n, 0);
            continue;
        }
        if result.is_null() {
            // SAFETY: the calling thread's errno.
            unsafe { *::libc::__errno_location() = if r == 0 { ::libc::ENOENT } else { r } };
        }
        return result;
    }
}

fn with_passwd(call: &Lookup<'_, passwd>) -> *mut passwd {
    // SAFETY: the thread's own slot; nothing else borrows it during the call.
    PASSWD.with(|s| fill(unsafe { &mut *s.get() }, call))
}

fn with_group(call: &Lookup<'_, group>) -> *mut group {
    // SAFETY: as in `with_passwd`.
    GROUP.with(|s| fill(unsafe { &mut *s.get() }, call))
}

extern "C" fn getpwuid(uid: uid_t) -> *mut passwd {
    // SAFETY: the buffers are the slot's, with their sizes.
    with_passwd(&|e, b, n, r| unsafe { ::libc::getpwuid_r(uid, e, b, n, r) })
}

/// # Safety
/// `name` is a NUL-terminated string.
unsafe extern "C" fn getpwnam(name: *const c_char) -> *mut passwd {
    // SAFETY: per the contract; the buffers are the slot's, with their sizes.
    with_passwd(&|e, b, n, r| unsafe { ::libc::getpwnam_r(name, e, b, n, r) })
}

extern "C" fn getgrgid(gid: gid_t) -> *mut group {
    // SAFETY: the buffers are the slot's, with their sizes.
    with_group(&|e, b, n, r| unsafe { ::libc::getgrgid_r(gid, e, b, n, r) })
}

/// # Safety
/// `name` is a NUL-terminated string.
unsafe extern "C" fn getgrnam(name: *const c_char) -> *mut group {
    // SAFETY: per the contract; the buffers are the slot's, with their sizes.
    with_group(&|e, b, n, r| unsafe { ::libc::getgrnam_r(name, e, b, n, r) })
}

#[cfg(test)]
mod tests {
    use std::ffi::CStr;

    use super::*;

    #[test]
    fn results_are_per_thread() {
        let here = getgrgid(0);
        assert!(!here.is_null());
        let there = std::thread::spawn(|| getgrgid(0) as usize).join().unwrap();
        assert_ne!(here as usize, there);
        // SAFETY: this thread's entry stays valid until its next lookup.
        let name = unsafe { CStr::from_ptr((*here).gr_name) };
        assert_eq!(name.to_bytes(), b"root");
        // SAFETY: a NUL-terminated name.
        let pw = unsafe { getpwnam(c"root".as_ptr()) };
        assert!(!pw.is_null());
        // SAFETY: the entry just returned.
        assert_eq!(unsafe { (*pw).pw_uid }, 0);
        assert_eq!(getpwuid(0), pw);
    }

    #[test]
    fn missing_entries_set_enoent() {
        // SAFETY: the thread's errno.
        unsafe { *::libc::__errno_location() = 0 };
        assert!(getgrgid(0xfff0_0000).is_null());
        // SAFETY: as above.
        assert_eq!(unsafe { *::libc::__errno_location() }, ::libc::ENOENT);
        // SAFETY: a NUL-terminated name.
        assert!(unsafe { getgrnam(c"droiduin-no-such-group".as_ptr()) }.is_null());
    }
}
