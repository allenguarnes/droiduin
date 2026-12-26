//! Services across apps: `startService`, `stopService`, `bindService` and `unbindService`
//! of another package's service, or of the caller's own package in another of its processes
//! (always allowed, as Android lets a uid reach its own components). The broker resolves the intent (explicit, or the visible
//! packages' filters: the first, as Android's `resolveService`), checks `exported`
//! (`Package::reachable_by`) and `android:permission` (except for the autofill
//! service the user chose, the credential providers the user enabled and the system packages'
//! system credential providers, which every app may bind: [`Broker::am_user_chosen`]), and
//! asks the target's application thread to start, stop, bind or unbind; the service's lifecycle runs there,
//! in its framework's `Services` (one `onBind` per intent, `onUnbind` when its last binding
//! goes, `onDestroy` once neither started nor bound). A binding the service answered
//! ([`PUBLISH_SERVICE`](super::PUBLISH_SERVICE)) is passed to the client's
//! `IServiceConnection` ([`CONNECTED`](super::CONNECTED)); the service's process dying
//! disconnects it ([`DISCONNECTED`](super::DISCONNECTED)), as Android's `onServiceDisconnected`.
//! A binding made with `BIND_AUTO_CREATE` then binds again, which restarts the service's
//! process, and the client is connected anew, as Android restarts a service its bound
//! clients need and, as there, only after a moment ([`RESTART_DELAY`]): an app that exits
//! takes its processes down one by one, and the services of the first ones are of no use to
//! a client about to go too (a restart then would even start the app again, over the log of
//! the run that ended). After [`RESTARTS_MAX`] deaths of one binding it stays disconnected (a crash
//! loop). A process that crashed too often (a bad process, `super::crashes`) is not
//! restarted: its bindings die (`onBindingDied`, [`BINDING_DIED`](super::BINDING_DIED)), and
//! the restart of a binding is a start nobody asked for, which a bad process doesn't get. A binding from an idle process of the service's own package whose service's
//! process exited idle is disconnected and binds again once its process is busy
//! (`super::Proc::idle`). An isolated service binds in its instance's own isolated process
//! (`super::isolated_key`); it is only bound, never started.

use std::{
    os::fd::OwnedFd,
    time::{Duration, Instant},
};

use system::{
    index::{self, Kind},
    intent::Intent,
    protocol::Frame,
};

use super::{
    Caller, Outgoing, Package, Payload, RESULT_DENIED, RESULT_NOT_FOUND, RESULT_OK,
    SCHEDULE_BIND_SERVICE, SCHEDULE_START_SERVICE, SCHEDULE_STOP_SERVICE, SCHEDULE_UNBIND_SERVICE,
    isolated_key,
    parcel::{Reader, Writer},
    proc_key, read_id, read_intent, write_id,
};
use crate::broker::{Broker, Id};

/// `Context.BIND_AUTO_CREATE`.
const BIND_AUTO_CREATE: i32 = 1;
/// `Context.BIND_ALLOW_ACTIVITY_STARTS`.
const BIND_ALLOW_ACTIVITY_STARTS: i32 = 0x200;
/// How many times one binding restarts its service's process.
const RESTARTS_MAX: u32 = 5;
/// How long after its service's process died a binding binds again
/// (`ActivityManagerConstants.SERVICE_RESTART_DURATION`).
const RESTART_DELAY: Duration = Duration::from_secs(1);

/// One `bindService` connection to another package's service.
pub(crate) struct Binding {
    pub client: Id,
    /// The client's `IServiceConnection` (held).
    connection: Id,
    /// The service's package.
    pub package: String,
    /// `BIND_ALLOW_ACTIVITY_STARTS`: the service may start activities while the client is
    /// shown (`super::background`).
    pub allow_starts: bool,
    /// The key of the service's process (`super::proc_key`).
    pub proc: String,
    component: String,
    /// What the service's `onBind` returned (held), once published.
    binder: Option<Id>,
    /// The service's process died after it was bound.
    pub dead: bool,
    /// Dead because the service's process exited idle while the client was idle too: binds
    /// again (its `restart` request) once the client is busy.
    parked: bool,
    /// For a `BIND_AUTO_CREATE` binding: its request, kept to bind again after the service's
    /// process dies, and how many times it did.
    restart: Option<Payload>,
    restarts: u32,
    /// Disconnected, and binds again then ([`RESTART_DELAY`]).
    pub again: Option<Instant>,
}

