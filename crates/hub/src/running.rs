//! Whether each app runs: launching from the hub (until its first window is on screen or the
//! launch ends), running (its instance lock is held, however it started: the hub, the app
//! menu, another app; `prefix::instance`, unless it is ending: its windows gone, its exit
//! work still running, as for the run that records the AOT cache), or crashed the last time
//! it ran, with why (`prefix::last_exit`, recorded by the run that started it) and whether
//! the app's log file is that run's: a run started without `--log` (from a terminal) or
//! one that ended before starting its log leaves an earlier run's log in place.
//!
//! The states refresh while the Apps page shows (`apps`) when it opens and each time [`watch`]
//! sees an app's instance lock or exit record change (per app, one lock tried and one `stat`
//! of its exit record), and once more [`SETTLE`] later: nothing wakes the hub while no app
//! starts or ends. A launch from the hub is watched closer, by a thread that reaps its `droiduin run`
//! process and, until the first frame is on screen, looks for that in the app's new log
//! every [`POLL`] (at most [`SHOWN_WITHIN`]; an app that shows nothing by then counts as
//! running).

use std::{
    collections::HashMap,
    ffi::OsStr,
    fs, io,
    io::{BufRead as _, BufReader, Read as _},
    mem::MaybeUninit,
    os::unix::{ffi::OsStrExt as _, fs::MetadataExt as _, process::ExitStatusExt as _},
    path::Path,
    process::{Command, ExitStatus, Stdio},
    sync::{Arc, Mutex},
    time::{Duration, Instant, SystemTime},
};

use gpui::SharedString;
use prefix::{
    APP_INSTANCE, LAST_EXIT, Prefix,
    last_exit::{self, LastExit},
};
use rustix::fs::inotify::{self, CreateFlags, ReadFlags, WatchFlags};

use crate::paths;

/// How long after a change [`watch`] reports the states are checked again: the kernel reports
/// the last close of an instance lock just before it lets the lock go.
pub const SETTLE: Duration = Duration::from_millis(250);
/// How often a launch's log is checked for its first frame.
const POLL: Duration = Duration::from_millis(200);
/// How long a launch may take to show a window before it counts as running anyway.
const SHOWN_WITHIN: Duration = Duration::from_secs(60);
/// What the framework logs once an app's first frame is on screen.
const FIRST_FRAME: &str = "I/Window: First frame on screen";
/// The most of a launch's log read when looking for its first frame.
const LOG_HEAD: u64 = 4 << 20;

#[derive(Debug, Clone, PartialEq)]
pub enum State {
    Stopped,
    Launching,
    Running,
    /// Its last run crashed, or refused to start it ([`Crash::not_started`]).
    Crashed(Crash),
}

/// How an app's last run crashed.
#[derive(Debug, Clone, PartialEq)]
pub struct Crash {
    /// Why, in a line.
    pub why: SharedString,
    /// What the app's log file holds of the run.
    pub log: RunLog,
}

impl Crash {
    /// Why the run didn't start the app, when it refused to rather than crash (its sandbox
    /// could not be set up, and it has no Full access: no code of it ran): the cause and the
    /// way out, as a sentence (`prefix::last_exit::not_started`).
    pub fn not_started(&self) -> Option<String> {
        last_exit::not_started(&self.why)
    }

    /// The state in a word or two, for the badge and the tag.
    pub fn label(&self) -> &'static str {
        match self.not_started() {
            Some(_) => "Didn't start",
            None => "Crashed",
        }
    }

    /// The state as a sentence, for the card that says why.
    pub fn title(&self) -> &'static str {
        match self.not_started() {
            Some(_) => "The app didn't start",
            None => "The app crashed",
        }
    }

    /// The state and why, in a line: `Crashed: <why>`, `Didn't start. <why>`.
    pub fn summary(&self) -> String {
        match self.not_started() {
            Some(why) => format!("Didn't start. {why}"),
            None => format!("Crashed: {}", self.why),
        }
    }
}

/// Whether the app's log file is its last run's.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum RunLog {
    /// It is.
    Kept,
    /// The run kept none: it was started without `--log` (from a terminal, where its
    /// output went). Its exit record says `log none`.
    NotKept,
    /// The run ended before starting its log: a launch from the hub that never got to start
    /// the app.
    NotStarted,
}

