//! The broker's state: connections (one per app process), the binder nodes they own, the
//! handles through which they hold each other's nodes, the synchronous transactions in
//! flight, and the named services. Frames in, frames out (`crate::protocol`); the event
//! loop (`main.rs`) owns the sockets' readiness.
//!
//! Objects: a node is a binder of one connection, known there by its cookie. Another
//! connection holds it through a handle (its own small number, 1-based) with a count of the
//! references it received: each time a frame carries the node to it, +1; [`protocol::RELEASE`]
//! drops them. A node lives while handles or a service registration hold it; when the last
//! goes, its owner is told ([`protocol::NODE_RELEASED`]) so it can let the binder go.
//! Objects in a frame are translated for the receiver: its own binder comes back as itself
//! (the cookie), anyone else's as a handle of its own.
//!
//! Nested calls: an app thread blocked in a synchronous call may be called back by the
//! process it waits on (or one further down the chain); Android runs that call on the
//! waiting thread, so locks it holds stay usable. A transaction frame names the
//! transaction its thread is handling (`aux`); the broker walks that chain of callers and,
//! when the target process is one of them, delivers to the waiting thread.
//!
//! Threat model. Apps are untrusted, the broker is trusted (it runs as the user, outside
//! any sandbox), and so is whoever can reach its listening socket (the user's own
//! processes; the sandbox hides `$XDG_RUNTIME_DIR`, and connections from another Linux user
//! are refused by `SO_PEERCRED`). Identity comes only from that trusted side: a connection's
//! first frame, [`protocol::HELLO`], names its uid and package, and the trusted opener sends
//! it before passing the connection into the sandbox (an isolated uid only while the broker
//! waits for that package's isolated process of it: `am`). Every later HELLO is a forgery and
//! closes the connection; every delivered transaction is stamped by the broker with the
//! sender's uid and virtual pid, never with what the sender wrote. An app reaches only the
//! nodes it was given handles to (by another app or a service lookup); handles are per
//! connection, so guessing numbers reaches only its own. Services are named
//! `<owner package>/<name>`, so an app can't register under another's name. Malformed
//! frames (lengths, counts, object kinds, descriptors; see `Frame::parse`), unknown kinds,
//! replies to transactions the app was not sent and references to handles it doesn't hold
//! close its connection or are refused without touching others' state. Resource bounds:
//! 1 MB per parcel, 250 descriptors per frame, and a connection whose socket stops taking
//! frames is dropped once [`QUEUE_MAX`] frames wait for it. Not covered: a process flooding
//! calls at a node it holds (as on Android, the target's own checks apply), and parcel
//! contents, which the broker never parses.

mod am;
mod table;

use std::{
    collections::{HashMap, VecDeque},
    io::{self, IoSlice},
    mem::MaybeUninit,
    os::fd::{AsFd, BorrowedFd, OwnedFd},
};

pub(crate) use am::{alarms::ALARM_TIMER, time::TIME_ZONE_WATCH};
use rustix::{
    event::epoll,
    net::{SendAncillaryBuffer, SendAncillaryMessage, SendFlags},
};
use system::protocol::{self, Frame, HEADER_LEN, Header, OBJECT_LEN, Object};
pub(crate) use table::Id;
use table::Table;

/// Frames that may wait for one connection's socket before the broker drops it.
const QUEUE_MAX: usize = 4096;
/// Binders one connection may have in the node table, and handles it may hold: past
/// these, the frame that would add one fails ([`protocol::NO_MEMORY`]).
const NODES_MAX: usize = 16_384;
const HANDLES_MAX: usize = 16_384;
/// Longest service name.
const NAME_MAX: usize = 128;

struct Conn {
    fd: OwnedFd,
    /// Whether the trusted opener's [`protocol::HELLO`] arrived.
    welcomed: bool,
    uid: u32,
    pid: u32,
    package: String,
    /// The opener's display environment (`protocol::DISPLAY_ENV` entries of its HELLO).
    env: Vec<(String, String)>,
    /// Handle `h` is `handles[h - 1]`.
    handles: Vec<Option<Handle>>,
    free_handles: Vec<u32>,
    by_node: HashMap<Id, u32>,
    /// Its own nodes, by cookie.
    cookies: HashMap<u64, Id>,
    /// Frames its socket did not take yet.
    queue: VecDeque<Queued>,
}

