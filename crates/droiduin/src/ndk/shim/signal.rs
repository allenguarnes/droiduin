//! Signals with bionic's `sigset_t`: one `unsigned long` (64 signals) on LP64, where glibc's
//! is 128 bytes. The set operations work on the bionic word directly; everything that
//! passes a set to the kernel or glibc widens it (the kernel only reads 8 bytes anyway) and
//! narrows what comes back. Bionic's LP64 `struct sigaction` is
//! `{int sa_flags; handler; sigset_t sa_mask; sa_restorer}` (32 bytes), glibc's
//! `{handler; sigset_t sa_mask; int sa_flags; sa_restorer}` (152). The `*64` variants (API
//! 28) are the same functions on LP64.
//!
//! `sigjmp_buf` is 96 bytes on bionic x86_64, the 88-byte `jmp_buf` plus one word; 256 bytes
//! on arm64. glibc's `_setjmp` uses its first 68 bytes on x86_64, 180 on AArch64 (registers,
//! then a zero "mask saved" flag that glibc's `longjmp` reads), so our `sigsetjmp` keeps its
//! own flag right after (byte 68 / 180) and the mask in the next word (72 / 184), and
//! `siglongjmp` restores the mask before jumping through glibc's `longjmp`. Bionic's
//! `setjmp` (no mask saving here, as before) clears the flag so `longjmp` works on every
//! buffer.
//!
//! Actions for the signals the JVM handles itself go through [`super::jvm_signals`].
//!
//! Bionic also exports the BSD tables `sys_signame` ("SEGV") and `sys_siglist`
//! ("Segmentation fault"), which glibc dropped (2.32), as data.
//!
//! Spec references: bionic `libc/include/bits/signal_types.h`, `signal.h`, `setjmp.h`,
//! `bionic/strsignal.cpp`, `private/bionic_sigdefs.h`,
//! kernel `asm/signal.h` (x86_64 `sigset_t`) @ android-15.0.0_r36; glibc `setjmp.h`.

use std::ffi::{CStr, c_char, c_int, c_void};

use ::libc::{sigset_t, timespec};

type Set = u64;

const SA_RESTORER: c_int = 0x0400_0000;

/// Bionic's LP64 `struct sigaction`.
#[repr(C)]
pub(super) struct Sigaction {
    pub flags: c_int,
    pub handler: usize,
    pub mask: Set,
    pub restorer: usize,
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"sigemptyset" | b"sigemptyset64" => emptyset as *const () as usize,
        b"sigfillset" | b"sigfillset64" => fillset as *const () as usize,
        b"sigaddset" | b"sigaddset64" => addset as *const () as usize,
        b"sigdelset" | b"sigdelset64" => delset as *const () as usize,
        b"sigismember" | b"sigismember64" => ismember as *const () as usize,
        b"sigaction" | b"sigaction64" => sigaction as *const () as usize,
        b"signal" => signal as *const () as usize,
        b"sigprocmask" | b"sigprocmask64" => droiduin_ndk_sigprocmask as *const () as usize,
        b"pthread_sigmask" | b"pthread_sigmask64" => pthread_sigmask as *const () as usize,
        b"sigsuspend" | b"sigsuspend64" => sigsuspend as *const () as usize,
        b"sigpending" | b"sigpending64" => sigpending as *const () as usize,
        b"sigwait" | b"sigwait64" => sigwait as *const () as usize,
        b"sigwaitinfo" | b"sigwaitinfo64" => sigwaitinfo as *const () as usize,
        b"sigtimedwait" | b"sigtimedwait64" => sigtimedwait as *const () as usize,
        b"signalfd" => signalfd as *const () as usize,
        b"ppoll" | b"ppoll64" => ppoll as *const () as usize,
        b"pselect" | b"pselect64" => pselect as *const () as usize,
        b"epoll_pwait" | b"epoll_pwait64" => epoll_pwait as *const () as usize,
        b"setjmp" | b"_setjmp" => droiduin_ndk_setjmp as *const () as usize,
        b"sigsetjmp" => droiduin_ndk_sigsetjmp as *const () as usize,
        b"longjmp" | b"siglongjmp" | b"_longjmp" => droiduin_ndk_siglongjmp as *const () as usize,
        b"sys_signame" => &raw const SYS_SIGNAME as usize,
        b"sys_siglist" => &raw const SYS_SIGLIST as usize,
        _ => return None,
    })
}

