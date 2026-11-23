//! `droiduin sandbox-host <package> [<VAR>=<fd>]... host=<fd> [-D<prop>=<value>]...`
//! (internal): the sandboxed app's process on the host side, started by `run` before it
//! enters the sandbox, ending with it (parent-death signal).
//!
//! - Serves the D-Bus proxy listening on each `<VAR>=<fd>` (`crate::dbus_proxy`): the bus
//!   that variable names for the app, with the rules of its kind.
//! - Answers requests on `host=<fd>` (see [`super::request`]; each answer is `ok` or why
//!   not):
//!   - `desktop-entry`: rewrites the app's desktop entry (`droiduin desktop-entry`);
//!   - `open <uri>`: an `http`, `https`, `mailto` or `tel` URI, with `xdg-open` (or the
//!     `droiduin.xdg_open` property);
//!   - `hub <page>`: the hub at a page (`droiduin.hub`, else the prefix's, else `PATH`'s);
//!   - `settings <program> <module>`: the desktop's settings app (`systemsettings`,
//!     `gnome-control-center` or `droiduin.desktop_settings`);
//!   - `put <ns> <key> <value>`, `remove <ns> <key>`: an Android setting (not Droiduin's own);
//!   - `declare <group>...`, `grant <group> <answer>`, `access <group>`: the app's
//!     permissions. The app may answer anything but Allow; Allow for storage or location,
//!     which open the sandbox at the next launch, only stands in for a dialog the user saw:
//!     when new requests are asked and the group was not answered or denied.
//! - Watches the permissions: when storage or location stops being Allow, or the folder
//!   mapping changes while storage is Allow, it signals `run` (SIGUSR1), which ends the app.

use std::{
    env,
    io::{self, Write as _},
    os::{
        fd::{AsRawFd as _, FromRawFd as _, OwnedFd},
        unix::{net::UnixListener, process::CommandExt as _},
    },
    path::{Path, PathBuf},
    process::{Command, Stdio},
    thread,
};

use prefix::Prefix;
use settings::{
    AccessLog, Folder, Grant, Group, Namespace, NewRequests, Permissions, Store, UserDirs,
};

use super::PROXIED;
use crate::{Result, USAGE, dbus_proxy};

/// First descriptor number the host process gets its sockets at.
const FD_BASE: i32 = 100;

/// Starts `droiduin sandbox-host` with the listening sockets.
pub(super) fn spawn(
    package: &str,
    proxies: &[(&str, OwnedFd)],
    host: OwnedFd,
    vm_opts: &[String],
) -> io::Result<()> {
    let mut command = Command::new(env::current_exe()?);
    command.arg("sandbox-host").arg(package);
    let mut moves: Vec<(i32, i32)> = Vec::new();
    for (i, (var, fd)) in proxies.iter().enumerate() {
        let to = FD_BASE + i as i32;
        command.arg(format!("{var}={to}"));
        moves.push((fd.as_raw_fd(), to));
    }
    let to = FD_BASE + proxies.len() as i32;
    command.arg(format!("host={to}"));
    moves.push((host.as_raw_fd(), to));
    for opt in vm_opts {
        if ["xdg_open", "hub", "desktop_settings"]
            .iter()
            .any(|p| opt.starts_with(&format!("-Ddroiduin.{p}=")))
        {
            command.arg(opt);
        }
    }
    command.stdin(Stdio::null());
    // SAFETY: only async-signal-safe calls (prctl, dup2) between fork and exec.
    unsafe {
        command.pre_exec(move || {
            libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGTERM);
            for &(from, to) in &moves {
                if libc::dup2(from, to) < 0 {
                    return Err(io::Error::last_os_error());
                }
            }
            Ok(())
        });
    }
    command.spawn()?;
    Ok(())
}

/// What the sandbox was built from, of what the app's permissions can change.
#[derive(PartialEq)]
struct Opened {
    location: bool,
    /// The mapped folders, when storage is Allow.
    storage: Option<Vec<(Folder, Option<PathBuf>)>>,
}

impl Opened {
    fn of(p: &Permissions, package: &str, dirs: &UserDirs) -> Opened {
        let allowed = |g| p.grant(package, g) == Some(Grant::Allow);
        Opened {
            location: allowed(Group::Location),
            storage: allowed(Group::Storage).then(|| {
                Folder::ALL
                    .into_iter()
                    .map(|f| (f, dirs.resolve(f, &p.folder(f))))
                    .collect()
            }),
        }
    }

    /// Whether `now` takes back something this opened.
    fn narrowed_by(&self, now: &Opened) -> bool {
        (self.location && !now.location) || (self.storage.is_some() && self.storage != now.storage)
    }
}

/// The host side's state for requests.
struct Host {
    package: String,
    prefix: Prefix,
    props: Vec<(String, String)>,
}

