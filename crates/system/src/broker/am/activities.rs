//! Activities across apps: `startActivity` and `startActivityForResult` to another
//! package's activity, the result back to the caller, and who owns a binder.
//!
//! The broker resolves the intent (explicit; or implicit, `CATEGORY_DEFAULT` filters, the
//! highest priority first, an app's above 0 counting as 0 (`Packages::resolve`), exported
//! ones only for a caller targeting Android 14: no chooser, so the first the caller may start
//! (exported or its own uid's, `Package::reachable_by`, with `android:permission` held); a web
//! link only to an app approved for its host, as
//! Android 12+'s App Links, else to nothing, which leaves it to the browser), and asks
//! the target's process to start the activity ([`SCHEDULE_ACTIVITY`](super::SCHEDULE_ACTIVITY),
//! starting the app in the background if needed, with the caller's display environment, which
//! then opens its window), in the process its `android:process` names, as the app's own
//! starts do. A process that runs without a display (started for a headless
//! caller, or in the background) gets a connection to the caller's Wayland display with the
//! start (`Broker::am_call_thread`), so its window opens there as an Android process shows an
//! activity whenever one starts in it. For a result,
//! the caller passes a result receiver; the target's framework sends the activity's result
//! ([`ACTIVITY_RESULT`](super::ACTIVITY_RESULT)) and the broker hands it to the receiver
//! ([`SEND_RESULT`](super::SEND_RESULT)), with the URI grants of the result's intent for the
//! caller (a picked file the picker's provider serves). If the target's process dies first, the caller gets
//! `RESULT_CANCELED`, as on Android. The caller names its window (an xdg-foreign handle,
//! none when it has none or starts a task of its own): the activity's process gets it with
//! the start, and a window it opens for it is the caller's child, as Android shows the
//! activity in the caller's task; it only places that window. An app's start for a result of its own activity in
//! another of its processes comes here too: results don't cross its processes otherwise. A start from an app in the background is blocked
//! unless an exemption applies (`background`).

use std::os::fd::OwnedFd;

use system::{domains, index::Kind, protocol};

use system::intent::Intent;

use super::{
    Caller, Outgoing, Payload, RESULT_DENIED, RESULT_NOT_FOUND, RESULT_OK, SCHEDULE_ACTIVITY,
    SEND_RESULT,
    parcel::{Reader, Writer},
    read_id, read_intent, write_id,
};
use crate::broker::{Broker, Id, Refusal};

/// `Activity.RESULT_CANCELED`.
const RESULT_CANCELED: i32 = 0;
/// `Build.VERSION_CODES.UPSIDE_DOWN_CAKE` (Android 14).
const SDK_U: u32 = 34;
/// The longest window handle passed on (compositors make short random strings).
const MAX_HANDLE: usize = 256;

/// Where an activity's result goes.
pub(crate) struct ResultTo {
    caller: Id,
    /// The caller's result receiver (held).
    node: Id,
    request_code: i32,
    target_package: String,
    /// The process key ([`proc_key`](super::proc_key)) of the activity's process.
    target_proc: String,
    /// The process the start went to (`None` while it starts).
    pub target_conn: Option<Id>,
}

impl Broker {
    /// `START_ACTIVITY(resultTo, requestCode, window, intent)`: status, then the activity's
    /// package and class. `window`: the caller's window handle, or null.
    pub(super) fn am_start_activity(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let result_index = r.object()?;
        let request_code = r.int()?;
        let window = r.string()?.filter(|h| h.len() <= MAX_HANDLE);
        let at = r.pos();
        let intent = read_intent(r)?;
        let (package, class) = match self.am_resolve_activity(caller, &intent) {
            Ok(target) => target,
            Err(status) => return Some(Writer::new().int(status).data.clone()),
        };
        let consumed: Vec<usize> = result_index.into_iter().collect();
        let result_node = self.am_node(caller.conn, frame, result_index);
        if !self.am_may_start(caller, None, (&package, &class)) {
            self.am_start_blocked(caller.conn, result_node, request_code);
            let mut w = Writer::new();
            w.int(RESULT_OK).string(Some(&package)).string(Some(&class));
            return Some(w.data);
        }
        let payload = self.am_payload(caller.conn, frame, at, &consumed, fds)?;
        self.am_launch_activity(
            caller,
            &intent,
            (&package, &class),
            payload,
            (result_node, &caller.package),
            request_code,
            window.as_deref(),
        );
        let mut w = Writer::new();
        w.int(RESULT_OK).string(Some(&package)).string(Some(&class));
        Some(w.data)
    }

