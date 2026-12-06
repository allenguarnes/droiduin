//! The browser profile's lock: one browser process per profile directory, as Android's
//! WebView allows one process per data directory (Chromium's `AwDataDirLock`, which locks
//! `webview_data.lock` there; other app processes use `WebView.setDataDirectorySuffix`).
//!
//! Chromium has a lock of its own, the process singleton (`SingletonLock`, a symlink to
//! `<host>-<pid>`, with `SingletonSocket` and `SingletonCookie`), which a helper that dies
//! leaves behind. In the app's sandbox it cannot judge them: the pid is from a PID namespace
//! that is gone (a live process of the next sandbox may have it), the socket is in a private
//! `/tmp` that is gone, and a lock from a run under another host name (the sandbox names
//! itself `localhost`) counts as held "on another computer" for good, behind a dialog
//! (`zenity`) it cannot show. So we decide instead: whoever holds our `flock` is the only
//! helper on the profile, and any singleton files it finds are stale and removed before CEF
//! starts. The lock is released by the kernel when this process exits, however it ends.
//!
//! A helper whose app process is gone still holds the lock while it shuts down (its launcher
//! kills it, `droiduin::webview::launcher`, or it quits once the app's socket closes), and
//! the process the app starts next may already ask for the profile. So a second lock,
//! `webview_owner.lock`, says whether the holder still serves a live app process: a helper
//! takes it before the profile's and gives it up when its app is gone ([`Owner`]).
//! A held profile whose owner lock is free is waited for longer ([`LEAVING_WAIT`]) than one
//! a live process of the app uses ([`BUSY_WAIT`], after which the second process is refused,
//! as on Android).

use std::{
    fs,
    io::ErrorKind,
    os::fd::OwnedFd,
    path::{Path, PathBuf},
    time::{Duration, Instant},
};

use rustix::fs::{FlockOperation, Mode, OFlags};

/// The lock files (see the module docs).
const DATA: &str = "webview_data.lock";
const OWNER: &str = "webview_owner.lock";
/// Chromium's process singleton files in a profile directory.
const SINGLETON: [&str; 3] = ["SingletonLock", "SingletonSocket", "SingletonCookie"];
/// How long a profile a live process of the app uses is tried, and how far apart (Android's
/// WebView: 16 tries, 100 ms apart).
const BUSY_WAIT: Duration = Duration::from_millis(1600);
const LOCK_RETRY: Duration = Duration::from_millis(100);
/// How long a profile is waited for whose holder's app process is gone: its shutdown.
const LEAVING_WAIT: Duration = Duration::from_secs(10);

/// The profile, locked for this process's life (`webview_data.lock`).
pub struct Lock {
    _fd: OwnedFd,
}

/// `webview_owner.lock`: dropped once the app process is gone, so that a helper that wants
/// the profile next waits for this one (see the module docs).
pub struct Owner {
    _fd: OwnedFd,
}

/// Locks the profile `dir` for this process and removes stale singleton files; an error if
/// another live helper holds it.
pub fn lock(dir: &Path) -> Result<(Lock, Owner), String> {
    lock_within(dir, BUSY_WAIT, LEAVING_WAIT)
}

/// [`lock`], trying a profile that is in use for `busy` and one whose holder is leaving for
/// `leaving`.
fn lock_within(dir: &Path, busy: Duration, leaving: Duration) -> Result<(Lock, Owner), String> {
    let open = |name: &str| {
        let path = dir.join(name);
        rustix::fs::open(
            &path,
            OFlags::RDWR | OFlags::CREATE | OFlags::CLOEXEC,
            Mode::from_raw_mode(0o600),
        )
        .map_err(|e| format!("{}: {e}", path.display()))
    };
    let try_lock = |fd: &OwnedFd, name: &str| match rustix::fs::flock(
        fd,
        FlockOperation::NonBlockingLockExclusive,
    ) {
        Ok(()) => Ok(true),
        Err(rustix::io::Errno::WOULDBLOCK) => Ok(false),
        Err(e) => Err(format!("{}: {e}", dir.join(name).display())),
    };
    let data = open(DATA)?;
    let owner = open(OWNER)?;
    let started = Instant::now();
    let mut owned = false;
    loop {
        owned = owned || try_lock(&owner, OWNER)?;
        if owned && try_lock(&data, DATA)? {
            break;
        }
        if started.elapsed() >= if owned { leaving } else { busy } {
            return Err(match owned {
                true => format!(
                    "the WebView profile {} is still in use by a process of this app that \
                     ended",
                    dir.display()
                ),
                false => format!(
                    "the WebView profile {} is in use by another process of this app \
                     (one process per data directory; see WebView.setDataDirectorySuffix)",
                    dir.display()
                ),
            });
        }
        std::thread::sleep(LOCK_RETRY);
    }
    remove_stale(dir);
    Ok((Lock { _fd: data }, Owner { _fd: owner }))
}

