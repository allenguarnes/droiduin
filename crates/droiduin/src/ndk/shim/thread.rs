//! Thread stack sizes: a thread native code creates must be big enough to attach to the JVM.
//!
//! ART attaches a native thread on whatever stack it has (it only refuses one too small for
//! its own few reserved pages), so Android libraries create workers with stacks of 16 to
//! 64 KiB and call `AttachCurrentThread` on them. HotSpot attaches by running Java code (the
//! `Thread` object's constructor) on that stack, below its guard zones and the shadow zone
//! it keeps free for native calls: about 100 KiB on x86-64. On a smaller stack that throws
//! `StackOverflowError` and `AttachCurrentThread` returns `JNI_ERR`, which the libraries
//! treat as fatal (YouTube's Elements runtime: `Check failed: result == JNI_OK (-1 vs. 0)`).
//! The Java frames such a thread then runs are also larger than ART's, and glibc takes the
//! thread's static TLS out of the requested size, where bionic adds it: a 32 KiB thread can
//! overflow in the attach itself.
//!
//! So `pthread_attr_setstacksize` never sets less than [`MIN_STACK`], bionic's own default
//! thread stack size. The stack is reserved address space: pages are committed as they are
//! touched, so a raised size costs no memory. A stack the app allocates itself
//! (`pthread_attr_setstack`) is left as it is.
//!
//! Spec references: bionic `libc/bionic/pthread_attr.cpp`, `pthread_internal.h`
//! (`PTHREAD_STACK_SIZE_DEFAULT`) @ android-15.0.0_r36; ART `runtime/thread.cc`
//! (`Thread::InitStackHwm`); HotSpot `prims/jni.cpp` (`attach_current_thread`),
//! `runtime/stackOverflow.hpp` (the zones).

use std::ffi::{c_int, c_void};

/// Bionic's default thread stack size (`PTHREAD_STACK_SIZE_DEFAULT`), and the least a
/// thread of native code gets here.
const MIN_STACK: usize = 1 << 20;

unsafe extern "C" {
    // bionic's `pthread_attr_t` is 56 bytes on LP64, as glibc's on x86_64.
    fn pthread_attr_setstacksize(attr: *mut c_void, size: usize) -> c_int;
}

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"pthread_attr_setstacksize" => attr_setstacksize as *const () as usize,
        _ => return None,
    })
}

/// The stack size a thread gets for a requested `size`.
fn stack_size(size: usize) -> usize {
    size.max(MIN_STACK)
}

/// Bionic's `PTHREAD_STACK_MIN` on LP64 (glibc's is the same on x86_64, 128 KiB on AArch64).
const BIONIC_STACK_MIN: usize = 16 << 10;

/// `pthread_attr_setstacksize`: bionic refuses a size under its `PTHREAD_STACK_MIN` with
/// `EINVAL`, so the request is checked as it is, then raised.
unsafe extern "C" fn attr_setstacksize(attr: *mut c_void, size: usize) -> c_int {
    if size < BIONIC_STACK_MIN {
        return libc::EINVAL;
    }
    // SAFETY: the caller's initialized attribute object, as for glibc's function.
    unsafe { pthread_attr_setstacksize(attr, stack_size(size)) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn small_stacks_are_raised_to_bionics_default() {
        assert_eq!(stack_size(16 << 10), MIN_STACK);
        assert_eq!(stack_size(64 << 10), MIN_STACK);
        assert_eq!(stack_size(MIN_STACK), MIN_STACK);
        assert_eq!(stack_size(8 << 20), 8 << 20);
    }

    #[test]
    fn the_attribute_holds_the_raised_size_and_bad_sizes_fail() {
        let mut attr = std::mem::MaybeUninit::<libc::pthread_attr_t>::uninit();
        // SAFETY: init, then our function and glibc's getter on the initialized object.
        unsafe {
            assert_eq!(libc::pthread_attr_init(attr.as_mut_ptr()), 0);
            let a = attr.as_mut_ptr().cast::<c_void>();
            assert_eq!(attr_setstacksize(a, 64 << 10), 0);
            let mut size = 0;
            assert_eq!(libc::pthread_attr_getstacksize(attr.as_ptr(), &mut size), 0);
            assert_eq!(size, MIN_STACK);
            assert_eq!(attr_setstacksize(a, 4 << 20), 0);
            assert_eq!(libc::pthread_attr_getstacksize(attr.as_ptr(), &mut size), 0);
            assert_eq!(size, 4 << 20);
            // Under PTHREAD_STACK_MIN: refused, and the size stays.
            assert_eq!(attr_setstacksize(a, 4096), libc::EINVAL);
            assert_eq!(libc::pthread_attr_getstacksize(attr.as_ptr(), &mut size), 0);
            assert_eq!(size, 4 << 20);
            libc::pthread_attr_destroy(attr.as_mut_ptr());
        }
    }
}
