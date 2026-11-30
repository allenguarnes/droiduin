//! Native crash handlers next to the JVM's signal handlers. HotSpot handles SIGSEGV, SIGBUS,
//! SIGFPE, SIGILL and SIGTRAP itself (implicit null checks, stack banging, safepoint polls,
//! uncommon traps) and dies on any it doesn't expect; on Android, ART's sigchain keeps its
//! handlers first in the same way. NDK libraries (breakpad, Profilo, lacrima) install their
//! own handlers for those signals: installed for real, they would see every one of the JVM's
//! faults.
//!
//! So the first time an NDK library sets one of these signals while the JVM's handler is
//! installed, the JVM's action is saved and a dispatcher takes its place; the library's
//! action is only recorded (and reported back as the old action, starting with the JVM's).
//! The dispatcher hands a signal to the library's handler when it was sent by a process or
//! thread (`si_code <= 0`), or when the faulting instruction is outside the JVM's code cache
//! and is a trap instruction (see [`is_trap`]) or in a library our loader mapped; it hands
//! it to the JVM's handler otherwise (and when the library's action is `SIG_DFL`, so the JVM
//! reports the crash). The library's `sa_mask` is not applied; `SA_RESETHAND` is.
//!
//! The code cache (JIT-compiled code and stubs, [`CodeCache`]) is the JVM's alone: it traps
//! there on purpose. HotSpot deoptimizes a compiled method that is still on a stack by
//! writing its deoptimization instruction (`0f ff 00`, a SIGILL) over the method's call
//! returns, so a thread returning into it lands in the JVM's handler. Instagram's breakpad
//! wrote a minidump for each one it was handed, and its main thread hung after one at exit.
//!
//! As ART's sigchain keeps the signals it claims, these signals cannot be blocked
//! ([`claimed`]): NDK code that blocks every signal (`sigfillset`, then `pthread_sigmask`;
//! Hermes, absl and Meta's thread setup do) and then runs a trap-hooked function would
//! otherwise be killed by the kernel instead of reaching the hook's handler, and would take
//! the JVM's own null checks with it.
//!
//! A library that resets these signals with raw syscalls (Meta's ForkJail in its forked
//! children) gets the dispatcher back at its next `sigprocmask`, so trap hooks keep working
//! while everything else takes the default action ([`rearm`]).
//!
//! The arm64 bridge (`crate::arm64_bridge`) sets its host actions through the same record
//! ([`bridge_sigaction`]), glibc structs instead of bionic ones: its runtime's handlers stand
//! where a library's would, and take a fault the runtime says is the guest's
//! (`arm64_bridge::is_guest_fault`: translated code, or a guest memory access) as they take
//! one in a loaded library. The guest never sees the JVM's handlers as old actions.
//!
//! Spec reference: bionic `libc/include/bits/signal_types.h`; ART `sigchainlib/sigchain.cc`
//! @ android-15.0.0_r36 (the behavior emulated); HotSpot `NativeDeoptInstruction`
//! (`nativeInst_x86.hpp`) and the serviceability agent's `gHotSpotVMStructs` table
//! (`vmStructs.cpp`), which names `CodeCache::_low_bound` and `_high_bound`.

use std::{
    ffi::{CStr, c_int, c_void},
    sync::{
        Mutex,
        atomic::{AtomicBool, AtomicI32, AtomicU64, AtomicUsize, Ordering},
    },
};

use super::signal::{Sigaction, narrow, wide};

/// The signals the JVM handles itself.
const JVM_SIGNALS: [c_int; 5] = [
    ::libc::SIGSEGV,
    ::libc::SIGBUS,
    ::libc::SIGFPE,
    ::libc::SIGILL,
    ::libc::SIGTRAP,
];

/// One signal's saved JVM handler and recorded library action, read by [`dispatch`].
struct Slot {
    installed: AtomicBool,
    /// The action was reset to `SIG_DFL` behind our back and [`rearm`] put the dispatcher
    /// back: only traps go to the library's handler, everything else dies by default.
    reset: AtomicBool,
    jvm_handler: AtomicUsize,
    app_handler: AtomicUsize,
    app_flags: AtomicI32,
    app_mask: AtomicU64,
}

