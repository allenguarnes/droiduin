//! `droiduin calendar`: an app's two calendar stores. Allowed its calendar, an app uses the
//! store every allowed app shares (Calendar Storage, `prefix::preinstalled`); allowed it
//! privately, a store of its own in its data dir (`PrivateStore` in
//! `framework/calendar-provider`, run in its process by `droiduin.app.PrivateCalendar`).
//! Switching answers switches stores and moves nothing; this moves the app's calendars, as
//! the user asks in the hub.
//!
//! `droiduin calendar <package>` prints what there is to move (read-only, from the
//! databases): `shared <calendars> <events>`, the app's calendars in the shared store (those
//! of the accounts its records give the app: `AccountOwners`) and their events, then
//! `private <calendars> <events>`, everything its private store holds. Deleted events
//! waiting for a sync don't count.
//!
//! `droiduin calendar move <package> private|shared` moves them: it force stops the app,
//! marks it moving (`moving_calendars` in `permissions.toml`, which lets it reach the shared
//! store whatever its answer), and runs it as `droiduin run --calendar-move`, whose launcher
//! runs none of the app's code: it copies the calendars through both providers, then deletes
//! the originals (`StoreMove`), and prints what moved. The mark goes either way.

use std::{
    path::{Path, PathBuf},
    process::{Command, Stdio},
};

use prefix::{Prefix, packages, preinstalled};

use crate::{Result, manifest, provider_db::Db};

const USAGE: &str = "usage:
  droiduin calendar <package>
  droiduin calendar move [--framework <dir>] <package> private|shared";

/// The private store's directory in an app's data dir (`droiduin.app.PrivateCalendar.DIR`).
const PRIVATE_DIR: &str = "droiduin-calendar";
/// The shared store's table of account owners (`AccountOwners.TABLE`).
const OWNERS: &str = "DroiduinAccountOwners";

pub fn run(args: &[String]) -> Result<()> {
    match args {
        [package] => {
            let prefix = Prefix::from_env()?;
            check(&prefix, package)?;
            let (shared, own) = (
                shared_counts(&prefix, package),
                private_counts(&prefix, package),
            );
            println!(
                "shared {} {}\nprivate {} {}",
                shared.0, shared.1, own.0, own.1
            );
            Ok(())
        }
        [cmd, rest @ ..] if cmd == "move" => {
            let (framework, rest) = match rest {
                [flag, dir, rest @ ..] if flag == "--framework" => (Some(dir.as_str()), rest),
                _ => (None, rest),
            };
            let [package, to] = rest else {
                return Err(USAGE.into());
            };
            let to_private = match to.as_str() {
                "private" => true,
                "shared" => false,
                _ => return Err(USAGE.into()),
            };
            move_calendars(
                &Prefix::from_env()?,
                framework.map(Path::new),
                package,
                to_private,
            )
        }
        _ => Err(USAGE.into()),
    }
}

/// Refuses what isn't an installed app asking for the calendar.
fn check(prefix: &Prefix, package: &str) -> Result<()> {
    if !manifest::is_valid_package(package) {
        return Err(format!("{package}: not a package name").into());
    }
    let installed = packages::read(&prefix.packages_list())?;
    if !installed.iter().any(|p| p.name == package) || preinstalled::is_reserved(package) {
        return Err(format!("{package}: not installed").into());
    }
    let uses = system::index::Index::read(&prefix.app_dir(package)).uses;
    if !uses
        .iter()
        .any(|u| settings::Group::of(u) == Some(settings::Group::Calendar))
    {
        return Err(format!("{package} doesn't use the calendar").into());
    }
    Ok(())
}

/// The app's calendars in the shared store and their events.
fn shared_counts(prefix: &Prefix, package: &str) -> (i64, i64) {
    let path = prefix
        .data_dir(preinstalled::PACKAGES[0].0)
        .join("databases/calendar.db");
    let Some(db) = path.exists().then(|| Db::open(&path)).flatten() else {
        return (0, 0);
    };
    if db.has_table(OWNERS) != Some(true) {
        return (0, 0);
    }
    let owned = format!(
        "Calendars c JOIN {OWNERS} o USING (account_name, account_type) WHERE o.package = ?1"
    );
    let calendars = db.first(&format!("SELECT COUNT(*) FROM {owned}"), &[package]);
    let events = db.first(
        &format!(
            "SELECT COUNT(*) FROM Events e JOIN {owned} AND e.calendar_id = c._id \
             AND e.deleted = 0"
        ),
        &[package],
    );
    (
        calendars.flatten().unwrap_or(0),
        events.flatten().unwrap_or(0),
    )
}

