//! Bionic libc functions whose ABI differs from glibc's, or that glibc lacks: errno,
//! assertions, bionic's own fortify checks, `sysconf`/`pathconf` numbering, binary128
//! `long double` parsing, `setjmp`, `strerror_r`, system properties and Android's
//! libc extras.
//!
//! Spec references: bionic `libc/include/bits/sysconf.h`, `unistd.h` (`_PC_*`),
//! `bits/fortify/*.h`, `sys/system_properties.h`, `android/set_abort_message.h`,
//! `android/api-level.h` @ android-15.0.0_r36; IEEE 754-2008 binary128.

use std::ffi::{CStr, c_char, c_int, c_long, c_void};

use ::libc::size_t;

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
}

/// The translated function for `name`, if bionic's differs from glibc's.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__errno" => __errno_location as *const () as usize,
        b"__tls_get_addr" => crate::ndk::tls::get_addr(),
        b"__assert2" => assert2 as *const () as usize,
        b"__assert" => assert as *const () as usize,
        b"__strlen_chk" => strlen_chk as *const () as usize,
        b"__strncpy_chk2" => strncpy_chk2 as *const () as usize,
        b"__strchr_chk" => strchr_chk as *const () as usize,
        b"__strrchr_chk" => strrchr_chk as *const () as usize,
        b"__memchr_chk" => memchr_chk as *const () as usize,
        b"sysconf" => bionic_sysconf as *const () as usize,
        b"pathconf" => bionic_pathconf as *const () as usize,
        b"fpathconf" => bionic_fpathconf as *const () as usize,
        b"strtold" => strtold as *const () as usize,
        b"strtold_l" => strtold_l as *const () as usize,
        b"wcstold" => wcstold as *const () as usize,
        // Bionic's jmp_buf is 88 bytes; glibc's setjmp saves the signal mask past that,
        // _setjmp does not (and glibc's longjmp then leaves the mask alone).
        b"setjmp" => glibc("_setjmp"),
        b"strerror_r" => glibc("__xpg_strerror_r"),
        b"__gnu_strerror_r" => glibc("strerror_r"),
        b"__system_property_get" => system_property_get as *const () as usize,
        b"android_set_abort_message" => set_abort_message as *const () as usize,
        b"android_get_device_api_level" => api_level as *const () as usize,
        b"android_get_application_target_sdk_version" => api_level as *const () as usize,
        _ => return None,
    })
}

/// Logs a fortify or assertion failure as bionic does, then aborts.
fn fatal(msg: &str) -> ! {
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

/// `x` as IEEE binary128 bits: bionic's x86_64 `long double`.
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

/// Returned in `%xmm0`, as the x86-64 psABI returns a binary128 `long double` (`__float128`).
type LongDouble = core::arch::x86_64::__m128i;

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

/// The system properties apps read (`PROP_VALUE_MAX` is 92).
const PROPERTIES: &[(&[u8], &[u8])] = &[
    (b"ro.build.version.sdk", b"35"),
    (b"ro.build.version.release", b"15"),
    (b"ro.build.version.codename", b"REL"),
    (b"ro.product.cpu.abi", b"x86_64"),
    (b"ro.product.cpu.abilist", b"x86_64"),
    (b"ro.product.cpu.abilist64", b"x86_64"),
    (b"ro.product.manufacturer", b"Droiduin"),
    (b"ro.product.model", b"Droiduin"),
    (b"ro.product.brand", b"Droiduin"),
    (b"ro.debuggable", b"0"),
];

/// # Safety
/// `name` is NUL-terminated; `value` holds 92 bytes.
unsafe extern "C" fn system_property_get(name: *const c_char, value: *mut c_char) -> c_int {
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }.to_bytes();
    let v = PROPERTIES
        .iter()
        .find(|(k, _)| *k == name)
        .map_or(&b""[..], |(_, v)| v);
    // SAFETY: every value is shorter than 92 bytes, plus the NUL.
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

#[cfg(test)]
mod tests {
    use super::*;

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
    fn properties_answer_from_the_table() {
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
}
