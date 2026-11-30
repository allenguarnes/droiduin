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
    let runtime = env::var_os("XDG_RUNTIME_DIR")
        .filter(|d| !d.is_empty())
        .ok_or_else(|| io::Error::other("XDG_RUNTIME_DIR is not set"))?;
    let root = prefix.root.canonicalize()?;
    let default = env::var_os("DROIDUIN_ROOT").is_none_or(|r| r.is_empty());
    let socket = system::client::socket_path(runtime.as_ref(), &root, default);
    let broker = system::client::broker_beside(&env::current_exe()?);
    let log = prefix.log_file("droiduin-system");
    if let Some(dir) = log.parent() {
        std::fs::create_dir_all(dir)?;
    }
    // The opener's display, for apps the broker starts for this app's activity starts.
    let env = system::client::display_env();
    system::client::open(&socket, &broker, &log, uid, package, &env).map(|(conn, _pid)| conn)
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
