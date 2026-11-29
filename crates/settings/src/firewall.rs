//! IP block rules: the addresses Droiduin apps may not reach, set in the hub's Networking
//! page for all apps (`[network]` in `permissions.toml`) or one app (its table), and
//! enforced by each sandboxed app's network broker at `connect()` and at unconnected UDP
//! sends.
//!
//! A rule is an IPv4 or IPv6 address or prefix (CIDR), optionally narrowed to TCP or UDP
//! and to a port or port range. Its text, as the file and the hub show it:
//! `<address>[/<length>] [tcp|udp] [<port>[-<port>]]`, such as `203.0.113.0/24`,
//! `2001:db8::/32 udp`, `192.0.2.7 tcp 443` or `10.0.0.0/8 8000-8999`; a list is
//! comma-separated. An IPv4 rule also covers the IPv4-mapped IPv6 form of its addresses
//! (`::ffff:a.b.c.d`), which reaches the same host.

use std::{
    fmt,
    net::{IpAddr, Ipv6Addr},
};

/// A transport protocol a rule can be narrowed to.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Transport {
    Tcp,
    Udp,
}

impl Transport {
    fn key(self) -> &'static str {
        match self {
            Transport::Tcp => "tcp",
            Transport::Udp => "udp",
        }
    }
}

/// One block rule (see the module docs).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BlockRule {
    /// The prefix's address, its host bits cleared.
    pub ip: IpAddr,
    /// How many leading bits count (32 or 128 for one address).
    pub len: u8,
    /// Only this protocol; `None`: every protocol (ping too).
    pub transport: Option<Transport>,
    /// Only these destination ports (inclusive); `None`: every port. A rule with ports
    /// matches only TCP and UDP.
    pub ports: Option<(u16, u16)>,
}

impl BlockRule {
    /// Reads one rule's text; `None` when malformed.
    pub fn parse(text: &str) -> Option<BlockRule> {
        let mut words = text.split_whitespace();
        let first = words.next()?;
        let (ip, len) = match first.split_once('/') {
            Some((ip, len)) => {
                let ip: IpAddr = ip.parse().ok()?;
                let len: u8 = len.parse().ok()?;
                (ip, len)
            }
            None => {
                let ip: IpAddr = first.parse().ok()?;
                (ip, bits(ip))
            }
        };
        if len > bits(ip) {
            return None;
        }
        let mut rule = BlockRule {
            ip: masked(ip, len),
            len,
            transport: None,
            ports: None,
        };
        for word in words {
            match word.to_ascii_lowercase().as_str() {
                "tcp" if rule.transport.is_none() && rule.ports.is_none() => {
                    rule.transport = Some(Transport::Tcp)
                }
                "udp" if rule.transport.is_none() && rule.ports.is_none() => {
                    rule.transport = Some(Transport::Udp)
                }
                w if rule.ports.is_none() => {
                    let (lo, hi) = w.split_once('-').unwrap_or((w, w));
                    let (lo, hi): (u16, u16) = (lo.parse().ok()?, hi.parse().ok()?);
                    if lo == 0 || lo > hi {
                        return None;
                    }
                    rule.ports = Some((lo, hi));
                }
                _ => return None,
            }
        }
        Some(rule)
    }

    /// Whether a connection or datagram to `ip` port `port` over `transport` (`None`:
    /// another protocol, such as ping) is blocked by this rule.
    pub fn matches(&self, ip: IpAddr, port: u16, transport: Option<Transport>) -> bool {
        let ip = canonical(ip);
        if bits(ip) != bits(self.ip) || masked(ip, self.len) != self.ip {
            return false;
        }
        if self.transport.is_some() && self.transport != transport {
            return false;
        }
        match self.ports {
            None => true,
            Some((lo, hi)) => transport.is_some() && (lo..=hi).contains(&port),
        }
    }
}

impl fmt::Display for BlockRule {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        write!(f, "{}", self.ip)?;
        if self.len != bits(self.ip) {
            write!(f, "/{}", self.len)?;
        }
        if let Some(t) = self.transport {
            write!(f, " {}", t.key())?;
        }
        match self.ports {
            Some((lo, hi)) if lo == hi => write!(f, " {lo}"),
            Some((lo, hi)) => write!(f, " {lo}-{hi}"),
            None => Ok(()),
        }
    }
}

/// Reads a comma-separated list, skipping malformed rules and repeats.
pub fn parse_rules(text: &str) -> Vec<BlockRule> {
    let mut rules: Vec<BlockRule> = Vec::new();
    for rule in text.split(',').filter_map(BlockRule::parse) {
        if !rules.contains(&rule) {
            rules.push(rule);
        }
    }
    rules
}

/// The list's text, as [`parse_rules`] reads it back.
pub fn format_rules(rules: &[BlockRule]) -> String {
    let texts: Vec<String> = rules.iter().map(BlockRule::to_string).collect();
    texts.join(", ")
}

/// Whether any of `rules` blocks `ip` port `port` over `transport`.
pub fn blocked<'a>(
    rules: impl IntoIterator<Item = &'a BlockRule>,
    ip: IpAddr,
    port: u16,
    transport: Option<Transport>,
) -> bool {
    rules.into_iter().any(|r| r.matches(ip, port, transport))
}

