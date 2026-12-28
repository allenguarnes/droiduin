//! "Use for the whole computer": the host's own traffic through the running Android VPN.
//!
//! The Hub has no privileges. A root helper (`packaging/vpn-system`, installed on its own)
//! does the routing; polkit's `pkexec` starts it and asks for the password. The page shows
//! the switch only where the helper is installed.

use std::{io, path::Path, process::Command};

const HELPER: &str = "/usr/local/libexec/droiduin-vpn-system";
/// The helper's marker while it routes, also while the tunnel is down and traffic blocked.
const ACTIVE: &str = "/run/droiduin-vpn-system";

/// What the page shows of the switch.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct State {
    pub installed: bool,
    pub on: bool,
}

impl State {
    pub fn read() -> State {
        State {
            installed: Path::new(HELPER).is_file(),
            on: Path::new(ACTIVE).exists(),
        }
    }
}

/// Switches routing on or off. Blocks until the password prompt and the helper are done.
pub fn set(on: bool) -> io::Result<()> {
    let out = Command::new("pkexec")
        .arg(HELPER)
        .arg(if on { "on" } else { "off" })
        .output()?;
    if out.status.success() {
        return Ok(());
    }
    // pkexec: 126 the prompt was dismissed, 127 not authorized.
    let why = match out.status.code() {
        Some(126 | 127) => "Not authorized.".to_owned(),
        _ => String::from_utf8_lossy(&out.stderr).trim().to_owned(),
    };
    Err(io::Error::other(why))
}
