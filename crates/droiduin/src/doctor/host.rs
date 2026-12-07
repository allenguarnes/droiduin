//! Doctor's checks of the machine and session: the platform, the Wayland session and the JDK
//! (required); FFmpeg, FDK AAC, PipeWire, the app sandbox, the display's security context,
//! the desktop keyring and the location service (optional).

use std::{env, fs};

use dbus_lite::{Arg, Connection, Value};

use super::{Check, Context, Group, Status};
use crate::{ffmpeg, jvm};

pub(super) fn required() -> Vec<Check> {
    vec![platform(), wayland(), java()]
}

pub(super) fn optional(ctx: &Context) -> Vec<Check> {
    vec![
        ffmpeg(),
        fdk_aac(),
        pipewire(),
        libpulse(has_libpulse()),
        sandbox(ctx),
        security_context(ctx),
        keyring(),
        location(system::location_source::available()),
    ]
}

fn platform() -> Check {
    let (arch, os) = (env::consts::ARCH, env::consts::OS);
    let kernel = fs::read_to_string("/proc/sys/kernel/osrelease").unwrap_or_default();
    let title = "Platform";
    match (arch, os) {
        ("x86_64", "linux") if kernel_older_than(&kernel, (5, 12)) => Check::new(
            "platform",
            Group::Required,
            title,
            Status::Error,
            format!(
                "x86_64 Linux {}: Droiduin needs Linux 5.12 or newer (apps don't install or \
                 start on older kernels)",
                kernel.trim()
            ),
        ),
        ("x86_64", "linux") => Check::new(
            "platform",
            Group::Required,
            title,
            Status::Ok,
            format!("x86_64 Linux {}", kernel.trim()),
        ),
        _ => Check::new(
            "platform",
            Group::Required,
            title,
            Status::Error,
            format!("{arch} {os}: Droiduin runs on x86_64 Linux only"),
        ),
    }
}

/// Whether kernel release `release` ("6.8.0-47-generic") is older than `min` (major, minor);
/// false for a release that doesn't parse.
fn kernel_older_than(release: &str, min: (u32, u32)) -> bool {
    let mut parts = release.split(|c: char| !c.is_ascii_digit());
    let mut next = || parts.next().and_then(|p| p.parse::<u32>().ok());
    matches!((next(), next()), (Some(major), Some(minor)) if (major, minor) < min)
}

fn wayland() -> Check {
    let new =
        |status, detail: String| Check::new("wayland", Group::Required, "Wayland", status, detail);
    match system::client::wayland_socket(&system::client::display_env()) {
        Some(socket) if socket.exists() => {
            new(Status::Ok, format!("session at {}", socket.display()))
        }
        Some(socket) => new(
            Status::Warn,
            format!(
                "{} not found: apps can't open windows from here",
                socket.display()
            ),
        )
        .hint("Run Droiduin from your Wayland desktop session"),
        None => new(
            Status::Warn,
            "no Wayland session here (WAYLAND_DISPLAY is not set): apps can't open windows from \
             here"
                .to_owned(),
        )
        .hint("Run Droiduin from a Wayland desktop session, not a TTY or SSH"),
    }
}

/// The Java runtime `run` uses (`jvm::java_home`).
fn java() -> Check {
    let new = |status, detail: String| Check::new("java", Group::Required, "Java", status, detail);
    let hint = match prefix::system_install() {
        // The bundled runtime is part of the package: a reinstall restores it.
        Some(_) => format!(
            "Reinstall the Droiduin package, or set {} to a JDK {} (or newer) home",
            jvm::JAVA_HOME_ENV,
            jvm::MIN_JDK
        ),
        None => format!(
            "Install JDK {} or newer and set JAVA_HOME to it (or put its java on PATH)",
            jvm::MIN_JDK
        ),
    };
    let (home, source) = match jvm::java_home() {
        Ok(found) => found,
        Err(e) => return new(Status::Error, e.to_string()).hint(hint),
    };
    let source = source.describe();
    if let Err(e) = jvm::find_libjvm() {
        return new(Status::Error, format!("{e} ({source})")).hint(hint);
    }
    if let Err(e) = jvm::check_version(&home) {
        return new(Status::Error, e.to_string()).hint(hint);
    }
    let version = jvm::release_version(&home).unwrap_or_else(|| "of unknown version".into());
    new(
        Status::Ok,
        format!("Java {version} at {} ({source})", home.display()),
    )
}

