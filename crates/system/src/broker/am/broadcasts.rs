//! Broadcasts across apps and across an app's processes. Receivers come from two places:
//! runtime registrations ([`REGISTER_RECEIVER`](super::REGISTER_RECEIVER): its
//! `IIntentReceiver`, whether other apps may send to it, and its filter; an app with one
//! process keeps receivers registered `RECEIVER_NOT_EXPORTED` to itself), and the manifest
//! `<receiver>`s of the component indexes, which run in their app's process (started in the
//! background when needed).
//!
//! A sender's own process gets its broadcast itself (its framework's `Broadcasts`); the
//! broker delivers to the other packages, and to the receivers of the sender's package in
//! its other processes, exported or not: the runtime ones of its other connections (each
//! process has its own), and the manifest ones that run in another process
//! (`super::proc_key`). Manifest receivers of a package whose app doesn't run get only
//! explicit broadcasts (a component or package set) and those sent with
//! `FLAG_INCLUDE_STOPPED_PACKAGES` or `FLAG_RECEIVER_INCLUDE_BACKGROUND` (AOSP's hidden flag
//! that lifts the Android 8 limit, which Calendar Storage's `EVENT_REMINDER` and the system's
//! `BOOT_COMPLETED` carry), so implicit broadcasts don't start every app that listens
//! (Android 8's limit on implicit broadcasts). On top, Android's stopped rule
//! (`FLAG_EXCLUDE_STOPPED_PACKAGES`): an app that is stopped (`prefix::stopped`: installed and
//! never launched since, or force stopped) gets no implicit broadcast unless it carries
//! `FLAG_INCLUDE_STOPPED_PACKAGES`; explicit ones still reach it and, as any explicit use,
//! clear its stopped state. The system's own broadcasts also reach receivers that aren't
//! exported, as on Android. Permissions: the sender's `receiverPermission` must be held by
//! the receiver's package, a receiver's permission by the sender. Actions of protected system
//! broadcasts ([`protected`]) are refused from apps.
//!
//! Ordered broadcasts run one receiver at a time by filter priority, carrying the result code
//! and data, until one aborts, then end at the sender's result receiver; with no receiver in
//! another app, the reply says so (0) and nothing is called back. Each manifest
//! delivery also has a record of its own, so the broker knows when the receiving process is
//! done ([`FINISH_RECEIVER`](super::FINISH_RECEIVER)); a receiver that doesn't finish within
//! [`RECEIVER_TIMEOUT`] (`goAsync` included) is skipped, as Android's broadcast timeout.
//! Result extras and sticky broadcasts stay in-process.

use std::{
    collections::VecDeque,
    os::fd::OwnedFd,
    time::{Duration, Instant},
};

use system::{
    index::Kind,
    intent::{Filter, Intent, PathKind},
    protocol::Frame,
};

use super::{
    Caller, Outgoing, PERFORM_RECEIVE, Payload, RESULT_DENIED, RESULT_OK, SCHEDULE_RECEIVER,
    packages::SYSTEM_UID,
    parcel::{Reader, Writer},
    read_id, read_intent, write_id, write_intent, write_intent_parcel,
};
use crate::broker::{Broker, Id};

/// `Intent.FLAG_INCLUDE_STOPPED_PACKAGES`.
const FLAG_INCLUDE_STOPPED_PACKAGES: u32 = 0x20;
/// `Intent.FLAG_RECEIVER_INCLUDE_BACKGROUND` (hidden).
pub(super) const FLAG_RECEIVER_INCLUDE_BACKGROUND: u32 = 0x0100_0000;
/// How long a receiver may take (Android: 10 s for a foreground broadcast).
const RECEIVER_TIMEOUT: Duration = Duration::from_secs(10);
/// Most runtime registrations per connection.
const REGISTRATIONS_MAX: usize = 1000;
/// Longest list in a registered filter.
const FILTER_LIST_MAX: i32 = 256;

