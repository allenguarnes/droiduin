//! The app's log on disk (`run --log`, `log/<pkg>.log`; files and retention: `prefix::logs`):
//! what of the app's output is written, and the process that writes it.
//!
//! Android keeps logcat in memory, and apps can't read other apps' lines; a file on disk
//! lasts. So by default the log keeps what a report about a problem needs and no more:
//! warnings and errors (`W/`, `E/`, `F/`, `A/`), Droiduin's own `I/droiduin:` lines (its
//! lifecycle: start, processes, exits) and the framework's `I/Window: First frame on screen`
//! (the hub waits for it), plus the **crash context**: every other line (`V/`, `D/`, other
//! `I/` lines) goes through an in-memory ring of the last [`RING_LINES`] lines (at most
//! [`RING_BYTES`]), written to the file when the app crashes or stops responding:
//! - an uncaught exception (`E/AndroidRuntime: FATAL EXCEPTION`, an app's own handler's
//!   `W/droiduin: uncaught exception on the main thread`, the JVM's `Exception in thread`),
//!   a fatal line (`F/`, `A/`), the JVM's `# A fatal error has been detected` (a native
//!   crash), before that line;
//! - `W/droiduin: <pkg> not responding (...)` (`display::reader`), before that line;
//! - an abnormal end: the app's exit status is a crash ([`finish`],
//!   `prefix::last_exit::LastExit::crashed`), or the run ended without saying.
//!
//! The context goes between `I/droiduin: crash context: ...` and `I/droiduin: end of crash
//! context` lines, after the lines already written (it holds only the lines left out).
//!
//! A line without a level prefix continues the line before it (a stack trace's `\tat ...`,
//! `Caused by: ...`) when it starts with white space, `Caused by:` or `Suppressed:`, and takes
//! that line's fate. Any other such line (the JVM's warnings, native libraries' printf,
//! the CLI's `droiduin: <error>`) counts as a warning: those are few, and errors among them
//! must not be lost.
//!
//! **Full logs** (`settings::FULL_LOGS_FOR`: the hub's switch in Developer → Troubleshooting for
//! all apps, or in an app's Advanced section; or `run --verbose`) write every line, and
//! turn on Droiduin's own diagnostic lines (`run::verbose`). In every mode each line is
//! [`redact`](crate::redact)ed before it is written.
//!
//! The writer: `run` points stdout and stderr at the new file ([`open`]); once it is in the
//! app's own cgroup (`app_scope`), before anything of the app starts, [`start`] forks a
//! process that reads a pipe in their place and writes the file, so the app's processes,
//! Java, Rust and native alike, and the programs they start, write through it. It ignores
//! termination signals and ends when the pipe's last writer closes it, so the app's last
//! words are written. The process that records the app's exit asks it, over a socket, to
//! write what is in the pipe with the exit status and to say when that is done ([`finish`]),
//! so the crash's reason is read from a complete file (`supervisor::finish`).
//!
//! `droiduin setup` brings the logs older versions wrote in line ([`tidy`]): retention and
//! modes, logs of apps no longer installed removed, the others rewritten through the same
//! filter ([`scrub`]), and the hub's old Detailed logs switch turned into Full logs.

use std::{
    collections::VecDeque,
    fs,
    io::{self, Read as _, Write as _},
    os::{
        fd::{AsRawFd as _, OwnedFd, RawFd},
        unix::net::UnixStream,
    },
    path::Path,
    sync::OnceLock,
    time::{Duration, SystemTime, UNIX_EPOCH},
};

use prefix::last_exit;

use crate::redact::redact;

/// Most lines the crash context keeps.
const RING_LINES: usize = 400;
/// Most bytes the crash context keeps.
const RING_BYTES: usize = 256 * 1024;
/// Longest line kept whole in the crash context.
const RING_LINE_BYTES: usize = 8 * 1024;
/// Longest line the writer waits to see the end of; longer output is cut into lines.
const MAX_LINE: usize = 64 * 1024;
/// How long [`finish`] waits for the writer.
const FINISH_TIMEOUT: Duration = Duration::from_secs(2);

