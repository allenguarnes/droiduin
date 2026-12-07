//! How an app's last run ended: `data/data/<pkg>/.droiduin_exit`, for the hub.
//!
//! The `run` process that started the app's processes writes it once the last of them has
//! ended (it outlives them all: the sandbox's supervisor runs under it); the next run removes
//! it when it becomes the app's running instance (`instance`). A run that never got that far
//! (another one was running, or it failed before starting the app) leaves it alone.
//!
//! Lines of text: `status <n>`, the exit code of the app process that ended last (128 + the
//! signal number when a signal ended it, as shells report it); for a crash whose log says
//! why, `reason <text>` (see [`reason`]); and `log none` when the run kept no log file (a
//! plain `run`, without `--log`, or one whose log could not be opened): the app's log file
//! is then an earlier run's. Records without that line (older ones) count as logged.

use std::{
    fs,
    io::{self, BufRead, Write as _},
    path::Path,
};

/// How the reason of a run that refused to start the app begins (its sandbox could not be set
/// up and it has no Full access): the hub tells it from a crash by it.
pub const NOT_STARTED: &str = "Not started:";

/// Why a run refused to start the app, from its reason: what follows [`NOT_STARTED`] (the
/// cause, then the way out), as a sentence; `None` when the reason is a crash's.
pub fn not_started(reason: &str) -> Option<String> {
    let mut why = reason.strip_prefix(NOT_STARTED)?.trim_start().chars();
    Some(match why.next() {
        Some(first) => first.to_uppercase().chain(why).collect(),
        None => String::new(),
    })
}

/// Signals that stop an app on purpose (the session ending, Ctrl+C): not crashes.
const STOP_SIGNALS: [i32; 3] = [1, 2, 15];

/// The record.
#[derive(Debug, Clone, PartialEq)]
pub struct LastExit {
    pub status: i32,
    pub reason: Option<String>,
    /// Whether the run wrote the app's log file (`run --log`).
    pub logged: bool,
}

impl LastExit {
    /// The record at `path`, `None` when there is none (or it is not one).
    pub fn read(path: &Path) -> io::Result<Option<LastExit>> {
        let text = match fs::read_to_string(path) {
            Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(None),
            text => text?,
        };
        let mut status = None;
        let mut reason = None;
        let mut logged = true;
        for line in text.lines() {
            match line.split_once(' ') {
                Some(("status", n)) => status = n.parse().ok(),
                Some(("reason", r)) => reason = Some(r.to_owned()),
                Some(("log", "none")) => logged = false,
                _ => {}
            }
        }
        Ok(status.map(|status| LastExit {
            status,
            reason,
            logged,
        }))
    }

    /// Writes the record to `path` (replacing it whole, so a reader never sees half). The
    /// app's data dir is the app's to write: a link it left at the temporary name is
    /// replaced, never followed.
    pub fn write(&self, path: &Path) -> io::Result<()> {
        let mut text = format!("status {}\n", self.status);
        if let Some(r) = &self.reason {
            text.push_str(&format!("reason {}\n", r.replace('\n', " ")));
        }
        if !self.logged {
            text.push_str("log none\n");
        }
        let tmp = path.with_extension("tmp");
        let _ = fs::remove_file(&tmp);
        fs::File::create_new(&tmp)?.write_all(text.as_bytes())?;
        fs::rename(tmp, path)
    }

    /// Whether the app crashed: a non-zero status other than a stop signal.
    pub fn crashed(&self) -> bool {
        self.status != 0 && !STOP_SIGNALS.iter().any(|&s| self.status == 128 + s)
    }

    /// Why it ended, in a line: the reason, else the signal or exit code.
    pub fn summary(&self) -> String {
        if let Some(r) = &self.reason {
            return r.clone();
        }
        match self.status - 128 {
            sig @ 1..=64 => match signal_name(sig) {
                Some(name) => format!("Signal {sig} ({name})"),
                None => format!("Signal {sig}"),
            },
            _ => format!("Exit code {}", self.status),
        }
    }
}

fn signal_name(sig: i32) -> Option<&'static str> {
    Some(match sig {
        1 => "SIGHUP",
        2 => "SIGINT",
        3 => "SIGQUIT",
        4 => "SIGILL",
        5 => "SIGTRAP",
        6 => "SIGABRT",
        7 => "SIGBUS",
        8 => "SIGFPE",
        9 => "SIGKILL",
        11 => "SIGSEGV",
        13 => "SIGPIPE",
        15 => "SIGTERM",
        _ => return None,
    })
}

