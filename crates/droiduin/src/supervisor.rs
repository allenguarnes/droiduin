//! The app's processes: one per `android:process` name of its activities, services and
//! providers (`system::index::Index::processes`, after the main process, index 0), each its
//! own JVM. An app declares any number of names (Firefox ~85: a process per tab), but at most
//! [`MAX_PROCESSES`] run at once: each running process holds one of that many slots, taken as
//! it starts and free again once it exited, so a later name can run in it. A process that
//! would start while every slot is taken is not started (a `W/droiduin` line says so): the
//! envelope it was for is lost, and droiduin-system fails the work an attach was for, as
//! Android fails a start it can't make, rather than running it in another process, which
//! breaks apps that keep per-process state (Gecko's tab processes). The process index
//! (its place in the list) names a process everywhere, never its slot. The
//! supervisor, a single-threaded process with no VM (PID 1 of a sandboxed app's PID
//! namespace, else the `run` process itself), forks them on demand (first the one the run is
//! for: the main process, or the process a background start names) and carries one-way
//! envelopes between them; their Binder calls to each other go through `droiduin-system`,
//! as between apps.
//!
//! An app process asks for an activity start in another process, or for that process to
//! attach to `droiduin-system` (which has a service or provider of it to reach), over the
//! control socket, a `SOCK_SEQPACKET` socket shared by all of them: a request is a
//! little-endian `u16` header, then an envelope of at most [`MAX_ENVELOPE`] bytes. The header
//! indexes the process list, and a process that does not run is started for its envelope;
//! [`SIGNAL`] is a signal for another app process (`Process.killProcess`), with
//! its pid and signal number as two `i32`s, refused for any pid the supervisor did not start. A
//! SIGKILL is waited for before the next request, so a start that follows it (ProcessPhoenix:
//! kill the main process, then start it again) finds the process gone. [`STOP`] ends the
//! whole app (a force stop from the hub or `droiduin stop`, or the "not responding"
//! prompt's Force quit, [`stop`]): every app process gets SIGTERM, and SIGKILL after
//! [`STOP_GRACE`] (or SIGKILL at once when its one-byte body is 1), and the supervisor exits
//! as if SIGTERM had ended the app, which the hub shows as stopped, not crashed. The process
//! that records the app's AOT cache ([`recording`]) gets [`RECORDING_GRACE`] instead: its VM
//! writes the training data as it exits, and killed during that, the app gets no cache.
//!
//! [`EXITING`] says that a process ends itself (`Process.killProcess(myPid())`, the app's
//! own `System.exit`), with its pid: Android shows no crash for that, so its exit counts as
//! status 0 for the app's, though the process's line still logs its own status. Kills by
//! anything else (a stop, the Force quit, the OOM killer) keep theirs. Its one-byte body is 1
//! when the main process ends itself while restarting at a size the user chose (Unity's
//! player ends its process as its Activity is destroyed): the supervisor then starts it again
//! ([`Start::Again`]), as Android restarts the process for that change. The notice may be read
//! after the process was reaped, so the pid the main process ran last is kept for it.
//!
//! [`SHOWN`] says whether a process has an activity task open (a window, shown or hidden; a
//! headless run's task counts too) and whether the user restricted the app's background
//! activity (the hub's "Background activity" switch off, read from the process's live
//! settings), with its pid and a one-byte body: bit 0 the task, bit 1 the restriction. A
//! process sends it when its task opens and once it ended (its overlay windows closed), and
//! every process when the restriction changes. A process started for another app's component
//! (a background start, `run --background`, and the processes it starts for the broker) that
//! never had a task open and crashes is not shown as a crash of the app: its exit counts as
//! status 0 for the app's, as Android shows nothing for a background process's crash (the
//! crash is in the log, `crash`).
//!
//! The restricted app's end: with its background activity restricted, nothing of the app
//! outlives its windows. Once a run that had a window has none left (every task ended or its
//! process gone, however it went: closed, crashed, killed, `System.exit`) for
//! [`RESTRICTED_GRACE`], the supervisor ends every process of it as a stop does, and exits
//! with the status of the process that ended last by itself (the main process's 0 after a
//! close). Starting a process for an activity, or handing an activity to a running one,
//! counts as a window for that grace, so a crash screen or a ProcessPhoenix restart in another
//! process gets its window up. On Android, removing the task kills the app's processes, and an
//! app denied `RUN_ANY_IN_BACKGROUND` gets no services in the background (foreground ones
//! included) and no starts for broadcasts, alarms or `PendingIntent`s (which droiduin-system
//! refuses, `standby`); without the restriction, processes with running services live on
//! by Android's rules (`droiduin.app.AppThread`).
//!
//! [`CLOSING`] keeps that Force quit within reach when the process that should answer it
//! freezes whole (stopped, ptrace-suspended, its prompt thread blocked): while a close the
//! user asked for is unanswered, the process's prompt thread (`display::hang`) sends one
//! every [`CLOSING_EVERY`] with its pid and a one-byte body of 1, and a body of 0 once the
//! close is answered or dropped. A process with a close pending that stays silent for
//! [`CLOSING_SILENCE`] is stopped as a Force quit would: the user already asked for it to go.
//!
//! The supervisor never reads envelopes, past their kind (an activity's counts as a window
//! for the restricted app's end). A running process gets them in its inbox, a
//! `SOCK_SEQPACKET` pair made when it was forked; a process that does not run is forked with
//! the envelope already in its inbox ([`Start::Envelope`]), and its startup reads it there.
//! Envelopes come from the framework (`droiduin.app.Processes`): the xdg-activation token, a
//! NUL, binder names, a NUL, then a `Parcel` that starts with the envelope's kind; only
//! [`first_envelope`] looks into one, in the new process. The one envelope the supervisor
//! makes itself is [`ATTACH_ENVELOPE`].
//!
//! Requests run one at a time in arrival order, and a process's requests are all handled
//! before its exit counts, so a process may start another and exit at once (crash screens).
//! While no main process runs, the supervisor also serves the launch socket (`launch`), one
//! message per wake: a background start for another process than the main one (the broker's
//! `run --background --process <name>`) becomes an [`ATTACH_ENVELOPE`] for that process,
//! started for it if it does not run; a stop request ends the app; any other launch forks a
//! main process ([`Start::Launch`]) that takes the message ([`take_launch`]). The supervisor
//! forwards termination signals to every app process, reaps orphans (a sandboxed app's
//! `exec-native` children) without counting them, and exits with the status of the last app
//! process once none is left.
//!
//! An `android:isolatedProcess` service's process is not in the list: droiduin-system asks
//! for one per instance (`run --background --isolated <uid> <name>`, a launch the main
//! process passes on as an [`ISOLATED`] request with the uid and name, or the supervisor
//! takes itself while no main process runs), and the supervisor starts it at an index past
//! the app's processes, in a free slot as any other. When the app is sandboxed it starts in
//! PID, network and IPC namespaces of its own ([`Isolation::Namespaces`]), so it can see,
//! trace or signal none of the app's processes, nor reach their sockets; the sandbox then
//! takes the app's files from its view (`sandbox`). It gets no control socket and no inbox:
//! it can't start, signal or stop the app's processes, and its only channel is the broker
//! connection of its isolated uid.
//!
//! The process that outlives them all (the supervisor, or for a sandboxed app the `run`
//! process waiting for its PID 1) records that status for the hub as it exits ([`finish`];
//! `prefix::last_exit`), with the crash's reason from the app's log.

use std::{
    fs,
    io::{self, Write as _},
    os::fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd, RawFd},
    path::PathBuf,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, AtomicI32, Ordering},
    },
    time::{Duration, Instant},
};

use prefix::instance::{Primary, Request as LaunchRequest};

