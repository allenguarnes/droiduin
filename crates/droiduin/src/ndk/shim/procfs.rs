//! The process's own `/proc/self/maps`, as native code of an Android app reads it.
//!
//! App protection and hooking libraries find system libraries by scanning the map for a
//! line that names one (`libc.so`, `libart.so`), then parse the ELF image at that address
//! as bionic's linker leaves it (a `PT_DYNAMIC` whose pointers are still file offsets).
//! Here the lines that name such files are the host's (`/usr/lib/libc.so.6` contains
//! `libc.so`), mapped by glibc's loader, which relocates `PT_DYNAMIC` in place: NetEase's
//! protection adds the load address to an already absolute `DT_GNU_HASH` and crashes. The
//! bionic system libraries are virtual here ([`super`]), so no mapping stands for them.
//!
//! So native code gets a view of the map with the host's files unnamed: every mapping
//! keeps its range, protection and offset, and the path stays only on what an Android
//! process could name (files under `/data`, `/system` and the other Android roots, memfds,
//! and the kernel's `[stack]`, `[heap]`, `[vdso]`, `[anon:...]` labels). A scan then finds no
//! system library and the scanner takes the path it has for one that is not loaded.
//!
//! The view is a sealed-in-time copy (a memfd), made when the file is opened through
//! libc's `fopen`, `open` or `openat` (and their fortified and 64-bit names). Code that
//! opens it with a raw system call sees the kernel's file.

use std::{
    ffi::{CStr, c_char, c_int, c_void},
    fs,
    io::Write,
    os::fd::{FromRawFd, IntoRawFd},
};

use ::libc::mode_t;

/// The translated function for `name`, if it opens files by path.
pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"fopen" | b"fopen64" => b_fopen as *const () as usize,
        b"open" | b"open64" => b_open as *const () as usize,
        b"__open_2" => b_open_2 as *const () as usize,
        b"openat" | b"openat64" => b_openat as *const () as usize,
        b"__openat_2" => b_openat_2 as *const () as usize,
        _ => return None,
    })
}

