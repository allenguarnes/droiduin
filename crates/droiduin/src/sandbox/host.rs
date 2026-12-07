//! `droiduin sandbox-host <package> [<VAR>=<fd>]... host=<fd> [-D<prop>=<value>]...`
//! (internal): the sandboxed app's process on the host side, started by `run` before it
//! enters the sandbox, ending with it (parent-death signal).
//!
//! - Serves the D-Bus proxy listening on each `<VAR>=<fd>` (`crate::dbus_proxy`): the bus
//!   that variable names for the app, with the rules of its kind.
//! - Answers requests on `host=<fd>` (see [`super::request`]; each answer is `ok` or why
//!   not):
//!   - `desktop-entry`: rewrites the app's desktop entry (`droiduin desktop-entry`);
//!   - `link-handler <uri>` (answers `yes` or `no`): whether a desktop program other than
//!     this app's own entry opens the URI (`crate::links`), for the same schemes `open`
//!     takes;
//!   - `open <uri>`: a URI of any well-formed scheme but local data and scripts (`file`,
//!     `content`, `android.resource`, `javascript`, `data`), with the desktop portal's
//!     `OpenURI`, else `xdg-open` (`crate::open_uri`; or the `droiduin.xdg_open` property),
//!     so links reach the browser, mail or another app;
//!   - `launch <package>`: starts an installed app the app sees (`crate::visibility`) with
//!     `droiduin run --log`, as the hub's Launch does;
//!   - `hub <page>`: the hub at a page (`droiduin.hub`, else the prefix's, else `PATH`'s);
//!   - `settings <program> <module>`: the desktop's settings app (`systemsettings`,
//!     `gnome-control-center` or `droiduin.desktop_settings`);
//!   - `put <ns> <key> <value>`, `remove <ns> <key>`: an Android setting of the System
//!     namespace, the only one apps write;
//!   - `declare <group>...`, `grant <group> <answer>`, `access <group>`: the app's
//!     permissions. The app may store, without the user, only an answer that grants no more
//!     than it holds ([`may_store`]): taking a grant back, or the answer the "new requests"
//!     default (or the API level's legacy rule) gives a group not answered yet;
//!   - `ask <group>`: the permission dialog, drawn outside the sandbox
//!     (`crate::consent::ask_permission`), which stores the user's answer; the answer is `ok`
//!     and the stored answer (nothing when the user dismissed it);
//!   - `choose-account <request>`: the account chooser, drawn outside the sandbox
//!     (`crate::consent::choose_account`, the request as `consent::AccountRequest` writes
//!     it), which makes the picked account visible to the app; the answer is `ok` and
//!     `account <type> <name>`, `add`, or nothing when cancelled;
//!   - `account-added <type> <name>`: the account the app added after the user chose "Add
//!     account" there (`crate::consent::account_added`); answers `yes` when it became
//!     visible to the app, else `no`;
//!   - `grant-credentials <type> <name> <tokenType>`: the "grant credentials" prompt, drawn
//!     outside the sandbox (`crate::consent::grant_credentials`), which has the system let
//!     the app have the account's tokens of that type on Allow; answers `yes` when granted,
//!     else `no`;
//!   - `pin-shortcut <id>`: the dialog asking to add the app's shortcut to the app menu,
//!     drawn outside the sandbox (`crate::consent::pin_shortcut`), which writes its desktop
//!     entry on Add; answers `yes` when it is pinned, else `no`;
//!   - `pinned-shortcuts`: the ids of the app's pinned shortcuts (`crate::pinned_shortcuts`);
//!   - `autofill-service <class>`: the dialog asking to make the app's autofill service the
//!     one apps fill with, drawn outside the sandbox (`crate::consent::set_autofill_service`),
//!     which sets it in the prefix's settings on OK; answers `yes` when it is the service,
//!     else `no`; `autofill-disable`: clears the choice when it is the app's own service;
//!   - `credential-provider <class>`: the dialog asking to enable the app's credential provider
//!     (`crate::consent::enable_credential_provider`); answers `yes` when it is enabled, else
//!     `no`; `credential-select <kind> (<package> <token>)...`: Credential Manager's selector
//!     with the entries those enabled providers wrote (`crate::credential_selector`); answers
//!     the picked provider's and entry's indexes, or nothing when cancelled;
//!   - `choose-activity <action> <label>...`: Android's resolver for several of the app's
//!     activities (`crate::consent::choose_activity`); answers the picked label's index, or
//!     nothing when dismissed;
//!   - `mpris-art <generation>`: the app's cached media artwork of that generation, encoded
//!     again confined into the per-run dir, which the app can't write (`crate::mpris::host_art`);
//!     answers its path, the one the desktop is given;
//!   - `locales <tags>`, `locale-config [<tags>]`: the app's own languages and the ones it
//!     says it supports (`LocaleManager`), comma-separated BCP-47 tags;
//!   - `dialog-parent <handle>`: the xdg-foreign handle of the app's window, which the
//!     dialogs this host starts attach to (`crate::parent_window`);
//!   - `window <mode>`: the app's own window size mode (`settings::SizeMode`, or `default`
//!     to follow the default mode), from the title bar's size menu;
//!   - `touch-input <true|false>`: the app's Touch input switch, from the title bar's menu;
//!   - `key-mapping <true|false>`, `key-hints <true|false>`, `key-layout <layout>`: the app's
//!     key mapping switches and its bound keys (`settings::keymap`), from the title bar's menu
//!     and the key mapping editor;
//!   - `pick <open|tree|save> <multiple|single> <write|read> <title> <name> <initial>
//!     <mime>...`: the desktop's file chooser (`crate::file_chooser`), opening in `initial`
//!     (a host path; empty for none) only when the app holds a grant for it, else where
//!     `file_chooser::start_folder` says; what the user picked is bound into
//!     the sandbox by `run` (`super::attach`), and the answer is `ok` followed by each
//!     pick's host path and path in the sandbox (nothing when cancelled), NUL-separated;
//!   - `persist-document <path> <tree|file> <write|read>`: keeps a grant for the next
//!     launches (`takePersistableUriPermission`), only for what the user picked in this
//!     run or the app already keeps, and never wider;
//!   - `release-document <path>`: forgets one;
//!   - `install [--confirm] <path>...`: installs APKs of the app's own files
//!     (`PackageInstaller`: a base APK and its splits; `--confirm`: an install intent, which
//!     the user always confirms), only
//!     with its "install unknown apps" access (`crate::install::install_for`), then binds
//!     the new package's app dir into the sandbox (it installed it, so it sees it); the
//!     answer is `ok` and the package name;
//!   - `uninstall <package>`: uninstalls a package the app installed;
//!   - `camera-present` (answers `yes` or `no`): whether the PC has a camera (the camera
//!     portal's `IsCameraPresent`);
//!   - `camera`: when the app's camera answer is Allow, asks the camera portal for access
//!     and answers `ok` with the PipeWire remote's fd (`crate::camera::portal`), restricted
//!     to the cameras (`super::pipewire`);
//!   - `speech`: answers `ok` with a connection to the prefix's `droiduin-speech` helper,
//!     started here (outside the sandbox, so it can reach the desktop's speech service and
//!     serve every app) when none runs (`speech::connect`);
//!   - `pipewire`: answers `ok` with a new connection to the PipeWire daemon, restricted to
//!     playing the app's own streams and, while the microphone is Allow, recording
//!     (`super::pipewire`): the app's only way to PipeWire;
//!   - `binder [<uid>]`: answers `ok` with a connection to the `droiduin-system` broker opened
//!     for the app's package and uid (`crate::broker`): Binder calls to other apps; with an
//!     isolated uid, for the app's isolated process the supervisor starts with it (the
//!     broker accepts it only while it waits for that process of this app);
//!   - `print-present` (answers `yes` or `no`): whether the desktop's portal prints
//!     (`crate::print`);
//!   - `print-prepare <title>`: the desktop's print dialog (`PreparePrint`); the answer is
//!     `ok` followed by `token=<n>`, then `settings.<key>=<value>` and
//!     `page-setup.<key>=<value>` for what the user chose (nothing when cancelled);
//!   - `print <title> <token> <path>`: sends a file to the printer chosen in the dialog
//!     `token` came from (`Print`), only a PDF (it starts with `%PDF-`) of the app's own (as
//!     `install` takes), opened without following a symlink and checked once open, so the
//!     app can't swap it for another file meanwhile; the answer is `ok` and `printed` or
//!     `cancelled`.
//!   - `system-view`: brings the app's view of `data/system` up to date (every request does,
//!     before its answer), for a lookup that missed in it (the package of a uid that just
//!     called the app);
//!   - `vpn-prepare`, `vpn-confirm` (the consent dialog, drawn outside the sandbox),
//!     `vpn-installed <package>` (answer `yes` or `no`, as the app may know it),
//!     `vpn-establish <field>...`
//!     (answers `ok` with the TUN descriptor), `vpn-wait` (answers `ok` and how the VPN
//!     ended, once it does): the app's VPN (`super::net::vpn::owner`), which ends when the
//!     user takes the consent back in the hub;
//!   - `permission-definition <permission>`: for a permission an installed app defines, the
//!     definer's protection level and `same` or `other` (whether this app is it or signed by
//!     its key), as the broker looks it up (the definer may be a package the app doesn't
//!     see); nothing when no app defines it.
//! - Keeps the app's view of the prefix's `data/system` current (`super::system_view`):
//!   after each request and whenever those files change (inotify on the directory), and
//!   binds in the app dirs of packages the app comes to see (installed, or interacting with
//!   it) through `run` (`super::attach_package`).
//! - Watches the permissions: when storage or location stops being Allow, the folder
//!   mapping changes while storage is Allow, or the user takes the app's network access
//!   away (Android stops an app whose runtime permission is revoked; GrapheneOS's Network
//!   permission, the model for this switch, is one), it signals `run` (SIGUSR1), which ends
//!   the app;
//!   the microphone and camera answers reach the app's PipeWire connections at once.

