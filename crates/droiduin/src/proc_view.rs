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
//! its cache in `host-cache`, then in `/data/media/0`. Nor are the sandbox's own mounts
//! ([`listed`]): its single-file binds, what it covers in `/proc`, its binds in `/dev` and
//! `/sys`, and the mounts its own cover (the host's `/sys` and those under it).
//!
//! The JDK's `Files.getFileStore` still finds a store for every path: it walks up from the
//! path to the first listed mount where the device changes, so a file under a mount left out
//! is in the store of the listed one above (a mapped folder on another disk in the volume's,
//! as Android's shared storage is one mount).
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
    sync::{
        OnceLock,
        atomic::{AtomicBool, Ordering},
    },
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
/// `/proc/thread-self/...`, `/proc/<pid or tid>/...`, their `task/<tid>/...`, and
/// `/proc/mounts`).
pub(crate) fn own_file(path: &[u8]) -> Option<File> {
    if path == b"/proc/mounts" {
        return Some(File::Mounts);
    }
    let rest = path.strip_prefix(b"/proc/")?;
    let slash = rest.iter().position(|&b| b == b'/')?;
    let (who, name) = (&rest[..slash], &rest[slash + 1..]);
    let file = match without_task(name)? {
        b"maps" | b"smaps" => File::Map,
        b"mountinfo" => File::MountInfo,
        b"mounts" => File::Mounts,
        _ => return None,
    };
    (who == b"self" || who == b"thread-self" || own_id(who)).then_some(file)
}

/// `name` below a process's dir, less a leading `task/<tid>/`.
fn without_task(name: &[u8]) -> Option<&[u8]> {
    let Some(task) = name.strip_prefix(b"task/") else {
        return Some(name);
    };
    let slash = task.iter().position(|&b| b == b'/')?;
    number(&task[..slash]).map(|_| &task[slash + 1..])
}

fn number(digits: &[u8]) -> Option<&str> {
    let digits = std::str::from_utf8(digits).ok()?;
    (!digits.is_empty() && digits.bytes().all(|b| b.is_ascii_digit())).then_some(digits)
}

/// Whether `who` is this process's ID or one of its threads'.
fn own_id(who: &[u8]) -> bool {
    number(who).is_some_and(|id| {
        id.parse() == Ok(std::process::id()) || Path::new("/proc/self/task").join(id).is_dir()
    })
}

/// The views of `mountinfo` and `mounts` of a process whose own are empty ([`keep_mounts`]).
static KEPT: OnceLock<(Vec<u8>, Vec<u8>)> = OnceLock::new();

