//! SQL functions and collations a connection gets beyond stock SQLite:
//! the `LOCALIZED`, `PHONEBOOK` and `UNICODE` collations of AOSP
//! `external/sqlite/android/sqlite3_android.cpp`, the `REGEXP` operator of
//! SQLite's ICU extension (`ext/icu/icu.c`, which AOSP builds in with
//! `SQLITE_ENABLE_ICU`), and app-defined scalar and aggregate functions
//! (`SQLiteDatabase.setCustom*Function`,
//! `core/jni/android_database_SQLiteConnection.cpp`).
//!
//! `REGEXP` uses the ICU regular expressions Skia's prebuilt `skunicode_icu`
//! links statically (see `natives/graphics/text/icu.rs`), so patterns have
//! Android's syntax, and like there the pattern must match the whole text.
//!
//! AOSP backs both collations with an ICU collator at primary strength.
//! Ours don't use ICU's collator: they compare case-insensitively by Unicode
//! lowercase mapping (accents still differ), which matches ICU for the
//! common case-only differences.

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

#[repr(C)]
struct URegularExpression {
    _private: [u8; 0],
}

#[repr(C)]
struct UText {
    _private: [u8; 0],
}

unsafe extern "C" {
    fn uregex_open(
        pattern: *const u16,
        len: i32,
        flags: u32,
        parse_error: *mut c_void,
        status: *mut i32,
    ) -> *mut URegularExpression;
    fn uregex_close(regex: *mut URegularExpression);
    fn uregex_setText(regex: *mut URegularExpression, text: *const u16, len: i32, status: *mut i32);
    fn uregex_setUText(regex: *mut URegularExpression, text: *mut UText, status: *mut i32);
    fn uregex_matches(regex: *mut URegularExpression, start: i32, status: *mut i32) -> i8;
    fn utext_openUTF8(ut: *mut UText, s: *const c_char, len: i64, status: *mut i32) -> *mut UText;
    fn utext_close(ut: *mut UText) -> *mut UText;
    fn u_errorName(code: i32) -> *const c_char;
}

/// Registers `regexp(pattern, text)`, which SQLite calls for `text REGEXP pattern`.
pub(super) fn register_regexp(db: *mut ffi::sqlite3) -> c_int {
    // SAFETY: `db` is open; the function has no user data.
    unsafe {
        ffi::sqlite3_create_function_v2(
            db,
            c"regexp".as_ptr(),
            2,
            ffi::SQLITE_UTF8 | ffi::SQLITE_DETERMINISTIC | ffi::SQLITE_INNOCUOUS,
            std::ptr::null_mut(),
            Some(regexp),
            None,
            None,
            None,
        )
    }
}

/// An ICU status as a `Result`: codes above zero are errors (`U_FAILURE`).
fn icu(call: &'static str, status: i32) -> Result<(), String> {
    if status <= 0 {
        return Ok(());
    }
    // SAFETY: `u_errorName` returns a static NUL-terminated name for any code.
    let name = unsafe { CStr::from_ptr(u_errorName(status)) }.to_string_lossy();
    Err(format!("ICU error: {call}(): {name}"))
}

/// Compiles `pattern`; ICU copies it. NUL-terminated as in SQLite's extension: ICU refuses
/// an explicit length of zero, but takes the empty pattern this way.
fn compile(pattern: &[u8]) -> Result<*mut URegularExpression, String> {
    let pattern: Vec<u16> = String::from_utf8_lossy(pattern)
        .encode_utf16()
        .chain([0])
        .collect();
    let mut status = 0;
    // SAFETY: `pattern` ends in a NUL; no parse error details are asked for.
    let regex = unsafe { uregex_open(pattern.as_ptr(), -1, 0, std::ptr::null_mut(), &mut status) };
    icu("uregex_open", status)?;
    Ok(regex)
}

/// Whether `regex` matches all of `text`, as SQLite's ICU extension asks (`uregex_matches`).
///
/// # Safety
/// `regex` must be open and used by this thread only.
unsafe fn matches(regex: *mut URegularExpression, text: &[u8]) -> Result<bool, String> {
    let mut status = 0;
    // SAFETY: `regex` is open (caller). The UText and the expression borrow `text` only
    // until the expression is pointed at the empty string and the UText closed, below.
    unsafe {
        let ut = utext_openUTF8(
            std::ptr::null_mut(),
            text.as_ptr().cast::<c_char>(),
            text.len() as i64,
            &mut status,
        );
        icu("utext_openUTF8", status)?;
        uregex_setUText(regex, ut, &mut status);
        let matched = status <= 0 && uregex_matches(regex, 0, &mut status) != 0;
        let mut ignored = 0;
        uregex_setText(regex, [0u16].as_ptr(), 0, &mut ignored);
        utext_close(ut);
        icu("uregex_matches", status)?;
        Ok(matched)
    }
}

unsafe extern "C" fn drop_regex(regex: *mut c_void) {
    // SAFETY: `regex` came from `uregex_open` in `compile`.
    unsafe { uregex_close(regex.cast::<URegularExpression>()) };
}

/// `regexp(pattern, text)`: 1 if `pattern` matches all of `text`, NULL if either is NULL.
/// The compiled pattern stays with the statement (auxiliary data of argument 0) while the
/// pattern is constant, so a query compiles it once, not once per row.
unsafe extern "C" fn regexp(
    ctx: *mut ffi::sqlite3_context,
    _argc: c_int,
    argv: *mut *mut ffi::sqlite3_value,
) {
    // SAFETY: SQLite passes two arguments and runs a statement on one thread at a time.
    let r = unsafe {
        let Some(text) = value_text(*argv.add(1)) else {
            return;
        };
        let cached = ffi::sqlite3_get_auxdata(ctx, 0).cast::<URegularExpression>();
        if !cached.is_null() {
            matches(cached, text)
        } else {
            let Some(pattern) = value_text(*argv) else {
                return;
            };
            compile(pattern).and_then(|regex| {
                let r = matches(regex, text);
                // SQLite owns the expression from here; it frees it at once when the
                // pattern isn't constant.
                ffi::sqlite3_set_auxdata(ctx, 0, regex.cast::<c_void>(), Some(drop_regex));
                r
            })
        }
    };
    // SAFETY: `ctx` is live; SQLite copies the message.
    unsafe {
        match r {
            Ok(matched) => ffi::sqlite3_result_int(ctx, matched as c_int),
            Err(msg) => {
                ffi::sqlite3_result_error(ctx, msg.as_ptr().cast::<c_char>(), msg.len() as c_int)
            }
        }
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

    fn regexp_matches(pattern: &str, text: &str) -> Result<bool, String> {
        let regex = compile(pattern.as_bytes())?;
        // SAFETY: just opened, used here only, closed below.
        unsafe {
            let r = matches(regex, text.as_bytes());
            uregex_close(regex);
            r
        }
    }

    #[test]
    fn regexp_matches_the_whole_text_with_icu_syntax() {
        assert_eq!(
            regexp_matches(r".*/\.pending-[^/]+$", "/a/.pending-1-x"),
            Ok(true)
        );
        assert_eq!(
            regexp_matches(r"/\.pending-[^/]+$", "/a/.pending-1-x"),
            Ok(false)
        );
        assert_eq!(regexp_matches(r"(?i)straße\p{Nd}+", "STRAßE٣4"), Ok(true));
        assert_eq!(regexp_matches("", ""), Ok(true));
        assert_eq!(
            regexp_matches("a(", "a"),
            Err("ICU error: uregex_open(): U_REGEX_MISMATCHED_PAREN".into())
        );
    }
}