const CONTEXT_START: &[u8] = b"I/droiduin: crash context: ";
const CONTEXT_END: &[u8] = b"I/droiduin: end of crash context";

/// What goes to the file, line by line (see the module comment).
pub(crate) struct Filter {
    full: bool,
    /// Rewriting a log an earlier run wrote ([`scrub`]): its crash context stays.
    scrub: bool,
    in_context: bool,
    /// Whether the line before was written: a continuation line follows it.
    prev_kept: bool,
    ring: Ring,
}

impl Filter {
    pub(crate) fn new(full: bool) -> Filter {
        Filter {
            full,
            scrub: false,
            in_context: false,
            prev_kept: true,
            ring: Ring::default(),
        }
    }

    /// Takes `line` (without its newline), appending what is to be written to `out`.
    pub(crate) fn line(&mut self, line: &[u8], out: &mut Vec<u8>) {
        if self.scrub && (self.in_context || line.starts_with(CONTEXT_START)) {
            self.in_context = !line.starts_with(CONTEXT_END);
            write_line(out, &redact(line));
            return;
        }
        let kept = self.full || kept(line, self.prev_kept);
        self.prev_kept = kept;
        if kept {
            if !self.full && is_trigger(line) {
                self.dump(out);
            }
            write_line(out, &redact(line));
        } else {
            self.ring.push(&redact(line));
        }
    }

    /// The app ended; `crashed`: abnormally, so the crash context goes to `out`.
    pub(crate) fn end(&mut self, crashed: bool, out: &mut Vec<u8>) {
        if crashed {
            self.dump(out);
        }
        self.ring.clear();
    }

    fn dump(&mut self, out: &mut Vec<u8>) {
        if self.ring.lens.is_empty() {
            return;
        }
        out.extend_from_slice(CONTEXT_START);
        let _ = writeln!(
            out,
            "the {} lines before this point that the log left out, every level:",
            self.ring.lens.len()
        );
        let (a, b) = self.ring.bytes.as_slices();
        out.extend_from_slice(a);
        out.extend_from_slice(b);
        out.extend_from_slice(CONTEXT_END);
        out.push(b'\n');
        self.ring.clear();
    }
}

fn write_line(out: &mut Vec<u8>, line: &[u8]) {
    out.extend_from_slice(line);
    out.push(b'\n');
}

/// Whether a standard log keeps `line`; `prev_kept`: whether it kept the line before.
fn kept(line: &[u8], prev_kept: bool) -> bool {
    match level(line) {
        Some((b'V' | b'D', _)) => false,
        Some((b'I', rest)) => {
            rest.starts_with(b"droiduin: ") || rest.starts_with(b"Window: First frame on screen")
        }
        Some(_) => true,
        None if is_continuation(line) => prev_kept,
        None => true,
    }
}

/// A log line's level letter and what follows its `X/`, after an optional `[process] `.
fn level(line: &[u8]) -> Option<(u8, &[u8])> {
    let line = without_process(line);
    match line {
        [
            l @ (b'V' | b'D' | b'I' | b'W' | b'E' | b'F' | b'A' | b'?'),
            b'/',
            rest @ ..,
        ] if rest.windows(2).take(128).any(|w| w == b": ") => Some((*l, rest)),
        _ => None,
    }
}

/// `line` without the `[<process name>] ` that other processes' lines start with.
fn without_process(line: &[u8]) -> &[u8] {
    if line.first() == Some(&b'[')
        && let Some(end) = line.iter().take(256).position(|&b| b == b']')
        && line.get(end + 1) == Some(&b' ')
    {
        return &line[end + 2..];
    }
    line
}

fn is_continuation(line: &[u8]) -> bool {
    matches!(line.first(), None | Some(b' ' | b'\t'))
        || line.starts_with(b"Caused by: ")
        || line.starts_with(b"Suppressed: ")
}

