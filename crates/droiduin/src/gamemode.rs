//! `droiduin gamemode [<package> [intent options...] | --hub]`: runs an app, or the hub, inside a
//! nested `kwin_wayland` on the X11 display, for Steam Deck Game Mode. gamescope gives its
//! own Wayland clients no focus and lacks `wl_subcompositor` (dialogs, SurfaceViews); a KWin
//! nested on its XWayland display (as SteamOS's `steamos-nested-desktop` runs Plasma) has
//! every global Droiduin needs and appears to Steam as one fullscreen X11 window.
//!
//! KWin gets a private, throw-away `XDG_CONFIG_HOME` (the user's KDE settings stay
//! untouched) and runs a session script that restores the user's own, sets [`ENV`] (apps and
//! the hub then open fullscreen) and starts the app (`droiduin run --log`) or the hub. KWin
//! exits with that session; Steam's "Exit Game" (SIGTERM) is forwarded to KWin, and an app's
//! leftover processes are stopped afterwards.

use std::{
    env,
    ffi::OsStr,
    fs,
    os::unix::fs::{DirBuilderExt as _, PermissionsExt as _},
    process::Command,
};

use crate::Result;

/// Set (to `1`) in the session `droiduin gamemode` starts.
pub(crate) const ENV: &str = "DROIDUIN_GAMEMODE";

const USAGE: &str = "usage: droiduin gamemode [<package> [intent options...] | --hub]";

/// The screen KWin opens at when the X11 display's size can't be read: the Steam Deck's.
const FALLBACK_SIZE: (u32, u32) = (1280, 800);

/// Whether this process runs in a `droiduin gamemode` session.
pub(crate) fn active() -> bool {
    env::var_os(ENV).is_some_and(|v| !v.is_empty() && v != "0")
}

#[derive(Debug, PartialEq)]
enum Target<'a> {
    Hub,
    /// A package (or APK) and the options after it, for `droiduin run`.
    App(&'a [String]),
}

fn parse(args: &[String]) -> Result<Target<'_>> {
    match args {
        [] => Ok(Target::Hub),
        [hub] if hub == "--hub" => Ok(Target::Hub),
        [first, ..] if first.starts_with('-') => Err(USAGE.into()),
        app => Ok(Target::App(app)),
    }
}

pub fn run(args: &[String]) -> Result<()> {
    let target = parse(args)?;
    let display = env::var_os("DISPLAY")
        .filter(|d| !d.is_empty())
        .ok_or("gamemode needs an X11 display (DISPLAY is not set)")?;
    let kwin = find_on_path("kwin_wayland")
        .ok_or("gamemode needs kwin_wayland (KDE's KWin), which isn't installed or on PATH")?;
    let (width, height) = Command::new("xrandr")
        .arg("--current")
        .output()
        .ok()
        .and_then(|o| screen_size(&String::from_utf8_lossy(&o.stdout)))
        .unwrap_or(FALLBACK_SIZE);

    let exe = crate::self_exe()?;
    let mut command = Vec::new();
    match target {
        Target::Hub => {
            let hub = exe.with_file_name("droiduin-hub");
            command.push(if hub.is_file() {
                hub.into_os_string()
            } else {
                "droiduin-hub".into()
            });
        }
        Target::App(app) => {
            command.extend([exe.into_os_string(), "run".into(), "--log".into()]);
            command.extend(app.iter().map(Into::into));
        }
    }

    let pid = std::process::id();
    let base = env::var_os("XDG_RUNTIME_DIR").map_or_else(env::temp_dir, Into::into);
    let dir = base.join(format!("droiduin-gm-{pid}"));
    // A leftover of an earlier run with this pid.
    let _ = fs::remove_dir_all(&dir);
    fs::DirBuilder::new().mode(0o700).create(&dir)?;
    let status = (|| -> Result<std::process::ExitStatus> {
        let session = dir.join("session");
        let script = session_script(env::var_os("XDG_CONFIG_HOME").as_deref(), &command);
        fs::write(&session, script)?;
        fs::set_permissions(&session, fs::Permissions::from_mode(0o700))?;
        let mut kwin = Command::new(kwin)
            .arg("--x11-display")
            .arg(&display)
            .args([
                "--width",
                &width.to_string(),
                "--height",
                &height.to_string(),
            ])
            .args([
                "--fullscreen",
                "true",
                "--no-lockscreen",
                "--no-global-shortcuts",
            ])
            .args([
                "--no-kactivities",
                "--socket",
                &format!("droiduin-gm-wl-{pid}"),
            ])
            .arg("--exit-with-session")
            .arg(&session)
            // Steam's overlay library, which must not reach the apps' processes.
            .env_remove("LD_PRELOAD")
            // gamescope's session startup script sets this to suppress desktop portals.
            .env_remove("XDG_DESKTOP_PORTAL_DIR")
            // KWin would nest on that compositor instead of the X11 display.
            .env_remove("WAYLAND_DISPLAY")
            .env("XDG_CONFIG_HOME", &dir)
            .spawn()
            .map_err(|e| format!("can't start kwin_wayland: {e}"))?;
        crate::supervisor::set_signal_target(kwin.id() as libc::pid_t);
        crate::supervisor::forward_signals(false);
        Ok(kwin.wait()?)
    })();
    let _ = fs::remove_dir_all(&dir);
    if let Target::App([package, ..]) = target {
        // Steam's "Exit Game" ends KWin; the app's background processes may remain.
        let _ = crate::stop::run(std::slice::from_ref(package));
    }
    let status = status?;
    if !status.success() {
        return Err(format!("kwin_wayland ended: {status}").into());
    }
    Ok(())
}

