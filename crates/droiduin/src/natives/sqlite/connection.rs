//! `android.database.sqlite.SQLiteConnection` natives: AOSP
//! `core/jni/android_database_SQLiteConnection.cpp` over the bundled SQLite.
//!
//! Handles are raw pointers, as in AOSP: a connection is a
//! `Box<Connection>` and a statement is its `sqlite3_stmt*`. The Java
//! connection pool guarantees that one thread at a time uses a connection,
//! so SQLite runs in multi-thread mode (no per-connection mutex); only
//! `nativeCancel` comes from another thread, and it just sets a flag the
//! progress handler polls.

use std::ffi::{CString, c_int, c_void};
use std::ptr;
use std::sync::atomic::{AtomicBool, AtomicPtr, Ordering};

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jdouble, jint, jlong, jstring};
use libsqlite3_sys as ffi;

use super::error::{throw_code, throw_db, throw_plain};
use super::text::{
    new_string_utf16, sqlite3_bind_text16, sqlite3_column_bytes16, sqlite3_column_name16,
    sqlite3_column_text16, sqlite3_prepare16_v2, with_utf16,
};
use super::window::{self, FillError, Rows};
use super::{functions, phone_numbers};

/// How long a statement waits on another connection's lock before
/// `SQLITE_BUSY` (AOSP's `BUSY_TIMEOUT_MS`).
const BUSY_TIMEOUT_MS: c_int = 2500;

/// `SQLiteDatabase` open flags the native side reads.
const OPEN_READONLY: jint = 0x0000_0001;
const NO_DOUBLE_QUOTED_STRS: jint = 0x0000_0020;
const CREATE_IF_NECESSARY: jint = 0x1000_0000;

pub(super) struct Connection {
    db: *mut ffi::sqlite3,
    /// Lazily prepared `tables_used` query of `nativeUpdatesTempOnly`.
    table_query: AtomicPtr<ffi::sqlite3_stmt>,
    canceled: AtomicBool,
}

/// # Safety
/// `ptr` must be a live handle from `nativeOpen`.
unsafe fn conn<'a>(ptr: jlong) -> &'a Connection {
    // SAFETY: guaranteed by the caller.
    unsafe { &*(ptr as *const Connection) }
}

fn stmt(ptr: jlong) -> *mut ffi::sqlite3_stmt {
    ptr as *mut ffi::sqlite3_stmt
}

