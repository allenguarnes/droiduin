//! The app side of a broker connection: where the broker listens, opening a connection for
//! a package (starting the broker when nothing listens), and sending and receiving frames.
//!
//! Only trusted code opens connections ([`open`]): `droiduin run` for an app on the host,
//! the sandbox host for a sandboxed one, which passes the connection into the sandbox. The
//! listening socket is under `$XDG_RUNTIME_DIR`, which the sandbox hides.
//!
//! Starting: with systemd's user instance, `droiduin setup` installs a socket unit, so
//! connecting starts the broker. Without it, the first app binds the socket under an `flock`
//! and starts `droiduin-system` with the listening socket as fd 3 (`--fd 3`), detached
//! (its own session, reparented to init), logging to a file; connecting then queues on the
//! socket while the broker starts.

use std::{
    fs::{self, File},
    io::{self, IoSlice, IoSliceMut},
    mem::MaybeUninit,
    os::{
        fd::{AsFd, AsRawFd as _, BorrowedFd, OwnedFd},
        unix::{
            fs::{DirBuilderExt as _, OpenOptionsExt as _},
            process::CommandExt as _,
        },
    },
    path::{Path, PathBuf},
    process::{Command, Stdio},
    time::Duration,
};

use rustix::{
    fs::{FlockOperation, MemfdFlags, SealFlags},
    net::{
        AddressFamily, RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, ReturnFlags,
        SendAncillaryBuffer, SendAncillaryMessage, SendFlags, SocketAddrUnix, SocketFlags,
        SocketType,
    },
};

use crate::protocol::{self, FLAG_DATA_IN_FD, Frame, HEADER_LEN, Header};

/// The broker's socket for the prefix at `prefix_root` (canonical), `default` when it is the
/// user's own prefix: `<runtime dir>/droiduin/system.sock` (the path the systemd socket unit
/// listens on), else `sys-<hash of the root>.sock`, so test prefixes never share a broker
/// with the user's apps (uids are per prefix). Short: a socket path must fit `sun_path`.
pub fn socket_path(runtime_dir: &Path, prefix_root: &Path, default: bool) -> PathBuf {
    let dir = runtime_dir.join("droiduin");
    if default {
        return dir.join("system.sock");
    }
    // FNV-1a: stable across runs and builds, unlike std's hasher.
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for &b in prefix_root.as_os_str().as_encoded_bytes() {
        hash = (hash ^ u64::from(b)).wrapping_mul(0x0100_0000_01b3);
    }
    dir.join(format!("sys-{:08x}.sock", (hash ^ (hash >> 32)) as u32))
}

/// A connection for `package` (uid `uid`) to the broker at `socket`, starting `broker` (the
/// `droiduin-system` executable, logging to `log`) when nothing listens there. `env` is the
/// opener's display environment ([`display_env`]). Returns the connection, after the broker
/// welcomed it, and the virtual pid it gave the process.
pub fn open(
    socket: &Path,
    broker: &Path,
    log: &Path,
    uid: u32,
    package: &str,
    env: &[(String, String)],
) -> io::Result<(OwnedFd, u32)> {
    let conn = connect(socket, broker, log)?;
    match hello(&conn, uid, package, env) {
        Ok(pid) => Ok((conn, pid)),
        // The broker was exiting idle as we connected: the next one takes this connect.
        Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => {
            let conn = connect(socket, broker, log)?;
            hello(&conn, uid, package, env).map(|pid| (conn, pid))
        }
        Err(e) => Err(e),
    }
}

/// [`open`], but only to a broker that runs (or whose socket is there to start it): `None`
/// when nothing listens at `socket`.
pub fn open_running(
    socket: &Path,
    uid: u32,
    package: &str,
    env: &[(String, String)],
) -> io::Result<Option<(OwnedFd, u32)>> {
    let conn = match try_connect(socket) {
        Err(e) if matches!(e.raw_os_error(), Some(libc::ENOENT | libc::ECONNREFUSED)) => {
            return Ok(None);
        }
        conn => conn?,
    };
    match hello(&conn, uid, package, env) {
        Ok(pid) => Ok(Some((conn, pid))),
        // The broker was exiting idle as we connected: it had nothing.
        Err(e) if e.kind() == io::ErrorKind::UnexpectedEof => Ok(None),
        Err(e) => Err(e),
    }
}

