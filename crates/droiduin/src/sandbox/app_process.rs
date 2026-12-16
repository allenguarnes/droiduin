//! The program a sandboxed app process runs, as the kernel names it: Android's
//! `/system/bin/app_process64`, which the view shows this binary as
//! (`Sandbox::elsewhere`), in place of the binary's host path (a path in the user's home
//! for a build from source).
//!
//! The kernel names a process's program three ways: its `/proc/<pid>/exe` link, the lines of
//! `/proc/<pid>/maps` (and `smaps`, `map_files`) for the program's segments, and the string
//! `AT_EXECFN` points at. An `execve` of the view's path would set all three, but end the
//! process image: the launch `run` prepared before the sandbox existed (and, under
//! AppArmor, the profile its path attached, which allows user namespaces). So the process
//! changes them in place ([`adopt`]), as checkpoint/restore tools do:
//! - each segment is mapped again from the view's file, with what the process wrote to it
//!   (relocations, data) copied, and moved over the old mapping (`mremap` replaces it in one
//!   step, with the same bytes);
//! - `PR_SET_MM_MAP` then takes the view's file as the program (the kernel refuses while
//!   the old file is still mapped) and an auxiliary vector whose `AT_EXECFN` names it.
//!
//! Programs the process starts from its own path (`crate::self_exe`) are then started from
//! the view's, so they show it too. The WebView launcher keeps the host's: the app can't
//! read its `/proc` files, and its helper's AppArmor profile goes by the host path.
//!
//! Spec: prctl(2) `PR_SET_MM`, mremap(2), proc(5), getauxval(3), `linux/prctl.h`
//! (`struct prctl_mm_map`).

use std::{
    ffi::{CStr, c_int, c_void},
    fs, io,
    ops::Range,
    os::{
        fd::AsRawFd as _,
        unix::{ffi::OsStrExt as _, fs::MetadataExt as _},
    },
    ptr,
};

/// Android's program of an app process.
pub(super) const PATH: &str = "/system/bin/app_process64";
/// [`PATH`], for `AT_EXECFN`.
const EXECFN: &CStr = c"/system/bin/app_process64";

/// `AT_EXECFN` (`linux/auxvec.h`).
const AT_EXECFN: usize = 31;
/// `PR_SET_MM_MAP` (`linux/prctl.h`).
const PR_SET_MM_MAP: c_int = 14;

unsafe extern "C" {
    /// glibc's: where the kernel left the stack for the program's start (`argc`, the argument
    /// and environment pointers, then the auxiliary vector).
    static __libc_stack_end: *mut c_void;
}

/// `struct prctl_mm_map` (`linux/prctl.h`).
#[repr(C)]
struct MmMap {
    start_code: u64,
    end_code: u64,
    start_data: u64,
    end_data: u64,
    start_brk: u64,
    brk: u64,
    start_stack: u64,
    arg_start: u64,
    arg_end: u64,
    env_start: u64,
    env_end: u64,
    auxv: *const usize,
    auxv_size: u32,
    exe_fd: u32,
}

/// Makes [`PATH`] this process's program, to the kernel and whoever asks it (see the module
/// docs). In the view, single-threaded, with the capabilities of the process's user
/// namespace. An error leaves the process running as it was, named by its host path, or by
/// both when only the last step failed (a kernel without `CONFIG_CHECKPOINT_RESTORE`).
pub(super) fn adopt() -> io::Result<()> {
    let old = fs::read_link("/proc/self/exe")?;
    let program = fs::File::open(PATH)?;
    remap(old.as_os_str().as_bytes(), &program)?;
    let stat = fs::read_to_string("/proc/self/stat")?;
    // After the command name, which may hold spaces, field 3 on.
    let fields: Vec<u64> = stat[stat.rfind(')').map_or(0, |i| i + 1)..]
        .split_whitespace()
        .map(|f| f.parse().unwrap_or(0))
        .collect();
    let field = |n: usize| fields.get(n - 3).copied().unwrap_or(0);
    let (auxv, words) = name_execfn();
    let map = MmMap {
        start_code: field(26),
        end_code: field(27),
        start_stack: field(28),
        start_data: field(45),
        end_data: field(46),
        start_brk: field(47),
        // SAFETY: sbrk(3) of 0 only reads the break.
        brk: unsafe { libc::sbrk(0) } as u64,
        arg_start: field(48),
        arg_end: field(49),
        env_start: field(50),
        env_end: field(51),
        auxv,
        auxv_size: (words * size_of::<usize>()) as u32,
        exe_fd: program.as_raw_fd() as u32,
    };
    // SAFETY: prctl(2) with a `prctl_mm_map` of this process's own values and its size; the
    // vector it points at is the process's own, `words` long.
    match unsafe {
        libc::prctl(
            libc::PR_SET_MM,
            PR_SET_MM_MAP,
            &raw const map,
            size_of::<MmMap>(),
            0,
        )
    } {
        0 => Ok(()),
        _ => Err(io::Error::last_os_error()),
    }
}

