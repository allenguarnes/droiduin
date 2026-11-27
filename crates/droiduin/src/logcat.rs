//! The process's log buffers and `logcat` over them, for apps that run `logcat` (crash
//! reporters such as ACRA attach `logcat -d -v time`, log viewers follow it).
//!
//! On Android logd keeps the log in memory and, since 4.1, an app's `logcat` shows only its
//! own lines. Here each app process keeps its own: `android.util.Log` and the NDK's liblog
//! record every line they write ([`record`]) into per-buffer rings of [`BUFFER_BYTES`]
//! (logd's default size), and `droiduin.runtime.Logcat` runs a [`Session`] in the app's VM
//! in place of the program. So an app sees its own process's lines, never another app's (nor
//! its other processes', which Android would show).
//!
//! The options, filters and line formats are logcat's (AOSP `system/logging/logcat/logcat.cpp`
//! and `liblog/logprint.cpp`): `-d`, `-c`, `-s`, `-D`, `-t`/`-T` (a count; a time is taken as
//! "everything"), `-m`, `-b`, `-v` (formats `brief process tag thread raw time threadtime long`;
//! modifiers `usec nsec year epoch UTC`, the rest accepted and ignored), `--pid`, and
//! `TAG:LEVEL` filter specs. Options that need logd or files (`-f`, `-g`, `-S`, `-L`, `-e`,
//! `-B`, ...) fail as an unknown option would.

