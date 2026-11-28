//! The links of the app's network namespace: `lo`, up, and `wlan0`, a dummy link that
//! mirrors the host's default-route link ([`HostLink`]) with the same index (so interface
//! indexes the app passes to its host sockets, such as IPv6 scope ids or multicast
//! interfaces, name the right host link), MTU and addresses, the MAC address
//! 02:00:00:00:00:00, default routes, and an IPv6 link-local address of its own only when
//! the host link has one. Changes are diffed, so the app's namespace only
//! changes when the mirrored facts do. Spec: rtnetlink(7), include/uapi/linux/if_addr.h,
//! if_link.h, rtnetlink.h.

use std::{io, net::UdpSocket};

use crate::natives::network::netlink::{NLMSG_HDRLEN, Socket, align, attrs};

use super::APP_LINK;

// include/uapi/linux/if_link.h, if_addr.h, rtnetlink.h
const IFLA_ADDRESS: u16 = 1;
const IFLA_IFNAME: u16 = 3;
const IFLA_MTU: u16 = 4;
const IFLA_LINKINFO: u16 = 18;
const IFLA_INFO_KIND: u16 = 1;
const IFLA_AF_SPEC: u16 = 26;
const IFLA_INET6_ADDR_GEN_MODE: u16 = 8;
const IN6_ADDR_GEN_MODE_NONE: u8 = 1;
const IFA_ADDRESS: u16 = 1;
const IFA_LOCAL: u16 = 2;
const IFA_F_NODAD: u8 = 0x02;
const RTA_OIF: u16 = 4;
const RT_TABLE_MAIN: u8 = 254;
const RTPROT_BOOT: u8 = 3;
const RT_SCOPE_UNIVERSE: u8 = 0;
const RT_SCOPE_LINK: u8 = 253;
const RTN_UNICAST: u8 = 1;
/// What Android 11+ shows apps as a link's MAC address.
const MAC: [u8; 6] = [2, 0, 0, 0, 0, 0];
/// Public addresses whose routes pick the default link; nothing is sent to them.
const PROBES: [&str; 2] = ["8.8.8.8:53", "[2001:4860:4860::8888]:53"];

/// An address of a link.
#[derive(Clone, Debug, PartialEq, Eq)]
pub(super) struct Address {
    family: u8,
    prefix: u8,
    bytes: Vec<u8>,
}

/// The host link the default route leaves through.
#[derive(Debug, PartialEq, Eq)]
pub(super) struct HostLink {
    pub name: String,
    index: u32,
    mtu: u32,
    /// Its addresses but IPv6 link-local ones (the kernel makes `wlan0`'s from its MAC).
    addresses: Vec<Address>,
    /// Whether it has an IPv6 link-local address (else IPv6 is off there, and `wlan0` gets
    /// none either).
    link_local: bool,
}

/// The host's default-route link, read in the host's namespace: the link holding the local
/// address a UDP socket connected towards a public address gets. `None` when offline.
pub(super) fn host_default() -> Option<HostLink> {
    let local = PROBES.iter().find_map(|probe| {
        let any = if probe.starts_with('[') {
            "[::]:0"
        } else {
            "0.0.0.0:0"
        };
        let socket = UdpSocket::bind(any).ok()?;
        socket.connect(probe).ok()?;
        let ip = socket.local_addr().ok()?.ip();
        let bytes = match ip {
            std::net::IpAddr::V4(v4) => v4.octets().to_vec(),
            std::net::IpAddr::V6(v6) => v6.octets().to_vec(),
        };
        Some(bytes)
    })?;
    let socket = Socket::open(libc::NETLINK_ROUTE, 0).ok()?;
    let all = addresses(&socket).ok()?;
    let index = all
        .iter()
        .find(|(_, a)| a.bytes == local)
        .map(|&(i, _)| i)?;
    let mut name = [0 as libc::c_char; libc::IF_NAMESIZE];
    // SAFETY: if_indextoname(3) writes at most IF_NAMESIZE bytes into `name`.
    if unsafe { libc::if_indextoname(index, name.as_mut_ptr()) }.is_null() {
        return None;
    }
    // SAFETY: if_indextoname NUL-terminated `name`.
    let name = unsafe { std::ffi::CStr::from_ptr(name.as_ptr()) }
        .to_string_lossy()
        .into_owned();
    let mtu = std::fs::read_to_string(format!("/sys/class/net/{name}/mtu"))
        .ok()
        .and_then(|m| m.trim().parse().ok())
        .unwrap_or(1500);
    let (link_locals, addresses): (Vec<Address>, Vec<Address>) = all
        .into_iter()
        .filter(|(i, _)| *i == index)
        .map(|(_, a)| a)
        .partition(link_local);
    Some(HostLink {
        name,
        index,
        mtu,
        addresses,
        link_local: !link_locals.is_empty(),
    })
}

