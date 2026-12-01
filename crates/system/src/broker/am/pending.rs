//! `PendingIntent` records, kept by the broker as Android's activity manager keeps them: the
//! creator (uid and package), the kind (activity, broadcast, service, foreground service),
//! the request code, the flags and the intents. The record's token is a binder the broker owns
//! ([`Node::record`](crate::broker::Node)); apps hold it through handles, so a record lives
//! while some process (or a request or alarm the broker keeps) holds it, its creator's
//! included, and goes with the last holder, as Android forgets a `PendingIntent` nothing
//! references. Records end with the broker, as Android's end with a reboot, except those
//! alarms hold, which the alarm table keeps across the broker's restarts ([`Saved`],
//! `alarms`) when their intents carry no binder or descriptor.
//!
//! A creator registers its `PendingIntent` when it first leaves its process
//! ([`PENDING_REGISTER`](super::PENDING_REGISTER)); identity is Android's: the same creator,
//! kind, request code and last intent (`Intent.filterEquals`) find the same record, under
//! `FLAG_NO_CREATE`, `FLAG_CANCEL_CURRENT` and `FLAG_UPDATE_CURRENT` (without it an existing
//! record keeps its intents).
//!
//! Anyone holding the token sends it ([`PENDING_SEND`](super::PENDING_SEND)), and the broker
//! acts as the creator: a fill-in intent is merged unless the record is `FLAG_IMMUTABLE` (the
//! summary here, extras and the rest by the receiving framework, which gets the fill-in parcel
//! after the record's), `flagsMask`/`flagsValues` apply (grant flags excepted), and
//! `FLAG_ONE_SHOT` cancels the record. An activity starts as the creator's start would, on the
//! sender's display, with its result to the sender's receiver (`startIntentSenderForResult`;
//! the sender is then the activity's caller, as AOSP's `resultTo`),
//! when the sender or the creator may start activities now (`background`).
//! A broadcast or service is handed to the creator's process
//! ([`SCHEDULE_SEND_PENDING`](super::SCHEDULE_SEND_PENDING)), started in the background when
//! it doesn't run, which sends it as itself, so its own receivers (registered ones included)
//! and services get it as from itself and other apps as from it; a broadcast an alarm fires
//! is ordered, as Android's, whose alarm manager waits for it (`onFinished`). Only the creator cancels;
//! canceling drops the record's alarms (`alarms`), as Android's cancel listener does.
//! Every holder may ask the kind, flags and creator ([`PENDING_INFO`](super::PENDING_INFO)).

use std::{ops::Range, os::fd::OwnedFd};

use system::{intent::Intent, protocol};

use super::{
    Caller, Held, Outgoing, Payload, RESULT_DENIED, RESULT_FAILED, RESULT_NOT_FOUND, RESULT_OK,
    SCHEDULE_SEND_PENDING,
    parcel::{Reader, Writer},
    read_intent, write_intent, write_intent_parcel,
};
use crate::broker::{Broker, HANDLES_MAX, Id, Node, Refusal};

// The framework's PendingIntent kinds.
const KIND_ACTIVITY: i32 = 1;
const KIND_FOREGROUND_SERVICE: i32 = 4;

// PendingIntent flags.
const FLAG_ONE_SHOT: u32 = 1 << 30;
const FLAG_NO_CREATE: u32 = 1 << 29;
const FLAG_CANCEL_CURRENT: u32 = 1 << 28;
const FLAG_UPDATE_CURRENT: u32 = 1 << 27;
const FLAG_IMMUTABLE: u32 = 1 << 26;
/// The `Intent.fillIn` flags a PendingIntent's flags may carry.
const FILL_IN_MASK: u32 = 0x1ff;
/// `Intent.FLAG_GRANT_*_URI_PERMISSION` (read, write, persistable, prefix): a send's
/// `flagsMask` doesn't change them.
const GRANT_FLAGS: u32 = 0x1 | 0x2 | 0x40 | 0x80;
/// `Intent.EXTRA_ALARM_COUNT`.
const EXTRA_ALARM_COUNT: &str = "android.intent.extra.ALARM_COUNT";
/// Most records one creator uid has (Android caps them too).
const RECORDS_MAX: usize = 4096;
/// Most intents in one record (`getActivities`).
const INTENTS_MAX: i32 = 16;