/// Points `AT_EXECFN` of the process's auxiliary vector (the one on its stack, which libc
/// reads) at [`EXECFN`] and clears the string it named, the path the process was started
/// by. Returns the vector and its length in words, its end marker included.
fn name_execfn() -> (*const usize, usize) {
    // SAFETY: the stack as the kernel made it for the program's start, which nothing moves:
    // `argc`, as many argument pointers and a null one, the environment's pointers and a
    // null one, then the vector's pairs up to an `AT_NULL` one. The string `AT_EXECFN`
    // names is above them, NUL-terminated and writable; nothing else points at it.
    unsafe {
        let mut p = __libc_stack_end as *mut usize;
        p = p.add(*p + 2);
        while *p != 0 {
            p = p.add(1);
        }
        let auxv = p.add(1);
        let mut words = 0;
        loop {
            let (ty, value) = (*auxv.add(words), auxv.add(words + 1));
            words += 2;
            match ty {
                0 => break,
                AT_EXECFN => {
                    let old = *value as *mut u8;
                    ptr::write_bytes(old, 0, CStr::from_ptr(old.cast()).count_bytes());
                    *value = EXECFN.as_ptr() as usize;
                }
                _ => {}
            }
        }
        (auxv, words)
    }
}

/// Maps the process's mappings of the file `/proc/self/maps` names `old` (its program) from
/// `program` instead, the same file under another path, keeping their contents.
fn remap(old: &[u8], program: &fs::File) -> io::Result<()> {
    let (now, new) = (fs::metadata("/proc/self/exe")?, program.metadata()?);
    if (now.dev(), now.ino()) != (new.dev(), new.ino()) {
        return Err(io::Error::other(format!("{PATH} is not this program")));
    }
    let written = written();
    // All read before any changes.
    let maps = fs::read("/proc/self/maps")?;
    for line in maps.split(|&b| b == b'\n') {
        // `<start>-<end> <perms> <offset> <dev> <inode> <padding><path>`
        let mut fields = line.splitn(6, |&b| b == b' ');
        let (Some(range), Some(perms), Some(offset)) =
            (fields.next(), fields.next(), fields.next())
        else {
            continue;
        };
        if fields.nth(2).map(<[u8]>::trim_ascii_start) != Some(old) {
            continue;
        }
        let hex = |s: &[u8]| {
            std::str::from_utf8(s)
                .ok()
                .and_then(|s| usize::from_str_radix(s, 16).ok())
                .ok_or_else(|| io::Error::other("/proc/self/maps: not a mapping"))
        };
        let dash = range.iter().position(|&b| b == b'-').unwrap_or(0);
        let (start, end) = (hex(&range[..dash])?, hex(&range[dash + 1..])?);
        if perms.len() != 4 || perms[0] != b'r' || perms[3] != b'p' {
            return Err(io::Error::other(
                "the program has a mapping of another kind",
            ));
        }
        let mut prot = libc::PROT_READ;
        if perms[1] == b'w' {
            prot |= libc::PROT_WRITE;
        }
        if perms[2] == b'x' {
            prot |= libc::PROT_EXEC;
        }
        let copy = written.iter().any(|w| w.start < end && start < w.end);
        replace(start..end, prot, copy, program, hex(offset)?)?;
    }
    Ok(())
}

