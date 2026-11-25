//! Services across apps: `startService`, `stopService`, `bindService` and `unbindService`
//! of another package's service. The broker resolves the intent (explicit, or the visible
//! packages' filters), checks `exported` and `android:permission`, and asks the target's
//! application thread to start, stop, bind or unbind; the service's lifecycle runs there,
//! in its framework's `Services` (one `onBind` per intent, `onUnbind` when its last binding
//! goes, `onDestroy` once neither started nor bound). A binding the service answered
//! ([`PUBLISH_SERVICE`](super::PUBLISH_SERVICE)) is passed to the client's
//! `IServiceConnection` ([`CONNECTED`](super::CONNECTED)); the service's process dying
//! disconnects it ([`DISCONNECTED`](super::DISCONNECTED)), as Android's `onServiceDisconnected`.
//! Not restarted afterwards.

use std::os::fd::OwnedFd;

use system::{index::Kind, intent::Intent, protocol::Frame};

use super::{
    Caller, Outgoing, RESULT_DENIED, RESULT_NOT_FOUND, RESULT_OK, SCHEDULE_BIND_SERVICE,
    SCHEDULE_START_SERVICE, SCHEDULE_STOP_SERVICE, SCHEDULE_UNBIND_SERVICE,
    parcel::{Reader, Writer},
    read_id, read_intent, write_id,
};
use crate::broker::{Broker, Id};

/// One `bindService` connection to another package's service.
pub(crate) struct Binding {
    pub client: Id,
    /// The client's `IServiceConnection` (held).
    connection: Id,
    pub package: String,
    component: String,
    /// What the service's `onBind` returned (held), once published.
    binder: Option<Id>,
    /// The service's process died after it was bound.
    pub dead: bool,
}

/// A service request's intent start in the data, its intent, and its target (package and
/// class) or the reply refusing it.
type ServiceRequest = (usize, Intent, Result<(String, String), Vec<u8>>);

impl Broker {
    /// The service `intent` resolves to for `caller`: its package and class, or the reply
    /// status (not found, or not allowed).
    fn am_resolve_service(
        &self,
        caller: &Caller,
        intent: &Intent,
    ) -> Result<(String, String), i32> {
        let packages = &self.am.packages;
        let found = packages.resolve(Kind::Service, intent, false, Some(&caller.package));
        let Some((p, c)) = found.first() else {
            return Err(RESULT_NOT_FOUND);
        };
        if !packages.sees(&caller.package, &p.name) {
            return Err(RESULT_NOT_FOUND);
        }
        let own = p.name == caller.package;
        if !own && !c.exported() {
            return Err(RESULT_DENIED);
        }
        if !packages.holds(caller.uid, c.permission.as_deref(), Some(&p.name)) {
            return Err(RESULT_DENIED);
        }
        Ok((p.name.clone(), c.name.clone()))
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
        let (package, class) = match target {
            Ok(t) => t,
            Err(reply) => return Some(reply),
        };
        let payload = self.am_payload(caller.conn, frame, at, &[], fds)?;
        self.am_grant_intent(caller, &package, &intent);
        let mut head = Writer::new();
        head.string(Some(&class));
        self.am_schedule(
            &package,
            Outgoing {
                code: SCHEDULE_START_SERVICE,
                data: head.data,
                payload: Some(payload),
                binding: None,
            },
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
        let (package, class) = match target {
            Ok(t) => t,
            Err(reply) => return Some(reply),
        };
        let attached = self
            .am
            .procs
            .get(&package)
            .is_some_and(|p| p.conn.is_some());
        if !attached {
            return Some(Writer::new().int(0).data.clone());
        }
        let payload = self.am_payload(caller.conn, frame, at, &[], fds)?;
        let mut head = Writer::new();
        head.string(Some(&class));
        self.am_schedule(
            &package,
            Outgoing {
                code: SCHEDULE_STOP_SERVICE,
                data: head.data,
                payload: Some(payload),
                binding: None,
            },
        );
        Some(Writer::new().int(1).data.clone())
    }

    /// `BIND_SERVICE(connection, flags, intent)`: status, then the service's package and
    /// class. The connection is called once the service answered.
    pub(super) fn am_bind_service(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let connection_index = r.object()?;
        let _flags = r.int()?;
        let connection = self.am_node(caller.conn, frame, connection_index)?;
        let Some((at, intent, target)) = self.am_service_request(caller, r) else {
            self.am_drop_unheld(connection);
            return None;
        };
        let (package, class) = match target {
            Ok(t) => t,
            Err(reply) => {
                self.am_drop_unheld(connection);
                return Some(reply);
            }
        };
        let consumed: Vec<usize> = connection_index.into_iter().collect();
        let Some(payload) = self.am_payload(caller.conn, frame, at, &consumed, fds) else {
            self.am_drop_unheld(connection);
            return None;
        };
        self.am_hold(connection);
        self.am_grant_intent(caller, &package, &intent);
        let id = self.am.bindings.insert(Binding {
            client: caller.conn,
            connection,
            package: package.clone(),
            component: class.clone(),
            binder: None,
            dead: false,
        });
        let mut head = Writer::new();
        write_id(&mut head, id);
        head.string(Some(&class));
        self.am_schedule(
            &package,
            Outgoing {
                code: SCHEDULE_BIND_SERVICE,
                data: head.data,
                payload: Some(payload),
                binding: Some(id),
            },
        );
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

    /// Ends binding `id`: the service's process unbinds it (or never hears of it).
    fn am_unbind(&mut self, id: Id) {
        let Some(b) = self.am.bindings.remove(id) else {
            return;
        };
        let queued = self.am.procs.get_mut(&b.package).and_then(|p| {
            let at = p.queue.iter().position(|o| o.binding == Some(id))?;
            p.queue.remove(at)
        });
        match queued {
            Some(out) => {
                if let Some(p) = out.payload {
                    self.am_release(p);
                }
            }
            None if !b.dead => {
                let target = self
                    .am
                    .procs
                    .get(&b.package)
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
        let ours = self
            .am
            .bindings
            .get(id)
            .is_some_and(|b| b.package == caller.package && b.binder.is_none() && !b.dead);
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

    /// The process of `package` died: its bound clients are disconnected.
    pub(super) fn am_bindings_target_died(&mut self, package: &str) {
        let ids: Vec<Id> = self
            .am
            .bindings
            .iter()
            .filter(|(_, b)| b.package == package && !b.dead)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            let Some(b) = self.am.bindings.get_mut(id) else {
                continue;
            };
            b.dead = true;
            let binder = b.binder.take();
            let (client, connection) = (b.client, b.connection);
            let mut head = Writer::new();
            head.string(Some(&b.package)).string(Some(&b.component));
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
        }
    }

    /// `package` never started: its waiting bindings are dead.
    pub(super) fn am_bindings_failed(&mut self, package: &str) {
        self.am_bindings_target_died(package);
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
