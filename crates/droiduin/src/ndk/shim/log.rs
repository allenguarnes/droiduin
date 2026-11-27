//! Bionic's `liblog`: `__android_log_*` write to the log in the framework's `android.util.Log`
//! format (`D/tag: message`, one line per message line), so native and Java logs read alike,
//! and keep each line for the app's `logcat` (`crate::logcat`).
//! The log is a copy of stderr made before app code runs ([`init`]), not descriptor 2: on
//! Android the log is logd's, and apps may point stdout and stderr elsewhere. gomobile's
//! runtime does: it pipes both into goroutines that log each line through
//! `__android_log_write`, which would otherwise write into the pipe it drains and block once
//! the pipe fills, with every thread that logs.
//! The API 30 hooks work as on Android: a logger installed with `__android_log_set_logger`
//! receives every message, `__android_log_set_minimum_priority` filters (and answers
//! `__android_log_is_loggable`), a default tag replaces a null one, and fatal assertions go
//! through the aborter (`__android_log_set_aborter`).
//!
//! Spec reference: NDK `android/log.h` @ android-15.0.0_r36 (priorities 2 = VERBOSE ..
//! 7 = FATAL; 0 = UNKNOWN, 1 = DEFAULT).

use std::{
    ffi::{CStr, CString, VaList, c_char, c_int},
    io::Write,
    os::fd::FromRawFd,
    sync::atomic::{AtomicI32, AtomicPtr, AtomicUsize, Ordering},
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
        b"__android_log_write_log_message" => write_log_message as *const () as usize,
        b"__android_log_set_logger" => set_logger as *const () as usize,
        b"__android_log_logd_logger" | b"__android_log_stderr_logger" => {
            stderr_logger as *const () as usize
        }
        b"__android_log_set_aborter" => set_aborter as *const () as usize,
        b"__android_log_call_aborter" => call_aborter as *const () as usize,
        b"__android_log_default_aborter" => default_aborter as *const () as usize,
        b"__android_log_set_minimum_priority" => set_minimum_priority as *const () as usize,
        b"__android_log_get_minimum_priority" => get_minimum_priority as *const () as usize,
        b"__android_log_set_default_tag" => set_default_tag as *const () as usize,
        _ => return None,
    })
}

/// `struct __android_log_message`.
#[repr(C)]
struct Message {
    struct_size: usize,
    buffer_id: i32,
    priority: i32,
    tag: *const c_char,
    file: *const c_char,
    line: u32,
    message: *const c_char,
}

/// The installed logger and aborter (0: ours), the minimum priority (1: DEFAULT, all) and
/// the default tag (a leaked C string, or null).
static LOGGER: AtomicUsize = AtomicUsize::new(0);
static ABORTER: AtomicUsize = AtomicUsize::new(0);
static MIN_PRIORITY: AtomicI32 = AtomicI32::new(1);
static DEFAULT_TAG: AtomicPtr<c_char> = AtomicPtr::new(std::ptr::null_mut());
/// The log's descriptor: stderr until [`init`] copies it.
static LOG_FD: AtomicI32 = AtomicI32::new(libc::STDERR_FILENO);

/// Points the log at a copy of the current stderr (once), so app code that later replaces
/// descriptor 2 doesn't capture it. Runs when the natives are bound, before app code.
pub(super) fn init() {
    if LOG_FD.load(Ordering::Relaxed) != libc::STDERR_FILENO {
        return;
    }
    // SAFETY: fcntl(2) on a descriptor number; it fails cleanly if stderr is closed.
    let fd = unsafe { libc::fcntl(libc::STDERR_FILENO, libc::F_DUPFD_CLOEXEC, 3) };
    if fd >= 0 {
        LOG_FD.store(fd, Ordering::Relaxed);
    }
}

/// Writes `bytes` to the log, whole (a short write or a signal resumes it).
fn write_log(bytes: &[u8]) {
    let fd = LOG_FD.load(Ordering::Relaxed);
    // SAFETY: the log descriptor stays open for the process's life; ManuallyDrop never closes it.
    let file = std::mem::ManuallyDrop::new(unsafe { std::fs::File::from_raw_fd(fd) });
    let _ = (&*file).write_all(bytes);
}

/// Sends a message to the installed logger, else to stderr, unless filtered out.
fn dispatch(prio: c_int, tag: *const c_char, msg: &[u8]) -> c_int {
    if prio < MIN_PRIORITY.load(Ordering::Relaxed) {
        return 0;
    }
    let tag = if tag.is_null() {
        DEFAULT_TAG.load(Ordering::Relaxed).cast_const()
    } else {
        tag
    };
    let logger = LOGGER.load(Ordering::Acquire);
    if logger == 0 {
        // SAFETY: the tag is null or NUL-terminated.
        return write(prio, unsafe { bytes(tag) }, msg);
    }
    let text = CString::new(msg.split(|&b| b == 0).next().unwrap_or(b"")).unwrap_or_default();
    let m = Message {
        struct_size: size_of::<Message>(),
        buffer_id: 0, // LOG_ID_MAIN
        priority: prio,
        tag,
        file: std::ptr::null(),
        line: 0,
        message: text.as_ptr(),
    };
    // SAFETY: the app's __android_logger_function, called with a valid message.
    unsafe { std::mem::transmute::<usize, unsafe extern "C" fn(*const Message)>(logger)(&m) };
    1
}