static SLOTS: [Slot; JVM_SIGNALS.len()] = [const {
    Slot {
        installed: AtomicBool::new(false),
        reset: AtomicBool::new(false),
        jvm_handler: AtomicUsize::new(0),
        app_handler: AtomicUsize::new(0),
        app_flags: AtomicI32::new(0),
        app_mask: AtomicU64::new(0),
    }
}; JVM_SIGNALS.len()];

/// Whether the JVM's handlers are installed, once seen (they stay).
static JVM_PRESENT: AtomicBool = AtomicBool::new(false);

/// Serializes [`sigaction`] calls (never taken in a signal handler).
static SETUP: Mutex<()> = Mutex::new(());

fn slot(sig: c_int) -> Option<&'static Slot> {
    JVM_SIGNALS
        .iter()
        .position(|&s| s == sig)
        .map(|i| &SLOTS[i])
}

/// Is `handler` a function in the JVM (`libjvm.so`)?
fn is_jvm_handler(handler: usize) -> bool {
    jvm_library(handler).is_some()
}

/// The path of the `libjvm.so` that `handler` is a function of.
fn jvm_library(handler: usize) -> Option<&'static CStr> {
    if handler <= 1 {
        return None; // SIG_DFL, SIG_IGN
    }
    // SAFETY: an all-zero Dl_info is valid; dladdr fills it.
    let mut info: ::libc::Dl_info = unsafe { std::mem::zeroed() };
    // SAFETY: dladdr only reads the address.
    if unsafe { ::libc::dladdr(handler as *const c_void, &mut info) } == 0
        || info.dli_fname.is_null()
    {
        return None;
    }
    // SAFETY: dladdr returned a NUL-terminated path, owned by the loader for as long as the
    // library stays loaded (the JVM never unloads).
    let path = unsafe { CStr::from_ptr(info.dli_fname) };
    path.to_bytes().ends_with(b"libjvm.so").then_some(path)
}

/// The JVM's code cache, `[low, high)`: where HotSpot puts JIT-compiled code and its stubs,
/// one reservation made at startup that never moves. Read once, when the dispatcher first
/// goes in; empty when HotSpot's table does not have it.
struct CodeCache {
    low: AtomicUsize,
    high: AtomicUsize,
}

static CODE_CACHE: CodeCache = CodeCache {
    low: AtomicUsize::new(0),
    high: AtomicUsize::new(0),
};

impl CodeCache {
    fn contains(&self, pc: usize) -> bool {
        pc >= self.low.load(Ordering::Relaxed) && pc < self.high.load(Ordering::Relaxed)
    }

    /// Reads the bounds from the `libjvm.so` at `path`, once. Under [`SETUP`].
    fn locate(&self, path: &CStr) {
        if self.high.load(Ordering::Relaxed) != 0 {
            return;
        }
        // SAFETY: RTLD_NOLOAD only takes a reference on the library already loaded.
        let lib = unsafe { ::libc::dlopen(path.as_ptr(), ::libc::RTLD_NOLOAD | ::libc::RTLD_LAZY) };
        if lib.is_null() {
            eprintln!("W/droiduin: the JVM's code cache is unknown: {path:?} not loaded");
            return;
        }
        // SAFETY: `lib` is HotSpot's libjvm.so, whose table the function reads.
        match unsafe { code_cache_bounds(lib) } {
            Some((low, high)) => {
                self.low.store(low, Ordering::Relaxed);
                self.high.store(high, Ordering::Relaxed);
            }
            None => eprintln!("W/droiduin: the JVM's code cache is unknown: not in its VM structs"),
        }
        // SAFETY: drops the reference dlopen took.
        unsafe { ::libc::dlclose(lib) };
    }
}

