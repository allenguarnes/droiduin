//! Threads of native code: their stack sizes, and pthread keys as bionic hands them out.
//!
//! ## Stack sizes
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
//! ## Keys
//!
//! Bionic's `pthread_key_create` sets a flag bit (`KEY_VALID_FLAG`, bit 31) in every key it
//! returns, so no key is 0, and `pthread_getspecific` of a value without it is NULL
//! (`pthread_setspecific` and `pthread_key_delete`: `EINVAL`). Libraries rely on that for a key
//! they never created: SDL keeps its JNI environment key in a variable that stays 0 when
//! `SDLActivity.nativeSetupJNI` is not called, and treats `pthread_getspecific(0)`'s NULL as
//! "not attached yet" (ibisPaint X at exit). glibc's key 0 is a real key the JVM's process
//! took long before an app's library loads, with a value on its threads. So an app gets
//! glibc's keys with the same flag ([`KEY_VALID_FLAG`]), and the other three functions take
//! only flagged values, stripping the flag before glibc sees them. Keys stay 32-bit on both
//! sides, and their values stay in glibc's slots (Go's `inittls` finds its key's slot by the
//! value it stores, not the key's number, see [`super::go`]).
//!
//! Spec references: bionic `libc/bionic/pthread_attr.cpp`, `pthread_internal.h`
//! (`PTHREAD_STACK_SIZE_DEFAULT`), `libc/bionic/pthread_key.cpp` @ android-15.0.0_r36; ART
//! `runtime/thread.cc` (`Thread::InitStackHwm`); HotSpot `prims/jni.cpp`
//! (`attach_current_thread`), `runtime/stackOverflow.hpp` (the zones); glibc
//! `nptl/pthread_getspecific.c` (`PTHREAD_KEYS_MAX`).

use std::ffi::{c_int, c_uint, c_void};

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
        b"pthread_key_create" => key_create as *const () as usize,
        b"pthread_key_delete" => key_delete as *const () as usize,
        b"pthread_getspecific" => getspecific as *const () as usize,
        b"pthread_setspecific" => setspecific as *const () as usize,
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

/// Bionic's flag bit in every key it hands out.
pub(super) const KEY_VALID_FLAG: c_uint = 1 << 31;

/// glibc's limit on keys (`PTHREAD_KEYS_MAX`, `bits/local_lim.h`).
const GLIBC_KEYS_MAX: c_uint = 1024;

/// glibc's key behind an app's key, if the app's is one [`key_create`] could have returned
/// (flagged, below glibc's `PTHREAD_KEYS_MAX`).
#[inline(always)]
fn glibc_key(key: c_uint) -> Option<c_uint> {
    let k = key.wrapping_sub(KEY_VALID_FLAG);
    (k < GLIBC_KEYS_MAX).then_some(k)
}

/// `pthread_key_create`: glibc's key, flagged.
///
/// # Safety
/// `key` is a valid out pointer.
pub(super) unsafe extern "C" fn key_create(
    key: *mut c_uint,
    destructor: Option<unsafe extern "C" fn(*mut c_void)>,
) -> c_int {
    let mut k = 0;
    // SAFETY: `k` is a valid out pointer.
    let r = unsafe { libc::pthread_key_create(&mut k, destructor) };
    if r == 0 {
        // SAFETY: per the contract.
        unsafe { *key = k | KEY_VALID_FLAG };
    }
    r
}

unsafe extern "C" fn key_delete(key: c_uint) -> c_int {
    match glibc_key(key) {
        // SAFETY: glibc checks the key is in use.
        Some(k) => unsafe { libc::pthread_key_delete(k) },
        None => libc::EINVAL,
    }
}

unsafe extern "C" fn getspecific(key: c_uint) -> *mut c_void {
    match glibc_key(key) {
        // SAFETY: a key in glibc's range; glibc checks it is in use.
        Some(k) => unsafe { libc::pthread_getspecific(k) },
        None => std::ptr::null_mut(),
    }
}

unsafe extern "C" fn setspecific(key: c_uint, value: *const c_void) -> c_int {
    match glibc_key(key) {
        // SAFETY: a key in glibc's range; glibc checks it is in use.
        Some(k) => unsafe { libc::pthread_setspecific(k, value) },
        None => libc::EINVAL,
    }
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

    /// Keys as bionic hands them out: never 0, and 0 (a glibc key another library of the
    /// process holds, with a value on this thread) reads as unset on every thread.
    #[test]
    fn keys_carry_bionics_flag_and_others_read_as_unset() {
        let marker = 0x5a5a as *mut c_void;
        // SAFETY: glibc's own keys and our wrappers on keys they returned.
        unsafe {
            // Make sure glibc's key 0 exists and holds a value here, as in the JVM's process.
            // Key 0 may be Rust's own (thread-local destructors): its value is put back.
            let mut host = 0;
            assert_eq!(libc::pthread_key_create(&mut host, None), 0);
            let old = libc::pthread_getspecific(0);
            assert_eq!(libc::pthread_setspecific(0, marker), 0);
            assert_eq!(libc::pthread_getspecific(0), marker);

            let main_thread = || {
                assert!(getspecific(0).is_null());
                assert!(getspecific(1).is_null());
                assert_eq!(setspecific(0, 0x5a5a as *const c_void), libc::EINVAL);
                assert_eq!(key_delete(0), libc::EINVAL);
            };
            main_thread();
            std::thread::spawn(main_thread).join().unwrap();
            assert_eq!(libc::pthread_getspecific(0), marker);
            libc::pthread_setspecific(0, old);

            static DESTROYED: std::sync::atomic::AtomicUsize =
                std::sync::atomic::AtomicUsize::new(0);
            unsafe extern "C" fn destroy(v: *mut c_void) {
                DESTROYED.store(v as usize, std::sync::atomic::Ordering::SeqCst);
            }
            let mut key = 0;
            assert_eq!(key_create(&mut key, Some(destroy)), 0);
            assert_ne!(key, 0);
            assert_ne!(key & KEY_VALID_FLAG, 0);
            assert!(getspecific(key).is_null());
            assert_eq!(setspecific(key, marker), 0);
            assert_eq!(getspecific(key), marker);
            let k = key;
            std::thread::spawn(move || {
                assert!(getspecific(k).is_null());
                assert_eq!(setspecific(k, 0x77 as *const c_void), 0);
            })
            .join()
            .unwrap();
            assert_eq!(DESTROYED.load(std::sync::atomic::Ordering::SeqCst), 0x77);
            assert_eq!(key_delete(key), 0);
            assert_eq!(key_delete(key), libc::EINVAL);
            assert_eq!(setspecific(key, marker), libc::EINVAL);
            libc::pthread_key_delete(host);
        }
    }
}
