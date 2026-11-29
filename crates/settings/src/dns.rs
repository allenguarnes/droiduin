//! DNS settings for Droiduin apps, set in the hub's Networking page (`[network]` in
//! `permissions.toml`) and applied by each sandboxed app's DNS resolver in its network
//! broker:
//!
//! - **Private DNS**, as Android's (Settings > Network > Private DNS; `Settings.Global`'s
//!   `private_dns_mode` and `private_dns_specifier`): [`PrivateDnsMode::Off`],
//!   [`PrivateDnsMode::Automatic`] (Android's default: DNS over TLS to the network's DNS
//!   servers when they offer it, else plain) or [`PrivateDnsMode::Hostname`] (strict DNS over
//!   TLS to that provider, the certificate checked against its name; lookups fail when it
//!   can't be reached). The host name is kept while another mode is chosen, as Android does.
//!   Its text may end in `:<port>` for a test server (Android takes host names only).
//! - **Custom DNS servers**: plain IPv4/IPv6 addresses (`[v6]:port` and `v4:port` for test
//!   servers on other ports) used in place of the host's DNS servers.
//! - **Blocked domains** ([`DomainRule`]): `example.com` blocks that name, `*.example.com`
//!   the name and every name under it; subscription lists ([`crate::blocklist`]) add more.
//!   An app's `dns_filter = "false"` exempts it from both.
//!
//! The keys (all in `[network]`): `private_dns = "off" | "automatic" | "hostname"`,
//! `private_dns_host = "<host>"`, `dns_servers = "<address>, ..."`,
//! `block_domains = "<rule>, ..."`, `block_lists = "<url> <url> ..."` (space-separated: a
//! URL may hold commas).
//!
//! Spec: AOSP packages/modules/DnsResolver (PrivateDnsConfiguration), RFC 7858.

use std::{
    fmt,
    net::{IpAddr, SocketAddr},
};

/// Private DNS's mode (see the module docs).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum PrivateDnsMode {
    Off,
    #[default]
    Automatic,
    Hostname,
}

impl PrivateDnsMode {
    pub const ALL: [PrivateDnsMode; 3] = [
        PrivateDnsMode::Off,
        PrivateDnsMode::Automatic,
        PrivateDnsMode::Hostname,
    ];

    pub fn key(self) -> &'static str {
        match self {
            PrivateDnsMode::Off => "off",
            PrivateDnsMode::Automatic => "automatic",
            PrivateDnsMode::Hostname => "hostname",
        }
    }

    pub fn from_key(key: &str) -> Option<PrivateDnsMode> {
        PrivateDnsMode::ALL.into_iter().find(|m| m.key() == key)
    }
}

/// The DNS settings of every app (see the module docs).
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct DnsSettings {
    pub private_dns: PrivateDnsMode,
    /// The provider's host name (`[:port]`), kept in every mode; empty when never set.
    pub private_dns_host: String,
    /// Custom DNS servers; empty: the host's.
    pub servers: Vec<SocketAddr>,
    /// The manually blocked domains.
    pub blocked: Vec<DomainRule>,
    /// The subscription lists' URLs.
    pub lists: Vec<String>,
}

impl DnsSettings {
    /// The strict provider (host name and port) when Private DNS is in hostname mode with a
    /// valid name; `None` otherwise (hostname mode without a name counts as automatic, as
    /// the hub can't store one).
    pub fn strict_provider(&self) -> Option<(&str, u16)> {
        if self.private_dns != PrivateDnsMode::Hostname {
            return None;
        }
        parse_provider(&self.private_dns_host)
    }

    /// Whether it is all defaults (nothing to write).
    pub fn is_default(&self) -> bool {
        *self == DnsSettings::default()
    }