use std::{
    collections::VecDeque,
    sync::{Condvar, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};

/// Each buffer's size, as logd's default (`ro.logd.size`, 256 KiB).
const BUFFER_BYTES: usize = 256 * 1024;
/// What an entry costs besides its tag and message (logd's header, roughly).
const ENTRY_OVERHEAD: usize = 32;
/// logd's buffers by id (`log_id_t`).
const BUFFER_NAMES: [&str; 8] = [
    "main", "radio", "events", "system", "crash", "stats", "security", "kernel",
];
pub(crate) const LOG_ID_MAIN: u8 = 0;
const LOG_ID_SYSTEM: u8 = 3;
const LOG_ID_CRASH: u8 = 4;
const LOG_ID_KERNEL: u8 = 7;
const SILENT: u8 = 8;
const LETTERS: &[u8; 9] = b"??VDIWEFS";

struct Entry {
    seq: u64,
    sec: i64,
    nsec: u32,
    pid: u32,
    tid: u32,
    prio: u8,
    buffer: u8,
    tag: Box<str>,
    msg: Box<str>,
}

impl Entry {
    fn cost(&self) -> usize {
        ENTRY_OVERHEAD + self.tag.len() + self.msg.len()
    }
}

struct Rings {
    buffers: [VecDeque<Entry>; 8],
    bytes: [usize; 8],
    next_seq: u64,
}

static RINGS: Mutex<Rings> = Mutex::new(Rings {
    buffers: [const { VecDeque::new() }; 8],
    bytes: [0; 8],
    next_seq: 1,
});
static NEW_ENTRY: Condvar = Condvar::new();

/// Records a line written to `buffer` (`LOG_ID_*`) at `prio` (`ANDROID_LOG_*`) by the calling
/// thread. The framework's `FATAL EXCEPTION` report goes to the crash buffer, as Android's
/// `RuntimeInit` writes it there.
pub(crate) fn record(buffer: u8, prio: u8, tag: &str, msg: &str) {
    let buffer = match buffer {
        LOG_ID_MAIN if tag == "AndroidRuntime" && msg.starts_with("FATAL EXCEPTION") => {
            LOG_ID_CRASH
        }
        b if (b as usize) < BUFFER_NAMES.len() => b,
        _ => LOG_ID_MAIN,
    };
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default();
    // SAFETY: gettid(2) has no arguments and cannot fail.
    let tid = unsafe { libc::gettid() } as u32;
    let mut entry = Entry {
        seq: 0,
        sec: now.as_secs() as i64,
        nsec: now.subsec_nanos(),
        pid: std::process::id(),
        tid,
        prio,
        buffer,
        tag: tag.into(),
        msg: msg.into(),
    };
    let mut rings = RINGS.lock().unwrap_or_else(|e| e.into_inner());
    entry.seq = rings.next_seq;
    rings.next_seq += 1;
    let b = buffer as usize;
    rings.bytes[b] += entry.cost();
    rings.buffers[b].push_back(entry);
    while rings.bytes[b] > BUFFER_BYTES
        && let Some(old) = rings.buffers[b].pop_front()
    {
        rings.bytes[b] -= old.cost();
    }
    drop(rings);
    NEW_ENTRY.notify_all();
}

#[derive(Clone, Copy, PartialEq, Debug)]
enum Format {
    Brief,
    Process,
    Tag,
    Thread,
    Raw,
    Time,
    ThreadTime,
    Long,
}

/// A `logcat` command line, parsed.
#[derive(Debug, PartialEq)]
struct Options {
    /// `-d`/`-t`: print what is there and end, rather than follow.
    dump: bool,
    clear: bool,
    dividers: bool,
    /// `-t`/`-T` with a count: only the last this many lines.
    tail: Option<usize>,
    max_count: Option<usize>,
    /// Bit `1 << id` per buffer.
    buffers: u8,
    format: Format,
    usec: bool,
    nsec: bool,
    year: bool,
    epoch: bool,
    utc: bool,
    pid: Option<u32>,
    /// The level for tags without a rule.
    default_level: u8,
    /// `(tag, level)` rules, the last added first (logprint prepends them).
    rules: Vec<(String, u8)>,
}

impl Options {
    fn parse(args: &[String]) -> Result<Options, String> {
        let mut o = Options {
            dump: false,
            clear: false,
            dividers: false,
            tail: None,
            max_count: None,
            buffers: 0,
            format: Format::ThreadTime,
            usec: false,
            nsec: false,
            year: false,
            epoch: false,
            utc: false,
            pid: None,
            default_level: 2,
            rules: Vec::new(),
        };
        let (mut got_t, mut silent) = (false, false);
        let mut specs = Vec::new();
        let mut i = 0;
        let mut only_operands = false;
        while i < args.len() {
            let arg = &args[i];
            i += 1;
            if only_operands || !arg.starts_with('-') || arg == "-" {
                specs.push(arg.as_str());
                continue;
            }
            if arg == "--" {
                only_operands = true;
                continue;
            }
            // (option, its argument when it takes one)
            let mut opts: Vec<(char, Option<String>)> = Vec::new();
            if let Some(long) = arg.strip_prefix("--") {
                let (name, inline) = match long.split_once('=') {
                    Some((n, v)) => (n, Some(v.to_owned())),
                    None => (long, None),
                };
                let (c, takes) = match name {
                    "buffer" => ('b', true),
                    "clear" => ('c', false),
                    "dividers" => ('D', false),
                    "format" => ('v', true),
                    "head" | "max-count" => ('m', true),
                    "tail" => ('t', true),
                    "pid" => ('P', true),
                    _ => return Err(format!("Unknown option '{arg}'.")),
                };
                let value = match (takes, inline) {
                    (false, _) => None,
                    (true, Some(v)) => Some(v),
                    (true, None) => match args.get(i) {
                        Some(v) => {
                            i += 1;
                            Some(v.clone())
                        }
                        None => return Err(format!("Option '{arg}' needs an argument.")),
                    },
                };
                opts.push((c, value));
            } else {
                let chars: Vec<char> = arg[1..].chars().collect();
                let mut k = 0;
                while k < chars.len() {
                    let c = chars[k];
                    k += 1;
                    match c {
                        'c' | 'd' | 'D' | 's' => opts.push((c, None)),
                        't' | 'T' | 'v' | 'b' | 'm' => {
                            let rest: String = chars[k..].iter().collect();
                            let value = if !rest.is_empty() {
                                rest
                            } else if let Some(v) = args.get(i) {
                                i += 1;
                                v.clone()
                            } else {
                                return Err(format!("Option '{arg}' needs an argument."));
                            };
                            opts.push((c, Some(value)));
                            break;
                        }
                        _ => return Err(format!("Unknown option '{arg}'.")),
                    }
                }
            }
            for (c, value) in opts {
                let value = value.unwrap_or_default();
                match c {
                    'c' => o.clear = true,
                    'd' => o.dump = true,
                    'D' => o.dividers = true,
                    's' => silent = true,
                    't' | 'T' => {
                        if c == 't' {
                            got_t = true;
                            o.dump = true;
                        }
                        // A time (not all digits): from then on; taken as everything.
                        if !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit()) {
                            o.tail = Some(value.parse::<usize>().unwrap_or(1).max(1));
                        }
                    }
                    'm' => match value.parse::<usize>() {
                        Ok(n) if n >= 1 => o.max_count = Some(n),
                        _ => {
                            return Err(format!(
                                "-m '{value}' isn't an integer greater than zero."
                            ));
                        }
                    },
                    'P' => match value.parse::<u32>() {
                        _ if o.pid.is_some() => {
                            return Err("Only one --pid argument can be provided.".into());
                        }
                        Ok(p) if p >= 1 => o.pid = Some(p),
                        _ => return Err(format!("pid '{value}' out of range.")),
                    },
                    'b' => {
                        for name in value.split(is_delimiter).filter(|s| !s.is_empty()) {
                            o.buffers |= match name {
                                "default" => {
                                    1 << LOG_ID_MAIN | 1 << LOG_ID_SYSTEM | 1 << LOG_ID_CRASH
                                }
                                "all" => u8::MAX,
                                _ => match BUFFER_NAMES.iter().position(|&n| n == name) {
                                    Some(id) => 1 << id,
                                    None => return Err(format!("Unknown -b buffer '{name}'.")),
                                },
                            };
                        }
                    }
                    'v' => {
                        for name in value.split(is_delimiter).filter(|s| !s.is_empty()) {
                            o.set_format(name)?;
                        }
                    }
                    _ => unreachable!(),
                }
            }
        }
        if o.max_count.is_some() && got_t {
            return Err("Cannot use -m (--max-count) and -t together.".into());
        }
        if o.buffers == 0 {
            o.buffers =
                1 << LOG_ID_MAIN | 1 << LOG_ID_SYSTEM | 1 << LOG_ID_CRASH | 1 << LOG_ID_KERNEL;
        }
        if silent {
            let _ = o.add_rule("*:s");
        }
        // ANDROID_LOG_TAGS is the device's, not the app's: no specs means everything.
        for spec in specs {
            for rule in spec.split([' ', '\t', ',']).filter(|s| !s.is_empty()) {
                o.add_rule(rule)
                    .map_err(|_| format!("Invalid filter expression '{spec}'."))?;
            }
        }
        Ok(o)
    }

    /// `-v name`: a format or a modifier. Without one the format is threadtime
    /// (`ANDROID_PRINTF_LOG` is the device's setting, not the app's).
    fn set_format(&mut self, name: &str) -> Result<(), String> {
        self.format = match name {
            "brief" => Format::Brief,
            "process" => Format::Process,
            "tag" => Format::Tag,
            "thread" => Format::Thread,
            "raw" => Format::Raw,
            "time" => Format::Time,
            "threadtime" => Format::ThreadTime,
            "long" => Format::Long,
            _ => {
                match name {
                    "usec" => self.usec = true,
                    "nsec" => self.nsec = true,
                    "year" => self.year = true,
                    "epoch" => self.epoch = true,
                    "UTC" => self.utc = true,
                    "color" | "colour" | "printable" | "zone" | "monotonic" | "uid"
                    | "descriptive" => {}
                    _ => return Err(format!("Invalid -v '{name}'.")),
                }
                return Ok(());
            }
        };
        Ok(())
    }

    /// A `TAG[:LEVEL]` filter rule (logprint's `android_log_addFilterRule`).
    fn add_rule(&mut self, rule: &str) -> Result<(), ()> {
        let (tag, level) = match rule.split_once(':') {
            Some((tag, l)) => (tag, level(l.bytes().next().unwrap_or(0)).ok_or(())?),
            None => (rule, None),
        };
        if tag.is_empty() {
            return Err(());
        }
        if tag == "*" {
            self.default_level = level.unwrap_or(3);
        } else {
            self.rules.insert(0, (tag.to_owned(), level.unwrap_or(2)));
        }
        Ok(())
    }

    fn shows(&self, e: &Entry) -> bool {
        let level = self
            .rules
            .iter()
            .find(|(tag, _)| **tag == *e.tag)
            .map_or(self.default_level, |r| r.1);
        e.prio >= level && self.pid.is_none_or(|p| p == e.pid) && self.buffers & 1 << e.buffer != 0
    }

    /// The entry as logcat prints it (logprint's `android_log_formatLogLine`).
    fn format_entry(&self, e: &Entry, out: &mut Vec<u8>) {
        use std::io::Write as _;
        let letter = LETTERS.get(e.prio as usize).copied().unwrap_or(b'?') as char;
        let time = if matches!(
            self.format,
            Format::Time | Format::ThreadTime | Format::Long
        ) {
            self.time(e)
        } else {
            String::new()
        };
        let tag = &*e.tag;
        let (pid, tid) = (e.pid, e.tid);
        let prefix = match self.format {
            Format::Tag => format!("{letter}/{tag:<8}: "),
            Format::Process => format!("{letter}({pid:>5}) "),
            Format::Thread => format!("{letter}({pid:>5}:{tid:>5}) "),
            Format::Raw => String::new(),
            Format::Time => format!("{time} {letter}/{tag:<8}({pid:>5}): "),
            Format::ThreadTime => format!("{time} {pid:>5} {tid:>5} {letter} {tag:<8}: "),
            Format::Long => {
                let _ = write!(
                    out,
                    "[ {time} {pid:>5}:{tid:>5} {letter}/{tag:<8} ]\n{}\n\n",
                    e.msg
                );
                return;
            }
            Format::Brief => format!("{letter}/{tag:<8}({pid:>5}): "),
        };
        let suffix = match self.format {
            Format::Process => format!("  ({tag})\n"),
            _ => "\n".to_owned(),
        };
        let msg = e.msg.strip_suffix('\n').unwrap_or(&e.msg);
        for line in msg.split('\n') {
            out.extend_from_slice(prefix.as_bytes());
            out.extend_from_slice(line.as_bytes());
            out.extend_from_slice(suffix.as_bytes());
        }
    }

    fn time(&self, e: &Entry) -> String {
        let mut text = if self.epoch {
            format!("{:>19}", e.sec)
        } else {
            let t = e.sec as libc::time_t;
            // SAFETY: an all-zero tm is a valid value.
            let mut tm: libc::tm = unsafe { std::mem::zeroed() };
            // SAFETY: both read `t` and fill `tm`, valid for the call.
            unsafe {
                if self.utc {
                    libc::gmtime_r(&t, &mut tm);
                } else {
                    libc::localtime_r(&t, &mut tm);
                }
            }
            let date = format!(
                "{:02}-{:02} {:02}:{:02}:{:02}",
                tm.tm_mon + 1,
                tm.tm_mday,
                tm.tm_hour,
                tm.tm_min,
                tm.tm_sec
            );
            match self.year {
                true => format!("{}-{date}", tm.tm_year + 1900),
                false => date,
            }
        };
        if self.nsec {
            text += &format!(".{:09}", e.nsec);
        } else if self.usec {
            text += &format!(".{:06}", e.nsec / 1000);
        } else {
            text += &format!(".{:03}", e.nsec / 1_000_000);
        }
        text
    }
}

