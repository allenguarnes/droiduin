//! SQLite natives of `android.database.sqlite` over the bundled SQLite
//! (`libsqlite3-sys`): `SQLiteConnection` ([`connection`]), the cursor-window
//! fill ([`window`]), `SQLiteRawStatement` ([`raw_statement`]), and
//! `SQLiteGlobal` (process-wide setup, AOSP
//! `core/jni/android_database_SQLiteGlobal.cpp`). Connections get Android's
//! SQL functions and collations ([`functions`], [`phone_numbers`]).
//!
//! Each of the three classes binds its natives as it initializes
//! (`droiduin.Native.bind`), so apps that never open a database load none of
//! them.
//!
//! `CursorWindow` itself is plain Java (arrays the fill writes in one call),
//! so it has no natives.

mod connection;
mod error;
mod functions;
mod phone_numbers;
mod raw_statement;
mod text;
mod window;

use std::ffi::{CStr, c_char, c_int, c_void};
use std::sync::Once;

use jni::objects::JClass;
use jni::sys::jint;
use jni::{JNIEnv, NativeMethod};
use libsqlite3_sys as ffi;

const CONNECTION: &str = "android/database/sqlite/SQLiteConnection";
/// The page-cache soft limit and what `releaseMemory` frees (AOSP: 8 MB).
const SOFT_HEAP_LIMIT: c_int = 8 * 1024 * 1024;

macro_rules! m {
    ($name:literal, $sig:literal, $f:expr) => {
        NativeMethod {
            name: $name.into(),
            sig: $sig.into(),
            fn_ptr: $f as *mut c_void,
        }
    };
}

/// Binds `SQLiteConnection` as it initializes, after the process-wide setup
/// ([`initialize`]). Each SQLite class binds only itself: finding another one
/// from a static initializer could deadlock with a thread initializing it.
pub(super) fn register_connection(env: &mut JNIEnv) -> jni::errors::Result<()> {
    initialize();
    functions::init(env)?;
    use connection as c;
    env.register_native_methods(
        CONNECTION,
        &[
            m!(
                "nativeOpen",
                "(Ljava/lang/String;ILjava/lang/String;ZZII)J",
                c::open
            ),
            m!("nativeClose", "(J)V", c::close),
            m!(
                "nativeRegisterCustomScalarFunction",
                "(JLjava/lang/String;Ljava/util/function/UnaryOperator;)V",
                c::register_scalar
            ),
            m!(
                "nativeRegisterCustomAggregateFunction",
                "(JLjava/lang/String;Ljava/util/function/BinaryOperator;)V",
                c::register_aggregate
            ),
            m!(
                "nativeRegisterLocalizedCollators",
                "(JLjava/lang/String;)V",
                c::register_localized_collators
            ),
            m!(
                "nativePrepareStatement",
                "(JLjava/lang/String;)J",
                c::prepare
            ),
            m!("nativeFinalizeStatement", "(JJ)V", c::finalize),
            m!("nativeGetParameterCount", "(JJ)I", c::parameter_count),
            m!("nativeIsReadOnly", "(JJ)Z", c::is_read_only),
            m!("nativeUpdatesTempOnly", "(JJ)Z", c::updates_temp_only),
            m!("nativeGetColumnCount", "(JJ)I", c::column_count),
            m!(
                "nativeGetColumnName",
                "(JJI)Ljava/lang/String;",
                c::column_name
            ),
            m!("nativeBindNull", "(JJI)V", c::bind_null),
            m!("nativeBindLong", "(JJIJ)V", c::bind_long),
            m!("nativeBindDouble", "(JJID)V", c::bind_double),
            m!(
                "nativeBindString",
                "(JJILjava/lang/String;)V",
                c::bind_string
            ),
            m!("nativeBindBlob", "(JJI[B)V", c::bind_blob),
            m!(
                "nativeResetStatementAndClearBindings",
                "(JJ)V",
                c::reset_and_clear
            ),
            m!("nativeExecute", "(JJZ)V", c::execute),
            m!("nativeExecuteForLong", "(JJ)J", c::execute_for_long),
            m!(
                "nativeExecuteForString",
                "(JJ)Ljava/lang/String;",
                c::execute_for_string
            ),
            m!(
                "nativeExecuteForBlobFileDescriptor",
                "(JJ)I",
                c::execute_for_blob_fd
            ),
            m!(
                "nativeExecuteForChangedRowCount",
                "(JJ)I",
                c::execute_for_changed_row_count
            ),
            m!(
                "nativeExecuteForLastInsertedRowId",
                "(JJ)J",
                c::execute_for_last_inserted_row_id
            ),
            m!(
                "nativeExecuteForCursorWindow",
                "(JJLandroid/database/CursorWindow;IIZ)J",
                c::execute_for_cursor_window
            ),
            m!("nativeGetDbLookaside", "(J)I", c::db_lookaside),
            m!("nativeCancel", "(J)V", c::cancel),
            m!("nativeResetCancel", "(JZ)V", c::reset_cancel),
            m!("nativeLastInsertRowId", "(J)I", c::last_insert_row_id),
            m!("nativeChanges", "(J)J", c::changes),
            m!("nativeTotalChanges", "(J)J", c::total_changes),
        ],
    )
}