pub(super) extern "system" fn open(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    open_flags: jint,
    _label: JString,
    _enable_trace: jboolean,
    _enable_profile: jboolean,
    lookaside_size: jint,
    lookaside_count: jint,
) -> jlong {
    let flags = if open_flags & CREATE_IF_NECESSARY != 0 {
        ffi::SQLITE_OPEN_READWRITE | ffi::SQLITE_OPEN_CREATE
    } else if open_flags & OPEN_READONLY != 0 {
        ffi::SQLITE_OPEN_READONLY
    } else {
        ffi::SQLITE_OPEN_READWRITE
    };
    let Ok(path) = env.get_string(&path).map(String::from) else {
        return 0;
    };
    let Ok(path) = CString::new(path) else {
        throw_plain(&mut env, "database path contains NUL");
        return 0;
    };
    let mut db = ptr::null_mut();
    // SAFETY: plain SQLite calls on the handle we just opened; it is closed
    // on every failure path.
    unsafe {
        let rc = ffi::sqlite3_open_v2(path.as_ptr(), &mut db, flags, ptr::null());
        if rc != ffi::SQLITE_OK {
            let errno = std::io::Error::last_os_error();
            let detail = match errno.raw_os_error() {
                Some(e) if e != 0 => errno.to_string(),
                _ => "could not open database".to_owned(),
            };
            fail_open(&mut env, db, &detail);
            return 0;
        }
        if lookaside_size >= 0 && lookaside_count >= 0 {
            let rc = ffi::sqlite3_db_config(
                db,
                ffi::SQLITE_DBCONFIG_LOOKASIDE,
                ptr::null_mut::<c_void>(),
                lookaside_size as c_int,
                lookaside_count as c_int,
            );
            if rc != ffi::SQLITE_OK {
                fail_open(&mut env, db, "Cannot set lookaside");
                return 0;
            }
        }
        if open_flags & NO_DOUBLE_QUOTED_STRS != 0 {
            for op in [ffi::SQLITE_DBCONFIG_DQS_DDL, ffi::SQLITE_DBCONFIG_DQS_DML] {
                ffi::sqlite3_db_config(db, op, 0 as c_int, ptr::null_mut::<c_int>());
            }
        }
        if flags & ffi::SQLITE_OPEN_READWRITE != 0 && ffi::sqlite3_db_readonly(db, ptr::null()) != 0
        {
            fail_open(
                &mut env,
                db,
                "Could not open the database in read/write mode.",
            );
            return 0;
        }
        if ffi::sqlite3_busy_timeout(db, BUSY_TIMEOUT_MS) != ffi::SQLITE_OK {
            fail_open(&mut env, db, "Could not set busy timeout");
            return 0;
        }
        if functions::register_collation(db, c"UNICODE") != ffi::SQLITE_OK
            || functions::register_regexp(db) != ffi::SQLITE_OK
            || phone_numbers::register(db) != ffi::SQLITE_OK
        {
            fail_open(&mut env, db, "Could not register Android SQL functions.");
            return 0;
        }
    }
    Box::into_raw(Box::new(Connection {
        db,
        table_query: AtomicPtr::new(ptr::null_mut()),
        canceled: AtomicBool::new(false),
    })) as jlong
}

/// Throws for a failed open and closes the handle.
///
/// # Safety
/// `db` is null or a handle from `sqlite3_open_v2` that is not used after.
unsafe fn fail_open(env: &mut JNIEnv, db: *mut ffi::sqlite3, detail: &str) {
    if db.is_null() {
        throw_code(env, ffi::SQLITE_NOMEM, Some("out of memory"), Some(detail));
    } else {
        throw_db(env, db, Some(detail));
    }
    // SAFETY: guaranteed by the caller; close(NULL) is a no-op.
    unsafe { ffi::sqlite3_close(db) };
}

pub(super) extern "system" fn close(mut env: JNIEnv, _: JClass, ptr: jlong) {
    if ptr == 0 {
        return;
    }
    // SAFETY: Java passes its live handle once; every statement it prepared
    // has been finalized (the Java connection finalizes them first).
    unsafe {
        let c = conn(ptr);
        let q = c.table_query.swap(ptr::null_mut(), Ordering::Relaxed);
        if !q.is_null() {
            ffi::sqlite3_finalize(q);
        }
        if ffi::sqlite3_close(c.db) != ffi::SQLITE_OK {
            throw_db(&mut env, c.db, Some("Count not close db."));
            return;
        }
        drop(Box::from_raw(ptr as *mut Connection));
    }
}

fn register_function(
    env: &mut JNIEnv,
    ptr: jlong,
    name: &JString,
    function: &JObject,
    aggregate: bool,
) {
    // SAFETY: live handle from Java.
    let c = unsafe { conn(ptr) };
    if let Err(rc) = functions::register_custom(env, c.db, name, function, aggregate)
        && !env.exception_check().unwrap_or(true)
    {
        throw_code(env, rc, Some("could not register function"), None);
    }
}

pub(super) extern "system" fn register_scalar(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    name: JString,
    function: JObject,
) {
    register_function(&mut env, ptr, &name, &function, false);
}

pub(super) extern "system" fn register_aggregate(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    name: JString,
    function: JObject,
) {
    register_function(&mut env, ptr, &name, &function, true);
}