    /// Reads one `[network]` entry; false when `key` is none of these settings.
    pub(crate) fn read_entry(&mut self, key: &str, value: &str) -> bool {
        match key {
            "private_dns" => {
                if let Some(m) = PrivateDnsMode::from_key(value) {
                    self.private_dns = m;
                }
            }
            "private_dns_host" => self.private_dns_host = value.trim().to_ascii_lowercase(),
            "dns_servers" => self.servers = parse_servers(value),
            "block_domains" => self.blocked = parse_domains(value),
            "block_lists" => {
                self.lists = Vec::new();
                for url in value.split_whitespace() {
                    if !self.lists.iter().any(|u| u == url) {
                        self.lists.push(url.to_owned());
                    }
                }
            }
            _ => return false,
        }
        true
    }

    /// The entries that differ from the defaults, as `(key, value)`.
    pub(crate) fn entries(&self) -> Vec<(&'static str, String)> {
        let mut out = Vec::new();
        if self.private_dns != PrivateDnsMode::default() {
            out.push(("private_dns", self.private_dns.key().to_owned()));
        }
        if !self.private_dns_host.is_empty() {
            out.push(("private_dns_host", self.private_dns_host.clone()));
        }
        if !self.servers.is_empty() {
            out.push(("dns_servers", format_servers(&self.servers)));
        }
        if !self.blocked.is_empty() {
            out.push(("block_domains", format_domains(&self.blocked)));
        }
        if !self.lists.is_empty() {
            out.push(("block_lists", self.lists.join(" ")));
        }
        out
    }
}

/// A Private DNS provider's text: a host name, optionally `:<port>` (853 otherwise).
pub fn parse_provider(text: &str) -> Option<(&str, u16)> {
    let (host, port) = match text.rsplit_once(':') {
        Some((host, port)) => (host, port.parse().ok().filter(|p| *p != 0)?),
        None => (text, 853),
    };
    valid_hostname(host).then_some((host, port))
}

/// Whether `name` is a host name of letters, digits, `-` and `_` labels (1 to 63
/// characters, not starting or ending with `-`), at most 253 characters, with a dot, and
/// not an IP address.
pub fn valid_hostname(name: &str) -> bool {
    let name = name.strip_suffix('.').unwrap_or(name);
    name.len() <= 253
        && name.contains('.')
        && name.parse::<IpAddr>().is_err()
        && name.split('.').all(|label| {
            !label.is_empty()
                && label.len() <= 63
                && !label.starts_with('-')
                && !label.ends_with('-')
                && label
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
        })
}

/// One DNS server's text: an IP address (port 53), `a.b.c.d:port` or `[v6]:port`.
pub fn parse_server(text: &str) -> Option<SocketAddr> {
    let text = text.trim();
    if let Ok(ip) = text.parse::<IpAddr>() {
        return Some(SocketAddr::new(ip, 53));
    }
    text.parse::<SocketAddr>().ok().filter(|a| a.port() != 0)
}

/// A comma-separated list of servers, skipping malformed ones and repeats.
pub fn parse_servers(text: &str) -> Vec<SocketAddr> {
    let mut out: Vec<SocketAddr> = Vec::new();
    for server in text.split(',').filter_map(parse_server) {
        if !out.contains(&server) {
            out.push(server);
        }
    }
    out
}

/// A server's text, as [`parse_server`] reads it back (no port when it is 53).
pub fn format_server(server: &SocketAddr) -> String {
    match server.port() {
        53 => server.ip().to_string(),
        _ => server.to_string(),
    }
}

pub fn format_servers(servers: &[SocketAddr]) -> String {
    let texts: Vec<String> = servers.iter().map(format_server).collect();
    texts.join(", ")
}

/// A blocked domain: one name, or (`*.` before it) the name and every name under it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DomainRule {
    /// Lower case, without a final dot.
    pub name: String,
    pub subdomains: bool,
}

impl DomainRule {
    /// `example.com` or `*.example.com`; `None` when not a host name.
    pub fn parse(text: &str) -> Option<DomainRule> {
        let text = text.trim().to_ascii_lowercase();
        let (name, subdomains) = match text.strip_prefix("*.") {
            Some(name) => (name, true),
            None => (text.as_str(), false),
        };
        let name = name.strip_suffix('.').unwrap_or(name);
        valid_hostname(name).then(|| DomainRule {
            name: name.to_owned(),
            subdomains,
        })
    }

