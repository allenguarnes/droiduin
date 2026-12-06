//! Starting the `droiduin-webview` helper ([`Helper`]), and the launcher that starts it for
//! a sandboxed app process.
//!
//! A sandboxed app process leaves its mount table as it enters the sandbox
//! (`crate::sandbox`), and the kernel lets no process whose root is not its mount
//! namespace's create a user namespace, nor the programs it starts (user_namespaces(7),
//! `EPERM`): Chromium's sandbox, which is made of them, could not start under it. So each
//! such process forks a launcher as it enters ([`fork`]): a twin that enters the same
//! sandbox but keeps its mount table, in a user namespace of its own, where the app can
//! neither trace it nor read its `/proc` files (nor its helpers'), and serves the app
//! process's requests on a `SOCK_SEQPACKET` pair until that process is gone ([`serve`]).
//! Hiding its `/proc` files takes both the user namespace and the sandbox's `/proc` showing
//! a process only what it could trace (`sandbox::mounts::proc`): `mountinfo` has no check of
//! its own.
//!
//! "Gone" is the process's own end, which the launcher watches through a pidfd it inherits
//! from it, not the socket's: anything that still holds the app process's end of the socket
//! (a child it forked, which inherits every descriptor) would keep the socket open, and with
//! it the launcher, its helper and the helper's lock on the WebView profile, so that the
//! process the app starts next (a restart after an update or a first-run setup) finds the
//! profile "in use by another process". When the app process ends, however it ends, the
//! launcher kills its process group: itself, its helpers and their Chromium processes, none
//! of which leaves it (the launcher made the group, `sandbox::enter`).
//!
//! What it starts is not the app's to choose, or the app would have it read the mount table
//! on its behalf: only the helper beside this binary, with the prefix's CEF, in the app
//! process's environment as it was before its VM started ([`environment`]: the first
//! message, sent before any of the app's code runs), with the package and fonts dir the
//! launcher knows itself, and with the variables of [`VARIABLES`], which name data, never
//! code, each checked for its shape ([`valid`]). The messages after it are requests
//! ([`Helper::encode`]), each answered with the helper's pid or `error: <why>`. A process
//! without a launcher (no sandbox, Full access) starts the helper itself.

use std::{
    env,
    ffi::{OsStr, OsString},
    io,
    os::{
        fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
        unix::{
            ffi::{OsStrExt as _, OsStringExt as _},
            process::CommandExt as _,
        },
    },
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::OnceLock,
};

use super::{camera, helper_binary, pulse};
use crate::sandbox::net::{receive, send, seqpacket};

/// The variables a request may set for the helper: what only the app process knows when it
/// asks (its bridge socket listens, the user's proxy now, the renderer it was told to use).
const VARIABLES: [&str; 4] = [
    ::webview::bridge::ENV,
    ::webview::PROXY_ENV,
    ::webview::PROXY_BYPASS_ENV,
    ::webview::GPU_ENV,
];

/// Whether `value` has the shape variable `name` of [`VARIABLES`] takes for a helper with
/// its profile in `data_dir`.
fn valid(name: &str, value: &[u8], data_dir: &Path) -> bool {
    let Ok(text) = std::str::from_utf8(value) else {
        return false;
    };
    match name {
        ::webview::bridge::ENV => *value == *data_dir.join("bridge").as_os_str().as_bytes(),
        ::webview::GPU_ENV => text == "0",
        // `settings::proxy::Server`'s `host:port` (an HTTP proxy's host is never IPv6).
        ::webview::PROXY_ENV => text
            .rsplit_once(':')
            .is_some_and(|(host, port)| settings::proxy::Server::http(host, port).is_ok()),
        ::webview::PROXY_BYPASS_ENV => settings::proxy::parse_bypass(text).is_ok(),
        _ => false,
    }
}

/// This process's end of its launcher's socket.
static LAUNCHER: OnceLock<OwnedFd> = OnceLock::new();

/// What the launcher has of the app process it serves.
pub(crate) struct Twin {
    /// Its end of the socket.
    socket: OwnedFd,
    /// A pidfd of the app process: readable once it has ended.
    app: OwnedFd,
}

