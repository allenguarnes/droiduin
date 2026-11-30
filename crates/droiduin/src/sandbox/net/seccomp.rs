//! The app processes' seccomp filter and the broker's answers to its notifications.
//!
//! The filter ([`filter`]) lets most syscalls run as they are. Syscalls of another ABI (x32,
//! or 32-bit `int 0x80` on x86-64) fail with `ENOSYS`, so they can't go around it. Then:
//! - `socket()`: `AF_UNIX` runs; `AF_NETLINK` runs for the routing, uevent and generic
//!   families only (netfilter, xfrm, audit, sock_diag, crypto, ... fail with `EACCES`, as
//!   Android's policy refuses them); `AF_INET`/`AF_INET6` go to the broker; every other
//!   family (packet, `AF_ALG`, vsock, Bluetooth, ...) fails with `EAFNOSUPPORT`.
//!   `socketpair()` runs for `AF_UNIX` only.
//! - `connect()` and `listen()` go to the broker, and `ioctl()` with a network device
//!   request number (`0x8910..0x89df`: `SIOCGIFNAME` to the bridge and VLAN requests,
//!   `0x89f0..0x89ff`: device-private, `0x8b00..0x8bff`: wireless extensions).
//! - `sendto()` with an address (a non-null `dest_addr`: an unconnected UDP socket reaches a
//!   destination this way) goes to the broker, and so do `sendmsg()` and `sendmmsg()`, whose
//!   addresses are in memory a filter can't read: when Landlock holds the process
//!   ([`super::landlock`]), only those on the descriptor numbers the broker gives its
//!   datagram sockets ([`DGRAM_FDS`]); the kernel refuses the app's own addressed UDP
//!   sends elsewhere, so Unix sends (binder, Wayland, D-Bus, PipeWire) run unnotified.
//! - `bind()` goes to the broker ([`super::bind`]).
//! - `setsockopt()` of a source route (`IP_OPTIONS`, `IPV6_RTHDR`, RFC 2292's
//!   `IPV6_RTHDR`/`IPV6_PKTOPTIONS`: a packet would go to its first hop first, past the
//!   destination check) or of `SO_REUSEPORT` (a share of a host service's traffic, to a
//!   socket of the same user) fails with `EPERM`, as unprivileged source routes do on recent
//!   kernels. Android apps rarely set either.
//! - Sends with `MSG_FASTOPEN` (a TCP connection made by `sendto`/`sendmsg`, past
//!   `connect()`) fail with `EOPNOTSUPP`, as where TCP Fast Open is off; `io_uring` (whose
//!   operations no seccomp filter sees) fails with `ENOSYS`, as Android's app policy does.
//!
//! The broker's answers:
//! - `socket()`: with the INTERNET permission, an IPv4 or IPv6 stream (TCP), datagram (UDP)
//!   or ping socket made in the broker's (the host's) network namespace, or in a covering
//!   VPN's ([`super::vpn`]), and added to the app process (`SECCOMP_IOCTL_NOTIF_ADDFD`,
//!   a datagram socket at a free number of [`DGRAM_FDS`]), `SOCK_CLOEXEC` as asked; raw
//!   sockets fail with
//!   `EPERM` and other protocols (SCTP, MPTCP, UDP-Lite) with `EPROTONOSUPPORT`. Without
//!   it, `EACCES`, as Android refuses an app outside the inet group; but a UDP socket in the
//!   app's own namespace, which reaches nothing (the JDK reads interfaces through one).
//! - `connect()`: always made by the broker on the app's socket (`pidfd_getfd`) with its
//!   own copy of the address, never let through, so the app can't swap the socket or the
//!   address between the broker's check and the kernel's call ([`super::connect`]).
//! - `sendto()` with an address: likewise made by the broker on its own copies of the
//!   address and the data, after the same check ([`super::send`]). `sendmsg()`/`sendmmsg()`
//!   run as they are when no message names an address or the socket is no IPv4/IPv6
//!   datagram socket; else the broker sends them so too.
//! - `listen()`: records an IPv4/IPv6 socket as one an app listens on
//!   ([`super::host_local::Listeners`]), moved to the host's namespace first when it was
//!   made in a VPN's, then runs.
//! - `ioctl()`: answered from the app's namespace whatever the socket (the host's for one
//!   the broker made): the interface reads (`SIOCGIFCONF`, `SIOCGIFFLAGS`,
//!   `SIOCGIFHWADDR`, ...) run on the broker's socket there, their `struct ifreq`/`ifconf`
//!   copied from and back to the app's memory; requests whose argument points further
//!   (ethtool, MII, wireless, device-private) fail with `EOPNOTSUPP`, and changes with
//!   `EPERM`, as an app gets on Android; on a descriptor that is no socket, `ENOTTY`.
//!
//! Processes the broker doesn't serve (an isolated process, in a namespace of its own, or
//! any app process where the kernel lacks seccomp user notification) get the same filter
//! with IPv4/IPv6 sockets made by the kernel ([`Mode::Local`]).
//!
//! Specs: seccomp(2), seccomp_unotify(2), netdevice(7), netlink(7), tcp(7),
//! include/uapi/linux/sockios.h.

use std::{
    io,
    net::SocketAddr,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
};

use settings::firewall::{BlockRule, Transport};

