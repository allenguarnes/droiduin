//! SQLite result codes to the framework's exceptions, as in AOSP
//! `core/jni/android_database_SQLiteCommon.cpp` (`throw_sqlite3_exception`):
//! the primary code picks the class; the message is SQLite's text, the
//! extended code with its name, and an optional detail.

use std::ffi::CStr;

use jni::JNIEnv;
use libsqlite3_sys as ffi;

/// The exception class AOSP throws for a (possibly extended) result code.
pub(super) fn exception_class(code: i32) -> &'static str {
    match code & 0xff {
        ffi::SQLITE_IOERR => "android/database/sqlite/SQLiteDiskIOException",
        ffi::SQLITE_CORRUPT | ffi::SQLITE_NOTADB => {
            "android/database/sqlite/SQLiteDatabaseCorruptException"
        }
        ffi::SQLITE_CONSTRAINT => "android/database/sqlite/SQLiteConstraintException",
        ffi::SQLITE_ABORT => "android/database/sqlite/SQLiteAbortException",
        ffi::SQLITE_DONE => "android/database/sqlite/SQLiteDoneException",
        ffi::SQLITE_FULL => "android/database/sqlite/SQLiteFullException",
        ffi::SQLITE_MISUSE => "android/database/sqlite/SQLiteMisuseException",
        ffi::SQLITE_PERM => "android/database/sqlite/SQLiteAccessPermException",
        ffi::SQLITE_BUSY => "android/database/sqlite/SQLiteDatabaseLockedException",
        ffi::SQLITE_LOCKED => "android/database/sqlite/SQLiteTableLockedException",
        ffi::SQLITE_READONLY => "android/database/sqlite/SQLiteReadOnlyDatabaseException",
        ffi::SQLITE_CANTOPEN => "android/database/sqlite/SQLiteCantOpenDatabaseException",
        ffi::SQLITE_TOOBIG => "android/database/sqlite/SQLiteBlobTooBigException",
        ffi::SQLITE_RANGE => "android/database/sqlite/SQLiteBindOrColumnIndexOutOfRangeException",
        ffi::SQLITE_NOMEM => "android/database/sqlite/SQLiteOutOfMemoryException",
        ffi::SQLITE_MISMATCH => "android/database/sqlite/SQLiteDatatypeMismatchException",
        ffi::SQLITE_INTERRUPT => "android/os/OperationCanceledException",
        _ => "android/database/sqlite/SQLiteException",
    }
}

/// `"<sqlite message> (code <n> <NAME>)[: <detail>]"`, or just the detail for
/// `SQLITE_DONE` and when SQLite has no message.
pub(super) fn message(code: i32, sqlite_msg: Option<&str>, detail: Option<&str>) -> String {
    let Some(sqlite_msg) = sqlite_msg.filter(|_| code & 0xff != ffi::SQLITE_DONE) else {
        return detail.unwrap_or_default().to_owned();
    };
    let mut m = format!("{sqlite_msg} (code {code}");
    // Codes AOSP has no name for print only the number.
    if let Some(n) = code_name(code) {
        m.push(' ');
        m.push_str(n);
    }
    m.push(')');
    if let Some(d) = detail {
        m.push_str(": ");
        m.push_str(d);
    }
    m
}

