//! `AHardwareBuffer_*` (libnativewindow, libandroid): Android's gralloc buffers, shared
//! between the CPU, the GPU and the compositor. There is no gralloc here and the host's EGL
//! cannot import one (`EGL_ANDROID_get_native_client_buffer`), so allocation fails with
//! `BAD_VALUE` as Android's does for an unsupported format or usage; apps fall back to their
//! other paths (textures, bitmaps). No buffer ever exists, so the other calls only reject.
//!
//! Spec reference: NDK `android/hardware_buffer.h` @ android-15.0.0_r36.

use std::ffi::{c_int, c_void};

/// Android's `BAD_VALUE`.
const BAD_VALUE: c_int = -::libc::EINVAL;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AHardwareBuffer_allocate" => allocate as *const () as usize,
        b"AHardwareBuffer_isSupported" => is_supported as *const () as usize,
        b"AHardwareBuffer_acquire" | b"AHardwareBuffer_release" => no_buffer as *const () as usize,
        b"AHardwareBuffer_describe" => describe as *const () as usize,
        b"AHardwareBuffer_lock" | b"AHardwareBuffer_unlock" => reject as *const () as usize,
        _ => return None,
    })
}

/// `AHardwareBuffer_allocate(desc, out)`: `BAD_VALUE`, `*out` null.
///
/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn allocate(_desc: *const c_void, out: *mut *mut c_void) -> c_int {
    if !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = std::ptr::null_mut() };
    }
    BAD_VALUE
}

/// `AHardwareBuffer_isSupported(desc)`: 0, no description is.
extern "C" fn is_supported(_desc: *const c_void) -> c_int {
    0
}

/// `acquire`/`release`: there is no buffer to count.
extern "C" fn no_buffer(_buffer: *mut c_void) {}

/// `AHardwareBuffer_describe(buffer, out)`: nothing to describe.
extern "C" fn describe(_buffer: *const c_void, _out: *mut c_void) {}

/// `lock`/`unlock` (and their variants' leading arguments): `BAD_VALUE`.
extern "C" fn reject(_buffer: *mut c_void) -> c_int {
    BAD_VALUE
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn allocation_fails_cleanly() {
        let mut out = std::ptr::dangling_mut::<c_void>();
        // SAFETY: `out` is writable.
        assert_eq!(unsafe { allocate(std::ptr::null(), &mut out) }, BAD_VALUE);
        assert!(out.is_null());
    }
}
