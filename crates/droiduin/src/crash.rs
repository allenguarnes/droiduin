//! An app process's native crash, handled as Android handles one: no core dump, one line in
//! the app's log, and droiduin-system told before the process dies.
//!
//! HotSpot reports a fatal error (a fault in native code, a JNI fatal error) itself: a
//! summary in the log, the full report in the error file (`-XX:ErrorFile`, one per process,
//! named by its pid: [`reports`]), then it aborts. [`prepare`] turns its core dump off
//! (`-XX:-CreateCoredumpOnCrash`: it exits with status 1 instead of raising `SIGABRT`, so the
//! kernel never hands the process to the core handler, systemd-coredump, and no desktop crash
//! notifier hears of it) and sets `RLIMIT_CORE` to 0 for the process and the programs it
//! starts (exec-native), whose crashes then leave no core file either (Android keeps no core
//! dumps of apps). A developer who wants a core passes `-J-XX:+CreateCoredumpOnCrash`, which
//! keeps the VM's `SIGABRT` and the core limit the run inherited.
//!
//! The VM's abort hook ([`abort_hook`], the JNI invocation API's `abort` option) runs once the
//! report is written. It sends droiduin-system `APP_CRASHED` (`system::am`; on Android the
//! native crash listener tells the activity manager), so the process's death counts as a
//! crash there (its bad-process rule), then logs one line naming the process, the signal (the
//! report's first line) and where the report is. It runs inside the VM's crash handling, maybe
//! in a signal handler: it allocates nothing, takes no lock and makes only async-signal-safe
//! calls, on data readied before (`prepare`, [`set_broker`]).

use std::{
    io::Write as _,
    os::{fd::RawFd, unix::ffi::OsStrExt as _},
    path::{Path, PathBuf},
    sync::{
        OnceLock,
        atomic::{AtomicI32, Ordering},
    },
};

use system::protocol::{self, HEADER_LEN, Header};

/// The VM option that keeps core dumps (see the module docs).
const CORE_DUMPS: &str = "-XX:+CreateCoredumpOnCrash";
/// The VM's error file option.
const ERROR_FILE: &str = "-XX:ErrorFile=";
/// How much of the report the hook reads for its first line.
const HEAD_MAX: usize = 4096;
/// Longest error file path the hook handles.
const PATH_MAX: usize = 4096;

/// What the hook needs, readied by [`prepare`].
struct Hook {
    /// The process's name.
    name: String,
    /// The error file's path as the process sees it and as the user's host shows it, each
    /// split at the pid (`%p`); `None` without one.
    report: Option<(Split, Split)>,
}

/// A path pattern before and after its `%p`.
struct Split {
    head: Vec<u8>,
    tail: Vec<u8>,
}

impl Split {
    fn of(pattern: &[u8]) -> Split {
        let at = pattern.windows(2).position(|w| w == b"%p");
        let (head, tail) = match at {
            Some(i) => (&pattern[..i], &pattern[i + 2..]),
            None => (pattern, &[][..]),
        };
        Split {
            head: head.to_vec(),
            tail: tail.to_vec(),
        }
    }

    /// The path for `pid` into `buf`, NUL-terminated; the path's length, `None` when too long.
    fn path(&self, pid: &[u8], buf: &mut [u8; PATH_MAX]) -> Option<usize> {
        let mut w = &mut buf[..];
        w.write_all(&self.head).ok()?;
        w.write_all(pid).ok()?;
        w.write_all(&self.tail).ok()?;
        w.write_all(b"\0").ok()?;
        Some(PATH_MAX - w.len() - 1)
    }
}

static HOOK: OnceLock<Hook> = OnceLock::new();
/// The process's connection to droiduin-system, -1 for none.
static BROKER: AtomicI32 = AtomicI32::new(-1);
/// The `APP_CRASHED` frame: a one-way call to the activity manager with no data.
static FRAME: OnceLock<[u8; HEADER_LEN]> = OnceLock::new();

/// The per-process error file of the fixed one `fixed` (`Prefix::jvm_error_file`): the
/// pattern `<dir>/<stem>.%p.log`.
fn pattern(fixed: &Path) -> PathBuf {
    let stem = fixed.file_stem().unwrap_or_default().to_string_lossy();
    fixed.with_file_name(format!("{stem}.%p.log"))
}