use super::{
    activity::Activity,
    bind, connect,
    destination::Policy,
    dns::Resolver,
    host_local::{HostLocal, Listeners},
    pending::{Pending, Step},
    relocate::Target,
    send,
    socks::Proxy,
    vpn::Tunnel,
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

// include/linux/socket.h
const MSG_FASTOPEN: u32 = 0x2000_0000;
// include/uapi/linux/in6.h
const IPV6_2292PKTOPTIONS: u32 = 6;
const IPV6_2292RTHDR: u32 = 5;
const IPV6_RTHDR: u32 = 57;

/// The netlink families an app may open (in its own namespace): routing (`getifaddrs`,
/// Chromium's network watcher), uevents (udev monitors) and generic netlink.
const NETLINK_ALLOWED: [u32; 3] = [
    libc::NETLINK_ROUTE as u32,
    libc::NETLINK_KOBJECT_UEVENT as u32,
    libc::NETLINK_GENERIC as u32,
];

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

/// The descriptor numbers the broker gives the IPv4/IPv6 datagram sockets it makes, the only
/// ones whose `sendmsg()`/`sendmmsg()` the filter notifies when Landlock holds the app
/// ([`super::landlock`]). The top of `select()`'s range (`FD_SETSIZE`), which a process
/// reaches only with this many descriptors open; when they are all taken (or the process's
/// descriptor limit is below them), the lowest free number, whose sends with an address the
/// kernel refuses then.
pub(super) const DGRAM_FDS: std::ops::Range<RawFd> = 896..1024;

/// Who makes an app process's IPv4/IPv6 sockets.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(super) enum Mode {
    /// The broker, which the filter notifies; `landlocked`: the process restricted itself
    /// ([`super::landlock`]), so `sendmsg()`/`sendmmsg()` reach the broker only on
    /// [`DGRAM_FDS`].
    Brokered { landlocked: bool },
    /// The kernel, in the process's own namespace; `false`: none (no INTERNET permission).
    Local { inet: bool },
}

/// Installs the filter on this process (no-new-privileges set, single-threaded); its
/// notification listener when brokered.
pub(super) fn install(mode: Mode) -> io::Result<Option<OwnedFd>> {
    let mut program = filter(ARCH.unwrap_or(0), mode);
    let prog = libc::sock_fprog {
        len: program.len() as u16,
        filter: program.as_mut_ptr(),
    };
    let flags = match mode {
        Mode::Brokered { .. } => libc::SECCOMP_FILTER_FLAG_NEW_LISTENER,
        Mode::Local { .. } => 0,
    };
    // SAFETY: seccomp(2) with a program that outlives the call.
    let fd = unsafe {
        libc::syscall(
            libc::SYS_seccomp,
            libc::SECCOMP_SET_MODE_FILTER,
            flags,
            &prog,
        )
    };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(matches!(mode, Mode::Brokered { .. }).then(|| {
        // SAFETY: the listener is a new descriptor nothing else owns.
        unsafe { OwnedFd::from_raw_fd(fd as RawFd) }
    }))
}

/// A jump's target in [`Program`]: the next instruction or a label.
#[derive(Clone, Copy)]
enum To {
    Next,
    L(&'static str),
}

/// A classic BPF program with labelled jump targets, resolved by [`Program::finish`].
struct Program {
    code: Vec<libc::sock_filter>,
    jumps: Vec<(usize, To, To)>,
    labels: Vec<(&'static str, usize)>,
}

impl Program {
    fn load(&mut self, at: u32) {
        self.code.push(libc::sock_filter {
            code: (libc::BPF_LD | libc::BPF_W | libc::BPF_ABS) as u16,
            jt: 0,
            jf: 0,
            k: at,
        });
    }

    fn jump(&mut self, op: u32, k: u32, yes: To, no: To) {
        self.jumps.push((self.code.len(), yes, no));
        self.code.push(libc::sock_filter {
            code: (libc::BPF_JMP | op | libc::BPF_K) as u16,
            jt: 0,
            jf: 0,
            k,
        });
    }

    fn ret(&mut self, k: u32) {
        self.code.push(libc::sock_filter {
            code: (libc::BPF_RET | libc::BPF_K) as u16,
            jt: 0,
            jf: 0,
            k,
        });
    }

    fn label(&mut self, name: &'static str) {
        self.labels.push((name, self.code.len()));
    }

