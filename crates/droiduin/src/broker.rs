//! An app's connection to the `droiduin-system` broker (Binder between apps; the `system`
//! crate). Only trusted code opens one, stamping it with the package's uid from
//! `packages.list`: `run`'s own process for an app on the host, the sandbox host for a
//! sandboxed app, which hands the connection into the sandbox (its `binder` request), so a
//! sandboxed app never reaches the broker's socket or chooses its own identity.

use std::{env, io, os::fd::OwnedFd};

use prefix::{Prefix, packages};

/// A broker connection for `package` of `prefix`, starting the broker when none runs.
pub(crate) fn open(prefix: &Prefix, package: &str) -> io::Result<OwnedFd> {
    let runtime = env::var_os("XDG_RUNTIME_DIR")
        .filter(|d| !d.is_empty())
        .ok_or_else(|| io::Error::other("XDG_RUNTIME_DIR is not set"))?;
    let root = prefix.root.canonicalize()?;
    let default = env::var_os("DROIDUIN_ROOT").is_none_or(|r| r.is_empty());
    let socket = system::client::socket_path(runtime.as_ref(), &root, default);
    let broker = system::client::broker_beside(&env::current_exe()?);
    // An APK file run without an install has the first app uid (`run`).
    let uid = packages::uid(&prefix.packages_list(), package)?.unwrap_or(packages::FIRST_UID - 1);
    let log = prefix.log_file("droiduin-system");
    if let Some(dir) = log.parent() {
        std::fs::create_dir_all(dir)?;
    }
    // The opener's display, for apps the broker starts for this app's activity starts.
    let env = system::client::display_env();
    system::client::open(&socket, &broker, &log, uid, package, &env).map(|(conn, _pid)| conn)
}
