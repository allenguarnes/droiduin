//! Read-only queries on the SQLite databases of Droiduin's own providers (Calendar and
//! Contacts Storage, an app's private calendar): whether they hold the user's data, and how
//! much. Through libsqlite3 (bundled), never while writing: the providers own their files.

use std::{
    ffi::{CString, c_int},
    os::unix::ffi::OsStrExt as _,
    path::Path,
};

use libsqlite3_sys as ffi;

/// A database opened read-only, closed on drop.
pub(crate) struct Db(*mut ffi::sqlite3);

impl Db {
    /// Opens `path` read-only; `None` when it can't be (a file that isn't a database opens,
    /// and its queries fail).
    pub(crate) fn open(path: &Path) -> Option<Db> {
        let path = CString::new(path.as_os_str().as_bytes()).ok()?;
        let mut conn = std::ptr::null_mut();
        // SAFETY: `path` is a valid C string and `conn` an out-pointer; the connection, even a
        // failed open's, is closed (by `Db`'s drop).
        let opened = unsafe {
            ffi::sqlite3_open_v2(
                path.as_ptr(),
                &mut conn,
                ffi::SQLITE_OPEN_READONLY,
                std::ptr::null(),
            )
        };
        let db = Db(conn);
        (opened == ffi::SQLITE_OK).then_some(db)
    }

    /// Whether the database has table `table`; `None` on an error.
    pub(crate) fn has_table(&self, table: &str) -> Option<bool> {
        let found = self.first(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?1",
            &[table],
        )?;
        Some(found.is_some())
    }

    /// The first column of the first row of `sql`, its parameters `?1`.. bound to `args`
    /// (text): `Some(None)` when there is no row, `None` on an error.
    pub(crate) fn first(&self, sql: &str, args: &[&str]) -> Option<Option<i64>> {
        let sql = CString::new(sql).ok()?;
        let args: Vec<CString> = args
            .iter()
            .map(|a| CString::new(*a))
            .collect::<Result<_, _>>()
            .ok()?;
        let mut stmt = std::ptr::null_mut();
        // SAFETY: `self.0` is an open connection, `sql` and `args` valid C strings that
        // outlive the statement (SQLITE_TRANSIENT copies them anyway), `stmt` an out-pointer;
        // the statement is finalized before returning.
        unsafe {
            if ffi::sqlite3_prepare_v2(self.0, sql.as_ptr(), -1, &mut stmt, std::ptr::null_mut())
                != ffi::SQLITE_OK
            {
                ffi::sqlite3_finalize(stmt);
                return None;
            }
            for (i, a) in args.iter().enumerate() {
                if ffi::sqlite3_bind_text(
                    stmt,
                    i as c_int + 1,
                    a.as_ptr(),
                    -1,
                    ffi::SQLITE_TRANSIENT(),
                ) != ffi::SQLITE_OK
                {
                    ffi::sqlite3_finalize(stmt);
                    return None;
                }
            }
            let out = match ffi::sqlite3_step(stmt) {
                ffi::SQLITE_ROW => Some(Some(ffi::sqlite3_column_int64(stmt, 0))),
                ffi::SQLITE_DONE => Some(None),
                _ => None,
            };
            ffi::sqlite3_finalize(stmt);
            out
        }
    }
}

impl Drop for Db {
    fn drop(&mut self) {
        // SAFETY: the connection came from sqlite3_open_v2 (null is a no-op) and is closed
        // once, here.
        unsafe { ffi::sqlite3_close(self.0) };
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Runs `sql` on database `db`, created if missing (tests make their databases so).
    pub(crate) fn exec(db: &Path, sql: &str) {
        let path = CString::new(db.as_os_str().as_bytes()).unwrap();
        let sql = CString::new(sql).unwrap();
        let mut conn = std::ptr::null_mut();
        // SAFETY: valid C strings and out-pointer; the connection is closed.
        unsafe {
            let flags = ffi::SQLITE_OPEN_READWRITE | ffi::SQLITE_OPEN_CREATE;
            assert_eq!(
                ffi::sqlite3_open_v2(path.as_ptr(), &mut conn, flags, std::ptr::null()),
                ffi::SQLITE_OK
            );
            let rc = ffi::sqlite3_exec(
                conn,
                sql.as_ptr(),
                None,
                std::ptr::null_mut(),
                std::ptr::null_mut(),
            );
            ffi::sqlite3_close(conn);
            assert_eq!(rc, ffi::SQLITE_OK);
        }
    }

    #[test]
    fn reads_first_values_with_bound_text() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/provider-db-{}",
            std::process::id()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("t.db");
        assert!(Db::open(&path).is_none(), "missing: not created");
        exec(
            &path,
            "CREATE TABLE t (k TEXT, v INTEGER); INSERT INTO t VALUES ('a''b', 7)",
        );
        let db = Db::open(&path).unwrap();
        assert_eq!(db.has_table("t"), Some(true));
        assert_eq!(db.has_table("u"), Some(false));
        assert_eq!(
            db.first("SELECT v FROM t WHERE k = ?1", &["a'b"]),
            Some(Some(7))
        );
        assert_eq!(db.first("SELECT v FROM t WHERE k = ?1", &["x"]), Some(None));
        assert_eq!(db.first("SELECT nope FROM t", &[]), None);
        drop(db);
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