fn ffmpeg() -> Check {
    let title = "FFmpeg";
    match ffmpeg::api::release() {
        Ok(major) => Check::new(
            "ffmpeg",
            Group::Optional,
            title,
            Status::Ok,
            format!("FFmpeg {} (libavcodec {major})", ffmpeg_release(major)),
        ),
        Err(e) => Check::new(
            "ffmpeg",
            Group::Optional,
            title,
            Status::Warn,
            format!(
                "{e}: apps get no video codecs and only the MP3, Vorbis, FLAC and WAV audio \
                 decoders"
            ),
        )
        .hint("Install FFmpeg 6.1 or newer (libavcodec 60, 61, 62 or 63) from your distribution"),
    }
}

/// The FFmpeg release of libavcodec `major`: 60 is FFmpeg 6.1 (6.0 isn't supported), 61 is
/// FFmpeg 7, each major release since one more.
fn ffmpeg_release(major: u32) -> String {
    match major {
        60 => "6.1".to_owned(),
        _ => (major - 54).to_string(),
    }
}

fn fdk_aac() -> Check {
    let new =
        |status, detail: &str| Check::new("fdk-aac", Group::Optional, "FDK AAC", status, detail);
    match ffmpeg::fdk::available() {
        true => new(Status::Ok, "libfdk-aac.so.2 (xHE-AAC audio)"),
        false => new(
            Status::Warn,
            "libfdk-aac.so.2 not found: xHE-AAC audio (some streaming apps) plays partly or not \
             at all",
        )
        .hint("Install libfdk-aac (fdk-aac) from your distribution"),
    }
}

/// Whether libpulse loads: the WebView helper's Chromium plays and records through it.
fn has_libpulse() -> bool {
    // SAFETY: libpulse's initializers only set up its own state.
    unsafe { libloading::Library::new("libpulse.so.0") }.is_ok()
}

fn libpulse(found: bool) -> Check {
    let new =
        |status, detail: &str| Check::new("libpulse", Group::Optional, "libpulse", status, detail);
    match found {
        true => new(Status::Ok, "libpulse.so.0 (sound of web pages inside apps)"),
        false => new(
            Status::Warn,
            "libpulse.so.0 not found: web pages inside apps will be silent",
        )
        .hint(
            "Install libpulse (Arch: libpulse; Fedora: pulseaudio-libs; Debian and Ubuntu: \
             libpulse0)",
        ),
    }
}

/// PipeWire's socket, as libpipewire finds it; a socket that systemd activates counts.
/// Never connected to: a connection could start the daemon.
fn pipewire() -> Check {
    let new = |status, detail: String| {
        Check::new("pipewire", Group::Optional, "PipeWire", status, detail)
    };
    match crate::sandbox::pipewire_socket() {
        Some(socket) if socket.exists() => {
            new(Status::Ok, format!("socket at {}", socket.display()))
        }
        socket => new(
            Status::Warn,
            format!(
                "{}: apps play no sound and see no camera or microphone",
                socket.map_or("XDG_RUNTIME_DIR is not set".into(), |s| format!(
                    "{} not found",
                    s.display()
                ))
            ),
        )
        .hint("Install PipeWire and run it in your session"),
    }
}

/// What the last launch found (`data/system/sandbox_status`, written by `crate::sandbox`).
fn sandbox(ctx: &Context) -> Check {
    let new =
        |status, detail: String| Check::new("sandbox", Group::Optional, "Sandbox", status, detail);
    match fs::read_to_string(ctx.prefix.sandbox_status()) {
        Ok(s) if s.trim() == "ok" => new(Status::Ok, "apps run sandboxed".into()),
        Ok(s) => {
            let why = s.trim();
            let why = why.strip_prefix("unavailable: ").unwrap_or(why);
            new(
                Status::Warn,
                format!(
                    "the app sandbox can't be set up ({why}): only apps with Full access \
                     start, with your full access"
                ),
            )
            .hint(
                "Allow unprivileged user namespaces on this system (a sysctl or AppArmor setting, \
                 depending on the distribution)",
            )
        }
        Err(_) => new(
            Status::Info,
            "not known yet: the first app launch finds out".into(),
        ),
    }
}