use std::{
    collections::HashMap,
    env,
    fs::{self, File},
    io::{self, Write as _},
    os::{
        fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd},
        unix::{
            fs::{FileExt as _, OpenOptionsExt as _},
            net::UnixListener,
            process::CommandExt as _,
        },
    },
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::{Arc, Mutex},
    thread,
};

use prefix::Prefix;
use settings::{
    AccessLog, DocumentGrant, Folder, Grant, Group, Namespace, NewRequests, Permissions, Store,
    UserDirs,
};

use super::{PROXIED, net::vpn::owner as vpn, pipewire};
use crate::{
    Result, USAGE, dbus_proxy, file_chooser, links,
    open_uri::{self, detach},
};

/// First descriptor number the host process gets its sockets at.
const FD_BASE: i32 = 100;

/// Starts `droiduin sandbox-host` with the listening sockets.
pub(super) fn spawn(
    package: &str,
    proxies: &[(&str, OwnedFd)],
    host: OwnedFd,
    vm_opts: &[String],
) -> io::Result<()> {
    let mut command = Command::new(crate::self_exe()?);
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
    /// Network access (the INTERNET permission, when the manifest declares it).
    network: bool,
    /// The mapped folders, when storage is Allow.
    storage: Option<Vec<(Folder, Option<PathBuf>)>>,
}