/// logcat's delimiters for `-b` and `-v` lists.
fn is_delimiter(c: char) -> bool {
    ",:; \t\n\r\x0C".contains(c)
}

/// A filter level letter or digit (logprint's `filterCharToPri`); `Some(None)` for `*`.
fn level(c: u8) -> Option<Option<u8>> {
    Some(Some(match c.to_ascii_lowercase() {
        c @ b'0'..=b'9' => match c - b'0' {
            n if n >= SILENT => 2,
            n => n,
        },
        b'v' => 2,
        b'd' => 3,
        b'i' => 4,
        b'w' => 5,
        b'e' => 6,
        b'f' => 7,
        b's' => SILENT,
        b'*' => return Some(None),
        _ => return None,
    }))
}

/// One run of `logcat`: its options and how far it has printed.
pub(crate) struct Session {
    options: Options,
    /// The last entry printed or passed over.
    seq: u64,
    started: bool,
    ended: bool,
    printed: usize,
    printed_start: u8,
    last_printed: Option<u8>,
}

impl Session {
    /// Parses `args` (without the program); the error is logcat's message.
    pub(crate) fn new(args: &[String]) -> Result<Session, String> {
        Ok(Session {
            options: Options::parse(args)?,
            seq: 0,
            started: false,
            ended: false,
            printed: 0,
            printed_start: 0,
            last_printed: None,
        })
    }

