//! Proxy settings for Droiduin apps, set in the hub's Networking page (`[network]` in
//! `permissions.toml`):
//!
//! - **HTTP proxy**, Android's (a Wi-Fi network's proxy settings, "Manual": host, port and
//!   the hosts that bypass it). Apps see it through `ConnectivityManager.getDefaultProxy()`,
//!   the network's `LinkProperties.getHttpProxy()`, the `PROXY_CHANGE` broadcast and the
//!   JVM's `http.proxyHost`/`http.nonProxyHosts` properties (so the default
//!   `ProxySelector`), and WebView uses it; apps that ignore it connect directly, as on
//!   Android. The host and the bypass list follow Android's validation (AOSP `ProxyUtils`):
//!   letters, digits, `-` and `.` (no IPv6 address), and in the list `*` too.
//! - **SOCKS5 proxy**, Droiduin's own: each app's network broker connects every TCP
//!   connection that leaves through the computer's network through it (RFC 1928), with a
//!   user name and password when [`SocksLogin`] has them (RFC 1929). Its host may be an IP
//!   address (IPv6 in brackets) or a host name.
//!
//! - **Block traffic the proxy can't carry** (on by default, while the SOCKS proxy is set):
//!   apps' UDP and ping traffic, which SOCKS5's CONNECT can't carry, is refused rather than
//!   sent around the proxy; but DNS to Droiduin's resolver (whose own queries go directly,
//!   as do a resolver-less app's to the host's DNS) and traffic inside a VPN's tunnel.
//!
//! The keys (in `[network]`): `http_proxy = "<host>:<port>"`, `http_proxy_bypass = "<host>,
//! ..."`, `socks_proxy = "<host>:<port>"`, `block_unproxied = "false"` (only when off). The SOCKS user name and password are kept apart,
//! in `data/system/socks_login` ([`socks_login_path`], mode 0600), which apps' view of
//! `data/system` never shows.
//!
//! Spec: AOSP packages/modules/Connectivity `ProxyInfo`, RFC 1928, RFC 1929.

use std::{
    fmt,
    fs::{self, OpenOptions},
    io::{self, Write as _},
    net::{IpAddr, Ipv6Addr},
    os::unix::fs::OpenOptionsExt as _,
    path::{Path, PathBuf},
};

use crate::store::{is_blank_or_comment, parse_entry, push_quoted};

/// A proxy server's host and port.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Server {
    /// A host name (lower case) or an IP address, IPv6 without brackets.
    pub host: String,
    pub port: u16,
}

/// Why a host or port wasn't taken.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Invalid {
    Host,
    Port,
    Bypass,
}

impl Server {
    /// An HTTP proxy's host and port as typed, by Android's rules (see the module docs).
    pub fn http(host: &str, port: &str) -> Result<Server, Invalid> {
        let host = host.trim();
        if host.is_empty() || !android_name(host, false) {
            return Err(Invalid::Host);
        }
        Ok(Server {
            host: host.to_ascii_lowercase(),
            port: parse_port(port).ok_or(Invalid::Port)?,
        })
    }

    /// A SOCKS proxy's host (a host name or an IP address, IPv6 with or without brackets)
    /// and port as typed.
    pub fn socks(host: &str, port: &str) -> Result<Server, Invalid> {
        let host = host.trim();
        let host = match host.strip_prefix('[').and_then(|h| h.strip_suffix(']')) {
            Some(v6) => v6
                .parse::<Ipv6Addr>()
                .map_err(|_| Invalid::Host)?
                .to_string(),
            None => match host.parse::<IpAddr>() {
                Ok(ip) => ip.to_string(),
                Err(_) if !host.is_empty() && android_name(host, false) => {
                    host.to_ascii_lowercase()
                }
                Err(_) => return Err(Invalid::Host),
            },
        };
        Ok(Server {
            host,
            port: parse_port(port).ok_or(Invalid::Port)?,
        })
    }

    /// `host:port`, `[v6]:port` (as [`Display`](fmt::Display) writes it).
    fn parse(text: &str) -> Option<Server> {
        let (host, port) = text.trim().rsplit_once(':')?;
        match host.starts_with('[') || host.parse::<Ipv6Addr>().is_err() {
            true => Server::socks(host, port).ok(),
            false => None,
        }
    }
}

impl fmt::Display for Server {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        match self.host.contains(':') {
            true => write!(f, "[{}]:{}", self.host, self.port),
            false => write!(f, "{}:{}", self.host, self.port),
        }
    }
}

fn parse_port(text: &str) -> Option<u16> {
    text.trim().parse::<u16>().ok().filter(|p| *p != 0)
}

/// Android's proxy name rule (`ProxyUtils`' `NAME_IP_REGEX`, with `*` for `EXCL_REGEX`):
/// dot-separated labels of letters and digits (and `*`), `-` only between them.
fn android_name(text: &str, wildcard: bool) -> bool {
    text.split('.').all(|label| {
        !label.is_empty()
            && label.split('-').all(|part| {
                !part.is_empty()
                    && part
                        .bytes()
                        .all(|b| b.is_ascii_alphanumeric() || (wildcard && b == b'*'))
            })
    })
}

