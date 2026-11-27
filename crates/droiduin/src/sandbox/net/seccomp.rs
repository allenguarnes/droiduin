//! The app processes' seccomp filter and the broker's answers to its notifications.
//!
//! The filter notifies the broker of `socket()` for `AF_INET`/`AF_INET6` and of `ioctl()`
//! with a network device request number (`0x8910..0x89df`: `SIOCGIFNAME` to the bridge and
//! VLAN requests, `0x89f0..0x89ff`: device-private, `0x8b00..0x8bff`: wireless extensions);
//! everything else runs as is. Syscalls of another ABI (x32, or 32-bit `int 0x80` on
//! x86-64) fail with `ENOSYS`, so they can't go around it.
//!
//! - `socket()`: the broker makes the socket in its own (the host's) network namespace and
//!   adds it to the app process (`SECCOMP_IOCTL_NOTIF_ADDFD`), `SOCK_CLOEXEC` as asked.
//! - `ioctl()`: on an IPv4/IPv6 socket (one the broker made, so the host's), the request is
//!   answered from the app's namespace: the interface reads (`SIOCGIFCONF`, `SIOCGIFFLAGS`,
//!   `SIOCGIFHWADDR`, ...) run on the broker's socket there, their `struct ifreq`/`ifconf`
//!   copied from and back to the app's memory; requests whose argument points further
//!   (ethtool, MII, wireless, device-private) fail with `EOPNOTSUPP`, and changes with
//!   `EPERM`, as an app gets on Android. On any other descriptor (a Unix or netlink socket,
//!   already in the app's namespace, or no socket) the kernel runs the request itself.
//!
//! Specs: seccomp(2), seccomp_unotify(2), netdevice(7), include/uapi/linux/sockios.h.

use std::{
    io,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
};

/// The `AUDIT_ARCH_*` of the syscalls the filter checks.
pub(super) const ARCH: Option<u32> = if cfg!(target_arch = "x86_64") {
    Some(0xc000_003e)
} else if cfg!(target_arch = "aarch64") {
    Some(0xc000_00b7)
} else {
    None
};

/// x86-64's x32 ABI bit in syscall numbers.
const X32: u32 = 0x4000_0000;

// include/uapi/linux/sockios.h
const SIOCGIFNAME: u32 = 0x8910;
const SIOCGIFCONF: u32 = 0x8912;
const SIOCETHTOOL: u32 = 0x8946;
const SIOCSMIIREG: u32 = 0x8949;
const SIOCGHWTSTAMP: u32 = 0x89b1;
/// Reads of one `struct ifreq` and nothing beyond it.
const IFREQ_READS: [u32; 16] = [
    SIOCGIFNAME,
    0x8913, // SIOCGIFFLAGS
    0x8915, // SIOCGIFADDR
    0x8917, // SIOCGIFDSTADDR
    0x8919, // SIOCGIFBRDADDR
    0x891b, // SIOCGIFNETMASK
    0x891d, // SIOCGIFMETRIC
    0x891f, // SIOCGIFMEM
    0x8921, // SIOCGIFMTU
    0x8927, // SIOCGIFHWADDR
    0x8929, // SIOCGIFSLAVE
    0x8933, // SIOCGIFINDEX
    0x8935, // SIOCGIFPFLAGS
    0x8938, // SIOCGIFCOUNT
    0x8942, // SIOCGIFTXQLEN
    0x8970, // SIOCGIFMAP
];
const IFREQ_SIZE: usize = 40;
/// The most interface records a `SIOCGIFCONF` answer holds.
const IFCONF_MAX: usize = 256 * IFREQ_SIZE;

/// Installs the filter on this process (no-new-privileges set, single-threaded); its
/// notification listener.
pub(super) fn install() -> io::Result<OwnedFd> {
    let mut program = filter(ARCH.unwrap_or(0));
    let prog = libc::sock_fprog {
        len: program.len() as u16,
        filter: program.as_mut_ptr(),
    };
    // SAFETY: seccomp(2) with a program that outlives the call.
    let fd = unsafe {
        libc::syscall(
            libc::SYS_seccomp,
            libc::SECCOMP_SET_MODE_FILTER,
            libc::SECCOMP_FILTER_FLAG_NEW_LISTENER,
            &prog,
        )
    };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: the listener is a new descriptor nothing else owns.
    Ok(unsafe { OwnedFd::from_raw_fd(fd as RawFd) })
}

