//! Opening a link on the desktop, as Android's browser or another app would take an app's
//! `VIEW` intent (`droiduin.app.HostIntents`): the desktop portal's `OpenURI`, which opens the
//! link with the program the desktop chose for its scheme (the default browser for web links,
//! another app's entry for its scheme), else `xdg-open` when no portal answers. Also how the
//! programs an app asks for start ([`detach`]).
//!
//! Called by an unsandboxed app (natives of `HostIntents`) and by a sandboxed app's host
//! process (`open`, `sandbox::host`). The portal's bus is the file chooser's
//! (`DROIDUIN_PORTAL_BUS` in tests, which never fall back to `xdg-open`).
//!
//! Spec: <https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.OpenURI.html>.

use std::{
    env, io,
    os::unix::process::CommandExt as _,
    process::{Command, Stdio},
    thread,
};

use dbus_lite::Arg;

use crate::file_chooser;

const INTERFACE: &str = "org.freedesktop.portal.OpenURI";

/// Opens `uri` in the background: the portal, else `xdg-open` (not under a test's portal
/// bus, and not under `DROIDUIN_HOST=none` without one). Failures are logged.
pub(crate) fn open(uri: &str) {
    let portal_bus = env::var_os("DROIDUIN_PORTAL_BUS").is_some_and(|b| !b.is_empty());
    if !portal_bus && env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return;
    }
    let owned = uri.to_owned();
    let spawned = thread::Builder::new()
        .name("open-uri".into())
        .spawn(move || match open_on_bus(&owned) {
            Ok(0) => {}
            Ok(1) => eprintln!("I/OpenUri: the user cancelled opening {owned}"),
            Ok(code) => eprintln!("W/OpenUri: the portal failed to open {owned} ({code})"),
            Err(error) if portal_bus => {
                eprintln!("W/OpenUri: cannot open {owned} with the portal: {error}");
            }
            Err(error) => {
                if let Err(e) = detach("xdg-open", &[&owned]) {
                    eprintln!("W/OpenUri: cannot open {owned} (portal: {error}; xdg-open: {e})");
                }
            }
        });
    if let Err(e) = spawned {
        eprintln!("W/OpenUri: cannot open {uri}: {e}");
    }
}

/// `OpenURI` on the portal's bus, waiting for its answer: the response code (0 opened, 1
/// cancelled by the user, 2 failed).
fn open_on_bus(uri: &str) -> io::Result<u64> {
    let mut conn = file_chooser::connect()?;
    let (code, _) = file_chooser::portal_request(
        &mut conn,
        INTERFACE,
        "OpenURI",
        vec![Arg::Str(&crate::parent_window::portal()), Arg::Str(uri)],
        Vec::new(),
        &[],
    )?;
    Ok(code)
}

/// Starts `program` with `args` detached from the app: no input or output, its own process
/// group, and without the app's launch activation token, which is spent.
pub(crate) fn detach(program: &str, args: &[&str]) -> io::Result<()> {
    let mut child = Command::new(program)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .env_remove("XDG_ACTIVATION_TOKEN")
        .env_remove("DESKTOP_STARTUP_ID")
        .process_group(0)
        .spawn()?;
    thread::spawn(move || child.wait());
    Ok(())
}