/// How the line that names the app's own call ending its process begins ([`ended_by`]).
pub const ENDED_BY: &str = "E/droiduin: process ended by ";

/// The app's own call that ended its process, from the line that names it (`process ended
/// by exit(127) at libfoo.so+0x1234 foo+0x12`, `... by System.exit(3) at a.B.c(B.java:4)`):
/// what follows [`ENDED_BY`], the call and where it was made.
pub fn ended_by(line: &str) -> Option<&str> {
    line.strip_prefix(ENDED_BY)
}

/// Why a run crashed, from its log (`run --log`): the exception of the first uncaught
/// exception (`FATAL EXCEPTION`, or one an app's own handler took), else a native crash as
/// the JVM's fatal error header gives it (the signal and the problematic frame: `SIGSEGV in
/// libfoo.so+0x1234 foo+0x12`), else the first panic of Droiduin's own code ([`panic`]),
/// else the app's own call that ended its process ([`ended_by`], the last one), else the
/// error the CLI printed last (`droiduin: <error>`) when nothing but the end of its
/// process's run followed it: the same untagged lines also carry the translator's warnings
/// (`droiduin: warning: ...`, printed when a run translates the app), and a warning left
/// behind is no reason for an exit long after it.
/// `None` when the log says none of these.
pub fn reason(log: impl BufRead) -> Option<String> {
    let (mut cli_error, mut panic_report, mut ended) = (None, None, None);
    let (mut signal, mut native, mut frame_next) = (None, None, false);
    // After a crash header: the lines of the trace's tag, from which the first one that is
    // not the header's own `Process:` line is the exception.
    let mut trace_of: Option<&str> = None;
    for line in log.split(b'\n') {
        let Ok(line) = line else { break };
        let line = String::from_utf8_lossy(&line);
        let line = line.trim_end();
        if let Some(tag) = trace_of {
            match line.strip_prefix(tag) {
                Some(rest) if rest.starts_with("Process: ") => continue,
                Some(rest) if !rest.trim().is_empty() => return Some(rest.trim().to_owned()),
                _ => trace_of = None,
            }
        }
        if std::mem::take(&mut frame_next) {
            native = native.or_else(|| native_crash(signal.as_deref(), line));
        }
        if let Some(tag) = crash_header(line) {
            trace_of = Some(tag);
        } else if let Some(p) = panic(line) {
            panic_report = panic_report.or_else(|| Some(p.to_owned()));
        } else if let Some(call) = ended_by(line) {
            ended = Some(call.to_owned());
        } else if let Some(e) = line.strip_prefix("droiduin: ") {
            cli_error = Some(e.to_owned());
        } else if let Some(code) = process_exit(line) {
            // The CLI's error ends its process with 1; another plain exit status is not its.
            if code != 1 && code < 128 {
                cli_error = None;
            }
        } else if !line.is_empty() && !line.starts_with([' ', '\t']) {
            cli_error = None;
        }
        if line == "# Problematic frame:" {
            frame_next = true;
        } else if let Some(rest) = line.strip_prefix("#  ")
            && rest.contains(" at pc=")
        {
            signal = rest.split_whitespace().next().map(str::to_owned);
        }
    }
    native.or(panic_report).or(ended).or(cli_error)
}

/// The status of the supervisor's line for an app process that ended (`I/droiduin: process
/// <name> (pid <n>) exited with <status>`).
fn process_exit(line: &str) -> Option<i32> {
    let rest = line.strip_prefix("I/droiduin: process ")?;
    rest.rsplit_once(") exited with ")?.1.parse().ok()
}

/// A panic as Droiduin's panic hook reports it (`E/droiduin: thread '<name>' panicked at
/// <file:line:col>: <message>`): the report without its tag.
pub fn panic(line: &str) -> Option<&str> {
    let report = line.strip_prefix("E/droiduin: ")?;
    let name_on = report.strip_prefix("thread '")?;
    name_on.contains("' panicked").then_some(report)
}