impl Opened {
    fn of(p: &Permissions, package: &str, dirs: &UserDirs) -> Opened {
        let allowed = |g| p.grant(package, g) == Some(Grant::Allow);
        Opened {
            location: allowed(Group::Location),
            network: p.network_allowed(package),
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
        (self.location && !now.location)
            || (self.network && !now.network)
            || (self.storage.is_some() && self.storage != now.storage)
    }
}

/// The host side's state for requests.
struct Host {
    package: String,
    prefix: Prefix,
    props: Vec<(String, String)>,
    /// What the user picked in the file chooser during this run.
    picked: Mutex<Vec<DocumentGrant>>,
    /// The packages the app's view shows, with their install times (a reinstall's new app dir
    /// is bound in again).
    shown: Mutex<HashMap<String, u64>>,
    /// Restricts the app's PipeWire connections; started on the first one.
    pipewire: Mutex<Option<pipewire::Gate>>,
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
        let rules = dbus_proxy::Rules::new(
            *bus,
            package,
            opened.location,
            &super::run_dir(&prefix.root, package),
        );
        let var = var.to_owned();
        dbus_proxy::serve(listener, rules, move || upstream(&var));
    }
    // `run` filled the app's view of data/system before starting us; what it shows is bound
    // in already.
    let shown = super::system_view::write(&prefix, package, &view_dir(&prefix, package))?
        .into_iter()
        .map(|p| (p.name, p.install_time_ms))
        .collect();
    let host = Arc::new(Host {
        package: package.clone(),
        prefix,
        props,
        picked: Mutex::new(Vec::new()),
        shown: Mutex::new(shown),
        pipewire: Mutex::new(None),
    });
    watch_system(host.clone())
        .inspect_err(|e| eprintln!("W/droiduin: sandbox host: no data/system watch: {e}"))
        .ok();
    let watching = host.clone();
    if let Some(listener) = host_fd {
        thread::Builder::new()
            .name("sandbox-host".into())
            .spawn(move || serve(listener, host))?;
    }
    let package = package.clone();
    let _watcher = settings::watch(
        &permissions_path.with_file_name("settings.toml"),
        move |snapshot| {
            watching.set_pipewire_policy(&snapshot.permissions);
            vpn::consent_changed(snapshot.permissions.vpn(&package));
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

/// `yes` or `no`, as a request's answer.
fn yes(yes: bool) -> Vec<String> {
    vec![if yes { "yes" } else { "no" }.to_owned()]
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

/// The app's view of data/system (`super::system_view`).
fn view_dir(prefix: &Prefix, package: &str) -> PathBuf {
    super::system_view::dir(&super::run_dir(&prefix.root, package))
}

/// Refreshes the app's view whenever a file of the prefix's `data/system` it is built from
/// changes, on a thread of its own.
fn watch_system(host: Arc<Host>) -> io::Result<()> {
    use rustix::fs::inotify::{self, CreateFlags, WatchFlags};
    const SOURCES: [&str; 5] = [
        "packages.list",
        "queryable",
        "permissions.toml",
        "settings.toml",
        "media_codecs.toml",
    ];
    let dir = host.prefix.root.join("data/system");
    fs::create_dir_all(&dir)?;
    let fd = inotify::init(CreateFlags::CLOEXEC)?;
    let flags = WatchFlags::CLOSE_WRITE | WatchFlags::MOVED_TO | WatchFlags::DELETE;
    inotify::add_watch(&fd, &dir, flags)?;
    thread::Builder::new()
        .name("system-view".into())
        .spawn(move || {
            let mut buf = [std::mem::MaybeUninit::<u8>::uninit(); 4096];
            loop {
                let mut reader = inotify::Reader::new(&fd, &mut buf);
                let mut changed = false;
                // The events of one read (it blocks until there are some).
                loop {
                    match reader.next() {
                        Ok(event) => {
                            changed |= event.file_name().is_some_and(|n| {
                                SOURCES.iter().any(|s| n.to_bytes() == s.as_bytes())
                            });
                        }
                        Err(rustix::io::Errno::INTR) => continue,
                        Err(e) => {
                            eprintln!("W/droiduin: data/system watch ended: {e}");
                            return;
                        }
                    }
                    if reader.is_buffer_empty() {
                        break;
                    }
                }
                if changed {
                    host.refresh();
                }
            }
        })?;
    Ok(())
}

/// Answers each connection on a thread of its own: a file chooser waits on the user.
fn serve(listener: UnixListener, host: Arc<Host>) {
    for stream in listener.incoming() {
        let Ok(mut stream) = stream else { continue };
        let host = host.clone();
        thread::spawn(move || {
            let request = super::receive(&mut stream).unwrap_or_default();
            if request == ["camera"] {
                let answer = host.camera();
                if let Err(e) = &answer {
                    eprintln!("W/droiduin: sandbox host refused the camera: {e}");
                }
                let _ = super::answer_fd(&stream, answer.map_err(|e| host.for_app(&e)));
                return;
            }
            if request == ["speech"] {
                let answer = speech::connect::connect(&host.prefix.root).map(OwnedFd::from);
                if let Err(e) = &answer {
                    eprintln!("W/droiduin: no speech helper: {e}");
                }
                let _ = super::answer_fd(&stream, answer.map_err(|e| host.for_app(&e)));
                return;
            }
            if request == ["pipewire"] {
                let answer = super::pipewire_socket()
                    .ok_or_else(|| io::Error::other("no PipeWire runtime dir"))
                    .and_then(std::os::unix::net::UnixStream::connect)
                    .and_then(|socket| host.restricted(pipewire::Kind::Audio, socket.into()));
                if let Err(e) = &answer {
                    eprintln!("W/droiduin: sandbox host refused PipeWire: {e}");
                }
                let _ = super::answer_fd(&stream, answer.map_err(|e| host.for_app(&e)));
                return;
            }
            // Game controllers, opened here: the app never sees /dev/input
            // (`crate::gamepad::node` opens nothing but game controllers). One that rumbles
            // comes read-write, for its force feedback requests.
            let gamepad = match request.as_slice() {
                [watch] if watch == "gamepad-watch" => Some(crate::gamepad::node::watch()),
                [open, name] if open == "gamepad" => Some(
                    crate::gamepad::node::open(name).map(|(fd, caps)| (fd, vec![caps.to_text()])),
                ),
                _ => None,
            };
            if let Some(answer) = gamepad {
                if let Err(e) = &answer
                    && crate::run::verbose()
                {
                    eprintln!("I/droiduin: game controller {request:?} not opened: {e}");
                }
                let _ = super::answer_fd_values(&stream, answer);
                return;
            }
            if let [establish, fields @ ..] = request.as_slice()
                && establish == "vpn-establish"
            {
                let fields: Vec<&str> = fields.iter().map(String::as_str).collect();
                let answer = vpn::establish(&host.prefix, &host.package, &fields);
                if let Err(e) = &answer {
                    eprintln!("W/droiduin: no VPN: {e}");
                }
                let _ = super::answer_fd(&stream, answer.map_err(|e| host.for_app(&e)));
                return;
            }
            if let [binder, rest @ ..] = request.as_slice()
                && binder == "binder"
            {
                // The app's uid, or an isolated process's of the app's (the broker accepts
                // only one it gave the app).
                let answer = match rest {
                    [] => crate::broker::open(&host.prefix, &host.package),
                    [uid] => match uid.parse() {
                        Ok(uid) if system::am::is_isolated(uid) => {
                            crate::broker::open_as(&host.prefix, uid, &host.package)
                        }
                        _ => Err(io::Error::other("not an isolated uid")),
                    },
                    _ => Err(io::Error::other("bad binder request")),
                };
                if let Err(e) = &answer {
                    eprintln!("W/droiduin: no connection to droiduin-system: {e}");
                }
                let _ = super::answer_fd(&stream, answer.map_err(|e| host.for_app(&e)));
                return;
            }
            let handled = host.handle(&request);
            // Before the answer: the app reads its own change back from its view.
            host.refresh();
            let reply = match handled {
                Ok(values) => {
                    let mut reply = "ok".to_owned();
                    for v in values {
                        reply.push('\0');
                        reply.push_str(&v);
                    }
                    reply
                }
                Err(e) => {
                    eprintln!("W/droiduin: sandbox host refused {request:?}: {e}");
                    host.for_app(&e).to_string()
                }
            };
            let _ = stream.write_all(reply.as_bytes());
        });
    }
}

/// `e` as the sandbox host tells it to the app: its message names `prefix`'s paths by the
/// view's (the prefix's root dropped: `data/...` and `system/...` are where the view shows
/// them) and `home` as `~`, so a refusal or failure never names the host's user or paths.
fn for_app(e: &io::Error, prefix: &Path, home: &Path) -> io::Error {
    let mut roots: Vec<(PathBuf, &str)> = vec![(prefix.to_owned(), ""), (home.to_owned(), "~")];
    roots.extend(prefix.canonicalize().ok().map(|p| (p, "")));
    roots.extend(home.canonicalize().ok().map(|h| (h, "~")));
    // Longest first: the prefix usually lies in the home.
    roots.sort_by_key(|(r, _)| std::cmp::Reverse(r.as_os_str().len()));
    let mut message = e.to_string();
    for (root, with) in roots {
        let root = root.to_string_lossy();
        let root = root.trim_end_matches('/');
        if !root.is_empty() {
            message = message.replace(root, with);
        }
    }
    io::Error::new(e.kind(), message)
}

impl Host {
    /// Brings the app's view of data/system up to date, and binds in the app dirs of packages
    /// it shows for the first time (or reinstalled).
    fn refresh(&self) {
        let mut shown = self.shown.lock().unwrap_or_else(|e| e.into_inner());
        let seen = match super::system_view::write(
            &self.prefix,
            &self.package,
            &view_dir(&self.prefix, &self.package),
        ) {
            Ok(seen) => seen,
            Err(e) => {
                eprintln!("W/droiduin: the app's data/system not updated: {e}");
                return;
            }
        };
        let now: HashMap<String, u64> = seen
            .into_iter()
            .map(|p| (p.name, p.install_time_ms))
            .collect();
        for (name, time) in &now {
            if shown.get(name) != Some(time)
                && let Err(e) = super::attach_package(&self.prefix.root, &self.package, name)
            {
                eprintln!("W/droiduin: {name} not bound in: {e}");
            }
        }
        *shown = now;
    }

    /// The camera portal's PipeWire remote, when the app's camera answer is Allow.
    fn camera(&self) -> io::Result<OwnedFd> {
        let path = settings::permissions_path(&self.prefix.root);
        let permissions = Permissions::load(&path).map_err(io::Error::other)?;
        if permissions.grant(&self.package, Group::Camera) != Some(Grant::Allow) {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "the camera is not allowed",
            ));
        }
        let remote = crate::camera::portal::open_remote_on_bus()?;
        self.restricted(pipewire::Kind::Camera, remote)
    }

    /// What PipeWire may reach for the app, of `permissions`.
    fn pipewire_policy(&self, permissions: &Permissions) -> pipewire::Policy {
        let allowed = |g| permissions.grant(&self.package, g) == Some(Grant::Allow);
        pipewire::Policy {
            microphone: allowed(Group::Microphone),
            camera: allowed(Group::Camera),
        }
    }

    fn set_pipewire_policy(&self, permissions: &Permissions) {
        let policy = self.pipewire_policy(permissions);
        if let Some(gate) = &*self.pipewire.lock().unwrap_or_else(|e| e.into_inner()) {
            gate.set_policy(policy);
        }
    }

    /// The PipeWire connection on `fd`, restricted to `kind` and the app's permissions.
    fn restricted(&self, kind: pipewire::Kind, fd: OwnedFd) -> io::Result<OwnedFd> {
        let mut gate = self.pipewire.lock().unwrap_or_else(|e| e.into_inner());
        if gate.as_ref().is_none_or(pipewire::Gate::is_dead) {
            let path = settings::permissions_path(&self.prefix.root);
            let permissions = Permissions::load(&path).map_err(io::Error::other)?;
            let policy = self.pipewire_policy(&permissions);
            *gate = Some(pipewire::Gate::start(&self.package, policy).map_err(io::Error::other)?);
        }
        gate.as_ref().map_or_else(
            || Err(io::Error::other("no PipeWire gate")),
            |g| g.open(kind, fd),
        )
    }

    /// `e` as the app is told it ([`for_app`]).
    fn for_app(&self, e: &io::Error) -> io::Error {
        let home = env::var_os("HOME").map(PathBuf::from).unwrap_or_default();
        for_app(e, &self.prefix.root, &home)
    }

    fn prop(&self, name: &str) -> Option<&str> {
        self.props
            .iter()
            .find(|(k, _)| k == name)
            .map(|(_, v)| v.as_str())
    }

    /// Answers `request`: the values to reply with after `ok`.
    fn handle(&self, request: &[String]) -> io::Result<Vec<String>> {
        let strs: Vec<&str> = request.iter().map(String::as_str).collect();
        match strs[..] {
            [
                "pick",
                kind,
                multiple,
                write,
                title,
                name,
                initial,
                ref mime_types @ ..,
            ] => {
                let kind = file_chooser::Kind::from_key(kind)
                    .ok_or_else(|| io::Error::other("unknown file chooser kind"))?;
                self.pick(
                    file_chooser::Request {
                        kind,
                        multiple: multiple == "multiple",
                        title: title.to_owned(),
                        name: name.to_owned(),
                        mime_types: mime_types.iter().map(|m| (*m).to_owned()).collect(),
                        current_folder: None,
                    },
                    Some(Path::new(initial)).filter(|p| p.is_absolute()),
                    write == "write",
                )
            }
            ["link-handler", uri] => {
                if !openable(uri) {
                    return Err(io::Error::new(
                        io::ErrorKind::PermissionDenied,
                        "not a URI scheme that opens on the host",
                    ));
                }
                let found = links::desktop_opens(uri, &self.package, &self.prefix);
                Ok(vec![if found { "yes" } else { "no" }.to_owned()])
            }
            ["print-present"] => {
                let present = crate::print::present_on_bus().unwrap_or(false);
                Ok(vec![if present { "yes" } else { "no" }.to_owned()])
            }
            ["print-prepare", title] => {
                Ok(crate::print::prepare_on_bus(title)?.unwrap_or_default())
            }
            ["print", title, token, path] => {
                let token: u32 = token
                    .parse()
                    .map_err(|_| io::Error::other("malformed print token"))?;
                let pdf = self.own_pdf(Path::new(path))?;
                let printed = crate::print::print_on_bus(title, pdf.as_fd(), token)?;
                Ok(vec![
                    if printed { "printed" } else { "cancelled" }.to_owned(),
                ])
            }
            ["camera-present"] => {
                let present = crate::camera::portal::present_on_bus().unwrap_or(false);
                Ok(vec![if present { "yes" } else { "no" }.to_owned()])
            }
            ["persist-document", path, kind, write] => {
                self.persist(Path::new(path), kind == "tree", write == "write")?;
                Ok(Vec::new())
            }
            ["install", ref args @ ..] if !args.is_empty() => {
                let (confirm, paths) = match args {
                    ["--confirm", paths @ ..] => (true, paths),
                    paths => (false, paths),
                };
                let apks = paths
                    .iter()
                    .map(|p| self.own_file(Path::new(p)))
                    .collect::<io::Result<Vec<_>>>()?;
                // The install binds the new package's dir into this app's sandbox, as into
                // every running app's that sees it.
                let package = crate::install::install_for(&self.package, &apks, confirm)
                    .map_err(|e| io::Error::new(io::ErrorKind::PermissionDenied, e.to_string()))?;
                Ok(vec![package])
            }
            ["uninstall", package] => {
                crate::install::uninstall_for(&self.package, package)
                    .map_err(|e| io::Error::new(io::ErrorKind::PermissionDenied, e.to_string()))?;
                Ok(Vec::new())
            }
            ["ask", group] => {
                let group =
                    Group::from_key(group).ok_or_else(|| io::Error::other("unknown group"))?;
                let answer = crate::consent::ask_permission(&self.prefix, &self.package, group)?;
                Ok(answer.map(|a| a.key().to_owned()).into_iter().collect())
            }
            ["choose-account", ref args @ ..] => {
                let request = crate::consent::AccountRequest::from_args(args)
                    .ok_or_else(|| io::Error::other("malformed account request"))?;
                crate::consent::choose_account(&self.prefix, &self.package, &request)
                    .map(|c| c.values())
            }
            ["account-added", kind, name] => {
                let made = crate::consent::account_added(&self.prefix, &self.package, kind, name)?;
                Ok(vec![if made { "yes" } else { "no" }.to_owned()])
            }
            ["grant-credentials", kind, name, token_type] => {
                let granted = crate::consent::grant_credentials(
                    &self.prefix,
                    &self.package,
                    kind,
                    name,
                    token_type,
                )?;
                Ok(vec![if granted { "yes" } else { "no" }.to_owned()])
            }
            ["vpn-prepare"] => Ok(yes(vpn::prepare(&self.prefix, &self.package)?)),
            ["vpn-confirm"] => Ok(yes(vpn::confirm(&self.prefix, &self.package)?)),
            ["vpn-installed", package] => {
                Ok(yes(vpn::installed(&self.prefix, &self.package, package)?))
            }
            ["vpn-wait"] => Ok(vec![vpn::wait()?.to_owned()]),
            ["pin-shortcut", id] => {
                let pinned = crate::consent::pin_shortcut(&self.prefix, &self.package, id)?;
                Ok(vec![if pinned { "yes" } else { "no" }.to_owned()])
            }
            ["autofill-service", class] => {
                let set = crate::consent::set_autofill_service(&self.prefix, &self.package, class)?;
                Ok(vec![if set { "yes" } else { "no" }.to_owned()])
            }
            ["autofill-disable"] => {
                crate::consent::disable_autofill_service(&self.prefix, &self.package)?;
                Ok(Vec::new())
            }
            ["credential-provider", class] => {
                let on =
                    crate::consent::enable_credential_provider(&self.prefix, &self.package, class)?;
                Ok(vec![if on { "yes" } else { "no" }.to_owned()])
            }
            ["credential-select", ref rest @ ..] => {
                let (kind, providers) = crate::credential_selector::parse_request(rest)
                    .ok_or_else(|| io::Error::other("bad credential-select request"))?;
                let picked = crate::credential_selector::select(
                    &self.prefix,
                    &self.package,
                    kind,
                    &providers,
                )?;
                Ok(picked.map_or_else(Vec::new, |(p, e)| vec![p.to_string(), e.to_string()]))
            }
            ["choose-activity", action, ref labels @ ..] => {
                let labels: Vec<String> = labels.iter().map(|l| (*l).to_owned()).collect();
                let picked =
                    crate::consent::choose_activity(&self.prefix, &self.package, action, &labels)?;
                Ok(picked.map_or_else(Vec::new, |i| vec![i.to_string()]))
            }
            ["system-view"] => Ok(Vec::new()),
            ["dialog-parent", handle] => {
                if !crate::parent_window::set(handle) {
                    return Err(io::Error::other("not a window handle"));
                }
                Ok(Vec::new())
            }
            ["permission-definition", permission] => Ok(crate::natives::permissions::definition(
                &self.prefix,
                &self.package,
                permission,
            )
            .map(|(protection, same)| {
                vec![
                    protection.to_string(),
                    if same { "same" } else { "other" }.to_owned(),
                ]
            })
            .unwrap_or_default()),
            ["pinned-shortcuts"] => {
                let data_home =
                    crate::desktop::data_home().map_err(|e| io::Error::other(e.to_string()))?;
                Ok(crate::pinned_shortcuts::ids(&data_home, &self.package))
            }
            ["mpris-art", generation] => {
                let run_dir = super::run_dir(&self.prefix.root, &self.package);
                let path =
                    crate::mpris::host_art(&self.prefix, &self.package, &run_dir, generation)?;
                Ok(vec![path.to_string_lossy().into_owned()])
            }
            ["release-document", path] => {
                settings::update_permissions(
                    &settings::permissions_path(&self.prefix.root),
                    |p| {
                        p.release_document(&self.package, Path::new(path));
                    },
                )?;
                Ok(Vec::new())
            }
            _ => self.handle_simple(&strs).map(|()| Vec::new()),
        }
    }

    /// `path` (as the app sees it) on the host, when it is a file of the app's own: in its
    /// data dir or app dir, symlinks resolved.
    fn own_file(&self, path: &Path) -> io::Result<PathBuf> {
        let root = self.prefix.root.canonicalize()?;
        let host = match path.strip_prefix("/data") {
            Ok(rest) if !path.starts_with(&root) => root.join("data").join(rest),
            _ => path.to_owned(),
        };
        let host = host.canonicalize()?;
        let own = [
            root.join("data/data").join(&self.package),
            root.join("data/app").join(&self.package),
        ];
        match host.is_file() && own.iter().any(|d| host.starts_with(d)) {
            true => Ok(host),
            false => Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "not a file of the app's own",
            )),
        }
    }