pub(crate) fn run(args: &[String]) -> Result<()> {
    let [package, rest @ ..] = args else {
        return Err(USAGE.into());
    };
    let prefix = Prefix::from_env()?;
    let permissions_path = settings::permissions_path(&prefix.root);
    let permissions = Permissions::load(&permissions_path)?;
    let dirs = UserDirs::load();
    let opened = Opened::of(&permissions, package, &dirs);
    let mut props = Vec::new();
    let mut host_fd = None;
    for arg in rest {
        if let Some(prop) = arg.strip_prefix("-D") {
            if let Some((k, v)) = prop.split_once('=') {
                props.push((k.to_owned(), v.to_owned()));
            }
            continue;
        }
        let (var, fd) = arg.split_once('=').ok_or(USAGE)?;
        let fd: i32 = fd.parse()?;
        // SAFETY: `spawn` put a listening socket at this descriptor for us alone.
        let listener = UnixListener::from(unsafe { OwnedFd::from_raw_fd(fd) });
        if var == "host" {
            host_fd = Some(listener);
            continue;
        }
        let (_, _, bus) = PROXIED
            .iter()
            .find(|(v, ..)| *v == var)
            .ok_or_else(|| format!("unknown bus variable {var}"))?;
        let rules = dbus_proxy::Rules::new(*bus, package, opened.location);
        let var = var.to_owned();
        dbus_proxy::serve(listener, rules, move || upstream(&var));
    }
    let host = Host {
        package: package.clone(),
        prefix,
        props,
    };
    if let Some(listener) = host_fd {
        thread::Builder::new()
            .name("sandbox-host".into())
            .spawn(move || serve(listener, host))?;
    }
    let package = package.clone();
    let _watcher = settings::watch(
        &permissions_path.with_file_name("settings.toml"),
        move |snapshot| {
            if opened.narrowed_by(&Opened::of(
                &snapshot.permissions,
                &package,
                &UserDirs::load(),
            )) {
                eprintln!("I/droiduin: a permission was taken back; stopping {package}");
                // SAFETY: kill(2) of our parent, the app's `run`.
                unsafe { libc::kill(libc::getppid(), libc::SIGUSR1) };
                std::process::exit(0);
            }
        },
    )
    .inspect_err(|e| eprintln!("W/droiduin: sandbox host: no permission watch: {e}"));
    loop {
        thread::park();
    }
}

/// The real address behind a proxied variable: never the desktop's buses under
/// `DROIDUIN_HOST=none`.
fn upstream(var: &str) -> io::Result<String> {
    let host_none = env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none");
    let set = env::var(var).ok().filter(|v| !v.is_empty());
    match var {
        "AT_SPI_BUS_ADDRESS" => crate::a11y::address(),
        _ if host_none && !var.starts_with("DROIDUIN_") => {
            Err(io::Error::other(format!("DROIDUIN_HOST=none: no {var}")))
        }
        "DBUS_SESSION_BUS_ADDRESS" => set
            .or_else(|| {
                let rt = env::var_os("XDG_RUNTIME_DIR")?;
                Some(format!(
                    "unix:path={}",
                    Path::new(&rt).join("bus").display()
                ))
            })
            .ok_or_else(|| io::Error::other("no session bus")),
        "DBUS_SYSTEM_BUS_ADDRESS" => {
            Ok(set.unwrap_or_else(|| "unix:path=/var/run/dbus/system_bus_socket".into()))
        }
        _ => set.ok_or_else(|| io::Error::other(format!("{var} is not set"))),
    }
}

fn serve(listener: UnixListener, host: Host) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { continue };
        let request = super::receive(&mut stream).unwrap_or_default();
        let reply = match host.handle(&request) {
            Ok(()) => "ok".to_owned(),
            Err(e) => {
                eprintln!("W/droiduin: sandbox host refused {request:?}: {e}");
                e.to_string()
            }
        };
        let _ = stream.write_all(reply.as_bytes());
    }
}

impl Host {
    fn prop(&self, name: &str) -> Option<&str> {
        self.props
            .iter()
            .find(|(k, _)| k == name)
            .map(|(_, v)| v.as_str())
    }