/// What the last sandboxed launch with a display found (`data/system/display_status`).
fn security_context(ctx: &Context) -> Check {
    let new = |status, detail: &str| {
        Check::new(
            "security-context",
            Group::Optional,
            "Display sandbox",
            status,
            detail,
        )
    };
    match fs::read_to_string(ctx.prefix.display_status())
        .as_deref()
        .map(str::trim)
    {
        Ok("restricted") => new(
            Status::Ok,
            "the compositor gives apps a Wayland security context",
        ),
        Ok("unrestricted") => new(
            Status::Warn,
            "the compositor has no Wayland security contexts: apps' native code could capture \
             the screen, read the clipboard or type into other windows where the desktop offers \
             that",
        )
        .hint("Use a compositor with wp_security_context_v1 (KDE Plasma 6, Sway, Hyprland, ...)"),
        _ => new(
            Status::Info,
            "not known yet: the first sandboxed app launch finds out",
        ),
    }
}

/// The Secret Service the account manager keeps secrets in (`system`'s keyring): asked on
/// the bus it would use whether the name has an owner or is activatable, which activates
/// nothing.
fn keyring() -> Check {
    let new =
        |status, detail: String| Check::new("keyring", Group::Optional, "Keyring", status, detail);
    let fallback = "account secrets are kept in a private file in the prefix instead";
    if env::var("DROIDUIN_KEYRING").is_ok_and(|k| k == "file") {
        return new(Status::Info, format!("DROIDUIN_KEYRING=file: {fallback}"));
    }
    let hint = "Install a keyring with the Secret Service API (GNOME Keyring, KeePassXC, KDE \
                Wallet)";
    let bus = match env::var("DROIDUIN_KEYRING_BUS") {
        Ok(address) if !address.is_empty() => Connection::open(&address),
        _ => Connection::session(),
    };
    let found = bus.and_then(|mut bus| secret_service(&mut bus));
    match found {
        Ok(true) => new(
            Status::Ok,
            "Secret Service available: account secrets go to the desktop keyring".into(),
        ),
        Ok(false) => new(
            Status::Warn,
            format!("no Secret Service on the session bus: {fallback}"),
        )
        .hint(hint),
        Err(e) => new(Status::Warn, format!("no session bus ({e}): {fallback}")).hint(hint),
    }
}

/// The location service (`system::location_source`): asked whether it is there, which
/// activates nothing.
fn location(found: std::io::Result<bool>) -> Check {
    let new = |status, detail: String| {
        Check::new("location", Group::Optional, "Location", status, detail)
    };
    let without = "apps allowed your real location get none; apps allowed privately get your \
                   custom location";
    match found {
        Ok(true) => new(
            Status::Ok,
            "location service available: apps allowed your real location get it".into(),
        ),
        Ok(false) => new(Status::Info, format!("no location service: {without}")).hint(
            "For apps that need a location, choose Allow privately in Droiduin Hub's Privacy page",
        ),
        Err(e) => new(
            Status::Info,
            format!("the location service can't be asked ({e}): {without}"),
        ),
    }
}

fn secret_service(bus: &mut Connection) -> std::io::Result<bool> {
    const NAME: &str = "org.freedesktop.secrets";
    let (dbus, path) = ("org.freedesktop.DBus", "/org/freedesktop/DBus");
    let owned = bus.call(dbus, path, dbus, "NameHasOwner", &[Arg::Str(NAME)])?;
    if owned.first() == Some(&Value::Bool(true)) {
        return Ok(true);
    }
    let names = bus.call(dbus, path, dbus, "ListActivatableNames", &[])?;
    Ok(matches!(names.first(), Some(Value::Array(names))
        if names.iter().any(|n| matches!(n, Value::Str(s) if s == NAME))))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kernels_older_than_the_floor() {
        assert!(kernel_older_than("5.4.0-216-generic\n", (5, 12)));
        assert!(kernel_older_than("4.19.1", (5, 12)));
        assert!(!kernel_older_than("5.12.0", (5, 12)));
        assert!(!kernel_older_than("7.3.5-2-cachyos", (5, 12)));
        assert!(!kernel_older_than("", (5, 12)));
    }

    #[test]
    fn no_location_service_points_to_allow_privately() {
        let c = location(Ok(false));
        assert_eq!(c.status, Status::Info);
        assert!(c.detail.contains("no location service"));
        assert!(c.hint.unwrap().contains("Allow privately"));
        assert_eq!(location(Ok(true)).status, Status::Ok);
    }

    #[test]
    fn missing_libpulse_says_web_pages_are_silent() {
        let c = libpulse(false);
        assert_eq!(c.status, Status::Warn);
        assert!(c.detail.contains("web pages inside apps will be silent"));
        assert!(c.hint.unwrap().contains("pulseaudio-libs"));
        assert_eq!(libpulse(true).status, Status::Ok);
    }
}