    fn finish(mut self) -> Vec<libc::sock_filter> {
        for &(at, yes, no) in &self.jumps {
            let offset = |to: To| match to {
                To::Next => 0,
                To::L(name) => {
                    let (_, target) = self.labels.iter().find(|(l, _)| *l == name).unwrap();
                    u8::try_from(target - at - 1).expect("a jump within 255 instructions")
                }
            };
            self.code[at].jt = offset(yes);
            self.code[at].jf = offset(no);
        }
        self.code
    }
}

/// The filter program (see the module docs).
fn filter(arch: u32, mode: Mode) -> Vec<libc::sock_filter> {
    use To::{L, Next};
    // Offsets in `struct seccomp_data`; the low half of a 64-bit argument (little-endian).
    const NR: u32 = 0;
    const ARCH_AT: u32 = 4;
    let arg = |n: u32| 16 + 8 * n;
    let (eq, set, ge) = (libc::BPF_JEQ, libc::BPF_JSET, libc::BPF_JGE);
    let mut p = Program {
        code: Vec::with_capacity(64),
        jumps: Vec::new(),
        labels: Vec::new(),
    };
    let (inet, brokered) = match mode {
        Mode::Brokered { .. } => (L("notify"), L("notify")),
        Mode::Local { inet: true } => (L("allow"), L("allow")),
        Mode::Local { inet: false } => (L("eacces"), L("allow")),
    };
    p.load(ARCH_AT);
    p.jump(eq, arch, Next, L("enosys"));
    p.load(NR);
    p.jump(set, X32, L("enosys"), Next);
    p.jump(eq, libc::SYS_socket as u32, L("socket"), Next);
    p.jump(eq, libc::SYS_socketpair as u32, L("socketpair"), Next);
    p.jump(eq, libc::SYS_connect as u32, brokered, Next);
    p.jump(eq, libc::SYS_listen as u32, brokered, Next);
    p.jump(eq, libc::SYS_ioctl as u32, L("ioctl"), Next);
    p.jump(eq, libc::SYS_sendto as u32, L("sendto"), Next);
    p.jump(eq, libc::SYS_sendmmsg as u32, L("flags3"), Next);
    p.jump(eq, libc::SYS_sendmsg as u32, L("flags2"), Next);
    p.jump(eq, libc::SYS_setsockopt as u32, L("setsockopt"), Next);
    p.jump(eq, libc::SYS_bind as u32, brokered, Next);
    p.jump(eq, libc::SYS_io_uring_setup as u32, L("enosys"), Next);
    p.jump(eq, libc::SYS_io_uring_enter as u32, L("enosys"), Next);
    p.jump(
        eq,
        libc::SYS_io_uring_register as u32,
        L("enosys"),
        L("allow"),
    );
    // socket(domain, type, protocol)
    p.label("socket");
    p.load(arg(0));
    p.jump(eq, libc::AF_UNIX as u32, L("allow"), Next);
    p.jump(eq, libc::AF_INET as u32, inet, Next);
    p.jump(eq, libc::AF_INET6 as u32, inet, Next);
    p.jump(eq, libc::AF_NETLINK as u32, Next, L("eafnosupport"));
    p.load(arg(2));
    for (i, family) in NETLINK_ALLOWED.into_iter().enumerate() {
        let no = match i == NETLINK_ALLOWED.len() - 1 {
            true => L("eacces"),
            false => Next,
        };
        p.jump(eq, family, L("allow"), no);
    }
    p.label("socketpair");
    p.load(arg(0));
    p.jump(eq, libc::AF_UNIX as u32, L("allow"), L("eafnosupport"));
    // sendto(fd, buf, len, flags, dest_addr, addrlen): with an address, to the broker.
    p.label("sendto");
    p.load(arg(3));
    p.jump(set, MSG_FASTOPEN, L("eopnotsupp"), Next);
    p.load(arg(4));
    p.jump(eq, 0, Next, brokered);
    p.load(arg(4) + 4);
    p.jump(eq, 0, L("allow"), brokered);
    // sendmmsg(.., flags) / sendmsg(.., flags): their addresses are in memory the filter
    // can't read, so the broker looks.
    // Restricted by Landlock, only those on the broker's datagram sockets.
    let messages = match mode {
        Mode::Brokered { landlocked: true } => L("dgram_fd"),
        _ => brokered,
    };
    p.label("flags3");
    p.load(arg(3));
    p.jump(set, MSG_FASTOPEN, L("eopnotsupp"), messages);
    p.label("flags2");
    p.load(arg(2));
    p.jump(set, MSG_FASTOPEN, L("eopnotsupp"), messages);
    if mode == (Mode::Brokered { landlocked: true }) {
        // The low half of the descriptor: the kernel takes an int.
        p.label("dgram_fd");
        p.load(arg(0));
        p.jump(ge, DGRAM_FDS.start as u32, Next, L("allow"));
        p.jump(ge, DGRAM_FDS.end as u32, L("allow"), brokered);
    }
    // setsockopt(fd, level, name, ..): source routes (IP_OPTIONS, IPV6_RTHDR, and the
    // RFC 2292 forms, whose sticky options may hold one) and SO_REUSEPORT fail.
    p.label("setsockopt");
    p.load(arg(1));
    p.jump(eq, libc::IPPROTO_IP as u32, L("sol_ip"), Next);
    p.jump(eq, libc::IPPROTO_IPV6 as u32, L("sol_ipv6"), Next);
    p.jump(eq, libc::SOL_SOCKET as u32, Next, L("allow"));
    p.load(arg(2));
    p.jump(eq, libc::SO_REUSEPORT as u32, L("eperm"), L("allow"));
    p.label("sol_ip");
    p.load(arg(2));
    p.jump(eq, libc::IP_OPTIONS as u32, L("eperm"), L("allow"));
    p.label("sol_ipv6");
    p.load(arg(2));
    let names = [IPV6_RTHDR, IPV6_2292RTHDR, IPV6_2292PKTOPTIONS];
    for (i, name) in names.into_iter().enumerate() {
        let no = if i == names.len() - 1 {
            L("allow")
        } else {
            Next
        };
        p.jump(eq, name, L("eperm"), no);
    }
    // ioctl(fd, request, ...): network device requests go to the broker.
    p.label("ioctl");
    p.load(arg(1));
    p.jump(ge, SIOCGIFNAME, Next, L("allow"));
    p.jump(ge, 0x8c00, L("allow"), Next);
    p.jump(ge, 0x8b00, brokered, Next);
    p.jump(ge, 0x8a00, L("allow"), Next);
    p.jump(ge, 0x89f0, brokered, Next);
    // 0x89e0..0x89ef are the protocols' own requests.
    p.jump(ge, 0x89e0, L("allow"), brokered);
    let errno = |e: i32| libc::SECCOMP_RET_ERRNO | e as u32;
    for (label, ret) in [
        ("allow", libc::SECCOMP_RET_ALLOW),
        ("notify", libc::SECCOMP_RET_USER_NOTIF),
        ("enosys", errno(libc::ENOSYS)),
        ("eacces", errno(libc::EACCES)),
        ("eperm", errno(libc::EPERM)),
        ("eafnosupport", errno(libc::EAFNOSUPPORT)),
        ("eopnotsupp", errno(libc::EOPNOTSUPP)),
    ] {
        p.label(label);
        p.ret(ret);
    }
    p.finish()
}

/// The syscalls the DNS socket helper ([`super::inside`]) makes: receiving a request and
/// answering it with an IPv4/IPv6 socket (`socket()` of those families only), allocating,
/// writing a log line, and exiting.
const HELPER_SYSCALLS: [libc::c_long; 19] = [
    libc::SYS_recvmsg,
    libc::SYS_recvfrom,
    libc::SYS_sendmsg,
    libc::SYS_sendto,
    libc::SYS_close,
    libc::SYS_write,
    libc::SYS_brk,
    libc::SYS_mmap,
    libc::SYS_munmap,
    libc::SYS_mremap,
    libc::SYS_madvise,
    libc::SYS_futex,
    libc::SYS_getrandom,
    libc::SYS_rt_sigreturn,
    libc::SYS_rt_sigprocmask,
    libc::SYS_sigaltstack,
    libc::SYS_exit,
    libc::SYS_exit_group,
    libc::SYS_getpid,
];

/// Confines the DNS socket helper (no-new-privileges set) to [`HELPER_SYSCALLS`] and IPv4/IPv6
/// `socket()`; anything else fails with `EPERM`.
pub(super) fn install_helper() -> io::Result<()> {
    let mut program = helper_filter(ARCH.unwrap_or(0));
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

fn helper_filter(arch: u32) -> Vec<libc::sock_filter> {
    use To::{L, Next};
    let (eq, set) = (libc::BPF_JEQ, libc::BPF_JSET);
    let mut p = Program {
        code: Vec::with_capacity(48),
        jumps: Vec::new(),
        labels: Vec::new(),
    };
    p.load(4);
    p.jump(eq, arch, Next, L("deny"));
    p.load(0);
    p.jump(set, X32, L("deny"), Next);
    p.jump(eq, libc::SYS_socket as u32, L("socket"), Next);
    for (i, nr) in HELPER_SYSCALLS.into_iter().enumerate() {
        let no = if i == HELPER_SYSCALLS.len() - 1 {
            L("deny")
        } else {
            Next
        };
        p.jump(eq, nr as u32, L("allow"), no);
    }
    p.label("socket");
    p.load(16);
    p.jump(eq, libc::AF_INET as u32, L("allow"), Next);
    p.jump(eq, libc::AF_INET6 as u32, L("allow"), L("deny"));
    p.label("allow");
    p.ret(libc::SECCOMP_RET_ALLOW);
    p.label("deny");
    p.ret(libc::SECCOMP_RET_ERRNO | libc::EPERM as u32);
    p.finish()
}

/// The broker's sockets in the app's namespace, which answer interface ioctls.
pub(super) struct Sockets {
    pub inet: OwnedFd,
    pub inet6: OwnedFd,
}

/// What the broker answers notifications with.
pub(super) struct Context<'a> {
    pub sockets: &'a Sockets,
    /// Whether the app holds the INTERNET permission.
    pub internet: bool,
    pub local: &'a HostLocal,
    pub listeners: &'a mut Listeners,
    /// The prefix's VPN.
    pub tunnel: Option<&'a Tunnel>,
    /// The IP block rules that apply to the app.
    pub blocked: &'a [BlockRule],
    /// Droiduin's DNS resolver for the app, if it has one.
    pub resolver: Option<&'a Resolver>,
    /// The SOCKS proxy for the app's TCP connections, if one is set.
    pub socks: Option<&'a Proxy>,
    /// Traffic the SOCKS proxy can't carry (UDP, ping) is refused.
    pub block_unproxied: bool,
    /// The HTTP proxy's addresses, which the app reaches though they are the host's.
    pub http_proxy: &'a [SocketAddr],
    /// The network activity log.
    pub activity: &'a Activity,
}

impl Context<'_> {
    /// What an IPv4/IPv6 destination is checked against.
    pub(super) fn policy(&self) -> Policy<'_> {
        Policy {
            local: self.local,
            listeners: self.listeners,
            blocked: self.blocked,
            host_dns: self.resolver.is_none(),
            http_proxy: self.http_proxy,
        }
    }
}

