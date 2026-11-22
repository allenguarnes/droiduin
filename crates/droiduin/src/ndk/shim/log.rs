//! Bionic's `liblog`: `__android_log_*` write to stderr in the framework's `android.util.Log`
//! format (`D/tag: message`, one line per message line), so native and Java logs read alike.
//!
//! Spec reference: NDK `android/log.h` @ android-15.0.0_r36 (priorities 2 = VERBOSE ..
//! 7 = FATAL).

use std::{
    ffi::{CStr, VaList, c_char, c_int},
    io::Write,
};

unsafe extern "C" {
    fn vsnprintf(buf: *mut c_char, n: usize, fmt: *const c_char, ap: VaList) -> c_int;
    fn abort() -> !;
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"__android_log_write" => log_write as *const () as usize,
        b"__android_log_buf_write" => log_buf_write as *const () as usize,
        b"__android_log_print" => log_print as *const () as usize,
        b"__android_log_buf_print" => log_buf_print as *const () as usize,
        b"__android_log_vprint" => log_vprint as *const () as usize,
        b"__android_log_assert" => log_assert as *const () as usize,
        b"__android_log_is_loggable" | b"__android_log_is_loggable_len" => {
            is_loggable as *const () as usize
        }
        _ => return None,
    })
}

/// Writes `msg` with `prio` and `tag` as `Log.println` does.
fn write(prio: c_int, tag: &[u8], msg: &[u8]) -> c_int {
    const LETTERS: &[u8; 8] = b"??VDIWEF";
    let letter = LETTERS.get(prio as usize).copied().unwrap_or(b'?');
    let mut out = Vec::with_capacity(msg.len() + tag.len() + 8);
    let msg = msg.strip_suffix(b"\n").unwrap_or(msg);
    for line in msg.split(|&b| b == b'\n') {
        out.extend_from_slice(&[letter, b'/']);
        out.extend_from_slice(tag);
        out.extend_from_slice(b": ");
        out.extend_from_slice(line);
        out.push(b'\n');
    }
    let _ = std::io::stderr().write_all(&out);
    out.len() as c_int
}

/// # Safety
/// `p` is null or NUL-terminated.
unsafe fn bytes<'a>(p: *const c_char) -> &'a [u8] {
    if p.is_null() {
        return b"";
    }
    // SAFETY: per the contract.
    unsafe { CStr::from_ptr(p) }.to_bytes()
}

/// `fmt` formatted with `ap` (truncated at 4 KiB, as logd truncates long messages).
///
/// # Safety
/// `fmt` and `ap` are a valid printf format and its arguments.
unsafe fn format(fmt: *const c_char, ap: VaList) -> Vec<u8> {
    let mut buf = vec![0u8; 4096];
    // SAFETY: per the contract; vsnprintf writes at most buf.len() bytes.
    let n = unsafe { vsnprintf(buf.as_mut_ptr().cast(), buf.len(), fmt, ap) };
    buf.truncate((n.max(0) as usize).min(buf.len() - 1));
    buf
}

// SAFETY (all below): C callers pass NUL-terminated strings (tag may be null) and a
// printf format with matching arguments.

unsafe extern "C" fn log_write(prio: c_int, tag: *const c_char, msg: *const c_char) -> c_int {
    unsafe { write(prio, bytes(tag), bytes(msg)) }
}

unsafe extern "C" fn log_buf_write(
    _buf: c_int,
    prio: c_int,
    tag: *const c_char,
    msg: *const c_char,
) -> c_int {
    unsafe { write(prio, bytes(tag), bytes(msg)) }
}

unsafe extern "C" fn log_print(
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    args: ...
) -> c_int {
    unsafe { write(prio, bytes(tag), &format(fmt, args)) }
}

unsafe extern "C" fn log_buf_print(
    _buf: c_int,
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    args: ...
) -> c_int {
    unsafe { write(prio, bytes(tag), &format(fmt, args)) }
}

unsafe extern "C" fn log_vprint(
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    ap: VaList,
) -> c_int {
    unsafe { write(prio, bytes(tag), &format(fmt, ap)) }
}

unsafe extern "C" fn log_assert(
    cond: *const c_char,
    tag: *const c_char,
    fmt: *const c_char,
    args: ...
) -> ! {
    unsafe {
        let msg = if fmt.is_null() {
            format!("Assertion failed: {}", String::from_utf8_lossy(bytes(cond))).into_bytes()
        } else {
            format(fmt, args)
        };
        write(7, bytes(tag), &msg);
        abort()
    }
}

extern "C" fn is_loggable(_prio: c_int, _tag: *const c_char, _default: c_int) -> c_int {
    1
}