/// What became of a launch from the hub.
pub enum Launch {
    /// Its first window is on screen (or it took too long to show one).
    Shown,
    /// Its `droiduin run` process ended, with the last line it printed before its log took
    /// over (why it could not start), and whether it started a new log.
    Ended(ExitStatus, Option<String>, bool),
}

struct Tracked {
    state: State,
    /// The exit record's modification time when the state was last read from it.
    record: Option<SystemTime>,
}

/// The apps' states.
pub struct Runs {
    prefix: Prefix,
    apps: HashMap<String, Tracked>,
}

impl Runs {
    pub fn new(prefix: Prefix) -> Runs {
        Runs {
            prefix,
            apps: HashMap::new(),
        }
    }

    pub fn state(&self, package: &str) -> State {
        self.apps
            .get(package)
            .map_or(State::Stopped, |t| t.state.clone())
    }

    /// Checks `packages` again, except those launching; true when a state changed.
    pub fn refresh<'a>(&mut self, packages: impl IntoIterator<Item = &'a str>) -> bool {
        let mut changed = false;
        for package in packages {
            let tracked = self.apps.get(package);
            if tracked.is_some_and(|t| t.state == State::Launching) {
                continue;
            }
            if running(&self.prefix, package) {
                changed |= self.set(package, State::Running);
                continue;
            }
            let path = self.prefix.last_exit(package);
            let mtime = fs::metadata(&path).and_then(|m| m.modified()).ok();
            let stale = tracked.is_none_or(|t| t.record != mtime || t.state == State::Running);
            if stale {
                let state = recorded(&path).unwrap_or(State::Stopped);
                changed |= self.set(package, state);
                if let Some(t) = self.apps.get_mut(package) {
                    t.record = mtime;
                }
            }
        }
        changed
    }

    /// Starts `package` from the hub: launching now, then what `events` (to pass to
    /// [`Runs::launched`]) tell.
    pub fn launch(&mut self, package: &str) -> async_channel::Receiver<Launch> {
        self.set(package, State::Launching);
        launch(&self.prefix, package)
    }

    /// Takes `event` of the launch of `package` started at `started`; true when the state
    /// changed.
    pub fn launched(&mut self, package: &str, started: SystemTime, event: Launch) -> bool {
        let state = match event {
            Launch::Shown => State::Running,
            // A launch handed to the running app, or one whose app still runs.
            Launch::Ended(..) if running(&self.prefix, package) => State::Running,
            Launch::Ended(status, error, new_log) => {
                let path = self.prefix.last_exit(package);
                let fresh = fs::metadata(&path)
                    .and_then(|m| m.modified())
                    .is_ok_and(|t| t >= started);
                match fresh.then(|| recorded(&path)).flatten() {
                    Some(state) => state,
                    // It ended before starting the app, which then left no record.
                    None => {
                        let status = status
                            .code()
                            .unwrap_or_else(|| 128 + status.signal().unwrap_or(0));
                        unrecorded(status, error, new_log)
                    }
                }
            }
        };
        self.set(package, state)
    }

    fn set(&mut self, package: &str, state: State) -> bool {
        let tracked = self.apps.entry(package.to_owned()).or_insert(Tracked {
            state: State::Stopped,
            record: None,
        });
        if tracked.state == state {
            return false;
        }
        match &state {
            State::Stopped => eprintln!("hub: {package} stopped"),
            State::Launching => eprintln!("hub: {package} launching"),
            State::Running => eprintln!("hub: {package} running"),
            State::Crashed(crash) if crash.not_started().is_some() => {
                eprintln!("hub: {package} didn't start: {}", crash.why)
            }
            State::Crashed(Crash { why, log }) => match log {
                RunLog::Kept => eprintln!("hub: {package} crashed: {why}"),
                RunLog::NotKept => eprintln!("hub: {package} crashed, no log kept: {why}"),
                RunLog::NotStarted => eprintln!("hub: {package} crashed before its log: {why}"),
            },
        }
        tracked.state = state;
        true
    }
}

