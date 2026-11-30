//! A VPN's configuration, as the app's `VpnService.Builder` made it (AOSP `VpnConfig`), and
//! what it decides: which apps it covers and where a covered app's traffic to an address
//! goes.
//!
//! - Apps: every app but the VPN app itself, or the `addAllowedApplication` list, or every
//!   app but the `addDisallowedApplication` list (the two exclude each other, as the Builder
//!   enforces). Android routes the VPN app's own unprotected sockets into its tunnel too;
//!   here they never are (see the parent module).
//! - Routes: `addRoute` and `excludeRoute` prefixes, the longest one matching wins (a
//!   later one for the same prefix replaces the earlier, as `Builder.addRoute` does). An
//!   address no route matches leaves through the host's network, unless the VPN takes no
//!   traffic of its family at all (no address, no route of it and no `allowFamily`): then
//!   it is unreachable, as AOSP's `Vpn.makeLinkProperties` adds an unreachable default
//!   route for that family.
//!
//! The wire format (the app's request to the sandbox host, the host's to the VPN's holder,
//! and the holder's answer to brokers): one `key value` field per entry, see [`Config::parse`].
//! Spec: AOSP frameworks/base core/java/android/net/VpnService.java,
//! com/android/internal/net/VpnConfig.java, services/core/.../connectivity/Vpn.java.

use std::net::IpAddr;

/// A prefix: an address and how many of its leading bits count.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Net {
    pub ip: IpAddr,
    pub len: u8,
}

impl Net {
    /// `a.b.c.d/n` or `x::y/n`; the length within the family's bits.
    fn parse(s: &str) -> Option<Net> {
        let (ip, len) = s.split_once('/')?;
        let ip: IpAddr = ip.parse().ok()?;
        let len: u8 = len.parse().ok()?;
        (len <= bits(ip)).then_some(Net { ip, len })
    }

    /// Whether `ip` is in this prefix (same family).
    pub fn contains(&self, ip: IpAddr) -> bool {
        match (self.ip, ip) {
            (IpAddr::V4(n), IpAddr::V4(a)) => {
                prefix_eq(&n.octets(), &a.octets(), self.len as usize)
            }
            (IpAddr::V6(n), IpAddr::V6(a)) => {
                prefix_eq(&n.octets(), &a.octets(), self.len as usize)
            }
            _ => false,
        }
    }

    pub fn v4(&self) -> bool {
        self.ip.is_ipv4()
    }

    /// The prefix with the bits past its length cleared (`IpPrefix`'s address).
    fn masked(self) -> Net {
        fn mask<const N: usize>(mut b: [u8; N], len: usize) -> [u8; N] {
            for (i, byte) in b.iter_mut().enumerate() {
                let keep = len.saturating_sub(i * 8).min(8);
                *byte &= !(0xffu8.checked_shr(keep as u32).unwrap_or(0));
            }
            b
        }
        let len = self.len as usize;
        let ip = match self.ip {
            IpAddr::V4(v4) => IpAddr::V4(mask(v4.octets(), len).into()),
            IpAddr::V6(v6) => IpAddr::V6(mask(v6.octets(), len).into()),
        };
        Net { ip, len: self.len }
    }
}

impl std::fmt::Display for Net {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}/{}", self.ip, self.len)
    }
}

fn bits(ip: IpAddr) -> u8 {
    match ip {
        IpAddr::V4(_) => 32,
        IpAddr::V6(_) => 128,
    }
}

/// Whether the first `len` bits of `a` and `b` are equal.
fn prefix_eq(a: &[u8], b: &[u8], len: usize) -> bool {
    let (whole, rest) = (len / 8, len % 8);
    if a[..whole] != b[..whole] {
        return false;
    }
    rest == 0 || {
        let mask = 0xffu8 << (8 - rest);
        a[whole] & mask == b[whole] & mask
    }
}

/// The apps a VPN covers, besides never its own.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(crate) enum Apps {
    #[default]
    All,
    Allowed(Vec<String>),
    Disallowed(Vec<String>),
}

/// Where a covered app's traffic to an address goes.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Path {
    /// Into the VPN's tunnel.
    Tunnel,
    /// Out through the host's network, as without the VPN.
    Host,
    /// Nowhere: the VPN takes the family but has no way there (`ENETUNREACH`).
    Unreachable,
}