/// A native crash from the JVM's problematic frame line (`# C  [libfoo.so+0x1234]  foo+0x12`:
/// the frame's kind, its library and offset, the function when known) after the signal of
/// its header (`#  SIGSEGV (0xb) at pc=...`).
fn native_crash(signal: Option<&str>, line: &str) -> Option<String> {
    let frame = line.strip_prefix("# ")?.split_once(' ')?.1;
    let frame: Vec<&str> = frame
        .split_whitespace()
        .map(|w| w.trim_start_matches('[').trim_end_matches(']'))
        .collect();
    (!frame.is_empty()).then(|| format!("{} in {}", signal.unwrap_or("Crash"), frame.join(" ")))
}

/// Whether log `line` starts an uncaught exception's report: the tag its trace lines carry.
pub fn crash_header(line: &str) -> Option<&'static str> {
    if line.starts_with("E/AndroidRuntime: FATAL EXCEPTION") {
        Some("E/AndroidRuntime: ")
    } else if line.starts_with("W/droiduin: uncaught exception on the main thread") {
        Some("W/droiduin: ")
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reason_is_the_first_uncaught_exception() {
        let log = "I/droiduin: a log\n\
            E/AndroidRuntime: FATAL EXCEPTION: main\n\
            E/AndroidRuntime: Process: com.example.x, PID: 2\n\
            E/AndroidRuntime: java.lang.RuntimeException: boom\n\
            E/AndroidRuntime: \tat com.example.x.Main.onCreate(Main.java:3)\n\
            E/AndroidRuntime: FATAL EXCEPTION: other\n\
            E/AndroidRuntime: java.lang.Error: later\n";
        assert_eq!(
            reason(log.as_bytes()).as_deref(),
            Some("java.lang.RuntimeException: boom")
        );
        let handled = "W/droiduin: uncaught exception on the main thread, handed to a.B\n\
            W/droiduin: java.lang.IllegalStateException: no\n";
        assert_eq!(
            reason(handled.as_bytes()).as_deref(),
            Some("java.lang.IllegalStateException: no")
        );
        let native = "#\n# A fatal error has been detected by the Java Runtime Environment:\n\
            #\n#  SIGSEGV (0xb) at pc=0x00007f1d6a9c0017, pid=2, tid=40\n#\n\
            # JRE version: OpenJDK Runtime Environment\n# Problematic frame:\n\
            # C  [libndktest.so+0xc017]  ndk_fault+0x7\n#\n\
            droiduin: not the reason\n";
        assert_eq!(
            reason(native.as_bytes()).as_deref(),
            Some("SIGSEGV in libndktest.so+0xc017 ndk_fault+0x7")
        );
        let unknown =
            "#  SIGBUS (0x7) at pc=0x1, pid=2\n# Problematic frame:\n# C  0x00007f7a1c0183b6\n";
        assert_eq!(
            reason(unknown.as_bytes()).as_deref(),
            Some("SIGBUS in 0x00007f7a1c0183b6")
        );
        let cli = "I/droiduin: x\ndroiduin: JDK 21 is too old\n";
        assert_eq!(reason(cli.as_bytes()).as_deref(), Some("JDK 21 is too old"));
        let panic = "E/droiduin: thread 'main' panicked at src/run.rs:1:2: no uid\n\
            \t   0: droiduin::run\n\
            E/droiduin: thread 'x' panicked at src/a.rs:3:4: later\n\
            droiduin: not the reason\n";
        assert_eq!(
            reason(panic.as_bytes()).as_deref(),
            Some("thread 'main' panicked at src/run.rs:1:2: no uid")
        );
        assert_eq!(reason("E/droiduin: thread pool full\n".as_bytes()), None);
        assert_eq!(reason("I/Window: First frame\n".as_bytes()), None);
    }

    #[test]
    fn a_plain_exit_is_told_by_its_call_never_by_a_note() {
        // A warning in the CLI's error form, long before an exit the log does not explain.
        let note = "droiduin: warning: could not translate 1 method(s) and 0 class(es)\n\
            I/Window: First frame on screen\n\
            I/droiduin: process com.example.x (pid 3) exited with 127\n";
        assert_eq!(reason(note.as_bytes()), None);
        // Nothing follows it but the app's exit: still a warning when the status is not the
        // CLI's.
        let last = "droiduin: warning:   a.B.c()V\n\
            I/droiduin: process com.example.x (pid 3) exited with 127\n";
        assert_eq!(reason(last.as_bytes()), None);
        // Runtime notes are tagged: never a reason.
        let tagged = "I/droiduin: renderer Vulkan on x (init 1.0 ms)\n\
            I/droiduin: process com.example.x (pid 3) exited with 1\n";
        assert_eq!(reason(tagged.as_bytes()), None);
        // The app's own call that ended its process, the last one, over any warning.
        let ended = "droiduin: warning:   a.B.c()V\n\
            E/droiduin: process ended by exit(2) at libone.so+0x10\n\
            E/droiduin: process ended by exit(127) at libfoo.so+0x1234 foo+0x12\n\
            I/droiduin: process com.example.x (pid 3) exited with 127\n";
        assert_eq!(
            reason(ended.as_bytes()).as_deref(),
            Some("exit(127) at libfoo.so+0x1234 foo+0x12")
        );
        let java = "E/droiduin: process ended by System.exit(3) at a.B.c(B.java:4)\n\
            \tat a.B.onCreate(B.java:9)\n";
        assert_eq!(
            reason(java.as_bytes()).as_deref(),
            Some("System.exit(3) at a.B.c(B.java:4)")
        );
        // Another process's call is not the app's exit.
        let other = "[:remote] E/droiduin: process ended by exit(1) at libx.so+0x1\n";
        assert_eq!(reason(other.as_bytes()), None);
        // A crash still goes first.
        let crash = "E/droiduin: process ended by abort() at libfoo.so+0x8\n\
            E/AndroidRuntime: FATAL EXCEPTION: main\n\
            E/AndroidRuntime: java.lang.Error: x\n";
        assert_eq!(
            reason(crash.as_bytes()).as_deref(),
            Some("java.lang.Error: x")
        );
        // The CLI's own error ends its process with 1, whatever else ended after it.
        let cli = "droiduin: JDK 21 is too old\n\
            I/droiduin: process com.example.x (pid 3) exited with 1\n\
            I/droiduin: process :remote (pid 4) exited with 143\n";
        assert_eq!(reason(cli.as_bytes()).as_deref(), Some("JDK 21 is too old"));
    }

    #[test]
    fn summary_and_crashes() {
        let exit = |status| LastExit {
            status,
            reason: None,
            logged: true,
        };
        assert!(!exit(0).crashed());
        assert!(!exit(143).crashed());
        assert!(exit(10).crashed());
        assert_eq!(exit(139).summary(), "Signal 11 (SIGSEGV)");
        assert_eq!(exit(1).summary(), "Exit code 1");
        let why = LastExit {
            status: 10,
            reason: Some("java.lang.Error: x".into()),
            logged: true,
        };
        assert_eq!(why.summary(), "java.lang.Error: x");
    }

    #[test]
    fn refused_starts_are_told_by_their_reason() {
        assert_eq!(
            not_started("Not started: its sandbox could not be set up (x).").as_deref(),
            Some("Its sandbox could not be set up (x).")
        );
        assert_eq!(not_started("java.lang.Error: Not started: x"), None);
    }

    #[test]
    fn written_records_read_back() {
        // Under target/, never /tmp.
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/prefix-tests/exit-{}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join(".droiduin_exit");
        assert_eq!(LastExit::read(&path).unwrap(), None);
        let record = LastExit {
            status: 10,
            reason: Some("a\nb".into()),
            logged: true,
        };
        record.write(&path).unwrap();
        let back = LastExit::read(&path).unwrap().unwrap();
        assert_eq!(back.status, 10);
        assert_eq!(back.reason.as_deref(), Some("a b"));
        assert!(back.logged);
        // A run without a log says so; the record of one with a log stays as it was.
        assert_eq!(
            fs::read_to_string(&path).unwrap(),
            "status 10\nreason a b\n"
        );
        let unlogged = LastExit {
            status: 10,
            reason: None,
            logged: false,
        };
        unlogged.write(&path).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), "status 10\nlog none\n");
        assert_eq!(LastExit::read(&path).unwrap().unwrap(), unlogged);
        // Older records, which have no log line, count as logged.
        fs::write(&path, "status 1\nreason boom\n").unwrap();
        assert!(LastExit::read(&path).unwrap().unwrap().logged);
        // A link the app left at the temporary name is replaced, not written through.
        let victim = dir.join("victim");
        fs::write(&victim, "mine").unwrap();
        std::os::unix::fs::symlink(&victim, path.with_extension("tmp")).unwrap();
        record.write(&path).unwrap();
        assert_eq!(fs::read_to_string(&victim).unwrap(), "mine");
        assert_eq!(LastExit::read(&path).unwrap().unwrap().status, 10);
        fs::remove_dir_all(dir).unwrap();
    }
}