/// The error reports left in place of `fixed` (`Prefix::jvm_error_file`): one per crashed
/// process (`<stem>.<pid>.log`), and `fixed` itself, which an earlier version wrote.
pub(crate) fn reports(fixed: &Path) -> Vec<PathBuf> {
    let (Some(dir), Some(stem)) = (fixed.parent(), fixed.file_stem()) else {
        return Vec::new();
    };
    let stem = stem.as_bytes();
    let Ok(entries) = std::fs::read_dir(dir) else {
        return Vec::new();
    };
    entries
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            let name = p.file_name().map_or(&[][..], |n| n.as_bytes());
            let pid = name
                .strip_prefix(stem)
                .and_then(|n| n.strip_prefix(b"."))
                .and_then(|n| n.strip_suffix(b".log"));
            p == fixed || pid.is_some_and(|d| !d.is_empty() && d.iter().all(u8::is_ascii_digit))
        })
        .collect()
}

/// Readies crash handling for app process `name` before its VM starts: the core limit, and
/// the hook's data. `report` is the error file (`Prefix::jvm_error_file`) as the host shows it
/// and as the process sees it, `None` for a process that writes none (an isolated one);
/// `vm_opts` the command line's VM options, which come after the returned ones and so win.
/// Returns the VM options to add.
pub(crate) fn prepare(
    name: &str,
    report: Option<(&Path, &Path)>,
    vm_opts: &[String],
) -> Vec<String> {
    let mut opts = Vec::new();
    if !vm_opts.iter().any(|o| o == CORE_DUMPS) {
        opts.push("-XX:-CreateCoredumpOnCrash".to_owned());
        let mut limit = libc::rlimit {
            rlim_cur: 0,
            rlim_max: 0,
        };
        // SAFETY: getrlimit(2) and setrlimit(2) with a valid struct. The hard limit stays.
        unsafe {
            if libc::getrlimit(libc::RLIMIT_CORE, &mut limit) == 0 {
                limit.rlim_cur = 0;
                libc::setrlimit(libc::RLIMIT_CORE, &limit);
            }
        }
    }
    let own = vm_opts
        .iter()
        .rev()
        .find_map(|o| o.strip_prefix(ERROR_FILE));
    let report = match (own, report) {
        // The command line's error file, which the process sees and the user named.
        (Some(file), _) => Some((Split::of(file.as_bytes()), Split::of(file.as_bytes()))),
        (None, Some((host, seen))) => {
            let seen = pattern(seen);
            opts.push(format!("{ERROR_FILE}{}", seen.display()));
            let host = pattern(host);
            Some((
                Split::of(seen.as_os_str().as_bytes()),
                Split::of(host.as_os_str().as_bytes()),
            ))
        }
        (None, None) => None,
    };
    let _ = HOOK.set(Hook {
        name: name.to_owned(),
        report,
    });
    opts
}

/// Notes `fd`, this process's connection to droiduin-system, for the hook.
pub(crate) fn set_broker(fd: RawFd) {
    FRAME.get_or_init(|| {
        let header = Header {
            kind: protocol::TRANSACT,
            flags: protocol::FLAG_ONEWAY,
            handle: 0,
            code: system::am::APP_CRASHED,
            ..Header::default()
        };
        let mut frame = [0; HEADER_LEN];
        header.encode(&mut frame);
        frame
    });
    BROKER.store(fd, Ordering::Relaxed);
}

/// HotSpot's `abort` hook: see the module docs.
pub(crate) extern "C" fn abort_hook() {
    let Some(hook) = HOOK.get() else {
        return;
    };
    let fd = BROKER.load(Ordering::Relaxed);
    if let (true, Some(frame)) = (fd >= 0, FRAME.get()) {
        // SAFETY: send(2) of a static buffer; a full or closed socket just fails.
        unsafe {
            libc::send(
                fd,
                frame.as_ptr().cast(),
                frame.len(),
                libc::MSG_DONTWAIT | libc::MSG_NOSIGNAL,
            )
        };
    }
    // SAFETY: getpid(2).
    let pid = unsafe { libc::getpid() };
    let mut digits = [0u8; 12];
    let pid = decimal(pid as u32, &mut digits);
    let mut head = [0u8; HEAD_MAX];
    let mut shown = [0u8; PATH_MAX];
    let found = hook.report.as_ref().and_then(|(seen, host)| {
        let mut path = [0u8; PATH_MAX];
        seen.path(pid, &mut path)?;
        let n = read_head(&path, &mut head)?;
        let len = host.path(pid, &mut shown)?;
        Some((fatal_error(&head[..n]), len))
    });
    let mut line = [0u8; 2 * PATH_MAX];
    let mut w = &mut line[..];
    let _ = w.write_all(b"E/droiduin: process ");
    let _ = w.write_all(hook.name.as_bytes());
    let _ = w.write_all(b" (pid ");
    let _ = w.write_all(pid);
    let _ = w.write_all(b") crashed: ");
    match found {
        Some((what, len)) => {
            let _ = w.write_all(what.unwrap_or(b"a fatal error"));
            let _ = w.write_all(b"; JVM error report: ");
            let _ = w.write_all(&shown[..len]);
        }
        None => {
            let _ = w.write_all(b"a fatal error; no JVM error report");
        }
    }
    let _ = w.write_all(b"\n");
    let len = 2 * PATH_MAX - w.len();
    // SAFETY: write(2) of a stack buffer to stderr, the app's log.
    unsafe { libc::write(2, line.as_ptr().cast(), len) };
}

