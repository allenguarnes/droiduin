//! The apps' logs in `log/`: `<pkg>.log`, the output of the app's last run started with
//! `run --log`, and `<pkg>.log.1` and `<pkg>.log.2`, the two runs before. They are private
//! to the user: the directory is `0700` and every file `0600`, whatever the umask, since an
//! app's log can say what the app did (and, before redaction, carried sign-in tokens).
//!
//! Retention: a run keeps [`KEPT_RUNS`] earlier logs, and no log older than [`MAX_AGE`] (by
//! modification time) stays: [`rotate`] applies both to one app's logs as a run starts, and
//! [`tidy`] to the whole directory (`droiduin setup`). An app's logs go with it: [`remove`]
//! on uninstall, and when its data is cleared (`Prefix::clear_data`).
//!
//! `<pkg>.crash.txt` ([`crash_report`]) is the JVM's report of the app's last native crash
//! (its `hs_err` file: the faulting frame, threads, registers, memory map), moved here when
//! the run ends ([`keep_crash_report`]). A later crash replaces it; it goes with the logs, by
//! age and with the app. No package's log or report can take another's name: logs end in
//! `.log` or `.log.<n>`.
//!
//! The broker's `droiduin-system.log` lives here too and gets the same permissions.

use std::{
    fs, io,
    os::unix::fs::{DirBuilderExt as _, OpenOptionsExt as _, PermissionsExt as _},
    path::{Path, PathBuf},
    time::{Duration, SystemTime},
};

/// Earlier runs' logs kept beside the current one: `.log.1` (the run before) and `.log.2`.
pub const KEPT_RUNS: u32 = 2;
/// The oldest a log may be (by modification time) before it goes.
pub const MAX_AGE: Duration = Duration::from_secs(7 * 24 * 3600);

const DIR_MODE: u32 = 0o700;
const FILE_MODE: u32 = 0o600;

/// Makes `dir` (the prefix's `log/`) exist with mode `0700`, fixing an older one's mode.
pub fn make_private_dir(dir: &Path) -> io::Result<()> {
    if let Some(parent) = dir.parent() {
        fs::create_dir_all(parent)?;
    }
    match fs::DirBuilder::new().mode(DIR_MODE).create(dir) {
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {}
        r => r?,
    }
    set_mode(dir, DIR_MODE)
}

/// Starts a new log at `path`: the earlier ones move up a run (`.log` to `.log.1`, ...),
/// those past [`KEPT_RUNS`] or [`MAX_AGE`] go, and an empty `0600` file takes the name.
pub fn rotate(path: &Path) -> io::Result<fs::File> {
    let dir = path
        .parent()
        .ok_or_else(|| io::Error::other("a log file has no directory"))?;
    make_private_dir(dir)?;
    let mut runs = runs(path)?;
    // From the oldest, so a rename never lands on a log still to move.
    runs.sort_by_key(|(n, _)| std::cmp::Reverse(*n));
    for (n, file) in runs {
        if n >= KEPT_RUNS {
            remove_file(&file)?;
        } else {
            fs::rename(&file, numbered(path, n + 1))?;
        }
    }
    expire(path, SystemTime::now())?;
    let file = fs::OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(true)
        .mode(FILE_MODE)
        .open(path)?;
    // `mode` applies only to a file this call creates.
    file.set_permissions(fs::Permissions::from_mode(FILE_MODE))?;
    Ok(file)
}

/// Every log of the app whose current log is `path`: `(0, path)` and `(n, .log.n)`, in no
/// particular order.
pub fn runs(path: &Path) -> io::Result<Vec<(u32, PathBuf)>> {
    let (Some(dir), Some(name)) = (path.parent(), path.file_name().and_then(|n| n.to_str())) else {
        return Ok(Vec::new());
    };
    let entries = match fs::read_dir(dir) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
        entries => entries?,
    };
    let mut runs = Vec::new();
    for entry in entries {
        let entry = entry?;
        let file = entry.file_name();
        let Some(rest) = file.to_str().and_then(|f| f.strip_prefix(name)) else {
            continue;
        };
        let n = match rest.strip_prefix('.') {
            None if rest.is_empty() => 0,
            Some(n) => match n.parse() {
                Ok(n) if n > 0 => n,
                _ => continue,
            },
            None => continue,
        };
        runs.push((n, entry.path()));
    }
    Ok(runs)
}

