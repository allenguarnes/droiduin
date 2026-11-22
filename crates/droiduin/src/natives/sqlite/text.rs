//! Java strings to and from SQLite text without a UTF-8 detour: Java's
//! UTF-16 chars go straight to SQLite's `*16` entry points, as in AOSP.

use std::ffi::{c_int, c_void};
use std::ptr;

use jni::JNIEnv;
use jni::objects::JString;
use jni::sys::{jsize, jstring};
use libsqlite3_sys as ffi;

// UTF-16 entry points of the bundled SQLite (compiled in, but left out of
// libsqlite3-sys's bindings). Java strings are UTF-16, so these avoid a
// conversion on our side, as in AOSP.
unsafe extern "C" {
    pub(super) fn sqlite3_prepare16_v2(
        db: *mut ffi::sqlite3,
        sql: *const c_void,
        bytes: c_int,
        stmt: *mut *mut ffi::sqlite3_stmt,
        tail: *mut *const c_void,
    ) -> c_int;
    pub(super) fn sqlite3_bind_text16(
        stmt: *mut ffi::sqlite3_stmt,
        index: c_int,
        text: *const c_void,
        bytes: c_int,
        destructor: ffi::sqlite3_destructor_type,
    ) -> c_int;
    pub(super) fn sqlite3_column_name16(
        stmt: *mut ffi::sqlite3_stmt,
        index: c_int,
    ) -> *const c_void;
    pub(super) fn sqlite3_column_text16(
        stmt: *mut ffi::sqlite3_stmt,
        index: c_int,
    ) -> *const c_void;
    pub(super) fn sqlite3_column_bytes16(stmt: *mut ffi::sqlite3_stmt, index: c_int) -> c_int;
}

/// Runs `f` on the UTF-16 chars of `s` without copying (JNI critical
/// section: `f` must not call back into Java).
pub(super) fn with_utf16<R>(env: &mut JNIEnv, s: &JString, f: impl FnOnce(&[u16]) -> R) -> R {
    let raw = env.get_raw();
    // SAFETY: `s` is a live string; the critical chars are released before
    // returning and `f` makes no JNI calls.
    unsafe {
        let fns = &**raw;
        let len = (fns.GetStringLength.unwrap())(raw, s.as_raw()) as usize;
        let chars = (fns.GetStringCritical.unwrap())(raw, s.as_raw(), ptr::null_mut());
        let r = f(if chars.is_null() {
            &[]
        } else {
            std::slice::from_raw_parts(chars, len)
        });
        (fns.ReleaseStringCritical.unwrap())(raw, s.as_raw(), chars);
        r
    }
}

/// A Java string from SQLite UTF-16 text of `units` code units.
pub(super) fn new_string_utf16(env: &mut JNIEnv, text: *const u16, units: usize) -> jstring {
    let raw = env.get_raw();
    // SAFETY: `text` points to `units` UTF-16 code units owned by SQLite.
    unsafe { ((**raw).NewString.unwrap())(raw, text, units as jsize) }
}
