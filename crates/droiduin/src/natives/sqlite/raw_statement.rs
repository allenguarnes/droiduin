//! `android.database.sqlite.SQLiteRawStatement` natives: AOSP
//! `core/jni/android_database_SQLiteRawStatement.cpp`. A thin layer over a
//! `sqlite3_stmt*` that the Java statement got from its connection's cache.

use std::ffi::{CStr, CString, c_int};
use std::ptr;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jdouble, jint, jlong, jstring};
use libsqlite3_sys as ffi;

use super::error::{throw_code, throw_db};
use super::text::{
    new_string_utf16, sqlite3_bind_text16, sqlite3_column_bytes16, sqlite3_column_name16,
    sqlite3_column_text16, with_utf16,
};

fn stmt(ptr: jlong) -> *mut ffi::sqlite3_stmt {
    ptr as *mut ffi::sqlite3_stmt
}

fn db(ptr: jlong) -> *mut ffi::sqlite3 {
    // SAFETY: Java passes a live statement.
    unsafe { ffi::sqlite3_db_handle(stmt(ptr)) }
}

fn errstr(code: c_int) -> String {
    // SAFETY: sqlite3_errstr returns a static string.
    unsafe { CStr::from_ptr(ffi::sqlite3_errstr(code)) }
        .to_string_lossy()
        .into_owned()
}

fn throw_invalid_parameter(env: &mut JNIEnv, ptr: jlong, index: jint) {
    // SAFETY: live statement.
    if unsafe { ffi::sqlite3_extended_errcode(db(ptr)) } == ffi::SQLITE_RANGE {
        // SAFETY: as above.
        let count = unsafe { ffi::sqlite3_bind_parameter_count(stmt(ptr)) };
        let detail = format!("parameter index {index} out of bounds [1,{count}]");
        throw_code(
            env,
            ffi::SQLITE_RANGE,
            Some(&errstr(ffi::SQLITE_RANGE)),
            Some(&detail),
        );
    } else {
        throw_db(env, db(ptr), None);
    }
}

fn check_bind(env: &mut JNIEnv, ptr: jlong, index: jint, rc: c_int) {
    if rc != ffi::SQLITE_OK {
        throw_invalid_parameter(env, ptr, index);
    }
}

/// Throws if the connection holds an error; true if it threw.
fn throw_if_error(env: &mut JNIEnv, ptr: jlong) -> bool {
    // SAFETY: live statement.
    match unsafe { ffi::sqlite3_errcode(db(ptr)) } {
        ffi::SQLITE_OK | ffi::SQLITE_DONE | ffi::SQLITE_ROW => false,
        _ => {
            throw_db(env, db(ptr), None);
            true
        }
    }
}

/// Throws unless `col` is a column of the current row; true if it threw.
fn throw_if_invalid_column(env: &mut JNIEnv, ptr: jlong, col: jint) -> bool {
    // SAFETY: live statement.
    let count = unsafe { ffi::sqlite3_data_count(stmt(ptr)) };
    if throw_if_error(env, ptr) {
        return true;
    }
    if count == 0 {
        throw_code(
            env,
            ffi::SQLITE_MISUSE,
            Some(&errstr(ffi::SQLITE_MISUSE)),
            Some("row has no data"),
        );
        return true;
    }
    if col < 0 || col >= count {
        let detail = format!("column index {col} out of bounds [0,{}]", count - 1);
        throw_code(
            env,
            ffi::SQLITE_RANGE,
            Some(&errstr(ffi::SQLITE_RANGE)),
            Some(&detail),
        );
        return true;
    }
    false
}

pub(super) extern "system" fn bind_parameter_count(_: JNIEnv, _: JClass, ptr: jlong) -> jint {
    // SAFETY: live statement.
    unsafe { ffi::sqlite3_bind_parameter_count(stmt(ptr)) }
}

pub(super) extern "system" fn bind_parameter_index(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    name: JString,
) -> jint {
    let Ok(name) = env.get_string(&name).map(String::from) else {
        return 0;
    };
    let Ok(name) = CString::new(name) else {
        return 0;
    };
    // SAFETY: live statement; the name is NUL-terminated.
    unsafe { ffi::sqlite3_bind_parameter_index(stmt(ptr), name.as_ptr()) }
}

