//! Launch intents and the single app process per package.
//!
//! `droiduin run <pkg> [intent options]` builds an Intent description that
//! `droiduin.app.Launcher` turns into an `android.content.Intent`: a list of option/value
//! pairs (`--action`, `--data`, `--type`, `--component`, `--extra k=v` (string), `--ei`,
//! `--el`, `--ez` (int, long, boolean extras)). `--view <uri>` stands for `--action VIEW --data
//! <uri>` (what desktop entries run for `%u`; nothing when the URI is missing), action names
//! without a dot get `android.intent.action.`, and data that is a host path becomes a
//! `file://` URI (which `sandbox` may point at a copy of the file's mount inside the sandbox). `--shortcut <id>` is expanded by the caller (see `shortcuts`).
//!
//! One process per package (`prefix::instance` in the data dir): a later `run` of a running
//! app sends its intent, with its `XDG_ACTIVATION_TOKEN`, to the running process, whose
//! [`serve`] thread hands it to `Launcher.onLaunch` and exits. No intent only raises the
//! window. [`STOP`] instead (`droiduin stop`, the hub's Force stop) ends the app through its
//! supervisor (`supervisor::stop`), without the VM, so it works while the app's main thread
//! hangs.
//!
//! A process that is ending ([`stop_serving`]: the one that records the AOT cache, whose VM
//! writes the training data for a second or more after the app is gone) closes later
//! launches unanswered, which the launching `run` retries (`prefix::instance::claim`) until
//! the process is gone and the supervisor, or a new run, takes them. It also marks the
//! instance lock as ending (`Primary::set_ending`), so the hub shows the app stopped once
//! its windows are gone; the supervisor clears the mark should other processes of the app
//! go on.

use std::{
    path::Path,
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
    },
    thread,
};

use jni::{JavaVM, objects::JObject};
use prefix::instance::Primary;

use crate::{Result, USAGE};

const LAUNCHER_CLASS: &str = "droiduin/app/Launcher";

/// The whole message of a stop request (no activation token looks like it).
pub(crate) const STOP: &str = "droiduin:stop";

/// Whether `message` is a stop request.
pub(crate) fn is_stop(message: &[String]) -> bool {
    matches!(message, [m] if m == STOP)
}

/// Answers stop request `request`: the supervisor ends every process of the app.
pub(crate) fn stop(request: prefix::instance::Request) {
    eprintln!("I/droiduin: stop requested");
    let reply = match crate::supervisor::stop(false) {
        Ok(()) => "stopping".to_owned(),
        Err(e) => format!("failed: {e}"),
    };
    let _ = request.reply(&reply);
}

/// What the intent options of `run` asked for.
#[derive(Debug, Default, PartialEq)]
pub struct Intent {
    /// Normalized option/value pairs, as `Launcher` takes them.
    pub args: Vec<String>,
    /// `--shortcut <id>`, expanded into `args` by the caller.
    pub shortcut: Option<String>,
}

impl Intent {
    pub fn parse(opts: &[String]) -> Result<Intent> {
        let mut out = Intent::default();
        let mut opts = opts.iter();
        while let Some(opt) = opts.next() {
            let value = opts.next();
            if opt == "--view" && value.is_none() {
                break; // `%u` without a URI: a plain launch
            }
            let value = value.ok_or_else(|| format!("{opt} needs a value\n{USAGE}"))?;
            match opt.as_str() {
                "--action" => out.push("--action", action(value)),
                "--view" => {
                    out.push("--action", action("VIEW"));
                    out.push("--data", data_uri(value)?);
                }
                "--data" => out.push("--data", data_uri(value)?),
                "--type" | "--component" => out.push(opt, value.clone()),
                "--extra" | "--ei" | "--el" | "--ez" => {
                    if !value.contains('=') {
                        return Err(format!("{opt} {value}: want key=value").into());
                    }
                    out.push(opt, value.clone());
                }
                "--shortcut" => out.shortcut = Some(value.clone()),
                _ => return Err(format!("unknown option {opt}\n{USAGE}").into()),
            }
        }
        Ok(out)
    }