/// Replaces the mapping at `at` (protection `prot`) with one of `program` at `offset`, with
/// the old one's bytes when `copy` (a part the process wrote), else the file's (the same).
fn replace(
    at: Range<usize>,
    prot: c_int,
    copy: bool,
    program: &fs::File,
    offset: usize,
) -> io::Result<()> {
    let len = at.len();
    let first = match copy {
        true => libc::PROT_READ | libc::PROT_WRITE,
        false => prot,
    };
    // SAFETY: a new private mapping of the file, where the kernel finds room.
    let new = unsafe {
        libc::mmap(
            ptr::null_mut(),
            len,
            first,
            libc::MAP_PRIVATE,
            program.as_raw_fd(),
            offset as libc::off_t,
        )
    };
    if new == libc::MAP_FAILED {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: both mappings are `len` long, the old one readable and the new one writable
    // when copied; the process is single-threaded and writes nothing of its own between the
    // copy and the move, which replaces the old mapping with the same bytes in one step
    // (this code's too). A failure leaves the old one in place.
    unsafe {
        let moved = (!copy || {
            ptr::copy_nonoverlapping(at.start as *const u8, new.cast(), len);
            libc::mprotect(new, len, prot) == 0
        }) && libc::mremap(
            new,
            len,
            len,
            libc::MREMAP_MAYMOVE | libc::MREMAP_FIXED,
            at.start as *mut c_void,
        ) != libc::MAP_FAILED;
        if !moved {
            let e = io::Error::last_os_error();
            libc::munmap(new, len);
            return Err(e);
        }
    }
    Ok(())
}

/// The parts of the program's image the process may have written (its writable segments'
/// file parts: data, and the relocated part made read-only since), as address ranges.
fn written() -> Vec<Range<usize>> {
    /// Collects them from the first object `dl_iterate_phdr` reports, the program itself.
    unsafe extern "C" fn program(
        info: *mut libc::dl_phdr_info,
        _size: usize,
        data: *mut c_void,
    ) -> c_int {
        // SAFETY: `data` is the vector `written` passed, and `info` the loader's record of
        // an object, with `dlpi_phnum` program headers at `dlpi_phdr`.
        unsafe {
            let (info, out) = (&*info, &mut *data.cast::<Vec<Range<usize>>>());
            for ph in std::slice::from_raw_parts(info.dlpi_phdr, info.dlpi_phnum.into()) {
                if ph.p_type == libc::PT_LOAD && ph.p_flags & libc::PF_W != 0 {
                    let start = (info.dlpi_addr + ph.p_vaddr) as usize;
                    out.push(start..start + ph.p_filesz as usize);
                }
            }
        }
        1
    }
    let mut ranges = Vec::new();
    // SAFETY: the callback gets the vector, which outlives the call.
    unsafe { libc::dl_iterate_phdr(Some(program), (&raw mut ranges).cast()) };
    ranges
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A forked (single-threaded) copy of the test program maps itself again from another
    /// name of its file and goes on running, with what it wrote.
    #[test]
    fn a_process_maps_its_program_from_another_path() {
        static WRITTEN: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(1);
        let exe = std::env::current_exe().unwrap();
        let twin = exe.with_extension(format!("twin{}", std::process::id()));
        fs::hard_link(&exe, &twin).unwrap();
        WRITTEN.store(7, std::sync::atomic::Ordering::Relaxed);
        // SAFETY: fork(2); the child only maps, reads files and exits.
        let child = unsafe { libc::fork() };
        if child == 0 {
            let old = exe.as_os_str().as_bytes();
            let names = |path: &[u8]| {
                let maps = fs::read("/proc/self/maps").unwrap();
                maps.split(|&b| b == b'\n').any(|l| l.ends_with(path))
            };
            let ok = remap(old, &fs::File::open(&twin).unwrap()).is_ok()
                && !names(old)
                && names(twin.as_os_str().as_bytes())
                && WRITTEN.load(std::sync::atomic::Ordering::Relaxed) == 7
                && !written().is_empty();
            // SAFETY: ends the fork without the test harness's exit handlers.
            unsafe { libc::_exit(!ok as c_int) }
        }
        let mut status = 0;
        // SAFETY: waitpid(2) for the child forked above.
        unsafe { libc::waitpid(child, &mut status, 0) };
        fs::remove_file(&twin).unwrap();
        assert_eq!(status, 0);
    }
}