/// Removes every log of the app whose current log is `path`, and its crash report.
pub fn remove(path: &Path) -> io::Result<()> {
    for (_, file) in runs(path)? {
        remove_file(&file)?;
    }
    remove_file(&crash_report(path))
}

/// The crash report of the app whose current log is `path` (`<pkg>.log`): `<pkg>.crash.txt`.
pub fn crash_report(path: &Path) -> PathBuf {
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or_default();
    path.with_file_name(format!(
        "{}.crash.txt",
        name.strip_suffix(".log").unwrap_or(name)
    ))
}

/// Moves the JVM's error report at `from` to `to` (an app's [`crash_report`]), private like
/// the logs, replacing an earlier one.
pub fn keep_crash_report(from: &Path, to: &Path) -> io::Result<()> {
    let dir = to
        .parent()
        .ok_or_else(|| io::Error::other("a crash report has no directory"))?;
    make_private_dir(dir)?;
    // The report is only the user's to read, from before it is in its place.
    set_mode(from, FILE_MODE)?;
    if fs::rename(from, to).is_err() {
        // Another file system (a data dir moved elsewhere).
        fs::copy(from, to)?;
        set_mode(to, FILE_MODE)?;
        remove_file(from)?;
    }
    Ok(())
}

/// Applies retention to the whole of `dir` at `now`: logs older than [`MAX_AGE`] and runs
/// past [`KEPT_RUNS`] go, and the directory and the files left get their private modes.
/// Returns the files left.
pub fn tidy(dir: &Path, now: SystemTime) -> io::Result<Vec<PathBuf>> {
    if !dir.is_dir() {
        return Ok(Vec::new());
    }
    make_private_dir(dir)?;
    let mut left = Vec::new();
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        if !entry.file_type()?.is_file() {
            continue;
        }
        let path = entry.path();
        let run = path
            .extension()
            .and_then(|e| e.to_str())
            .and_then(|e| e.parse::<u32>().ok());
        if run.is_some_and(|n| n > KEPT_RUNS) || too_old(&path, now) {
            remove_file(&path)?;
            continue;
        }
        set_mode(&path, FILE_MODE)?;
        left.push(path);
    }
    left.sort();
    Ok(left)
}

/// `path` (`<pkg>.log`) with run number `n`: `<pkg>.log.<n>`.
fn numbered(path: &Path, n: u32) -> PathBuf {
    let mut name = path.as_os_str().to_owned();
    name.push(format!(".{n}"));
    PathBuf::from(name)
}

/// Removes this app's logs older than [`MAX_AGE`].
fn expire(path: &Path, now: SystemTime) -> io::Result<()> {
    for (_, file) in runs(path)? {
        if too_old(&file, now) {
            remove_file(&file)?;
        }
    }
    Ok(())
}

fn too_old(path: &Path, now: SystemTime) -> bool {
    fs::metadata(path)
        .and_then(|m| m.modified())
        .is_ok_and(|t| now.duration_since(t).is_ok_and(|age| age > MAX_AGE))
}

fn set_mode(path: &Path, mode: u32) -> io::Result<()> {
    let meta = fs::metadata(path)?;
    if meta.permissions().mode() & 0o7777 != mode {
        fs::set_permissions(path, fs::Permissions::from_mode(mode))?;
    }
    Ok(())
}