/// `n` in decimal, written at the end of `buf`.
fn decimal(mut n: u32, buf: &mut [u8; 12]) -> &[u8] {
    let mut at = buf.len();
    loop {
        at -= 1;
        buf[at] = b'0' + (n % 10) as u8;
        n /= 10;
        if n == 0 {
            return &buf[at..];
        }
    }
}

/// Reads the start of the NUL-terminated `path` into `buf`: how much, `None` when it can't.
fn read_head(path: &[u8], buf: &mut [u8; HEAD_MAX]) -> Option<usize> {
    // SAFETY: open(2), read(2) into a buffer of its length and close(2); `path` holds a NUL.
    unsafe {
        let fd = libc::open(path.as_ptr().cast(), libc::O_RDONLY | libc::O_CLOEXEC);
        if fd < 0 {
            return None;
        }
        let n = libc::read(fd, buf.as_mut_ptr().cast(), buf.len());
        libc::close(fd);
        (n > 0).then_some(n as usize)
    }
}

/// What the report's header says happened: its first `#  ` line up to the position
/// (`SIGSEGV (0xb)`, `Internal Error (...)`); `None` when it has none.
fn fatal_error(report: &[u8]) -> Option<&[u8]> {
    let line = report
        .split(|&b| b == b'\n')
        .find_map(|l| l.strip_prefix(b"#  ").filter(|l| !l.is_empty()))?;
    let end = [&b" at pc="[..], b", pid="]
        .iter()
        .filter_map(|m| line.windows(m.len()).position(|w| w == *m))
        .min()
        .unwrap_or(line.len());
    Some(&line[..end])
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_reports_header_names_the_signal() {
        let report = b"#\n# A fatal error has been detected by the Java Runtime Environment:\n#\n\
            #  SIGSEGV (0xb) at pc=0x00007f0012345678, pid=7, tid=9\n#\n";
        assert_eq!(fatal_error(report), Some(&b"SIGSEGV (0xb)"[..]));
        let internal = b"#\n#  Internal Error (jni.cpp:123), pid=7, tid=9\n";
        assert_eq!(
            fatal_error(internal),
            Some(&b"Internal Error (jni.cpp:123)"[..])
        );
        assert_eq!(fatal_error(b"# There is insufficient memory\n"), None);
    }

    #[test]
    fn each_process_has_its_own_error_file() {
        let fixed = Path::new("/data/data/com.x/.droiduin_hs_err.log");
        let p = pattern(fixed);
        assert_eq!(p, Path::new("/data/data/com.x/.droiduin_hs_err.%p.log"));
        let split = Split::of(p.as_os_str().as_bytes());
        let mut buf = [0u8; PATH_MAX];
        let mut digits = [0u8; 12];
        let n = split.path(decimal(4071, &mut digits), &mut buf).unwrap();
        assert_eq!(&buf[..n], b"/data/data/com.x/.droiduin_hs_err.4071.log");
        assert_eq!(buf[n], 0);
        assert_eq!(decimal(0, &mut digits), b"0");
    }

    #[test]
    fn reports_are_the_per_process_files_and_the_old_one() {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/crash-reports-test")
            .join(std::process::id().to_string());
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        for f in [
            ".droiduin_hs_err.log",
            ".droiduin_hs_err.12.log",
            ".droiduin_hs_err..log",
            ".droiduin_hs_err.x.log",
            ".droiduin_window",
        ] {
            std::fs::write(dir.join(f), "").unwrap();
        }
        let mut got = reports(&dir.join(".droiduin_hs_err.log"));
        got.sort();
        assert_eq!(
            got,
            [
                dir.join(".droiduin_hs_err.12.log"),
                dir.join(".droiduin_hs_err.log")
            ]
        );
        let _ = std::fs::remove_dir_all(&dir);
    }
}