/// Receives and answers one notification from `listener`; a connection still being made
/// when the answer waits for it.
pub(super) fn answer(listener: &OwnedFd, cx: &mut Context) -> io::Result<Option<Pending>> {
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
            Some(libc::ENOENT | libc::EINTR) => Ok(None),
            _ => Err(e),
        };
    }
    let result = match req.data.nr as libc::c_long {
        libc::SYS_socket => socket(listener, &req, cx),
        libc::SYS_ioctl => ioctl(listener, &req, cx.sockets),
        libc::SYS_listen => listen(listener, &req, cx.listeners, cx.tunnel),
        libc::SYS_bind => bind::bind(listener, &req),
        libc::SYS_connect | libc::SYS_sendto | libc::SYS_sendmsg | libc::SYS_sendmmsg => {
            let step = match req.data.nr as libc::c_long {
                libc::SYS_connect => connect::connect(listener, &req, cx),
                libc::SYS_sendto => send::sendto(listener, &req, cx),
                _ => send::sendmsg(listener, &req, cx),
            };
            match step {
                Step::Done(outcome) => outcome,
                Step::Wait(pending) => return Ok(Some(pending)),
            }
        }
        _ => Err(libc::ENOSYS),
    };
    respond(listener, req.id, result);
    Ok(None)
}

/// Answers notification `id` on `listener`.
pub(super) fn respond(listener: &OwnedFd, id: u64, result: Outcome) {
    let mut resp = libc::seccomp_notif_resp {
        id,
        val: 0,
        error: 0,
        flags: 0,
    };
    match result {
        Ok(Some(val)) => resp.val = val,
        Ok(None) => resp.flags = libc::SECCOMP_USER_NOTIF_FLAG_CONTINUE as u32,
        Err(errno) => resp.error = -errno,
    }
    // SAFETY: SECCOMP_IOCTL_NOTIF_SEND reads `resp`; ENOENT (the process left) is fine.
    unsafe { libc::ioctl(listener.as_raw_fd(), libc::SECCOMP_IOCTL_NOTIF_SEND, &resp) };
}

