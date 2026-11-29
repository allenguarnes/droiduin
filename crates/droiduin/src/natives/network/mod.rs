//! `android.net.HostNetwork` natives: the host's network links as the framework reports them.
//!
//! - A link's transport and state from sysfs (`/sys/class/net/<link>`): `wireless`,
//!   `phy80211` or `DEVTYPE=wlan` is Wi-Fi; `tun_flags`, `DEVTYPE=wireguard` or the
//!   `ARPHRD_NONE` type is a VPN; anything else is Ethernet. `operstate` `up` or `unknown`
//!   (links without carrier detection) counts as up.
//! - Wi-Fi is enabled when a wireless link exists and no `wlan` rfkill switch
//!   (`/sys/class/rfkill`) is soft- or hard-blocked.
//! - The connected Wi-Fi network (SSID, BSSID, frequency, signal, bit rates) from nl80211
//!   ([`netlink`]).
//! - Search domains and name servers from `/etc/resolv.conf`; in a sandbox whose broker runs
//!   Droiduin's DNS resolver (resolv.conf names only it), the broker's: the servers the
//!   resolver asks (the network's, as Android's LinkProperties shows them).
//! - An rtnetlink subscription ([`netlink::Subscription`]) whose wait the framework's watcher
//!   thread blocks in, so changes arrive without polling.
//!
//! The framework finds the default route's link itself (a connected UDP socket's local
//! address). A sandboxed app sees only its own network namespace (`lo` and a `wlan0` that
//! mirrors the host's default link, `crate::sandbox::net`), so there the sysfs and netlink
//! questions go to the sandbox's broker, which answers them on the host with [`answer`];
//! elsewhere they are asked here. Specs: Documentation/ABI/testing/sysfs-class-net,
//! sysfs-class-rfkill, resolv.conf(5).

pub(crate) mod netlink;

use std::{
    ffi::{CString, c_void},
    fs,
    os::fd::OwnedFd,
    path::Path,
    sync::OnceLock,
};

use crate::sandbox::net::{self, APP_LINK, VPN_LINK};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JString},
    sys::{jboolean, jint, jobjectArray, jstring},
};

const HOST_NETWORK: &str = "android/net/HostNetwork";
const SYS_NET: &str = "/sys/class/net";
const SYS_RFKILL: &str = "/sys/class/rfkill";

// NetworkCapabilities.TRANSPORT_*.
const WIFI: jint = 1;
const ETHERNET: jint = 3;
const VPN: jint = 4;

/// How changes are watched: an rtnetlink subscription, or in the sandbox the broker's
/// watch (readable once per burst of host changes).
enum Watch {
    Netlink(netlink::Subscription),
    Broker(OwnedFd),
}

/// The watch, opened by `nSubscribe` (`None` if that failed).
static SUBSCRIPTION: OnceLock<Option<Watch>> = OnceLock::new();

/// How a sandboxed app's view names a host Wi-Fi link other than the one `wlan0` mirrors.
const WIFI_STAND_IN: &str = "wifi";

/// Binds the natives, if `android.net.HostNetwork` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(HOST_NETWORK) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native(
                "nTransport",
                "(Ljava/lang/String;)I",
                transport_of as *mut c_void,
            ),
            native("nUnderlying", "()I", underlying as *mut c_void),
            native("nWifiEnabled", "()Z", wifi_enabled as *mut c_void),
            native(
                "nWifiInterface",
                "()Ljava/lang/String;",
                wifi_interface as *mut c_void,
            ),
            native(
                "nWifiLink",
                "(Ljava/lang/String;)[Ljava/lang/String;",
                wifi_link as *mut c_void,
            ),
            native(
                "nResolver",
                "()[Ljava/lang/String;",
                resolver_conf as *mut c_void,
            ),
            native("nVpnLink", "()Ljava/lang/String;", vpn_link as *mut c_void),
            native("nSubscribe", "()Z", subscribe as *mut c_void),
            native("nWait", "()Z", wait as *mut c_void),
        ],
    )
}

/// What sysfs says about one link.
struct Link {
    name: String,
    transport: jint,
    up: bool,
    /// Backed by a device (not virtual: bridges, veth, tun, ...).
    physical: bool,
}

