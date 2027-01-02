//! The JavaScript bridge's transport (`addJavascriptInterface`): synchronous calls from
//! renderer processes straight to the app, with the helper's browser process out of the way.
//! The renderer's half of the bridge is the helper's `renderer` module; the app's is
//! `crates/droiduin/src/webview/bridge.rs`.
//!
//! A call blocks the page's script until the app answers, as on Android. A renderer's main
//! thread is the one that would receive CEF process messages, so it cannot wait for a reply
//! that way; and a sandboxed renderer cannot open sockets or files. It can only use
//! descriptors it already holds (`sendmsg`, `recvmsg` and `socketpair(AF_UNIX)` pass the
//! seccomp policy). So the descriptor comes from before the sandbox:
//!
//! 1. The app listens on a `SOCK_SEQPACKET` socket ([`Server::listen`]) in its WebView data
//!    directory and names it to the helper in [`ENV`]. Chromium hands the environment down
//!    to its zygote.
//! 2. The zygote is the helper binary (`--type=zygote`); it connects ([`connect`]) before
//!    Chromium takes over and sandboxes it: the *broker* connection. Renderers are forked
//!    from the zygote and inherit it.
//! 3. Each renderer makes its own socketpair and sends one end over the broker
//!    ([`BridgeRequest::Connect`], [`Client::open`]). Seqpacket keeps the messages of
//!    concurrent renderers apart.
//! 4. A call writes a request on the renderer's socket and blocks in `recvmsg` for the reply
//!    ([`Client::call`]). The app serves every socket on one thread ([`Server::serve`]),
//!    Android's "JavaBridge" thread.
//!
//! Socket paths are reached through `/proc/self/fd/<dir>/<name>`, so the directory's path
//! may be longer than `sun_path` allows.
//!
//! # Isolation between WebViews
//!
//! Threat: a compromised renderer (any page may exploit Chromium) sends whatever requests it
//! likes, with any view id. It must reach only the objects of views whose pages it hosts, as
//! on Android, where an app's objects are injected per WebView.
//!
//! So a request's view id is not trusted. The app gives each view a random 128-bit key
//! ([`Keys::issue`]) and the helper's browser process hands it to Chromium as the browser's
//! `extra_info`, which CEF delivers to `on_browser_created` only in the renderers that host a
//! frame of that browser: the browser process looks the browser up by the frame's global id,
//! whose process part comes from the IPC channel, not from the renderer. A connection gains a
//! view by presenting its key in [`BridgeRequest::Context`]; [`BridgeRequest::Call`]s for views
//! the connection has not gained, or whose key was revoked (the view closed), are refused.
//! Connections are the unforgeable identity: each renderer makes its own socketpair, and a new
//! connection over the broker starts with no views.
//!
//! What remains, by design: a renderer that hosts frames of several views (Chromium reuses a
//! process for same-site pages, and a cross-site iframe's process gets its browser's key)
//! holds all their keys. Such a renderer can already run script in all those pages, so the
//! keys add no reach; Android's WebView even runs every WebView of an app in one renderer.
//! The renderer's process sandbox (`sandbox` in the helper) is what stops it from going
//! further.

use std::{
    collections::HashMap,
    ffi::OsStr,
    io,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{
            ffi::OsStrExt,
            net::{UnixDatagram, UnixStream},
        },
    },
    path::Path,
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

use rustix::{
    event::{PollFd, PollFlags, Timespec, poll},
    fs::{Mode, OFlags, open},
    net::{
        AddressFamily, SocketAddrUnix, SocketFlags, SocketType, accept_with, bind,
        connect as connect_socket, listen, socket_with, socketpair,
    },
};

use crate::{
    channel::{self, Receiver},
    protocol::{BridgeReply, BridgeRequest},
};

/// The environment variable naming the app's bridge socket to the helper and its zygote.
pub const ENV: &str = "DROIDUIN_WEBVIEW_BRIDGE";

