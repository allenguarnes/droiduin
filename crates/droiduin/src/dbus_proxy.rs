//! The sandbox's D-Bus filter: a proxy, run outside the sandbox by `droiduin sandbox-host`,
//! that listens on sockets the sandbox sees in place of the real buses and forwards only an
//! allowlist. It has to be its own process: our natives and an app's native code share one
//! process, so any bus connection held there would be usable by the app.
//!
//! Each client connection gets its own bus connection; the proxy answers the client's SASL
//! handshake (no fd passing), authenticates to the bus, and then passes messages through as
//! they are, the client's `Hello` included, so the client keeps its unique name and serials.
//!
//! Outgoing (client to bus):
//! - method calls to the bus driver: the usual queries, `AddMatch` without eavesdropping,
//!   `RequestName`/`ReleaseName` of names the app may own, `StartServiceByName` of names it
//!   may talk to; nothing else (`UpdateActivationEnvironment`, monitoring, ...);
//! - method calls to a well-known name the [`Rules`] allow (optionally one interface only),
//!   to a name the app may own, to itself, or to a unique name seen replying for an allowed
//!   name, with that name's interface rule: the connection behind a name serves other
//!   interfaces too (the notification server is the desktop shell, whose own interfaces
//!   script it; the portal's unique name serves every portal, which would take the app for
//!   an unsandboxed one);
//! - `Notify` only as the app's own ([`notify_allowed`]): its desktop entry, no host file
//!   for an image or sound, so a notification can't pass for another program's;
//! - `Notify` replacing (`replaces_id`) and `CloseNotification` closing only notifications
//!   the server gave this connection's `Notify` calls ([`State::notifications`]), so an app
//!   can't take over or close another program's;
//! - replies only to calls the client received; broadcast signals; signals to allowed peers;
//! - on the session bus, an `mpris:artUrl` (the player's `Metadata` in `Get`/`GetAll` replies
//!   and `PropertiesChanged` signals) only of `http(s)`, or a `file://` path in `mpris/` of
//!   the per-run dir, where the sandbox host writes the artwork it re-encoded (the desktop
//!   shell decodes what the URL names: never a file the app chose). A signal with another is
//!   dropped, a reply answered with an error instead ([`art_allowed`]).
//!
//! Refused calls get `org.freedesktop.DBus.Error.AccessDenied` from the proxy.
//!
//! Incoming (bus to client): calls (a desktop shell controlling MPRIS, a screen reader),
//! replies, the bus driver's signals and signals from allowed peers; other broadcasts are
//! dropped, so the app can't watch the rest of the desktop. The notification server's
//! signals (`ActionInvoked`, `NotificationClosed`, `ActivationToken`, a server's inline
//! replies) reach the client only for its own notifications: they are broadcasts, and
//! would otherwise tell it what the user does with every other program's.
//!
//! The rules per bus ([`Bus`]): session: notifications, the Settings portal, owning the app's
//! MPRIS name; system: GeoClue only when the app's location permission is Allow; the
//! accessibility bus (its own proxy, so a screen reader still reaches the app): the AT-SPI
//! registry only, so the app can't read other apps' accessible trees.
//!
//! Spec: <https://dbus.freedesktop.org/doc/dbus-specification.html#message-bus>.

use std::{
    collections::{HashMap, HashSet, VecDeque},
    io::{self, Write as _},
    net::Shutdown,
    os::unix::net::{UnixListener, UnixStream},
    path::{Component, Path, PathBuf},
    sync::{Arc, Mutex},
    thread,
};

use dbus_lite::relay::{self, BUS, Kind, Routing, Value};

/// Which bus a proxy stands for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Bus {
    Session,
    System,
    Accessibility,
}

const ACCESS_DENIED: &str = "org.freedesktop.DBus.Error.AccessDenied";

