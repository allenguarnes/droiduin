//! The VPN app's side (`android.net.VpnService`), run outside its sandbox: by its sandbox
//! host (`vpn-*` requests, `crate::sandbox::host`), or in the app's own process for an app
//! on the host (Full access). The `request_*` functions are the app's side of each, through
//! the sandbox host when sandboxed.
//!
//! - [`prepare`]: whether the user consented to the app's VPN (stored with its permissions,
//!   `settings::Permissions::vpn`); if so it becomes the prefix's VPN app, as AOSP's
//!   `prepareVpn`: another app's running VPN is revoked.
//! - [`confirm`]: the consent dialog (AOSP's `ConfirmDialog`), drawn outside the app
//!   (`crate::consent::vpn`), which stores the answer.
//! - [`establish`]: with consent, ends the prefix's running VPN (another app's is revoked,
//!   the app's own replaced) under the prefix's VPN lock, starts the holder
//!   ([`super::holder`]) and hands its TUN descriptor to the app.
//! - [`wait`]: blocks until the app's VPN ends, saying how (`revoked` calls the app's
//!   `onRevoke`).
//! - [`consent_changed`]: the hub took the consent back: the running VPN is revoked.

use std::{
    fs::File,
    io,
    os::{
        fd::{AsRawFd as _, OwnedFd},
        unix::process::CommandExt as _,
    },
    process::{Command, Stdio},
    sync::{Arc, Mutex},
    time::Duration,
};

use prefix::Prefix;
use settings::Permissions;

use super::{
    super::{receive, send, seqpacket},
    config::Config,
    holder::CONTROL_FD,
};

/// The control socket of this process's running VPN (one app per process).
static ACTIVE: Mutex<Option<Arc<OwnedFd>>> = Mutex::new(None);

/// How long a VPN being taken over and a holder starting may take.
const TIMEOUT: Duration = Duration::from_secs(5);

/// Whether the user consented to `package`'s VPN.
fn consented(prefix: &Prefix, package: &str) -> io::Result<bool> {
    let permissions = Permissions::load(&settings::permissions_path(&prefix.root))?;
    Ok(permissions.vpn(package))
}

/// `VpnService.prepare`: whether `package` may run a VPN without asking (see the module
/// docs).
pub(crate) fn prepare(prefix: &Prefix, package: &str) -> io::Result<bool> {
    if !consented(prefix, package)? {
        return Ok(false);
    }
    let _lock = super::lock(&prefix.root)?;
    take_over(prefix, package, false)?;
    Ok(true)
}

/// The consent dialog for `package`'s VPN; whether the user agreed (stored, and the app
/// prepared as by [`prepare`]).
pub(crate) fn confirm(prefix: &Prefix, package: &str) -> io::Result<bool> {
    if !consented(prefix, package)? {
        if !crate::consent::vpn(prefix, package)? {
            return Ok(false);
        }
        settings::update_permissions(&settings::permissions_path(&prefix.root), |p| {
            p.apps.entry(package.to_owned()).or_default().vpn = true;
        })?;
    }
    prepare(prefix, package)
}

/// Whether `package` is installed in `prefix` (`Builder.addAllowedApplication` checks with
/// the system's package manager, which sees every app).
pub(crate) fn installed(prefix: &Prefix, package: &str) -> io::Result<bool> {
    Ok(prefix::packages::read(&prefix.packages_list())?
        .iter()
        .any(|p| p.name == package))
}

/// Starts `package`'s VPN with the configuration `fields` (`Builder.establish`; see
/// [`Config::parse`], whose `owner` is `package` whatever the app says); the TUN descriptor.
/// `PermissionDenied` without the user's consent.
pub(crate) fn establish(prefix: &Prefix, package: &str, fields: &[&str]) -> io::Result<OwnedFd> {
    if !consented(prefix, package)? {
        return Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            "the user has not allowed this app's VPN",
        ));
    }
    let mut config = Config::parse(fields.iter().copied().filter(|f| !f.starts_with("owner ")))
        .map_err(|e| io::Error::new(io::ErrorKind::InvalidInput, e))?;
    config.owner = package.to_owned();
    let _lock = super::lock(&prefix.root)?;
    take_over(prefix, package, true)?;
    let (control, theirs) = seqpacket()?;
    let mut holder = Command::new(crate::self_exe()?);
    holder
        .arg("vpn-net")
        .env("DROIDUIN_ROOT", &prefix.root)
        .stdin(Stdio::null());
    let fd = theirs.as_raw_fd();
    // SAFETY: only async-signal-safe calls (dup2, fcntl) between fork and exec.
    unsafe {
        holder.pre_exec(move || {
            let r = match fd == CONTROL_FD {
                true => libc::fcntl(fd, libc::F_SETFD, 0),
                false => libc::dup2(fd, CONTROL_FD),
            };
            match r {
                -1 => Err(io::Error::last_os_error()),
                _ => Ok(()),
            }
        });
    }
    let mut child = holder.spawn()?;
    drop(theirs);
    std::thread::Builder::new()
        .name("vpn-reaper".into())
        .spawn(move || child.wait())?;
    let timeout = |t| {
        rustix::net::sockopt::set_socket_timeout(&control, rustix::net::sockopt::Timeout::Recv, t)
    };
    timeout(Some(TIMEOUT))?;
    send(&control, config.fields().join("\0").as_bytes(), &[])?;
    let (reply, mut fds) = receive(&control)?;
    timeout(None)?;
    let tun = match (reply.as_slice(), fds.pop()) {
        (b"ok", Some(tun)) => tun,
        (b"", _) => return Err(io::Error::other("the VPN's holder ended")),
        (why, _) => return Err(io::Error::other(String::from_utf8_lossy(why).into_owned())),
    };
    *ACTIVE.lock().unwrap_or_else(|e| e.into_inner()) = Some(Arc::new(control));
    Ok(tun)
}