/// This process's [`protocol::DISPLAY_ENV`] variables (set, non-empty, short enough).
pub fn display_env() -> Vec<(String, String)> {
    protocol::DISPLAY_ENV
        .iter()
        .filter_map(|&name| {
            let value = std::env::var(name).ok()?;
            let ok = !value.is_empty() && value.len() <= protocol::ENV_VALUE_MAX;
            ok.then(|| (name.to_owned(), value))
        })
        .collect()
}

/// The socket of the Wayland display that display environment `env` names
/// (`WAYLAND_DISPLAY`, under `XDG_RUNTIME_DIR` unless absolute). No `WAYLAND_DISPLAY` is no
/// display: never libwayland's default `wayland-0`, which in a headless run sharing the
/// user's runtime dir is the desktop's.
pub fn wayland_socket(env: &[(String, String)]) -> Option<PathBuf> {
    let get = |name: &str| {
        let found = env.iter().find(|(k, _)| k == name);
        found.map(|(_, v)| v.as_str()).filter(|v| !v.is_empty())
    };
    let display = Path::new(get("WAYLAND_DISPLAY")?);
    match display.is_absolute() {
        true => Some(display.to_owned()),
        false => Some(Path::new(get("XDG_RUNTIME_DIR")?).join(display)),
    }
}

fn connect(socket: &Path, broker: &Path, log: &Path) -> io::Result<OwnedFd> {
    match try_connect(socket) {
        Err(e) if matches!(e.raw_os_error(), Some(libc::ENOENT | libc::ECONNREFUSED)) => {}
        other => return other,
    }
    let dir = socket
        .parent()
        .ok_or_else(|| io::Error::other("no socket dir"))?;
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(dir)?;
    let lock = File::create(dir.join("system.lock"))?;
    rustix::fs::flock(&lock, FlockOperation::LockExclusive)?;
    // Another app may have started it while we waited for the lock.
    if let Ok(conn) = try_connect(socket) {
        return Ok(conn);
    }
    let _ = fs::remove_file(socket);
    let listener = rustix::net::socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?;
    rustix::net::bind(&listener, &SocketAddrUnix::new(socket)?)?;
    rustix::net::listen(&listener, 128)?;
    spawn(broker, &listener, log)?;
    drop(listener);
    try_connect(socket)
}

fn try_connect(socket: &Path) -> io::Result<OwnedFd> {
    let fd = rustix::net::socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?;
    rustix::net::connect(&fd, &SocketAddrUnix::new(socket)?)?;
    Ok(fd)
}

/// `close_range(2)`'s flag: mark close-on-exec instead of closing.
const CLOSE_RANGE_CLOEXEC: u32 = 1 << 2;