/// Keeps the views of this process's mounts as they are now, for [`open`]: a sandboxed
/// process then leaves its mount table (`crate::sandbox`), and the kernel's files are empty
/// from there on. Only the views are kept, never the kernel's text, which names host paths
/// and would lie in the app's memory.
pub(crate) fn keep_mounts() -> io::Result<()> {
    let info = fs::read("/proc/self/mountinfo")?;
    let mounts = fs::read("/proc/self/mounts")?;
    let _ = KEPT.set((
        view(File::MountInfo, &info, &info, is_dir),
        view(File::Mounts, &mounts, &info, is_dir),
    ));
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
        (File::Map, _) => view(file, &fs::read(path).ok()?, &[], is_dir),
        // The mounts' text says which mount points are whole file systems, `mountinfo`'s
        // only: of the same process, read just after.
        (File::MountInfo | File::Mounts, _) => {
            let text = fs::read(path).ok()?;
            let info = match file {
                File::MountInfo => text.clone(),
                _ => fs::read("/proc/self/mountinfo").ok()?,
            };
            view(file, &text, &info, is_dir)
        }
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

/// The view of `file`'s content `text`; for the mounts, `info` is the same process's
/// `mountinfo`, and `is_dir` says whether a mount point is a directory.
fn view(file: File, text: &[u8], info: &[u8], is_dir: fn(&[u8]) -> bool) -> Vec<u8> {
    let mut out = Vec::with_capacity(text.len());
    let mut push = |line: &[u8]| {
        out.extend_from_slice(line);
        out.push(b'\n');
    };
    match file {
        File::Map => map_lines(text, ARM64.load(Ordering::Relaxed)).for_each(|l| push(map_line(l))),
        File::MountInfo => {
            let shown = shown_mounts(text, is_dir);
            for (line, _) in text_lines(text).zip(shown).filter(|(_, s)| *s) {
                push(&mountinfo_line(line));
            }
        }
        File::Mounts => {
            // Line for line the mounts of `info`, but when the table changed between the
            // reads: then by mount point.
            let shown = shown_mounts(info, is_dir);
            let same = text_lines(text).count() == shown.len();
            let points: Vec<&[u8]> = text_lines(info)
                .zip(&shown)
                .filter(|(_, s)| **s)
                .filter_map(|(line, _)| line.split(|&b| b == b' ').nth(4))
                .collect();
            for (i, line) in text_lines(text).enumerate() {
                let point = line.split(|&b| b == b' ').nth(1).unwrap_or_default();
                if (same && shown[i]) || (!same && points.contains(&point)) {
                    push(line);
                }
            }
        }
    }
    out
}

/// Set for an app all of whose code is arm64 ([`present_arm64`]).
static ARM64: AtomicBool = AtomicBool::new(false);

/// This process is an arm64 app's: its map then has no x86 `[vsyscall]` page.
pub(crate) fn present_arm64() {
    ARM64.store(true, Ordering::Relaxed);
}

/// The map's lines; an `arm64` app's without `[vsyscall]`, nor its details in `smaps`.
fn map_lines(text: &[u8], arm64: bool) -> impl Iterator<Item = &[u8]> {
    let mut hidden = false;
    text_lines(text).filter(move |line| {
        // `smaps` details are `Key: value`; the rest are mappings.
        let first = line.split(|&b| b == b' ').next();
        if !first.is_some_and(|key| key.ends_with(b":")) {
            hidden = arm64 && line.ends_with(b"[vsyscall]");
        }
        !hidden
    })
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

/// The mount points an Android 15 process lists in the kernel's dirs `/dev` and `/sys`, each
/// a file system of its own (`system/core/rootdir/init.rc`, first-stage init and
/// `cgroups.json`): the sandbox's binds of parts of the host's (`/dev/dri`, the CPUs' and
/// batteries' dirs in `/sys`) and the empty dirs covering the rest are not listed, and a path
/// under them is in `/dev`'s or `/sys`'s file store.
const KERNEL_MOUNTS: [&[u8]; 15] = [
    b"/dev",
    b"/dev/pts",
    b"/dev/binderfs",
    b"/dev/blkio",
    b"/dev/cpuctl",
    b"/dev/cpuset",
    b"/dev/memcg",
    b"/sys",
    b"/sys/fs/bpf",
    b"/sys/fs/cgroup",
    b"/sys/fs/fuse/connections",
    b"/sys/fs/pstore",
    b"/sys/fs/selinux",
    b"/sys/kernel/debug",
    b"/sys/kernel/tracing",
];

/// Whether a mount at `point` is one an Android process's list has: an Android mount point
/// ([`android_mount`]), nothing under `/proc` (where Android mounts nothing, and the sandbox
/// covers what names the machine, `crate::sandbox`), one of [`KERNEL_MOUNTS`] in `/dev` and
/// `/sys`, and a directory (`is_dir`; the sandbox's single-file binds, the font list and
/// time zone database at Android's paths, are not).
fn listed(point: &[u8], is_dir: fn(&[u8]) -> bool) -> bool {
    let kernel = |dir: &[u8]| under(point, dir);
    android_mount(point)
        && !(kernel(b"/proc") && point != b"/proc")
        && (!(kernel(b"/dev") || kernel(b"/sys")) || KERNEL_MOUNTS.contains(&point))
        && is_dir(point)
}

/// The non-empty lines of `text`.
fn text_lines(text: &[u8]) -> impl Iterator<Item = &[u8]> {
    text.split(|&b| b == b'\n').filter(|l| !l.is_empty())
}

/// Which mounts of `mountinfo`'s text `info` the view lists, line for line: those
/// [`listed`] that no other covers (the host's `/sys` and its mounts under the sandbox's
/// `/sys`, a bind under another at the same point), as no path reaches them.
fn shown_mounts(info: &[u8], is_dir: fn(&[u8]) -> bool) -> Vec<bool> {
    // (id, parent, point) of each mount.
    let mounts: Vec<(&[u8], &[u8], &[u8])> = text_lines(info)
        .map(|line| {
            let mut fields = line.split(|&b| b == b' ');
            let mut next = || fields.next().unwrap_or_default();
            let (id, parent) = (next(), next());
            next();
            next();
            (id, parent, next())
        })
        .collect();
    (0..mounts.len())
        .map(|m| listed(mounts[m].2, is_dir) && !covered(&mounts, m))
        .collect()
}

/// Whether a mount of `mounts` ((id, parent, point), in mount order) covers mount `m`: one
/// mounted at `m`'s point or above it, on a mount `m` lies on (or `m` itself), and not
/// covered there by the mount of `m`'s way on the same parent (mounted at its point or above
/// it, and later when at the same point).
fn covered(mounts: &[(&[u8], &[u8], &[u8])], m: usize) -> bool {
    // The mounts `m` lies on, `m` first, as indexes.
    let mut way = vec![m];
    while let Some(p) = mounts
        .iter()
        .position(|n| n.0 == mounts[*way.last().unwrap_or(&m)].1)
        .filter(|p| !way.contains(p))
    {
        way.push(p);
    }
    mounts.iter().enumerate().any(|(n, &(_, parent, point))| {
        if way.contains(&n) || !under(mounts[m].2, point) {
            return false;
        }
        let Some(at) = way.iter().position(|&w| mounts[w].0 == parent) else {
            return false;
        };
        // The mount of `m`'s way on the same parent (none when `m` is the parent).
        match at.checked_sub(1).map(|i| way[i]) {
            None => true,
            Some(d) if mounts[d].2 == point => n > d,
            Some(d) => !under(point, mounts[d].2),
        }
    })
}

/// Whether the mount point `point` (octal-escaped, as the mount files write it) is a
/// directory in this process's view.
fn is_dir(point: &[u8]) -> bool {
    let mut path = Vec::with_capacity(point.len());
    let mut i = 0;
    while i < point.len() {
        let octal = point
            .get(i + 1..i + 4)
            .filter(|d| point[i] == b'\\' && d.iter().all(|c| (b'0'..=b'7').contains(c)));
        match octal {
            Some(d) => {
                path.push(d.iter().fold(0u8, |n, c| n.wrapping_mul(8) + (c - b'0')));
                i += 4;
            }
            None => {
                path.push(point[i]);
                i += 1;
            }
        }
    }
    use std::os::unix::ffi::OsStrExt as _;
    fs::metadata(std::ffi::OsStr::from_bytes(&path)).is_ok_and(|m| m.is_dir())
}

/// One line of `mountinfo` (`id parent dev root point options ... - type source super`) with
/// its root as `/`.
fn mountinfo_line(line: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(line.len());
    for (i, field) in line.split(|&b| b == b' ').enumerate() {
        if i > 0 {
            out.push(b' ');
        }
        match i == 3 && field.first() == Some(&b'/') {
            true => out.push(b'/'),
            false => out.extend_from_slice(field),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// In the tests, mount points named like files are files.
    fn test_is_dir(point: &[u8]) -> bool {
        ![&b".xml"[..], b"cmdline", b"null", b"soft"]
            .iter()
            .any(|f| point.ends_with(f))
    }

    fn lines(file: File, text: &str) -> Vec<String> {
        viewed(file, text, text)
    }

    fn viewed(file: File, text: &str, info: &str) -> Vec<String> {
        String::from_utf8(view(file, text.as_bytes(), info.as_bytes(), test_is_dir))
            .unwrap()
            .lines()
            .map(str::to_owned)
            .collect()
    }

    #[test]
    fn an_arm64_apps_map_has_no_vsyscall_page() {
        let smaps = b"\
7f000000-7f001000 rw-p 00000000 00:00 0                          [stack]
Size:                  4 kB
ffffffffff600000-ffffffffff601000 --xp 00000000 00:00 0          [vsyscall]
Size:                  4 kB
VmFlags: ex
";
        let kept = |arm64| map_lines(smaps, arm64).count();
        assert_eq!((kept(true), kept(false)), (2, 5));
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
                "6 1 0:36 / /apex/com.android.art ro - btrfs /dev/sda2 rw",
            ]
        );
        let info = "\
1 0 0:50 / / rw - tmpfs tmpfs rw
2 1 0:36 /h/data /data rw - btrfs /dev/sda2 rw
3 1 0:36 /h/fw /system/framework ro - btrfs /dev/sda2 rw
4 2 0:36 /h/data/app/a.b/host-cache /data/app/a.b/host-cache rw - btrfs /dev/sda2 rw
5 2 0:36 /h/apps /data/apps rw - btrfs /dev/sda2 rw
6 2 0:36 /h/data/data/a.b /data/data/a.b rw - btrfs /dev/sda2 rw
7 2 0:36 /h/media/0 /data/media/0 rw - btrfs /dev/sda2 rw
8 1 0:36 /h/media/0 /sdcard rw - btrfs /dev/sda2 rw
9 1 0:36 /h/media/0 /storage/emulated/0 rw - btrfs /dev/sda2 rw
10 9 0:36 /h/media/0/Android/data/a.b /storage/emulated/0/Android/data/a.b rw - btrfs /dev/sda2 rw
11 9 0:40 /dl /storage/emulated/0/Download rw - ext4 /dev/sdb1 rw
12 1 0:36 /h/media/0 /storage/self/primary rw - btrfs /dev/sda2 rw
";
        let mounts = "\
tmpfs / tmpfs rw 0 0
/dev/sda2 /data btrfs rw 0 0
/dev/sda2 /system/framework btrfs ro 0 0
/dev/sda2 /data/app/a.b/host-cache btrfs rw 0 0
/dev/sda2 /data/apps btrfs rw 0 0
/dev/sda2 /data/data/a.b btrfs rw 0 0
/dev/sda2 /data/media/0 btrfs rw 0 0
/dev/sda2 /sdcard btrfs rw 0 0
/dev/sda2 /storage/emulated/0 btrfs rw 0 0
/dev/sda2 /storage/emulated/0/Android/data/a.b btrfs rw 0 0
/dev/sdb1 /storage/emulated/0/Download ext4 rw 0 0
/dev/sda2 /storage/self/primary btrfs rw 0 0
";
        assert_eq!(
            viewed(File::Mounts, mounts, info),
            [
                "tmpfs / tmpfs rw 0 0",
                "/dev/sda2 /data btrfs rw 0 0",
                "/dev/sda2 /system/framework btrfs ro 0 0",
                "/dev/sda2 /data/apps btrfs rw 0 0",
                "/dev/sda2 /data/data/a.b btrfs rw 0 0",
                "/dev/sda2 /storage/emulated/0 btrfs rw 0 0"
            ]
        );
        // A table changed between the reads: by mount point.
        assert_eq!(
            viewed(
                File::Mounts,
                mounts,
                &info[..info.find("\n3 ").unwrap() + 1]
            ),
            ["tmpfs / tmpfs rw 0 0", "/dev/sda2 /data btrfs rw 0 0"]
        );
    }

    #[test]
    fn mounts_leave_out_single_files_covers_and_what_is_covered() {
        let info = "\
1 0 0:50 / / rw - tmpfs tmpfs rw
20 1 0:22 / /sys rw - sysfs sys rw
21 20 0:30 / /sys/firmware/efi/efivars rw - efivarfs efivarfs rw
22 20 0:31 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw
23 20 0:60 / /sys rw - tmpfs tmpfs rw
24 23 0:22 /devices/system/cpu /sys/devices/system/cpu ro - sysfs sys rw
25 24 0:61 / /sys/devices/system/cpu/cpufreq ro - tmpfs tmpfs rw
26 23 0:22 /class/rfkill/rfkill0/soft /sys/class/rfkill/rfkill0/soft ro - sysfs sys rw
27 23 0:62 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw
30 1 0:63 / /dev rw - tmpfs tmpfs rw
31 30 0:5 /null /dev/null rw - devtmpfs dev rw
32 30 0:5 /dri /dev/dri rw - devtmpfs dev rw
33 30 0:64 / /dev/shm rw - tmpfs tmpfs rw
40 1 0:36 /h/fw /system/framework ro - btrfs /dev/sda2 rw
41 1 0:36 /h/fw /system/framework ro - btrfs /dev/sda2 rw
42 1 0:36 /h/fonts.xml /system/etc/fonts.xml ro - btrfs /dev/sda2 rw
50 1 0:70 / /proc rw - proc proc rw
51 50 0:60 /.proc-empty /proc/cmdline ro - tmpfs tmpfs rw
52 50 0:71 / /proc/scsi ro - tmpfs tmpfs rw
";
        let points: Vec<String> = lines(File::MountInfo, info)
            .iter()
            .map(|l| l.split(' ').take(2).collect::<Vec<_>>().join(" "))
            .collect();
        assert_eq!(
            points,
            ["1 0", "23 20", "27 23", "30 1", "41 1", "50 1"],
            "/, the view's /sys and cgroup, /dev, the framework on top, /proc"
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
        assert_eq!(own_file(b"/proc/self/task/1234/maps"), Some(File::Map));
        assert_eq!(own_file(b"/proc/self/task/x/maps"), None);
        assert_eq!(own_file(b"/proc/self/task/maps"), None);
        let thread = std::thread::spawn(|| {
            // SAFETY: gettid cannot fail.
            let tid = unsafe { ::libc::gettid() };
            own_file(format!("/proc/{tid}/maps").as_bytes())
        });
        assert_eq!(thread.join().unwrap(), Some(File::Map));
        assert_eq!(own_file(b"/proc/1/maps"), None);
        assert_eq!(own_file(b"/proc/self/status"), None);
        assert_eq!(own_file(b"/data/proc/self/maps"), None);
    }
}
