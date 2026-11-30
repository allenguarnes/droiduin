//! The kernel's own refusal of the app's TCP and UDP addressing (Landlock, ABI 10+), which
//! makes the broker's checks hold whatever descriptor or memory an app's other threads swap.
//!
//! An app process restricts itself to no TCP or UDP port at all: `bind()` and `connect()` of
//! a TCP or UDP socket, and a UDP datagram sent to an address it names (`sendto()`,
//! `sendmsg()`, `sendmmsg()`), fail with `EACCES` when the app's own task makes them. The
//! broker, which is not restricted, makes every such call the app may make: `connect()`,
//! `bind()` and `sendto()` with an address always reach it, and `sendmsg()`/`sendmmsg()` on
//! the datagram sockets it hands in ([`super::seccomp`]'s `DGRAM_FDS`). What the kernel then
//! runs for the app itself (a send on a connected socket, any call on a Unix socket) can
//! never pick an IPv4/IPv6 TCP or UDP destination, so when the filter lets a call run, or
//! the broker lets the kernel continue one, nothing the app changes in between reaches a
//! destination the broker didn't check: a UDP socket moved to another descriptor number
//! (`dup()`, or passed back over a Unix socket with `SCM_RIGHTS`) only loses its sends with
//! an address. Ping sockets are not covered: a ping socket moved off the broker's numbers
//! sends echo requests with `sendmsg()` unchecked.
//!
//! Specs: landlock(7), Documentation/userspace-api/landlock.rst ("Network flags").

use std::io;

// include/uapi/linux/landlock.h
const CREATE_RULESET_VERSION: u32 = 1;
const BIND_TCP: u64 = 1 << 0;
const CONNECT_TCP: u64 = 1 << 1;
const BIND_UDP: u64 = 1 << 2;
const CONNECT_SEND_UDP: u64 = 1 << 3;
/// The first ABI with the UDP rights.
const UDP_ABI: i64 = 10;

/// `struct landlock_ruleset_attr` up to `handled_access_net`.
#[repr(C)]
struct RulesetAttr {
    handled_access_fs: u64,
    handled_access_net: u64,
}

/// Restricts this process (no-new-privileges set, single-threaded) as the module docs say;
/// `false` when the kernel's Landlock lacks the UDP rights (or Landlock is off).
pub(super) fn restrict() -> io::Result<bool> {
    // SAFETY: landlock_create_ruleset(2) asking for the ABI version takes no pointers.
    let abi = unsafe {
        libc::syscall(
            libc::SYS_landlock_create_ruleset,
            std::ptr::null::<RulesetAttr>(),
            0usize,
            CREATE_RULESET_VERSION,
        )
    };
    if abi < UDP_ABI {
        return Ok(false);
    }
    let attr = RulesetAttr {
        handled_access_fs: 0,
        handled_access_net: BIND_TCP | CONNECT_TCP | BIND_UDP | CONNECT_SEND_UDP,
    };
    // SAFETY: landlock_create_ruleset(2) reads `attr`, of the size given.
    let ruleset = unsafe {
        libc::syscall(
            libc::SYS_landlock_create_ruleset,
            &attr,
            size_of::<RulesetAttr>(),
            0u32,
        )
    };
    if ruleset < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: landlock_restrict_self(2) with the ruleset just made, closed right after.
    let r = unsafe { libc::syscall(libc::SYS_landlock_restrict_self, ruleset, 0u32) };
    let e = io::Error::last_os_error();
    // SAFETY: the ruleset descriptor is ours.
    unsafe { libc::close(ruleset as i32) };
    match r {
        0 => Ok(true),
        _ => Err(e),
    }
}