/// Whether `line` says the app crashed or stopped responding: the crash context goes first.
fn is_trigger(line: &[u8]) -> bool {
    let line = without_process(line);
    match level(line) {
        Some((b'F' | b'A', _)) => true,
        Some((b'E' | b'W', _)) => {
            std::str::from_utf8(&line[..line.len().min(80)])
                .ok()
                .and_then(last_exit::crash_header)
                .is_some()
                || (line.starts_with(b"W/droiduin: ")
                    && line.windows(16).any(|w| w == b" not responding "))
                || (line.starts_with(b"E/droiduin: thread '")
                    && last_exit::panic(&String::from_utf8_lossy(line)).is_some())
        }
        Some(_) => false,
        None => {
            line.starts_with(b"Exception in thread \"")
                || line.starts_with(b"# A fatal error has been detected")
        }
    }
}

/// The last lines left out of the file, oldest first, each with its newline.
#[derive(Default)]
struct Ring {
    bytes: VecDeque<u8>,
    lens: VecDeque<usize>,
}

impl Ring {
    fn push(&mut self, line: &[u8]) {
        let line = &line[..line.len().min(RING_LINE_BYTES)];
        self.bytes.extend(line);
        self.bytes.push_back(b'\n');
        self.lens.push_back(line.len() + 1);
        while self.lens.len() > RING_LINES || self.bytes.len() > RING_BYTES {
            let Some(n) = self.lens.pop_front() else {
                break;
            };
            self.bytes.drain(..n);
        }
    }

    fn clear(&mut self) {
        self.bytes.clear();
        self.lens.clear();
    }
}

/// Cuts a byte stream into lines for a [`Filter`].
struct Lines {
    pending: Vec<u8>,
}

impl Lines {
    fn feed(&mut self, mut data: &[u8], filter: &mut Filter, out: &mut Vec<u8>) {
        while let Some(nl) = data.iter().position(|&b| b == b'\n') {
            if self.pending.is_empty() {
                filter.line(&data[..nl], out);
            } else {
                self.pending.extend_from_slice(&data[..nl]);
                filter.line(&self.pending, out);
                self.pending.clear();
            }
            data = &data[nl + 1..];
        }
        self.pending.extend_from_slice(data);
        if self.pending.len() > MAX_LINE {
            self.flush(filter, out);
        }
    }

    /// Takes the unfinished line as it is.
    fn flush(&mut self, filter: &mut Filter, out: &mut Vec<u8>) {
        if !self.pending.is_empty() {
            filter.line(&self.pending, out);
            self.pending.clear();
        }
    }
}

/// Starts a new log at `path` (`prefix::logs::rotate`) and points this process's stdout and
/// stderr at it. Returns the file, for [`start`].
pub(crate) fn open(path: &Path) -> io::Result<fs::File> {
    let file = prefix::logs::rotate(path)?;
    for fd in [libc::STDOUT_FILENO, libc::STDERR_FILENO] {
        dup2(file.as_raw_fd(), fd)?;
    }
    Ok(file)
}

/// Whether `package`'s full logs are on (the prefix at `root`): the hub's switch for all apps
/// or its own, until it turns itself off (`settings::full_logs_on`).
pub(crate) fn full_for(root: &Path, package: &str) -> bool {
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |d| d.as_secs());
    let all = settings::Store::load(&settings::store_path(root))
        .ok()
        .and_then(|s| s.full_logs_until());
    let own = settings::Permissions::load(&settings::permissions_path(root))
        .ok()
        .and_then(|p| p.full_logs_until(package));
    settings::full_logs_on(all, now) || settings::full_logs_on(own, now)
}

/// This run's end of the socket to the writer, once [`start`] started it.
static WRITER: OnceLock<UnixStream> = OnceLock::new();

