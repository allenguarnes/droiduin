//! A thread that owns a D-Bus connection and serves requests from other threads (MPRIS,
//! GeoClue, desktop notifications). Requests go through a channel; an eventfd wakes the
//! thread from its `poll` on the bus socket, so one blocking wait covers both.

use std::{
    io,
    os::fd::OwnedFd,
    sync::{
        Arc,
        mpsc::{self, Receiver, Sender},
    },
    thread,
    time::Duration,
};

use dbus_lite::Connection;
use rustix::event::{EventfdFlags, PollFd, PollFlags, Timespec, eventfd, poll};

/// The sending end, held by the callers.
pub(crate) struct BusThread<R> {
    requests: Sender<R>,
    wake: Arc<OwnedFd>,
}

/// The thread's end: its requests and its wait.
pub(crate) struct Inbox<R> {
    requests: Receiver<R>,
    wake: Arc<OwnedFd>,
}

impl<R: Send + 'static> BusThread<R> {
    /// Starts thread `name` running `body`, which owns the inbox.
    pub(crate) fn spawn(
        name: &str,
        body: impl FnOnce(Inbox<R>) + Send + 'static,
    ) -> io::Result<BusThread<R>> {
        let wake = Arc::new(eventfd(0, EventfdFlags::CLOEXEC | EventfdFlags::NONBLOCK)?);
        let (requests, rx) = mpsc::channel();
        let inbox = Inbox {
            requests: rx,
            wake: wake.clone(),
        };
        thread::Builder::new()
            .name(name.into())
            .spawn(move || body(inbox))?;
        Ok(BusThread { requests, wake })
    }

    /// Queues `request` and wakes the thread. Once the thread has exited (no bus, or the bus
    /// went away), requests are dropped.
    pub(crate) fn send(&self, request: R) {
        if self.requests.send(request).is_ok() {
            let _ = rustix::io::write(&*self.wake, &1u64.to_ne_bytes());
        }
    }
}

impl<R> Inbox<R> {
    /// The next queued request, without waiting.
    pub(crate) fn next(&self) -> Option<R> {
        self.requests.try_recv().ok()
    }

    /// Waits until `bus` (when given) has input or a request arrives.
    pub(crate) fn wait(&self, bus: Option<&Connection>) {
        self.wait_for(bus, None);
    }

    /// [`Inbox::wait`], for at most `timeout` when given.
    pub(crate) fn wait_for(&self, bus: Option<&Connection>, timeout: Option<Duration>) {
        let timeout = timeout.and_then(|t| Timespec::try_from(t).ok());
        let bus = bus.map(Connection::fd);
        let mut fds = Vec::with_capacity(2);
        fds.push(PollFd::new(&*self.wake, PollFlags::IN));
        if let Some(bus) = &bus {
            fds.push(PollFd::new(bus, PollFlags::IN));
        }
        if poll(&mut fds, timeout.as_ref()).is_ok() && fds[0].revents().contains(PollFlags::IN) {
            let mut count = [0u8; 8];
            let _ = rustix::io::read(&*self.wake, &mut count);
        }
    }
}
