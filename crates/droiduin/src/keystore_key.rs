//! The key that seals an app's Android Keystore file at rest (`droiduin.security.Keystore`,
//! its `DKS2` format): 32 random bytes per app and prefix, kept in the desktop's keyring
//! through the freedesktop Secret Service D-Bus API, where account secrets live too
//! (`system`'s broker).
//!
//! The sandbox has no way to the Secret Service, so `run` asks for the key on the host, before
//! it enters the sandbox ([`fetch`]). The app's processes fork from there and inherit it in
//! memory only: never in the environment, a file or a VM option. The framework reads it
//! through `droiduin.security.Keystore$HostKey` ([`get`]). An isolated process, which has no
//! Keystore, drops its copy first ([`settle`]). It protects the file against whoever reads it
//! outside the running app (a backup, another user of the disk), not against the app itself.
//!
//! One item per app in the default collection, with the attributes
//! `application=droiduin-keystore` (the broker looks for its own with `droiduin`),
//! `droiduin-prefix=<prefix root>` and `package`, and the key in hexadecimal as its value.
//!
//! No key (the Keystore file then stays as it is: plaintext, or sealed and unreadable):
//! - without a Secret Service, with `DROIDUIN_KEYRING=file`, or under `DROIDUIN_HOST=none`
//!   (tests) unless `DROIDUIN_KEYRING_BUS=<address>` names the bus to use;
//! - while the keyring is locked and the app's Keystore is not sealed yet: only an app that
//!   needs its key back is worth a password prompt when it starts;
//! - when the Keystore is sealed but the keyring has no key for it: a new one could not open
//!   the file, and would take the place of the right one should that keyring come back.
//!
//! Spec: <https://specifications.freedesktop.org/secret-service-spec/latest/>.

use std::{
    env, fs,
    io::{self, Read as _},
    os::unix::fs::OpenOptionsExt as _,
    path::Path,
    sync::Mutex,
    time::{Duration, Instant},
};

use dbus_lite::{Arg, Connection, Value};
use prefix::Prefix;

const SERVICE: &str = "org.freedesktop.secrets";
const SERVICE_PATH: &str = "/org/freedesktop/secrets";
const SERVICE_IFACE: &str = "org.freedesktop.Secret.Service";
const COLLECTION_IFACE: &str = "org.freedesktop.Secret.Collection";
const ITEM_IFACE: &str = "org.freedesktop.Secret.Item";
const PROMPT_IFACE: &str = "org.freedesktop.Secret.Prompt";
/// How long a start waits for the user to unlock the keyring.
const PROMPT_TIMEOUT: Duration = Duration::from_secs(60);

/// The Keystore's file in the app's data dir, and how a sealed one starts
/// (`droiduin.security.Keystore`).
const FILE: &str = ".droiduin_keystore";
const SEALED_MAGIC: &[u8; 4] = b"DKS2";

pub(crate) type Key = [u8; 32];

static KEY: Mutex<Option<Key>> = Mutex::new(None);

/// Gets `package`'s key from the keyring (made on first use) for the processes this one
/// starts. On the host, before the sandbox.
pub(crate) fn fetch(prefix: &Prefix, package: &str) {
    let sealed = is_sealed(&prefix.data_dir(package).join(FILE));
    let key = Keyring::open(prefix, package).and_then(|mut k| k.key(sealed));
    match key {
        Ok(key) => *KEY.lock().unwrap() = Some(key),
        Err(e) if sealed => eprintln!(
            "W/droiduin: {package}'s Android Keystore is sealed and its key is not available: {e}"
        ),
        Err(e) if crate::run::verbose() => {
            eprintln!("I/droiduin: {package}'s Android Keystore is not sealed: {e}");
        }
        Err(_) => {}
    }
}

/// In an app process, before any of the app's code: an isolated process gives up the key.
pub(crate) fn settle() {
    if crate::supervisor::isolated().is_none() {
        return;
    }
    let mut key = KEY.lock().unwrap();
    if let Some(bytes) = key.as_mut() {
        bytes.fill(0);
        // Keeps the zeros from being optimized away as a write nobody reads.
        std::hint::black_box(bytes);
    }
    *key = None;
}