struct Handle {
    node: Id,
    refs: u32,
    death: bool,
}

struct Node {
    /// `None` once the owner's connection closed: calls fail as a dead object; also `None`
    /// for the broker's own objects ([`Node::record`]).
    owner: Option<Id>,
    /// The activity manager's `PendingIntent` record this node is the token of (a binder the
    /// broker owns, as Android's `IIntentSender`; it never dies, it is canceled).
    record: Option<Id>,
    cookie: u64,
    /// Handles holding it, plus service registrations.
    refs: u32,
    /// How many frames from the owner carried it since it was made.
    sends: u32,
}

struct Txn {
    from: Id,
    from_thread: u32,
    client_txn: u64,
    to: Id,
    /// The transaction the calling thread was handling.
    parent: Option<Id>,
}

struct Queued {
    bytes: Vec<u8>,
    fds: Vec<OwnedFd>,
}

/// Counts for `STATS` (tests and diagnostics).
#[derive(Debug, Default, PartialEq, Eq)]
pub(crate) struct Stats {
    pub conns: u32,
    pub nodes: u32,
    pub handles: u32,
    pub txns: u32,
    pub services: u32,
}

pub(crate) struct Broker {
    epoll: OwnedFd,
    am: am::Am,
    conns: Table<Conn>,
    nodes: Table<Node>,
    txns: Table<Txn>,
    services: HashMap<String, Id>,
    /// The display environment of the latest connection that had one: the default for apps
    /// started for no connection (`am`). A headless connection's never replaces it.
    display: Vec<(String, String)>,
    /// The next connection's virtual pid ([`protocol::FIRST_VIRTUAL_PID`] and up).
    next_pid: u32,
    /// Connections to close after the current frame.
    closing: Vec<Id>,
    /// The outgoing frame's header and objects, reused.
    out: Vec<u8>,
    /// Translated objects, reused.
    objects: Vec<Object>,
}

/// Why a frame closes its connection.
type Refusal = &'static str;

impl Broker {
    /// A broker for the prefix `prefix` (none: no activity manager, Binder only), starting
    /// apps with the `droiduin` executable at `droiduin`.
    pub fn new(
        epoll: OwnedFd,
        prefix: Option<prefix::Prefix>,
        droiduin: Option<std::path::PathBuf>,
    ) -> Broker {
        let mut broker = Broker {
            epoll,
            am: am::Am::new(prefix, droiduin),
            conns: Table::new(),
            nodes: Table::new(),
            txns: Table::new(),
            services: HashMap::new(),
            display: Vec::new(),
            next_pid: protocol::FIRST_VIRTUAL_PID,
            closing: Vec::new(),
            out: Vec::with_capacity(HEADER_LEN + protocol::MAX_OBJECTS * OBJECT_LEN),
            objects: Vec::with_capacity(protocol::MAX_OBJECTS),
        };
        broker.am_alarms_restore();
        broker.am_time_start();
        broker
    }

    /// No app is connected (nothing can be in flight, no service is registered), none the
    /// broker started is still coming and no alarm is set.
    pub fn idle(&self) -> bool {
        self.conns.len() == 0 && !self.am.waiting()
    }

    /// When [`Broker::expire`] next has work (a start or a receiver timing out).
    pub fn deadline(&self) -> Option<std::time::Instant> {
        self.am.deadline()
    }

    /// Fails what timed out by `now`.
    pub fn expire(&mut self, now: std::time::Instant) {
        self.am_expire(now);
    }

    /// An alarm timer ([`ALARM_TIMER`]) fired: sends the alarms due.
    pub fn alarms_due(&mut self) {
        self.am_alarms_due();
        self.reap();
    }

    /// The zone watch ([`TIME_ZONE_WATCH`]) saw a change: sends `TIMEZONE_CHANGED` if the
    /// zone changed.
    pub fn time_zone_changed(&mut self) {
        self.am_zone_changed();
        self.reap();
    }

    pub fn stats(&self) -> Stats {
        Stats {
            conns: self.conns.len() as u32,
            nodes: self.nodes.len() as u32,
            handles: self.conns.iter().map(|(_, c)| c.by_node.len() as u32).sum(),
            txns: self.txns.len() as u32,
            services: self.services.len() as u32,
        }
    }