pub(super) extern "system" fn register_localized_collators(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    _locale: JString,
) {
    // SAFETY: live handle from Java.
    let c = unsafe { conn(ptr) };
    // AOSP registers PHONEBOOK (Contacts Storage's sort keys) with the same collator.
    if functions::register_collation(c.db, c"LOCALIZED") != ffi::SQLITE_OK
        || functions::register_collation(c.db, c"PHONEBOOK") != ffi::SQLITE_OK
    {
        throw_db(&mut env, c.db, None);
    }
}

pub(super) extern "system" fn prepare(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    sql: JString,
) -> jlong {
    // SAFETY: live handle from Java.
    let c = unsafe { conn(ptr) };
    let mut out = ptr::null_mut();
    let rc = with_utf16(&mut env, &sql, |chars| {
        // SAFETY: `chars` stays valid for the call; SQLite copies the SQL.
        unsafe {
            sqlite3_prepare16_v2(
                c.db,
                chars.as_ptr().cast(),
                (chars.len() * 2) as c_int,
                &mut out,
                ptr::null_mut(),
            )
        }
    });
    if rc != ffi::SQLITE_OK {
        let query: String = env.get_string(&sql).map(Into::into).unwrap_or_default();
        throw_db(&mut env, c.db, Some(&format!(", while compiling: {query}")));
        return 0;
    }
    out as jlong
}

pub(super) extern "system" fn finalize(_: JNIEnv, _: JClass, _ptr: jlong, st: jlong) {
    // Finalize's result reports the last execution's error, already thrown.
    // SAFETY: Java finalizes each statement once.
    unsafe { ffi::sqlite3_finalize(stmt(st)) };
}

pub(super) extern "system" fn parameter_count(
    _: JNIEnv,
    _: JClass,
    _ptr: jlong,
    st: jlong,
) -> jint {
    // SAFETY: live statement.
    unsafe { ffi::sqlite3_bind_parameter_count(stmt(st)) }
}

pub(super) extern "system" fn is_read_only(
    _: JNIEnv,
    _: JClass,
    _ptr: jlong,
    st: jlong,
) -> jboolean {
    // SAFETY: live statement.
    (unsafe { ffi::sqlite3_stmt_readonly(stmt(st)) } != 0) as jboolean
}

pub(super) extern "system" fn updates_temp_only(
    _: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jboolean {
    // SAFETY: live handles; the table query is only used by the thread that
    // holds the connection.
    unsafe {
        let c = conn(ptr);
        let mut q = c.table_query.load(Ordering::Relaxed);
        if q.is_null() {
            let sql = c"SELECT NULL FROM tables_used(?) WHERE schema != 'temp' AND wr != 0";
            if ffi::sqlite3_prepare_v2(c.db, sql.as_ptr(), -1, &mut q, ptr::null_mut())
                != ffi::SQLITE_OK
            {
                return 0;
            }
            c.table_query.store(q, Ordering::Relaxed);
        }
        ffi::sqlite3_bind_text(q, 1, ffi::sqlite3_sql(stmt(st)), -1, ffi::SQLITE_STATIC());
        let rc = ffi::sqlite3_step(q);
        ffi::sqlite3_reset(q);
        ffi::sqlite3_clear_bindings(q);
        (rc == ffi::SQLITE_DONE) as jboolean
    }
}

pub(super) extern "system" fn column_count(_: JNIEnv, _: JClass, _ptr: jlong, st: jlong) -> jint {
    // SAFETY: live statement.
    unsafe { ffi::sqlite3_column_count(stmt(st)) }
}

pub(super) extern "system" fn column_name(
    mut env: JNIEnv,
    _: JClass,
    _ptr: jlong,
    st: jlong,
    index: jint,
) -> jstring {
    // SAFETY: live statement; the name is NUL-terminated UTF-16.
    unsafe {
        let name = sqlite3_column_name16(stmt(st), index).cast::<u16>();
        if name.is_null() {
            return ptr::null_mut();
        }
        let mut len = 0;
        while *name.add(len) != 0 {
            len += 1;
        }
        new_string_utf16(&mut env, name, len)
    }
}

/// Throws for a failed bind.
fn check_bind(env: &mut JNIEnv, ptr: jlong, rc: c_int) {
    if rc != ffi::SQLITE_OK {
        // SAFETY: live handle from Java.
        throw_db(env, unsafe { conn(ptr) }.db, None);
    }
}

pub(super) extern "system" fn bind_null(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    i: jint,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_null(stmt(st), i) };
    check_bind(&mut env, ptr, rc);
}

