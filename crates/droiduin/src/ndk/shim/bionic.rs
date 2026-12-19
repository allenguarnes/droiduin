//! Bionic libc functions whose ABI differs from glibc's, or that glibc lacks: errno,
//! assertions, the BSD `_ctype_` table, `sysconf`/`pathconf` numbering, binary128
//! `long double` parsing and `fmaxl`, `setjmp`, `strerror_r`, `mallinfo`, POSIX
//! `basename`/`dirname` (glibc's `basename` is the GNU one and its `dirname` writes into its
//! argument; bionic's return per-thread buffers), `tcgetattr`/`tcsetattr` on the kernel's
//! 36-byte `struct termios` (glibc's is 60), system properties, bionic's
//! `pthread_cleanup_push`/`pop` (functions over a caller-provided record, where glibc's are
//! macros over its own unwinding buffers; `pthread_exit` runs them, then glibc's),
//! `pthread_atfork` (glibc has it only in the static `libc_nonshared.a`, over the exported
//! `__register_atfork`, which bionic also exports), `uname` (the device's kernel, never the
//! host's: `crate::device::KERNEL_RELEASE`) and Android's libc extras (bionic's own fortify checks are in [`super::fortify`]).
//!
//! Spec references: bionic `libc/include/bits/sysconf.h`, `unistd.h` (`_PC_*`),
//! `libgen.h`, `bionic/libgen.cpp`, `bits/termios_inlines.h`,
//! `ctype.h`, `upstream-openbsd/lib/libc/gen/ctype_.c`, `malloc.h`, `sys/system_properties.h`, `android/set_abort_message.h`,
//! `pthread.h`, `bionic/pthread_exit.cpp`, `bionic/pthread_atfork.cpp`,
//! `android/api-level.h`, `bionic/__libc_init_main_thread.cpp` (`__stack_chk_guard`)
//! @ android-15.0.0_r36; IEEE 754-2008 binary128.

use std::{
    cell::{Cell, UnsafeCell},
    ffi::{CStr, c_char, c_int, c_long, c_void},
};

use super::glibc;

unsafe extern "C" {
    fn __errno_location() -> *mut c_int;
    fn strtod(s: *const c_char, end: *mut *mut c_char) -> f64;
    fn strtod_l(s: *const c_char, end: *mut *mut c_char, loc: *mut c_void) -> f64;
    fn wcstod(s: *const i32, end: *mut *mut i32) -> f64;
    fn sysconf(name: c_int) -> c_long;
    fn pathconf(path: *const c_char, name: c_int) -> c_long;
    fn fpathconf(fd: c_int, name: c_int) -> c_long;
    fn abort() -> !;
    fn __register_atfork(
        prepare: Option<extern "C" fn()>,
        parent: Option<extern "C" fn()>,
        child: Option<extern "C" fn()>,
        dso: *mut c_void,
    ) -> c_int;
}

/// The translated function for `name`, if bionic's differs from glibc's.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__errno" => __errno_location as *const () as usize,
        b"__tls_get_addr" => crate::ndk::tls::get_addr(),
        b"__libc_init" => super::auxv::libc_init as *const () as usize,
        b"__assert2" => assert2 as *const () as usize,
        b"__assert" => assert as *const () as usize,
        b"sysconf" => bionic_sysconf as *const () as usize,
        b"pathconf" => bionic_pathconf as *const () as usize,
        b"fpathconf" => bionic_fpathconf as *const () as usize,
        b"strtold" => strtold as *const () as usize,
        b"strtold_l" => strtold_l as *const () as usize,
        b"wcstold" => wcstold as *const () as usize,
        b"fmaxl" => fmaxl as *const () as usize,
        b"basename" => basename as *const () as usize,
        b"__gnu_basename" => glibc("basename"),
        b"dirname" => dirname as *const () as usize,
        b"tcgetattr" => tcgetattr as *const () as usize,
        b"tcsetattr" => tcsetattr as *const () as usize,
        b"strerror_r" => glibc("__xpg_strerror_r"),
        b"__gnu_strerror_r" => glibc("strerror_r"),
        b"_ctype_" => &raw const CTYPE as usize,
        b"__stack_chk_guard" => stack_chk_guard(),
        // Bionic's `struct mallinfo` has size_t fields: glibc's `struct mallinfo2`.
        b"mallinfo" => glibc("mallinfo2"),
        b"getprogname" => getprogname as *const () as usize,
        b"uname" => uname as *const () as usize,
        b"__system_property_get" => system_property_get as *const () as usize,
        b"__system_property_find" => system_property_find as *const () as usize,
        b"__system_property_foreach" => system_property_foreach as *const () as usize,
        b"__system_property_read" => system_property_read as *const () as usize,
        b"__system_property_read_callback" => system_property_read_callback as *const () as usize,
        b"android_set_abort_message" => set_abort_message as *const () as usize,
        b"android_get_device_api_level" => api_level as *const () as usize,
        b"android_get_application_target_sdk_version" => api_level as *const () as usize,
        b"__pthread_cleanup_push" => cleanup_push as *const () as usize,
        b"__pthread_cleanup_pop" => cleanup_pop as *const () as usize,
        b"pthread_exit" => pthread_exit as *const () as usize,
        b"pthread_atfork" => pthread_atfork as *const () as usize,
        b"__fe_dfl_env" => &raw const FE_DFL_ENV as usize,
        b"posix_spawn" => posix_spawn as *const () as usize,
        b"posix_spawnp" => posix_spawnp as *const () as usize,
        _ => return None,
    })
}

/// Bionic's x86_64 `fenv_t`: the x87 environment `fnstenv` stores, then MXCSR; glibc's has
/// the same layout (on AArch64 both are FPCR and FPSR). Only `FE_DFL_ENV` differs: bionic's
/// is this object's address (`&__fe_dfl_env`), which glibc's `fesetenv` loads like any saved
/// environment, where glibc's is the marker `(fenv_t *) -1`.
#[cfg(target_arch = "x86_64")]
#[repr(C)]
struct Fenv {
    control: u32,
    status: u32,
    tag: u32,
    others: [u32; 4],
    mxcsr: u32,
}