/// The calendars and events of the app's private store.
fn private_counts(prefix: &Prefix, package: &str) -> (i64, i64) {
    let path = private_db(prefix, package);
    let Some(db) = path.exists().then(|| Db::open(&path)).flatten() else {
        return (0, 0);
    };
    let count = |sql| db.first(sql, &[]).flatten().unwrap_or(0);
    (
        count("SELECT COUNT(*) FROM Calendars"),
        count("SELECT COUNT(*) FROM Events WHERE deleted = 0"),
    )
}

fn private_db(prefix: &Prefix, package: &str) -> PathBuf {
    prefix
        .data_dir(package)
        .join(PRIVATE_DIR)
        .join("calendar.db")
}

/// Moves `package`'s calendars to its private store (`to_private`) or the shared one, with the
/// app stopped (see the module docs).
fn move_calendars(
    prefix: &Prefix,
    framework: Option<&Path>,
    package: &str,
    to_private: bool,
) -> Result<()> {
    check(prefix, package)?;
    let (calendars, _) = match to_private {
        true => shared_counts(prefix, package),
        false => private_counts(prefix, package),
    };
    if calendars == 0 {
        println!("Nothing to move: {package} has no calendars there");
        return Ok(());
    }
    let framework_dir = prefix.framework_dir(framework)?;
    // Moving to it, or from it while no app is allowed it: it may not be installed yet.
    crate::preinstalled::install_calendar_storage(prefix, &framework_dir)?;
    crate::stop::force_stop(prefix, package)?;
    let permissions = settings::permissions_path(&prefix.root);
    let mark = |on: bool| {
        settings::update_permissions(&permissions, |p| {
            p.apps
                .entry(package.to_owned())
                .or_default()
                .moving_calendars = on
        })
    };
    mark(true)?;
    let mut run = Command::new(crate::self_exe()?);
    run.args(["run", "--calendar-move"])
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
            true => format!("moving {package}'s calendars failed ({})", output.status),
            false => said.to_owned(),
        }
        .into());
    }
    println!("{said}");
    // An emptied Calendar Storage no app is allowed goes, as at an app's start.
    crate::preinstalled::ensure(prefix, &framework_dir, &[]);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::provider_db::tests::exec;

    #[test]
    fn counts_the_apps_own_calendars_in_each_store() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/calendar-stores-{}",
            std::process::id()
        ));
        let prefix = Prefix { root: root.clone() };
        assert_eq!(shared_counts(&prefix, "a.b"), (0, 0));
        assert_eq!(private_counts(&prefix, "a.b"), (0, 0));
        let shared = prefix
            .data_dir(preinstalled::PACKAGES[0].0)
            .join("databases");
        std::fs::create_dir_all(&shared).unwrap();
        let schema = "CREATE TABLE Calendars (_id INTEGER PRIMARY KEY, account_name TEXT, \
                      account_type TEXT); \
                      CREATE TABLE Events (_id INTEGER PRIMARY KEY, calendar_id INTEGER, \
                      deleted INTEGER);";
        exec(&shared.join("calendar.db"), schema);
        // No owner table yet (Calendar Storage hasn't run since): nothing to move.
        assert_eq!(shared_counts(&prefix, "a.b"), (0, 0));
        exec(
            &shared.join("calendar.db"),
            "CREATE TABLE DroiduinAccountOwners (account_name TEXT, account_type TEXT, \
             package TEXT); \
             INSERT INTO DroiduinAccountOwners VALUES ('Local', 'LOCAL', 'a.b'), \
             ('x@y', 'org.y', 'c.d'); \
             INSERT INTO Calendars VALUES (1, 'Local', 'LOCAL'), (2, 'Local', 'LOCAL'), \
             (3, 'x@y', 'org.y'), (4, 'Other', 'LOCAL'); \
             INSERT INTO Events VALUES (1, 1, 0), (2, 2, 0), (3, 2, 1), (4, 3, 0), (5, 4, 0);",
        );
        assert_eq!(shared_counts(&prefix, "a.b"), (2, 2));
        assert_eq!(shared_counts(&prefix, "c.d"), (1, 1));
        let own = private_db(&prefix, "a.b");
        std::fs::create_dir_all(own.parent().unwrap()).unwrap();
        exec(
            &own,
            &format!(
                "{schema} INSERT INTO Calendars VALUES (1, 'Mine', 'LOCAL'); \
                 INSERT INTO Events VALUES (1, 1, 0), (2, 1, 0), (3, 1, 1);"
            ),
        );
        assert_eq!(private_counts(&prefix, "a.b"), (1, 2));
        std::fs::remove_dir_all(&root).unwrap();
    }
}