/// Bionic's `const char* const sys_signame[NSIG]` / `sys_siglist[NSIG]`: null for signal 0
/// and the real-time signals.
#[repr(transparent)]
struct SigTable([*const c_char; 65]);

// SAFETY: read-only pointers to static strings.
unsafe impl Sync for SigTable {}

/// Signals 1 to 31 (x86_64 numbering): the name without `SIG`, and bionic's description.
const SIGNALS: [(&CStr, &CStr); 31] = [
    (c"HUP", c"Hangup"),
    (c"INT", c"Interrupt"),
    (c"QUIT", c"Quit"),
    (c"ILL", c"Illegal instruction"),
    (c"TRAP", c"Trap"),
    (c"ABRT", c"Aborted"),
    (c"BUS", c"Bus error"),
    (c"FPE", c"Floating point exception"),
    (c"KILL", c"Killed"),
    (c"USR1", c"User signal 1"),
    (c"SEGV", c"Segmentation fault"),
    (c"USR2", c"User signal 2"),
    (c"PIPE", c"Broken pipe"),
    (c"ALRM", c"Alarm clock"),
    (c"TERM", c"Terminated"),
    (c"STKFLT", c"Stack fault"),
    (c"CHLD", c"Child exited"),
    (c"CONT", c"Continue"),
    (c"STOP", c"Stopped (signal)"),
    (c"TSTP", c"Stopped"),
    (c"TTIN", c"Stopped (tty input)"),
    (c"TTOU", c"Stopped (tty output)"),
    (c"URG", c"Urgent I/O condition"),
    (c"XCPU", c"CPU time limit exceeded"),
    (c"XFSZ", c"File size limit exceeded"),
    (c"VTALRM", c"Virtual timer expired"),
    (c"PROF", c"Profiling timer expired"),
    (c"WINCH", c"Window size changed"),
    (c"IO", c"I/O possible"),
    (c"PWR", c"Power failure"),
    (c"SYS", c"Bad system call"),
];

const fn sig_table(description: bool) -> SigTable {
    let mut t = [std::ptr::null(); 65];
    let mut i = 0;
    while i < SIGNALS.len() {
        let (name, desc) = SIGNALS[i];
        t[i + 1] = if description { desc } else { name }.as_ptr();
        i += 1;
    }
    SigTable(t)
}

static SYS_SIGNAME: SigTable = sig_table(false);
static SYS_SIGLIST: SigTable = sig_table(true);

fn set_errno(e: c_int) -> c_int {
    // SAFETY: the calling thread's errno.
    unsafe { *::libc::__errno_location() = e };
    -1
}

/// The bit of signal `sig` (1..=64), or EINVAL.
fn bit(sig: c_int) -> Result<Set, c_int> {
    if (1..=64).contains(&sig) {
        Ok(1 << (sig - 1))
    } else {
        Err(set_errno(::libc::EINVAL))
    }
}

/// # Safety
/// `set` is null or a bionic `sigset_t`.
unsafe fn with_set(set: *mut Set, f: impl FnOnce(&mut Set) -> c_int) -> c_int {
    // SAFETY: per the contract.
    match unsafe { set.as_mut() } {
        Some(s) => f(s),
        None => set_errno(::libc::EINVAL),
    }
}

unsafe extern "C" fn emptyset(set: *mut Set) -> c_int {
    // SAFETY: the caller's set.
    unsafe {
        with_set(set, |s| {
            *s = 0;
            0
        })
    }
}

unsafe extern "C" fn fillset(set: *mut Set) -> c_int {
    // SAFETY: the caller's set.
    unsafe {
        with_set(set, |s| {
            *s = !0;
            0
        })
    }
}