/// Sends `()` each time an app's run state may have changed: in its data dir (each one under
/// `data/data`, also those made later), its instance lock was written (a run took it, or
/// marks itself ending), closed after writing (the last close lets the lock go, also when
/// the process dies) or its exit record replaced or removed. One thread blocked in an
/// inotify `read`; it ends at the first change after the receiver is dropped.
pub fn watch(prefix: &Prefix) -> io::Result<async_channel::Receiver<()>> {
    let apps = prefix.root.join("data/data");
    fs::create_dir_all(&apps)?;
    let fd = inotify::init(CreateFlags::CLOEXEC)?;
    let app_flags = WatchFlags::MODIFY
        | WatchFlags::CLOSE_WRITE
        | WatchFlags::MOVED_TO
        | WatchFlags::DELETE
        | WatchFlags::ONLYDIR;
    let top = inotify::add_watch(
        &fd,
        &apps,
        WatchFlags::CREATE | WatchFlags::MOVED_TO | WatchFlags::ONLYDIR,
    )?;
    for dir in fs::read_dir(&apps)?.flatten() {
        // A dir removed meanwhile is no app's.
        _ = inotify::add_watch(&fd, dir.path(), app_flags);
    }
    let lock = format!("{APP_INSTANCE}.lock");
    let (tx, rx) = async_channel::bounded(1);
    std::thread::Builder::new()
        .name("runs-watch".into())
        .spawn(move || {
            let mut buf = [MaybeUninit::uninit(); 4096];
            let mut reader = inotify::Reader::new(&fd, &mut buf);
            while let Ok(event) = reader.next() {
                let name = event
                    .file_name()
                    .map_or(OsStr::new(""), |n| OsStr::from_bytes(n.to_bytes()));
                let hit = if event.wd() == top {
                    if !event.events().contains(ReadFlags::ISDIR) {
                        continue;
                    }
                    _ = inotify::add_watch(&fd, apps.join(name), app_flags);
                    true
                } else {
                    name == lock.as_str()
                        || name == LAST_EXIT
                        || event.events().contains(ReadFlags::QUEUE_OVERFLOW)
                };
                // force_send replaces an undelivered change; it fails only once the receiver is gone.
                if hit && tx.force_send(()).is_err() {
                    break;
                }
            }
        })?;
    Ok(rx)
}

/// Whether `package` runs as the user sees it: its process is there and not ending.
fn running(prefix: &Prefix, package: &str) -> bool {
    prefix.running(package) && !prefix.ending(package)
}

/// The state the exit record at `path` gives, `None` without one.
fn recorded(path: &Path) -> Option<State> {
    Some(state(&LastExit::read(path).ok()??))
}

/// The state exit record `exit` gives.
fn state(exit: &LastExit) -> State {
    match exit.crashed() {
        true => State::Crashed(Crash {
            why: exit.summary().into(),
            log: match exit.logged {
                true => RunLog::Kept,
                false => RunLog::NotKept,
            },
        }),
        false => State::Stopped,
    }
}

/// The state of a launch from the hub that ended with `status` before starting the app (so
/// without an exit record), having printed `error` last; `new_log` when it had started its
/// log by then (which then says why).
fn unrecorded(status: i32, error: Option<String>, new_log: bool) -> State {
    let exit = LastExit {
        status,
        reason: error,
        logged: true,
    };
    match state(&exit) {
        State::Crashed(crash) if !new_log => State::Crashed(Crash {
            log: RunLog::NotStarted,
            ..crash
        }),
        state => state,
    }
}

/// Starts `droiduin run --log <package>` (its output goes to the prefix's log/) in its own
/// process group, so it outlives the hub, and watches it on a thread of its own.
fn launch(prefix: &Prefix, package: &str) -> async_channel::Receiver<Launch> {
    use std::os::unix::process::CommandExt as _;
    let (tx, rx) = async_channel::unbounded();
    let log = prefix.log_file(package);
    // The run replaces the log once it starts the app: a new file is this run's.
    let old_log = fs::metadata(&log).ok().map(|m| m.ino());
    let child = Command::new(paths::droiduin())
        .args(["run", "--log", package])
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::piped())
        .process_group(0)
        .spawn();
    let mut child = match child {
        Ok(child) => child,
        Err(e) => {
            eprintln!("hub: launching {package} failed: {e}");
            let error = Some(format!("Couldn't start the app: {e}"));
            _ = tx.try_send(Launch::Ended(ExitStatus::from_raw(1 << 8), error, false));
            return rx;
        }
    };
    // Its stderr until the log takes over: kept by a thread of its own, since the pipe
    // ends only when every process holding it does.
    let last_line = Arc::new(Mutex::new(None));
    if let Some(stderr) = child.stderr.take() {
        let last_line = last_line.clone();
        std::thread::spawn(move || {
            for line in BufReader::new(stderr).lines() {
                let Ok(line) = line else { break };
                let line = line.trim();
                if !line.is_empty() {
                    let line = line.strip_prefix("droiduin: ").unwrap_or(line);
                    *last_line.lock().unwrap() = Some(line.to_owned());
                }
            }
        });
    }
    std::thread::spawn(move || {
        let started = Instant::now();
        let mut shown = false;
        let status = loop {
            match child.try_wait() {
                Ok(Some(status)) => break status,
                Ok(None) if shown => break child.wait().unwrap_or_default(),
                Ok(None) => {}
                Err(_) => break child.wait().unwrap_or_default(),
            }
            if first_frame(&log, old_log) || started.elapsed() > SHOWN_WITHIN {
                shown = true;
                _ = tx.send_blocking(Launch::Shown);
            } else {
                std::thread::sleep(POLL);
            }
        };
        let error = last_line.lock().unwrap().take();
        let new_log = fs::metadata(&log).is_ok_and(|m| Some(m.ino()) != old_log);
        _ = tx.send_blocking(Launch::Ended(status, error, new_log));
    });
    rx
}

