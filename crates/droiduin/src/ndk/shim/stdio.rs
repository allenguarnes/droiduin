//! Bionic's legacy `__sF`: NDK code built for API < 23 writes `stderr` as `&__sF[2]`, a
//! pointer into bionic's array of three 152-byte `FILE`s. The shim exports a dummy array
//! of that size, and its stdio functions turn pointers into it into glibc's `stdin`,
//! `stdout` and `stderr`; every other `FILE*` comes from glibc's `fopen` and passes
//! through. (Newer code reads the `stdin`/`stdout`/`stderr` variables, which bind to
//! glibc's directly.)
//!
//! Spec reference: bionic `libc/include/stdio.h` (`__sF`, `struct __sFILE` for LP64)
//! @ android-15.0.0_r36.

use std::ffi::{VaList, c_char, c_int, c_long, c_void};

use ::libc::{off_t, size_t};

type File = c_void;

/// `sizeof(struct __sFILE)` on bionic LP64.
const BIONIC_FILE_SIZE: usize = 152;

#[repr(C, align(16))]
struct Sf([u8; 3 * BIONIC_FILE_SIZE]);

/// Never read or written: only its address range matters.
static SF: Sf = Sf([0; 3 * BIONIC_FILE_SIZE]);

unsafe extern "C" {
    static stdin: *mut File;
    static stdout: *mut File;
    static stderr: *mut File;
    fn fclose(f: *mut File) -> c_int;
    fn ferror(f: *mut File) -> c_int;
    fn feof(f: *mut File) -> c_int;
    fn clearerr(f: *mut File);
    fn fflush(f: *mut File) -> c_int;
    fn fileno(f: *mut File) -> c_int;
    fn fputc(c: c_int, f: *mut File) -> c_int;
    fn fputs(s: *const c_char, f: *mut File) -> c_int;
    fn fputwc(c: i32, f: *mut File) -> u32;
    fn fgetc(f: *mut File) -> c_int;
    fn fgets(s: *mut c_char, n: c_int, f: *mut File) -> *mut c_char;
    fn getwc(f: *mut File) -> u32;
    fn ungetc(c: c_int, f: *mut File) -> c_int;
    fn ungetwc(c: u32, f: *mut File) -> u32;
    fn fread(p: *mut c_void, size: size_t, n: size_t, f: *mut File) -> size_t;
    fn fwrite(p: *const c_void, size: size_t, n: size_t, f: *mut File) -> size_t;
    fn fseek(f: *mut File, off: c_long, whence: c_int) -> c_int;
    fn fseeko(f: *mut File, off: off_t, whence: c_int) -> c_int;
    fn ftell(f: *mut File) -> c_long;
    fn ftello(f: *mut File) -> off_t;
    fn setvbuf(f: *mut File, buf: *mut c_char, mode: c_int, size: size_t) -> c_int;
    fn vfprintf(f: *mut File, fmt: *const c_char, ap: VaList) -> c_int;
    fn vfscanf(f: *mut File, fmt: *const c_char, ap: VaList) -> c_int;
}

/// glibc's stream for `f`.
fn host(f: *mut File) -> *mut File {
    let base = SF.0.as_ptr() as usize;
    let off = (f as usize).wrapping_sub(base);
    // SAFETY: reading glibc's stream pointers.
    unsafe {
        match off {
            0 => stdin,
            BIONIC_FILE_SIZE => stdout,
            o if o == 2 * BIONIC_FILE_SIZE => stderr,
            _ => f,
        }
    }
}

/// The translated function for `name`, if it takes a `FILE*` that may be in `__sF`.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__sF" => SF.0.as_ptr() as usize,
        b"fclose" => b_fclose as *const () as usize,
        b"ferror" => b_ferror as *const () as usize,
        b"feof" => b_feof as *const () as usize,
        b"clearerr" => b_clearerr as *const () as usize,
        b"fflush" => b_fflush as *const () as usize,
        b"fileno" => b_fileno as *const () as usize,
        b"fputc" | b"putc" => b_fputc as *const () as usize,
        b"fputs" => b_fputs as *const () as usize,
        b"fputwc" | b"putwc" => b_fputwc as *const () as usize,
        b"fgetc" | b"getc" => b_fgetc as *const () as usize,
        b"fgets" => b_fgets as *const () as usize,
        b"fgetwc" | b"getwc" => b_getwc as *const () as usize,
        b"ungetc" => b_ungetc as *const () as usize,
        b"ungetwc" => b_ungetwc as *const () as usize,
        b"fread" => b_fread as *const () as usize,
        b"fwrite" => b_fwrite as *const () as usize,
        b"fseek" => b_fseek as *const () as usize,
        b"fseeko" => b_fseeko as *const () as usize,
        b"ftell" => b_ftell as *const () as usize,
        b"ftello" => b_ftello as *const () as usize,
        b"setvbuf" => b_setvbuf as *const () as usize,
        b"fprintf" => b_fprintf as *const () as usize,
        b"vfprintf" => b_vfprintf as *const () as usize,
        b"fscanf" => b_fscanf as *const () as usize,
        b"vfscanf" => b_vfscanf as *const () as usize,
        _ => return None,
    })
}

