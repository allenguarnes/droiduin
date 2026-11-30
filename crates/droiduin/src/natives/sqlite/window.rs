//! Filling a `CursorWindow` from a stepping statement: AOSP
//! `nativeExecuteForCursorWindow` (`core/jni/android_database_SQLiteConnection.cpp`).
//!
//! The window lives in Java (`android.database.CursorWindow`): a type byte and
//! a `long` per cell, plus a byte heap holding TEXT (UTF-8) and BLOB values
//! that the cell addresses as `offset << 32 | length`. [`fill`] steps the
//! statement into a reused Rust buffer ([`Rows`]); [`store`] then copies the
//! three arrays into the Java window in one go, so a whole window costs one
//! JNI call from Java and three array copies, never a call per row or cell.

use std::sync::OnceLock;

use jni::JNIEnv;
use jni::objects::{JByteArray, JFieldID, JLongArray, JObject, JPrimitiveArray, JValue};
use jni::signature::{Primitive, ReturnType};
use libsqlite3_sys as ffi;

/// `Cursor.FIELD_TYPE_*`.
const FIELD_TYPE_NULL: u8 = 0;
const FIELD_TYPE_INTEGER: u8 = 1;
const FIELD_TYPE_FLOAT: u8 = 2;
const FIELD_TYPE_STRING: u8 = 3;
const FIELD_TYPE_BLOB: u8 = 4;
/// Bytes a cell counts against the window size besides its heap bytes; the
/// size of AOSP's native field slot, so windows hold about as many rows.
const CELL_BYTES: usize = 12;
/// `SQLITE_BUSY`/`SQLITE_LOCKED` retries (1 ms apart) before giving up, as AOSP.
const MAX_BUSY_RETRIES: u32 = 50;

/// Rows packed in the Java window's layout. Reused between fills.
#[derive(Default)]
pub(super) struct Rows {
    types: Vec<u8>,
    values: Vec<i64>,
    heap: Vec<u8>,
    rows: usize,
}

impl Rows {
    fn clear(&mut self) {
        self.types.clear();
        self.values.clear();
        self.heap.clear();
        self.rows = 0;
    }

    fn size(&self) -> usize {
        self.types.len() * CELL_BYTES + self.heap.len()
    }

    fn push_bytes(&mut self, ty: u8, bytes: &[u8]) {
        let cell = (self.heap.len() as i64) << 32 | bytes.len() as i64;
        self.heap.extend_from_slice(bytes);
        self.types.push(ty);
        self.values.push(cell);
    }

    /// Appends the statement's current row; on overflow of `capacity` the
    /// partial row is dropped and `false` returned (AOSP's `CPR_FULL`).
    ///
    /// # Safety
    /// `stmt` must be a statement positioned on a row (`SQLITE_ROW`).
    unsafe fn push_row(
        &mut self,
        stmt: *mut ffi::sqlite3_stmt,
        columns: i32,
        capacity: usize,
    ) -> bool {
        let (types, values, heap) = (self.types.len(), self.values.len(), self.heap.len());
        for i in 0..columns {
            // SAFETY: the caller guarantees a current row; column pointers
            // are read before the next column call can invalidate them.
            unsafe {
                match ffi::sqlite3_column_type(stmt, i) {
                    ffi::SQLITE_INTEGER => {
                        self.types.push(FIELD_TYPE_INTEGER);
                        self.values.push(ffi::sqlite3_column_int64(stmt, i));
                    }
                    ffi::SQLITE_FLOAT => {
                        self.types.push(FIELD_TYPE_FLOAT);
                        self.values
                            .push(ffi::sqlite3_column_double(stmt, i).to_bits() as i64);
                    }
                    ffi::SQLITE_TEXT => {
                        let p = ffi::sqlite3_column_text(stmt, i);
                        let n = ffi::sqlite3_column_bytes(stmt, i) as usize;
                        self.push_bytes(FIELD_TYPE_STRING, raw_slice(p, n));
                    }
                    ffi::SQLITE_BLOB => {
                        let p = ffi::sqlite3_column_blob(stmt, i).cast::<u8>();
                        let n = ffi::sqlite3_column_bytes(stmt, i) as usize;
                        self.push_bytes(FIELD_TYPE_BLOB, raw_slice(p, n));
                    }
                    _ => {
                        self.types.push(FIELD_TYPE_NULL);
                        self.values.push(0);
                    }
                }
            }
        }
        if self.size() > capacity {
            self.types.truncate(types);
            self.values.truncate(values);
            self.heap.truncate(heap);
            return false;
        }
        self.rows += 1;
        true
    }
}

