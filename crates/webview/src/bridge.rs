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
        unix::{ffi::OsStrExt, net::UnixStream},
    },
    path::Path,
    sync::{Arc, Mutex},
};

use rustix::{
    event::{PollFd, PollFlags, poll},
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

/// The views' bridge keys, shared by the app's threads: issued when a view is created,
/// revoked when it closes (see the module's isolation notes).
#[derive(Clone, Default)]
pub struct Keys(Arc<Mutex<HashMap<u32, u128>>>);

impl Keys {
    /// A new random key for `view`, replacing any earlier one.
    pub fn issue(&self, view: u32) -> io::Result<u128> {
        let mut bytes = [0; 16];
        let mut filled = 0;
        while filled < bytes.len() {
            filled += rustix::rand::getrandom(
                &mut bytes[filled..],
                rustix::rand::GetRandomFlags::empty(),
            )?;
        }
        let key = u128::from_le_bytes(bytes);
        self.lock().insert(view, key);
        Ok(key)
    }

    pub fn revoke(&self, view: u32) {
        self.lock().remove(&view);
    }

    /// Whether `key` is `view`'s current key.
    fn admits(&self, view: u32, key: u128) -> bool {
        // XOR rather than `==`: no early exit for a renderer to time.
        self.lock().get(&view).is_some_and(|k| k ^ key == 0)
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, HashMap<u32, u128>> {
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
}

impl Connection {
    fn new(fd: OwnedFd) -> Connection {
        Connection {
            rx: Receiver::new(UnixStream::from(fd)),
            views: Vec::new(),
        }
    }
}

/// The app's end: the listening socket and every connection made to it.
pub struct Server {
    listener: OwnedFd,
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
        Ok(Server {
            listener,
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
            {
                let mut fds: Vec<PollFd<'_>> = std::iter::once(&self.listener.as_fd())
                    .map(|fd| PollFd::from_borrowed_fd(*fd, PollFlags::IN))
                    .chain(
                        self.connections
                            .iter()
                            .map(|c| PollFd::from_borrowed_fd(c.rx.socket(), PollFlags::IN)),
                    )
                    .collect();
                match poll(&mut fds, None) {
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
                } else if !self.serve_one(i - 1, &mut handle) {
                    self.connections.swap_remove(i - 1);
                }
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
        let allowed = match request {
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
                ok
            }
            BridgeRequest::Call { view, .. } => connection
                .views
                .iter()
                .any(|&(v, key)| v == view && self.keys.admits(v, key)),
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
}
