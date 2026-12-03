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

use std::{
    fs,
    io::ErrorKind,
    os::fd::OwnedFd,
    path::{Path, PathBuf},
    time::Duration,
};

use rustix::fs::{FlockOperation, Mode, OFlags};

/// Chromium's process singleton files in a profile directory.
const SINGLETON: [&str; 3] = ["SingletonLock", "SingletonSocket", "SingletonCookie"];
/// How often, and how far apart, a held lock is tried (Android's WebView: 16, 100 ms).
const LOCK_TRIES: u32 = 16;
const LOCK_RETRY: Duration = Duration::from_millis(100);

/// Locks the profile `dir` for this process and removes stale singleton files. The lock
/// lasts as long as the returned descriptor; an error if another live helper holds it.
pub fn lock(dir: &Path) -> Result<OwnedFd, String> {
    let path = dir.join("webview_data.lock");
    let fd = rustix::fs::open(
        &path,
        OFlags::RDWR | OFlags::CREATE | OFlags::CLOEXEC,
        Mode::from_raw_mode(0o600),
    )
    .map_err(|e| format!("{}: {e}", path.display()))?;
    // As `AwDataDirLock`: a holder that is exiting gets a moment to let go.
    let mut tries = LOCK_TRIES;
    loop {
        match rustix::fs::flock(&fd, FlockOperation::NonBlockingLockExclusive) {
            Ok(()) => break,
            Err(rustix::io::Errno::WOULDBLOCK) if tries > 1 => {
                tries -= 1;
                std::thread::sleep(LOCK_RETRY);
            }
            Err(rustix::io::Errno::WOULDBLOCK) => {
                return Err(format!(
                    "the WebView profile {} is in use by another process of this app \
                     (one process per data directory; see WebView.setDataDirectorySuffix)",
                    dir.display()
                ));
            }
            Err(e) => return Err(format!("{}: {e}", path.display())),
        }
    }
    remove_stale(dir);
    Ok(fd)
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
                .unwrap_err()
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
