//! The syscalls no app process may make: a seccomp filter every app process installs as
//! the last step of entering its sandbox (and an unsandboxed one before its VM starts, with
//! no-new-privileges), on top of the network filter (`super::net`).
//!
//! The list follows Android's app seccomp policy (AOSP `bionic/libc/SECCOMP_BLOCKLIST_APP.TXT`
//! and the syscalls bionic doesn't expose to apps at all) where it reduces the kernel's attack
//! surface or reaches outside the app, and where nothing the app's VM, our natives or the
//! WebView helper needs breaks:
//! - the kernel keyrings (`keyctl`, `add_key`, `request_key`): the session keyring is the
//!   desktop session's, inherited from the launcher;
//! - `bpf`, `perf_event_open`, `userfaultfd`, `open_by_handle_at` and `name_to_handle_at`
//!   (`io_uring` is the network filter's, `super::net`);
//! - mounting (`mount`, `umount2`, `pivot_root` and the new mount API), `setns`, and loading
//!   kernels or modules, rebooting, swap, accounting, the kernel log, the clock, the host
//!   name and quotas;
//! - `ioctl` `TIOCSTI` and `TIOCLINUX` (typing into a terminal).
//!
//! Kept, though Android's policy refuses some: creating user, PID and network namespaces
//! (`clone`, `clone3`, `unshare`), `chroot` and `capset`, which the WebView helper's Chromium
//! sandbox needs inside ours (the helper and its launcher get this filter too,
//! `crate::webview::launcher`); `ptrace` and `process_vm_*`, which reach only the app's own
//! processes (its PID namespace; the supervisor is not dumpable), as on Android. The
//! namespaces such a process makes are owned by its user namespace, so they gain nothing
//! outside it, and its mounts stay locked (`super::mounts::lock`). A sandboxed app's own
//! processes can make no user namespace at all: the kernel refuses one to a process that
//! left its mount table (`super::mounts::leave_table`).
//!
//! A refused syscall fails with `EPERM`, never kills the process: Android kills, but probing
//! code (libraries trying `userfaultfd`) should take its fallback. Syscalls of
//! another ABI (x32, or 32-bit `int 0x80` on x86-64) fail with `ENOSYS`.
//!
//! Spec: seccomp(2); AOSP bionic/libc/SECCOMP_BLOCKLIST_APP.TXT @ android-15.0.0_r36.

use std::io;

/// The `AUDIT_ARCH_*` of the syscalls the filter checks.
const ARCH: Option<u32> = if cfg!(target_arch = "x86_64") {
    Some(0xc000_003e)
} else if cfg!(target_arch = "aarch64") {
    Some(0xc000_00b7)
} else {
    None
};

/// x86-64's x32 ABI bit in syscall numbers.
const X32: u32 = 0x4000_0000;

// include/uapi/asm-generic/ioctls.h
const TIOCSTI: u32 = 0x5412;
const TIOCLINUX: u32 = 0x541c;

/// The refused syscalls.
const DENIED: [libc::c_long; 36] = [
    libc::SYS_keyctl,
    libc::SYS_add_key,
    libc::SYS_request_key,
    libc::SYS_bpf,
    libc::SYS_perf_event_open,
    libc::SYS_userfaultfd,
    libc::SYS_open_by_handle_at,
    libc::SYS_name_to_handle_at,
    libc::SYS_mount,
    libc::SYS_umount2,
    libc::SYS_pivot_root,
    libc::SYS_move_mount,
    libc::SYS_open_tree,
    libc::SYS_fsopen,
    libc::SYS_fsconfig,
    libc::SYS_fsmount,
    libc::SYS_fspick,
    libc::SYS_mount_setattr,
    libc::SYS_setns,
    libc::SYS_kexec_load,
    libc::SYS_kexec_file_load,
    libc::SYS_init_module,
    libc::SYS_finit_module,
    libc::SYS_delete_module,
    libc::SYS_reboot,
    libc::SYS_swapon,
    libc::SYS_swapoff,
    libc::SYS_acct,
    libc::SYS_syslog,
    libc::SYS_settimeofday,
    libc::SYS_clock_settime,
    libc::SYS_clock_adjtime,
    libc::SYS_sethostname,
    libc::SYS_setdomainname,
    libc::SYS_quotactl,
    libc::SYS_vhangup,
];

/// Installs the filter on this process (no-new-privileges set; its threads don't get it, so
/// call it before the VM starts any). Nothing on an architecture the filter doesn't know.
pub(super) fn install() -> io::Result<()> {
    let Some(arch) = ARCH else {
        return Ok(());
    };
    let mut program = filter(arch);
    let prog = libc::sock_fprog {
        len: program.len() as u16,
        filter: program.as_mut_ptr(),
    };
    // SAFETY: seccomp(2) with a program that outlives the call.
    let r = unsafe { libc::syscall(libc::SYS_seccomp, libc::SECCOMP_SET_MODE_FILTER, 0, &prog) };
    match r {
        0 => Ok(()),
        _ => Err(io::Error::last_os_error()),
    }
}

/// An unsandboxed app process (no user namespaces, or Full access): no-new-privileges, so
/// nothing it runs gains privileges (setuid programs, file capabilities), and the filter.
pub(super) fn confine_unsandboxed() -> io::Result<()> {
    // SAFETY: prctl(2) with integer arguments.
    if unsafe { libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) } != 0 {
        return Err(io::Error::last_os_error());
    }
    install()
}

