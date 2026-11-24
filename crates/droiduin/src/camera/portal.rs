//! xdg-desktop-portal's Camera interface: whether the PC has a camera, and a PipeWire
//! connection that shows its cameras once the desktop agreed.
//!
//! An unsandboxed app calls the portal itself; a sandboxed one asks its host process
//! (`camera-present`, and `camera`, which answers with the remote's fd only when the app's
//! camera answer is Allow), which calls [`present_on_bus`] and [`open_remote_on_bus`]. The
//! portal's bus is the file chooser's (`DROIDUIN_PORTAL_BUS` in tests).
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.Camera.html>.

use std::{io, os::fd::OwnedFd};

use dbus_lite::{Arg, PROPERTIES, Value};

use crate::{file_chooser, sandbox};

const DESTINATION: &str = "org.freedesktop.portal.Desktop";
const PATH: &str = "/org/freedesktop/portal/desktop";
const INTERFACE: &str = "org.freedesktop.portal.Camera";

/// Whether the PC has a camera.
pub(super) fn present() -> io::Result<bool> {
    if sandbox::host_socket().is_some() {
        let answer = sandbox::request_values(&["camera-present"], false)?;
        return Ok(answer.first().is_some_and(|a| a == "yes"));
    }
    present_on_bus()
}

/// A PipeWire connection to the cameras (the desktop may ask the user first).
pub(super) fn remote() -> io::Result<OwnedFd> {
    if sandbox::host_socket().is_some() {
        return sandbox::request_fd(&["camera"]);
    }
    open_remote_on_bus()
}

/// `IsCameraPresent`, on the portal's bus.
pub(crate) fn present_on_bus() -> io::Result<bool> {
    let mut conn = file_chooser::connect()?;
    let reply = conn.call(
        DESTINATION,
        PATH,
        PROPERTIES,
        "Get",
        &[Arg::Str(INTERFACE), Arg::Str("IsCameraPresent")],
    )?;
    Ok(matches!(
        reply.first().map(Value::inner),
        Some(Value::Bool(true))
    ))
}

/// `AccessCamera`, then `OpenPipeWireRemote`, on the portal's bus.
pub(crate) fn open_remote_on_bus() -> io::Result<OwnedFd> {
    let mut conn = file_chooser::connect()?;
    let (code, _) = file_chooser::portal_request(
        &mut conn,
        INTERFACE,
        "AccessCamera",
        Vec::new(),
        Vec::new(),
        &[],
    )?;
    if code != 0 {
        return Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            "the desktop refused camera access",
        ));
    }
    let (reply, fds) = conn.call_fds(
        DESTINATION,
        PATH,
        INTERFACE,
        "OpenPipeWireRemote",
        &[Arg::Dict(Vec::new())],
    )?;
    let index = match reply.first() {
        Some(Value::Uint(i)) => *i as usize,
        _ => 0,
    };
    fds.into_iter()
        .nth(index)
        .ok_or_else(|| io::Error::other("OpenPipeWireRemote sent no fd"))
}