    /// The activity `intent` from `caller` starts (explicit; or implicit, the first default
    /// one `caller` may start; for a web link, the approved app's, `Packages::approved`): its
    /// package and class, or the status refusing it: not found, or denied when every match is
    /// another uid's unexported activity or needs a permission `caller` lacks (a web link: not
    /// found, so the browser opens it). Apps a web link
    /// finds with domain checks due are checked again in the background, for later links.
    pub(super) fn am_resolve_activity(
        &mut self,
        caller: &Caller,
        intent: &Intent,
    ) -> Result<(String, String), i32> {
        let packages = &self.am.packages;
        let implicit = intent.component.is_none();
        let mut found = packages.resolve(Kind::Activity, intent, implicit, None);
        // Android 14: an implicit intent (no component, no package) of an app targeting it
        // reaches exported activities only, its own too, so another app can't steer one of its
        // PendingIntents (sent as it) to an activity it keeps to itself (AOSP's
        // `SaferIntentUtils.filterNonExportedComponents`).
        let sdk = packages
            .get(&caller.package)
            .map_or(0, |p| p.index.target_sdk);
        if implicit && intent.package.is_none() && sdk >= SDK_U {
            found.retain(|(_, c)| c.exported());
        }
        // What the caller may start, as Android's resolver offers it (`ResolverListController.
        // filterIneligibleActivities`) and its start checks a single match.
        let matched = !found.is_empty();
        found.retain(|(p, c)| {
            p.reachable_by(caller.uid, c)
                && packages.holds(caller.uid, c.permission.as_deref(), Some(&p.name))
        });
        // A web link no app may take goes to the browser (not found), never a denial.
        let web = domains::web_host(intent);
        let denied = matched && found.is_empty() && web.is_none();
        let (target, due) = match web {
            Some(host) => packages.approved(&found, &host),
            None => (found.first().copied(), Vec::new()),
        };
        let result = match target {
            Some((p, c)) => Ok((p.name.clone(), c.name.clone())),
            None if denied => Err(RESULT_DENIED),
            None => Err(RESULT_NOT_FOUND),
        };
        for package in due {
            self.am_check_links(&package);
        }
        result
    }
    /// Starts activity `target` (package, class) with `payload` (summary and Intent parcel)
    /// for `caller`, its result to `result_node` (a result receiver of `caller.conn`, not
    /// held yet) under `request_code`. `result_package` is the app that result goes to, which
    /// the activity sees as its caller (`getCallingActivity`, AOSP's `resultTo`): `caller`'s
    /// own start, or the sender of `caller`'s PendingIntent (`startIntentSenderForResult`),
    /// never its creator: microG's FIDO computes the calling app's origin from it. `window`:
    /// the caller's window handle, which a window opened for the activity is a child of.
    #[allow(clippy::too_many_arguments)]
    pub(super) fn am_launch_activity(
        &mut self,
        caller: &Caller,
        intent: &Intent,
        (package, class): (&str, &str),
        payload: Payload,
        (result_node, result_package): (Option<Id>, &str),
        request_code: i32,
        window: Option<&str>,
    ) {
        self.am_grant_intent(caller, package, intent);
        self.am.packages.interacted(package, &caller.package);
        // The activity's process, as the app's own starts choose it.
        let packages = &self.am.packages;
        let key = packages
            .get(package)
            .and_then(|p| Some((p, p.index.component(Kind::Activity, class)?)))
            .map_or_else(|| package.to_owned(), |(p, c)| super::proc_key(p, c));
        let target_conn = self.am.procs.get(&key).and_then(|p| p.conn);
        let result = result_node.map(|node| {
            self.am_hold(node);
            self.am.results.insert(ResultTo {
                caller: caller.conn,
                node,
                request_code,
                target_package: package.to_owned(),
                target_proc: key.clone(),
                target_conn,
            })
        });
        let mut head = Writer::new();
        match result {
            Some(id) => write_id(&mut head, id),
            None => {
                head.int(0).int(0);
            }
        }
        head.string(Some(result_package))
            .string(Some(class))
            .string(window);
        let display = self.am_display_env(caller.conn);
        self.am_schedule_for(
            &key,
            Outgoing {
                code: SCHEDULE_ACTIVITY,
                data: head.data,
                payload: Some(payload),
                binding: None,
                display: display.and_then(|env| system::client::wayland_socket(&env)),
            },
            caller.conn,
        );
    }