fn find_on_path(name: &str) -> Option<std::path::PathBuf> {
    env::split_paths(&env::var_os("PATH")?)
        .map(|dir| dir.join(name))
        .find(|p| p.is_file())
}

/// The screen size `xrandr --current` prints (`Screen 0: minimum 16 x 16, current 1280 x
/// 800, maximum ...`).
fn screen_size(xrandr: &str) -> Option<(u32, u32)> {
    let current = xrandr
        .lines()
        .next()?
        .split(", ")
        .find_map(|f| f.strip_prefix("current "))?;
    let (w, h) = current.split_once(" x ")?;
    let size = (w.trim().parse().ok()?, h.trim().parse().ok()?);
    (size.0 > 0 && size.1 > 0).then_some(size)
}

/// The session script: restores the user's `XDG_CONFIG_HOME` (`None`: none was set), marks the
/// session ([`ENV`]) and runs `command`.
fn session_script(config_home: Option<&OsStr>, command: &[std::ffi::OsString]) -> Vec<u8> {
    let mut s = b"#!/bin/sh\n".to_vec();
    match config_home {
        Some(dir) => {
            s.extend_from_slice(b"export XDG_CONFIG_HOME=");
            quote(&mut s, dir);
            s.push(b'\n');
        }
        None => s.extend_from_slice(b"unset XDG_CONFIG_HOME\n"),
    }
    s.extend_from_slice(format!("export {ENV}=1\nexec").as_bytes());
    for arg in command {
        s.push(b' ');
        quote(&mut s, arg);
    }
    s.push(b'\n');
    s
}

/// Appends `arg` single-quoted for sh.
fn quote(s: &mut Vec<u8>, arg: &OsStr) {
    use std::os::unix::ffi::OsStrExt as _;
    s.push(b'\'');
    for &b in arg.as_bytes() {
        if b == b'\'' {
            s.extend_from_slice(b"'\\''");
        } else {
            s.push(b);
        }
    }
    s.push(b'\'');
}

#[cfg(test)]
mod tests {
    use super::*;

    fn strings(a: &[&str]) -> Vec<String> {
        a.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn parses_hub_and_app_targets() {
        assert_eq!(parse(&[]).unwrap(), Target::Hub);
        assert_eq!(parse(&strings(&["--hub"])).unwrap(), Target::Hub);
        let app = strings(&["com.foo.bar"]);
        assert_eq!(parse(&app).unwrap(), Target::App(&app));
        let with_opts = strings(&["com.foo.bar", "--view", "x"]);
        assert_eq!(parse(&with_opts).unwrap(), Target::App(&with_opts));
        assert!(parse(&strings(&["--bogus"])).is_err());
        assert!(parse(&strings(&["--hub", "com.foo.bar"])).is_err());
    }

    #[test]
    fn reads_the_screen_size() {
        let out = "Screen 0: minimum 16 x 16, current 1920 x 1080, maximum 32767 x 32767\n\
                   eDP-1 connected primary 1920x1080+0+0\n";
        assert_eq!(screen_size(out), Some((1920, 1080)));
        assert_eq!(screen_size(""), None);
        assert_eq!(screen_size("Can't open display\n"), None);
        assert_eq!(screen_size("").unwrap_or(FALLBACK_SIZE), (1280, 800));
    }

    #[test]
    fn active_follows_the_variable() {
        // SAFETY: only this test touches the variable.
        unsafe {
            env::set_var(ENV, "1");
            assert!(active());
            env::set_var(ENV, "0");
            assert!(!active());
            env::set_var(ENV, "");
            assert!(!active());
            env::remove_var(ENV);
            assert!(!active());
        }
    }

    #[test]
    fn session_script_restores_config_and_marks_the_session() {
        let cmd = ["/d/droiduin".into(), "run".into(), "it's".into()];
        let s = session_script(Some(OsStr::new("/home/u/.config")), &cmd);
        assert_eq!(
            String::from_utf8(s).unwrap(),
            "#!/bin/sh\nexport XDG_CONFIG_HOME='/home/u/.config'\nexport DROIDUIN_GAMEMODE=1\n\
             exec '/d/droiduin' 'run' 'it'\\''s'\n"
        );
        let s = String::from_utf8(session_script(None, &cmd[..1])).unwrap();
        assert!(s.contains("unset XDG_CONFIG_HOME\n"), "{s}");
    }
}