/// Bionic's `__fe_dfl_env`: the default control word (`__INITIAL_NPXCW__`, 0x037f) and MXCSR
/// (`__INITIAL_MXCSR__`, 0x1f80), nothing raised, every x87 register empty.
#[cfg(target_arch = "x86_64")]
static FE_DFL_ENV: Fenv = Fenv {
    control: 0xffff_0000 | 0x037f,
    status: 0xffff_0000,
    tag: 0xffff_ffff,
    others: [0, 0, 0, 0xffff_0000],
    mxcsr: 0x1f80,
};

/// AArch64: FPCR and FPSR, both 0 by default.
#[cfg(target_arch = "aarch64")]
static FE_DFL_ENV: [u32; 2] = [0, 0];

unsafe extern "C" {
    #[link_name = "posix_spawn"]
    fn glibc_posix_spawn(
        pid: *mut ::libc::pid_t,
        path: *const c_char,
        actions: *const c_void,
        attr: *const c_void,
        argv: *const *mut c_char,
        envp: *const *mut c_char,
    ) -> c_int;
    #[link_name = "posix_spawnp"]
    fn glibc_posix_spawnp(
        pid: *mut ::libc::pid_t,
        file: *const c_char,
        actions: *const c_void,
        attr: *const c_void,
        argv: *const *mut c_char,
        envp: *const *mut c_char,
    ) -> c_int;
}

/// `posix_spawn(pid, path, actions, attr, argv, envp)` without file actions or attributes,
/// the only kind a library can make: bionic's are pointers to objects of its own, and the
/// functions that make them fail to bind ([`super::UNSUPPORTED`]). Any other is refused with
/// `EINVAL`.
///
/// # Safety
/// As glibc's `posix_spawn`.
unsafe extern "C" fn posix_spawn(
    pid: *mut ::libc::pid_t,
    path: *const c_char,
    actions: *const c_void,
    attr: *const c_void,
    argv: *const *mut c_char,
    envp: *const *mut c_char,
) -> c_int {
    if !actions.is_null() || !attr.is_null() {
        return ::libc::EINVAL;
    }
    // SAFETY: per the contract, with no actions or attributes.
    unsafe { glibc_posix_spawn(pid, path, actions, attr, argv, envp) }
}

/// `posix_spawnp`, as [`posix_spawn`].
///
/// # Safety
/// As glibc's `posix_spawnp`.
unsafe extern "C" fn posix_spawnp(
    pid: *mut ::libc::pid_t,
    file: *const c_char,
    actions: *const c_void,
    attr: *const c_void,
    argv: *const *mut c_char,
    envp: *const *mut c_char,
) -> c_int {
    if !actions.is_null() || !attr.is_null() {
        return ::libc::EINVAL;
    }
    // SAFETY: per the contract, with no actions or attributes.
    unsafe { glibc_posix_spawnp(pid, file, actions, attr, argv, envp) }
}

/// The address of bionic's global `__stack_chk_guard`: code built with a global stack
/// protector guard reads it where other code reads bionic's `TLS_SLOT_STACK_GUARD`. Bionic
/// gives both the same value at startup (`__libc_safe_init_stack_guard`,
/// `__init_tcb_stack_guard`), so it holds the thread's TLS guard, the same on every thread.
fn stack_chk_guard() -> usize {
    static GUARD: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
    GUARD.store(tls_stack_guard(), std::sync::atomic::Ordering::Relaxed);
    GUARD.as_ptr() as usize
}

/// The word in bionic's `TLS_SLOT_STACK_GUARD`: `%fs:0x28` on x86_64, which glibc sets to
/// its guard on every thread; `tpidr_el0 + 0x28` on AArch64, 0 on every thread (`ndk::tls`).
fn tls_stack_guard() -> usize {
    let guard: usize;
    // SAFETY: reads a word of the thread's TCB / TLS area, mapped on every thread.
    #[cfg(target_arch = "x86_64")]
    unsafe {
        std::arch::asm!("mov {}, fs:[0x28]", out(reg) guard, options(nostack, readonly))
    };
    // SAFETY: as above.
    #[cfg(target_arch = "aarch64")]
    unsafe {
        std::arch::asm!(
            "mrs {0}, tpidr_el0",
            "ldr {0}, [{0}, #0x28]",
            out(reg) guard,
            options(nostack, readonly)
        )
    };
    guard
}

/// `pthread_atfork`, which libraries built for old API levels import (newer ones call
/// `__register_atfork` with their `__dso_handle`, from the NDK's crtbegin): handlers tied
/// to no DSO, as libraries never unload here.
extern "C" fn pthread_atfork(
    prepare: Option<extern "C" fn()>,
    parent: Option<extern "C" fn()>,
    child: Option<extern "C" fn()>,
) -> c_int {
    // SAFETY: glibc's registration, with no DSO to tie the handlers to.
    unsafe { __register_atfork(prepare, parent, child, std::ptr::null_mut()) }
}

/// Logs a fortify or assertion failure as bionic does, then aborts.
pub(super) fn fatal(msg: &str) -> ! {
    eprintln!("F/libc: {msg}");
    // SAFETY: abort never returns.
    unsafe { abort() }
}

/// # Safety
/// The arguments are NUL-terminated strings (or null for `func`), from `assert()`.
unsafe extern "C" fn assert2(
    file: *const c_char,
    line: c_int,
    func: *const c_char,
    msg: *const c_char,
) -> ! {
    // SAFETY: per the contract.
    let (file, func, msg) = unsafe { (cstr(file), cstr(func), cstr(msg)) };
    fatal(&format!(
        "{file}:{line}: {func}: assertion \"{msg}\" failed"
    ))
}

