//! `droiduin calendar`, `droiduin contacts`, `droiduin call-log`: an app's two stores of a
//! group with a store of Droiduin's own (`settings::Group::has_private_store`). Allowed it,
//! an app uses the store every allowed app shares (Calendar or Contacts Storage,
//! `prefix::preinstalled`); allowed it privately, a store of its own in its data dir
//! (`PrivateStore` of `framework/calendar-provider` or `framework/contacts-provider`, run in
//! its process by `droiduin.app.PrivateStores`). Switching answers switches stores and moves
//! nothing; this moves the app's data, as the user asks in the hub.
//!
//! `droiduin <store> <package>` prints what there is to move (read-only, from the databases):
//! `shared <counts>`, the app's data in the shared store, then `private <counts>`, everything
//! its private store holds ([`Store`] says what each count counts). The app's data in a shared
//! store is that of the accounts its records give the app (`AccountOwners`); the call log has
//! no owners, so all of it. Rows deleted and waiting for a sync don't count.
//!
//! `droiduin <store> move <package> private|shared` moves it: it force stops the app, marks it
//! moving (`moving` in `permissions.toml`, which lets it reach the shared store whatever its
//! answer), and runs it as `droiduin run --store-move <group> private|shared`, whose launcher
//! runs none of the app's code: it copies the data through both providers, then deletes the
//! originals (`StoreMove` of each provider), and prints what moved. The mark goes either way.

use std::{
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

use prefix::{Prefix, packages, preinstalled};
use settings::Group;

use crate::{Result, manifest, provider_db::Db};

/// A store an app may have privately.
struct Store {
    /// Its command (`droiduin calendar`).
    command: &'static str,
    group: Group,
    /// The preinstalled package serving the shared store.
    package: &'static str,
    /// Its database, in the shared package's `databases/` and in the private store's `dir`.
    db: &'static str,
    /// The private store's directory in the app's data dir (`droiduin.app.PrivateStores`).
    dir: &'static str,
    /// What it holds, for "nothing to move".
    noun: &'static str,
    /// The counts of the app's data in the shared store, `?1` its package.
    shared: &'static [&'static str],
    /// The counts of the private store.
    private: &'static [&'static str],
}

/// Calendars and their events.
const CALENDAR: Store = Store {
    command: "calendar",
    group: Group::Calendar,
    package: "com.android.providers.calendar",
    db: "calendar.db",
    dir: "droiduin-calendar",
    noun: "calendars",
    shared: &[
        "SELECT COUNT(*) FROM Calendars c JOIN DroiduinAccountOwners o \
         USING (account_name, account_type) WHERE o.package = ?1",
        "SELECT COUNT(*) FROM Events e JOIN Calendars c ON e.calendar_id = c._id \
         JOIN DroiduinAccountOwners o USING (account_name, account_type) \
         WHERE o.package = ?1 AND e.deleted = 0",
    ],
    private: &[
        "SELECT COUNT(*) FROM Calendars",
        "SELECT COUNT(*) FROM Events WHERE deleted = 0",
    ],
};

/// Contacts (raw contacts: each account's own) and groups.
const CONTACTS: Store = Store {
    command: "contacts",
    group: Group::Contacts,
    package: "com.android.providers.contacts",
    db: "contacts2.db",
    dir: "droiduin-contacts",
    noun: "contacts",
    shared: &[
        "SELECT COUNT(*) FROM raw_contacts r JOIN accounts a ON r.account_id = a._id \
         JOIN DroiduinAccountOwners o ON o.account_name = a.account_name \
         AND o.account_type = a.account_type WHERE o.package = ?1 AND r.deleted = 0",
        "SELECT COUNT(*) FROM groups g JOIN accounts a ON g.account_id = a._id \
         JOIN DroiduinAccountOwners o ON o.account_name = a.account_name \
         AND o.account_type = a.account_type WHERE o.package = ?1 AND g.deleted = 0",
    ],
    private: &[
        "SELECT COUNT(*) FROM raw_contacts WHERE deleted = 0",
        "SELECT COUNT(*) FROM groups WHERE deleted = 0",
    ],
};

