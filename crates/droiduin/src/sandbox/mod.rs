//! The app sandbox of `droiduin run`, on by default; an app with "Full access" (the hub's
//! per-app switch, `full_access` in `permissions.toml`) only gets the Android paths.
//!
//! Processes of a sandboxed run:
//! - `droiduin sandbox-host` ([`host`]), started first and outside everything: it owns the
//!   real bus connections behind the D-Bus filter (`crate::dbus_proxy`), and does on the
//!   app's behalf, checked, the few things that need the host: writing settings and
//!   permission answers (the prefix's `data/system` is the app's own read-only view inside,
//!   [`system_view`], which the host keeps current), desktop entries,
//!   opening a URI or the hub. It stops the app when a permission the sandbox was built
//!   from is taken back.
//! - the `run` process itself, which gives the app a Wayland socket of its own with a
//!   security context (`system::security_context`), enters new user, mount, PID, IPC and
//!   UTS namespaces, builds the view ([`mounts`]), then waits: it forwards signals, and binds files that later "open
//!   with" runs pass in (a socket only host processes reach, `<run dir>.attach`), and
//!   serves the network broker ([`net`]), which makes the app's sockets.
//! - PID 1 of the namespace: mounts a fresh `/proc` in the view, enters the app's network
//!   namespace (and shows it in the view's `/sys`), and becomes the supervisor of
//!   the app's processes (`crate::supervisor`), which never pivots and is not dumpable (an
//!   app process could otherwise trace it, and it still sees the host).
//! - each app process (the main one is PID 2): pivots into the view (working dir `/`), seals
//!   it, becomes dumpable again, forks its WebView launcher, leaves its mount table (the
//!   view stays its root, but the kernel lists it no mounts, which would name the host's
//!   paths: `mounts::leave_table`), names its program Android's `/system/bin/app_process64`
//!   to the kernel ([`app_process`]), leaves the terminal's session, sets no-new-privileges,
//!   closes inherited directory descriptors and points those of the host's files (the
//!   prefix's lock files) at `/dev/null`, drops its capabilities, installs the syscall
//!   filter ([`syscalls`]), and returns to `run` to start its VM.
//! - each app process's WebView launcher (`crate::webview::launcher`): a fork that enters
//!   the sandbox the same way but keeps its mount table, in a user namespace of its own (the
//!   app can't trace it or read its `/proc` files), and starts the process's WebView helper
//!   when asked: a process that left its mount table can't create the user namespaces
//!   Chromium's sandbox is made of.
//! - an isolated service's process (`android:isolatedProcess`; PID 1 of PID, network and IPC
//!   namespaces of its own, `crate::supervisor`) first gets its broker connection from the
//!   host process (`binder <uid>`, the isolated uid droiduin-system gave it), then does what
//!   an app process does (without a WebView launcher: a WebView there would run without
//!   Chromium's sandbox and load no remote page) in a view without the app's data dir (an
//!   empty one in its place),
//!   shared storage, the per-run and runtime dirs (the host socket, bus proxies, display
//!   sockets) and the app's `/tmp` and `/dev/shm`, with the app dir read-only and its own
//!   `/proc`; it has no network (`lo` alone, down) and never meets the network broker. That
//!   is Android's boundary: the app's files and components are reached only through the
//!   binder it was bound with. Without a sandbox it is only a process of its own.
//!
//! The view shows the host's dirs read-only and hides the home, `/root`, `/mnt`, `/media`,
//! `/boot`, `/srv`, `/run` (but the resolver), `/tmp` ([`HIDDEN`]), the prefix (but this
//! app's dirs) and most of `/dev` (no sound devices); of `/etc`, `/var`, `/opt` and `/sys`
//! it shows only what apps use ([`exposed`]: no machine or user ids, package database, logs,
//! services, firmware or hardware serials), with a cgroup namespace of the app's own; an
//! app process writes only what is bound back writable (its data dir, storage and cache),
//! its own `/tmp` and `/dev/shm`, device nodes and its sockets; its `/etc` files
//! that name the machine or the user are its own ([`identity`]). Audio and cameras come only
//! through PipeWire connections the host process restricts to what the app's permissions
//! allow ([`pipewire`]); the daemon's own socket and PulseAudio's stay hidden. The display
//! is a socket of the app's own with a security context; the desktop's own socket is bound
//! only where the compositor has no security contexts. The per-run dir ([`run_dir`]) holds
//! the proxy sockets, which the bus environment variables point at, the host socket
//! (`DROIDUIN_HOST_SOCKET`), the display socket, and `docs/<n>/<name>` (the dir itself
//! read-only to the app):
//! "open with" files, each bound in alone, with the intent's URI rewritten to it (Flatpak's
//! document portal does the same). Files and folders the app gets from the desktop's file
//! chooser are bound there the same way: at pick time by the waiting `run` (the host process
//! asks it), and at later launches from the grants the app kept (`settings::DocumentGrant`),
//! read-only unless the grant allows writing. Only what was picked is bound, never its
//! folder.
//!
//! The app's network interfaces are its own ([`net`]): `lo` and a `wlan0` mirroring the
//! host's default link, while its sockets are made on the host by `run`'s broker, which keeps
//! the host's own services out of reach. Its host name is Android's (`localhost`, in a UTS
//! namespace of its own), and its `/etc/hosts`, `/etc/hostname` and resolv.conf name neither
//! the machine nor its networks' search domains.
//!
//! The per-run dir and the attach socket are keyed by prefix and package, so runs of one
//! package from two prefixes (a test run beside the desktop's app) keep their own sockets and
//! host process; within a prefix, one run per package (`prefix::instance`) owns them and
//! empties a previous run's dir at start.
//!
//! Shared storage follows the storage permission: Allow shows `data/media/0` with the
//! mapped host folders over `Download`, `Pictures`, ...; anything else an app-only
//! `data/media/private/<pkg>`. The app's own dirs ([`OWN_DIRS`]: `Android/data/<pkg>`,
//! `Android/obb/<pkg>`, `Android/media/<pkg>`) stay in `data/media/0` in every mode, so they
//! outlive a change of the permission. Other apps' are hidden, but for the `Android/media`
//! dirs of apps with storage Allow, which an app with storage Allow sees as on Android (those
//! there and allowed when it starts). Either storage gets Android's standard folders on first use, and where the Android paths are
//! mapped the app is told those, not the prefix's ([`paths`]). The view shows it only at
//! Android's storage paths (`/storage/emulated/0`, `/sdcard`); `/data/media` is closed, as
//! on Android 11 and later.
//!
//! The sandbox fails closed: when it can't be set up (no unprivileged user namespaces, a
//! kernel that can't hide the host's network interfaces, any step of building the view), an
//! app without Full access is not started ([`refusal`]: `run` exits with that error and
//! records it as the app's last exit for the hub), and `data/system/sandbox_status` tells the
//! hub why. An app with Full access runs on the host when even the Android paths can't be
//! mapped, as with `DROIDUIN_NO_USERNS=1` (tests): with a warning, no-new-privileges and the
//! syscall filter, the `run` process supervising its processes, and the framework mapping
//! storage from properties (`droiduin.storage`, `droiduin.storage.<Folder>`).

mod app_process;
pub(crate) mod confine;
mod enter;
mod exposed;
mod host;
mod identity;
mod mounts;
pub(crate) mod net;
pub(crate) mod paths;
mod pipewire;
mod relay;
mod request;
mod syscalls;
mod system_view;
mod tzdata;

use std::{
    env, fs,
    io::{self, Write as _},
    os::{
        fd::{AsRawFd as _, OwnedFd},
        unix::{fs::DirBuilderExt as _, net::UnixListener},
    },
    path::{Path, PathBuf},
};

