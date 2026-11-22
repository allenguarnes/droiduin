//! SQL functions and collations a connection gets beyond stock SQLite:
//! the `LOCALIZED` and `UNICODE` collations of AOSP
//! `external/sqlite/android/sqlite3_android.cpp`, and app-defined scalar and
//! aggregate functions (`SQLiteDatabase.setCustom*Function`,
//! `core/jni/android_database_SQLiteConnection.cpp`).
//!
//! AOSP backs both collations with an ICU collator at primary strength. We
//! have no ICU, so they compare case-insensitively by Unicode lowercase
//! mapping (accents still differ), which matches ICU for the common
//! case-only differences.

use std::cmp::Ordering;
use std::ffi::{CStr, c_char, c_int, c_void};
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JObject, JString, JValue};
use jni::{JNIEnv, JavaVM};
use libsqlite3_sys as ffi;

static VM: OnceLock<JavaVM> = OnceLock::new();

/// Keeps the VM for callbacks, which run on the stepping thread.
pub(super) fn init(env: &JNIEnv) -> jni::errors::Result<()> {
    if VM.get().is_none() {
        let _ = VM.set(env.get_java_vm()?);
    }
    Ok(())
}

/// Case-insensitive collation over UTF-8 text.
fn compare(a: &[u8], b: &[u8]) -> Ordering {
    let a = String::from_utf8_lossy(a);
    let b = String::from_utf8_lossy(b);
    a.chars()
        .flat_map(char::to_lowercase)
        .cmp(b.chars().flat_map(char::to_lowercase))
}

unsafe extern "C" fn collate(
    _: *mut c_void,
    na: c_int,
    a: *const c_void,
    nb: c_int,
    b: *const c_void,
) -> c_int {
    // SAFETY: SQLite passes `na`/`nb` readable bytes.
    let (a, b) = unsafe {
        (
            std::slice::from_raw_parts(a.cast::<u8>(), na as usize),
            std::slice::from_raw_parts(b.cast::<u8>(), nb as usize),
        )
    };
    compare(a, b) as c_int
}

/// Registers collation `name` (a NUL-terminated literal).
pub(super) fn register_collation(db: *mut ffi::sqlite3, name: &CStr) -> c_int {
    // SAFETY: `db` is open; the callback has no user data to free.
    unsafe {
        ffi::sqlite3_create_collation_v2(
            db,
            name.as_ptr(),
            ffi::SQLITE_UTF8,
            std::ptr::null_mut(),
            Some(collate),
            None,
        )
    }
}

/// `UnaryOperator<String>` (`scalar`) or `BinaryOperator<String>` called with
/// the function's single argument as text.
pub(super) fn register_custom(
    env: &mut JNIEnv,
    db: *mut ffi::sqlite3,
    name: &JString,
    function: &JObject,
    aggregate: bool,
) -> Result<(), c_int> {
    let name: String = env.get_string(name).map_err(|_| ffi::SQLITE_MISUSE)?.into();
    let name = std::ffi::CString::new(name).map_err(|_| ffi::SQLITE_MISUSE)?;
    let global = env
        .new_global_ref(function)
        .map_err(|_| ffi::SQLITE_NOMEM)?;
    let data = Box::into_raw(Box::new(global)).cast::<c_void>();
    // SAFETY: `data` is a boxed GlobalRef that `drop_function` frees; SQLite
    // calls it also when registration fails.
    let rc = unsafe {
        if aggregate {
            ffi::sqlite3_create_function_v2(
                db,
                name.as_ptr(),
                1,
                ffi::SQLITE_UTF8,
                data,
                None,
                Some(aggregate_step),
                Some(aggregate_final),
                Some(drop_function),
            )
        } else {
            ffi::sqlite3_create_function_v2(
                db,
                name.as_ptr(),
                1,
                ffi::SQLITE_UTF8,
                data,
                Some(scalar),
                None,
                None,
                Some(drop_function),
            )
        }
    };
    if rc == ffi::SQLITE_OK {
        Ok(())
    } else {
        Err(rc)
    }
}

unsafe extern "C" fn drop_function(data: *mut c_void) {
    // SAFETY: `data` came from `Box::into_raw` in `register_custom`.
    drop(unsafe { Box::from_raw(data.cast::<GlobalRef>()) });
}