/// # Safety
/// `m` is a valid message.
unsafe extern "C" fn write_log_message(m: *const Message) {
    // SAFETY: per the contract.
    let m = unsafe { &*m };
    // SAFETY: as above: the message is null or NUL-terminated.
    dispatch(m.priority, m.tag, unsafe { bytes(m.message) });
}

/// # Safety
/// `m` is a valid message.
unsafe extern "C" fn stderr_logger(m: *const Message) {
    // SAFETY: per the contract.
    let m = unsafe { &*m };
    // SAFETY: as above.
    unsafe { write(m.priority, bytes(m.tag), bytes(m.message)) };
}

extern "C" fn set_logger(logger: usize) {
    LOGGER.store(logger, Ordering::Release);
}

extern "C" fn set_aborter(aborter: usize) {
    ABORTER.store(aborter, Ordering::Release);
}

/// # Safety
/// `msg` is null or NUL-terminated.
unsafe extern "C" fn call_aborter(msg: *const c_char) {
    let aborter = ABORTER.load(Ordering::Acquire);
    if aborter != 0 {
        // SAFETY: the app's __android_aborter_function.
        unsafe { std::mem::transmute::<usize, unsafe extern "C" fn(*const c_char)>(aborter)(msg) };
        return;
    }
    // SAFETY: per the contract.
    unsafe { default_aborter(msg) }
}

/// # Safety
/// `msg` is null or NUL-terminated.
unsafe extern "C" fn default_aborter(msg: *const c_char) -> ! {
    // SAFETY: per the contract.
    let msg = String::from_utf8_lossy(unsafe { bytes(msg) }).into_owned();
    write_log(format!("F/libc: abort message: {msg}\n").as_bytes());
    // SAFETY: abort never returns.
    unsafe { abort() }
}

extern "C" fn set_minimum_priority(prio: i32) -> i32 {
    MIN_PRIORITY.swap(prio, Ordering::Relaxed)
}

extern "C" fn get_minimum_priority() -> i32 {
    MIN_PRIORITY.load(Ordering::Relaxed)
}

/// # Safety
/// `tag` is NUL-terminated.
unsafe extern "C" fn set_default_tag(tag: *const c_char) {
    // SAFETY: per the contract.
    let owned = CString::from(unsafe { CStr::from_ptr(tag) });
    // ponytail: the previous tag leaks; apps set it once.
    DEFAULT_TAG.store(owned.into_raw(), Ordering::Relaxed);
}

/// Writes `msg` with `prio` and `tag` as `Log.println` does, and records it for `logcat`.
fn write(prio: c_int, tag: &[u8], msg: &[u8]) -> c_int {
    crate::logcat::record(
        crate::logcat::LOG_ID_MAIN,
        prio.clamp(0, 255) as u8,
        &String::from_utf8_lossy(tag),
        &String::from_utf8_lossy(msg),
    );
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
    write_log(&out);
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
    unsafe { dispatch(prio, tag, bytes(msg)) }
}

unsafe extern "C" fn log_buf_write(
    _buf: c_int,
    prio: c_int,
    tag: *const c_char,
    msg: *const c_char,
) -> c_int {
    unsafe { dispatch(prio, tag, bytes(msg)) }
}

unsafe extern "C" fn log_print(
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    args: ...
) -> c_int {
    unsafe { dispatch(prio, tag, &format(fmt, args)) }
}

unsafe extern "C" fn log_buf_print(
    _buf: c_int,
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    args: ...
) -> c_int {
    unsafe { dispatch(prio, tag, &format(fmt, args)) }
}

unsafe extern "C" fn log_vprint(
    prio: c_int,
    tag: *const c_char,
    fmt: *const c_char,
    ap: VaList,
) -> c_int {
    unsafe { dispatch(prio, tag, &format(fmt, ap)) }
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
        dispatch(7, tag, &msg);
        let msg = CString::new(msg).unwrap_or_default();
        call_aborter(msg.as_ptr());
        abort()
    }
}

extern "C" fn is_loggable(prio: c_int, _tag: *const c_char, default: c_int) -> c_int {
    let min = MIN_PRIORITY.load(Ordering::Relaxed);
    // DEFAULT (1) or unset: the caller's default priority decides.
    let min = if min <= 1 { default } else { min };
    (prio >= min) as c_int
}