    fn handle(&self, request: &[String]) -> io::Result<()> {
        let strs: Vec<&str> = request.iter().map(String::as_str).collect();
        let refuse = |why: &str| {
            Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                why.to_owned(),
            ))
        };
        let permissions = settings::permissions_path(&self.prefix.root);
        match strs[..] {
            ["desktop-entry"] => {
                let status = Command::new(env::current_exe()?)
                    .args(["desktop-entry", &self.package])
                    .status()?;
                match status.success() {
                    true => Ok(()),
                    false => Err(io::Error::other(format!("desktop-entry: {status}"))),
                }
            }
            ["open", uri] => {
                let scheme = uri.split_once(':').map_or("", |(s, _)| s);
                if !["http", "https", "mailto", "tel"]
                    .contains(&scheme.to_ascii_lowercase().as_str())
                {
                    return refuse("only http, https, mailto and tel URIs open on the host");
                }
                detach(self.prop("droiduin.xdg_open").unwrap_or("xdg-open"), &[uri])
            }
            ["hub", page] => {
                let ok = !page.starts_with('-')
                    && page
                        .chars()
                        .all(|c| c.is_ascii_alphanumeric() || ":._-".contains(c));
                if !ok {
                    return refuse("not a hub page");
                }
                let installed = self.prefix.bin_dir().join("droiduin-hub");
                let hub = match self.prop("droiduin.hub") {
                    Some(h) => h.to_owned(),
                    None if installed.is_file() => installed.display().to_string(),
                    None => "droiduin-hub".to_owned(),
                };
                detach(&hub, &["--page", page])
            }
            ["settings", program, module] => {
                let allowed = ["systemsettings", "gnome-control-center"].contains(&program)
                    || self.prop("droiduin.desktop_settings") == Some(program);
                if !allowed || module.starts_with('-') {
                    return refuse("not a desktop settings program");
                }
                detach(program, &[module])
            }
            ["put", ns, key, value] => self.put(ns, key, Some(value)),
            ["remove", ns, key] => self.put(ns, key, None),
            ["declare", ref groups @ ..] => {
                let declared: Vec<Group> =
                    groups.iter().filter_map(|g| Group::from_key(g)).collect();
                settings::update_permissions(&permissions, |p| {
                    p.apps.entry(self.package.clone()).or_default().declared = declared
                })
                .map(drop)
            }
            ["grant", group, answer] => {
                let (Some(group), Some(answer)) = (Group::from_key(group), Grant::from_key(answer))
                else {
                    return refuse("unknown group or answer");
                };
                let mut refused = None;
                settings::update_permissions(&permissions, |p| {
                    let current = p.grant(&self.package, group);
                    let dialog = p.new_requests == NewRequests::Ask
                        && matches!(current, None | Some(Grant::Deny));
                    if !group.choices().contains(&answer) && answer != Grant::DenyFixed {
                        refused = Some("not an answer for this group");
                    } else if answer == Grant::Allow
                        && matches!(group, Group::Storage | Group::Location)
                        && current != Some(Grant::Allow)
                        && !dialog
                    {
                        refused = Some("Allow comes from the user, in the hub");
                    } else {
                        p.set_grant(&self.package, group, Some(answer));
                    }
                })?;
                refused.map_or(Ok(()), refuse)
            }
            ["access", group] => {
                let group =
                    Group::from_key(group).ok_or_else(|| io::Error::other("unknown group"))?;
                let ms = std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map_or(0, |d| d.as_millis() as u64);
                AccessLog::record(
                    &settings::access_log_path(&self.prefix.root),
                    &self.package,
                    group,
                    ms,
                )
            }
            _ => refuse("unknown request"),
        }
    }

    fn put(&self, ns: &str, key: &str, value: Option<&str>) -> io::Result<()> {
        let ns = Namespace::ALL
            .into_iter()
            .find(|n| n.name() == ns && *n != Namespace::Droiduin)
            .ok_or_else(|| {
                io::Error::new(
                    io::ErrorKind::PermissionDenied,
                    "not an Android settings namespace",
                )
            })?;
        let path = settings::store_path(&self.prefix.root);
        let mut store = Store::load(&path)?;
        match value {
            Some(v) => store.set(ns, key, v),
            None => {
                store.remove(ns, key);
            }
        }
        store.save(&path)
    }
}

/// Starts `program` detached on the host, without the app's activation token, and reaps it.
fn detach(program: &str, args: &[&str]) -> io::Result<()> {
    let mut child = Command::new(program)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .env_remove("XDG_ACTIVATION_TOKEN")
        .env_remove("DESKTOP_STARTUP_ID")
        .process_group(0)
        .spawn()?;
    thread::spawn(move || child.wait());
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn taking_back_allow_narrows() {
        let dirs = UserDirs::default();
        let mut p = Permissions::default();
        p.set_grant("a.b", Group::Location, Some(Grant::Allow));
        p.set_grant("a.b", Group::Storage, Some(Grant::Allow));
        let launched = Opened::of(&p, "a.b", &dirs);
        p.set_grant("a.b", Group::Location, Some(Grant::Private));
        assert!(launched.narrowed_by(&Opened::of(&p, "a.b", &dirs)));
        p.set_grant("a.b", Group::Location, Some(Grant::Allow));
        p.set_grant("a.b", Group::Camera, Some(Grant::Deny));
        assert!(!launched.narrowed_by(&Opened::of(&p, "a.b", &dirs)));
        p.set_folder(Folder::Music, settings::Mapping::Unmapped);
        let unmapped = Opened::of(&p, "a.b", &dirs);
        // The default for Music did not resolve here either.
        assert!(!launched.narrowed_by(&unmapped));
        p.set_grant("a.b", Group::Storage, Some(Grant::Deny));
        assert!(launched.narrowed_by(&Opened::of(&p, "a.b", &dirs)));
    }
}
