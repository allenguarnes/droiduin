//! What the Networking page shows of the network Droiduin apps see: the host's default
//! link (the one each sandboxed app's `wlan0` mirrors) with its kind and whether traffic can
//! flow, and the prefix's running Android VPN, if any.
//!
//! - The default link: the lowest-metric default route, IPv4's (`/proc/net/route`) before
//!   IPv6's (`/proc/net/ipv6_route`), as the kernel picks for a new connection. Its kind from
//!   sysfs as the framework reports it (`android.net.HostNetwork`'s natives): `wireless`,
//!   `phy80211` or `DEVTYPE=wlan` is Wi-Fi; `tun_flags`, `DEVTYPE=wireguard` or the
//!   `ARPHRD_NONE` type is a VPN (the computer's own); anything else is Ethernet. Online when
//!   a default route exists and the link's `operstate` is `up` or `unknown`.
//! - The VPN: the prefix's VPN holder answers `config` on `<prefix>/vpn.sock` (one VPN per
//!   prefix) with its owner's package and session name among its fields.
//!
//! Specs: proc_net_route(5) (the `route` and `ipv6_route` tables),
//! Documentation/ABI/testing/sysfs-class-net.

use std::{
    fs::{self, File},
    io,
    os::fd::AsRawFd as _,
    path::Path,
    time::Duration,
};

use rustix::net::{
    AddressFamily, RecvFlags, SendFlags, SocketAddrUnix, SocketFlags, SocketType, connect, recv,
    send, socket_with, sockopt,
};

const SYS_NET: &str = "/sys/class/net";
/// How long the VPN holder may take to answer.
const ANSWER_TIMEOUT: Duration = Duration::from_millis(500);

/// A link's kind, as apps' connectivity reports it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Wifi,
    Ethernet,
    /// The computer's own VPN carries its default route.
    HostVpn,
}

impl Kind {
    pub fn label(self) -> &'static str {
        match self {
            Kind::Wifi => "Wi-Fi",
            Kind::Ethernet => "Ethernet",
            Kind::HostVpn => "Your computer's VPN",
        }
    }
}

/// The host's default link.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Link {
    pub name: String,
    pub kind: Kind,
    pub up: bool,
}

/// The prefix's running Android VPN.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Vpn {
    /// The VPN app's package.
    pub owner: String,
    /// The name it gave the VPN (`setSession`), if any.
    pub session: String,
}

/// What the page shows, read at once.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Status {
    /// `None`: no default route (offline).
    pub link: Option<Link>,
    pub vpn: Option<Vpn>,
}

impl Status {
    /// Reads the status of the host and of `prefix`'s VPN.
    pub fn read(prefix: &Path) -> Status {
        let route = fs::read_to_string("/proc/net/route").unwrap_or_default();
        let route6 = fs::read_to_string("/proc/net/ipv6_route").unwrap_or_default();
        let link = default_link(&route)
            .or_else(|| default_link6(&route6))
            .map(|name| link(&name));
        let vpn = vpn(prefix)
            .inspect_err(|e| {
                if e.kind() != io::ErrorKind::NotFound
                    && e.kind() != io::ErrorKind::ConnectionRefused
                {
                    eprintln!("hub: the VPN's status: {e}");
                }
            })
            .ok()
            .flatten();
        Status { link, vpn }
    }

    /// Whether apps are online.
    pub fn online(&self) -> bool {
        self.link.as_ref().is_some_and(|l| l.up)
    }
}

/// The interface of the lowest-metric IPv4 default route in `/proc/net/route`'s text.
fn default_link(table: &str) -> Option<String> {
    table
        .lines()
        .skip(1)
        .filter_map(|line| {
            let f: Vec<&str> = line.split_whitespace().collect();
            let (iface, dest, flags, metric, mask) =
                (f.first()?, f.get(1)?, f.get(3)?, f.get(6)?, f.get(7)?);
            let flags = u32::from_str_radix(flags, 16).ok()?;
            let up = flags & 0x1 != 0 && flags & 0x200 == 0; // RTF_UP, not RTF_REJECT
            (*dest == "00000000" && *mask == "00000000" && up)
                .then(|| (metric.parse::<u32>().unwrap_or(u32::MAX), iface.to_string()))
        })
        .min()
        .map(|(_, iface)| iface)
}

/// The interface of the lowest-metric IPv6 default route in `/proc/net/ipv6_route`'s text
/// (not through `lo`: the kernel's unreachable routes).
fn default_link6(table: &str) -> Option<String> {
    table
        .lines()
        .filter_map(|line| {
            let f: Vec<&str> = line.split_whitespace().collect();
            let (dest, len, metric, flags, iface) =
                (f.first()?, f.get(1)?, f.get(5)?, f.get(8)?, f.get(9)?);
            let flags = u32::from_str_radix(flags, 16).ok()?;
            let up = flags & 0x1 != 0 && flags & 0x200 == 0;
            let default = dest.bytes().all(|b| b == b'0') && *len == "00";
            (default && up && *iface != "lo").then(|| {
                (
                    u32::from_str_radix(metric, 16).unwrap_or(u32::MAX),
                    iface.to_string(),
                )
            })
        })
        .min()
        .map(|(_, iface)| iface)
}