/// `CodeCache::_low_bound` and `_high_bound` from HotSpot's `gHotSpotVMStructs`, the table
/// of static fields it exports for its serviceability agent: entries of a type name, a field
/// name, a static flag and the field's address at offsets exported beside it, ending at a
/// null type name.
///
/// # Safety
/// `lib` is a handle of HotSpot's `libjvm.so`.
unsafe fn code_cache_bounds(lib: *mut c_void) -> Option<(usize, usize)> {
    let sym = |name: &CStr| {
        // SAFETY: dlsym on a live handle.
        let p = unsafe { ::libc::dlsym(lib, name.as_ptr()) };
        (!p.is_null()).then_some(p)
    };
    // SAFETY: HotSpot exports these as uint64_t variables.
    let offset = |name: &CStr| sym(name).map(|p| unsafe { *p.cast::<u64>() } as usize);
    let stride = offset(c"gHotSpotVMStructEntryArrayStride")?;
    let type_name = offset(c"gHotSpotVMStructEntryTypeNameOffset")?;
    let field_name = offset(c"gHotSpotVMStructEntryFieldNameOffset")?;
    let is_static = offset(c"gHotSpotVMStructEntryIsStaticOffset")?;
    let address = offset(c"gHotSpotVMStructEntryAddressOffset")?;
    // SAFETY: `gHotSpotVMStructs` is a pointer to the table.
    let mut entry = unsafe { *sym(c"gHotSpotVMStructs")?.cast::<*const u8>() };
    if entry.is_null() || stride == 0 {
        return None;
    }
    let (mut low, mut high) = (None, None);
    // SAFETY: entries as the exported offsets describe them, up to the terminating one;
    // names are C strings and a static entry's address points at the field.
    unsafe {
        loop {
            let ty = *entry.add(type_name).cast::<*const ::libc::c_char>();
            if ty.is_null() {
                break;
            }
            if CStr::from_ptr(ty) == c"CodeCache" && *entry.add(is_static).cast::<i32>() != 0 {
                let field = CStr::from_ptr(*entry.add(field_name).cast::<*const ::libc::c_char>());
                let value = *entry.add(address).cast::<*const usize>();
                match field.to_bytes() {
                    b"_low_bound" => low = Some(*value),
                    b"_high_bound" => high = Some(*value),
                    _ => {}
                }
            }
            entry = entry.add(stride);
        }
    }
    let (low, high) = (low?, high?);
    (low < high).then_some((low, high))
}

/// The signals a thread may not block, as a bionic set: the JVM's when it handles them (ART's
/// sigchain drops the signals it claims from `SIG_BLOCK` and `SIG_SETMASK` sets the same
/// way), else none.
pub(crate) fn claimed() -> u64 {
    if !JVM_PRESENT.load(Ordering::Relaxed) {
        // SAFETY: zeroed is a valid glibc sigaction; the query only fills it.
        let mut cur: ::libc::sigaction = unsafe { std::mem::zeroed() };
        // SAFETY: querying the current action.
        let ok = unsafe { ::libc::sigaction(::libc::SIGSEGV, std::ptr::null(), &mut cur) } == 0;
        if !ok
            || !(is_jvm_handler(cur.sa_sigaction)
                || cur.sa_sigaction == dispatch as *const () as usize)
        {
            return 0;
        }
        JVM_PRESENT.store(true, Ordering::Relaxed);
    }
    JVM_SIGNALS.iter().fold(0, |set, &s| set | 1 << (s - 1))
}

