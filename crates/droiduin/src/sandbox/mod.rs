//! The app sandbox of `droiduin run`, on by default; an app with "Full access" (the hub's
//! per-app switch, `full_access` in `permissions.toml`) only gets the Android paths.
//!
//! Processes of a sandboxed run:
//! - `droiduin sandbox-host` ([`host`]), started first and outside everything: it owns the
//!   real bus connections behind the D-Bus filter (`crate::dbus_proxy`), and does on the
//!   app's behalf, checked, the few things that need the host: writing settings and
//!   permission answers (the prefix's `data/system` is read-only inside), desktop entries,
//!   opening a URI or the hub. It stops the app when a permission the sandbox was built
//!   from is taken back.
//! - the `run` process itself, which enters a new user, mount and PID namespace, builds the
//!   view ([`mounts`]), then waits: it forwards signals, and binds files that later "open
//!   with" runs pass in (a socket only host processes reach, `<runtime>/droiduin/<pkg>.attach`).
//! - PID 1 of the namespace: reaps, forwards signals, exits with the app.
//! - the app (PID 2): mounts a fresh `/proc`, pivots into the view, seals it, leaves the
//!   terminal's session, sets no-new-privileges, closes inherited directory descriptors,
//!   and returns to `run` to start the VM.
//!
//! The view hides the home, `/mnt`, `/media`, `/run` (but the Wayland and PipeWire sockets
//! and the resolver), `/tmp`, `/var/tmp`, the prefix (but this app's dirs) and most of
//! `/dev`. The per-run dir (`<runtime>/droiduin/<pkg>/`) holds the proxy sockets, which the
//! bus environment variables point at, the host socket (`DROIDUIN_HOST_SOCKET`), and
//! `docs/<n>/<name>`: "open with" files, each bound in alone, with the intent's URI
//! rewritten to it (Flatpak's document portal does the same).
//!
//! Shared storage follows the storage permission: Allow shows `data/media/0` with the
//! mapped host folders over `Download`, `Pictures`, ...; anything else an app-only
//! `data/media/private/<pkg>`. `Android/data/<pkg>` stays in `data/media/0` in every mode.
//!
//! Without unprivileged user namespaces (or with `DROIDUIN_NO_USERNS=1`, for tests) the app
//! runs on the host with a warning, the framework maps storage from properties
//! (`droiduin.storage`, `droiduin.storage.<Folder>`), and `data/system/sandbox_status`
//! tells the hub.

mod host;
mod mounts;

use std::{
    env, fs,
    io::{self, Read as _, Write as _},
    os::{
        fd::{AsRawFd as _, OwnedFd},
        unix::{
            fs::{DirBuilderExt as _, FileTypeExt as _},
            net::{UnixListener, UnixStream},
        },
    },
    path::{Path, PathBuf},
    sync::atomic::{AtomicI32, Ordering},
};

pub(crate) use host::run as host_main;
use prefix::Prefix;
use settings::{Folder, Grant, Group, Permissions, UserDirs};

use crate::{dbus_proxy::Bus, launch};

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
    /// Host paths the process reads (framework, JDK, APK, ...).
    pub ro: Vec<PathBuf>,
    /// Host paths the process writes outside its own dirs (a CDS class list).
    pub rw: Vec<PathBuf>,
    /// The VM options, for the host's openers (`droiduin.xdg_open`, `droiduin.hub`,
    /// `droiduin.desktop_settings`) and paths they name.
    pub vm_opts: &'a [String],
    pub headless: bool,
}

/// One app's sandbox, from its permissions at launch.
pub(crate) struct Sandbox {
    package: String,
    prefix: PathBuf,
    full_access: bool,
    permissions: Permissions,
    run_dir: PathBuf,
    attach: PathBuf,
    /// "Open with" files to bind at launch: host path, path in the sandbox.
    docs: Vec<(PathBuf, PathBuf)>,
}