/// The filter program (see the module docs).
fn filter(arch: u32) -> Vec<libc::sock_filter> {
    // Offsets in `struct seccomp_data`; the low half of a 64-bit argument (little-endian).
    const NR: u32 = 0;
    const ARCH_AT: u32 = 4;
    const ARG1: u32 = 24;
    let load = |at| libc::sock_filter {
        code: (libc::BPF_LD | libc::BPF_W | libc::BPF_ABS) as u16,
        jt: 0,
        jf: 0,
        k: at,
    };
    let ret = |k| libc::sock_filter {
        code: (libc::BPF_RET | libc::BPF_K) as u16,
        jt: 0,
        jf: 0,
        k,
    };
    // Skips the next instruction unless the accumulator equals `k` (or has a bit of it).
    let unless = |op: u32, k: u32| libc::sock_filter {
        code: (libc::BPF_JMP | op | libc::BPF_K) as u16,
        jt: 0,
        jf: 1,
        k,
    };
    let errno = |e: i32| ret(libc::SECCOMP_RET_ERRNO | e as u32);
    let mut p = vec![
        load(ARCH_AT),
        unless(libc::BPF_JEQ, arch),
        // The architecture matches: skip the refusal.
        libc::sock_filter {
            code: (libc::BPF_JMP | libc::BPF_JA) as u16,
            jt: 0,
            jf: 0,
            k: 1,
        },
        errno(libc::ENOSYS),
        load(NR),
        unless(libc::BPF_JSET, X32),
        errno(libc::ENOSYS),
    ];
    for nr in DENIED {
        p.push(unless(libc::BPF_JEQ, nr as u32));
        p.push(errno(libc::EPERM));
    }
    // ioctl(fd, request): the terminal's input injection.
    p.push(libc::sock_filter {
        code: (libc::BPF_JMP | libc::BPF_JEQ | libc::BPF_K) as u16,
        jt: 0,
        jf: 5,
        k: libc::SYS_ioctl as u32,
    });
    p.push(load(ARG1));
    p.push(unless(libc::BPF_JEQ, TIOCSTI));
    p.push(errno(libc::EPERM));
    p.push(unless(libc::BPF_JEQ, TIOCLINUX));
    p.push(errno(libc::EPERM));
    p.push(ret(libc::SECCOMP_RET_ALLOW));
    p
}

#[cfg(test)]
mod tests {
    use super::*;

    const ARCH_X86_64: u32 = 0xc000_003e;

    /// Runs the classic BPF `program` (the instructions the filter uses) on a syscall.
    fn run(program: &[libc::sock_filter], arch: u32, nr: u32, arg1: u64) -> u32 {
        let word = |at: u32| match at {
            0 => nr,
            4 => arch,
            24 => arg1 as u32,
            _ => panic!("load at {at}"),
        };
        let (mut pc, mut acc) = (0, 0);
        loop {
            let insn = &program[pc];
            pc += 1;
            match insn.code as u32 {
                c if c == libc::BPF_LD | libc::BPF_W | libc::BPF_ABS => acc = word(insn.k),
                c if c == libc::BPF_RET | libc::BPF_K => return insn.k,
                c if c == libc::BPF_JMP | libc::BPF_JA => pc += insn.k as usize,
                c => {
                    let taken = match c & 0xf0 {
                        x if x == libc::BPF_JEQ => acc == insn.k,
                        x if x == libc::BPF_JSET => acc & insn.k != 0,
                        _ => panic!("instruction {c:#x}"),
                    };
                    pc += if taken { insn.jt } else { insn.jf } as usize;
                }
            }
        }
    }

    #[test]
    fn filter_decisions() {
        let p = filter(ARCH_X86_64);
        let allow = libc::SECCOMP_RET_ALLOW;
        let eperm = libc::SECCOMP_RET_ERRNO | libc::EPERM as u32;
        let enosys = libc::SECCOMP_RET_ERRNO | libc::ENOSYS as u32;
        let call = |nr: libc::c_long, arg1: u64| run(&p, ARCH_X86_64, nr as u32, arg1);
        for nr in [
            libc::SYS_keyctl,
            libc::SYS_bpf,
            libc::SYS_mount,
            libc::SYS_setns,
            libc::SYS_open_by_handle_at,
            libc::SYS_vhangup,
        ] {
            assert_eq!(call(nr, 0), eperm, "{nr}");
        }
        assert_eq!(call(libc::SYS_ioctl, TIOCSTI as u64), eperm);
        assert_eq!(call(libc::SYS_ioctl, TIOCLINUX as u64), eperm);
        // What the VM, our natives and Chromium's sandbox use.
        for (nr, arg1) in [
            (libc::SYS_read, 0),
            (libc::SYS_clone, 0),
            (libc::SYS_clone3, 0),
            (libc::SYS_unshare, 0),
            (libc::SYS_chroot, 0),
            (libc::SYS_capset, 0),
            (libc::SYS_ptrace, 0),
            (libc::SYS_seccomp, 0),
            (libc::SYS_ioctl, 0x541b), // FIONREAD
            (libc::SYS_ioctl, 0x8912), // SIOCGIFCONF: the network filter's
        ] {
            assert_eq!(call(nr, arg1), allow, "{nr}");
        }
        // Another ABI: x32 numbers, or i386's.
        assert_eq!(call(libc::SYS_read | X32 as libc::c_long, 0), enosys);
        assert_eq!(run(&p, 0x4000_0003, 3, 0), enosys);
    }
}