unsafe extern "C" fn addset(set: *mut Set, sig: c_int) -> c_int {
    // SAFETY: the caller's set.
    unsafe {
        with_set(set, |s| match bit(sig) {
            Ok(b) => {
                *s |= b;
                0
            }
            Err(e) => e,
        })
    }
}

unsafe extern "C" fn delset(set: *mut Set, sig: c_int) -> c_int {
    // SAFETY: the caller's set.
    unsafe {
        with_set(set, |s| match bit(sig) {
            Ok(b) => {
                *s &= !b;
                0
            }
            Err(e) => e,
        })
    }
}

unsafe extern "C" fn ismember(set: *const Set, sig: c_int) -> c_int {
    // SAFETY: the caller's set.
    unsafe {
        with_set(set.cast_mut(), |s| match bit(sig) {
            Ok(b) => (*s & b != 0) as c_int,
            Err(e) => e,
        })
    }
}

/// A bionic set widened to glibc's.
pub(super) fn wide(set: Set) -> sigset_t {
    // SAFETY: sigset_t is plain bytes; zero is the empty set.
    let mut w: sigset_t = unsafe { std::mem::zeroed() };
    // SAFETY: glibc's sigset_t starts with the kernel's 64-bit word.
    unsafe { *(&raw mut w).cast::<Set>() = set };
    w
}

/// glibc's set narrowed to bionic's.
pub(super) fn narrow(set: &sigset_t) -> Set {
    // SAFETY: as in `wide`.
    unsafe { *std::ptr::from_ref(set).cast::<Set>() }
}

/// `set` widened, or null for null.
///
/// # Safety
/// `set` is null or a bionic set.
unsafe fn wide_ptr(set: *const Set, out: &mut sigset_t) -> *const sigset_t {
    if set.is_null() {
        return std::ptr::null();
    }
    // SAFETY: per the contract.
    *out = wide(unsafe { *set });
    out
}

/// # Safety
/// `act`/`old` are null or bionic `struct sigaction`s.
unsafe extern "C" fn sigaction(sig: c_int, act: *const Sigaction, old: *mut Sigaction) -> c_int {
    // The JVM's own signals chain behind its handler (`jvm_signals`).
    // SAFETY: per the contract.
    if let Some(r) = super::jvm_signals::sigaction(sig, unsafe { act.as_ref() }, old) {
        return r;
    }
    // SAFETY: zeroed is a valid glibc sigaction.
    let mut g_act: ::libc::sigaction = unsafe { std::mem::zeroed() };
    // SAFETY: as above.
    let mut g_old: ::libc::sigaction = unsafe { std::mem::zeroed() };
    // SAFETY: per the contract.
    let act = unsafe { act.as_ref() };
    if let Some(a) = act {
        g_act.sa_sigaction = a.handler;
        g_act.sa_mask = wide(a.mask);
        // glibc installs its own restorer and sets SA_RESTORER itself.
        g_act.sa_flags = a.flags & !SA_RESTORER;
    }
    // SAFETY: valid glibc structs or null.
    let r = unsafe {
        ::libc::sigaction(
            sig,
            act.map_or(std::ptr::null(), |_| &g_act),
            if old.is_null() {
                std::ptr::null_mut()
            } else {
                &mut g_old
            },
        )
    };
    // SAFETY: per the contract.
    if let (0, Some(o)) = (r, unsafe { old.as_mut() }) {
        *o = Sigaction {
            flags: g_old.sa_flags,
            handler: g_old.sa_sigaction,
            mask: narrow(&g_old.sa_mask),
            restorer: g_old.sa_restorer.map_or(0, |f| f as usize),
        };
    }
    r
}

/// # Safety
/// `set`/`old` are null or bionic sets.
unsafe extern "C" fn sigprocmask(how: c_int, set: *const Set, old: *mut Set) -> c_int {
    // SAFETY: per the contract.
    let r = unsafe { pthread_sigmask(how, set, old) };
    if r == 0 { 0 } else { set_errno(r) }
}

