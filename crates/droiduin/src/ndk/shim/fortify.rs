//! Bionic's fortify checks (`_FORTIFY_SOURCE`): `__*_chk` functions the compiler calls
//! with the destination's known size; each aborts as bionic does when the call would
//! overflow, else does the plain call. glibc has its own `__*_chk` set with different
//! names and signatures, so none forwards. (`__fwrite_chk` is in [`super::stdio`], with
//! the other `FILE*` calls.)
//!
//! Spec reference: bionic `libc/include/bits/fortify/*.h`, `libc/bionic/fortify.cpp`
//! @ android-15.0.0_r36.

use std::ffi::{c_char, c_int, c_void};

use ::libc::{fd_set, mode_t, size_t, ssize_t};

use super::bionic::fatal;

/// The translated function for `name`, if it is a bionic fortify check.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__strlen_chk" => strlen_chk as *const () as usize,
        b"__strncpy_chk2" => strncpy_chk2 as *const () as usize,
        b"__strchr_chk" => strchr_chk as *const () as usize,
        b"__strrchr_chk" => strrchr_chk as *const () as usize,
        b"__memchr_chk" => memchr_chk as *const () as usize,
        b"__write_chk" => write_chk as *const () as usize,
        b"__umask_chk" => umask_chk as *const () as usize,
        b"__FD_SET_chk" => fd_set_chk as *const () as usize,
        b"__FD_CLR_chk" => fd_clr_chk as *const () as usize,
        b"__FD_ISSET_chk" => fd_isset_chk as *const () as usize,
        _ => return None,
    })
}

/// # Safety
/// `s` is readable for `max` bytes or up to its NUL.
unsafe extern "C" fn strlen_chk(s: *const c_char, max: size_t) -> size_t {
    // SAFETY: strnlen reads at most `max` bytes.
    let n = unsafe { ::libc::strnlen(s, max) };
    if n >= max {
        fatal("strlen: prevented read past end of buffer");
    }
    n
}

/// # Safety
/// The fortify contract: `dst` holds `dst_len` bytes, `src` `src_len`.
unsafe extern "C" fn strncpy_chk2(
    dst: *mut c_char,
    src: *const c_char,
    n: size_t,
    dst_len: size_t,
    src_len: size_t,
) -> *mut c_char {
    if n > dst_len {
        fatal("strncpy: prevented write past end of buffer");
    }
    // SAFETY: strnlen reads at most `n` bytes of `src`.
    let len = unsafe { ::libc::strnlen(src, n) };
    if len >= src_len && len < n {
        fatal("strncpy: prevented read past end of buffer");
    }
    // SAFETY: n <= dst_len, so the write stays in `dst`.
    unsafe { ::libc::strncpy(dst, src, n) }
}

/// # Safety
/// `s` is NUL-terminated within `len` bytes.
unsafe extern "C" fn strchr_chk(s: *const c_char, c: c_int, len: size_t) -> *mut c_char {
    // SAFETY: per the contract; the check below catches a missing NUL.
    let n = unsafe { ::libc::strnlen(s, len) };
    if n >= len {
        fatal("strchr: prevented read past end of buffer");
    }
    // SAFETY: `s` is NUL-terminated within bounds.
    unsafe { ::libc::strchr(s, c) }
}

/// # Safety
/// As [`strchr_chk`].
unsafe extern "C" fn strrchr_chk(s: *const c_char, c: c_int, len: size_t) -> *mut c_char {
    // SAFETY: per the contract.
    let n = unsafe { ::libc::strnlen(s, len) };
    if n >= len {
        fatal("strrchr: prevented read past end of buffer");
    }
    // SAFETY: `s` is NUL-terminated within bounds.
    unsafe { ::libc::strrchr(s, c) }
}

/// # Safety
/// `s` is readable for `buf_len` bytes.
unsafe extern "C" fn memchr_chk(
    s: *const c_void,
    c: c_int,
    n: size_t,
    buf_len: size_t,
) -> *mut c_void {
    if n > buf_len {
        fatal("memchr: prevented read past end of buffer");
    }
    // SAFETY: n <= buf_len.
    unsafe { ::libc::memchr(s, c, n) }
}

/// # Safety
/// `buf` is readable for `buf_size` bytes.
unsafe extern "C" fn write_chk(
    fd: c_int,
    buf: *const c_void,
    count: size_t,
    buf_size: size_t,
) -> ssize_t {
    if count > buf_size {
        fatal("write: prevented read past end of buffer");
    }
    // SAFETY: count <= buf_size.
    unsafe { ::libc::write(fd, buf, count) }
}

extern "C" fn umask_chk(mode: mode_t) -> mode_t {
    if mode & !0o777 != 0 {
        fatal("umask: called with invalid mask");
    }
    // SAFETY: umask(2) takes no pointers.
    unsafe { ::libc::umask(mode) }
}

/// Checks an `FD_*` call: `fd` fits a `fd_set` and `set` (of `set_size` bytes) is one.
fn check_fd(what: &str, fd: c_int, set_size: size_t) {
    if !(0..::libc::FD_SETSIZE as c_int).contains(&fd) {
        fatal(&format!("{what}: file descriptor {fd} >= FD_SETSIZE"));
    }
    if set_size < size_of::<fd_set>() {
        fatal(&format!("{what}: set is too small"));
    }
}

/// # Safety
/// `set` points at `set_size` writable bytes.
unsafe extern "C" fn fd_set_chk(fd: c_int, set: *mut fd_set, set_size: size_t) {
    check_fd("FD_SET", fd, set_size);
    // SAFETY: checked above.
    unsafe { ::libc::FD_SET(fd, set) }
}

/// # Safety
/// As [`fd_set_chk`].
unsafe extern "C" fn fd_clr_chk(fd: c_int, set: *mut fd_set, set_size: size_t) {
    check_fd("FD_CLR", fd, set_size);
    // SAFETY: checked above.
    unsafe { ::libc::FD_CLR(fd, set) }
}

/// # Safety
/// `set` points at `set_size` readable bytes.
unsafe extern "C" fn fd_isset_chk(fd: c_int, set: *const fd_set, set_size: size_t) -> c_int {
    check_fd("FD_ISSET", fd, set_size);
    // SAFETY: checked above.
    unsafe { ::libc::FD_ISSET(fd, set) as c_int }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fd_set_checks_pass_valid_calls_through() {
        // SAFETY: an all-zero fd_set is empty.
        let mut set: fd_set = unsafe { std::mem::zeroed() };
        let size = size_of::<fd_set>();
        // SAFETY: `set` is a whole fd_set.
        unsafe {
            fd_set_chk(5, &mut set, size);
            assert_eq!(fd_isset_chk(5, &set, size), 1);
            fd_clr_chk(5, &mut set, size);
            assert_eq!(fd_isset_chk(5, &set, size), 0);
        }
    }
}