/// Calls: the shared call log has no owners, so it moves as a whole.
const CALL_LOG: Store = Store {
    command: "call-log",
    group: Group::CallLog,
    package: "com.android.providers.contacts",
    db: "calllog.db",
    dir: "droiduin-contacts",
    noun: "calls",
    shared: &["SELECT COUNT(*) FROM calls"],
    private: &["SELECT COUNT(*) FROM calls"],
};

const STORES: [&Store; 3] = [&CALENDAR, &CONTACTS, &CALL_LOG];

/// Whether `command` is one of the stores' commands.
pub fn is_command(command: &str) -> bool {
    STORES.iter().any(|s| s.command == command)
}

/// `droiduin <command> <args>`, `command` one of [`is_command`]'s.
pub fn run(command: &str, args: &[String]) -> Result<()> {
    let store = STORES
        .into_iter()
        .find(|s| s.command == command)
        .ok_or("no such store")?;
    let usage = || {
        format!(
            "usage:\n  droiduin {command} <package>\n  droiduin {command} move [--framework <dir>] <package> private|shared"
        )
    };
    match args {
        [package] => {
            let prefix = Prefix::from_env()?;
            check(&prefix, store, package)?;
            let line = |counts: Vec<i64>| {
                counts
                    .iter()
                    .map(i64::to_string)
                    .collect::<Vec<_>>()
                    .join(" ")
            };
            println!(
                "shared {}\nprivate {}",
                line(shared_counts(&prefix, store, package)),
                line(private_counts(&prefix, store, package))
            );
            Ok(())
        }
        [cmd, rest @ ..] if cmd == "move" => {
            let (framework, rest) = match rest {
                [flag, dir, rest @ ..] if flag == "--framework" => (Some(dir.as_str()), rest),
                _ => (None, rest),
            };
            let [package, to] = rest else {
                return Err(usage().into());
            };
            let to_private = match to.as_str() {
                "private" => true,
                "shared" => false,
                _ => return Err(usage().into()),
            };
            move_data(
                &Prefix::from_env()?,
                store,
                framework.map(Path::new),
                package,
                to_private,
            )
        }
        _ => Err(usage().into()),
    }
}

/// Refuses what isn't an installed app using `store`.
fn check(prefix: &Prefix, store: &Store, package: &str) -> Result<()> {
    if !manifest::is_valid_package(package) {
        return Err(format!("{package}: not a package name").into());
    }
    let installed = packages::read(&prefix.packages_list())?;
    if !installed.iter().any(|p| p.name == package) || preinstalled::is_reserved(package) {
        return Err(format!("{package}: not installed").into());
    }
    let uses = system::index::Index::read(&prefix.app_dir(package)).uses;
    if !uses.iter().any(|u| Group::store_of(u) == Some(store.group)) {
        return Err(format!("{package} doesn't use its {}", store.noun).into());
    }
    Ok(())
}

/// `queries`' counts on database `path`, `package` their `?1`; zeros without the database or
/// a table (the provider hasn't made it yet).
fn counts(path: &Path, queries: &[&str], package: &str) -> Vec<i64> {
    let db = path.exists().then(|| Db::open(path)).flatten();
    queries
        .iter()
        .map(|q| {
            let args: &[&str] = if q.contains("?1") { &[package] } else { &[] };
            db.as_ref()
                .and_then(|db| db.first(q, args))
                .flatten()
                .unwrap_or(0)
        })
        .collect()
}

/// The app's data in the shared store.
fn shared_counts(prefix: &Prefix, store: &Store, package: &str) -> Vec<i64> {
    let path = prefix
        .data_dir(store.package)
        .join("databases")
        .join(store.db);
    counts(&path, store.shared, package)
}

/// What the app's private store holds.
fn private_counts(prefix: &Prefix, store: &Store, package: &str) -> Vec<i64> {
    counts(&private_db(prefix, store, package), store.private, package)
}

fn private_db(prefix: &Prefix, store: &Store, package: &str) -> PathBuf {
    prefix.data_dir(package).join(store.dir).join(store.db)
}

