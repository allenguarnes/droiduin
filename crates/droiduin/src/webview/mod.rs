//! The app's side of `android.webkit.WebView`: one `droiduin-webview` helper process per app
//! process (CEF runs there, never in this JVM), started on first use, and the connection to it
//! (protocol: `webview::protocol`). `natives/webview.rs` is the Java face of this module.
//!
//! The helper binary sits next to this one (`target/<profile>/` or the prefix's `bin/`); the
//! CEF component is the prefix's current one (`prefix::components`). The helper inherits one
//! end of a socketpair, the app's package name (`DROIDUIN_WEBVIEW_PACKAGE`, for the
//! `X-Requested-With` header) and the HTTP proxy the user set (`settings::proxy`, read when
//! the helper starts: a change applies from the app's next start) and loses
//! `WAYLAND_DISPLAY`/`DISPLAY`; it exits when this process
//! closes the socket (exit included) or dies. It is spawned by its reader thread, which lives
//! as long as the helper: the helper's `PR_SET_PDEATHSIG` fires when the *thread* that forked
//! it ends, so spawning it from an app thread (an OkHttp worker reading cookies) killed it
//! when that thread retired. When it exits, `WebViewHost` restarts it on next use.
//!
//! Requests never block their caller (the app's main thread among them): [`send`] queues
//! them for a writer thread, so a helper that stops reading cannot stall the app.
//!
//! A reader thread receives events. Frame buffers ([`frames`]) are mapped here and their
//! frames drawn straight from the mapping, each slot handed back on its own release socket
//! (sent to the helper first, as `Request::Releases`); everything else goes to Java
//! (`android.webkit.WebViewHost.onEvent`) through the `deliver` callback, which posts to the
//! main Looper.
//!
//! Cookie calls are questions the caller waits for, as Android's `CookieManager` blocks on
//! Chromium's cookie task runner: the helper applies them in the order they are sent, so an
//! answered `getCookie` has seen every earlier set and removal. Before the helper reports
//! `Ready` (CEF up and its cookie store loaded, which takes seconds on a busy machine) a
//! question may wait [`COOKIE_STARTUP_TIMEOUT`], then [`COOKIE_TIMEOUT`], and only
//! [`COOKIE_TIMEOUT_UNRESPONSIVE`] while the helper has left one unanswered (hung or stopped).
//! A helper that exits answers its open questions with nothing at once.
//!
//! The JavaScript bridge (`addJavascriptInterface`) has its own socket, which renderers call
//! directly (design in `webview::bridge`): [`start`] listens at `<data dir>/bridge` and names
//! it to the helper (once per process: restarted helpers reuse it); the JavaBridge thread
//! serves it ([`take_bridge`], `natives/webview.rs`).
//! Each view's bridge key ([`bridge_keys`]) is issued at its creation and revoked at its close.
//!
//! Pages capture the app's camera through a file the helper's Chromium reads ([`camera`]),
//! named to it once per start. Their sound plays and records through the app's audio, at a
//! PulseAudio endpoint the helper's Chromium connects to ([`pulse`], listening from the first
//! start on, as the bridge).

mod camera;
pub mod frames;
mod pulse;

pub(crate) use camera::capture;
pub(crate) use pulse::Microphone;

use std::{
    collections::HashMap,
    os::{
        fd::AsRawFd,
        unix::{
            net::{UnixDatagram, UnixStream},
            process::CommandExt as _,
        },
    },
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering},
        mpsc,
    },
    time::Duration,
};

use ::webview::{
    bridge::{self, Keys, Server},
    channel::{self, Receiver},
    protocol::{Event, Request},
};
use rustix::fd::AsFd;

/// How long a cookie call waits for a helper that is not [`READY`] yet: starting CEF and the
/// network service under load.
const COOKIE_STARTUP_TIMEOUT: Duration = Duration::from_secs(30);
/// How long a cookie call waits for a ready helper.
const COOKIE_TIMEOUT: Duration = Duration::from_secs(3);
/// The wait instead while the helper is [`UNRESPONSIVE`].
const COOKIE_TIMEOUT_UNRESPONSIVE: Duration = Duration::from_millis(100);

/// The CEF component's version, `None` if not installed or the helper is missing.
pub fn installed_version() -> Option<String> {
    helper_binary()?;
    prefix::Prefix::from_env().ok()?.cef().current()
}

/// `droiduin-webview` beside this binary.
fn helper_binary() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok()?;
    Some(exe.parent()?.join("droiduin-webview")).filter(|p| p.is_file())
}