/// Signals the JVM handles stay unblocked ([`super::jvm_signals::claimed`]).
///
/// # Safety
/// As [`sigprocmask`]; returns an error number.
unsafe extern "C" fn pthread_sigmask(how: c_int, set: *const Set, old: *mut Set) -> c_int {
    super::jvm_signals::rearm();
    // SAFETY: zeroed is the empty set.
    let (mut s, mut o): (sigset_t, sigset_t) = unsafe { (std::mem::zeroed(), std::mem::zeroed()) };
    let kept: Set;
    let set = if !set.is_null() && (how == ::libc::SIG_BLOCK || how == ::libc::SIG_SETMASK) {
        // SAFETY: per the contract.
        kept = unsafe { *set } & !super::jvm_signals::claimed();
        &raw const kept
    } else {
        set
    };
    // SAFETY: per the contract (or `kept`).
    let sp = unsafe { wide_ptr(set, &mut s) };
    let op = if old.is_null() {
        std::ptr::null_mut()
    } else {
        &raw mut o
    };
    // SAFETY: glibc sets or null.
    let r = unsafe { ::libc::pthread_sigmask(how, sp, op) };
    if r == 0 && !old.is_null() {
        // SAFETY: per the contract.
        unsafe { *old = narrow(&o) };
    }
    r
}

/// # Safety
/// `mask` is a bionic set.
unsafe extern "C" fn sigsuspend(mask: *const Set) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::sigsuspend(wide_ptr(mask, &mut s))
    }
}

/// # Safety
/// `out` is a bionic set.
unsafe extern "C" fn sigpending(out: *mut Set) -> c_int {
    // SAFETY: zeroed is the empty set.
    let mut s: sigset_t = unsafe { std::mem::zeroed() };
    // SAFETY: a glibc set.
    let r = unsafe { ::libc::sigpending(&mut s) };
    if r == 0 {
        // SAFETY: per the contract.
        unsafe {
            with_set(out, |o| {
                *o = narrow(&s);
                0
            })
        }
    } else {
        r
    }
}

/// # Safety
/// `set` is a bionic set, `sig` writable.
unsafe extern "C" fn sigwait(set: *const Set, sig: *mut c_int) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::sigwait(wide_ptr(set, &mut s), sig)
    }
}

/// # Safety
/// `set` is a bionic set; `info` null or a `siginfo_t` (the kernel's layout on both).
unsafe extern "C" fn sigwaitinfo(set: *const Set, info: *mut ::libc::siginfo_t) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::sigwaitinfo(wide_ptr(set, &mut s), info)
    }
}

/// # Safety
/// As [`sigwaitinfo`]; `ts` null or a timespec.
unsafe extern "C" fn sigtimedwait(
    set: *const Set,
    info: *mut ::libc::siginfo_t,
    ts: *const timespec,
) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::sigtimedwait(wide_ptr(set, &mut s), info, ts)
    }
}

/// # Safety
/// `mask` is a bionic set.
unsafe extern "C" fn signalfd(fd: c_int, mask: *const Set, flags: c_int) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::signalfd(fd, wide_ptr(mask, &mut s), flags)
    }
}

/// Bionic's `signal`: [`sigaction`] with `SA_RESTART`, so the JVM's signals chain as there.
extern "C" fn signal(sig: c_int, handler: usize) -> usize {
    let act = Sigaction {
        flags: ::libc::SA_RESTART,
        handler,
        mask: 0,
        restorer: 0,
    };
    let mut old = Sigaction {
        flags: 0,
        handler: 0,
        mask: 0,
        restorer: 0,
    };
    // SAFETY: valid bionic structs.
    if unsafe { sigaction(sig, &act, &mut old) } == -1 {
        ::libc::SIG_ERR
    } else {
        old.handler
    }
}

/// # Safety
/// As `ppoll`, with a bionic set (or null).
unsafe extern "C" fn ppoll(
    fds: *mut ::libc::pollfd,
    n: ::libc::nfds_t,
    ts: *const timespec,
    mask: *const Set,
) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::ppoll(fds, n, ts, wide_ptr(mask, &mut s))
    }
}

