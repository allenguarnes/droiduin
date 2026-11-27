//! Netlink for [`super`]: an rtnetlink subscription to link, address and route changes
//! (rtnetlink(7)), and nl80211 queries for the network a wireless link is connected to
//! (generic netlink; include/uapi/linux/nl80211.h, genetlink.h). The socket and attribute
//! helpers also serve the sandbox's rtnetlink requests (`crate::sandbox::net`).

use std::{
    io,
    os::fd::{FromRawFd, OwnedFd},
    time::Duration,
};

use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    io::Errno,
};

pub(crate) const NLMSG_HDRLEN: usize = 16;
const GENL_HDRLEN: usize = 4;

// genetlink control family.
const GENL_ID_CTRL: u16 = 0x10;
const CTRL_CMD_GETFAMILY: u8 = 3;
const CTRL_ATTR_FAMILY_ID: u16 = 1;
const CTRL_ATTR_FAMILY_NAME: u16 = 2;

// nl80211.
const NL80211_CMD_GET_STATION: u8 = 17;
const NL80211_CMD_GET_INTERFACE: u8 = 5;
const NL80211_ATTR_IFINDEX: u16 = 3;
const NL80211_ATTR_MAC: u16 = 6;
const NL80211_ATTR_STA_INFO: u16 = 21;
const NL80211_ATTR_WIPHY_FREQ: u16 = 38;
const NL80211_ATTR_SSID: u16 = 52;
const NL80211_STA_INFO_SIGNAL: u16 = 7;
const NL80211_STA_INFO_TX_BITRATE: u16 = 8;
const NL80211_STA_INFO_RX_BITRATE: u16 = 14;
const NL80211_RATE_INFO_BITRATE: u16 = 1;
const NL80211_RATE_INFO_BITRATE32: u16 = 5;

/// How long a burst of changes may pause and still count as one change.
const SETTLE: Duration = Duration::from_millis(100);

/// A netlink socket.
pub(crate) struct Socket(OwnedFd);

impl From<OwnedFd> for Socket {
    fn from(fd: OwnedFd) -> Self {
        Socket(fd)
    }
}

impl Socket {
    /// A socket of `protocol` that joins multicast `groups`.
    pub(crate) fn open(protocol: libc::c_int, groups: u32) -> io::Result<Self> {
        // SAFETY: plain syscall; the result is checked.
        let fd = unsafe {
            libc::socket(
                libc::AF_NETLINK,
                libc::SOCK_RAW | libc::SOCK_CLOEXEC,
                protocol,
            )
        };
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        // SAFETY: `fd` is a new descriptor nothing else owns.
        let socket = Socket(unsafe { OwnedFd::from_raw_fd(fd) });
        // SAFETY: sockaddr_nl is plain data; all-zero is valid.
        let mut addr: libc::sockaddr_nl = unsafe { std::mem::zeroed() };
        addr.nl_family = libc::AF_NETLINK as u16;
        addr.nl_groups = groups;
        // SAFETY: `addr` is a valid sockaddr_nl of the given size.
        let bound = unsafe {
            libc::bind(
                fd,
                (&raw const addr).cast(),
                size_of::<libc::sockaddr_nl>() as u32,
            )
        };
        if bound < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(socket)
    }

    fn recv(&self, buf: &mut [u8]) -> io::Result<usize> {
        loop {
            match rustix::io::read(&self.0, &mut *buf) {
                Err(Errno::INTR) => {}
                r => return r.map_err(Into::into),
            }
        }
    }