/// Most processes of an app that run at once (the slots; see the module docs).
pub(crate) const MAX_PROCESSES: usize = 16;
/// Largest envelope: one socket message (the default socket buffer holds ~208 KiB).
pub(crate) const MAX_ENVELOPE: usize = 200 * 1024;
/// Header of a signal request.
pub(crate) const SIGNAL: u16 = u16::MAX;
/// Header of a stop request.
pub(crate) const STOP: u16 = u16::MAX - 1;
/// Header of a close-pending notice.
pub(crate) const CLOSING: u16 = u16::MAX - 2;
/// Header of a request for an isolated process.
pub(crate) const ISOLATED: u16 = u16::MAX - 3;
/// Header of an ending-itself notice.
pub(crate) const EXITING: u16 = u16::MAX - 4;
/// Header of a task-state notice.
pub(crate) const SHOWN: u16 = u16::MAX - 5;
/// A [`SHOWN`] notice's bits: the process has a task open; the app's background activity is
/// restricted.
const TASK_OPEN: u8 = 1;
const RESTRICTED: u8 = 2;
/// How long a restricted app's processes outlive its last window (see the module docs):
/// AOSP's grace after an app's last visible activity, during which droiduin-system still
/// counts the app as in use and starts its background work (the same constant).
const RESTRICTED_GRACE: Duration = system::am::VISIBLE_GRACE;
/// The kind of an envelope that starts activities (`droiduin.app.Processes.ACTIVITY`).
const ACTIVITY_KIND: u8 = 1;
/// Longest isolated process name.
const ISOLATED_NAME_MAX: usize = 512;
/// How long a stop waits for the app's processes to end on SIGTERM before killing them.
const STOP_GRACE: Duration = Duration::from_secs(2);
/// The same for the process that records the AOT cache (`cds`), whose VM writes the training
/// data as SIGTERM halts it. Measured headless on a 16-thread desktop,
/// from the stop to the run's exit: NewPipe 1.6-1.9 s (56 MB of training data), Telegram
/// 2.5 s (108 MB). Six times the longest, for slower machines, larger apps and longer
/// sessions, and still a wait a user who asked for a stop sits through; past it the
/// recording is given up (the next launch records again).
pub(crate) const RECORDING_GRACE: Duration = Duration::from_secs(15);
/// How often a process with a close pending says so.
pub(crate) const CLOSING_EVERY: Duration = Duration::from_millis(500);
/// How long a process with a close pending may stay silent before the app is stopped.
const CLOSING_SILENCE: Duration = Duration::from_secs(3);
/// How long a connection to the launch socket has to send its message: the supervisor serves
/// nothing else meanwhile, and a launcher sends it at once.
const LAUNCH_READ: Duration = Duration::from_secs(1);

/// The envelope that has a process attach to `droiduin-system`, as `droiduin.app.Processes`
/// writes it (`attach`): no token, no binder names, then the parcel: the kind (`ATTACH`, 2)
/// and an empty intent array, both little-endian `i32`s.
const ATTACH_ENVELOPE: &[u8] = &[0, 0, 2, 0, 0, 0, 0, 0, 0, 0];

/// How an app process came to be.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Start {
    /// The process the `run` that started the app is for: the main process, or the one a
    /// background start names (`run --background --process`).
    First,
    /// A main process for a launch while none ran: the launch's message is
    /// [`take_launch`]'s.
    Launch,
    /// Started for the envelope that waits in its inbox.
    Envelope,
    /// An isolated service's process ([`isolated`] says which).
    Isolated,
    /// The main process again, after it ended itself restarting at a new size ([`EXITING`]):
    /// a launch with no intent.
    Again,
}

/// An isolated process: the uid droiduin-system gave it and its name.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Isolated {
    pub uid: u32,
    pub name: String,
}

/// How an isolated process is kept from the app's processes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Isolation {
    /// PID, network and IPC namespaces of its own (a sandboxed app).
    Namespaces,
    /// None: the app runs with the user's access (no sandbox, or Full access).
    None,
}

/// This isolated process's uid and name (set in it as it starts).
static ISOLATED_SELF: OnceLock<Isolated> = OnceLock::new();

/// The uid and name of this process when it is an isolated one.
pub(crate) fn isolated() -> Option<&'static Isolated> {
    ISOLATED_SELF.get()
}

/// What an app process is: its index in the process list and how it started.
#[derive(Debug, Clone, Copy)]
pub(crate) struct Role {
    pub index: usize,
    pub start: Start,
    /// No process of this index ran before in this run.
    pub fresh: bool,
}

/// This app process's ends of the control socket and of its inbox.
struct Channel {
    control: OwnedFd,
    inbox: OwnedFd,
}

static CHANNEL: OnceLock<Channel> = OnceLock::new();

/// The launch a [`Start::Launch`] process was forked for.
static LAUNCH: Mutex<Option<LaunchRequest>> = Mutex::new(None);

/// The launch request this [`Start::Launch`] process was started for, once.
pub(crate) fn take_launch() -> Option<LaunchRequest> {
    LAUNCH.lock().ok()?.take()
}

/// The isolated process a launch `message` asks for with `--background --isolated <uid>
/// <name>`.
pub(crate) fn isolated_launch(message: &[String]) -> Option<Isolated> {
    let [_, background, isolated, uid, name, ..] = message else {
        return None;
    };
    if background != "--background" || isolated != "--isolated" {
        return None;
    }
    let uid = uid.parse().ok()?;
    (!name.is_empty() && name.len() <= ISOLATED_NAME_MAX).then(|| Isolated {
        uid,
        name: name.clone(),
    })
}

/// The process index a launch `message` (the activation token, then the intent options)
/// names with `--background --process <name>`, when it is another than the main one.
fn background_process(message: &[String], names: &[String]) -> Option<usize> {
    let [_, background, process, name, ..] = message else {
        return None;
    };
    if background != "--background" || process != "--process" {
        return None;
    }
    names.iter().skip(1).position(|n| n == name).map(|i| i + 1)
}

/// Sends `envelope` for process `header` (its index) to the supervisor. Returns once it is queued: the sender may exit right after.
pub(crate) fn send(header: u16, envelope: &[u8]) -> io::Result<()> {
    if envelope.len() > MAX_ENVELOPE {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!(
                "envelope of {} bytes is over {MAX_ENVELOPE}",
                envelope.len()
            ),
        ));
    }
    let mut msg = Vec::with_capacity(2 + envelope.len());
    msg.extend_from_slice(&header.to_le_bytes());
    msg.extend_from_slice(envelope);
    send_on(&channel()?.control, &msg, 0)
}

/// Asks the supervisor to start isolated process `isolated`.
pub(crate) fn start_isolated(isolated: &Isolated) -> io::Result<()> {
    let mut msg = ISOLATED.to_le_bytes().to_vec();
    msg.extend_from_slice(&isolated.uid.to_le_bytes());
    msg.extend_from_slice(isolated.name.as_bytes());
    send_on(&channel()?.control, &msg, 0)
}

/// Asks the supervisor to send `sig` to app process `pid`.
pub(crate) fn signal(pid: i32, sig: i32) -> io::Result<()> {
    let mut msg = SIGNAL.to_le_bytes().to_vec();
    msg.extend_from_slice(&pid.to_le_bytes());
    msg.extend_from_slice(&sig.to_le_bytes());
    send_on(&channel()?.control, &msg, 0)
}

/// Asks the supervisor to end every process of the app: SIGTERM first, SIGKILL after
/// [`STOP_GRACE`], or SIGKILL at once when `now`.
pub(crate) fn stop(now: bool) -> io::Result<()> {
    let mut msg = STOP.to_le_bytes().to_vec();
    msg.push(now as u8);
    send_on(&channel()?.control, &msg, 0)
}

/// Whether this app process has a task open, as it last told the supervisor.
static TASK: AtomicBool = AtomicBool::new(false);

/// Tells the supervisor whether this process has a task open (`Some`: it opened or ended;
/// `None`: as last said) and whether the app's background activity is restricted now (see
/// [`SHOWN`]).
pub(crate) fn task_state(open: Option<bool>) -> io::Result<()> {
    let open = match open {
        Some(open) => {
            TASK.store(open, Ordering::Relaxed);
            open
        }
        None => TASK.load(Ordering::Relaxed),
    };
    let restricted = crate::live_settings::background_restricted();
    let mut msg = SHOWN.to_le_bytes().to_vec();
    msg.extend_from_slice(&(std::process::id() as i32).to_le_bytes());
    let state = if open { TASK_OPEN } else { 0 } | if restricted { RESTRICTED } else { 0 };
    msg.push(state);
    send_on(&channel()?.control, &msg, 0)
}