/// Moves `package`'s data of `store` to its private store (`to_private`) or the shared one,
/// with the app stopped (see the module docs).
fn move_data(
    prefix: &Prefix,
    store: &Store,
    framework: Option<&Path>,
    package: &str,
    to_private: bool,
) -> Result<()> {
    check(prefix, store, package)?;
    let from = match to_private {
        true => shared_counts(prefix, store, package),
        false => private_counts(prefix, store, package),
    };
    if from.first().is_none_or(|&n| n == 0) {
        println!("Nothing to move: {package} has no {} there", store.noun);
        return Ok(());
    }
    let framework_dir = prefix.framework_dir(framework)?;
    // Moving to it, or from it while no app is allowed it: it may not be installed yet.
    crate::preinstalled::install_storage(prefix, &framework_dir, store.package)?;
    crate::stop::force_stop(prefix, package)?;
    let permissions = settings::permissions_path(&prefix.root);
    let mark = |on: bool| {
        settings::update_permissions(&permissions, |p| {
            let moving = &mut p.apps.entry(package.to_owned()).or_default().moving;
            moving.retain(|&g| g != store.group);
            if on {
                moving.push(store.group);
            }
        })
    };
    mark(true)?;
    let mut run = Command::new(crate::self_exe()?);
    run.args(["run", "--store-move", store.group.key()])
        .arg(if to_private { "private" } else { "shared" });
    if let Some(dir) = framework {
        run.arg("--framework").arg(dir);
    }
    let result = run
        .arg(package)
        .env_remove("WAYLAND_DISPLAY")
        .env_remove("DISPLAY")
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .output();
    mark(false)?;
    let output = result?;
    let said = String::from_utf8_lossy(&output.stdout);
    let said = said.trim();
    if !output.status.success() {
        return Err(match said.is_empty() {
            true => format!(
                "moving {package}'s {} failed ({})",
                store.noun, output.status
            ),
            false => said.to_owned(),
        }
        .into());
    }
    println!("{said}");
    // An emptied storage no app is allowed goes, as at an app's start.
    crate::preinstalled::ensure(prefix, &framework_dir, &[]);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::provider_db::tests::exec;

    fn test_prefix(name: &str) -> Prefix {
        Prefix {
            root: Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
                "../../target/droiduin-tests/private-stores-{name}-{}",
                std::process::id()
            )),
        }
    }

    /// The shared database of `store`, made with `sql`.
    fn shared_db(prefix: &Prefix, store: &Store, sql: &str) {
        let dir = prefix.data_dir(store.package).join("databases");
        std::fs::create_dir_all(&dir).unwrap();
        exec(&dir.join(store.db), sql);
    }

    fn private_store(prefix: &Prefix, store: &Store, package: &str, sql: &str) {
        let db = private_db(prefix, store, package);
        std::fs::create_dir_all(db.parent().unwrap()).unwrap();
        exec(&db, sql);
    }

    #[test]
    fn counts_the_apps_own_calendars_in_each_store() {
        let prefix = test_prefix("calendar");
        assert_eq!(shared_counts(&prefix, &CALENDAR, "a.b"), [0, 0]);
        assert_eq!(private_counts(&prefix, &CALENDAR, "a.b"), [0, 0]);
        let schema = "CREATE TABLE Calendars (_id INTEGER PRIMARY KEY, account_name TEXT, \
                      account_type TEXT); \
                      CREATE TABLE Events (_id INTEGER PRIMARY KEY, calendar_id INTEGER, \
                      deleted INTEGER);";
        shared_db(&prefix, &CALENDAR, schema);
        // No owner table yet (Calendar Storage hasn't run since): nothing to move.
        assert_eq!(shared_counts(&prefix, &CALENDAR, "a.b"), [0, 0]);
        shared_db(
            &prefix,
            &CALENDAR,
            "CREATE TABLE DroiduinAccountOwners (account_name TEXT, account_type TEXT, \
             package TEXT); \
             INSERT INTO DroiduinAccountOwners VALUES ('Local', 'LOCAL', 'a.b'), \
             ('x@y', 'org.y', 'c.d'); \
             INSERT INTO Calendars VALUES (1, 'Local', 'LOCAL'), (2, 'Local', 'LOCAL'), \
             (3, 'x@y', 'org.y'), (4, 'Other', 'LOCAL'); \
             INSERT INTO Events VALUES (1, 1, 0), (2, 2, 0), (3, 2, 1), (4, 3, 0), (5, 4, 0);",
        );
        assert_eq!(shared_counts(&prefix, &CALENDAR, "a.b"), [2, 2]);
        assert_eq!(shared_counts(&prefix, &CALENDAR, "c.d"), [1, 1]);
        private_store(
            &prefix,
            &CALENDAR,
            "a.b",
            &format!(
                "{schema} INSERT INTO Calendars VALUES (1, 'Mine', 'LOCAL'); \
                 INSERT INTO Events VALUES (1, 1, 0), (2, 1, 0), (3, 1, 1);"
            ),
        );
        assert_eq!(private_counts(&prefix, &CALENDAR, "a.b"), [1, 2]);
        std::fs::remove_dir_all(&prefix.root).unwrap();
    }

    #[test]
    fn counts_the_apps_own_contacts_and_the_whole_call_log() {
        let prefix = test_prefix("contacts");
        let schema = "CREATE TABLE accounts (_id INTEGER PRIMARY KEY, account_name TEXT, \
                      account_type TEXT, data_set TEXT); \
                      CREATE TABLE raw_contacts (_id INTEGER PRIMARY KEY, account_id INTEGER, \
                      deleted INTEGER); \
                      CREATE TABLE groups (_id INTEGER PRIMARY KEY, account_id INTEGER, \
                      deleted INTEGER);";
        shared_db(
            &prefix,
            &CONTACTS,
            &format!(
                "{schema} CREATE TABLE DroiduinAccountOwners (account_name TEXT, \
                 account_type TEXT, package TEXT); \
                 INSERT INTO DroiduinAccountOwners VALUES ('Me', 'a.b', 'a.b'), \
                 ('You', 'c.d', 'c.d'); \
                 INSERT INTO accounts VALUES (1, 'Me', 'a.b', NULL), (2, 'You', 'c.d', NULL), \
                 (3, NULL, NULL, NULL); \
                 INSERT INTO raw_contacts VALUES (1, 1, 0), (2, 1, 0), (3, 1, 1), (4, 2, 0), \
                 (5, 3, 0); \
                 INSERT INTO groups VALUES (1, 1, 0), (2, 2, 0);"
            ),
        );
        // The device's own (no account) contacts belong to no app.
        assert_eq!(shared_counts(&prefix, &CONTACTS, "a.b"), [2, 1]);
        assert_eq!(shared_counts(&prefix, &CONTACTS, "c.d"), [1, 1]);
        private_store(
            &prefix,
            &CONTACTS,
            "a.b",
            &format!("{schema} INSERT INTO raw_contacts VALUES (1, 1, 0), (2, 1, 1);"),
        );
        assert_eq!(private_counts(&prefix, &CONTACTS, "a.b"), [1, 0]);
        // The call log has no owners: all of it is the app's to move.
        assert_eq!(shared_counts(&prefix, &CALL_LOG, "a.b"), [0]);
        shared_db(
            &prefix,
            &CALL_LOG,
            "CREATE TABLE calls (_id INTEGER PRIMARY KEY); INSERT INTO calls VALUES (1), (2);",
        );
        assert_eq!(shared_counts(&prefix, &CALL_LOG, "a.b"), [2]);
        // Beside the private contacts.
        private_store(
            &prefix,
            &CALL_LOG,
            "a.b",
            "CREATE TABLE calls (_id INTEGER);",
        );
        assert_eq!(private_counts(&prefix, &CALL_LOG, "a.b"), [0]);
        assert_eq!(
            private_db(&prefix, &CALL_LOG, "a.b").parent(),
            private_db(&prefix, &CONTACTS, "a.b").parent()
        );
        std::fs::remove_dir_all(&prefix.root).unwrap();
    }
}
