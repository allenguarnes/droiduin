//! Runs the app inside a headless `cage` and finds cage's Wayland socket.
//!
//! Isolation by construction: cage gets a fresh, empty, `0700`
//! `XDG_RUNTIME_DIR` of its own, so the only socket that can appear there is
//! the one it creates. The inherited `WAYLAND_DISPLAY`/`WAYLAND_SOCKET`/
//! `DISPLAY`/`DBUS_SESSION_BUS_ADDRESS` are removed from cage's (and so the
//! app's) environment, and the connection is checked with `SO_PEERCRED` to
//! belong to the spawned cage process. Anything unexpected is a refusal, never a fallback.
//!
//! cage lets clients decorate, so Droiduin would draw its own title bar there; the app gets
//! `DROIDUIN_CAPTION=off` unless this process has `DROIDUIN_CAPTION` set, so tests see the
//! content at the output's origin. Tests of the title bar pass `env DROIDUIN_CAPTION=always`
//! in the app's command.

use std::fs::{self, DirBuilder, File};
use std::io::Write;
use std::os::unix::fs::{DirBuilderExt, FileTypeExt};
use std::os::unix::net::UnixStream;
use std::os::unix::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::{Child, ChildStdin, Command, ExitStatus, Stdio};
use std::time::{Duration, Instant};

use rustix::process::{Pid, Signal, kill_process_group};

pub struct Cage {
    child: Child,
    runtime_dir: PathBuf,
    /// Holds the app at the gate until `release`.
    gate: Option<ChildStdin>,
    status: Option<ExitStatus>,
}

