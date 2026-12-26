//! The activity manager: Android's system-server role for components across apps, kept in
//! the broker because only the broker is trusted. Apps call it as handle 0 (Android's context
//! manager) with synchronous or one-way transactions whose parcels the broker reads
//! (`parcel`); it calls apps back with one-way transactions, stamped with the system uid, on
//! the binders apps hand it: each process's application thread ([`ATTACH`]), service
//! connections, broadcast receivers, result receivers.
//!
//! Requests carry an intent as its matchable summary followed by the app's own `Intent`
//! parcel, always last: the broker resolves the summary against the installed packages'
//! component indexes (`packages`) and forwards summary and parcel to the target untouched
//! ([`Payload`]); the target's framework takes the action, data, type, categories and
//! component from the summary, so a sender can't show the broker one intent and the target
//! another.
//!
//! Processes: an app process attaches when it first hosts or uses cross-app components. Work
//! for a process that isn't attached waits in its queue while the broker starts it
//! (`droiduin run --background [--process <name>] <pkg>`: no window, no launcher activity,
//! sandboxed as any run; a running app gets it as a launch message, and the process attaches,
//! again if it was attached to a broker that is gone). A background process exits when
//! it is idle (no started or bound service, provider another process holds, receiver,
//! activity or call in progress), after asking the broker ([`DETACH`]), which refuses while
//! work for it is under way, so nothing sent to it is lost. Starts that don't attach within
//! [`START_TIMEOUT`] fail their work. Bindings and provider references from another of the
//! package's processes keep a process only while that one is busy, as Android ranks a
//! process by its clients: a process refused only for such bindings
//! is idle ([`Proc::idle`]), and bindings from idle processes don't count, so two processes
//! of one app bound to each other don't keep each other. A process that exits so leaves its
//! clients' bindings disconnected; they bind again once their process is busy.
//!
//! A package's services and providers that declare an `android:process` of their own run in
//! that process (`Index::processes`), which attaches under its name; everything else runs in
//! the main process. Each has its own entry ([`proc_key`]), and a package's own requests for
//! a service or provider of another of its processes come here like another app's.
//!
//! An `android:isolatedProcess` service runs in an isolated process of its own per instance
//! (the component and `bindIsolatedService`'s instance name, [`isolated_key`]), as AOSP's
//! ActiveServices: the broker gives each one an isolated uid when it starts it
//! (`run --background --isolated <uid> <name>`, [`FIRST_ISOLATED_UID`]..), accepts a
//! connection of that uid only for that package while the process is expected (its HELLO,
//! [`Broker::am_isolated_expected`]), and keys the process by it when it attaches. An
//! isolated process reaches nothing but what it was handed: of the activity manager only
//! attaching, detaching and publishing its service ([`isolated_may_call`]), no named
//! services, and no permissions (its uid is no package's). Once its service has no binding
//! left, it detaches and exits like any idle process, and its uid is free again.
//!
//! A process started for a connection's request (an activity start, a service start or bind,
//! a provider, an account session, a `PendingIntent` sent) gets that connection's display
//! environment (its HELLO), so its window opens where the caller renders: a cage's socket
//! for a caller in a cage, and no display for a headless caller, whose targets run headless
//! too. Starts no connection asked for (a manifest receiver's broadcast, a restart) get the
//! broker's default: the display of the latest connection that had one, which is the user's
//! session for the user's prefix and nothing for a test that runs only headless apps; never
//! the display the broker itself inherited (from systemd, or from whichever app started it).
//!
//! Requests are up to 1 MB (Android's binder buffer); larger than a socket message they come
//! as a memfd, and deliveries that large go out the same way.
//!
//! The parts: `services` (start, stop, bind), `broadcasts` (registered and manifest
//! receivers, ordered results), `providers` (content providers and URI grants),
//! `activities` (starts and results across apps, binder owners), `background` (which apps
//! may start activities now), `pending` (`PendingIntent` records), `alarms` (the alarm
//! manager), `standby` (App Standby and the user's background restriction: which apps'
//! alarms go off now, and which background starts are refused), `crashes` (processes that
//! keep crashing: no restarts, no background starts), `accounts` (the account manager),
//! `observers` (content observers across apps).

mod accounts;
mod activities;
pub(crate) mod alarms;
mod background;
mod broadcasts;
mod cached;
mod crashes;
mod observers;
mod packages;
mod pending;
mod providers;
mod services;
mod standby;
pub(crate) mod time;

use std::{
    collections::{HashMap, VecDeque},
    os::fd::OwnedFd,
    path::PathBuf,
    process::{Command, Stdio},
    time::{Duration, Instant},
};

use prefix::Prefix;
use system::accounts::{
    ACCOUNT_ADD, ACCOUNT_CHOSEN, ACCOUNT_GRANT, ACCOUNT_READ, ACCOUNT_REMOVE, ACCOUNT_RENAME,
    ACCOUNT_SESSION, ACCOUNT_VISIBILITIES, ACCOUNT_WRITE, ACCOUNTS_CHOOSABLE, ACCOUNTS_GET,
    AUTHENTICATORS, TOKEN_INVALIDATE,
};
use system::am::{
    BOOT_COMPLETED, FIRST_ISOLATED_UID, FORCE_STOP, LAST_ISOLATED_UID, NOTIFY_CHANGE,
    PACKAGE_REPLACED, REGISTER_OBSERVER, SET_COMPONENT_STATES, UNREGISTER_OBSERVER, is_isolated,
};
use system::parcel;
use system::{
    index::{Component, Kind},
    intent::Intent,
    protocol::{self, Frame, Header, Object},
};

use self::{
    packages::{Package, Packages, SYSTEM_UID},
    parcel::{Reader, Writer},
};
use super::{Broker, Id, Refusal, table::Table};

// Calls to the activity manager (handle 0), and the reply statuses in the parcel (beside the
// frame status, which stays OK): `system::am`, shared with the host's own client.
pub(crate) use system::am::{
    ACTIVITY_RESULT, ATTACH, BIND_SERVICE, BINDER_OWNER, BROADCAST, CHECK_PERMISSION,
    CHECK_PROVIDER, DETACH, FINISH_RECEIVER, GET_PROVIDER, GRANT_URI, PENDING_CANCEL, PENDING_INFO,
    PENDING_REGISTER, PENDING_SEND, PUBLISH_PROVIDER, PUBLISH_SERVICE, REGISTER_RECEIVER,
    RELEASE_PROVIDER, REVOKE_URI, START_ACTIVITY, START_SERVICE, STOP_SERVICE, UNBIND_SERVICE,
    UNREGISTER_RECEIVER,
};
use system::am::{
    CHECK_OP, RESULT_DENIED, RESULT_FAILED, RESULT_NOT_FOUND, RESULT_OK, write_intent,
    write_intent_parcel,
};
// 25 to 34 and 38 to 40: the account manager's (`system::accounts`); 35: providers'
// `RELEASE_PROVIDER`; 36 and 37: `background`'s; 41: `SET_COMPONENT_STATES` (package
// restrictions, `packages`); 42 to 44: `observers`'; 45 to 47: `alarms`'; 48:
// `BOOT_COMPLETED` (`broadcasts`); 49: `FORCE_STOP`; 50: `PACKAGE_REPLACED` (`broadcasts`).