    /// Sends request `msg` to the kernel and calls `each` with the payload of every reply
    /// message, until the single reply, the end of a dump, or an error.
    pub(crate) fn transact(&self, msg: &[u8], mut each: impl FnMut(&[u8])) -> io::Result<()> {
        rustix::io::write(&self.0, msg)?;
        let mut buf = vec![0u8; 32 * 1024];
        loop {
            let n = self.recv(&mut buf)?;
            let mut b = &buf[..n];
            while b.len() >= NLMSG_HDRLEN {
                let len = u32::from_ne_bytes(b[0..4].try_into().unwrap()) as usize;
                let kind = u16::from_ne_bytes([b[4], b[5]]);
                let flags = u16::from_ne_bytes([b[6], b[7]]);
                if len < NLMSG_HDRLEN || len > b.len() {
                    return Err(io::Error::other("truncated netlink message"));
                }
                let payload = &b[NLMSG_HDRLEN..len];
                match kind as libc::c_int {
                    libc::NLMSG_DONE => return Ok(()),
                    libc::NLMSG_ERROR => {
                        let code = payload
                            .get(..4)
                            .map_or(0, |c| i32::from_ne_bytes(c.try_into().unwrap()));
                        return match code {
                            0 => Ok(()),
                            c => Err(io::Error::from_raw_os_error(-c)),
                        };
                    }
                    _ => each(payload),
                }
                if flags & libc::NLM_F_MULTI as u16 == 0 {
                    return Ok(());
                }
                b = &b[align(len).min(b.len())..];
            }
        }
    }
}

/// A subscription to rtnetlink's link, address and route groups.
pub(crate) struct Subscription(Socket);

impl Subscription {
    pub(crate) fn open() -> io::Result<Self> {
        let groups = libc::RTMGRP_LINK
            | libc::RTMGRP_IPV4_IFADDR
            | libc::RTMGRP_IPV4_ROUTE
            | libc::RTMGRP_IPV6_IFADDR
            | libc::RTMGRP_IPV6_ROUTE;
        Socket::open(libc::NETLINK_ROUTE, groups as u32).map(Subscription)
    }

    /// The socket, to poll.
    pub(crate) fn fd(&self) -> &OwnedFd {
        &self.0.0
    }

    /// Reads the notifications queued now, without blocking.
    pub(crate) fn drain(&self) -> io::Result<()> {
        let mut buf = vec![0u8; 16 * 1024];
        loop {
            match rustix::net::recv(&self.0.0, &mut buf[..], rustix::net::RecvFlags::DONTWAIT) {
                Ok(_) | Err(Errno::NOBUFS) | Err(Errno::INTR) => {}
                Err(Errno::AGAIN) => return Ok(()),
                Err(e) => return Err(e.into()),
            }
        }
    }

    /// Blocks until a notification arrives, then drains notifications until none came for
    /// [`SETTLE`]. A receive buffer overrun (`ENOBUFS`) also means something changed.
    pub(super) fn wait(&self) -> io::Result<()> {
        let mut buf = vec![0u8; 16 * 1024];
        let drain = |buf: &mut [u8]| match self.0.recv(buf) {
            Err(e) if e.raw_os_error() == Some(libc::ENOBUFS) => Ok(0),
            r => r,
        };
        drain(&mut buf)?;
        let timeout = Timespec::try_from(SETTLE).map_err(io::Error::other)?;
        loop {
            let mut fds = [PollFd::new(&self.0.0, PollFlags::IN)];
            match poll(&mut fds, Some(&timeout)) {
                Ok(0) => return Ok(()),
                Ok(_) => drain(&mut buf).map(drop)?,
                Err(Errno::INTR) => {}
                Err(e) => return Err(e.into()),
            }
        }
    }
}

/// The network a wireless link is connected to, as far as nl80211 tells.
#[derive(Debug, Default, PartialEq)]
pub(super) struct WifiLink {
    pub(super) ssid: Option<Vec<u8>>,
    pub(super) bssid: Option<[u8; 6]>,
    pub(super) frequency: Option<u32>,
    pub(super) signal: Option<i8>,
    pub(super) tx_mbps: Option<u32>,
    pub(super) rx_mbps: Option<u32>,
}