impl Cage {
    /// Starts cage with one headless output. The app waits at a shell gate
    /// until `release`, so the output can be configured before it maps.
    /// The app's (and cage's) stdout/stderr go to `log` when given. `renderer` is the
    /// wlroots renderer (`WLR_RENDERER`).
    pub fn spawn(app: &[String], renderer: &str, log: Option<&Path>) -> Result<Cage, String> {
        let base =
            std::env::var_os("XDG_RUNTIME_DIR").map_or_else(std::env::temp_dir, PathBuf::from);
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap_or_default();
        let runtime_dir = base.join(format!(
            "wl-inject-{}-{}",
            std::process::id(),
            nanos.subsec_nanos()
        ));
        // `create` fails if the path exists, so the directory is always ours and empty.
        DirBuilder::new()
            .mode(0o700)
            .create(&runtime_dir)
            .map_err(|e| format!("create {}: {e}", runtime_dir.display()))?;

        let mut cmd = Command::new("cage");
        cmd.arg("--")
            .args([
                "sh",
                "-c",
                // The app writes to the log alone (`WL_INJECT_APP_LOG`, when there is one):
                // cage's and Xwayland's own messages go beside it, so they can't split app
                // lines that tests match.
                "read _ && if [ -n \"$WL_INJECT_APP_LOG\" ]; then exec \"$@\" >> \"$WL_INJECT_APP_LOG\" 2>&1; else exec \"$@\"; fi",
                "wl-inject-gate",
            ])
            .args(app)
            .env_remove("WAYLAND_DISPLAY")
            .env_remove("WAYLAND_SOCKET")
            .env_remove("DISPLAY")
            // No session bus either (portals live there); with the private
            // runtime dir, the default `$XDG_RUNTIME_DIR/bus` doesn't exist.
            .env_remove("DBUS_SESSION_BUS_ADDRESS")
            .env("XDG_RUNTIME_DIR", &runtime_dir)
            .env("WLR_BACKENDS", "headless")
            .env("WLR_RENDERER", renderer)
            .env("WLR_HEADLESS_OUTPUTS", "1")
            .env("WLR_LIBINPUT_NO_DEVICES", "1")
            .env(
                "DROIDUIN_CAPTION",
                std::env::var_os("DROIDUIN_CAPTION").unwrap_or_else(|| "off".into()),
            )
            .stdin(Stdio::piped())
            .process_group(0);
        if let Some(log) = log {
            File::create(log).map_err(|e| format!("create {}: {e}", log.display()))?;
            let mut compositor = log.as_os_str().to_owned();
            compositor.push(".compositor");
            let compositor = PathBuf::from(compositor);
            let f = File::create(&compositor)
                .map_err(|e| format!("create {}: {e}", compositor.display()))?;
            let f2 = f.try_clone().map_err(|e| e.to_string())?;
            cmd.env("WL_INJECT_APP_LOG", log).stdout(f).stderr(f2);
        }
        // SAFETY: prctl is async-signal-safe and touches no parent state.
        unsafe {
            cmd.pre_exec(|| {
                rustix::process::set_parent_process_death_signal(Some(Signal::KILL))?;
                Ok(())
            });
        }
        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(e) => {
                let _ = fs::remove_dir_all(&runtime_dir);
                return Err(format!("spawn cage: {e}"));
            }
        };
        let gate = child.stdin.take();
        Ok(Cage {
            child,
            runtime_dir,
            gate,
            status: None,
        })
    }

    /// Waits for cage's socket in the private runtime dir and connects to it.
    /// Refuses unless exactly one socket appears and its peer is our cage.
    pub fn connect(&mut self) -> Result<UnixStream, String> {
        let deadline = Instant::now() + Duration::from_secs(10);
        let path = loop {
            let sockets = self.sockets()?;
            match sockets.len() {
                1 => break sockets.into_iter().next().unwrap(),
                0 if Instant::now() < deadline => {}
                0 => {
                    return Err(
                        "refusing: cage created no socket in its private runtime dir".into(),
                    );
                }
                n => return Err(format!("refusing: {n} sockets in the private runtime dir")),
            }
            if let Some(s) = self.try_status()? {
                return Err(format!("cage exited before creating its socket ({s})"));
            }
            std::thread::sleep(Duration::from_millis(10));
        };
        let stream =
            UnixStream::connect(&path).map_err(|e| format!("connect {}: {e}", path.display()))?;
        let peer = rustix::net::sockopt::socket_peercred(&stream).map_err(|e| e.to_string())?;
        if peer.pid.as_raw_nonzero().get() as u32 != self.child.id() {
            return Err(format!(
                "refusing: {} is served by pid {:?}, not our cage",
                path.display(),
                peer.pid
            ));
        }
        Ok(stream)
    }

    fn sockets(&self) -> Result<Vec<PathBuf>, String> {
        let mut out = Vec::new();
        for e in fs::read_dir(&self.runtime_dir).map_err(|e| e.to_string())? {
            let e = e.map_err(|e| e.to_string())?;
            let is_socket = e.file_type().is_ok_and(|t| t.is_socket());
            if is_socket && e.file_name().to_string_lossy().starts_with("wayland-") {
                out.push(e.path());
            }
        }
        Ok(out)
    }

    /// Lets the app start.
    pub fn release(&mut self) -> Result<(), String> {
        let mut gate = self.gate.take().ok_or("app already released")?;
        gate.write_all(b"\n")
            .map_err(|e| format!("release app: {e}"))
    }

    /// Cage's exit status if it has exited.
    pub fn try_status(&mut self) -> Result<Option<ExitStatus>, String> {
        if self.status.is_none() {
            self.status = self.child.try_wait().map_err(|e| e.to_string())?;
        }
        Ok(self.status)
    }

    /// Waits up to `timeout` for cage to exit by itself.
    pub fn wait_exit(&mut self, timeout: Duration) -> Result<ExitStatus, String> {
        let deadline = Instant::now() + timeout;
        loop {
            if let Some(s) = self.try_status()? {
                return Ok(s);
            }
            if Instant::now() >= deadline {
                return Err(format!(
                    "cage still running after {} ms",
                    timeout.as_millis()
                ));
            }
            std::thread::sleep(Duration::from_millis(20));
        }
    }

    /// Stops cage and everything it started (the app, Xwayland): SIGTERM to
    /// the process group, SIGKILL after 3 s.
    fn stop(&mut self) {
        let Some(pgid) = Pid::from_raw(self.child.id() as i32) else {
            return;
        };
        if matches!(self.try_status(), Ok(None)) {
            let _ = kill_process_group(pgid, Signal::TERM);
            if self.wait_exit(Duration::from_secs(3)).is_err() {
                let _ = self.child.kill();
                let _ = self.child.wait();
            }
        }
        // Leftovers (an app that outlived cage) go too; ESRCH is fine.
        let _ = kill_process_group(pgid, Signal::KILL);
    }
}

impl Drop for Cage {
    fn drop(&mut self) {
        self.stop();
        let _ = fs::remove_dir_all(&self.runtime_dir);
    }
}