/// A runtime receiver of an app's process.
pub(crate) struct Registered {
    conn: Id,
    /// Its `IIntentReceiver` (held).
    node: Id,
    package: String,
    uid: u32,
    /// Other packages may send to it; its own package's other processes always may.
    exported: bool,
    filter: Filter,
    /// What a sender must hold.
    permission: Option<String>,
}

/// Where one delivery goes.
enum Target {
    Registered {
        conn: Id,
        node: Id,
        package: String,
    },
    Manifest {
        package: String,
        /// The key of the receiver's process (`super::proc_key`).
        proc: String,
        class: String,
    },
}

impl Target {
    fn package(&self) -> &str {
        match self {
            Target::Registered { package, .. } | Target::Manifest { package, .. } => package,
        }
    }
}

/// A broadcast with deliveries to make one after the other: an ordered one, or one manifest
/// receiver's delivery.
pub(crate) struct Broadcast {
    payload: Payload,
    targets: VecDeque<Target>,
    current: Option<Target>,
    ordered: bool,
    result_code: i32,
    result_data: Option<String>,
    /// The sender's result receiver (held) and its connection.
    result_to: Option<(Id, Id)>,
    pub deadline: Option<Instant>,
    /// An ordered broadcast to start once this one ended (made already, not started).
    then: Option<Id>,
}

impl Broadcast {
    /// The package the delivery in progress went to.
    fn current_package(&self) -> Option<&str> {
        self.current.as_ref().map(Target::package)
    }

    /// The process key of the manifest delivery in progress.
    fn current_proc(&self) -> Option<&str> {
        match &self.current {
            Some(Target::Manifest { proc, .. }) => Some(proc),
            _ => None,
        }
    }

    /// Whether the delivery in progress went to process `key`, attached as `conn`.
    pub fn delivering_to(&self, key: &str, conn: Id) -> bool {
        match &self.current {
            Some(Target::Manifest { proc, .. }) => proc == key,
            Some(Target::Registered { conn: c, .. }) => *c == conn,
            None => false,
        }
    }
}

/// Whether `action` is a protected system broadcast, which only the system sends.
pub(crate) fn protected(action: &str) -> bool {
    const EXACT: &[&str] = &[
        "android.intent.action.BOOT_COMPLETED",
        "android.intent.action.LOCKED_BOOT_COMPLETED",
        "android.intent.action.MY_PACKAGE_REPLACED",
        "android.intent.action.MY_PACKAGE_SUSPENDED",
        "android.intent.action.SCREEN_ON",
        "android.intent.action.SCREEN_OFF",
        "android.intent.action.USER_PRESENT",
        "android.intent.action.TIME_TICK",
        "android.intent.action.TIME_SET",
        "android.intent.action.TIMEZONE_CHANGED",
        "android.intent.action.DATE_CHANGED",
        "android.intent.action.LOCALE_CHANGED",
        "android.intent.action.CONFIGURATION_CHANGED",
        "android.intent.action.BATTERY_CHANGED",
        "android.intent.action.BATTERY_LOW",
        "android.intent.action.BATTERY_OKAY",
        "android.intent.action.ACTION_POWER_CONNECTED",
        "android.intent.action.ACTION_POWER_DISCONNECTED",
        "android.intent.action.ACTION_SHUTDOWN",
        "android.intent.action.AIRPLANE_MODE",
        "android.intent.action.UID_REMOVED",
        "android.intent.action.NEW_OUTGOING_CALL",
        "android.intent.action.DEVICE_STORAGE_LOW",
        "android.intent.action.DEVICE_STORAGE_OK",
        "android.accounts.LOGIN_ACCOUNTS_CHANGED",
        "android.accounts.action.ACCOUNT_REMOVED",
        "android.accounts.action.VISIBLE_ACCOUNTS_CHANGED",
    ];
    const PREFIXES: &[&str] = &[
        "android.intent.action.PACKAGE_",
        "android.net.",
        "android.bluetooth.",
        "android.provider.Telephony.",
        "android.app.action.",
    ];
    EXACT.contains(&action) || PREFIXES.iter().any(|p| action.starts_with(p))
}