/// What a client may reach on one bus.
#[derive(Debug, Default)]
pub(crate) struct Rules {
    /// Well-known names the client may call, each limited to one interface when given.
    talk: Vec<(String, Option<&'static str>)>,
    /// Well-known names the client may own.
    own: Vec<String>,
    /// The app's desktop entry id, which its notifications name ([`notify_allowed`]).
    app_id: String,
    /// Where `file:` MPRIS art may be (session bus): the per-run dir's `mpris/`.
    art_dir: Option<PathBuf>,
}

/// The notification server's name and interface.
const NOTIFICATIONS: &str = "org.freedesktop.Notifications";

impl Rules {
    /// The rules for `bus` and the app `package`, whose per-run dir is `run_dir`; GeoClue only
    /// with `location`.
    pub(crate) fn new(bus: Bus, package: &str, location: bool, run_dir: &Path) -> Rules {
        let talk = |list: &[(&str, Option<&'static str>)]| {
            list.iter().map(|&(n, i)| (n.to_owned(), i)).collect()
        };
        match bus {
            Bus::Session => Rules {
                talk: talk(&[
                    (NOTIFICATIONS, Some(NOTIFICATIONS)),
                    (
                        "org.freedesktop.portal.Desktop",
                        Some("org.freedesktop.portal.Settings"),
                    ),
                ]),
                own: vec![crate::mpris::bus_name(package)],
                app_id: crate::desktop::app_id(package),
                art_dir: Some(run_dir.join("mpris")),
            },
            Bus::System if location => Rules {
                talk: talk(&[("org.freedesktop.GeoClue2", None)]),
                ..Rules::default()
            },
            Bus::System => Rules::default(),
            Bus::Accessibility => Rules {
                talk: talk(&[("org.a11y.atspi.Registry", None)]),
                ..Rules::default()
            },
        }
    }

    fn may_talk(&self, name: &str, interface: Option<&str>) -> bool {
        self.talk
            .iter()
            .any(|(n, i)| n == name && (i.is_none() || *i == interface))
            || self.may_own(name)
    }

    fn may_own(&self, name: &str) -> bool {
        self.own.iter().any(|n| n == name)
    }
}

/// Serves `listener` until the process ends: one thread pair per client. `upstream` gives
/// the bus address when a client connects, or an error to turn it away.
pub(crate) fn serve(
    listener: UnixListener,
    rules: Rules,
    upstream: impl Fn() -> io::Result<String> + Send + Sync + 'static,
) {
    let rules = Arc::new(rules);
    let upstream = Arc::new(upstream);
    let spawned = thread::Builder::new()
        .name("dbus-proxy".into())
        .spawn(move || {
            for client in listener.incoming() {
                let Ok(client) = client else { continue };
                let (rules, upstream) = (rules.clone(), upstream.clone());
                let _ = thread::Builder::new()
                    .name("dbus-proxy-client".into())
                    .spawn(move || {
                        if let Err(e) = relay_client(client, &rules, &*upstream) {
                            eprintln!("W/droiduin: D-Bus proxy: {e}");
                        }
                    });
            }
        });
    if let Err(e) = spawned {
        eprintln!("W/droiduin: D-Bus proxy not started: {e}");
    }
}

/// Routing state shared by a client's two directions.
#[derive(Default)]
struct State {
    /// The client's unique name, from the first message the bus sends it.
    me: Option<String>,
    /// Unique names that replied for an allowed name, with the names they replied for.
    peers: HashMap<String, String>,
    /// Calls sent to allowed well-known names, by serial, awaiting a reply.
    pending: HashMap<u32, String>,
    /// Calls the client received and may answer: (caller, serial).
    inbound: HashSet<(String, u32)>,
    /// Serial of the next refusal (high, away from the client's own).
    refusals: u32,
    /// `Notify` calls awaiting the server's id, by serial.
    notifies: HashSet<u32>,
    /// The ids the notification server gave this client's notifications, oldest first.
    notifications: VecDeque<u64>,
}

/// Bounds the per-connection tables a misbehaving peer could grow.
const MAX_TRACKED: usize = 4096;

fn relay_client(
    mut client: UnixStream,
    rules: &Rules,
    upstream: &dyn Fn() -> io::Result<String>,
) -> io::Result<()> {
    let guid = guid();
    let rest = relay::accept(&mut client, &guid)?;
    let address = upstream()?;
    let mut bus = relay::connect(&address)?;
    let state = Arc::new(Mutex::new(State {
        refusals: 0x8000_0000,
        ..State::default()
    }));
    let to_client = Arc::new(Mutex::new(client.try_clone()?));

    let incoming = {
        let (mut bus, to_client, state) = (bus.try_clone()?, to_client.clone(), state.clone());
        let client = client.try_clone()?;
        let rules_talk: Vec<String> = rules.talk.iter().map(|(n, _)| n.clone()).collect();
        thread::Builder::new()
            .name("dbus-proxy-in".into())
            .spawn(move || {
                let mut framer = relay::Framer::new(Vec::new());
                while let Ok(Some(raw)) = framer.next(&mut bus) {
                    let Ok(r) = relay::routing(&raw) else { break };
                    let pass = {
                        let mut s = state.lock().unwrap_or_else(|e| e.into_inner());
                        incoming_allowed(&mut s, &r, &raw, &rules_talk)
                    };
                    if pass && lock(&to_client).write_all(&raw).is_err() {
                        break;
                    }
                }
                let _ = client.shutdown(Shutdown::Both);
                let _ = bus.shutdown(Shutdown::Both);
            })?
    };

    let mut framer = relay::Framer::new(rest);
    while let Some(raw) = framer.next(&mut client)? {
        let r = relay::routing(&raw)?;
        let art = matches!(r.kind, Kind::Return | Kind::Signal) && !art_allowed(rules, &raw);
        let verdict = {
            let mut s = state.lock().unwrap_or_else(|e| e.into_inner());
            outgoing_allowed(&mut s, rules, &r, &raw)
        };
        if verdict && art {
            // A reply the caller waits for gets an error; a signal goes nowhere.
            if let (Kind::Return, Some(serial)) = (r.kind, r.reply_serial) {
                let error = {
                    let mut s = state.lock().unwrap_or_else(|e| e.into_inner());
                    s.refusals = s.refusals.wrapping_add(1).max(0x8000_0000);
                    relay::error_reply(
                        s.refusals,
                        serial,
                        r.destination.as_deref(),
                        ACCESS_DENIED,
                        "the Droiduin sandbox does not allow this mpris:artUrl",
                    )
                };
                bus.write_all(&error)?;
            }
        } else if verdict {
            bus.write_all(&raw)?;
        } else if r.kind == Kind::Call {
            let error = {
                let mut s = state.lock().unwrap_or_else(|e| e.into_inner());
                s.refusals = s.refusals.wrapping_add(1).max(0x8000_0000);
                relay::error_reply(
                    s.refusals,
                    r.serial,
                    s.me.as_deref(),
                    ACCESS_DENIED,
                    &format!(
                        "the Droiduin sandbox does not allow {}.{} on {}",
                        r.interface.as_deref().unwrap_or("?"),
                        r.member.as_deref().unwrap_or("?"),
                        r.destination.as_deref().unwrap_or("(no destination)")
                    ),
                )
            };
            lock(&to_client).write_all(&error)?;
        }
    }
    let _ = bus.shutdown(Shutdown::Both);
    let _ = incoming.join();
    Ok(())
}

fn lock(s: &Mutex<UnixStream>) -> std::sync::MutexGuard<'_, UnixStream> {
    s.lock().unwrap_or_else(|e| e.into_inner())
}

/// Whether a message from the client may reach the bus; records what replies need.
fn outgoing_allowed(s: &mut State, rules: &Rules, r: &Routing, raw: &[u8]) -> bool {
    let dest = r.destination.as_deref();
    let interface = r.interface.as_deref();
    // A call to the notification server's (by name or unique name) is the app's own.
    let member = r.member.as_deref();
    if interface == Some(NOTIFICATIONS)
        && r.kind == Kind::Call
        && matches!(member, Some("Notify" | "CloseNotification"))
    {
        let Ok(body) = relay::body(raw) else {
            return false;
        };
        if member == Some("Notify") && !notify_allowed(&rules.app_id, &body) {
            return false;
        }
        if !notification_call(s, member == Some("Notify"), r.serial, &body) {
            return false;
        }
    }
    match r.kind {
        Kind::Call => match dest {
            None => false,
            Some(BUS) => bus_call_allowed(rules, r, raw),
            Some(d) if d.starts_with(':') => {
                s.me.as_deref() == Some(d)
                    || s.peers
                        .get(d)
                        .is_some_and(|name| rules.may_talk(name, interface))
            }
            Some(d) if rules.may_talk(d, interface) => {
                if s.pending.len() < MAX_TRACKED {
                    s.pending.insert(r.serial, d.to_owned());
                }
                true
            }
            Some(_) => false,
        },
        Kind::Return | Kind::Error => match (dest, r.reply_serial) {
            (Some(d), Some(serial)) => s.inbound.remove(&(d.to_owned(), serial)),
            _ => false,
        },
        Kind::Signal => match dest {
            None => true,
            Some(d) => s.me.as_deref() == Some(d) || s.peers.contains_key(d),
        },
    }
}

/// Whether `Notify` with arguments `body` is a notification of the app with desktop entry
/// `app_id`: its desktop entry or none (`desktop-entry` hint), its icon or none (`app_icon`,
/// which also takes a host file's path), and only hints of the spec that change neither
/// (no `image-path` or `sound-file` naming a host file, no server's own extensions that
/// rename the sender). The framework's own (`natives::notifications`) always is.
fn notify_allowed(app_id: &str, body: &[Value]) -> bool {
    let [
        _app_name,
        _replaces,
        Value::Str(icon),
        _summary,
        _body,
        _actions,
        hints,
        ..,
    ] = body
    else {
        return false;
    };
    if !icon.is_empty() && icon != app_id {
        return false;
    }
    let Value::Array(hints) = hints else {
        return false;
    };
    hints.iter().all(|entry| match entry {
        Value::Struct(kv) => match &kv[..] {
            [Value::Str(key), value] => match key.as_str() {
                "desktop-entry" => matches!(value.inner(), Value::Str(v) if v == app_id),
                "urgency" | "category" | "resident" | "transient" | "suppress-sound" | "value"
                | "image-data" | "image_data" | "icon_data" | "action-icons" | "sound-name" => true,
                _ => false,
            },
            _ => false,
        },
        _ => false,
    })
}

/// Whether a `Notify` (else `CloseNotification`) call with arguments `body` touches only the
/// client's own notifications: a new one (`replaces_id` 0) or one the server gave it.
/// Records a `Notify`'s serial, for the id its reply brings.
fn notification_call(s: &mut State, notify: bool, serial: u32, body: &[Value]) -> bool {
    let id = match (notify, body) {
        (true, [_, id, ..]) | (false, [id, ..]) => id,
        _ => return false,
    };
    let Value::Uint(id) = id else {
        return false;
    };
    if !(notify && *id == 0) && !s.notifications.contains(id) {
        return false;
    }
    if notify && s.notifies.len() < MAX_TRACKED {
        s.notifies.insert(serial);
    }
    true
}

/// Learns the id in the reply (`body`) to call `reply_serial`, when that was a `Notify`.
fn notification_reply(s: &mut State, reply_serial: u32, body: impl FnOnce() -> Vec<Value>) {
    if !s.notifies.remove(&reply_serial) {
        return;
    }
    if let [Value::Uint(id), ..] = body()[..]
        && !s.notifications.contains(&id)
    {
        if s.notifications.len() >= MAX_TRACKED {
            s.notifications.pop_front();
        }
        s.notifications.push_back(id);
    }
}

/// Whether a notification server's signal with arguments `body` (its first: the
/// notification's id) is about one of the client's notifications.
fn notification_signal(s: &State, body: &[Value]) -> bool {
    matches!(body, [Value::Uint(id), ..] if s.notifications.contains(id))
}

/// Whether every `mpris:artUrl` in message `raw` (a dict entry anywhere in its body) is one
/// `rules` allow (see the module docs). Messages that don't name one are never parsed.
fn art_allowed(rules: &Rules, raw: &[u8]) -> bool {
    const KEY: &[u8] = b"mpris:artUrl";
    let Some(dir) = &rules.art_dir else {
        return true;
    };
    if !raw.windows(KEY.len()).any(|w| w == KEY) {
        return true;
    }
    relay::body(raw).is_ok_and(|body| body.iter().all(|v| art_values_allowed(dir, v)))
}

fn art_values_allowed(dir: &Path, v: &Value) -> bool {
    match v {
        Value::Struct(kv) => match &kv[..] {
            [Value::Str(key), value] if key == "mpris:artUrl" => {
                matches!(value.inner(), Value::Str(url) if art_url_allowed(dir, url))
            }
            _ => kv.iter().all(|v| art_values_allowed(dir, v)),
        },
        Value::Array(items) => items.iter().all(|v| art_values_allowed(dir, v)),
        Value::Variant(inner) => art_values_allowed(dir, inner),
        _ => true,
    }
}

/// An `http(s)` URL, or a `file://` path right inside `dir` (no escapes, no `..`).
fn art_url_allowed(dir: &Path, url: &str) -> bool {
    if url.starts_with("https://") || url.starts_with("http://") {
        return true;
    }
    let Some(path) = url.strip_prefix("file://").map(Path::new) else {
        return false;
    };
    !url.contains('%')
        && path.parent() == Some(dir)
        && path
            .components()
            .all(|c| matches!(c, Component::RootDir | Component::Normal(_)))
}

/// The bus driver methods a client may call (see the module docs).
fn bus_call_allowed(rules: &Rules, r: &Routing, raw: &[u8]) -> bool {
    if r.interface.as_deref().is_some_and(|i| {
        matches!(
            i,
            "org.freedesktop.DBus.Monitoring"
                | "org.freedesktop.DBus.Debug.Stats"
                | "org.freedesktop.DBus.Verbose"
        )
    }) {
        return false;
    }
    let arg0 = || match relay::body(raw).ok()?.into_iter().next() {
        Some(Value::Str(s)) => Some(s),
        _ => None,
    };
    match r.member.as_deref().unwrap_or("") {
        "Hello"
        | "RemoveMatch"
        | "GetNameOwner"
        | "NameHasOwner"
        | "ListNames"
        | "ListActivatableNames"
        | "ListQueuedOwners"
        | "GetId"
        | "GetConnectionUnixUser"
        | "GetConnectionUnixProcessID"
        | "GetConnectionCredentials"
        | "Ping"
        | "GetMachineId"
        | "Introspect"
        | "Get"
        | "GetAll" => true,
        "AddMatch" => arg0().is_some_and(|rule| !rule.contains("eavesdrop")),
        "RequestName" | "ReleaseName" => arg0().is_some_and(|n| rules.may_own(&n)),
        "StartServiceByName" => arg0().is_some_and(|n| rules.may_talk(&n, None)),
        _ => false,
    }
}

/// Whether a message from the bus may reach the client; learns allowed peers.
fn incoming_allowed(s: &mut State, r: &Routing, raw: &[u8], talk: &[String]) -> bool {
    if s.me.is_none() {
        s.me = r.destination.clone();
    }
    let sender = r.sender.as_deref().unwrap_or("");
    match r.kind {
        Kind::Call => {
            if s.inbound.len() >= MAX_TRACKED {
                s.inbound.clear();
            }
            s.inbound.insert((sender.to_owned(), r.serial));
            true
        }
        Kind::Return | Kind::Error => {
            if let Some(serial) = r.reply_serial
                && r.kind == Kind::Return
            {
                notification_reply(s, serial, || relay::body(raw).unwrap_or_default());
            }
            if let Some(name) = r.reply_serial.and_then(|serial| s.pending.remove(&serial))
                && r.kind == Kind::Return
                && !sender.is_empty()
            {
                s.peers.insert(sender.to_owned(), name);
            }
            true
        }
        Kind::Signal if sender == BUS => {
            if r.member.as_deref() == Some("NameOwnerChanged")
                && let Ok(body) = relay::body(raw)
                && let [Value::Str(name), Value::Str(old), Value::Str(new)] = &body[..]
                && talk.iter().any(|t| t == name)
            {
                // A new server numbers its notifications anew: the old ids may be others'.
                if name == NOTIFICATIONS {
                    s.notifications.clear();
                }
                s.peers.remove(old);
                if !new.is_empty() {
                    s.peers.insert(new.clone(), name.clone());
                }
            }
            true
        }
        Kind::Signal => {
            (s.peers.contains_key(sender) || (r.destination.is_some() && r.destination == s.me))
                && (r.interface.as_deref() != Some(NOTIFICATIONS)
                    || notification_signal(s, &relay::body(raw).unwrap_or_default()))
        }
    }
}

/// A server GUID for the handshake (32 hex digits).
fn guid() -> String {
    let t = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    format!("{:032x}", t ^ ((std::process::id() as u128) << 64))
}

impl Rules {
    #[cfg(test)]
    fn names(&self) -> Vec<&str> {
        self.talk.iter().map(|(n, _)| n.as_str()).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn call(dest: &str, interface: &str, member: &str) -> Routing {
        Routing {
            kind: Kind::Call,
            serial: 5,
            reply_serial: None,
            destination: Some(dest.into()),
            sender: None,
            path: Some("/".into()),
            interface: Some(interface.into()),
            member: Some(member.into()),
        }
    }

    #[test]
    fn rules_follow_the_bus_and_location() {
        let session = Rules::new(Bus::Session, "a.b", false, Path::new("/r"));
        let mut s = State::default();
        let notify = call(
            "org.freedesktop.Notifications",
            "org.freedesktop.Notifications",
            "GetCapabilities",
        );
        assert!(outgoing_allowed(&mut s, &session, &notify, &[]));
        // The notification server's other interfaces (a desktop shell's own) are not.
        let script = call(
            "org.freedesktop.Notifications",
            "org.kde.PlasmaShell",
            "evaluateScript",
        );
        assert!(!outgoing_allowed(&mut s, &session, &script, &[]));
        assert_eq!(
            s.pending.get(&5).map(String::as_str),
            Some("org.freedesktop.Notifications")
        );
        let secret = call(
            "org.freedesktop.secrets",
            "org.freedesktop.Secret.Service",
            "OpenSession",
        );
        assert!(!outgoing_allowed(&mut s, &session, &secret, &[]));
        let screenshot = call(
            "org.freedesktop.portal.Desktop",
            "org.freedesktop.portal.Screenshot",
            "Screenshot",
        );
        assert!(!outgoing_allowed(&mut s, &session, &screenshot, &[]));
        let settings = call(
            "org.freedesktop.portal.Desktop",
            "org.freedesktop.portal.Settings",
            "ReadAll",
        );
        assert!(outgoing_allowed(&mut s, &session, &settings, &[]));
        assert!(
            Rules::new(Bus::System, "a.b", false, Path::new("/r"))
                .names()
                .is_empty()
        );
        assert_eq!(
            Rules::new(Bus::System, "a.b", true, Path::new("/r")).names(),
            ["org.freedesktop.GeoClue2"]
        );
        assert!(session.may_own("org.mpris.MediaPlayer2.droiduin_a.b"));
        assert!(!session.may_own("org.mpris.MediaPlayer2.spotify"));
    }

    #[test]
    fn unique_names_need_a_reply_first() {
        let rules = Rules::new(Bus::Session, "a.b", false, Path::new("/r"));
        let mut s = State::default();
        let to_peer = call(":1.9", "org.freedesktop.Notifications", "GetCapabilities");
        assert!(!outgoing_allowed(&mut s, &rules, &to_peer, &[]));
        let notify = call(
            "org.freedesktop.Notifications",
            "org.freedesktop.Notifications",
            "GetCapabilities",
        );
        assert!(outgoing_allowed(&mut s, &rules, &notify, &[]));
        let reply = Routing {
            kind: Kind::Return,
            serial: 40,
            reply_serial: Some(5),
            destination: Some(":1.2".into()),
            sender: Some(":1.9".into()),
            path: None,
            interface: None,
            member: None,
        };
        assert!(incoming_allowed(&mut s, &reply, &[], &[]));
        assert_eq!(s.me.as_deref(), Some(":1.2"));
        assert!(outgoing_allowed(&mut s, &rules, &to_peer, &[]));
        // Through the unique name, only what the name it replied for allows: the portal's
        // Settings never opens its Screenshot.
        let portal = call(
            "org.freedesktop.portal.Desktop",
            "org.freedesktop.portal.Settings",
            "ReadAll",
        );
        let mut portal = Routing {
            serial: 6,
            ..portal
        };
        assert!(outgoing_allowed(&mut s, &rules, &portal, &[]));
        let replied = Routing {
            kind: Kind::Return,
            serial: 42,
            reply_serial: Some(6),
            destination: Some(":1.2".into()),
            sender: Some(":1.30".into()),
            path: None,
            interface: None,
            member: None,
        };
        assert!(incoming_allowed(&mut s, &replied, &[], &[]));
        portal.destination = Some(":1.30".into());
        assert!(outgoing_allowed(&mut s, &rules, &portal, &[]));
        let shot = call(":1.30", "org.freedesktop.portal.Screenshot", "Screenshot");
        assert!(!outgoing_allowed(&mut s, &rules, &shot, &[]));
        let shell = call(":1.9", "org.kde.PlasmaShell", "evaluateScript");
        assert!(!outgoing_allowed(&mut s, &rules, &shell, &[]));
        let signal = |sender: &str| Routing {
            kind: Kind::Signal,
            serial: 41,
            reply_serial: None,
            destination: None,
            sender: Some(sender.into()),
            path: Some("/".into()),
            interface: Some("x.y".into()),
            member: Some("Z".into()),
        };
        assert!(incoming_allowed(&mut s, &signal(":1.9"), &[], &[]));
        assert!(!incoming_allowed(&mut s, &signal(":1.77"), &[], &[]));
    }

    /// Native code posting as another program: its desktop entry, a host file as its image.
    #[test]
    fn notifications_are_the_apps_own() {
        let notify = |icon: &str, hints: Vec<(&str, Value)>| {
            let s = |v: &str| Value::Str(v.into());
            let hints = hints
                .into_iter()
                .map(|(k, v)| Value::Struct(vec![s(k), Value::Variant(Box::new(v))]))
                .collect();
            vec![
                s("App"),
                Value::Uint(0),
                s(icon),
                s("Title"),
                s("Body"),
                Value::Array(Vec::new()),
                Value::Array(hints),
                Value::Int(-1),
            ]
        };
        let me = "droiduin-a.b";
        let own = vec![
            ("urgency", Value::Uint(1)),
            ("desktop-entry", Value::Str(me.into())),
        ];
        assert!(notify_allowed(me, &notify(me, own)));
        assert!(notify_allowed(me, &notify("", Vec::new())));
        let other = vec![("desktop-entry", Value::Str("org.mozilla.firefox".into()))];
        assert!(!notify_allowed(me, &notify(me, other)));
        assert!(!notify_allowed(
            me,
            &notify("/home/u/secret.png", Vec::new())
        ));
        let file = vec![("image-path", Value::Str("file:///home/u/a.png".into()))];
        assert!(!notify_allowed(me, &notify(me, file)));
        let renamed = vec![("x-kde-appname", Value::Str("Bank".into()))];
        assert!(!notify_allowed(me, &notify(me, renamed)));
        assert!(!notify_allowed(me, &[]));
    }

    /// Native code publishing a host file as its player's art (the shell would decode it).
    #[test]
    fn mpris_art_is_the_hosts_copy_or_on_the_web() {
        let dir = Path::new("/run/user/1000/droiduin/abc/mpris");
        let metadata = |url: &str| {
            let art = Value::Struct(vec![
                Value::Str("mpris:artUrl".into()),
                Value::Variant(Box::new(Value::Str(url.into()))),
            ]);
            // PropertiesChanged: (interface, {Metadata: <{...}>}, invalidated).
            let changed = Value::Struct(vec![
                Value::Str("Metadata".into()),
                Value::Variant(Box::new(Value::Array(vec![art]))),
            ]);
            vec![
                Value::Str("org.mpris.MediaPlayer2.Player".into()),
                Value::Array(vec![changed]),
                Value::Array(Vec::new()),
            ]
        };
        let ok = |url: &str| metadata(url).iter().all(|v| art_values_allowed(dir, v));
        assert!(ok("file:///run/user/1000/droiduin/abc/mpris/art-3.png"));
        assert!(ok("https://example.com/a.png") && ok("http://example.com/a.png"));
        assert!(!ok("file:///home/u/secret.png"));
        assert!(!ok("file:///run/user/1000/droiduin/abc/mpris/../host"));
        assert!(!ok("file:///run/user/1000/droiduin/abc/mpris/x/y.png"));
        assert!(!ok("file:///run/user/1000/droiduin/abc/mpris/%2e%2e/y"));
        assert!(!ok("/run/user/1000/droiduin/abc/mpris/art-3.png"));
        assert!(!ok("data:image/png;base64,AAAA"));
        // Not a string at all.
        let odd = Value::Struct(vec![Value::Str("mpris:artUrl".into()), Value::Uint(1)]);
        assert!(!art_values_allowed(dir, &odd));
        // Rules without an art dir (other buses) allow anything.
        assert!(art_allowed(&Rules::default(), b"mpris:artUrl"));
    }

    /// An app replacing, closing and hearing about another program's notification by id.
    #[test]
    fn notifications_are_touched_by_their_poster_only() {
        let mut s = State::default();
        let notify = |replaces| vec![Value::Str("App".into()), Value::Uint(replaces)];
        let close = |id| vec![Value::Uint(id)];
        assert!(!notification_call(&mut s, true, 7, &notify(12)));
        assert!(!notification_call(&mut s, false, 8, &close(12)));
        assert!(!notification_signal(&s, &close(12)));
        assert!(notification_call(&mut s, true, 9, &notify(0)));
        // The reply to another call brings no id.
        notification_reply(&mut s, 7, || close(12));
        assert!(s.notifications.is_empty());
        notification_reply(&mut s, 9, || close(30));
        assert!(notification_call(&mut s, true, 10, &notify(30)));
        assert!(notification_call(&mut s, false, 11, &close(30)));
        let invoked = vec![Value::Uint(30), Value::Str("default".into())];
        assert!(notification_signal(&s, &invoked));
        assert!(!notification_signal(&s, &[Value::Uint(31)]));
        assert!(!notification_signal(&s, &[]));
    }

    #[test]
    fn replies_only_to_received_calls() {
        let rules = Rules::default();
        let mut s = State::default();
        let reply = Routing {
            kind: Kind::Return,
            serial: 9,
            reply_serial: Some(3),
            destination: Some(":1.4".into()),
            sender: None,
            path: None,
            interface: None,
            member: None,
        };
        assert!(!outgoing_allowed(&mut s, &rules, &reply, &[]));
        let mut inbound = call(":1.2", "org.mpris.MediaPlayer2.Player", "Play");
        inbound.serial = 3;
        inbound.sender = Some(":1.4".into());
        assert!(incoming_allowed(&mut s, &inbound, &[], &[]));
        assert!(outgoing_allowed(&mut s, &rules, &reply, &[]));
        assert!(!outgoing_allowed(&mut s, &rules, &reply, &[]));
    }
}
