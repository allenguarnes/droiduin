//! `APerformanceHint_*` (libandroid, API 33-34): the hint manager of a device without hint
//! sessions, as Android's is when its power HAL lacks them: the manager exists, its preferred
//! update rate is -1 and `createSession` returns null. Apps that look the API up (games and
//! renderers pacing their threads) then run without hints; the session functions exist so
//! the imports bind and refuse the only session they can get, null, with `EINVAL`.
//!
//! Spec reference: NDK `android/performance_hint.h` @ android-15.0.0_r36.

use std::{ffi::c_int, ptr};

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"APerformanceHint_getManager" => manager as *const () as usize,
        b"APerformanceHint_getPreferredUpdateRateNanos" => preferred_rate as *const () as usize,
        b"APerformanceHint_createSession" => create_session as *const () as usize,
        // (session, ...) -> int; closeSession returns void, which ignores the result.
        b"APerformanceHint_updateTargetWorkDuration"
        | b"APerformanceHint_reportActualWorkDuration"
        | b"APerformanceHint_setThreads"
        | b"APerformanceHint_closeSession" => no_session as *const () as usize,
        _ => return None,
    })
}

/// The one manager: its address is all apps see.
static MANAGER: u8 = 0;

extern "C" fn manager() -> *const u8 {
    &MANAGER
}

extern "C" fn preferred_rate(_manager: *const u8) -> i64 {
    -1
}

extern "C" fn create_session(
    _manager: *const u8,
    _threads: *const i32,
    _count: usize,
    _target_nanos: i64,
) -> *mut u8 {
    ptr::null_mut()
}

extern "C" fn no_session() -> c_int {
    ::libc::EINVAL
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn manager_without_sessions() {
        assert!(!manager().is_null());
        assert_eq!(preferred_rate(manager()), -1);
        assert!(create_session(manager(), &1, 1, 16_000_000).is_null());
        assert_eq!(no_session(), ::libc::EINVAL);
        for name in [
            &b"APerformanceHint_getManager"[..],
            b"APerformanceHint_createSession",
            b"APerformanceHint_updateTargetWorkDuration",
            b"APerformanceHint_reportActualWorkDuration",
            b"APerformanceHint_closeSession",
        ] {
            assert!(lookup(name).is_some());
        }
    }
}
