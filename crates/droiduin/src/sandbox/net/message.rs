//! The messages of an app's `sendmsg()`/`sendmmsg()`, read from its memory for the broker
//! ([`super::send`]): their headers (whether any names an address), and a message's address,
//! data and control messages, which the broker carries only when they are safe
//! ([`control_check`]).
//!
//! Layouts are the LP64 ones of x86-64 and AArch64 (`struct msghdr`, `mmsghdr`, `iovec`,
//! `cmsghdr`).
//!
//! Specs: sendmsg(2), sendmmsg(2), cmsg(3), ip(7), ipv6(7), udp(7).

use super::{
    connect::MAX_ADDRESS,
    seccomp::{Memory, Outcome},
};

/// `sizeof(struct msghdr)`.
const MSGHDR: usize = 56;
/// `sizeof(struct mmsghdr)`: a `msghdr` and the length sent.
const MMSGHDR: usize = 64;
/// The most messages one `sendmmsg()` sends, and the most `iovec`s of one message
/// (`UIO_MAXIOV`).
const MAX_VECTOR: usize = 1024;
/// The most control data the broker copies (the kernel takes `INT_MAX`; what it carries is
/// a few small headers).
const MAX_CONTROL: usize = 4096;

/// A message header as the app wrote it.
#[derive(Clone, Copy)]
pub(super) struct Header([u8; MSGHDR]);

impl Header {
    fn word(&self, at: usize) -> u64 {
        u64::from_ne_bytes(self.0[at..at + 8].try_into().unwrap_or_default())
    }

    /// The address's pointer and length (`None` without one, as the kernel takes a null
    /// pointer or a zero length).
    fn name(&self) -> Option<(u64, usize)> {
        let at = self.word(0);
        let len = i32::from_ne_bytes(self.0[8..12].try_into().unwrap_or_default());
        (at != 0 && len != 0).then_some((at, len as u32 as usize))
    }

    /// Whether the message names an address.
    pub(super) fn named(&self) -> bool {
        self.name().is_some()
    }
}

/// The headers of a `sendmsg(fd, msg, ..)` (`vector`: false) or `sendmmsg(fd, msgvec, vlen,
/// ..)` call at `at`: one, or the first `vlen` (at most [`MAX_VECTOR`], as the kernel sends).
pub(super) fn headers(memory: &Memory, at: u64, vector: Option<u64>) -> Result<Vec<Header>, i32> {
    let (count, stride) = match vector {
        None => (1, MSGHDR),
        Some(vlen) => ((vlen as u32 as usize).min(MAX_VECTOR), MMSGHDR),
    };
    let mut raw = vec![0u8; count * stride];
    memory.read(at, &mut raw)?;
    Ok(raw
        .chunks_exact(stride)
        .map(|c| Header(c[..MSGHDR].try_into().unwrap_or([0; MSGHDR])))
        .collect())
}

/// Where `sendmmsg()` reports the length of message `i` of the vector at `at`.
pub(super) fn sent_length_at(at: u64, i: usize) -> u64 {
    at + (i * MMSGHDR + MSGHDR) as u64
}

/// A message's copies: its address, data (the `iovec`s', at most `max_data` bytes; more
/// fails with `EMSGSIZE`, a datagram's limit) and control messages.
pub(super) struct Message {
    pub name: Vec<u8>,
    pub data: Vec<u8>,
    pub control: Vec<u8>,
}

/// Copies the message `header` describes.
pub(super) fn read(memory: &Memory, header: &Header, max_data: usize) -> Result<Message, i32> {
    let name = match header.name() {
        Some((at, len)) => {
            let mut name = vec![0u8; len.min(MAX_ADDRESS)];
            memory.read(at, &mut name)?;
            name
        }
        None => Vec::new(),
    };
    let (iov, iovlen) = (header.word(16), header.word(24) as usize);
    if iovlen > MAX_VECTOR {
        return Err(libc::EMSGSIZE);
    }
    let mut vectors = vec![0u8; iovlen * 16];
    if iovlen > 0 {
        memory.read(iov, &mut vectors)?;
    }
    let mut parts = Vec::with_capacity(iovlen);
    let mut total = 0usize;
    for v in vectors.as_chunks::<16>().0 {
        let (at, len) = v.split_at(8);
        let at = u64::from_ne_bytes(at.try_into().unwrap_or_default());
        let len = u64::from_ne_bytes(len.try_into().unwrap_or_default()) as usize;
        total = total.saturating_add(len);
        if total > max_data {
            return Err(libc::EMSGSIZE);
        }
        parts.push((at, len));
    }
    let mut data = vec![0u8; total];
    let mut filled = 0;
    for (at, len) in parts {
        memory.read(at, &mut data[filled..filled + len])?;
        filled += len;
    }
    let (control_at, control_len) = (header.word(32), header.word(40) as usize);
    let control = match (control_at, control_len) {
        (0, _) | (_, 0) => Vec::new(),
        (_, len) if len > MAX_CONTROL => return Err(libc::ENOBUFS),
        (at, len) => {
            let mut control = vec![0u8; len];
            memory.read(at, &mut control)?;
            control
        }
    };
    control_check(&control)?;
    Ok(Message {
        name,
        data,
        control,
    })
}

// include/uapi/linux/in.h, in6.h, udp.h
const IP_TOS: i32 = 1;
const IP_TTL: i32 = 2;
const IP_PKTINFO: i32 = 8;
const IPV6_PKTINFO: i32 = 50;
const IPV6_HOPLIMIT: i32 = 52;
const IPV6_DONTFRAG: i32 = 62;
const IPV6_TCLASS: i32 = 67;
const UDP_SEGMENT: i32 = 103;