/// Starts `broker` on `listener` (as fd 3), detached: a grandchild in its own session, so it
/// outlives the app that started it and never becomes its zombie, holding none of its other
/// descriptors.
fn spawn(broker: &Path, listener: &OwnedFd, log: &Path) -> io::Result<()> {
    let out = fs::OpenOptions::new()
        .create(true)
        .append(true)
        .mode(0o600)
        .open(log)
        .or_else(|_| File::create("/dev/null"))?;
    let listen = listener.as_raw_fd();
    let mut command = Command::new(broker);
    command
        .args(["--fd", "3"])
        .stdin(Stdio::null())
        .stdout(out.try_clone()?)
        .stderr(out);
    // SAFETY: only async-signal-safe calls (fork, _exit, setsid, dup2, fcntl, close_range)
    // between fork and exec.
    unsafe {
        command.pre_exec(move || {
            match libc::fork() {
                -1 => return Err(io::Error::last_os_error()),
                0 => {}
                // The middle process: its exit tells `spawn` the exec is under way (the
                // grandchild still holds the exec-error pipe until it execs).
                _ => libc::_exit(0),
            }
            libc::setsid();
            // dup2 onto itself keeps FD_CLOEXEC: when the listener already is fd 3, clear
            // the flag instead, or the exec closes it.
            let moved = if listen == 3 {
                libc::fcntl(3, libc::F_SETFD, 0)
            } else {
                libc::dup2(listen, 3)
            };
            if moved < 0 {
                return Err(io::Error::last_os_error());
            }
            // Nothing else the starter had open: the broker outlives it, and an inherited
            // descriptor (a pipe or socket another process waits on to close, such as a
            // compositor's client connection) would keep that open. Marked close-on-exec rather
            // than closed, so std's own exec-error pipe works until the exec. Best effort:
            // Linux 5.11+.
            libc::syscall(libc::SYS_close_range, 4u32, u32::MAX, CLOSE_RANGE_CLOEXEC);
            Ok(())
        });
    }
    let mut middle = command
        .spawn()
        .map_err(|e| io::Error::new(e.kind(), format!("{}: {e}", broker.display())))?;
    middle.wait()?;
    Ok(())
}

/// Sends [`protocol::HELLO`] for `package` with display environment `env` and waits for the
/// welcome: the virtual pid.
pub fn hello(conn: &OwnedFd, uid: u32, package: &str, env: &[(String, String)]) -> io::Result<u32> {
    let mut data = package.as_bytes().to_vec();
    for (name, value) in env {
        data.push(0);
        data.extend_from_slice(name.as_bytes());
        data.push(b'=');
        data.extend_from_slice(value.as_bytes());
    }
    let header = Header {
        kind: protocol::HELLO,
        uid,
        data_len: data.len() as u32,
        ..Header::default()
    };
    let mut head = [0; HEADER_LEN];
    header.encode(&mut head);
    send(conn, &mut head, &data, &[])?;
    set_timeout(conn, Some(Duration::from_secs(10)))?;
    let mut buf = vec![0; HEADER_LEN];
    let mut fds = Vec::new();
    let got = recv(conn, &mut buf, &mut fds);
    set_timeout(conn, None)?;
    let n = got?;
    match Frame::parse(&buf[..n], fds.len()) {
        Ok(f) if f.header.kind == protocol::WELCOME => Ok(f.header.pid),
        _ => Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "the broker did not welcome the connection",
        )),
    }
}

fn set_timeout(conn: &OwnedFd, timeout: Option<Duration>) -> io::Result<()> {
    rustix::net::sockopt::set_socket_timeout(conn, rustix::net::sockopt::Timeout::Recv, timeout)?;
    Ok(())
}

/// Sends a frame: `head` (header and object entries; its `data_len` must be `data`'s), then
/// `data`, with `fds`. Data that would make the message larger than
/// [`protocol::INLINE_MAX`] goes in a sealed memfd ([`FLAG_DATA_IN_FD`], set here in `head`).
pub fn send(conn: impl AsFd, head: &mut [u8], data: &[u8], fds: &[BorrowedFd]) -> io::Result<()> {
    let conn = conn.as_fd();
    let memfd;
    // Filler entries; only the first `nfds` are sent.
    let mut all: [BorrowedFd; protocol::MAX_FDS + 1] = [conn; protocol::MAX_FDS + 1];
    let n = fds.len().min(protocol::MAX_FDS);
    all[..n].copy_from_slice(&fds[..n]);
    let (iov_data, nfds) = if head.len() + data.len() > protocol::INLINE_MAX {
        memfd = data_fd(data)?;
        let flags = u16::from_le_bytes([head[2], head[3]]) | FLAG_DATA_IN_FD;
        head[2..4].copy_from_slice(&flags.to_le_bytes());
        all[n] = memfd.as_fd();
        (&[][..], n + 1)
    } else {
        (data, n)
    };
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(protocol::MAX_FDS + 1))];
    let mut control = SendAncillaryBuffer::new(&mut space);
    if nfds > 0 && !control.push(SendAncillaryMessage::ScmRights(&all[..nfds])) {
        return Err(io::Error::other("too many descriptors"));
    }
    let iov = [IoSlice::new(head), IoSlice::new(iov_data)];
    rustix::net::sendmsg(conn, &iov, &mut control, SendFlags::NOSIGNAL)?;
    Ok(())
}