fn link_local(a: &Address) -> bool {
    a.family == libc::AF_INET6 as u8 && a.bytes[0] == 0xfe && a.bytes[1] & 0xc0 == 0x80
}

/// Every address of the host's links (read in the host's namespace).
pub(super) fn host_addresses() -> io::Result<Vec<std::net::IpAddr>> {
    let socket = Socket::open(libc::NETLINK_ROUTE, 0)?;
    let all = addresses(&socket)?;
    Ok(all
        .into_iter()
        .filter_map(|(_, a)| match a.bytes.len() {
            4 => Some(<[u8; 4]>::try_from(a.bytes).ok()?.into()),
            16 => Some(<[u8; 16]>::try_from(a.bytes).ok()?.into()),
            _ => None,
        })
        .collect())
}

/// Every address on `socket`'s namespace, with its link's index.
fn addresses(socket: &Socket) -> io::Result<Vec<(u32, Address)>> {
    let request = Msg::new(
        libc::RTM_GETADDR,
        libc::NLM_F_DUMP as u16,
        &ifaddrmsg(0, 0, 0, 0, 0),
    );
    let mut all = Vec::new();
    socket.transact(&request.done(), |payload| {
        all.extend(parse_address(payload));
    })?;
    Ok(all)
}

/// An `RTM_NEWADDR` message's link index and address (`IFA_LOCAL`, else `IFA_ADDRESS`).
fn parse_address(payload: &[u8]) -> Option<(u32, Address)> {
    let header = payload.get(..8)?;
    let (family, prefix) = (header[0], header[1]);
    let index = u32::from_ne_bytes(header[4..8].try_into().ok()?);
    let (mut local, mut address) = (None, None);
    for (kind, value) in attrs(payload.get(8..)?) {
        match kind {
            IFA_LOCAL => local = Some(value),
            IFA_ADDRESS => address = Some(value),
            _ => {}
        }
    }
    let bytes = local.or(address)?.to_vec();
    let size = match family as libc::c_int {
        libc::AF_INET => 4,
        libc::AF_INET6 => 16,
        _ => return None,
    };
    (bytes.len() == size).then_some((
        index,
        Address {
            family,
            prefix,
            bytes,
        },
    ))
}

/// The app namespace's links, as last set.
pub(super) struct Mirror {
    socket: Socket,
    /// `wlan0`'s index and whether it makes an IPv6 link-local address, once made.
    made: Option<(u32, bool)>,
    mtu: u32,
    addresses: Vec<Address>,
    /// Whether the IPv4 and IPv6 default routes are set.
    routes: [bool; 2],
}

impl Mirror {
    /// Takes the namespace's rtnetlink `socket` and brings `lo` up.
    pub(super) fn new(socket: Socket) -> io::Result<Mirror> {
        let up = libc::IFF_UP as u32;
        socket.transact(
            &Msg::new(libc::RTM_NEWLINK, 0, &ifinfomsg(1, up, up)).done(),
            |_| {},
        )?;
        Ok(Mirror {
            socket,
            made: None,
            mtu: 0,
            addresses: Vec::new(),
            routes: [false; 2],
        })
    }