/// The key [`fetch`] got, if any.
pub(crate) fn get() -> Option<Key> {
    *KEY.lock().unwrap()
}

/// Deletes `package`'s key, once its Keystore file is gone. Best effort, and never a prompt: a
/// key left behind (no keyring now, or a locked one) opens nothing, and serves the app again
/// if it comes back.
pub(crate) fn forget(prefix: &Prefix, package: &str) {
    if disabled() {
        return;
    }
    if let Err(e) = Keyring::open(prefix, package).and_then(|mut k| k.delete())
        && crate::run::verbose()
    {
        eprintln!("I/droiduin: {package}'s Keystore key not deleted from the keyring: {e}");
    }
}

/// Whether the Keystore file at `path` is a sealed one. The app writes that directory: no
/// symlink is followed and no FIFO waited for.
fn is_sealed(path: &Path) -> bool {
    let mut magic = [0; 4];
    fs::OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK)
        .open(path)
        .and_then(|mut f| f.read_exact(&mut magic))
        .is_ok_and(|()| magic == *SEALED_MAGIC)
}

/// A Secret Service session, for one app's item.
struct Keyring {
    bus: Connection,
    session: String,
    prefix: String,
    package: String,
}

impl Keyring {
    fn open(prefix: &Prefix, package: &str) -> io::Result<Keyring> {
        // One name for the prefix, however the caller reached it.
        let root = prefix.root.canonicalize()?;
        Keyring::on(bus()?, &root.display().to_string(), package)
    }

    fn on(mut bus: Connection, prefix: &str, package: &str) -> io::Result<Keyring> {
        let args = [Arg::Str("plain"), Arg::Variant(Box::new(Arg::Str("")))];
        let reply = bus.call(SERVICE, SERVICE_PATH, SERVICE_IFACE, "OpenSession", &args)?;
        Ok(Keyring {
            session: path_at(&reply, 1)?,
            bus,
            prefix: prefix.to_owned(),
            package: package.to_owned(),
        })
    }

    /// The app's key. `sealed`: its Keystore needs the key it was sealed with, which is worth
    /// an unlock prompt; otherwise a missing key is made.
    fn key(&mut self, sealed: bool) -> io::Result<Key> {
        let (unlocked, locked) = self.search()?;
        let item = match (unlocked.into_iter().next(), locked.into_iter().next()) {
            (Some(item), _) => item,
            (None, Some(item)) if sealed => {
                self.unlock(&item)?;
                item
            }
            (None, Some(_)) => return Err(io::Error::other("the keyring is locked")),
            (None, None) if sealed => {
                return Err(io::Error::other("the keyring has no key for it"));
            }
            (None, None) => return self.create(),
        };
        let reply = self.bus.call(
            SERVICE,
            &item,
            ITEM_IFACE,
            "GetSecret",
            &[Arg::ObjectPath(&self.session)],
        )?;
        let secret = match reply.first().map(Value::inner) {
            Some(Value::Struct(fields)) => fields.get(2).and_then(bytes),
            _ => None,
        };
        secret
            .and_then(|s| from_hex(&s))
            .ok_or_else(|| bad("GetSecret"))
    }

    fn delete(&mut self) -> io::Result<()> {
        let (unlocked, locked) = self.search()?;
        for item in unlocked {
            self.bus.call(SERVICE, &item, ITEM_IFACE, "Delete", &[])?;
        }
        match locked.is_empty() {
            true => Ok(()),
            false => Err(io::Error::other("the keyring is locked")),
        }
    }