/// # Safety
/// As [`assert2`].
unsafe extern "C" fn assert(file: *const c_char, line: c_int, msg: *const c_char) -> ! {
    // SAFETY: per the contract.
    let (file, msg) = unsafe { (cstr(file), cstr(msg)) };
    fatal(&format!("{file}:{line}: assertion \"{msg}\" failed"))
}

/// A C string for logging; "" for null.
///
/// # Safety
/// `p` is null or NUL-terminated.
unsafe fn cstr<'a>(p: *const c_char) -> std::borrow::Cow<'a, str> {
    if p.is_null() {
        return "".into();
    }
    // SAFETY: per the contract.
    unsafe { CStr::from_ptr(p) }.to_string_lossy()
}

/// Bionic `_SC_*` numbers (sysconf.h) and the glibc constant for each.
const SYSCONF: &[(c_int, c_int)] = &[
    (0x00, ::libc::_SC_ARG_MAX),
    (0x05, ::libc::_SC_CHILD_MAX),
    (0x06, ::libc::_SC_CLK_TCK),
    (0x09, ::libc::_SC_LINE_MAX),
    (0x0a, ::libc::_SC_NGROUPS_MAX),
    (0x0b, ::libc::_SC_OPEN_MAX),
    (0x17, ::libc::_SC_JOB_CONTROL),
    (0x18, ::libc::_SC_SAVED_IDS),
    (0x19, ::libc::_SC_VERSION),
    (0x1a, ::libc::_SC_RE_DUP_MAX),
    (0x1b, ::libc::_SC_STREAM_MAX),
    (0x1c, ::libc::_SC_TZNAME_MAX),
    (0x26, ::libc::_SC_IOV_MAX),
    (0x27, ::libc::_SC_PAGESIZE),
    (0x28, ::libc::_SC_PAGESIZE),
    (0x47, ::libc::_SC_GETGR_R_SIZE_MAX),
    (0x48, ::libc::_SC_GETPW_R_SIZE_MAX),
    (0x49, ::libc::_SC_LOGIN_NAME_MAX),
    (0x4a, ::libc::_SC_THREAD_DESTRUCTOR_ITERATIONS),
    (0x4b, ::libc::_SC_THREAD_KEYS_MAX),
    (0x4c, ::libc::_SC_THREAD_STACK_MIN),
    (0x4d, ::libc::_SC_THREAD_THREADS_MAX),
    (0x4e, ::libc::_SC_TTY_NAME_MAX),
    (0x4f, ::libc::_SC_THREADS),
    (0x55, ::libc::_SC_THREAD_SAFE_FUNCTIONS),
    (0x60, ::libc::_SC_NPROCESSORS_CONF),
    (0x61, ::libc::_SC_NPROCESSORS_ONLN),
    (0x62, ::libc::_SC_PHYS_PAGES),
    (0x63, ::libc::_SC_AVPHYS_PAGES),
    (0x64, ::libc::_SC_MONOTONIC_CLOCK),
    (0x6f, ::libc::_SC_HOST_NAME_MAX),
    (0x79, ::libc::_SC_SYMLOOP_MAX),
];

/// Bionic `_PC_*` numbers are their index in this list of glibc constants.
const PATHCONF: [c_int; 20] = [
    ::libc::_PC_FILESIZEBITS,
    ::libc::_PC_LINK_MAX,
    ::libc::_PC_MAX_CANON,
    ::libc::_PC_MAX_INPUT,
    ::libc::_PC_NAME_MAX,
    ::libc::_PC_PATH_MAX,
    ::libc::_PC_PIPE_BUF,
    ::libc::_PC_2_SYMLINKS,
    ::libc::_PC_ALLOC_SIZE_MIN,
    ::libc::_PC_REC_INCR_XFER_SIZE,
    ::libc::_PC_REC_MAX_XFER_SIZE,
    ::libc::_PC_REC_MIN_XFER_SIZE,
    ::libc::_PC_REC_XFER_ALIGN,
    ::libc::_PC_SYMLINK_MAX,
    ::libc::_PC_CHOWN_RESTRICTED,
    ::libc::_PC_NO_TRUNC,
    ::libc::_PC_VDISABLE,
    ::libc::_PC_ASYNC_IO,
    ::libc::_PC_PRIO_IO,
    ::libc::_PC_SYNC_IO,
];

fn einval() -> c_long {
    // SAFETY: the calling thread's errno.
    unsafe { *__errno_location() = ::libc::EINVAL };
    -1
}

extern "C" fn bionic_sysconf(name: c_int) -> c_long {
    match SYSCONF.iter().find(|(b, _)| *b == name) {
        // SAFETY: sysconf with a valid glibc name.
        Some(&(_, g)) => unsafe { sysconf(g) },
        None => einval(),
    }
}

/// # Safety
/// `path` is NUL-terminated.
unsafe extern "C" fn bionic_pathconf(path: *const c_char, name: c_int) -> c_long {
    match PATHCONF.get(name as usize) {
        // SAFETY: per the contract.
        Some(&g) => unsafe { pathconf(path, g) },
        None => einval(),
    }
}

extern "C" fn bionic_fpathconf(fd: c_int, name: c_int) -> c_long {
    match PATHCONF.get(name as usize) {
        // SAFETY: fpathconf takes any fd.
        Some(&g) => unsafe { fpathconf(fd, g) },
        None => einval(),
    }
}

/// `x` as IEEE binary128 bits: bionic's LP64 `long double`.
fn f64_to_f128_bits(x: f64) -> u128 {
    let bits = x.to_bits();
    let sign = ((bits >> 63) as u128) << 127;
    let exp = ((bits >> 52) & 0x7ff) as i32;
    let mut frac = bits & ((1 << 52) - 1);
    let (exp128, frac128) = match exp {
        0 if frac == 0 => (0, 0),
        0 => {
            // Subnormal double: normal in binary128.
            let shift = frac.leading_zeros() as i32 - 11;
            frac = (frac << shift) & ((1 << 52) - 1);
            ((1 - 1023 - shift + 16383) as u128, (frac as u128) << 60)
        }
        0x7ff => (0x7fff, (frac as u128) << 60),
        e => ((e - 1023 + 16383) as u128, (frac as u128) << 60),
    };
    sign | (exp128 << 112) | frac128
}

