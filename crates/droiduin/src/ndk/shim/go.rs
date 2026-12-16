//! Go libraries (gomobile's `libgojni.so`, any `-buildmode=c-shared` Go code with cgo): the
//! TLS slot of Go's runtime.
//!
//! Go keeps the running goroutine (`g`) at a fixed offset from the thread pointer
//! (`runtime.tls_g`), chosen by its cgo glue's `inittls` (runtime/cgo/gcc_android.c). When
//! `dlsym(dlopen("libc.so"), "android_get_device_api_level")` succeeds (Android 10 on), that
//! is bionic's `TLS_SLOT_APP`, `%fs:0x10`, a word bionic leaves free. Here the thread pointer
//! is glibc's, whose `%fs:0x10` is `header.self` (glibc's `THREAD_SELF`): Go would read it as
//! the `g` of a thread it did not start (a crash in `cgocallback` at the first call from
//! Java) and overwrite it on its own. Before Android 10, `inittls` takes a pthread key, sets
//! a magic value and finds it by scanning the first 384 words from the thread pointer, then
//! keeps `g` in that word on every thread. So a Go library's `dlsym` does not see
//! `android_get_device_api_level`, and only its: other code's lookups are unchanged.
//!
//! glibc keeps the values of keys 0 to 31 in its `struct pthread`, at the thread pointer
//! (`specific_1stblock`, within the scan, zero on threads Go has not run on), and the values
//! of higher keys in blocks it allocates. By the time an app loads its Go library, other
//! libraries may hold more than 32 keys: with a GPU renderer, Feeder's got key 66 and aborted
//! (`inittls: could not find pthread key`). So [`reserve_key`] takes a key while the numbers
//! are still low (when the natives are bound, before app code runs), and the first key a Go
//! runtime creates without a destructor (`inittls`'s) is that one, flagged as every app key is
//! ([`super::thread`]: `inittls` finds the slot by the value it stores, whatever the key's
//! number).
//!
//! None of this applies on AArch64: there `TLS_SLOT_APP` (`tpidr_el0 + 0x10`) lies in the
//! slots [`crate::ndk::tls`] keeps free as bionic does, so Go uses it as on Android.
//!
//! Spec references: Go `src/runtime/cgo/gcc_android.c`, `src/runtime/asm_amd64.s` (`tls_g`,
//! `rt0_go`) @ go1.26.4; bionic `libc/platform/bionic/tls_defines.h` @ android-15.0.0_r36;
//! glibc `sysdeps/x86_64/nptl/tls.h`, `nptl/descr.h` (`specific_1stblock`,
//! `PTHREAD_KEY_2NDLEVEL_SIZE`), `nptl/pthread_key_create.c`.

use std::ffi::{CStr, c_char, c_int, c_uint, c_void};
use std::sync::atomic::{AtomicU32, Ordering};

use crate::ndk::{Library, elf};

/// Whether `lib` holds Go's runtime with its cgo glue (`x_cgo_init`, which `rt0_go` calls)
/// and needs the x86_64 workaround.
pub(crate) fn is_runtime(lib: &Library) -> bool {
    let name = b"x_cgo_init";
    cfg!(target_arch = "x86_64")
        && lib
            .find(name, elf::gnu_hash(name), elf::sysv_hash(name))
            .is_some()
}

/// What an import of a Go library binds to instead of the usual, if anything.
pub(crate) fn bind(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"dlsym" => go_dlsym as *const () as usize,
        b"pthread_key_create" => go_key_create as *const () as usize,
        _ => return None,
    })
}

/// How many keys glibc keeps in its `struct pthread` (`PTHREAD_KEY_2NDLEVEL_SIZE`).
const KEYS_IN_THREAD: c_uint = 32;

/// No reserved key (none taken yet, or already handed out).
const NO_KEY: u32 = u32::MAX;

/// The key [`reserve_key`] took for a Go runtime's `inittls`.
static RESERVED: AtomicU32 = AtomicU32::new(NO_KEY);

/// Takes a key whose values glibc keeps at the thread pointer, for [`go_key_create`]. Called
/// once, before app code runs; keeps nothing if glibc gives a higher key.
pub(crate) fn reserve_key() {
    if !cfg!(target_arch = "x86_64") {
        return;
    }
    let mut key: c_uint = 0;
    // SAFETY: `key` is a valid out pointer; no destructor.
    if unsafe { libc::pthread_key_create(&mut key, None) } != 0 {
        return;
    }
    if key < KEYS_IN_THREAD {
        RESERVED.store(key, Ordering::Release);
    } else {
        // SAFETY: the key just created, unused.
        unsafe { libc::pthread_key_delete(key) };
    }
}

/// `pthread_key_create`: the reserved key for the first call without a destructor (bionic's
/// and glibc's keys are both 32-bit and both start with no value on every thread), else the
/// shim's.
///
/// # Safety
/// `key` is a valid out pointer.
unsafe extern "C" fn go_key_create(
    key: *mut c_uint,
    destructor: Option<unsafe extern "C" fn(*mut c_void)>,
) -> c_int {
    if destructor.is_none() {
        let reserved = RESERVED.swap(NO_KEY, Ordering::AcqRel);
        if reserved != NO_KEY {
            // SAFETY: per the contract.
            unsafe { *key = reserved | super::thread::KEY_VALID_FLAG };
            return 0;
        }
    }
    // SAFETY: per the contract.
    unsafe { super::thread::key_create(key, destructor) }
}

/// `dlsym`, without `android_get_device_api_level`.
///
/// # Safety
/// `name` is NUL-terminated.
unsafe extern "C" fn go_dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void {
    // SAFETY: per the contract.
    if unsafe { CStr::from_ptr(name) }.to_bytes() == b"android_get_device_api_level" {
        super::dl::set_error("undefined symbol: android_get_device_api_level".into());
        return std::ptr::null_mut();
    }
    // SAFETY: per the contract.
    unsafe { super::dl::b_dlsym(handle, name) }
}