/// # Safety
/// As `pselect`, with a bionic set (or null).
unsafe extern "C" fn pselect(
    n: c_int,
    r: *mut ::libc::fd_set,
    w: *mut ::libc::fd_set,
    e: *mut ::libc::fd_set,
    ts: *const timespec,
    mask: *const Set,
) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::pselect(n, r, w, e, ts, wide_ptr(mask, &mut s))
    }
}

/// # Safety
/// As `epoll_pwait`, with a bionic set (or null).
unsafe extern "C" fn epoll_pwait(
    fd: c_int,
    events: *mut ::libc::epoll_event,
    max: c_int,
    timeout: c_int,
    mask: *const Set,
) -> c_int {
    // SAFETY: zeroed is the empty set; per the contract.
    unsafe {
        let mut s = std::mem::zeroed();
        ::libc::epoll_pwait(fd, events, max, timeout, wide_ptr(mask, &mut s))
    }
}

unsafe extern "C" {
    fn _setjmp(env: *mut c_void) -> c_int;
    fn longjmp(env: *mut c_void, val: c_int) -> !;
}

// rt_sigprocmask is syscall 14; the kernel's set is 8 bytes. Byte 68 of the buffer is our
// "mask saved" flag, byte 72 the mask (glibc's `_setjmp` writes bytes 0..68).
#[cfg(target_arch = "x86_64")]
std::arch::global_asm!(
    ".globl droiduin_ndk_setjmp",
    ".hidden droiduin_ndk_setjmp",
    "droiduin_ndk_setjmp:",
    "mov dword ptr [rdi + 68], 0",
    "jmp {setjmp}",
    ".globl droiduin_ndk_sigsetjmp",
    ".hidden droiduin_ndk_sigsetjmp",
    "droiduin_ndk_sigsetjmp:",
    "mov dword ptr [rdi + 68], esi",
    "test esi, esi",
    "jz 1f",
    "push rdi",
    "push rsi",
    "lea rdx, [rdi + 72]",
    "xor esi, esi",
    "xor edi, edi",
    "mov r10d, 8",
    "mov eax, 14",
    "syscall",
    "pop rsi",
    "pop rdi",
    "1:",
    "jmp {setjmp}",
    ".globl droiduin_ndk_siglongjmp",
    ".hidden droiduin_ndk_siglongjmp",
    "droiduin_ndk_siglongjmp:",
    "cmp dword ptr [rdi + 68], 0",
    "je 2f",
    "push rdi",
    "push rsi",
    "lea rsi, [rdi + 72]",
    "mov edi, 2",
    "xor edx, edx",
    "mov r10d, 8",
    "mov eax, 14",
    "syscall",
    "pop rsi",
    "pop rdi",
    "2:",
    "jmp {longjmp}",
    // sigprocmask realigns the stack first: breakpad's x86_64 getcontext (assembly) calls
    // it with the stack 8 bytes off the ABI's 16-byte alignment, which bionic's C version
    // tolerates and ours (SSE stores to the stack) does not.
    ".globl droiduin_ndk_sigprocmask",
    ".hidden droiduin_ndk_sigprocmask",
    "droiduin_ndk_sigprocmask:",
    "push rbp",
    "mov rbp, rsp",
    "and rsp, -16",
    "call {sigprocmask}",
    "leave",
    "ret",
    setjmp = sym _setjmp,
    longjmp = sym longjmp,
    sigprocmask = sym sigprocmask,
);

