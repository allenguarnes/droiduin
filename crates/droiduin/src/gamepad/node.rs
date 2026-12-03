//! The only code that opens input device nodes: it lists and opens game controllers under
//! `/dev/input` and nothing else ([`Caps::is_game_controller`]). A node is first judged from
//! sysfs without opening it; once open, its own ioctls are judged again (the node may have
//! changed in between) and it is closed unread if it fails. A node the user may not open (a
//! desktop seat grants controllers through the uaccess ACL) is skipped. A controller that can
//! rumble is opened read-write, for its force feedback requests ([`super::rumble`]); if only
//! reading is allowed, it is opened read-only and has no rumble.
//!
//! Runs in the sandbox host for a sandboxed app (which never sees `/dev/input`), else in the
//! app. The test hook [`TEST_DIR_ENV`] stands a directory of FIFOs, each with its caps as
//! `<name>.caps` text, in for `/dev/input` and sysfs (no game controller on test machines,
//! and a uinput one would reach the desktop session). Spec: linux/input.h, inotify(7).

use std::{
    fs, io,
    os::{
        fd::{AsRawFd as _, OwnedFd},
        unix::fs::OpenOptionsExt as _,
    },
    path::{Path, PathBuf},
};

use rustix::fs::inotify::{self, CreateFlags, WatchFlags};

use super::caps::{ABS_CNT, AbsInfo, Caps, FF_CNT};

/// Test hook: a directory standing in for `/dev/input`, whose caps come from text files.
pub(crate) const TEST_DIR_ENV: &str = "DROIDUIN_TEST_GAMEPADS";

/// Where nodes are, and whether that is the test hook's directory.
fn dir() -> (PathBuf, bool) {
    match std::env::var_os(TEST_DIR_ENV).filter(|d| !d.is_empty()) {
        Some(d) => (PathBuf::from(d), true),
        None => (PathBuf::from("/dev/input"), false),
    }
}

/// Whether `name` is an evdev node's (`event<N>`): never a path.
pub(crate) fn is_event_node(name: &str) -> bool {
    name.strip_prefix("event")
        .is_some_and(|n| !n.is_empty() && n.bytes().all(|b| b.is_ascii_digit()))
}

/// The caps of node `name` without opening it: from sysfs, or the test hook's text.
fn peek(dir: &Path, test: bool, name: &str) -> io::Result<Caps> {
    if test {
        return Ok(Caps::parse(&fs::read_to_string(
            dir.join(format!("{name}.caps")),
        )?));
    }
    let sys = Path::new("/sys/class/input").join(name).join("device");
    let read = |p: &str| fs::read_to_string(sys.join(p)).map(|s| s.trim_end().to_owned());
    let id = |p: &str| u16::from_str_radix(&read(p).unwrap_or_default(), 16).unwrap_or(0);
    let mut caps = Caps {
        name: read("name")?,
        uniq: read("uniq").unwrap_or_default(),
        bus: id("id/bustype"),
        vendor: id("id/vendor"),
        product: id("id/product"),
        version: id("id/version"),
        ..Caps::default()
    };
    Caps::sysfs_bits(&read("capabilities/key").unwrap_or_default(), |c| {
        caps.set_key(c)
    });
    Caps::sysfs_bits(&read("capabilities/abs").unwrap_or_default(), |c| {
        if c < ABS_CNT {
            caps.abs[c] = Some(AbsInfo::default());
        }
    });
    Caps::sysfs_bits(&read("capabilities/rel").unwrap_or_default(), |c| {
        caps.rel |= 1u64.checked_shl(c as u32).unwrap_or(0);
    });
    Caps::sysfs_bits(&read("capabilities/ff").unwrap_or_default(), |c| {
        caps.set_ff(c)
    });
    Ok(caps)
}

/// An inotify watch on the nodes' directory (non-blocking; created, attribute-changed and
/// removed entries), and the game controllers there now.
pub(crate) fn watch() -> io::Result<(OwnedFd, Vec<String>)> {
    let (dir, test) = dir();
    watch_in(&dir, test)
}

fn watch_in(dir: &Path, test: bool) -> io::Result<(OwnedFd, Vec<String>)> {
    let fd = inotify::init(CreateFlags::CLOEXEC | CreateFlags::NONBLOCK)?;
    inotify::add_watch(
        &fd,
        dir,
        WatchFlags::CREATE
            | WatchFlags::ATTRIB
            | WatchFlags::DELETE
            | WatchFlags::MOVED_TO
            | WatchFlags::MOVED_FROM,
    )?;
    let mut names: Vec<String> = fs::read_dir(dir)?
        .filter_map(|e| e.ok()?.file_name().into_string().ok())
        .filter(|n| is_event_node(n))
        .filter(|n| peek(dir, test, n).is_ok_and(|c| c.is_game_controller()))
        .collect();
    names.sort_by_key(|n| n[5..].parse::<u32>().unwrap_or(u32::MAX));
    Ok((fd, names))
}

/// Opens game controller `name` non-blocking (read-write if it can rumble and that is
/// allowed, else read-only and without rumble), its events stamped on `CLOCK_MONOTONIC`;
/// `PermissionDenied` for any other node.
pub(crate) fn open(name: &str) -> io::Result<(OwnedFd, Caps)> {
    let (dir, test) = dir();
    open_in(&dir, test, name)
}