pub(super) extern "system" fn bind_long(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    i: jint,
    v: jlong,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_int64(stmt(st), i, v) };
    check_bind(&mut env, ptr, rc);
}

pub(super) extern "system" fn bind_double(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    i: jint,
    v: jdouble,
) {
    // SAFETY: live statement.
    let rc = unsafe { ffi::sqlite3_bind_double(stmt(st), i, v) };
    check_bind(&mut env, ptr, rc);
}

pub(super) extern "system" fn bind_string(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    i: jint,
    v: JString,
) {
    let rc = with_utf16(&mut env, &v, |chars| {
        // SAFETY: live statement; SQLITE_TRANSIENT copies the text.
        unsafe {
            sqlite3_bind_text16(
                stmt(st),
                i,
                chars.as_ptr().cast(),
                (chars.len() * 2) as c_int,
                ffi::SQLITE_TRANSIENT(),
            )
        }
    });
    check_bind(&mut env, ptr, rc);
}

pub(super) extern "system" fn bind_blob(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    i: jint,
    v: JByteArray,
) {
    let Ok(bytes) = env.convert_byte_array(&v) else {
        return;
    };
    // SAFETY: live statement; SQLITE_TRANSIENT copies the bytes.
    let rc = unsafe {
        ffi::sqlite3_bind_blob(
            stmt(st),
            i,
            bytes.as_ptr().cast(),
            bytes.len() as c_int,
            ffi::SQLITE_TRANSIENT(),
        )
    };
    check_bind(&mut env, ptr, rc);
}

pub(super) extern "system" fn reset_and_clear(mut env: JNIEnv, _: JClass, ptr: jlong, st: jlong) {
    // SAFETY: live statement.
    let mut rc = unsafe { ffi::sqlite3_reset(stmt(st)) };
    if rc == ffi::SQLITE_OK {
        // SAFETY: as above.
        rc = unsafe { ffi::sqlite3_clear_bindings(stmt(st)) };
    }
    check_bind(&mut env, ptr, rc);
}

/// Steps a statement that should return no rows (pragmas may; their rows are
/// skipped). Returns the final step code, or `None` after throwing.
fn execute_non_query(env: &mut JNIEnv, ptr: jlong, st: jlong, is_pragma: bool) -> Option<()> {
    // SAFETY: live handles from Java.
    let c = unsafe { conn(ptr) };
    let mut rc = unsafe { ffi::sqlite3_step(stmt(st)) };
    if is_pragma {
        while rc == ffi::SQLITE_ROW {
            // SAFETY: as above.
            rc = unsafe { ffi::sqlite3_step(stmt(st)) };
        }
    }
    match rc {
        ffi::SQLITE_DONE => Some(()),
        ffi::SQLITE_ROW => {
            throw_plain(
                env,
                "Queries can be performed using SQLiteDatabase query or rawQuery methods only.",
            );
            None
        }
        _ => {
            throw_db(env, c.db, None);
            None
        }
    }
}

/// Steps to the first row; `None` after throwing if there is none.
fn execute_one_row(env: &mut JNIEnv, ptr: jlong, st: jlong) -> Option<()> {
    // SAFETY: live handles from Java.
    if unsafe { ffi::sqlite3_step(stmt(st)) } == ffi::SQLITE_ROW {
        Some(())
    } else {
        throw_db(env, unsafe { conn(ptr) }.db, None);
        None
    }
}

pub(super) extern "system" fn execute(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    is_pragma: jboolean,
) {
    execute_non_query(&mut env, ptr, st, is_pragma != 0);
}

