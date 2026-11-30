//! Which destinations are the host's own, and which of those an app may still reach.
//!
//! On a phone an app's loopback is the phone's: it reaches its own servers and other apps',
//! nothing else. Here the app's sockets are the host's ([`super::seccomp`]), so `127.0.0.1`
//! would be the desktop's: its print server, databases, development servers, ssh and
//! desktop services. A destination is the host's own when it is a loopback address, the
//! unspecified address (Linux connects that to the host) or an address of one of the host's
//! links ([`HostLocal`]; IPv4-mapped IPv6 addresses count as their IPv4 address). An app
//! reaches such a destination only
//! - on port 53 of a name server of the host's resolver configuration (its DNS), or
//! - over TCP when every listening socket that would take the connection was opened by a
//!   sandboxed Droiduin app ([`Listeners`], [`reaches_apps`]): its own servers and other
//!   apps', as on a phone.
//!
//! Everything else on the LAN and the internet stays reachable, as from a phone on the same
//! network, but the cloud metadata service ([`metadata`]), which a phone never has and which
//! hands a cloud machine's credentials to whoever asks.
//!
//! The listeners apps opened are files named by the socket's cookie (`SO_COOKIE`, never
//! reused while the machine runs) in a directory of the user's runtime dir that no app sees;
//! a connection's listeners are found with `sock_diag` in the host's namespace.
//!
//! Specs: ip(7), ipv6(7), sock_diag(7), resolv.conf(5).

use std::{
    fs, io,
    net::{IpAddr, Ipv4Addr, Ipv6Addr},
    path::PathBuf,
};

use crate::natives::network::netlink::{NLMSG_HDRLEN, Socket};

/// The host's own addresses and its name servers, as last read.
pub(super) struct HostLocal {
    addresses: Vec<IpAddr>,
    nameservers: Vec<IpAddr>,
}

impl HostLocal {
    pub(super) fn read() -> HostLocal {
        let mut local = HostLocal {
            addresses: Vec::new(),
            nameservers: Vec::new(),
        };
        local.refresh();
        local
    }

    /// Reads the host's addresses and name servers again (after a network change).
    pub(super) fn refresh(&mut self) {
        match super::link::host_addresses() {
            Ok(a) => self.addresses = a.into_iter().map(canonical).collect(),
            Err(e) => eprintln!("W/droiduin: the host's addresses not read: {e}"),
        }
        let conf = fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
        self.nameservers = nameservers(&conf);
    }

    /// Whether `ip` (canonical) is the host's own.
    pub(super) fn is_local(&self, ip: IpAddr) -> bool {
        ip.is_loopback() || ip.is_unspecified() || self.addresses.contains(&ip)
    }

    /// Whether `ip:port` (canonical) is the host's DNS.
    pub(super) fn is_dns(&self, ip: IpAddr, port: u16) -> bool {
        port == 53 && self.nameservers.contains(&ip)
    }
}

/// `ip` with an IPv4-mapped IPv6 address as its IPv4 address.
pub(super) fn canonical(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V6(v6) => v6.to_ipv4_mapped().map_or(ip, IpAddr::V4),
        v4 => v4,
    }
}

/// The cloud metadata service's addresses (AWS, GCP, Azure, ...; and AWS's IPv6 one).
pub(super) fn metadata(ip: IpAddr) -> bool {
    const V4: Ipv4Addr = Ipv4Addr::new(169, 254, 169, 254);
    const V6: Ipv6Addr = Ipv6Addr::new(0xfd00, 0xec2, 0, 0, 0, 0, 0, 0x254);
    ip == IpAddr::V4(V4) || ip == IpAddr::V6(V6)
}

/// resolv.conf's name servers (canonical).
fn nameservers(conf: &str) -> Vec<IpAddr> {
    conf.lines()
        .filter_map(|l| l.trim().strip_prefix("nameserver"))
        .filter_map(|v| v.split_whitespace().next()?.split('%').next()?.parse().ok())
        .map(canonical)
        .collect()
}

/// resolv.conf as an app sees it: the host's name servers and options, without its search
/// domains (`search`, `domain`) and other lines, which may name the user's networks (a
/// company's domain, a VPN's tailnet). Android has no file an app reads them from.
pub(crate) fn app_resolv_conf(host: &str) -> String {
    let mut out = String::new();
    for line in host.lines().map(str::trim) {
        let keep = ["nameserver", "options"].iter().any(|k| {
            line.strip_prefix(k)
                .is_some_and(|r| r.starts_with([' ', '\t']))
        });
        if keep {
            out.push_str(line);
            out.push('\n');
        }
    }
    out
}

/// The listening sockets sandboxed apps opened (see the module docs), and those this app
/// did, which go when it does.
pub(super) struct Listeners {
    dir: PathBuf,
    mine: Vec<u64>,
}

impl Listeners {
    pub(super) fn new(dir: PathBuf) -> Listeners {
        Listeners {
            dir,
            mine: Vec::new(),
        }
    }