impl Broker {
    /// `REGISTER_RECEIVER(receiver, permission, exported, filter)`.
    pub(super) fn am_register_receiver(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let index = r.object()?;
        let permission = r.string()?;
        let exported = r.int()? != 0;
        let filter = read_filter(r)?;
        let node = self.am_node(caller.conn, frame, index)?;
        let count = self
            .am
            .receivers
            .iter()
            .filter(|(_, x)| x.conn == caller.conn)
            .count();
        let exists = self
            .am
            .receivers
            .iter()
            .any(|(_, x)| x.conn == caller.conn && x.node == node && x.filter == filter);
        if count >= REGISTRATIONS_MAX || exists {
            self.am_drop_unheld(node);
            let status = if exists { RESULT_OK } else { RESULT_DENIED };
            return Some(Writer::new().int(status).data.clone());
        }
        self.am_hold(node);
        // The wall-clock timer wakes for midnight once someone wants it.
        let midnight = filter
            .actions
            .iter()
            .any(|a| a == super::time::DATE_CHANGED);
        self.am.receivers.insert(Registered {
            conn: caller.conn,
            node,
            package: caller.package.clone(),
            uid: caller.uid,
            exported,
            filter,
            permission,
        });
        if midnight {
            self.am_alarms_arm();
        }
        Some(Writer::new().int(RESULT_OK).data.clone())
    }

    /// Whether a runtime receiver or an installed app's manifest one matches `intent`.
    pub(super) fn am_has_receivers(&self, intent: &Intent) -> bool {
        self.am
            .receivers
            .iter()
            .any(|(_, x)| x.filter.matches(intent, false))
            || !self
                .am
                .packages
                .resolve(Kind::Receiver, intent, false, None)
                .is_empty()
    }

    /// `UNREGISTER_RECEIVER(receiver)`.
    pub(super) fn am_unregister_receiver(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let node = self.am_node(caller.conn, frame, r.object()?)?;
        let ids: Vec<Id> = self
            .am
            .receivers
            .iter()
            .filter(|(_, x)| x.conn == caller.conn && x.node == node)
            .map(|(id, _)| id)
            .collect();
        self.am_drop_unheld(node);
        for id in &ids {
            if let Some(x) = self.am.receivers.remove(*id) {
                self.unref(x.node);
            }
        }
        Some(Writer::new().int(ids.len() as i32).data.clone())
    }

    /// `BROADCAST(process, ordered, receiverPermission, resultTo, initialCode, initialData,
    /// intent)`, `process` the sender's (null for the main one): status, then how many
    /// receivers outside the sender's process it goes to.
    pub(super) fn am_broadcast(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let process = r.string()?;
        let ordered = r.int()? != 0;
        let receiver_permission = r.string()?;
        let result_index = r.object()?;
        let initial_code = r.int()?;
        let initial_data = r.string()?;
        let at = r.pos();
        let intent = read_intent(r)?;
        if caller.uid != SYSTEM_UID && intent.action.as_deref().is_some_and(protected) {
            return Some(Writer::new().int(RESULT_DENIED).data.clone());
        }
        let targets = self.am_receivers_for(
            caller,
            process.as_deref(),
            &intent,
            receiver_permission.as_deref(),
        );
        let count = targets.len();
        if count == 0 {
            // The sender runs its result receiver itself, in order with its own broadcasts.
            return Some(Writer::new().int(RESULT_OK).int(0).data.clone());
        }
        let result_to = match (ordered, result_index) {
            (true, Some(_)) => self
                .am_node(caller.conn, frame, result_index)
                .inspect(|&n| self.am_hold(n))
                .map(|n| (caller.conn, n)),
            _ => None,
        };
        let consumed: Vec<usize> = result_index.into_iter().collect();
        let payload = self.am_payload(caller.conn, frame, at, &consumed, fds)?;
        for t in &targets {
            self.am_grant_intent(caller, t.1.package(), &intent);
        }
        if ordered {
            let id = self.am.broadcasts.insert(Broadcast {
                payload,
                targets: targets.into_iter().map(|(_, t)| t).collect(),
                current: None,
                ordered: true,
                result_code: initial_code,
                result_data: initial_data,
                result_to,
                deadline: None,
                then: None,
            });
            self.am_next_receiver(id);
        } else {
            self.am_deliver(targets, payload, initial_code);
        }
        let mut w = Writer::new();
        w.int(RESULT_OK).int(count as i32);
        Some(w.data)
    }