pub(crate) struct Record {
    creator_uid: u32,
    creator: String,
    kind: i32,
    request_code: i32,
    flags: u32,
    /// Each intent's summary and where its Intent parcel is in `payload.data` (the last one
    /// is the record's identity and what a fill-in applies to).
    intents: Vec<(Intent, Range<usize>)>,
    payload: Payload,
    /// The token.
    node: Id,
    canceled: bool,
}

/// A record as it outlives the broker (`alarms`): its creator, how many object entries its
/// intents have (all null), and its registration as `PENDING_REGISTER` reads it (kind,
/// request code, flags, count and intents).
pub(crate) struct Saved {
    pub creator_uid: u32,
    pub creator: String,
    pub objects: usize,
    pub registration: Vec<u8>,
}

/// Gives the node an activity's result goes to, asked only for an activity.
type ResultTo<'a> = &'a dyn Fn(&mut Broker) -> Option<Id>;

/// A registration's kind, request code, flags, intents and where the intents' data starts.
type Registration = (i32, i32, u32, Vec<(Intent, Range<usize>)>, usize);

fn empty() -> Payload {
    Payload {
        data: Vec::new(),
        objects: Vec::new(),
        fds: Vec::new(),
    }
}

/// Reads `PENDING_REGISTER`'s kind, request code, flags and intents (each a length, then a
/// summary and an Intent parcel); intent ranges are relative to the first intent's start.
fn read_registration(r: &mut Reader) -> Option<Registration> {
    let kind = r.int()?;
    let request_code = r.int()?;
    let flags = r.int()? as u32;
    let n = r.int()?;
    let one = kind != KIND_ACTIVITY;
    if !(KIND_ACTIVITY..=KIND_FOREGROUND_SERVICE).contains(&kind)
        || !(1..=INTENTS_MAX).contains(&n)
        || (one && n != 1)
    {
        return None;
    }
    let at = r.pos();
    let mut intents = Vec::with_capacity(n as usize);
    for _ in 0..n {
        let len = usize::try_from(r.int()?).ok()?;
        let start = r.pos();
        let intent = read_intent(r)?;
        let parcel = r.pos();
        let end = start.checked_add(len)?;
        r.skip_to(end)?;
        intents.push((intent, parcel - at..end - at));
    }
    Some((kind, request_code, flags, intents, at))
}