/// The bionic `sigaction` for one of the JVM's signals once the JVM handles it: records
/// `act` instead of installing it and reports the recorded action in `old`. `None` when
/// `sig` is not one of them or the JVM's handler isn't installed (no JVM in the process):
/// the caller installs as usual.
pub(super) fn sigaction(sig: c_int, act: Option<&Sigaction>, old: *mut Sigaction) -> Option<c_int> {
    let slot = slot(sig)?;
    let _guard = SETUP.lock().unwrap_or_else(|e| e.into_inner());
    if !slot.installed.load(Ordering::Acquire) {
        // SAFETY: zeroed is a valid glibc sigaction; the query only fills it.
        let mut cur: ::libc::sigaction = unsafe { std::mem::zeroed() };
        // SAFETY: querying the current action.
        if unsafe { ::libc::sigaction(sig, std::ptr::null(), &mut cur) } != 0 {
            return None;
        }
        CODE_CACHE.locate(jvm_library(cur.sa_sigaction)?);
        slot.jvm_handler.store(cur.sa_sigaction, Ordering::Relaxed);
        slot.app_handler.store(cur.sa_sigaction, Ordering::Relaxed);
        slot.app_flags.store(cur.sa_flags, Ordering::Relaxed);
        slot.app_mask.store(narrow(&cur.sa_mask), Ordering::Relaxed);
        let mut ours = cur;
        ours.sa_sigaction = dispatch as *const () as usize;
        ours.sa_flags |= ::libc::SA_SIGINFO;
        slot.installed.store(true, Ordering::Release);
        // SAFETY: installing the dispatcher with the JVM's mask and flags.
        if unsafe { ::libc::sigaction(sig, &ours, std::ptr::null_mut()) } != 0 {
            slot.installed.store(false, Ordering::Release);
            return Some(-1);
        }
    }
    // SAFETY: the caller's struct, or null.
    if let Some(o) = unsafe { old.as_mut() } {
        *o = Sigaction {
            flags: slot.app_flags.load(Ordering::Relaxed),
            handler: slot.app_handler.load(Ordering::Relaxed),
            mask: slot.app_mask.load(Ordering::Relaxed),
            restorer: 0,
        };
    }
    if let Some(a) = act {
        slot.app_flags.store(a.flags, Ordering::Relaxed);
        slot.app_mask.store(a.mask, Ordering::Relaxed);
        slot.app_handler.store(a.handler, Ordering::Release);
        slot.reset.store(false, Ordering::Release);
    }
    Some(0)
}

/// The arm64 bridge's host `sigaction` (`droiduin_bridge_sigaction_fn`, glibc structs): the
/// JVM's signals chain behind its handler as through [`sigaction`], others are set directly.
/// An old action that is the JVM's handler is reported as what it means to the guest, which
/// must never call or reinstall it (it reads a host context): the default action, or ignoring
/// the signal for SIGPIPE and SIGXFSZ, which HotSpot's handler ignores.
///
/// # Safety
/// `act`/`old` are null or glibc `struct sigaction`s.
pub(crate) unsafe extern "C" fn bridge_sigaction(
    sig: c_int,
    act: *const ::libc::sigaction,
    old: *mut ::libc::sigaction,
) -> c_int {
    // SAFETY: per the contract.
    let act = unsafe { act.as_ref() }.map(|a| Sigaction {
        flags: a.sa_flags,
        handler: a.sa_sigaction,
        mask: narrow(&a.sa_mask),
        restorer: 0,
    });
    let mut prev = Sigaction {
        flags: 0,
        handler: 0,
        mask: 0,
        restorer: 0,
    };
    let r = match sigaction(sig, act.as_ref(), &mut prev) {
        Some(r) => r,
        None => {
            // SAFETY: zeroed is a valid glibc sigaction.
            let mut g_act: ::libc::sigaction = unsafe { std::mem::zeroed() };
            // SAFETY: as above.
            let mut g_old: ::libc::sigaction = unsafe { std::mem::zeroed() };
            if let Some(a) = &act {
                g_act.sa_sigaction = a.handler;
                g_act.sa_mask = wide(a.mask);
                g_act.sa_flags = a.flags;
            }
            // SAFETY: valid glibc structs or null.
            let r = unsafe {
                ::libc::sigaction(
                    sig,
                    act.as_ref().map_or(std::ptr::null(), |_| &g_act),
                    &mut g_old,
                )
            };
            prev = Sigaction {
                flags: g_old.sa_flags,
                handler: g_old.sa_sigaction,
                mask: narrow(&g_old.sa_mask),
                restorer: 0,
            };
            r
        }
    };
    // SAFETY: per the contract.
    if let (0, Some(o)) = (r, unsafe { old.as_mut() }) {
        if is_jvm_handler(prev.handler) {
            prev.handler = match sig {
                ::libc::SIGPIPE | ::libc::SIGXFSZ => ::libc::SIG_IGN,
                _ => ::libc::SIG_DFL,
            };
            prev.flags &= !::libc::SA_SIGINFO;
        }
        // SAFETY: zeroed is a valid glibc sigaction.
        *o = unsafe { std::mem::zeroed() };
        o.sa_sigaction = prev.handler;
        o.sa_flags = prev.flags;
        o.sa_mask = wide(prev.mask);
    }
    r
}