/// Reads a typed bypass list (entries separated by commas, spaces allowed around them).
pub fn parse_bypass(text: &str) -> Result<Vec<String>, Invalid> {
    let mut out: Vec<String> = Vec::new();
    for entry in text.split(',').map(str::trim).filter(|e| !e.is_empty()) {
        if !android_name(entry, true) {
            return Err(Invalid::Bypass);
        }
        let entry = entry.to_ascii_lowercase();
        if !out.contains(&entry) {
            out.push(entry);
        }
    }
    Ok(out)
}

/// The proxy settings of every app (see the module docs).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ProxySettings {
    /// Android's HTTP proxy ("Manual"); `None`: none.
    pub http: Option<Server>,
    /// The hosts that bypass the HTTP proxy, lower case (`*` matches any characters); kept
    /// while there is none.
    pub http_bypass: Vec<String>,
    /// Droiduin's SOCKS5 proxy for every TCP connection; `None`: off.
    pub socks: Option<Server>,
    /// While the SOCKS proxy is set, apps' IPv4/IPv6 traffic it can't carry (UDP, ping) is
    /// refused (on by default), but DNS to Droiduin's resolver and traffic inside a VPN's
    /// tunnel.
    pub block_unproxied: bool,
}

impl Default for ProxySettings {
    fn default() -> ProxySettings {
        ProxySettings {
            http: None,
            http_bypass: Vec::new(),
            socks: None,
            block_unproxied: true,
        }
    }
}

impl ProxySettings {
    /// Reads one `[network]` entry; false when `key` is none of these settings.
    pub(crate) fn read_entry(&mut self, key: &str, value: &str) -> bool {
        match key {
            "http_proxy" => {
                self.http = Server::parse(value)
                    .and_then(|s| Server::http(&s.host, &s.port.to_string()).ok())
            }
            "http_proxy_bypass" => self.http_bypass = parse_bypass(value).unwrap_or_default(),
            "socks_proxy" => self.socks = Server::parse(value),
            "block_unproxied" => self.block_unproxied = value != "false",
            _ => return false,
        }
        true
    }

    pub fn is_default(&self) -> bool {
        *self == ProxySettings::default()
    }

    /// The entries that differ from the defaults, as `(key, value)`.
    pub(crate) fn entries(&self) -> Vec<(&'static str, String)> {
        let mut out = Vec::new();
        if let Some(http) = &self.http {
            out.push(("http_proxy", http.to_string()));
        }
        if !self.http_bypass.is_empty() {
            out.push(("http_proxy_bypass", self.http_bypass.join(", ")));
        }
        if let Some(socks) = &self.socks {
            out.push(("socks_proxy", socks.to_string()));
        }
        if !self.block_unproxied {
            out.push(("block_unproxied", "false".to_owned()));
        }
        out
    }

    /// Whether apps' traffic the SOCKS proxy can't carry is refused now: a proxy is set and
    /// [`ProxySettings::block_unproxied`] is on.
    pub fn blocks_unproxied(&self) -> bool {
        self.socks.is_some() && self.block_unproxied
    }
}

/// The SOCKS proxy's user name and password (RFC 1929: each 1 to 255 bytes).
#[derive(Clone, PartialEq, Eq, Default)]
pub struct SocksLogin {
    pub user: String,
    pub password: String,
}

impl fmt::Debug for SocksLogin {
    fn fmt(&self, f: &mut fmt::Formatter) -> fmt::Result {
        f.debug_struct("SocksLogin")
            .field("user", &self.user)
            .finish_non_exhaustive()
    }
}

/// `<prefix>/data/system/socks_login`.
pub fn socks_login_path(prefix: &Path) -> PathBuf {
    prefix.join("data/system/socks_login")
}

/// The name of [`socks_login_path`]'s file, for watchers of its directory.
pub const SOCKS_LOGIN_FILE: &str = "socks_login";

impl SocksLogin {
    /// Whether both fit RFC 1929 (1 to 255 bytes).
    pub fn valid(&self) -> bool {
        let fits = |s: &str| (1..=255).contains(&s.len());
        fits(&self.user) && fits(&self.password)
    }

    /// Reads `path`; `None` when it doesn't exist or holds no valid login.
    pub fn load(path: &Path) -> io::Result<Option<SocksLogin>> {
        let text = match fs::read_to_string(path) {
            Ok(text) => text,
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
            Err(e) => return Err(e),
        };
        let mut login = SocksLogin::default();
        for line in text.lines().filter(|l| !is_blank_or_comment(l)) {
            match parse_entry(line) {
                Some((k, v)) if k == "user" => login.user = v,
                Some((k, v)) if k == "password" => login.password = v,
                _ => {}
            }
        }
        Ok(login.valid().then_some(login))
    }