pub(super) extern "system" fn bind_parameter_name(
    env: JNIEnv,
    _: JClass,
    ptr: jlong,
    param: jint,
) -> jstring {
    // SAFETY: live statement; the name is NUL-terminated UTF-8.
    let name = unsafe { ffi::sqlite3_bind_parameter_name(stmt(ptr), param) };
    if name.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: as above.
    let name = unsafe { CStr::from_ptr(name) }.to_string_lossy();
    env.new_string(name)
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

pub(super) extern "system" fn column_count(_: JNIEnv, _: JClass, ptr: jlong) -> jint {
    // SAFETY: live statement.
    unsafe { ffi::sqlite3_column_count(stmt(ptr)) }
}

pub(super) extern "system" fn step(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    throw_on_error: jboolean,
) -> jint {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_step(stmt(ptr)) };
    match rc {
        ffi::SQLITE_ROW | ffi::SQLITE_DONE | ffi::SQLITE_BUSY | ffi::SQLITE_LOCKED => rc,
        _ => {
            if throw_on_error != 0 {
                throw_db(&mut env, db(ptr), Some("failure in step()"));
            }
            rc
        }
    }
}

pub(super) extern "system" fn reset(_: JNIEnv, _: JClass, ptr: jlong, clear: jboolean) {
    // SAFETY: live statement.
    unsafe {
        if clear != 0 {
            ffi::sqlite3_clear_bindings(stmt(ptr));
        }
        ffi::sqlite3_reset(stmt(ptr));
    }
}

pub(super) extern "system" fn clear_bindings(_: JNIEnv, _: JClass, ptr: jlong) {
    // SAFETY: live statement.
    unsafe { ffi::sqlite3_clear_bindings(stmt(ptr)) };
}

pub(super) extern "system" fn bind_blob(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    index: jint,
    value: JByteArray,
    offset: jint,
    length: jint,
) {
    let rc = if value.is_null() {
        // SAFETY: live statement.
        unsafe { ffi::sqlite3_bind_null(stmt(ptr), index) }
    } else {
        let mut bytes = vec![0i8; length.max(0) as usize];
        if env
            .get_byte_array_region(&value, offset, &mut bytes)
            .is_err()
        {
            return;
        }
        // SAFETY: live statement; SQLITE_TRANSIENT copies the bytes.
        unsafe {
            ffi::sqlite3_bind_blob(
                stmt(ptr),
                index,
                bytes.as_ptr().cast(),
                length,
                ffi::SQLITE_TRANSIENT(),
            )
        }
    };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn bind_double(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    index: jint,
    v: jdouble,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_double(stmt(ptr), index, v) };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn bind_int(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    index: jint,
    v: jint,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_int(stmt(ptr), index, v) };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn bind_long(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    index: jint,
    v: jlong,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_int64(stmt(ptr), index, v) };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn bind_null(mut env: JNIEnv, _: JClass, ptr: jlong, index: jint) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_null(stmt(ptr), index) };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn bind_text(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    index: jint,
    v: JString,
) {
    let rc = if v.is_null() {
        // SAFETY: live statement.
        unsafe { ffi::sqlite3_bind_null(stmt(ptr), index) }
    } else {
        with_utf16(&mut env, &v, |chars| {
            // SAFETY: live statement; SQLITE_TRANSIENT copies the text.
            unsafe {
                sqlite3_bind_text16(
                    stmt(ptr),
                    index,
                    chars.as_ptr().cast(),
                    (chars.len() * 2) as c_int,
                    ffi::SQLITE_TRANSIENT(),
                )
            }
        })
    };
    check_bind(&mut env, ptr, index, rc);
}

pub(super) extern "system" fn column_type(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jint {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return 0;
    }
    // SAFETY: live statement on a row; `col` is in range.
    unsafe { ffi::sqlite3_column_type(stmt(ptr), col) }
}

pub(super) extern "system" fn column_name(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jstring {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return ptr::null_mut();
    }
    // SAFETY: as above; the name is NUL-terminated UTF-16.
    unsafe {
        let name = sqlite3_column_name16(stmt(ptr), col).cast::<u16>();
        if name.is_null() {
            throw_db(&mut env, db(ptr), Some("error fetching columnName()"));
            return ptr::null_mut();
        }
        let mut len = 0;
        while *name.add(len) != 0 {
            len += 1;
        }
        new_string_utf16(&mut env, name, len)
    }
}