    /// Makes `wlan0` mirror `host` (offline: no addresses, no routes).
    pub(super) fn update(&mut self, host: Option<&HostLink>) -> io::Result<()> {
        let Some(host) = host else {
            self.set_addresses(&[])?;
            return self.set_routes(&[]);
        };
        if self.made != Some((host.index, host.link_local)) {
            if let Some((old, _)) = self.made.take() {
                let gone = Msg::new(libc::RTM_DELLINK, 0, &ifinfomsg(old, 0, 0));
                self.transact(gone)?;
            }
            self.addresses.clear();
            self.routes = [false; 2];
            let kind = attr(IFLA_INFO_KIND, b"dummy");
            let create = Msg::new(
                libc::RTM_NEWLINK,
                (libc::NLM_F_CREATE | libc::NLM_F_EXCL) as u16,
                &ifinfomsg(host.index, 0, 0),
            )
            .attr(IFLA_IFNAME, format!("{APP_LINK}\0").as_bytes())
            .attr(IFLA_ADDRESS, &MAC)
            .attr(IFLA_MTU, &host.mtu.to_ne_bytes())
            .attr(IFLA_LINKINFO, &kind);
            self.transact(create)?;
            if !host.link_local {
                // Set before the link is up, when the kernel would make the address; fails
                // where IPv6 is off altogether, which is as good.
                let mode = attr(IFLA_INET6_ADDR_GEN_MODE, &[IN6_ADDR_GEN_MODE_NONE]);
                let no_link_local = Msg::new(libc::RTM_NEWLINK, 0, &ifinfomsg(host.index, 0, 0))
                    .attr(IFLA_AF_SPEC, &attr(libc::AF_INET6 as u16, &mode));
                let _ = self.transact(no_link_local);
            }
            let up = libc::IFF_UP as u32;
            self.transact(Msg::new(
                libc::RTM_NEWLINK,
                0,
                &ifinfomsg(host.index, up, up),
            ))?;
            self.made = Some((host.index, host.link_local));
            self.mtu = host.mtu;
        } else if self.mtu != host.mtu {
            let mtu = Msg::new(libc::RTM_NEWLINK, 0, &ifinfomsg(host.index, 0, 0))
                .attr(IFLA_MTU, &host.mtu.to_ne_bytes());
            self.transact(mtu)?;
            self.mtu = host.mtu;
        }
        self.set_addresses(&host.addresses)?;
        self.set_routes(&host.addresses)
    }

    fn set_addresses(&mut self, want: &[Address]) -> io::Result<()> {
        let Some((index, _)) = self.made else {
            return Ok(());
        };
        for gone in self.addresses.iter().filter(|a| !want.contains(a)) {
            self.transact(address(libc::RTM_DELADDR, 0, index, gone))?;
        }
        for new in want.iter().filter(|a| !self.addresses.contains(a)) {
            let flags = (libc::NLM_F_CREATE | libc::NLM_F_REPLACE) as u16;
            self.transact(address(libc::RTM_NEWADDR, flags, index, new))?;
        }
        self.addresses = want.to_vec();
        Ok(())
    }

    /// Sets a default route for each family `addresses` has, and removes the others.
    fn set_routes(&mut self, addresses: &[Address]) -> io::Result<()> {
        let Some((index, _)) = self.made else {
            return Ok(());
        };
        for (i, family) in [libc::AF_INET as u8, libc::AF_INET6 as u8]
            .into_iter()
            .enumerate()
        {
            let want = addresses.iter().any(|a| a.family == family);
            if want == self.routes[i] {
                continue;
            }
            let scope = match family as libc::c_int {
                libc::AF_INET => RT_SCOPE_LINK,
                _ => RT_SCOPE_UNIVERSE,
            };
            let (kind, flags) = match want {
                true => (
                    libc::RTM_NEWROUTE,
                    (libc::NLM_F_CREATE | libc::NLM_F_REPLACE) as u16,
                ),
                false => (libc::RTM_DELROUTE, 0),
            };
            let route =
                Msg::new(kind, flags, &rtmsg(family, scope)).attr(RTA_OIF, &index.to_ne_bytes());
            match self.transact(route) {
                // Gone with the last address already.
                Err(e) if !want && e.raw_os_error() == Some(libc::ESRCH) => {}
                r => r?,
            }
            self.routes[i] = want;
        }
        Ok(())
    }

    fn transact(&self, msg: Msg) -> io::Result<()> {
        self.socket.transact(&msg.done(), |_| {})
    }
}

/// An rtnetlink request: header, fixed part, attributes.
struct Msg(Vec<u8>);

impl Msg {
    /// A request (with an acknowledgement unless it is a dump).
    fn new(kind: u16, flags: u16, fixed: &[u8]) -> Msg {
        // NLM_F_DUMP's bits are NLM_F_REPLACE and NLM_F_EXCL of other requests.
        let dump = libc::NLM_F_DUMP as u16;
        let ack = match flags & dump == dump {
            true => 0,
            false => libc::NLM_F_ACK as u16,
        };
        let mut m = Vec::with_capacity(128);
        m.extend_from_slice(&[0; 4]); // length, in `done`
        m.extend_from_slice(&kind.to_ne_bytes());
        m.extend_from_slice(&(libc::NLM_F_REQUEST as u16 | ack | flags).to_ne_bytes());
        m.extend_from_slice(&1u32.to_ne_bytes()); // sequence
        m.extend_from_slice(&0u32.to_ne_bytes()); // port: the kernel's
        debug_assert_eq!(m.len(), NLMSG_HDRLEN);
        m.extend_from_slice(fixed);
        m.resize(align(m.len()), 0);
        Msg(m)
    }