/// Whether the log at `path`, when it is a new one (not inode `old`), says the first frame
/// is on screen.
fn first_frame(path: &Path, old: Option<u64>) -> bool {
    let Ok(file) = fs::File::open(path) else {
        return false;
    };
    if file.metadata().is_ok_and(|m| Some(m.ino()) == old) {
        return false;
    }
    let mut text = String::new();
    _ = file.take(LOG_HEAD).read_to_string(&mut text);
    text.contains(FIRST_FRAME)
}

/// The part of `package`'s log that tells about its crash: from its first uncaught
/// exception, else its end; at most `max` lines.
pub fn crash_log(prefix: &Prefix, package: &str, max: usize) -> Vec<SharedString> {
    let Ok(file) = fs::File::open(prefix.log_file(package)) else {
        return Vec::new();
    };
    let lines: Vec<String> = BufReader::new(file)
        .split(b'\n')
        .map_while(Result::ok)
        .map(|l| String::from_utf8_lossy(&l).into_owned())
        .collect();
    let start = lines
        .iter()
        .position(|l| last_exit::crash_header(l).is_some())
        .unwrap_or(lines.len().saturating_sub(max));
    lines
        .into_iter()
        .skip(start)
        .take(max)
        .map(SharedString::from)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn crash(why: &str, log: RunLog) -> State {
        State::Crashed(Crash {
            why: why.into(),
            log,
        })
    }

    #[test]
    fn a_run_without_a_log_never_shows_an_earlier_ones() {
        let exit = |status, logged| LastExit {
            status,
            reason: None,
            logged,
        };
        assert_eq!(state(&exit(10, true)), crash("Exit code 10", RunLog::Kept));
        assert_eq!(
            state(&exit(10, false)),
            crash("Exit code 10", RunLog::NotKept)
        );
        assert_eq!(state(&exit(0, false)), State::Stopped);
        assert_eq!(state(&exit(143, false)), State::Stopped);
    }

    #[test]
    fn a_refused_start_is_not_a_crash() {
        let refused = Crash {
            why: "Not started: its sandbox could not be set up (x).".into(),
            log: RunLog::Kept,
        };
        assert_eq!(
            refused.not_started().as_deref(),
            Some("Its sandbox could not be set up (x).")
        );
        assert_eq!(refused.label(), "Didn't start");
        assert_eq!(refused.title(), "The app didn't start");
        assert_eq!(
            refused.summary(),
            "Didn't start. Its sandbox could not be set up (x)."
        );
        let crashed = Crash {
            why: "java.lang.Error: x".into(),
            log: RunLog::Kept,
        };
        assert_eq!(crashed.not_started(), None);
        assert_eq!(crashed.label(), "Crashed");
        assert_eq!(crashed.title(), "The app crashed");
        assert_eq!(crashed.summary(), "Crashed: java.lang.Error: x");
    }

    #[test]
    fn a_launch_that_ended_early_has_a_log_only_when_it_started_one() {
        let error = || Some("no launcher activity".to_owned());
        assert_eq!(
            unrecorded(1, error(), false),
            crash("no launcher activity", RunLog::NotStarted)
        );
        assert_eq!(
            unrecorded(1, error(), true),
            crash("no launcher activity", RunLog::Kept)
        );
        assert_eq!(unrecorded(0, None, false), State::Stopped);
    }
}
