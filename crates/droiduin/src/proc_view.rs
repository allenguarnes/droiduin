//! The app's view of its own `/proc` files that name host paths: its memory map
//! (`maps`, `smaps`) and its mounts (`mountinfo`, `mounts`), as Java code
//! (`crate::natives::jdk_files`) and native code (`crate::ndk::shim::procfs`) read them.
//!
//! The map keeps every mapping's range, protection and offset, and the path only where an
//! Android process could name it: files under `/data`, `/system` and the other Android
//! roots, memfds, and the kernel's `[stack]`, `[heap]`, `[vdso]`, `[anon:...]` labels. The
//! host's files lose theirs: the `droiduin` executable and the host's libraries (which live
//! under the user's home in a development checkout), and glibc's `libc.so.6`, which app
//! protection and hooking libraries would otherwise take for bionic's `libc.so` (see
//! `crate::ndk::shim::procfs`). The VM's JDK and framework show at the Android paths the
//! sandbox binds them at (`/apex/com.android.art`, `/system/framework`).
//!
//! The mounts keep only those at `/` and under the Android roots (`/data`, `/system`,
//! `/apex`, `/storage`, `/proc`, `/dev`, ...; not `/mnt`, where the host's own mounts lie
//! under the sandbox's empty one), each with `/` as the root of its mount: a bind
//! mount's root is its source's path in its file system, which names the prefix in the
//! user's home. Host paths the sandbox binds back at their own place (the prefix, the
//! display's sockets, `/usr`) are left out, and so are the mounts an Android process's
//! list never has ([`NOT_LISTED`]): the app dirs in `/data/app` (with the app's writable
//! host-library cache, `crate::sandbox::APP_CACHE`), and shared storage anywhere but its
//! volume `/storage/emulated/<user>` (`/sdcard` and `/storage/self/primary` are links to it
//! on Android, `/data/media` is out of an app's reach) and what is mounted inside that (the
//! app's own dirs, mapped host folders). Apps that scan the list for writable volumes (to
//! put their files in `<volume>/Android/data/<pkg>`) then find Android's one: Spotify put
//! its cache in `host-cache`, then in `/data/media/0`.
//!
//! A sandboxed process's own mount list is empty (it left its mount table,
//! `crate::sandbox`), so its views of the mounts are made once, before it leaves
//! ([`keep_mounts`]); a program it starts, or a read past its libc, finds an empty list.
//!
//! Each view is a copy made when the file is opened (a memfd), sealed in time.

use std::{
    ffi::c_int,
    fs,
    io::{self, Write as _},
    os::fd::{FromRawFd as _, IntoRawFd as _},
    path::Path,
    sync::OnceLock,
};

/// A file of this process the view covers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum File {
    /// `maps` or `smaps`.
    Map,
    MountInfo,
    Mounts,
}

/// Which file the view covers `path` is: one of this process's (`/proc/self/...`,
/// `/proc/thread-self/...`, `/proc/<pid>/...`, and `/proc/mounts`).
pub(crate) fn own_file(path: &[u8]) -> Option<File> {
    if path == b"/proc/mounts" {
        return Some(File::Mounts);
    }
    let rest = path.strip_prefix(b"/proc/")?;
    let slash = rest.iter().position(|&b| b == b'/')?;
    let (who, name) = (&rest[..slash], &rest[slash + 1..]);
    let own =
        who == b"self" || who == b"thread-self" || who == std::process::id().to_string().as_bytes();
    if !own {
        return None;
    }
    match name {
        b"maps" | b"smaps" => Some(File::Map),
        b"mountinfo" => Some(File::MountInfo),
        b"mounts" => Some(File::Mounts),
        _ => None,
    }
}

/// The views of `mountinfo` and `mounts` of a process whose own are empty ([`keep_mounts`]).
static KEPT: OnceLock<(Vec<u8>, Vec<u8>)> = OnceLock::new();

/// Keeps the views of this process's mounts as they are now, for [`open`]: a sandboxed
/// process then leaves its mount table (`crate::sandbox`), and the kernel's files are empty
/// from there on. Only the views are kept, never the kernel's text, which names host paths
/// and would lie in the app's memory.
pub(crate) fn keep_mounts() -> io::Result<()> {
    let info = view(File::MountInfo, &fs::read("/proc/self/mountinfo")?);
    let mounts = view(File::Mounts, &fs::read("/proc/self/mounts")?);
    let _ = KEPT.set((info, mounts));
    Ok(())
}

/// Whether this process's views of its mounts were kept ([`keep_mounts`]): it is sandboxed,
/// and its paths are the view's, not the host's.
pub(crate) fn mounts_kept() -> bool {
    KEPT.get().is_some()
}