/// Link `name`; a link sysfs doesn't show (sysfs of another network namespace) counts as an
/// Ethernet link that is up.
fn link(name: &str) -> Link {
    let dir = Path::new(SYS_NET).join(name);
    let read = |file: &str| fs::read_to_string(dir.join(file)).unwrap_or_default();
    Link {
        name: name.to_owned(),
        transport: transport(
            dir.join("wireless").exists() || dir.join("phy80211").exists(),
            dir.join("tun_flags").exists(),
            &read("uevent"),
            &read("type"),
        ),
        up: link_up(&read("operstate")),
        physical: dir.join("device").exists(),
    }
}

fn links() -> impl Iterator<Item = Link> {
    fs::read_dir(SYS_NET)
        .into_iter()
        .flatten()
        .flatten()
        .filter_map(|e| e.file_name().into_string().ok())
        .map(|name| link(&name))
}

/// The transport of a link from its sysfs facts: `wireless` (a `wireless` or `phy80211`
/// entry), `tun` (a `tun_flags` entry), its `uevent` and `type` (`ARPHRD_*`) files.
fn transport(wireless: bool, tun: bool, uevent: &str, arphrd: &str) -> jint {
    let devtype = uevent.lines().find_map(|l| l.strip_prefix("DEVTYPE="));
    if wireless || devtype == Some("wlan") {
        WIFI
    } else if tun || devtype == Some("wireguard") || arphrd.trim() == "65534" {
        VPN
    } else {
        ETHERNET
    }
}

/// Whether `operstate` means traffic can flow; empty (unreadable) counts as up.
fn link_up(operstate: &str) -> bool {
    matches!(operstate.trim(), "up" | "unknown" | "")
}

/// Whether an rfkill switch of `kind` with these `soft`/`hard` states blocks Wi-Fi.
fn blocks_wifi(kind: &str, soft: &str, hard: &str) -> bool {
    kind.trim() == "wlan" && (soft.trim() == "1" || hard.trim() == "1")
}

/// resolv.conf's search domains (space-separated, empty for none), then its name servers.
fn resolver(conf: &str) -> Vec<String> {
    let mut out = vec![String::new()];
    for line in conf.lines() {
        let mut words = line.split_whitespace();
        match words.next() {
            Some("nameserver") => out.extend(words.next().map(str::to_owned)),
            // The last search or domain line wins.
            Some("search" | "domain") => out[0] = words.collect::<Vec<_>>().join(" "),
            _ => {}
        }
    }
    out
}

/// The string of `s`, if it names a link (no path separators).
fn link_name(env: &mut JNIEnv, s: &JString) -> Option<String> {
    let name: String = env.get_string(s).ok()?.into();
    (!name.is_empty() && !name.contains('/') && name != "..").then_some(name)
}

/// Link `name`'s `TRANSPORT_*`, or -1 when it is down.
fn transport_value(name: &str) -> jint {
    match link(name) {
        l if l.up => l.transport,
        _ => -1,
    }
}

/// The transport a VPN most likely runs over: Ethernet if a wired device link is up, else
/// Wi-Fi if a wireless one is, else -1.
fn underlying_value() -> jint {
    let up: Vec<jint> = links()
        .filter(|l| l.up && l.physical && l.transport != VPN)
        .map(|l| l.transport)
        .collect();
    [ETHERNET, WIFI]
        .into_iter()
        .find(|t| up.contains(t))
        .unwrap_or(-1)
}

/// A wireless link exists and no rfkill switch blocks Wi-Fi.
fn wifi_enabled_value() -> bool {
    let blocked = fs::read_dir(SYS_RFKILL)
        .into_iter()
        .flatten()
        .flatten()
        .any(|e| {
            let read = |f: &str| fs::read_to_string(e.path().join(f)).unwrap_or_default();
            blocks_wifi(&read("type"), &read("soft"), &read("hard"))
        });
    !blocked && links().any(|l| l.transport == WIFI)
}