    /// The app's items: the unlocked and the locked ones.
    fn search(&mut self) -> io::Result<(Vec<String>, Vec<String>)> {
        let attributes = attributes(&self.prefix, &self.package);
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "SearchItems",
            &[attributes],
        )?;
        Ok((paths(reply.first()), paths(reply.get(1))))
    }

    /// Makes a key and stores it, unless that takes a prompt.
    fn create(&mut self) -> io::Result<Key> {
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "ReadAlias",
            &[Arg::Str("default")],
        )?;
        let collection = path_at(&reply, 0)?;
        if collection == "/" {
            return Err(io::Error::other("no default keyring"));
        }
        let locked = self.bus.call(
            SERVICE,
            &collection,
            dbus_lite::PROPERTIES,
            "Get",
            &[Arg::Str(COLLECTION_IFACE), Arg::Str("Locked")],
        )?;
        if locked.first().map(Value::inner) != Some(&Value::Bool(false)) {
            return Err(io::Error::other("the keyring is locked"));
        }
        let key = random()?;
        let label = format!("Droiduin Android Keystore key ({})", self.package);
        let properties = Arg::Dict(vec![
            ("org.freedesktop.Secret.Item.Label", Arg::Str(&label)),
            (
                "org.freedesktop.Secret.Item.Attributes",
                attributes(&self.prefix, &self.package),
            ),
        ]);
        let hex = to_hex(&key);
        let secret = Arg::Struct(vec![
            Arg::ObjectPath(&self.session),
            Arg::Bytes(&[]),
            Arg::Bytes(hex.as_bytes()),
            Arg::Str("text/plain"),
        ]);
        let reply = self.bus.call(
            SERVICE,
            &collection,
            COLLECTION_IFACE,
            "CreateItem",
            &[properties, secret, Arg::Bool(true)],
        )?;
        match path_at(&reply, 0)?.as_str() {
            // A prompt would have to be answered first: nothing is stored.
            "/" => Err(io::Error::other("the keyring asks before storing a key")),
            _ => Ok(key),
        }
    }

    /// Unlocks `item`, showing the keyring's prompt and waiting for the user's answer.
    fn unlock(&mut self, item: &str) -> io::Result<()> {
        let reply = self.bus.call(
            SERVICE,
            SERVICE_PATH,
            SERVICE_IFACE,
            "Unlock",
            &[Arg::Array("o", vec![Arg::ObjectPath(item)])],
        )?;
        let prompt = path_at(&reply, 1)?;
        if prompt == "/" {
            return Ok(());
        }
        eprintln!(
            "I/droiduin: waiting for the keyring to be unlocked, for {}'s Android Keystore",
            self.package
        );
        self.bus.add_match(&format!(
            "type='signal',interface='{PROMPT_IFACE}',member='Completed',path='{prompt}'"
        ))?;
        self.bus
            .call(SERVICE, &prompt, PROMPT_IFACE, "Prompt", &[Arg::Str("")])?;
        let deadline = Instant::now() + PROMPT_TIMEOUT;
        while Instant::now() < deadline {
            for s in self.bus.drain_signals()? {
                if s.member == "Completed" && s.path.as_deref() == Some(&prompt) {
                    return match s.body.first() {
                        Some(Value::Bool(false)) => Ok(()),
                        _ => Err(io::Error::other("the keyring's prompt was dismissed")),
                    };
                }
            }
            let fd = self.bus.fd();
            let mut poll = [rustix::event::PollFd::new(
                &fd,
                rustix::event::PollFlags::IN,
            )];
            let second = rustix::event::Timespec {
                tv_sec: 1,
                tv_nsec: 0,
            };
            let _ = rustix::event::poll(&mut poll, Some(&second));
        }
        Err(io::ErrorKind::TimedOut.into())
    }
}

/// Whether the keyring is turned off by environment (`DROIDUIN_KEYRING=file`, or
/// `DROIDUIN_HOST=none` with no `DROIDUIN_KEYRING_BUS`).
fn disabled() -> bool {
    if env::var_os("DROIDUIN_KEYRING").is_some_and(|k| k == "file") {
        return true;
    }
    env::var("DROIDUIN_KEYRING_BUS")
        .ok()
        .is_none_or(|a| a.is_empty())
        && env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none")
}