/// Whether `path` is this process's memory map.
fn is_own_maps(path: &[u8]) -> bool {
    let Some(rest) = path.strip_prefix(b"/proc/") else {
        return false;
    };
    let Some(who) = rest.strip_suffix(b"/maps") else {
        return false;
    };
    who == b"self" || who == b"thread-self" || who == std::process::id().to_string().as_bytes()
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

/// One line of the map as native code sees it: unchanged, or without the path of a host
/// file.
fn view_line(line: &[u8]) -> &[u8] {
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

/// The whole map as native code sees it.
fn view(maps: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(maps.len());
    for line in maps.split(|&b| b == b'\n').filter(|l| !l.is_empty()) {
        out.extend_from_slice(view_line(line));
        out.push(b'\n');
    }
    out
}

/// A descriptor on a copy of the map's view, positioned at its start; `None` when it
/// cannot be made (the caller then opens the kernel's file).
fn open_view(cloexec: bool) -> Option<c_int> {
    let text = view(&fs::read("/proc/self/maps").ok()?);
    let flags = if cloexec { ::libc::MFD_CLOEXEC } else { 0 };
    // SAFETY: memfd_create with a static name; the descriptor is ours until returned.
    let fd = unsafe { ::libc::memfd_create(c"maps".as_ptr(), flags) };
    if fd < 0 {
        return None;
    }
    // SAFETY: `fd` is the descriptor just created.
    let mut file = unsafe { fs::File::from_raw_fd(fd) };
    file.write_all(&text).ok()?;
    let fd = file.into_raw_fd();
    // SAFETY: rewinding our descriptor.
    unsafe { ::libc::lseek(fd, 0, ::libc::SEEK_SET) };
    Some(fd)
}

/// The view's descriptor if `path` is this process's map and it is opened for reading.
///
/// # Safety
/// `path` is null or NUL-terminated.
unsafe fn own_maps(path: *const c_char, flags: c_int) -> Option<c_int> {
    if path.is_null() || flags & ::libc::O_ACCMODE != ::libc::O_RDONLY {
        return None;
    }
    // SAFETY: per the contract.
    if !is_own_maps(unsafe { CStr::from_ptr(path) }.to_bytes()) {
        return None;
    }
    open_view(flags & ::libc::O_CLOEXEC != 0)
}

// SAFETY (all wrappers below): each takes the arguments of the libc function it stands
// for and calls it unless the path is the process's map.

unsafe extern "C" fn b_fopen(path: *const c_char, mode: *const c_char) -> *mut c_void {
    // SAFETY: see above; `mode` is NUL-terminated, and "r..." without '+' reads only.
    unsafe {
        let reads = !mode.is_null() && {
            let m = CStr::from_ptr(mode).to_bytes();
            m.first() == Some(&b'r') && !m.contains(&b'+')
        };
        if reads && let Some(fd) = own_maps(path, ::libc::O_RDONLY) {
            let f = ::libc::fdopen(fd, mode);
            if f.is_null() {
                ::libc::close(fd);
            }
            return f.cast();
        }
        ::libc::fopen(path, mode).cast()
    }
}

unsafe extern "C" fn b_open(path: *const c_char, flags: c_int, mode: mode_t) -> c_int {
    // SAFETY: see above. `mode` is read only with O_CREAT/O_TMPFILE, as libc's does.
    unsafe {
        match own_maps(path, flags) {
            Some(fd) => fd,
            None => ::libc::open(path, flags, mode),
        }
    }
}

unsafe extern "C" fn b_open_2(path: *const c_char, flags: c_int) -> c_int {
    // SAFETY: see above; the fortified call has no mode (bionic aborts on O_CREAT here).
    unsafe { b_open(path, flags, 0) }
}

unsafe extern "C" fn b_openat(
    dir: c_int,
    path: *const c_char,
    flags: c_int,
    mode: mode_t,
) -> c_int {
    // SAFETY: see above. An absolute path ignores `dir`.
    unsafe {
        match own_maps(path, flags) {
            Some(fd) => fd,
            None => ::libc::openat(dir, path, flags, mode),
        }
    }
}

unsafe extern "C" fn b_openat_2(dir: c_int, path: *const c_char, flags: c_int) -> c_int {
    // SAFETY: see above.
    unsafe { b_openat(dir, path, flags, 0) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn host_files_lose_their_path_and_android_ones_keep_it() {
        let maps = b"\
55d0a000-55d0b000 r-xp 00001000 00:24 9 /usr/bin/droiduin
7f00a000-7f00b000 r--p 00000000 00:24 14419545                   /usr/lib/libc.so.6
7f00c000-7f00d000 r-xp 00000000 00:24 92412975                   /data/app/a.b/lib/libnesec.so
7f00e000-7f00f000 rw-p 00000000 00:00 0                          [stack]
7f010000-7f011000 rw-s 00000000 00:01 1024                       /memfd:jit (deleted)
7f012000-7f013000 rw-p 00000000 00:00 0
";
        let out = String::from_utf8(view(maps)).unwrap();
        let lines: Vec<&str> = out.lines().collect();
        assert_eq!(lines[0], "55d0a000-55d0b000 r-xp 00001000 00:24 9");
        assert_eq!(lines[1], "7f00a000-7f00b000 r--p 00000000 00:24 14419545");
        assert!(lines[2].ends_with("/data/app/a.b/lib/libnesec.so"));
        assert!(lines[3].ends_with("[stack]"));
        assert!(lines[4].ends_with("/memfd:jit (deleted)"));
        assert_eq!(lines[5], "7f012000-7f013000 rw-p 00000000 00:00 0");
        assert_eq!(lines.len(), 6);
    }

    #[test]
    fn only_this_process_map_is_viewed() {
        assert!(is_own_maps(b"/proc/self/maps"));
        assert!(is_own_maps(
            format!("/proc/{}/maps", std::process::id()).as_bytes()
        ));
        assert!(!is_own_maps(b"/proc/1/maps"));
        assert!(!is_own_maps(b"/proc/self/smaps"));
        assert!(!is_own_maps(b"/data/proc/self/maps"));
    }
}
