//! The transport under [`crate::protocol`]: whole messages over an `AF_UNIX` socket (stream,
//! or seqpacket for the bridge's broker), with file descriptors passed as `SCM_RIGHTS`.

use std::{
    collections::VecDeque,
    io,
    mem::MaybeUninit,
    os::{
        fd::{AsFd, BorrowedFd, OwnedFd},
        unix::net::UnixStream,
    },
};

use rustix::net::{
    RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, SendAncillaryBuffer,
    SendAncillaryMessage, SendFlags, recvmsg, sendmsg,
};

use crate::protocol;

/// Writes `bytes` (one or more encoded messages) to `socket`, with `fd` attached to the first
/// byte. Blocks until all of it is written.
pub fn send(socket: impl AsFd, bytes: &[u8], fd: Option<BorrowedFd<'_>>) -> io::Result<()> {
    let socket = socket.as_fd();
    let mut sent = 0;
    if let Some(fd) = fd {
        let fds = [fd];
        let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(1))];
        let mut control = SendAncillaryBuffer::new(&mut space);
        control.push(SendAncillaryMessage::ScmRights(&fds));
        sent = sendmsg(
            socket,
            &[io::IoSlice::new(bytes)],
            &mut control,
            SendFlags::NOSIGNAL,
        )?;
    }
    while sent < bytes.len() {
        sent += sendmsg(
            socket,
            &[io::IoSlice::new(&bytes[sent..])],
            &mut SendAncillaryBuffer::default(),
            SendFlags::NOSIGNAL,
        )?;
    }
    Ok(())
}

/// Reads messages from a socket, keeping the descriptors that arrive with them.
pub struct Receiver {
    socket: UnixStream,
    buf: Vec<u8>,
    /// Bytes of `buf` already handed out as messages.
    consumed: usize,
    fds: VecDeque<OwnedFd>,
}

impl Receiver {
    pub fn new(socket: UnixStream) -> Receiver {
        Receiver {
            socket,
            buf: Vec::with_capacity(64 << 10),
            consumed: 0,
            fds: VecDeque::new(),
        }
    }

    pub fn socket(&self) -> BorrowedFd<'_> {
        self.socket.as_fd()
    }

    /// The next message, decoded by `decode`; `None` once the peer closed the socket.
    pub fn recv<M>(&mut self, decode: fn(&[u8]) -> io::Result<M>) -> io::Result<Option<M>> {
        loop {
            if let Some((body, len)) = protocol::split(&self.buf[self.consumed..])? {
                let message = decode(body)?;
                self.consumed += len;
                return Ok(Some(message));
            }
            if self.consumed > 0 {
                self.buf.drain(..self.consumed);
                self.consumed = 0;
            }
            if !self.fill()? {
                return Ok(None);
            }
        }
    }

    /// The oldest descriptor received and not yet taken.
    pub fn take_fd(&mut self) -> Option<OwnedFd> {
        self.fds.pop_front()
    }

    /// Reads more bytes; false at end of stream.
    fn fill(&mut self) -> io::Result<bool> {
        let start = self.buf.len();
        self.buf.resize(start + (64 << 10), 0);
        let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(4))];
        let mut control = RecvAncillaryBuffer::new(&mut space);
        let result = loop {
            match recvmsg(
                &self.socket,
                &mut [io::IoSliceMut::new(&mut self.buf[start..])],
                &mut control,
                RecvFlags::CMSG_CLOEXEC,
            ) {
                Err(rustix::io::Errno::INTR) => continue,
                r => break r,
            }
        };
        let n = match result {
            Ok(msg) => msg.bytes,
            Err(e) => {
                self.buf.truncate(start);
                return Err(e.into());
            }
        };
        for message in control.drain() {
            if let RecvAncillaryMessage::ScmRights(fds) = message {
                self.fds.extend(fds);
            }
        }
        self.buf.truncate(start + n);
        Ok(n > 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::protocol::Event;
    use std::io::{Read as _, Seek as _, Write as _};

    #[test]
    fn messages_and_descriptors_cross_a_socketpair() {
        let (a, b) = UnixStream::pair().unwrap();
        let mut file = std::fs::File::from(
            rustix::fs::memfd_create("t", rustix::fs::MemfdFlags::CLOEXEC).unwrap(),
        );
        file.write_all(b"pixels").unwrap();
        let mut bytes = Vec::new();
        Event::Buffer {
            view: 1,
            generation: 1,
            width: 2,
            height: 3,
            slots: 3,
        }
        .encode(&mut bytes);
        send(&a, &bytes, Some(file.as_fd())).unwrap();
        bytes.clear();
        let big = "x".repeat(300 << 10);
        Event::Title {
            view: 1,
            title: big.clone(),
        }
        .encode(&mut bytes);
        let writer = std::thread::spawn(move || {
            send(&a, &bytes, None).unwrap();
            drop(a);
        });

        let mut rx = Receiver::new(b);
        assert!(matches!(
            rx.recv(Event::decode).unwrap(),
            Some(Event::Buffer { view: 1, .. })
        ));
        let mut received = std::fs::File::from(rx.take_fd().unwrap());
        received.rewind().unwrap();
        let mut text = String::new();
        received.read_to_string(&mut text).unwrap();
        assert_eq!(text, "pixels");
        assert_eq!(
            rx.recv(Event::decode).unwrap(),
            Some(Event::Title {
                view: 1,
                title: big
            })
        );
        writer.join().unwrap();
        assert_eq!(rx.recv(Event::decode).unwrap(), None);
    }
}