    /// Delivers an unordered broadcast's `payload` to `targets` (each registered receiver
    /// at once, each manifest receiver in its own delivery).
    fn am_deliver(&mut self, targets: Vec<(i32, Target)>, payload: Payload, code: i32) {
        for (_, t) in targets {
            match t {
                Target::Registered { conn, node, .. } => {
                    let copy = self.am_copy(&payload);
                    let head = delivery_head(None, false, code, None, None);
                    self.am_send(conn, node, PERFORM_RECEIVE, &head, &[], Some(copy));
                    self.unref(node);
                }
                manifest => {
                    let copy = self.am_copy(&payload);
                    let id = self.am.broadcasts.insert(Broadcast {
                        payload: copy,
                        targets: VecDeque::from([manifest]),
                        current: None,
                        ordered: false,
                        result_code: code,
                        result_data: None,
                        result_to: None,
                        deadline: None,
                        then: None,
                    });
                    self.am_next_receiver(id);
                }
            }
        }
        self.am_release(payload);
    }

    /// Sends `action` with string `extras` from the system (Android's system server) to the
    /// registered receivers of other apps and the manifest receivers of running ones.
    pub(super) fn am_system_broadcast(&mut self, action: &str, extras: &[(&str, &str)]) {
        let intent = Intent {
            action: Some(action.to_owned()),
            ..Intent::default()
        };
        self.am_system_send(&intent, None, extras);
    }

    /// `BOOT_COMPLETED()`, the system's alone: the session started, as a phone's boot. The
    /// alarms set before end ([`Broker::am_alarms_boot`]), then `LOCKED_BOOT_COMPLETED`, and
    /// after it `BOOT_COMPLETED`, go to every app with a receiver for them that holds
    /// `RECEIVE_BOOT_COMPLETED`, running or not, but those that are stopped, as ordered
    /// broadcasts (AOSP `UserController`): one receiver at a time, so one app process starts
    /// only once the receiver before it finished (or timed out), as Android's ordered queue
    /// runs them. An app whose background activity the user restricted isn't started for
    /// them (`standby`). The status.
    pub(super) fn am_boot_completed(&mut self, caller: &Caller) -> Vec<u8> {
        if caller.uid != SYSTEM_UID {
            return Writer::new().int(RESULT_DENIED).data.clone();
        }
        eprintln!("I/droiduin-system: the session started: sending BOOT_COMPLETED");
        self.am_alarms_boot();
        let [locked, boot] = [
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            "android.intent.action.BOOT_COMPLETED",
        ]
        .map(|action| {
            let intent = Intent {
                action: Some(action.to_owned()),
                flags: FLAG_RECEIVER_INCLUDE_BACKGROUND,
                ..Intent::default()
            };
            let permission = Some("android.permission.RECEIVE_BOOT_COMPLETED");
            self.am_system_ordered(&intent, permission, &[])
        });
        match locked {
            Some(id) => {
                if let Some(b) = self.am.broadcasts.get_mut(id) {
                    b.then = boot;
                }
                self.am_next_receiver(id);
            }
            None => {
                if let Some(id) = boot {
                    self.am_next_receiver(id);
                }
            }
        }
        Writer::new().int(RESULT_OK).data.clone()
    }