/// The filter program (see the module docs).
fn filter(arch: u32) -> Vec<libc::sock_filter> {
    // Offsets in `struct seccomp_data`; the low half of a 64-bit argument (little-endian).
    const NR: u32 = 0;
    const ARCH_AT: u32 = 4;
    const ARG0: u32 = 16;
    const ARG1: u32 = 24;
    // Where the returns are.
    const ALLOW: usize = 16;
    const NOTIFY: usize = 17;
    const ENOSYS: usize = 18;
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
    let mut p: Vec<libc::sock_filter> = Vec::with_capacity(ENOSYS + 1);
    // A jump at the next index to absolute `yes`/`no` (`None`: the next instruction).
    let jump =
        |p: &mut Vec<libc::sock_filter>, op: u32, k: u32, yes: Option<usize>, no: Option<usize>| {
            let at = p.len() + 1;
            let to = |t: Option<usize>| t.map_or(0, |t: usize| (t - at) as u8);
            p.push(libc::sock_filter {
                code: (libc::BPF_JMP | op | libc::BPF_K) as u16,
                jt: to(yes),
                jf: to(no),
                k,
            });
        };
    p.push(load(ARCH_AT));
    jump(&mut p, libc::BPF_JEQ, arch, None, Some(ENOSYS));
    p.push(load(NR));
    jump(&mut p, libc::BPF_JSET, X32, Some(ENOSYS), None);
    // socket(domain, ...): IPv4 and IPv6 go to the broker.
    jump(
        &mut p,
        libc::BPF_JEQ,
        libc::SYS_socket as u32,
        None,
        Some(8),
    );
    p.push(load(ARG0));
    jump(
        &mut p,
        libc::BPF_JEQ,
        libc::AF_INET as u32,
        Some(NOTIFY),
        None,
    );
    jump(
        &mut p,
        libc::BPF_JEQ,
        libc::AF_INET6 as u32,
        Some(NOTIFY),
        Some(ALLOW),
    );
    // ioctl(fd, request, ...): network device requests go to the broker.
    jump(
        &mut p,
        libc::BPF_JEQ,
        libc::SYS_ioctl as u32,
        None,
        Some(ALLOW),
    );
    p.push(load(ARG1));
    jump(&mut p, libc::BPF_JGE, SIOCGIFNAME, None, Some(ALLOW));
    jump(&mut p, libc::BPF_JGE, 0x8c00, Some(ALLOW), None);
    jump(&mut p, libc::BPF_JGE, 0x8b00, Some(NOTIFY), None);
    jump(&mut p, libc::BPF_JGE, 0x8a00, Some(ALLOW), None);
    jump(&mut p, libc::BPF_JGE, 0x89f0, Some(NOTIFY), None);
    // 0x89e0..0x89ef are the protocols' own requests.
    jump(&mut p, libc::BPF_JGE, 0x89e0, Some(ALLOW), Some(NOTIFY));
    debug_assert_eq!(p.len(), ALLOW);
    p.push(ret(libc::SECCOMP_RET_ALLOW));
    p.push(ret(libc::SECCOMP_RET_USER_NOTIF));
    p.push(ret(libc::SECCOMP_RET_ERRNO | libc::ENOSYS as u32));
    p
}

/// The broker's sockets in the app's namespace, which answer interface ioctls.
pub(super) struct Sockets {
    pub inet: OwnedFd,
    pub inet6: OwnedFd,
}