/// Why a process's bindings were lost.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Lost {
    /// It died: they bind again (`BIND_AUTO_CREATE`).
    Died,
    /// It crashed too often (`super::crashes`): they die.
    Bad,
    /// It never started.
    Failed,
    /// It exited idle, bound only by idle processes of its package.
    Parked,
}

/// A resolved service: its process's key, its package and its class.
struct Target {
    proc: String,
    package: String,
    class: String,
    /// An `android:isolatedProcess` service: `proc` is its package's main process, and each
    /// binding instance gets a process of its own instead.
    isolated: bool,
}

/// A service request's intent start in the data, its intent, and its target or the reply
/// refusing it.
type ServiceRequest = (usize, Intent, Result<Target, Vec<u8>>);

impl Broker {
    /// The service `intent` resolves to for `caller`, or the reply status (not found, or not
    /// allowed).
    fn am_resolve_service(&self, caller: &Caller, intent: &Intent) -> Result<Target, i32> {
        let packages = &self.am.packages;
        let found = packages.resolve(Kind::Service, intent, false, Some(&caller.package));
        let Some((p, c)) = found.first() else {
            return Err(RESULT_NOT_FOUND);
        };
        let own = p.uid == caller.uid;
        let chosen = !own && self.am_user_chosen(intent, p, c);
        if !chosen && !packages.bindable(&caller.package, intent, p) {
            return Err(RESULT_NOT_FOUND);
        }
        if !own
            && !chosen
            && (!p.reachable_by(caller.uid, c)
                || !packages.holds(caller.uid, c.permission.as_deref(), Some(&p.name)))
        {
            return Err(RESULT_DENIED);
        }
        Ok(Target {
            proc: proc_key(p, c),
            package: p.name.clone(),
            class: c.name.clone(),
            isolated: c.isolated(),
        })
    }

    /// Whether `intent` binds a service only the system binds on Android, one the user chose:
    /// the autofill service (`secure.autofill_service`, `BIND_AUTOFILL_SERVICE`) or an enabled
    /// credential provider (`secure.credential_service` and `credential_service_primary`,
    /// `BIND_CREDENTIAL_PROVIDER_SERVICE`); or a system credential provider of a system
    /// package (AOSP's `CredentialProviderInfoFactory.getAvailableSystemServices`, which the
    /// user doesn't choose: microG's Sign in with Google). Here any app binds it, whatever it
    /// sees, and the service's binder is the framework's host (`droiduin.autofill.AutofillHost`,
    /// `droiduin.credentials.ProviderHost`), never the service's own code.
    fn am_user_chosen(&self, intent: &Intent, p: &Package, c: &index::Component) -> bool {
        let action = intent.action.as_deref();
        let autofill = c.permission.as_deref() == Some(index::BIND_AUTOFILL_SERVICE)
            && action == Some(index::AUTOFILL_SERVICE_ACTION);
        if action == Some(index::SYSTEM_CREDENTIAL_PROVIDER_ACTION) {
            return p.system()
                && p.index
                    .system_credential_providers()
                    .any(|s| s.name == c.name);
        }
        let credentials = c.permission.as_deref() == Some(index::BIND_CREDENTIAL_PROVIDER_SERVICE)
            && action == Some(index::CREDENTIAL_PROVIDER_ACTION);
        if !autofill && !credentials {
            return false;
        }
        let Some(prefix) = self.am.packages.prefix() else {
            return false;
        };
        let Ok(store) = settings::Store::load(&settings::store_path(&prefix.root)) else {
            return false;
        };
        // Fully qualified on both sides (the store's setters, the install-time index).
        let component = (p.name.as_str(), c.name.as_str());
        if autofill {
            store.autofill_service() == Some(component)
        } else {
            store.credential_providers().contains(&component)
        }
    }