/// `p[..n]`, or empty for a null pointer (SQLite's zero-length values).
///
/// # Safety
/// A non-null `p` must point to `n` readable bytes for the returned lifetime.
unsafe fn raw_slice<'a>(p: *const u8, n: usize) -> &'a [u8] {
    if p.is_null() || n == 0 {
        &[]
    } else {
        // SAFETY: guaranteed by the caller.
        unsafe { std::slice::from_raw_parts(p, n) }
    }
}

/// How a fill ended: the window's first row and the rows stepped over.
#[derive(Debug, PartialEq)]
pub(super) struct Filled {
    pub(super) start_pos: i32,
    pub(super) total_rows: i32,
}

#[derive(Debug, PartialEq)]
pub(super) enum FillError {
    /// `sqlite3_step` failed with this code; the message is on the connection.
    Step,
    /// The statement stayed busy past the retry limit.
    Busy,
    /// A row with index ≥ `total_rows` fitted nowhere (`SQLITE_TOOBIG`).
    RowTooBig { required_pos: i32, total_rows: i32 },
}

/// Steps `stmt` from its start, packing rows from `start_pos` on into `rows`
/// until `capacity` bytes are used. A full window that has not reached
/// `required_pos` is restarted at the current row. With `count_all`, stepping
/// continues to the end to count the rows. The statement is reset afterwards.
///
/// # Safety
/// `stmt` must be a valid prepared statement.
pub(super) unsafe fn fill(
    stmt: *mut ffi::sqlite3_stmt,
    rows: &mut Rows,
    capacity: usize,
    mut start_pos: i32,
    required_pos: i32,
    count_all: bool,
) -> Result<Filled, FillError> {
    rows.clear();
    // SAFETY: `stmt` is valid (caller).
    let columns = unsafe { ffi::sqlite3_column_count(stmt) };
    let mut total_rows = 0;
    let mut full = false;
    let mut retries = 0;
    let mut result = Ok(());
    while !full || count_all {
        // SAFETY: as above.
        match unsafe { ffi::sqlite3_step(stmt) } {
            ffi::SQLITE_ROW => {
                retries = 0;
                total_rows += 1;
                if start_pos >= total_rows || full {
                    continue;
                }
                // SAFETY: the statement is on a row.
                let mut fits = unsafe { rows.push_row(stmt, columns, capacity) };
                if !fits && rows.rows > 0 && start_pos + rows.rows as i32 <= required_pos {
                    // Full before the row the caller needs: start over here.
                    start_pos += rows.rows as i32;
                    rows.clear();
                    // SAFETY: still on the same row.
                    fits = unsafe { rows.push_row(stmt, columns, capacity) };
                }
                full = !fits;
            }
            ffi::SQLITE_DONE => break,
            ffi::SQLITE_LOCKED | ffi::SQLITE_BUSY if retries < MAX_BUSY_RETRIES => {
                std::thread::sleep(std::time::Duration::from_millis(1));
                retries += 1;
            }
            ffi::SQLITE_LOCKED | ffi::SQLITE_BUSY => {
                result = Err(FillError::Busy);
                break;
            }
            _ => {
                result = Err(FillError::Step);
                break;
            }
        }
    }
    // The error message stays on the connection; reset's code is ignored as
    // in AOSP (it repeats the step error).
    // SAFETY: as above.
    unsafe { ffi::sqlite3_reset(stmt) };
    result?;
    if total_rows > 0 && rows.rows == 0 {
        return Err(FillError::RowTooBig {
            required_pos,
            total_rows,
        });
    }
    Ok(Filled {
        start_pos,
        total_rows,
    })
}