    /// Writes `login` to `path` (mode 0600, atomically), or removes it for `None`.
    pub fn save(path: &Path, login: Option<&SocksLogin>) -> io::Result<()> {
        let Some(login) = login else {
            return match fs::remove_file(path) {
                Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
                _ => Ok(()),
            };
        };
        let mut text = String::from("user = ");
        push_quoted(&mut text, &login.user);
        text.push_str("\npassword = ");
        push_quoted(&mut text, &login.password);
        text.push('\n');
        if let Some(dir) = path.parent() {
            fs::create_dir_all(dir)?;
        }
        let mut tmp = path.as_os_str().to_owned();
        tmp.push(format!(".tmp{}", std::process::id()));
        let tmp = PathBuf::from(tmp);
        let _ = fs::remove_file(&tmp);
        let result = (|| {
            let mut file = OpenOptions::new()
                .write(true)
                .create_new(true)
                .mode(0o600)
                .open(&tmp)?;
            file.write_all(text.as_bytes())?;
            file.sync_all()?;
            fs::rename(&tmp, path)
        })();
        if result.is_err() {
            let _ = fs::remove_file(&tmp);
        }
        result
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt as _;

    #[test]
    fn http_hosts_follow_android() {
        let s = Server::http("Proxy.Example-1.com", " 3128 ").unwrap();
        assert_eq!(s.to_string(), "proxy.example-1.com:3128");
        assert_eq!(Server::http("10.0.0.1", "8080").unwrap().port, 8080);
        assert_eq!(Server::http("localhost", "80").unwrap().host, "localhost");
        for bad in ["", "a..b", "-a.b", "a-.b", "::1", "a_b.c", "a b"] {
            assert_eq!(Server::http(bad, "80"), Err(Invalid::Host), "{bad}");
        }
        for bad in ["", "0", "65536", "x"] {
            assert_eq!(Server::http("a.b", bad), Err(Invalid::Port), "{bad}");
        }
    }

    #[test]
    fn socks_hosts_take_ipv6() {
        let s = Server::socks("[::1]", "1080").unwrap();
        assert_eq!(s.host, "::1");
        assert_eq!(s.to_string(), "[::1]:1080");
        assert_eq!(
            Server::socks("2001:db8::1", "1").unwrap().host,
            "2001:db8::1"
        );
        assert_eq!(Server::parse("[::1]:1080"), Some(s));
        assert_eq!(Server::parse("::1:1080"), None);
        assert_eq!(Server::parse("Socks.Test:9050").unwrap().host, "socks.test");
        assert_eq!(Server::socks("[x]", "1"), Err(Invalid::Host));
    }

    #[test]
    fn bypass_lists_follow_android() {
        assert_eq!(
            parse_bypass("*.Example.com, localhost,,10.*, *.example.com").unwrap(),
            ["*.example.com", "localhost", "10.*"]
        );
        assert_eq!(parse_bypass("").unwrap(), Vec::<String>::new());
        for bad in ["a b", "a..b", "a/b", ".a", "a_b"] {
            assert_eq!(parse_bypass(bad), Err(Invalid::Bypass), "{bad}");
        }
    }

    #[test]
    fn entries_round_trip() {
        let p = ProxySettings {
            http: Some(Server::http("proxy.test", "3128").unwrap()),
            http_bypass: vec!["*.local".into(), "10.*".into()],
            socks: Some(Server::socks("::1", "1080").unwrap()),
            block_unproxied: false,
        };
        let mut back = ProxySettings::default();
        assert!(back.block_unproxied, "on by default");
        for (k, v) in p.entries() {
            assert!(back.read_entry(k, &v));
        }
        assert_eq!(back, p);
        assert!(!back.blocks_unproxied());
        back.block_unproxied = true;
        assert!(back.blocks_unproxied());
        back.socks = None;
        assert!(!back.blocks_unproxied(), "only while a SOCKS proxy is set");
        // An HTTP proxy is never an IPv6 address, as on Android.
        assert!(back.read_entry("http_proxy", "[::1]:80"));
        assert_eq!(back.http, None);
        assert!(!back.read_entry("proxy", ""));
        assert!(ProxySettings::default().entries().is_empty());
    }

    #[test]
    fn logins_are_private_files() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp")
            .join(format!("socks-login-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let path = socks_login_path(&dir);
        assert_eq!(SocksLogin::load(&path).unwrap(), None);
        let login = SocksLogin {
            user: "me".into(),
            password: "p\"w\\d".into(),
        };
        SocksLogin::save(&path, Some(&login)).unwrap();
        let mode = fs::metadata(&path).unwrap().permissions().mode();
        assert_eq!(mode & 0o777, 0o600);
        assert_eq!(SocksLogin::load(&path).unwrap(), Some(login.clone()));
        assert!(!format!("{login:?}").contains("p\\\"w"));
        SocksLogin::save(&path, None).unwrap();
        assert_eq!(SocksLogin::load(&path).unwrap(), None);
        SocksLogin::save(&path, None).unwrap();
        assert!(
            !SocksLogin {
                user: String::new(),
                password: "x".into()
            }
            .valid()
        );
        fs::remove_dir_all(&dir).unwrap();
    }
}
