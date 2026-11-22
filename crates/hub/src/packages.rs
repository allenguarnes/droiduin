//! Watches `data/system/packages.list` (read with `prefix::packages`) for changes.
//!
//! The watch is one thread blocked in an inotify `read` on the list's directory (the CLI
//! replaces the file by rename, so the directory is watched, not the inode): no wakeups
//! while nothing changes.

use std::{ffi::OsStr, fs, io, mem::MaybeUninit, os::unix::ffi::OsStrExt, path::Path};

use rustix::fs::inotify::{self, CreateFlags, WatchFlags};

/// Sends `()` on the returned channel each time `path` is written, replaced or removed. The
/// thread ends at the first change after the receiver is dropped.
pub fn watch(path: &Path) -> io::Result<async_channel::Receiver<()>> {
    let dir = path.parent().unwrap_or(Path::new("."));
    let name = path.file_name().unwrap_or_default().to_owned();
    fs::create_dir_all(dir)?;
    let fd = inotify::init(CreateFlags::CLOEXEC)?;
    inotify::add_watch(
        &fd,
        dir,
        WatchFlags::CLOSE_WRITE | WatchFlags::MOVED_TO | WatchFlags::DELETE,
    )?;
    let (tx, rx) = async_channel::bounded(1);
    std::thread::Builder::new()
        .name("packages-watch".into())
        .spawn(move || {
            let mut buf = [MaybeUninit::uninit(); 4096];
            let mut reader = inotify::Reader::new(&fd, &mut buf);
            while let Ok(event) = reader.next() {
                let hit = event
                    .file_name()
                    .is_some_and(|n| OsStr::from_bytes(n.to_bytes()) == name);
                // force_send replaces an undelivered change; it fails only once the receiver is gone.
                if hit && tx.force_send(()).is_err() {
                    break;
                }
            }
        })?;
    Ok(rx)
}