/// A wireless link that is up (connected).
fn wifi_interface_value() -> Option<String> {
    links()
        .find(|l| l.transport == WIFI && l.up && l.physical)
        .map(|l| l.name)
}

/// `[ssid, bssid, frequency MHz, signal dBm, tx Mbps, rx Mbps]` of the network wireless
/// link `name` is connected to (`None` entries unknown; the SSID as Android formats it), or
/// `None` when nl80211 doesn't answer.
fn wifi_link_value(name: &str) -> Option<Vec<Option<String>>> {
    let c_name = CString::new(name).ok()?;
    // SAFETY: `c_name` is a valid NUL-terminated string.
    let index = unsafe { libc::if_nametoindex(c_name.as_ptr()) };
    let info = netlink::wifi_link(index)
        .inspect_err(|e| eprintln!("W/droiduin: no Wi-Fi link info from nl80211: {e}"))
        .ok()?;
    Some(vec![
        info.ssid.as_deref().map(ssid),
        info.bssid.map(|b| {
            b.iter()
                .map(|x| format!("{x:02x}"))
                .collect::<Vec<_>>()
                .join(":")
        }),
        info.frequency.map(|f| f.to_string()),
        info.signal.map(|s| s.to_string()),
        info.tx_mbps.map(|r| r.to_string()),
        info.rx_mbps.map(|r| r.to_string()),
    ])
}

/// Answers a sandboxed app's question (`crate::sandbox::net::query`) on the host, in the
/// sandbox's broker. The app knows only its own links: `wlan0` stands for `mirrored`, the
/// host link it mirrors, and the host's Wi-Fi link reaches the app as `wlan0` when it is
/// that one, else as [`WIFI_STAND_IN`]; `tun0` is the Droiduin VPN covering the app (`vpn`),
/// over the mirrored link; other names are no link.
pub(crate) fn answer(
    question: &[String],
    mirrored: Option<&str>,
    vpn: bool,
) -> Vec<Option<String>> {
    let host = |name: &str| match name {
        APP_LINK => mirrored.map(str::to_owned),
        WIFI_STAND_IN => wifi_interface_value(),
        _ => None,
    };
    let question: Vec<&str> = question.iter().map(String::as_str).collect();
    match question[..] {
        ["transport", name] => {
            let transport = match name {
                APP_LINK => mirrored.map_or(-1, transport_value),
                VPN_LINK if vpn => VPN,
                _ => -1,
            };
            vec![Some(transport.to_string())]
        }
        // Under a Droiduin VPN: the host's default link's, unless that is a VPN itself.
        ["underlying"] => {
            let host = mirrored.map_or(-1, transport_value);
            let under = match vpn && host != VPN {
                true => host,
                false => underlying_value(),
            };
            vec![Some(under.to_string())]
        }
        ["vpn_link"] => vec![vpn.then(|| VPN_LINK.to_owned())],
        ["wifi_enabled"] => vec![Some(u8::from(wifi_enabled_value()).to_string())],
        ["wifi_interface"] => vec![wifi_interface_value().map(|wifi| {
            match Some(wifi.as_str()) == mirrored {
                true => APP_LINK,
                false => WIFI_STAND_IN,
            }
            .to_owned()
        })],
        ["wifi_link", name] => host(name)
            .and_then(|wifi| wifi_link_value(&wifi))
            .unwrap_or_default(),
        _ => Vec::new(),
    }
}

/// The broker's answer to `question` when sandboxed (see [`answer`]), else `None`.
fn ask(question: &[&str]) -> Option<Vec<Option<String>>> {
    net::query(question)
        .map(|r| r.inspect_err(|e| eprintln!("W/droiduin: network question failed: {e}")))
        .map(Result::unwrap_or_default)
}

/// The first answer of [`ask`] as a number, or `local()` when not sandboxed.
fn ask_int(question: &[&str], local: impl FnOnce() -> jint) -> jint {
    match ask(question) {
        Some(reply) => reply
            .first()
            .and_then(|v| v.as_deref()?.parse().ok())
            .unwrap_or(-1),
        None => local(),
    }
}