/// Ends the prefix's running VPN unless it is `package`'s and `establishing` is false: its
/// holder is told to `replace` (the same app) or `revoke` (another one), and this waits for
/// it to end. Under the prefix's VPN lock.
fn take_over(prefix: &Prefix, package: &str, establishing: bool) -> io::Result<()> {
    let dir = File::open(&prefix.root)?;
    let Some(conn) = super::connect(&dir) else {
        return Ok(());
    };
    rustix::net::sockopt::set_socket_timeout(
        &conn,
        rustix::net::sockopt::Timeout::Recv,
        Some(TIMEOUT),
    )?;
    let Ok((config, _)) = super::ask_config(&conn) else {
        return Ok(());
    };
    let order: &[u8] = match (config.owner == package, establishing) {
        (true, false) => return Ok(()),
        (true, true) => b"replace",
        (false, _) => b"revoke",
    };
    if config.owner != package {
        eprintln!("I/droiduin: {package}'s VPN replaces {}'s", config.owner);
    }
    send(&conn, order, &[])?;
    // Its end: the holder closes every connection when it exits.
    while let Ok((msg, _)) = receive(&conn) {
        if msg.is_empty() {
            break;
        }
    }
    Ok(())
}

/// Blocks until this process's running VPN ends: `revoked` (another VPN or the user took
/// over), `replaced` (the app established a new one) or `ended` (the app closed it, or it
/// failed).
pub(crate) fn wait() -> io::Result<&'static str> {
    let Some(control) = ACTIVE.lock().unwrap_or_else(|e| e.into_inner()).clone() else {
        return Ok("ended");
    };
    let how = loop {
        match receive(&control) {
            Ok((msg, _)) if msg == b"revoked" => break "revoked",
            Ok((msg, _)) if msg == b"replaced" => break "replaced",
            Ok((msg, _)) if msg.is_empty() => break "ended",
            Ok(_) => {}
            Err(_) => break "ended",
        }
    };
    let mut active = ACTIVE.lock().unwrap_or_else(|e| e.into_inner());
    if active.as_ref().is_some_and(|a| Arc::ptr_eq(a, &control)) {
        *active = None;
    }
    Ok(how)
}

/// The app's VPN consent is now `granted` or not: without it, the running VPN is revoked.
pub(crate) fn consent_changed(granted: bool) {
    if granted {
        return;
    }
    if let Some(control) = ACTIVE.lock().unwrap_or_else(|e| e.into_inner()).as_ref() {
        eprintln!("I/droiduin: the VPN's consent was taken back; revoking it");
        let _ = send(control, b"revoke", &[]);
    }
}

/// The app's side of [`prepare`].
pub(crate) fn request_prepare() -> io::Result<bool> {
    yes(&["vpn-prepare"], false, prepare)
}

/// The app's side of [`confirm`] (waits for the user).
pub(crate) fn request_confirm() -> io::Result<bool> {
    yes(&["vpn-confirm"], true, confirm)
}

/// The app's side of [`installed`].
pub(crate) fn request_installed(package: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["vpn-installed", package], false)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, _) = crate::consent::own()?;
    installed(&prefix, package)
}

/// The app's side of [`establish`].
pub(crate) fn request_establish(fields: &[&str]) -> io::Result<OwnedFd> {
    if crate::sandbox::host_socket().is_some() {
        let mut request = vec!["vpn-establish"];
        request.extend_from_slice(fields);
        return crate::sandbox::request_fd(&request);
    }
    let (prefix, package) = crate::consent::own()?;
    establish(&prefix, package, fields)
}

/// The app's side of [`wait`] (blocks while the VPN runs).
pub(crate) fn request_wait() -> io::Result<String> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["vpn-wait"], true)?;
        return Ok(values.into_iter().next().unwrap_or_else(|| "ended".into()));
    }
    wait().map(str::to_owned)
}

/// `request` to the sandbox host answered `yes` or `no`, or `local` for an app on the host.
fn yes(
    request: &[&str],
    wait_user: bool,
    local: fn(&Prefix, &str) -> io::Result<bool>,
) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(request, wait_user)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = crate::consent::own()?;
    local(&prefix, package)
}