pub(crate) use host::run as host_main;
use prefix::Prefix;
use request::{answer_fd, answer_fd_values, receive, send};
pub(crate) use request::{
    host_socket, request, request_fd, request_fd_values, request_values, request_within,
};
use settings::{Folder, Grant, Group, Permissions, UserDirs};

use crate::{
    dbus_proxy::Bus,
    launch,
    supervisor::{self, Isolated, Isolation, Role},
};

/// Dirs of shared storage where each app has one of its own (`<dir>/<pkg>`), kept in
/// `data/media/0` whatever the storage permission, and dropped with the app.
pub(crate) const OWN_DIRS: [&str; 3] = ["Android/data", "Android/obb", MEDIA_DIR];

/// The one of [`OWN_DIRS`] whose dirs apps with storage Allow show each other.
const MEDIA_DIR: &str = "Android/media";

/// The app's own cache dir in its app dir (`XDG_CACHE_HOME`: shader caches and the like).
pub(crate) const APP_CACHE: &str = "host-cache";

/// Host directories a sandboxed view covers with an empty tmpfs, besides the home and the
/// prefix: other users' homes (root's too: some distros leave it readable), mounted disks,
/// the runtime dirs, and what apps have no use for: the boot files and server data. (`/etc`,
/// `/var`, `/opt` and `/sys` keep only what apps use: `exposed`.)
const HIDDEN: [&str; 8] = [
    "/home",
    "/root",
    "/mnt",
    "/media",
    "/boot",
    "/srv",
    "/run/media",
    "/run",
];

/// Dirs a sandboxed app may pass through but not list ([`mounts::View::unlisted`]): `/home`
/// (its entries name the machine's users), and of `/data` those whose entries name the
/// installed apps, as Android's modes keep an app from listing them (AOSP init.rc and vold:
/// `/data`, `/data/data`, `/data/app` and `/data/user/0` are 0771 and `/data/user` 0511, of
/// `system`; `/data/local` 0751 of `root`). Those the view lacks are skipped.
const UNLISTED: [&str; 6] = [
    "/home",
    "/data",
    "/data/data",
    "/data/user",
    "/data/app",
    "/data/local",
];

/// Moves what `package` stored as its own shared-storage dirs ([`OWN_DIRS`]) in its
/// host-library cache `cache` ([`APP_CACHE`]) into the prefix's shared storage `media`
/// (`data/media/0`), where Android keeps them.
///
/// Apps that scan their mount list for storage volumes took the cache's mount for one while
/// the list showed it (`crate::proc_view` leaves it out now) and stored paths in it. Once
/// moved, `cache/Android` links to `/storage/emulated/0/Android`, so those paths still lead
/// to the files in the view: an app that missed its stored dir would take the volume for
/// removed (Spotify then shuts down once and starts over on its volumes).
fn adopt_shared_storage(cache: &Path, media: &Path, package: &str) -> io::Result<()> {
    let dir = cache.join("Android");
    if !fs::symlink_metadata(&dir).is_ok_and(|m| m.is_dir()) {
        return Ok(());
    }
    for own in OWN_DIRS.map(|d| Path::new(d).join(package)) {
        merge_into(&cache.join(&own), &media.join(&own))?;
    }
    for own in OWN_DIRS {
        _ = fs::remove_dir(cache.join(own));
    }
    fs::remove_dir(&dir)?;
    std::os::unix::fs::symlink("/storage/emulated/0/Android", &dir)
}

/// Moves `from` (missing: nothing) to `to`, into what is there already. `from` is what the
/// app used: its entries replace those of the same name.
fn merge_into(from: &Path, to: &Path) -> io::Result<()> {
    let Ok(meta) = fs::symlink_metadata(from) else {
        return Ok(());
    };
    match fs::symlink_metadata(to) {
        Ok(have) if have.is_dir() && meta.is_dir() => {
            for entry in fs::read_dir(from)? {
                let entry = entry?;
                merge_into(&entry.path(), &to.join(entry.file_name()))?;
            }
            return fs::remove_dir(from);
        }
        Ok(have) if have.is_dir() => fs::remove_dir_all(to)?,
        Ok(_) if meta.is_dir() => fs::remove_file(to)?,
        Ok(_) => {}
        Err(_) => {
            if let Some(dir) = to.parent() {
                fs::create_dir_all(dir)?;
            }
        }
    }
    fs::rename(from, to)
}

/// Moves what `package` stored as its own [`MEDIA_DIR`] dir in its app-only storage, where
/// older versions kept it while the storage permission was not Allow, into the prefix's shared
/// storage (`media` is `data/media`). What is there already stays, and so does the app-only
/// file of the same name, where it is.
fn adopt_private_media(media: &Path, package: &str) -> io::Result<()> {
    let own = Path::new(MEDIA_DIR).join(package);
    let (private, shared) = (media.join("private").join(package), media.join("0"));
    if !private.join(&own).is_dir() {
        return Ok(());
    }
    if !unlinked(&private, &own) || !unlinked(&shared, &own) {
        return Err(io::Error::other("a symbolic link in its path"));
    }
    fs::create_dir_all(shared.join(MEDIA_DIR))?;
    move_missing(&private.join(&own), &shared.join(&own))
}

/// Whether no part of `rel` under `base` is a symbolic link: apps write there, and could
/// lead what `run` does on the host out of the prefix.
fn unlinked(base: &Path, rel: &Path) -> bool {
    rel.ancestors()
        .filter(|p| !p.as_os_str().is_empty())
        .all(|p| !base.join(p).is_symlink())
}

/// Moves `from` to `to`, or, where both are dirs, what `to` lacks into it.
fn move_missing(from: &Path, to: &Path) -> io::Result<()> {
    let Ok(have) = fs::symlink_metadata(to) else {
        return fs::rename(from, to);
    };
    if have.is_dir() && fs::symlink_metadata(from)?.is_dir() {
        for entry in fs::read_dir(from)? {
            let entry = entry?;
            move_missing(&entry.path(), &to.join(entry.file_name()))?;
        }
        // Not empty when something of the same name stayed.
        _ = fs::remove_dir(from);
    }
    Ok(())
}

/// The [`MEDIA_DIR`] dirs in shared storage `media0` that `package` sees beside its own when
/// its storage permission is Allow (relative): those of the other apps with that answer.
/// Another app's stays hidden: Allow privately promises that no other app sees its storage.
fn shared_media(media0: &Path, package: &str, permissions: &Permissions) -> Vec<PathBuf> {
    let dir = Path::new(MEDIA_DIR);
    if !unlinked(media0, dir) {
        return Vec::new();
    }
    fs::read_dir(media0.join(dir))
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| e.file_type().is_ok_and(|t| t.is_dir()))
        .filter_map(|e| e.file_name().into_string().ok())
        .filter(|other| {
            other != package && permissions.grant(other, Group::Storage) == Some(Grant::Allow)
        })
        .map(|other| dir.join(other))
        .collect()
}

/// Where a sandboxed app finds the host socket.
pub(crate) const HOST_SOCKET_ENV: &str = "DROIDUIN_HOST_SOCKET";

/// Bus addresses the sandbox replaces with proxies: variable, socket name, bus.
const PROXIED: [(&str, &str, Bus); 6] = [
    ("DBUS_SESSION_BUS_ADDRESS", "bus", Bus::Session),
    ("DBUS_SYSTEM_BUS_ADDRESS", "system_bus", Bus::System),
    ("AT_SPI_BUS_ADDRESS", "a11y_bus", Bus::Accessibility),
    (
        "DROIDUIN_NOTIFICATIONS_BUS",
        "notifications_bus",
        Bus::Session,
    ),
    ("DROIDUIN_MPRIS_BUS", "mpris_bus", Bus::Session),
    ("DROIDUIN_GEOCLUE_BUS", "geoclue_bus", Bus::System),
];