    /// The app's own PDF at `path` ([`Host::own_file`]), opened: without following a symlink,
    /// and still that file and a PDF once open, so the app can't swap it meanwhile.
    fn own_pdf(&self, path: &Path) -> io::Result<File> {
        let host = self.own_file(path)?;
        let file = File::options()
            .read(true)
            .custom_flags(libc::O_NOFOLLOW)
            .open(&host)?;
        let opened = fs::read_link(format!("/proc/self/fd/{}", file.as_raw_fd()))?;
        let mut magic = [0; 5];
        let pdf = file.read_exact_at(&mut magic, 0).is_ok() && &magic == b"%PDF-";
        match opened == host && pdf {
            true => Ok(file),
            false => Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "not a PDF of the app's own",
            )),
        }
    }

    /// Shows the file chooser, binds what the user picked into the sandbox, and remembers it
    /// for `persist-document`. Each pick's host path and path in the sandbox.
    fn pick(
        &self,
        mut request: file_chooser::Request,
        initial: Option<&Path>,
        write: bool,
    ) -> io::Result<Vec<String>> {
        // Only for where the chooser opens: never a reason not to show it.
        let permissions =
            Permissions::load(&settings::permissions_path(&self.prefix.root)).unwrap_or_default();
        let kept = permissions.documents(&self.package);
        let initial = initial.and_then(|p| {
            let picked = self.picked.lock().unwrap_or_else(|e| e.into_inner());
            file_chooser::granted(p, picked.iter().chain(kept))
        });
        request.current_folder = file_chooser::start_folder(
            request.kind,
            &request.mime_types,
            initial.as_deref(),
            kept,
            &super::shared_storage(&self.prefix.root, &self.package, &permissions),
        );
        let paths = file_chooser::choose(&request)?;
        if paths.is_empty() {
            return Ok(Vec::new());
        }
        let wanted: Vec<(PathBuf, bool)> = paths.iter().map(|p| (p.clone(), write)).collect();
        let inside = super::attach(&self.prefix.root, &self.package, &wanted)?;
        let mut out = Vec::new();
        let mut picked = self.picked.lock().unwrap_or_else(|e| e.into_inner());
        for (path, inside) in paths.into_iter().zip(inside) {
            if inside.as_os_str().is_empty() {
                continue;
            }
            out.push(path.display().to_string());
            out.push(inside.display().to_string());
            picked.push(DocumentGrant {
                path,
                tree: request.kind == file_chooser::Kind::Tree,
                write,
                time_ms: 0,
            });
        }
        Ok(out)
    }

    /// Keeps a grant the app holds: picked in this run, or kept already; never wider.
    fn persist(&self, path: &Path, tree: bool, write: bool) -> io::Result<()> {
        let permissions = settings::permissions_path(&self.prefix.root);
        let held = |g: &DocumentGrant| g.path == path && g.tree == tree && (g.write || !write);
        let picked = self
            .picked
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .iter()
            .any(held);
        let mut refused = false;
        settings::update_permissions(&permissions, |p| {
            if !picked && !p.documents(&self.package).iter().any(held) {
                refused = true;
                return;
            }
            p.persist_document(
                &self.package,
                DocumentGrant {
                    path: path.to_owned(),
                    tree,
                    write,
                    time_ms: now_ms(),
                },
            );
        })?;
        match refused {
            true => Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "not picked by the user",
            )),
            false => Ok(()),
        }
    }

    /// Whether the app sees installed package `package` (`crate::visibility`).
    fn sees(&self, package: &str) -> io::Result<bool> {
        Ok(crate::visibility::visible(&self.prefix, &self.package)?
            .iter()
            .any(|p| p.name == package))
    }

    fn handle_simple(&self, strs: &[&str]) -> io::Result<()> {
        let refuse = |why: &str| {
            Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                why.to_owned(),
            ))
        };
        let permissions = settings::permissions_path(&self.prefix.root);
        match strs[..] {
            ["desktop-entry"] => {
                let status = Command::new(crate::self_exe()?)
                    .args(["desktop-entry", &self.package])
                    .status()?;
                match status.success() {
                    true => Ok(()),
                    false => Err(io::Error::other(format!("desktop-entry: {status}"))),
                }
            }
            // The prefix's encoder cache is stale: probe and write it outside the sandbox.
            // Nothing comes from the app, so it can't change what other apps are told.
            ["media-codecs"] => crate::ffmpeg::encoder_cache::probe_in_helper(&self.prefix.root),
            ["open", uri] => {
                if !openable(uri) {
                    return refuse("not a URI that opens on the host");
                }
                match self.prop("droiduin.xdg_open") {
                    Some(stand_in) => detach(stand_in, &[uri]),
                    None => {
                        open_uri::open(uri);
                        Ok(())
                    }
                }
            }
            ["launch", package] => {
                if !self.sees(package)? {
                    return refuse("not an installed package the app sees");
                }
                let droiduin = crate::self_exe()?;
                let droiduin = droiduin
                    .to_str()
                    .ok_or_else(|| io::Error::other("exe path"))?;
                detach(droiduin, &["run", "--log", package])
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
                let target_sdk =
                    system::index::Index::read(&self.prefix.app_dir(&self.package)).target_sdk;
                let mut refused = None;
                settings::update_permissions(&permissions, |p| {
                    let current = p.grant(&self.package, group);
                    if !group.choices().contains(&answer) && answer != Grant::DenyFixed {
                        refused = Some("not an answer for this group");
                    } else if !may_store(group, current, answer, p.new_requests, target_sdk) {
                        refused = Some("that answer comes from the user");
                    } else {
                        p.set_grant(&self.package, group, Some(answer));
                    }
                })?;
                refused.map_or(Ok(()), refuse)
            }
            ["locales", tags] => {
                let tags = settings::parse_locale_tags(tags)
                    .ok_or_else(|| io::Error::other("malformed language tags"))?;
                settings::update_permissions(&permissions, |p| {
                    p.apps.entry(self.package.clone()).or_default().locales = tags
                })
                .map(drop)
            }
            ["locale-config", ref tags @ ..] if tags.len() <= 1 => {
                let tags = match tags.first() {
                    Some(t) => Some(
                        settings::parse_locale_tags(t)
                            .ok_or_else(|| io::Error::other("malformed language tags"))?,
                    ),
                    None => None,
                };
                settings::update_permissions(&permissions, |p| {
                    p.apps
                        .entry(self.package.clone())
                        .or_default()
                        .locale_config = tags
                })
                .map(drop)
            }
            ["window", mode] => {
                let mode = match mode {
                    "default" => None,
                    m => Some(
                        settings::SizeMode::from_key(m)
                            .ok_or_else(|| io::Error::other("not a window size mode"))?,
                    ),
                };
                settings::update_permissions(&permissions, |p| {
                    p.apps.entry(self.package.clone()).or_default().window = mode
                })
                .map(drop)
            }
            ["touch-input", on @ ("true" | "false")] => {
                settings::update_permissions(&permissions, |p| {
                    p.apps.entry(self.package.clone()).or_default().touch_input = on == "true"
                })
                .map(drop)
            }
            [key @ ("key-mapping" | "key-hints"), on @ ("true" | "false")] => {
                let on = on == "true";
                settings::update_permissions(&permissions, |p| {
                    let app = p.apps.entry(self.package.clone()).or_default();
                    if key == "key-mapping" {
                        app.key_mapping = on;
                    } else {
                        app.key_hints = on;
                    }
                })
                .map(drop)
            }
            ["key-layout", layout] => {
                let layout = settings::KeyLayout::parse(layout)
                    .ok_or_else(|| io::Error::other("not a key layout"))?;
                settings::update_permissions(&permissions, |p| {
                    p.apps.entry(self.package.clone()).or_default().key_layout = Some(layout)
                })
                .map(drop)
            }
            ["access", group] => {
                let group =
                    Group::from_key(group).ok_or_else(|| io::Error::other("unknown group"))?;
                AccessLog::record(
                    &settings::access_log_path(&self.prefix.root),
                    &self.package,
                    group,
                    now_ms(),
                )
            }
            _ => refuse("unknown request"),
        }
    }

    /// An app's `Settings.System` write. Only System: Global and Secure are the system's
    /// (`WRITE_SECURE_SETTINGS`, which no app holds; the framework refuses them too), and
    /// hold what decides for every app, such as the text-to-speech engine that hears what
    /// they speak.
    fn put(&self, ns: &str, key: &str, value: Option<&str>) -> io::Result<()> {
        let ns = Some(Namespace::System)
            .filter(|n| n.name() == ns)
            .ok_or_else(|| {
                io::Error::new(
                    io::ErrorKind::PermissionDenied,
                    "not a settings namespace apps write (System)",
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

/// Whether the app may store `answer` for `group` itself, without the user (who answers in
/// the dialog, [`crate::consent`]), its stored answer being `current`: an answer that grants
/// no more than it holds (Allow, then Allow privately, then denials), never undoing a
/// denial for good; or, for a group not answered yet, the one it gets without being asked
/// (`Group::unasked_grant`).
fn may_store(
    group: Group,
    current: Option<Grant>,
    answer: Grant,
    default: NewRequests,
    target_sdk: u32,
) -> bool {
    let level = |g: Option<Grant>| match g {
        Some(Grant::Allow) => 2,
        Some(Grant::Private) => 1,
        _ => 0,
    };
    if current == Some(Grant::DenyFixed) {
        return answer == Grant::DenyFixed;
    }
    if level(Some(answer)) <= level(current) {
        return true;
    }
    if current.is_some() {
        return false;
    }
    group.unasked_grant(default, target_sdk) == Some(answer)
}

fn now_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64)
}

/// Starts `program` detached on the host, without the app's activation token, and reaps it.
/// Whether the app may open `uri` with the desktop's opener: its scheme is well formed
/// (RFC 3986: a letter, then letters, digits, `+`, `-` or `.`, so it never reads as an
/// option) and names neither local data (`file`, `content`, `android.resource`) nor a
/// script (`javascript`, `data`). The framework's `HostIntents` sends only these.
fn openable(uri: &str) -> bool {
    let Some((scheme, _)) = uri.split_once(':') else {
        return false;
    };
    let mut chars = scheme.chars();
    let well_formed = chars.next().is_some_and(|c| c.is_ascii_alphabetic())
        && chars.all(|c| c.is_ascii_alphanumeric() || "+-.".contains(c));
    let local = ["file", "content", "android.resource", "javascript", "data"]
        .iter()
        .any(|s| s.eq_ignore_ascii_case(scheme));
    well_formed && !local
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn errors_for_the_app_name_no_host_path() {
        let e = |m: &str| io::Error::new(io::ErrorKind::NotFound, m.to_owned());
        let (prefix, home) = (Path::new("/h/u/.droiduin/"), Path::new("/h/u"));
        let told = for_app(
            &e("/h/u/.droiduin/data/app/p/base.apk: bad; /h/u/x/droiduin-system: missing"),
            prefix,
            home,
        );
        assert_eq!(told.kind(), io::ErrorKind::NotFound);
        assert_eq!(
            told.to_string(),
            "/data/app/p/base.apk: bad; ~/x/droiduin-system: missing"
        );
        assert_eq!(for_app(&e("refused"), prefix, home).to_string(), "refused");
    }

    /// Native code skipping the framework's `SecurityException`: a Secure write (the
    /// text-to-speech engine every app's speech goes to) is refused, a System one stored.
    #[test]
    fn apps_write_system_settings_only() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/host-settings")
            .join(std::process::id().to_string());
        let _ = fs::remove_dir_all(&root);
        fs::create_dir_all(root.join("data/system")).unwrap();
        let host = Host {
            package: "a.b".into(),
            prefix: Prefix { root: root.clone() },
            props: Vec::new(),
            picked: Mutex::new(Vec::new()),
            shown: Mutex::new(HashMap::new()),
            pipewire: Mutex::new(None),
        };
        for ns in ["secure", "global", "droiduin"] {
            let e = host.put(ns, "tts_default_synth", Some("a.b")).unwrap_err();
            assert_eq!(e.kind(), io::ErrorKind::PermissionDenied);
        }
        host.put("system", "screen_brightness", Some("9")).unwrap();
        let store = Store::load(&settings::store_path(&root)).unwrap();
        assert_eq!(store.get(Namespace::Secure, "tts_default_synth"), None);
        assert_eq!(store.get(Namespace::System, "screen_brightness"), Some("9"));
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn opens_any_scheme_but_local_data_and_scripts() {
        for uri in [
            "https://a.b/c",
            "mailto:x@y",
            "mihon://add-repo?u=1",
            "Tel:123",
            "a+b.c-d:e",
        ] {
            assert!(openable(uri), "{uri}");
        }
        for uri in [
            "file:///etc/passwd",
            "FILE:///x",
            "content://a/b",
            "android.resource://p/1",
            "javascript:alert(1)",
            "data:text/html,x",
            "-x:y",
            "1a:b",
            ":x",
            "no-scheme",
            "a b:c",
        ] {
            assert!(!openable(uri), "{uri}");
        }
    }

    #[test]
    fn prints_only_pdfs_of_the_apps_own() {
        let root = env::temp_dir().join(format!("droiduin-own-pdf-{}", std::process::id()));
        let data = root.join("data/data/a.b/cache");
        let other = root.join("data/data/c.d");
        fs::create_dir_all(&data).unwrap();
        fs::create_dir_all(&other).unwrap();
        fs::write(data.join("doc.pdf"), b"%PDF-1.4\n").unwrap();
        fs::write(data.join("text.pdf"), b"hello").unwrap();
        fs::write(other.join("theirs.pdf"), b"%PDF-1.4\n").unwrap();
        std::os::unix::fs::symlink(other.join("theirs.pdf"), data.join("link.pdf")).unwrap();
        let host = Host {
            package: "a.b".into(),
            prefix: Prefix { root: root.clone() },
            props: Vec::new(),
            picked: Mutex::new(Vec::new()),
            shown: Mutex::new(HashMap::new()),
            pipewire: Mutex::new(None),
        };
        // As the sandboxed app names them, and as the host does.
        assert!(
            host.own_pdf(Path::new("/data/data/a.b/cache/doc.pdf"))
                .is_ok()
        );
        assert!(host.own_pdf(&data.join("doc.pdf")).is_ok());
        for refused in [
            "/data/data/a.b/cache/text.pdf",
            "/data/data/a.b/cache/link.pdf",
            "/data/data/c.d/theirs.pdf",
            "/data/data/a.b/cache/../../c.d/theirs.pdf",
            "/data/data/a.b/cache",
        ] {
            assert!(host.own_pdf(Path::new(refused)).is_err(), "{refused}");
        }
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn the_app_stores_no_grant_the_user_did_not_give() {
        use Grant::*;
        let (ask, private) = (NewRequests::Ask, NewRequests::AllowPrivately);
        let cam = Group::Camera;
        // Raising: only from the dialog.
        assert!(!may_store(cam, None, Allow, ask, 34));
        assert!(!may_store(cam, None, Private, ask, 34));
        assert!(!may_store(cam, Some(Deny), Private, private, 34));
        assert!(!may_store(cam, Some(Private), Allow, private, 34));
        assert!(!may_store(Group::Storage, None, Allow, private, 34));
        // Taking back, and denying.
        assert!(may_store(cam, Some(Allow), Private, ask, 34));
        assert!(may_store(cam, Some(Private), Deny, ask, 34));
        assert!(may_store(cam, None, Deny, ask, 34));
        assert!(may_store(cam, Some(Deny), DenyFixed, ask, 34));
        // A denial for good stays.
        assert!(!may_store(cam, Some(DenyFixed), Deny, ask, 34));
        // What a group not answered yet gets without asking.
        assert!(may_store(cam, None, Private, private, 34));
        assert!(may_store(Group::Notifications, None, Allow, private, 34));
        assert!(may_store(cam, None, DenyFixed, NewRequests::Deny, 34));
        assert!(may_store(cam, None, Private, ask, 22));
        assert!(!may_store(cam, None, Allow, ask, 22));
        assert!(may_store(Group::Notifications, None, Allow, ask, 32));
        assert!(!may_store(Group::Notifications, None, Allow, ask, 33));
    }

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

    #[test]
    fn taking_network_access_back_narrows() {
        let dirs = UserDirs::default();
        let mut p = Permissions::default();
        let launched = Opened::of(&p, "a.b", &dirs);
        p.apps.entry("a.b".into()).or_default().network_off = true;
        let off = Opened::of(&p, "a.b", &dirs);
        assert!(launched.narrowed_by(&off));
        // Given back (or block rules changed): the app goes on.
        assert!(!off.narrowed_by(&launched));
        p.blocked = settings::firewall::parse_rules("192.0.2.0/24");
        assert!(!off.narrowed_by(&Opened::of(&p, "a.b", &dirs)));
    }
}