/// Receives and answers one notification from `listener`.
pub(super) fn answer(listener: &OwnedFd, sockets: &Sockets) -> io::Result<()> {
    // SAFETY: zeroed plain-data structs, as SECCOMP_IOCTL_NOTIF_RECV requires.
    let mut req: libc::seccomp_notif = unsafe { std::mem::zeroed() };
    // SAFETY: the ioctl fills `req`.
    if unsafe {
        libc::ioctl(
            listener.as_raw_fd(),
            libc::SECCOMP_IOCTL_NOTIF_RECV,
            &mut req,
        )
    } < 0
    {
        let e = io::Error::last_os_error();
        // The process left the syscall (a signal, or it died).
        return match e.raw_os_error() {
            Some(libc::ENOENT | libc::EINTR) => Ok(()),
            _ => Err(e),
        };
    }
    let mut resp = libc::seccomp_notif_resp {
        id: req.id,
        val: 0,
        error: 0,
        flags: 0,
    };
    let result = match req.data.nr as libc::c_long {
        libc::SYS_socket => socket(listener, &req),
        libc::SYS_ioctl => ioctl(listener, &req, sockets),
        _ => Err(libc::ENOSYS),
    };
    match result {
        Ok(Some(val)) => resp.val = val,
        Ok(None) => resp.flags = libc::SECCOMP_USER_NOTIF_FLAG_CONTINUE as u32,
        Err(errno) => resp.error = -errno,
    }
    // SAFETY: SECCOMP_IOCTL_NOTIF_SEND reads `resp`; ENOENT (the process left) is fine.
    unsafe { libc::ioctl(listener.as_raw_fd(), libc::SECCOMP_IOCTL_NOTIF_SEND, &resp) };
    Ok(())
}

/// What a notification's syscall returns: a value, `None` to let the kernel run it, or an
/// errno.
type Outcome = Result<Option<i64>, i32>;

fn errno() -> i32 {
    io::Error::last_os_error()
        .raw_os_error()
        .unwrap_or(libc::EIO)
}

/// `socket(domain, type, protocol)` made here and added to the process.
fn socket(listener: &OwnedFd, req: &libc::seccomp_notif) -> Outcome {
    let [domain, kind, protocol, ..] = req.data.args.map(|a| a as libc::c_int);
    // SAFETY: socket(2) with integer arguments; the result is checked.
    let fd = unsafe { libc::socket(domain, kind | libc::SOCK_CLOEXEC, protocol) };
    if fd < 0 {
        return Err(errno());
    }
    // SAFETY: a new descriptor nothing else owns; closed when this returns.
    let fd = unsafe { OwnedFd::from_raw_fd(fd) };
    let add = libc::seccomp_notif_addfd {
        id: req.id,
        flags: 0,
        srcfd: fd.as_raw_fd() as u32,
        newfd: 0,
        newfd_flags: match kind & libc::SOCK_CLOEXEC {
            0 => 0,
            _ => libc::O_CLOEXEC as u32,
        },
    };
    // SAFETY: SECCOMP_IOCTL_NOTIF_ADDFD reads `add`; it returns the process's new fd.
    let target =
        unsafe { libc::ioctl(listener.as_raw_fd(), libc::SECCOMP_IOCTL_NOTIF_ADDFD, &add) };
    match target {
        t if t >= 0 => Ok(Some(t as i64)),
        _ => Err(errno()),
    }
}

/// An `ioctl` with a network device request (see the module docs).
fn ioctl(listener: &OwnedFd, req: &libc::seccomp_notif, sockets: &Sockets) -> Outcome {
    let [fd, request, arg, ..] = req.data.args;
    // The notifying thread's id (process_vm_* take any thread's).
    let pid = req.pid as libc::pid_t;
    let Some(pidfd) = process_fd(pid) else {
        return Err(libc::ESRCH);
    };
    // The ids are the notifying thread's only while its notification is pending.
    if !valid(listener, req.id) {
        return Err(libc::ESRCH);
    }
    // SAFETY: pidfd_getfd(2) with integer arguments; the result is checked.
    let theirs = unsafe { libc::syscall(libc::SYS_pidfd_getfd, pidfd.as_raw_fd(), fd as i32, 0) };
    if theirs < 0 {
        // No such descriptor: the kernel says so.
        return match errno() {
            libc::EBADF => Ok(None),
            _ => Err(libc::EPERM),
        };
    }
    // SAFETY: a new descriptor nothing else owns.
    let theirs = unsafe { OwnedFd::from_raw_fd(theirs as RawFd) };
    let ours = match domain(&theirs) {
        Some(libc::AF_INET) => &sockets.inet,
        Some(libc::AF_INET6) => &sockets.inet6,
        _ => return Ok(None),
    };
    let request = request as u32;
    let memory = Memory { pid };
    let ret = match request {
        SIOCGIFCONF => ifconf(ours, &memory, arg),
        r if IFREQ_READS.contains(&r) => ifreq(ours, &memory, r, arg),
        SIOCETHTOOL..=SIOCSMIIREG | SIOCGHWTSTAMP | 0x89f0..=0x89ff | 0x8b00..=0x8bff => {
            Err(libc::EOPNOTSUPP)
        }
        _ => Err(libc::EPERM),
    }?;
    match valid(listener, req.id) {
        true => Ok(Some(ret)),
        false => Err(libc::ESRCH),
    }
}