/// A sealed memfd holding `data`.
pub fn data_fd(data: &[u8]) -> io::Result<OwnedFd> {
    let fd = rustix::fs::memfd_create(
        "droiduin-parcel",
        MemfdFlags::CLOEXEC | MemfdFlags::ALLOW_SEALING,
    )?;
    let mut written = 0;
    while written < data.len() {
        written += rustix::io::write(&fd, &data[written..])?;
    }
    rustix::fs::fcntl_add_seals(
        &fd,
        SealFlags::SHRINK | SealFlags::GROW | SealFlags::WRITE | SealFlags::SEAL,
    )?;
    Ok(fd)
}

/// Receives one message into `buf` (resized to at least [`protocol::MESSAGE_MAX`]) and its
/// descriptors into `fds` (cleared first): the message length. `UnexpectedEof` when the
/// peer closed; `InvalidData` for a message or descriptors that did not fit.
pub fn recv(conn: impl AsFd, buf: &mut Vec<u8>, fds: &mut Vec<OwnedFd>) -> io::Result<usize> {
    if buf.len() < protocol::MESSAGE_MAX {
        buf.resize(protocol::MESSAGE_MAX, 0);
    }
    fds.clear();
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(protocol::MAX_FDS + 1))];
    let mut control = RecvAncillaryBuffer::new(&mut space);
    let mut iov = [IoSliceMut::new(buf)];
    let got = rustix::net::recvmsg(conn, &mut iov, &mut control, RecvFlags::CMSG_CLOEXEC)?;
    for message in control.drain() {
        if let RecvAncillaryMessage::ScmRights(received) = message {
            fds.extend(received);
        }
    }
    if got.bytes == 0 && fds.is_empty() {
        return Err(io::ErrorKind::UnexpectedEof.into());
    }
    if got
        .flags
        .intersects(ReturnFlags::TRUNC | ReturnFlags::CTRUNC)
    {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "message truncated",
        ));
    }
    Ok(got.bytes)
}

/// The `len` data bytes of a frame whose data is in `fd` ([`FLAG_DATA_IN_FD`]), appended to
/// `out`.
pub fn read_data_fd(fd: &OwnedFd, len: usize, out: &mut Vec<u8>) -> io::Result<()> {
    let start = out.len();
    out.resize(start + len, 0);
    let mut read = 0;
    while read < len {
        let n = rustix::io::pread(fd, &mut out[start + read..], read as u64)?;
        if n == 0 {
            out.truncate(start);
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "short parcel data",
            ));
        }
        read += n;
    }
    Ok(())
}

/// The `droiduin-system` executable beside `exe` (the running `droiduin`).
pub fn broker_beside(exe: &Path) -> PathBuf {
    exe.with_file_name("droiduin-system")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wayland_socket_needs_a_display_name() {
        let pair = |k: &str, v: &str| (k.to_owned(), v.to_owned());
        let runtime = pair("XDG_RUNTIME_DIR", "/r");
        assert_eq!(wayland_socket(std::slice::from_ref(&runtime)), None);
        assert_eq!(
            wayland_socket(&[runtime.clone(), pair("WAYLAND_DISPLAY", "")]),
            None
        );
        assert_eq!(
            wayland_socket(&[runtime.clone(), pair("WAYLAND_DISPLAY", "wayland-1")]),
            Some(PathBuf::from("/r/wayland-1"))
        );
        assert_eq!(
            wayland_socket(&[pair("WAYLAND_DISPLAY", "/t/cage-1")]),
            Some(PathBuf::from("/t/cage-1"))
        );
        assert_eq!(
            wayland_socket(&[pair("WAYLAND_DISPLAY", "wayland-1")]),
            None
        );
    }
}