/// Returned in `%xmm0` / `v0`, as the x86-64 psABI and AAPCS64 return a binary128
/// `long double` (`__float128`).
#[cfg(target_arch = "x86_64")]
type LongDouble = core::arch::x86_64::__m128i;
#[cfg(target_arch = "aarch64")]
type LongDouble = core::arch::aarch64::uint8x16_t;

fn long_double(x: f64) -> LongDouble {
    // SAFETY: __m128i is 16 plain bytes, as is u128.
    unsafe { std::mem::transmute::<u128, LongDouble>(f64_to_f128_bits(x)) }
}

// ponytail: parses through `double`, so 113-bit precision and the wider exponent range are
// lost; exact binary128 parsing would need a decimal-to-binary128 converter.
/// # Safety
/// As `strtod`.
#[allow(improper_ctypes_definitions)] // see LongDouble
unsafe extern "C" fn strtold(s: *const c_char, end: *mut *mut c_char) -> LongDouble {
    // SAFETY: per the contract.
    long_double(unsafe { strtod(s, end) })
}

/// # Safety
/// As `strtod_l`; bionic and glibc `locale_t` are both opaque pointers from `newlocale`.
#[allow(improper_ctypes_definitions)] // see LongDouble
unsafe extern "C" fn strtold_l(
    s: *const c_char,
    end: *mut *mut c_char,
    loc: *mut c_void,
) -> LongDouble {
    // SAFETY: per the contract.
    long_double(unsafe { strtod_l(s, end, loc) })
}

/// # Safety
/// As `wcstod` (wchar_t is 4 bytes on both).
#[allow(improper_ctypes_definitions)] // see LongDouble
unsafe extern "C" fn wcstold(s: *const i32, end: *mut *mut i32) -> LongDouble {
    // SAFETY: per the contract.
    long_double(unsafe { wcstod(s, end) })
}

/// The binary128 `x` as an unsigned key in numeric order (-0 below +0); None for NaN.
fn f128_order(x: u128) -> Option<u128> {
    let nan = (x >> 112) & 0x7fff == 0x7fff && x & ((1 << 112) - 1) != 0;
    (!nan).then_some(if x >> 127 == 1 { !x } else { x | 1 << 127 })
}

#[allow(improper_ctypes_definitions)] // see LongDouble
extern "C" fn fmaxl(x: LongDouble, y: LongDouble) -> LongDouble {
    // SAFETY: __m128i is 16 plain bytes, as is u128.
    let (a, b) = unsafe {
        (
            std::mem::transmute::<LongDouble, u128>(x),
            std::mem::transmute::<LongDouble, u128>(y),
        )
    };
    match (f128_order(a), f128_order(b)) {
        (Some(ka), Some(kb)) if kb > ka => y,
        (None, _) => y,
        _ => x,
    }
}

/// `PATH_MAX`: the size of bionic's per-thread `basename`/`dirname` buffers.
const PATH_BUF: usize = 4096;

thread_local! {
    static BASENAME_BUF: UnsafeCell<[u8; PATH_BUF]> = const { UnsafeCell::new([0; PATH_BUF]) };
    static DIRNAME_BUF: UnsafeCell<[u8; PATH_BUF]> = const { UnsafeCell::new([0; PATH_BUF]) };
}

/// POSIX `basename` of `p`, as bionic's `__basename_r` computes it.
fn posix_basename(p: &[u8]) -> &[u8] {
    if p.is_empty() {
        return b".";
    }
    let mut end = p.len() - 1;
    while end > 0 && p[end] == b'/' {
        end -= 1;
    }
    if end == 0 && p[0] == b'/' {
        return b"/";
    }
    let mut start = end;
    while start > 0 && p[start - 1] != b'/' {
        start -= 1;
    }
    &p[start..=end]
}

/// POSIX `dirname` of `p`, as bionic's `__dirname_r` computes it.
fn posix_dirname(p: &[u8]) -> &[u8] {
    if p.is_empty() {
        return b".";
    }
    let mut end = p.len() - 1;
    while end > 0 && p[end] == b'/' {
        end -= 1;
    }
    while end > 0 && p[end] != b'/' {
        end -= 1;
    }
    if end == 0 {
        return if p[0] == b'/' { b"/" } else { b"." };
    }
    end -= 1;
    while end > 0 && p[end] == b'/' {
        end -= 1;
    }
    &p[..=end]
}

/// `f(path)` copied into the calling thread's `buf`; null with `errno = err` if it does not
/// fit.
///
/// # Safety
/// `path` is null or NUL-terminated.
unsafe fn libgen(
    path: *const c_char,
    f: fn(&[u8]) -> &[u8],
    buf: &'static std::thread::LocalKey<UnsafeCell<[u8; PATH_BUF]>>,
    err: c_int,
) -> *mut c_char {
    // SAFETY: per the contract.
    let p = if path.is_null() {
        &[][..]
    } else {
        unsafe { CStr::from_ptr(path) }.to_bytes()
    };
    let out = f(p);
    if out.len() >= PATH_BUF {
        // SAFETY: the calling thread's errno.
        unsafe { *__errno_location() = err };
        return std::ptr::null_mut();
    }
    buf.with(|b| {
        let b = b.get().cast::<u8>();
        // SAFETY: `out` plus its NUL fits the buffer, which only this thread uses. `out` may
        // lie in it: callers pass an earlier result back (`basename(basename(p))`).
        unsafe {
            std::ptr::copy(out.as_ptr(), b, out.len());
            *b.add(out.len()) = 0;
        }
        b.cast()
    })
}