/// Runs `f` with an address for `path` that works whatever the directory's path length: the
/// directory is opened and named through `/proc/self/fd`.
fn with_address<R>(path: &Path, f: impl FnOnce(&SocketAddrUnix) -> io::Result<R>) -> io::Result<R> {
    let dir = path
        .parent()
        .filter(|d| !d.as_os_str().is_empty())
        .unwrap_or(Path::new("."));
    let name = path.file_name().ok_or(io::ErrorKind::InvalidInput)?;
    let dir = open(
        dir,
        OFlags::PATH | OFlags::DIRECTORY | OFlags::CLOEXEC,
        Mode::empty(),
    )?;
    let mut via = format!("/proc/self/fd/{}/", rustix::fd::AsRawFd::as_raw_fd(&dir)).into_bytes();
    via.extend_from_slice(name.as_bytes());
    let address = SocketAddrUnix::new(OsStr::from_bytes(&via))?;
    f(&address)
}

/// Connects to the app's bridge socket at `path`: the broker connection (the zygote).
pub fn connect(path: &Path) -> io::Result<OwnedFd> {
    let socket = socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?;
    with_address(path, |address| Ok(connect_socket(&socket, address)?))?;
    Ok(socket)
}

/// Generates a random 128-bit bridge key.
pub fn random_key() -> io::Result<u128> {
    let mut bytes = [0; 16];
    let mut filled = 0;
    while filled < bytes.len() {
        filled +=
            rustix::rand::getrandom(&mut bytes[filled..], rustix::rand::GetRandomFlags::empty())?;
    }
    Ok(u128::from_le_bytes(bytes))
}

/// How long a pending popup's `PopupContext` waits for `onCreateWindow` to claim or decline it.
const POPUP_WAIT: Duration = Duration::from_secs(2);
/// Grace period for an early `PopupContext` that arrives over the bridge socket before
/// `Event::CreateWindow` finishes registering the popup on the app side.
const UNREGISTERED_POPUP_WAIT: Duration = Duration::from_millis(250);

#[derive(Default)]
struct KeyTable {
    views: HashMap<u32, u128>,
    popups: HashMap<u32, u32>,
    pending_popups: HashMap<u32, u128>,
    wake: Option<UnixDatagram>,
}

/// The views' bridge keys, shared by the app's threads: issued when a view is created,
/// revoked when it closes (see the module's isolation notes).
#[derive(Clone, Default)]
pub struct Keys(Arc<Mutex<KeyTable>>);

impl Keys {
    /// A new random key for `view`, replacing any earlier one.
    pub fn issue(&self, view: u32) -> io::Result<u128> {
        let key = random_key()?;
        self.lock().views.insert(view, key);
        Ok(key)
    }

    /// Registers a pending native popup awaiting `onCreateWindow` so an early `PopupContext`
    /// (e.g. `window.open('')`'s initial `about:blank` context) can wait for claim or decline.
    pub fn register_popup(&self, popup: u32, key: u128) {
        let mut t = self.lock();
        t.pending_popups.insert(popup, key);
        if let Some(wake) = &t.wake {
            let _ = wake.send(&[1]);
        }
    }

    /// Binds claimed `popup` to `view` with the `key` handed to the popup's renderer.
    pub fn bind_popup(&self, popup: u32, view: u32, key: u128) {
        let mut t = self.lock();
        t.pending_popups.remove(&popup);
        t.views.insert(view, key);
        t.popups.insert(popup, view);
        if let Some(wake) = &t.wake {
            let _ = wake.send(&[1]);
        }
    }

    /// Marks pending `popup` as declined so any parked `PopupContext` is refused immediately.
    pub fn decline_popup(&self, popup: u32) {
        let mut t = self.lock();
        if t.pending_popups.remove(&popup).is_some()
            && let Some(wake) = &t.wake
        {
            let _ = wake.send(&[1]);
        }
    }

    pub fn revoke(&self, view: u32) {
        let mut t = self.lock();
        t.views.remove(&view);
        t.popups.retain(|_, v| *v != view);
    }

    /// Whether `key` is `view`'s current key.
    fn admits(&self, view: u32, key: u128) -> bool {
        // XOR rather than `==`: no early exit for a renderer to time.
        self.lock().views.get(&view).is_some_and(|k| k ^ key == 0)
    }