pub(super) extern "system" fn column_bytes(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jint {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return 0;
    }
    // SAFETY: as above.
    let n = unsafe { sqlite3_column_bytes16(stmt(ptr), col) };
    throw_if_error(&mut env, ptr);
    n
}

/// The column's blob bytes, or `Err(())` after throwing; `Ok(None)` for no
/// blob pointer (NULL or empty).
fn blob<'a>(env: &mut JNIEnv, ptr: jlong, col: jint) -> Result<Option<&'a [u8]>, ()> {
    if throw_if_invalid_column(env, ptr, col) {
        return Err(());
    }
    // SAFETY: as above; the blob is read before its length.
    let p = unsafe { ffi::sqlite3_column_blob(stmt(ptr), col) }.cast::<u8>();
    if p.is_null() {
        return if throw_if_error(env, ptr) {
            Err(())
        } else {
            Ok(None)
        };
    }
    // SAFETY: as above.
    let n = unsafe { ffi::sqlite3_column_bytes(stmt(ptr), col) } as usize;
    if throw_if_error(env, ptr) {
        return Err(());
    }
    // SAFETY: SQLite keeps `n` bytes at `p` until the next step/reset.
    Ok(Some(unsafe { std::slice::from_raw_parts(p, n) }))
}

pub(super) extern "system" fn column_blob(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jbyteArray {
    match blob(&mut env, ptr, col) {
        Err(()) => ptr::null_mut(),
        // SAFETY: live statement on a row.
        Ok(None) if unsafe { ffi::sqlite3_column_type(stmt(ptr), col) } == ffi::SQLITE_NULL => {
            ptr::null_mut()
        }
        Ok(None) => env
            .new_byte_array(0)
            .map_or(ptr::null_mut(), |a| a.into_raw()),
        Ok(Some(bytes)) => env
            .byte_array_from_slice(bytes)
            .map_or(ptr::null_mut(), |a| a.into_raw()),
    }
}

#[allow(clippy::too_many_arguments)]
pub(super) extern "system" fn column_buffer(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
    buffer: JByteArray,
    offset: jint,
    length: jint,
    src_offset: jint,
) -> jint {
    let Ok(Some(bytes)) = blob(&mut env, ptr, col) else {
        return 0;
    };
    let size = bytes.len() as jint;
    if size == 0 || size <= src_offset {
        return 0;
    }
    let want = (size - src_offset).min(length);
    let src = &bytes[src_offset as usize..(src_offset + want) as usize];
    // SAFETY: u8 and i8 have the same layout.
    let src: &[i8] = unsafe { std::slice::from_raw_parts(src.as_ptr().cast(), src.len()) };
    if env.set_byte_array_region(&buffer, offset, src).is_err() {
        return 0;
    }
    want
}

pub(super) extern "system" fn column_double(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jdouble {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return 0.0;
    }
    // SAFETY: live statement on a row; `col` is in range.
    unsafe { ffi::sqlite3_column_double(stmt(ptr), col) }
}

pub(super) extern "system" fn column_int(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jint {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return 0;
    }
    // SAFETY: as above.
    unsafe { ffi::sqlite3_column_int(stmt(ptr), col) }
}

pub(super) extern "system" fn column_long(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jlong {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return 0;
    }
    // SAFETY: as above.
    unsafe { ffi::sqlite3_column_int64(stmt(ptr), col) }
}

pub(super) extern "system" fn column_text(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    col: jint,
) -> jstring {
    if throw_if_invalid_column(&mut env, ptr, col) {
        return ptr::null_mut();
    }
    // SAFETY: as above; the text is read before its length.
    unsafe {
        let text = sqlite3_column_text16(stmt(ptr), col).cast::<u16>();
        if text.is_null() {
            throw_if_error(&mut env, ptr);
            return ptr::null_mut();
        }
        let units = sqlite3_column_bytes16(stmt(ptr), col) as usize / 2;
        if throw_if_error(&mut env, ptr) {
            return ptr::null_mut();
        }
        new_string_utf16(&mut env, text, units)
    }
}