/// An IPv4-mapped IPv6 address as its IPv4 address.
fn canonical(ip: IpAddr) -> IpAddr {
    match ip {
        IpAddr::V6(v6) => v6.to_ipv4_mapped().map_or(ip, IpAddr::V4),
        v4 => v4,
    }
}

fn bits(ip: IpAddr) -> u8 {
    match ip {
        IpAddr::V4(_) => 32,
        IpAddr::V6(_) => 128,
    }
}

/// `ip` with all but its first `len` bits cleared.
fn masked(ip: IpAddr, len: u8) -> IpAddr {
    match ip {
        IpAddr::V4(v4) => {
            let mask = u32::MAX.checked_shl(32 - u32::from(len)).unwrap_or(0);
            IpAddr::V4((u32::from(v4) & mask).into())
        }
        IpAddr::V6(v6) => {
            let mask = u128::MAX.checked_shl(128 - u32::from(len)).unwrap_or(0);
            IpAddr::V6(Ipv6Addr::from(u128::from(v6) & mask))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ip(s: &str) -> IpAddr {
        s.parse().unwrap()
    }

    #[test]
    fn parses_and_formats() {
        for (text, shown) in [
            ("203.0.113.0/24", "203.0.113.0/24"),
            ("203.0.113.77/24", "203.0.113.0/24"),
            ("192.0.2.7", "192.0.2.7"),
            ("192.0.2.7/32", "192.0.2.7"),
            ("192.0.2.7 TCP 443", "192.0.2.7 tcp 443"),
            ("2001:db8::1/32 udp", "2001:db8::/32 udp"),
            ("10.0.0.0/8 8000-8999", "10.0.0.0/8 8000-8999"),
            ("::/0", "::/0"),
            ("0.0.0.0/0 udp 53", "0.0.0.0/0 udp 53"),
        ] {
            let rule = BlockRule::parse(text).unwrap_or_else(|| panic!("{text}"));
            assert_eq!(rule.to_string(), shown);
            assert_eq!(BlockRule::parse(shown), Some(rule));
        }
        for bad in [
            "",
            "example.com",
            "10.0.0.0/33",
            "2001:db8::/129",
            "10.0.0.1 tcp udp",
            "10.0.0.1 443 tcp",
            "10.0.0.1 0",
            "10.0.0.1 90-80",
            "10.0.0.1 70000",
            "10.0.0.1 1 2",
        ] {
            assert_eq!(BlockRule::parse(bad), None, "{bad}");
        }
    }

    #[test]
    fn lists_round_trip() {
        let rules = parse_rules("10.0.0.0/8, nonsense,2001:db8::/32 tcp 443 , 10.1.2.3/8");
        assert_eq!(format_rules(&rules), "10.0.0.0/8, 2001:db8::/32 tcp 443");
        assert_eq!(parse_rules(&format_rules(&rules)), rules);
        assert!(parse_rules("").is_empty());
    }

    #[test]
    fn matches_addresses_ports_and_protocols() {
        let rule = |t| BlockRule::parse(t).unwrap();
        let tcp = Some(Transport::Tcp);
        let udp = Some(Transport::Udp);
        let net = rule("203.0.113.0/24");
        assert!(net.matches(ip("203.0.113.9"), 80, tcp));
        assert!(net.matches(ip("203.0.113.255"), 53, udp));
        assert!(net.matches(ip("203.0.113.1"), 0, None));
        assert!(net.matches(ip("::ffff:203.0.113.9"), 80, tcp));
        assert!(!net.matches(ip("203.0.114.1"), 80, tcp));
        assert!(!net.matches(ip("2001:db8::1"), 80, tcp));

        let v6 = rule("2001:db8::/32 udp");
        assert!(v6.matches(ip("2001:db8:ffff::1"), 443, udp));
        assert!(!v6.matches(ip("2001:db8::1"), 443, tcp));
        assert!(!v6.matches(ip("2001:db9::1"), 443, udp));

        let port = rule("192.0.2.7 tcp 443");
        assert!(port.matches(ip("192.0.2.7"), 443, tcp));
        assert!(!port.matches(ip("192.0.2.7"), 80, tcp));
        assert!(!port.matches(ip("192.0.2.8"), 443, tcp));

        let range = rule("10.0.0.0/8 8000-8999");
        assert!(range.matches(ip("10.1.2.3"), 8000, udp));
        assert!(range.matches(ip("10.1.2.3"), 8999, tcp));
        assert!(!range.matches(ip("10.1.2.3"), 9000, tcp));
        // Ports mean TCP or UDP: ping has none.
        assert!(!range.matches(ip("10.1.2.3"), 8080, None));

        let all = rule("::/0");
        assert!(all.matches(ip("2001:db8::1"), 1, tcp));
        assert!(!all.matches(ip("::ffff:192.0.2.1"), 1, tcp));
        assert!(rule("0.0.0.0/0").matches(ip("::ffff:192.0.2.1"), 1, tcp));

        let rules = [net, port];
        assert!(blocked(&rules, ip("192.0.2.7"), 443, tcp));
        assert!(!blocked(&rules, ip("192.0.2.7"), 444, tcp));
        assert!(!blocked(&[], ip("192.0.2.7"), 443, tcp));
    }
}