/// Forks this process's launcher (see the module docs). Returns its [`Twin`] in the launcher,
/// which finishes entering the sandbox and then calls [`serve`], and `None` in the app
/// process. Single-threaded callers only.
pub(crate) fn fork() -> io::Result<Option<Twin>> {
    let (ours, theirs) = seqpacket()?;
    // Opened here, as the launcher could not open it once its parent is gone.
    let app = pidfd_open(std::process::id())?;
    // SAFETY: fork(2) in a single-threaded process.
    match unsafe { libc::fork() } {
        -1 => Err(io::Error::last_os_error()),
        0 => Ok(Some(Twin {
            socket: theirs,
            app,
        })),
        _ => {
            let _ = LAUNCHER.set(ours);
            Ok(None)
        }
    }
}

/// A pidfd (close-on-exec) of process `pid`.
fn pidfd_open(pid: u32) -> io::Result<OwnedFd> {
    // SAFETY: pidfd_open(2) with integer arguments; the result is checked.
    match unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0) } {
        -1 => Err(io::Error::last_os_error()),
        // SAFETY: a new descriptor we own.
        fd => Ok(unsafe { OwnedFd::from_raw_fd(fd as RawFd) }),
    }
}

/// Sends the launcher this process's environment, the one its helpers get. Called once,
/// before the process starts its VM.
pub(crate) fn environment() {
    let Some(launcher) = LAUNCHER.get() else {
        return;
    };
    let mut block = Vec::new();
    for (name, value) in env::vars_os() {
        block.extend_from_slice(name.as_bytes());
        block.push(b'=');
        block.extend_from_slice(value.as_bytes());
        block.push(0);
    }
    if let Err(e) = send(launcher, &block, &[]) {
        eprintln!("W/droiduin: no WebView in this process: its launcher is gone: {e}");
        // The launcher takes its first message as its environment: it must never be one the
        // app's code sends. This ends it.
        // SAFETY: shutdown(2) on a socket this process owns.
        unsafe { libc::shutdown(launcher.as_raw_fd(), libc::SHUT_RDWR) };
    }
}

/// The launcher: see the module docs.
/// `package` is the app's.
pub(crate) fn serve(twin: Twin, package: &str) -> ! {
    // Named by the environment the launcher starts with: the app's own names no prefix.
    let prefix = prefix::Prefix::from_env().map_err(|e| e.to_string());
    let mut configured = false;
    let mut helpers = 0;
    loop {
        let Some((message, fds)) = next_request(&twin) else {
            if helpers > 0 {
                eprintln!("webview: the app process is gone: ending its WebView helpers");
            }
            // SAFETY: kill(2) of this process's own group (see the module docs), only when
            // this process leads it (its setsid succeeded: never another process's group),
            // then _exit(2), which ends this process, a fork, without the app process's exit
            // handlers, should the signal not have.
            unsafe {
                if libc::getpgrp() == libc::getpid() {
                    libc::kill(0, libc::SIGKILL);
                }
                libc::_exit(0)
            }
        };
        if !configured {
            configured = true;
            // SAFETY: the process is single-threaded until its first helper starts.
            unsafe { set_environment(&message) };
            continue;
        }
        let started = Helper::decode(&message, fds).and_then(|helper| {
            let prefix = prefix.as_ref().map_err(String::clone)?;
            // The view's, where the app process's VM finds them (`run::VmPaths`).
            let fonts = Path::new(crate::sandbox::paths::FRAMEWORK).join("fonts");
            helper.spawn(prefix, package, Some(&fonts))
        });
        let reply = match started {
            Ok(started) => {
                helpers += 1;
                let pid = started.child.id().to_string();
                std::thread::spawn(|| started.wait());
                pid
            }
            Err(e) => format!("error: {e}"),
        };
        let _ = send(&twin.socket, reply.as_bytes(), &[]);
    }
}

