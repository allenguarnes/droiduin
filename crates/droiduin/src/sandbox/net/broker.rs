//! The broker: part of the sandbox's `run` process (in the host's network namespace; its
//! waiting loop polls the broker's descriptors with its own). It answers the app processes'
//! seccomp notifications ([`super::seccomp`]) and the framework's questions about the host
//! network, and keeps `wlan0` ([`super::link`]) in step with the host, telling the
//! framework's watches after each change.
//!
//! Messages on the channel: `init` from PID 1 with the app namespace's rtnetlink, IPv4 and
//! IPv6 sockets (answered `ok` once its links are set up, or with the error); `app` from
//! each app process with its seccomp listener and its question socket. On a question
//! socket: `watch` with a descriptor to write to after each change, or a question for
//! `natives::network::answer`.

use std::{
    io,
    os::fd::{AsRawFd as _, OwnedFd},
    time::{Duration, Instant},
};

use rustix::net::{SendFlags, send as send_now};

use crate::natives::network::{self, netlink::Subscription};

use super::{
    link::{self, HostLink, Mirror},
    seccomp::{self, Sockets},
};

/// How long a burst of host changes may pause and still count as one change.
const SETTLE: Duration = Duration::from_millis(100);

/// The broker's state; `run` polls [`Broker::poll_fds`] and calls [`Broker::serve`].
pub(in crate::sandbox) struct Broker {
    /// Its end of the channel (`None` once every app process is gone).
    channel: Option<OwnedFd>,
    sockets: Option<Sockets>,
    mirror: Option<Mirror>,
    host: Option<HostLink>,
    /// The host's link, address and route changes.
    changes: Option<Subscription>,
    /// When the current burst of changes counts as over.
    settle: Option<Instant>,
    listeners: Vec<OwnedFd>,
    questions: Vec<OwnedFd>,
    watches: Vec<OwnedFd>,
}

impl Broker {
    pub(in crate::sandbox) fn new(channel: OwnedFd) -> Broker {
        Broker {
            channel: Some(channel),
            sockets: None,
            mirror: None,
            host: None,
            changes: None,
            settle: None,
            listeners: Vec::new(),
            questions: Vec::new(),
            watches: Vec::new(),
        }
    }

    /// The descriptors to poll (for input), in the order [`Broker::serve`] takes them.
    pub(in crate::sandbox) fn poll_fds(&self) -> Vec<libc::pollfd> {
        let mut fds: Vec<libc::pollfd> = self.channel.iter().map(pollfd).collect();
        fds.extend(self.changes.as_ref().map(|c| pollfd(c.fd())));
        fds.extend(self.listeners.iter().map(pollfd));
        fds.extend(self.questions.iter().map(pollfd));
        fds
    }

    /// The poll timeout (ms, -1 for none): when a burst of host changes is over.
    pub(in crate::sandbox) fn timeout(&self) -> i32 {
        self.settle.map_or(-1, |at| {
            at.saturating_duration_since(Instant::now()).as_millis() as i32 + 1
        })
    }

    /// Handles what `fds` (from [`Broker::poll_fds`], polled) report.
    pub(in crate::sandbox) fn serve(&mut self, fds: &[libc::pollfd]) {
        let mut fds = fds.iter();
        if self.channel.is_some()
            && fds.next().is_some_and(|f| f.revents != 0)
            && !self.channel_message()
        {
            self.channel = None;
        }
        if self.changes.is_some() && fds.next().is_some_and(|f| f.revents != 0) {
            if let Some(Err(e)) = self.changes.as_ref().map(Subscription::drain) {
                eprintln!("W/droiduin: host network changes no longer followed: {e}");
                self.changes = None;
            }
            self.settle = Some(Instant::now() + SETTLE);
        }
        if self.settle.is_some_and(|at| Instant::now() >= at) {
            self.settle = None;
            self.refresh();
        }
        let listeners: Vec<i16> = fds
            .by_ref()
            .take(self.listeners.len())
            .map(|f| f.revents)
            .collect();
        let mut gone = Vec::new();
        for (i, revents) in listeners.into_iter().enumerate() {
            if revents & libc::POLLIN != 0 {
                let answered = match &self.sockets {
                    Some(sockets) => seccomp::answer(&self.listeners[i], sockets),
                    None => Err(io::Error::other("no app namespace")),
                };
                if let Err(e) = answered {
                    eprintln!("W/droiduin: network broker: {e}");
                    gone.push(i);
                }
            } else if revents != 0 {
                gone.push(i);
            }
        }
        for i in gone.into_iter().rev() {
            self.listeners.remove(i);
        }
        let questions: Vec<i16> = fds.take(self.questions.len()).map(|f| f.revents).collect();
        let mut gone = Vec::new();
        for (i, revents) in questions.into_iter().enumerate() {
            if revents != 0 && !self.question(i) {
                gone.push(i);
            }
        }
        for i in gone.into_iter().rev() {
            self.questions.remove(i);
        }
    }