/// How the app runs.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Entered {
    Sandboxed,
    /// Full access: the Android paths, nothing hidden.
    FullAccess,
    /// No namespaces at all.
    Host,
}

/// What `run` adds to the view.
pub(crate) struct Setup<'a> {
    /// Host paths the process reads (framework, APK, ...).
    pub ro: Vec<PathBuf>,
    /// The JDK and the framework dir the VM runs, shown at Android's paths
    /// ([`paths::JDK`], [`paths::FRAMEWORK`]).
    pub jdk: &'a Path,
    pub framework: &'a Path,
    /// The app's Android user name (`u0_a<n>`), which `/etc/passwd` gives its uid.
    pub user: &'a str,
    /// The VM options, for the host's openers (`droiduin.xdg_open`, `droiduin.hub`,
    /// `droiduin.desktop_settings`) and paths they name.
    pub vm_opts: &'a [String],
    pub headless: bool,
    /// The app's process names, main first (`crate::supervisor`).
    pub processes: &'a [String],
    /// The index of the process to start first.
    pub first: usize,
    /// Whether it starts for another app's component (`run --background`), not for the user.
    pub background: bool,
    /// The isolated process to start first instead (`run --background --isolated`).
    pub isolated: Option<Isolated>,
    /// The launch socket, which the supervisor serves while no main process runs.
    pub listener: Option<&'a prefix::instance::Primary>,
    /// Whether the app's manifest declares the INTERNET permission (its IPv4/IPv6 sockets,
    /// `net`), which it holds unless the user took its network access away.
    pub internet: bool,
}

/// One app's sandbox, from its permissions at launch.
pub(crate) struct Sandbox {
    package: String,
    prefix: PathBuf,
    full_access: bool,
    permissions: Permissions,
    run_dir: PathBuf,
    attach: PathBuf,
    /// Files to bind at launch: "open with" files and kept document grants.
    docs: Vec<Doc>,
}

/// A host file or folder bound alone into the sandbox.
struct Doc {
    src: PathBuf,
    /// Its path in the sandbox (in the per-run dir).
    dst: PathBuf,
    write: bool,
}

/// The paths the command line names, as the view binds them back ([`Sandbox::outputs`]).
#[derive(Default)]
struct Outputs {
    paths: Vec<PathBuf>,
    /// The files of `paths` created empty to be bound, removed after the run if still empty
    /// ([`Self::clean`]), so a run that wrote nothing leaves nothing (scripts check for them).
    created: Vec<PathBuf>,
}

impl Outputs {
    fn clean(&self) {
        for file in &self.created {
            if fs::metadata(file).is_ok_and(|m| m.is_file() && m.len() == 0) {
                let _ = fs::remove_file(file);
            }
        }
    }
}

/// The per-run dir of `package` run from `prefix`: `$XDG_RUNTIME_DIR/droiduin/<id>` (else
/// under a per-user dir in `/tmp`), `<id>` a hash of the prefix's canonical path and the
/// package. Runs of one package from two prefixes keep apart, and the sockets in it fit in
/// `sun_path` whatever the package name's length.
fn run_dir(prefix: &Path, package: &str) -> PathBuf {
    use std::os::unix::ffi::OsStringExt as _;
    let base = match env::var_os("XDG_RUNTIME_DIR").filter(|d| !d.is_empty()) {
        Some(dir) => PathBuf::from(dir).join("droiduin"),
        // SAFETY: getuid cannot fail.
        None => PathBuf::from(format!("/tmp/droiduin-{}", unsafe { libc::getuid() })),
    };
    let canonical = fs::canonicalize(prefix).unwrap_or_else(|_| prefix.to_owned());
    let mut key = canonical.into_os_string().into_vec();
    key.push(0);
    key.extend_from_slice(package.as_bytes());
    base.join(format!("{:012x}", crate::jvm::fnv1a(&key) >> 16))
}

/// Where the network brokers of every run of the user's record the sockets sandboxed apps
/// listen on (`net`): `/run/user/<uid>/droiduin-listening`, one place whatever a run's
/// runtime dir (a test's, a headless compositor's), else beside the per-run dirs. No
/// sandboxed app sees it.
fn listening_dir() -> PathBuf {
    // SAFETY: getuid cannot fail.
    let user = PathBuf::from(format!("/run/user/{}", unsafe { libc::getuid() }));
    match user.is_dir() {
        true => user.join("droiduin-listening"),
        false => run_dir(Path::new("/"), "").with_file_name("listening"),
    }
}

/// The socket of `package`'s waiting `run` from `prefix`, which binds files into its sandbox:
/// beside the per-run dir, which the app sees.
fn attach_socket(prefix: &Path, package: &str) -> PathBuf {
    run_dir(prefix, package).with_extension("attach")
}

/// Asks the waiting `run` of sandboxed `package` from `prefix` to bind each host path in
/// (read-write when its flag says so); returns each one's path in the sandbox, empty where
/// binding failed.
pub(crate) fn attach(
    prefix: &Path,
    package: &str,
    paths: &[(PathBuf, bool)],
) -> io::Result<Vec<PathBuf>> {
    let request: Vec<String> = paths
        .iter()
        .map(|(p, write)| match write {
            true => p.display().to_string(),
            false => format!("{READ_ONLY}{}", p.display()),
        })
        .collect();
    let reply = send(&attach_socket(prefix, package), &request)?;
    Ok(reply.split('\0').map(PathBuf::from).collect())
}