/// Starts the writer of `file` (from [`open`]), with every line (`full`) or the standard
/// ones, and points stdout and stderr at it. The process must be single-threaded. When it
/// can't, the output goes nowhere rather than unredacted to the file.
pub(crate) fn start(file: fs::File, full: bool) {
    if let Err(e) = fork_writer(file, full) {
        eprintln!("W/droiduin: no log writer ({e}): the app's output is not kept");
        if let Ok(null) = fs::OpenOptions::new().write(true).open("/dev/null") {
            for fd in [libc::STDOUT_FILENO, libc::STDERR_FILENO] {
                let _ = dup2(null.as_raw_fd(), fd);
            }
        }
    }
}

fn fork_writer(file: fs::File, full: bool) -> io::Result<()> {
    let (read, write) = io::pipe()?;
    let (ours, theirs) = UnixStream::pair()?;
    // SAFETY: fork(2) in a single-threaded process (the caller's promise).
    match unsafe { libc::fork() } {
        -1 => Err(io::Error::last_os_error()),
        0 => {
            drop((write, ours));
            writer_setup(&[read.as_raw_fd(), theirs.as_raw_fd(), file.as_raw_fd()]);
            serve(read.into(), theirs, file, full);
            // SAFETY: _exit(2) ends the forked writer without running the parent's exit code.
            unsafe { libc::_exit(0) }
        }
        _ => {
            drop((read, theirs, file));
            for fd in [libc::STDOUT_FILENO, libc::STDERR_FILENO] {
                dup2(write.as_raw_fd(), fd)?;
            }
            let _ = WRITER.set(ours);
            Ok(())
        }
    }
}

/// Has the writer write what the app printed, with its exit `status` (the crash context for
/// a crash), and waits until it has (at most [`FINISH_TIMEOUT`]). Nothing without a writer.
pub(crate) fn finish(status: i32) {
    let Some(mut writer) = WRITER.get() else {
        return;
    };
    let _ = io::stdout().flush();
    let _ = writer.set_write_timeout(Some(FINISH_TIMEOUT));
    let _ = writer.set_read_timeout(Some(FINISH_TIMEOUT));
    if writer.write_all(&status.to_le_bytes()).is_ok() {
        let _ = writer.read(&mut [0u8]);
    }
}

/// The forked writer: keeps only `keep` of the descriptors (the app's instance lock and
/// sockets must not outlive the app in it), outputs nothing itself, and lets termination
/// signals pass, ending only when the app's processes all closed the pipe.
fn writer_setup(keep: &[RawFd]) {
    // SAFETY: open(2), dup2(2), close_range(2), signal(2) and prctl(2) on this process's own
    // descriptors and dispositions, with valid arguments.
    unsafe {
        let null = libc::open(c"/dev/null".as_ptr(), libc::O_RDWR | libc::O_CLOEXEC);
        if null >= 0 {
            for fd in 0..=2 {
                libc::dup2(null, fd);
            }
        }
        let mut keep = keep.to_vec();
        keep.sort_unstable();
        let mut from = 3;
        for fd in keep {
            if fd > from {
                libc::close_range(from as u32, fd as u32 - 1, 0);
            }
            from = from.max(fd + 1);
        }
        libc::close_range(from as u32, u32::MAX, 0);
        for sig in [libc::SIGTERM, libc::SIGINT, libc::SIGHUP, libc::SIGQUIT] {
            libc::signal(sig, libc::SIG_IGN);
        }
        libc::prctl(libc::PR_SET_NAME, c"droiduin-log".as_ptr());
    }
}