// SAFETY (all wrappers below): each takes the arguments of the libc function it wraps,
// with a `FILE*` that is glibc's or points into `__sF`, and calls glibc's after mapping
// the stream. A null stream stays null (`fflush(NULL)`).

unsafe extern "C" fn b_fclose(f: *mut File) -> c_int {
    unsafe { fclose(host(f)) }
}
unsafe extern "C" fn b_ferror(f: *mut File) -> c_int {
    unsafe { ferror(host(f)) }
}
unsafe extern "C" fn b_feof(f: *mut File) -> c_int {
    unsafe { feof(host(f)) }
}
unsafe extern "C" fn b_clearerr(f: *mut File) {
    unsafe { clearerr(host(f)) }
}
unsafe extern "C" fn b_fflush(f: *mut File) -> c_int {
    unsafe { fflush(host(f)) }
}
unsafe extern "C" fn b_fileno(f: *mut File) -> c_int {
    unsafe { fileno(host(f)) }
}
unsafe extern "C" fn b_fputc(c: c_int, f: *mut File) -> c_int {
    unsafe { fputc(c, host(f)) }
}
unsafe extern "C" fn b_fputs(s: *const c_char, f: *mut File) -> c_int {
    unsafe { fputs(s, host(f)) }
}
unsafe extern "C" fn b_fputwc(c: i32, f: *mut File) -> u32 {
    unsafe { fputwc(c, host(f)) }
}
unsafe extern "C" fn b_fgetc(f: *mut File) -> c_int {
    unsafe { fgetc(host(f)) }
}
unsafe extern "C" fn b_fgets(s: *mut c_char, n: c_int, f: *mut File) -> *mut c_char {
    unsafe { fgets(s, n, host(f)) }
}
unsafe extern "C" fn b_getwc(f: *mut File) -> u32 {
    unsafe { getwc(host(f)) }
}
unsafe extern "C" fn b_ungetc(c: c_int, f: *mut File) -> c_int {
    unsafe { ungetc(c, host(f)) }
}
unsafe extern "C" fn b_ungetwc(c: u32, f: *mut File) -> u32 {
    unsafe { ungetwc(c, host(f)) }
}
unsafe extern "C" fn b_fread(p: *mut c_void, size: size_t, n: size_t, f: *mut File) -> size_t {
    unsafe { fread(p, size, n, host(f)) }
}
unsafe extern "C" fn b_fwrite(p: *const c_void, size: size_t, n: size_t, f: *mut File) -> size_t {
    unsafe { fwrite(p, size, n, host(f)) }
}
unsafe extern "C" fn b_fseek(f: *mut File, off: c_long, whence: c_int) -> c_int {
    unsafe { fseek(host(f), off, whence) }
}
unsafe extern "C" fn b_fseeko(f: *mut File, off: off_t, whence: c_int) -> c_int {
    unsafe { fseeko(host(f), off, whence) }
}
unsafe extern "C" fn b_ftell(f: *mut File) -> c_long {
    unsafe { ftell(host(f)) }
}
unsafe extern "C" fn b_ftello(f: *mut File) -> off_t {
    unsafe { ftello(host(f)) }
}
unsafe extern "C" fn b_setvbuf(f: *mut File, buf: *mut c_char, mode: c_int, size: size_t) -> c_int {
    unsafe { setvbuf(host(f), buf, mode, size) }
}
unsafe extern "C" fn b_fprintf(f: *mut File, fmt: *const c_char, args: ...) -> c_int {
    unsafe { vfprintf(host(f), fmt, args) }
}
unsafe extern "C" fn b_vfprintf(f: *mut File, fmt: *const c_char, ap: VaList) -> c_int {
    unsafe { vfprintf(host(f), fmt, ap) }
}
unsafe extern "C" fn b_fscanf(f: *mut File, fmt: *const c_char, args: ...) -> c_int {
    unsafe { vfscanf(host(f), fmt, args) }
}
unsafe extern "C" fn b_vfscanf(f: *mut File, fmt: *const c_char, ap: VaList) -> c_int {
    unsafe { vfscanf(host(f), fmt, ap) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sf_entries_map_to_glibc_streams() {
        let base = SF.0.as_ptr() as *mut File;
        // SAFETY: reading glibc's stream pointers.
        unsafe {
            assert_eq!(host(base), stdin);
            assert_eq!(host(base.byte_add(152)), stdout);
            assert_eq!(host(base.byte_add(304)), stderr);
            assert_eq!(host(stderr), stderr);
        }
        assert!(host(std::ptr::null_mut()).is_null());
    }
}