struct Connection {
    /// Encoded requests for the writer thread.
    requests: mpsc::Sender<Vec<u8>>,
    /// Which start this is (a finished reader clears only its own connection).
    generation: u64,
}

static CONNECTION: Mutex<Option<Connection>> = Mutex::new(None);
static GENERATION: AtomicU64 = AtomicU64::new(0);
/// A cookie question timed out and no event came since: the helper is hung or stopped.
static UNRESPONSIVE: AtomicBool = AtomicBool::new(false);
/// The generation of the newest helper that sent a successful `Ready`.
static READY: AtomicU64 = AtomicU64::new(0);
/// The bridge's listening socket, until the JavaBridge thread takes it.
static BRIDGE: Mutex<Option<Server>> = Mutex::new(None);
/// The bridge socket's path, once listening (`None` if that failed).
static BRIDGE_PATH: OnceLock<Option<PathBuf>> = OnceLock::new();
static BRIDGE_KEYS: OnceLock<Keys> = OnceLock::new();
/// The audio endpoint, once listening (`None` if that failed).
static PULSE: OnceLock<Option<pulse::Endpoint>> = OnceLock::new();

/// The views' JavaScript bridge keys, which the bridge checks renderers against.
pub fn bridge_keys() -> &'static Keys {
    BRIDGE_KEYS.get_or_init(Keys::default)
}
static COOKIE_IDS: AtomicU32 = AtomicU32::new(1);
/// Open cookie questions by id: the generation asked and where its answer goes.
type Waiters = HashMap<u32, (u64, mpsc::Sender<Event>)>;
static COOKIE_WAITERS: OnceLock<Mutex<Waiters>> = OnceLock::new();

fn cookie_waiters() -> &'static Mutex<Waiters> {
    COOKIE_WAITERS.get_or_init(Default::default)
}