    fn attr(mut self, kind: u16, value: &[u8]) -> Msg {
        self.0.extend(attr(kind, value));
        self
    }

    fn done(mut self) -> Vec<u8> {
        let len = (self.0.len() as u32).to_ne_bytes();
        self.0[..4].copy_from_slice(&len);
        self.0
    }
}

fn attr(kind: u16, value: &[u8]) -> Vec<u8> {
    let mut a = Vec::with_capacity(align(4 + value.len()));
    a.extend_from_slice(&((4 + value.len()) as u16).to_ne_bytes());
    a.extend_from_slice(&kind.to_ne_bytes());
    a.extend_from_slice(value);
    a.resize(align(a.len()), 0);
    a
}

/// `struct ifinfomsg` of link `index` with `flags` (the bits in `change`).
fn ifinfomsg(index: u32, flags: u32, change: u32) -> [u8; 16] {
    let mut m = [0u8; 16];
    m[4..8].copy_from_slice(&index.to_ne_bytes());
    m[8..12].copy_from_slice(&flags.to_ne_bytes());
    m[12..16].copy_from_slice(&change.to_ne_bytes());
    m
}

fn ifaddrmsg(family: u8, prefix: u8, flags: u8, scope: u8, index: u32) -> [u8; 8] {
    let mut m = [family, prefix, flags, scope, 0, 0, 0, 0];
    m[4..8].copy_from_slice(&index.to_ne_bytes());
    m
}

/// `struct rtmsg` of a default route in the main table.
fn rtmsg(family: u8, scope: u8) -> [u8; 12] {
    [
        family,
        0,
        0,
        0,
        RT_TABLE_MAIN,
        RTPROT_BOOT,
        scope,
        RTN_UNICAST,
        0,
        0,
        0,
        0,
    ]
}

/// An `RTM_NEWADDR`/`RTM_DELADDR` request for `a` on link `index`.
fn address(kind: u16, flags: u16, index: u32, a: &Address) -> Msg {
    let v6 = a.family == libc::AF_INET6 as u8;
    let ifa_flags = if v6 { IFA_F_NODAD } else { 0 };
    let msg = Msg::new(
        kind,
        flags,
        &ifaddrmsg(a.family, a.prefix, ifa_flags, RT_SCOPE_UNIVERSE, index),
    )
    .attr(IFA_ADDRESS, &a.bytes);
    match v6 {
        true => msg,
        false => msg.attr(IFA_LOCAL, &a.bytes),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn address_messages_round_trip() {
        let a = Address {
            family: libc::AF_INET as u8,
            prefix: 24,
            bytes: vec![192, 168, 0, 7],
        };
        let m = address(libc::RTM_NEWADDR, 0, 3, &a).done();
        assert_eq!(
            u32::from_ne_bytes(m[..4].try_into().unwrap()) as usize,
            m.len()
        );
        assert_eq!(parse_address(&m[NLMSG_HDRLEN..]), Some((3, a)));
        let v6 = Address {
            family: libc::AF_INET6 as u8,
            prefix: 64,
            bytes: [0x20, 1, 0xd, 0xb8].into_iter().chain([0; 12]).collect(),
        };
        let m = address(libc::RTM_NEWADDR, 0, 9, &v6).done();
        assert_eq!(parse_address(&m[NLMSG_HDRLEN..]), Some((9, v6.clone())));
        assert!(!link_local(&v6));
        let mut ll = v6;
        ll.bytes[..2].copy_from_slice(&[0xfe, 0x80]);
        assert!(link_local(&ll));
    }

    #[test]
    fn a_link_request_carries_its_attributes() {
        let m = Msg::new(libc::RTM_NEWLINK, 0, &ifinfomsg(4, 1, 1))
            .attr(IFLA_IFNAME, b"wlan0\0")
            .attr(IFLA_LINKINFO, &attr(IFLA_INFO_KIND, b"dummy"))
            .done();
        let found: Vec<(u16, &[u8])> = attrs(&m[NLMSG_HDRLEN + 16..]).collect();
        assert_eq!(found[0], (IFLA_IFNAME, &b"wlan0\0"[..]));
        let kind: Vec<_> = attrs(found[1].1).collect();
        assert_eq!(kind, [(IFLA_INFO_KIND, &b"dummy"[..])]);
    }

    #[test]
    fn host_default_is_a_host_link() {
        // Offline machines have none; otherwise it names a real link with an address.
        if let Some(link) = host_default() {
            assert!(!link.name.is_empty() && link.index > 1, "{link:?}");
            assert!(!link.addresses.is_empty());
        }
    }
}