impl Broker {
    /// `PENDING_REGISTER(kind, requestCode, flags, n, intents)`: status, then the record's
    /// token (none for a `FLAG_NO_CREATE` miss).
    pub(super) fn am_pending_register(
        &mut self,
        caller: &Caller,
        txn: u64,
        frame: &protocol::Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Result<(), Refusal> {
        let Some((kind, request_code, flags, intents, at)) = read_registration(r) else {
            self.result(caller.conn, txn, protocol::BAD_FRAME, None, &[]);
            return Ok(());
        };
        let key = &intents[intents.len() - 1].0;
        let mut existing =
            self.am_pending_find(caller.uid, &caller.package, kind, request_code, key);
        let status = |s: i32| Writer::new().int(s).data.clone();
        if flags & FLAG_NO_CREATE != 0 {
            match existing {
                Some(id) => self.am_pending_reply(caller.conn, txn, id),
                None => {
                    let data = status(RESULT_NOT_FOUND);
                    self.result(caller.conn, txn, protocol::OK, None, &data);
                }
            }
            return Ok(());
        }
        if let Some(id) = existing.filter(|_| flags & FLAG_CANCEL_CURRENT != 0) {
            self.am_pending_cancel_record(id);
            existing = None;
        }
        if let Some(id) = existing {
            if flags & FLAG_UPDATE_CURRENT != 0
                && let Some(payload) = self.am_payload(caller.conn, frame, at, &[], fds)
                && let Some(x) = self.am.pending.get_mut(id)
            {
                let old = std::mem::replace(&mut x.payload, payload);
                x.intents = intents;
                self.am_release(old);
            }
            self.am_pending_reply(caller.conn, txn, id);
            return Ok(());
        }
        let count = self
            .am
            .pending
            .iter()
            .filter(|(_, x)| x.creator_uid == caller.uid)
            .count();
        let payload = match count < RECORDS_MAX {
            true => self.am_payload(caller.conn, frame, at, &[], fds),
            false => None,
        };
        let Some(payload) = payload else {
            let data = status(RESULT_DENIED);
            self.result(caller.conn, txn, protocol::OK, None, &data);
            return Ok(());
        };
        let id = self.am_pending_insert(
            caller.uid,
            caller.package.clone(),
            (kind, request_code, flags, intents),
            payload,
        );
        self.am_pending_reply(caller.conn, txn, id);
        // A token nobody got (no room for a handle) goes at once.
        if let Some(node) = self.am_pending_live(id)
            && self.nodes.get(node).is_some_and(|n| n.refs == 0)
        {
            self.free_node(node);
        }
        Ok(())
    }

    /// The live record of creator `uid` (package `creator`) with this kind, request code and
    /// last intent (`Intent.filterEquals`): Android's `PendingIntent` identity.
    fn am_pending_find(
        &self,
        uid: u32,
        creator: &str,
        kind: i32,
        request_code: i32,
        key: &Intent,
    ) -> Option<Id> {
        self.am
            .pending
            .iter()
            .find(|(_, x)| {
                !x.canceled
                    && x.creator_uid == uid
                    && x.creator == creator
                    && x.kind == kind
                    && x.request_code == request_code
                    && x.intents[x.intents.len() - 1].0.filter_equals(key)
            })
            .map(|(id, _)| id)
    }

    /// A new record of creator `uid` (package `creator`) with its kind, request code, flags
    /// and intents, and its token, which nothing holds yet.
    fn am_pending_insert(
        &mut self,
        uid: u32,
        creator: String,
        (kind, request_code, flags, intents): (i32, i32, u32, Vec<(Intent, Range<usize>)>),
        payload: Payload,
    ) -> Id {
        let node = self.nodes.insert(Node {
            owner: None,
            record: None,
            cookie: 0,
            refs: 0,
            sends: 0,
        });
        let id = self.am.pending.insert(Record {
            creator_uid: uid,
            creator,
            kind,
            request_code,
            flags: flags & !(FLAG_NO_CREATE | FLAG_CANCEL_CURRENT | FLAG_UPDATE_CURRENT),
            intents,
            payload,
            node,
            canceled: false,
        });
        if let Some(n) = self.nodes.get_mut(node) {
            n.record = Some(id);
        }
        id
    }

    /// Record `id` as the alarm table keeps it (`alarms`); `None` when it can't outlive the
    /// broker: canceled, or its intents carry binders or descriptors, which end with it.
    pub(super) fn am_pending_saved(&self, id: Id) -> Option<Saved> {
        let x = self.am.pending.get(id).filter(|x| !x.canceled)?;
        if x.payload.objects.iter().any(|o| !matches!(o, Held::Null)) {
            return None;
        }
        let mut w = Writer::new();
        w.int(x.kind)
            .int(x.request_code)
            .int(x.flags as i32)
            .int(x.intents.len() as i32);
        w.data.extend_from_slice(&x.payload.data);
        Some(Saved {
            creator_uid: x.creator_uid,
            creator: x.creator.clone(),
            objects: x.payload.objects.len(),
            registration: w.data,
        })
    }

    /// The record `saved` describes: the live one equal to it, else a new one, whose token
    /// nothing holds yet. `None` when it doesn't read.
    pub(super) fn am_pending_restore(&mut self, saved: Saved) -> Option<Id> {
        let mut r = Reader::new(&saved.registration);
        let (kind, request_code, flags, intents, at) = read_registration(&mut r)?;
        let key = &intents[intents.len() - 1].0;
        let uid = saved.creator_uid;
        if let Some(id) = self.am_pending_find(uid, &saved.creator, kind, request_code, key) {
            return Some(id);
        }
        let payload = Payload {
            data: saved.registration.get(at..)?.to_vec(),
            objects: vec![Held::Null; saved.objects],
            fds: Vec::new(),
        };
        let registration = (kind, request_code, flags, intents);
        Some(self.am_pending_insert(uid, saved.creator, registration, payload))
    }

    /// Answers a registration with record `id`'s token.
    fn am_pending_reply(&mut self, conn: Id, txn: u64, id: Id) {
        let Some(node) = self.am.pending.get(id).map(|x| x.node) else {
            return;
        };
        let full = self
            .conns
            .get(conn)
            .is_some_and(|c| c.by_node.len() >= HANDLES_MAX);
        if full {
            self.result(conn, txn, protocol::NO_MEMORY, None, &[]);
            return;
        }
        let object = self.object_for(conn, node);
        let mut w = Writer::new();
        w.int(RESULT_OK).object(Some(0));
        self.result(conn, txn, protocol::OK, Some(object), &w.data);
    }

    /// The record whose token is object entry `index` of `frame` (a handle `conn` holds).
    pub(super) fn am_record_of(
        &self,
        conn: Id,
        frame: &protocol::Frame,
        index: Option<usize>,
    ) -> Option<Id> {
        let o = frame.objects().nth(index?)?;
        if o.kind != protocol::HANDLE {
            return None;
        }
        let node = self.handle_node(conn, o.value as u32)?;
        self.nodes.get(node)?.record
    }

    /// `PENDING_SEND(token, code, requiredPermission, resultTo, requestCode, flagsMask,
    /// flagsValues, hasFillIn, [fillIn])`: status (`RESULT_FAILED`: canceled).
    pub(super) fn am_pending_send(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let token = r.object()?;
        let _code = r.int()?;
        let permission = r.string()?;
        let result_index = r.object()?;
        let request_code = r.int()?;
        let flags_mask = r.int()? as u32;
        let flags_values = r.int()? as u32;
        let fill = match r.int()? {
            0 => None,
            _ => Some((read_intent(r)?, r.pos())),
        };
        let status = |s: i32| Some(Writer::new().int(s).data.clone());
        let Some(id) = self.am_record_of(caller.conn, frame, token) else {
            return status(RESULT_NOT_FOUND);
        };
        let x = self.am.pending.get(id)?;
        if x.canceled {
            return status(RESULT_FAILED);
        }
        let flags = x.flags;
        let (base, range) = x.intents[x.intents.len() - 1].clone();
        let fill = fill.filter(|_| flags & FLAG_IMMUTABLE == 0);
        let mut intent = base;
        if let Some((f, _)) = &fill {
            intent.fill_in(f, flags & FILL_IN_MASK);
        }
        let mask = flags_mask & !GRANT_FLAGS;
        intent.flags = (intent.flags & !mask) | (flags_values & mask);
        // The delivery: the merged summary, the record's Intent parcel and objects, then the
        // fill-in's parcel and objects after them.
        let mut payload = self.am_pending_copy(id, &intent, range, fill.is_some())?;
        if let Some((_, parcel)) = fill {
            let consumed: Vec<usize> = [token, result_index].into_iter().flatten().collect();
            let extra = self.am_payload(caller.conn, frame, parcel, &consumed, fds)?;
            let shift = payload.fds.len() as u64;
            payload.data.extend_from_slice(&extra.data);
            payload
                .objects
                .extend(extra.objects.into_iter().map(|o| match o {
                    Held::Fd(i) => Held::Fd(i + shift),
                    other => other,
                }));
            payload.fds.extend(extra.fds);
        }
        let result = |b: &mut Broker| b.am_node(caller.conn, frame, result_index);
        status(self.am_pending_dispatch(
            caller,
            id,
            (intent, payload),
            permission.as_deref(),
            (&result, request_code),
            false,
        ))
    }

    /// Fires record `id` for `sender` as the alarm manager does, the alarm's delivery `count`
    /// in a fill-in's `Intent.EXTRA_ALARM_COUNT` (AOSP `deliverLocked`; like any fill-in, an
    /// immutable record doesn't take it); no result or permission. The status
    /// (`RESULT_FAILED`: canceled).
    pub(super) fn am_pending_fire(&mut self, sender: &Caller, id: Id, count: i32) -> i32 {
        let Some(x) = self.am.pending.get(id).filter(|x| !x.canceled) else {
            return RESULT_FAILED;
        };
        let (intent, range) = x.intents[x.intents.len() - 1].clone();
        let fill = x.flags & FLAG_IMMUTABLE == 0;
        let Some(mut payload) = self.am_pending_copy(id, &intent, range, fill) else {
            return RESULT_FAILED;
        };
        if fill {
            // An empty intent but for the extra: the summary's merge changes nothing.
            let mut w = Writer::new();
            write_intent_parcel(&mut w, &Intent::default());
            w.int_bundle(&[(EXTRA_ALARM_COUNT, count)]);
            payload.data.extend_from_slice(&w.data);
        }
        self.am_pending_dispatch(sender, id, (intent, payload), None, (&|_| None, -1), true)
    }

    /// Delivers record `id`'s merged `intent` and its `payload` for `sender`, acting as the
    /// creator (see the module docs); an activity's result goes to the node `result` gives,
    /// under its request code; a broadcast is `ordered` or not. A one-shot record is
    /// canceled. The status.
    fn am_pending_dispatch(
        &mut self,
        sender: &Caller,
        id: Id,
        (intent, payload): (Intent, Payload),
        permission: Option<&str>,
        (result, request_code): (ResultTo<'_>, i32),
        ordered: bool,
    ) -> i32 {
        let Some(x) = self.am.pending.get(id) else {
            self.am_release(payload);
            return RESULT_FAILED;
        };
        let (kind, flags) = (x.kind, x.flags);
        let creator = Caller {
            conn: sender.conn,
            uid: x.creator_uid,
            package: x.creator.clone(),
        };
        if flags & FLAG_ONE_SHOT != 0 {
            self.am_pending_cancel_record(id);
        }
        if crate::verbose() {
            eprintln!(
                "I/droiduin-system: {} sends a PendingIntent of {} (kind {kind})",
                sender.package, creator.package
            );
        }
        if kind == KIND_ACTIVITY {
            let target = match self.am_resolve_activity(&creator, &intent) {
                Ok(t) => t,
                Err(s) => {
                    self.am_release(payload);
                    return s;
                }
            };
            let result_node = result(self);
            if !self.am_may_start(sender, Some(&creator.package), (&target.0, &target.1)) {
                self.am_release(payload);
                self.am_start_blocked(sender.conn, result_node, request_code);
                return RESULT_OK;
            }
            self.am_launch_activity(
                &creator,
                &intent,
                (&target.0, &target.1),
                payload,
                (result_node, &sender.package),
                request_code,
                None,
            );
        } else {
            let mut head = Writer::new();
            head.int(kind).string(permission).int(i32::from(ordered));
            self.am_schedule_for(
                &creator.package,
                Outgoing {
                    code: SCHEDULE_SEND_PENDING,
                    data: head.data,
                    payload: Some(payload),
                    binding: None,
                    display: None,
                },
                sender.conn,
            );
        }
        RESULT_OK
    }

    /// A delivery of record `id`'s Intent parcel at `range` under summary `intent` (with
    /// room announced for a fill-in after it), its objects held again and descriptors
    /// duplicated.
    fn am_pending_copy(
        &mut self,
        id: Id,
        intent: &Intent,
        range: Range<usize>,
        fill: bool,
    ) -> Option<Payload> {
        let x = self.am.pending.get(id)?;
        let mut w = Writer::new();
        let first_fill_object = x.payload.objects.len();
        write_intent(
            &mut w,
            intent,
            fill.then_some((x.flags & FILL_IN_MASK, first_fill_object)),
        );
        let mut data = w.data;
        data.extend_from_slice(x.payload.data.get(range)?);
        let copy = Payload {
            data,
            objects: x.payload.objects.clone(),
            fds: x
                .payload
                .fds
                .iter()
                .filter_map(|f| f.try_clone().ok())
                .collect(),
        };
        for o in &copy.objects {
            if let Held::Node(n) = o {
                self.am_hold(*n);
            }
        }
        Some(copy)
    }

    /// `PENDING_INFO(token)`: 1, then the kind, flags, creator uid and package, and whether
    /// it is canceled; 0 when the binder is not a record's token.
    pub(super) fn am_pending_info(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let token = r.object()?;
        let mut w = Writer::new();
        match self
            .am_record_of(caller.conn, frame, token)
            .and_then(|id| self.am.pending.get(id))
        {
            Some(x) => w
                .int(1)
                .int(x.kind)
                .int(x.flags as i32)
                .int(x.creator_uid as i32)
                .string(Some(&x.creator))
                .int(i32::from(x.canceled)),
            None => w.int(0),
        };
        Some(w.data)
    }

    /// `PENDING_CANCEL(token)`: status; only the creator may.
    pub(super) fn am_pending_cancel(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let token = r.object()?;
        let status = match self.am_record_of(caller.conn, frame, token) {
            None => RESULT_NOT_FOUND,
            Some(id) if self.am.pending.get(id)?.creator_uid != caller.uid => RESULT_DENIED,
            Some(id) => {
                self.am_pending_cancel_record(id);
                RESULT_OK
            }
        };
        Some(Writer::new().int(status).data.clone())
    }

    /// Record `id`'s token, while it is not canceled.
    pub(super) fn am_pending_live(&self, id: Id) -> Option<Id> {
        self.am
            .pending
            .get(id)
            .filter(|x| !x.canceled)
            .map(|x| x.node)
    }

    /// Whether record `id` starts an activity.
    pub(super) fn am_pending_is_activity(&self, id: Id) -> bool {
        self.am
            .pending
            .get(id)
            .is_some_and(|x| x.kind == KIND_ACTIVITY)
    }

    /// Record `id`'s kind and target, for the log: `kind 2 com.p/com.p.Receiver`, or the
    /// action when its intent names no component.
    pub(super) fn am_pending_describe(&self, id: Id) -> String {
        let Some(x) = self.am.pending.get(id) else {
            return "gone".to_owned();
        };
        let intent = x.intents.last().map(|(i, _)| i);
        let target = match intent.and_then(|i| i.component.as_ref()) {
            Some((p, c)) => format!("{p}/{c}"),
            None => intent
                .and_then(|i| i.action.clone())
                .unwrap_or_else(|| "?".to_owned()),
        };
        format!("kind {} {target}", x.kind)
    }

    /// Cancels record `id`: later sends fail and registrations make a new one; its intents
    /// and alarms go now, the record when nothing holds its token.
    fn am_pending_cancel_record(&mut self, id: Id) {
        let Some(x) = self.am.pending.get_mut(id) else {
            return;
        };
        x.canceled = true;
        let payload = std::mem::replace(&mut x.payload, empty());
        self.am_release(payload);
        self.am_alarms_remove(|a| a.record == id);
    }

    /// Cancels every record `package` created (a force stop or uninstall: AOSP's
    /// `removePendingIntentsForPackage`).
    pub(super) fn am_pending_cancel_package(&mut self, package: &str) {
        let ids: Vec<Id> = self
            .am
            .pending
            .iter()
            .filter(|(_, x)| !x.canceled && x.creator == package)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            self.am_pending_cancel_record(id);
        }
    }

    /// Record `id`'s token was freed: nothing holds it any more.
    pub(in crate::broker) fn am_pending_freed(&mut self, id: Id) {
        if let Some(x) = self.am.pending.remove(id) {
            self.am_release(x.payload);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_registrations() {
        let mut w = Writer::new();
        w.int(2).int(7).int((FLAG_UPDATE_CURRENT | 8) as i32).int(1);
        let len_at = w.data.len();
        w.int(0);
        let start = w.data.len();
        write_intent(
            &mut w,
            &Intent {
                action: Some("a".into()),
                ..Intent::default()
            },
            None,
        );
        let parcel = w.data.len();
        w.int(42).int(43);
        let len = (w.data.len() - start) as i32;
        w.data[len_at..len_at + 4].copy_from_slice(&len.to_le_bytes());
        let (kind, code, flags, intents, at) =
            read_registration(&mut Reader::new(&w.data)).unwrap();
        assert_eq!((kind, code, flags & FILL_IN_MASK), (2, 7, 8));
        assert_eq!(intents[0].0.action.as_deref(), Some("a"));
        assert_eq!(intents[0].1, parcel - at..w.data.len() - at);
        // A broadcast has one intent; a length past the end is refused.
        let mut two = w.data.clone();
        two[12..16].copy_from_slice(&2i32.to_le_bytes());
        assert!(read_registration(&mut Reader::new(&two)).is_none());
        let mut long = w.data.clone();
        long[len_at..len_at + 4].copy_from_slice(&(len + 4).to_le_bytes());
        assert!(read_registration(&mut Reader::new(&long)).is_none());
    }
}
