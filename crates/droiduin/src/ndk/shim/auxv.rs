//! Bionic's `getauxval`: the kernel's auxiliary vector as an Android app process sees it.
//!
//! Bionic answers from the auxv the kernel put on the initial stack, unchanged. glibc's
//! `getauxval` answers `AT_HWCAP` from its own `dl_hwcap`, which on x86_64 it replaces with
//! `HWCAP_X86_64` (2) instead of the kernel's CPUID leaf 1 EDX, so code testing hwcap bits,
//! or comparing the value with `/proc/self/auxv`, gets wrong answers. Here the vector is
//! read once from `/proc/self/auxv` (the kernel's saved copy) and served as bionic serves it:
//! the value of the first entry of the type, else 0 with `errno = ENOENT`.
//!
//! One entry differs from the kernel's on purpose: `AT_EXECFN` points at the program an
//! Android process was exec'd as, never at this binary's host path: `app_process64` for an
//! app, the program's own path (its `argv[0]`) for one run by `droiduin exec-native`.
//!
//! Spec references: bionic `libc/bionic/getauxval.cpp`, `libc/include/sys/auxv.h`
//! @ android-15.0.0_r36; Linux `include/uapi/linux/auxvec.h`, `fs/binfmt_elf.c`
//! (`create_elf_tables`).

use std::{
    ffi::{c_char, c_int, c_ulong, c_void},
    sync::{
        OnceLock,
        atomic::{AtomicPtr, Ordering},
    },
};

unsafe extern "C" {
    fn __errno_location() -> *mut c_int;
}

/// `AT_EXECFN` (`linux/auxvec.h`).
const AT_EXECFN: c_ulong = 31;

/// The program an app process was exec'd as (zygote's).
const APP_PROCESS: &[u8] = b"/system/bin/app_process64\0";

/// The kernel's auxv: (type, value) pairs up to, not including, `AT_NULL`.
static AUXV: OnceLock<Box<[(c_ulong, c_ulong)]>> = OnceLock::new();

/// What `AT_EXECFN` points at.
static EXECFN: AtomicPtr<c_char> = AtomicPtr::new(APP_PROCESS.as_ptr().cast_mut().cast());

/// The translated function for `name`, if it reads the auxiliary vector.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    (name == b"getauxval").then_some(getauxval as *const () as usize)
}

/// Reads the vector now, so the first `getauxval` (possibly in a signal handler) neither
/// allocates nor reads a file.
pub(super) fn init() {
    auxv();
}

/// Makes `AT_EXECFN` point at `path` (a NUL-terminated string that lives as long as the
/// process): the program `droiduin exec-native` runs.
pub(super) fn set_execfn(path: *const c_char) {
    if !path.is_null() {
        EXECFN.store(path.cast_mut(), Ordering::Relaxed);
    }
}

fn auxv() -> &'static [(c_ulong, c_ulong)] {
    AUXV.get_or_init(|| parse(&std::fs::read("/proc/self/auxv").unwrap_or_default()))
}

/// The (type, value) pairs of a raw auxv, up to `AT_NULL` or the end of `raw`.
fn parse(raw: &[u8]) -> Box<[(c_ulong, c_ulong)]> {
    const WORD: usize = size_of::<c_ulong>();
    raw.as_chunks::<{ 2 * WORD }>()
        .0
        .iter()
        .map(|e| {
            let word = |i: usize| c_ulong::from_ne_bytes(e[i..i + WORD].try_into().unwrap());
            (word(0), word(WORD))
        })
        .take_while(|&(t, _)| t != 0)
        .collect()
}

/// The value of the first entry of `ty` in `auxv`.
fn find(auxv: &[(c_ulong, c_ulong)], ty: c_ulong) -> Option<c_ulong> {
    auxv.iter().find(|&&(t, _)| t == ty).map(|&(_, v)| v)
}

extern "C" fn getauxval(ty: c_ulong) -> c_ulong {
    let auxv = auxv();
    match find(auxv, ty) {
        Some(_) if ty == AT_EXECFN => EXECFN.load(Ordering::Relaxed) as c_ulong,
        Some(v) => v,
        None => {
            // SAFETY: the calling thread's errno.
            unsafe { *__errno_location() = ::libc::ENOENT };
            0
        }
    }
}

/// Bionic's `__libc_init` for a program `droiduin exec-native` runs: records its path as
/// `AT_EXECFN`, then runs it ([`crate::ndk::exec::libc_init`]).
///
/// # Safety
/// As [`crate::ndk::exec::libc_init`]: `raw_args` is the initial stack block (`argc`, then
/// `argv`, which lives as long as the process).
pub(super) unsafe extern "C" fn libc_init(
    raw_args: *mut usize,
    onexit: *const c_void,
    main: unsafe extern "C" fn(c_int, *mut *mut c_char, *mut *mut c_char) -> c_int,
    structors: *const c_void,
) -> ! {
    // SAFETY: per the contract.
    unsafe {
        if *raw_args > 0 {
            set_execfn(*raw_args.add(1) as *const c_char);
        }
        crate::ndk::exec::libc_init(raw_args, onexit, main, structors)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hwcap_is_the_kernels() {
        let raw = std::fs::read("/proc/self/auxv").unwrap();
        let kernel = parse(&raw);
        // AT_HWCAP (16): the kernel's, whatever glibc's getauxval says.
        assert_eq!(getauxval(16), find(&kernel, 16).unwrap());
        assert_eq!(getauxval(6), 4096); // AT_PAGESZ
    }

    #[test]
    fn absent_type_is_enoent() {
        // SAFETY: the calling thread's errno.
        unsafe { *__errno_location() = 0 };
        assert_eq!(getauxval(0x7fff), 0);
        // SAFETY: as above.
        assert_eq!(unsafe { *__errno_location() }, ::libc::ENOENT);
    }

    #[test]
    fn execfn_names_app_process() {
        let p = getauxval(AT_EXECFN) as *const c_char;
        // SAFETY: EXECFN points at a NUL-terminated string.
        let s = unsafe { std::ffi::CStr::from_ptr(p) };
        assert_eq!(s.to_bytes(), b"/system/bin/app_process64");
    }

    #[test]
    fn parse_stops_at_null() {
        let words: [c_ulong; 6] = [16, 0x178bfbff, 0, 0, 6, 4096];
        let raw: Vec<u8> = words.iter().flat_map(|w| w.to_ne_bytes()).collect();
        assert_eq!(&*parse(&raw), &[(16, 0x178bfbff)]);
    }
}