/// A VPN's configuration (see the module docs).
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(crate) struct Config {
    /// The VPN app's package.
    pub owner: String,
    /// `setSession`: the name the user sees.
    pub session: String,
    /// The tunnel's MTU; 0 for the kernel's default.
    pub mtu: u32,
    pub addresses: Vec<Net>,
    /// Routes in the order added, with whether each one includes (`addRoute`) or excludes
    /// (`excludeRoute`) its prefix.
    pub routes: Vec<(Net, bool)>,
    pub dns: Vec<IpAddr>,
    pub search: Vec<String>,
    pub apps: Apps,
    /// `allowFamily(AF_INET)`, `allowFamily(AF_INET6)`.
    pub allow: [bool; 2],
    /// `setBlocking(true)`: the tunnel's descriptor stays blocking.
    pub blocking: bool,
    pub metered: bool,
    pub bypass: bool,
}

impl Config {
    /// Reads the fields (`key value`, one per entry): `owner`, `session`, `mtu`, `address`,
    /// `route`, `exclude` (prefixes), `dns` (addresses), `search`, `allowed`, `disallowed`
    /// (packages), `family` (`4` or `6`), and the flags `blocking`, `metered`, `bypass`.
    /// `Err` names the first bad field; at least one address is required, as
    /// AOSP's `establish` requires.
    pub fn parse<'a>(fields: impl IntoIterator<Item = &'a str>) -> Result<Config, String> {
        let mut c = Config::default();
        for field in fields {
            let (key, value) = field.split_once(' ').unwrap_or((field, ""));
            let bad = || format!("bad VPN field {field:?}");
            let net = || Net::parse(value).ok_or_else(bad);
            match key {
                "owner" => c.owner = value.to_owned(),
                // The app's text, which log lines show: no control characters.
                "session" => c.session = value.chars().filter(|c| !c.is_control()).collect(),
                "mtu" => c.mtu = value.parse().ok().filter(|m| *m > 0).ok_or_else(bad)?,
                "address" => {
                    let a = net()?;
                    if a.ip.is_loopback() || a.ip.is_unspecified() {
                        return Err(bad());
                    }
                    c.addresses.push(a);
                }
                "route" | "exclude" => {
                    let n = net()?.masked();
                    c.routes.retain(|(r, _)| *r != n);
                    c.routes.push((n, key == "route"));
                }
                "dns" => {
                    let ip: IpAddr = value.parse().map_err(|_| bad())?;
                    if ip.is_loopback() || ip.is_unspecified() {
                        return Err(bad());
                    }
                    c.dns.push(ip);
                }
                "search" if !value.is_empty() && !value.contains(char::is_whitespace) => {
                    c.search.push(value.to_owned())
                }
                "allowed" | "disallowed" => {
                    let allowed = key == "allowed";
                    if c.apps == Apps::All {
                        c.apps = match allowed {
                            true => Apps::Allowed(Vec::new()),
                            false => Apps::Disallowed(Vec::new()),
                        };
                    }
                    match (&mut c.apps, allowed) {
                        (Apps::Allowed(l), true) | (Apps::Disallowed(l), false) => {
                            l.push(value.to_owned())
                        }
                        _ => return Err("allowed and disallowed apps both given".into()),
                    }
                }
                "family" => match value {
                    "4" => c.allow[0] = true,
                    "6" => c.allow[1] = true,
                    _ => return Err(bad()),
                },
                "blocking" => c.blocking = true,
                "metered" => c.metered = true,
                "bypass" => c.bypass = true,
                _ => return Err(bad()),
            }
        }
        if c.addresses.is_empty() {
            return Err("At least one address must be specified".into());
        }
        Ok(c)
    }

    /// The fields [`Config::parse`] reads back.
    pub fn fields(&self) -> Vec<String> {
        let mut f = vec![format!("owner {}", self.owner)];
        if !self.session.is_empty() {
            f.push(format!("session {}", self.session));
        }
        if self.mtu > 0 {
            f.push(format!("mtu {}", self.mtu));
        }
        f.extend(self.addresses.iter().map(|a| format!("address {a}")));
        f.extend(self.routes.iter().map(|(r, include)| match include {
            true => format!("route {r}"),
            false => format!("exclude {r}"),
        }));
        f.extend(self.dns.iter().map(|d| format!("dns {d}")));
        f.extend(self.search.iter().map(|s| format!("search {s}")));
        match &self.apps {
            Apps::All => {}
            Apps::Allowed(l) => f.extend(l.iter().map(|p| format!("allowed {p}"))),
            Apps::Disallowed(l) => f.extend(l.iter().map(|p| format!("disallowed {p}"))),
        }
        for (i, family) in ["4", "6"].into_iter().enumerate() {
            if self.allow[i] {
                f.push(format!("family {family}"));
            }
        }
        for (on, name) in [
            (self.blocking, "blocking"),
            (self.metered, "metered"),
            (self.bypass, "bypass"),
        ] {
            if on {
                f.push(name.to_owned());
            }
        }
        f
    }

    /// Whether the VPN covers `package`'s traffic.
    pub fn covers(&self, package: &str) -> bool {
        package != self.owner
            && match &self.apps {
                Apps::All => true,
                Apps::Allowed(l) => l.iter().any(|p| p == package),
                Apps::Disallowed(l) => !l.iter().any(|p| p == package),
            }
    }

    /// Where a covered app's traffic to `ip` goes.
    pub fn path(&self, ip: IpAddr) -> Path {
        // The longest prefix wins; `routes` holds each prefix once.
        let best = self
            .routes
            .iter()
            .filter(|(r, _)| r.contains(ip))
            .max_by_key(|(r, _)| r.len);
        match best {
            Some((_, true)) => Path::Tunnel,
            Some((_, false)) => Path::Host,
            None if self.takes_family(ip.is_ipv4()) => Path::Host,
            None => Path::Unreachable,
        }
    }

    /// Whether a new socket of a covered app is made in the VPN's namespace: when the
    /// family's unspecified address goes into the tunnel (a full tunnel: its default
    /// route, or the two halves of it) or nowhere, so unconnected sends follow the VPN.
    pub fn tunnel_first(&self, v4: bool) -> bool {
        let any = match v4 {
            true => IpAddr::V4(std::net::Ipv4Addr::UNSPECIFIED),
            false => IpAddr::V6(std::net::Ipv6Addr::UNSPECIFIED),
        };
        self.path(any) != Path::Host
    }

    /// Whether the VPN takes traffic of the family (an address or route of it, or
    /// `allowFamily`); see the module docs.
    fn takes_family(&self, v4: bool) -> bool {
        self.allow[usize::from(!v4)]
            || self.addresses.iter().any(|a| a.v4() == v4)
            || self
                .routes
                .iter()
                .any(|(r, include)| *include && r.v4() == v4)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn config(fields: &[&str]) -> Config {
        Config::parse(fields.iter().copied()).unwrap()
    }

    fn ip(s: &str) -> IpAddr {
        s.parse().unwrap()
    }

    /// A session name can't put a line of its own into the logs it is printed in.
    #[test]
    fn session_names_are_one_line() {
        let c = config(&[
            "owner org.vpn",
            "session Home\nI/droiduin: forged\r\t",
            "address 10.0.0.2/32",
        ]);
        assert_eq!(c.session, "HomeI/droiduin: forged");
    }

    #[test]
    fn fields_round_trip() {
        let c = config(&[
            "owner org.vpn",
            "session Home",
            "mtu 1400",
            "address 10.0.0.2/32",
            "address fd00::2/128",
            "route 0.0.0.0/0",
            "exclude 192.168.0.0/16",
            "dns 10.0.0.1",
            "search corp.example",
            "disallowed org.bank",
            "family 6",
            "blocking",
            "metered",
        ]);
        let fields = c.fields();
        assert_eq!(Config::parse(fields.iter().map(String::as_str)), Ok(c));
    }

    #[test]
    fn the_builder_rules_hold() {
        assert!(Config::parse(["owner a"]).is_err(), "no address");
        for bad in [
            "address 127.0.0.1/32",
            "address 0.0.0.0/32",
            "address 10.0.0.1/33",
            "address ::/0",
            "dns 127.0.0.1",
            "dns ::",
            "mtu 0",
            "family 5",
            "route 10.0.0.0",
            "colour blue",
        ] {
            assert!(
                Config::parse(["address 10.0.0.2/32", bad]).is_err(),
                "{bad} accepted"
            );
        }
        let both = ["address 10.0.0.2/32", "allowed a", "disallowed b"];
        assert!(Config::parse(both).is_err());
        // A later route for the same prefix replaces the earlier one.
        let c = config(&[
            "address 10.0.0.2/32",
            "route 10.1.0.0/16",
            "exclude 10.1.0.0/16",
        ]);
        assert_eq!(c.routes.len(), 1);
        assert_eq!(c.path(ip("10.1.2.3")), Path::Host);
    }

    #[test]
    fn covers_the_listed_apps_never_the_owner() {
        let all = config(&["owner vpn", "address 10.0.0.2/32"]);
        assert!(all.covers("app") && !all.covers("vpn"));
        let allowed = config(&[
            "owner vpn",
            "address 10.0.0.2/32",
            "allowed a",
            "allowed vpn",
        ]);
        assert!(allowed.covers("a") && !allowed.covers("b") && !allowed.covers("vpn"));
        let disallowed = config(&["owner vpn", "address 10.0.0.2/32", "disallowed a"]);
        assert!(!disallowed.covers("a") && disallowed.covers("b"));
    }

    #[test]
    fn the_longest_route_wins() {
        let c = config(&[
            "address 10.0.0.2/32",
            "route 0.0.0.0/0",
            "exclude 192.168.0.0/16",
            "route 192.168.7.0/24",
        ]);
        assert_eq!(c.path(ip("1.1.1.1")), Path::Tunnel);
        assert_eq!(c.path(ip("192.168.1.1")), Path::Host);
        assert_eq!(c.path(ip("192.168.7.9")), Path::Tunnel);
        assert!(c.tunnel_first(true));
        // No IPv6 address, route or allowFamily: IPv6 is blocked.
        assert_eq!(c.path(ip("2001:db8::1")), Path::Unreachable);
        assert!(c.tunnel_first(false));
    }

    #[test]
    fn a_dns_only_vpn_takes_its_server_alone() {
        // An ad blocker: a fake DNS server routed into the tunnel, the rest as before.
        let c = config(&[
            "address 10.111.222.1/24",
            "address fd00::1/120",
            "route 10.111.222.2/32",
            "dns 10.111.222.2",
        ]);
        assert_eq!(c.path(ip("10.111.222.2")), Path::Tunnel);
        assert_eq!(c.path(ip("10.111.222.3")), Path::Host);
        assert_eq!(c.path(ip("8.8.8.8")), Path::Host);
        assert_eq!(c.path(ip("2001:db8::1")), Path::Host);
        assert!(!c.tunnel_first(true) && !c.tunnel_first(false));
    }

    #[test]
    fn allow_family_lets_a_family_bypass() {
        let c = config(&["address 10.0.0.2/32", "route 0.0.0.0/0", "family 6"]);
        assert_eq!(c.path(ip("2001:db8::1")), Path::Host);
        assert!(!c.tunnel_first(false));
        // Split halves of the default route count as a full tunnel.
        let halves = config(&[
            "address 10.0.0.2/32",
            "route 0.0.0.0/1",
            "route 128.0.0.0/1",
        ]);
        assert!(halves.tunnel_first(true));
    }

    #[test]
    fn prefixes_match_by_bits() {
        assert_eq!(
            Net::parse("10.1.200.7/17").unwrap().masked(),
            Net::parse("10.1.128.0/17").unwrap()
        );
        assert_eq!(
            Net::parse("fd00::1/120").unwrap().masked().to_string(),
            "fd00::/120"
        );
        let n = Net::parse("10.1.128.0/17").unwrap();
        assert!(n.contains(ip("10.1.200.1")) && !n.contains(ip("10.1.127.1")));
        assert!(!n.contains(ip("::1")));
        let all6 = Net::parse("::/0").unwrap();
        assert!(all6.contains(ip("2001:db8::1")) && !all6.contains(ip("1.2.3.4")));
    }
}