/// Tells the supervisor that this process is ending itself, to be started again when
/// `again` (see [`EXITING`]).
pub(crate) fn exiting(again: bool) -> io::Result<()> {
    let mut msg = EXITING.to_le_bytes().to_vec();
    msg.extend_from_slice(&(std::process::id() as i32).to_le_bytes());
    msg.push(again as u8);
    send_on(&channel()?.control, &msg, 0)
}

/// Where the supervisor notes that the recording process's VM exited (see [`recording`]).
static RECORDED: OnceLock<fs::File> = OnceLock::new();

/// Says that the first main process of the run this process is about to supervise records
/// the app's AOT cache (`cds`): a stop gives it [`RECORDING_GRACE`], and once it has exited
/// by itself, its exit work done, the supervisor writes a byte to `recorded`. A file and not
/// a path: a sandbox's supervisor does not see the host's paths.
pub(crate) fn recording(recorded: fs::File) {
    let _ = RECORDED.set(recorded);
}

/// Whether this app process records the app's AOT cache (`cds`): its VM writes the training
/// data as it exits, so the process must end through the VM.
static RECORDING: AtomicBool = AtomicBool::new(false);

/// Says whether this app process records the app's AOT cache (see [`end`]).
pub(crate) fn set_recording(recording: bool) {
    RECORDING.store(recording, Ordering::Relaxed);
}

/// Ends this app process with `status` at once, as Android kills an app's process: no exit
/// handlers, no wait for its threads or for the VM's exit (`droiduin.app.Processes.end`
/// flushed what had to be written). Returns in the process that records the AOT cache,
/// which must end through the VM, having stopped taking launches (`launch::stop_serving`).
pub(crate) fn end(status: i32) {
    crate::launch::stop_serving();
    if !RECORDING.load(Ordering::Relaxed) {
        let _ = io::stdout().flush();
        // SAFETY: _exit(2) ends the process without running anything of it.
        unsafe { libc::_exit(status) }
    }
}

/// Tells the supervisor whether a close the user asked for is still unanswered in this
/// process (see [`CLOSING`]). Never blocks.
pub(crate) fn closing(pending: bool) -> io::Result<()> {
    let mut msg = CLOSING.to_le_bytes().to_vec();
    msg.extend_from_slice(&(std::process::id() as i32).to_le_bytes());
    msg.push(pending as u8);
    send_on(&channel()?.control, &msg, libc::MSG_DONTWAIT)
}

/// The next envelope in this process's inbox, waiting for it; `None` once the supervisor is
/// gone.
pub(crate) fn receive() -> io::Result<Option<Vec<u8>>> {
    let inbox = channel()?.inbox.as_raw_fd();
    let mut buf = vec![0u8; MAX_ENVELOPE];
    loop {
        // SAFETY: recv(2) into a live buffer of its length.
        let n = unsafe { libc::recv(inbox, buf.as_mut_ptr().cast(), buf.len(), 0) };
        match n {
            0 => return Ok(None),
            n if n > 0 => {
                buf.truncate(n as usize);
                return Ok(Some(buf));
            }
            _ => {
                let e = io::Error::last_os_error();
                if e.kind() != io::ErrorKind::Interrupted {
                    return Err(e);
                }
            }
        }
    }
}

/// The activation token (empty for none) and the kind of the envelope waiting in the inbox
/// (left there).
pub(crate) fn first_envelope() -> io::Result<(String, u8)> {
    let inbox = channel()?.inbox.as_raw_fd();
    let mut buf = vec![0u8; 4096];
    // SAFETY: recv(2) into a live buffer of its length; MSG_PEEK leaves the message queued.
    let n = unsafe { libc::recv(inbox, buf.as_mut_ptr().cast(), buf.len(), libc::MSG_PEEK) };
    if n < 0 {
        return Err(io::Error::last_os_error());
    }
    buf.truncate(n as usize);
    Ok(token_and_kind(&buf))
}

/// An envelope's token and kind: the token ends at the first NUL, the binder names at the
/// second, and the parcel after them starts with the kind (0 when the peeked part is short).
fn token_and_kind(envelope: &[u8]) -> (String, u8) {
    let mut parts = envelope.splitn(3, |&b| b == 0);
    let token = String::from_utf8_lossy(parts.next().unwrap_or_default()).into_owned();
    let kind = parts.nth(1).and_then(|parcel| parcel.first().copied());
    (token, kind.unwrap_or(0))
}

fn channel() -> io::Result<&'static Channel> {
    CHANNEL
        .get()
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotConnected, "no supervisor"))
}

/// send(2) of one message; `flags` besides MSG_NOSIGNAL (a gone peer is EPIPE).
fn send_on(fd: &OwnedFd, msg: &[u8], flags: libc::c_int) -> io::Result<()> {
    loop {
        // SAFETY: send(2) of a live buffer.
        let n = unsafe {
            libc::send(
                fd.as_raw_fd(),
                msg.as_ptr().cast(),
                msg.len(),
                flags | libc::MSG_NOSIGNAL,
            )
        };
        if n >= 0 {
            return Ok(());
        }
        let e = io::Error::last_os_error();
        if e.kind() != io::ErrorKind::Interrupted {
            return Err(e);
        }
    }
}

/// A checked request (see the module docs).
#[derive(Debug, PartialEq)]
enum Request<'a> {
    Deliver {
        index: usize,
        envelope: &'a [u8],
    },
    Signal {
        pid: i32,
        sig: i32,
    },
    Stop {
        now: bool,
    },
    Closing {
        pid: i32,
        pending: bool,
    },
    Exiting {
        pid: i32,
        again: bool,
    },
    Shown {
        pid: i32,
        open: bool,
        restricted: bool,
    },
    Isolated(Isolated),
}

/// Checks request `msg` for a list of `count` processes.
fn parse(msg: &[u8], count: usize) -> Result<Request<'_>, &'static str> {
    let (Some(&lo), Some(&hi)) = (msg.first(), msg.get(1)) else {
        return Err("short request");
    };
    let header = u16::from_le_bytes([lo, hi]);
    let body = &msg[2..];
    if header == STOP {
        return match *body {
            [now @ (0 | 1)] => Ok(Request::Stop { now: now == 1 }),
            _ => Err("bad stop request"),
        };
    }
    if header == CLOSING {
        return match *body {
            [a, b, c, d, pending @ (0 | 1)] => Ok(Request::Closing {
                pid: i32::from_le_bytes([a, b, c, d]),
                pending: pending == 1,
            }),
            _ => Err("bad closing request"),
        };
    }
    if header == EXITING {
        return match *body {
            [a, b, c, d, again @ (0 | 1)] => Ok(Request::Exiting {
                pid: i32::from_le_bytes([a, b, c, d]),
                again: again == 1,
            }),
            _ => Err("bad exiting request"),
        };
    }
    if header == SHOWN {
        return match *body {
            [a, b, c, d, state] if state & !(TASK_OPEN | RESTRICTED) == 0 => Ok(Request::Shown {
                pid: i32::from_le_bytes([a, b, c, d]),
                open: state & TASK_OPEN != 0,
                restricted: state & RESTRICTED != 0,
            }),
            _ => Err("bad shown request"),
        };
    }
    if header == ISOLATED {
        let bad = "bad isolated process request";
        let (uid, name) = body.split_first_chunk::<4>().ok_or(bad)?;
        let name = std::str::from_utf8(name).map_err(|_| bad)?;
        if name.is_empty() || name.len() > ISOLATED_NAME_MAX || name.contains('\0') {
            return Err(bad);
        }
        return Ok(Request::Isolated(Isolated {
            uid: u32::from_le_bytes(*uid),
            name: name.to_owned(),
        }));
    }
    if header == SIGNAL {
        let [a, b, c, d, e, f, g, h] = *body else {
            return Err("bad signal request");
        };
        let pid = i32::from_le_bytes([a, b, c, d]);
        let sig = i32::from_le_bytes([e, f, g, h]);
        if pid <= 0 || !(1..=64).contains(&sig) {
            return Err("bad signal request");
        }
        return Ok(Request::Signal { pid, sig });
    }
    let index = header as usize;
    if index >= count {
        return Err("no such process");
    }
    if body.is_empty() {
        return Err("empty envelope");
    }
    if body.len() > MAX_ENVELOPE {
        return Err("envelope too large");
    }
    Ok(Request::Deliver {
        index,
        envelope: body,
    })
}