/// The host folder `package` sees as shared storage (`/sdcard`) under `prefix`, and the host
/// folders shown there as its shared folders (`Download`, ...; storage Allow only).
pub(crate) fn shared_storage(
    prefix: &Path,
    package: &str,
    permissions: &Permissions,
) -> (PathBuf, Vec<(&'static str, PathBuf)>) {
    if permissions.grant(package, Group::Storage) != Some(Grant::Allow) {
        return (prefix.join("data/media/private").join(package), Vec::new());
    }
    let dirs = UserDirs::load();
    let folders = Folder::ALL
        .into_iter()
        .filter_map(|f| Some((f.name(), dirs.resolve(f, &permissions.folder(f))?)))
        .collect();
    (prefix.join("data/media/0"), folders)
}

/// Marks an attach request's path as read-only (a path is absolute, so never starts so).
const READ_ONLY: &str = "ro:";
/// Marks an attach request for an installed package's app dir, bound at its own path.
const PACKAGE: &str = "pkg:";

/// Asks the waiting `run` of sandboxed `package` from `prefix` to bind the app dir of
/// installed package `other` in, read-only, at its own path (it became visible to the app).
/// Nothing to do when no sandboxed run answers.
fn attach_package(prefix: &Path, package: &str, other: &str) -> io::Result<()> {
    match send(
        &attach_socket(prefix, package),
        &[format!("{PACKAGE}{other}")],
    ) {
        Ok(reply) if reply.is_empty() => Err(io::Error::other(format!("{other} not bound in"))),
        _ => Ok(()),
    }
}

impl Sandbox {
    /// `prefix` must be canonical (the view binds parts of it at their paths).
    pub(crate) fn new(prefix: &Prefix, package: &str) -> io::Result<Sandbox> {
        let permissions = Permissions::load(&settings::permissions_path(&prefix.root))?;
        Ok(Sandbox {
            package: package.to_owned(),
            prefix: prefix.root.clone(),
            full_access: permissions.full_access(package),
            permissions,
            run_dir: run_dir(&prefix.root, package),
            attach: attach_socket(&prefix.root, package),
            docs: Vec::new(),
        })
    }

    fn sandboxed(&self) -> bool {
        !self.full_access && !no_userns()
    }

    /// For an app that already runs sandboxed: asks its `run` to bind the intent's files in
    /// and rewrites their URIs. False (intent untouched) when no sandboxed run answers.
    pub(crate) fn expose_running(&self, intent: &mut launch::Intent) -> bool {
        let paths = intent.file_paths();
        if paths.is_empty() || !self.sandboxed() {
            return false;
        }
        let request: Vec<String> = paths.iter().map(|p| p.display().to_string()).collect();
        let Ok(reply) = send(&self.attach, &request) else {
            return false;
        };
        let inside: Vec<PathBuf> = reply.split('\0').map(PathBuf::from).collect();
        intent.map_files(|p| {
            let i = paths.iter().position(|q| q == p)?;
            inside.get(i).filter(|q| !q.as_os_str().is_empty()).cloned()
        });
        true
    }

    /// For the app's first process: plans the intent's files for the sandbox and rewrites
    /// their URIs.
    pub(crate) fn expose(&mut self, intent: &mut launch::Intent) {
        if !self.sandboxed() {
            return;
        }
        intent.map_files(|p| self.plan_doc(p, true));
    }

    /// Plans binding host `src` in at launch; returns its path in the sandbox.
    fn plan_doc(&mut self, src: &Path, write: bool) -> Option<PathBuf> {
        let dst = self
            .run_dir
            .join("docs")
            .join(self.docs.len().to_string())
            .join(src.file_name()?);
        self.docs.push(Doc {
            src: src.to_owned(),
            dst: dst.clone(),
            write,
        });
        Some(dst)
    }

    /// For the app's first process: plans the files and folders the app kept from the file
    /// chooser (those that still exist). Returns each one's host path and path in the
    /// sandbox; nothing when the app won't run sandboxed (it sees host paths as they are).
    pub(crate) fn expose_documents(&mut self) -> Vec<(PathBuf, PathBuf)> {
        if !self.sandboxed() {
            return Vec::new();
        }
        let grants = self.permissions.documents(&self.package).to_vec();
        grants
            .into_iter()
            .filter(|g| match g.tree {
                true => g.path.is_dir(),
                false => g.path.is_file(),
            })
            .filter_map(|g| Some((g.path.clone(), self.plan_doc(&g.path, g.write)?)))
            .collect()
    }

    fn storage(&self) -> mounts::Storage {
        let media0 = self.prefix.join("data/media/0");
        let (root, folders) = shared_storage(&self.prefix, &self.package, &self.permissions);
        let hide_others = root == media0;
        mounts::Storage {
            hide_others,
            shown: match hide_others {
                true => shared_media(&media0, &self.package, &self.permissions),
                false => Vec::new(),
            },
            root,
            own: OWN_DIRS.map(|d| Path::new(d).join(&self.package)).to_vec(),
            folders,
            media0,
        }
    }

    /// VM options that map shared storage in the framework when there are no namespaces.
    pub(crate) fn storage_props(&self) -> Vec<String> {
        let s = self.storage();
        let mut props = Vec::new();
        if s.root != s.media0 {
            props.push(format!("-Ddroiduin.storage={}", s.root.display()));
        }
        for (name, host) in &s.folders {
            props.push(format!("-Ddroiduin.storage.{name}={}", host.display()));
        }
        props
    }

    /// Enters the sandbox (or the Android paths only, with Full access) and starts the app's
    /// processes under their supervisor. Returns in each app process with its role; the
    /// supervisor and the other processes of a sandboxed run never return. Without Full
    /// access, the [`refusal`] when the sandbox can't be set up: nothing of the app ran.
    /// Single-threaded callers only.
    pub(crate) fn enter(self, setup: Setup) -> Result<(Entered, Role), String> {
        let unconfined = |setup: &Setup| {
            supervisor::supervise(
                setup.processes,
                (setup.first, setup.background),
                setup.isolated.clone(),
                Isolation::None,
                setup.listener,
                |_| syscalls::confine_unsandboxed(),
            )
        };
        let host = |setup: &Setup| Ok((Entered::Host, unconfined(setup)));
        if let Err(e) = paths::default_folders(&self.prefix, &self.storage().root) {
            eprintln!("W/droiduin: shared storage folders: {e}");
        }
        if let Err(e) = adopt_private_media(&self.prefix.join("data/media"), &self.package) {
            eprintln!("W/droiduin: {MEDIA_DIR} of the app-only storage not moved: {e}");
        }
        if no_userns() {
            let why = "user namespaces turned off (DROIDUIN_NO_USERNS)";
            self.status(Err(why));
            eprintln!("W/droiduin: not sandboxed on this system: {why}");
            return host(&setup);
        }
        // The framework, when another dir, is bound on it (`elsewhere`).
        if let Err(e) = fs::create_dir_all(self.prefix.join("system/framework")) {
            eprintln!(
                "W/droiduin: {}: {e}",
                self.prefix.join("system/framework").display()
            );
        }
        let tz = self.prefix.join(tzdata::FILE);
        if let Err(e) = tzdata::ensure(&tz) {
            eprintln!("W/droiduin: {}: {e}", tz.display());
        }
        // On the host too: the sandbox host resolves the app's `/data/user/0` paths.
        if let Err(e) = paths::user_link(&self.prefix.join("data")) {
            eprintln!(
                "W/droiduin: {}: {e}",
                self.prefix.join("data/user/0").display()
            );
        }
        if self.full_access {
            let view = self.view(&setup, false, Vec::new(), Vec::new());
            let result = mounts::try_unshare_user(libc::CLONE_NEWNS)
                .and_then(|()| mounts::build(&view))
                .and_then(|_| mounts::pivot(&view.root));
            if let Err(e) = result {
                eprintln!("W/droiduin: Android paths not mapped (host root): {e}");
                return host(&setup);
            }
            paths::set_mapped(&self.prefix);
            return Ok((Entered::FullAccess, unconfined(&setup)));
        }
        match self.sandbox(&setup) {
            Ok(role) => {
                paths::set_mapped(&self.prefix);
                Ok((Entered::Sandboxed, role))
            }
            Err(e) => {
                self.status(Err(&e.to_string()));
                Err(refusal(&e))
            }
        }
    }

    /// The view; sandboxed, `packages` are the app dirs of the packages the app sees, bound in
    /// read-only, and `outputs` the paths the command line names ([`Self::outputs`]), bound
    /// back read-write.
    fn view(
        &self,
        setup: &Setup,
        sandboxed: bool,
        packages: Vec<PathBuf>,
        outputs: Vec<PathBuf>,
    ) -> mounts::View {
        let home = env::var_os("HOME").map(PathBuf::from).unwrap_or_default();
        let p = &self.prefix;
        let mut ro = setup.ro.clone();
        ro.extend(
            [
                "system",
                "bin",
                "components/cef",
                crate::cds::base::CACHE_DIR,
            ]
            .map(|d| p.join(d)),
        );
        if let Ok(exe) = env::current_exe()
            && let Some(dir) = exe.parent()
        {
            ro.push(dir.to_owned());
        }
        // Only the display the run has: none for a headless run, even in the user's runtime
        // dir (`wayland_socket`).
        ro.extend(system::client::wayland_socket(
            &system::client::display_env(),
        ));
        // NixOS's graphics drivers and system profile, which its library paths name.
        ro.extend(["opengl-driver", "current-system"].map(|d| Path::new("/run").join(d)));
        // systemd-resolved's resolver socket (nss-resolve), for apps that may use the
        // network; not its directory, whose resolv.conf files name the search domains.
        if self.internet(setup) {
            ro.push(PathBuf::from("/run/systemd/resolve/io.systemd.Resolve"));
        }
        ro.push(self.run_dir.clone());
        let mut rw = outputs;
        rw.push(p.join("data/data").join(&self.package));
        // The app dir read-only (`droiduin` fills it before the app starts: the APKs, their
        // translation and signers, the component index, App Link domains, native libraries):
        // other apps, the broker and the host trust what is there, and host processes write
        // there. The app's VM writes only its cache dir and its AOT training data (`cds`).
        let app_dir = p.join("data/app").join(&self.package);
        ro.push(app_dir.clone());
        // The arm64 bridge (the component, with its version pointer), for an app that runs
        // through it only.
        let bridge = crate::arm64_bridge::for_app(&app_dir);
        if bridge.is_some() {
            ro.push(p.join("components/arm64-bridge"));
        }
        let arm_only = bridge.filter(|b| b.whole);
        let cache = app_dir.join(APP_CACHE);
        if let Err(e) = fs::create_dir_all(&cache) {
            eprintln!("W/droiduin: {}: {e}", cache.display());
        }
        if let Err(e) = adopt_shared_storage(&cache, &p.join("data/media/0"), &self.package) {
            eprintln!("W/droiduin: {}: {e}", cache.join("Android").display());
        }
        rw.extend([cache, app_dir.join(crate::cds::TRAINING_DATA)]);
        // What read-only directories link to elsewhere (a --framework dir of symlinks, a CEF
        // version linked from a cache).
        let linked: Vec<PathBuf> = ro
            .iter()
            .flat_map(|dir| fs::read_dir(dir).into_iter().flatten().flatten())
            .filter(|e| e.file_type().is_ok_and(|t| t.is_symlink()))
            .filter_map(|e| Some(e.path().parent()?.join(fs::read_link(e.path()).ok()?)))
            .collect();
        ro.extend(linked);
        // Bind symlinked paths at the path the process uses and where it leads.
        for list in [&mut ro, &mut rw] {
            let canonical: Vec<PathBuf> = list
                .iter()
                .filter_map(|p| p.canonicalize().ok().filter(|c| c != p))
                .collect();
            list.extend(canonical);
        }
        mounts::View {
            root: p.join(".root"),
            prefix: p.clone(),
            sandboxed,
            hide: self.hidden(&home),
            ro,
            rw,
            shared: sandboxed.then(|| self.run_dir.join("docs")),
            packages,
            system: sandboxed.then(|| system_view::dir(&self.run_dir)),
            storage: self.storage(),
            // As `run` gives each of the app's processes its device.
            properties: crate::device::Device::new(
                self.permissions.device(&self.package),
                crate::arm64_bridge::installed().is_some(),
            )
            .bridged(arm_only.is_some())
            .properties(),
            machine: arm_only.is_some().then_some("aarch64"),
            elsewhere: self.elsewhere(setup, sandboxed, &home),
            links: arm_only
                .map(|b| crate::arm64_bridge::system_links(&b.dir))
                .unwrap_or_default(),
            unlisted: match sandboxed {
                true => UNLISTED.map(PathBuf::from).into(),
                false => Vec::new(),
            },
        }
    }

    /// The host dirs a sandboxed view hides ([`mounts::View::hide`]): [`HIDDEN`] (all of
    /// /home: its entries name the machine's users), the dirs it shows only part of
    /// ([`exposed::COVERED`]), the home and the prefix.
    fn hidden(&self, home: &Path) -> Vec<PathBuf> {
        let mut hide: Vec<PathBuf> = HIDDEN.map(PathBuf::from).into();
        hide.extend(exposed::COVERED.map(PathBuf::from));
        hide.push(home.canonicalize().unwrap_or(home.to_owned()));
        hide.push(self.prefix.clone());
        hide
    }

    /// The paths the command line names (absolute values of VM properties, the frame stats
    /// file), which the view binds back read-write: the user named them, often as output (a
    /// snapshot). Only what was named: a file, created empty when missing (its folder must
    /// exist) so that it alone is bound, never the folder beside it; a folder, unless it is or
    /// holds a dir the view hides (the home, the prefix, the runtime dir, [`HIDDEN`]), which
    /// would uncover it: that one is left out, with a warning.
    fn outputs(&self, setup: &Setup) -> Outputs {
        let mut named: Vec<PathBuf> = setup
            .vm_opts
            .iter()
            .filter_map(|o| o.split_once('=').map(|(_, v)| PathBuf::from(v)))
            .collect();
        named.extend(env::var_os("DROIDUIN_FRAMESTATS").map(PathBuf::from));
        let home = env::var_os("HOME").map(PathBuf::from).unwrap_or_default();
        let mut guarded = self.hidden(&home);
        guarded.extend(env::var_os("XDG_RUNTIME_DIR").map(PathBuf::from));
        let guarded: Vec<PathBuf> = guarded
            .into_iter()
            .map(|g| g.canonicalize().unwrap_or(g))
            .collect();
        let mut outputs = Outputs::default();
        for path in named.into_iter().filter(|p| p.is_absolute()) {
            if path.is_dir() {
                let dir = path.canonicalize().unwrap_or_else(|_| path.clone());
                if let Some(hidden) = guarded.iter().find(|g| g.starts_with(&dir)) {
                    eprintln!(
                        "W/droiduin: {} is not shown to the app: it holds {}, which the \
                         sandbox hides; name a file or a folder inside it",
                        path.display(),
                        hidden.display()
                    );
                    continue;
                }
                outputs.paths.push(path);
            } else if path.exists() {
                outputs.paths.push(path);
            } else if path.parent().is_some_and(Path::is_dir) {
                match fs::OpenOptions::new()
                    .write(true)
                    .create_new(true)
                    .open(&path)
                {
                    Ok(_) => {
                        outputs.created.push(path.clone());
                        outputs.paths.push(path);
                    }
                    Err(e) => {
                        eprintln!(
                            "W/droiduin: {} is not shown to the app: {e}",
                            path.display()
                        )
                    }
                }
            }
        }
        outputs
    }

    /// What the view shows at other paths than the host's ([`mounts::View::elsewhere`]):
    /// the VM's JDK, framework, fonts and time zone database ([`tzdata`]) at Android's
    /// paths, and, sandboxed, the desktop's
    /// settings files and the user's fonts and icons under a neutral home
    /// (`app_env::SANDBOX_HOME`), where the app's XDG dirs point, and the app's
    /// `/etc` files of its own ([`identity`]).
    fn elsewhere(&self, setup: &Setup, sandboxed: bool, home: &Path) -> Vec<(PathBuf, PathBuf)> {
        let mut binds = vec![(setup.jdk.to_owned(), PathBuf::from(paths::JDK))];
        let own = self.prefix.join("system/framework");
        let canonical = |p: &Path| p.canonicalize().unwrap_or_else(|_| p.to_owned());
        if canonical(setup.framework) != canonical(&own) {
            binds.push((setup.framework.to_owned(), PathBuf::from(paths::FRAMEWORK)));
        }
        let fonts = setup.framework.join("fonts");
        binds.push((fonts.join("fonts.xml"), PathBuf::from(paths::FONTS_XML)));
        binds.push((fonts, PathBuf::from(paths::FONTS)));
        let tz = self.prefix.join(tzdata::FILE);
        binds.extend(paths::TZDATA.map(|to| (tz.clone(), PathBuf::from(to))));
        // This binary as Android's program of an app process, which a sandboxed one names
        // as its own (`app_process`: not when the binary was replaced on disk since it
        // started), and the WebView helper beside it, where such a process then looks for it.
        if let Ok(exe) = env::current_exe() {
            let helper = "droiduin-webview";
            binds.push((
                exe.with_file_name(helper),
                Path::new("/system/bin").join(helper),
            ));
            binds.push((exe, PathBuf::from(app_process::PATH)));
        }
        // The guest (arm64 bionic) system of an app the arm64 bridge runs, where the guest
        // linker looks.
        let app_dir = self.prefix.join("data/app").join(&self.package);
        if let Some(bridge) = crate::arm64_bridge::for_app(&app_dir) {
            binds.extend(crate::arm64_bridge::system_binds(&bridge.dir));
        }
        if !sandboxed {
            return binds;
        }
        let xdg = |var: &str, rel: &str| {
            env::var_os(var)
                .filter(|v| !v.is_empty())
                .map_or_else(|| home.join(rel), PathBuf::from)
        };
        let (config, data) = (
            xdg("XDG_CONFIG_HOME", ".config"),
            xdg("XDG_DATA_HOME", ".local/share"),
        );
        let neutral = Path::new(crate::app_env::SANDBOX_HOME);
        let (to_config, to_data) = (neutral.join(".config"), neutral.join(".local/share"));
        for name in ["fontconfig", "kdeglobals", "kcmfonts"] {
            binds.push((config.join(name), to_config.join(name)));
        }
        for name in ["fonts", "icons"] {
            // The legacy `~/.fonts` and `~/.icons` where the XDG dirs are missing.
            let src = match data.join(name) {
                d if d.exists() => d,
                _ => home.join(format!(".{name}")),
            };
            binds.push((src, to_data.join(name)));
        }
        binds.extend(identity::binds(&self.run_dir));
        binds
    }

    /// See the module docs. Returns in app processes only.
    fn sandbox(&self, setup: &Setup) -> io::Result<Role> {
        let t0 = std::time::Instant::now();
        self.prepare_run_dir()?;
        let prefix = Prefix {
            root: self.prefix.clone(),
        };
        let seen = system_view::write(&prefix, &self.package, &system_view::dir(&self.run_dir))?;
        let packages = seen.iter().map(|p| prefix.app_dir(&p.name)).collect();
        identity::write(&self.run_dir, setup.user, &self.package)?;
        self.start_host(setup)?;
        // Kept open while the app runs (this process waits for it, and never returns).
        let _display = self.restrict_display();
        self.enter_view(setup, packages, t0)
    }

    /// The rest of [`Self::sandbox`]: builds the view (with the app dirs of `packages`, the
    /// ones it sees) in new namespaces and forks PID 1.
    fn enter_view(
        &self,
        setup: &Setup,
        packages: Vec<PathBuf>,
        t0: std::time::Instant,
    ) -> io::Result<Role> {
        let outputs = self.outputs(setup);
        let entered = self.enter_built_view(setup, packages, &outputs, t0);
        if entered.is_err() {
            // The app won't start: nothing written to them.
            outputs.clean();
        }
        entered
    }

    /// What the view's `/proc/cpuinfo` shows when it is not the host's: the arm64 bridge's
    /// guest CPU for an app whose native code all runs through it
    /// (`crate::arm64_bridge::cpuinfo`). An app with code for this device keeps the host's,
    /// which says what its code runs on, as its `AT_HWCAP` and CPUID do.
    fn cpuinfo(&self) -> Option<String> {
        let app_dir = self.prefix.join("data/app").join(&self.package);
        crate::arm64_bridge::for_app(&app_dir)
            .filter(|bridge| bridge.whole)
            .map(|_| crate::arm64_bridge::cpuinfo::text())
    }

    /// The rest of [`Self::enter_view`], with the paths the command line names.
    fn enter_built_view(
        &self,
        setup: &Setup,
        packages: Vec<PathBuf>,
        outputs: &Outputs,
        t0: std::time::Instant,
    ) -> io::Result<Role> {
        let view = self.view(setup, true, packages, outputs.paths.clone());
        fs::create_dir_all(&view.root)?;
        mounts::unshare_user(
            libc::CLONE_NEWNS
                | libc::CLONE_NEWPID
                | libc::CLONE_NEWIPC
                | libc::CLONE_NEWUTS
                | libc::CLONE_NEWCGROUP,
        )?;
        // Android's host name, not the machine's.
        // SAFETY: sethostname(2) with a buffer of the given length.
        if unsafe { libc::sethostname(c"localhost".as_ptr(), 9) } != 0 {
            return Err(io::Error::last_os_error());
        }
        let sealed = mounts::build(&view)?;
        for doc in &self.docs {
            bind_doc(&view.root, &doc.src, &doc.dst, doc.write)?;
        }
        let cpuinfo = self.cpuinfo();
        let (broker, app) = net::channel()?;
        let mut relay = relay::Relay::new()?;
        // SAFETY: fork(2) in a single-threaded process.
        let init = unsafe { libc::fork() };
        if init < 0 {
            return Err(io::Error::last_os_error());
        }
        if init == 0 {
            drop(broker);
            if let Err(e) = relay.child() {
                eprintln!("E/droiduin: entering the sandbox failed: {e}");
                std::process::exit(1);
            }
            let isolated = self.isolated_view();
            let internet = self.internet(setup);
            return Ok(enter::run_init(
                &view.root,
                &self.package,
                setup,
                internet,
                app,
                &isolated,
                &sealed,
                cpuinfo.as_deref(),
            ));
        }
        drop(app);
        relay.parent();
        self.status(Ok(()));
        if crate::run::verbose() {
            eprintln!("I/droiduin: sandboxed in {} us", t0.elapsed().as_micros());
        }
        let broker = net::Broker::new(
            broker,
            setup.internet,
            self.run_dir.join(identity::RESOLV_CONF),
            listening_dir(),
            &self.prefix,
            &self.package,
        );
        self.wait(init, &view.root, broker, relay, outputs)
    }

    /// Whether the app holds the INTERNET permission at launch: its manifest declares it and
    /// the user left its network access on (the broker follows later changes).
    fn internet(&self, setup: &Setup) -> bool {
        setup.internet && self.permissions.network_allowed(&self.package)
    }

    /// What an isolated process of the app does not see (see the module docs).
    fn isolated_view(&self) -> mounts::IsolatedView {
        let p = &self.prefix;
        let data = Path::new("data/data").join(&self.package);
        let app = Path::new("data/app").join(&self.package);
        // (`/data/media` is closed already.)
        let mut hide: Vec<PathBuf> = ["/sdcard", "/storage", "/run", "/tmp", "/dev/shm"]
            .map(PathBuf::from)
            .into();
        hide.push(p.join("data/media"));
        hide.push(self.run_dir.clone());
        hide.extend(
            env::var_os("XDG_RUNTIME_DIR")
                .filter(|d| !d.is_empty())
                .map(PathBuf::from),
        );
        mounts::IsolatedView {
            data: vec![p.join(&data), Path::new("/").join(&data)],
            hide,
            ro: vec![p.join(&app), Path::new("/").join(&app)],
        }
    }

    /// Empties the per-run dir (sockets and mount points of this prefix's previous run of the
    /// package; one runs at a time, `prefix::instance`).
    fn prepare_run_dir(&self) -> io::Result<()> {
        let parent = self.run_dir.parent().unwrap_or(Path::new("/"));
        fs::DirBuilder::new()
            .recursive(true)
            .mode(0o700)
            .create(parent)?;
        match fs::remove_dir_all(&self.run_dir) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
        fs::DirBuilder::new().mode(0o700).create(&self.run_dir)?;
        fs::create_dir(self.run_dir.join("docs"))?;
        for doc in &self.docs {
            mount_point(&doc.src, &doc.dst)?;
        }
        Ok(())
    }

    /// Binds the proxy and host sockets, starts `sandbox-host` with them, and points this
    /// process's environment at them.
    fn start_host(&self, setup: &Setup) -> io::Result<()> {
        let mut proxies: Vec<(&str, OwnedFd)> = Vec::new();
        let mut addresses = Vec::new();
        for (var, name, bus) in PROXIED {
            let set = env::var_os(var).is_some_and(|v| !v.is_empty());
            let host_none = env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none");
            let wanted = match bus {
                _ if var.starts_with("DROIDUIN_") => set,
                Bus::Accessibility => set || !(setup.headless || host_none),
                _ => true,
            };
            if !wanted {
                continue;
            }
            let path = self.run_dir.join(name);
            proxies.push((var, UnixListener::bind(&path)?.into()));
            addresses.push((var, format!("unix:path={}", path.display())));
        }
        let host_path = self.run_dir.join("host");
        let host_socket: OwnedFd = UnixListener::bind(&host_path)?.into();
        host::spawn(&self.package, &proxies, host_socket, setup.vm_opts)?;
        // SAFETY: the process is single-threaded here (no other thread reads the environment).
        unsafe {
            for (var, address) in addresses {
                env::set_var(var, address);
            }
            env::set_var(HOST_SOCKET_ENV, &host_path);
            env::set_var("DROIDUIN_ROOT", &self.prefix);
            env::set_var(
                "XDG_CACHE_HOME",
                self.prefix
                    .join("data/app")
                    .join(&self.package)
                    .join(APP_CACHE),
            );
        }
        Ok(())
    }

    /// Gives the app a Wayland socket of its own with a security context
    /// (`system::security_context`) and points this process's `WAYLAND_DISPLAY` at it; nothing
    /// for a run without a display or a compositor without the protocol (the app then gets
    /// the desktop's socket, and the hub says so: `display_status`), and no display at all
    /// where the compositor has it but making the context failed. Returns the context.
    fn restrict_display(&self) -> Option<system::security_context::Context> {
        let display = system::client::wayland_socket(&system::client::display_env())?;
        env::var_os("WAYLAND_DISPLAY")?;
        let socket = self.run_dir.join("wayland");
        let app_id = crate::desktop::app_id(&self.package);
        // SAFETY: getpid cannot fail.
        let instance = unsafe { libc::getpid() }.to_string();
        let restricted = system::security_context::restrict(&display, &socket, &app_id, &instance);
        if let Ok(context) = &restricted {
            self.display_status(context.is_some());
        }
        match restricted {
            Ok(Some(context)) => {
                // SAFETY: the process is single-threaded here (no other thread reads the
                // environment).
                unsafe { env::set_var("WAYLAND_DISPLAY", &context.socket) };
                Some(context)
            }
            Ok(None) => {
                eprintln!(
                    "W/droiduin: the compositor has no security contexts: the app reaches all of \
                     its features (screen capture, input injection where it has them)"
                );
                None
            }
            Err(e) => {
                // The compositor has them: never its own socket instead.
                eprintln!("E/droiduin: no display for the app: no Wayland security context: {e}");
                let _ = fs::remove_file(&socket);
                // SAFETY: the process is single-threaded here.
                unsafe { env::remove_var("WAYLAND_DISPLAY") };
                None
            }
        }
    }

    /// Records whether the display gave the app a security context, for the hub (written
    /// only when it changes, `Prefix::display_status`).
    fn display_status(&self, restricted: bool) {
        let path = Prefix {
            root: self.prefix.clone(),
        }
        .display_status();
        let text = match restricted {
            true => "restricted\n",
            false => "unrestricted\n",
        };
        if fs::read_to_string(&path).ok().as_deref() != Some(text) {
            let _ = fs::write(&path, text);
        }
    }

    /// Records whether the sandbox works here, for the hub (written only when it changes).
    fn status(&self, result: Result<(), &str>) {
        let path = Prefix {
            root: self.prefix.clone(),
        }
        .sandbox_status();
        let text = match result {
            Ok(()) => "ok\n".to_owned(),
            Err(why) => format!("unavailable: {why}\n"),
        };
        if fs::read_to_string(&path).ok().as_deref() != Some(&text) {
            let _ = fs::write(&path, text);
        }
    }

    /// The `run` process of a sandboxed app: forwards signals to PID 1, binds files that
    /// later runs pass in, serves the network `broker`, copies the app's output (`relay`), and
    /// exits with PID 1's status.
    fn wait(
        &self,
        init: libc::pid_t,
        root: &Path,
        mut broker: net::Broker,
        mut relay: relay::Relay,
        outputs: &Outputs,
    ) -> ! {
        supervisor::set_signal_target(init);
        supervisor::forward_signals(true);
        let _ = fs::remove_file(&self.attach);
        let listener = UnixListener::bind(&self.attach).ok();
        // SAFETY: pidfd_open(2) of our child.
        let pidfd = unsafe { libc::syscall(libc::SYS_pidfd_open, init, 0) } as i32;
        let mut next = self.docs.len();
        loop {
            let mut fds = vec![libc::pollfd {
                fd: pidfd,
                events: libc::POLLIN,
                revents: 0,
            }];
            if let Some(l) = &listener {
                fds.push(libc::pollfd {
                    fd: l.as_raw_fd(),
                    events: libc::POLLIN,
                    revents: 0,
                });
            }
            let relayed = fds.len();
            fds.extend(relay.poll_fds());
            let brokered = fds.len();
            fds.extend(broker.poll_fds());
            let timeout = broker.timeout();
            if pidfd >= 0 {
                // SAFETY: poll(2) on a live array.
                unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, timeout) };
            }
            if pidfd < 0 || fds[0].revents != 0 {
                let mut status = 0;
                // SAFETY: waitpid(2) for our child.
                let r = unsafe { libc::waitpid(init, &mut status, 0) };
                if r == init {
                    // Before anything this process writes itself.
                    relay.drain();
                    broker.finish();
                    let _ = fs::remove_file(&self.attach);
                    outputs.clean();
                    supervisor::finish(supervisor::exit_code(status));
                }
                continue;
            }
            relay.serve(&fds[relayed..brokered]);
            broker.serve(&fds[brokered..]);
            if let Some(l) = &listener
                && fds.get(1).is_some_and(|f| f.revents != 0)
                && let Ok((mut stream, _)) = l.accept()
            {
                let reply: Vec<String> = receive(&mut stream)
                    .unwrap_or_default()
                    .into_iter()
                    .map(|src| {
                        if let Some(other) = src.strip_prefix(PACKAGE) {
                            return self.bind_package(root, other);
                        }
                        let (src, write) = match src.strip_prefix(READ_ONLY) {
                            Some(p) => (PathBuf::from(p), false),
                            None => (PathBuf::from(src), true),
                        };
                        let dst = self
                            .run_dir
                            .join("docs")
                            .join(next.to_string())
                            .join(src.file_name().unwrap_or_default());
                        next += 1;
                        let made = match src.is_absolute() {
                            true => mount_point(&src, &dst),
                            false => Err(io::ErrorKind::InvalidInput.into()),
                        };
                        match made.and_then(|()| bind_doc(root, &src, &dst, write)) {
                            Ok(()) => dst.display().to_string(),
                            Err(e) => {
                                eprintln!("W/droiduin: {} not passed in: {e}", src.display());
                                String::new()
                            }
                        }
                    })
                    .collect();
                let _ = stream.write_all(reply.join("\0").as_bytes());
            }
        }
    }
}