/// The app process's next message, `None` once that process has ended (whatever still holds
/// its end of the socket) or closed the socket.
fn next_request(twin: &Twin) -> Option<(Vec<u8>, Vec<OwnedFd>)> {
    let mut fds = [twin.socket.as_raw_fd(), twin.app.as_raw_fd()].map(|fd| libc::pollfd {
        fd,
        events: libc::POLLIN,
        revents: 0,
    });
    loop {
        // SAFETY: poll(2) on a live array of its length.
        if unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, -1) } >= 0 {
            break;
        }
        if io::Error::last_os_error().kind() != io::ErrorKind::Interrupted {
            return None;
        }
    }
    if fds[1].revents != 0 {
        return None;
    }
    receive(&twin.socket)
        .ok()
        .filter(|(message, _)| !message.is_empty())
}

/// Replaces the environment with `block` ([`environment`]'s).
///
/// # Safety
/// No other thread may read or write the environment.
unsafe fn set_environment(block: &[u8]) {
    for (name, _) in env::vars_os() {
        // SAFETY: the caller's.
        unsafe { env::remove_var(name) };
    }
    for entry in block.split(|&b| b == 0) {
        if let Some(at) = entry.iter().position(|&b| b == b'=').filter(|&at| at > 0) {
            let (name, value) = (&entry[..at], &entry[at + 1..]);
            // SAFETY: the caller's.
            unsafe { env::set_var(OsStr::from_bytes(name), OsStr::from_bytes(value)) };
        }
    }
}

/// A helper to start.
pub(super) struct Helper {
    /// Where its profile goes.
    pub(super) data_dir: PathBuf,
    /// What its environment adds, of [`VARIABLES`].
    pub(super) vars: Vec<(&'static str, OsString)>,
    /// Its end of the connection.
    pub(super) socket: OwnedFd,
    /// The audio endpoint's dir and cookie (`pulse`), when there is one.
    pub(super) pulse: Option<(OwnedFd, PathBuf)>,
    /// The camera file (`camera`), when there is one.
    pub(super) camera: Option<OwnedFd>,
}

/// A helper this process started. What it reaches through this process (the camera file)
/// stays open until it is waited for.
pub(super) struct Started {
    child: Child,
    _helper: Helper,
}

impl Started {
    /// Waits for the helper to exit, and logs how it did.
    pub(super) fn wait(mut self) {
        let status = self.child.wait();
        eprintln!("webview: droiduin-webview exited: {status:?}");
    }
}

impl Helper {
    /// Starts it for app `package`, through this process's launcher when it has one (which
    /// knows the package itself). Returns the helper's pid, and the helper to wait for when
    /// this process started it itself.
    pub(super) fn start(self, package: &str) -> Result<(u32, Option<Started>), String> {
        let Some(launcher) = LAUNCHER.get() else {
            let prefix = prefix::Prefix::from_env().map_err(|e| e.to_string())?;
            let fonts = crate::natives::graphics::text::fonts_dir();
            let started = self.spawn(&prefix, package, fonts.map(PathBuf::as_path))?;
            return Ok((started.child.id(), Some(started)));
        };
        let mut fds = vec![self.socket.as_fd()];
        fds.extend(self.pulse.iter().map(|(dir, _)| dir.as_fd()));
        fds.extend(self.camera.iter().map(|camera| camera.as_fd()));
        let (reply, _) = send(launcher, &self.encode(), &fds)
            .and_then(|()| receive(launcher))
            .map_err(|e| format!("the WebView launcher is gone: {e}"))?;
        if reply.is_empty() {
            return Err("the WebView launcher is gone".into());
        }
        let reply = String::from_utf8_lossy(&reply);
        match reply.parse() {
            Ok(pid) => Ok((pid, None)),
            Err(_) => Err(reply.trim_start_matches("error: ").to_owned()),
        }
    }

