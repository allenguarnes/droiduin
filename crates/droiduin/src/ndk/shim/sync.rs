//! `libsync` (`android/sync.h`): waiting on, merging and describing sync files (fences) over
//! the kernel's `sync_file` ioctls, as AOSP's libsync does. androidx graphics-core uses it for
//! the fences of front-buffered rendering. Our buffers come with fence -1 (already
//! signaled), which these answer as on Android: `EINVAL` from `sync_wait`, failures from the
//! rest. A real sync file (a GPU driver's) works as there.
//!
//! Spec references: AOSP `system/core/libsync/sync.c`, `include/android/sync.h`; Linux
//! `include/uapi/linux/sync_file.h` @ android-15.0.0_r36.

use std::{
    ffi::{CStr, c_char, c_int, c_void},
    ptr,
};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"sync_wait" => sync_wait as *const () as usize,
        b"sync_merge" => sync_merge as *const () as usize,
        b"sync_file_info" => sync_file_info as *const () as usize,
        b"sync_file_info_free" => sync_file_info_free as *const () as usize,
        _ => return None,
    })
}

/// `struct sync_merge_data`.
#[repr(C)]
struct MergeData {
    name: [c_char; 32],
    fd2: i32,
    fence: i32,
    flags: u32,
    pad: u32,
}

/// `struct sync_file_info`, followed in our allocation by its `sync_fence_info` array.
#[repr(C)]
struct FileInfo {
    name: [c_char; 32],
    status: i32,
    flags: u32,
    num_fences: u32,
    pad: u32,
    sync_fence_info: u64,
}

/// `struct sync_fence_info`.
#[repr(C)]
struct FenceInfo {
    obj_name: [c_char; 32],
    driver_name: [c_char; 32],
    status: i32,
    flags: u32,
    timestamp_ns: u64,
}

/// `_IOWR('>', nr, T)`.
const fn iowr<T>(nr: u64) -> u64 {
    (3 << 30) | ((size_of::<T>() as u64) << 16) | (b'>' as u64) << 8 | nr
}
const SYNC_IOC_MERGE: u64 = iowr::<MergeData>(3);
const SYNC_IOC_FILE_INFO: u64 = iowr::<FileInfo>(4);

fn set_errno(e: c_int) {
    // SAFETY: the calling thread's errno.
    unsafe { *libc::__errno_location() = e };
}

/// Waits up to `timeout` ms (-1: forever) for fence `fd` to signal: 0, or -1 with `ETIME`
/// (timed out) or `EINVAL` (no fence, or a broken one).
extern "C" fn sync_wait(fd: c_int, timeout: c_int) -> c_int {
    if fd < 0 {
        set_errno(libc::EINVAL);
        return -1;
    }
    let mut p = libc::pollfd {
        fd,
        events: libc::POLLIN,
        revents: 0,
    };
    loop {
        // SAFETY: one valid pollfd.
        let r = unsafe { libc::poll(&mut p, 1, timeout) };
        if r > 0 {
            if p.revents & (libc::POLLERR | libc::POLLNVAL) != 0 {
                set_errno(libc::EINVAL);
                return -1;
            }
            return 0;
        }
        if r == 0 {
            set_errno(libc::ETIME);
            return -1;
        }
        let e = std::io::Error::last_os_error().raw_os_error();
        if e != Some(libc::EINTR) && e != Some(libc::EAGAIN) {
            return -1;
        }
    }
}

/// A new fence that signals when both `fd1` and `fd2` have, named `name`; -1 on failure.
///
/// # Safety
/// `name` is NUL-terminated.
unsafe extern "C" fn sync_merge(name: *const c_char, fd1: c_int, fd2: c_int) -> c_int {
    let mut data = MergeData {
        name: [0; 32],
        fd2,
        fence: -1,
        flags: 0,
        pad: 0,
    };
    // SAFETY: per the contract.
    let name = unsafe { CStr::from_ptr(name) }.to_bytes();
    for (d, &s) in data.name[..31].iter_mut().zip(name) {
        *d = s as c_char;
    }
    // SAFETY: SYNC_IOC_MERGE with its argument struct.
    let r = unsafe { libc::ioctl(fd1, SYNC_IOC_MERGE, &mut data) };
    if r < 0 { r } else { data.fence }
}

/// Fence `fd`'s state and its fences' (one allocation, freed by [`sync_file_info_free`]),
/// or null.
extern "C" fn sync_file_info(fd: c_int) -> *mut c_void {
    // SAFETY: zeroed is a valid FileInfo.
    let mut head: FileInfo = unsafe { std::mem::zeroed() };
    // SAFETY: SYNC_IOC_FILE_INFO with no fence array asks for the count.
    if unsafe { libc::ioctl(fd, SYNC_IOC_FILE_INFO, &mut head) } < 0 {
        return ptr::null_mut();
    }
    let n = head.num_fences as usize;
    if n == 0 {
        // SAFETY: a fresh allocation of one FileInfo.
        let info = unsafe { libc::malloc(size_of::<FileInfo>()) }.cast::<FileInfo>();
        if !info.is_null() {
            // SAFETY: as above.
            unsafe { info.write(head) };
        }
        return info.cast();
    }
    // SAFETY: a fresh zeroed allocation large enough for the header and `n` fences.
    let info = unsafe { libc::calloc(1, size_of::<FileInfo>() + n * size_of::<FenceInfo>()) }
        .cast::<FileInfo>();
    if info.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: `info` is ours; the fence array follows the header, as libsync lays it out.
    unsafe {
        (*info).num_fences = head.num_fences;
        (*info).sync_fence_info = info.add(1) as u64;
        if libc::ioctl(fd, SYNC_IOC_FILE_INFO, info) < 0 {
            libc::free(info.cast());
            return ptr::null_mut();
        }
    }
    info.cast()
}

/// # Safety
/// `info` is null or from [`sync_file_info`].
unsafe extern "C" fn sync_file_info_free(info: *mut c_void) {
    // SAFETY: per the contract (calloc'd).
    unsafe { libc::free(info) };
}

#[cfg(test)]
mod tests {
    use super::*;

    fn errno() -> Option<i32> {
        std::io::Error::last_os_error().raw_os_error()
    }

    #[test]
    fn layouts_and_ioctls_match_the_kernel() {
        assert_eq!((size_of::<FileInfo>(), size_of::<FenceInfo>()), (56, 80));
        assert_eq!(SYNC_IOC_MERGE, 0xc030_3e03);
        assert_eq!(SYNC_IOC_FILE_INFO, 0xc038_3e04);
    }

    #[test]
    fn no_fence_and_other_descriptors_fail_as_on_android() {
        assert_eq!(sync_wait(-1, 0), -1);
        assert_eq!(errno(), Some(libc::EINVAL));
        assert!(sync_file_info(-1).is_null());
        // SAFETY: a NUL-terminated name.
        assert_eq!(unsafe { sync_merge(c"m".as_ptr(), -1, -1) }, -1);
        // A readable descriptor counts as signaled, an unreadable one times out.
        // SAFETY: a fresh eventfd, closed below.
        let fd = unsafe { libc::eventfd(0, 0) };
        assert_eq!(sync_wait(fd, 0), -1);
        assert_eq!(errno(), Some(libc::ETIME));
        // SAFETY: writing the 8-byte counter.
        unsafe { libc::write(fd, (&1u64 as *const u64).cast(), 8) };
        assert_eq!(sync_wait(fd, 0), 0);
        // Not a sync file.
        assert!(sync_file_info(fd).is_null());
        // SAFETY: the eventfd made above.
        unsafe { libc::close(fd) };
    }
}