/// A descriptor on a copy of the view of `path` (which [`own_file`] took for `file`),
/// positioned at its start; `None` when it cannot be made (the caller then opens the
/// kernel's file).
pub(crate) fn open(path: &Path, file: File, cloexec: bool) -> Option<c_int> {
    let text = match (file, KEPT.get()) {
        (File::MountInfo, Some((info, _))) => info.clone(),
        (File::Mounts, Some((_, mounts))) => mounts.clone(),
        _ => view(file, &fs::read(path).ok()?),
    };
    let flags = if cloexec { libc::MFD_CLOEXEC } else { 0 };
    // SAFETY: memfd_create with a static name; the descriptor is ours until returned.
    let fd = unsafe { libc::memfd_create(c"proc".as_ptr(), flags) };
    if fd < 0 {
        return None;
    }
    // SAFETY: `fd` is the descriptor just created.
    let mut out = unsafe { fs::File::from_raw_fd(fd) };
    out.write_all(&text).ok()?;
    let fd = out.into_raw_fd();
    // SAFETY: rewinding our descriptor.
    unsafe { libc::lseek(fd, 0, libc::SEEK_SET) };
    Some(fd)
}

/// The view of `file`'s content `text`.
fn view(file: File, text: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(text.len());
    for line in text.split(|&b| b == b'\n').filter(|l| !l.is_empty()) {
        let kept = match file {
            File::Map => Some(map_line(line).to_vec()),
            File::MountInfo => mountinfo_line(line),
            File::Mounts => mounts_line(line).then(|| line.to_vec()),
        };
        if let Some(kept) = kept {
            out.extend_from_slice(&kept);
            out.push(b'\n');
        }
    }
    out
}

/// The roots of the paths an Android process's map names.
const ANDROID_ROOTS: [&[u8]; 10] = [
    b"/data/",
    b"/system/",
    b"/system_ext/",
    b"/apex/",
    b"/vendor/",
    b"/product/",
    b"/odm/",
    b"/dev/",
    b"/storage/",
    b"/sdcard/",
];

/// One line of the map: unchanged, or without the path of a host file.
fn map_line(line: &[u8]) -> &[u8] {
    // "start-end perms offset dev inode" and then, after padding, the path.
    let mut fields = 0;
    let mut i = 0;
    while fields < 5 && i < line.len() {
        while i < line.len() && line[i] != b' ' {
            i += 1;
        }
        fields += 1;
        if fields < 5 {
            while i < line.len() && line[i] == b' ' {
                i += 1;
            }
        }
    }
    let end = i;
    while i < line.len() && line[i] == b' ' {
        i += 1;
    }
    let path = &line[i..];
    let host = path.first() == Some(&b'/')
        && !path.starts_with(b"/memfd:")
        && !ANDROID_ROOTS.iter().any(|r| path.starts_with(r));
    if host { &line[..end] } else { line }
}

/// Mount points an Android process's mounts list: `/` and these, and what lies under them
/// (but [`NOT_LISTED`]).
const MOUNT_ROOTS: [&[u8]; 11] = [
    b"/data",
    b"/system",
    b"/system_ext",
    b"/apex",
    b"/vendor",
    b"/product",
    b"/odm",
    b"/dev",
    b"/storage",
    b"/proc",
    b"/sys",
];

/// Mount points under [`MOUNT_ROOTS`] an Android process's list never has, and what lies
/// under them.
const NOT_LISTED: [&[u8]; 3] = [b"/data/app", b"/data/media", b"/storage/self"];

/// Whether `path` is `root` or lies under it.
fn under(path: &[u8], root: &[u8]) -> bool {
    path.strip_prefix(root)
        .is_some_and(|rest| rest.is_empty() || rest[0] == b'/')
}

fn android_mount(point: &[u8]) -> bool {
    let inside_volume = point
        .strip_prefix(b"/storage/emulated/")
        .is_some_and(|user| user.contains(&b'/'));
    point == b"/"
        || (MOUNT_ROOTS.iter().any(|r| under(point, r))
            && !NOT_LISTED.iter().any(|r| under(point, r))
            && !inside_volume)
}

/// One line of `mountinfo` (`id parent dev root point options ... - type source super`):
/// `None` for a mount the view leaves out, else the line with its root as `/`.
fn mountinfo_line(line: &[u8]) -> Option<Vec<u8>> {
    let fields: Vec<&[u8]> = line.split(|&b| b == b' ').collect();
    let (root, point) = (fields.get(3)?, fields.get(4)?);
    if !android_mount(point) {
        return None;
    }
    let mut out = Vec::with_capacity(line.len());
    for (i, field) in fields.iter().enumerate() {
        if i > 0 {
            out.push(b' ');
        }
        match i == 3 && root.first() == Some(&b'/') {
            true => out.push(b'/'),
            false => out.extend_from_slice(field),
        }
    }
    Some(out)
}