/// What a notification's syscall returns: a value, `None` to let the kernel run it, or an
/// errno.
pub(super) type Outcome = Result<Option<i64>, i32>;

pub(super) fn errno() -> i32 {
    io::Error::last_os_error()
        .raw_os_error()
        .unwrap_or(libc::EIO)
}

/// `socket(domain, type, protocol)` made here and added to the process (see the module
/// docs).
fn socket(listener: &OwnedFd, req: &libc::seccomp_notif, cx: &Context) -> Outcome {
    let [domain, kind, protocol, ..] = req.data.args.map(|a| a as libc::c_int);
    let base = kind & 0xf; // SOCK_TYPE_MASK
    let icmp = match domain {
        libc::AF_INET => libc::IPPROTO_ICMP,
        _ => libc::IPPROTO_ICMPV6,
    };
    let allowed = match base {
        libc::SOCK_STREAM => [0, libc::IPPROTO_TCP].contains(&protocol),
        libc::SOCK_DGRAM => [0, libc::IPPROTO_UDP, icmp].contains(&protocol),
        libc::SOCK_RAW => return Err(libc::EPERM),
        _ => return Err(libc::ESOCKTNOSUPPORT),
    };
    if !cx.internet {
        // Made by the kernel in the app's namespace, where it reaches nothing.
        let udp = base == libc::SOCK_DGRAM && [0, libc::IPPROTO_UDP].contains(&protocol);
        if udp {
            return Ok(None);
        }
        let tcp = base == libc::SOCK_STREAM;
        cx.activity.no_access(tcp.then_some(Transport::Tcp));
        return Err(libc::EACCES);
    }
    if !allowed {
        return Err(libc::EPROTONOSUPPORT);
    }
    let fd = match cx.tunnel.and_then(|t| t.socket(domain, kind, protocol)) {
        Some(made) => made?,
        None => {
            // SAFETY: socket(2) with integer arguments; the result is checked.
            let fd = unsafe { libc::socket(domain, kind | libc::SOCK_CLOEXEC, protocol) };
            if fd < 0 {
                return Err(errno());
            }
            // SAFETY: a new descriptor nothing else owns; closed when this returns.
            unsafe { OwnedFd::from_raw_fd(fd) }
        }
    };
    let cloexec = kind & libc::SOCK_CLOEXEC != 0;
    if base == libc::SOCK_DGRAM
        && let Some(at) = free_dgram_fd(listener, req)
        && let Ok(added) = add_fd(listener, req.id, &fd, cloexec, Some(at))
    {
        return Ok(added);
    }
    add_fd(listener, req.id, &fd, cloexec, None)
}

/// The highest free number of [`DGRAM_FDS`] in the notifying process. A number found free
/// is taken by the broker's `SECCOMP_ADDFD_FLAG_SETFD` next, which would replace a
/// descriptor the process opened there meanwhile: only a process with nearly
/// `DGRAM_FDS.end` descriptors open gets new ones there.
fn free_dgram_fd(listener: &OwnedFd, req: &libc::seccomp_notif) -> Option<RawFd> {
    let pidfd = process_fd(req.pid as libc::pid_t)?;
    if !valid(listener, req.id) {
        return None;
    }
    for at in DGRAM_FDS.rev() {
        // SAFETY: pidfd_getfd(2) with integer arguments; the result is checked.
        let theirs = unsafe { libc::syscall(libc::SYS_pidfd_getfd, pidfd.as_raw_fd(), at, 0) };
        if theirs >= 0 {
            // SAFETY: a new descriptor nothing else owns, closed here.
            drop(unsafe { OwnedFd::from_raw_fd(theirs as RawFd) });
            continue;
        }
        return (errno() == libc::EBADF).then_some(at);
    }
    None
}