/// Puts the dispatcher back where a library reset one of these signals to `SIG_DFL` with a
/// raw `rt_sigaction` syscall, which never reaches [`sigaction`]. Meta's ForkJail does that
/// in its forked children (raw `clone`, every signal reset, the mask restored through
/// `sigprocmask`, then the job), while Meta's trap hooks stay patched into the child's copy
/// of the code: a hooked function (Instagram's GPU query child calls the `dlopen` shim)
/// would be fatal there. So the dispatcher returns in a reset mode ([`Slot::reset`]): traps
/// still reach the hook's handler, every other signal takes the default action the library
/// asked for. Called from the `sigprocmask` shims; lock-free, as a forked child may have
/// been copied while another thread held a lock.
pub(super) fn rearm() {
    for (&sig, slot) in JVM_SIGNALS.iter().zip(&SLOTS) {
        if !slot.installed.load(Ordering::Acquire) || slot.reset.load(Ordering::Acquire) {
            continue;
        }
        // SAFETY: zeroed is a valid glibc sigaction; the query only fills it.
        let mut cur: ::libc::sigaction = unsafe { std::mem::zeroed() };
        // SAFETY: querying the current action.
        if unsafe { ::libc::sigaction(sig, std::ptr::null(), &mut cur) } != 0
            || cur.sa_sigaction != ::libc::SIG_DFL
        {
            continue;
        }
        slot.reset.store(true, Ordering::Release);
        let mut ours = cur;
        ours.sa_sigaction = dispatch as *const () as usize;
        ours.sa_flags = ::libc::SA_SIGINFO | ::libc::SA_ONSTACK | ::libc::SA_RESTART;
        // SAFETY: installing the dispatcher with an empty mask.
        if unsafe { ::libc::sigaction(sig, &ours, std::ptr::null_mut()) } != 0 {
            slot.reset.store(false, Ordering::Release);
        }
    }
}

/// The default action for a signal [`rearm`] took over: `SIG_DFL` again, and a sent signal
/// sent again (a fault repeats when the handler returns).
///
/// # Safety
/// In a signal handler for `sig`, with `code` its `si_code`.
unsafe fn take_default(sig: c_int, code: c_int) {
    // SAFETY: zeroed is a SIG_DFL action with an empty mask.
    let dfl: ::libc::sigaction = unsafe { std::mem::zeroed() };
    // SAFETY: async-signal-safe syscalls; the signal stays blocked until the handler returns.
    unsafe {
        ::libc::sigaction(sig, &dfl, std::ptr::null_mut());
        if code <= 0 {
            ::libc::raise(sig);
        }
    }
}

/// The faulting instruction's address in a signal's context.
///
/// # Safety
/// `uc` is the `ucontext_t*` the kernel passed to a handler.
unsafe fn fault_pc(uc: *mut c_void) -> usize {
    // SAFETY: per the contract.
    let mc = unsafe { &(*uc.cast::<::libc::ucontext_t>()).uc_mcontext };
    #[cfg(target_arch = "x86_64")]
    return mc.gregs[::libc::REG_RIP as usize] as usize;
    #[cfg(target_arch = "aarch64")]
    return mc.pc as usize;
}

/// Was the fault a trap instruction (a privileged one such as `sti`, `ud2`, `int3`)? NDK
/// libraries hook host functions with them: Meta's write `sti` over the first byte of libc's
/// `signal` and `abort` (and our `sigaction` shim) and their SIGSEGV handler moves the
/// thread into the hook. Any thread can call a hooked function, a host driver's thread
/// included, so only the code cache (HotSpot's own traps, see the module docs) is told apart.
fn is_trap(sig: c_int, code: c_int) -> bool {
    sig == ::libc::SIGILL
        || sig == ::libc::SIGTRAP
        || (sig == ::libc::SIGSEGV && code == ::libc::SI_KERNEL)
}