/// # Safety
/// `path` is null or NUL-terminated.
unsafe extern "C" fn basename(path: *const c_char) -> *mut c_char {
    // SAFETY: per the contract.
    unsafe { libgen(path, posix_basename, &BASENAME_BUF, ::libc::ERANGE) }
}

/// # Safety
/// `path` is null or NUL-terminated.
unsafe extern "C" fn dirname(path: *const c_char) -> *mut c_char {
    // SAFETY: per the contract.
    unsafe { libgen(path, posix_dirname, &DIRNAME_BUF, ::libc::ENAMETOOLONG) }
}

/// # Safety
/// `t` points at a writable kernel `struct termios` (36 bytes).
unsafe extern "C" fn tcgetattr(fd: c_int, t: *mut c_void) -> c_int {
    // SAFETY: TCGETS writes the kernel struct, which `t` holds.
    unsafe { ::libc::ioctl(fd, ::libc::TCGETS, t) }
}

/// # Safety
/// `t` points at a kernel `struct termios`.
unsafe extern "C" fn tcsetattr(fd: c_int, action: c_int, t: *const c_void) -> c_int {
    let cmd = match action {
        ::libc::TCSANOW => ::libc::TCSETS,
        ::libc::TCSADRAIN => ::libc::TCSETSW,
        ::libc::TCSAFLUSH => ::libc::TCSETSF,
        _ => return einval() as c_int,
    };
    // SAFETY: TCSETS* reads the kernel struct `t` points at.
    unsafe { ::libc::ioctl(fd, cmd, t) }
}

/// # Safety
/// `name` is NUL-terminated; `value` holds 92 bytes.
unsafe extern "C" fn system_property_get(name: *const c_char, value: *mut c_char) -> c_int {
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }.to_str().unwrap_or("");
    let v = crate::device::property(name).unwrap_or("").as_bytes();
    // SAFETY: every value is shorter than 92 bytes, plus the NUL (`crate::device`).
    unsafe {
        std::ptr::copy_nonoverlapping(v.as_ptr(), value.cast(), v.len());
        *value.add(v.len()) = 0;
    }
    v.len() as c_int
}

/// # Safety
/// `msg` is null or NUL-terminated.
unsafe extern "C" fn set_abort_message(msg: *const c_char) {
    // SAFETY: per the contract.
    eprintln!("F/libc: abort message: {}", unsafe { cstr(msg) });
}

extern "C" fn api_level() -> c_int {
    35
}

/// Bionic's `__pthread_cleanup_t`, in the caller's frame while pushed.
#[repr(C)]
struct Cleanup {
    prev: *mut Cleanup,
    routine: Option<unsafe extern "C" fn(*mut c_void)>,
    arg: *mut c_void,
}

thread_local! {
    /// The innermost pushed cleanup record of this thread.
    static CLEANUP: Cell<*mut Cleanup> = const { Cell::new(std::ptr::null_mut()) };
}

/// # Safety
/// `c` is writable and stays valid until popped (`pthread_cleanup_push`'s block).
unsafe extern "C" fn cleanup_push(
    c: *mut Cleanup,
    routine: Option<unsafe extern "C" fn(*mut c_void)>,
    arg: *mut c_void,
) {
    // SAFETY: per the contract.
    unsafe {
        (*c).routine = routine;
        (*c).arg = arg;
        (*c).prev = CLEANUP.get();
    }
    CLEANUP.set(c);
}

/// # Safety
/// `c` is this thread's innermost pushed record.
unsafe extern "C" fn cleanup_pop(c: *mut Cleanup, execute: c_int) {
    // SAFETY: per the contract.
    let c = unsafe { &*c };
    CLEANUP.set(c.prev);
    if execute != 0
        && let Some(routine) = c.routine
    {
        // SAFETY: the routine the app pushed, with its argument.
        unsafe { routine(c.arg) };
    }
}

/// Runs the thread's pushed cleanups, innermost first, then ends it with glibc's, which
/// unwinds the thread's stack (forced unwinding): this frame lets it through ("C-unwind").
extern "C-unwind" fn pthread_exit(value: *mut c_void) -> ! {
    unsafe extern "C-unwind" {
        #[link_name = "pthread_exit"]
        fn glibc_pthread_exit(value: *mut c_void) -> !;
    }
    loop {
        let c = CLEANUP.get();
        if c.is_null() {
            break;
        }
        // SAFETY: pushed records stay valid until popped.
        unsafe { cleanup_pop(c, 1) };
    }
    // SAFETY: glibc's pthread_exit, which does not return.
    unsafe { glibc_pthread_exit(value) }
}

/// OpenBSD's ctype flags, as bionic's `ctype.h` names them.
const U: u8 = 0x01;
const L: u8 = 0x02;
const N: u8 = 0x04;
const S: u8 = 0x08;
const P: u8 = 0x10;
const C: u8 = 0x20;
const X: u8 = 0x40;
const B: u8 = 0x80;

/// Bionic's `_C_ctype_`: an unused leading entry (for EOF), then the flags of each byte
/// (ASCII only; 0x80 and up have none).
static CTYPE_TABLE: [u8; 257] = {
    let mut t = [0u8; 257];
    let mut c = 0;
    while c < 128 {
        let ch = c as u8;
        t[c + 1] = match ch {
            b'\t'..=b'\r' => C | S,
            0..=31 | 127 => C,
            b' ' => S | B,
            b'0'..=b'9' => N,
            b'A'..=b'F' => U | X,
            b'G'..=b'Z' => U,
            b'a'..=b'f' => L | X,
            b'g'..=b'z' => L,
            _ => P,
        };
        c += 1;
    }
    t
};

/// `const char* _ctype_`: a pointer variable holding the table's address.
#[repr(transparent)]
struct CtypePtr(*const u8);
// SAFETY: the pointer is to an immutable static.
unsafe impl Sync for CtypePtr {}
static CTYPE: CtypePtr = CtypePtr(CTYPE_TABLE.as_ptr());