// rt_sigprocmask is syscall 135; the kernel's set is 8 bytes. Byte 180 of the buffer is our
// "mask saved" flag, byte 184 the mask (glibc's `_setjmp` writes bytes 0..180). Syscalls
// preserve every register but x0. The stack is always 16-byte aligned on AArch64, so
// sigprocmask needs no realignment.
#[cfg(target_arch = "aarch64")]
std::arch::global_asm!(
    ".globl droiduin_ndk_setjmp",
    ".hidden droiduin_ndk_setjmp",
    "droiduin_ndk_setjmp:",
    "str wzr, [x0, #180]",
    "b {setjmp}",
    ".globl droiduin_ndk_sigsetjmp",
    ".hidden droiduin_ndk_sigsetjmp",
    "droiduin_ndk_sigsetjmp:",
    "str w1, [x0, #180]",
    "cbz w1, 1f",
    "mov x9, x0",
    "add x2, x0, #184",
    "mov x0, #0",
    "mov x1, #0",
    "mov x3, #8",
    "mov x8, #135",
    "svc #0",
    "mov x0, x9",
    "1:",
    "b {setjmp}",
    ".globl droiduin_ndk_siglongjmp",
    ".hidden droiduin_ndk_siglongjmp",
    "droiduin_ndk_siglongjmp:",
    "ldr w9, [x0, #180]",
    "cbz w9, 2f",
    "mov x9, x0",
    "mov x10, x1",
    "add x1, x0, #184",
    "mov x0, #2",
    "mov x2, #0",
    "mov x3, #8",
    "mov x8, #135",
    "svc #0",
    "mov x0, x9",
    "mov x1, x10",
    "2:",
    "b {longjmp}",
    ".globl droiduin_ndk_sigprocmask",
    ".hidden droiduin_ndk_sigprocmask",
    "droiduin_ndk_sigprocmask:",
    "b {sigprocmask}",
    setjmp = sym _setjmp,
    longjmp = sym longjmp,
    sigprocmask = sym sigprocmask,
);