    fn path(&self, cookie: u64) -> PathBuf {
        self.dir.join(format!("{cookie:016x}"))
    }

    /// Records a socket of this app that listens.
    pub(super) fn add(&mut self, cookie: u64) {
        if self.mine.contains(&cookie) {
            return;
        }
        let made = fs::create_dir_all(&self.dir).and_then(|()| fs::write(self.path(cookie), ""));
        match made {
            Ok(()) => self.mine.push(cookie),
            Err(e) => eprintln!("W/droiduin: a listening socket not recorded: {e}"),
        }
    }

    fn opened_by_app(&self, cookie: u64) -> bool {
        self.mine.contains(&cookie) || self.path(cookie).exists()
    }

    /// Forgets this app's listeners (it is gone).
    pub(super) fn clear(&mut self) {
        for cookie in self.mine.drain(..) {
            let _ = fs::remove_file(self.dir.join(format!("{cookie:016x}")));
        }
    }
}

impl Drop for Listeners {
    fn drop(&mut self) {
        self.clear();
    }
}

/// Whether a TCP connection to the host's own `ip:port` (canonical) reaches only listeners
/// sandboxed apps opened: there is one, and every listener that could take it is one.
pub(super) fn reaches_apps(ip: IpAddr, port: u16, listeners: &Listeners) -> bool {
    let found = match listening(port) {
        Ok(found) => found,
        Err(e) => {
            eprintln!("W/droiduin: listening sockets not read: {e}");
            return false;
        }
    };
    let mut takers = found
        .iter()
        .filter(|(bound, _)| takes(*bound, ip))
        .peekable();
    takers.peek().is_some() && takers.all(|&(_, cookie)| listeners.opened_by_app(cookie))
}

/// Whether a socket listening on `bound` (canonical) may take a connection to `ip`: the
/// same address, or a wildcard of its family (an IPv6 one takes IPv4 too, unless it is
/// IPv6-only, which `sock_diag` doesn't say: counted as taking it).
fn takes(bound: IpAddr, ip: IpAddr) -> bool {
    match bound {
        IpAddr::V4(b) if b.is_unspecified() => ip.is_ipv4(),
        IpAddr::V6(b) if b.is_unspecified() => true,
        b => b == ip,
    }
}

// include/uapi/linux/sock_diag.h, inet_diag.h
const SOCK_DIAG_BY_FAMILY: u16 = 20;
const TCP_LISTEN: u32 = 10;
/// `struct inet_diag_req_v2`, and where a reply's (`struct inet_diag_msg`) socket id
/// (`struct inet_diag_sockid`) is. A dump's sockets aren't chosen by port: [`parse`] does.
const REQ_LEN: usize = 56;
const SOCKID_AT: usize = 4;

/// Whether a UDP socket of the host's namespace is bound to `port` where a datagram to `ip`
/// (canonical) could reach it: on `ip` itself or a wildcard address (see [`takes`]).
pub(super) fn udp_taken(ip: IpAddr, port: u16) -> io::Result<bool> {
    let found = sockets(port, libc::IPPROTO_UDP, u32::MAX)?;
    Ok(found.iter().any(|&(bound, _)| takes(bound, ip)))
}

/// The TCP sockets of the host's namespace listening on `port`: their bound address
/// (canonical) and cookie.
fn listening(port: u16) -> io::Result<Vec<(IpAddr, u64)>> {
    sockets(port, libc::IPPROTO_TCP, 1 << TCP_LISTEN)
}

/// The sockets of `protocol` in the host's namespace bound to `port` in one of `states` (a
/// mask of `1 << state`): their bound address (canonical) and cookie.
fn sockets(port: u16, protocol: i32, states: u32) -> io::Result<Vec<(IpAddr, u64)>> {
    let socket = Socket::open(libc::NETLINK_SOCK_DIAG, 0)?;
    let mut found = Vec::new();
    for family in [libc::AF_INET, libc::AF_INET6] {
        let mut msg = vec![0u8; NLMSG_HDRLEN + REQ_LEN];
        let len = msg.len() as u32;
        msg[0..4].copy_from_slice(&len.to_ne_bytes());
        msg[4..6].copy_from_slice(&SOCK_DIAG_BY_FAMILY.to_ne_bytes());
        let flags = (libc::NLM_F_REQUEST | libc::NLM_F_DUMP) as u16;
        msg[6..8].copy_from_slice(&flags.to_ne_bytes());
        let req = &mut msg[NLMSG_HDRLEN..];
        req[0] = family as u8;
        req[1] = protocol as u8;
        req[4..8].copy_from_slice(&states.to_ne_bytes());
        socket.transact(&msg, |reply| found.extend(parse(reply, port)))?;
    }
    Ok(found)
}