/// The handler installed in place of the JVM's: see the module docs.
///
/// # Safety
/// Called by the kernel as an `SA_SIGINFO` handler.
unsafe extern "C" fn dispatch(sig: c_int, info: *mut ::libc::siginfo_t, uc: *mut c_void) {
    let Some(slot) = slot(sig) else { return };
    let jvm = slot.jvm_handler.load(Ordering::Relaxed);
    let app = slot.app_handler.load(Ordering::Acquire);
    // SAFETY: the kernel's siginfo.
    let code = unsafe { (*info).si_code };
    if slot.reset.load(Ordering::Acquire)
        && !(is_trap(sig, code) && app != jvm && app > ::libc::SIG_IGN)
    {
        // SAFETY: in the handler for `sig`.
        unsafe { take_default(sig, code) };
        return;
    }
    // SAFETY: the kernel's context.
    let pc = unsafe { fault_pc(uc) };
    let from_app = code <= 0
        || (!CODE_CACHE.contains(pc)
            && (is_trap(sig, code)
                || crate::ndk::in_library_nonblocking(pc)
                || crate::arm64_bridge::is_guest_fault(pc)));
    if from_app && app != jvm && app != ::libc::SIG_DFL {
        if app == ::libc::SIG_IGN {
            return;
        }
        let flags = slot.app_flags.load(Ordering::Relaxed);
        if flags & ::libc::SA_RESETHAND != 0 {
            slot.app_handler.store(::libc::SIG_DFL, Ordering::Relaxed);
        }
        // SAFETY: a handler the library installed, with the arguments its flags ask for.
        unsafe {
            if flags & ::libc::SA_SIGINFO != 0 {
                let f: extern "C" fn(c_int, *mut ::libc::siginfo_t, *mut c_void) =
                    std::mem::transmute(app);
                f(sig, info, uc);
            } else {
                let f: extern "C" fn(c_int) = std::mem::transmute(app);
                f(sig);
            }
        }
        return;
    }
    // SAFETY: the JVM's SA_SIGINFO handler, with the kernel's arguments.
    unsafe {
        let f: extern "C" fn(c_int, *mut ::libc::siginfo_t, *mut c_void) = std::mem::transmute(jvm);
        f(sig, info, uc);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn without_a_jvm_handler_actions_install_as_usual() {
        let act = Sigaction {
            flags: 0,
            handler: ::libc::SIG_DFL,
            mask: 0,
            restorer: 0,
        };
        assert!(sigaction(::libc::SIGUSR1, Some(&act), std::ptr::null_mut()).is_none());
        // The test runner's SIGSEGV handler (Rust's stack-overflow guard) is not the JVM's.
        assert!(sigaction(::libc::SIGSEGV, None, std::ptr::null_mut()).is_none());
        assert!(!is_jvm_handler(dispatch as *const () as usize));
        assert_eq!(claimed(), 0);
        // Not located (no JVM): no address is the JVM's code.
        assert!(!CODE_CACHE.contains(dispatch as *const () as usize));
        assert_eq!(narrow(&wide(5)), 5);
    }

    #[test]
    fn bridge_actions_without_a_jvm_install_as_usual() {
        // SAFETY: zeroed glibc sigactions; SIGUSR2 is set to ignore and put back.
        unsafe {
            let mut act: ::libc::sigaction = std::mem::zeroed();
            act.sa_sigaction = ::libc::SIG_IGN;
            act.sa_mask = wide(1 << (::libc::SIGINT - 1));
            let mut prev: ::libc::sigaction = std::mem::zeroed();
            assert_eq!(bridge_sigaction(::libc::SIGUSR2, &act, &mut prev), 0);
            let mut now: ::libc::sigaction = std::mem::zeroed();
            assert_eq!(
                bridge_sigaction(::libc::SIGUSR2, std::ptr::null(), &mut now),
                0
            );
            assert_eq!(now.sa_sigaction, ::libc::SIG_IGN);
            assert_eq!(narrow(&now.sa_mask), 1 << (::libc::SIGINT - 1));
            assert_eq!(
                bridge_sigaction(::libc::SIGUSR2, &prev, std::ptr::null_mut()),
                0
            );
        }
        // No JVM: nothing claimed, no fault is the guest's.
        assert!(!crate::arm64_bridge::is_guest_fault(0));
    }
}