/// The control messages the broker carries on a datagram it sends: its type of service or
/// traffic class, hop limit, source address (`*_PKTINFO`, which the kernel checks is the
/// host's), don't-fragment, and UDP segmentation (GSO, QUIC's). Anything else fails with
/// `EINVAL`: notably source routes (`IP_RETOPTS`, `IPV6_RTHDR`), which send a packet to
/// their first hop first, and IPv6 option headers.
fn control_check(control: &[u8]) -> Outcome {
    let mut rest = control;
    while rest.len() >= 16 {
        let len = u64::from_ne_bytes(rest[..8].try_into().unwrap_or_default()) as usize;
        let level = i32::from_ne_bytes(rest[8..12].try_into().unwrap_or_default());
        let kind = i32::from_ne_bytes(rest[12..16].try_into().unwrap_or_default());
        if len < 16 || len > rest.len() {
            return Err(libc::EINVAL);
        }
        let allowed = match level {
            libc::IPPROTO_IP => matches!(kind, IP_TOS | IP_TTL | IP_PKTINFO),
            libc::IPPROTO_IPV6 => matches!(
                kind,
                IPV6_PKTINFO | IPV6_HOPLIMIT | IPV6_DONTFRAG | IPV6_TCLASS
            ),
            libc::IPPROTO_UDP => kind == UDP_SEGMENT,
            _ => false,
        };
        if !allowed {
            return Err(libc::EINVAL);
        }
        rest = &rest[len.next_multiple_of(8).min(rest.len())..];
    }
    Ok(None)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cmsg(level: i32, kind: i32, data: &[u8]) -> Vec<u8> {
        let mut c = ((16 + data.len()) as u64).to_ne_bytes().to_vec();
        c.extend(level.to_ne_bytes());
        c.extend(kind.to_ne_bytes());
        c.extend(data);
        c.resize(c.len().next_multiple_of(8), 0);
        c
    }

    #[test]
    fn control_messages() {
        assert_eq!(control_check(&[]), Ok(None));
        let tos = cmsg(libc::IPPROTO_IP, IP_TOS, &[0x10, 0, 0, 0]);
        let gso = cmsg(libc::IPPROTO_UDP, UDP_SEGMENT, &[0x80, 5]);
        assert_eq!(control_check(&[tos.clone(), gso].concat()), Ok(None));
        // IP_RETOPTS, IPV6_RTHDR, IPV6_DSTOPTS, SCM_RIGHTS.
        for (level, kind) in [
            (libc::IPPROTO_IP, 7),
            (libc::IPPROTO_IPV6, 57),
            (libc::IPPROTO_IPV6, 59),
            (libc::SOL_SOCKET, libc::SCM_RIGHTS),
        ] {
            let bad = [tos.clone(), cmsg(level, kind, &[0; 8])].concat();
            assert_eq!(control_check(&bad), Err(libc::EINVAL), "{level} {kind}");
        }
        // A length past the buffer, or shorter than a header.
        let mut long = tos.clone();
        long[..8].copy_from_slice(&64u64.to_ne_bytes());
        assert_eq!(control_check(&long), Err(libc::EINVAL));
        let mut short = tos;
        short[..8].copy_from_slice(&8u64.to_ne_bytes());
        assert_eq!(control_check(&short), Err(libc::EINVAL));
    }

    #[test]
    fn reads_this_process() {
        let me = Memory {
            pid: std::process::id() as libc::pid_t,
        };
        let address = [2u8, 0, 0, 53, 127, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0];
        let (a, b) = (*b"hello ", *b"world");
        let iov = [
            libc::iovec {
                iov_base: a.as_ptr() as *mut _,
                iov_len: a.len(),
            },
            libc::iovec {
                iov_base: b.as_ptr() as *mut _,
                iov_len: b.len(),
            },
        ];
        let tos = cmsg(libc::IPPROTO_IP, IP_TOS, &[0x10, 0, 0, 0]);
        // SAFETY: a zeroed msghdr is valid; its pointers name the locals above.
        let mut m: [libc::mmsghdr; 2] = unsafe { std::mem::zeroed() };
        m[0].msg_hdr.msg_name = address.as_ptr() as *mut _;
        m[0].msg_hdr.msg_namelen = address.len() as u32;
        m[0].msg_hdr.msg_iov = iov.as_ptr() as *mut _;
        m[0].msg_hdr.msg_iovlen = 2;
        m[0].msg_hdr.msg_control = tos.as_ptr() as *mut _;
        m[0].msg_hdr.msg_controllen = tos.len();
        m[1].msg_hdr.msg_name = address.as_ptr() as *mut _;
        let at = m.as_ptr() as u64;
        let h = headers(&me, at, Some(2)).unwrap();
        assert_eq!(h.len(), 2);
        assert!(h[0].named());
        assert!(!h[1].named(), "a zero length is no address");
        let msg = read(&me, &h[0], 1 << 16).unwrap();
        assert_eq!(msg.name, address);
        assert_eq!(msg.data, b"hello world");
        assert_eq!(msg.control, tos);
        assert_eq!(read(&me, &h[0], 4).err(), Some(libc::EMSGSIZE));
        assert_eq!(
            sent_length_at(at, 1),
            &raw const m[1].msg_len as u64,
            "msg_len's place"
        );
        let one = headers(&me, &raw const m[0].msg_hdr as u64, None).unwrap();
        assert!(one.len() == 1 && one[0].named());
    }
}