/// The bus to look for a Secret Service on (see the module's documentation).
fn bus() -> io::Result<Connection> {
    if env::var_os("DROIDUIN_KEYRING").is_some_and(|k| k == "file") {
        return Err(io::Error::other("DROIDUIN_KEYRING=file"));
    }
    match env::var("DROIDUIN_KEYRING_BUS") {
        Ok(address) if !address.is_empty() => Connection::open(&address),
        _ if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") => Err(io::Error::other(
            "DROIDUIN_HOST=none and no DROIDUIN_KEYRING_BUS",
        )),
        _ => Connection::session(),
    }
}

fn attributes<'a>(prefix: &'a str, package: &'a str) -> Arg<'a> {
    let entry = |k, v| Arg::Entry(Box::new((Arg::Str(k), Arg::Str(v))));
    Arg::Array(
        "{ss}",
        vec![
            entry("application", "droiduin-keystore"),
            entry("droiduin-prefix", prefix),
            entry("package", package),
        ],
    )
}

fn random() -> io::Result<Key> {
    let mut key = [0; 32];
    // SAFETY: getrandom(2) into a buffer of that length; up to 256 bytes come whole.
    let n = unsafe { libc::getrandom(key.as_mut_ptr().cast(), key.len(), 0) };
    match n == key.len() as isize {
        true => Ok(key),
        false => Err(io::Error::last_os_error()),
    }
}

fn to_hex(key: &Key) -> String {
    key.iter().map(|b| format!("{b:02x}")).collect()
}

fn from_hex(text: &[u8]) -> Option<Key> {
    if text.len() != 64 {
        return None;
    }
    let digit = |b: u8| char::from(b).to_digit(16).map(|d| d as u8);
    let mut key = [0; 32];
    for (byte, pair) in key.iter_mut().zip(text.as_chunks::<2>().0) {
        *byte = digit(pair[0])? << 4 | digit(pair[1])?;
    }
    Some(key)
}

fn bad(what: &str) -> io::Error {
    io::Error::new(
        io::ErrorKind::InvalidData,
        format!("{what}: unexpected reply"),
    )
}

/// The object path at `i` of a reply.
fn path_at(reply: &[Value], i: usize) -> io::Result<String> {
    match reply.get(i).map(Value::inner) {
        Some(Value::Str(s)) => Ok(s.clone()),
        _ => Err(bad("the Secret Service")),
    }
}

/// An `ao` value's paths.
fn paths(v: Option<&Value>) -> Vec<String> {
    let Some(Value::Array(items)) = v else {
        return Vec::new();
    };
    let path = |i: &Value| match i {
        Value::Str(s) => Some(s.clone()),
        _ => None,
    };
    items.iter().filter_map(path).collect()
}

/// An `ay` value's bytes.
fn bytes(v: &Value) -> Option<Vec<u8>> {
    let Value::Array(items) = v else {
        return None;
    };
    let byte = |b: &Value| match b {
        Value::Uint(b) => u8::try_from(*b).ok(),
        _ => None,
    };
    items.iter().map(byte).collect()
}

#[cfg(test)]
mod tests {
    use std::{io::BufRead as _, path::PathBuf, process, sync::mpsc, thread};

    use super::*;

    #[test]
    fn hex_round_trips() {
        let key = random().unwrap();
        assert_eq!(from_hex(to_hex(&key).as_bytes()), Some(key));
        assert_eq!(from_hex(&[b'g'; 64]), None);
        assert_eq!(from_hex(b"00"), None);
    }

    #[test]
    fn sealed_files_are_told_by_their_magic() {
        let dir = test_dir("sealed");
        let file = dir.join(FILE);
        assert!(!is_sealed(&file));
        for (content, sealed) in [("DKS1....", false), ("DKS", false), ("DKS2....", true)] {
            fs::write(&file, content).unwrap();
            assert_eq!(is_sealed(&file), sealed, "{content}");
        }
        std::os::unix::fs::symlink(&file, dir.join("link")).unwrap();
        assert!(!is_sealed(&dir.join("link")));
        fs::remove_dir_all(&dir).unwrap();
    }

