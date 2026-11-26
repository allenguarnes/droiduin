//! Go libraries (gomobile's `libgojni.so`, any `-buildmode=c-shared` Go code with cgo): the
//! TLS slot of Go's runtime.
//!
//! Go keeps the running goroutine (`g`) at a fixed offset from the thread pointer
//! (`runtime.tls_g`), chosen by its cgo glue's `inittls` (runtime/cgo/gcc_android.c). When
//! `dlsym(dlopen("libc.so"), "android_get_device_api_level")` succeeds (Android 10 on), that
//! is bionic's `TLS_SLOT_APP`, `%fs:0x10`, a word bionic leaves free. Here the thread pointer
//! is glibc's, whose `%fs:0x10` is `header.self` (glibc's `THREAD_SELF`): Go would read it as
//! the `g` of a thread it did not start (a crash in `cgocallback` at the first call from
//! Java) and overwrite it on its own. Before Android 10, `inittls` takes a pthread key and
//! finds its value by scanning the words from the thread pointer; glibc keeps a thread's first
//! 32 key values in its `struct pthread`, at the thread pointer, so that slot works here, and
//! it is zero on threads Go has not run on. So a Go library's `dlsym` does not see
//! `android_get_device_api_level`, and only its: other code's lookups are unchanged.
//!
//! Spec references: Go `src/runtime/cgo/gcc_android.c`, `src/runtime/asm_amd64.s` (`tls_g`,
//! `rt0_go`) @ go1.26.4; bionic `libc/platform/bionic/tls_defines.h` @ android-15.0.0_r36;
//! glibc `sysdeps/x86_64/nptl/tls.h`, `nptl/descr.h` (`specific_1stblock`).

use std::ffi::{CStr, c_char, c_void};

use crate::ndk::{Library, elf};

/// Whether `lib` holds Go's runtime with its cgo glue (`x_cgo_init`, which `rt0_go` calls).
pub(crate) fn is_runtime(lib: &Library) -> bool {
    let name = b"x_cgo_init";
    lib.find(name, elf::gnu_hash(name), elf::sysv_hash(name))
        .is_some()
}

/// What an import of a Go library binds to instead of the usual, if anything.
pub(crate) fn bind(name: &[u8]) -> Option<usize> {
    (name == b"dlsym").then_some(go_dlsym as *const () as usize)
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
