//! Which IPv4/IPv6 destinations an app's socket may reach, decided by the broker on its own
//! copy of the address for `connect()` ([`super::connect`]) and for sends that name an
//! address ([`super::send`]).
//!
//! In order:
//! - an address of a family the socket doesn't take ([`family_check`]): `EAFNOSUPPORT`;
//! - the cloud metadata service: `ENETUNREACH` ([`host_local::metadata`]);
//! - the user's IP block rules (the hub's Networking page: every app's and this app's own,
//!   `settings::firewall`): `EHOSTUNREACH`, "no route to host", as a firewall that rejects
//!   with an ICMP host-unreachable answers. It names the destination as unreachable from
//!   this device rather than a server that refused (`ECONNREFUSED`), and apps handle it as
//!   any route failure: an error at once, and the next address of a host name tried
//!   (happy eyeballs). The rules are checked before a VPN's routing, so they hold whether
//!   or not a VPN covers the app;
//! - a destination of the host's own ([`super::host_local`]): `ECONNREFUSED` (as if nothing
//!   listened) unless it is (TCP) servers of sandboxed apps, the HTTP proxy the user set
//!   (`settings::proxy`; apps connect to it themselves, as on Android), or the host's DNS
//!   for an app without Droiduin's resolver (with it, the app's DNS goes there:
//!   `super::dns`).
//!
//! Specs: ip(7), ipv6(7), connect(2), sendto(2).

use std::{
    net::{IpAddr, SocketAddr},
    os::fd::OwnedFd,
};

use settings::firewall::{self, BlockRule, Transport};

use super::{
    host_local::{self, HostLocal, Listeners},
    seccomp,
};

/// What a destination is checked against.
pub(super) struct Policy<'a> {
    pub local: &'a HostLocal,
    pub listeners: &'a Listeners,
    /// The block rules that apply to the app.
    pub blocked: &'a [BlockRule],
    /// The host's DNS is reachable (the app has no resolver of Droiduin's).
    pub host_dns: bool,
    /// The HTTP proxy's addresses (reachable over TCP).
    pub http_proxy: &'a [SocketAddr],
}

impl Policy<'_> {
    /// Whether a socket of `transport` may reach `address` (a `sockaddr_in`/`sockaddr_in6`;
    /// other families and short ones are the kernel's to refuse).
    pub(super) fn check(&self, address: &[u8], transport: Option<Transport>) -> Result<(), i32> {
        let Some((ip, port)) = inet_address(address) else {
            return Ok(());
        };
        let ip = host_local::canonical(ip);
        if host_local::metadata(ip) {
            return Err(libc::ENETUNREACH);
        }
        if firewall::blocked(self.blocked, ip, port, transport) {
            return Err(libc::EHOSTUNREACH);
        }
        let reachable = !self.local.is_local(ip)
            || (self.host_dns && self.local.is_dns(ip, port))
            || (transport == Some(Transport::Tcp)
                && (host_local::reaches_apps(ip, port, self.listeners)
                    || self
                        .http_proxy
                        .iter()
                        .any(|a| host_local::canonical(a.ip()) == ip && a.port() == port)));
        match reachable {
            true => Ok(()),
            false => Err(libc::ECONNREFUSED),
        }
    }
}

/// Whether an IPv4/IPv6 socket of `domain` takes `address` under its family, checked before
/// the destination: IPv4 UDP sends an `AF_UNSPEC` address as an `AF_INET` one, which
/// [`Policy::check`] (taking other families as the kernel's to refuse) would let by. An
/// `AF_INET` address is an IPv6 socket's too (the kernel sends or connects it as IPv4), and
/// `AF_UNSPEC` a `connect()`'s (it disconnects, reaching nothing); anything else fails with
/// `EAFNOSUPPORT`, as the kernel answers most families.
pub(super) fn family_check(domain: i32, address: &[u8], connect: bool) -> Result<(), i32> {
    let Some(family) = address.get(..2) else {
        return Err(libc::EINVAL);
    };
    match (u16::from_ne_bytes([family[0], family[1]]) as i32, domain) {
        (libc::AF_UNSPEC, _) if connect => Ok(()),
        (libc::AF_INET, _) | (libc::AF_INET6, libc::AF_INET6) => Ok(()),
        _ => Err(libc::EAFNOSUPPORT),
    }
}

/// The transport of an IPv4/IPv6 socket: TCP for a stream socket, UDP for a UDP datagram
/// socket, `None` for anything else (ping).
pub(super) fn transport(socket: &OwnedFd) -> Option<Transport> {
    match seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_TYPE)? {
        libc::SOCK_STREAM => Some(Transport::Tcp),
        libc::SOCK_DGRAM => {
            let protocol = seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_PROTOCOL)?;
            (protocol == libc::IPPROTO_UDP).then_some(Transport::Udp)
        }
        _ => None,
    }
}

/// The IP address and port of a `sockaddr_in`/`sockaddr_in6`.
pub(super) fn inet_address(address: &[u8]) -> Option<(IpAddr, u16)> {
    let family = u16::from_ne_bytes(address.get(..2)?.try_into().ok()?);
    let port = u16::from_be_bytes(address.get(2..4)?.try_into().ok()?);
    let ip = match family as libc::c_int {
        libc::AF_INET => IpAddr::V4(<[u8; 4]>::try_from(address.get(4..8)?).ok()?.into()),
        libc::AF_INET6 if address.len() >= 24 => {
            IpAddr::V6(<[u8; 16]>::try_from(address.get(8..24)?).ok()?.into())
        }
        _ => return None,
    };
    Some((ip, port))
}