/// Adds `fd` to the notifying process (at `at` when given, replacing what is there); its
/// number there.
pub(super) fn add_fd(
    listener: &OwnedFd,
    id: u64,
    fd: &OwnedFd,
    cloexec: bool,
    at: Option<RawFd>,
) -> Outcome {
    let add = libc::seccomp_notif_addfd {
        id,
        flags: at.map_or(0, |_| libc::SECCOMP_ADDFD_FLAG_SETFD as u32),
        srcfd: fd.as_raw_fd() as u32,
        newfd: at.unwrap_or(0) as u32,
        newfd_flags: match cloexec {
            false => 0,
            true => libc::O_CLOEXEC as u32,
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

/// `listen(fd, backlog)`: records an IPv4/IPv6 socket as an app's listener (moved to the
/// host's namespace from a VPN's first), then runs.
fn listen(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    listeners: &mut Listeners,
    tunnel: Option<&Tunnel>,
) -> Outcome {
    let fd = req.data.args[0] as RawFd;
    if let Ok(theirs) = their_fd(listener, req, fd)
        && matches!(domain(&theirs), Some(libc::AF_INET | libc::AF_INET6))
    {
        if let Some(tunnel) = tunnel {
            tunnel.listen(&Target { listener, req, fd }, theirs)?;
        }
        if let Ok(now) = their_fd(listener, req, fd)
            && let Some(cookie) = cookie(&now)
        {
            listeners.add(cookie);
        }
    }
    // Swapping the descriptor meanwhile only records another socket of the app's own.
    Ok(None)
}

/// The notifying process's descriptor `fd`, duplicated here (`EBADF` when it has none).
/// Its pid names it only while the notification is pending, which is checked once the pidfd
/// holds the process.
pub(super) fn their_fd(
    listener: &OwnedFd,
    req: &libc::seccomp_notif,
    fd: RawFd,
) -> Result<OwnedFd, i32> {
    let Some(pidfd) = process_fd(req.pid as libc::pid_t) else {
        return Err(libc::ESRCH);
    };
    if !valid(listener, req.id) {
        return Err(libc::ESRCH);
    }
    // SAFETY: pidfd_getfd(2) with integer arguments; the result is checked.
    let theirs = unsafe { libc::syscall(libc::SYS_pidfd_getfd, pidfd.as_raw_fd(), fd, 0) };
    if theirs < 0 {
        return Err(match errno() {
            libc::EBADF => libc::EBADF,
            _ => libc::EPERM,
        });
    }
    // SAFETY: a new descriptor nothing else owns.
    Ok(unsafe { OwnedFd::from_raw_fd(theirs as RawFd) })
}

/// An `ioctl` with a network device request (see the module docs).
fn ioctl(listener: &OwnedFd, req: &libc::seccomp_notif, sockets: &Sockets) -> Outcome {
    let [fd, request, arg, ..] = req.data.args;
    let theirs = their_fd(listener, req, fd as RawFd)?;
    let ours = match domain(&theirs) {
        Some(libc::AF_INET6) => &sockets.inet6,
        Some(_) => &sockets.inet,
        None => return Err(libc::ENOTTY),
    };
    let request = request as u32;
    let memory = Memory {
        pid: req.pid as libc::pid_t,
    };
    let reads = request == SIOCGIFCONF || IFREQ_READS.contains(&request);
    let writer = match reads {
        true => Some(Writer::open(&memory, listener, req.id)?),
        false => None,
    };
    let ret = match (request, &writer) {
        (SIOCGIFCONF, Some(w)) => ifconf(ours, &memory, w, arg),
        (r, Some(w)) => ifreq(ours, &memory, w, r, arg),
        (SIOCETHTOOL..=SIOCSMIIREG | SIOCGHWTSTAMP | 0x89f0..=0x89ff | 0x8b00..=0x8bff, _) => {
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

pub(super) fn valid(listener: &OwnedFd, id: u64) -> bool {
    // SAFETY: SECCOMP_IOCTL_NOTIF_ID_VALID reads the id.
    unsafe {
        libc::ioctl(
            listener.as_raw_fd(),
            libc::SECCOMP_IOCTL_NOTIF_ID_VALID,
            &id,
        ) == 0
    }
}

/// An integer socket option of `fd` (`None` for no socket).
pub(super) fn sockopt(fd: &OwnedFd, level: libc::c_int, name: libc::c_int) -> Option<libc::c_int> {
    let mut value: libc::c_int = 0;
    let mut len = size_of::<libc::c_int>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into an int of the given size.
    let r = unsafe {
        libc::getsockopt(
            fd.as_raw_fd(),
            level,
            name,
            (&raw mut value).cast(),
            &mut len,
        )
    };
    (r == 0).then_some(value)
}

/// The socket's address family, `None` for no socket.
pub(super) fn domain(fd: &OwnedFd) -> Option<libc::c_int> {
    sockopt(fd, libc::SOL_SOCKET, libc::SO_DOMAIN)
}

/// The socket's cookie (`SO_COOKIE`).
fn cookie(fd: &OwnedFd) -> Option<u64> {
    sockopt_u64(fd, libc::SO_COOKIE)
}

/// A 64-bit `SOL_SOCKET` option (`SO_COOKIE`, `SO_NETNS_COOKIE`).
pub(super) fn sockopt_u64(fd: &OwnedFd, name: libc::c_int) -> Option<u64> {
    let mut value = 0u64;
    let mut len = size_of::<u64>() as libc::socklen_t;
    // SAFETY: getsockopt(2) into a u64 of the given size.
    let r = unsafe {
        libc::getsockopt(
            fd.as_raw_fd(),
            libc::SOL_SOCKET,
            name,
            (&raw mut value).cast(),
            &mut len,
        )
    };
    (r == 0).then_some(value)
}

/// The notifying process's memory: read by its pid (what was read is the notifying
/// thread's only if its notification is still pending after: callers check), written
/// through a [`Writer`].
pub(super) struct Memory {
    pub pid: libc::pid_t,
}

/// The notifying process's memory, opened (`/proc/<pid>/mem`) while its notification
/// `id` is pending, so writes reach that process even when its pid is reused meanwhile:
/// the descriptor holds its address space, not its pid.
pub(super) struct Writer(std::fs::File);

impl Writer {
    pub(super) fn open(memory: &Memory, listener: &OwnedFd, id: u64) -> Result<Writer, i32> {
        let file = std::fs::OpenOptions::new()
            .write(true)
            .open(format!("/proc/{}/mem", memory.pid))
            .map_err(|e| e.raw_os_error().unwrap_or(libc::EIO))?;
        match valid(listener, id) {
            true => Ok(Writer(file)),
            false => Err(libc::ESRCH),
        }
    }

    pub(super) fn write(&self, at: u64, buf: &[u8]) -> Result<(), i32> {
        use std::os::unix::fs::FileExt as _;
        match self.0.write_at(buf, at) {
            Ok(n) if n == buf.len() => Ok(()),
            _ => Err(libc::EFAULT),
        }
    }
}

impl Memory {
    pub(super) fn read(&self, at: u64, buf: &mut [u8]) -> Result<(), i32> {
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
}

/// A `struct ifreq` request on `ours`, the app's `ifreq` at `at` in and out.
fn ifreq(
    ours: &OwnedFd,
    memory: &Memory,
    writer: &Writer,
    request: u32,
    at: u64,
) -> Result<i64, i32> {
    let mut ifr = [0u8; IFREQ_SIZE];
    memory.read(at, &mut ifr)?;
    // SAFETY: an interface read with a 40-byte `struct ifreq` buffer.
    if unsafe { libc::ioctl(ours.as_raw_fd(), request as _, ifr.as_mut_ptr()) } < 0 {
        return Err(errno());
    }
    writer.write(at, &ifr)?;
    Ok(0)
}

/// `SIOCGIFCONF` on `ours`, the app's `struct ifconf` at `at` (its records written to the
/// app's buffer, or with a null buffer just the length needed).
fn ifconf(ours: &OwnedFd, memory: &Memory, writer: &Writer, at: u64) -> Result<i64, i32> {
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
        writer.write(buf, &records[..used])?;
    }
    let reported = if buf != 0 { used as i32 } else { ours_conf.len };
    writer.write(at, &reported.to_ne_bytes())?;
    Ok(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    const ARCH_X86_64: u32 = 0xc000_003e;

    /// Runs the classic BPF `program` (the instructions the filter uses) on a syscall.
    fn run(program: &[libc::sock_filter], arch: u32, nr: u32, args: [u64; 4]) -> u32 {
        run6(
            program,
            arch,
            nr,
            [args[0], args[1], args[2], args[3], 0, 0],
        )
    }

    fn run6(program: &[libc::sock_filter], arch: u32, nr: u32, args: [u64; 6]) -> u32 {
        let word = |at: u32| match at {
            0 => nr,
            4 => arch,
            16..64 if at.is_multiple_of(4) => {
                let arg = args[(at as usize - 16) / 8];
                match at % 8 {
                    0 => arg as u32,
                    _ => (arg >> 32) as u32,
                }
            }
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
        let p = filter(ARCH_X86_64, Mode::Brokered { landlocked: false });
        let notify = libc::SECCOMP_RET_USER_NOTIF;
        let allow = libc::SECCOMP_RET_ALLOW;
        let errno = |e: i32| libc::SECCOMP_RET_ERRNO | e as u32;
        let socket = libc::SYS_socket as u32;
        let ioctl = libc::SYS_ioctl as u32;
        let syscall = |nr, a0: i64, a1: u64| run(&p, ARCH_X86_64, nr, [a0 as u64, a1, 0, 0]);
        assert_eq!(syscall(socket, libc::AF_INET as i64, 0), notify);
        assert_eq!(syscall(socket, libc::AF_INET6 as i64, 0), notify);
        assert_eq!(syscall(socket, libc::AF_UNIX as i64, 0), allow);
        for family in [
            libc::AF_PACKET,
            libc::AF_ALG,
            libc::AF_VSOCK,
            libc::AF_BLUETOOTH,
        ] {
            assert_eq!(syscall(socket, family as i64, 3), errno(libc::EAFNOSUPPORT));
        }
        let netlink = |protocol: i32| run(&p, ARCH_X86_64, socket, [16, 3, protocol as u64, 0]);
        for protocol in NETLINK_ALLOWED {
            assert_eq!(netlink(protocol as i32), allow);
        }
        for protocol in [
            libc::NETLINK_NETFILTER,
            libc::NETLINK_XFRM,
            libc::NETLINK_SOCK_DIAG,
            libc::NETLINK_AUDIT,
            libc::NETLINK_CRYPTO,
        ] {
            assert_eq!(netlink(protocol), errno(libc::EACCES), "{protocol}");
        }
        let pair = libc::SYS_socketpair as u32;
        assert_eq!(syscall(pair, libc::AF_UNIX as i64, 1), allow);
        assert_eq!(
            syscall(pair, libc::AF_VSOCK as i64, 1),
            errno(libc::EAFNOSUPPORT)
        );
        assert_eq!(syscall(libc::SYS_connect as u32, 3, 0), notify);
        assert_eq!(syscall(libc::SYS_bind as u32, 3, 0), notify);
        let sockopt = |level: i32, name: u32| {
            run(
                &p,
                ARCH_X86_64,
                libc::SYS_setsockopt as u32,
                [3, level as u64, name as u64, 0],
            )
        };
        let eperm = errno(libc::EPERM);
        assert_eq!(sockopt(libc::IPPROTO_IP, libc::IP_OPTIONS as u32), eperm);
        assert_eq!(sockopt(libc::IPPROTO_IPV6, IPV6_RTHDR), eperm);
        assert_eq!(sockopt(libc::IPPROTO_IPV6, IPV6_2292RTHDR), eperm);
        assert_eq!(sockopt(libc::IPPROTO_IPV6, IPV6_2292PKTOPTIONS), eperm);
        assert_eq!(sockopt(libc::SOL_SOCKET, libc::SO_REUSEPORT as u32), eperm);
        assert_eq!(sockopt(libc::SOL_SOCKET, libc::SO_REUSEADDR as u32), allow);
        assert_eq!(sockopt(libc::IPPROTO_IP, libc::IP_TOS as u32), allow);
        assert_eq!(sockopt(libc::IPPROTO_IPV6, libc::IPV6_V6ONLY as u32), allow);
        assert_eq!(sockopt(libc::IPPROTO_TCP, libc::TCP_NODELAY as u32), allow);
        assert_eq!(syscall(libc::SYS_listen as u32, 3, 0), notify);
        let fastopen = MSG_FASTOPEN as u64;
        let send = |nr: libc::c_long, args| run(&p, ARCH_X86_64, nr as u32, args);
        assert_eq!(
            send(libc::SYS_sendto, [3, 0, 1, fastopen]),
            errno(libc::EOPNOTSUPP)
        );
        assert_eq!(send(libc::SYS_sendto, [3, 0, 1, 0x4000]), allow);
        // sendto with an address (low half, high half, or both set) goes to the broker.
        let sendto = |flags: u64, at: u64| {
            run6(
                &p,
                ARCH_X86_64,
                libc::SYS_sendto as u32,
                [3, 0, 1, flags, at, 16],
            )
        };
        assert_eq!(sendto(0, 0x7ffd_1234_5678), notify);
        assert_eq!(sendto(0, 0x7ffd_0000_0000), notify);
        assert_eq!(sendto(0, 0x1234), notify);
        assert_eq!(sendto(0, 0), allow);
        assert_eq!(sendto(fastopen, 0x1234), errno(libc::EOPNOTSUPP));
        assert_eq!(
            send(libc::SYS_sendmmsg, [3, 0, 1, fastopen]),
            errno(libc::EOPNOTSUPP)
        );
        assert_eq!(
            send(libc::SYS_sendmsg, [3, 0, fastopen, 0]),
            errno(libc::EOPNOTSUPP)
        );
        // sendmsg/sendmmsg: the broker reads their messages.
        assert_eq!(send(libc::SYS_sendmsg, [3, 0, 0x40, 0]), notify);
        assert_eq!(send(libc::SYS_sendmmsg, [3, 0, 1, 0x40]), notify);
        // Under Landlock, only on the broker's datagram descriptors (the low half of the
        // descriptor: -1 is no descriptor of those).
        let held = filter(ARCH_X86_64, Mode::Brokered { landlocked: true });
        let held_send = |nr: libc::c_long, args| run(&held, ARCH_X86_64, nr as u32, args);
        for (fd, want) in [
            (3, allow),
            (895, allow),
            (896, notify),
            (1023, notify),
            (1024, allow),
            (u32::MAX as u64, allow),
            (0x1_0000_0380, notify),
        ] {
            assert_eq!(held_send(libc::SYS_sendmsg, [fd, 0, 0x40, 0]), want, "{fd}");
            assert_eq!(
                held_send(libc::SYS_sendmmsg, [fd, 0, 1, 0x40]),
                want,
                "{fd}"
            );
        }
        assert_eq!(
            held_send(libc::SYS_sendmsg, [3, 0, fastopen, 0]),
            errno(libc::EOPNOTSUPP)
        );
        assert_eq!(held_send(libc::SYS_sendto, [3, 0, 1, 0]), allow);
        assert_eq!(held_send(libc::SYS_bind, [3, 0, 16, 0]), notify);
        assert_eq!(
            syscall(libc::SYS_io_uring_setup as u32, 8, 0),
            errno(libc::ENOSYS)
        );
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
        assert_eq!(
            syscall(socket | X32, libc::AF_INET as i64, 0),
            errno(libc::ENOSYS)
        );
        assert_eq!(run(&p, 0x4000_0003, 359, [2, 0, 0, 0]), errno(libc::ENOSYS));
    }

    #[test]
    fn helper_filter_decisions() {
        let p = helper_filter(ARCH_X86_64);
        let allow = libc::SECCOMP_RET_ALLOW;
        let eperm = libc::SECCOMP_RET_ERRNO | libc::EPERM as u32;
        let call = |nr: libc::c_long, a0: u64| run(&p, ARCH_X86_64, nr as u32, [a0, 0, 0, 0]);
        assert_eq!(call(libc::SYS_socket, libc::AF_INET as u64), allow);
        assert_eq!(call(libc::SYS_socket, libc::AF_INET6 as u64), allow);
        assert_eq!(call(libc::SYS_socket, libc::AF_UNIX as u64), eperm);
        assert_eq!(call(libc::SYS_recvmsg, 3), allow);
        for nr in [
            libc::SYS_openat,
            libc::SYS_execve,
            libc::SYS_connect,
            libc::SYS_ptrace,
            libc::SYS_kill,
            libc::SYS_clone,
            libc::SYS_ioctl,
        ] {
            assert_eq!(call(nr, 0), eperm, "{nr}");
        }
        assert_eq!(run(&p, 0x4000_0003, 102, [0; 4]), eperm);
    }

    #[test]
    fn local_filter_decisions() {
        let socket = libc::SYS_socket as u32;
        let allow = libc::SECCOMP_RET_ALLOW;
        let eacces = libc::SECCOMP_RET_ERRNO | libc::EACCES as u32;
        for (inet, want) in [(true, allow), (false, eacces)] {
            let p = filter(ARCH_X86_64, Mode::Local { inet });
            let call = |nr, args| run(&p, ARCH_X86_64, nr, args);
            assert_eq!(call(socket, [libc::AF_INET as u64, 1, 0, 0]), want);
            assert_eq!(call(socket, [libc::AF_INET6 as u64, 2, 0, 0]), want);
            assert_eq!(
                call(socket, [libc::AF_VSOCK as u64, 1, 0, 0]),
                libc::SECCOMP_RET_ERRNO | libc::EAFNOSUPPORT as u32
            );
            assert_eq!(call(libc::SYS_connect as u32, [3, 0, 16, 0]), allow);
            let sendto = [3, 0, 1, 0, 0x7ffd_1234, 16];
            assert_eq!(
                run6(&p, ARCH_X86_64, libc::SYS_sendto as u32, sendto),
                allow
            );
            assert_eq!(call(libc::SYS_ioctl as u32, [3, 0x8912, 0, 0]), allow);
            assert_eq!(call(libc::SYS_sendmsg as u32, [3, 0, 0, 0]), allow);
            assert_eq!(call(libc::SYS_bind as u32, [3, 0, 16, 0]), allow);
            assert_eq!(
                call(
                    libc::SYS_setsockopt as u32,
                    [3, 1, libc::SO_REUSEPORT as u64, 0]
                ),
                libc::SECCOMP_RET_ERRNO | libc::EPERM as u32
            );
        }
    }
}