/// A running app process.
struct Child {
    pid: libc::pid_t,
    /// Its slot (and its place in [`TARGETS`]).
    slot: usize,
    pidfd: OwnedFd,
    inbox: OwnedFd,
    /// A close is pending in it: the app is stopped unless it says so again before this.
    closing: Option<Instant>,
    /// It records the AOT cache (see [`recording`]).
    recording: bool,
    /// It said it ends itself (see [`EXITING`]).
    exiting: bool,
    /// It said it ends itself to start again (see [`EXITING`]).
    again: bool,
    /// It started for another app's component, and had no task open since (see [`SHOWN`]).
    unseen: bool,
    /// It has a task open (see [`SHOWN`]).
    window: bool,
}

struct Supervisor<'a> {
    /// The app's process names, then those of the isolated processes at the indexes past them.
    names: Vec<String>,
    /// How many of `names` are the app's processes.
    count: usize,
    isolation: Isolation,
    /// The launch socket, served while no main process runs.
    listener: Option<&'a Primary>,
    /// The supervisor's end of the control socket, and the end app processes share.
    control: OwnedFd,
    shared: OwnedFd,
    children: Vec<Option<Child>>,
    /// Which processes ran or run, by index.
    started: Vec<bool>,
    /// The pid the main process last had, once it ended (see [`EXITING`]).
    ended: libc::pid_t,
    /// The main process ended itself to start again (see [`EXITING`]).
    again: bool,
    /// The exit status of the app process that ended last.
    status: i32,
    /// The first process starts for another app's component (`run --background`).
    background: bool,
    /// The app's background activity is restricted, as its processes last said ([`SHOWN`]).
    restricted: bool,
    /// When a window of the run was last open, or a process last got an activity to start:
    /// the restricted app's end counts from it. `None` while the run never had either.
    windowed: Option<Instant>,
}

/// The first slot none of the running processes' slots `held` is, if any.
fn free_slot(held: impl Iterator<Item = usize> + Clone) -> Option<usize> {
    (0..MAX_PROCESSES).find(|&s| !held.clone().any(|h| h == s))
}

/// When a restricted app's processes end (see the module docs), from whether its background
/// activity is `restricted`, whether a process has a window `open`, and when the run last had
/// a window (`windowed`); `None`: not while that holds.
fn restricted_end(restricted: bool, open: bool, windowed: Option<Instant>) -> Option<Instant> {
    (restricted && !open).then_some(windowed? + RESTRICTED_GRACE)
}

/// Becomes the supervisor of `names` (main process first) and starts process `first` (for
/// another app's component when `background`), or isolated process `isolated` when given. Returns only in app processes, after `enter`
/// (the sandbox's per-process setup, given the isolated process's uid in one); the supervisor
/// exits once no app process is left. Single-threaded callers only.
pub(crate) fn supervise(
    names: &[String],
    (first, background): (usize, bool),
    isolated: Option<Isolated>,
    isolation: Isolation,
    listener: Option<&Primary>,
    enter: impl FnOnce(Option<u32>) -> io::Result<()>,
) -> Role {
    let (control, shared) = seqpacket().unwrap_or_else(|e| {
        eprintln!("E/droiduin: no control socket for the app's processes: {e}");
        std::process::exit(1)
    });
    let mut s = Supervisor {
        names: names.to_vec(),
        count: names.len(),
        isolation,
        listener,
        control,
        shared,
        children: names.iter().map(|_| None).collect(),
        started: vec![false; names.len()],
        ended: 0,
        again: false,
        status: 0,
        background,
        restricted: false,
        windowed: None,
    };
    forward_signals(false);
    // Before the first fork: every app process shares it.
    crate::playback::share();
    let started = match isolated {
        Some(isolated) => s.start_isolated(isolated),
        None => s.start(first, Start::First, None),
    };
    let role = match started {
        Some(role) => role,
        None => loop {
            if let Some(role) = s.step() {
                break role;
            }
        },
    };
    // In the new app process: the supervisor's descriptors go with `s`.
    drop(s);
    if self::isolated().is_some() {
        crate::playback::unshare();
    }
    if let Err(e) = enter(self::isolated().map(|i| i.uid)) {
        eprintln!("E/droiduin: entering the sandbox failed: {e}");
        std::process::exit(1);
    }
    role
}

