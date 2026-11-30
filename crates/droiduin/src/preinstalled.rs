//! Installs and removes Droiduin's preinstalled system packages (`prefix::preinstalled`,
//! Calendar and Contacts Storage) in the prefix, only while an installed app needs them
//! (`prefix::preinstalled::needed`, counting only the permissions that reach a shared store:
//! an app allowed its calendar, contacts or call log privately has a store of its own,
//! `PrivateStore` of `framework/calendar-provider` or `framework/contacts-provider`, and needs
//! no Calendar or Contacts Storage for it): each APK the framework directory ships (`priv-app/`,
//! built by `framework/res/build.sh`), installed by Droiduin's own installer when an app
//! needs it and it isn't installed or the installed copy differs (Droiduin was updated).
//! `install`, `run` and `setup` call [`ensure`]; one no app needs is removed there only while
//! it holds no data ([`holds_data`]), never the user's calendars or contacts. When the
//! uninstall of an app leaves one unneeded that holds data, [`released`] asks the user
//! whether to keep it. A framework directory without them (an older build) installs nothing.

use std::{
    fs,
    io::{BufRead as _, IsTerminal as _, Write as _},
    path::Path,
};

use prefix::{
    Prefix,
    packages::{self, Package},
    preinstalled,
};

use crate::{Result, provider_db::Db};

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

/// Installs the preinstalled packages an installed app (or the app about to run, whose
/// permissions reaching a shared store are `also`, [`shared_uses`]) needs and `prefix` lacks or has older copies of, from `framework`;
/// removes those no app needs that hold no data; then enables the login unit only while an
/// installed package receives `BOOT_COMPLETED` (`setup::sync_boot_unit`). Failures are
/// warnings: an app's start or install goes on without them.
pub(crate) fn ensure(prefix: &Prefix, framework: &Path, also: &[String]) {
    let installed = packages::read(&prefix.packages_list()).unwrap_or_default();
    let permissions = user_permissions(prefix);
    for (package, apk) in preinstalled::PACKAGES {
        let present = installed
            .iter()
            .any(|p| p.name == package && preinstalled::is(&p.name, p.installer.as_deref()));
        let needed = preinstalled::needed_by(package, also)
            || preinstalled::needed(package, &installed, |p| uses(prefix, &permissions, p));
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
        if let Err(e) = install(prefix, framework, package, apk) {
            eprintln!("W/droiduin: {package} not installed: {e}");
        }
    }
    crate::setup::sync_boot_unit(prefix);
}

/// Installs preinstalled package `package` from `framework` (its APK there `apk`) unless the
/// prefix has this copy already; a framework directory without it installs nothing.
fn install(prefix: &Prefix, framework: &Path, package: &str, apk: &str) -> Result<()> {
    let source = framework.join(apk);
    let Ok(new) = fs::read(&source) else {
        return Ok(());
    };
    if current(prefix, package, &new) {
        return Ok(());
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
    crate::install::cli(&args)
}

/// Installs preinstalled package `package` (Calendar or Contacts Storage) now, whether an app
/// is allowed it yet or not: moving an app's data into it (`crate::private_stores`). Then
/// `ensure` keeps it while it holds that data.
pub(crate) fn install_storage(prefix: &Prefix, framework: &Path, package: &str) -> Result<()> {
    let Some(&(package, apk)) = preinstalled::PACKAGES.iter().find(|(p, _)| *p == package) else {
        return Err(format!("{package} is no preinstalled package").into());
    };
    let _lock = lock(prefix)?;
    install(prefix, framework, package, apk)?;
    match current(prefix, package, &fs::read(framework.join(apk))?) {
        true => Ok(()),
        false => Err(format!("{package} is not installed").into()),
    }
}

/// After the uninstall of an app whose permissions reaching a shared store were `app_uses`
/// ([`shared_uses`], taken before its answers went): each installed preinstalled package it
/// needed that no installed app needs now is removed when it holds no data; one
/// that holds data is kept or removed (with its data) as the user answers when stdin is a
/// terminal, else kept, with how to remove it (the hub asks in its own window).
pub(crate) fn released(prefix: &Prefix, app_uses: &[String]) -> Result<()> {
    let installed = packages::read(&prefix.packages_list())?;
    let permissions = user_permissions(prefix);
    let unneeded = installed.iter().filter(|p| {
        preinstalled::is(&p.name, p.installer.as_deref())
            && preinstalled::needed_by(&p.name, app_uses)
            && !preinstalled::needed(&p.name, &installed, |p| uses(prefix, &permissions, p))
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
    let permissions = user_permissions(prefix);
    Ok(preinstalled::needed(package, &installed, |p| {
        uses(prefix, &permissions, p)
    }))
}

/// Removes preinstalled package `package` and its data (`droiduin uninstall`, which stops it
/// first).
fn remove(package: &str) -> Result<()> {
    crate::install::cli(&["uninstall", package])
}

/// The permissions installed package `p` requests (its component index) that reach a shared
/// store, as the user's `permissions` answer.
fn uses(prefix: &Prefix, permissions: &settings::Permissions, p: &Package) -> Vec<String> {
    permissions.shared_store_uses(
        &p.name,
        system::index::Index::read(&prefix.app_dir(&p.name)).uses,
    )
}

/// Of the permissions `uses` that `package` requests, those reaching a shared store, as the
/// user answers now (`Permissions::shared_store_uses`).
pub(crate) fn shared_uses(prefix: &Prefix, package: &str, uses: Vec<String>) -> Vec<String> {
    user_permissions(prefix).shared_store_uses(package, uses)
}

/// The prefix's permission answers (none when unreadable).
fn user_permissions(prefix: &Prefix) -> settings::Permissions {
    settings::Permissions::load(&settings::permissions_path(&prefix.root)).unwrap_or_default()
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
    if !db.exists() {
        return Some(false);
    }
    let db = Db::open(db)?;
    if !db.has_table(table)? {
        return Some(false);
    }
    // The table is one of [`DATA`]'s names: no quoting needed.
    Some(
        db.first(&format!("SELECT 1 FROM {table} LIMIT 1"), &[])?
            .is_some(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::provider_db::tests::exec;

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
        exec(&db, "CREATE TABLE Calendars (_id INTEGER)");
        assert!(!holds_data(&prefix, calendar), "no Events table");
        exec(&db, "CREATE TABLE Events (_id INTEGER)");
        assert!(!holds_data(&prefix, calendar), "empty tables");
        exec(&db, "INSERT INTO Events VALUES (1)");
        assert!(holds_data(&prefix, calendar), "an event");
        fs::write(&db, b"not a database").unwrap();
        assert!(holds_data(&prefix, calendar), "unreadable: kept");
        fs::remove_dir_all(&root).unwrap();
    }
}
