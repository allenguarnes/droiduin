//! Bionic's fortify checks (`_FORTIFY_SOURCE`): `__*_chk` functions the compiler calls
//! with the destination's known size; each aborts as bionic does when the call would
//! overflow, else does the plain call. glibc has its own `__*_chk` set with different
//! names and signatures, so none forwards. (`__fwrite_chk` is in [`super::stdio`], with
//! the other `FILE*` calls.) The checks glibc also has, with bionic's signature and abort
//! on overflow (`__memcpy_chk`, `__read_chk`, `__pread_chk`, `__readlink_chk`,
//! `__strcpy_chk`, `__strlcat_chk`, `__vsnprintf_chk`, ...), forward to glibc's.
//!
//! Spec reference: bionic `libc/include/bits/fortify/*.h`, `libc/bionic/fortify.cpp`
//! @ android-15.0.0_r36.

use std::ffi::{c_char, c_int, c_void};

use ::libc::{fd_set, mode_t, off_t, size_t, ssize_t};

use super::bionic::fatal;

/// The translated function for `name`, if it is a bionic fortify check.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__strlen_chk" => strlen_chk as *const () as usize,
        b"__strncpy_chk2" => strncpy_chk2 as *const () as usize,
        b"__strchr_chk" => strchr_chk as *const () as usize,
        b"__strrchr_chk" => strrchr_chk as *const () as usize,
        b"__stpncpy_chk2" => stpncpy_chk2 as *const () as usize,
        b"__memchr_chk" => memchr_chk as *const () as usize,
        b"__memrchr_chk" => memrchr_chk as *const () as usize,
        b"__sendto_chk" => sendto_chk as *const () as usize,
        // `sigset64_t` is `sigset_t` on LP64; glibc's `ppoll` passes the kernel 8 bytes.
        b"__ppoll64_chk" => super::glibc("__ppoll_chk"),
        b"__write_chk" => write_chk as *const () as usize,
        b"__pwrite_chk" | b"__pwrite64_chk" => pwrite_chk as *const () as usize,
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

/// Bionic's `__str{,p}ncpy_chk2` checks: `n` fits `dst` (`dst_len` bytes) and the copy
/// reads no further than `src`'s `src_len` bytes.
///
/// # Safety
/// `src` is readable for `src_len` bytes or up to its NUL.
unsafe fn check_ncpy(what: &str, src: *const c_char, n: size_t, dst_len: size_t, src_len: size_t) {
    if n > dst_len {
        fatal(&format!("{what}: prevented write past end of buffer"));
    }
    // SAFETY: strnlen reads at most `src_len` bytes.
    if n > src_len && unsafe { ::libc::strnlen(src, src_len) } == src_len {
        fatal(&format!("{what}: prevented read past end of buffer"));
    }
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
    // SAFETY: per the contract; checked, so the copy stays in both buffers.
    unsafe {
        check_ncpy("strncpy", src, n, dst_len, src_len);
        ::libc::strncpy(dst, src, n)
    }
}

/// Bionic's returns `dst`, not the end pointer `stpncpy` returns.
///
/// # Safety
/// As [`strncpy_chk2`].
unsafe extern "C" fn stpncpy_chk2(
    dst: *mut c_char,
    src: *const c_char,
    n: size_t,
    dst_len: size_t,
    src_len: size_t,
) -> *mut c_char {
    // SAFETY: as in strncpy_chk2.
    unsafe {
        check_ncpy("stpncpy", src, n, dst_len, src_len);
        ::libc::strncpy(dst, src, n)
    }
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
/// `s` is readable for `buf_len` bytes.
unsafe extern "C" fn memrchr_chk(
    s: *const c_void,
    c: c_int,
    n: size_t,
    buf_len: size_t,
) -> *mut c_void {
    if n > buf_len {
        fatal("memrchr: prevented read past end of buffer");
    }
    // SAFETY: n <= buf_len.
    unsafe { ::libc::memrchr(s, c, n) }
}

/// # Safety
/// `buf` is readable for `buf_len` bytes; `addr` as `sendto`.
unsafe extern "C" fn sendto_chk(
    fd: c_int,
    buf: *const c_void,
    len: size_t,
    buf_len: size_t,
    flags: c_int,
    addr: *const ::libc::sockaddr,
    addr_len: ::libc::socklen_t,
) -> ssize_t {
    if len > buf_len {
        fatal("sendto: prevented read past end of buffer");
    }
    // SAFETY: len <= buf_len; per the contract.
    unsafe { ::libc::sendto(fd, buf, len, flags, addr, addr_len) }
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

/// # Safety
/// `buf` is readable for `buf_size` bytes.
unsafe extern "C" fn pwrite_chk(
    fd: c_int,
    buf: *const c_void,
    count: size_t,
    offset: off_t,
    buf_size: size_t,
) -> ssize_t {
    if count > ssize_t::MAX as size_t {
        fatal(&format!("pwrite: count {count} > SSIZE_MAX"));
    }
    if count > buf_size {
        fatal("pwrite: prevented read past end of buffer");
    }
    // SAFETY: count <= buf_size.
    unsafe { ::libc::pwrite(fd, buf, count, offset) }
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
    fn ncpy_chk2_copies_and_pads() {
        let mut dst = [b'x' as c_char; 6];
        // SAFETY: `dst` holds 6 bytes, the source 3 with its NUL.
        let r = unsafe { stpncpy_chk2(dst.as_mut_ptr(), c"ab".as_ptr(), 5, 6, 3) };
        assert_eq!(r, dst.as_mut_ptr());
        assert_eq!(dst.map(|c| c as u8), *b"ab\0\0\0x");
    }

    #[test]
    fn pwrite_chk_writes_at_offset() {
        // SAFETY: memfd_create with a static name; the fd is closed below.
        let fd = unsafe { ::libc::memfd_create(c"pwrite".as_ptr(), 0) };
        assert!(fd >= 0);
        let mut back = [0u8; 4];
        // SAFETY: the buffers hold the sizes passed.
        unsafe {
            assert_eq!(pwrite_chk(fd, b"abcd".as_ptr().cast(), 4, 2, 4), 4);
            assert_eq!(::libc::pread(fd, back.as_mut_ptr().cast(), 4, 2), 4);
            ::libc::close(fd);
        }
        assert_eq!(&back, b"abcd");
    }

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