/// A `struct inet_diag_msg` on `port`: its bound address and cookie.
fn parse(reply: &[u8], port: u16) -> Option<(IpAddr, u64)> {
    let id = reply.get(SOCKID_AT..SOCKID_AT + 48)?;
    if u16::from_be_bytes([id[0], id[1]]) != port {
        return None;
    }
    let src = &id[4..20];
    let ip = match reply[0] as libc::c_int {
        libc::AF_INET => IpAddr::V4(<[u8; 4]>::try_from(&src[..4]).ok()?.into()),
        libc::AF_INET6 => IpAddr::V6(<[u8; 16]>::try_from(src).ok()?.into()),
        _ => return None,
    };
    let low = u32::from_ne_bytes(id[40..44].try_into().ok()?);
    let high = u32::from_ne_bytes(id[44..48].try_into().ok()?);
    Some((canonical(ip), u64::from(high) << 32 | u64::from(low)))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;

    fn cookie(fd: &impl std::os::fd::AsRawFd) -> u64 {
        let mut cookie = 0u64;
        let mut len = size_of::<u64>() as libc::socklen_t;
        // SAFETY: getsockopt(2) into a u64 of the given size.
        let r = unsafe {
            libc::getsockopt(
                fd.as_raw_fd(),
                libc::SOL_SOCKET,
                libc::SO_COOKIE,
                (&raw mut cookie).cast(),
                &mut len,
            )
        };
        assert_eq!(r, 0);
        cookie
    }

    #[test]
    fn host_local_addresses() {
        let local = HostLocal::read();
        for ip in ["127.0.0.1", "127.1.2.3", "0.0.0.0", "::1", "::"] {
            assert!(local.is_local(ip.parse().unwrap()), "{ip}");
        }
        for ip in ["8.8.8.8", "192.0.2.1", "2001:db8::1"] {
            assert!(!local.is_local(ip.parse().unwrap()), "{ip}");
        }
        let mapped: IpAddr = "::ffff:127.0.0.1".parse().unwrap();
        assert!(local.is_local(canonical(mapped)));
        assert!(metadata("169.254.169.254".parse().unwrap()));
        assert!(!metadata("169.254.1.1".parse().unwrap()));
    }

    #[test]
    fn resolver_lines() {
        let host = "# managed\nnameserver 127.0.0.53\nnameserver fe80::1%eth0\n\
                    options edns0 trust-ad\nsearch corp.example tail1234.ts.net\n\
                    domain corp.example\nsortlist 10.0.0.0\n";
        let app = app_resolv_conf(host);
        assert_eq!(
            app,
            "nameserver 127.0.0.53\nnameserver fe80::1%eth0\noptions edns0 trust-ad\n"
        );
        assert_eq!(
            nameservers(host),
            [
                "127.0.0.53".parse::<IpAddr>().unwrap(),
                "fe80::1".parse().unwrap()
            ]
        );
    }

    #[test]
    fn listeners_apps_opened() {
        let dir = std::env::temp_dir().join(format!("droiduin-listeners-{}", std::process::id()));
        let mut apps = Listeners::new(dir.clone());
        let host = TcpListener::bind("127.0.0.1:0").unwrap();
        let app = TcpListener::bind("127.0.0.1:0").unwrap();
        let (host_port, app_port) = (
            host.local_addr().unwrap().port(),
            app.local_addr().unwrap().port(),
        );
        let lo: IpAddr = "127.0.0.1".parse().unwrap();
        apps.add(cookie(&app));
        assert!(reaches_apps(lo, app_port, &apps));
        assert!(!reaches_apps(lo, host_port, &apps));
        // Nothing listens there (the host's socket is gone).
        drop(host);
        assert!(!reaches_apps(lo, host_port, &apps));
        // Another address of the host on the app's port: not the app's socket.
        assert!(!reaches_apps("127.0.0.2".parse().unwrap(), app_port, &apps));
        // Another app's (another broker's record).
        let other = TcpListener::bind("[::]:0").unwrap();
        let other_port = other.local_addr().unwrap().port();
        fs::write(dir.join(format!("{:016x}", cookie(&other))), "").unwrap();
        assert!(reaches_apps(lo, other_port, &apps));
        assert!(reaches_apps("::1".parse().unwrap(), other_port, &apps));
        apps.clear();
        assert!(!reaches_apps(lo, app_port, &apps));
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn udp_ports_taken() {
        let any = std::net::UdpSocket::bind("0.0.0.0:0").unwrap();
        let port = any.local_addr().unwrap().port();
        assert!(udp_taken("127.0.0.1".parse().unwrap(), port).unwrap());
        assert!(!udp_taken("::1".parse().unwrap(), port).unwrap());
        let lo = std::net::UdpSocket::bind("127.0.0.2:0").unwrap();
        let port = lo.local_addr().unwrap().port();
        assert!(udp_taken("127.0.0.2".parse().unwrap(), port).unwrap());
        assert!(!udp_taken("127.0.0.3".parse().unwrap(), port).unwrap());
    }
}
