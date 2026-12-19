//! `ASharedMemory_*` (libandroid): Android's shared memory regions are ashmem (or memfd)
//! descriptors sized at creation; here they are memfds, which mmap, pass over sockets and
//! report their size alike. `setProt` narrows what later maps may do through file seals.
//! `dupFromJava` duplicates the descriptor of a Java `android.os.SharedMemory`.
//!
//! Spec reference: NDK `android/sharedmem.h` @ android-15.0.0_r36.

use std::ffi::{CStr, c_char, c_int};

use ::libc::size_t;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASharedMemory_create" => create as *const () as usize,
        b"ASharedMemory_getSize" => get_size as *const () as usize,
        b"ASharedMemory_setProt" => set_prot as *const () as usize,
        b"ASharedMemory_dupFromJava" => dup_from_java as *const () as usize,
        _ => return None,
    })
}

/// `ASharedMemory_create(name, size)`: a new region's descriptor, or -1 with errno set.
///
/// # Safety
/// `name` is null or NUL-terminated.
unsafe extern "C" fn create(name: *const c_char, size: size_t) -> c_int {
    let name = if name.is_null() {
        c"ASharedMemory"
    } else {
        // SAFETY: per the contract.
        unsafe { CStr::from_ptr(name) }
    };
    // SAFETY: `name` is NUL-terminated.
    let fd = unsafe {
        ::libc::memfd_create(
            name.as_ptr(),
            ::libc::MFD_CLOEXEC | ::libc::MFD_ALLOW_SEALING,
        )
    };
    if fd < 0 {
        return -1;
    }
    // SAFETY: `fd` was just created here; on failure it is closed and errno kept.
    unsafe {
        if ::libc::ftruncate(fd, size as ::libc::off_t) != 0 {
            let e = *::libc::__errno_location();
            ::libc::close(fd);
            *::libc::__errno_location() = e;
            return -1;
        }
        // The size is fixed, as an ashmem region's.
        ::libc::fcntl(
            fd,
            ::libc::F_ADD_SEALS,
            ::libc::F_SEAL_GROW | ::libc::F_SEAL_SHRINK,
        );
    }
    fd
}

/// `ASharedMemory_getSize(fd)`: the region's size; 0 for a descriptor that isn't one.
extern "C" fn get_size(fd: c_int) -> size_t {
    // SAFETY: an all-zero `struct stat` is valid; fstat fills it.
    let mut st: ::libc::stat = unsafe { std::mem::zeroed() };
    // SAFETY: `st` is a writable `struct stat`.
    if unsafe { ::libc::fstat(fd, &mut st) } != 0 {
        return 0;
    }
    st.st_size as size_t
}

/// `ASharedMemory_setProt(fd, prot)`: drops write access for later maps when `prot` lacks
/// `PROT_WRITE` (a write seal); 0, or -1 with errno set.
extern "C" fn set_prot(fd: c_int, prot: c_int) -> c_int {
    if prot & ::libc::PROT_WRITE != 0 {
        return 0;
    }
    // SAFETY: fcntl(2) with an int argument.
    let rc = unsafe { ::libc::fcntl(fd, ::libc::F_ADD_SEALS, ::libc::F_SEAL_FUTURE_WRITE) };
    if rc < 0 { -1 } else { 0 }
}

/// `ASharedMemory_dupFromJava(env, sharedMemory)`: a new descriptor (close-on-exec) of an
/// `android.os.SharedMemory`'s region, or -1 (not a `SharedMemory`, or closed).
///
/// # Safety
/// JNI calling convention.
unsafe extern "C" fn dup_from_java(env: *mut jni::sys::JNIEnv, memory: jni::sys::jobject) -> c_int {
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { super::android::env(env) }) else {
        return -1;
    };
    if memory.is_null() {
        return -1;
    }
    // SAFETY: a live reference from the caller.
    let memory = unsafe { jni::objects::JObject::from_raw(memory) };
    let fd = env
        .is_instance_of(&memory, "android/os/SharedMemory")
        .and_then(|is| {
            if !is {
                return Ok(-1);
            }
            let pfd = env
                .get_field(&memory, "mFd", "Landroid/os/ParcelFileDescriptor;")?
                .l()?;
            env.call_method(&pfd, "getFd", "()I", &[])?.i()
        });
    let fd = match fd {
        Ok(fd) => fd,
        Err(_) => {
            super::android::clear(&mut env);
            -1
        }
    };
    if fd < 0 {
        return -1;
    }
    // SAFETY: duplicates a descriptor number; an invalid one fails with EBADF.
    unsafe { ::libc::fcntl(fd, ::libc::F_DUPFD_CLOEXEC, 0) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn regions_have_their_size() {
        // SAFETY: a NUL-terminated name.
        let fd = unsafe { create(c"test".as_ptr(), 8192) };
        assert!(fd >= 0);
        assert_eq!(get_size(fd), 8192);
        assert_eq!(set_prot(fd, ::libc::PROT_READ), 0);
        // SAFETY: closing the descriptor made above.
        unsafe { ::libc::close(fd) };
        assert_eq!(get_size(-1), 0);
    }
}