/// Binds `SQLiteRawStatement` as it initializes.
pub(super) fn register_raw_statement(env: &mut JNIEnv) -> jni::errors::Result<()> {
    initialize();
    use raw_statement as r;
    env.register_native_methods(
        "android/database/sqlite/SQLiteRawStatement",
        &[
            m!("nativeBindParameterCount", "(J)I", r::bind_parameter_count),
            m!(
                "nativeBindParameterIndex",
                "(JLjava/lang/String;)I",
                r::bind_parameter_index
            ),
            m!(
                "nativeBindParameterName",
                "(JI)Ljava/lang/String;",
                r::bind_parameter_name
            ),
            m!("nativeStep", "(JZ)I", r::step),
            m!("nativeReset", "(JZ)V", r::reset),
            m!("nativeClearBindings", "(J)V", r::clear_bindings),
            m!("nativeBindBlob", "(JI[BII)V", r::bind_blob),
            m!("nativeBindDouble", "(JID)V", r::bind_double),
            m!("nativeBindInt", "(JII)V", r::bind_int),
            m!("nativeBindLong", "(JIJ)V", r::bind_long),
            m!("nativeBindNull", "(JI)V", r::bind_null),
            m!("nativeBindText", "(JILjava/lang/String;)V", r::bind_text),
            m!("nativeColumnCount", "(J)I", r::column_count),
            m!("nativeColumnType", "(JI)I", r::column_type),
            m!("nativeColumnName", "(JI)Ljava/lang/String;", r::column_name),
            m!("nativeColumnBytes", "(JI)I", r::column_bytes),
            m!("nativeColumnBlob", "(JI)[B", r::column_blob),
            m!("nativeColumnBuffer", "(JI[BIII)I", r::column_buffer),
            m!("nativeColumnDouble", "(JI)D", r::column_double),
            m!("nativeColumnInt", "(JI)I", r::column_int),
            m!("nativeColumnLong", "(JI)J", r::column_long),
            m!("nativeColumnText", "(JI)Ljava/lang/String;", r::column_text),
        ],
    )
}

/// Binds `SQLiteGlobal` as it initializes.
pub(super) fn register_global(env: &mut JNIEnv) -> jni::errors::Result<()> {
    initialize();
    env.register_native_methods(
        "android/database/sqlite/SQLiteGlobal",
        &[m!("nativeReleaseMemory", "()I", release_memory)],
    )
}

/// Process-wide SQLite setup, before any connection opens: multi-thread mode
/// (the connection pool never shares a connection between threads), log
/// routing, and the page-cache soft heap limit.
fn initialize() {
    static INIT: Once = Once::new();
    INIT.call_once(|| {
        // SAFETY: sqlite3_config runs before sqlite3_initialize and any other
        // SQLite use, as it requires.
        unsafe {
            ffi::sqlite3_config(ffi::SQLITE_CONFIG_MULTITHREAD);
            ffi::sqlite3_config(
                ffi::SQLITE_CONFIG_LOG,
                log as unsafe extern "C" fn(*mut c_void, c_int, *const c_char),
                std::ptr::null_mut::<c_void>(),
            );
            ffi::sqlite3_soft_heap_limit64(SOFT_HEAP_LIMIT.into());
            ffi::sqlite3_initialize();
        }
    });
}

/// SQLite's error log, as `SQLiteLog` warnings and errors on stderr (the
/// framework `Log` format). Routine codes are dropped, as AOSP does unless
/// verbose logging is on.
unsafe extern "C" fn log(_: *mut c_void, code: c_int, msg: *const c_char) {
    let primary = code & 0xff;
    let level = match primary {
        0 | ffi::SQLITE_CONSTRAINT | ffi::SQLITE_SCHEMA | ffi::SQLITE_NOTICE => return,
        _ if code == ffi::SQLITE_WARNING_AUTOINDEX => return,
        ffi::SQLITE_WARNING => 'W',
        _ => 'E',
    };
    // SAFETY: SQLite passes a NUL-terminated message.
    let msg = unsafe { CStr::from_ptr(msg) }.to_string_lossy();
    eprintln!("{level}/SQLiteLog: ({code}) {msg}");
}

extern "system" fn release_memory(_: JNIEnv, _: JClass) -> jint {
    // SAFETY: plain SQLite call.
    unsafe { ffi::sqlite3_release_memory(SOFT_HEAP_LIMIT) }
}