    /// Resolves `popup` to its claimed view when `key` matches.
    fn admits_popup(&self, popup: u32, key: u128) -> Option<u32> {
        let t = self.lock();
        let &view = t.popups.get(&popup)?;
        t.views
            .get(&view)
            .is_some_and(|k| k ^ key == 0)
            .then_some(view)
    }

    /// Whether `popup` is awaiting `onCreateWindow` with `key`.
    fn is_pending_popup(&self, popup: u32, key: u128) -> bool {
        self.lock()
            .pending_popups
            .get(&popup)
            .is_some_and(|k| k ^ key == 0)
    }

    /// Whether `popup` is registered as pending with a different key.
    fn has_other_popup_key(&self, popup: u32, key: u128) -> bool {
        self.lock()
            .pending_popups
            .get(&popup)
            .is_some_and(|k| k ^ key != 0)
    }

    fn set_wake(&self, wake: UnixDatagram) {
        self.lock().wake = Some(wake);
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, KeyTable> {
        self.0.lock().unwrap_or_else(|e| e.into_inner())
    }
}

/// A renderer's end of the bridge.
pub struct Client {
    rx: Receiver,
    out: Vec<u8>,
}

impl Client {
    /// Opens this renderer's own connection to the app over the inherited `broker`.
    pub fn open(broker: BorrowedFd<'_>) -> io::Result<Client> {
        let (ours, theirs) = socketpair(
            AddressFamily::UNIX,
            SocketType::STREAM,
            SocketFlags::CLOEXEC,
            None,
        )?;
        let mut out = Vec::with_capacity(256);
        BridgeRequest::Connect {}.encode(&mut out);
        channel::send(broker, &out, Some(theirs.as_fd()))?;
        Ok(Client {
            rx: Receiver::new(UnixStream::from(ours)),
            out,
        })
    }

    /// Sends `request` and waits for the app's reply.
    pub fn call(&mut self, request: &BridgeRequest) -> io::Result<BridgeReply> {
        self.out.clear();
        request.encode(&mut self.out);
        channel::send(self.rx.socket(), &self.out, None)?;
        self.rx
            .recv(BridgeReply::decode)?
            .ok_or_else(|| io::Error::new(io::ErrorKind::BrokenPipe, "the app closed the bridge"))
    }
}

/// One connection to the app: a broker's or a renderer's.
struct Connection {
    rx: Receiver,
    /// The views (and the keys) this connection presented.
    views: Vec<(u32, u128)>,
    /// A `PopupContext` parked while waiting for `onCreateWindow` to claim or decline it.
    /// Fields: `(popup, key, origin, deadline, registered)`.
    pending_popup: Option<(u32, u128, String, Instant, bool)>,
}

impl Connection {
    fn new(fd: OwnedFd) -> Connection {
        Connection {
            rx: Receiver::new(UnixStream::from(fd)),
            views: Vec::new(),
            pending_popup: None,
        }
    }
}

/// The app's end: the listening socket and every connection made to it.
pub struct Server {
    listener: OwnedFd,
    wake: UnixDatagram,
    keys: Keys,
    /// Broker connections and renderers' sockets alike.
    connections: Vec<Connection>,
    out: Vec<u8>,
}

impl Server {
    /// Listens at `path` (replacing a stale socket there); requests are checked against
    /// `keys`.
    pub fn listen(path: &Path, keys: Keys) -> io::Result<Server> {
        match std::fs::remove_file(path) {
            Err(e) if e.kind() != io::ErrorKind::NotFound => return Err(e),
            _ => {}
        }
        let listener = socket_with(
            AddressFamily::UNIX,
            SocketType::SEQPACKET,
            SocketFlags::CLOEXEC,
            None,
        )?;
        with_address(path, |address| Ok(bind(&listener, address)?))?;
        listen(&listener, 16)?;
        let (wake, wake_tx) = UnixDatagram::pair()?;
        wake.set_nonblocking(true)?;
        wake_tx.set_nonblocking(true)?;
        keys.set_wake(wake_tx);
        Ok(Server {
            listener,
            wake,
            keys,
            connections: Vec::new(),
            out: Vec::with_capacity(256),
        })
    }