// Calls from it: to an application thread...
const SCHEDULE_START_SERVICE: u32 = 1;
const SCHEDULE_STOP_SERVICE: u32 = 2;
const SCHEDULE_BIND_SERVICE: u32 = 3;
const SCHEDULE_UNBIND_SERVICE: u32 = 4;
const SCHEDULE_RECEIVER: u32 = 5;
const SCHEDULE_GET_PROVIDER: u32 = 6;
const SCHEDULE_ACTIVITY: u32 = 7;
const SCHEDULE_SEND_PENDING: u32 = 8;
const SCHEDULE_ACCOUNT_SESSION: u32 = 9;
const SCHEDULE_PROVIDERS_RELEASED: u32 = 10;
/// Evicted from the cache (`cached`): exit once idle.
const SCHEDULE_EXIT: u32 = 11;
/// `SCHEDULE_TIME_ZONE(id)`: the system's time zone changed (`time`).
const SCHEDULE_TIME_ZONE: u32 = 12;
// ...to a service connection, a registered receiver, a result receiver.
const CONNECTED: u32 = 1;
const DISCONNECTED: u32 = 2;
/// The binding is gone for good (`onBindingDied`): its service's process is a bad one
/// (`crashes`).
const BINDING_DIED: u32 = 3;
const PERFORM_RECEIVE: u32 = 1;
const SEND_RESULT: u32 = 1;

/// The framework directory `droiduin run` exports to what it starts.
const FRAMEWORK_ENV: &str = "DROIDUIN_FRAMEWORK";
/// The variables that name a display (and its X authority): what a start with no display drops.
const DISPLAY_VARS: [&str; 3] = ["WAYLAND_DISPLAY", "DISPLAY", "XAUTHORITY"];
/// How long a started process has to attach.
const START_TIMEOUT: Duration = Duration::from_secs(60);

/// An object of a kept request: a node the broker holds a reference on, a descriptor (its
/// index in the payload's descriptors), or nothing (an entry the broker consumed).
#[derive(Clone, Copy)]
enum Held {
    Node(Id),
    Fd(u64),
    Null,
}

/// The intent part of a request, kept to be delivered later or to several apps: its bytes
/// (summary, then the app's Intent parcel), every object entry of the request (those the
/// broker consumed as null, so indices in the bytes stay right), and its descriptors.
pub(crate) struct Payload {
    data: Vec<u8>,
    objects: Vec<Held>,
    fds: Vec<OwnedFd>,
}

/// One call to an application thread, waiting for its process to attach.
struct Outgoing {
    code: u32,
    data: Vec<u8>,
    payload: Option<Payload>,
    /// The binding a [`SCHEDULE_BIND_SERVICE`] is for (dropped if it is unbound first).
    binding: Option<Id>,
    /// For a [`SCHEDULE_ACTIVITY`]: the caller's Wayland socket, which a process with no
    /// display of its own gets a connection to ([`Broker::am_call_thread`]).
    display: Option<PathBuf>,
}

/// The key in [`Am::procs`] of the process component `c` of package `p` runs in: the package
/// for its main process, `<package>/<process name>` for another of its processes.
fn proc_key(p: &Package, c: &Component) -> String {
    match p.index.processes(&p.name).contains(&c.process.as_str()) {
        true => format!("{}/{}", p.name, c.process),
        false => p.name.clone(),
    }
}

/// A process key's package and, for a process other than the main one, its name.
fn key_parts(key: &str) -> (&str, Option<&str>) {
    match key.split_once('/') {
        Some((package, process)) => (package, Some(process)),
        None => (key, None),
    }
}

/// The key in [`Am::procs`] of the isolated process of service `class` of `package` for
/// instance name `instance` (empty for a plain `bindService`): `<package>//<class>/<instance>`
/// (a process name never starts with `/`).
fn isolated_key(package: &str, class: &str, instance: &str) -> String {
    format!("{package}//{class}/{instance}")
}

/// An isolated process key's service class and instance name.
fn isolated_parts(key: &str) -> Option<(&str, &str)> {
    key_parts(key).1?.strip_prefix('/')?.split_once('/')
}

/// Whether an isolated process may make activity manager call `code` (see the module docs).
fn isolated_may_call(code: u32) -> bool {
    matches!(code, ATTACH | DETACH | PUBLISH_SERVICE)
}

/// One of a package's processes, as far as the activity manager knows.
#[derive(Default)]
struct Proc {
    /// The attached connection and its application thread.
    conn: Option<Id>,
    thread: Option<Id>,
    /// When the start the broker made must have attached by.
    deadline: Option<Instant>,
    /// It said it is exiting: new work waits for the next process.
    detaching: bool,
    /// It asked to exit and only bindings from the package's busy processes kept it: its own
    /// bindings don't keep the others (see the module docs).
    idle: bool,
    queue: VecDeque<Outgoing>,
    /// Its published providers by authority.
    providers: HashMap<String, Id>,
    /// An isolated process's uid, given when the broker started it.
    uid: Option<u32>,
    /// Cached (`cached`) until then.
    cached: Option<Instant>,
    /// It said it is crashing ([`crashes::APP_CRASHED`]): its death is a crash.
    crashing: bool,
}

pub(crate) struct Am {
    packages: Packages,
    /// The `droiduin` executable that starts apps.
    droiduin: Option<PathBuf>,
    /// By process key ([`proc_key`]).
    procs: HashMap<String, Proc>,
    bindings: Table<services::Binding>,
    receivers: Table<broadcasts::Registered>,
    broadcasts: Table<broadcasts::Broadcast>,
    observers: Table<observers::Observer>,
    provider_waits: Table<providers::Wait>,
    provider_refs: Vec<providers::Ref>,
    grants: Vec<providers::Grant>,
    results: Table<activities::ResultTo>,
    pending: Table<pending::Record>,
    alarms: alarms::Alarms,
    standby: standby::Standby,
    time: time::Time,
    accounts: accounts::Accounts,
    crashes: crashes::Crashes,
    /// When each package's domains were last sent for a check ([`Broker::am_check_links`]).
    link_checks: HashMap<String, Instant>,
    /// Each connection's process as its framework reported it (`background`).
    shown: HashMap<Id, background::Shown>,
    /// How display connections are made, per display socket and package, kept while the
    /// broker runs (their security contexts with them).
    displays: HashMap<(PathBuf, String), Display>,
}

impl Am {
    pub fn new(prefix: Option<Prefix>, droiduin: Option<PathBuf>) -> Am {
        Am {
            packages: Packages::new(prefix),
            droiduin,
            procs: HashMap::new(),
            bindings: Table::new(),
            receivers: Table::new(),
            broadcasts: Table::new(),
            observers: Table::new(),
            provider_waits: Table::new(),
            provider_refs: Vec::new(),
            grants: Vec::new(),
            results: Table::new(),
            pending: Table::new(),
            alarms: alarms::Alarms::default(),
            standby: standby::Standby::default(),
            time: time::Time::default(),
            accounts: accounts::Accounts::new(),
            crashes: crashes::Crashes::default(),
            link_checks: HashMap::new(),
            shown: HashMap::new(),
            displays: HashMap::new(),
        }
    }