pub(super) extern "system" fn execute_for_changed_row_count(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jint {
    match execute_non_query(&mut env, ptr, st, false) {
        // SAFETY: live handle.
        Some(()) => unsafe { ffi::sqlite3_changes(conn(ptr).db) },
        None => -1,
    }
}

pub(super) extern "system" fn execute_for_last_inserted_row_id(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jlong {
    if execute_non_query(&mut env, ptr, st, false).is_none() {
        return -1;
    }
    // SAFETY: live handle.
    unsafe {
        let db = conn(ptr).db;
        if ffi::sqlite3_changes(db) > 0 {
            ffi::sqlite3_last_insert_rowid(db)
        } else {
            -1
        }
    }
}

pub(super) extern "system" fn execute_for_long(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jlong {
    if execute_one_row(&mut env, ptr, st).is_none() {
        return -1;
    }
    // SAFETY: the statement is on a row.
    unsafe {
        if ffi::sqlite3_column_count(stmt(st)) >= 1 {
            ffi::sqlite3_column_int64(stmt(st), 0)
        } else {
            -1
        }
    }
}

pub(super) extern "system" fn execute_for_string(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jstring {
    if execute_one_row(&mut env, ptr, st).is_none() {
        return ptr::null_mut();
    }
    // SAFETY: the statement is on a row; the text is read before its length.
    unsafe {
        if ffi::sqlite3_column_count(stmt(st)) < 1 {
            return ptr::null_mut();
        }
        let text = sqlite3_column_text16(stmt(st), 0).cast::<u16>();
        if text.is_null() {
            return ptr::null_mut();
        }
        let units = sqlite3_column_bytes16(stmt(st), 0) as usize / 2;
        new_string_utf16(&mut env, text, units)
    }
}

/// The first column of the first row as a sealed, read-only memfd (AOSP uses
/// ashmem), or -1 for no blob.
pub(super) extern "system" fn execute_for_blob_fd(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
) -> jint {
    if execute_one_row(&mut env, ptr, st).is_none() {
        return -1;
    }
    // SAFETY: the statement is on a row; the blob is read before its length.
    let data = unsafe {
        if ffi::sqlite3_column_count(stmt(st)) < 1 {
            return -1;
        }
        let p = ffi::sqlite3_column_blob(stmt(st), 0).cast::<u8>();
        if p.is_null() {
            return -1;
        }
        std::slice::from_raw_parts(p, ffi::sqlite3_column_bytes(stmt(st), 0) as usize)
    };
    match sealed_memfd(data) {
        Ok(fd) => fd,
        Err(e) => {
            let _ = env.throw_new("java/io/IOException", e.to_string());
            -1
        }
    }
}

fn sealed_memfd(data: &[u8]) -> std::io::Result<c_int> {
    use std::io::Write;
    use std::os::fd::{FromRawFd, IntoRawFd, OwnedFd};
    // SAFETY: plain syscalls on an fd we own until it is returned.
    unsafe {
        let fd = libc::memfd_create(
            c"sqlite-blob".as_ptr(),
            libc::MFD_CLOEXEC | libc::MFD_ALLOW_SEALING,
        );
        if fd < 0 {
            return Err(std::io::Error::last_os_error());
        }
        let fd = OwnedFd::from_raw_fd(fd);
        std::fs::File::from(fd.try_clone()?).write_all(data)?;
        let seals =
            libc::F_SEAL_WRITE | libc::F_SEAL_GROW | libc::F_SEAL_SHRINK | libc::F_SEAL_SEAL;
        if libc::fcntl(
            std::os::fd::AsRawFd::as_raw_fd(&fd),
            libc::F_ADD_SEALS,
            seals,
        ) < 0
        {
            return Err(std::io::Error::last_os_error());
        }
        Ok(fd.into_raw_fd())
    }
}

thread_local! {
    static ROWS: std::cell::RefCell<Rows> = std::cell::RefCell::default();
}

/// Fills `window` from `startPos` (see [`window::fill`]); returns
/// `actualStartPos << 32 | totalRows` as AOSP.
pub(super) extern "system" fn execute_for_cursor_window(
    mut env: JNIEnv,
    _: JClass,
    ptr: jlong,
    st: jlong,
    win: JObject,
    start_pos: jint,
    required_pos: jint,
    count_all: jboolean,
) -> jlong {
    let Ok(capacity) = window::capacity(&mut env, &win) else {
        return 0;
    };
    // SAFETY: live handles from Java.
    let (db, statement) = unsafe { (conn(ptr).db, stmt(st)) };
    ROWS.with_borrow_mut(|rows| {
        // SAFETY: live statement.
        let r = unsafe { window::fill(statement, rows, capacity, start_pos, required_pos, count_all != 0) };
        // SAFETY: as above.
        let columns = unsafe { ffi::sqlite3_column_count(statement) };
        // The window gets the rows read so far even on error, as in AOSP.
        if window::store(&mut env, &win, rows, columns).is_err() {
            return 0;
        }
        match r {
            Ok(f) => (f.start_pos as jlong) << 32 | f.total_rows as jlong,
            Err(FillError::Step) => {
                throw_db(&mut env, db, None);
                0
            }
            Err(FillError::Busy) => {
                throw_db(&mut env, db, Some("retrycount exceeded"));
                0
            }
            Err(FillError::RowTooBig { required_pos, total_rows }) => {
                let detail =
                    format!("Row too big to fit into CursorWindow requiredPos={required_pos}, totalRows={total_rows}");
                throw_code(&mut env, ffi::SQLITE_TOOBIG, None, Some(&detail));
                0
            }
        }
    })
}

pub(super) extern "system" fn db_lookaside(_: JNIEnv, _: JClass, ptr: jlong) -> jint {
    let (mut cur, mut hi) = (-1, 0);
    // SAFETY: live handle.
    unsafe {
        ffi::sqlite3_db_status(
            conn(ptr).db,
            ffi::SQLITE_DBSTATUS_LOOKASIDE_USED,
            &mut cur,
            &mut hi,
            0,
        )
    };
    cur
}

pub(super) extern "system" fn cancel(_: JNIEnv, _: JClass, ptr: jlong) {
    // SAFETY: live handle; any thread may set the flag.
    unsafe { conn(ptr) }.canceled.store(true, Ordering::Relaxed);
}

unsafe extern "C" fn progress(data: *mut c_void) -> c_int {
    // SAFETY: the user data is the Connection, which outlives its handler.
    unsafe { &*(data as *const Connection) }
        .canceled
        .load(Ordering::Relaxed) as c_int
}

pub(super) extern "system" fn reset_cancel(_: JNIEnv, _: JClass, ptr: jlong, cancelable: jboolean) {
    // SAFETY: live handle.
    let c = unsafe { conn(ptr) };
    c.canceled.store(false, Ordering::Relaxed);
    // SAFETY: the handler's user data is the Connection itself.
    unsafe {
        if cancelable != 0 {
            ffi::sqlite3_progress_handler(c.db, 4, Some(progress), ptr as *mut c_void);
        } else {
            ffi::sqlite3_progress_handler(c.db, 0, None, ptr::null_mut());
        }
    }
}

pub(super) extern "system" fn last_insert_row_id(_: JNIEnv, _: JClass, ptr: jlong) -> jint {
    // SAFETY: live handle. Truncated to int as in AOSP's signature.
    unsafe { ffi::sqlite3_last_insert_rowid(conn(ptr).db) as jint }
}

pub(super) extern "system" fn changes(_: JNIEnv, _: JClass, ptr: jlong) -> jlong {
    // SAFETY: live handle.
    unsafe { ffi::sqlite3_changes64(conn(ptr).db) }
}

pub(super) extern "system" fn total_changes(_: JNIEnv, _: JClass, ptr: jlong) -> jlong {
    // SAFETY: live handle.
    unsafe { ffi::sqlite3_total_changes64(conn(ptr).db) }
}