impl Sandbox {
    /// `prefix` must be canonical (the view binds parts of it at their paths).
    pub(crate) fn new(prefix: &Prefix, package: &str) -> io::Result<Sandbox> {
        let permissions = Permissions::load(&settings::permissions_path(&prefix.root))?;
        let runtime = match env::var_os("XDG_RUNTIME_DIR").filter(|d| !d.is_empty()) {
            Some(dir) => PathBuf::from(dir).join("droiduin"),
            // SAFETY: getuid cannot fail.
            None => PathBuf::from(format!("/tmp/droiduin-{}", unsafe { libc::getuid() })),
        };
        Ok(Sandbox {
            package: package.to_owned(),
            prefix: prefix.root.clone(),
            full_access: permissions.full_access(package),
            permissions,
            run_dir: runtime.join(package),
            attach: runtime.join(format!("{package}.attach")),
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
        let run_dir = self.run_dir.clone();
        let docs = &mut self.docs;
        intent.map_files(|p| {
            let dst = run_dir
                .join("docs")
                .join(docs.len().to_string())
                .join(p.file_name()?);
            docs.push((p.to_owned(), dst.clone()));
            Some(dst)
        });
    }

    fn storage_grant(&self) -> Option<Grant> {
        self.permissions.grant(&self.package, Group::Storage)
    }

    fn storage(&self) -> mounts::Storage {
        let media0 = self.prefix.join("data/media/0");
        let ext_rel = PathBuf::from("Android/data").join(&self.package);
        let allow = self.storage_grant() == Some(Grant::Allow);
        let folders = if allow {
            let dirs = UserDirs::load();
            Folder::ALL
                .into_iter()
                .filter_map(|f| Some((f.name(), dirs.resolve(f, &self.permissions.folder(f))?)))
                .collect()
        } else {
            Vec::new()
        };
        mounts::Storage {
            root: match allow {
                true => media0.clone(),
                false => self.prefix.join("data/media/private").join(&self.package),
            },
            ext: media0.join(&ext_rel),
            ext_rel,
            hide_others: allow,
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

    /// Enters the sandbox (or the Android paths only, with Full access). Returns in the app
    /// process; other processes of a sandboxed run never return. Single-threaded callers
    /// only.
    pub(crate) fn enter(self, setup: Setup) -> Entered {
        if no_userns() {
            let why = "user namespaces turned off (DROIDUIN_NO_USERNS)";
            self.status(Err(why));
            eprintln!("W/droiduin: not sandboxed on this system: {why}");
            return Entered::Host;
        }
        if self.full_access {
            let view = self.view(&setup, false);
            let result = mounts::unshare_user(libc::CLONE_NEWNS)
                .and_then(|()| mounts::build(&view))
                .and_then(|()| mounts::pivot(&view.root, &cwd()));
            return match result {
                Ok(()) => Entered::FullAccess,
                Err(e) => {
                    eprintln!("W/droiduin: Android paths not mapped (host root): {e}");
                    Entered::Host
                }
            };
        }
        match self.sandbox(&setup) {
            Ok(()) => Entered::Sandboxed,
            Err(e) => {
                self.status(Err(&e.to_string()));
                eprintln!(
                    "W/droiduin: not sandboxed on this system ({e}); the app runs with your \
                     full access"
                );
                Entered::Host
            }
        }
    }

    fn view(&self, setup: &Setup, sandboxed: bool) -> mounts::View {
        let home = env::var_os("HOME").map(PathBuf::from).unwrap_or_default();
        let p = &self.prefix;
        let mut ro = setup.ro.clone();
        // Paths the command line names (VM properties, the frame stats file), read-write: the
        // user named them, often as output (a snapshot); a missing one gets its directory.
        let mut named: Vec<PathBuf> = setup
            .vm_opts
            .iter()
            .filter_map(|o| o.split_once('=').map(|(_, v)| PathBuf::from(v)))
            .collect();
        named.extend(env::var_os("DROIDUIN_FRAMESTATS").map(PathBuf::from));
        let mut outputs = Vec::new();
        for path in named.into_iter().filter(|p| p.is_absolute()) {
            if path.exists() {
                outputs.push(path);
            } else if let Some(dir) = path.parent().filter(|d| d.is_dir()) {
                outputs.push(dir.to_owned());
            }
        }
        ro.extend(
            [
                "system",
                "bin",
                "components/cef",
                "data/system",
                "data/dalvik-cache",
            ]
            .map(|d| p.join(d)),
        );
        if let Ok(exe) = env::current_exe()
            && let Some(dir) = exe.parent()
        {
            ro.push(dir.to_owned());
        }
        ro.extend(
            [
                ".local/share/fonts",
                ".fonts",
                ".config/fontconfig",
                ".local/share/icons",
                ".icons",
                ".config/kdeglobals",
                ".config/kcmfonts",
            ]
            .map(|d| home.join(d)),
        );
        let runtime = env::var_os("XDG_RUNTIME_DIR").map(PathBuf::from);
        if let Some(rt) = &runtime {
            let wayland = env::var_os("WAYLAND_DISPLAY").unwrap_or_else(|| "wayland-0".into());
            ro.push(rt.join(wayland));
            let pw = env::var_os("PIPEWIRE_RUNTIME_DIR").map_or_else(|| rt.clone(), PathBuf::from);
            ro.push(pw.join(env::var_os("PIPEWIRE_REMOTE").unwrap_or_else(|| "pipewire-0".into())));
        }
        ro.extend(
            ["systemd/resolve", "udev", "opengl-driver", "current-system"]
                .map(|d| Path::new("/run").join(d)),
        );
        // The resolver configuration often lives under /run (NetworkManager, resolvconf).
        ro.extend(fs::canonicalize("/etc/resolv.conf"));
        ro.push(self.run_dir.clone());
        let mut rw = setup.rw.clone();
        rw.extend(outputs);
        rw.extend(
            [
                format!("data/data/{}", self.package),
                format!("data/app/{}", self.package),
            ]
            .map(|d| p.join(d)),
        );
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
        let mut hide: Vec<PathBuf> = ["/mnt", "/media", "/run/media", "/var/tmp", "/run"]
            .map(PathBuf::from)
            .into();
        hide.push(home.canonicalize().unwrap_or(home));
        hide.push(p.clone());
        mounts::View {
            root: p.join(".root"),
            prefix: p.clone(),
            sandboxed,
            hide,
            ro,
            rw,
            shared: sandboxed.then(|| self.run_dir.join("docs")),
            storage: self.storage(),
        }
    }

    /// See the module docs. Returns in the app process only.
    fn sandbox(&self, setup: &Setup) -> io::Result<()> {
        let t0 = std::time::Instant::now();
        let view = self.view(setup, true);
        fs::create_dir_all(&view.root)?;
        self.prepare_run_dir()?;
        self.start_host(setup)?;
        mounts::unshare_user(libc::CLONE_NEWNS | libc::CLONE_NEWPID)?;
        mounts::build(&view)?;
        for (src, dst) in &self.docs {
            bind_doc(&view.root, src, dst)?;
        }
        let cwd = cwd();
        // SAFETY: fork(2) in a single-threaded process.
        let init = unsafe { libc::fork() };
        if init < 0 {
            return Err(io::Error::last_os_error());
        }
        if init == 0 {
            return run_init(&view.root, &cwd);
        }
        self.status(Ok(()));
        eprintln!("I/droiduin: sandboxed in {} us", t0.elapsed().as_micros());
        self.wait(init, &view.root)
    }

    /// Empties the per-run dir (sockets and mount points of a previous run).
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
        for (src, dst) in &self.docs {
            if let Some(dir) = dst.parent() {
                fs::create_dir_all(dir)?;
            }
            match src.is_dir() {
                true => fs::create_dir(dst)?,
                false => drop(fs::File::create(dst)?),
            }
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
                    .join("host-cache"),
            );
        }
        Ok(())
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
    /// later runs pass in, and exits with PID 1's status.
    fn wait(&self, init: libc::pid_t, root: &Path) -> ! {
        TARGET.store(init, Ordering::Relaxed);
        forward_signals(true);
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
            if pidfd >= 0 {
                // SAFETY: poll(2) on a live array.
                unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, -1) };
            }
            if pidfd < 0 || fds[0].revents != 0 {
                let mut status = 0;
                // SAFETY: waitpid(2) for our child.
                let r = unsafe { libc::waitpid(init, &mut status, 0) };
                if r == init {
                    let _ = fs::remove_file(&self.attach);
                    std::process::exit(exit_code(status));
                }
                continue;
            }
            if let Some(l) = &listener
                && fds.get(1).is_some_and(|f| f.revents != 0)
                && let Ok((mut stream, _)) = l.accept()
            {
                let reply: Vec<String> = receive(&mut stream)
                    .unwrap_or_default()
                    .into_iter()
                    .map(|src| {
                        let src = PathBuf::from(src);
                        let dst = self
                            .run_dir
                            .join("docs")
                            .join(next.to_string())
                            .join(src.file_name().unwrap_or_default());
                        next += 1;
                        let made = dst
                            .parent()
                            .map_or(Ok(()), fs::create_dir_all)
                            .and_then(|()| match src.is_dir() {
                                true => fs::create_dir(&dst),
                                false => fs::File::create(&dst).map(drop),
                            });
                        match made.and_then(|()| bind_doc(root, &src, &dst)) {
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

/// PID 1 of the app's namespace: starts the app (which returns), then reaps until it ends.
fn run_init(root: &Path, cwd: &Path) -> io::Result<()> {
    // SAFETY: prctl(2) with integer arguments.
    unsafe { libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL) };
    // SAFETY: fork(2); this process is single-threaded.
    let app = unsafe { libc::fork() };
    if app == 0 {
        return enter_app(root, cwd).inspect_err(|e| {
            eprintln!("E/droiduin: entering the sandbox failed: {e}");
            std::process::exit(1)
        });
    }
    // The app could otherwise trace this process, which still sees the host.
    // SAFETY: prctl(2) with integer arguments.
    unsafe { libc::prctl(libc::PR_SET_DUMPABLE, 0) };
    if app < 0 {
        std::process::exit(1);
    }
    TARGET.store(app, Ordering::Relaxed);
    forward_signals(false);
    loop {
        let mut status = 0;
        // SAFETY: waitpid(2) for any child.
        match unsafe { libc::waitpid(-1, &mut status, 0) } {
            pid if pid == app => std::process::exit(exit_code(status)),
            -1 if io::Error::last_os_error().kind() != io::ErrorKind::Interrupted => {
                std::process::exit(1)
            }
            _ => {}
        }
    }
}

/// The app process: see the module docs.
fn enter_app(root: &Path, cwd: &Path) -> io::Result<()> {
    mounts::proc(root)?;
    // SAFETY: unshare(2) of the mount namespace; single-threaded.
    if unsafe { libc::unshare(libc::CLONE_NEWNS) } != 0 {
        return Err(io::Error::last_os_error());
    }
    mounts::pivot(root, cwd)?;
    mounts::lock()?;
    // SAFETY: setsid(2) and prctl(2) take no pointers.
    unsafe {
        libc::setsid();
        libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    }
    close_dir_fds();
    Ok(())
}

/// Closes inherited descriptors of directories: one opened on the host's tree would lead
/// out of the view.
fn close_dir_fds() {
    let fds: Vec<i32> = fs::read_dir("/proc/self/fd")
        .map(|d| {
            d.flatten()
                .filter_map(|e| e.file_name().to_str()?.parse().ok())
                .collect()
        })
        .unwrap_or_default();
    for fd in fds.into_iter().filter(|&fd| fd > 2) {
        // SAFETY: fstat(2) into a zeroed stat; a closed fd just fails.
        let mut st: libc::stat = unsafe { std::mem::zeroed() };
        if unsafe { libc::fstat(fd, &mut st) } == 0 && st.st_mode & libc::S_IFMT == libc::S_IFDIR {
            // SAFETY: closing a descriptor nothing in this process uses yet.
            unsafe { libc::close(fd) };
        }
    }
}

/// Binds host `src` at `dst` (a path in the per-run dir) inside the view at `root`.
fn bind_doc(root: &Path, src: &Path, dst: &Path) -> io::Result<()> {
    let inside = root.join(dst.strip_prefix("/").unwrap_or(dst));
    let (s, d) = (cstr(src), cstr(&inside));
    // SAFETY: mount(2) with NUL-terminated paths.
    let r = unsafe {
        libc::mount(
            s.as_ptr(),
            d.as_ptr(),
            std::ptr::null(),
            libc::MS_BIND,
            std::ptr::null(),
        )
    };
    match r {
        0 => Ok(()),
        _ => Err(io::Error::last_os_error()),
    }
}

fn cstr(p: &Path) -> std::ffi::CString {
    use std::os::unix::ffi::OsStrExt as _;
    std::ffi::CString::new(p.as_os_str().as_bytes()).unwrap_or_default()
}

fn cwd() -> PathBuf {
    env::current_dir().unwrap_or_else(|_| "/".into())
}

fn no_userns() -> bool {
    env::var_os("DROIDUIN_NO_USERNS").is_some_and(|v| v == "1")
}

fn exit_code(status: i32) -> i32 {
    if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else {
        128 + libc::WTERMSIG(status)
    }
}

/// Where signals go: PID 1 (from `run`) or the app (from PID 1).
static TARGET: AtomicI32 = AtomicI32::new(0);

extern "C" fn forward(sig: libc::c_int) {
    let target = TARGET.load(Ordering::Relaxed);
    // SIGUSR1: the host process took a permission back; end the namespace.
    let sig = if sig == libc::SIGUSR1 {
        libc::SIGKILL
    } else {
        sig
    };
    // SAFETY: kill(2) is async-signal-safe.
    unsafe { libc::kill(target, sig) };
}

/// Forwards termination signals to [`TARGET`] (and with `revoke`, SIGUSR1 as SIGKILL).
fn forward_signals(revoke: bool) {
    let mut signals = vec![libc::SIGTERM, libc::SIGINT, libc::SIGHUP, libc::SIGQUIT];
    if revoke {
        signals.push(libc::SIGUSR1);
    }
    for sig in signals {
        // SAFETY: sigaction(2) with a zeroed struct naming an async-signal-safe handler.
        unsafe {
            let mut action: libc::sigaction = std::mem::zeroed();
            action.sa_sigaction = forward as *const () as usize;
            action.sa_flags = libc::SA_RESTART;
            libc::sigaction(sig, &action, std::ptr::null_mut());
        }
    }
}

/// The host socket, when this process runs sandboxed.
pub(crate) fn host_socket() -> Option<PathBuf> {
    env::var_os(HOST_SOCKET_ENV)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
}

/// Asks the host process for `request` (see [`host`]); `Err` when it refuses.
pub(crate) fn request(request: &[&str]) -> io::Result<()> {
    let socket = host_socket().ok_or_else(|| io::Error::other("not sandboxed"))?;
    let request: Vec<String> = request.iter().map(|s| (*s).to_owned()).collect();
    match send(&socket, &request)?.as_str() {
        "ok" => Ok(()),
        why => Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            why.to_owned(),
        )),
    }
}

/// Sends strings (each followed by a NUL, then end of stream) and returns the reply text.
fn send(socket: &Path, strings: &[String]) -> io::Result<String> {
    if !fs::metadata(socket)?.file_type().is_socket() {
        return Err(io::ErrorKind::NotFound.into());
    }
    let mut stream = UnixStream::connect(socket)?;
    stream.set_read_timeout(Some(std::time::Duration::from_secs(10)))?;
    for s in strings {
        stream.write_all(s.as_bytes())?;
        stream.write_all(b"\0")?;
    }
    stream.shutdown(std::net::Shutdown::Write)?;
    let mut reply = String::new();
    stream.read_to_string(&mut reply)?;
    Ok(reply)
}

/// The strings a [`send`] sent.
fn receive(stream: &mut UnixStream) -> io::Result<Vec<String>> {
    stream.set_read_timeout(Some(std::time::Duration::from_secs(5)))?;
    let mut bytes = Vec::new();
    stream.take(1 << 20).read_to_end(&mut bytes)?;
    // Each string ends with a NUL: the piece after the last one is empty.
    let mut strings: Vec<String> = bytes
        .split(|&b| b == 0)
        .map(|s| String::from_utf8_lossy(s).into_owned())
        .collect();
    strings.pop();
    Ok(strings)
}