    /// Handles a message on the channel; false at its end (every app process is gone).
    fn channel_message(&mut self) -> bool {
        let Some(channel) = &self.channel else {
            return false;
        };
        let Ok((msg, fds)) = super::receive(channel) else {
            return false;
        };
        let mut fds = fds.into_iter();
        let mut next = || fds.next();
        match msg.as_slice() {
            // Once: PID 1 sends it before any app process runs.
            b"init" if self.sockets.is_none() => {
                let reply = match (next(), next(), next()) {
                    (Some(rtnl), Some(inet), Some(inet6)) => match self.init(rtnl, inet, inet6) {
                        Ok(()) => "ok".to_owned(),
                        Err(e) => e.to_string(),
                    },
                    _ => "no sockets".to_owned(),
                };
                if let Some(channel) = &self.channel {
                    let _ = super::send(channel, reply.as_bytes(), &[]);
                }
            }
            b"app" => {
                if let (Some(listener), Some(questions)) = (next(), next()) {
                    self.listeners.push(listener);
                    self.questions.push(questions);
                }
            }
            b"" => return false,
            _ => eprintln!("W/droiduin: network broker: unexpected message"),
        }
        true
    }

    /// Sets up the app's namespace from PID 1's sockets in it.
    fn init(&mut self, rtnl: OwnedFd, inet: OwnedFd, inet6: OwnedFd) -> io::Result<()> {
        self.sockets = Some(Sockets { inet, inet6 });
        self.mirror = Some(Mirror::new(rtnl.into())?);
        self.changes = Subscription::open()
            .inspect_err(|e| eprintln!("W/droiduin: host network changes not followed: {e}"))
            .ok();
        self.refresh();
        Ok(())
    }

    /// Reads the host's default link, mirrors it, and tells the watches.
    fn refresh(&mut self) {
        let host = link::host_default();
        if let Some(mirror) = &mut self.mirror
            && host != self.host
            && let Err(e) = mirror.update(host.as_ref())
        {
            eprintln!("W/droiduin: {} not set up: {e}", super::APP_LINK);
        }
        self.host = host;
        self.watches.retain(|w| {
            match send_now(w, b"c", SendFlags::DONTWAIT | SendFlags::NOSIGNAL) {
                Ok(_) | Err(rustix::io::Errno::AGAIN) => true,
                Err(_) => false,
            }
        });
    }

    /// Answers what question socket `i` sent; false when it is closed.
    fn question(&mut self, i: usize) -> bool {
        let socket = &self.questions[i];
        let Ok((msg, mut fds)) = super::receive(socket) else {
            return false;
        };
        if msg.is_empty() && fds.is_empty() {
            return false;
        }
        let reply = if msg == b"watch" {
            self.watches.extend(fds.pop());
            Vec::new()
        } else {
            let question: Vec<String> = msg
                .split(|&b| b == 0)
                .map(|s| String::from_utf8_lossy(s).into_owned())
                .collect();
            let mirrored = self.host.as_ref().map(|h| h.name.as_str());
            super::encode(&network::answer(&question, mirrored))
        };
        super::send(socket, &reply, &[]).is_ok()
    }
}

fn pollfd(fd: &impl std::os::fd::AsFd) -> libc::pollfd {
    libc::pollfd {
        fd: fd.as_fd().as_raw_fd(),
        events: libc::POLLIN,
        revents: 0,
    }
}