    fn test_dir(name: &str) -> PathBuf {
        let dir = env::temp_dir().join(format!("droiduin-keystore-{name}-{}", process::id()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    /// A private bus (no service directories: nothing is auto-started on it); ends with the test.
    struct Bus {
        daemon: process::Child,
        address: String,
        dir: PathBuf,
    }

    impl Bus {
        fn start() -> Option<Bus> {
            let dir = test_dir("bus");
            let conf = dir.join("bus.conf");
            let listen = dir.display();
            let text = format!(
                "<busconfig><type>session</type><listen>unix:dir={listen}</listen>\
                 <auth>EXTERNAL</auth><policy context=\"default\">\
                 <allow send_destination=\"*\" eavesdrop=\"true\"/><allow eavesdrop=\"true\"/>\
                 <allow own=\"*\"/></policy></busconfig>"
            );
            fs::write(&conf, text).unwrap();
            let mut daemon = process::Command::new("dbus-daemon")
                .arg(format!("--config-file={}", conf.display()))
                .args(["--nofork", "--print-address=1"])
                .stdout(process::Stdio::piped())
                .spawn()
                .ok()?;
            let mut address = String::new();
            io::BufReader::new(daemon.stdout.take().unwrap())
                .read_line(&mut address)
                .unwrap();
            Some(Bus {
                daemon,
                address: address.trim().to_owned(),
                dir,
            })
        }
    }

    impl Drop for Bus {
        fn drop(&mut self) {
            let _ = self.daemon.kill();
            let _ = self.daemon.wait();
            let _ = fs::remove_dir_all(&self.dir);
        }
    }

    /// The fake service's state: its items (attributes and secret; the path is the index),
    /// whether it is locked, and how many unlock prompts it showed.
    #[derive(Default)]
    struct Fake {
        items: Vec<Option<(Value, Vec<u8>)>>,
        locked: bool,
        prompts: u32,
    }

    /// Serves a minimal Secret Service until the bus ends. Unlocking takes a prompt, which is
    /// answered at once.
    fn serve(address: &str, fake: &Mutex<Fake>, ready: mpsc::Sender<()>) {
        let mut bus = Connection::open(address).unwrap();
        bus.request_name(SERVICE).unwrap();
        ready.send(()).unwrap();
        loop {
            let call = match bus.next_call() {
                Ok(call) => call,
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => continue,
                Err(_) => return,
            };
            let mut f = fake.lock().unwrap();
            let path = call.path.clone().unwrap_or_default();
            let index = path.rsplit('/').next().and_then(|i| i.parse().ok());
            let none = || Arg::Array("o", Vec::new());
            let sent = match call.member.as_str() {
                "OpenSession" => {
                    let empty = Arg::Variant(Box::new(Arg::Str("")));
                    bus.reply(&call, &[empty, Arg::ObjectPath("/session")])
                }
                "ReadAlias" => bus.reply(&call, &[Arg::ObjectPath("/collection")]),
                "Get" => bus.reply(&call, &[Arg::Variant(Box::new(Arg::Bool(f.locked)))]),
                "SearchItems" => {
                    let held = f.items.iter().enumerate();
                    let found: Vec<String> = held
                        .filter(|(_, i)| i.as_ref().is_some_and(|(a, _)| *a == call.body[0]))
                        .map(|(i, _)| format!("/item/{i}"))
                        .collect();
                    let refs = found.iter().map(|p| Arg::ObjectPath(p)).collect();
                    let found = Arg::Array("o", refs);
                    match f.locked {
                        true => bus.reply(&call, &[none(), found]),
                        false => bus.reply(&call, &[found, none()]),
                    }
                }
                "Unlock" => bus.reply(&call, &[none(), Arg::ObjectPath("/prompt")]),
                "Prompt" => {
                    f.prompts += 1;
                    f.locked = false;
                    bus.reply(&call, &[]).and_then(|()| {
                        let result = Arg::Variant(Box::new(Arg::Str("")));
                        let done = [Arg::Bool(false), result];
                        bus.emit(None, "/prompt", PROMPT_IFACE, "Completed", &done)
                    })
                }
                "CreateItem" => {
                    let Value::Array(properties) = &call.body[0] else {
                        panic!("{:?}", call.body)
                    };
                    let Value::Struct(attributes) = &properties[1] else {
                        panic!("{properties:?}")
                    };
                    let Value::Struct(secret) = &call.body[1] else {
                        panic!("{:?}", call.body)
                    };
                    let item = (attributes[1].inner().clone(), bytes(&secret[2]).unwrap());
                    f.items.push(Some(item));
                    let path = format!("/item/{}", f.items.len() - 1);
                    bus.reply(&call, &[Arg::ObjectPath(&path), Arg::ObjectPath("/")])
                }
                "GetSecret" => {
                    assert!(!f.locked);
                    let item: &Option<_> = &f.items[index.unwrap_or(usize::MAX)];
                    let secret = Arg::Struct(vec![
                        Arg::ObjectPath("/session"),
                        Arg::Bytes(&[]),
                        Arg::Bytes(&item.as_ref().unwrap().1),
                        Arg::Str("text/plain"),
                    ]);
                    bus.reply(&call, &[secret])
                }
                "Delete" => {
                    f.items[index.unwrap_or(usize::MAX)] = None;
                    bus.reply(&call, &[Arg::ObjectPath("/")])
                }
                other => bus.reply_error(&call, "org.freedesktop.DBus.Error.UnknownMethod", other),
            };
            sent.unwrap();
        }
    }

    #[test]
    fn keys_live_in_the_secret_service() {
        let Some(bus) = Bus::start() else {
            eprintln!("skip: no dbus-daemon");
            return;
        };
        let open =
            |prefix, package| Keyring::on(Connection::open(&bus.address).unwrap(), prefix, package);
        assert!(open("/p", "a.b").is_err(), "no Secret Service");

        let fake = std::sync::Arc::new(Mutex::new(Fake::default()));
        let (ready, started) = mpsc::channel();
        let served = (bus.address.clone(), fake.clone());
        thread::spawn(move || serve(&served.0, &served.1, ready));
        started.recv().unwrap();
        let key = |prefix, package, sealed| open(prefix, package).unwrap().key(sealed);
        let lock = |locked| fake.lock().unwrap().locked = locked;

        // Never a new key for a sealed file, nor a prompt to make the first one.
        assert!(key("/p", "a.b", true).is_err());
        lock(true);
        assert!(key("/p", "a.b", false).is_err());
        assert!(fake.lock().unwrap().items.is_empty());
        lock(false);

        // Made once, per prefix and package.
        let first = key("/p", "a.b", false).unwrap();
        assert_eq!(key("/p", "a.b", false).unwrap(), first);
        assert_eq!(key("/p", "a.b", true).unwrap(), first);
        assert_ne!(key("/p", "a.c", false).unwrap(), first);
        assert_ne!(key("/q", "a.b", false).unwrap(), first);

        // Locked: only a sealed file's key is worth a prompt.
        lock(true);
        assert!(key("/p", "a.b", false).is_err());
        assert!(open("/p", "a.b").unwrap().delete().is_err());
        assert_eq!(fake.lock().unwrap().prompts, 0);
        assert_eq!(key("/p", "a.b", true).unwrap(), first);
        assert_eq!(fake.lock().unwrap().prompts, 1);

        // Deleted with the app's data, others' kept.
        open("/p", "a.b").unwrap().delete().unwrap();
        assert!(key("/p", "a.b", true).is_err());
        assert!(key("/p", "a.c", true).is_ok());
        assert_ne!(key("/p", "a.b", false).unwrap(), first);
    }
}