/// Field ids of `android.database.CursorWindow`'s storage.
struct WindowFields {
    types: JFieldID,
    values: JFieldID,
    heap: JFieldID,
    num_rows: JFieldID,
    num_columns: JFieldID,
    heap_size: JFieldID,
    capacity: JFieldID,
}

static FIELDS: OnceLock<WindowFields> = OnceLock::new();

/// The window's field ids, looked up from its class on first use: finding `CursorWindow`
/// while `SQLiteConnection` initializes (where its natives are bound) would initialize it.
fn fields(env: &mut JNIEnv, window: &JObject) -> jni::errors::Result<&'static WindowFields> {
    if let Some(f) = FIELDS.get() {
        return Ok(f);
    }
    let class = env.get_object_class(window)?;
    let fields = WindowFields {
        types: env.get_field_id(&class, "mTypes", "[B")?,
        values: env.get_field_id(&class, "mValues", "[J")?,
        heap: env.get_field_id(&class, "mHeap", "[B")?,
        num_rows: env.get_field_id(&class, "mNumRows", "I")?,
        num_columns: env.get_field_id(&class, "mNumColumns", "I")?,
        heap_size: env.get_field_id(&class, "mHeapSize", "I")?,
        capacity: env.get_field_id(&class, "mWindowSizeBytes", "I")?,
    };
    env.delete_local_ref(class)?;
    Ok(FIELDS.get_or_init(|| fields))
}

/// The window's size limit in bytes.
pub(super) fn capacity(env: &mut JNIEnv, window: &JObject) -> jni::errors::Result<usize> {
    let capacity = fields(env, window)?.capacity;
    let v = env.get_field_unchecked(window, capacity, ReturnType::Primitive(Primitive::Int))?;
    Ok(v.i()?.max(0) as usize)
}

/// Replaces the window's contents with `rows` of `columns` columns, reusing
/// its arrays when they are large enough.
pub(super) fn store(
    env: &mut JNIEnv,
    window: &JObject,
    rows: &Rows,
    columns: i32,
) -> jni::errors::Result<()> {
    let f = fields(env, window)?;
    let types = JByteArray::from(ensure_array(
        env,
        window,
        f.types,
        rows.types.len(),
        |env, n| env.new_byte_array(n).map(JObject::from),
    )?);
    env.set_byte_array_region(&types, 0, as_i8(&rows.types))?;
    let values = JLongArray::from(ensure_array(
        env,
        window,
        f.values,
        rows.values.len(),
        |env, n| env.new_long_array(n).map(JObject::from),
    )?);
    env.set_long_array_region(&values, 0, &rows.values)?;
    let heap = JByteArray::from(ensure_array(
        env,
        window,
        f.heap,
        rows.heap.len(),
        |env, n| env.new_byte_array(n).map(JObject::from),
    )?);
    env.set_byte_array_region(&heap, 0, as_i8(&rows.heap))?;
    env.set_field_unchecked(window, f.num_rows, JValue::Int(rows.rows as i32))?;
    env.set_field_unchecked(window, f.num_columns, JValue::Int(columns))?;
    env.set_field_unchecked(window, f.heap_size, JValue::Int(rows.heap.len() as i32))?;
    Ok(())
}

fn as_i8(b: &[u8]) -> &[i8] {
    // SAFETY: u8 and i8 have the same size and alignment.
    unsafe { std::slice::from_raw_parts(b.as_ptr().cast(), b.len()) }
}

