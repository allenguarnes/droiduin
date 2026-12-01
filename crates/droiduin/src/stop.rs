//! `droiduin stop <package>`: ends a running app, as Android's Force stop, also when its main
//! thread hangs. The app's supervisor owns its process tree: the stop request goes to the
//! app's running instance (`launch::STOP`), whose supervisor sends every app process SIGTERM,
//! then SIGKILL after a short grace (`supervisor::stop`), sandboxed or not; a run that
//! records the app's AOT cache gets a longer one, to write its training data. If the instance
//! does not answer or the app is still there after [`WAIT`], the `run` process at the top
//! of the app's process tree is killed (`prefix::instance::holder`), which takes the rest
//! with it (a sandbox's PID namespace ends with its init; the processes of an unsandboxed app
//! die with their supervisor). A stopped app counts as stopped in the hub, not crashed. Its
//! alarms and `PendingIntent` records go too, also when it doesn't run ([`force_stop`]), and
//! it is stopped in Android's sense until it is launched or used again (`prefix::stopped`):
//! implicit broadcasts, `BOOT_COMPLETED` among them, don't start it.

use std::{
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
    thread,
    time::{Duration, Instant},
};

use prefix::{APP_INSTANCE, Prefix, instance};

use crate::{Result, USAGE, cds, launch, manifest, supervisor};

/// How long the app gets to end through its supervisor (its SIGTERM grace and more; a run
/// that records the AOT cache gets `supervisor::RECORDING_GRACE` on top).
const WAIT: Duration = Duration::from_secs(5);
/// How long the instance may take to answer the request.
const ANSWER: Duration = Duration::from_secs(2);
/// How long a killed tree may take to go.
const KILLED_WAIT: Duration = Duration::from_secs(3);
/// How often [`gone`] looks at the instance lock.
const RECHECK: Duration = Duration::from_millis(50);

pub fn run(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err(USAGE.into());
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("{package}: not a package name").into());
    }
    let prefix = Prefix::from_env()?;
    let result = force_stop(&prefix, package)?;
    // The user's force stop: implicit broadcasts no longer start it until it is used again
    // (`prefix::stopped`), as Android's.
    if let Err(e) = prefix::stopped::set(&prefix, package, true) {
        eprintln!("droiduin: warning: {package} not marked stopped: {e}");
    }
    match result {
        Some(how) => println!("{package} {how}"),
        None => println!("{package} is not running"),
    }
    Ok(())
}

/// Force stops `package` of `prefix`, as Android's: ends the app if it runs (how it went,
/// `None` when it didn't run), then its alarms and `PendingIntent` records go, which the
/// broker keeps also while the app doesn't run (`broker::force_stopped`). Also for an
/// uninstall and for clearing the app's data, which force stop the app on Android too.
pub(crate) fn force_stop(prefix: &Prefix, package: &str) -> Result<Option<&'static str>> {
    let ended = end(prefix, package)?;
    if let Err(e) = crate::broker::force_stopped(prefix, package) {
        eprintln!("droiduin: warning: {package}'s alarms may stay: {e}");
    }
    Ok(ended)
}

/// Ends the app's processes (see the module doc): how, `None` when it doesn't run. Unlike
/// [`force_stop`], its alarms and `PendingIntent` records stay (`setup` moving background apps
/// to a new version).
pub(crate) fn end(prefix: &Prefix, package: &str) -> Result<Option<&'static str>> {
    let dir = prefix.data_dir(package);
    if !instance::running(&dir, APP_INSTANCE) {
        return Ok(None);
    }
    // Who to kill if the request goes unanswered, read while it surely still runs.
    let holder = instance::holder(&dir, APP_INSTANCE);
    let message = [launch::STOP.to_owned()];
    let wait = match cds::busy(&prefix.app_dir(package)) {
        true => WAIT + supervisor::RECORDING_GRACE,
        false => WAIT,
    };
    match instance::send(&dir, APP_INSTANCE, &message, ANSWER) {
        Ok(reply) if reply == "stopping" => {
            if gone(&dir, wait, holder) {
                return Ok(Some("stopped"));
            }
            eprintln!("droiduin: {package} is still running; killing it");
        }
        Ok(reply) => eprintln!("droiduin: {package} did not take the stop ({reply}); killing it"),
        Err(e) => eprintln!("droiduin: {package} does not answer ({e}); killing it"),
    }
    let Some(pid) = holder.or_else(|| instance::holder(&dir, APP_INSTANCE)) else {
        if gone(&dir, Duration::ZERO, None) {
            return Ok(Some("stopped"));
        }
        return Err(format!("{package}: its process is not found").into());
    };
    // SAFETY: kill(2) of the process that holds the app's instance lock (checked to have it
    // open, so not a reused pid).
    unsafe { libc::kill(pid, libc::SIGKILL) };
    if gone(&dir, KILLED_WAIT, Some(pid)) {
        Ok(Some("stopped (killed)"))
    } else {
        Err(format!("{package} is still running").into())
    }
}

/// Whether the app's instance lock is free within `wait`. Looks again every [`RECHECK`], and
/// at once when `holder`, the process that holds it, exits.
fn gone(dir: &std::path::Path, wait: Duration, holder: Option<i32>) -> bool {
    let deadline = Instant::now() + wait;
    // SAFETY: pidfd_open(2) of a pid; the descriptor it returns is ours alone.
    let mut pidfd = holder
        .map(|pid| unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0) } as RawFd)
        .filter(|&fd| fd >= 0)
        // SAFETY: a descriptor just opened, owned by nothing else.
        .map(|fd| unsafe { OwnedFd::from_raw_fd(fd) });
    loop {
        if !instance::running(dir, APP_INSTANCE) {
            return true;
        }
        let left = deadline.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return false;
        }
        let nap = left.min(RECHECK);
        match &pidfd {
            Some(fd) => {
                let mut p = libc::pollfd {
                    fd: fd.as_raw_fd(),
                    events: libc::POLLIN,
                    revents: 0,
                };
                // SAFETY: poll(2) on one live pollfd.
                unsafe { libc::poll(&mut p, 1, nap.as_millis() as i32) };
                if p.revents != 0 {
                    // Exited (it stays readable): the lock is looked at as without it.
                    pidfd = None;
                }
            }
            None => thread::sleep(nap),
        }
    }
}
