//! Installed packages: reads `data/system/packages.list` (the format `droiduin install`
//! writes, see `crates/droiduin/src/packages.rs`) and watches it for changes.
//!
//! The watch is one thread blocked in an inotify `read` on the list's directory (the CLI
//! replaces the file by rename, so the directory is watched, not the inode): no wakeups
//! while nothing changes.

use std::{ffi::OsStr, fs, io, mem::MaybeUninit, os::unix::ffi::OsStrExt, path::Path};

use rustix::fs::inotify::{self, CreateFlags, WatchFlags};

#[derive(Debug, Clone, PartialEq)]
pub struct Package {
    pub name: String,
    pub version_code: i64,
    pub version_name: String,
    pub label: String,
}

/// Every package listed in `path`; none if the file is missing or unreadable.
pub fn read(path: &Path) -> Vec<Package> {
    fs::read_to_string(path)
        .map(|text| parse(&text))
        .unwrap_or_default()
}

fn parse(text: &str) -> Vec<Package> {
    text.lines()
        .filter_map(|line| {
            let mut f = line.split('\t').map(unescape);
            let p = Package {
                name: f.next()?,
                version_code: f.next()?.parse().ok()?,
                version_name: f.next()?,
                label: f.next()?,
            };
            // apk path and install time follow; a line with another field count is invalid.
            (f.count() == 2 && !p.name.is_empty()).then_some(p)
        })
        .collect()
}

fn unescape(field: &str) -> String {
    let mut out = String::with_capacity(field.len());
    let mut chars = field.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        out.push(match chars.next() {
            Some('t') => '\t',
            Some('n') => '\n',
            Some(other) => other,
            None => '\\',
        });
    }
    out
}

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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_the_cli_format() {
        let text = "org.a\t3\t1.2\tMy\\tApp\t/x/base.apk\t17\nbad line\norg.b\tx\t1\tB\t/y\t1\n";
        assert_eq!(
            parse(text),
            [Package {
                name: "org.a".into(),
                version_code: 3,
                version_name: "1.2".into(),
                label: "My\tApp".into(),
            }]
        );
    }
}