/// Whether the view keeps a line of `mounts` (`source point type options 0 0`).
fn mounts_line(line: &[u8]) -> bool {
    line.split(|&b| b == b' ').nth(1).is_some_and(android_mount)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn lines(file: File, text: &str) -> Vec<String> {
        String::from_utf8(view(file, text.as_bytes()))
            .unwrap()
            .lines()
            .map(str::to_owned)
            .collect()
    }

    #[test]
    fn host_files_lose_their_path_and_android_ones_keep_it() {
        let maps = "\
55d0a000-55d0b000 r-xp 00001000 00:24 9 /usr/bin/droiduin
7f00a000-7f00b000 r--p 00000000 00:24 14419545                   /usr/lib/libc.so.6
7f00c000-7f00d000 r-xp 00000000 00:24 92412975                   /data/app/a.b/lib/x86_64/libnesec.so
7f00e000-7f00f000 rw-p 00000000 00:00 0                          [stack]
7f010000-7f011000 rw-s 00000000 00:01 1024                       /memfd:jit (deleted)
7f012000-7f013000 rw-p 00000000 00:00 0
Size:                  4 kB
";
        let lines = lines(File::Map, maps);
        assert_eq!(lines[0], "55d0a000-55d0b000 r-xp 00001000 00:24 9");
        assert_eq!(lines[1], "7f00a000-7f00b000 r--p 00000000 00:24 14419545");
        assert!(lines[2].ends_with("/data/app/a.b/lib/x86_64/libnesec.so"));
        assert!(lines[3].ends_with("[stack]"));
        assert!(lines[4].ends_with("/memfd:jit (deleted)"));
        assert_eq!(lines[5], "7f012000-7f013000 rw-p 00000000 00:00 0");
        assert_eq!(lines[6], "Size:                  4 kB");
        assert_eq!(lines.len(), 7);
    }

    #[test]
    fn mounts_keep_android_points_with_their_roots_hidden() {
        let info = "\
1 0 0:50 / / rw - tmpfs tmpfs rw
2 1 0:36 /@home/u/.droiduin/data /data rw,noatime - btrfs /dev/sda2 rw,subvol=/@home
3 1 0:36 /@home/u/.droiduin/data/app/a.b /home/u/.droiduin/data/app/a.b rw - btrfs /dev/sda2 rw
4 1 0:36 /@/usr /usr ro - btrfs /dev/sda2 rw
5 1 0:7 net:[4026533263] /proc/x rw - nsfs nsfs rw
6 1 0:36 /@home/u/.jdks/jdk /apex/com.android.art ro - btrfs /dev/sda2 rw
7 1 0:36 / /datax rw - tmpfs tmpfs rw
8 2 0:36 /@home/u/.droiduin/data/app/a.b /data/app/a.b ro - btrfs /dev/sda2 rw
9 8 0:36 /@home/u/.droiduin/data/app/a.b/host-cache /data/app/a.b/host-cache rw - btrfs /dev/sda2 rw
";
        assert_eq!(
            lines(File::MountInfo, info),
            [
                "1 0 0:50 / / rw - tmpfs tmpfs rw",
                "2 1 0:36 / /data rw,noatime - btrfs /dev/sda2 rw,subvol=/@home",
                "5 1 0:7 net:[4026533263] /proc/x rw - nsfs nsfs rw",
                "6 1 0:36 / /apex/com.android.art ro - btrfs /dev/sda2 rw",
            ]
        );
        let mounts = "\
tmpfs / tmpfs rw 0 0
/dev/sda2 /home/u/.droiduin/data btrfs rw 0 0
/dev/sda2 /system/framework btrfs ro 0 0
/dev/sda2 /data/app/a.b/host-cache btrfs rw 0 0
/dev/sda2 /data/apps btrfs rw 0 0
/dev/sda2 /data/data/a.b btrfs rw 0 0
/dev/sda2 /data/media/0 btrfs rw 0 0
/dev/sda2 /sdcard btrfs rw 0 0
/dev/sda2 /storage/emulated/0 btrfs rw 0 0
/dev/sda2 /storage/emulated/0/Android/data/a.b btrfs rw 0 0
/dev/sda2 /storage/emulated/0/Download btrfs rw 0 0
/dev/sda2 /storage/self/primary btrfs rw 0 0
";
        assert_eq!(
            lines(File::Mounts, mounts),
            [
                "tmpfs / tmpfs rw 0 0",
                "/dev/sda2 /system/framework btrfs ro 0 0",
                "/dev/sda2 /data/apps btrfs rw 0 0",
                "/dev/sda2 /data/data/a.b btrfs rw 0 0",
                "/dev/sda2 /storage/emulated/0 btrfs rw 0 0"
            ]
        );
    }

    #[test]
    fn only_this_process_files_are_viewed() {
        assert_eq!(own_file(b"/proc/self/maps"), Some(File::Map));
        assert_eq!(own_file(b"/proc/self/smaps"), Some(File::Map));
        assert_eq!(
            own_file(b"/proc/thread-self/mountinfo"),
            Some(File::MountInfo)
        );
        assert_eq!(own_file(b"/proc/mounts"), Some(File::Mounts));
        let pid = format!("/proc/{}/mounts", std::process::id());
        assert_eq!(own_file(pid.as_bytes()), Some(File::Mounts));
        assert_eq!(own_file(b"/proc/1/maps"), None);
        assert_eq!(own_file(b"/proc/self/status"), None);
        assert_eq!(own_file(b"/data/proc/self/maps"), None);
    }
}