unsafe extern "C" {
    fn droiduin_ndk_setjmp();
    fn droiduin_ndk_sigsetjmp();
    fn droiduin_ndk_siglongjmp();
    fn droiduin_ndk_sigprocmask();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn signal_tables_follow_the_signal_numbers() {
        // SAFETY: the tables are 65 pointers, null or static strings.
        let at = |table: &[u8], sig: usize| unsafe {
            let p = *(lookup(table).unwrap() as *const *const c_char).add(sig);
            (!p.is_null()).then(|| CStr::from_ptr(p).to_str().unwrap())
        };
        assert_eq!(at(b"sys_signame", ::libc::SIGSEGV as usize), Some("SEGV"));
        assert_eq!(at(b"sys_signame", ::libc::SIGSYS as usize), Some("SYS"));
        assert_eq!(
            at(b"sys_siglist", ::libc::SIGWINCH as usize),
            Some("Window size changed")
        );
        assert_eq!(at(b"sys_signame", 0), None);
        assert_eq!(at(b"sys_signame", 34), None);
    }

    #[cfg(target_arch = "x86_64")]
    #[test]
    fn sigprocmask_takes_a_stack_off_alignment() {
        let mut old: Set = 0;
        let r: u64;
        // SAFETY: calls sigprocmask(SIG_BLOCK, NULL, &old) with rsp 8 bytes off 16-byte
        // alignment at the call, as breakpad's getcontext does; rsp is restored after.
        unsafe {
            std::arch::asm!(
                "mov r12, rsp",
                "and rsp, -16",
                "sub rsp, 8",
                "call {f}",
                "mov rsp, r12",
                f = sym droiduin_ndk_sigprocmask,
                inout("rdi") 0u64 => _,
                inout("rsi") 0u64 => _,
                inout("rdx") &raw mut old => _,
                out("r12") _,
                lateout("rax") r,
                clobber_abi("C"),
            );
        }
        assert_eq!(r as c_int, 0);
        let mut cur: sigset_t = unsafe { std::mem::zeroed() };
        // SAFETY: querying this thread's mask.
        unsafe { ::libc::pthread_sigmask(::libc::SIG_BLOCK, std::ptr::null(), &mut cur) };
        assert_eq!(old, narrow(&cur));
    }

    #[test]
    fn sets_are_one_word() {
        let mut s: Set = 7;
        // SAFETY: a local set.
        unsafe {
            assert_eq!(emptyset(&mut s), 0);
            assert_eq!(addset(&mut s, ::libc::SIGUSR1), 0);
            assert_eq!(addset(&mut s, 64), 0);
            assert_eq!(addset(&mut s, 65), -1);
            assert_eq!(ismember(&s, ::libc::SIGUSR1), 1);
            assert_eq!(ismember(&s, ::libc::SIGUSR2), 0);
        }
        assert_eq!(s, (1 << (::libc::SIGUSR1 - 1)) | (1 << 63));
        assert_eq!(narrow(&wide(s)), s);
    }

    #[test]
    fn signal_goes_through_sigaction() {
        extern "C" fn handler(_: c_int) {}
        let h = handler as *const () as usize;
        // SIGWINCH is ignored by default and unused by the test runner.
        assert_eq!(signal(::libc::SIGWINCH, h), ::libc::SIG_DFL);
        assert_eq!(signal(::libc::SIGWINCH, ::libc::SIG_DFL), h);
        assert_eq!(signal(0, h), ::libc::SIG_ERR);
    }

    #[test]
    fn sigaction_and_masks_translate() {
        extern "C" fn handler(_: c_int) {}
        let act = Sigaction {
            flags: ::libc::SA_RESTART,
            handler: handler as *const () as usize,
            mask: 1 << (::libc::SIGUSR2 - 1),
            restorer: 0,
        };
        let mut old = Sigaction {
            flags: 0,
            handler: 0,
            mask: 0,
            restorer: 0,
        };
        // SAFETY: valid structs; SIGURG is ignored by default and unused by the test runner.
        unsafe {
            assert_eq!(sigaction(::libc::SIGURG, &act, std::ptr::null_mut()), 0);
            assert_eq!(sigaction(::libc::SIGURG, std::ptr::null(), &mut old), 0);
            ::libc::signal(::libc::SIGURG, ::libc::SIG_DFL);
        }
        assert_eq!(old.handler, act.handler);
        assert_eq!(old.mask, act.mask);
        assert_ne!(old.flags & ::libc::SA_RESTART, 0);
        let block: Set = 1 << (::libc::SIGURG - 1);
        let mut prev: Set = 0;
        let mut now: Set = 0;
        // SAFETY: valid sets; the mask is restored.
        unsafe {
            assert_eq!(pthread_sigmask(::libc::SIG_BLOCK, &block, &mut prev), 0);
            assert_eq!(pthread_sigmask(::libc::SIG_SETMASK, &prev, &mut now), 0);
        }
        assert_ne!(now & block, 0);
    }

    #[test]
    fn siglongjmp_restores_the_saved_mask() {
        type SetJmp = unsafe extern "C" fn(*mut c_void, c_int) -> c_int;
        type LongJmp = unsafe extern "C" fn(*mut c_void, c_int) -> !;
        // SAFETY: the assembly entries have these C signatures.
        let (sj, lj): (SetJmp, LongJmp) = unsafe {
            (
                std::mem::transmute::<*const (), SetJmp>(droiduin_ndk_sigsetjmp as *const ()),
                std::mem::transmute::<*const (), LongJmp>(droiduin_ndk_siglongjmp as *const ()),
            )
        };
        // Bionic's sigjmp_buf: 96 bytes on x86_64, 256 on arm64.
        let mut buf = [0u64; if cfg!(target_arch = "x86_64") { 12 } else { 32 }];
        let usr = 1u64 << (::libc::SIGUSR2 - 1);
        let mut mask: Set = 0;
        // SAFETY: a bionic-sized buffer; the jump returns into this frame, which is still live,
        // and only plain integers are live across it. The mask is restored by siglongjmp.
        unsafe {
            if std::hint::black_box(sj(buf.as_mut_ptr().cast(), 1)) == 0 {
                pthread_sigmask(::libc::SIG_BLOCK, &usr, std::ptr::null_mut());
                lj(buf.as_mut_ptr().cast(), 5);
            }
            pthread_sigmask(::libc::SIG_BLOCK, std::ptr::null(), &mut mask);
        }
        assert_eq!(mask & usr, 0);
    }
}
