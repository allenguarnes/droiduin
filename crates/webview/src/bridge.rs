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

use std::{
    ffi::OsStr,
    io,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::{ffi::OsStrExt, net::UnixStream},
    },
    path::Path,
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

/// The app's end: the listening socket and every connection made to it.
pub struct Server {
    listener: OwnedFd,
    /// Broker connections and renderers' sockets alike.
    connections: Vec<Receiver>,
    out: Vec<u8>,
}

impl Server {
    /// Listens at `path` (replacing a stale socket there).
    pub fn listen(path: &Path) -> io::Result<Server> {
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
            connections: Vec::new(),
            out: Vec::with_capacity(256),
        })
    }

    /// Serves requests until the listening socket fails; `handle` answers each call (on this
    /// thread, one at a time).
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
                            .map(|c| PollFd::from_borrowed_fd(c.socket(), PollFlags::IN)),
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
                        Ok(fd) => self.connections.push(Receiver::new(UnixStream::from(fd))),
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
        let request = match connection.recv(BridgeRequest::decode) {
            Ok(Some(r)) => r,
            Ok(None) => return false,
            Err(e) => {
                eprintln!("webview: bad bridge message: {e}");
                return false;
            }
        };
        if let BridgeRequest::Connect {} = request {
            match connection.take_fd() {
                Some(fd) => self.connections.push(Receiver::new(UnixStream::from(fd))),
                None => eprintln!("webview: bridge connection without a socket"),
            }
            return true;
        }
        let reply = handle(request);
        self.out.clear();
        reply.encode(&mut self.out);
        channel::send(self.connections[i].socket(), &self.out, None).is_ok()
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
        let server = Server::listen(&path).unwrap();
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
            late.call(&BridgeRequest::Context { view: 1 }).unwrap(),
            BridgeReply::Error { .. }
        ));
        std::fs::remove_dir_all(dir.parent().unwrap()).unwrap();
    }
}
