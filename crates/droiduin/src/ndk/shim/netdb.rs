//! Name resolution with bionic's `netdb.h` ABI over glibc's resolver:
//! - `struct addrinfo` has `ai_canonname` before `ai_addr` on bionic (after it on glibc),
//!   same size: results are converted in place by swapping the two pointers, and swapped
//!   back before glibc's `freeaddrinfo`.
//! - `AI_*` and `NI_*` flags and `EAI_*` codes are numbered differently (BSD values,
//!   positive codes on bionic): translated. As bionic, `getaddrinfo` rejects flags outside
//!   `AI_MASK` with `EAI_BADFLAGS`.
//! - `h_errno` is `*__get_h_errno()` on bionic, `*__h_errno_location()` on glibc.
//!
//! Also libandroid's `android/multinetwork.h`: the process has one network, the host's, so
//! binding a socket to a network only checks the descriptor, binding the process or its DNS
//! only records the choice, and `android_getaddrinfofornetwork` is `getaddrinfo`. Nothing
//! counts traffic per socket tag, and no packet is blocked for a reason Android records:
//! those calls only check the descriptor. The asynchronous per-network DNS queries
//! (`android_res_nquery`/`nsend`/`nresult`) fail at once with `-ENOSYS`, an immediate error
//! as the header allows: callers resolve through `getaddrinfo` instead.
//!
//! Spec reference: bionic `libc/include/netdb.h`, NDK `android/multinetwork.h` @
//! android-15.0.0_r36.

use std::{
    ffi::{c_char, c_int, c_void},
    sync::atomic::{AtomicU64, Ordering},
};

use ::libc::{addrinfo, sockaddr, socklen_t};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"getaddrinfo" => getaddrinfo as *const () as usize,
        b"freeaddrinfo" => freeaddrinfo as *const () as usize,
        b"gai_strerror" => gai_strerror as *const () as usize,
        b"getnameinfo" => getnameinfo as *const () as usize,
        b"__get_h_errno" => h_errno_location as *const () as usize,
        b"android_setsocknetwork" => set_sock_network as *const () as usize,
        b"android_setprocnetwork" => set_proc_network as *const () as usize,
        b"android_getprocnetwork" => get_proc_network as *const () as usize,
        b"android_setprocdns" => set_proc_dns as *const () as usize,
        b"android_getprocdns" => get_proc_dns as *const () as usize,
        b"android_getaddrinfofornetwork" => getaddrinfo_for_network as *const () as usize,
        b"android_tag_socket"
        | b"android_tag_socket_with_uid"
        | b"android_untag_socket"
        | b"android_getnetworkblockedreason" => check_socket as *const () as usize,
        b"android_res_nquery" | b"android_res_nsend" | b"android_res_nresult" => {
            no_dns_api as *const () as usize
        }
        b"android_res_cancel" => res_cancel as *const () as usize,
        _ => return None,
    })
}

unsafe extern "C" {
    fn __h_errno_location() -> *mut c_int;
}

/// `android_setsocknetwork(network, fd)`: 0, or -1 with `EBADF` for a bad descriptor.
extern "C" fn set_sock_network(_network: u64, fd: c_int) -> c_int {
    // SAFETY: F_GETFD only reads the descriptor's flags (EBADF when it is not open).
    unsafe { ::libc::fcntl(fd, ::libc::F_GETFD) }.min(0)
}

/// The networks (`net_handle_t`) the process and its DNS are bound to; 0: none.
static PROC_NETWORK: AtomicU64 = AtomicU64::new(0);
static PROC_DNS: AtomicU64 = AtomicU64::new(0);

extern "C" fn set_proc_network(network: u64) -> c_int {
    PROC_NETWORK.store(network, Ordering::Relaxed);
    0
}