impl Supervisor<'_> {
    /// When the restricted app's processes end (see the module docs), if they do.
    fn restricted_end(&self) -> Option<Instant> {
        let open = self.children.iter().flatten().any(|c| c.window);
        restricted_end(self.restricted, open, self.windowed)
    }

    /// Waits for and handles what happened; `Some` in a newly forked app process.
    fn step(&mut self) -> Option<Role> {
        let mut fds = vec![pollfd(self.control.as_raw_fd())];
        fds.extend(
            self.children
                .iter()
                .flatten()
                .map(|c| pollfd(c.pidfd.as_raw_fd())),
        );
        let watch = self.listener.filter(|_| self.children[0].is_none());
        if let Some(l) = watch {
            fds.push(pollfd(l.as_fd().as_raw_fd()));
        }
        let deadline = self
            .children
            .iter()
            .flatten()
            .filter_map(|c| c.closing)
            .chain(self.restricted_end())
            .min();
        let timeout = deadline.map_or(-1, |d| {
            d.saturating_duration_since(Instant::now()).as_millis() as i32 + 1
        });
        // SAFETY: poll(2) on a live array of its length; EINTR just loops.
        unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, timeout) };
        self.reap();
        if let Some(role) = self.drain() {
            return Some(role);
        }
        if self.again && self.children[0].is_none() {
            self.again = false;
            if let Some(l) = self.listener
                && let Err(e) = l.set_ending(false)
            {
                eprintln!("W/droiduin: the app shows as stopped while it runs: {e}");
            }
            if let Some(role) = self.start(0, Start::Again, None) {
                return Some(role);
            }
        }
        let now = Instant::now();
        let silent = self.children.iter().enumerate().find_map(|(i, c)| {
            let c = c.as_ref()?;
            c.closing.is_some_and(|d| d <= now).then_some((i, c.pid))
        });
        if let Some((i, pid)) = silent {
            eprintln!(
                "W/droiduin: process {} (pid {pid}) stopped answering after a close",
                self.names[i]
            );
            self.stop(true);
        }
        if let Some(l) = watch
            && fds.last().is_some_and(|f| f.revents != 0)
            && self.children[0].is_none()
            && let Some(role) = self.launch(l)
        {
            return Some(role);
        }
        if self.restricted_end().is_some_and(|d| d <= Instant::now()) {
            eprintln!(
                "I/droiduin: background activity restricted and no window for {} s: ending the app",
                RESTRICTED_GRACE.as_secs()
            );
            let status = self.status;
            self.terminate(false);
            finish(status);
        }
        if self.children.iter().all(Option::is_none) {
            finish(self.status);
        }
        None
    }

    /// Reaps every ended child: app processes, and orphans that are not counted.
    fn reap(&mut self) {
        loop {
            let mut status = 0;
            // SAFETY: waitpid(2) for any child, not blocking.
            let pid = unsafe { libc::waitpid(-1, &mut status, libc::WNOHANG) };
            if pid <= 0 {
                return;
            }
            self.exited(pid, status);
        }
    }

    fn exited(&mut self, pid: libc::pid_t, status: i32) {
        let Some(i) = self
            .children
            .iter()
            .position(|c| c.as_ref().is_some_and(|c| c.pid == pid))
        else {
            return; // an orphan
        };
        let child = self.children[i].take();
        if let Some(c) = &child {
            TARGETS[c.slot].store(0, Ordering::Relaxed);
        }
        let exiting = child.as_ref().is_some_and(|c| c.exiting);
        self.again |= i == 0 && child.as_ref().is_some_and(|c| c.again);
        if i == 0 {
            self.ended = pid;
        }
        let unseen = child.as_ref().is_some_and(|c| c.unseen);
        if child.as_ref().is_some_and(|c| c.window) {
            self.windowed = Some(Instant::now());
        }
        // Killed, its VM wrote no training data, or part of it.
        if child.is_some_and(|c| c.recording)
            && libc::WIFEXITED(status)
            && let Some(mut recorded) = RECORDED.get()
            && let Err(e) = recorded.write_all(b"1")
        {
            eprintln!("W/droiduin: AOT cache: recording not noted: {e}");
        }
        let code = exit_code(status);
        eprintln!(
            "I/droiduin: process {} (pid {pid}) exited with {code}",
            self.names[i]
        );
        self.status = app_status(code, exiting, unseen);
        // The main process marked the app as ending (`launch::stop_serving`); other processes
        // go on, and the supervisor takes launches again.
        if i == 0
            && let Some(l) = self.listener
            && self.children.iter().any(Option::is_some)
            && let Err(e) = l.set_ending(false)
        {
            eprintln!("W/droiduin: the app shows as stopped while it runs: {e}");
        }
    }

    /// Handles every queued request; `Some` in a newly forked app process.
    fn drain(&mut self) -> Option<Role> {
        let mut buf = vec![0u8; 2 + MAX_ENVELOPE];
        loop {
            // SAFETY: recv(2) into a live buffer of its length; MSG_TRUNC returns the
            // message's full length, so an oversized one is seen as such.
            let n = unsafe {
                libc::recv(
                    self.control.as_raw_fd(),
                    buf.as_mut_ptr().cast(),
                    buf.len(),
                    libc::MSG_DONTWAIT | libc::MSG_TRUNC,
                )
            };
            if n < 0 {
                return None; // drained (or interrupted: the next wake retries)
            }
            let n = n as usize;
            if n > buf.len() {
                eprintln!("W/droiduin: request of {n} bytes dropped: envelope too large");
                continue;
            }
            match parse(&buf[..n], self.count) {
                Ok(Request::Signal { pid, sig }) => self.signal(pid, sig),
                Ok(Request::Stop { now }) => self.stop(now),
                Ok(Request::Closing { pid, pending }) => {
                    if let Some(c) = self.children.iter_mut().flatten().find(|c| c.pid == pid) {
                        c.closing = pending.then(|| Instant::now() + CLOSING_SILENCE);
                    }
                }
                Ok(Request::Exiting { pid, again }) => {
                    if let Some(c) = self.children.iter_mut().flatten().find(|c| c.pid == pid) {
                        c.exiting = true;
                        c.again = again;
                    } else if again && self.ended == pid && self.children[0].is_none() {
                        // Reaped before its notice was read.
                        self.again = true;
                        self.status = 0;
                    }
                }
                Ok(Request::Shown {
                    pid,
                    open,
                    restricted,
                }) => {
                    self.restricted = restricted;
                    if let Some(c) = self.children.iter_mut().flatten().find(|c| c.pid == pid) {
                        c.unseen &= !open;
                        if c.window || open {
                            self.windowed = Some(Instant::now());
                        }
                        c.window = open;
                    }
                }
                Ok(Request::Deliver { index, envelope }) => {
                    if let Some(role) = self.deliver(index, envelope) {
                        return Some(role);
                    }
                }
                Ok(Request::Isolated(isolated)) => {
                    if let Some(role) = self.start_isolated(isolated) {
                        return Some(role);
                    }
                }
                Err(why) => eprintln!("W/droiduin: request dropped: {why}"),
            }
        }
    }

    /// Gives process `index` `envelope`, starting it if it does not run; `Some` in the newly
    /// forked process.
    fn deliver(&mut self, index: usize, envelope: &[u8]) -> Option<Role> {
        if token_and_kind(envelope).1 == ACTIVITY_KIND {
            self.windowed = Some(Instant::now());
        }
        match &self.children[index] {
            // Not waiting on a stuck process: the supervisor serves them all.
            Some(c) => {
                match send_on(&c.inbox, envelope, libc::MSG_DONTWAIT) {
                    Ok(()) => None,
                    Err(e)
                        if matches!(
                            e.kind(),
                            io::ErrorKind::BrokenPipe | io::ErrorKind::ConnectionReset
                        ) =>
                    {
                        // The child's inbox peer closed (it is exiting or dead), so the
                        // restart request arrived before SIGCHLD. Reap it and start a new one.
                        let pid = c.pid;
                        self.reap();
                        if self.children[index].as_ref().is_some_and(|c| c.pid == pid) {
                            let mut status = 0;
                            // SAFETY: pid is our own child whose inbox peer is already closed.
                            let r = unsafe { libc::waitpid(pid, &mut status, 0) };
                            if r == pid {
                                self.exited(pid, status);
                            }
                        }
                        if self.children[index].is_none() {
                            self.start(index, Start::Envelope, Some(envelope))
                        } else {
                            eprintln!("W/droiduin: envelope for {} lost: {e}", self.names[index]);
                            None
                        }
                    }
                    Err(e) => {
                        eprintln!("W/droiduin: envelope for {} lost: {e}", self.names[index]);
                        None
                    }
                }
            }
            None => self.start(index, Start::Envelope, Some(envelope)),
        }
    }

    /// Takes one message from launch socket `primary` while no main process runs (see the
    /// module docs); `Some` in a newly forked app process.
    fn launch(&mut self, primary: &Primary) -> Option<Role> {
        let request = match primary.accept_within(LAUNCH_READ) {
            Ok(r) => r,
            Err(e) => {
                eprintln!("W/droiduin: launch request dropped: {e}");
                return None;
            }
        };
        if crate::launch::is_stop(&request.message) {
            eprintln!("I/droiduin: stop requested");
            let _ = request.reply("stopping");
            self.stop(false);
        }
        if let Some(isolated) = isolated_launch(&request.message) {
            let _ = request.reply("delivered");
            return self.start_isolated(isolated);
        }
        if let Some(index) = background_process(&request.message, &self.names[..self.count]) {
            let _ = request.reply("delivered");
            return self.deliver(index, ATTACH_ENVELOPE);
        }
        // A launch from the desktop (or another app's activity start) brings a window up.
        if request.message.get(1).is_none_or(|o| o != "--background") {
            self.windowed = Some(Instant::now());
        }
        let role = self.start(0, Start::Launch, None)?;
        // In the new main process, which answers it. (The supervisor's copy of the
        // connection closed as this returned `None` there.)
        if let Ok(mut launch) = LAUNCH.lock() {
            *launch = Some(request);
        }
        Some(role)
    }

    /// Sends `sig` to app process `pid`; a SIGKILL is waited for.
    fn signal(&mut self, pid: libc::pid_t, sig: i32) {
        if !self.children.iter().flatten().any(|c| c.pid == pid) {
            eprintln!("W/droiduin: signal {sig} to {pid} refused: not one of the app's processes");
            return;
        }
        // SAFETY: kill(2) of our own child, not yet reaped.
        unsafe { libc::kill(pid, sig) };
        if sig != libc::SIGKILL {
            return;
        }
        let mut status = 0;
        // SAFETY: waitpid(2) for that child.
        while unsafe { libc::waitpid(pid, &mut status, 0) } < 0 {
            if io::Error::last_os_error().kind() != io::ErrorKind::Interrupted {
                return;
            }
        }
        self.exited(pid, status);
    }

    /// Ends every app process (see [`STOP`]) and exits as a SIGTERM would have.
    fn stop(&mut self, now: bool) -> ! {
        eprintln!(
            "I/droiduin: stopping the app{}",
            if now { " now" } else { "" }
        );
        self.terminate(now);
        finish(128 + libc::SIGTERM)
    }

    /// Ends every app process as a stop does: SIGTERM, then SIGKILL after [`STOP_GRACE`]
    /// (the recording process's [`RECORDING_GRACE`]), or SIGKILL at once when `now`.
    fn terminate(&mut self, now: bool) {
        if !now {
            self.kill_all(libc::SIGTERM);
            let asked = Instant::now();
            self.await_exits(asked + STOP_GRACE, false);
            if self.children.iter().flatten().any(|c| c.recording) {
                eprintln!("I/droiduin: waiting for the AOT cache's recording");
                for c in self.children.iter().flatten().filter(|c| !c.recording) {
                    // SAFETY: kill(2) of our own child, not yet reaped.
                    unsafe { libc::kill(c.pid, libc::SIGKILL) };
                }
                self.await_exits(asked + RECORDING_GRACE, true);
            }
        }
        self.kill_all(libc::SIGKILL);
        for c in std::mem::take(&mut self.children).into_iter().flatten() {
            let mut status = 0;
            // SAFETY: waitpid(2) for our child, just killed.
            while unsafe { libc::waitpid(c.pid, &mut status, 0) } < 0
                && io::Error::last_os_error().kind() == io::ErrorKind::Interrupted
            {}
        }
    }

    /// Waits until `deadline` for the app processes to end, or with `recording` for the one
    /// that records the AOT cache.
    fn await_exits(&mut self, deadline: Instant, recording: bool) {
        loop {
            let mut fds: Vec<libc::pollfd> = self
                .children
                .iter()
                .flatten()
                .filter(|c| c.recording || !recording)
                .map(|c| pollfd(c.pidfd.as_raw_fd()))
                .collect();
            let left = deadline.saturating_duration_since(Instant::now());
            if fds.is_empty() || left.is_zero() {
                return;
            }
            // SAFETY: poll(2) on a live array of its length.
            unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, left.as_millis() as i32) };
            self.reap();
        }
    }

    fn kill_all(&self, sig: i32) {
        for c in self.children.iter().flatten() {
            // SAFETY: kill(2) of our own child, not yet reaped.
            unsafe { libc::kill(c.pid, sig) };
        }
    }

    /// Starts isolated process `isolated` at an index past the app's processes that none
    /// runs at (see the module docs); `Some` in the new process.
    fn start_isolated(&mut self, isolated: Isolated) -> Option<Role> {
        let index = (self.count..).find(|&i| self.children.get(i).is_none_or(Option::is_none))?;
        if index >= self.names.len() {
            self.names.resize(index + 1, String::new());
            self.children.resize_with(index + 1, || None);
            self.started.resize(index + 1, false);
        }
        self.names[index].clone_from(&isolated.name);
        let role = self.start(index, Start::Isolated, None);
        if role.is_some() {
            let _ = ISOLATED_SELF.set(isolated);
        }
        role
    }

    /// Forks app process `index` with `envelope` in its inbox, in a free slot; `Some` in the
    /// new process.
    fn start(&mut self, index: usize, start: Start, envelope: Option<&[u8]>) -> Option<Role> {
        let name = &self.names[index];
        let Some(slot) = free_slot(self.children.iter().flatten().map(|c| c.slot)) else {
            eprintln!(
                "W/droiduin: process {name} not started: the app runs {MAX_PROCESSES} processes already"
            );
            return None;
        };
        let made = seqpacket().and_then(|(ours, theirs)| {
            if let Some(e) = envelope {
                send_on(&ours, e, 0)?;
            }
            Ok((ours, theirs, self.shared.try_clone()?))
        });
        let (ours, theirs, control) = match made {
            Ok(fds) => fds,
            Err(e) => {
                eprintln!("W/droiduin: process {name} not started: {e}");
                return None;
            }
        };
        let isolated = start == Start::Isolated;
        let pid = match (isolated, self.isolation) {
            // SAFETY: clone(2) with fork's semantics (no new stack: the child runs on a copy
            // of this one) in a single-threaded process, into new namespaces.
            (true, Isolation::Namespaces) => unsafe {
                libc::syscall(
                    libc::SYS_clone,
                    libc::CLONE_NEWPID | libc::CLONE_NEWNET | libc::CLONE_NEWIPC | libc::SIGCHLD,
                    0,
                    0,
                    0,
                    0,
                ) as libc::pid_t
            },
            // SAFETY: fork(2) in a single-threaded process.
            _ => unsafe { libc::fork() },
        };
        if pid == 0 {
            drop(ours);
            child_setup();
            if isolated && let Some(l) = self.listener {
                // Launches are the app's: an isolated process neither takes nor sees them.
                close_in_place(l.as_fd().as_raw_fd());
            }
            // An isolated process has no channel to the others (see the module docs).
            if !isolated {
                let _ = CHANNEL.set(Channel {
                    control,
                    inbox: theirs,
                });
            }
            return Some(Role {
                index,
                start,
                fresh: !self.started[index],
            });
        }
        if pid < 0 {
            eprintln!(
                "W/droiduin: process {name} not started: {}",
                io::Error::last_os_error()
            );
            return None;
        }
        // SAFETY: pidfd_open(2) of our child; it stays a zombie until reaped.
        let pidfd = unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0) } as RawFd;
        if pidfd < 0 {
            eprintln!("E/droiduin: no pidfd: {}", io::Error::last_os_error());
            std::process::exit(1);
        }
        TARGETS[slot].store(pid, Ordering::Relaxed);
        // As `run` decides it for the process itself: the run's first main process.
        let recording = index == 0 && !self.started[0] && RECORDED.get().is_some();
        // Started for another app's component: the broker's start, or its attach request.
        let unseen = match start {
            Start::First => self.background,
            Start::Launch => false,
            Start::Envelope => envelope == Some(ATTACH_ENVELOPE),
            Start::Isolated => true,
            Start::Again => false,
        };
        if start == Start::Again {
            self.windowed = Some(Instant::now());
        }
        self.started[index] = true;
        self.children[index] = Some(Child {
            pid,
            slot,
            // SAFETY: pidfd_open returned a new descriptor we own.
            pidfd: unsafe { OwnedFd::from_raw_fd(pidfd) },
            inbox: ours,
            closing: None,
            recording,
            exiting: false,
            again: false,
            unseen,
            window: false,
        });
        eprintln!("I/droiduin: process {name} started (pid {pid})");
        None
    }
}

