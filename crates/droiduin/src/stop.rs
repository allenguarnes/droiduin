//! `droiduin stop <package>`: ends a running app, as Android's Force stop, also when its main
//! thread hangs. The app's supervisor owns its process tree: the stop request goes to the
//! app's running instance (`launch::STOP`), whose supervisor sends every app process SIGTERM,
//! then SIGKILL after a short grace (`supervisor::stop`), sandboxed or not; a run that
//! records the app's AOT cache gets a longer one, to write its training data. If the instance
//! does not answer or the app is still there after [`WAIT`], the `run` process at the top
//! of the app's process tree is killed (`prefix::instance::holder`), which takes the rest
//! with it (a sandbox's PID namespace ends with its init; the processes of an unsandboxed app
//! die with their supervisor). A stopped app counts as stopped in the hub, not crashed.

use std::{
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

pub fn run(args: &[String]) -> Result<()> {
    let [package] = args else {
        return Err(USAGE.into());
    };
    if !manifest::is_valid_package(package) {
        return Err(format!("{package}: not a package name").into());
    }
    let prefix = Prefix::from_env()?;
    let dir = prefix.data_dir(package);
    if !instance::running(&dir, APP_INSTANCE) {
        println!("{package} is not running");
        return Ok(());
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
            if gone(&dir, wait) {
                println!("{package} stopped");
                return Ok(());
            }
            eprintln!("droiduin: {package} is still running; killing it");
        }
        Ok(reply) => eprintln!("droiduin: {package} did not take the stop ({reply}); killing it"),
        Err(e) => eprintln!("droiduin: {package} does not answer ({e}); killing it"),
    }
    let Some(pid) = holder.or_else(|| instance::holder(&dir, APP_INSTANCE)) else {
        if gone(&dir, Duration::ZERO) {
            println!("{package} stopped");
            return Ok(());
        }
        return Err(format!("{package}: its process is not found").into());
    };
    // SAFETY: kill(2) of the process that holds the app's instance lock (checked to have it
    // open, so not a reused pid).
    unsafe { libc::kill(pid, libc::SIGKILL) };
    if gone(&dir, KILLED_WAIT) {
        println!("{package} stopped (killed)");
        Ok(())
    } else {
        Err(format!("{package} is still running").into())
    }
}

/// Whether the app's instance lock is free within `wait`.
fn gone(dir: &std::path::Path, wait: Duration) -> bool {
    let deadline = Instant::now() + wait;
    loop {
        if !instance::running(dir, APP_INSTANCE) {
            return true;
        }
        if Instant::now() >= deadline {
            return false;
        }
        thread::sleep(Duration::from_millis(50));
    }
}