/// Starts the helper for app `package` unless it runs; `deliver` gets every event Java
/// handles (on the reader thread), `microphone` decides what pages' microphone records (on
/// a thread of the audio endpoint, when a page opens it). Its profile goes to `data_dir`.
pub fn start(
    data_dir: &Path,
    package: &str,
    deliver: fn(Event),
    microphone: fn() -> Microphone,
) -> Result<(), String> {
    let mut connection = CONNECTION.lock().unwrap_or_else(|e| e.into_inner());
    if connection.is_some() {
        return Ok(());
    }
    let helper = helper_binary().ok_or("droiduin-webview is not installed next to droiduin")?;
    let cef = prefix::Prefix::from_env()
        .map_err(|e| e.to_string())?
        .cef()
        .current_dir()
        .ok_or("the WebView component (CEF) is not installed")?;
    std::fs::create_dir_all(data_dir).map_err(|e| format!("{}: {e}", data_dir.display()))?;
    // Without the bridge socket pages still work; only addJavascriptInterface does not.
    let bridge_path = BRIDGE_PATH.get_or_init(|| {
        let path = data_dir.join("bridge");
        let server = Server::listen(&path, bridge_keys().clone())
            .inspect_err(|e| eprintln!("webview: no JavaScript bridge: {}: {e}", path.display()))
            .ok()?;
        *BRIDGE.lock().unwrap_or_else(|e| e.into_inner()) = Some(server);
        Some(path)
    });
    let (ours, theirs) = UnixStream::pair().map_err(|e| e.to_string())?;
    let fd = theirs.as_raw_fd();
    let mut command = Command::new(&helper);
    command
        .arg("--fd")
        .arg(fd.to_string())
        .arg("--data-dir")
        .arg(data_dir)
        .env("DROIDUIN_CEF_DIR", &cef)
        .env("DROIDUIN_WEBVIEW_PACKAGE", package)
        .env_remove("WAYLAND_DISPLAY")
        .env_remove("DISPLAY")
        .stdin(Stdio::null());
    if let Some(path) = bridge_path {
        command.env(bridge::ENV, path);
    }
    if let Some(camera) = camera::file(data_dir) {
        command.env(::webview::CAMERA_ENV, camera);
    }
    // Without the endpoint pages play and record nothing; never the desktop's sound server.
    let pulse = PULSE.get_or_init(|| {
        pulse::start(data_dir, microphone)
            .inspect_err(|e| eprintln!("webview: no page audio: {}: {e}", data_dir.display()))
            .ok()
    });
    let pulse_dir = match pulse {
        Some(pulse) => {
            command.envs(pulse.env());
            Some(pulse.dir_fd())
        }
        None => {
            command.env("PULSE_SERVER", "unix:/dev/null");
            None
        }
    };
    let proxy = crate::live_settings::with(|s| {
        let p = &s.permissions.proxy;
        let server = p.http.as_ref()?;
        Some((server.to_string(), p.http_bypass.join(",")))
    });
    if let Some((server, bypass)) = proxy.flatten() {
        command
            .env(::webview::PROXY_ENV, server)
            .env(::webview::PROXY_BYPASS_ENV, bypass);
    }
    // Pages draw WebGL and WebGPU on the GPU unless the app was told to render without it
    // (`DROIDUIN_RENDERER`, else the renderer setting, as the render thread reads them).
    let renderer = std::env::var("DROIDUIN_RENDERER")
        .ok()
        .or_else(|| crate::live_settings::renderer().map(str::to_owned));
    if renderer.as_deref() == Some("raster") {
        command.env(::webview::GPU_ENV, "0");
    }
    // Pages get the app's fonts, as Android's WebView gets the system's.
    if let Some(fonts) = crate::natives::graphics::text::fonts_dir() {
        command.env("DROIDUIN_FONTS_DIR", fonts);
    }
    // SAFETY: only async-signal-safe fcntls between fork and exec, on descriptors this
    // process keeps open.
    unsafe {
        command.pre_exec(move || {
            for fd in std::iter::once(fd).chain(pulse_dir) {
                rustix::io::fcntl_setfd(
                    rustix::fd::BorrowedFd::borrow_raw(fd),
                    rustix::io::FdFlags::empty(),
                )?;
            }
            Ok(())
        });
    }
    let (releases, helper_releases) = UnixDatagram::pair().map_err(|e| e.to_string())?;
    let releases = Arc::new(frames::Releases::new(releases).map_err(|e| e.to_string())?);
    let reader = ours.try_clone().map_err(|e| e.to_string())?;
    let generation = GENERATION.fetch_add(1, Ordering::Relaxed) + 1;
    // The reader thread forks the helper (see the module comment) and reports how that went.
    let (spawned, spawn_result) = mpsc::sync_channel(1);
    std::thread::Builder::new()
        .name("webview-events".into())
        .spawn(move || {
            let child = match command.spawn() {
                Ok(child) => child,
                Err(e) => {
                    _ = spawned.send(Err(format!("{}: {e}", helper.display())));
                    return;
                }
            };
            drop(theirs);
            _ = spawned.send(Ok(child.id()));
            read_loop(Receiver::new(reader), child, releases, generation, deliver);
        })
        .map_err(|e| e.to_string())?;
    let pid = spawn_result
        .recv()
        .map_err(|_| "the WebView reader thread failed".to_owned())??;
    eprintln!("webview: started droiduin-webview (pid {pid})");
    let mut out = Vec::with_capacity(64);
    Request::Releases {}.encode(&mut out);
    channel::send(&ours, &out, Some(helper_releases.as_fd())).map_err(|e| e.to_string())?;
    drop(helper_releases);
    let (requests, queue) = mpsc::channel();
    std::thread::Builder::new()
        .name("webview-writer".into())
        .spawn(move || write_loop(ours, queue))
        .map_err(|e| e.to_string())?;
    UNRESPONSIVE.store(false, Ordering::Relaxed);
    *connection = Some(Connection {
        requests,
        generation,
    });
    Ok(())
}

/// Writes queued requests to the helper until the connection is dropped or the helper is
/// gone. Blocking here (a helper that stops reading) blocks no app thread.
fn write_loop(socket: UnixStream, queue: mpsc::Receiver<Vec<u8>>) {
    // ponytail: unbounded queue; a helper that never reads again grows it until it exits.
    while let Ok(bytes) = queue.recv() {
        if let Err(e) = channel::send(&socket, &bytes, None) {
            eprintln!("webview: sending to droiduin-webview failed: {e}");
            break;
        }
    }
}

/// The bridge's listening socket, once, for the thread that serves it.
pub fn take_bridge() -> Option<Server> {
    BRIDGE.lock().unwrap_or_else(|e| e.into_inner()).take()
}

/// Queues `request` for the helper without waiting; false if the helper is not running.
pub fn send(request: &Request) -> bool {
    let mut out = Vec::new();
    request.encode(&mut out);
    let guard = CONNECTION.lock().unwrap_or_else(|e| e.into_inner());
    guard.as_ref().is_some_and(|c| c.requests.send(out).is_ok())
}