/// The writer's loop: lines from `pipe` through the filter into `file` until the pipe's
/// writers are all gone; the exit status from `control` (see [`finish`]).
fn serve(pipe: OwnedFd, mut control: UnixStream, mut file: fs::File, full: bool) {
    let mut pipe = fs::File::from(pipe);
    let mut filter = Filter::new(full);
    let mut lines = Lines {
        pending: Vec::new(),
    };
    let mut buf = vec![0u8; 64 * 1024];
    let mut out = Vec::with_capacity(64 * 1024);
    let mut control_open = true;
    let mut ended = false;
    loop {
        let mut fds = [pollfd(pipe.as_raw_fd()), pollfd(control.as_raw_fd())];
        let count = if control_open { 2 } else { 1 };
        // SAFETY: poll(2) on `count` initialized pollfds.
        if unsafe { libc::poll(fds.as_mut_ptr(), count, -1) } < 0 {
            if io::Error::last_os_error().kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return;
        }
        if fds[0].revents != 0 {
            match pipe.read(&mut buf) {
                Ok(0) | Err(_) => {
                    lines.flush(&mut filter, &mut out);
                    // A run that ended without saying how ended abnormally.
                    filter.end(!ended, &mut out);
                    let _ = file.write_all(&out);
                    return;
                }
                Ok(n) => lines.feed(&buf[..n], &mut filter, &mut out),
            }
        }
        if control_open && fds[1].revents != 0 {
            let mut status = [0u8; 4];
            match control.read_exact(&mut status) {
                Err(_) => control_open = false,
                Ok(()) => {
                    // Everything the app printed is in the pipe by now: write it all.
                    drain(&mut pipe, &mut buf, &mut lines, &mut filter, &mut out);
                    lines.flush(&mut filter, &mut out);
                    let crashed = last_exit::LastExit {
                        status: i32::from_le_bytes(status),
                        reason: None,
                        logged: true,
                    }
                    .crashed();
                    filter.end(crashed, &mut out);
                    ended = true;
                    let _ = file.write_all(&out);
                    out.clear();
                    let _ = control.write_all(&[1]);
                }
            }
        }
        if !out.is_empty() {
            let _ = file.write_all(&out);
            out.clear();
        }
    }
}

/// Reads what `pipe` holds now, without waiting for more.
fn drain(
    pipe: &mut fs::File,
    buf: &mut [u8],
    lines: &mut Lines,
    filter: &mut Filter,
    out: &mut Vec<u8>,
) {
    let fd = pipe.as_raw_fd();
    loop {
        let mut p = pollfd(fd);
        // SAFETY: poll(2) on one initialized pollfd, not waiting.
        if unsafe { libc::poll(&mut p, 1, 0) } <= 0 || p.revents & libc::POLLIN == 0 {
            return;
        }
        match pipe.read(buf) {
            Ok(0) | Err(_) => return,
            Ok(n) => lines.feed(&buf[..n], filter, out),
        }
    }
}

fn pollfd(fd: RawFd) -> libc::pollfd {
    libc::pollfd {
        fd,
        events: libc::POLLIN,
        revents: 0,
    }
}

fn dup2(from: RawFd, to: RawFd) -> io::Result<()> {
    // SAFETY: dup2(2) of an open descriptor onto a standard stream.
    if unsafe { libc::dup2(from, to) } < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

/// What `droiduin setup` does to the logs (see the module comment); idempotent. A running
/// app's current log is left to the run writing it, and the broker's to the broker.
pub(crate) fn tidy(prefix: &prefix::Prefix) -> io::Result<()> {
    let now = SystemTime::now();
    let store = settings::store_path(&prefix.root);
    if let Ok(mut s) = settings::Store::load(&store)
        && s.migrate_detailed_logs(now.duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()))
    {
        s.save(&store)?;
    }
    let installed: Vec<String> = prefix::packages::read(&prefix.packages_list())?
        .into_iter()
        .map(|p| p.name)
        .collect();
    for path in prefix::logs::tidy(&prefix.log_dir(), now)? {
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        let (package, current) = match name.rsplit_once(".log") {
            Some((package, "")) => (package, true),
            Some((package, n)) if n.starts_with('.') => (package, false),
            _ => continue,
        };
        if package == "droiduin-system" || (current && prefix.running(package)) {
            continue;
        }
        if !installed.iter().any(|p| p == package) {
            prefix::logs::remove(&prefix.log_file(package))?;
            continue;
        }
        scrub(&path, full_for(&prefix.root, package))?;
    }
    Ok(())
}