/// A pidfd of the process thread `tid` belongs to (pidfd_open takes only a process's id).
fn process_fd(tid: libc::pid_t) -> Option<OwnedFd> {
    let open = |pid: libc::pid_t| {
        // SAFETY: pidfd_open(2) with integer arguments; the result is checked.
        let fd = unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0) };
        // SAFETY: a new descriptor nothing else owns.
        (fd >= 0).then(|| unsafe { OwnedFd::from_raw_fd(fd as RawFd) })
    };
    open(tid).or_else(|| {
        let status = std::fs::read_to_string(format!("/proc/{tid}/status")).ok()?;
        let tgid = status.lines().find_map(|l| l.strip_prefix("Tgid:"))?;
        open(tgid.trim().parse().ok()?)
    })
}

fn valid(listener: &OwnedFd, id: u64) -> bool {
    // SAFETY: SECCOMP_IOCTL_NOTIF_ID_VALID reads the id.
    unsafe {
        libc::ioctl(
            listener.as_raw_fd(),
            libc::SECCOMP_IOCTL_NOTIF_ID_VALID,
            &id,
        ) == 0
    }
}

/// The socket's address family, `None` for no socket.
fn domain(fd: &OwnedFd) -> Option<libc::c_int> {
    let mut domain: libc::c_int = 0;
    let mut len = size_of::<libc::c_int>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into an int of the given size.
    let r = unsafe {
        libc::getsockopt(
            fd.as_raw_fd(),
            libc::SOL_SOCKET,
            libc::SO_DOMAIN,
            (&raw mut domain).cast(),
            &mut len,
        )
    };
    (r == 0).then_some(domain)
}

/// The notifying process's memory.
struct Memory {
    pid: libc::pid_t,
}

impl Memory {
    fn read(&self, at: u64, buf: &mut [u8]) -> Result<(), i32> {
        let local = libc::iovec {
            iov_base: buf.as_mut_ptr().cast(),
            iov_len: buf.len(),
        };
        let remote = libc::iovec {
            iov_base: at as *mut libc::c_void,
            iov_len: buf.len(),
        };
        // SAFETY: process_vm_readv(2) into `buf`, which `local` describes.
        let n = unsafe { libc::process_vm_readv(self.pid, &local, 1, &remote, 1, 0) };
        match n {
            n if n as usize == buf.len() => Ok(()),
            _ => Err(libc::EFAULT),
        }
    }

    fn write(&self, at: u64, buf: &[u8]) -> Result<(), i32> {
        let local = libc::iovec {
            iov_base: buf.as_ptr() as *mut libc::c_void,
            iov_len: buf.len(),
        };
        let remote = libc::iovec {
            iov_base: at as *mut libc::c_void,
            iov_len: buf.len(),
        };
        // SAFETY: process_vm_writev(2) from `buf`, which `local` describes.
        let n = unsafe { libc::process_vm_writev(self.pid, &local, 1, &remote, 1, 0) };
        match n {
            n if n as usize == buf.len() => Ok(()),
            _ => Err(libc::EFAULT),
        }
    }
}

/// A `struct ifreq` request on `ours`, the app's `ifreq` at `at` in and out.
fn ifreq(ours: &OwnedFd, memory: &Memory, request: u32, at: u64) -> Result<i64, i32> {
    let mut ifr = [0u8; IFREQ_SIZE];
    memory.read(at, &mut ifr)?;
    // SAFETY: an interface read with a 40-byte `struct ifreq` buffer.
    if unsafe { libc::ioctl(ours.as_raw_fd(), request as _, ifr.as_mut_ptr()) } < 0 {
        return Err(errno());
    }
    memory.write(at, &ifr)?;
    Ok(0)
}