#[cfg(test)]
pub(super) mod tests {
    use super::*;

    pub(in super::super) fn sockaddr(ip: &str, port: u16) -> Vec<u8> {
        let ip: IpAddr = ip.parse().unwrap();
        let mut a = Vec::new();
        match ip {
            IpAddr::V4(v4) => {
                a.extend((libc::AF_INET as u16).to_ne_bytes());
                a.extend(port.to_be_bytes());
                a.extend(v4.octets());
                a.extend([0; 8]);
            }
            IpAddr::V6(v6) => {
                a.extend((libc::AF_INET6 as u16).to_ne_bytes());
                a.extend(port.to_be_bytes());
                a.extend([0; 4]);
                a.extend(v6.octets());
                a.extend([0; 4]);
            }
        }
        a
    }

    #[test]
    fn destinations() {
        let local = HostLocal::read();
        let dir = std::env::temp_dir().join(format!("droiduin-connect-{}", std::process::id()));
        let listeners = Listeners::new(dir);
        let blocked =
            firewall::parse_rules("198.51.100.0/24, 2001:db8:1::/48 udp, 192.0.2.9 tcp 443");
        let http_proxy = ["127.0.0.1:3128".parse().unwrap()];
        let policy = Policy {
            local: &local,
            listeners: &listeners,
            blocked: &blocked,
            host_dns: false,
            http_proxy: &http_proxy,
        };
        let tcp = Some(Transport::Tcp);
        let udp = Some(Transport::Udp);
        let check = |ip: &str, port, t| policy.check(&sockaddr(ip, port), t);
        for ip in [
            "127.0.0.1",
            "127.0.0.53",
            "0.0.0.0",
            "::1",
            "::",
            "::ffff:127.0.0.1",
        ] {
            assert_eq!(check(ip, 631, tcp), Err(libc::ECONNREFUSED), "{ip}");
            assert_eq!(check(ip, 5353, udp), Err(libc::ECONNREFUSED), "{ip}");
        }
        // The HTTP proxy, over TCP only.
        assert_eq!(check("127.0.0.1", 3128, tcp), Ok(()));
        assert_eq!(check("::ffff:127.0.0.1", 3128, tcp), Ok(()));
        assert_eq!(check("127.0.0.1", 3128, udp), Err(libc::ECONNREFUSED));
        assert_eq!(check("127.0.0.1", 3129, tcp), Err(libc::ECONNREFUSED));
        assert_eq!(check("169.254.169.254", 80, tcp), Err(libc::ENETUNREACH));
        assert_eq!(
            check("::ffff:169.254.169.254", 80, tcp),
            Err(libc::ENETUNREACH)
        );
        for ip in ["93.184.216.34", "192.0.2.7", "2001:db8::7", "169.254.1.1"] {
            assert_eq!(check(ip, 443, tcp), Ok(()), "{ip}");
        }
        // The block rules.
        assert_eq!(check("198.51.100.20", 80, tcp), Err(libc::EHOSTUNREACH));
        assert_eq!(
            check("::ffff:198.51.100.20", 53, udp),
            Err(libc::EHOSTUNREACH)
        );
        assert_eq!(check("198.51.100.20", 0, None), Err(libc::EHOSTUNREACH));
        assert_eq!(check("2001:db8:1::5", 53, udp), Err(libc::EHOSTUNREACH));
        assert_eq!(check("2001:db8:1::5", 443, tcp), Ok(()));
        assert_eq!(check("192.0.2.9", 443, tcp), Err(libc::EHOSTUNREACH));
        assert_eq!(check("192.0.2.9", 443, udp), Ok(()));
        // AF_UNSPEC (disconnecting a UDP socket) and short addresses: the kernel's call.
        assert_eq!(policy.check(&[0, 0], udp), Ok(()));
    }

    #[test]
    fn families() {
        let (v4, v6) = (libc::AF_INET, libc::AF_INET6);
        let mut unspec = sockaddr("127.0.0.1", 53);
        unspec[..2].copy_from_slice(&(libc::AF_UNSPEC as u16).to_ne_bytes());
        // IPv4 UDP would send this to 127.0.0.1: refused before the check that skips it.
        assert_eq!(family_check(v4, &unspec, false), Err(libc::EAFNOSUPPORT));
        assert_eq!(family_check(v6, &unspec, false), Err(libc::EAFNOSUPPORT));
        assert_eq!(family_check(v4, &unspec, true), Ok(()));
        assert_eq!(family_check(v4, &sockaddr("192.0.2.1", 1), false), Ok(()));
        assert_eq!(family_check(v6, &sockaddr("192.0.2.1", 1), true), Ok(()));
        assert_eq!(family_check(v6, &sockaddr("::1", 1), false), Ok(()));
        assert_eq!(
            family_check(v4, &sockaddr("::1", 1), false),
            Err(libc::EAFNOSUPPORT)
        );
        let mut unix = sockaddr("127.0.0.1", 1);
        unix[..2].copy_from_slice(&(libc::AF_UNIX as u16).to_ne_bytes());
        assert_eq!(family_check(v4, &unix, true), Err(libc::EAFNOSUPPORT));
        assert_eq!(family_check(v4, &[2], true), Err(libc::EINVAL));
    }
}