    /// `PACKAGE_REPLACED(package)`, the system's alone: `package` was updated, and
    /// `MY_PACKAGE_REPLACED` goes to it alone, as AOSP's package manager sends it (explicit:
    /// `droiduin install` sends it only when the app isn't stopped). The status.
    pub(super) fn am_package_replaced(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let package = r.string()??;
        if caller.uid != SYSTEM_UID {
            return Some(Writer::new().int(RESULT_DENIED).data.clone());
        }
        let intent = Intent {
            action: Some(system::am::MY_PACKAGE_REPLACED.to_owned()),
            package: Some(package),
            ..Intent::default()
        };
        self.am_system_send(&intent, None, &[]);
        Some(Writer::new().int(RESULT_OK).data.clone())
    }

    /// Sends `intent` with string `extras` from the system to the receivers it reaches that
    /// hold `permission`.
    pub(super) fn am_system_send(
        &mut self,
        intent: &Intent,
        permission: Option<&str>,
        extras: &[(&str, &str)],
    ) {
        if let Some((targets, payload)) = self.am_system_targets(intent, permission, extras) {
            self.am_deliver(targets, payload, 0);
        }
    }

    /// [`Broker::am_system_send`] as an ordered broadcast (one receiver at a time, with no
    /// result receiver), made but not started; `None` when it reaches no receiver.
    fn am_system_ordered(
        &mut self,
        intent: &Intent,
        permission: Option<&str>,
        extras: &[(&str, &str)],
    ) -> Option<Id> {
        let (targets, payload) = self.am_system_targets(intent, permission, extras)?;
        Some(self.am.broadcasts.insert(Broadcast {
            payload,
            targets: targets.into_iter().map(|(_, t)| t).collect(),
            current: None,
            ordered: true,
            result_code: 0,
            result_data: None,
            result_to: None,
            deadline: None,
            then: None,
        }))
    }

    /// The receivers of system broadcast `intent` that hold `permission`, and its payload
    /// with string `extras`; `None` when it reaches none.
    fn am_system_targets(
        &mut self,
        intent: &Intent,
        permission: Option<&str>,
        extras: &[(&str, &str)],
    ) -> Option<(Vec<(i32, Target)>, Payload)> {
        let system = Caller {
            conn: Id::from_u64(u64::MAX),
            uid: SYSTEM_UID,
            package: "android".to_owned(),
        };
        let targets = self.am_receivers_for(&system, None, intent, permission);
        if targets.is_empty() {
            return None;
        }
        let mut w = Writer::new();
        write_intent(&mut w, intent, None);
        write_intent_parcel(&mut w, intent);
        match extras.is_empty() {
            true => w.int(-1),
            false => w.string_bundle(extras),
        };
        let payload = Payload {
            data: w.data,
            objects: Vec::new(),
            fds: Vec::new(),
        };
        Some((targets, payload))
    }