fn remove_file(path: &Path) -> io::Result<()> {
    match fs::remove_file(path) {
        Err(e) if e.kind() != io::ErrorKind::NotFound => Err(e),
        _ => Ok(()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dir(name: &str) -> PathBuf {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/logs-{name}-{}",
            std::process::id()
        ));
        let _ = fs::remove_dir_all(&dir);
        dir
    }

    fn mode(path: &Path) -> u32 {
        fs::metadata(path).unwrap().permissions().mode() & 0o7777
    }

    fn age(path: &Path, days: u64) {
        let t = SystemTime::now() - Duration::from_secs(days * 24 * 3600);
        fs::File::options()
            .write(true)
            .open(path)
            .unwrap()
            .set_modified(t)
            .unwrap();
    }

    #[test]
    fn rotation_keeps_two_runs_private() {
        let dir = dir("rotate");
        fs::create_dir_all(&dir).unwrap();
        fs::set_permissions(&dir, fs::Permissions::from_mode(0o755)).unwrap();
        let log = dir.join("a.b.log");
        // An older version's logs: nine runs, world-readable.
        for n in 1..=9 {
            fs::write(numbered(&log, n), format!("run -{n}")).unwrap();
        }
        fs::write(&log, "run 0").unwrap();
        fs::write(dir.join("a.b.c.log"), "another app").unwrap();
        fs::write(dir.join("a.b.log.x"), "not a run").unwrap();
        rotate(&log).unwrap();
        assert_eq!(fs::read_to_string(&log).unwrap(), "");
        assert_eq!(fs::read_to_string(numbered(&log, 1)).unwrap(), "run 0");
        assert_eq!(fs::read_to_string(numbered(&log, 2)).unwrap(), "run -1");
        assert!(!numbered(&log, 3).exists());
        assert!(!numbered(&log, 9).exists());
        assert!(dir.join("a.b.c.log").exists() && dir.join("a.b.log.x").exists());
        assert_eq!((mode(&dir), mode(&log)), (0o700, 0o600));

        // A run a week ago goes at the next rotation.
        age(&numbered(&log, 1), 8);
        rotate(&log).unwrap();
        assert!(numbered(&log, 1).exists() && !numbered(&log, 2).exists());

        // A crash report, private wherever it came from; it goes with the logs.
        let hs_err = dir.join("hs_err.log");
        fs::write(&hs_err, "SIGSEGV").unwrap();
        fs::set_permissions(&hs_err, fs::Permissions::from_mode(0o644)).unwrap();
        let report = crash_report(&log);
        assert_eq!(report, dir.join("a.b.crash.txt"));
        keep_crash_report(&hs_err, &report).unwrap();
        assert_eq!(fs::read_to_string(&report).unwrap(), "SIGSEGV");
        assert_eq!(mode(&report), 0o600);
        assert!(!hs_err.exists());

        remove(&log).unwrap();
        assert!(!log.exists() && !numbered(&log, 1).exists() && !report.exists());
        assert!(dir.join("a.b.c.log").exists());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn tidy_applies_retention_and_modes_to_every_log() {
        let dir = dir("tidy");
        fs::DirBuilder::new()
            .mode(0o755)
            .recursive(true)
            .create(&dir)
            .unwrap();
        for name in [
            "a.log", "a.log.1", "a.log.2", "a.log.3", "a.log.9", "b.log", "old.log",
        ] {
            fs::write(dir.join(name), "x").unwrap();
            fs::set_permissions(dir.join(name), fs::Permissions::from_mode(0o644)).unwrap();
        }
        age(&dir.join("old.log"), 30);
        let left = tidy(&dir, SystemTime::now()).unwrap();
        let names: Vec<_> = left
            .iter()
            .map(|p| p.file_name().unwrap().to_str().unwrap())
            .collect();
        assert_eq!(names, ["a.log", "a.log.1", "a.log.2", "b.log"]);
        assert!(left.iter().all(|p| mode(p) == 0o600));
        assert_eq!(mode(&dir), 0o700);
        // Again: nothing changes.
        assert_eq!(tidy(&dir, SystemTime::now()).unwrap(), left);
        fs::remove_dir_all(dir).unwrap();
    }
}