/// Rewrites the log at `path`, which an earlier version may have written whole and
/// unredacted, through the filter: redacted, and with only the standard lines unless `full`.
/// What an earlier scrub or run wrote passes unchanged (crash context included), so scrubbing
/// again changes nothing. The file is replaced whole, keeping its modification time.
pub(crate) fn scrub(path: &Path, full: bool) -> io::Result<()> {
    let text = fs::read(path)?;
    let mut filter = Filter::new(full);
    filter.scrub = true;
    let mut lines = Lines {
        pending: Vec::new(),
    };
    let mut out = Vec::with_capacity(text.len());
    lines.feed(&text, &mut filter, &mut out);
    lines.flush(&mut filter, &mut out);
    // How that run ended is not known here: its crash context, if any, is already there.
    filter.end(false, &mut out);
    if out == text {
        return Ok(());
    }
    let modified = fs::metadata(path)?.modified()?;
    let mut tmp = path.as_os_str().to_owned();
    tmp.push(".scrub");
    let tmp = std::path::PathBuf::from(tmp);
    {
        use std::os::unix::fs::OpenOptionsExt as _;
        let mut f = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(0o600)
            .open(&tmp)?;
        f.write_all(&out)?;
        f.set_modified(modified)?;
    }
    fs::rename(&tmp, path)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(full: bool, input: &str, crashed: bool) -> String {
        let mut filter = Filter::new(full);
        let mut lines = Lines {
            pending: Vec::new(),
        };
        let mut out = Vec::new();
        // In odd pieces, as a pipe delivers them.
        for chunk in input.as_bytes().chunks(7) {
            lines.feed(chunk, &mut filter, &mut out);
        }
        lines.flush(&mut filter, &mut out);
        filter.end(crashed, &mut out);
        String::from_utf8(out).unwrap()
    }

    const RUN: &str = "\
I/droiduin: com.x log (droiduin 0.2.2-88f72fbc), started at 1 (Unix time), full
I/droiduin: JVM start 100 ms (AOT cache), translate 2 ms (cached)
D/Gms: Auth=ya29.a0AfB_byC1234567890abcdef
I/Launcher: Starting com.x/.Main
V/Chatty: tick
W/Res: missing resource 0x7f010001
I/Window: First frame on screen 300 ms after launch
OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes
D/Net: request failed
D/Net: java.io.IOException: reset
D/Net: \tat com.x.Net.get(Net.java:3)
E/Net: giving up
\tat com.x.Net.retry(Net.java:9)
Caused by: java.io.IOException: reset
";

    #[test]
    fn standard_logs_keep_warnings_errors_and_droiduin_lifecycle() {
        let out = run(false, RUN, false);
        assert_eq!(
            out,
            "\
I/droiduin: com.x log (droiduin 0.2.2-88f72fbc), started at 1 (Unix time), full
I/droiduin: JVM start 100 ms (AOT cache), translate 2 ms (cached)
W/Res: missing resource 0x7f010001
I/Window: First frame on screen 300 ms after launch
OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes
E/Net: giving up
\tat com.x.Net.retry(Net.java:9)
Caused by: java.io.IOException: reset
"
        );
    }

    #[test]
    fn full_logs_keep_every_line_redacted() {
        let out = run(true, RUN, false);
        assert_eq!(out.lines().count(), RUN.lines().count());
        assert!(out.contains("D/Gms: Auth=‹redacted›\n"), "{out}");
        assert!(!out.contains("ya29.a0"));
    }

    #[test]
    fn continuation_lines_follow_the_line_they_continue() {
        let input = "D/X: trace\n\tat a.B.c(B.java:1)\nCaused by: x\n\t... 3 more\n\
                     W/X: trace\n\tat a.B.c(B.java:1)\n";
        assert_eq!(
            run(false, input, false),
            "W/X: trace\n\tat a.B.c(B.java:1)\n"
        );
    }

    #[test]
    fn a_crash_writes_the_context_before_it() {
        let input = "\
D/App: loading token=abc123
W/App: slow
D/App: about to fail
E/AndroidRuntime: FATAL EXCEPTION: main
E/AndroidRuntime: java.lang.IllegalStateException: boom
D/App: after
";
        let out = run(false, input, false);
        assert_eq!(
            out,
            "\
W/App: slow
I/droiduin: crash context: the 2 lines before this point that the log left out, every level:
D/App: loading token=‹redacted›
D/App: about to fail
I/droiduin: end of crash context
E/AndroidRuntime: FATAL EXCEPTION: main
E/AndroidRuntime: java.lang.IllegalStateException: boom
"
        );
        assert_eq!(
            last_exit::reason(out.as_bytes()).as_deref(),
            Some("java.lang.IllegalStateException: boom")
        );
        // Scrubbing it changes nothing.
        assert_eq!(scrubbed(&out), out);
    }

    fn scrubbed(text: &str) -> String {
        let mut filter = Filter::new(false);
        filter.scrub = true;
        let mut out = Vec::new();
        for line in text.lines() {
            filter.line(line.as_bytes(), &mut out);
        }
        String::from_utf8(out).unwrap()
    }

    #[test]
    fn other_triggers_and_abnormal_ends_write_the_context() {
        for (trigger, at_end) in [
            (
                "W/droiduin: com.x not responding (main thread busy 5 s)",
                false,
            ),
            ("[com.x:bg] F/libc: Fatal signal 11 (SIGSEGV)", false),
            (
                "# A fatal error has been detected by the Java Runtime Environment:",
                false,
            ),
            ("Exception in thread \"worker\" java.lang.Error: x", false),
            (
                "E/droiduin: thread 'main' panicked at src/run.rs:1:2: x",
                false,
            ),
            ("W/X: an ordinary warning", true),
        ] {
            let input = format!("D/App: before\n{trigger}\n");
            let out = run(false, &input, at_end);
            let context = out.find("D/App: before").expect(trigger);
            let line = out.find(trigger).unwrap();
            assert_eq!(context < line, !at_end, "{out}");
        }
        assert_eq!(run(false, "D/App: before\nW/X: w\n", false), "W/X: w\n");
    }

    #[test]
    fn the_ring_keeps_the_last_lines() {
        let input: String = (0..1000).map(|i| format!("D/App: line {i}\n")).collect();
        let out = run(false, &input, true);
        assert!(out.contains("the 400 lines before"), "{}", &out[..200]);
        assert!(!out.contains("D/App: line 599\n") && out.contains("D/App: line 600\n"));
        let long = format!("D/App: {}\n", "x".repeat(20_000)).repeat(40);
        let out = run(false, &long, true);
        assert!(out.len() <= RING_BYTES + 200, "{}", out.len());
    }

    #[test]
    fn scrub_rewrites_an_old_log_once() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
            "../../target/droiduin-tests/app-log-{}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("com.x.log");
        fs::write(&path, RUN).unwrap();
        scrub(&path, false).unwrap();
        let once = fs::read_to_string(&path).unwrap();
        assert_eq!(once, run(false, RUN, false));
        scrub(&path, false).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), once);
        fs::remove_dir_all(dir).unwrap();
    }

    /// Release-build cost per line: `cargo test --release -p droiduin --bin droiduin
    /// app_log::tests::per_line_cost -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn per_line_cost() {
        let line_set = RUN.to_string();
        let input: String = line_set.repeat(20_000);
        let n = input.lines().count();
        for full in [false, true] {
            let t0 = std::time::Instant::now();
            let out = run(full, &input, false);
            let ns = t0.elapsed().as_nanos() as f64 / n as f64;
            eprintln!(
                "full={full}: {n} lines, {ns:.0} ns/line, {} bytes out",
                out.len()
            );
        }
    }
}
