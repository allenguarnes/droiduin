//! Where account secrets (passwords and cached auth tokens) live: the desktop's keyring
//! through the freedesktop Secret Service D-Bus API (GNOME Keyring, KDE Wallet's ksecretd,
//! KeePassXC: any desktop), else a 0600 file beside the account store.
//!
//! One Secret Service item per account, in the default collection, with the attributes
//! `application=droiduin`, `droiduin-prefix=<prefix root>`, `account-type`, `account-name`
//! (so two prefixes never share items) and the account's secrets as its value (text, the
//! store's line format). Sessions use the `plain` algorithm: the bus is the user's own
//! session bus. A locked collection is unlocked once, which may show the keyring's own
//! password prompt (the broker waits up to [`PROMPT_TIMEOUT`] for it, once per run).
//!
//! The Secret Service is used when the session bus has one (D-Bus activation may start it).
//! `DROIDUIN_KEYRING=file` forces the file; `DROIDUIN_KEYRING_BUS=<address>` names another
//! bus (tests: a private bus with a fake service, never the user's). Secrets the file held
//! move into the Secret Service when one appears.
//!
//! Spec: <https://specifications.freedesktop.org/secret-service-spec/latest/>.

use std::{
    fs,
    io::{self, Write as _},
    os::unix::fs::OpenOptionsExt as _,
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use dbus_lite::{Arg, Connection, Value};

const SERVICE: &str = "org.freedesktop.secrets";
const SERVICE_PATH: &str = "/org/freedesktop/secrets";
const SERVICE_IFACE: &str = "org.freedesktop.Secret.Service";
const COLLECTION_IFACE: &str = "org.freedesktop.Secret.Collection";
const ITEM_IFACE: &str = "org.freedesktop.Secret.Item";
const PROMPT_IFACE: &str = "org.freedesktop.Secret.Prompt";
/// How long the broker waits for the user to answer an unlock prompt.
const PROMPT_TIMEOUT: Duration = Duration::from_secs(60);
const FILE_MAGIC: &str = "droiduin-account-secrets 1";

/// An account's key: its type and name.
pub(crate) type Key = (String, String);

/// The fallback file's name, beside the account store.
pub(crate) const FILE: &str = "accounts.secrets";

pub(crate) enum Keyring {
    Service(Box<Service>),
    /// The fallback file (0600).
    File(PathBuf),
    /// No prefix (tests of the broker alone): secrets stay in memory.
    Memory,
}

impl Keyring {
    /// The keyring for a store in `dir` (`None`: memory only), as the environment chooses.
    pub fn open(dir: Option<&Path>, prefix: &str) -> Keyring {
        let Some(dir) = dir else {
            return Keyring::Memory;
        };
        let file = dir.join(FILE);
        if std::env::var("DROIDUIN_KEYRING").is_ok_and(|k| k == "file") {
            return Keyring::File(file);
        }
        let bus = match std::env::var("DROIDUIN_KEYRING_BUS") {
            Ok(address) if !address.is_empty() => Connection::open(&address),
            _ => Connection::session(),
        };
        match bus.and_then(|bus| Service::open(bus, prefix, file.clone())) {
            Ok(service) => {
                if crate::verbose() {
                    eprintln!("I/droiduin-system: account secrets in the Secret Service");
                }
                Keyring::Service(Box::new(service))
            }
            Err(e) => {
                if crate::verbose() {
                    eprintln!("I/droiduin-system: no Secret Service ({e}): secrets in a file");
                }
                Keyring::File(file)
            }
        }
    }

    /// Every account's secrets.
    pub fn load(&mut self) -> Vec<(Key, String)> {
        match self {
            Keyring::Memory => Vec::new(),
            Keyring::File(path) => read_file(path),
            Keyring::Service(s) => {
                let mut all = s.load().unwrap_or_else(|e| {
                    eprintln!("W/droiduin-system: account secrets not read from the keyring: {e}");
                    Vec::new()
                });
                // Secrets a file held before the keyring was there move into it.
                let file = s.legacy_file.clone();
                let moved = read_file(&file);
                if !moved.is_empty() {
                    let mut ok = true;
                    for (key, value) in moved {
                        ok &= s.put(&key, &value).is_ok();
                        all.retain(|(k, _)| *k != key);
                        all.push((key, value));
                    }
                    if ok {
                        let _ = fs::remove_file(&file);
                    }
                }
                all
            }
        }
    }

    /// Stores `key`'s secrets (`value`, empty: none); `all` is every account's, for the file.
    pub fn put(&mut self, key: &Key, value: &str, all: &[(Key, String)]) {
        let r = match self {
            Keyring::Memory => Ok(()),
            Keyring::File(path) => write_file(path, all),
            Keyring::Service(s) if value.is_empty() => s.delete(key),
            Keyring::Service(s) => s.put(key, value),
        };
        if let Err(e) = r {
            eprintln!("W/droiduin-system: account secrets not stored: {e}");
        }
    }
}

/// The secrets file: per account an `account <type> <name>` line, then its value's lines.
fn read_file(path: &Path) -> Vec<(Key, String)> {
    let Ok(text) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let mut lines = text.lines();
    if lines.next() != Some(FILE_MAGIC) {
        return Vec::new();
    }
    let mut out: Vec<(Key, String)> = Vec::new();
    for line in lines {
        if let Some(rest) = line.strip_prefix("account\t") {
            let mut f = rest.split('\t').map(system::index::unescape);
            if let (Some(t), Some(n)) = (f.next(), f.next()) {
                out.push(((t, n), String::new()));
            }
        } else if let Some((_, value)) = out.last_mut() {
            value.push_str(line);
            value.push('\n');
        }
    }
    out
}

fn write_file(path: &Path, all: &[(Key, String)]) -> io::Result<()> {
    let mut text = String::from(FILE_MAGIC);
    text.push('\n');
    for ((t, n), value) in all.iter().filter(|(_, v)| !v.is_empty()) {
        text.push_str("account\t");
        system::index::escape(t, &mut text);
        text.push('\t');
        system::index::escape(n, &mut text);
        text.push('\n');
        text.push_str(value);
    }
    write_private(path, text.as_bytes())
}

/// Writes `bytes` to `path` through a 0600 temporary file and a rename.
pub(crate) fn write_private(path: &Path, bytes: &[u8]) -> io::Result<()> {
    let tmp = path.with_extension("tmp");
    let mut f = fs::OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(true)
        .mode(0o600)
        .open(&tmp)?;
    f.write_all(bytes)?;
    f.sync_data()?;
    fs::rename(tmp, path)
}

/// A Secret Service session.
pub(crate) struct Service {
    bus: Connection,
    session: String,
    collection: String,
    prefix: String,
    /// The fallback file of this store, whose secrets move into the keyring.
    legacy_file: PathBuf,
    /// Whether the collection was unlocked (or found unlocked) this run.
    unlocked: bool,
}

impl Service {
    fn open(mut bus: Connection, prefix: &str, legacy_file: PathBuf) -> io::Result<Service> {
        let reply = bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "OpenSession",
            &[Arg::Str("plain"), Arg::Variant(Box::new(Arg::Str("")))],
        )?;
        let session = path_at(&reply, 1).ok_or_else(|| bad("OpenSession"))?;
        let reply = bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "ReadAlias",
            &[Arg::Str("default")],
        )?;
        let collection = path_at(&reply, 0)
            .filter(|p| p != "/")
            .unwrap_or_else(|| "/org/freedesktop/secrets/aliases/default".to_owned());
        Ok(Service {
            bus,
            session,
            collection,
            prefix: prefix.to_owned(),
            legacy_file,
            unlocked: false,
        })
    }

    fn attributes<'a>(prefix: &'a str, key: Option<&'a Key>) -> Arg<'a> {
        let mut entries = vec![
            entry("application", "droiduin"),
            entry("droiduin-prefix", prefix),
        ];
        if let Some((t, n)) = key {
            entries.push(entry("account-type", t));
            entries.push(entry("account-name", n));
        }
        Arg::Array("{ss}", entries)
    }

    fn load(&mut self) -> io::Result<Vec<(Key, String)>> {
        let prefix = self.prefix.clone();
        let attributes = Service::attributes(&prefix, None);
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "SearchItems",
            &[attributes],
        )?;
        let mut items = paths(reply.first());
        let locked = paths(reply.get(1));
        if !locked.is_empty() {
            self.unlock(&locked)?;
            items.extend(locked);
        }
        if items.is_empty() {
            return Ok(Vec::new());
        }
        let refs: Vec<Arg> = items.iter().map(|p| Arg::ObjectPath(p)).collect();
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "GetSecrets",
            &[Arg::Array("o", refs), Arg::ObjectPath(&self.session)],
        )?;
        let mut out = Vec::new();
        let Some(Value::Array(entries)) = reply.first() else {
            return Ok(out);
        };
        for e in entries {
            let Value::Struct(kv) = e else { continue };
            let (Some(Value::Str(item)), Some(Value::Struct(secret))) = (kv.first(), kv.get(1))
            else {
                continue;
            };
            let Some(value) = secret.get(2).and_then(bytes) else {
                continue;
            };
            let Some(key) = self.item_key(item)? else {
                continue;
            };
            out.push((key, String::from_utf8_lossy(&value).into_owned()));
        }
        Ok(out)
    }

    /// An item's account (from its attributes), if it is one of this prefix's.
    fn item_key(&mut self, item: &str) -> io::Result<Option<Key>> {
        let reply = self.bus.call(
            SERVICE,
            item,
            dbus_lite::PROPERTIES,
            "Get",
            &[Arg::Str(ITEM_IFACE), Arg::Str("Attributes")],
        )?;
        let Some(Value::Array(attrs)) = reply.first().map(Value::inner) else {
            return Ok(None);
        };
        let get = |name: &str| {
            attrs.iter().find_map(|a| match a {
                Value::Struct(kv) => match (kv.first(), kv.get(1)) {
                    (Some(Value::Str(k)), Some(Value::Str(v))) if k == name => Some(v.clone()),
                    _ => None,
                },
                _ => None,
            })
        };
        if get("droiduin-prefix").as_deref() != Some(self.prefix.as_str()) {
            return Ok(None);
        }
        Ok(get("account-type").zip(get("account-name")))
    }

    fn put(&mut self, key: &Key, value: &str) -> io::Result<()> {
        if !self.unlocked {
            let collection = self.collection.clone();
            self.unlock(&[collection])?;
        }
        let label = format!("Droiduin account {} ({})", key.1, key.0);
        let prefix = self.prefix.clone();
        let attributes = Service::attributes(&prefix, Some(key));
        let properties = Arg::Dict(vec![
            ("org.freedesktop.Secret.Item.Label", Arg::Str(&label)),
            ("org.freedesktop.Secret.Item.Attributes", attributes),
        ]);
        let secret = Arg::Struct(vec![
            Arg::ObjectPath(&self.session),
            Arg::Bytes(&[]),
            Arg::Bytes(value.as_bytes()),
            Arg::Str("text/plain"),
        ]);
        let collection = self.collection.clone();
        let reply = self.bus.call(
            SERVICE,
            &collection,
            COLLECTION_IFACE,
            "CreateItem",
            &[properties, secret, Arg::Bool(true)],
        )?;
        if let Some(prompt) = path_at(&reply, 1).filter(|p| p != "/") {
            self.prompt(&prompt)?;
        }
        Ok(())
    }

    fn delete(&mut self, key: &Key) -> io::Result<()> {
        let prefix = self.prefix.clone();
        let attributes = Service::attributes(&prefix, Some(key));
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "SearchItems",
            &[attributes],
        )?;
        let mut items = paths(reply.first());
        items.extend(paths(reply.get(1)));
        for item in items {
            let reply = self.bus.call(SERVICE, &item, ITEM_IFACE, "Delete", &[])?;
            if let Some(prompt) = path_at(&reply, 0).filter(|p| p != "/") {
                self.prompt(&prompt)?;
            }
        }
        Ok(())
    }

    fn unlock(&mut self, objects: &[String]) -> io::Result<()> {
        let refs: Vec<Arg> = objects.iter().map(|p| Arg::ObjectPath(p)).collect();
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "Unlock",
            &[Arg::Array("o", refs)],
        )?;
        if let Some(prompt) = path_at(&reply, 1).filter(|p| p != "/") {
            self.prompt(&prompt)?;
        }
        self.unlocked = true;
        Ok(())
    }

    /// Shows the keyring's prompt and waits for the user's answer.
    fn prompt(&mut self, prompt: &str) -> io::Result<()> {
        eprintln!("I/droiduin-system: waiting for the keyring to be unlocked");
        self.bus.add_match(&format!(
            "type='signal',interface='{PROMPT_IFACE}',member='Completed',path='{prompt}'"
        ))?;
        self.bus
            .call(SERVICE, prompt, PROMPT_IFACE, "Prompt", &[Arg::Str("")])?;
        let deadline = Instant::now() + PROMPT_TIMEOUT;
        while Instant::now() < deadline {
            {
                let fd = self.bus.fd();
                let mut pfd = [rustix::event::PollFd::new(
                    &fd,
                    rustix::event::PollFlags::IN,
                )];
                let ts = rustix::event::Timespec {
                    tv_sec: 1,
                    tv_nsec: 0,
                };
                let _ = rustix::event::poll(&mut pfd, Some(&ts));
            }
            for s in self.bus.drain_signals()? {
                if s.member == "Completed" && s.path.as_deref() == Some(prompt) {
                    return match s.body.first() {
                        Some(Value::Bool(true)) => {
                            Err(io::Error::other("the prompt was dismissed"))
                        }
                        _ => Ok(()),
                    };
                }
            }
        }
        Err(io::ErrorKind::TimedOut.into())
    }
}