/// Asks nl80211 about link `ifindex`: the interface (SSID, frequency), then its stations
/// (in station mode, the access point: BSSID, signal, bit rates).
pub(super) fn wifi_link(ifindex: u32) -> io::Result<WifiLink> {
    let socket = Socket::open(libc::NETLINK_GENERIC, 0)?;
    let mut family = None;
    socket.transact(
        &request(
            GENL_ID_CTRL,
            0,
            CTRL_CMD_GETFAMILY,
            CTRL_ATTR_FAMILY_NAME,
            b"nl80211\0",
        ),
        |payload| {
            family = attrs(genl_attrs(payload))
                .find(|&(t, _)| t == CTRL_ATTR_FAMILY_ID)
                .and_then(|(_, v)| Some(u16::from_ne_bytes(v.get(..2)?.try_into().ok()?)));
        },
    )?;
    let family = family.ok_or_else(|| io::Error::other("no nl80211 family"))?;
    let index = ifindex.to_ne_bytes();
    let mut link = WifiLink::default();
    socket.transact(
        &request(
            family,
            0,
            NL80211_CMD_GET_INTERFACE,
            NL80211_ATTR_IFINDEX,
            &index,
        ),
        |payload| interface(genl_attrs(payload), &mut link),
    )?;
    socket.transact(
        &request(
            family,
            libc::NLM_F_DUMP as u16,
            NL80211_CMD_GET_STATION,
            NL80211_ATTR_IFINDEX,
            &index,
        ),
        |payload| {
            if link.bssid.is_none() {
                station(genl_attrs(payload), &mut link);
            }
        },
    )?;
    Ok(link)
}

/// Fills `link` from a `NL80211_CMD_GET_INTERFACE` reply's attributes.
fn interface(payload: &[u8], link: &mut WifiLink) {
    for (kind, value) in attrs(payload) {
        match kind {
            NL80211_ATTR_SSID if !value.is_empty() => link.ssid = Some(value.to_vec()),
            NL80211_ATTR_WIPHY_FREQ => link.frequency = u32_of(value),
            _ => {}
        }
    }
}

/// Fills `link` from a `NL80211_CMD_GET_STATION` reply's attributes.
fn station(payload: &[u8], link: &mut WifiLink) {
    for (kind, value) in attrs(payload) {
        match kind {
            NL80211_ATTR_MAC => link.bssid = value.try_into().ok(),
            NL80211_ATTR_STA_INFO => {
                for (kind, value) in attrs(value) {
                    match kind {
                        NL80211_STA_INFO_SIGNAL => link.signal = value.first().map(|&s| s as i8),
                        NL80211_STA_INFO_TX_BITRATE => link.tx_mbps = mbps(value),
                        NL80211_STA_INFO_RX_BITRATE => link.rx_mbps = mbps(value),
                        _ => {}
                    }
                }
            }
            _ => {}
        }
    }
}

/// A nested `NL80211_RATE_INFO_*` bit rate (units of 100 kbit/s) in Mbit/s.
fn mbps(rate_info: &[u8]) -> Option<u32> {
    let (mut short, mut long) = (None, None);
    for (kind, value) in attrs(rate_info) {
        match kind {
            NL80211_RATE_INFO_BITRATE => {
                short = value
                    .get(..2)
                    .map(|v| u16::from_ne_bytes([v[0], v[1]]) as u32)
            }
            NL80211_RATE_INFO_BITRATE32 => long = u32_of(value),
            _ => {}
        }
    }
    long.or(short).map(|r| r / 10)
}

fn u32_of(value: &[u8]) -> Option<u32> {
    Some(u32::from_ne_bytes(value.get(..4)?.try_into().ok()?))
}

/// A generic netlink request with one attribute.
fn request(family: u16, flags: u16, cmd: u8, attr: u16, value: &[u8]) -> Vec<u8> {
    let mut m = Vec::with_capacity(NLMSG_HDRLEN + GENL_HDRLEN + 4 + align(value.len()));
    m.extend_from_slice(&[0; 4]); // length, below
    m.extend_from_slice(&family.to_ne_bytes());
    m.extend_from_slice(&(libc::NLM_F_REQUEST as u16 | flags).to_ne_bytes());
    m.extend_from_slice(&1u32.to_ne_bytes()); // sequence
    m.extend_from_slice(&0u32.to_ne_bytes()); // port: the kernel assigns ours
    m.extend_from_slice(&[cmd, 1, 0, 0]); // genlmsghdr: command, version
    m.extend_from_slice(&((4 + value.len()) as u16).to_ne_bytes());
    m.extend_from_slice(&attr.to_ne_bytes());
    m.extend_from_slice(value);
    m.resize(align(m.len()), 0);
    let len = (m.len() as u32).to_ne_bytes();
    m[..4].copy_from_slice(&len);
    m
}