/// The array in `field`, replaced by `alloc(len)` if shorter than `len`.
fn ensure_array<'l>(
    env: &mut JNIEnv<'l>,
    window: &JObject,
    field: JFieldID,
    len: usize,
    alloc: impl FnOnce(&mut JNIEnv<'l>, i32) -> jni::errors::Result<JObject<'l>>,
) -> jni::errors::Result<JObject<'l>> {
    let cur = env
        .get_field_unchecked(window, field, ReturnType::Array)?
        .l()?;
    if !cur.is_null() && env.get_array_length(<&JPrimitiveArray<i8>>::from(&cur))? as usize >= len {
        return Ok(cur);
    }
    let new = alloc(env, len as i32)?;
    env.set_field_unchecked(window, field, JValue::Object(&new))?;
    Ok(new)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::CString;
    use std::ptr;

    struct Db(*mut ffi::sqlite3);

    impl Db {
        fn new(sql: &str) -> Db {
            let mut db = ptr::null_mut();
            let name = CString::new(":memory:").unwrap();
            let sql = CString::new(sql).unwrap();
            unsafe {
                assert_eq!(ffi::sqlite3_open(name.as_ptr(), &mut db), ffi::SQLITE_OK);
                let rc =
                    ffi::sqlite3_exec(db, sql.as_ptr(), None, ptr::null_mut(), ptr::null_mut());
                assert_eq!(rc, ffi::SQLITE_OK);
            }
            Db(db)
        }

        fn prepare(&self, sql: &str) -> *mut ffi::sqlite3_stmt {
            let sql = CString::new(sql).unwrap();
            let mut stmt = ptr::null_mut();
            let rc = unsafe {
                ffi::sqlite3_prepare_v2(self.0, sql.as_ptr(), -1, &mut stmt, ptr::null_mut())
            };
            assert_eq!(rc, ffi::SQLITE_OK);
            stmt
        }
    }

    impl Drop for Db {
        fn drop(&mut self) {
            unsafe { ffi::sqlite3_close(self.0) };
        }
    }

    const TEN_ROWS: &str = "CREATE TABLE t(i INTEGER, r REAL, s TEXT, b BLOB, n);
        WITH RECURSIVE c(x) AS (SELECT 0 UNION ALL SELECT x+1 FROM c WHERE x < 9)
        INSERT INTO t SELECT x, x * 0.5, 'row' || x, x'00ff', NULL FROM c;";

    #[test]
    fn packs_every_type() {
        let db = Db::new(TEN_ROWS);
        let stmt = db.prepare("SELECT i, r, s, b, n FROM t WHERE i = 3");
        let mut rows = Rows::default();
        let got = unsafe { fill(stmt, &mut rows, 1 << 20, 0, 0, true) };
        assert_eq!(
            got,
            Ok(Filled {
                start_pos: 0,
                total_rows: 1
            })
        );
        assert_eq!(rows.types, [1, 2, 3, 4, 0]);
        assert_eq!(rows.values[0], 3);
        assert_eq!(f64::from_bits(rows.values[1] as u64), 1.5);
        assert_eq!(rows.values[2], 4, "offset 0, length 4");
        assert_eq!(rows.values[3], 4 << 32 | 2);
        assert_eq!(rows.heap, b"row3\x00\xff");
        unsafe { ffi::sqlite3_finalize(stmt) };
    }

    #[test]
    fn full_window_counts_the_rest_and_restarts_at_the_required_row() {
        let db = Db::new(TEN_ROWS);
        let stmt = db.prepare("SELECT i, s FROM t");
        let mut rows = Rows::default();
        // Each row: 2 cells (24 bytes) + "rowN" (4 bytes) = 28; three rows fit.
        let got = unsafe { fill(stmt, &mut rows, 90, 0, 0, true) };
        assert_eq!(
            got,
            Ok(Filled {
                start_pos: 0,
                total_rows: 10
            })
        );
        assert_eq!(rows.rows, 3);
        let got = unsafe { fill(stmt, &mut rows, 90, 0, 7, false) };
        assert_eq!(
            got,
            Ok(Filled {
                start_pos: 6,
                total_rows: 10
            })
        );
        assert_eq!(rows.values[0], 6);
        unsafe { ffi::sqlite3_finalize(stmt) };
    }

    #[test]
    fn row_larger_than_the_window_is_an_error() {
        let db = Db::new(TEN_ROWS);
        let stmt = db.prepare("SELECT s FROM t");
        let mut rows = Rows::default();
        let got = unsafe { fill(stmt, &mut rows, 8, 0, 0, false) };
        assert_eq!(
            got,
            Err(FillError::RowTooBig {
                required_pos: 0,
                total_rows: 1
            })
        );
        unsafe { ffi::sqlite3_finalize(stmt) };
    }
}