    /// Serves requests until the listening socket fails; `handle` answers each request the
    /// connection's views allow (on this thread, one at a time).
    pub fn serve(mut self, mut handle: impl FnMut(BridgeRequest) -> BridgeReply) -> io::Error {
        let mut ready = Vec::new();
        loop {
            ready.clear();
            let timeout = self
                .connections
                .iter()
                .filter_map(|c| {
                    c.pending_popup
                        .as_ref()
                        .map(|(_, _, _, deadline, _)| *deadline)
                })
                .min()
                .and_then(|deadline| {
                    Timespec::try_from(deadline.saturating_duration_since(Instant::now())).ok()
                });
            {
                let mut fds: Vec<PollFd<'_>> = [self.listener.as_fd(), self.wake.as_fd()]
                    .into_iter()
                    .map(|fd| PollFd::from_borrowed_fd(fd, PollFlags::IN))
                    .chain(
                        self.connections
                            .iter()
                            .map(|c| PollFd::from_borrowed_fd(c.rx.socket(), PollFlags::IN)),
                    )
                    .collect();
                match poll(&mut fds, timeout.as_ref()) {
                    Ok(_) => {}
                    Err(rustix::io::Errno::INTR) => continue,
                    Err(e) => return e.into(),
                }
                ready.extend(
                    fds.iter()
                        .enumerate()
                        .filter(|(_, fd)| !fd.revents().is_empty())
                        .map(|(i, fd)| (i, fd.revents())),
                );
            }
            // Connections last to first, so removing one keeps the others' indices.
            for &(i, revents) in ready.iter().rev() {
                if i == 0 {
                    if revents.intersects(PollFlags::ERR | PollFlags::NVAL) {
                        return io::Error::other("the bridge's listening socket failed");
                    }
                    match accept_with(&self.listener, SocketFlags::CLOEXEC) {
                        Ok(fd) => self.connections.push(Connection::new(fd)),
                        Err(e) => eprintln!("webview: bridge accept failed: {e}"),
                    }
                } else if i == 1 {
                    let mut buf = [0u8; 64];
                    while self.wake.recv(&mut buf).is_ok() {}
                } else if !self.serve_one(i - 2, &mut handle) {
                    self.connections.swap_remove(i - 2);
                }
            }
            self.resolve_pending_popups(&mut handle);
        }
    }

    /// Resolves any parked `PopupContext` requests whose popup was claimed, declined, or timed out.
    fn resolve_pending_popups(&mut self, handle: &mut impl FnMut(BridgeRequest) -> BridgeReply) {
        let now = Instant::now();
        for i in (0..self.connections.len()).rev() {
            let Some((popup, key, _, deadline, registered)) =
                self.connections[i].pending_popup.as_ref()
            else {
                continue;
            };
            let (popup, key, deadline, registered) = (*popup, *key, *deadline, *registered);
            let reply = if let Some(view) = self.keys.admits_popup(popup, key) {
                let (_, _, origin, _, _) = self.connections[i].pending_popup.take().unwrap();
                if !self.connections[i].views.contains(&(view, key)) {
                    self.connections[i].views.push((view, key));
                }
                handle(BridgeRequest::Context { view, key, origin })
            } else if self.keys.is_pending_popup(popup, key) {
                if !registered {
                    if let Some(p) = self.connections[i].pending_popup.as_mut() {
                        p.3 = now + POPUP_WAIT;
                        p.4 = true;
                    }
                    continue;
                }
                if now >= deadline {
                    self.connections[i].pending_popup = None;
                    eprintln!(
                        "webview: popup {popup} not claimed in time: its document gets no injected objects"
                    );
                    BridgeReply::Error {
                        message: "Not allowed".into(),
                    }
                } else {
                    continue;
                }
            } else if registered || self.keys.has_other_popup_key(popup, key) || now >= deadline {
                self.connections[i].pending_popup = None;
                // A popup the app declined is no breach; a wrong key is.
                if self.keys.has_other_popup_key(popup, key) {
                    eprintln!("webview: bridge request refused: not this renderer's view");
                }
                BridgeReply::Error {
                    message: "Not allowed".into(),
                }
            } else {
                continue;
            };
            self.out.clear();
            reply.encode(&mut self.out);
            if channel::send(self.connections[i].rx.socket(), &self.out, None).is_err() {
                self.connections.swap_remove(i);
            }
        }
    }