    /// Installs `packages` (name, uid, index), in place of a prefix's (tests).
    #[cfg(test)]
    pub fn install(&mut self, packages: Vec<(&str, u32, system::index::Index)>) {
        let all = packages
            .into_iter()
            .map(|(n, uid, i)| Package::of(n, uid, i, &[]));
        self.packages = Packages::of(all.collect());
    }

    /// Whether installed package `from` sees `to` (tests).
    #[cfg(test)]
    pub fn sees(&self, from: &str, to: &str) -> bool {
        self.packages.sees(from, to)
    }

    /// The processes it started that haven't attached yet, sorted (tests).
    #[cfg(test)]
    pub fn starting(&self) -> Vec<String> {
        let procs = self.procs.iter().filter(|(_, p)| p.deadline.is_some());
        let mut keys: Vec<String> = procs.map(|(k, _)| k.clone()).collect();
        keys.sort();
        keys
    }

    /// Whether it waits for something with no app connected: a process it started, or an
    /// alarm (`alarms`).
    pub fn waiting(&self) -> bool {
        self.procs.values().any(|p| p.deadline.is_some()) || self.alarms.any()
    }

    /// The next time [`Broker::am_expire`] has work.
    pub fn deadline(&self) -> Option<Instant> {
        let starts = self.procs.values().filter_map(|p| p.deadline.or(p.cached));
        let receivers = self.broadcasts.iter().filter_map(|(_, b)| b.deadline);
        let bindings = self.bindings.iter().filter_map(|(_, b)| b.again);
        starts.chain(receivers).chain(bindings).min()
    }
}

/// What keeps a process that asks to exit ([`Broker::am_busy`]).
#[derive(Clone, Copy, PartialEq, Eq)]
enum Busy {
    No,
    /// Only bindings from the package's processes that aren't idle.
    Package,
    Yes,
}

/// A request's caller: its connection and identity.
#[derive(Clone)]
pub(crate) struct Caller {
    conn: Id,
    uid: u32,
    package: String,
}

impl Broker {
    /// A transaction to handle 0: a call to the activity manager.
    pub(super) fn am_call(
        &mut self,
        from: Id,
        frame: &Frame,
        fds: &mut Vec<OwnedFd>,
    ) -> Result<(), Refusal> {
        let h = frame.header;
        if h.flags & protocol::FLAG_DATA_IN_FD == 0 {
            return self.am_request(from, frame, fds);
        }
        // The data is the last descriptor (`Frame::parse` checked it is there); its length
        // is bounded by `protocol::MAX_DATA`.
        let mut data = Vec::new();
        let read = match fds.pop() {
            Some(fd) => system::client::read_data_fd(&fd, h.data_len as usize, &mut data),
            None => Err(std::io::ErrorKind::InvalidData.into()),
        };
        if read.is_err() {
            if h.flags & protocol::FLAG_ONEWAY == 0 {
                self.result(from, h.txn, protocol::BAD_FRAME, None, &[]);
            }
            return Ok(());
        }
        let inline = Frame {
            header: Header {
                flags: h.flags & !protocol::FLAG_DATA_IN_FD,
                ..h
            },
            objects: frame.objects,
            data: &data,
        };
        self.am_request(from, &inline, fds)
    }

    fn am_request(
        &mut self,
        from: Id,
        frame: &Frame,
        fds: &mut Vec<OwnedFd>,
    ) -> Result<(), Refusal> {
        let h = frame.header;
        let oneway = h.flags & protocol::FLAG_ONEWAY != 0;
        let Some(c) = self.conns.get(from) else {
            return Ok(());
        };
        let caller = Caller {
            conn: from,
            uid: c.uid,
            package: c.package.clone(),
        };
        self.am.packages.refresh();
        if is_isolated(caller.uid) && !isolated_may_call(h.code) {
            if !oneway {
                let denied = Writer::new().int(RESULT_DENIED).data.clone();
                self.result(from, h.txn, protocol::OK, None, &denied);
            }
            return Ok(());
        }
        let mut r = Reader::new(frame.data);
        let reply = match h.code {
            ATTACH => self.am_attach(&caller, frame, &mut r),
            DETACH => Some(self.am_detach(caller.conn, &mut r)),
            START_SERVICE => self.am_start_service(&caller, frame, &mut r, fds),
            STOP_SERVICE => self.am_stop_service(&caller, frame, &mut r, fds),
            BIND_SERVICE => self.am_bind_service(&caller, frame, &mut r, fds),
            UNBIND_SERVICE => self.am_unbind_service(&caller, frame, &mut r),
            PUBLISH_SERVICE => self.am_publish_service(&caller, frame, &mut r),
            REGISTER_RECEIVER => self.am_register_receiver(&caller, frame, &mut r),
            UNREGISTER_RECEIVER => self.am_unregister_receiver(&caller, frame, &mut r),
            BROADCAST => self.am_broadcast(&caller, frame, &mut r, fds),
            FINISH_RECEIVER => self.am_finish_receiver(&caller, &mut r),
            GET_PROVIDER => return self.am_get_provider(&caller, h.txn, &mut r),
            PUBLISH_PROVIDER => self.am_publish_provider(&caller, frame, &mut r),
            RELEASE_PROVIDER => self.am_release_provider(&caller, &mut r),
            CHECK_PROVIDER => self.am_check_provider(&caller, &mut r),
            GRANT_URI => self.am_grant_uri(&caller, &mut r),
            REVOKE_URI => self.am_revoke_uri(&caller, &mut r),
            START_ACTIVITY => self.am_start_activity(&caller, frame, &mut r, fds),
            ACTIVITY_RESULT => self.am_activity_result(&caller, frame, &mut r, fds),
            CHECK_PERMISSION => self.am_check_permission(&mut r),
            CHECK_OP => self.am_check_op(&caller, &mut r),
            BINDER_OWNER => return self.am_binder_owner(&caller, h.txn, frame, &mut r),
            PENDING_REGISTER => {
                return self.am_pending_register(&caller, h.txn, frame, &mut r, fds);
            }
            PENDING_SEND => self.am_pending_send(&caller, frame, &mut r, fds),
            PENDING_INFO => self.am_pending_info(&caller, frame, &mut r),
            PENDING_CANCEL => self.am_pending_cancel(&caller, frame, &mut r),
            ACCOUNTS_GET => self.am_accounts_get(&caller, &mut r),
            ACCOUNT_ADD => self.am_account_add(&caller, &mut r),
            ACCOUNT_REMOVE => self.am_account_remove(&caller, &mut r),
            ACCOUNT_RENAME => self.am_account_rename(&caller, &mut r),
            ACCOUNT_READ => self.am_account_read(&caller, &mut r),
            ACCOUNT_WRITE => self.am_account_write(&caller, &mut r),
            TOKEN_INVALIDATE => self.am_token_invalidate(&mut r),
            ACCOUNT_VISIBILITIES => self.am_account_visibilities(&caller, &mut r),
            AUTHENTICATORS => self.am_authenticators(),
            ACCOUNT_SESSION => self.am_account_session(&caller, frame, &mut r, fds),
            ACCOUNTS_CHOOSABLE => self.am_accounts_choosable(&caller, &mut r),
            ACCOUNT_CHOSEN => self.am_account_chosen(&caller, &mut r),
            ACCOUNT_GRANT => self.am_account_grant(&caller, &mut r),
            background::VISIBILITY => self.am_visibility(&caller, &mut r),
            background::MAY_START_ACTIVITY => self.am_may_start_activity(&caller, &mut r),
            SET_COMPONENT_STATES => self.am_set_component_states(&caller, &mut r),
            REGISTER_OBSERVER => self.am_register_observer(&caller, frame, &mut r),
            UNREGISTER_OBSERVER => self.am_unregister_observer(&caller, frame, &mut r),
            NOTIFY_CHANGE => self.am_notify_change(&caller, &mut r),
            alarms::ALARM_SET => self.am_alarm_set(&caller, frame, &mut r),
            alarms::ALARM_CANCEL => self.am_alarm_cancel(&caller, frame, &mut r),
            alarms::NEXT_ALARM_CLOCK => {
                self.am_next_alarm_clock(&caller, h.txn);
                return Ok(());
            }
            BOOT_COMPLETED => Some(self.am_boot_completed(&caller)),
            FORCE_STOP => self.am_force_stop(&caller, &mut r),
            PACKAGE_REPLACED => self.am_package_replaced(&caller, &mut r),
            crashes::APP_CRASHED => self.am_app_crashed(&caller),
            _ => None,
        };
        if oneway {
            return Ok(());
        }
        match reply {
            Some(data) => self.result(from, h.txn, protocol::OK, None, &data),
            None => self.result(from, h.txn, protocol::BAD_FRAME, None, &[]),
        }
        Ok(())
    }