    /// The data of a typeless VIEW intent without a component (what a desktop entry's
    /// `--view %u` gives for a link): the intent a link's resolution decides.
    pub fn link(&self) -> Option<&str> {
        let get = |opt: &str| {
            self.args
                .chunks(2)
                .find(|kv| kv[0] == opt)
                .and_then(|kv| kv.get(1))
        };
        let view = get("--action").is_some_and(|a| a == "android.intent.action.VIEW");
        let plain = get("--type").is_none() && get("--component").is_none();
        get("--data").filter(|_| view && plain).map(String::as_str)
    }

    /// The host paths of `--data` file URIs that name an existing file or directory.
    pub fn file_paths(&self) -> Vec<std::path::PathBuf> {
        self.args
            .chunks(2)
            .filter(|kv| kv[0] == "--data")
            .filter_map(|kv| uri_path(kv.get(1)?))
            .filter(|p| p.exists())
            .collect()
    }

    /// Replaces each `--data` file URI whose path `f` maps with the mapped path's URI.
    pub fn map_files(&mut self, mut f: impl FnMut(&Path) -> Option<std::path::PathBuf>) {
        for kv in self.args.chunks_mut(2) {
            if kv[0] == "--data"
                && let Some(path) = kv.get(1).and_then(|v| uri_path(v)).filter(|p| p.exists())
                && let Some(new) = f(&path)
            {
                kv[1] = file_uri(&new);
            }
        }
    }

    fn push(&mut self, opt: &str, value: String) {
        self.args.push(opt.to_owned());
        self.args.push(value);
    }
}

fn action(name: &str) -> String {
    if name.contains('.') {
        name.to_owned()
    } else {
        format!("android.intent.action.{name}")
    }
}

/// `value` if it is a URI (a scheme, then `:`), else the host path as a `file://` URI.
fn data_uri(value: &str) -> Result<String> {
    let scheme = value.split_once(':').map_or("", |(s, _)| s);
    let is_uri = scheme.starts_with(|c: char| c.is_ascii_alphabetic())
        && scheme
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '+' | '-' | '.'));
    if is_uri {
        return Ok(value.to_owned());
    }
    Ok(file_uri(&std::path::absolute(value)?))
}