/// Points descriptor `fd`, which something of the process still owns, at `/dev/null`: what
/// it led to is out of reach, and its owner closes a valid descriptor. It stays
/// close-on-exec if it was, so programs the process starts inherit no more than before.
pub(crate) fn close_in_place(fd: RawFd) {
    // SAFETY: fcntl(2) F_GETFD on a descriptor number; an invalid one just fails.
    let flags = unsafe { libc::fcntl(fd, libc::F_GETFD) };
    if flags < 0 {
        return;
    }
    let cloexec = match flags & libc::FD_CLOEXEC {
        0 => 0,
        _ => libc::O_CLOEXEC,
    };
    if let Ok(null) = fs::File::open("/dev/null") {
        // SAFETY: dup3(2) onto a descriptor this process has open, from another one.
        unsafe { libc::dup3(null.as_raw_fd(), fd, cloexec) };
    }
}

/// A new app process: dies with the supervisor, and takes signals itself again.
fn child_setup() {
    // SAFETY: prctl(2) and signal(2) with integer arguments.
    unsafe {
        libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL);
        for sig in FORWARDED {
            libc::signal(sig, libc::SIG_DFL);
        }
        libc::signal(libc::SIGUSR1, libc::SIG_DFL);
    }
}

fn pollfd(fd: RawFd) -> libc::pollfd {
    libc::pollfd {
        fd,
        events: libc::POLLIN,
        revents: 0,
    }
}

/// A connected `SOCK_SEQPACKET` pair, close-on-exec.
fn seqpacket() -> io::Result<(OwnedFd, OwnedFd)> {
    let mut fds = [0; 2];
    // SAFETY: socketpair(2) into a two-element array.
    let r = unsafe {
        libc::socketpair(
            libc::AF_UNIX,
            libc::SOCK_SEQPACKET | libc::SOCK_CLOEXEC,
            0,
            fds.as_mut_ptr(),
        )
    };
    if r != 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: socketpair returned two new descriptors we own.
    Ok(unsafe { (OwnedFd::from_raw_fd(fds[0]), OwnedFd::from_raw_fd(fds[1])) })
}