    /// The next output, waiting up to `wait` for new lines when following; empty when none
    /// came, `None` once the command has ended (a dump, `-c`, or `-m` reached).
    pub(crate) fn next(&mut self, wait: Duration) -> Option<Vec<u8>> {
        if self.ended {
            return None;
        }
        let o = &self.options;
        let mut rings = RINGS.lock().unwrap_or_else(|e| e.into_inner());
        if o.clear {
            for b in 0..BUFFER_NAMES.len() {
                if o.buffers & 1 << b != 0 {
                    rings.buffers[b].clear();
                    rings.bytes[b] = 0;
                }
            }
            self.ended = true;
            return None;
        }
        if self.started
            && !rings
                .buffers
                .iter()
                .any(|b| b.back().is_some_and(|e| e.seq > self.seq))
        {
            rings = NEW_ENTRY
                .wait_timeout(rings, wait)
                .unwrap_or_else(|e| e.into_inner())
                .0;
        }
        let mut entries: Vec<&Entry> = rings
            .buffers
            .iter()
            .flat_map(|b| b.iter().filter(|e| e.seq > self.seq))
            .collect();
        entries.sort_unstable_by_key(|e| e.seq);
        if let Some(last) = entries.last() {
            self.seq = last.seq;
        }
        let mut shown: Vec<&Entry> = entries.into_iter().filter(|e| o.shows(e)).collect();
        if !self.started
            && let Some(n) = o.tail
        {
            shown.drain(..shown.len().saturating_sub(n));
        }
        self.started = true;
        let mut out = Vec::new();
        for e in shown {
            if o.max_count.is_some_and(|m| self.printed >= m) {
                break;
            }
            if self.last_printed != Some(e.buffer) {
                let first = self.printed_start & 1 << e.buffer == 0;
                if first || o.dividers {
                    let how = if first { "beginning of" } else { "switch to" };
                    out.extend_from_slice(
                        format!("--------- {how} {}\n", BUFFER_NAMES[e.buffer as usize]).as_bytes(),
                    );
                }
                self.last_printed = Some(e.buffer);
                self.printed_start |= 1 << e.buffer;
            }
            o.format_entry(e, &mut out);
            self.printed += 1;
        }
        if o.dump || o.max_count.is_some_and(|m| self.printed >= m) {
            self.ended = true;
        }
        Some(out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn opts(args: &str) -> Result<Options, String> {
        Options::parse(
            &args
                .split_whitespace()
                .map(str::to_owned)
                .collect::<Vec<_>>(),
        )
    }

    fn entry(prio: u8, tag: &str, msg: &str) -> Entry {
        Entry {
            seq: 1,
            sec: 1_700_000_000,
            nsec: 123_456_789,
            pid: 4321,
            tid: 4330,
            prio,
            buffer: LOG_ID_MAIN,
            tag: tag.into(),
            msg: msg.into(),
        }
    }

    fn line(args: &str, e: &Entry) -> String {
        let mut out = Vec::new();
        opts(args).unwrap().format_entry(e, &mut out);
        String::from_utf8(out).unwrap()
    }

    #[test]
    fn formats_lines_as_logprint() {
        let e = entry(4, "MyApp", "hello\nworld\n");
        assert_eq!(
            line("-v brief", &e),
            "I/MyApp   ( 4321): hello\nI/MyApp   ( 4321): world\n"
        );
        assert_eq!(line("-v tag", &e), "I/MyApp   : hello\nI/MyApp   : world\n");
        assert_eq!(
            line("-v process", &e),
            "I( 4321) hello  (MyApp)\nI( 4321) world  (MyApp)\n"
        );
        assert_eq!(
            line("-v thread", &e),
            "I( 4321: 4330) hello\nI( 4321: 4330) world\n"
        );
        assert_eq!(line("-v raw", &e), "hello\nworld\n");
        let e = entry(6, "MyApp", "boom");
        assert_eq!(
            line("-v epoch,time", &e),
            "         1700000000.123 E/MyApp   ( 4321): boom\n"
        );
        assert_eq!(
            line("-v UTC -v usec", &e),
            "11-14 22:13:20.123456  4321  4330 E MyApp   : boom\n"
        );
        assert_eq!(
            line("-v long,UTC,year", &e),
            "[ 2023-11-14 22:13:20.123  4321: 4330 E/MyApp    ]\nboom\n\n"
        );
        assert_eq!(line("-v raw", &entry(4, "T", "")), "\n");
    }

    #[test]
    fn parses_options_as_logcat() {
        let o = opts("-d -v time -t 100").unwrap();
        assert!(o.dump);
        assert_eq!((o.format, o.tail), (Format::Time, Some(100)));
        assert_eq!(o.buffers, 1 << 0 | 1 << 3 | 1 << 4 | 1 << 7);
        let o = opts("-b crash,main -T5 --pid=12").unwrap();
        assert!(!o.dump);
        assert_eq!((o.buffers, o.tail, o.pid), (1 << 4 | 1, Some(5), Some(12)));
        assert_eq!(opts("--pid 7 -ds").unwrap().pid, Some(7));
        assert!(opts("-ds").unwrap().dump);
        assert_eq!(opts("-t '01-01 00:00:00.000'").unwrap().tail, None);
        assert_eq!(opts("-x").unwrap_err(), "Unknown option '-x'.");
        assert_eq!(opts("-f /x").unwrap_err(), "Unknown option '-f'.");
        assert_eq!(opts("-v bogus").unwrap_err(), "Invalid -v 'bogus'.");
        assert_eq!(opts("-b nope").unwrap_err(), "Unknown -b buffer 'nope'.");
        assert_eq!(
            opts("-d MyApp:Q").unwrap_err(),
            "Invalid filter expression 'MyApp:Q'."
        );
        assert!(opts("-m 2 -t 3").is_err());
        assert!(opts("-v").is_err());
    }

    #[test]
    fn filters_by_tag_level_and_pid() {
        let o = opts("MyApp:W *:S").unwrap();
        assert!(o.shows(&entry(5, "MyApp", "")));
        assert!(!o.shows(&entry(4, "MyApp", "")));
        assert!(!o.shows(&entry(7, "Other", "")));
        let o = opts("-s MyApp").unwrap();
        assert!(o.shows(&entry(2, "MyApp", "")) && !o.shows(&entry(6, "Other", "")));
        // `*` alone is DEBUG; the last rule for a tag wins.
        let o = opts("* T:E T:V").unwrap();
        assert!(!o.shows(&entry(2, "X", "")) && o.shows(&entry(3, "X", "")));
        assert!(o.shows(&entry(2, "T", "")));
        assert!(!opts("--pid=1").unwrap().shows(&entry(4, "T", "")));
        assert!(!opts("-b crash").unwrap().shows(&entry(4, "T", "")));
    }

    /// The rings are the process's: this test owns its tags and finds its own lines.
    #[test]
    fn dumps_tails_and_follows_own_lines() {
        let tag = "LogcatTest";
        record(LOG_ID_MAIN, 3, tag, "one");
        record(LOG_ID_MAIN, 4, tag, "two");
        record(
            LOG_ID_MAIN,
            6,
            "AndroidRuntime",
            "FATAL EXCEPTION: main\nProcess: x",
        );
        let args = |s: &str| s.split_whitespace().map(str::to_owned).collect::<Vec<_>>();
        let mut s = Session::new(&args("-d -v tag -t 1 LogcatTest *:S")).unwrap();
        let out = String::from_utf8(s.next(Duration::ZERO).unwrap()).unwrap();
        assert_eq!(out, "--------- beginning of main\nI/LogcatTest: two\n");
        assert!(s.next(Duration::ZERO).is_none());
        let mut s = Session::new(&args("-d -v tag -b crash AndroidRuntime:E *:S")).unwrap();
        let out = String::from_utf8(s.next(Duration::ZERO).unwrap()).unwrap();
        assert!(out.starts_with(
            "--------- beginning of crash\nE/AndroidRuntime: FATAL EXCEPTION: main\n"
        ));
        // Following: what is there, then lines as they come, up to -m.
        let mut s = Session::new(&args("-v raw -m 3 LogcatFollow *:S")).unwrap();
        record(LOG_ID_MAIN, 4, "LogcatFollow", "a");
        assert_eq!(
            s.next(Duration::ZERO).unwrap(),
            b"--------- beginning of main\na\n"
        );
        assert_eq!(s.next(Duration::from_millis(1)).unwrap(), b"");
        let t = std::thread::spawn(|| {
            std::thread::sleep(Duration::from_millis(20));
            record(LOG_ID_MAIN, 4, "LogcatFollow", "b\nc");
        });
        let mut got = Vec::new();
        while got.len() < 4 {
            got.extend(s.next(Duration::from_secs(5)).unwrap());
        }
        t.join().unwrap();
        assert_eq!(got, b"b\nc\n");
        // -m counts entries: one more ends it.
        record(LOG_ID_MAIN, 4, "LogcatFollow", "d");
        assert_eq!(s.next(Duration::ZERO).unwrap(), b"d\n");
        assert!(s.next(Duration::ZERO).is_none());
    }
}