    /// The receivers `intent` from process `process` (null: the main one) of `caller` goes
    /// to, outside that process, by priority (the registered ones' nodes held once each).
    fn am_receivers_for(
        &mut self,
        caller: &Caller,
        process: Option<&str>,
        intent: &Intent,
        receiver_permission: Option<&str>,
    ) -> Vec<(i32, Target)> {
        let packages = &self.am.packages;
        let mut out: Vec<(i32, Target)> = Vec::new();
        if intent.component.is_none() {
            for (_, x) in self.am.receivers.iter() {
                // The sender's process (its connection) runs its own receivers itself.
                let reachable = match x.package == caller.package {
                    true => x.conn != caller.conn,
                    false => x.exported || x.uid == caller.uid || caller.uid == SYSTEM_UID,
                };
                if !reachable
                    || intent.package.as_ref().is_some_and(|p| *p != x.package)
                    || !x.filter.matches(intent, false)
                    || !packages.holds(x.uid, receiver_permission, None)
                    || !packages.holds(caller.uid, x.permission.as_deref(), Some(&x.package))
                {
                    continue;
                }
                out.push((
                    x.filter.priority,
                    Target::Registered {
                        conn: x.conn,
                        node: x.node,
                        package: x.package.clone(),
                    },
                ));
            }
        }
        let explicit = intent.component.is_some() || intent.package.is_some();
        let wake = explicit
            || intent.flags & (FLAG_INCLUDE_STOPPED_PACKAGES | FLAG_RECEIVER_INCLUDE_BACKGROUND)
                != 0;
        let prefix = packages.prefix();
        // The sender's process key (`super::proc_key`).
        let sender = match process {
            Some(name) => format!("{}/{name}", caller.package),
            None => caller.package.clone(),
        };
        for (p, c) in packages.resolve(Kind::Receiver, intent, false, None) {
            let own = p.name == caller.package;
            let proc = super::proc_key(p, c);
            if own && proc == sender
                || !p.reachable_by(caller.uid, c)
                || !packages.holds(caller.uid, c.permission.as_deref(), Some(&p.name))
                || !packages.holds(p.uid, receiver_permission, None)
            {
                continue;
            }
            let running = match own {
                true => self.am.procs.get(&proc).is_some_and(|x| x.conn.is_some()),
                false => {
                    self.am.procs.get(&p.name).is_some_and(|x| x.conn.is_some())
                        || prefix.is_some_and(|x| x.running(&p.name))
                }
            };
            // Android's stopped rule, then its Android 8 limit (see the module docs).
            let stopped = !running
                && !explicit
                && intent.flags & FLAG_INCLUDE_STOPPED_PACKAGES == 0
                && packages.stopped(p);
            if stopped || !running && !wake {
                continue;
            }
            let priority = c
                .filters
                .iter()
                .filter(|f| f.matches(intent, false))
                .map(|f| f.priority)
                .max()
                .unwrap_or(0);
            out.push((
                priority,
                Target::Manifest {
                    package: p.name.clone(),
                    proc,
                    class: c.name.clone(),
                },
            ));
        }
        for (_, t) in &out {
            if let Target::Registered { node, .. } = t {
                self.am_hold(*node);
            }
        }
        out.sort_by_key(|(priority, _)| std::cmp::Reverse(*priority));
        out
    }

    /// Makes broadcast `id`'s next delivery, or ends it at its result receiver.
    fn am_next_receiver(&mut self, id: Id) {
        let Some(b) = self.am.broadcasts.get_mut(id) else {
            return;
        };
        let done = b.current.take();
        b.deadline = None;
        if let Some(Target::Registered { node, .. }) = done {
            self.unref(node);
        }
        let Some(b) = self.am.broadcasts.get_mut(id) else {
            return;
        };
        let Some(target) = b.targets.pop_front() else {
            self.am_end_broadcast(id);
            return;
        };
        let head = delivery_head(
            Some(id),
            b.ordered,
            b.result_code,
            b.result_data.as_deref(),
            match &target {
                Target::Manifest { class, .. } => Some(class.as_str()),
                Target::Registered { .. } => None,
            },
        );
        let proc = match &target {
            Target::Manifest { proc, .. } => proc,
            Target::Registered { package, .. } => package,
        };
        let attached = self.am.procs.get(proc).is_some_and(|p| p.conn.is_some());
        let wait = RECEIVER_TIMEOUT
            + if attached {
                Duration::ZERO
            } else {
                super::START_TIMEOUT
            };
        let Some(payload) = self.am_copy_of(id) else {
            return;
        };
        let to = match &target {
            Target::Registered { conn, node, .. } => Ok((*conn, *node)),
            Target::Manifest { proc, .. } => Err(proc.clone()),
        };
        // In progress before it is sent: a start refused at once (`am_start_process`) skips
        // it now, not at its deadline.
        if let Some(b) = self.am.broadcasts.get_mut(id) {
            b.current = Some(target);
            b.deadline = Some(Instant::now() + wait);
        }
        match to {
            Ok((conn, node)) => {
                self.am_send(conn, node, PERFORM_RECEIVE, &head, &[], Some(payload));
            }
            Err(proc) => {
                self.am_schedule(
                    &proc,
                    Outgoing {
                        code: SCHEDULE_RECEIVER,
                        data: head,
                        payload: Some(payload),
                        binding: None,
                        display: None,
                    },
                );
            }
        }
    }