/// Calls `function.apply(args)` and returns its result as UTF-8, `None` for a
/// null result, or `Err` if it threw (the exception is described and cleared,
/// as AOSP does).
fn apply(function: &GlobalRef, args: &[Option<&[u8]>]) -> Result<Option<Vec<u8>>, ()> {
    let vm = VM.get().ok_or(())?;
    let mut env = vm.get_env().map_err(|_| ())?;
    env.with_local_frame(
        8,
        |env| -> jni::errors::Result<Result<Option<Vec<u8>>, ()>> {
            let mut jargs = Vec::with_capacity(args.len());
            for a in args {
                jargs.push(match a {
                    Some(bytes) => env.new_string(String::from_utf8_lossy(bytes))?.into(),
                    None => JObject::null(),
                });
            }
            let (name, sig) = if jargs.len() == 1 {
                ("apply", "(Ljava/lang/Object;)Ljava/lang/Object;")
            } else {
                (
                    "apply",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                )
            };
            let values: Vec<JValue> = jargs.iter().map(JValue::Object).collect();
            let res = env.call_method(function, name, sig, &values);
            if env.exception_check()? {
                env.exception_describe()?;
                env.exception_clear()?;
                return Ok(Err(()));
            }
            let res = JString::from(res?.l()?);
            if res.is_null() {
                return Ok(Ok(None));
            }
            let s: String = env.get_string(&res)?.into();
            Ok(Ok(Some(s.into_bytes())))
        },
    )
    .unwrap_or(Err(()))
}

/// The text of `v`, or `None` for SQL NULL.
///
/// # Safety
/// `v` must be a valid protected value for the duration of the borrow.
unsafe fn value_text<'a>(v: *mut ffi::sqlite3_value) -> Option<&'a [u8]> {
    // SAFETY: guaranteed by the caller; text is read before its length.
    unsafe {
        let p = ffi::sqlite3_value_text(v);
        if p.is_null() {
            return None;
        }
        Some(std::slice::from_raw_parts(
            p,
            ffi::sqlite3_value_bytes(v) as usize,
        ))
    }
}

/// # Safety
/// `ctx` must be a live function context.
unsafe fn result(ctx: *mut ffi::sqlite3_context, r: Result<Option<Vec<u8>>, ()>, err: &CStr) {
    // SAFETY: `ctx` is live (caller); SQLITE_TRANSIENT makes SQLite copy.
    unsafe {
        match r {
            Ok(Some(text)) => ffi::sqlite3_result_text(
                ctx,
                text.as_ptr().cast::<c_char>(),
                text.len() as c_int,
                ffi::SQLITE_TRANSIENT(),
            ),
            Ok(None) => ffi::sqlite3_result_null(ctx),
            Err(()) => ffi::sqlite3_result_error(ctx, err.as_ptr(), -1),
        }
    }
}

unsafe extern "C" fn scalar(
    ctx: *mut ffi::sqlite3_context,
    _argc: c_int,
    argv: *mut *mut ffi::sqlite3_value,
) {
    // SAFETY: SQLite passes one argument and the user data set at creation.
    unsafe {
        let function = &*ffi::sqlite3_user_data(ctx).cast::<GlobalRef>();
        let r = apply(function, &[value_text(*argv)]);
        result(ctx, r, c"Exception thrown by custom scalar function");
    }
}

/// Aggregate state: the reduced value so far. `None` (SQL NULL) makes the
/// next argument the start value, as in AOSP.
type Acc = Option<Vec<u8>>;

unsafe extern "C" fn aggregate_step(
    ctx: *mut ffi::sqlite3_context,
    _argc: c_int,
    argv: *mut *mut ffi::sqlite3_value,
) {
    // SAFETY: SQLite passes one argument; the aggregate context holds a
    // pointer slot (zeroed on first use) owning a boxed `Acc`.
    unsafe {
        let slot =
            ffi::sqlite3_aggregate_context(ctx, size_of::<*mut Acc>() as c_int).cast::<*mut Acc>();
        if slot.is_null() {
            return;
        }
        if (*slot).is_null() {
            *slot = Box::into_raw(Box::new(None));
        }
        let acc = &mut **slot;
        let arg = value_text(*argv);
        if acc.is_none() {
            *acc = arg.map(<[u8]>::to_vec);
            return;
        }
        let function = &*ffi::sqlite3_user_data(ctx).cast::<GlobalRef>();
        match apply(function, &[acc.as_deref(), arg]) {
            Ok(v) => *acc = v,
            Err(()) => ffi::sqlite3_result_error(
                ctx,
                c"Exception thrown by custom aggregate function".as_ptr(),
                -1,
            ),
        }
    }
}

unsafe extern "C" fn aggregate_final(ctx: *mut ffi::sqlite3_context) {
    // SAFETY: size 0 returns the existing context or null for empty sets.
    unsafe {
        let slot = ffi::sqlite3_aggregate_context(ctx, 0).cast::<*mut Acc>();
        if slot.is_null() || (*slot).is_null() {
            ffi::sqlite3_result_null(ctx);
            return;
        }
        let acc = Box::from_raw(*slot);
        *slot = std::ptr::null_mut();
        result(ctx, Ok(*acc), c"");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn collation_ignores_case_only() {
        assert_eq!(compare(b"apple", b"Apple"), Ordering::Equal);
        assert_eq!(compare(b"apple", b"Banana"), Ordering::Less);
        assert_eq!(
            compare("Ärger".as_bytes(), "ärger".as_bytes()),
            Ordering::Equal
        );
        assert_eq!(compare(b"b", b"A"), Ordering::Greater);
    }
}