/// `SIOCGIFCONF` on `ours`, the app's `struct ifconf` at `at` (its records written to the
/// app's buffer, or with a null buffer just the length needed).
fn ifconf(ours: &OwnedFd, memory: &Memory, at: u64) -> Result<i64, i32> {
    let mut conf = [0u8; 16];
    memory.read(at, &mut conf)?;
    let len = i32::from_ne_bytes(conf[..4].try_into().unwrap_or_default());
    let buf = u64::from_ne_bytes(conf[8..].try_into().unwrap_or_default());
    let mut records = vec![0u8; (len.max(0) as usize).min(IFCONF_MAX)];
    #[repr(C)]
    struct IfConf {
        len: libc::c_int,
        buf: *mut u8,
    }
    let mut ours_conf = IfConf {
        len: records.len() as libc::c_int,
        buf: match buf {
            0 => std::ptr::null_mut(),
            _ => records.as_mut_ptr(),
        },
    };
    // SAFETY: SIOCGIFCONF with a `struct ifconf` naming `records` (or null).
    if unsafe { libc::ioctl(ours.as_raw_fd(), SIOCGIFCONF as _, &mut ours_conf) } < 0 {
        return Err(errno());
    }
    let used = (ours_conf.len.max(0) as usize).min(records.len());
    if buf != 0 {
        memory.write(buf, &records[..used])?;
    }
    let reported = if buf != 0 { used as i32 } else { ours_conf.len };
    memory.write(at, &reported.to_ne_bytes())?;
    Ok(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    const ARCH_X86_64: u32 = 0xc000_003e;

    /// Runs the classic BPF `program` (the instructions the filter uses) on a syscall.
    fn run(program: &[libc::sock_filter], arch: u32, nr: u32, args: [u64; 2]) -> u32 {
        let word = |at: u32| match at {
            0 => nr,
            4 => arch,
            16 => args[0] as u32,
            24 => args[1] as u32,
            _ => panic!("load at {at}"),
        };
        let (mut pc, mut acc) = (0, 0);
        loop {
            let insn = &program[pc];
            pc += 1;
            match insn.code as u32 {
                c if c == libc::BPF_LD | libc::BPF_W | libc::BPF_ABS => acc = word(insn.k),
                c if c == libc::BPF_RET | libc::BPF_K => return insn.k,
                c => {
                    let taken = match c & 0xf0 {
                        x if x == libc::BPF_JEQ => acc == insn.k,
                        x if x == libc::BPF_JGE => acc >= insn.k,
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
        let notify = libc::SECCOMP_RET_USER_NOTIF;
        let allow = libc::SECCOMP_RET_ALLOW;
        let enosys = libc::SECCOMP_RET_ERRNO | libc::ENOSYS as u32;
        let socket = libc::SYS_socket as u32;
        let ioctl = libc::SYS_ioctl as u32;
        let syscall = |nr, a0: i64, a1: u64| run(&p, ARCH_X86_64, nr, [a0 as u64, a1]);
        assert_eq!(syscall(socket, libc::AF_INET as i64, 0), notify);
        assert_eq!(syscall(socket, libc::AF_INET6 as i64, 0), notify);
        assert_eq!(syscall(socket, libc::AF_UNIX as i64, 0), allow);
        assert_eq!(syscall(socket, libc::AF_NETLINK as i64, 0), allow);
        for request in [
            SIOCGIFCONF,
            SIOCGIFNAME,
            0x8927,
            SIOCETHTOOL,
            0x89f3,
            0x8b01,
        ] {
            assert_eq!(syscall(ioctl, 3, request as u64), notify, "{request:#x}");
        }
        // FIONREAD, SIOCGSTAMP, a protocol's own request, a DRM request (_IOWR), and the
        // high half of the argument, which the kernel ignores.
        for request in [0x541b, 0x8906, 0x89e5, 0xc010_6400u32, 0x8c00] {
            assert_eq!(syscall(ioctl, 3, request as u64), allow, "{request:#x}");
        }
        assert_eq!(syscall(ioctl, 3, 0x1_0000_8912), notify);
        assert_eq!(syscall(libc::SYS_read as u32, 0, 0), allow);
        // Another ABI: x32 numbers, or i386's.
        assert_eq!(syscall(socket | X32, libc::AF_INET as i64, 0), enosys);
        assert_eq!(run(&p, 0x4000_0003, 359, [2, 0]), enosys);
    }
}