    /// A copy of broadcast `id`'s payload.
    fn am_copy_of(&mut self, id: Id) -> Option<Payload> {
        let b = self.am.broadcasts.get(id)?;
        let p = Payload {
            data: b.payload.data.clone(),
            objects: b.payload.objects.clone(),
            fds: b
                .payload
                .fds
                .iter()
                .filter_map(|f| f.try_clone().ok())
                .collect(),
        };
        for o in &p.objects {
            if let super::Held::Node(n) = o {
                self.am_hold(*n);
            }
        }
        Some(p)
    }

    /// Broadcast `id` is done: its result to the sender's result receiver, and the one
    /// waiting for it starts.
    fn am_end_broadcast(&mut self, id: Id) {
        let Some(b) = self.am.broadcasts.remove(id) else {
            return;
        };
        if let Some(next) = b.then {
            self.am_next_receiver(next);
        }
        if let Some((conn, node)) = b.result_to {
            let head = delivery_head(None, false, b.result_code, b.result_data.as_deref(), None);
            self.am_send(conn, node, PERFORM_RECEIVE, &head, &[], Some(b.payload));
            self.unref(node);
        } else {
            self.am_release(b.payload);
        }
        for t in b.targets {
            if let Target::Registered { node, .. } = t {
                self.unref(node);
            }
        }
    }

    /// `FINISH_RECEIVER(delivery, resultCode, resultData, abort)` (one-way), from the
    /// receiving process.
    pub(super) fn am_finish_receiver(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let id = read_id(r)?;
        let code = r.int()?;
        let data = r.string()?;
        let abort = r.int()? != 0;
        let Some(b) = self.am.broadcasts.get_mut(id) else {
            return Some(Vec::new());
        };
        let mine = match &b.current {
            Some(Target::Registered { conn, .. }) => *conn == caller.conn,
            Some(Target::Manifest { package, .. }) => *package == caller.package,
            None => false,
        };
        if !mine {
            return Some(Vec::new());
        }
        if b.ordered {
            b.result_code = code;
            b.result_data = data;
            if abort {
                let rest: Vec<Target> = b.targets.drain(..).collect();
                for t in rest {
                    if let Target::Registered { node, .. } = t {
                        self.unref(node);
                    }
                }
            }
        }
        self.am_next_receiver(id);
        Some(Vec::new())
    }

    /// Deliveries past their time are skipped.
    pub(super) fn am_broadcasts_expire(&mut self, now: Instant) {
        let late: Vec<Id> = self
            .am
            .broadcasts
            .iter()
            .filter(|(_, b)| b.deadline.is_some_and(|d| d <= now))
            .map(|(id, _)| id)
            .collect();
        for id in late {
            if let Some(p) = self
                .am
                .broadcasts
                .get(id)
                .and_then(Broadcast::current_package)
            {
                eprintln!("W/droiduin-system: a receiver of {p} did not finish in time");
            }
            self.am_next_receiver(id);
        }
    }