    /// A start `caller` asked for was blocked (`background`): nothing starts, as AOSP's
    /// aborted start, and its result receiver `result_node` (not held), if any, gets
    /// `RESULT_CANCELED` under `request_code`.
    pub(super) fn am_start_blocked(
        &mut self,
        caller: Id,
        result_node: Option<Id>,
        request_code: i32,
    ) {
        let Some(node) = result_node else {
            return;
        };
        let mut head = Writer::new();
        head.int(request_code).int(RESULT_CANCELED).int(0);
        self.am_send(caller, node, SEND_RESULT, &head.data, &[], None);
        self.am_drop_unheld(node);
    }

    /// `ACTIVITY_RESULT(result, resultCode, hasData, [intent])` (one-way), from the
    /// activity's process.
    pub(super) fn am_activity_result(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let id = read_id(r)?;
        let code = r.int()?;
        let has_data = r.int()? != 0;
        let ours = self
            .am
            .results
            .get(id)
            .is_some_and(|x| x.target_package == caller.package);
        if !ours {
            return Some(Vec::new());
        }
        let (payload, intent) = match has_data {
            true => {
                let at = r.pos();
                let intent = read_intent(r);
                (
                    Some(self.am_payload(caller.conn, frame, at, &[], fds)?),
                    intent,
                )
            }
            false => (None, None),
        };
        let x = self.am.results.remove(id)?;
        // AOSP's `sendActivityResult`: the result's URI grants go to the app getting it.
        if let Some(intent) = intent
            && let Some(to) = self.conns.get(x.caller).map(|c| c.package.clone())
        {
            self.am_grant_intent(caller, &to, &intent);
        }
        let mut head = Writer::new();
        head.int(x.request_code)
            .int(code)
            .int(i32::from(payload.is_some()));
        self.am_send(x.caller, x.node, SEND_RESULT, &head.data, &[], payload);
        self.unref(x.node);
        Some(Vec::new())
    }

    /// The process of key `key` attached as `conn`: results of starts made before it came
    /// are now its.
    pub(super) fn am_results_attached(&mut self, key: &str, conn: Id) {
        for (_, x) in self.am.results.iter_mut() {
            if x.target_proc == key && x.target_conn.is_none() {
                x.target_conn = Some(conn);
            }
        }
    }

    /// The target process `conn` of key `key` died (or, `None`, never started): its
    /// callers get `RESULT_CANCELED`.
    pub(super) fn am_results_failed(&mut self, key: &str, conn: Option<Id>) {
        let ids: Vec<Id> = self
            .am
            .results
            .iter()
            .filter(|(_, x)| x.target_proc == key && x.target_conn == conn)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            let Some(x) = self.am.results.remove(id) else {
                continue;
            };
            let mut head = Writer::new();
            head.int(x.request_code).int(RESULT_CANCELED).int(0);
            self.am_send(x.caller, x.node, SEND_RESULT, &head.data, &[], None);
            self.unref(x.node);
        }
    }

    pub(super) fn am_results_caller_died(&mut self, conn: Id) {
        let ids: Vec<Id> = self
            .am
            .results
            .iter()
            .filter(|(_, x)| x.caller == conn)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            if let Some(x) = self.am.results.remove(id) {
                self.unref(x.node);
            }
        }
    }

    /// `BINDER_OWNER(binder)`: the uid and package of the process that owns `binder`, or -1
    /// and null when that process is gone.
    pub(super) fn am_binder_owner(
        &mut self,
        caller: &Caller,
        txn: u64,
        frame: &protocol::Frame,
        r: &mut Reader,
    ) -> Result<(), Refusal> {
        let index = r.object().flatten();
        let node = index.and_then(|i| {
            let o = frame.objects().nth(i)?;
            match o.kind {
                protocol::HANDLE => self.handle_node(caller.conn, o.value as u32),
                // Its own binder: no node needed.
                _ => None,
            }
        });
        let own = index
            .and_then(|i| frame.objects().nth(i))
            .is_some_and(|o| o.kind == protocol::BINDER);
        let owner = match own {
            true => Some(caller.conn),
            false => node.and_then(|n| self.nodes.get(n)?.owner),
        };
        let mut w = Writer::new();
        match owner.and_then(|c| self.conns.get(c)) {
            Some(c) => w.int(c.uid as i32).string(Some(&c.package)),
            None => w.int(-1).string(None),
        };
        self.result(caller.conn, txn, protocol::OK, None, &w.data);
        Ok(())
    }
}