/// The `SQLITE_*` name AOSP appends for the result codes it knows.
fn code_name(code: i32) -> Option<&'static str> {
    Some(match code {
        4 => "SQLITE_ABORT",
        23 => "SQLITE_AUTH",
        5 => "SQLITE_BUSY",
        14 => "SQLITE_CANTOPEN",
        19 => "SQLITE_CONSTRAINT",
        11 => "SQLITE_CORRUPT",
        101 => "SQLITE_DONE",
        16 => "SQLITE_EMPTY",
        1 => "SQLITE_ERROR",
        24 => "SQLITE_FORMAT",
        13 => "SQLITE_FULL",
        2 => "SQLITE_INTERNAL",
        9 => "SQLITE_INTERRUPT",
        10 => "SQLITE_IOERR",
        6 => "SQLITE_LOCKED",
        20 => "SQLITE_MISMATCH",
        21 => "SQLITE_MISUSE",
        22 => "SQLITE_NOLFS",
        7 => "SQLITE_NOMEM",
        26 => "SQLITE_NOTADB",
        12 => "SQLITE_NOTFOUND",
        27 => "SQLITE_NOTICE",
        0 => "SQLITE_OK",
        3 => "SQLITE_PERM",
        15 => "SQLITE_PROTOCOL",
        25 => "SQLITE_RANGE",
        8 => "SQLITE_READONLY",
        100 => "SQLITE_ROW",
        17 => "SQLITE_SCHEMA",
        18 => "SQLITE_TOOBIG",
        28 => "SQLITE_WARNING",
        516 => "SQLITE_ABORT_ROLLBACK",
        261 => "SQLITE_BUSY_RECOVERY",
        517 => "SQLITE_BUSY_SNAPSHOT",
        1038 => "SQLITE_CANTOPEN_CONVPATH",
        782 => "SQLITE_CANTOPEN_FULLPATH",
        526 => "SQLITE_CANTOPEN_ISDIR",
        270 => "SQLITE_CANTOPEN_NOTEMPDIR",
        275 => "SQLITE_CONSTRAINT_CHECK",
        531 => "SQLITE_CONSTRAINT_COMMITHOOK",
        787 => "SQLITE_CONSTRAINT_FOREIGNKEY",
        1043 => "SQLITE_CONSTRAINT_FUNCTION",
        1299 => "SQLITE_CONSTRAINT_NOTNULL",
        1555 => "SQLITE_CONSTRAINT_PRIMARYKEY",
        2579 => "SQLITE_CONSTRAINT_ROWID",
        1811 => "SQLITE_CONSTRAINT_TRIGGER",
        2067 => "SQLITE_CONSTRAINT_UNIQUE",
        2323 => "SQLITE_CONSTRAINT_VTAB",
        267 => "SQLITE_CORRUPT_VTAB",
        3338 => "SQLITE_IOERR_ACCESS",
        2826 => "SQLITE_IOERR_BLOCKED",
        3594 => "SQLITE_IOERR_CHECKRESERVEDLOCK",
        4106 => "SQLITE_IOERR_CLOSE",
        6666 => "SQLITE_IOERR_CONVPATH",
        2570 => "SQLITE_IOERR_DELETE",
        5898 => "SQLITE_IOERR_DELETE_NOENT",
        4362 => "SQLITE_IOERR_DIR_CLOSE",
        1290 => "SQLITE_IOERR_DIR_FSYNC",
        1802 => "SQLITE_IOERR_FSTAT",
        1034 => "SQLITE_IOERR_FSYNC",
        6410 => "SQLITE_IOERR_GETTEMPPATH",
        3850 => "SQLITE_IOERR_LOCK",
        6154 => "SQLITE_IOERR_MMAP",
        3082 => "SQLITE_IOERR_NOMEM",
        2314 => "SQLITE_IOERR_RDLOCK",
        266 => "SQLITE_IOERR_READ",
        5642 => "SQLITE_IOERR_SEEK",
        5130 => "SQLITE_IOERR_SHMLOCK",
        5386 => "SQLITE_IOERR_SHMMAP",
        4618 => "SQLITE_IOERR_SHMOPEN",
        4874 => "SQLITE_IOERR_SHMSIZE",
        522 => "SQLITE_IOERR_SHORT_READ",
        1546 => "SQLITE_IOERR_TRUNCATE",
        2058 => "SQLITE_IOERR_UNLOCK",
        778 => "SQLITE_IOERR_WRITE",
        262 => "SQLITE_LOCKED_SHAREDCACHE",
        539 => "SQLITE_NOTICE_RECOVER_ROLLBACK",
        283 => "SQLITE_NOTICE_RECOVER_WAL",
        256 => "SQLITE_OK_LOAD_PERMANENTLY",
        520 => "SQLITE_READONLY_CANTLOCK",
        1032 => "SQLITE_READONLY_DBMOVED",
        264 => "SQLITE_READONLY_RECOVERY",
        776 => "SQLITE_READONLY_ROLLBACK",
        284 => "SQLITE_WARNING_AUTOINDEX",
        _ => return None,
    })
}

/// Throws for the connection's last error (extended code and message), with
/// an optional detail appended.
pub(super) fn throw_db(env: &mut JNIEnv, db: *mut ffi::sqlite3, detail: Option<&str>) {
    // SAFETY: `db` is an open connection; the message is copied before any
    // other SQLite call can change it.
    let (code, msg) = unsafe {
        let code = ffi::sqlite3_extended_errcode(db);
        let msg = CStr::from_ptr(ffi::sqlite3_errmsg(db)).to_string_lossy();
        (code, msg.into_owned())
    };
    throw_code(env, code, Some(&msg), detail);
}

/// Throws a plain `SQLiteException` (AOSP passes `SQLITE_OK` for these).
pub(super) fn throw_plain(env: &mut JNIEnv, detail: &str) {
    throw_code(env, ffi::SQLITE_OK, Some("unknown error"), Some(detail));
}

/// Throws for `code` with SQLite's message `sqlite_msg` and a detail.
pub(super) fn throw_code(
    env: &mut JNIEnv,
    code: i32,
    sqlite_msg: Option<&str>,
    detail: Option<&str>,
) {
    let _ = env.throw_new(exception_class(code), message(code, sqlite_msg, detail));
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classes_follow_the_primary_code() {
        assert_eq!(
            exception_class(ffi::SQLITE_CONSTRAINT_UNIQUE),
            "android/database/sqlite/SQLiteConstraintException"
        );
        assert_eq!(
            exception_class(ffi::SQLITE_INTERRUPT),
            "android/os/OperationCanceledException"
        );
        assert_eq!(
            exception_class(ffi::SQLITE_ERROR),
            "android/database/sqlite/SQLiteException"
        );
    }

    #[test]
    fn messages_match_aosp() {
        assert_eq!(
            message(2067, Some("UNIQUE constraint failed: t.a"), None),
            "UNIQUE constraint failed: t.a (code 2067 SQLITE_CONSTRAINT_UNIQUE)"
        );
        assert_eq!(
            message(
                1,
                Some("no such table: x"),
                Some(", while compiling: SELECT * FROM x")
            ),
            "no such table: x (code 1 SQLITE_ERROR): , while compiling: SELECT * FROM x"
        );
        assert_eq!(message(101, Some("ignored"), Some("d")), "d");
        assert_eq!(message(9999, Some("m"), None), "m (code 9999)");
    }
}
