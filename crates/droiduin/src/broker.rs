//! An app's connection to the `droiduin-system` broker (Binder between apps; the `system`
//! crate). Only trusted code opens one, stamping it with the package's uid from
//! `packages.list`: `run`'s own process for an app on the host, the sandbox host for a
//! sandboxed app, which hands the connection into the sandbox (its `binder` request), so a
//! sandboxed app never reaches the broker's socket or chooses its own identity.

use std::{env, io, os::fd::OwnedFd};

use prefix::{Prefix, packages};
use system::{am, parcel::Reader};

/// The system's uid (`Process.SYSTEM_UID`) and package, for the host's own calls.
const SYSTEM_UID: u32 = 1000;
const SYSTEM_PACKAGE: &str = "android";

/// A broker connection for `package` of `prefix`, starting the broker when none runs.
pub(crate) fn open(prefix: &Prefix, package: &str) -> io::Result<OwnedFd> {
    // An APK file run without an install has the first app uid (`run`).
    let uid = packages::uid(&prefix.packages_list(), package)?.unwrap_or(packages::FIRST_UID - 1);
    open_as(prefix, uid, package)
}

/// A connection of the system (the hub's account management, `droiduin accounts`).
pub(crate) fn open_system(prefix: &Prefix) -> io::Result<OwnedFd> {
    open_as(prefix, SYSTEM_UID, SYSTEM_PACKAGE)
}

/// A connection of `package` as `uid` (an isolated process of it: the broker accepts only a
/// uid it gave that package).
pub(crate) fn open_as(prefix: &Prefix, uid: u32, package: &str) -> io::Result<OwnedFd> {
    let socket = socket(prefix)?;
    let broker = system::client::broker_beside(&env::current_exe()?);
    let log = prefix.log_file("droiduin-system");
    if let Some(dir) = log.parent() {
        std::fs::create_dir_all(dir)?;
    }
    // The opener's display, for apps the broker starts for this app's activity starts.
    let env = system::client::display_env();
    system::client::open(&socket, &broker, &log, uid, package, &env).map(|(conn, _pid)| conn)
}

/// The broker socket of `prefix`.
fn socket(prefix: &Prefix) -> io::Result<std::path::PathBuf> {
    let runtime = env::var_os("XDG_RUNTIME_DIR")
        .filter(|d| !d.is_empty())
        .ok_or_else(|| io::Error::other("XDG_RUNTIME_DIR is not set"))?;
    let root = prefix.root.canonicalize()?;
    let default = env::var_os("DROIDUIN_ROOT").is_none_or(|r| r.is_empty());
    Ok(system::client::socket_path(
        runtime.as_ref(),
        &root,
        default,
    ))
}

/// Tells the broker of `prefix`, if one runs, that `package` was force stopped, uninstalled
/// or its data cleared: its alarms and `PendingIntent` records go, as Android's. With no
/// broker running there are none.
pub(crate) fn force_stopped(prefix: &Prefix, package: &str) -> io::Result<()> {
    let opened = system::client::open_running(
        &socket(prefix)?,
        SYSTEM_UID,
        SYSTEM_PACKAGE,
        &system::client::display_env(),
    )?;
    let Some((conn, _)) = opened else {
        return Ok(());
    };
    let mut w = system::parcel::Writer::new();
    w.string(Some(package));
    let reply = am::call(&conn, am::FORCE_STOP, &w.data)?;
    match Reader::new(&reply).int() {
        Some(am::RESULT_OK) => Ok(()),
        s => Err(io::Error::other(format!(
            "droiduin-system refused FORCE_STOP ({s:?})"
        ))),
    }
}

/// `droiduin boot-completed`: tells the prefix's broker the user's session started, so it
/// sends `BOOT_COMPLETED` to the apps that receive it (the login unit `droiduin-boot.service`).
pub fn boot_completed(args: &[String]) -> crate::Result<()> {
    if !args.is_empty() {
        return Err(crate::USAGE.into());
    }
    send_boot_completed(&Prefix::from_env()?)?;
    Ok(())
}

/// Asks the broker of `prefix` (started if none runs) to send `BOOT_COMPLETED`.
pub(crate) fn send_boot_completed(prefix: &Prefix) -> io::Result<()> {
    let conn = open_system(prefix)?;
    let reply = am::call(&conn, am::BOOT_COMPLETED, &[])?;
    match Reader::new(&reply).int() {
        Some(am::RESULT_OK) => Ok(()),
        s => Err(io::Error::other(format!(
            "droiduin-system refused BOOT_COMPLETED ({s:?})"
        ))),
    }
}

/// Asks the broker of `prefix` (started if none runs) to send `MY_PACKAGE_REPLACED` to
/// `package`, which was just updated.
pub(crate) fn send_package_replaced(prefix: &Prefix, package: &str) -> io::Result<()> {
    let conn = open_system(prefix)?;
    let mut w = system::parcel::Writer::new();
    w.string(Some(package));
    let reply = am::call(&conn, am::PACKAGE_REPLACED, &w.data)?;
    match Reader::new(&reply).int() {
        Some(am::RESULT_OK) => Ok(()),
        s => Err(io::Error::other(format!(
            "droiduin-system refused PACKAGE_REPLACED ({s:?})"
        ))),
    }
}

/// Starts the broker of `prefix` if none runs, and lets it be: it restores the alarms the
/// one before it kept (`droiduin-system`'s `alarms`), and stays while any is set.
pub(crate) fn start(prefix: &Prefix) -> io::Result<()> {
    open_system(prefix).map(drop)
}