    /// Whether this rule blocks `name` (lower case, without a final dot).
    pub fn matches(&self, name: &str) -> bool {
        name == self.name
            || (self.subdomains
                && name
                    .strip_suffix(self.name.as_str())
                    .is_some_and(|head| head.ends_with('.')))
    }
}

impl fmt::Display for DomainRule {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        match self.subdomains {
            true => write!(f, "*.{}", self.name),
            false => f.write_str(&self.name),
        }
    }
}

/// A comma-separated list of domain rules, skipping malformed ones and repeats.
pub fn parse_domains(text: &str) -> Vec<DomainRule> {
    let mut out: Vec<DomainRule> = Vec::new();
    for rule in text.split(',').filter_map(DomainRule::parse) {
        if !out.contains(&rule) {
            out.push(rule);
        }
    }
    out
}

pub fn format_domains(rules: &[DomainRule]) -> String {
    let texts: Vec<String> = rules.iter().map(DomainRule::to_string).collect();
    texts.join(", ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn providers_and_host_names() {
        assert_eq!(parse_provider("dns.google"), Some(("dns.google", 853)));
        assert_eq!(parse_provider("dot.test:8853"), Some(("dot.test", 8853)));
        for bad in [
            "",
            "google",
            "1.1.1.1",
            "-a.example",
            "a..b",
            "dns.google:0",
            "x.y:z",
        ] {
            assert_eq!(parse_provider(bad), None, "{bad}");
        }
        assert!(valid_hostname("one.one.one.one"));
        assert!(valid_hostname("_dns.resolver.arpa"));
        assert!(!valid_hostname(&format!("{}.com", "a".repeat(64))));
    }

    #[test]
    fn servers_round_trip() {
        let servers =
            parse_servers("1.1.1.1, 2606:4700:4700::1111,127.0.0.1:5353, [::1]:5353, x, 1.1.1.1");
        assert_eq!(
            format_servers(&servers),
            "1.1.1.1, 2606:4700:4700::1111, 127.0.0.1:5353, [::1]:5353"
        );
        assert_eq!(parse_servers(&format_servers(&servers)), servers);
        assert_eq!(parse_server("1.2.3.4:0"), None);
    }

    #[test]
    fn domain_rules_match() {
        let rules = parse_domains("Ads.Example.com., *.tracker.test, bad name, *.tracker.test");
        assert_eq!(format_domains(&rules), "ads.example.com, *.tracker.test");
        let blocked = |n: &str| rules.iter().any(|r| r.matches(n));
        assert!(blocked("ads.example.com"));
        assert!(!blocked("x.ads.example.com"));
        assert!(!blocked("example.com"));
        assert!(blocked("tracker.test"));
        assert!(blocked("a.b.tracker.test"));
        assert!(!blocked("eviltracker.test"));
        assert_eq!(parse_domains(&format_domains(&rules)), rules);
    }

    #[test]
    fn entries_round_trip() {
        let mut dns = DnsSettings {
            private_dns: PrivateDnsMode::Hostname,
            private_dns_host: "dns.google".into(),
            servers: parse_servers("9.9.9.9"),
            blocked: parse_domains("*.ads.test"),
            lists: vec!["https://example.com/hosts?a=1,2".into()],
        };
        assert_eq!(dns.strict_provider(), Some(("dns.google", 853)));
        let mut back = DnsSettings::default();
        for (k, v) in dns.entries() {
            assert!(back.read_entry(k, &v));
        }
        assert_eq!(back, dns);
        dns.private_dns = PrivateDnsMode::Automatic;
        assert_eq!(dns.strict_provider(), None);
        assert!(DnsSettings::default().entries().is_empty());
        assert!(!back.read_entry("block", ""));
    }
}