/// The attributes after a generic netlink message's `genlmsghdr`.
fn genl_attrs(payload: &[u8]) -> &[u8] {
    payload.get(GENL_HDRLEN..).unwrap_or_default()
}

/// The `(type, value)` netlink attributes in `b`, nesting and byte-order flags cleared.
pub(crate) fn attrs(mut b: &[u8]) -> impl Iterator<Item = (u16, &[u8])> {
    std::iter::from_fn(move || {
        if b.len() < 4 {
            return None;
        }
        let len = u16::from_ne_bytes([b[0], b[1]]) as usize;
        let kind = u16::from_ne_bytes([b[2], b[3]]) & 0x3fff;
        if len < 4 || len > b.len() {
            return None;
        }
        let value = &b[4..len];
        b = &b[align(len).min(b.len())..];
        Some((kind, value))
    })
}

pub(crate) fn align(len: usize) -> usize {
    (len + 3) & !3
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attr(kind: u16, value: &[u8]) -> Vec<u8> {
        let mut a = ((4 + value.len()) as u16).to_ne_bytes().to_vec();
        a.extend_from_slice(&kind.to_ne_bytes());
        a.extend_from_slice(value);
        a.resize(align(a.len()), 0);
        a
    }

    #[test]
    fn request_layout() {
        let m = request(
            0x10,
            0,
            CTRL_CMD_GETFAMILY,
            CTRL_ATTR_FAMILY_NAME,
            b"nl80211\0",
        );
        assert_eq!(m.len(), 16 + 4 + 12);
        assert_eq!(u32::from_ne_bytes(m[0..4].try_into().unwrap()), 32);
        assert_eq!(&m[16..18], &[CTRL_CMD_GETFAMILY, 1]);
        assert_eq!(
            attrs(genl_attrs(&m[16..])).collect::<Vec<_>>(),
            [(2, &b"nl80211\0"[..])]
        );
    }

    #[test]
    fn interface_reply() {
        let mut p = attr(NL80211_ATTR_IFINDEX, &3u32.to_ne_bytes());
        p.extend(attr(NL80211_ATTR_SSID, b"Home"));
        p.extend(attr(NL80211_ATTR_WIPHY_FREQ, &5180u32.to_ne_bytes()));
        let mut link = WifiLink::default();
        interface(&p, &mut link);
        assert_eq!(link.ssid.as_deref(), Some(&b"Home"[..]));
        assert_eq!(link.frequency, Some(5180));
        // Not connected: no SSID attribute.
        let mut idle = WifiLink::default();
        interface(&attr(NL80211_ATTR_IFINDEX, &3u32.to_ne_bytes()), &mut idle);
        assert_eq!(idle, WifiLink::default());
    }

    #[test]
    fn station_reply() {
        let mut tx = attr(NL80211_RATE_INFO_BITRATE, &8667u16.to_ne_bytes());
        tx.extend(attr(NL80211_RATE_INFO_BITRATE32, &8667u32.to_ne_bytes()));
        let rx = attr(NL80211_RATE_INFO_BITRATE, &5850u16.to_ne_bytes());
        let mut info = attr(NL80211_STA_INFO_SIGNAL, &[(-58i8) as u8]);
        // Nested attributes carry NLA_F_NESTED.
        info.extend(attr(NL80211_STA_INFO_TX_BITRATE | 0x8000, &tx));
        info.extend(attr(NL80211_STA_INFO_RX_BITRATE | 0x8000, &rx));
        let mut p = attr(NL80211_ATTR_MAC, &[0xaa, 0xbb, 0xcc, 0x01, 0x02, 0x03]);
        p.extend(attr(NL80211_ATTR_STA_INFO | 0x8000, &info));
        let mut link = WifiLink::default();
        station(&p, &mut link);
        assert_eq!(link.bssid, Some([0xaa, 0xbb, 0xcc, 0x01, 0x02, 0x03]));
        assert_eq!(link.signal, Some(-58));
        assert_eq!(link.tx_mbps, Some(866));
        assert_eq!(link.rx_mbps, Some(585));
    }

    #[test]
    fn malformed_attributes_end_iteration() {
        assert_eq!(attrs(&[8, 0, 1, 0, 0]).count(), 0);
        assert_eq!(attrs(&[2, 0, 1, 0]).count(), 0);
    }
}