    /// Reads a request's intent and resolves its service: the intent's start in the data,
    /// the intent, and the target (or the reply).
    fn am_service_request(&self, caller: &Caller, r: &mut Reader) -> Option<ServiceRequest> {
        let at = r.pos();
        let intent = read_intent(r)?;
        let target = self
            .am_resolve_service(caller, &intent)
            .map_err(|status| Writer::new().int(status).data.clone());
        Some((at, intent, target))
    }

    /// `START_SERVICE(intent)`: status, then the service's package and class.
    pub(super) fn am_start_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let (at, intent, target) = self.am_service_request(caller, r)?;
        let Target {
            proc,
            package,
            class,
            isolated,
        } = match target {
            Ok(t) => t,
            Err(reply) => return Some(reply),
        };
        if isolated {
            eprintln!("W/droiduin-system: start of isolated service {package}/{class} refused");
            return Some(Writer::new().int(RESULT_DENIED).data.clone());
        }
        let payload = self.am_payload(caller.conn, frame, at, &[], fds)?;
        self.am_grant_intent(caller, &package, &intent);
        self.am.packages.interacted(&package, &caller.package);
        let mut head = Writer::new();
        head.string(Some(&class));
        self.am_schedule_for(
            &proc,
            Outgoing {
                code: SCHEDULE_START_SERVICE,
                data: head.data,
                payload: Some(payload),
                binding: None,
                display: None,
            },
            caller.conn,
        );
        let mut w = Writer::new();
        w.int(RESULT_OK).string(Some(&package)).string(Some(&class));
        Some(w.data)
    }

    /// `STOP_SERVICE(intent)`: 1 when the service's process runs and was told to stop it.
    pub(super) fn am_stop_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let (at, _, target) = self.am_service_request(caller, r)?;
        let (proc, class) = match target {
            Ok(t) if !t.isolated => (t.proc, t.class),
            Ok(_) => return Some(Writer::new().int(0).data.clone()),
            Err(reply) => return Some(reply),
        };
        let attached = self.am.procs.get(&proc).is_some_and(|p| p.conn.is_some());
        if !attached {
            return Some(Writer::new().int(0).data.clone());
        }
        let payload = self.am_payload(caller.conn, frame, at, &[], fds)?;
        let mut head = Writer::new();
        head.string(Some(&class));
        self.am_schedule(
            &proc,
            Outgoing {
                code: SCHEDULE_STOP_SERVICE,
                data: head.data,
                payload: Some(payload),
                binding: None,
                display: None,
            },
        );
        Some(Writer::new().int(1).data.clone())
    }

    /// `BIND_SERVICE(connection, flags, instance name, intent)`: status, then the service's
    /// package and class. The connection is called once the service answered. The instance
    /// name (`bindIsolatedService`; null for `bindService`) picks an isolated service's
    /// process; other services ignore it.
    pub(super) fn am_bind_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let connection_index = r.object()?;
        let flags = r.int()?;
        let instance = r.string()?.unwrap_or_default();
        let connection = self.am_node(caller.conn, frame, connection_index)?;
        let Some((at, intent, target)) = self.am_service_request(caller, r) else {
            self.am_drop_unheld(connection);
            return None;
        };
        let Target {
            proc,
            package,
            class,
            isolated,
        } = match target {
            Ok(t) => t,
            Err(reply) => {
                self.am_drop_unheld(connection);
                return Some(reply);
            }
        };
        let proc = match isolated {
            true => isolated_key(&package, &class, &instance),
            false => proc,
        };
        let consumed: Vec<usize> = connection_index.into_iter().collect();
        let Some(payload) = self.am_payload(caller.conn, frame, at, &consumed, fds) else {
            self.am_drop_unheld(connection);
            return None;
        };
        self.am_hold(connection);
        self.am_grant_intent(caller, &package, &intent);
        self.am.packages.interacted(&package, &caller.package);
        let restart = (flags & BIND_AUTO_CREATE != 0).then(|| self.am_copy(&payload));
        let id = self.am.bindings.insert(Binding {
            client: caller.conn,
            connection,
            package: package.clone(),
            allow_starts: flags & BIND_ALLOW_ACTIVITY_STARTS != 0,
            proc,
            component: class.clone(),
            binder: None,
            dead: false,
            parked: false,
            restart,
            restarts: 0,
            again: None,
        });
        self.am_schedule_bind(id, payload, false);
        let mut w = Writer::new();
        w.int(RESULT_OK).string(Some(&package)).string(Some(&class));
        Some(w.data)
    }

    /// `UNBIND_SERVICE(connection)`: how many bindings of the connection went.
    pub(super) fn am_unbind_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let connection = self.am_node(caller.conn, frame, r.object()?)?;
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            .filter(|(_, b)| b.client == caller.conn && b.connection == connection)
            .map(|(id, _)| id)
            .collect();
        self.am_drop_unheld(connection);
        for &id in &ids {
            self.am_unbind(id);
        }
        Some(Writer::new().int(ids.len() as i32).data.clone())
    }

    /// Asks the service's process to bind `id` with request `payload`; `again` when the broker
    /// binds it again on its own (a restart), not for the client's request.
    fn am_schedule_bind(&mut self, id: Id, payload: Payload, again: bool) {
        let Some(b) = self.am.bindings.get(id) else {
            self.am_release(payload);
            return;
        };
        let (proc, client) = (b.proc.clone(), b.client);
        let mut head = Writer::new();
        write_id(&mut head, id);
        head.string(Some(&b.component));
        let out = Outgoing {
            code: SCHEDULE_BIND_SERVICE,
            data: head.data,
            payload: Some(payload),
            binding: Some(id),
            display: None,
        };
        match again {
            true => self.am_schedule_again(&proc, out, client),
            false => self.am_schedule_for(&proc, out, client),
        }
    }

    /// Ends binding `id`: the service's process unbinds it (or never hears of it).
    fn am_unbind(&mut self, id: Id) {
        let Some(b) = self.am.bindings.remove(id) else {
            return;
        };
        let queued = self.am.procs.get_mut(&b.proc).and_then(|p| {
            let at = p.queue.iter().position(|o| o.binding == Some(id))?;
            p.queue.remove(at)
        });
        match queued {
            Some(out) => {
                if let Some(p) = out.payload {
                    self.am_release(p);
                }
            }
            None if !b.dead && b.again.is_none() => {
                let target = self
                    .am
                    .procs
                    .get(&b.proc)
                    .and_then(|p| Some((p.conn?, p.thread?)));
                if let Some((conn, thread)) = target {
                    let mut head = Writer::new();
                    write_id(&mut head, id);
                    self.am_send(conn, thread, SCHEDULE_UNBIND_SERVICE, &head.data, &[], None);
                }
            }
            None => {}
        }
        self.unref(b.connection);
        if let Some(binder) = b.binder {
            self.unref(binder);
        }
        if let Some(p) = b.restart {
            self.am_release(p);
        }
    }

    /// `PUBLISH_SERVICE(binding, binder)` (one-way), from the service's process: what its
    /// `onBind` returned (null for none), for the binding's connection.
    pub(super) fn am_publish_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let id = read_id(r)?;
        let binder_index = r.object()?;
        // An isolated process answers only its own bindings, and only it answers them.
        let from_its_process = |b: &Binding| {
            let isolated = super::isolated_parts(&b.proc).is_some();
            let attached = self.am.procs.get(&b.proc).and_then(|p| p.conn);
            !(isolated || system::am::is_isolated(caller.uid)) || attached == Some(caller.conn)
        };
        let ours = self.am.bindings.get(id).is_some_and(|b| {
            b.package == caller.package && b.binder.is_none() && !b.dead && from_its_process(b)
        });
        if !ours {
            return Some(Vec::new());
        }
        let binder = self.am_node(caller.conn, frame, binder_index);
        if let Some(n) = binder {
            self.am_hold(n);
        }
        let Some(b) = self.am.bindings.get_mut(id) else {
            return Some(Vec::new());
        };
        b.binder = binder;
        let (client, connection) = (b.client, b.connection);
        let mut head = Writer::new();
        head.string(Some(&b.package))
            .string(Some(&b.component))
            .object(binder.map(|_| 0));
        let objects: Vec<Id> = binder.into_iter().collect();
        self.am_send(
            client,
            connection,
            super::CONNECTED,
            &head.data,
            &objects,
            None,
        );
        Some(Vec::new())
    }

    /// Process `key` died: its bound clients are disconnected, and `BIND_AUTO_CREATE`
    /// bindings bind again (restarting it), unless it is a `bad` process now, whose bindings
    /// die.
    pub(super) fn am_bindings_target_died(&mut self, key: &str, bad: bool) {
        self.am_bindings_lost(key, if bad { Lost::Bad } else { Lost::Died });
    }

    /// Process `key` never started: its waiting bindings are dead.
    pub(super) fn am_bindings_failed(&mut self, key: &str) {
        self.am_bindings_lost(key, Lost::Failed);
    }

    /// Process `key` exited idle while bound by idle processes of its package: they are
    /// disconnected, and `BIND_AUTO_CREATE` bindings wait for their client to be busy
    /// ([`Broker::am_bindings_unpark`]).
    pub(super) fn am_bindings_parked(&mut self, key: &str) {
        self.am_bindings_lost(key, Lost::Parked);
    }

    /// Client `conn` is busy: its parked bindings bind again.
    pub(super) fn am_bindings_unpark(&mut self, conn: Id) {
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            .filter(|(_, b)| b.client == conn && b.parked)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            let Some(b) = self.am.bindings.get_mut(id) else {
                continue;
            };
            b.parked = false;
            b.dead = false;
            let Some(saved) = b.restart.take() else {
                continue;
            };
            let request = self.am_copy(&saved);
            if let Some(b) = self.am.bindings.get_mut(id) {
                b.restart = Some(saved);
            }
            self.am_schedule_bind(id, request, true);
        }
    }

    fn am_bindings_lost(&mut self, key: &str, lost: Lost) {
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            // One that waits to bind again lost its process already.
            .filter(|(_, b)| b.proc == key && !b.dead && (b.again.is_none() || lost == Lost::Bad))
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            let Some(b) = self.am.bindings.get_mut(id) else {
                continue;
            };
            let binder = b.binder.take();
            let (client, connection) = (b.client, b.connection);
            let mut head = Writer::new();
            head.string(Some(&b.package)).string(Some(&b.component));
            b.parked = lost == Lost::Parked && b.restart.is_some();
            // Only a binding that was connected restarts: one that never connected failed
            // to start, and starting it again would loop.
            let again = lost == Lost::Died
                && binder.is_some()
                && b.restart.is_some()
                && b.restarts < RESTARTS_MAX;
            b.dead |= !again;
            b.again = again.then(|| Instant::now() + RESTART_DELAY);
            if let Some(n) = binder {
                self.unref(n);
                self.am_send(
                    client,
                    connection,
                    super::DISCONNECTED,
                    &head.data,
                    &[],
                    None,
                );
            }
            if lost == Lost::Bad {
                self.am_send(
                    client,
                    connection,
                    super::BINDING_DIED,
                    &head.data,
                    &[],
                    None,
                );
            }
        }
    }

    /// The bindings whose service's process died [`RESTART_DELAY`] ago bind again.
    pub(super) fn am_bindings_restart(&mut self, now: Instant) {
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            .filter(|(_, b)| b.again.is_some_and(|t| t <= now))
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            let Some(b) = self.am.bindings.get_mut(id) else {
                continue;
            };
            b.again = None;
            b.restarts += 1;
            let Some(saved) = b.restart.take() else {
                continue;
            };
            if crate::verbose() {
                eprintln!(
                    "I/droiduin-system: restarting a bound service of {}",
                    b.proc
                );
            }
            let request = self.am_copy(&saved);
            if let Some(b) = self.am.bindings.get_mut(id) {
                b.restart = Some(saved);
            }
            self.am_schedule_bind(id, request, true);
        }
    }

    /// Client `conn` is gone: its bindings end.
    pub(super) fn am_bindings_client_died(&mut self, conn: Id) {
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            .filter(|(_, b)| b.client == conn)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            self.am_unbind(id);
        }
    }
}