    /// Adds an accepted connection (non-blocking), watched for input.
    pub fn add(&mut self, fd: OwnedFd) -> io::Result<Id> {
        let id = self.conns.insert(Conn {
            fd,
            welcomed: false,
            uid: 0,
            pid: 0,
            package: String::new(),
            env: Vec::new(),
            handles: Vec::new(),
            free_handles: Vec::new(),
            by_node: HashMap::new(),
            cookies: HashMap::new(),
            queue: VecDeque::new(),
        });
        let fd = self.conns.get(id).map(|c| c.fd.as_fd());
        let added = epoll::add(
            &self.epoll,
            fd.ok_or_else(|| io::Error::other("no connection"))?,
            epoll::EventData::new_u64(id.to_u64()),
            epoll::EventFlags::IN | epoll::EventFlags::RDHUP,
        );
        if let Err(e) = added {
            self.conns.remove(id);
            return Err(e.into());
        }
        Ok(id)
    }

    pub fn fd(&self, conn: Id) -> Option<BorrowedFd<'_>> {
        self.conns.get(conn).map(|c| c.fd.as_fd())
    }

    /// Handles message `msg` with descriptors `fds` from `conn`; a bad one closes it.
    pub fn message(&mut self, conn: Id, msg: &[u8], fds: &mut Vec<OwnedFd>) {
        if let Err(why) = self.frame(conn, msg, fds) {
            let c = self.conns.get(conn);
            eprintln!(
                "W/droiduin-system: closing {} (pid {}): {why}",
                c.map_or("?", |c| c.package.as_str()),
                c.map_or(0, |c| c.pid)
            );
            self.close(conn);
        }
        fds.clear();
        self.reap();
    }

    fn frame(&mut self, from: Id, msg: &[u8], fds: &mut Vec<OwnedFd>) -> Result<(), Refusal> {
        let frame = Frame::parse(msg, fds.len()).map_err(|_| "malformed frame")?;
        let h = frame.header;
        let welcomed = self.conns.get(from).is_some_and(|c| c.welcomed);
        match h.kind {
            protocol::HELLO if !welcomed => self.hello(from, &frame),
            _ if !welcomed => Err("first frame is not HELLO"),
            protocol::HELLO => Err("HELLO on an open connection (forged identity)"),
            protocol::TRANSACT if h.handle == 0 => self.am_call(from, &frame, fds),
            protocol::TRANSACT => self.transact(from, &frame, fds),
            protocol::REPLY => self.reply(from, &frame, fds),
            protocol::RELEASE => {
                self.release(from, h.handle, h.code);
                Ok(())
            }
            protocol::LINK_DEATH | protocol::UNLINK_DEATH => {
                self.link_death(from, h.handle, h.kind == protocol::LINK_DEATH);
                Ok(())
            }
            // An isolated process reaches no named service (`am`'s module docs).
            protocol::ADD_SERVICE | protocol::GET_SERVICE if self.isolated(from) => {
                self.result(from, h.txn, protocol::PERMISSION_DENIED, None, &[]);
                Ok(())
            }
            protocol::ADD_SERVICE => self.add_service(from, &frame),
            protocol::GET_SERVICE => self.get_service(from, &frame),
            protocol::STATS => {
                let s = self.stats();
                let mut data = [0u8; 24];
                let values = [
                    s.conns,
                    s.nodes,
                    s.handles,
                    s.txns,
                    s.services,
                    std::process::id(),
                ];
                for (i, v) in values.iter().enumerate() {
                    data[i * 4..i * 4 + 4].copy_from_slice(&v.to_le_bytes());
                }
                self.result(from, h.txn, protocol::OK, None, &data);
                Ok(())
            }
            _ => Err("unknown frame kind"),
        }
    }

    /// Whether `conn` is an isolated process's.
    fn isolated(&self, conn: Id) -> bool {
        self.conns
            .get(conn)
            .is_some_and(|c| system::am::is_isolated(c.uid))
    }

    fn hello(&mut self, from: Id, frame: &Frame) -> Result<(), Refusal> {
        let text = std::str::from_utf8(frame.data).map_err(|_| "HELLO is not UTF-8")?;
        let mut parts = text.split('\0');
        let package = parts.next().unwrap_or("");
        if package.is_empty() || package.len() > 255 || package.contains('/') {
            return Err("bad package name");
        }
        let mut env = Vec::new();
        for entry in parts {
            let (name, value) = entry.split_once('=').ok_or("bad HELLO environment")?;
            let known = protocol::DISPLAY_ENV.contains(&name);
            if !known || value.len() > protocol::ENV_VALUE_MAX || env.len() >= 16 {
                return Err("bad HELLO environment");
            }
            env.push((name.to_owned(), value.to_owned()));
        }
        let uid = frame.header.uid;
        let taken = || self.conns.iter().any(|(_, c)| c.welcomed && c.uid == uid);
        if system::am::is_isolated(uid) && (!self.am_isolated_expected(uid, package) || taken()) {
            return Err("HELLO of an isolated uid the broker did not give out");
        }
        if has_display(&env) {
            self.display.clone_from(&env);
        }
        let pid = self.next_pid;
        self.next_pid = virtual_pid_after(pid);
        let Some(c) = self.conns.get_mut(from) else {
            return Ok(());
        };
        c.welcomed = true;
        c.uid = uid;
        c.pid = pid;
        c.package = package.to_owned();
        c.env = env;
        let welcome = Header {
            kind: protocol::WELCOME,
            uid: c.uid,
            pid,
            ..Header::default()
        };
        self.send_header(from, welcome, &[], &mut Vec::new());
        Ok(())
    }

    fn transact(&mut self, from: Id, frame: &Frame, fds: &mut Vec<OwnedFd>) -> Result<(), Refusal> {
        let h = frame.header;
        let oneway = h.flags & protocol::FLAG_ONEWAY != 0;
        let fail = |broker: &mut Broker, status| {
            if !oneway {
                broker.result(from, h.txn, status, None, &[]);
            }
            Ok(())
        };
        let Some(node_id) = self.handle_node(from, h.handle) else {
            return fail(self, protocol::BAD_HANDLE);
        };
        let Some(to) = self.nodes.get(node_id).and_then(|n| n.owner) else {
            // A broker object answers pings; its calls go through the activity manager.
            let status = match self.nodes.get(node_id).and_then(|n| n.record) {
                Some(_) if h.code == PING_TRANSACTION => protocol::OK,
                Some(_) => protocol::UNKNOWN_TRANSACTION,
                None => protocol::DEAD_OBJECT,
            };
            return fail(self, status);
        };
        if !self.translate(from, to, frame) {
            let full = !self.room(from, to, frame.header.objects as usize);
            return fail(
                self,
                if full {
                    protocol::NO_MEMORY
                } else {
                    protocol::BAD_HANDLE
                },
            );
        }
        let (uid, pid) = self.conns.get(from).map_or((0, 0), |c| (c.uid, c.pid));
        let (txn, thread) = if oneway {
            (0, 0)
        } else {
            // The calling thread's own transaction, if it handles one sent to it.
            let parent = Some(Id::from_u64(h.aux))
                .filter(|&p| h.aux != 0 && self.txns.get(p).is_some_and(|t| t.to == from));
            let thread = self.waiting_thread(parent, to);
            let id = self.txns.insert(Txn {
                from,
                from_thread: h.thread,
                client_txn: h.txn,
                to,
                parent,
            });
            (id.to_u64(), thread)
        };
        let cookie = self.nodes.get(node_id).map_or(0, |n| n.cookie);
        let out = Header {
            kind: protocol::TRANSACTION,
            flags: h.flags,
            data_len: h.data_len,
            objects: self.objects.len() as u16,
            fds: h.fds,
            code: h.code,
            uid,
            pid,
            thread,
            txn,
            aux: cookie,
            ..Header::default()
        };
        self.send_header(to, out, frame.data, fds);
        Ok(())
    }

    /// The thread of `to` waiting in the chain of calls that led to `parent`, if any.
    fn waiting_thread(&self, mut parent: Option<Id>, to: Id) -> u32 {
        // Each step goes to an older transaction, so the chain ends; the bound is for safety.
        for _ in 0..256 {
            let Some(t) = parent.and_then(|p| self.txns.get(p)) else {
                return 0;
            };
            if t.from == to {
                return t.from_thread;
            }
            parent = t.parent;
        }
        0
    }

    fn reply(&mut self, from: Id, frame: &Frame, fds: &mut Vec<OwnedFd>) -> Result<(), Refusal> {
        let h = frame.header;
        let id = Id::from_u64(h.txn);
        if !self.txns.get(id).is_some_and(|t| t.to == from) {
            return Err("reply to a transaction it was not sent");
        }
        let Some(txn) = self.txns.remove(id) else {
            return Ok(());
        };
        if self.conns.get(txn.from).is_none() {
            return Ok(()); // the caller is gone
        }
        if !self.translate(from, txn.from, frame) {
            let full = !self.room(from, txn.from, frame.header.objects as usize);
            let status = if full {
                protocol::NO_MEMORY
            } else {
                protocol::BAD_HANDLE
            };
            self.result(txn.from, txn.client_txn, status, None, &[]);
            return Ok(());
        }
        let out = Header {
            kind: protocol::REPLIED,
            flags: h.flags & protocol::FLAG_DATA_IN_FD,
            data_len: h.data_len,
            objects: self.objects.len() as u16,
            fds: h.fds,
            thread: txn.from_thread,
            status: h.status,
            txn: txn.client_txn,
            ..Header::default()
        };
        self.send_header(txn.from, out, frame.data, fds);
        Ok(())
    }

    /// Translates `frame`'s objects from `from` to `to` into `self.objects`; false (and
    /// nothing changed) when one names a handle `from` doesn't hold.
    fn translate(&mut self, from: Id, to: Id, frame: &Frame) -> bool {
        self.objects.clear();
        if frame
            .objects()
            .any(|o| o.kind == protocol::HANDLE && self.handle_node(from, o.value as u32).is_none())
        {
            return false;
        }
        if !self.room(from, to, frame.header.objects as usize) {
            return false;
        }
        for o in frame.objects() {
            let translated = match o.kind {
                protocol::BINDER => {
                    let node = self.own_node(from, o.value);
                    if let Some(n) = self.nodes.get_mut(node) {
                        n.sends = n.sends.wrapping_add(1);
                    }
                    self.object_for(to, node)
                }
                protocol::HANDLE => match self.handle_node(from, o.value as u32) {
                    Some(node) => self.object_for(to, node),
                    None => continue, // checked above
                },
                _ => o,
            };
            self.objects.push(translated);
        }
        true
    }

    /// Whether `from` may add `n` more nodes and `to` hold `n` more handles (the per
    /// connection caps; counted as if every object were new).
    fn room(&self, from: Id, to: Id, n: usize) -> bool {
        let nodes = self.conns.get(from).map_or(0, |c| c.cookies.len());
        let handles = self.conns.get(to).map_or(0, |c| c.by_node.len());
        n == 0 || (nodes + n <= NODES_MAX && handles + n <= HANDLES_MAX)
    }

    /// The node of `conn`'s binder `cookie`, made on first use.
    fn own_node(&mut self, conn: Id, cookie: u64) -> Id {
        if let Some(&node) = self.conns.get(conn).and_then(|c| c.cookies.get(&cookie)) {
            return node;
        }
        let node = self.nodes.insert(Node {
            owner: Some(conn),
            record: None,
            cookie,
            refs: 0,
            sends: 0,
        });
        if let Some(c) = self.conns.get_mut(conn) {
            c.cookies.insert(cookie, node);
        }
        node
    }

    /// `node` as `to` receives it: its own binder, or a handle with one more reference.
    fn object_for(&mut self, to: Id, node: Id) -> Object {
        let Some(n) = self.nodes.get(node) else {
            return Object {
                kind: protocol::HANDLE,
                value: 0,
            };
        };
        if n.owner == Some(to) {
            return Object {
                kind: protocol::BINDER,
                value: n.cookie,
            };
        }
        let Some(c) = self.conns.get_mut(to) else {
            return Object {
                kind: protocol::HANDLE,
                value: 0,
            };
        };
        let handle = match c.by_node.get(&node) {
            Some(&h) => {
                if let Some(Some(e)) = c.handles.get_mut(h as usize - 1) {
                    e.refs = e.refs.saturating_add(1);
                }
                h
            }
            None => {
                let entry = Handle {
                    node,
                    refs: 1,
                    death: false,
                };
                let h = match c.free_handles.pop() {
                    Some(h) => {
                        c.handles[h as usize - 1] = Some(entry);
                        h
                    }
                    None => {
                        c.handles.push(Some(entry));
                        c.handles.len() as u32
                    }
                };
                c.by_node.insert(node, h);
                if let Some(n) = self.nodes.get_mut(node) {
                    n.refs += 1;
                }
                h
            }
        };
        Object {
            kind: protocol::HANDLE,
            value: u64::from(handle),
        }
    }

    fn handle_node(&self, conn: Id, handle: u32) -> Option<Id> {
        let c = self.conns.get(conn)?;
        let index = (handle as usize).checked_sub(1)?;
        c.handles.get(index)?.as_ref().map(|h| h.node)
    }

    fn release(&mut self, conn: Id, handle: u32, count: u32) {
        let Some(c) = self.conns.get_mut(conn) else {
            return;
        };
        let Some(Some(entry)) = (handle as usize)
            .checked_sub(1)
            .and_then(|i| c.handles.get_mut(i))
        else {
            return;
        };
        entry.refs = entry.refs.saturating_sub(count);
        if entry.refs > 0 {
            return;
        }
        let node = entry.node;
        c.handles[handle as usize - 1] = None;
        c.free_handles.push(handle);
        c.by_node.remove(&node);
        self.unref(node);
    }

    /// Drops one reference to `node`; at none, frees it.
    fn unref(&mut self, node: Id) {
        let Some(n) = self.nodes.get_mut(node) else {
            return;
        };
        n.refs = n.refs.saturating_sub(1);
        if n.refs == 0 {
            self.free_node(node);
        }
    }

    /// Removes `node` and tells a live owner how many of its sends that covers.
    fn free_node(&mut self, node: Id) {
        let Some(n) = self.nodes.remove(node) else {
            return;
        };
        if let Some(record) = n.record {
            self.am_pending_freed(record);
            return;
        }
        let Some(owner) = n.owner else { return };
        if let Some(c) = self.conns.get_mut(owner) {
            c.cookies.remove(&n.cookie);
        }
        let released = Header {
            kind: protocol::NODE_RELEASED,
            code: n.sends,
            aux: n.cookie,
            ..Header::default()
        };
        self.send_header(owner, released, &[], &mut Vec::new());
    }

    fn link_death(&mut self, conn: Id, handle: u32, link: bool) {
        let Some(node) = self.handle_node(conn, handle) else {
            return;
        };
        let dead = self
            .nodes
            .get(node)
            .is_none_or(|n| n.owner.is_none() && n.record.is_none());
        if let Some(Some(e)) = self
            .conns
            .get_mut(conn)
            .and_then(|c| c.handles.get_mut(handle as usize - 1))
        {
            e.death = link && !dead;
        }
        if link && dead {
            self.dead_binder(conn, handle);
        }
    }

    fn dead_binder(&mut self, conn: Id, handle: u32) {
        let dead = Header {
            kind: protocol::DEAD_BINDER,
            handle,
            ..Header::default()
        };
        self.send_header(conn, dead, &[], &mut Vec::new());
    }

    fn add_service(&mut self, from: Id, frame: &Frame) -> Result<(), Refusal> {
        let h = frame.header;
        let name = std::str::from_utf8(frame.data).ok();
        let object = frame.objects().next();
        let (Some(name), Some(object), 1) = (name, object, h.objects) else {
            self.result(from, h.txn, protocol::BAD_FRAME, None, &[]);
            return Ok(());
        };
        if name.is_empty()
            || name.len() > NAME_MAX
            || name.contains('/')
            || object.kind != protocol::BINDER
        {
            self.result(from, h.txn, protocol::BAD_FRAME, None, &[]);
            return Ok(());
        }
        let package = self.conns.get(from).map_or("", |c| c.package.as_str());
        let key = format!("{package}/{name}");
        let node = self.own_node(from, object.value);
        if let Some(n) = self.nodes.get_mut(node) {
            n.sends = n.sends.wrapping_add(1);
        }
        let status = match self.services.get(&key).copied() {
            Some(old) if old == node => protocol::OK,
            Some(old) if self.nodes.get(old).and_then(|n| n.owner) != Some(from) => {
                protocol::ALREADY_EXISTS
            }
            old => {
                if let Some(n) = self.nodes.get_mut(node) {
                    n.refs += 1;
                }
                self.services.insert(key, node);
                if let Some(old) = old {
                    self.unref(old);
                }
                protocol::OK
            }
        };
        if self.nodes.get(node).is_some_and(|n| n.refs == 0) {
            // Made for a refused registration only.
            self.free_node(node);
        }
        self.result(from, h.txn, status, None, &[]);
        Ok(())
    }

    fn get_service(&mut self, from: Id, frame: &Frame) -> Result<(), Refusal> {
        let h = frame.header;
        let node = std::str::from_utf8(frame.data)
            .ok()
            .and_then(|name| self.services.get(name).copied())
            .filter(|&n| self.nodes.get(n).is_some_and(|n| n.owner.is_some()));
        let full = self
            .conns
            .get(from)
            .is_some_and(|c| c.by_node.len() >= HANDLES_MAX);
        match node {
            Some(_) if full => self.result(from, h.txn, protocol::NO_MEMORY, None, &[]),
            Some(node) => {
                let object = self.object_for(from, node);
                self.result(from, h.txn, protocol::OK, Some(object), &[]);
            }
            None => self.result(from, h.txn, protocol::NOT_FOUND, None, &[]),
        }
        Ok(())
    }

    /// Answers request `txn` of `conn` (a call the broker handles, or a failed one).
    fn result(&mut self, conn: Id, txn: u64, status: i32, object: Option<Object>, data: &[u8]) {
        self.objects.clear();
        self.objects.extend(object);
        let out = Header {
            kind: protocol::REPLIED,
            data_len: data.len() as u32,
            objects: self.objects.len() as u16,
            status,
            txn,
            ..Header::default()
        };
        self.send_header(conn, out, data, &mut Vec::new());
    }

    /// Sends `header` with `self.objects` (when `header.objects` says so), `data` and `fds`
    /// to `to`, or queues it when its socket is full. Data that would make the message larger
    /// than [`protocol::INLINE_MAX`] goes in a sealed memfd. A dead peer is closed after this
    /// frame.
    fn send_header(&mut self, to: Id, mut header: Header, data: &[u8], fds: &mut Vec<OwnedFd>) {
        let mut data = data;
        let objects = if header.objects > 0 {
            self.objects.len()
        } else {
            0
        };
        if HEADER_LEN + objects * OBJECT_LEN + data.len() > protocol::INLINE_MAX {
            match system::client::data_fd(data) {
                Ok(fd) => {
                    fds.push(fd);
                    header.flags |= protocol::FLAG_DATA_IN_FD;
                    data = &[];
                }
                Err(e) => {
                    eprintln!("W/droiduin-system: no memfd for a large frame: {e}");
                    self.closing.push(to);
                    return;
                }
            }
        }
        self.out.clear();
        self.out.resize(HEADER_LEN, 0);
        let mut head = [0u8; HEADER_LEN];
        header.encode(&mut head);
        self.out.copy_from_slice(&head);
        if header.objects > 0 {
            for o in &self.objects {
                let at = self.out.len();
                self.out.resize(at + OBJECT_LEN, 0);
                o.encode(&mut self.out[at..]);
            }
        }
        let Some(c) = self.conns.get_mut(to) else {
            return;
        };
        if c.queue.is_empty() {
            match send_now(&c.fd, &self.out, data, fds) {
                Ok(()) => {
                    fds.clear();
                    return;
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => {}
                Err(_) => {
                    self.closing.push(to);
                    return;
                }
            }
        }
        if c.queue.len() >= QUEUE_MAX {
            self.closing.push(to);
            return;
        }
        let mut bytes = Vec::with_capacity(self.out.len() + data.len());
        bytes.extend_from_slice(&self.out);
        bytes.extend_from_slice(data);
        c.queue.push_back(Queued {
            bytes,
            fds: std::mem::take(fds),
        });
        if c.queue.len() == 1 {
            let _ = epoll::modify(
                &self.epoll,
                &c.fd,
                epoll::EventData::new_u64(to.to_u64()),
                epoll::EventFlags::IN | epoll::EventFlags::OUT | epoll::EventFlags::RDHUP,
            );
        }
    }

    /// Sends what waits for `conn`, now that its socket takes frames again.
    pub fn writable(&mut self, conn: Id) {
        let Some(c) = self.conns.get_mut(conn) else {
            return;
        };
        while let Some(q) = c.queue.front_mut() {
            match send_now(&c.fd, &q.bytes, &[], &q.fds) {
                Ok(()) => {
                    c.queue.pop_front();
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => return,
                Err(_) => {
                    self.closing.push(conn);
                    self.reap();
                    return;
                }
            }
        }
        let _ = epoll::modify(
            &self.epoll,
            &c.fd,
            epoll::EventData::new_u64(conn.to_u64()),
            epoll::EventFlags::IN | epoll::EventFlags::RDHUP,
        );
    }

    /// Closes the connections marked while handling a frame.
    fn reap(&mut self) {
        while let Some(conn) = self.closing.pop() {
            self.close(conn);
        }
    }

    /// Closes `conn`: callers waiting on it get a dead-object reply, its services go, the
    /// handles it held are released, and its nodes die (death notices to their holders).
    pub fn close(&mut self, conn: Id) {
        let Some(c) = self.conns.remove(conn) else {
            return;
        };
        let _ = epoll::delete(&self.epoll, &c.fd);
        let failed: Vec<Id> = self
            .txns
            .iter()
            .filter(|(_, t)| t.to == conn)
            .map(|(id, _)| id)
            .collect();
        for id in failed {
            if let Some(t) = self.txns.remove(id)
                && self.conns.get(t.from).is_some()
            {
                self.result(t.from, t.client_txn, protocol::DEAD_OBJECT, None, &[]);
            }
        }
        let owned: Vec<Id> = c.cookies.values().copied().collect();
        for &node in &owned {
            if let Some(n) = self.nodes.get_mut(node) {
                n.owner = None;
            }
        }
        // Death notices for the handles other connections hold on its nodes.
        let mut notices = Vec::new();
        for (id, other) in self.conns.iter() {
            for (node, &h) in &other.by_node {
                let linked = other.handles[h as usize - 1]
                    .as_ref()
                    .is_some_and(|e| e.death);
                if linked && owned.contains(node) {
                    notices.push((id, h));
                }
            }
        }
        for (id, h) in notices {
            if let Some(Some(e)) = self
                .conns
                .get_mut(id)
                .and_then(|c| c.handles.get_mut(h as usize - 1))
            {
                e.death = false;
            }
            self.dead_binder(id, h);
        }
        // Its services go; its nodes stay while others hold handles on them (dead objects).
        let mut gone = Vec::new();
        self.services.retain(|_, node| {
            let keep = !owned.contains(node);
            if !keep {
                gone.push(*node);
            }
            keep
        });
        for node in gone {
            self.unref(node);
        }
        for node in owned {
            if self.nodes.get(node).is_some_and(|n| n.refs == 0) {
                self.nodes.remove(node);
            }
        }
        // The references it held.
        for node in c.by_node.into_keys() {
            self.unref(node);
        }
        self.am_closed(conn);
        self.reap();
    }

    /// Ids of every connection, for tests.
    #[cfg(test)]
    fn conn_ids(&self) -> Vec<Id> {
        self.conns.iter().map(|(id, _)| id).collect()
    }
}

/// The virtual pid after `pid`: the next one, starting over at the first after the last an
/// `int` holds (pids are Java `int`s).
fn virtual_pid_after(pid: u32) -> u32 {
    if pid >= i32::MAX as u32 {
        protocol::FIRST_VIRTUAL_PID
    } else {
        pid + 1
    }
}

/// `IBinder.PING_TRANSACTION`.
const PING_TRANSACTION: u32 = u32::from_be_bytes(*b"_PNG");

/// Whether display environment `env` names a display.
fn has_display(env: &[(String, String)]) -> bool {
    env.iter()
        .any(|(name, _)| name == "WAYLAND_DISPLAY" || name == "DISPLAY")
}

/// One `sendmsg` of `head` and `data` with `fds`, without blocking.
fn send_now(fd: &OwnedFd, head: &[u8], data: &[u8], fds: &[OwnedFd]) -> io::Result<()> {
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(protocol::MAX_FDS + 1))];
    let mut control = SendAncillaryBuffer::new(&mut space);
    let mut borrowed: [BorrowedFd; protocol::MAX_FDS + 1] = [fd.as_fd(); protocol::MAX_FDS + 1];
    let n = fds.len().min(borrowed.len());
    for (b, f) in borrowed.iter_mut().zip(fds) {
        *b = f.as_fd();
    }
    if n > 0 {
        control.push(SendAncillaryMessage::ScmRights(&borrowed[..n]));
    }
    let iov = [IoSlice::new(head), IoSlice::new(data)];
    rustix::net::sendmsg(
        fd,
        &iov,
        &mut control,
        SendFlags::NOSIGNAL | SendFlags::DONTWAIT,
    )?;
    Ok(())
}

#[cfg(test)]
mod tests;