impl Sandbox {
    /// Binds installed package `other`'s app dir into the view at `root`, read-only; its
    /// path, or empty when that failed.
    fn bind_package(&self, root: &Path, other: &str) -> String {
        let dir = self.prefix.join("data/app").join(other);
        let bound = match crate::manifest::is_valid_package(other) {
            true => mounts::bind_package(root, &dir),
            false => Err(io::ErrorKind::InvalidInput.into()),
        };
        match bound {
            Ok(()) => dir.display().to_string(),
            Err(e) => {
                eprintln!("W/droiduin: package {other} not bound in: {e}");
                String::new()
            }
        }
    }
}

/// Makes the empty file or directory (as `src` is one) to bind `src` at: always a new one,
/// never truncating or following what is there.
fn mount_point(src: &Path, dst: &Path) -> io::Result<()> {
    if let Some(dir) = dst.parent() {
        fs::create_dir_all(dir)?;
    }
    match src.is_dir() {
        true => fs::create_dir(dst),
        false => fs::File::create_new(dst).map(drop),
    }
}

/// Binds host `src` at `dst` (a path in the per-run dir) inside the view at `root`,
/// read-only unless `write`.
fn bind_doc(root: &Path, src: &Path, dst: &Path, write: bool) -> io::Result<()> {
    let inside = root.join(dst.strip_prefix("/").unwrap_or(dst));
    let (s, d) = (cstr(src), cstr(&inside));
    let mount = |flags| {
        // SAFETY: mount(2) with NUL-terminated paths.
        let r = unsafe {
            libc::mount(
                s.as_ptr(),
                d.as_ptr(),
                std::ptr::null(),
                flags,
                std::ptr::null(),
            )
        };
        match r {
            0 => Ok(()),
            _ => Err(io::Error::last_os_error()),
        }
    };
    mount(libc::MS_BIND)?;
    if !write {
        mount(libc::MS_BIND | libc::MS_REMOUNT | libc::MS_RDONLY)?;
    }
    Ok(())
}