/// Sends the cookie request `request(id)` and waits for the helper's answer (see the module
/// comment); `None` if the helper is not running, exited or did not answer in time.
fn ask_cookies(request: impl FnOnce(u32) -> Request) -> Option<Event> {
    let id = COOKIE_IDS.fetch_add(1, Ordering::Relaxed);
    let mut out = Vec::new();
    request(id).encode(&mut out);
    let (tx, rx) = mpsc::channel();
    // Registered and sent under the connection's lock: a reader that clears its connection
    // also drops every waiter of that generation, and none can come after.
    let generation = {
        let guard = CONNECTION.lock().unwrap_or_else(|e| e.into_inner());
        let connection = guard.as_ref()?;
        cookie_waiters()
            .lock()
            .unwrap()
            .insert(id, (connection.generation, tx));
        if connection.requests.send(out).is_err() {
            cookie_waiters().lock().unwrap().remove(&id);
            return None;
        }
        connection.generation
    };
    let timeout = if UNRESPONSIVE.load(Ordering::Relaxed) {
        COOKIE_TIMEOUT_UNRESPONSIVE
    } else if READY.load(Ordering::Relaxed) == generation {
        COOKIE_TIMEOUT
    } else {
        COOKIE_STARTUP_TIMEOUT
    };
    let answer = rx.recv_timeout(timeout);
    cookie_waiters().lock().unwrap().remove(&id);
    match answer {
        Ok(event) => Some(event),
        Err(mpsc::RecvTimeoutError::Timeout) => {
            eprintln!("webview: no answer to a cookie request in {timeout:?}");
            UNRESPONSIVE.store(true, Ordering::Relaxed);
            None
        }
        // The helper exited.
        Err(mpsc::RecvTimeoutError::Disconnected) => None,
    }
}

/// Whether the cookie request `request(id)` was answered with success.
fn cookie_done(request: impl FnOnce(u32) -> Request) -> bool {
    matches!(
        ask_cookies(request),
        Some(Event::CookieDone { ok: true, .. })
    )
}

/// A URL's cookies as a `Cookie` header value (empty if none or no answer in time).
pub fn cookies(url: &str) -> String {
    match ask_cookies(|id| Request::GetCookies {
        id,
        url: url.to_owned(),
    }) {
        Some(Event::Cookies { value, .. }) => value,
        _ => String::new(),
    }
}

/// Stores a `Set-Cookie`-style cookie for `url`; true once stored.
pub fn set_cookie(url: &str, value: &str) -> bool {
    cookie_done(|id| Request::SetCookie {
        id,
        url: url.to_owned(),
        value: value.to_owned(),
    })
}

/// Removes every cookie; true if any was removed.
pub fn remove_all_cookies() -> bool {
    cookie_done(|id| Request::RemoveAllCookies { id })
}

/// Writes the cookies to disk; returns once written.
pub fn flush_cookies() {
    cookie_done(|id| Request::FlushCookies { id });
}

/// Whether any cookie is stored.
pub fn has_cookies() -> bool {
    cookie_done(|id| Request::HasCookies { id })
}

fn read_loop(
    mut rx: Receiver,
    mut child: std::process::Child,
    releases: Arc<frames::Releases>,
    generation: u64,
    deliver: fn(Event),
) {
    loop {
        let event = match rx.recv(Event::decode) {
            Ok(Some(e)) => {
                UNRESPONSIVE.store(false, Ordering::Relaxed);
                if matches!(&e, Event::Ready { error } if error.is_empty()) {
                    READY.store(generation, Ordering::Relaxed);
                }
                e
            }
            Ok(None) => break,
            Err(e) => {
                eprintln!("webview: bad message from droiduin-webview: {e}");
                break;
            }
        };
        match event {
            Event::Buffer {
                view,
                generation,
                width,
                height,
                slots,
            } => match rx.take_fd() {
                Some(fd) => {
                    frames::set_buffer(view, fd, generation, (width, height, slots), &releases)
                }
                None => eprintln!("webview: frame buffer without a descriptor"),
            },
            Event::Frame { view, slot, .. } => {
                frames::frame(view, slot);
                deliver(event);
            }
            Event::Cookies { id, .. } | Event::CookieDone { id, .. } => {
                if let Some((_, tx)) = cookie_waiters().lock().unwrap().remove(&id) {
                    _ = tx.send(event);
                }
            }
            event => deliver(event),
        }
    }
    {
        let mut connection = CONNECTION.lock().unwrap_or_else(|e| e.into_inner());
        if connection
            .as_ref()
            .is_some_and(|c| c.generation == generation)
        {
            *connection = None;
        }
        // Its open cookie questions get no answer now.
        cookie_waiters()
            .lock()
            .unwrap()
            .retain(|_, (asked, _)| *asked != generation);
    }
    let status = child.wait();
    eprintln!("webview: droiduin-webview exited: {status:?}");
    deliver(Event::Ready {
        error: "droiduin-webview exited".into(),
    });
}
