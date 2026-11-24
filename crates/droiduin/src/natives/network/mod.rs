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
//! - Search domains and name servers from `/etc/resolv.conf`.
//! - An rtnetlink subscription ([`netlink::Subscription`]) whose wait the framework's watcher
//!   thread blocks in, so changes arrive without polling.
//!
//! The framework finds the default route's link itself (a connected UDP socket's local
//! address). The sandbox shares the host's network namespace and binds the host's `/sys`, so
//! all of this is the host's. Specs: Documentation/ABI/testing/sysfs-class-net,
//! sysfs-class-rfkill, resolv.conf(5).

mod netlink;

use std::{
    ffi::{CString, c_void},
    fs,
    path::Path,
    sync::OnceLock,
};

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

/// The rtnetlink subscription, opened by `nSubscribe` (`None` if that failed).
static SUBSCRIPTION: OnceLock<Option<netlink::Subscription>> = OnceLock::new();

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

/// `nTransport(link)`: the link's `TRANSPORT_*`, or -1 when it is down.
extern "system" fn transport_of(mut env: JNIEnv, _: JClass, name: JString) -> jint {
    match link_name(&mut env, &name).map(|n| link(&n)) {
        Some(l) if l.up => l.transport,
        _ => -1,
    }
}

/// `nUnderlying()`: the transport a VPN most likely runs over: Ethernet if a wired device
/// link is up, else Wi-Fi if a wireless one is, else -1.
extern "system" fn underlying(_: JNIEnv, _: JClass) -> jint {
    let up: Vec<jint> = links()
        .filter(|l| l.up && l.physical && l.transport != VPN)
        .map(|l| l.transport)
        .collect();
    [ETHERNET, WIFI]
        .into_iter()
        .find(|t| up.contains(t))
        .unwrap_or(-1)
}

/// `nWifiEnabled()`: a wireless link exists and no rfkill switch blocks Wi-Fi.
extern "system" fn wifi_enabled(_: JNIEnv, _: JClass) -> jboolean {
    let blocked = fs::read_dir(SYS_RFKILL)
        .into_iter()
        .flatten()
        .flatten()
        .any(|e| {
            let read = |f: &str| fs::read_to_string(e.path().join(f)).unwrap_or_default();
            blocks_wifi(&read("type"), &read("soft"), &read("hard"))
        });
    (!blocked && links().any(|l| l.transport == WIFI)).into()
}

/// `nWifiInterface()`: a wireless link that is up (connected), or null.
extern "system" fn wifi_interface(env: JNIEnv, _: JClass) -> jstring {
    links()
        .find(|l| l.transport == WIFI && l.up && l.physical)
        .and_then(|l| env.new_string(l.name).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// `nWifiLink(link)`: `[ssid, bssid, frequency MHz, signal dBm, tx Mbps, rx Mbps]` of the
/// network the wireless link is connected to (null entries unknown; the SSID as Android
/// formats it), or null when nl80211 doesn't answer.
extern "system" fn wifi_link(mut env: JNIEnv, _: JClass, name: JString) -> jobjectArray {
    let Some(name) = link_name(&mut env, &name) else {
        return std::ptr::null_mut();
    };
    let Ok(c_name) = CString::new(name) else {
        return std::ptr::null_mut();
    };
    // SAFETY: `c_name` is a valid NUL-terminated string.
    let index = unsafe { libc::if_nametoindex(c_name.as_ptr()) };
    let info = match netlink::wifi_link(index) {
        Ok(info) => info,
        Err(e) => {
            eprintln!("W/droiduin: no Wi-Fi link info from nl80211: {e}");
            return std::ptr::null_mut();
        }
    };
    let fields = [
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
    ];
    strings(&mut env, &fields)
}

/// An SSID as `WifiInfo.getSSID` gives it: quoted UTF-8, else hex digits.
fn ssid(bytes: &[u8]) -> String {
    match std::str::from_utf8(bytes) {
        Ok(s) => format!("\"{s}\""),
        Err(_) => bytes.iter().map(|b| format!("{b:02x}")).collect(),
    }
}

/// `nResolver()`: [`resolver`] of `/etc/resolv.conf` (just `[""]` without one).
extern "system" fn resolver_conf(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let conf = fs::read_to_string("/etc/resolv.conf").unwrap_or_default();
    let fields: Vec<Option<String>> = resolver(&conf).into_iter().map(Some).collect();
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

/// `nSubscribe()`: opens the rtnetlink subscription (once); whether it is open.
extern "system" fn subscribe(_: JNIEnv, _: JClass) -> jboolean {
    SUBSCRIPTION
        .get_or_init(|| {
            netlink::Subscription::open()
                .inspect_err(|e| eprintln!("W/droiduin: network changes not watched: {e}"))
                .ok()
        })
        .is_some()
        .into()
}

/// `nWait()`: blocks until links, addresses or routes changed (a burst of changes is one
/// wake-up); false when the subscription is gone or failed.
extern "system" fn wait(_: JNIEnv, _: JClass) -> jboolean {
    match SUBSCRIPTION.get() {
        Some(Some(s)) => s
            .wait()
            .inspect_err(|e| eprintln!("W/droiduin: network changes no longer watched: {e}"))
            .is_ok()
            .into(),
        _ => false.into(),
    }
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
    fn ssids() {
        assert_eq!(ssid(b"Home"), "\"Home\"");
        assert_eq!(ssid(&[0xff, 0x01]), "ff01");
    }
}