extern "C" fn set_proc_dns(network: u64) -> c_int {
    PROC_DNS.store(network, Ordering::Relaxed);
    0
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn get_proc_network(out: *mut u64) -> c_int {
    // SAFETY: per the contract.
    unsafe { bound(&PROC_NETWORK, out) }
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn get_proc_dns(out: *mut u64) -> c_int {
    // SAFETY: per the contract.
    unsafe { bound(&PROC_DNS, out) }
}

/// `network` to `out`: 0, or -1 with `EINVAL` for a null `out`.
///
/// # Safety
/// `out` is null or writable.
unsafe fn bound(network: &AtomicU64, out: *mut u64) -> c_int {
    // SAFETY: per the contract; errno is the calling thread's.
    unsafe {
        let Some(out) = out.as_mut() else {
            *::libc::__errno_location() = ::libc::EINVAL;
            return -1;
        };
        *out = network.load(Ordering::Relaxed);
    }
    0
}

/// # Safety
/// As [`getaddrinfo`].
unsafe extern "C" fn getaddrinfo_for_network(
    _network: u64,
    node: *const c_char,
    service: *const c_char,
    hints: *const addrinfo,
    res: *mut *mut addrinfo,
) -> c_int {
    // SAFETY: per the contract.
    unsafe { getaddrinfo(node, service, hints, res) }
}

/// `android_tag_socket(fd, tag)`, `android_tag_socket_with_uid(fd, tag, uid)`,
/// `android_untag_socket(fd)` and `android_getnetworkblockedreason(fd)` (0 is
/// `ANDROID_NETWORK_BLOCKED_REASON_NONE`): 0, or `-EBADF` for a bad descriptor.
extern "C" fn check_socket(fd: c_int) -> c_int {
    // SAFETY: F_GETFD only reads the descriptor's flags.
    if unsafe { ::libc::fcntl(fd, ::libc::F_GETFD) } < 0 {
        return -::libc::EBADF;
    }
    0
}

/// `android_res_cancel(fd)`: no query is ever in progress.
extern "C" fn res_cancel(_fd: c_int) {}

/// `android_res_nquery(network, name, class, type, flags)`, `android_res_nsend(network, msg,
/// len, flags)` and `android_res_nresult(fd, rcode, answer, len)`: no query is ever started.
extern "C" fn no_dns_api() -> c_int {
    -::libc::ENOSYS
}

const EAI_BADFLAGS: c_int = 3;

/// Bionic `AI_*` flag, glibc flag; bionic's `AI_MASK` is exactly these.
const AI: [(c_int, c_int); 5] = [
    (0x1, ::libc::AI_PASSIVE),
    (0x2, ::libc::AI_CANONNAME),
    (0x4, ::libc::AI_NUMERICHOST),
    (0x8, ::libc::AI_NUMERICSERV),
    (0x400, ::libc::AI_ADDRCONFIG),
];

/// Bionic `NI_*` flag, glibc flag.
const NI: [(c_int, c_int); 5] = [
    (0x1, ::libc::NI_NOFQDN),
    (0x2, ::libc::NI_NUMERICHOST),
    (0x4, ::libc::NI_NAMEREQD),
    (0x8, ::libc::NI_NUMERICSERV),
    (0x10, ::libc::NI_DGRAM),
];

/// glibc `EAI_*` code, bionic code.
const EAI: [(c_int, c_int); 12] = [
    (-9, 1), // glibc EAI_ADDRFAMILY
    (::libc::EAI_AGAIN, 2),
    (::libc::EAI_BADFLAGS, 3),
    (::libc::EAI_FAIL, 4),
    (::libc::EAI_FAMILY, 5),
    (::libc::EAI_MEMORY, 6),
    (::libc::EAI_NODATA, 7),
    (::libc::EAI_NONAME, 8),
    (::libc::EAI_SERVICE, 9),
    (::libc::EAI_SOCKTYPE, 10),
    (::libc::EAI_SYSTEM, 11),
    (::libc::EAI_OVERFLOW, 14),
];

/// `flags` mapped through `table` (bionic to glibc); `None` if a bit has no mapping.
fn map_flags(flags: c_int, table: &[(c_int, c_int)]) -> Option<c_int> {
    let mut out = 0;
    let mut left = flags;
    for &(b, g) in table {
        if flags & b != 0 {
            out |= g;
            left &= !b;
        }
    }
    (left == 0).then_some(out)
}

fn bionic_eai(code: c_int) -> c_int {
    if code == 0 {
        return 0;
    }
    EAI.iter().find(|(g, _)| *g == code).map_or(4, |&(_, b)| b)
}

fn glibc_eai(code: c_int) -> c_int {
    EAI.iter()
        .find(|(_, b)| *b == code)
        .map_or(::libc::EAI_FAIL, |&(g, _)| g)
}

/// Swaps `ai_addr` and `ai_canonname` of every node of `list`: glibc's layout to bionic's
/// and back.
///
/// # Safety
/// `list` is null or a list from glibc's `getaddrinfo` (in either layout).
unsafe fn swap_fields(mut list: *mut addrinfo) {
    while !list.is_null() {
        // SAFETY: a live node; both fields are pointers of the same size.
        unsafe {
            let node = &mut *list;
            let addr = node.ai_addr as *mut c_void;
            node.ai_addr = node.ai_canonname.cast::<sockaddr>();
            node.ai_canonname = addr.cast::<c_char>();
            list = node.ai_next;
        }
    }
}

/// # Safety
/// As `getaddrinfo`, with bionic's `struct addrinfo` for `hints` and `res`.
unsafe extern "C" fn getaddrinfo(
    node: *const c_char,
    service: *const c_char,
    hints: *const addrinfo,
    res: *mut *mut addrinfo,
) -> c_int {
    // SAFETY: zeroed is a valid empty addrinfo.
    let mut h: addrinfo = unsafe { std::mem::zeroed() };
    // SAFETY: per the contract (bionic's layout: only the int fields are read as hints).
    let hp = match unsafe { hints.as_ref() } {
        Some(b) => {
            let Some(flags) = map_flags(b.ai_flags, &AI) else {
                return EAI_BADFLAGS;
            };
            h.ai_flags = flags;
            h.ai_family = b.ai_family;
            h.ai_socktype = b.ai_socktype;
            h.ai_protocol = b.ai_protocol;
            &raw const h
        }
        None => std::ptr::null(),
    };
    // SAFETY: per the contract; glibc hints.
    let r = unsafe { ::libc::getaddrinfo(node, service, hp, res) };
    if r == 0 {
        // SAFETY: the list glibc just returned.
        unsafe { swap_fields(*res) };
    }
    bionic_eai(r)
}

/// # Safety
/// `list` is null or from [`getaddrinfo`].
unsafe extern "C" fn freeaddrinfo(list: *mut addrinfo) {
    if list.is_null() {
        return;
    }
    // SAFETY: per the contract: back to glibc's layout, then glibc frees it.
    unsafe {
        swap_fields(list);
        ::libc::freeaddrinfo(list);
    }
}

extern "C" fn gai_strerror(code: c_int) -> *const c_char {
    // SAFETY: glibc returns a static string for any code.
    unsafe { ::libc::gai_strerror(glibc_eai(code)) }
}

/// # Safety
/// As `getnameinfo`.
unsafe extern "C" fn getnameinfo(
    sa: *const sockaddr,
    salen: socklen_t,
    host: *mut c_char,
    hostlen: socklen_t,
    serv: *mut c_char,
    servlen: socklen_t,
    flags: c_int,
) -> c_int {
    let Some(flags) = map_flags(flags, &NI) else {
        return EAI_BADFLAGS;
    };
    // SAFETY: per the contract.
    bionic_eai(unsafe { ::libc::getnameinfo(sa, salen, host, hostlen, serv, servlen, flags) })
}

extern "C" fn h_errno_location() -> *mut c_int {
    // SAFETY: no preconditions.
    unsafe { __h_errno_location() }
}

#[cfg(test)]
mod tests {
    use std::ffi::CStr;

    use super::*;

    #[test]
    fn the_host_is_the_only_network() {
        assert_eq!(check_socket(0), 0);
        assert_eq!(check_socket(-1), -::libc::EBADF);
        let mut n = 1;
        // SAFETY: a live u64, then null.
        unsafe {
            assert_eq!((get_proc_dns(&mut n), n), (0, 0));
            assert_eq!(set_proc_dns(42), 0);
            assert_eq!((get_proc_dns(&mut n), n), (0, 42));
            assert_eq!((get_proc_network(&mut n), n), (0, 0));
            assert_eq!(get_proc_network(std::ptr::null_mut()), -1);
        }
        assert_eq!(set_proc_dns(0), 0);
    }

    #[test]
    fn per_network_queries_fail_at_once() {
        assert_eq!(no_dns_api(), -::libc::ENOSYS);
        assert!(
            lookup(b"android_res_nquery").is_some() && lookup(b"android_res_nresult").is_some()
        );
    }

    #[test]
    fn resolves_localhost_in_bionic_layout() {
        // SAFETY: zeroed is a valid addrinfo.
        let mut hints: addrinfo = unsafe { std::mem::zeroed() };
        hints.ai_family = ::libc::AF_INET;
        hints.ai_socktype = ::libc::SOCK_STREAM;
        hints.ai_flags = 0x8 | 0x2; // bionic AI_NUMERICSERV | AI_CANONNAME
        let mut res = std::ptr::null_mut();
        // SAFETY: valid strings, hints and out-pointer.
        let r = unsafe { getaddrinfo(c"localhost".as_ptr(), c"80".as_ptr(), &hints, &mut res) };
        assert_eq!(r, 0);
        // SAFETY: bionic's layout: ai_canonname is the field glibc calls ai_addr.
        unsafe {
            let node = &*res;
            let canon = node.ai_addr as *const c_char;
            assert_eq!(CStr::from_ptr(canon).to_bytes(), b"localhost");
            let addr = &*(node.ai_canonname as *const ::libc::sockaddr_in);
            assert_eq!(u32::from_be(addr.sin_addr.s_addr), 0x7f00_0001);
            assert_eq!(u16::from_be(addr.sin_port), 80);
            freeaddrinfo(res);
        }
        hints.ai_flags = 0x800; // AI_V4MAPPED: not in bionic's AI_MASK
        // SAFETY: as above.
        let r = unsafe { getaddrinfo(c"localhost".as_ptr(), std::ptr::null(), &hints, &mut res) };
        assert_eq!(r, EAI_BADFLAGS);
        assert_eq!(bionic_eai(::libc::EAI_NONAME), 8);
    }
}