    /// The node of object entry `index` of `frame` from `from`: its own binder (made on first
    /// use) or a handle it holds. No reference is taken.
    fn am_node(&mut self, from: Id, frame: &Frame, index: Option<usize>) -> Option<Id> {
        let o = frame.objects().nth(index?)?;
        match o.kind {
            protocol::BINDER => {
                let node = self.own_node(from, o.value);
                if let Some(n) = self.nodes.get_mut(node) {
                    n.sends = n.sends.wrapping_add(1);
                }
                Some(node)
            }
            protocol::HANDLE => self.handle_node(from, o.value as u32),
            _ => None,
        }
    }

    /// Takes a reference on `node` for the activity manager.
    fn am_hold(&mut self, node: Id) {
        if let Some(n) = self.nodes.get_mut(node) {
            n.refs += 1;
        }
    }

    /// Frees `node` if it was made for a request and nothing holds it.
    fn am_drop_unheld(&mut self, node: Id) {
        if self.nodes.get(node).is_some_and(|n| n.refs == 0) {
            self.free_node(node);
        }
    }

    /// Keeps the rest of `frame`'s data from `r`'s position (an intent summary and parcel)
    /// with every object entry but `consumed`, and its descriptors.
    fn am_payload(
        &mut self,
        from: Id,
        frame: &Frame,
        at: usize,
        consumed: &[usize],
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Payload> {
        let data = frame.data.get(at..)?.to_vec();
        let mut objects = Vec::with_capacity(frame.header.objects as usize);
        for (i, o) in frame.objects().enumerate() {
            if consumed.contains(&i) {
                objects.push(Held::Null);
                continue;
            }
            objects.push(match o.kind {
                protocol::FD => Held::Fd(o.value),
                _ => match self.am_node(from, frame, Some(i)) {
                    Some(node) => {
                        self.am_hold(node);
                        Held::Node(node)
                    }
                    None => Held::Null,
                },
            });
        }
        Some(Payload {
            data,
            objects,
            fds: std::mem::take(fds),
        })
    }

    /// A copy of `p` for one more delivery (descriptors duplicated, nodes referenced again).
    fn am_copy(&mut self, p: &Payload) -> Payload {
        for o in &p.objects {
            if let Held::Node(n) = o {
                self.am_hold(*n);
            }
        }
        Payload {
            data: p.data.clone(),
            objects: p.objects.clone(),
            fds: p.fds.iter().filter_map(|f| f.try_clone().ok()).collect(),
        }
    }

    /// Drops what `p` holds.
    fn am_release(&mut self, p: Payload) {
        for o in p.objects {
            if let Held::Node(n) = o {
                self.unref(n);
            }
        }
    }

    /// Sends a one-way call `code` from the system to `node` (a binder of `to`): `head`, then
    /// the payload's bytes, with `head_objects` (entries 0.., for calls without a payload,
    /// whose own entries count from 0) or the payload's objects.
    fn am_send(
        &mut self,
        to: Id,
        node: Id,
        code: u32,
        head: &[u8],
        head_objects: &[Id],
        payload: Option<Payload>,
    ) {
        let Some(cookie) = self
            .nodes
            .get(node)
            .filter(|n| n.owner == Some(to))
            .map(|n| n.cookie)
        else {
            if crate::verbose() {
                eprintln!("I/droiduin-system: call {code} dropped: its binder is gone");
            }
            if let Some(p) = payload {
                self.am_release(p);
            }
            return;
        };
        let mut objects = Vec::new();
        for &n in head_objects {
            objects.push(self.object_for(to, n));
        }
        let mut data = head.to_vec();
        let mut fds = Vec::new();
        // The payload's references go after the delivery is sent: a binder going back to its
        // own process has no handle there, so releasing it first would tell the owner to drop
        // it before the delivery naming it arrives.
        let mut release = Vec::new();
        if let Some(p) = payload {
            data.extend_from_slice(&p.data);
            for o in &p.objects {
                objects.push(match *o {
                    Held::Node(n) => self.object_for(to, n),
                    Held::Fd(i) => Object {
                        kind: protocol::FD,
                        value: i,
                    },
                    Held::Null => Object {
                        kind: protocol::HANDLE,
                        value: 0,
                    },
                });
            }
            fds = p.fds.into_iter().collect();
            release.extend(p.objects.into_iter().filter_map(|o| match o {
                Held::Node(n) => Some(n),
                _ => None,
            }));
        }
        self.objects = objects;
        let header = Header {
            kind: protocol::TRANSACTION,
            flags: protocol::FLAG_ONEWAY,
            data_len: data.len() as u32,
            objects: self.objects.len() as u16,
            fds: fds.len() as u16,
            code,
            uid: SYSTEM_UID,
            aux: cookie,
            ..Header::default()
        };
        self.send_header(to, header, &data, &mut fds);
        for n in release {
            self.unref(n);
        }
    }

    /// Calls the application thread of process `key` now if it is attached, else queues the
    /// call and starts the process in the background.
    /// A start it makes is one the system makes on its own (`crashes`: a broadcast's).
    fn am_schedule(&mut self, key: &str, out: Outgoing) {
        self.am_schedule_with(key, out, None, true);
    }

    /// [`Broker::am_schedule`] for connection `caller`: a process it starts gets the caller's
    /// display environment.
    /// A start it makes is one `caller` asked for (`crashes`).
    fn am_schedule_for(&mut self, key: &str, out: Outgoing, caller: Id) {
        let env = self.am_display_env(caller);
        self.am_schedule_with(key, out, env, false);
    }

    /// [`Broker::am_schedule_for`] for work the system does on its own for `caller` (a
    /// binding's restart): a start it makes is a background one (`crashes`).
    fn am_schedule_again(&mut self, key: &str, out: Outgoing, caller: Id) {
        let env = self.am_display_env(caller);
        self.am_schedule_with(key, out, env, true);
    }

    /// [`Broker::am_schedule`], starting the process with display environment `env` (the
    /// broker's default when `None`) when it doesn't run; `background` for a start nobody
    /// asked for (`crashes`).
    fn am_schedule_with(
        &mut self,
        key: &str,
        out: Outgoing,
        env: Option<Vec<(String, String)>>,
        background: bool,
    ) {
        let proc = self.am.procs.entry(key.to_owned()).or_default();
        if let (Some(conn), Some(thread), false) = (proc.conn, proc.thread, proc.detaching) {
            self.am.packages.unstop(key_parts(key).0);
            self.am_active(key);
            self.am_call_thread(conn, thread, out);
            return;
        }
        proc.queue.push_back(out);
        if proc.conn.is_none() && proc.deadline.is_none() {
            self.am_start_process(key, env.as_deref(), background);
        }
    }

    /// Sends queued call `out` to application thread `thread` of process connection `conn`.
    /// A [`SCHEDULE_ACTIVITY`] ends with a descriptor entry (null for none): a new connection
    /// to the caller's Wayland display when `conn` has no display of its own (it was started
    /// headless, before any caller with a display), for its framework to connect with when it
    /// opens the window (Android shows an activity whatever started its process).
    fn am_call_thread(&mut self, conn: Id, thread: Id, mut out: Outgoing) {
        if out.code == SCHEDULE_ACTIVITY
            && let Some(p) = &mut out.payload
        {
            let has_display = self
                .conns
                .get(conn)
                .is_some_and(|c| system::client::wayland_socket(&c.env).is_some());
            let socket = out.display.clone().filter(|_| !has_display);
            let package = self.conns.get(conn).map(|c| c.package.clone());
            let fd = socket.and_then(|s| {
                self.am_display_connection(&s, package.as_deref().unwrap_or_default())
                    .inspect_err(|e| {
                        eprintln!("W/droiduin-system: no display for an activity start: {e}")
                    })
                    .ok()
            });
            let mut w = Writer::new();
            match fd {
                Some(fd) => {
                    w.object(Some(p.objects.len()));
                    p.objects.push(Held::Fd(p.fds.len() as u64));
                    p.fds.push(fd);
                }
                None => {
                    w.object(None);
                }
            }
            p.data.extend_from_slice(&w.data);
        }
        self.am_send(conn, thread, out.code, &out.data, &[], out.payload);
    }

    /// The display environment for a start connection `conn` asked for: its own, display or
    /// none (see the module doc); `None` once it is gone.
    fn am_display_env(&self, conn: Id) -> Option<Vec<(String, String)>> {
        self.conns.get(conn).map(|c| c.env.clone())
    }

    /// Checks `package`'s due App Link domains again (`droiduin verify-links`, in the
    /// background, at most once per [`system::domains::RETRY_NO_ANSWER`], its warnings to
    /// the broker's log): the next link to them sees the result.
    pub(super) fn am_check_links(&mut self, package: &str) {
        let now = Instant::now();
        let every = Duration::from_secs(system::domains::RETRY_NO_ANSWER);
        if self
            .am
            .link_checks
            .get(package)
            .is_some_and(|t| now.duration_since(*t) < every)
        {
            return;
        }
        let Some(droiduin) = &self.am.droiduin else {
            return;
        };
        self.am.link_checks.insert(package.to_owned(), now);
        let started = Command::new(droiduin)
            .args(["verify-links", package])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .spawn();
        match started {
            // Reaped by the kernel: the broker ignores SIGCHLD (`main`).
            Ok(child) => drop(child),
            Err(e) => eprintln!("W/droiduin-system: no link check for {package}: {e}"),
        }
    }

    /// Starts process `key` in the background (see the module doc), with display environment
    /// `env`, else the broker's default; not for background work of an app whose background
    /// activity the user restricted (`standby`), nor, for a start nobody asked for
    /// (`background`), of a bad process (`crashes`): its queued work then fails.
    fn am_start_process(&mut self, key: &str, env: Option<&[(String, String)]>, background: bool) {
        if !self.am_crashes_may_start(key, background) {
            self.am_fail_queue(key);
            return;
        }
        if self.am_background_start_blocked(key) {
            eprintln!(
                "W/droiduin-system: {key} not started: its background activity is restricted"
            );
            self.am_fail_queue(key);
            return;
        }
        let (package, process) = key_parts(key);
        // Used explicitly, or reached by a broadcast: no longer stopped, as AOSP's
        // ActiveServices, ContentProviderHelper and BroadcastQueue clear it.
        self.am.packages.unstop(package);
        let isolated = match isolated_parts(key) {
            Some((class, instance)) => {
                match self.am_isolated_start(key, package, class, instance) {
                    Some(start) => Some(start),
                    None => {
                        eprintln!("W/droiduin-system: {key} not started: no isolated uid is free");
                        self.am_fail_queue(key);
                        return;
                    }
                }
            }
            None => None,
        };
        let started = self.am.droiduin.as_ref().map(|droiduin| {
            let mut command = Command::new(droiduin);
            let (removed, set) = start_env(env, &self.display);
            for name in removed {
                command.env_remove(name);
            }
            command.envs(set.iter().map(|(k, v)| (k, v)));
            command.args(["run", "--log", "--background"]);
            match (&isolated, process) {
                (Some((uid, name)), _) => {
                    command.args(["--isolated", &uid.to_string(), name]);
                }
                (None, Some(process)) => {
                    command.args(["--process", process]);
                }
                (None, None) => {}
            }
            // The framework the apps of this broker run with (`droiduin run` exports it, and
            // the broker inherits it from the app that started it); else the prefix's.
            if let Some(framework) = std::env::var_os(FRAMEWORK_ENV).filter(|f| !f.is_empty()) {
                command.arg("--framework").arg(framework);
            }
            command
                .arg(package)
                .stdin(Stdio::null())
                .stdout(Stdio::null())
                .stderr(Stdio::null());
            // SAFETY: only async-signal-safe calls (setsid, signal) between fork and exec.
            unsafe {
                command.pre_exec(|| {
                    libc::setsid();
                    // The broker ignores SIGCHLD (its children reap themselves); the app's
                    // processes wait for theirs.
                    libc::signal(libc::SIGCHLD, libc::SIG_DFL);
                    Ok(())
                });
            }
            command.spawn()
        });
        match started {
            Some(Ok(child)) => {
                // Reaped by the kernel: the broker ignores SIGCHLD (`main`).
                drop(child);
                if let Some(p) = self.am.procs.get_mut(key) {
                    p.deadline = Some(Instant::now() + START_TIMEOUT);
                }
                if crate::verbose() {
                    eprintln!("I/droiduin-system: starting {key}");
                }
            }
            other => {
                let why = match other {
                    Some(Err(e)) => e.to_string(),
                    _ => "no droiduin executable".to_owned(),
                };
                eprintln!("W/droiduin-system: {key} not started: {why}");
                self.am_fail_queue(key);
            }
        }
    }

    /// Readies the start of isolated process `key` (service `class` of `package`, instance
    /// `instance`): gives it a free isolated uid; the uid and the process's name
    /// (`<process>:<class>:<instance>` as AOSP names it, `<process>` with no instance).
    /// `None` when every isolated uid is taken.
    fn am_isolated_start(
        &mut self,
        key: &str,
        package: &str,
        class: &str,
        instance: &str,
    ) -> Option<(u32, String)> {
        let taken: Vec<u32> = self.am.procs.values().filter_map(|p| p.uid).collect();
        let uid = (FIRST_ISOLATED_UID..=LAST_ISOLATED_UID).find(|u| !taken.contains(u))?;
        let process = self
            .am
            .packages
            .get(package)
            .and_then(|p| p.index.component(Kind::Service, class))
            .map_or(package, |c| c.process.as_str());
        let name = match instance.is_empty() {
            true => process.to_owned(),
            false => format!("{process}:{class}:{instance}"),
        };
        self.am.procs.get_mut(key)?.uid = Some(uid);
        Some((uid, name))
    }

    /// Whether a connection of isolated `uid` for `package` is one the broker waits for: the
    /// uid of an isolated process of that package it started that has no connection yet.
    pub(super) fn am_isolated_expected(&self, uid: u32, package: &str) -> bool {
        self.am
            .procs
            .iter()
            .any(|(key, p)| p.uid == Some(uid) && p.conn.is_none() && key_parts(key).0 == package)
    }

    /// `ATTACH(application thread, process name)`: the caller's process takes work for
    /// others; the name is null for the package's main process. A process attached already
    /// (to a broker before this one, as far as it knows) attaches again.
    fn am_attach(&mut self, caller: &Caller, frame: &Frame, r: &mut Reader) -> Option<Vec<u8>> {
        let node = self.am_node(caller.conn, frame, r.object()?)?;
        let name = r.string().flatten();
        let isolated = is_isolated(caller.uid).then(|| {
            let mut procs = self.am.procs.iter();
            procs.find_map(|(key, p)| (p.uid == Some(caller.uid)).then(|| key.clone()))
        });
        let key = match (isolated, name) {
            (Some(key), _) => key,
            (None, None) => Some(caller.package.clone()),
            (None, Some(process)) => self
                .am
                .packages
                .get(&caller.package)
                .filter(|p| p.index.processes(&p.name).contains(&process.as_str()))
                .map(|p| format!("{}/{process}", p.name)),
        };
        let Some(key) = key else {
            self.am_drop_unheld(node);
            return Some(Writer::new().int(RESULT_FAILED).data.clone());
        };
        self.am_hold(node);
        // A process the broker didn't start (the user launched it, or it attaches to a new
        // broker); not one attached already, which attaches again.
        let known = self
            .am
            .procs
            .get(&key)
            .is_some_and(|p| p.deadline.is_some() || p.conn.is_some());
        if !known {
            self.am_crashes_started(&key);
        }
        let proc = self.am.procs.entry(key.clone()).or_default();
        let old = proc.thread.replace(node);
        proc.conn = Some(caller.conn);
        proc.deadline = None;
        proc.detaching = false;
        proc.idle = false;
        proc.cached = None;
        proc.crashing = false;
        if let Some(old) = old {
            self.unref(old);
        }
        self.am_results_attached(&key, caller.conn);
        let queue = self
            .am
            .procs
            .get_mut(&key)
            .map(|p| std::mem::take(&mut p.queue))
            .unwrap_or_default();
        for out in queue {
            self.am_call_thread(caller.conn, node, out);
        }
        Some(Writer::new().int(RESULT_OK).data.clone())
    }

    /// `DETACH(mode)`: with [`DETACH_IDLE`](cached::DETACH_IDLE), the caller's process wants
    /// to exit, nothing of its own running; [`DETACH_CACHED`](cached::DETACH_CACHED) when it
    /// is to stay cached instead (`cached`), [`DETACH_GRANTED`](cached::DETACH_GRANTED) when it
    /// may exit (nothing is under way for it), [`DETACH_STAY`](cached::DETACH_STAY) when it
    /// must stay. [`DETACH_EXIT`](cached::DETACH_EXIT), after an eviction, is the same but for
    /// the cache. With [`DETACH_BUSY`](cached::DETACH_BUSY), it is busy again after it asked
    /// (see [`Proc::idle`]).
    fn am_detach(&mut self, conn: Id, r: &mut Reader) -> Vec<u8> {
        let mode = r.int().unwrap_or(cached::DETACH_IDLE);
        let reply = |s: i32| Writer::new().int(s).data.clone();
        let Some(key) = self.am_attached_key(conn) else {
            return reply(match mode {
                cached::DETACH_BUSY => cached::DETACH_STAY,
                _ => cached::DETACH_GRANTED,
            });
        };
        if mode == cached::DETACH_BUSY {
            self.am_active(&key);
            return reply(cached::DETACH_STAY);
        }
        let busy = self.am_busy(&key, conn);
        let evicted = mode == cached::DETACH_EXIT;
        if busy == Busy::No && !evicted && self.am_cache(&key) {
            return reply(cached::DETACH_CACHED);
        }
        if let Some(p) = self.am.procs.get_mut(&key) {
            p.idle = busy == Busy::Package;
            p.detaching = busy == Busy::No;
            p.cached = None;
        }
        reply(match busy {
            Busy::No => cached::DETACH_GRANTED,
            _ => cached::DETACH_STAY,
        })
    }

    /// Process `key` is busy: no longer idle, nor exiting (the work queued meanwhile goes to
    /// it), and the bindings it made bind again where their service's process exited idle.
    fn am_active(&mut self, key: &str) {
        let Some(p) = self.am.procs.get_mut(key) else {
            return;
        };
        p.idle = false;
        p.cached = None;
        let conn = p.conn;
        if std::mem::take(&mut p.detaching)
            && let (Some(conn), Some(thread)) = (p.conn, p.thread)
        {
            for out in std::mem::take(&mut p.queue) {
                self.am_call_thread(conn, thread, out);
            }
        }
        if let Some(conn) = conn {
            self.am_bindings_unpark(conn);
        }
    }

    /// The key of the process attached as `conn`.
    fn am_attached_key(&self, conn: Id) -> Option<String> {
        let mut procs = self.am.procs.iter();
        procs.find_map(|(key, p)| (p.conn == Some(conn)).then(|| key.clone()))
    }

    /// Whether work for process `key`, attached as `conn`, is under way: calls queued for it,
    /// bindings it hasn't answered or still serves and references to its providers (but
    /// those of the package's idle processes), receivers it hasn't finished, providers it
    /// was asked for.
    fn am_busy(&self, key: &str, conn: Id) -> Busy {
        let working = self.am.procs.get(key).is_some_and(|p| !p.queue.is_empty())
            || self
                .am
                .broadcasts
                .iter()
                .any(|(_, b)| b.delivering_to(key, conn))
            || self.am.provider_waits.iter().any(|(_, w)| w.proc == key)
            || self
                .am
                .results
                .iter()
                .any(|(_, r)| r.target_conn == Some(conn));
        if working {
            return Busy::Yes;
        }
        let (package, _) = key_parts(key);
        let mut busy = Busy::No;
        // Its clients: bindings to its services, and references to its providers (AOSP's
        // ContentProviderConnection), which rank it as these do.
        let bound = self
            .am
            .bindings
            .iter()
            .map(|(_, b)| (b.proc.as_str(), b.client, b.dead));
        let refs = self
            .am
            .provider_refs
            .iter()
            .map(|r| (r.proc.as_str(), r.client, false));
        for (proc, client, dead) in bound.chain(refs) {
            if proc != key || dead {
                continue;
            }
            let client = self.am_attached_key(client);
            match client
                .as_deref()
                .map(|c| (key_parts(c).0 == package, &self.am.procs[c]))
            {
                Some((true, c)) if c.idle => {}
                Some((true, _)) => busy = Busy::Package,
                _ => return Busy::Yes,
            }
        }
        busy
    }

    /// Fails the queued work of process `key`, which won't come. (Receivers, activity
    /// results and account sessions are the main process's: its key is the package.)
    fn am_fail_queue(&mut self, key: &str) {
        let queue = match self.am.procs.get_mut(key) {
            Some(p) => {
                p.deadline = None;
                std::mem::take(&mut p.queue)
            }
            None => return,
        };
        for out in queue {
            if let Some(p) = out.payload {
                self.am_release(p);
            }
        }
        self.am_bindings_failed(key);
        self.am_broadcasts_failed(key);
        self.am_provider_waits_failed(key);
        self.am_results_failed(key, None);
        // An isolated process that never came lets its uid go.
        if self
            .am
            .procs
            .get(key)
            .is_some_and(|p| p.uid.is_some() && p.conn.is_none())
        {
            self.am.procs.remove(key);
        }
    }

    /// Time passed: starts that didn't attach fail, receivers that didn't finish are
    /// skipped.
    pub fn am_expire(&mut self, now: Instant) {
        let late: Vec<String> = self
            .am
            .procs
            .iter()
            .filter(|(_, p)| p.deadline.is_some_and(|d| d <= now))
            .map(|(name, _)| name.clone())
            .collect();
        for package in late {
            eprintln!("W/droiduin-system: {package} did not start in time");
            self.am_fail_queue(&package);
        }
        self.am_broadcasts_expire(now);
        self.am_bindings_restart(now);
        self.am_cache_trim(now);
        self.reap();
    }

    /// `conn` closed: the process attached as it, its bindings, receivers, waits and results
    /// go; work queued for that process starts a new one.
    pub(super) fn am_closed(&mut self, conn: Id) {
        let key = self.am_attached_key(conn);
        let mut restart = false;
        if let Some(key) = key.as_deref()
            && let Some(p) = self.am.procs.get_mut(key)
        {
            p.conn = None;
            p.idle = false;
            p.cached = None;
            // After a granted detach nothing was under way for it, and what came since
            // waits in the queue for the next process; otherwise it died with work.
            let died = !std::mem::take(&mut p.detaching);
            let crashed = std::mem::take(&mut p.crashing);
            let thread = p.thread.take();
            let providers: Vec<Id> = p.providers.drain().map(|(_, n)| n).collect();
            restart = !p.queue.is_empty();
            if let Some(t) = thread {
                self.unref(t);
            }
            for n in providers {
                self.unref(n);
            }
            if died {
                let bad = crashed && self.am_crashes_died(key);
                self.am_bindings_target_died(key, bad);
                self.am_broadcasts_target_died(key);
                self.am_provider_waits_failed(key);
                self.am_results_failed(key, Some(conn));
            } else {
                // Bindings of the package's idle processes (`am_busy`).
                self.am_bindings_parked(key);
            }
        }
        self.am_bindings_client_died(conn);
        self.am_receivers_died(conn);
        self.am_observers_died(conn);
        self.am_provider_waits_client_died(conn);
        self.am_provider_refs_closed(conn, key.as_deref());
        self.am_results_caller_died(conn);
        self.am_shown_closed(conn);
        if let Some(key) = key.as_deref()
            && restart
            && self.am.procs.get(key).is_some_and(|p| p.deadline.is_none())
        {
            self.am_start_process(key, None, true);
        }
        let procs = &mut self.am.procs;
        procs.retain(|_, p| p.conn.is_some() || !p.queue.is_empty() || p.deadline.is_some());
    }

    /// `SET_COMPONENT_STATES(n, then n times class, state)`: the caller's own components'
    /// enabled states, which other apps then see (AOSP `setComponentEnabledSetting` of the
    /// app's own package; nobody changes another package's, as only privileged apps may).
    /// Status [`RESULT_OK`], else [`RESULT_NOT_FOUND`] for an unknown state or caller.
    fn am_set_component_states(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let n = r.int()?;
        // More than any manifest has: a bad frame.
        if !(0..=4096).contains(&n) {
            return None;
        }
        let mut changes = Vec::with_capacity(n as usize);
        for _ in 0..n {
            let class = r
                .string()?
                .filter(|c| system::component_states::valid_class(c))?;
            let state = u8::try_from(r.int()?).ok()?;
            changes.push((class, state));
        }
        let status = match self.am.packages.set_states(caller.uid, &changes) {
            true => RESULT_OK,
            false => RESULT_NOT_FOUND,
        };
        Some(Writer::new().int(status).data.clone())
    }

    /// `FORCE_STOP(package)`, the system's alone: `package` was force stopped (its processes
    /// ended), uninstalled or its data cleared. Its alarms and `PendingIntent` records go, as
    /// AOSP's `forceStopPackageLocked` and AlarmManagerService do. The status.
    fn am_force_stop(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let package = r.string()??;
        if caller.uid != SYSTEM_UID {
            return Some(Writer::new().int(RESULT_DENIED).data.clone());
        }
        eprintln!("I/droiduin-system: {package} was force stopped: its alarms go");
        self.am_crashes_force_stopped(&package);
        self.am_alarms_remove(|a| a.setter_package() == package);
        self.am_pending_cancel_package(&package);
        Some(Writer::new().int(RESULT_OK).data.clone())
    }

    /// `CHECK_PERMISSION(permission, uid)`: 0 when `uid` holds it, -1 otherwise
    /// (`PackageManager.PERMISSION_GRANTED`/`DENIED`).
    fn am_check_permission(&mut self, r: &mut Reader) -> Option<Vec<u8>> {
        let permission = r.string()?;
        let uid = r.int()? as u32;
        let held = self.am.packages.holds(uid, permission.as_deref(), None);
        Some(Writer::new().int(if held { 0 } else { -1 }).data.clone())
    }

    /// `CHECK_OP(permission, uid)`: 0 when the caller may hand `uid` what `permission`
    /// guards (`Packages::may_pass`), -1 otherwise (`AppOpsManager.MODE_ALLOWED`/`IGNORED`).
    fn am_check_op(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let permission = r.string()??;
        let uid = r.int()? as u32;
        let may = self.am.packages.may_pass(caller.uid, uid, &permission);
        Some(Writer::new().int(if may { 0 } else { -1 }).data.clone())
    }
}

/// Reads an intent summary (what `AmClient.writeIntent` writes before the Intent parcel). An
/// app's summary never announces a fill-in intent: only the broker writes those
/// (`system::am::write_intent`).
fn read_intent(r: &mut Reader) -> Option<Intent> {
    let action = r.string()?;
    let data = r.string()?;
    let mime = r.string()?;
    let package = r.string()?;
    let component_package = r.string()?;
    let component_class = r.string()?;
    let flags = r.int()? as u32;
    let n = r.int()?;
    if !(0..=64).contains(&n) {
        return None;
    }
    let mut categories = Vec::with_capacity(n as usize);
    for _ in 0..n {
        categories.extend(r.string()?);
    }
    if r.int()? != -1 {
        return None;
    }
    Some(Intent {
        action,
        data,
        mime,
        categories,
        package,
        component: component_package.zip(component_class),
        flags,
    })
}

/// A broker id as the two ints of a parcel `long`.
fn write_id(w: &mut Writer, id: Id) {
    let v = id.to_u64();
    w.int(v as i32).int((v >> 32) as i32);
}

fn read_id(r: &mut Reader) -> Option<Id> {
    let lo = r.int()? as u32;
    let hi = r.int()? as u32;
    Some(Id::from_u64(u64::from(lo) | (u64::from(hi) << 32)))
}

use std::os::unix::process::CommandExt as _;

impl Broker {
    /// A new connection for app `package` to the Wayland compositor at `socket`: through a
    /// security context of the package's (`system::security_context`), made the first time
    /// and kept, so the app gets none of the compositor's privileged globals; straight to
    /// `socket` where the compositor has no security contexts; none (an error) where it has
    /// them but making one failed.
    fn am_display_connection(
        &mut self,
        socket: &std::path::Path,
        package: &str,
    ) -> std::io::Result<OwnedFd> {
        let count = self.am.displays.len();
        let display = self
            .am
            .displays
            .entry((socket.to_owned(), package.to_owned()))
            .or_insert_with(|| security_context(socket, package, count));
        match display {
            Display::Restricted(context) => display_connection(&context.socket),
            Display::Unrestricted => display_connection(socket),
            Display::Refused => Err(std::io::Error::other(
                "no security context could be made for it",
            )),
        }
    }
}

/// How the broker connects an app to a display (`Broker::am_display_connection`).
enum Display {
    /// Through this security context.
    Restricted(system::security_context::Context),
    /// Straight: the compositor has no security contexts.
    Unrestricted,
    /// Not at all: the compositor has security contexts, but making one failed.
    Refused,
}

/// A security context for `package` on the display at `socket` (the `n`th the broker makes),
/// its socket in the runtime dir's `droiduin/display`, which no sandbox shows.
fn security_context(socket: &std::path::Path, package: &str, n: usize) -> Display {
    use std::os::unix::fs::DirBuilderExt as _;
    let base = std::env::var_os("XDG_RUNTIME_DIR")
        .map(PathBuf::from)
        // SAFETY: getuid cannot fail.
        .unwrap_or_else(|| {
            std::env::temp_dir().join(format!("droiduin-{}", unsafe { libc::getuid() }))
        });
    let dir = base.join("droiduin/display");
    let made = std::fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(&dir);
    let path = dir.join(format!("{}-{n}", std::process::id()));
    let _ = std::fs::remove_file(&path);
    // The app's desktop id, as `droiduin`'s desktop entries and windows name it.
    let app_id = format!("droiduin-{package}");
    let restricted = made.and_then(|()| {
        system::security_context::restrict(socket, &path, &app_id, "droiduin-system")
    });
    match restricted {
        Ok(Some(context)) => Display::Restricted(context),
        Ok(None) => {
            eprintln!(
                "W/droiduin-system: the compositor has no security contexts: {package} reaches \
                 all of its features"
            );
            Display::Unrestricted
        }
        Err(e) => {
            eprintln!("E/droiduin-system: no display for {package}: no security context: {e}");
            Display::Refused
        }
    }
}

/// A new connection to the Wayland compositor listening at `socket`, made without waiting (a
/// compositor that doesn't accept gets no wait from the broker), then blocking as a client's.
fn display_connection(socket: &std::path::Path) -> std::io::Result<OwnedFd> {
    use rustix::net::{AddressFamily, SocketAddrUnix, SocketFlags, SocketType};
    let fd = rustix::net::socket_with(
        AddressFamily::UNIX,
        SocketType::STREAM,
        SocketFlags::CLOEXEC | SocketFlags::NONBLOCK,
        None,
    )?;
    rustix::net::connect(&fd, &SocketAddrUnix::new(socket)?)?;
    rustix::fs::fcntl_setfl(&fd, rustix::fs::OFlags::empty())?;
    Ok(fd)
}

/// How a started process's environment differs from the broker's: the variables removed,
/// then those set. `env` is the display environment it gets, else `default` (the broker's
/// default): a whole connection's environment, or, when there is none, the broker's own
/// without its display, never the one the broker inherited.
fn start_env<'a>(
    env: Option<&'a [(String, String)]>,
    default: &'a [(String, String)],
) -> (&'static [&'static str], &'a [(String, String)]) {
    let env = env.unwrap_or(default);
    match env.is_empty() {
        true => (&DISPLAY_VARS, env),
        false => (protocol::DISPLAY_ENV, env),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn started_processes_get_the_callers_display_or_none() {
        let pair = |k: &str, v: &str| (k.to_owned(), v.to_owned());
        let session = [
            pair("WAYLAND_DISPLAY", "wayland-1"),
            pair("XDG_RUNTIME_DIR", "/r"),
        ];
        // A headless caller's target has no display, whatever the broker's default is.
        let headless = [pair("XDG_RUNTIME_DIR", "/t")];
        let (removed, set) = start_env(Some(&headless), &session);
        assert!(removed.contains(&"WAYLAND_DISPLAY") && removed.contains(&"DISPLAY"));
        assert_eq!(set, &headless);
        // A caller in a cage passes the cage's socket.
        let cage = [
            pair("WAYLAND_DISPLAY", "cage-1"),
            pair("XDG_RUNTIME_DIR", "/t"),
        ];
        assert_eq!(start_env(Some(&cage), &session).1, &cage);
        // No caller: the broker's default, else no display (not the inherited one).
        assert_eq!(start_env(None, &session).1, &session);
        let (removed, set) = start_env(None, &[]);
        assert_eq!(removed, &DISPLAY_VARS);
        assert!(set.is_empty());
    }

    #[test]
    fn isolated_keys_name_the_service_and_instance() {
        let key = isolated_key("com.a", "com.a.Svc", "i/1");
        assert_eq!(key_parts(&key).0, "com.a");
        assert_eq!(isolated_parts(&key), Some(("com.a.Svc", "i/1")));
        assert_eq!(
            isolated_parts(&isolated_key("com.a", "S", "")),
            Some(("S", ""))
        );
        // Other processes' keys are not isolated ones.
        assert_eq!(isolated_parts("com.a"), None);
        assert_eq!(isolated_parts("com.a/com.a:worker"), None);
        assert!(isolated_may_call(PUBLISH_SERVICE) && !isolated_may_call(BIND_SERVICE));
    }
}
