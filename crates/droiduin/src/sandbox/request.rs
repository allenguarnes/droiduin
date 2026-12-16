//! The wire protocol of the sandbox's host sockets: the host process's (`super::host`), which
//! an app process asks ([`request`] and its variants), and the waiting `run`'s attach socket
//! (`super::attach`). A request is strings each ended by a NUL, then the end of the stream; a
//! reply is `ok` and values after NULs, or why not, or `ok` with a descriptor
//! ([`request_fd`], [`answer_fd`]).

use std::{
    env, fs,
    io::{self, Read as _, Write as _},
    os::{
        fd::OwnedFd,
        unix::{fs::FileTypeExt as _, net::UnixStream},
    },
    path::{Path, PathBuf},
};

use super::HOST_SOCKET_ENV;

/// The host socket, when this process runs sandboxed.
pub(crate) fn host_socket() -> Option<PathBuf> {
    env::var_os(HOST_SOCKET_ENV)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
}

/// Asks the host process for `request` (see [`host`]); `Err` when it refuses.
pub(crate) fn request(request: &[&str]) -> io::Result<()> {
    request_values(request, false).map(drop)
}

/// [`request`] with its own reply timeout, for one the host bounds itself past
/// [`SEND_TIMEOUT`].
pub(crate) fn request_within(request: &[&str], timeout: std::time::Duration) -> io::Result<()> {
    request_reply(request, Some(timeout)).map(drop)
}

/// [`request`], for one that answers with values (`ok`, then each value after a NUL);
/// `wait_user` for one that waits on the user (a file chooser), with no timeout.
pub(crate) fn request_values(request: &[&str], wait_user: bool) -> io::Result<Vec<String>> {
    request_reply(request, (!wait_user).then_some(SEND_TIMEOUT))
}

/// Sends `request` to the host, waiting `timeout` for the reply (`None`: for good); its values.
fn request_reply(
    request: &[&str],
    timeout: Option<std::time::Duration>,
) -> io::Result<Vec<String>> {
    let socket = host_socket().ok_or_else(|| io::Error::other("not sandboxed"))?;
    let request: Vec<String> = request.iter().map(|s| (*s).to_owned()).collect();
    let reply = send_with(&socket, &request, timeout)?;
    let mut parts = reply.split('\0');
    match parts.next() {
        Some("ok") => Ok(parts.map(str::to_owned).collect()),
        _ => Err(io::Error::new(io::ErrorKind::PermissionDenied, reply)),
    }
}

/// [`request`], for one that answers `ok` with an fd (`SCM_RIGHTS`): the fd.
pub(crate) fn request_fd(request: &[&str]) -> io::Result<OwnedFd> {
    request_fd_values(request).map(|(fd, _)| fd)
}

/// [`request_fd`], for one that answers values too (`ok`, then each after a NUL).
pub(crate) fn request_fd_values(request: &[&str]) -> io::Result<(OwnedFd, Vec<String>)> {
    use rustix::net::{RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, recvmsg};
    let socket = host_socket().ok_or_else(|| io::Error::other("not sandboxed"))?;
    let mut stream = UnixStream::connect(socket)?;
    // The host may wait on the desktop's consent dialog.
    stream.set_read_timeout(None)?;
    for s in request {
        stream.write_all(s.as_bytes())?;
        stream.write_all(b"\0")?;
    }
    stream.shutdown(std::net::Shutdown::Write)?;
    let mut reply = Vec::new();
    let mut fd = None;
    loop {
        let mut buf = [0u8; 512];
        let mut space = [std::mem::MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
        let mut control = RecvAncillaryBuffer::new(&mut space);
        let got = recvmsg(
            &stream,
            &mut [io::IoSliceMut::new(&mut buf)],
            &mut control,
            RecvFlags::CMSG_CLOEXEC,
        )?;
        for message in control.drain() {
            if let RecvAncillaryMessage::ScmRights(mut fds) = message {
                fd = fd.or_else(|| fds.next());
            }
        }
        if got.bytes == 0 {
            break;
        }
        reply.extend_from_slice(&buf[..got.bytes]);
    }
    let mut parts = reply.split(|&b| b == 0);
    match (parts.next(), fd) {
        (Some(b"ok"), Some(fd)) => Ok((
            fd,
            parts
                .map(|p| String::from_utf8_lossy(p).into_owned())
                .collect(),
        )),
        _ => Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            String::from_utf8_lossy(&reply).into_owned(),
        )),
    }
}

/// Answers a [`request_fd`]: `ok` with `fd`, or the error.
pub(super) fn answer_fd(stream: &UnixStream, answer: io::Result<OwnedFd>) -> io::Result<()> {
    answer_fd_values(stream, answer.map(|fd| (fd, Vec::new())))
}

/// Answers a [`request_fd_values`]: `ok` and the values with the fd, or the error.
pub(super) fn answer_fd_values(
    stream: &UnixStream,
    answer: io::Result<(OwnedFd, Vec<String>)>,
) -> io::Result<()> {
    use rustix::net::{SendAncillaryBuffer, SendAncillaryMessage, SendFlags, sendmsg};
    use std::os::fd::AsFd as _;
    match answer {
        Ok((fd, values)) => {
            let mut space = [std::mem::MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
            let mut control = SendAncillaryBuffer::new(&mut space);
            let fds = [fd.as_fd()];
            control.push(SendAncillaryMessage::ScmRights(&fds));
            let mut reply = b"ok".to_vec();
            for v in values {
                reply.push(0);
                reply.extend_from_slice(v.as_bytes());
            }
            // The fd goes with the first bytes; the rest follow on the stream.
            let sent = sendmsg(
                stream,
                &[io::IoSlice::new(&reply)],
                &mut control,
                SendFlags::NOSIGNAL,
            )?;
            (&*stream).write_all(&reply[sent..])
        }
        Err(e) => (&*stream).write_all(e.to_string().as_bytes()),
    }
}

/// How long a request may take to answer.
pub(super) const SEND_TIMEOUT: std::time::Duration = std::time::Duration::from_secs(10);

/// Sends strings (each followed by a NUL, then end of stream) and returns the reply text.
pub(super) fn send(socket: &Path, strings: &[String]) -> io::Result<String> {
    send_with(socket, strings, Some(SEND_TIMEOUT))
}

/// [`send`] with a reply timeout (`None`: wait for good).
pub(super) fn send_with(
    socket: &Path,
    strings: &[String],
    timeout: Option<std::time::Duration>,
) -> io::Result<String> {
    if !fs::metadata(socket)?.file_type().is_socket() {
        return Err(io::ErrorKind::NotFound.into());
    }
    let mut stream = UnixStream::connect(socket)?;
    stream.set_read_timeout(timeout)?;
    for s in strings {
        stream.write_all(s.as_bytes())?;
        stream.write_all(b"\0")?;
    }
    stream.shutdown(std::net::Shutdown::Write)?;
    let mut reply = String::new();
    stream.read_to_string(&mut reply)?;
    Ok(reply)
}

/// The strings a [`send`] sent.
pub(super) fn receive(stream: &mut UnixStream) -> io::Result<Vec<String>> {
    stream.set_read_timeout(Some(std::time::Duration::from_secs(5)))?;
    let mut bytes = Vec::new();
    stream.take(1 << 20).read_to_end(&mut bytes)?;
    // Each string ends with a NUL: the piece after the last one is empty.
    let mut strings: Vec<String> = bytes
        .split(|&b| b == 0)
        .map(|s| String::from_utf8_lossy(s).into_owned())
        .collect();
    strings.pop();
    Ok(strings)
}
