//! App processes run without restartable sequences (`rseq`), as on Android: bionic never
//! registers an `rseq` area, glibc (2.35 on) registers one for every thread it starts.
//!
//! Chromium's renderer sandbox (`BaselinePolicyAndroid`, a seccomp-bpf filter its isolated
//! processes install on all their threads) allows what bionic does and traps the rest with
//! `SIGSYS`, `rseq` among them. glibc registers a new thread's area in `start_thread`
//! while the thread still blocks every signal, so the trap can't reach Chromium's handler
//! and the kernel ends the whole process with `SIGSYS` (exit 159): Brave's and Chrome's
//! renderers died that way on their first thread after the sandbox started.
//!
//! glibc's `pthread_create` registers the new thread only when the creating thread's own
//! area is registered (its `cpu_id` is not negative: "inherit rseq registration state"), and
//! a forked child inherits its parent's registration. So [`stop`] unregisters the calling
//! thread while `run` is single-threaded, and no thread of the app's processes registers
//! one after. glibc's own users of the area (`sched_getcpu`) take their fallback on the
//! `cpu_id` the kernel then leaves (`RSEQ_CPU_ID_UNINITIALIZED`). With a glibc that has no
//! `rseq` support (before 2.35), or `GLIBC_TUNABLES=glibc.pthread.rseq=0`, there is nothing
//! to undo.
//!
//! Spec: rseq(2), kernel `kernel/rseq.c`, `include/uapi/linux/rseq.h`; glibc
//! `nptl/pthread_create.c`, `sysdeps/unix/sysv/linux/rseq-internal.h`; Chromium
//! `sandbox/linux/seccomp-bpf-helpers/baseline_policy_android.cc`.

use std::ffi::c_void;

/// `RSEQ_SIG`: the signature glibc registers with (`sysdeps/unix/sysv/linux/*/bits/rseq.h`).
#[cfg(target_arch = "x86_64")]
const SIG: u32 = 0x5305_3053;
#[cfg(target_arch = "aarch64")]
const SIG: u32 = 0xd428_bc00;

/// `RSEQ_FLAG_UNREGISTER`.
const UNREGISTER: i32 = 1;

/// The size of the area before the kernel's extensible fields, the least the kernel takes.
const ORIGINAL_SIZE: u32 = 32;

/// Unregisters the calling thread's `rseq` area, so the threads it starts and the processes
/// it forks run without one (see the module docs). Call it while the process has no other
/// thread. Returns whether an area was registered and now is not.
pub(crate) fn stop() -> bool {
    // SAFETY: dlsym of glibc's exported variables (GLIBC_2.35), read only if present.
    let (offset, size) = unsafe {
        let offset = libc::dlsym(libc::RTLD_DEFAULT, c"__rseq_offset".as_ptr());
        let size = libc::dlsym(libc::RTLD_DEFAULT, c"__rseq_size".as_ptr());
        if offset.is_null() || size.is_null() {
            return false;
        }
        (*(offset as *const isize), *(size as *const u32))
    };
    if size == 0 {
        // Not registered (no kernel support, the tunable, or a seccomp refusal).
        return false;
    }
    let area = thread_pointer().wrapping_offset(offset);
    // glibc registers `__rseq_size`, or the original 32 bytes when its feature size is less;
    // the kernel unregisters only with the length it was registered with.
    [size.max(ORIGINAL_SIZE), ORIGINAL_SIZE]
        .into_iter()
        .any(|len| {
            // SAFETY: rseq(2) unregistration of this thread's own area; the kernel only checks
            // the arguments against the registration and then stops updating the area.
            unsafe { libc::syscall(libc::SYS_rseq, area, len, UNREGISTER, SIG) == 0 }
        })
}

/// The thread pointer, which glibc's `__rseq_offset` is relative to.
fn thread_pointer() -> *mut c_void {
    let tp: *mut c_void;
    // SAFETY: reads the thread pointer register (x86-64: the TCB's self pointer at %fs:0).
    unsafe {
        #[cfg(target_arch = "x86_64")]
        std::arch::asm!("mov {}, fs:0", out(reg) tp, options(nostack, readonly, preserves_flags));
        #[cfg(target_arch = "aarch64")]
        std::arch::asm!("mrs {}, tpidr_el0", out(reg) tp, options(nostack, nomem, preserves_flags));
    }
    tp
}

#[cfg(test)]
mod tests {
    /// The kernel's view of the calling thread, probed with an area in kernel space: a
    /// registered thread answers `EINVAL` (not its area), an unregistered one `EFAULT` (the
    /// area is not the user's), and neither registers it.
    fn registered() -> bool {
        let kernel = usize::MAX & !31;
        // SAFETY: rseq(2) with an area the kernel refuses either way.
        let r = unsafe { libc::syscall(libc::SYS_rseq, kernel, 32, 0, 0) };
        assert_ne!(r, 0);
        std::io::Error::last_os_error().raw_os_error() == Some(libc::EINVAL)
    }

    #[test]
    fn threads_started_after_stop_run_without_rseq() {
        // A thread of its own, so the test harness's threads keep theirs.
        std::thread::spawn(|| {
            let before = registered();
            assert_eq!(super::stop(), before);
            assert!(!registered());
            let child = std::thread::spawn(registered).join().unwrap();
            assert!(!child, "a thread started after stop registered rseq");
        })
        .join()
        .unwrap();
    }
}
