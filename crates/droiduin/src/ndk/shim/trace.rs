//! `ATrace_*` (libandroid's `android/trace.h`): systrace markers. As `android.os.Trace` on
//! the Java side, there is no trace buffer: tracing is never enabled and markers do nothing.
//!
//! Spec reference: NDK `android/trace.h` @ android-15.0.0_r36.

use std::ffi::c_char;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ATrace_isEnabled" => is_enabled as *const () as usize,
        b"ATrace_beginSection" => begin_section as *const () as usize,
        b"ATrace_endSection" => end_section as *const () as usize,
        b"ATrace_beginAsyncSection" | b"ATrace_endAsyncSection" => {
            async_section as *const () as usize
        }
        b"ATrace_setCounter" => set_counter as *const () as usize,
        _ => return None,
    })
}

extern "C" fn is_enabled() -> bool {
    false
}

extern "C" fn begin_section(_name: *const c_char) {}

extern "C" fn end_section() {}

extern "C" fn async_section(_name: *const c_char, _cookie: i32) {}

extern "C" fn set_counter(_name: *const c_char, _value: i64) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tracing_is_never_enabled() {
        assert!(!is_enabled());
        assert!(lookup(b"ATrace_beginSection").is_some());
        assert!(lookup(b"ATrace_endAsyncSection").is_some());
    }
}