    /// A request: the data dir, the cookie (empty: no audio endpoint), `camera` (empty: no
    /// camera file), then the variables as `NAME=value`, NUL-separated; the descriptors go
    /// with it: the socket, the endpoint's dir, the camera file.
    fn encode(&self) -> Vec<u8> {
        let cookie = self.pulse.as_ref().map(|(_, cookie)| cookie.as_os_str());
        let mut out = self.data_dir.as_os_str().as_bytes().to_vec();
        out.push(0);
        out.extend_from_slice(cookie.unwrap_or_default().as_bytes());
        out.push(0);
        out.extend_from_slice(self.camera.as_ref().map_or(b"", |_| b"camera".as_slice()));
        for (name, value) in &self.vars {
            out.push(0);
            out.extend_from_slice(name.as_bytes());
            out.push(b'=');
            out.extend_from_slice(value.as_bytes());
        }
        out
    }

    /// The helper of request `message` and its descriptors; refuses variables outside
    /// [`VARIABLES`] and values of the wrong shape ([`valid`]).
    fn decode(message: &[u8], fds: Vec<OwnedFd>) -> Result<Helper, String> {
        let mut fields = message.split(|&b| b == 0);
        let mut path = || fields.next().map(|f| PathBuf::from(OsStr::from_bytes(f)));
        let (Some(data_dir), Some(cookie), Some(camera)) = (path(), path(), path()) else {
            return Err("bad request".into());
        };
        // The helper's arguments are Chromium's too: one starting with `--` is a switch.
        if !data_dir.is_absolute() {
            return Err("a data dir that is no absolute path".into());
        }
        let mut fds = fds.into_iter();
        let socket = fds.next().ok_or("no socket")?;
        let pulse = match cookie.as_os_str().is_empty() {
            true => None,
            false => Some((fds.next().ok_or("no audio endpoint")?, cookie)),
        };
        let camera = match camera.as_os_str().is_empty() {
            true => None,
            false => Some(fds.next().ok_or("no camera file")?),
        };
        let vars = fields
            .map(|field| {
                let at = field.iter().position(|&b| b == b'=').unwrap_or(field.len());
                let name = VARIABLES.iter().find(|v| v.as_bytes() == &field[..at]);
                let value = field.get(at + 1..).unwrap_or_default();
                let name = *name.filter(|name| valid(name, value, &data_dir))?;
                Some((name, OsString::from_vec(value.to_vec())))
            })
            .collect::<Option<_>>()
            .ok_or("a variable the helper does not take, or a value it does not")?;
        Ok(Helper {
            data_dir,
            vars,
            socket,
            pulse,
            camera,
        })
    }