/// `getprogname()`: glibc's short invocation name.
extern "C" fn getprogname() -> *const c_char {
    unsafe extern "C" {
        static program_invocation_short_name: *const c_char;
    }
    // SAFETY: glibc sets the variable before any library code runs.
    unsafe { program_invocation_short_name }
}

/// `uname(2)` as on a phone: the host's `machine` (the app's ABI's, as its code runs on the
/// host CPU), with the device's kernel and an Android node name. `struct utsname` is the
/// kernel's on both libcs. Code that makes the system call itself sees the host's.
unsafe extern "C" fn uname(buf: *mut ::libc::utsname) -> c_int {
    // SAFETY: `buf` points to a `struct utsname`, as uname(2) requires.
    if unsafe { ::libc::uname(buf) } != 0 {
        return -1;
    }
    // SAFETY: as above; uname succeeded, so `buf` is valid and writable.
    let name = unsafe { &mut *buf };
    for (field, value) in [
        (&mut name.nodename, "localhost"),
        (&mut name.release, crate::device::KERNEL_RELEASE),
        (&mut name.version, crate::device::KERNEL_VERSION),
        (&mut name.domainname, "(none)"),
    ] {
        field.fill(0);
        // Each value is shorter than the 65-byte field, so it stays NUL-terminated.
        for (to, &b) in field.iter_mut().zip(value.as_bytes()) {
            *to = b as c_char;
        }
    }
    0
}

/// bionic's `prop_info` (bionic/libc/system_properties/include/system_properties/prop_info.h):
/// the API makes it opaque, but libraries that call only `__system_property_find` read the
/// fields themselves. Interned for the process's life, so the handle stays valid as on bionic.
#[repr(C)]
struct PropInfo {
    /// The value's length in the top byte; the lowest bit would mean "being written, wait".
    serial: u32,
    /// NUL-terminated, as the name.
    value: [u8; 92],
    name: [u8; 128],
}

impl PropInfo {
    /// `None` when the name doesn't fit (longer than any property's) or the value doesn't.
    fn new(name: &CStr, value: &str) -> Option<PropInfo> {
        let mut pi = PropInfo {
            serial: (value.len() as u32) << 24,
            value: [0; 92],
            name: [0; 128],
        };
        pi.value[..91]
            .get_mut(..value.len())?
            .copy_from_slice(value.as_bytes());
        let name = name.to_bytes();
        pi.name[..127].get_mut(..name.len())?.copy_from_slice(name);
        Some(pi)
    }

    fn name(&self) -> &CStr {
        CStr::from_bytes_until_nul(&self.name).unwrap_or_default()
    }

    fn value(&self) -> &CStr {
        CStr::from_bytes_until_nul(&self.value).unwrap_or_default()
    }
}

/// The interned handles, one per property name looked up.
static PROP_INFOS: std::sync::Mutex<Vec<&'static PropInfo>> = std::sync::Mutex::new(Vec::new());

/// # Safety
/// `name` is NUL-terminated.
unsafe extern "C" fn system_property_find(name: *const c_char) -> *const PropInfo {
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) };
    name.to_str()
        .ok()
        .and_then(crate::device::property)
        .and_then(|value| prop_info(name, value))
        .map_or(std::ptr::null(), |pi| pi)
}

/// The interned handle of property `name`, whose value is `value`.
fn prop_info(name: &CStr, value: &str) -> Option<&'static PropInfo> {
    let mut infos = PROP_INFOS.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(pi) = infos.iter().find(|p| p.name() == name) {
        return Some(pi);
    }
    let pi: &'static PropInfo = Box::leak(Box::new(PropInfo::new(name, value)?));
    infos.push(pi);
    Some(pi)
}

/// `__system_property_foreach(callback, cookie)`: calls back with the handle of every
/// property set (what `getprop` lists); 0.
///
/// # Safety
/// `callback` is a function of that signature.
unsafe extern "C" fn system_property_foreach(
    callback: unsafe extern "C" fn(*const PropInfo, *mut c_void),
    cookie: *mut c_void,
) -> c_int {
    for (name, value) in crate::device::all() {
        let Ok(name) = std::ffi::CString::new(name) else {
            continue;
        };
        if let Some(pi) = prop_info(&name, value) {
            // SAFETY: per the contract; the handle lives for the process.
            unsafe { callback(pi, cookie) };
        }
    }
    0
}

/// `__system_property_read(pi, name, value)`: the name into `name` (32 bytes, may be null)
/// and the value into `value` (92 bytes); the value's length.
///
/// # Safety
/// `pi` came from [`system_property_find`]; the buffers hold 32 and 92 bytes.
unsafe extern "C" fn system_property_read(
    pi: *const PropInfo,
    name: *mut c_char,
    value: *mut c_char,
) -> c_int {
    // SAFETY: per the contract.
    let pi = unsafe { &*pi };
    let copy = |dst: *mut c_char, src: &CStr, max: usize| {
        let bytes = src.to_bytes();
        let n = bytes.len().min(max - 1);
        // SAFETY: `dst` holds `max` bytes.
        unsafe {
            std::ptr::copy_nonoverlapping(bytes.as_ptr(), dst.cast(), n);
            *dst.add(n) = 0;
        }
        n as c_int
    };
    if !name.is_null() {
        copy(name, pi.name(), 32);
    }
    copy(value, pi.value(), 92)
}