/// Removes the singleton files in `dir`, and the directory the socket was in if Chromium
/// made it (`org.chromium.Chromium.*`) and nothing else is left there.
fn remove_stale(dir: &Path) {
    for name in SINGLETON {
        let path = dir.join(name);
        let target = fs::read_link(&path).ok();
        match fs::remove_file(&path) {
            Ok(()) => eprintln!("webview: removed a stale {name} from the profile"),
            Err(e) if e.kind() == ErrorKind::NotFound => continue,
            Err(e) => eprintln!("webview: {}: {e}", path.display()),
        }
        if name == "SingletonSocket"
            && let Some(socket_dir) = target.as_deref().and_then(chromium_socket_dir)
        {
            _ = fs::remove_file(socket_dir.join(name));
            _ = fs::remove_dir(socket_dir);
        }
    }
}

/// The directory of socket path `target` if it is one Chromium makes for its socket.
fn chromium_socket_dir(target: &Path) -> Option<PathBuf> {
    let dir = target.parent()?;
    let name = dir.file_name()?.to_str()?;
    (target.is_absolute() && name.starts_with("org.chromium.Chromium.")).then(|| dir.into())
}

#[cfg(test)]
mod tests {
    use std::os::unix::fs::symlink;

    use super::*;

    fn temp_dir(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/tmp")
            .join(format!("{name}-{}", std::process::id()));
        _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn removes_stale_singleton_files() {
        let dir = temp_dir("profile-stale");
        let socket_dir = dir.join("cache/org.chromium.Chromium.abc123");
        fs::create_dir_all(&socket_dir).unwrap();
        symlink("elsewhere-1", dir.join("SingletonLock")).unwrap();
        symlink(
            socket_dir.join("SingletonSocket"),
            dir.join("SingletonSocket"),
        )
        .unwrap();
        symlink("1234", dir.join("SingletonCookie")).unwrap();
        let _lock = lock(&dir).unwrap();
        for name in SINGLETON {
            assert!(fs::symlink_metadata(dir.join(name)).is_err(), "{name} left");
        }
        assert!(!socket_dir.exists());
        assert!(dir.join("cache").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_held_lock_is_respected() {
        let dir = temp_dir("profile-held");
        let first = lock(&dir).unwrap();
        symlink("localhost-7", dir.join("SingletonLock")).unwrap();
        assert!(
            lock(&dir)
                .err()
                .unwrap()
                .contains("in use by another process")
        );
        // The holder's singleton files stay.
        assert!(fs::symlink_metadata(dir.join("SingletonLock")).is_ok());
        drop(first);
        let again = lock(&dir).unwrap();
        assert!(fs::symlink_metadata(dir.join("SingletonLock")).is_err());
        drop(again);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_holder_whose_app_is_gone_is_waited_for() {
        let dir = temp_dir("profile-leaving");
        let (first, owner) = lock(&dir).unwrap();
        drop(owner);
        let shutting_down = std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(300));
            drop(first);
        });
        let asked = Instant::now();
        let second = lock_within(&dir, Duration::ZERO, Duration::from_secs(10)).unwrap();
        assert!(asked.elapsed() >= Duration::from_millis(250));
        shutting_down.join().unwrap();
        // A holder that serves a live app process is not waited for that long.
        let busy = lock_within(&dir, Duration::from_millis(200), Duration::from_secs(10));
        assert!(busy.err().unwrap().contains("in use by another process"));
        drop(second);
        // Nor one that never lets go.
        let (stuck, owner) = lock(&dir).unwrap();
        drop(owner);
        let leaving = lock_within(&dir, Duration::ZERO, Duration::from_millis(200));
        assert!(
            leaving
                .err()
                .unwrap()
                .contains("a process of this app that ended")
        );
        drop(stuck);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn only_chromium_socket_dirs() {
        let ok = Path::new("/tmp/org.chromium.Chromium.x/SingletonSocket");
        assert_eq!(
            chromium_socket_dir(ok).as_deref(),
            Some(Path::new("/tmp/org.chromium.Chromium.x"))
        );
        assert_eq!(chromium_socket_dir(Path::new("/tmp/SingletonSocket")), None);
        assert_eq!(
            chromium_socket_dir(Path::new("org.chromium.Chromium.x/SingletonSocket")),
            None
        );
    }
}
