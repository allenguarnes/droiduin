//! The process's own `/proc` files that name host paths (`maps`, `smaps`, `mountinfo`,
//! `mounts`), as native code of an Android app reads them: `crate::proc_view`'s view.
//!
//! App protection and hooking libraries find system libraries by scanning the map for a
//! line that names one (`libc.so`, `libart.so`), then parse the ELF image at that address
//! as bionic's linker leaves it (a `PT_DYNAMIC` whose pointers are still file offsets).
//! Here the lines that name such files are the host's (`/usr/lib/libc.so.6` contains
//! `libc.so`), mapped by glibc's loader, which relocates `PT_DYNAMIC` in place: NetEase's
//! protection adds the load address to an already absolute `DT_GNU_HASH` and crashes. The
//! bionic system libraries are virtual here ([`super`]), so no mapping stands for them; the
//! view leaves the host's files unnamed, so a scan finds no system library and the scanner
//! takes the path it has for one that is not loaded.
//!
//! The view is made when the file is opened through libc's `fopen`, `open` or `openat` (and
//! their fortified and 64-bit names). Code that opens it with a raw system call sees the
//! kernel's file.

use std::{
    ffi::{CStr, OsStr, c_char, c_int, c_void},
    os::unix::ffi::OsStrExt as _,
    path::Path,
};

use ::libc::mode_t;

/// The translated function for `name`, if it opens files by path.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"fopen" | b"fopen64" => b_fopen as *const () as usize,
        b"open" | b"open64" => b_open as *const () as usize,
        b"__open_2" => b_open_2 as *const () as usize,
        b"openat" | b"openat64" => b_openat as *const () as usize,
        b"__openat_2" => b_openat_2 as *const () as usize,
        _ => return None,
    })
}

/// The view's descriptor if `path` is one of the files `crate::proc_view` covers and it is
/// opened for reading.
///
/// # Safety
/// `path` is null or NUL-terminated.
unsafe fn own_view(path: *const c_char, flags: c_int) -> Option<c_int> {
    if path.is_null() || flags & ::libc::O_ACCMODE != ::libc::O_RDONLY {
        return None;
    }
    // SAFETY: per the contract.
    let path = unsafe { CStr::from_ptr(path) }.to_bytes();
    let file = crate::proc_view::own_file(path)?;
    let path = Path::new(OsStr::from_bytes(path));
    crate::proc_view::open(path, file, flags & ::libc::O_CLOEXEC != 0)
}

// SAFETY (all wrappers below): each takes the arguments of the libc function it stands
// for and calls it unless the path is the process's map.

unsafe extern "C" fn b_fopen(path: *const c_char, mode: *const c_char) -> *mut c_void {
    // SAFETY: see above; `mode` is NUL-terminated, and "r..." without '+' reads only.
    unsafe {
        let reads = !mode.is_null() && {
            let m = CStr::from_ptr(mode).to_bytes();
            m.first() == Some(&b'r') && !m.contains(&b'+')
        };
        if reads && let Some(fd) = own_view(path, ::libc::O_RDONLY) {
            let f = ::libc::fdopen(fd, mode);
            if f.is_null() {
                ::libc::close(fd);
            }
            return f.cast();
        }
        ::libc::fopen(path, mode).cast()
    }
}

unsafe extern "C" fn b_open(path: *const c_char, flags: c_int, mode: mode_t) -> c_int {
    // SAFETY: see above. `mode` is read only with O_CREAT/O_TMPFILE, as libc's does.
    unsafe {
        match own_view(path, flags) {
            Some(fd) => fd,
            None => ::libc::open(path, flags, mode),
        }
    }
}

unsafe extern "C" fn b_open_2(path: *const c_char, flags: c_int) -> c_int {
    // SAFETY: see above; the fortified call has no mode (bionic aborts on O_CREAT here).
    unsafe { b_open(path, flags, 0) }
}

unsafe extern "C" fn b_openat(
    dir: c_int,
    path: *const c_char,
    flags: c_int,
    mode: mode_t,
) -> c_int {
    // SAFETY: see above. An absolute path ignores `dir`.
    unsafe {
        match own_view(path, flags) {
            Some(fd) => fd,
            None => ::libc::openat(dir, path, flags, mode),
        }
    }
}

unsafe extern "C" fn b_openat_2(dir: c_int, path: *const c_char, flags: c_int) -> c_int {
    // SAFETY: see above.
    unsafe { b_openat(dir, path, flags, 0) }
}