fn cstr(p: &Path) -> std::ffi::CString {
    use std::os::unix::ffi::OsStrExt as _;
    std::ffi::CString::new(p.as_os_str().as_bytes()).unwrap_or_default()
}

/// Why an app without Full access was not started: the sandbox can't be set up (`cause`),
/// and the way out, the app's Full access switch as the hub shows it. Also its last exit's
/// reason in the hub, which tells it from a crash by [`prefix::last_exit::NOT_STARTED`].
pub(crate) fn refusal(cause: &io::Error) -> String {
    format!(
        "{} its sandbox could not be set up on this system ({cause}). To run it without the \
         sandbox, with your full access, turn on Full access on its page in the Hub (Special \
         access).",
        prefix::last_exit::NOT_STARTED
    )
}

fn no_userns() -> bool {
    env::var_os("DROIDUIN_NO_USERNS").is_some_and(|v| v == "1")
}

/// The PipeWire daemon's socket, as libpipewire finds it (`PIPEWIRE_RUNTIME_DIR`, else
/// `XDG_RUNTIME_DIR`, and `PIPEWIRE_REMOTE`, else `pipewire-0`). Never in the sandbox: the
/// app's connections come from the host (`pipewire`), restricted (see [`pipewire`]).
pub(crate) fn pipewire_socket() -> Option<PathBuf> {
    let dir = env::var_os("PIPEWIRE_RUNTIME_DIR").or_else(|| env::var_os("XDG_RUNTIME_DIR"))?;
    let remote = env::var_os("PIPEWIRE_REMOTE").unwrap_or_else(|| "pipewire-0".into());
    Some(Path::new(&dir).join(remote))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn run_dirs_are_per_prefix_and_package() {
        let dir = std::env::temp_dir().join(format!("droiduin-run-dir-{}", std::process::id()));
        let (a, b) = (dir.join("a"), dir.join("b"));
        fs::create_dir_all(&a).unwrap();
        fs::create_dir_all(&b).unwrap();
        std::os::unix::fs::symlink(&a, dir.join("link")).unwrap();
        let pkg = "com.example.app";
        let ra = run_dir(&a, pkg);
        assert_ne!(ra, run_dir(&b, pkg));
        assert_ne!(ra, run_dir(&a, "com.example.other"));
        // The canonical path: a prefix named through a symlink is the same prefix.
        assert_eq!(ra, run_dir(&dir.join("link"), pkg));
        // Fixed length, whatever the package's.
        let long = "x".repeat(200);
        assert_eq!(ra.as_os_str().len(), run_dir(&a, &long).as_os_str().len());
        assert_eq!(attach_socket(&a, pkg), ra.with_extension("attach"));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn shared_storage_in_the_cache_moves_out_and_its_paths_lead_there() {
        let dir = std::env::temp_dir().join(format!("droiduin-adopt-{}", std::process::id()));
        let (cache, media) = (dir.join("host-cache"), dir.join("media"));
        let from = cache.join("Android/data/a.b/files");
        let to = media.join("Android/data/a.b/files");
        fs::create_dir_all(from.join("c")).unwrap();
        fs::create_dir_all(cache.join("nvidia")).unwrap();
        fs::write(from.join("c/live"), "live").unwrap();
        fs::write(from.join("both"), "in use").unwrap();
        fs::create_dir_all(&to).unwrap();
        fs::write(to.join("both"), "stale").unwrap();
        fs::write(to.join("other"), "kept").unwrap();
        fs::write(to.join("c"), "a file where the app had a dir").unwrap();
        adopt_shared_storage(&cache, &media, "a.b").unwrap();
        for (file, text) in [("c/live", "live"), ("both", "in use"), ("other", "kept")] {
            assert_eq!(fs::read_to_string(to.join(file)).unwrap(), text);
        }
        // The old dir leads to where the view shows shared storage; the libraries' cache stays.
        assert_eq!(
            fs::read_link(cache.join("Android")).unwrap(),
            Path::new("/storage/emulated/0/Android")
        );
        assert!(cache.join("nvidia").is_dir());
        // Done once: nothing more to do.
        adopt_shared_storage(&cache, &media, "a.b").unwrap();
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn app_only_media_moves_to_the_shared_storage_without_replacing() {
        let media = std::env::temp_dir().join(format!("droiduin-media-{}", std::process::id()));
        let private = media.join("private/a.b/Android/media/a.b");
        let shared = media.join("0/Android/media/a.b");
        // Nothing there yet: all of it moves.
        adopt_private_media(&media, "a.b").unwrap();
        fs::create_dir_all(private.join("Video")).unwrap();
        fs::write(private.join("Video/1"), "one").unwrap();
        adopt_private_media(&media, "a.b").unwrap();
        assert_eq!(fs::read_to_string(shared.join("Video/1")).unwrap(), "one");
        assert!(!private.exists());
        // Beside what is there: only what is missing.
        fs::create_dir_all(private.join("Video")).unwrap();
        fs::write(private.join("Video/1"), "other").unwrap();
        fs::write(private.join("Video/2"), "two").unwrap();
        adopt_private_media(&media, "a.b").unwrap();
        assert_eq!(fs::read_to_string(shared.join("Video/1")).unwrap(), "one");
        assert_eq!(fs::read_to_string(shared.join("Video/2")).unwrap(), "two");
        assert_eq!(
            fs::read_to_string(private.join("Video/1")).unwrap(),
            "other"
        );
        // A link the app left in the path leads nowhere.
        let outside = media.join("outside");
        fs::create_dir_all(outside.join("c.d")).unwrap();
        fs::write(outside.join("c.d/secret"), "").unwrap();
        fs::create_dir_all(media.join("private/c.d/Android")).unwrap();
        std::os::unix::fs::symlink(&outside, media.join("private/c.d/Android/media")).unwrap();
        assert!(adopt_private_media(&media, "c.d").is_err());
        assert!(outside.join("c.d/secret").exists());
        fs::remove_dir_all(&media).unwrap();
    }

    #[test]
    fn only_apps_with_storage_allow_show_their_media() {
        let media0 = std::env::temp_dir().join(format!("droiduin-shown-{}", std::process::id()));
        let dir = media0.join(MEDIA_DIR);
        for app in ["own.app", "allow.app", "private.app", "unasked.app"] {
            fs::create_dir_all(dir.join(app)).unwrap();
        }
        std::os::unix::fs::symlink("/", dir.join("link.app")).unwrap();
        let mut permissions = Permissions::default();
        for app in ["own.app", "allow.app", "link.app"] {
            permissions.set_grant(app, Group::Storage, Some(Grant::Allow));
        }
        permissions.set_grant("private.app", Group::Storage, Some(Grant::Private));
        assert_eq!(
            shared_media(&media0, "own.app", &permissions),
            [Path::new(MEDIA_DIR).join("allow.app")]
        );
        fs::remove_dir_all(&media0).unwrap();
    }
}