    /// Process `key` died (or never came): manifest deliveries to it are skipped (registered
    /// receivers go with their connection, [`Broker::am_receivers_died`]).
    pub(super) fn am_broadcasts_target_died(&mut self, key: &str) {
        let ids: Vec<Id> = self
            .am
            .broadcasts
            .iter()
            .filter(|(_, b)| b.current_proc() == Some(key))
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            self.am_next_receiver(id);
        }
    }

    pub(super) fn am_broadcasts_failed(&mut self, key: &str) {
        self.am_broadcasts_target_died(key);
    }

    /// Connection `conn` is gone: its registrations, deliveries to it and result receivers.
    pub(super) fn am_receivers_died(&mut self, conn: Id) {
        let ids: Vec<Id> = self
            .am
            .receivers
            .iter()
            .filter(|(_, x)| x.conn == conn)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            if let Some(x) = self.am.receivers.remove(id) {
                self.unref(x.node);
            }
        }
        let mut dropped = Vec::new();
        let mut skipped = Vec::new();
        for (id, b) in self.am.broadcasts.iter_mut() {
            if let Some((c, n)) = b.result_to
                && c == conn
            {
                b.result_to = None;
                dropped.push(n);
            }
            b.targets.retain(|t| match t {
                Target::Registered { conn: c, node, .. } if c == &conn => {
                    dropped.push(*node);
                    false
                }
                _ => true,
            });
            if matches!(b.current, Some(Target::Registered { conn: c, .. }) if c == conn) {
                skipped.push(id);
            }
        }
        for n in dropped {
            self.unref(n);
        }
        for id in skipped {
            self.am_next_receiver(id);
        }
    }
}

/// What a receiving process reads before the intent: the delivery (zero for none to
/// finish), whether it is ordered, the result so far, and the manifest receiver's class.
fn delivery_head(
    id: Option<Id>,
    ordered: bool,
    code: i32,
    data: Option<&str>,
    class: Option<&str>,
) -> Vec<u8> {
    let mut w = Writer::new();
    match id {
        Some(id) => write_id(&mut w, id),
        None => {
            w.int(0).int(0);
        }
    }
    w.int(i32::from(ordered))
        .int(code)
        .string(data)
        .string(class);
    w.data
}

/// A registered filter: priority, then actions, categories, schemes, types, hosts (host,
/// port) and paths (kind, path), each list as a count and its items.
fn read_filter(r: &mut Reader) -> Option<Filter> {
    let mut f = Filter {
        priority: r.int()?,
        ..Filter::default()
    };
    let count = |r: &mut Reader| r.int().filter(|n| (0..=FILTER_LIST_MAX).contains(n));
    for list in [
        &mut f.actions,
        &mut f.categories,
        &mut f.schemes,
        &mut f.types,
    ] {
        for _ in 0..count(r)? {
            list.extend(r.string()?);
        }
    }
    for _ in 0..count(r)? {
        let host = r.string()?.unwrap_or_default();
        f.hosts.push((host, r.int()?));
    }
    for _ in 0..count(r)? {
        let kind = match r.int()? {
            0 => PathKind::Literal,
            1 => PathKind::Prefix,
            2 => PathKind::Glob,
            _ => PathKind::Suffix,
        };
        f.paths.push((kind, r.string()?.unwrap_or_default()));
    }
    Some(f)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn protects_system_broadcasts() {
        assert!(protected("android.intent.action.BOOT_COMPLETED"));
        assert!(protected("android.intent.action.PACKAGE_ADDED"));
        assert!(protected("android.net.conn.CONNECTIVITY_CHANGE"));
        assert!(!protected("com.example.PING"));
        assert!(!protected("android.intent.action.VIEW"));
    }

    #[test]
    fn reads_registered_filters() {
        let mut w = Writer::new();
        w.int(3)
            .int(1)
            .string(Some("a"))
            .int(0)
            .int(1)
            .string(Some("content"))
            .int(0)
            .int(1)
            .string(Some("h"))
            .int(-1)
            .int(1)
            .int(1)
            .string(Some("/p"));
        let f = read_filter(&mut Reader::new(&w.data)).unwrap();
        assert_eq!(f.priority, 3);
        assert_eq!(f.actions, ["a"]);
        assert_eq!(f.schemes, ["content"]);
        assert_eq!(f.hosts, [("h".to_owned(), -1)]);
        assert_eq!(f.paths, [(PathKind::Prefix, "/p".to_owned())]);
        // A huge count is refused, not allocated.
        let mut bad = Writer::new();
        bad.int(0).int(i32::MAX);
        assert!(read_filter(&mut Reader::new(&bad.data)).is_none());
    }
}