/// What an app process's exit status `code` counts as for the app's: 0 when it ended itself
/// (`exiting`) or, `unseen`, it crashed with nothing of it shown (see [`SHOWN`]); a
/// termination signal, which also runs the VM's exit (and with it the notice) where no
/// handler of ours takes it (`NativeLoader`), stays the signal's status.
fn app_status(code: i32, exiting: bool, unseen: bool) -> i32 {
    let stopped = matches!(code - 128, libc::SIGHUP | libc::SIGINT | libc::SIGTERM);
    if (exiting || unseen) && !stopped {
        0
    } else {
        code
    }
}

/// A wait status as a shell shows it: the exit code, or 128 + the signal.
pub(crate) fn exit_code(status: i32) -> i32 {
    if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else {
        128 + libc::WTERMSIG(status)
    }
}

/// Where [`finish`] records the app's exit, the log that says why it crashed, and where the
/// JVM's fatal error report is written and kept.
pub(crate) struct ExitRecord {
    /// `prefix::last_exit`.
    pub path: PathBuf,
    /// The run's own log file, when it opened one (else the file is an earlier run's, and
    /// the record says so).
    pub log: Option<PathBuf>,
    /// `Prefix::jvm_error_file`, after whose name each process writes its error report
    /// (`crash::reports`); the newest becomes the app's crash report (`Prefix::crash_report`).
    pub jvm_error: PathBuf,
    pub crash_report: PathBuf,
}

static EXIT_RECORD: OnceLock<ExitRecord> = OnceLock::new();

/// Makes [`finish`] record the app's exit as `record` says.
pub(crate) fn record_exit(record: ExitRecord) {
    let _ = EXIT_RECORD.set(record);
}

/// Ends the process that outlived the app's processes with `status`, the last one's, after
/// recording it (see [`record_exit`]). A sandbox's PID 1 leaves that to the `run` process
/// waiting for it outside, which sees the host's paths.
pub(crate) fn finish(status: i32) -> ! {
    if let Some(r) = EXIT_RECORD.get()
        && std::process::id() != 1
    {
        // The last native crash's report, from where the sandbox let the JVM write it to the
        // logs; earlier crashes of the run left their summaries in the log.
        let mut reports: Vec<(std::time::SystemTime, PathBuf)> =
            crate::crash::reports(&r.jvm_error)
                .into_iter()
                .map(|p| (fs::metadata(&p).and_then(|m| m.modified()), p))
                .filter_map(|(t, p)| Some((t.ok()?, p)))
                .collect();
        reports.sort();
        if let Some((_, last)) = reports.pop() {
            for (_, earlier) in reports {
                let _ = fs::remove_file(earlier);
            }
            match prefix::logs::keep_crash_report(&last, &r.crash_report) {
                Ok(()) => eprintln!("I/droiduin: crash report: {}", r.crash_report.display()),
                Err(e) => eprintln!("W/droiduin: crash report left at {}: {e}", last.display()),
            }
        }
        // The log is complete before its crash reason is read.
        crate::app_log::finish(status);
        let mut record = prefix::last_exit::LastExit {
            status,
            reason: None,
            logged: r.log.is_some(),
        };
        if record.crashed()
            && let Some(log) = &r.log
            && let Ok(file) = fs::File::open(log)
        {
            record.reason = prefix::last_exit::reason(io::BufReader::new(file));
        }
        if let Err(e) = record.write(&r.path) {
            eprintln!("W/droiduin: exit not recorded at {}: {e}", r.path.display());
        }
    }
    std::process::exit(status)
}

/// Where signals go, by slot: the app processes (from the supervisor) or the supervisor (from
/// a sandboxed app's `run`, slot 0).
static TARGETS: [AtomicI32; MAX_PROCESSES] = [const { AtomicI32::new(0) }; MAX_PROCESSES];

const FORWARDED: [libc::c_int; 4] = [libc::SIGTERM, libc::SIGINT, libc::SIGHUP, libc::SIGQUIT];

/// Makes `pid` the target of forwarded signals (a sandboxed app's `run`: PID 1).
pub(crate) fn set_signal_target(pid: libc::pid_t) {
    TARGETS[0].store(pid, Ordering::Relaxed);
}

extern "C" fn forward(sig: libc::c_int) {
    // SIGUSR1: the host process took a permission back; end the namespace.
    let sig = if sig == libc::SIGUSR1 {
        libc::SIGKILL
    } else {
        sig
    };
    for target in &TARGETS {
        let pid = target.load(Ordering::Relaxed);
        if pid > 0 {
            // SAFETY: kill(2) is async-signal-safe.
            unsafe { libc::kill(pid, sig) };
        }
    }
}