/// `file://` and the path, percent-encoded except unreserved characters and `/`.
fn file_uri(path: &Path) -> String {
    use std::os::unix::ffi::OsStrExt;
    let mut out = String::from("file://");
    for &b in path.as_os_str().as_bytes() {
        if b.is_ascii_alphanumeric() || b"/-._~".contains(&b) {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

/// The path of a `file://` URI (no host part), percent-decoded.
fn uri_path(uri: &str) -> Option<std::path::PathBuf> {
    use std::os::unix::ffi::OsStringExt;
    let rest = uri.strip_prefix("file://")?;
    let bytes = rest.as_bytes();
    if bytes.first() != Some(&b'/') {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%'
            && let Some(b) = rest
                .get(i + 1..i + 3)
                .and_then(|h| u8::from_str_radix(h, 16).ok())
        {
            out.push(b);
            i += 3;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    Some(std::ffi::OsString::from_vec(out).into())
}

/// This process is ending: launches are left to what runs next (module docs).
static ENDING: AtomicBool = AtomicBool::new(false);

/// The launch socket this process serves, once it does.
static SERVED: OnceLock<Primary> = OnceLock::new();

/// Stops handing launches to this process, which is ending (module docs).
pub(crate) fn stop_serving() {
    ENDING.store(true, Ordering::Relaxed);
    if let Some(primary) = SERVED.get()
        && let Err(e) = primary.set_ending(true)
    {
        eprintln!("W/droiduin: the app shows as running until it exits: {e}");
    }
}

/// Serves later `run`s of this package: each message (activation token, then intent args)
/// goes to `Launcher.onLaunch(String[])`, which queues it until the app runs.
pub fn serve(primary: Primary, vm: JavaVM) {
    let primary = SERVED.get_or_init(|| primary);
    let spawned = thread::Builder::new()
        .name("droiduin-launch".into())
        .spawn(move || {
            loop {
                let request = match primary.accept() {
                    Ok(r) => r,
                    Err(e) => {
                        eprintln!("W/droiduin: launch request dropped: {e}");
                        continue;
                    }
                };
                if is_stop(&request.message) {
                    stop(request);
                    continue;
                }
                if ENDING.load(Ordering::Relaxed) {
                    // Closed unanswered: the launcher tries again.
                    continue;
                }
                let reply = match deliver(&vm, &request.message) {
                    Ok(()) => "delivered".to_owned(),
                    Err(e) => format!("failed: {e}"),
                };
                let _ = request.reply(&reply);
            }
        });
    if let Err(e) = spawned {
        eprintln!("W/droiduin: later launches will not reach this process: {e}");
    }
}

fn deliver(vm: &JavaVM, message: &[String]) -> jni::errors::Result<()> {
    let mut env = vm.attach_current_thread_as_daemon()?;
    let array = env.new_object_array(message.len() as i32, "java/lang/String", JObject::null())?;
    for (i, s) in message.iter().enumerate() {
        let s = env.new_string(s)?;
        env.set_object_array_element(&array, i as i32, s)?;
    }
    let result = env.call_static_method(
        LAUNCHER_CLASS,
        "onLaunch",
        "([Ljava/lang/String;)V",
        &[(&array).into()],
    );
    if env.exception_check()? {
        env.exception_describe()?;
        env.exception_clear()?;
    }
    result.map(drop)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(opts: &[&str]) -> Result<Intent> {
        Intent::parse(&opts.iter().map(|s| s.to_string()).collect::<Vec<_>>())
    }

    #[test]
    fn normalizes_intent_options() {
        let i = parse(&[
            "--action",
            "VIEW",
            "--data",
            "myscheme://x",
            "--extra",
            "k=v",
        ])
        .unwrap();
        assert_eq!(
            i.args,
            [
                "--action",
                "android.intent.action.VIEW",
                "--data",
                "myscheme://x",
                "--extra",
                "k=v"
            ]
        );
        let i = parse(&["--view", "/tmp/a b%.pdf", "--shortcut", "s1"]).unwrap();
        assert_eq!(
            i.args,
            [
                "--action",
                "android.intent.action.VIEW",
                "--data",
                "file:///tmp/a%20b%25.pdf"
            ]
        );
        assert_eq!(i.shortcut.as_deref(), Some("s1"));
        assert_eq!(
            parse(&["--action", "com.x.GO", "--component", ".Main"])
                .unwrap()
                .args,
            ["--action", "com.x.GO", "--component", ".Main"]
        );
    }

    #[test]
    fn file_uris_map_to_other_paths() {
        let dir = std::path::absolute(concat!(env!("CARGO_MANIFEST_DIR"), "/Cargo.toml")).unwrap();
        let mut i = parse(&["--view", dir.to_str().unwrap(), "--data", "file:///no/such"]).unwrap();
        assert_eq!(i.file_paths(), std::slice::from_ref(&dir));
        assert_eq!(
            uri_path("file:///tmp/a%20b%25.pdf").unwrap(),
            Path::new("/tmp/a b%.pdf")
        );
        i.map_files(|p| Some(Path::new("/run/d/0").join(p.file_name()?)));
        assert_eq!(i.args[3], "file:///run/d/0/Cargo.toml");
        assert_eq!(i.args[5], "file:///no/such");
    }

    #[test]
    fn finds_links() {
        let link = |opts: &[&str]| parse(opts).unwrap().link().map(str::to_owned);
        assert_eq!(
            link(&["--view", "s://h", "--ei", "n=1"]).as_deref(),
            Some("s://h")
        );
        assert_eq!(
            link(&["--action", "VIEW", "--data", "s:x"]).as_deref(),
            Some("s:x")
        );
        assert_eq!(link(&["--view", "s://h", "--component", ".A"]), None);
        assert_eq!(link(&["--view", "s://h", "--type", "text/plain"]), None);
        assert_eq!(link(&["--action", "SEND", "--data", "s://h"]), None);
        assert_eq!(link(&[]), None);
    }

    #[test]
    fn view_without_uri_is_a_plain_launch() {
        assert_eq!(parse(&["--view"]).unwrap(), Intent::default());
        assert!(parse(&["--data"]).is_err());
        assert!(parse(&["--extra", "novalue"]).is_err());
        assert!(parse(&["--bogus", "x"]).is_err());
    }
}