/// `nTransport(link)`: the link's `TRANSPORT_*`, or -1 when it is down.
extern "system" fn transport_of(mut env: JNIEnv, _: JClass, name: JString) -> jint {
    let Some(name) = link_name(&mut env, &name) else {
        return -1;
    };
    ask_int(&["transport", &name], || transport_value(&name))
}

/// `nUnderlying()`: see [`underlying_value`].
extern "system" fn underlying(_: JNIEnv, _: JClass) -> jint {
    ask_int(&["underlying"], underlying_value)
}

/// `nWifiEnabled()`: see [`wifi_enabled_value`].
extern "system" fn wifi_enabled(_: JNIEnv, _: JClass) -> jboolean {
    (ask_int(&["wifi_enabled"], || wifi_enabled_value().into()) == 1).into()
}

/// `nVpnLink()`: the link of the Droiduin VPN covering this sandboxed app, or null.
extern "system" fn vpn_link(env: JNIEnv, _: JClass) -> jstring {
    let name = ask(&["vpn_link"]).and_then(|reply| reply.into_iter().next().flatten());
    name.and_then(|n| env.new_string(n).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// `nWifiInterface()`: a wireless link that is up (connected), or null.
extern "system" fn wifi_interface(env: JNIEnv, _: JClass) -> jstring {
    let name = match ask(&["wifi_interface"]) {
        Some(reply) => reply.into_iter().next().flatten(),
        None => wifi_interface_value(),
    };
    name.and_then(|n| env.new_string(n).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// `nWifiLink(link)`: see [`wifi_link_value`]; null when unknown.
extern "system" fn wifi_link(mut env: JNIEnv, _: JClass, name: JString) -> jobjectArray {
    let Some(name) = link_name(&mut env, &name) else {
        return std::ptr::null_mut();
    };
    let fields = match ask(&["wifi_link", &name]) {
        Some(reply) => Some(reply).filter(|r| !r.is_empty()),
        None => wifi_link_value(&name),
    };
    match fields {
        Some(fields) => strings(&mut env, &fields),
        None => std::ptr::null_mut(),
    }
}

/// An SSID as `WifiInfo.getSSID` gives it: quoted UTF-8, else hex digits.
fn ssid(bytes: &[u8]) -> String {
    match std::str::from_utf8(bytes) {
        Ok(s) => format!("\"{s}\""),
        Err(_) => bytes.iter().map(|b| format!("{b:02x}")).collect(),
    }
}

/// `nResolver()`: the sandbox's broker's answer (see the module docs), else [`resolver`] of
/// `/etc/resolv.conf` (just `[""]` without one).
extern "system" fn resolver_conf(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let fields = match crate::sandbox::net::query(&["resolver"]) {
        Some(Ok(fields)) if !fields.is_empty() => fields,
        _ => {
            let conf = fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
            resolver(&conf).into_iter().map(Some).collect()
        }
    };
    strings(&mut env, &fields)
}

fn strings(env: &mut JNIEnv, fields: &[Option<String>]) -> jobjectArray {
    let make = |env: &mut JNIEnv| -> jni::errors::Result<jobjectArray> {
        let array =
            env.new_object_array(fields.len() as jint, "java/lang/String", JString::default())?;
        for (i, field) in fields.iter().enumerate() {
            if let Some(s) = field {
                let s = env.new_string(s)?;
                env.set_object_array_element(&array, i as jint, &s)?;
            }
        }
        Ok(array.into_raw())
    };
    make(env).unwrap_or(std::ptr::null_mut())
}

/// `nSubscribe()`: opens the watch (once); whether it is open.
extern "system" fn subscribe(_: JNIEnv, _: JClass) -> jboolean {
    SUBSCRIPTION
        .get_or_init(|| {
            let watch = match net::watch() {
                Some(watch) => watch.map(Watch::Broker),
                None => netlink::Subscription::open().map(Watch::Netlink),
            };
            watch
                .inspect_err(|e| eprintln!("W/droiduin: network changes not watched: {e}"))
                .ok()
        })
        .is_some()
        .into()
}

/// `nWait()`: blocks until links, addresses or routes changed (a burst of changes is one
/// wake-up); false when the watch is gone or failed.
extern "system" fn wait(_: JNIEnv, _: JClass) -> jboolean {
    let waited = match SUBSCRIPTION.get() {
        Some(Some(Watch::Netlink(s))) => s.wait(),
        Some(Some(Watch::Broker(fd))) => net::wait(fd),
        _ => return false.into(),
    };
    waited
        .inspect_err(|e| eprintln!("W/droiduin: network changes no longer watched: {e}"))
        .is_ok()
        .into()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn transports_from_sysfs() {
        // wlan0 with a DEVTYPE, or only the wireless entry.
        assert_eq!(
            transport(false, false, "DEVTYPE=wlan\nINTERFACE=wlan0\n", "1\n"),
            WIFI
        );
        assert_eq!(transport(true, false, "INTERFACE=wlp3s0\n", "1\n"), WIFI);
        // tun (tailscale, OpenVPN), WireGuard, ARPHRD_NONE.
        assert_eq!(transport(false, true, "INTERFACE=tun0\n", "65534\n"), VPN);
        assert_eq!(
            transport(
                false,
                false,
                "DEVTYPE=wireguard\nINTERFACE=wg0\n",
                "65534\n"
            ),
            VPN
        );
        assert_eq!(transport(false, false, "", "65534\n"), VPN);
        // A wired NIC, a bridge, and a link sysfs doesn't show.
        assert_eq!(
            transport(false, false, "INTERFACE=enp5s0\nIFINDEX=2\n", "1\n"),
            ETHERNET
        );
        assert_eq!(transport(false, false, "DEVTYPE=bridge\n", "1\n"), ETHERNET);
        assert_eq!(transport(false, false, "", ""), ETHERNET);
    }

    #[test]
    fn operstates() {
        assert!(link_up("up\n"));
        assert!(link_up("unknown\n"));
        assert!(link_up(""));
        assert!(!link_up("down\n"));
        assert!(!link_up("dormant\n"));
        assert!(!link_up("lowerlayerdown\n"));
    }

    #[test]
    fn rfkill() {
        assert!(!blocks_wifi("wlan\n", "0\n", "0\n"));
        assert!(blocks_wifi("wlan\n", "1\n", "0\n"));
        assert!(blocks_wifi("wlan\n", "0\n", "1\n"));
        assert!(!blocks_wifi("bluetooth\n", "1\n", "1\n"));
    }

    #[test]
    fn resolv_conf() {
        let conf = "# Generated\nnameserver 127.0.0.53\noptions edns0 trust-ad\n\
                    search lan\nnameserver fe80::1%enp5s0\nsearch home.arpa corp\n";
        assert_eq!(
            resolver(conf),
            ["home.arpa corp", "127.0.0.53", "fe80::1%enp5s0"]
        );
        assert_eq!(resolver(""), [""]);
    }

    #[test]
    fn sandboxed_answers_know_only_the_app_links() {
        let q = |q: &[&str]| q.iter().map(|s| (*s).to_owned()).collect::<Vec<_>>();
        let ask = |question: &[&str]| answer(&q(question), None, false);
        // Offline (nothing mirrored), and host names the app can't know.
        assert_eq!(ask(&["transport", APP_LINK]), [Some("-1".to_owned())]);
        assert_eq!(ask(&["transport", "lo"]), [Some("-1".to_owned())]);
        assert!(ask(&["wifi_link", "enp5s0"]).is_empty());
        assert!(ask(&["no such question"]).is_empty());
        // `tun0` is a link only while a Droiduin VPN covers the app.
        assert_eq!(ask(&["transport", VPN_LINK]), [Some("-1".to_owned())]);
        assert_eq!(ask(&["vpn_link"]), [None]);
        let vpn = |question: &[&str]| answer(&q(question), None, true);
        assert_eq!(vpn(&["transport", VPN_LINK]), [Some(VPN.to_string())]);
        assert_eq!(vpn(&["vpn_link"]), [Some(VPN_LINK.to_owned())]);
    }

    #[test]
    fn ssids() {
        assert_eq!(ssid(b"Home"), "\"Home\"");
        assert_eq!(ssid(&[0xff, 0x01]), "ff01");
    }
}