/// Link `name` as sysfs shows it.
fn link(name: &str) -> Link {
    let dir = Path::new(SYS_NET).join(name);
    let read = |file: &str| fs::read_to_string(dir.join(file)).unwrap_or_default();
    Link {
        name: name.to_owned(),
        kind: kind(
            dir.join("wireless").exists() || dir.join("phy80211").exists(),
            dir.join("tun_flags").exists(),
            &read("uevent"),
            &read("type"),
        ),
        up: matches!(read("operstate").trim(), "up" | "unknown" | ""),
    }
}

/// A link's kind from its sysfs facts (see the module docs).
fn kind(wireless: bool, tun: bool, uevent: &str, arphrd: &str) -> Kind {
    let devtype = uevent.lines().find_map(|l| l.strip_prefix("DEVTYPE="));
    if wireless || devtype == Some("wlan") {
        Kind::Wifi
    } else if tun || devtype == Some("wireguard") || arphrd.trim() == "65534" {
        Kind::HostVpn
    } else {
        Kind::Ethernet
    }
}

/// Asks `prefix`'s VPN holder for its configuration; `None` when it answers nothing usable.
fn vpn(prefix: &Path) -> io::Result<Option<Vpn>> {
    let dir = File::open(prefix)?;
    // Through the prefix's descriptor, so the `sun_path` limit never applies to its path.
    let path = format!("/proc/self/fd/{}/vpn.sock", dir.as_raw_fd());
    let conn = socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?;
    sockopt::set_socket_timeout(&conn, sockopt::Timeout::Recv, Some(ANSWER_TIMEOUT))?;
    connect(&conn, &SocketAddrUnix::new(path)?)?;
    send(&conn, b"config", SendFlags::NOSIGNAL)?;
    let mut buf = vec![0u8; 8192];
    let (n, _) = recv(&conn, &mut buf, RecvFlags::empty())?;
    Ok(parse_config(&buf[..n.min(buf.len())]))
}

/// The owner and session of the holder's `config` answer: NUL-separated `key value` fields.
fn parse_config(answer: &[u8]) -> Option<Vpn> {
    let text = std::str::from_utf8(answer).ok()?;
    let field = |key: &str| {
        text.split('\0')
            .find_map(|f| f.strip_prefix(key)?.strip_prefix(' '))
            .map(str::to_owned)
    };
    Some(Vpn {
        owner: field("owner").filter(|o| !o.is_empty())?,
        session: field("session").unwrap_or_default(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_routes() {
        let route = "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\tMTU\tWindow\tIRTT\n\
            wlan0\t00000000\t0102A8C0\t0003\t0\t0\t600\t00000000\t0\t0\t0\n\
            enp3s0\t00000000\t0101A8C0\t0003\t0\t0\t100\t00000000\t0\t0\t0\n\
            enp3s0\t0001A8C0\t00000000\t0001\t0\t0\t100\t00FFFFFF\t0\t0\t0\n";
        assert_eq!(default_link(route).as_deref(), Some("enp3s0"));
        let only_lan = "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\tMTU\tWindow\tIRTT\n\
            enp3s0\t0001A8C0\t00000000\t0001\t0\t0\t100\t00FFFFFF\t0\t0\t0\n";
        assert_eq!(default_link(only_lan), None);
        assert_eq!(default_link(""), None);

        let zero = "00000000000000000000000000000000";
        let route6 = format!(
            "{zero} 00 {zero} 00 fe800000000000000000000000000001 00000400 00000001 00000000 00000003 wlp2s0\n\
             {zero} 00 {zero} 00 {zero} ffffffff 00000001 00000000 00200200 lo\n\
             20010db8000000000000000000000000 40 {zero} 00 {zero} 00000100 00000001 00000000 00000001 wlp2s0\n"
        );
        assert_eq!(default_link6(&route6).as_deref(), Some("wlp2s0"));
        assert_eq!(default_link6(""), None);
    }

    #[test]
    fn kinds_from_sysfs() {
        assert_eq!(kind(true, false, "", "1"), Kind::Wifi);
        assert_eq!(
            kind(false, false, "DEVTYPE=wlan\nINTERFACE=x", "1"),
            Kind::Wifi
        );
        assert_eq!(kind(false, true, "", "65534"), Kind::HostVpn);
        assert_eq!(
            kind(false, false, "DEVTYPE=wireguard", "65534"),
            Kind::HostVpn
        );
        assert_eq!(
            kind(false, false, "INTERFACE=enp3s0", "1\n"),
            Kind::Ethernet
        );
    }

    #[test]
    fn vpn_config_answers() {
        let answer = b"ns 4026532000\0owner com.example.vpn\0session Test VPN\0address 10.9.0.2/32";
        assert_eq!(
            parse_config(answer),
            Some(Vpn {
                owner: "com.example.vpn".into(),
                session: "Test VPN".into()
            })
        );
        assert_eq!(
            parse_config(b"ns 1\0owner org.x\0address 10.0.0.2/32"),
            Some(Vpn {
                owner: "org.x".into(),
                session: String::new()
            })
        );
        assert_eq!(parse_config(b""), None);
        assert_eq!(parse_config(b"ns 1\0owner \0"), None);
    }

    #[test]
    fn no_vpn_without_its_socket() {
        let dir = std::env::temp_dir().join(format!("hub-net-status-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        assert_eq!(Status::read(&dir).vpn, None);
        fs::remove_dir(&dir).unwrap();
    }
}