    /// Reads and answers one message of connection `i`; false once it is closed or broken.
    fn serve_one(
        &mut self,
        i: usize,
        handle: &mut impl FnMut(BridgeRequest) -> BridgeReply,
    ) -> bool {
        let connection = &mut self.connections[i];
        let request = match connection.rx.recv(BridgeRequest::decode) {
            Ok(Some(r)) => r,
            Ok(None) => return false,
            Err(e) => {
                eprintln!("webview: bad bridge message: {e}");
                return false;
            }
        };
        let (request, allowed) = match request {
            BridgeRequest::Connect {} => {
                match connection.rx.take_fd() {
                    Some(fd) => self.connections.push(Connection::new(fd)),
                    None => eprintln!("webview: bridge connection without a socket"),
                }
                return true;
            }
            BridgeRequest::Context { view, key, .. } => {
                let ok = self.keys.admits(view, key);
                if ok && !connection.views.contains(&(view, key)) {
                    connection.views.push((view, key));
                }
                (request, ok)
            }
            BridgeRequest::PopupContext { popup, key, origin } => {
                if let Some(view) = self.keys.admits_popup(popup, key) {
                    if !connection.views.contains(&(view, key)) {
                        connection.views.push((view, key));
                    }
                    (BridgeRequest::Context { view, key, origin }, true)
                } else if self.keys.is_pending_popup(popup, key) {
                    connection.pending_popup =
                        Some((popup, key, origin, Instant::now() + POPUP_WAIT, true));
                    return true;
                } else if self.keys.has_other_popup_key(popup, key) {
                    (BridgeRequest::PopupContext { popup, key, origin }, false)
                } else {
                    connection.pending_popup = Some((
                        popup,
                        key,
                        origin,
                        Instant::now() + UNREGISTERED_POPUP_WAIT,
                        false,
                    ));
                    return true;
                }
            }
            BridgeRequest::Call { view, .. } => {
                let ok = connection
                    .views
                    .iter()
                    .any(|&(v, key)| v == view && self.keys.admits(v, key));
                (request, ok)
            }
        };
        let reply = if allowed {
            handle(request)
        } else {
            eprintln!("webview: bridge request refused: not this renderer's view");
            BridgeReply::Error {
                message: "Not allowed".into(),
            }
        };
        self.out.clear();
        reply.encode(&mut self.out);
        channel::send(self.connections[i].rx.socket(), &self.out, None).is_ok()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::protocol::JsValue;

    #[test]
    fn renderers_call_through_a_brokered_socket() {
        // A directory path longer than sun_path allows.
        let dir = std::env::temp_dir()
            .join(format!("droiduin-bridge-test-{}", std::process::id()))
            .join("x".repeat(120));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("bridge");
        let keys = Keys::default();
        let key = keys.issue(1).unwrap();
        let server = Server::listen(&path, keys).unwrap();
        std::thread::spawn(move || {
            server.serve(|request| match request {
                BridgeRequest::Call { args, .. } => BridgeReply::Value {
                    value: JsValue::Number(args.len() as f64),
                },
                _ => BridgeReply::Error {
                    message: "no".into(),
                },
            })
        });
        let broker = connect(&path).unwrap();
        let mut clients: Vec<Client> = (0..3)
            .map(|_| Client::open(broker.as_fd()).unwrap())
            .collect();
        for (n, client) in clients.iter_mut().enumerate() {
            client
                .call(&BridgeRequest::Context {
                    view: 1,
                    key,
                    origin: "null".into(),
                })
                .unwrap();
            let reply = client
                .call(&BridgeRequest::Call {
                    view: 1,
                    object: "o".into(),
                    method: "m".into(),
                    args: vec![JsValue::Null; n],
                })
                .unwrap();
            assert_eq!(
                reply,
                BridgeReply::Value {
                    value: JsValue::Number(n as f64)
                }
            );
        }
        drop(clients);
        let mut late = Client::open(broker.as_fd()).unwrap();
        assert!(matches!(
            late.call(&BridgeRequest::Context {
                view: 1,
                key,
                origin: "null".into(),
            })
            .unwrap(),
            BridgeReply::Error { .. }
        ));
        std::fs::remove_dir_all(dir.parent().unwrap()).unwrap();
    }

    #[test]
    fn popup_bridge_resolves_after_bind() {
        let dir =
            std::env::temp_dir().join(format!("droiduin-bridge-popup-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("bridge");
        let keys = Keys::default();
        let popup_key = random_key().unwrap();
        let server = Server::listen(&path, keys.clone()).unwrap();
        std::thread::spawn(move || {
            server.serve(|request| match request {
                BridgeRequest::Context { view, .. } => BridgeReply::Context {
                    view,
                    dom_storage: false,
                    multiple_windows: false,
                    objects: vec![crate::protocol::JsObject {
                        name: "popupBridge".into(),
                        methods: vec!["ping".into()],
                    }],
                    listeners: vec![],
                },
                BridgeRequest::Call { view, args, .. } => BridgeReply::Value {
                    value: JsValue::Number((view as usize + args.len()) as f64),
                },
                _ => BridgeReply::Error {
                    message: "no".into(),
                },
            })
        });
        let broker = connect(&path).unwrap();
        let mut client = Client::open(broker.as_fd()).unwrap();
        // Before the popup is claimed, PopupContext is refused.
        assert!(matches!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 7,
                    key: popup_key,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Error { .. }
        ));
        // Claiming binds popup 7 to view 2 with popup_key.
        keys.bind_popup(7, 2, popup_key);
        // Wrong key is still refused.
        assert!(matches!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 7,
                    key: popup_key ^ 1,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Error { .. }
        ));
        // Right key resolves to view 2 and admits subsequent calls for view 2.
        assert_eq!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 7,
                    key: popup_key,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Context {
                view: 2,
                dom_storage: false,
                multiple_windows: false,
                objects: vec![crate::protocol::JsObject {
                    name: "popupBridge".into(),
                    methods: vec!["ping".into()],
                }],
                listeners: vec![],
            }
        );
        assert_eq!(
            client
                .call(&BridgeRequest::Call {
                    view: 2,
                    object: "popupBridge".into(),
                    method: "ping".into(),
                    args: vec![JsValue::Null],
                })
                .unwrap(),
            BridgeReply::Value {
                value: JsValue::Number(3.0),
            }
        );
        // A pending popup's early PopupContext waits until bind_popup claims it.
        let early_key = random_key().unwrap();
        keys.register_popup(8, early_key);
        let keys_for_bind = keys.clone();
        std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(30));
            keys_for_bind.bind_popup(8, 3, early_key);
        });
        assert_eq!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 8,
                    key: early_key,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Context {
                view: 3,
                dom_storage: false,
                multiple_windows: false,
                objects: vec![crate::protocol::JsObject {
                    name: "popupBridge".into(),
                    methods: vec!["ping".into()],
                }],
                listeners: vec![],
            }
        );
        // A pending popup that is declined refuses the parked PopupContext.
        let declined_key = random_key().unwrap();
        keys.register_popup(9, declined_key);
        let keys_for_decline = keys.clone();
        std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(30));
            keys_for_decline.decline_popup(9);
        });
        assert!(matches!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 9,
                    key: declined_key,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Error { .. }
        ));
        // Revoking view 2 revokes both the view and its popup mapping.
        keys.revoke(2);
        assert!(matches!(
            client
                .call(&BridgeRequest::PopupContext {
                    popup: 7,
                    key: popup_key,
                    origin: String::new(),
                })
                .unwrap(),
            BridgeReply::Error { .. }
        ));
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
