//! "Use for the whole computer": the host's own traffic through the running Android VPN.
//!
//! The Hub has no privileges. A root helper and its service (`packaging/vpn-system`, installed
//! on their own) do the routing. The switch runs the helper with polkit's `pkexec`: switching
//! on asks for a password, switching off never does. The service writes what it is doing to a
//! file, which the page reads.

use std::{fs, io, path::Path, process::Command};

const HELPER: &str = "/usr/local/libexec/droiduin-vpn-system";
/// The service's state, one line, while it runs.
const STATE: &str = "/run/droiduin-vpn-system";
/// Where systemd links the service of each user who switched it on.
const ENABLED: &str = "/etc/systemd/system/multi-user.target.wants";

/// What the service is doing.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Phase {
    /// No VPN is connected.
    Waiting,
    /// A VPN is connected and has to work for a moment first.
    Connecting,
    /// The computer's traffic goes through the VPN.
    Using,
    /// The VPN stopped answering; traffic is held back briefly.
    Reconnecting,
    /// It failed soon after the computer moved: it must now work this many seconds.
    Unstable(u32),
}

impl Phase {
    fn parse(line: &str) -> Option<Phase> {
        let mut words = line.split_whitespace();
        Some(match words.next()? {
            "waiting" => Phase::Waiting,
            "connecting" => Phase::Connecting,
            "using" => Phase::Using,
            "reconnecting" => Phase::Reconnecting,
            "unstable" => Phase::Unstable(words.next()?.parse().ok()?),
            _ => return None,
        })
    }
}

/// What the page shows of the switch.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct State {
    pub installed: bool,
    /// The user switched it on: the computer follows the VPN whenever one works.
    pub on: bool,
    pub phase: Option<Phase>,
}

impl State {
    pub fn read() -> State {
        // SAFETY: getuid cannot fail.
        let uid = unsafe { libc::getuid() };
        State {
            installed: Path::new(HELPER).is_file(),
            on: Path::new(ENABLED)
                .join(format!("droiduin-vpn-system@{uid}.service"))
                .is_symlink(),
            phase: fs::read_to_string(STATE)
                .ok()
                .and_then(|line| Phase::parse(&line)),
        }
    }

    /// The row's description.
    pub fn describe(&self) -> String {
        if !self.installed {
            return "Needs a one-time setup: sudo sh packaging/vpn-system/install.sh".into();
        }
        if !self.on {
            return "Send your computer's own traffic through your VPN while it works. \
                    Switching on asks for your password."
                .into();
        }
        match self.phase {
            Some(Phase::Using) => "Your computer is using the VPN.".into(),
            Some(Phase::Connecting) => "Checking the VPN before your computer uses it.".into(),
            Some(Phase::Waiting) => "On. Connect a VPN and your computer will use it.".into(),
            Some(Phase::Reconnecting) => {
                "The VPN stopped answering. Traffic is paused briefly; switch off to go back \
                 to your normal network now."
                    .into()
            }
            Some(Phase::Unstable(seconds)) => format!(
                "The VPN is unstable, so your computer is on your normal network. It moves \
                 back after the VPN works for {seconds} seconds."
            ),
            None => "On, but the service is not running. Switch off and on again.".into(),
        }
    }
}

/// Switches routing on or off. Blocks until the helper is done (and, for on, the password
/// prompt).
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

#[cfg(test)]
mod tests {
    use super::{Phase, State};

    #[test]
    fn reads_the_service_state() {
        assert_eq!(Phase::parse("using\n"), Some(Phase::Using));
        assert_eq!(Phase::parse("unstable 24\n"), Some(Phase::Unstable(24)));
        assert_eq!(Phase::parse("unstable\n"), None);
        assert_eq!(Phase::parse(""), None);
    }

    #[test]
    fn describes_each_state() {
        let mut state = State::default();
        assert!(state.describe().contains("setup"));
        state.installed = true;
        assert!(state.describe().contains("password"));
        state.on = true;
        assert!(state.describe().contains("not running"));
        state.phase = Some(Phase::Unstable(48));
        assert!(state.describe().contains("48 seconds"));
    }
}