fn entry<'a>(k: &'a str, v: &'a str) -> Arg<'a> {
    Arg::Entry(Box::new((Arg::Str(k), Arg::Str(v))))
}

fn bad(what: &str) -> io::Error {
    io::Error::new(
        io::ErrorKind::InvalidData,
        format!("{what}: unexpected reply"),
    )
}

/// The object path at `i` of a reply.
fn path_at(reply: &[Value], i: usize) -> Option<String> {
    match reply.get(i).map(Value::inner) {
        Some(Value::Str(s)) => Some(s.clone()),
        _ => None,
    }
}

/// An `ao` value's paths.
fn paths(v: Option<&Value>) -> Vec<String> {
    match v {
        Some(Value::Array(items)) => items
            .iter()
            .filter_map(|i| match i {
                Value::Str(s) => Some(s.clone()),
                _ => None,
            })
            .collect(),
        _ => Vec::new(),
    }
}

/// An `ay` value's bytes.
fn bytes(v: &Value) -> Option<Vec<u8>> {
    match v {
        Value::Array(items) => items
            .iter()
            .map(|b| match b {
                Value::Uint(b) => u8::try_from(*b).ok(),
                _ => None,
            })
            .collect(),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::{AtomicBool, Ordering};

    use super::*;

    #[test]
    fn file_round_trips() {
        let dir = std::env::temp_dir().join(format!("droiduin-keyring-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("accounts.secrets");
        let all = vec![
            (
                ("t".to_owned(), "a\tb".to_owned()),
                "password\tp\n".to_owned(),
            ),
            (("t".to_owned(), "empty".to_owned()), String::new()),
            (("u".to_owned(), "c".to_owned()), "token\tx\ty\n".to_owned()),
        ];
        write_file(&path, &all).unwrap();
        use std::os::unix::fs::PermissionsExt as _;
        assert_eq!(
            fs::metadata(&path).unwrap().permissions().mode() & 0o777,
            0o600
        );
        let read = read_file(&path);
        assert_eq!(read, vec![all[0].clone(), all[2].clone()]);
        fs::remove_dir_all(&dir).unwrap();
    }

    /// One item of the fake Secret Service: path, attributes, secret.
    type Item = (String, Vec<(String, String)>, Vec<u8>);

    fn str_pairs(v: &Value) -> Vec<(String, String)> {
        match v.inner() {
            Value::Array(entries) => entries
                .iter()
                .filter_map(|e| match e {
                    Value::Struct(kv) => match (kv.first(), kv.get(1).map(Value::inner)) {
                        (Some(Value::Str(k)), Some(Value::Str(v))) => Some((k.clone(), v.clone())),
                        _ => None,
                    },
                    _ => None,
                })
                .collect(),
            _ => Vec::new(),
        }
    }

    /// A minimal Secret Service on `address`: sessions, the default alias, items by
    /// attributes, secrets, deletion. Serves until `stop`.
    fn fake_service(address: &str, ready: std::sync::mpsc::Sender<()>, stop: &AtomicBool) {
        let mut bus = Connection::open(address).unwrap();
        bus.request_name(SERVICE).unwrap();
        ready.send(()).unwrap();
        let mut items: Vec<Item> = Vec::new();
        let mut next = 0;
        while !stop.load(Ordering::Relaxed) {
            let Ok(call) = bus.next_call() else { continue };
            let path = call.path.clone().unwrap_or_default();
            let b = &call.body;
            match call.member.as_str() {
                "OpenSession" => bus
                    .reply(
                        &call,
                        &[
                            Arg::Variant(Box::new(Arg::Str(""))),
                            Arg::ObjectPath("/s/1"),
                        ],
                    )
                    .unwrap(),
                "ReadAlias" => bus.reply(&call, &[Arg::ObjectPath("/c/default")]).unwrap(),
                "SearchItems" => {
                    let want = str_pairs(&b[0]);
                    let found: Vec<String> = items
                        .iter()
                        .filter(|(_, attrs, _)| want.iter().all(|w| attrs.contains(w)))
                        .map(|(p, ..)| p.clone())
                        .collect();
                    let refs = found.iter().map(|p| Arg::ObjectPath(p)).collect();
                    bus.reply(&call, &[Arg::Array("o", refs), Arg::Array("o", Vec::new())])
                        .unwrap();
                }
                "Unlock" => bus
                    .reply(&call, &[Arg::Array("o", Vec::new()), Arg::ObjectPath("/")])
                    .unwrap(),
                "CreateItem" => {
                    let attrs = match &b[0] {
                        Value::Array(props) => props
                            .iter()
                            .find_map(|p| match p {
                                Value::Struct(kv)
                                    if kv.first()
                                        == Some(&Value::Str(
                                            "org.freedesktop.Secret.Item.Attributes".into(),
                                        )) =>
                                {
                                    Some(str_pairs(&kv[1]))
                                }
                                _ => None,
                            })
                            .unwrap_or_default(),
                        _ => Vec::new(),
                    };
                    let secret = match &b[1] {
                        Value::Struct(f) => bytes(&f[2]).unwrap(),
                        _ => Vec::new(),
                    };
                    let at = items.iter().position(|(_, a, _)| *a == attrs);
                    let item = match at {
                        Some(i) => {
                            items[i].2 = secret;
                            items[i].0.clone()
                        }
                        None => {
                            next += 1;
                            let p = format!("/c/default/{next}");
                            items.push((p.clone(), attrs, secret));
                            p
                        }
                    };
                    bus.reply(&call, &[Arg::ObjectPath(&item), Arg::ObjectPath("/")])
                        .unwrap();
                }
                "GetSecrets" => {
                    let wanted = paths(b.first());
                    let found: Vec<&Item> =
                        items.iter().filter(|(p, ..)| wanted.contains(p)).collect();
                    let entries = found
                        .iter()
                        .map(|(p, _, secret)| {
                            Arg::Entry(Box::new((
                                Arg::ObjectPath(p),
                                Arg::Struct(vec![
                                    Arg::ObjectPath("/s/1"),
                                    Arg::Bytes(&[]),
                                    Arg::Bytes(secret),
                                    Arg::Str("text/plain"),
                                ]),
                            )))
                        })
                        .collect();
                    bus.reply(&call, &[Arg::Array("{o(oayays)}", entries)])
                        .unwrap();
                }
                "Get" => {
                    let attrs = items
                        .iter()
                        .find(|(p, ..)| *p == path)
                        .map(|(_, a, _)| a.clone())
                        .unwrap_or_default();
                    let entries = attrs
                        .iter()
                        .map(|(k, v)| Arg::Entry(Box::new((Arg::Str(k), Arg::Str(v)))))
                        .collect();
                    bus.reply(
                        &call,
                        &[Arg::Variant(Box::new(Arg::Array("{ss}", entries)))],
                    )
                    .unwrap();
                }
                "Delete" => {
                    items.retain(|(p, ..)| *p != path);
                    bus.reply(&call, &[Arg::ObjectPath("/")]).unwrap();
                }
                other => bus
                    .reply_error(&call, "org.freedesktop.DBus.Error.UnknownMethod", other)
                    .unwrap(),
            }
        }
    }

    #[test]
    fn secret_service_round_trips() {
        let dir = std::env::temp_dir().join(format!("droiduin-ss-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        // A private bus with no service directories: nothing is ever auto-started on it.
        let conf = dir.join("bus.conf");
        fs::write(
            &conf,
            format!(
                "<busconfig><type>session</type><listen>unix:dir={}</listen>\
                 <auth>EXTERNAL</auth><policy context=\"default\">\
                 <allow send_destination=\"*\" eavesdrop=\"true\"/><allow eavesdrop=\"true\"/>\
                 <allow own=\"*\"/></policy></busconfig>",
                dir.display()
            ),
        )
        .unwrap();
        /// Kills the bus when the test ends, failed or not.
        struct Daemon(std::process::Child);
        impl Drop for Daemon {
            fn drop(&mut self) {
                let _ = self.0.kill();
                let _ = self.0.wait();
            }
        }
        let Ok(child) = std::process::Command::new("dbus-daemon")
            .arg(format!("--config-file={}", conf.display()))
            .args(["--nofork", "--print-address=1"])
            .stdout(std::process::Stdio::piped())
            .spawn()
        else {
            eprintln!("skip: no dbus-daemon");
            return;
        };
        let mut daemon = Daemon(child);
        let mut address = String::new();
        std::io::BufRead::read_line(
            &mut std::io::BufReader::new(daemon.0.stdout.take().unwrap()),
            &mut address,
        )
        .unwrap();
        let address = address.trim().to_owned();
        let stop = std::sync::Arc::new(AtomicBool::new(false));
        let (ready, started) = std::sync::mpsc::channel();
        let server = {
            let (address, stop) = (address.clone(), stop.clone());
            std::thread::spawn(move || fake_service(&address, ready, &stop))
        };
        started.recv().unwrap();
        let key = |t: &str, n: &str| (t.to_owned(), n.to_owned());
        let open = |prefix| {
            Service::open(Connection::open(&address).unwrap(), prefix, dir.join("x")).unwrap()
        };
        let mut s = open("/prefix");
        s.put(&key("t", "a"), "password\tp\n").unwrap();
        s.put(&key("t", "b"), "token\tx\ty\n").unwrap();
        s.put(&key("t", "a"), "password\tq\n").unwrap();
        // Another prefix's items stay its own.
        open("/other").put(&key("t", "c"), "password\tz\n").unwrap();
        let mut all = s.load().unwrap();
        all.sort();
        assert_eq!(
            all,
            [
                (key("t", "a"), "password\tq\n".to_owned()),
                (key("t", "b"), "token\tx\ty\n".to_owned())
            ]
        );
        s.delete(&key("t", "a")).unwrap();
        assert_eq!(
            s.load().unwrap(),
            [(key("t", "b"), "token\tx\ty\n".to_owned())]
        );
        stop.store(true, Ordering::Relaxed);
        drop(daemon);
        drop(server);
        fs::remove_dir_all(&dir).unwrap();
    }
}