/// Forwards termination signals to the targets (and with `revoke`, SIGUSR1 as SIGKILL).
pub(crate) fn forward_signals(revoke: bool) {
    let mut signals = FORWARDED.to_vec();
    if revoke {
        signals.push(libc::SIGUSR1);
    }
    for sig in signals {
        // SAFETY: sigaction(2) with a zeroed struct naming an async-signal-safe handler.
        unsafe {
            let mut action: libc::sigaction = std::mem::zeroed();
            action.sa_sigaction = forward as *const () as usize;
            action.sa_flags = libc::SA_RESTART;
            libc::sigaction(sig, &action, std::ptr::null_mut());
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(header: u16, body: &[u8]) -> Vec<u8> {
        let mut msg = header.to_le_bytes().to_vec();
        msg.extend_from_slice(body);
        msg
    }

    #[test]
    fn closing_in_place_keeps_close_on_exec() {
        // std opens close-on-exec; a dup2 copy is inheritable.
        let kept = fs::File::open("/proc/self/stat").unwrap();
        let inherited = fs::File::open("/proc/self/stat").unwrap();
        // SAFETY: dup2(2) of a descriptor this test owns onto another it owns.
        unsafe { libc::dup2(kept.as_raw_fd(), inherited.as_raw_fd()) };
        for (file, cloexec) in [(&kept, true), (&inherited, false)] {
            let fd = file.as_raw_fd();
            close_in_place(fd);
            let link = fs::read_link(format!("/proc/self/fd/{fd}")).unwrap();
            assert_eq!(link, std::path::Path::new("/dev/null"));
            // SAFETY: fcntl(2) F_GETFD of a descriptor this test owns.
            let flags = unsafe { libc::fcntl(fd, libc::F_GETFD) };
            assert_eq!(flags & libc::FD_CLOEXEC != 0, cloexec);
        }
    }

    #[test]
    fn takes_free_slots() {
        assert_eq!(free_slot([].into_iter()), Some(0));
        // A slot freed by a process's exit is taken again, by whichever process starts next.
        assert_eq!(free_slot([0, 2, 1, 4].into_iter()), Some(3));
        let all = 0..MAX_PROCESSES;
        assert_eq!(free_slot(all.clone()), None);
        assert_eq!(free_slot(all.filter(|&s| s != 9)), Some(9));
    }

    #[test]
    fn checks_process_index_and_size() {
        let msg = request(1, b"env");
        assert_eq!(
            parse(&msg, 2),
            Ok(Request::Deliver {
                index: 1,
                envelope: b"env"
            })
        );
        assert_eq!(parse(&request(2, b"env"), 2), Err("no such process"));
        assert_eq!(parse(&request(0x7ffe, b"env"), 2), Err("no such process"));
        assert_eq!(parse(&request(0, b""), 2), Err("empty envelope"));
        assert_eq!(parse(&[0], 2), Err("short request"));
        let big = vec![1u8; MAX_ENVELOPE + 1];
        assert_eq!(parse(&request(0, &big), 2), Err("envelope too large"));
        assert!(parse(&request(0, &big[1..]), 2).is_ok());
    }

    #[test]
    fn checks_signal_requests() {
        let body = [7i32.to_le_bytes(), 9i32.to_le_bytes()].concat();
        assert_eq!(
            parse(&request(SIGNAL, &body), 1),
            Ok(Request::Signal { pid: 7, sig: 9 })
        );
        assert_eq!(
            parse(&request(SIGNAL, &body[..7]), 1),
            Err("bad signal request")
        );
        let body = [7i32.to_le_bytes(), 0i32.to_le_bytes()].concat();
        assert_eq!(parse(&request(SIGNAL, &body), 1), Err("bad signal request"));
        let body = [(-1i32).to_le_bytes(), 9i32.to_le_bytes()].concat();
        assert_eq!(parse(&request(SIGNAL, &body), 1), Err("bad signal request"));
    }

    #[test]
    fn finds_the_process_of_a_background_launch() {
        let names = ["app".to_owned(), "app:a".to_owned(), "app:b".to_owned()];
        let message = |opts: &[&str]| -> Vec<String> {
            std::iter::once("token")
                .chain(opts.iter().copied())
                .map(str::to_owned)
                .collect()
        };
        let index = |opts: &[&str]| background_process(&message(opts), &names);
        assert_eq!(index(&["--background", "--process", "app:b"]), Some(2));
        // The main process, a name the app does not have and other launches: a main process
        // takes them.
        assert_eq!(index(&["--background", "--process", "app"]), None);
        assert_eq!(index(&["--background", "--process", "app:c"]), None);
        assert_eq!(index(&["--background"]), None);
        assert_eq!(index(&["--action", "--process", "app:b"]), None);
        assert_eq!(index(&[]), None);
        assert_eq!(background_process(&[], &names), None);
        assert_eq!(token_and_kind(ATTACH_ENVELOPE), (String::new(), 2));
    }

    #[test]
    fn checks_isolated_requests() {
        let body = [&99_001u32.to_le_bytes()[..], b"app:svc"].concat();
        let isolated = Isolated {
            uid: 99_001,
            name: "app:svc".into(),
        };
        assert_eq!(
            parse(&request(ISOLATED, &body), 1),
            Ok(Request::Isolated(isolated.clone()))
        );
        let bad = Err("bad isolated process request");
        assert_eq!(parse(&request(ISOLATED, &body[..4]), 1), bad);
        assert_eq!(parse(&request(ISOLATED, &body[..3]), 1), bad);
        assert_eq!(
            parse(&request(ISOLATED, &[&body[..], b"\0"].concat()), 1),
            bad
        );
        let message = |opts: &[&str]| -> Vec<String> {
            std::iter::once("token")
                .chain(opts.iter().copied())
                .map(str::to_owned)
                .collect()
        };
        let launch = message(&["--background", "--isolated", "99001", "app:svc"]);
        assert_eq!(isolated_launch(&launch), Some(isolated));
        assert_eq!(
            isolated_launch(&message(&["--background", "--isolated", "x", "app"])),
            None
        );
        assert_eq!(
            isolated_launch(&message(&["--background", "--process", "1", "app"])),
            None
        );
        assert_eq!(background_process(&launch, &["app".to_owned()]), None);
    }

    #[test]
    fn checks_stop_requests() {
        assert_eq!(
            parse(&request(STOP, &[0]), 1),
            Ok(Request::Stop { now: false })
        );
        assert_eq!(
            parse(&request(STOP, &[1]), 1),
            Ok(Request::Stop { now: true })
        );
        assert_eq!(parse(&request(STOP, &[]), 1), Err("bad stop request"));
        assert_eq!(parse(&request(STOP, &[2]), 1), Err("bad stop request"));
    }

    #[test]
    fn checks_closing_requests() {
        let body = [&7i32.to_le_bytes()[..], &[1]].concat();
        assert_eq!(
            parse(&request(CLOSING, &body), 1),
            Ok(Request::Closing {
                pid: 7,
                pending: true
            })
        );
        let body = [&7i32.to_le_bytes()[..], &[0]].concat();
        assert_eq!(
            parse(&request(CLOSING, &body), 1),
            Ok(Request::Closing {
                pid: 7,
                pending: false
            })
        );
        assert_eq!(
            parse(&request(CLOSING, &body[..4]), 1),
            Err("bad closing request")
        );
    }

    #[test]
    fn checks_exiting_requests() {
        let mut body = 7i32.to_le_bytes().to_vec();
        body.push(0);
        assert_eq!(
            parse(&request(EXITING, &body), 1),
            Ok(Request::Exiting {
                pid: 7,
                again: false
            })
        );
        body[4] = 1;
        assert_eq!(
            parse(&request(EXITING, &body), 1),
            Ok(Request::Exiting {
                pid: 7,
                again: true
            })
        );
        assert_eq!(
            parse(&request(EXITING, &7i32.to_le_bytes()), 1),
            Err("bad exiting request")
        );
        assert_eq!(
            parse(&request(EXITING, &[7]), 1),
            Err("bad exiting request")
        );
    }

    #[test]
    fn checks_shown_requests() {
        let msg = |state: u8| request(SHOWN, &[&7i32.to_le_bytes()[..], &[state]].concat());
        let both = msg(TASK_OPEN | RESTRICTED);
        assert_eq!(
            parse(&both, 1),
            Ok(Request::Shown {
                pid: 7,
                open: true,
                restricted: true
            })
        );
        let neither = msg(0);
        assert_eq!(
            parse(&neither, 1),
            Ok(Request::Shown {
                pid: 7,
                open: false,
                restricted: false
            })
        );
        assert_eq!(parse(&msg(4), 1), Err("bad shown request"));
        assert_eq!(
            parse(&request(SHOWN, &7i32.to_le_bytes()), 1),
            Err("bad shown request")
        );
        assert_eq!(parse(&request(SHOWN, &[]), 1), Err("bad shown request"));
    }

    #[test]
    fn a_restricted_app_ends_its_grace_after_its_last_window() {
        let t = Instant::now();
        // Restricted, no window since one closed at t: the grace counts from t.
        assert_eq!(
            restricted_end(true, false, Some(t)),
            Some(t + RESTRICTED_GRACE)
        );
        // A window open, no restriction, or a run that never had a window: no end.
        assert_eq!(restricted_end(true, true, Some(t)), None);
        assert_eq!(restricted_end(false, false, Some(t)), None);
        assert_eq!(restricted_end(true, false, None), None);
        // An activity envelope counts as a window (the grace restarts from it).
        let activity = b"tok\0\0\x01\0\0\0";
        assert_eq!(token_and_kind(activity).1, ACTIVITY_KIND);
        assert_ne!(token_and_kind(ATTACH_ENVELOPE).1, ACTIVITY_KIND);
    }

    #[test]
    fn a_crash_nothing_showed_is_not_the_apps() {
        // A crash of a process the user saw, a crash of one nobody saw, a stop of either.
        assert_eq!(app_status(10, false, false), 10);
        assert_eq!(app_status(1, false, true), 0);
        assert_eq!(app_status(128 + libc::SIGSEGV, false, true), 0);
        assert_eq!(
            app_status(128 + libc::SIGTERM, false, true),
            128 + libc::SIGTERM
        );
        assert_eq!(app_status(3, true, false), 0);
    }

    /// An envelope sent before the receiving end is read stays queued, whole.
    #[test]
    fn envelopes_cross_a_seqpacket_pair() {
        let (a, b) = seqpacket().unwrap();
        let big = vec![7u8; MAX_ENVELOPE];
        send_on(&a, b"tok\0rest", 0).unwrap();
        let _ = CHANNEL.set(Channel {
            control: a,
            inbox: b,
        });
        assert_eq!(first_envelope().unwrap(), ("tok".to_owned(), 0));
        assert_eq!(receive().unwrap().unwrap(), b"tok\0rest");
        assert_eq!(
            token_and_kind(b"tok\0a\nb\0\x02\0\0\0"),
            ("tok".to_owned(), 2)
        );
        assert_eq!(token_and_kind(b"\0\0\x01\0\0\0x"), (String::new(), 1));
        send_on(&channel().unwrap().control, &big, 0).unwrap();
        assert_eq!(receive().unwrap().unwrap(), big);
    }
}