fn open_in(dir: &Path, test: bool, name: &str) -> io::Result<(OwnedFd, Caps)> {
    let refuse = || io::Error::new(io::ErrorKind::PermissionDenied, "not a game controller");
    if !is_event_node(name) {
        return Err(refuse());
    }
    let mut caps = peek(dir, test, name)?;
    if !caps.is_game_controller() {
        return Err(refuse());
    }
    let open = |write: bool| {
        fs::OpenOptions::new()
            .read(true)
            .write(write)
            .custom_flags(libc::O_NONBLOCK | libc::O_NOCTTY)
            .open(dir.join(name))
    };
    let writable = caps.has_rumble();
    let (fd, writable) = match open(writable) {
        Err(e) if writable && e.kind() == io::ErrorKind::PermissionDenied => (open(false)?, false),
        r => (r?, writable),
    };
    let fd = OwnedFd::from(fd);
    if !writable {
        caps.ff = 0;
    }
    if test {
        return Ok((fd, caps));
    }
    read_caps(&fd, &mut caps, writable)?;
    if !caps.is_game_controller() {
        return Err(refuse());
    }
    // SAFETY: EVIOCSCLOCKID reads one int; the fd is open.
    unsafe { libc::ioctl(fd.as_raw_fd(), ioc(1, 0xa0, 4), &libc::CLOCK_MONOTONIC) };
    Ok((fd, caps))
}

/// `_IOC(dir, 'E', nr, size)` (dir: 1 write, 2 read).
const fn ioc(dir: u64, nr: u64, size: u64) -> u64 {
    (dir << 30) | (size << 16) | ((b'E' as u64) << 8) | nr
}

/// Replaces the keys, relative axes, absolute axes (with their ranges) and, when `ff`, the
/// force feedback of `caps` with what the open node reports.
fn read_caps(fd: &OwnedFd, caps: &mut Caps, ff: bool) -> io::Result<()> {
    let bits = |ev: u64, out: &mut [u64]| {
        // SAFETY: EVIOCGBIT writes at most `size` bytes into `out`.
        let r = unsafe {
            libc::ioctl(
                fd.as_raw_fd(),
                ioc(2, 0x20 + ev, size_of_val(out) as u64),
                out.as_mut_ptr(),
            )
        };
        if r < 0 {
            Err(io::Error::last_os_error())
        } else {
            Ok(())
        }
    };
    caps.keys = Default::default();
    bits(1, &mut caps.keys)?; // EV_KEY
    let mut rel = [0u64; 1];
    bits(2, &mut rel)?; // EV_REL
    caps.rel = rel[0];
    let mut ff_bits = [0u64; FF_CNT / 64];
    if ff {
        bits(0x15, &mut ff_bits)?; // EV_FF
    }
    caps.ff = u128::from(ff_bits[0]) | u128::from(ff_bits[1]) << 64;
    let mut abs = [0u64; 1];
    bits(3, &mut abs)?; // EV_ABS
    for (code, slot) in caps.abs.iter_mut().enumerate() {
        *slot = None;
        if abs[0] & (1 << code) == 0 {
            continue;
        }
        let mut info = [0i32; 6]; // value, min, max, fuzz, flat, resolution
        // SAFETY: EVIOCGABS writes one input_absinfo (24 bytes) into `info`.
        let r = unsafe {
            libc::ioctl(
                fd.as_raw_fd(),
                ioc(2, 0x40 + code as u64, 24),
                info.as_mut_ptr(),
            )
        };
        if r >= 0 {
            *slot = Some(AbsInfo {
                min: info[1],
                max: info[2],
                fuzz: info[3],
                flat: info[4],
                resolution: info[5],
            });
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn event_node_names_only() {
        assert!(is_event_node("event0") && is_event_node("event17"));
        for bad in [
            "event",
            "js0",
            "mouse0",
            "event1/../event2",
            "../event3",
            "event-1",
        ] {
            assert!(!is_event_node(bad), "{bad}");
        }
    }

    #[test]
    fn test_hook_refuses_non_controllers() {
        let dir =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/gamepad-node");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let rumble = format!("{}ff 50\n", super::super::caps::XBOX);
        for (name, caps) in [
            ("event3", super::super::caps::XBOX),
            ("event4", "key 1e 130\nabs 0 0 1 0 0 0\n"),
            ("event6", rumble.as_str()),
        ] {
            fs::write(dir.join(name), b"").unwrap();
            fs::write(dir.join(format!("{name}.caps")), caps).unwrap();
        }
        let (_, names) = watch_in(&dir, true).unwrap();
        assert_eq!(names, ["event3", "event6"]);
        assert!(open_in(&dir, true, "event3").is_ok_and(|(_, c)| !c.has_rumble()));
        // A pad that rumbles is opened read-write; read-only (and without rumble) if only
        // reading is allowed.
        let writable = |fd: &OwnedFd| {
            rustix::fs::fcntl_getfl(fd)
                .unwrap()
                .contains(rustix::fs::OFlags::RDWR)
        };
        let (fd, caps) = open_in(&dir, true, "event6").unwrap();
        assert!(caps.has_rumble() && writable(&fd));
        use std::os::unix::fs::PermissionsExt as _;
        fs::set_permissions(dir.join("event6"), fs::Permissions::from_mode(0o444)).unwrap();
        let (fd, caps) = open_in(&dir, true, "event6").unwrap();
        assert!(!caps.has_rumble() && !writable(&fd));
        assert_eq!(
            open_in(&dir, true, "event4").unwrap_err().kind(),
            io::ErrorKind::PermissionDenied
        );
        let _ = fs::remove_dir_all(&dir);
    }
}