    /// Starts it as a child of this process, with `prefix`'s CEF, for app `package` (the
    /// `X-Requested-With` header), with the bundled fonts in `fonts`, as the app's. It
    /// inherits the socket and the endpoint's dir and loses `WAYLAND_DISPLAY`/`DISPLAY`.
    fn spawn(
        self,
        prefix: &prefix::Prefix,
        package: &str,
        fonts: Option<&Path>,
    ) -> Result<Started, String> {
        let helper = helper_binary().ok_or("droiduin-webview is not installed next to droiduin")?;
        let cef = prefix
            .cef()
            .current_dir()
            .ok_or("the WebView component (CEF) is not installed")?;
        let mut command = Command::new(&helper);
        command
            .arg("--fd")
            .arg(self.socket.as_raw_fd().to_string())
            .arg("--data-dir")
            .arg(&self.data_dir)
            .env("DROIDUIN_CEF_DIR", &cef)
            .env("DROIDUIN_WEBVIEW_PACKAGE", package)
            .envs(self.vars.iter().map(|(name, value)| (name, value)))
            .env_remove("WAYLAND_DISPLAY")
            .env_remove("DISPLAY")
            .stdin(Stdio::null());
        // Pages get the app's fonts, as Android's WebView gets the system's.
        if let Some(fonts) = fonts {
            command.env("DROIDUIN_FONTS_DIR", fonts);
        }
        let mut inherited: Vec<RawFd> = vec![self.socket.as_raw_fd()];
        match &self.pulse {
            Some((dir, cookie)) => {
                command.envs(pulse::env(dir.as_raw_fd(), cookie));
                inherited.push(dir.as_raw_fd());
            }
            // Without the endpoint pages play and record nothing; never the desktop's
            // sound server.
            None => {
                command.env("PULSE_SERVER", "unix:/dev/null");
            }
        }
        let camera = self.camera.as_ref();
        if let Some(link) = camera.and_then(|c| camera::link(&self.data_dir, c)) {
            command.env(::webview::CAMERA_ENV, link);
        }
        // SAFETY: only async-signal-safe fcntls between fork and exec, on descriptors this
        // process keeps open.
        unsafe {
            command.pre_exec(move || {
                for &fd in &inherited {
                    rustix::io::fcntl_setfd(
                        rustix::fd::BorrowedFd::borrow_raw(fd),
                        rustix::io::FdFlags::empty(),
                    )?;
                }
                Ok(())
            });
        }
        let child = command
            .spawn()
            .map_err(|e| format!("{}: {e}", helper.display()))?;
        Ok(Started {
            child,
            _helper: self,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn helper() -> Helper {
        let (socket, dir) = seqpacket().unwrap();
        Helper {
            data_dir: "/data/user/0/a.b/app_webview".into(),
            vars: vec![
                (
                    ::webview::bridge::ENV,
                    "/data/user/0/a.b/app_webview/bridge".into(),
                ),
                (::webview::PROXY_ENV, "proxy.lan:3128".into()),
                (::webview::PROXY_BYPASS_ENV, "localhost,*.lan".into()),
                (::webview::GPU_ENV, "0".into()),
            ],
            socket,
            pulse: Some((dir, "/data/user/0/a.b/app_webview/cookie".into())),
            camera: None,
        }
    }

    #[test]
    fn the_app_process_ending_ends_the_launcher() {
        let (app_end, socket) = seqpacket().unwrap();
        let mut app = Command::new("sleep").arg("0.3").spawn().unwrap();
        let twin = Twin {
            socket,
            app: pidfd_open(app.id()).unwrap(),
        };
        send(&app_end, b"request", &[]).unwrap();
        assert_eq!(next_request(&twin).unwrap().0, b"request");
        // The app process's end stays open, as in a child it forked: its exit counts.
        assert!(next_request(&twin).is_none());
        app.wait().unwrap();
        drop(app_end);
    }

    #[test]
    fn a_request_names_only_the_helpers_variables() {
        let sent = helper();
        let got = helper();
        let decoded = Helper::decode(&sent.encode(), vec![got.socket, got.pulse.unwrap().0]);
        let decoded = decoded.unwrap();
        assert_eq!(decoded.data_dir, sent.data_dir);
        assert_eq!(decoded.vars, sent.vars);
        assert_eq!(decoded.pulse.unwrap().1, sent.pulse.as_ref().unwrap().1);

        let mut request = sent.encode();
        request.extend_from_slice(b"\0LD_PRELOAD=/data/user/0/a.b/lib.so");
        let got = helper();
        let refused = Helper::decode(&request, vec![got.socket, got.pulse.unwrap().0]);
        assert!(refused.is_err());

        // What the launcher knows itself, values of the wrong shape.
        for var in [
            "DROIDUIN_WEBVIEW_PACKAGE=a.b",
            "DROIDUIN_FONTS_DIR=/data/user/0/a.b/fonts",
            "DROIDUIN_WEBVIEW_BRIDGE=/run/user/1000/bus",
            "DROIDUIN_WEBVIEW_GPU=1",
            "DROIDUIN_WEBVIEW_PROXY=proxy.lan:3128 --no-sandbox",
            "DROIDUIN_WEBVIEW_PROXY_BYPASS=--no-sandbox",
        ] {
            let mut request = sent.encode();
            request.push(0);
            request.extend_from_slice(var.as_bytes());
            let got = helper();
            let refused = Helper::decode(&request, vec![got.socket, got.pulse.unwrap().0]);
            assert!(refused.is_err(), "{var}");
        }

        // Not a path: Chromium would read it as a switch.
        let mut switch = helper();
        switch.data_dir = "--renderer-cmd-prefix=/data/user/0/a.b/x".into();
        let got = helper();
        let refused = Helper::decode(&switch.encode(), vec![got.socket, got.pulse.unwrap().0]);
        assert!(refused.is_err());
    }
}
