//! Installs and removes Droiduin's preinstalled system packages (`prefix::preinstalled`,
//! Calendar and Contacts Storage) in the prefix, only while an installed app needs them
//! (`prefix::preinstalled::needed`): each APK the framework directory ships (`priv-app/`,
//! built by `framework/res/build.sh`), installed by Droiduin's own installer when an app
//! needs it and it isn't installed or the installed copy differs (Droiduin was updated).
//! `install`, `run` and `setup` call [`ensure`]; one no app needs is removed there only while
//! it holds no data ([`holds_data`]), never the user's calendars or contacts. When the
//! uninstall of an app leaves one unneeded that holds data, [`released`] asks the user
//! whether to keep it. A framework directory without them (an older build) installs nothing.

use std::{
    ffi::CString,
    fs,
    io::{BufRead as _, IsTerminal as _, Write as _},
    os::unix::ffi::OsStrExt as _,
    path::Path,
};

use prefix::{
    Prefix,
    packages::{self, Package},
    preinstalled,
};

use crate::Result;

/// The databases and tables holding the user's data in each preinstalled package's
/// `databases/` dir.
const DATA: [(&str, &[(&str, &str)]); 2] = [
    (
        "com.android.providers.calendar",
        &[("calendar.db", "Calendars"), ("calendar.db", "Events")],
    ),
    (
        "com.android.providers.contacts",
        &[
            ("contacts2.db", "raw_contacts"),
            ("profile.db", "raw_contacts"),
            ("calllog.db", "calls"),
        ],
    ),
];

/// Installs the preinstalled packages an installed app (or the app about to run, which
/// requests `also`) needs and `prefix` lacks or has older copies of, from `framework`;
/// removes those no app needs that hold no data; then enables the login unit only while an
/// installed package receives `BOOT_COMPLETED` (`setup::sync_boot_unit`). Failures are
/// warnings: an app's start or install goes on without them.
pub(crate) fn ensure(prefix: &Prefix, framework: &Path, also: &[String]) {
    let installed = packages::read(&prefix.packages_list()).unwrap_or_default();
    for (package, apk) in preinstalled::PACKAGES {
        let present = installed
            .iter()
            .any(|p| p.name == package && preinstalled::is(&p.name, p.installer.as_deref()));
        let needed = preinstalled::needed_by(package, also)
            || preinstalled::needed(package, &installed, |p| uses(prefix, p));
        if !needed && (!present || holds_data(prefix, package)) {
            continue;
        }
        // One at a time: apps starting together would each try it.
        let _lock = match lock(prefix) {
            Ok(l) => l,
            Err(e) => {
                eprintln!("W/droiduin: {package}: {e}");
                continue;
            }
        };
        if !needed {
            if let Err(e) = remove(package) {
                eprintln!("W/droiduin: {package} not removed: {e}");
            }
            continue;
        }
        let source = framework.join(apk);
        let Ok(new) = fs::read(&source) else {
            continue;
        };
        if current(prefix, package, &new) {
            continue;
        }
        let (framework, source) = (framework.to_string_lossy(), source.to_string_lossy());
        let args = [
            "install",
            "--installer",
            preinstalled::INSTALLER,
            "--framework",
            &framework,
            &source,
        ];
        if let Err(e) = crate::install::cli(&args) {
            eprintln!("W/droiduin: {package} not installed: {e}");
        }
    }
    crate::setup::sync_boot_unit(prefix);
}

/// After the uninstall of an app that requested `app_uses`: each installed preinstalled
/// package it needed that no installed app needs now is removed when it holds no data; one
/// that holds data is kept or removed (with its data) as the user answers when stdin is a
/// terminal, else kept, with how to remove it (the hub asks in its own window).
pub(crate) fn released(prefix: &Prefix, app_uses: &[String]) -> Result<()> {
    let installed = packages::read(&prefix.packages_list())?;
    let unneeded = installed.iter().filter(|p| {
        preinstalled::is(&p.name, p.installer.as_deref())
            && preinstalled::needed_by(&p.name, app_uses)
            && !preinstalled::needed(&p.name, &installed, |p| uses(prefix, p))
    });
    for p in unneeded {
        if !holds_data(prefix, &p.name) {
            remove(&p.name)?;
            println!("Removed {}: no app uses it and it held no data", p.label);
            continue;
        }
        println!(
            "No installed app uses {} any more. {}",
            p.label,
            preinstalled::kept(prefix, &p.name, &p.label)
        );
        let stdin = std::io::stdin();
        if stdin.is_terminal() {
            print!("Keep it for apps you install later (k), or remove it and its data (r)? [k] ");
            std::io::stdout().flush()?;
            let mut answer = String::new();
            stdin.lock().read_line(&mut answer)?;
            if answer.trim().eq_ignore_ascii_case("r") {
                remove(&p.name)?;
                println!("Removed {} and its data", p.label);
                continue;
            }
        }
        println!(
            "Kept it. `droiduin uninstall {}` removes it and its data.",
            p.name
        );
    }
    Ok(())
}

/// Whether an installed app needs preinstalled package `package` (its uninstall is refused
/// then).
pub(crate) fn needed(prefix: &Prefix, package: &str) -> Result<bool> {
    let installed = packages::read(&prefix.packages_list())?;
    Ok(preinstalled::needed(package, &installed, |p| {
        uses(prefix, p)
    }))
}