/// `__system_property_read_callback(pi, callback, cookie)`: calls back with the name, the
/// value and the serial (values never change).
///
/// # Safety
/// `pi` came from [`system_property_find`]; `callback` is a function of that signature.
unsafe extern "C" fn system_property_read_callback(
    pi: *const PropInfo,
    callback: unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char, u32),
    cookie: *mut c_void,
) {
    // SAFETY: per the contract.
    unsafe {
        let pi = &*pi;
        callback(cookie, pi.name().as_ptr(), pi.value().as_ptr(), pi.serial);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    unsafe extern "C" {
        fn fesetenv(env: *const c_void) -> c_int;
        fn fegetround() -> c_int;
        fn fesetround(mode: c_int) -> c_int;
    }

    #[test]
    fn default_fp_environment_restores_rounding() {
        // SAFETY: rounding mode changes on this test's thread only, restored by the default
        // environment under test.
        unsafe {
            let nearest = fegetround();
            assert_eq!(fesetround(0xc00), 0); // FE_TOWARDZERO on x86_64
            assert_ne!(fegetround(), nearest);
            let env = lookup(b"__fe_dfl_env").unwrap() as *const c_void;
            assert_eq!(fesetenv(env), 0);
            assert_eq!(fegetround(), nearest);
        }
    }

    #[test]
    fn posix_spawn_without_attributes() {
        let mut pid = 0;
        let argv = [c"true".as_ptr().cast_mut(), std::ptr::null_mut()];
        let envp = [std::ptr::null_mut()];
        // SAFETY: valid argv/envp arrays; the child is waited for.
        unsafe {
            let null = std::ptr::null();
            let r = posix_spawnp(
                &mut pid,
                c"true".as_ptr(),
                null,
                null,
                argv.as_ptr(),
                envp.as_ptr(),
            );
            assert_eq!(r, 0);
            let mut status = 0;
            assert_eq!(::libc::waitpid(pid, &mut status, 0), pid);
            assert_eq!(status, 0);
            let actions = 1u8;
            let r = posix_spawn(
                &mut pid,
                c"/bin/true".as_ptr(),
                (&raw const actions).cast(),
                null,
                argv.as_ptr(),
                envp.as_ptr(),
            );
            assert_eq!(r, ::libc::EINVAL);
        }
    }

    #[test]
    fn uname_names_the_device_kernel() {
        // SAFETY: zero is a valid `struct utsname`; `uname` fills it.
        let mut name: ::libc::utsname = unsafe { std::mem::zeroed() };
        assert_eq!(unsafe { uname(&mut name) }, 0);
        // SAFETY: every field is NUL-terminated.
        let field = |f: &[c_char; 65]| unsafe { CStr::from_ptr(f.as_ptr()) }.to_str().unwrap();
        assert_eq!(field(&name.sysname), "Linux");
        assert_eq!(field(&name.release), crate::device::KERNEL_RELEASE);
        assert_eq!(field(&name.version), crate::device::KERNEL_VERSION);
        assert_eq!(field(&name.nodename), "localhost");
        assert_eq!(field(&name.machine), std::env::consts::ARCH);
    }

    #[test]
    fn pthread_atfork_handlers_run_in_the_child() {
        use std::sync::atomic::{AtomicBool, Ordering};
        static IN_CHILD: AtomicBool = AtomicBool::new(false);
        extern "C" fn child() {
            IN_CHILD.store(true, Ordering::Relaxed);
        }
        let f = lookup(b"pthread_atfork").unwrap();
        // SAFETY: pthread_atfork's signature; the child only reads a flag and _exits.
        unsafe {
            let f = std::mem::transmute::<usize, extern "C" fn(usize, usize, usize) -> c_int>(f);
            assert_eq!(f(0, 0, child as *const () as usize), 0);
            let pid = ::libc::fork();
            if pid == 0 {
                ::libc::_exit(if IN_CHILD.load(Ordering::Relaxed) {
                    7
                } else {
                    1
                });
            }
            let mut status = 0;
            ::libc::waitpid(pid, &mut status, 0);
            assert_eq!(::libc::WEXITSTATUS(status), 7);
        }
        assert!(!IN_CHILD.load(Ordering::Relaxed));
    }

    #[test]
    fn stack_chk_guard_holds_the_thread_guard() {
        let tls = tls_stack_guard();
        let addr = lookup(b"__stack_chk_guard").unwrap();
        // SAFETY: the address of a static word.
        assert_eq!(unsafe { *(addr as *const usize) }, tls);
    }

    #[test]
    fn fmaxl_orders_binary128() {
        let ld = |x: f64| long_double(x);
        let bits = |x: LongDouble| {
            // SAFETY: as in fmaxl.
            unsafe { std::mem::transmute::<LongDouble, u128>(x) }
        };
        assert_eq!(bits(fmaxl(ld(-3.0), ld(2.0))), f64_to_f128_bits(2.0));
        assert_eq!(bits(fmaxl(ld(-3.0), ld(-7.5))), f64_to_f128_bits(-3.0));
        assert_eq!(bits(fmaxl(ld(-0.0), ld(0.0))), 0);
        assert_eq!(bits(fmaxl(ld(f64::NAN), ld(1.0))), f64_to_f128_bits(1.0));
        assert_eq!(bits(fmaxl(ld(1.0), ld(f64::NAN))), f64_to_f128_bits(1.0));
    }

    #[test]
    fn libgen_is_posix_and_leaves_its_input_alone() {
        for (p, base, dir) in [
            ("", ".", "."),
            ("/", "/", "/"),
            ("///", "/", "/"),
            ("a", "a", "."),
            ("a/", "a", "."),
            ("/usr/lib/", "lib", "/usr"),
            ("/usr//lib//", "lib", "/usr"),
            ("/a", "a", "/"),
            ("a//b", "b", "a"),
        ] {
            assert_eq!(
                posix_basename(p.as_bytes()),
                base.as_bytes(),
                "basename {p:?}"
            );
            assert_eq!(posix_dirname(p.as_bytes()), dir.as_bytes(), "dirname {p:?}");
        }
        let path = c"/x/y/";
        // SAFETY: NUL-terminated input; the results are this thread's buffers.
        unsafe {
            assert_eq!(CStr::from_ptr(basename(path.as_ptr())), c"y");
            assert_eq!(CStr::from_ptr(dirname(path.as_ptr())), c"/x");
            assert_eq!(CStr::from_ptr(dirname(std::ptr::null())), c".");
            // An earlier result passed back in overlaps the buffer it is copied to.
            let d = dirname(c"/a/bc/d".as_ptr());
            assert_eq!(CStr::from_ptr(dirname(d)), c"/a");
            let b = basename(c"/a/bc/".as_ptr());
            assert_eq!(CStr::from_ptr(basename(b)), c"bc");
        }
        assert_eq!(path, c"/x/y/");
    }

    #[test]
    fn tcgetattr_fills_only_the_kernel_struct() {
        // SAFETY: opening the pty multiplexer; closed below.
        let fd = unsafe { ::libc::open(c"/dev/ptmx".as_ptr(), ::libc::O_RDWR | ::libc::O_NOCTTY) };
        if fd < 0 {
            return; // no ptys in this sandbox
        }
        let mut t = [0xaau8; 64];
        // SAFETY: `t` holds more than the 36-byte struct; the fd is ours.
        unsafe {
            assert_eq!(tcgetattr(fd, t.as_mut_ptr().cast()), 0);
            assert_eq!(tcsetattr(fd, ::libc::TCSANOW, t.as_ptr().cast()), 0);
            assert_eq!(tcsetattr(fd, 7, t.as_ptr().cast()), -1);
            ::libc::close(fd);
        }
        assert!(t[36..].iter().all(|&b| b == 0xaa));
    }

    #[test]
    fn doubles_widen_to_binary128() {
        assert_eq!(f64_to_f128_bits(0.0), 0);
        assert_eq!(f64_to_f128_bits(-0.0), 1 << 127);
        assert_eq!(f64_to_f128_bits(1.0), 0x3fff_u128 << 112);
        assert_eq!(
            f64_to_f128_bits(-2.5),
            (1 << 127) | (0x4000_u128 << 112) | (1u128 << 110)
        );
        assert_eq!(f64_to_f128_bits(f64::INFINITY), 0x7fff_u128 << 112);
        // The smallest subnormal double is 2^-1074: exponent 16383 - 1074, no fraction.
        assert_eq!(
            f64_to_f128_bits(f64::from_bits(1)),
            ((16383 - 1074) as u128) << 112
        );
    }

    #[test]
    fn sysconf_translates_bionic_numbers() {
        assert_eq!(bionic_sysconf(0x27), 4096); // _SC_PAGESIZE
        assert!(bionic_sysconf(0x61) >= 1); // _SC_NPROCESSORS_ONLN
        assert_eq!(bionic_sysconf(0x7fff), -1);
    }

    #[test]
    fn properties_answer_from_the_device() {
        let mut v = [0 as c_char; 92];
        // SAFETY: a NUL-terminated name and a 92-byte buffer.
        let n = unsafe { system_property_get(c"ro.build.version.sdk".as_ptr(), v.as_mut_ptr()) };
        assert_eq!(n, 2);
        // SAFETY: as above.
        assert_eq!(
            unsafe { system_property_get(c"nope".as_ptr(), v.as_mut_ptr()) },
            0
        );
        assert_eq!(v[0], 0);
    }

    #[test]
    fn ctype_matches_bionic_flags() {
        // SAFETY: `_ctype_` points at the 257-byte table; index c + 1 as bionic's macros do.
        let flag = |c: u8| unsafe { *CTYPE.0.add(c as usize + 1) };
        assert_eq!(flag(b'a'), L | X);
        assert_eq!(flag(b'Z'), U);
        assert_eq!(flag(b'7'), N);
        assert_eq!(flag(b' '), S | B);
        assert_eq!(flag(b'\n'), C | S);
        assert_eq!(flag(b'~'), P);
        assert_eq!(flag(0x7f), C);
        assert_eq!(flag(0xe9), 0);
    }

    #[test]
    fn property_handles_read_back() {
        let mut name = [0 as c_char; 32];
        let mut value = [0 as c_char; 92];
        // SAFETY: NUL-terminated names and buffers of the documented sizes.
        unsafe {
            let pi = system_property_find(c"ro.build.version.sdk".as_ptr());
            assert!(!pi.is_null());
            assert_eq!(pi, system_property_find(c"ro.build.version.sdk".as_ptr()));
            assert_eq!(
                system_property_read(pi, name.as_mut_ptr(), value.as_mut_ptr()),
                2
            );
            assert_eq!(CStr::from_ptr(name.as_ptr()), c"ro.build.version.sdk");
            assert!(system_property_find(c"nope".as_ptr()).is_null());
        }
    }

    #[test]
    fn property_handles_have_bionics_layout() {
        let name = c"ro.build.version.release";
        let mut value = [0 as c_char; 92];
        // SAFETY: NUL-terminated names and a 92-byte buffer; the handle is bionic's 96-byte
        // prop_info with the name behind it.
        unsafe {
            let len = system_property_get(name.as_ptr(), value.as_mut_ptr());
            assert!(len > 0);
            let pi = system_property_find(name.as_ptr());
            assert_eq!(*pi.cast::<u32>(), (len as u32) << 24);
            let at = |offset| CStr::from_ptr(pi.cast::<c_char>().add(offset));
            assert_eq!(at(4), CStr::from_ptr(value.as_ptr()));
            assert_eq!(at(96), name);
        }
    }

    #[test]
    fn foreach_visits_every_property() {
        unsafe extern "C" fn count(pi: *const PropInfo, cookie: *mut c_void) {
            // SAFETY: the test passes a `Vec<CString>` cookie and live handles.
            unsafe { (*cookie.cast::<Vec<std::ffi::CString>>()).push((*pi).name().to_owned()) };
        }
        let mut seen: Vec<std::ffi::CString> = Vec::new();
        // SAFETY: `count` matches the callback signature and the cookie's type.
        let r = unsafe { system_property_foreach(count, (&raw mut seen).cast()) };
        assert_eq!(r, 0);
        assert!(seen.iter().any(|n| n.as_c_str() == c"ro.build.version.sdk"));
        assert_eq!(seen.len(), crate::device::all().len());
    }
}