/// Removes preinstalled package `package` and its data (`droiduin uninstall`, which stops it
/// first).
fn remove(package: &str) -> Result<()> {
    crate::install::cli(&["uninstall", package])
}

/// The permissions installed package `p` requests (its component index).
fn uses(prefix: &Prefix, p: &Package) -> Vec<String> {
    system::index::Index::read(&prefix.app_dir(&p.name)).uses
}

/// The lock that keeps installs and removals of preinstalled packages one at a time.
fn lock(prefix: &Prefix) -> Result<fs::File> {
    let dir = prefix.root.join("data/system");
    fs::create_dir_all(&dir)?;
    let file = fs::File::create(dir.join(".preinstalled.lock"))?;
    file.lock()?;
    Ok(file)
}

/// Whether `package` is installed by Droiduin's installer from APK bytes `apk`.
fn current(prefix: &Prefix, package: &str, apk: &[u8]) -> bool {
    let listed = packages::read(&prefix.packages_list())
        .unwrap_or_default()
        .iter()
        .any(|p| p.name == package && preinstalled::is(&p.name, p.installer.as_deref()));
    listed && fs::read(prefix.app_dir(package).join("base.apk")).is_ok_and(|b| b == apk)
}

/// Whether preinstalled package `package` holds the user's data: a row in one of its data
/// tables ([`DATA`]), or a database that can't be read (kept, to be safe).
fn holds_data(prefix: &Prefix, package: &str) -> bool {
    let dir = prefix.data_dir(package).join("databases");
    DATA.iter()
        .filter(|(p, _)| *p == package)
        .flat_map(|(_, tables)| tables.iter())
        .any(|(db, table)| has_rows(&dir.join(db), table) != Some(false))
}

/// Whether table `table` of database `db` has a row: `Some(false)` also without the file or
/// the table, `None` when it can't be read.
fn has_rows(db: &Path, table: &str) -> Option<bool> {
    use libsqlite3_sys as ffi;
    if !db.exists() {
        return Some(false);
    }
    let path = CString::new(db.as_os_str().as_bytes()).ok()?;
    let mut conn = std::ptr::null_mut();
    // SAFETY: `path` is a valid C string and `conn` an out-pointer; the connection, even a
    // failed open's, is closed below.
    let opened = unsafe {
        ffi::sqlite3_open_v2(
            path.as_ptr(),
            &mut conn,
            ffi::SQLITE_OPEN_READONLY,
            std::ptr::null(),
        )
    };
    let found = (opened == ffi::SQLITE_OK)
        .then(|| {
            // The table is one of [`DATA`]'s names: no quoting needed.
            let exists =
                format!("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '{table}'");
            match row(conn, &exists)? {
                false => Some(false),
                true => row(conn, &format!("SELECT 1 FROM {table} LIMIT 1")),
            }
        })
        .flatten();
    // SAFETY: `conn` came from sqlite3_open_v2 (null is a no-op) and is closed once.
    unsafe { ffi::sqlite3_close(conn) };
    found
}

/// Whether query `sql` on `conn` returns a row; `None` on an error.
fn row(conn: *mut libsqlite3_sys::sqlite3, sql: &str) -> Option<bool> {
    use libsqlite3_sys as ffi;
    let sql = CString::new(sql).ok()?;
    let mut stmt = std::ptr::null_mut();
    // SAFETY: `conn` is an open connection, `sql` a valid C string and `stmt` an out-pointer;
    // the statement is finalized below.
    unsafe {
        if ffi::sqlite3_prepare_v2(conn, sql.as_ptr(), -1, &mut stmt, std::ptr::null_mut())
            != ffi::SQLITE_OK
        {
            ffi::sqlite3_finalize(stmt);
            return None;
        }
        let rc = ffi::sqlite3_step(stmt);
        ffi::sqlite3_finalize(stmt);
        match rc {
            ffi::SQLITE_ROW => Some(true),
            ffi::SQLITE_DONE => Some(false),
            _ => None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Runs `sql` on database `db`, created if missing.
    fn exec(db: &Path, sql: &std::ffi::CStr) {
        use libsqlite3_sys as ffi;
        let path = CString::new(db.as_os_str().as_bytes()).unwrap();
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
    fn holds_data_only_with_rows() {
        // Under target/, never /tmp.
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/preinstalled-{}",
            std::process::id()
        ));
        let prefix = Prefix { root: root.clone() };
        let calendar = preinstalled::PACKAGES[0].0;
        assert!(!holds_data(&prefix, calendar), "no database");
        let dbs = prefix.data_dir(calendar).join("databases");
        fs::create_dir_all(&dbs).unwrap();
        let db = dbs.join("calendar.db");
        exec(&db, c"CREATE TABLE Calendars (_id INTEGER)");
        assert!(!holds_data(&prefix, calendar), "no Events table");
        exec(&db, c"CREATE TABLE Events (_id INTEGER)");
        assert!(!holds_data(&prefix, calendar), "empty tables");
        exec(&db, c"INSERT INTO Events VALUES (1)");
        assert!(holds_data(&prefix, calendar), "an event");
        fs::write(&db, b"not a database").unwrap();
        assert!(holds_data(&prefix, calendar), "unreadable: kept");
        fs::remove_dir_all(&root).unwrap();
    }
}
