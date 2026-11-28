//! The sandboxed app's PipeWire connections, held to what its permissions allow (host side).
//!
//! The sandbox has no PipeWire socket. The app's process asks its host process for a
//! connection (`pipewire` for audio, `camera` for the camera portal's remote), and the host
//! hands one over only after giving that client an explicit permission on every object of
//! the daemon, from a connection of its own (PipeWire's access control,
//! `pw_client_update_permissions`, as xdg-desktop-portal does for the cameras; the user's
//! PipeWire and WirePlumber configuration stay as they are):
//!
//! - the connection itself, the core and the `client-node` factory (to make streams);
//! - its own nodes and their ports, in full;
//! - audio: the sinks, to play (read only: a sink's volume, routes and links stay out of
//!   reach); the sources only while the microphone is Allow;
//! - camera: the camera nodes (`media.class = Video/Source`, `media.role = Camera`) only
//!   while the camera is Allow;
//! - nothing else: no other client, no other client's streams, no metadata (default nodes,
//!   targets), no device, no factory to link or make nodes with, the monitor ports of
//!   sinks included.
//!
//! PipeWire links a stream to a node only when the stream's client sees that node
//! (`impl-link.c` `check_owner_permissions`), so a session manager links no source to a
//! stream of an app not allowed the microphone, and removing a permission tears its links
//! down at once. What permissions can't express, the host undoes as soon as the daemon
//! announces it: a link into one of the app's streams from a node it may not record (a
//! sink's monitor), and an app's node that isn't a stream (a sink or camera other apps would
//! be routed to). Each object gets its own entry, so a session manager setting the client's
//! default permission (WirePlumber gives every client one) reaches only objects newer than
//! the host's next round trip; the host sets the default back to nothing whenever the
//! client's properties change (WirePlumber marks its access first).
//!
//! When a permission changes, the app's connections are updated live; a camera taken back
//! ends the camera connections. The host's connection and the app's are checked to reach the
//! same daemon (its cookie) before any permission is set, and before the hand-over the
//! connection lists what it sees itself: anything beyond what the permissions allow, or any
//! failure on the way, and the app gets no connection.
//!
//! Spec: <https://docs.pipewire.org/page_access.html>.

use std::{
    cell::{Cell, RefCell},
    collections::HashMap,
    io,
    os::fd::OwnedFd,
    rc::Rc,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    time::Duration,
};

use pipewire as pw;
use pw::{
    client::Client,
    permissions::{Permission, PermissionFlags as P},
    types::ObjectType,
};

/// What a connection is for.
#[derive(Clone, Copy, PartialEq, Debug)]
pub(super) enum Kind {
    Audio,
    Camera,
}

/// What the app's permissions allow, of what PipeWire can reach.
#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub(super) struct Policy {
    pub(super) microphone: bool,
    pub(super) camera: bool,
}

/// How long a connection may take to be ready.
const READY: Duration = Duration::from_secs(5);

/// The host's PipeWire connection, on a thread of its own.
pub(super) struct Gate {
    tx: pw::channel::Sender<Message>,
    /// Set when the daemon went away: a new gate is needed.
    dead: Arc<AtomicBool>,
}

enum Message {
    /// Restrict the connection on this fd (new to the daemon, or the camera portal's), then
    /// answer with it.
    Open(Kind, OwnedFd, mpsc::Sender<io::Result<OwnedFd>>),
    Policy(Policy),
}

impl Gate {
    /// Connects to the daemon (`PIPEWIRE_RUNTIME_DIR`/`PIPEWIRE_REMOTE`, as libpipewire).
    pub(super) fn start(package: &str, policy: Policy) -> Result<Gate, String> {
        let dead = Arc::new(AtomicBool::new(false));
        let flag = dead.clone();
        let package = package.to_owned();
        let tx = crate::pipewire_loop::spawn(
            "droiduin-pipewire-gate",
            move |mainloop, context| State::connect(mainloop, context, package, policy, flag),
            |message, state: &Rc<State>| state.handle(message),
        )?;
        Ok(Gate { tx, dead })
    }

    pub(super) fn is_dead(&self) -> bool {
        self.dead.load(Ordering::Relaxed)
    }

    /// `fd` (a connection nothing has used, or the camera portal's), restricted to `kind`.
    pub(super) fn open(&self, kind: Kind, fd: OwnedFd) -> io::Result<OwnedFd> {
        let (reply, answer) = mpsc::channel();
        self.tx
            .send(Message::Open(kind, fd, reply))
            .map_err(|_| io::Error::other("the PipeWire gate stopped"))?;
        answer
            .recv_timeout(READY)
            .map_err(|_| io::Error::other("PipeWire did not take the connection"))?
    }

    pub(super) fn set_policy(&self, policy: Policy) {
        let _ = self.tx.send(Message::Policy(policy));
    }
}

/// An object of the daemon, as far as the permissions go.
#[derive(Clone, Debug, PartialEq)]
enum Object {
    Client,
    /// `client` owns it (`client.id`); `class` is its `media.class`.
    Node {
        client: Option<u32>,
        class: Option<String>,
        camera: bool,
    },
    /// A port of node `node`.
    Port {
        node: Option<u32>,
    },
    Link {
        output: u32,
        input: u32,
    },
    /// A factory; `client_node` for the one streams are made with.
    Factory {
        client_node: bool,
    },
    Other,
}

impl Object {
    fn of(global: &pw::registry::GlobalObject<&pw::spa::utils::dict::DictRef>) -> Object {
        let get = |k: &str| global.props.and_then(|p| p.get(k));
        let num = |k: &str| get(k).and_then(|v| v.parse().ok());
        match global.type_ {
            ObjectType::Client => Object::Client,
            ObjectType::Node => Object::Node {
                client: num("client.id"),
                class: get("media.class").map(str::to_owned),
                camera: get("media.class") == Some("Video/Source")
                    && get("media.role") == Some("Camera"),
            },
            ObjectType::Port => Object::Port {
                node: num("node.id"),
            },
            ObjectType::Link => match (num("link.output.node"), num("link.input.node")) {
                (Some(output), Some(input)) => Object::Link { output, input },
                _ => Object::Other,
            },
            ObjectType::Factory => Object::Factory {
                client_node: get("factory.name") == Some("client-node"),
            },
            _ => Object::Other,
        }
    }
}

/// The daemon's objects by id.
type Objects = HashMap<u32, Object>;

/// Whether `node` is one of client `me`'s.
fn owns(objects: &Objects, me: u32, node: u32) -> bool {
    matches!(objects.get(&node), Some(Object::Node { client: Some(c), .. }) if *c == me)
}

/// Whether a stream of `kind` may record from `node` (its output linked into the stream).
fn records(kind: Kind, policy: Policy, node: &Object) -> bool {
    let Object::Node { class, camera, .. } = node else {
        return false;
    };
    match kind {
        Kind::Audio => {
            policy.microphone
                && matches!(
                    class.as_deref(),
                    Some("Audio/Source" | "Audio/Source/Virtual")
                )
        }
        Kind::Camera => policy.camera && *camera,
    }
}

/// What client `me`, a connection of `kind`, may do with object `id`.
fn permission(kind: Kind, policy: Policy, me: u32, id: u32, objects: &Objects) -> P {
    let Some(object) = objects.get(&id) else {
        return P::empty();
    };
    match object {
        Object::Client if id == me => P::R | P::W | P::X,
        Object::Factory { client_node: true } => P::R,
        Object::Node {
            client: Some(c), ..
        } if *c == me => P::R | P::W | P::X,
        Object::Port { node: Some(node) } if owns(objects, me, *node) => P::R | P::W | P::X,
        Object::Node { class, .. } => {
            if kind == Kind::Audio && class.as_deref() == Some("Audio/Sink") {
                P::R
            } else if records(kind, policy, object) {
                // The camera's formats are asked for (a method call).
                if kind == Kind::Camera {
                    P::R | P::X
                } else {
                    P::R
                }
            } else {
                P::empty()
            }
        }
        _ => P::empty(),
    }
}

/// Why object `id`, new on the daemon, is something client `me` must not have: a node of its
/// that isn't a stream, or a link into one of its streams from a node it may not record.
fn unwanted(
    kind: Kind,
    policy: Policy,
    me: u32,
    id: u32,
    objects: &Objects,
) -> Option<&'static str> {
    match objects.get(&id)? {
        Object::Node {
            client: Some(c),
            class,
            ..
        } if *c == me && !class.as_deref().is_some_and(|c| c.starts_with("Stream/")) => {
            Some("a node that is not a stream")
        }
        Object::Link { output, input }
            if owns(objects, me, *input)
                && !owns(objects, me, *output)
                && !objects
                    .get(output)
                    .is_some_and(|o| records(kind, policy, o)) =>
        {
            Some("a link from a node it may not record")
        }
        _ => None,
    }
}

/// The permissions of client `me` on every object; the ports' last: PipeWire checks a link
/// again when a port's permission is set (`impl-link.c`), against its nodes' as they are by
/// then, so a source taken back unlinks.
fn all_permissions(kind: Kind, policy: Policy, me: u32, objects: &Objects) -> Vec<Permission> {
    let mut ids: Vec<u32> = objects
        .keys()
        .copied()
        .filter(|&id| id != pw::core::PW_ID_CORE)
        .collect();
    ids.sort_by_key(|id| (matches!(objects[id], Object::Port { .. }), *id));
    let mut list = vec![
        // Objects the client has no entry for (newer ones, until they get theirs).
        Permission::new(pw::sys::PW_ID_ANY, P::empty()),
        Permission::new(pw::core::PW_ID_CORE, P::R | P::X),
    ];
    list.extend(
        ids.into_iter()
            .map(|id| Permission::new(id, permission(kind, policy, me, id, objects))),
    );
    list
}

/// An app connection the host restricts.
struct Managed {
    kind: Kind,
    client: Client,
    _listener: pw::client::ClientListener,
}

/// A connection on its way to the app.
struct Pending {
    token: u64,
    kind: Kind,
    /// Taken when the connection goes to the app.
    fd: Option<OwnedFd>,
    reply: mpsc::Sender<io::Result<OwnedFd>>,
    core: pw::core::CoreRc,
    _listener: pw::core::Listener,
    /// The daemon's cookie, as the connection sees it.
    cookie: Rc<Cell<Option<u32>>>,
    stage: Stage,
    /// The connection's own registry and what it shows, for the check.
    view: Option<(pw::registry::RegistryRc, pw::registry::Listener)>,
    shown: Rc<RefCell<Vec<u32>>>,
}

/// Where a pending connection is, each stage a round trip.
#[derive(Clone, Copy, PartialEq)]
enum Stage {
    /// Its `hello`, synced on the connection.
    Hello(i32),
    /// Client `.0`, synced on the host's connection: its registry has announced the client,
    /// which PipeWire binds only then.
    Known(u32, i32),
    /// Client `.0`'s permissions, set and synced on the host's connection.
    Restricted(u32, i32),
    /// What client `.0` sees, listed and synced on the connection itself.
    Checked(u32, i32),
}

struct State {
    package: String,
    context: pw::context::ContextRc,
    mainloop: pw::main_loop::MainLoopRc,
    core: pw::core::CoreRc,
    registry: pw::registry::RegistryRc,
    cookie: Cell<Option<u32>>,
    policy: Cell<Policy>,
    objects: RefCell<Objects>,
    managed: RefCell<HashMap<u32, Managed>>,
    pending: RefCell<Vec<Pending>>,
    retired: RefCell<Vec<Pending>>,
    /// Fires [`State::finish`].
    finish: std::cell::OnceCell<pw::loop_::TimerSource<'static>>,
    next_token: Cell<u64>,
    dead: Arc<AtomicBool>,
    listeners: RefCell<Vec<Box<dyn std::any::Any>>>,
}

impl State {
    fn connect(
        mainloop: &pw::main_loop::MainLoopRc,
        context: &pw::context::ContextRc,
        package: String,
        policy: Policy,
        dead: Arc<AtomicBool>,
    ) -> Result<Rc<State>, String> {
        let core = context.connect_rc(None).map_err(|e| e.to_string())?;
        let registry = core.get_registry_rc().map_err(|e| e.to_string())?;
        let state = Rc::new(State {
            package,
            context: context.clone(),
            mainloop: mainloop.clone(),
            core,
            registry,
            cookie: Cell::new(None),
            policy: Cell::new(policy),
            objects: RefCell::default(),
            managed: RefCell::default(),
            pending: RefCell::default(),
            retired: RefCell::default(),
            finish: std::cell::OnceCell::new(),
            next_token: Cell::new(0),
            dead,
            listeners: RefCell::default(),
        });
        let weak = Rc::downgrade(&state);
        let core_listener = state
            .core
            .add_listener_local()
            .info({
                let weak = weak.clone();
                move |info| {
                    if let Some(state) = weak.upgrade() {
                        state.cookie.set(Some(info.cookie()));
                    }
                }
            })
            .done({
                let weak = weak.clone();
                move |id, seq| {
                    if let Some(state) = weak.upgrade()
                        && id == pw::core::PW_ID_CORE
                    {
                        state.settled(seq.seq());
                    }
                }
            })
            .error({
                let weak = weak.clone();
                move |id, _, _, message| {
                    if let Some(state) = weak.upgrade()
                        && id == pw::core::PW_ID_CORE
                    {
                        eprintln!("W/droiduin: PipeWire gate: connection lost ({message})");
                        state.dead.store(true, Ordering::Relaxed);
                        state.mainloop.quit();
                    }
                }
            })
            .register();
        // The loop runs for the thread's life, so the timer may borrow it for good.
        let lp: &'static pw::main_loop::MainLoopRc = Box::leak(Box::new(mainloop.clone()));
        let timer = lp.loop_().add_timer({
            let weak = weak.clone();
            move |_| {
                if let Some(state) = weak.upgrade() {
                    state.finish();
                }
            }
        });
        let _ = state.finish.set(timer);
        let registry_listener = state
            .registry
            .add_listener_local()
            .global({
                let weak = weak.clone();
                move |global| {
                    if let Some(state) = weak.upgrade() {
                        state.added(global.id, Object::of(global));
                    }
                }
            })
            .global_remove(move |id| {
                if let Some(state) = weak.upgrade() {
                    state.objects.borrow_mut().remove(&id);
                    state.managed.borrow_mut().remove(&id);
                }
            })
            .register();
        state.listeners.borrow_mut().extend([
            Box::new(core_listener) as Box<dyn std::any::Any>,
            Box::new(registry_listener),
        ]);
        Ok(state)
    }

    fn handle(self: &Rc<Self>, message: Message) {
        match message {
            Message::Open(kind, fd, reply) => {
                if let Err(e) = self.open(kind, fd, reply.clone()) {
                    let _ = reply.send(Err(e));
                }
            }
            Message::Policy(policy) => self.set_policy(policy),
        }
    }

    /// Starts restricting the connection on `fd`: connects over a copy (`hello`; the app's
    /// own `hello` later starts it afresh) and waits for its client's id.
    fn open(
        self: &Rc<Self>,
        kind: Kind,
        fd: OwnedFd,
        reply: mpsc::Sender<io::Result<OwnedFd>>,
    ) -> io::Result<()> {
        let core = self
            .context
            .connect_fd_rc(fd.try_clone()?, None)
            .map_err(io::Error::other)?;
        let seq = core.sync(0).map_err(io::Error::other)?.seq();
        let token = self.next_token.get();
        self.next_token.set(token + 1);
        let cookie: Rc<Cell<Option<u32>>> = Rc::default();
        let weak = Rc::downgrade(self);
        let listener = core
            .add_listener_local()
            .info({
                let cookie = cookie.clone();
                move |info| cookie.set(Some(info.cookie()))
            })
            .done(move |id, done| {
                if id == pw::core::PW_ID_CORE
                    && let Some(state) = weak.upgrade()
                {
                    state.answered(token, done.seq());
                }
            })
            .register();
        self.pending.borrow_mut().push(Pending {
            token,
            kind,
            fd: Some(fd),
            reply,
            core,
            _listener: listener,
            cookie,
            stage: Stage::Hello(seq),
            view: None,
            shown: Rc::default(),
        });
        Ok(())
    }

    /// Pending connection `token`'s sync `seq` is done: after its `hello`, its client gets
    /// its permissions; after the check, it goes to the app if it shows nothing more than
    /// they allow. Any failure refuses it: the app never gets a connection the host could not
    /// restrict.
    fn answered(self: &Rc<Self>, token: u64, seq: i32) {
        let mut pending = self.pending.borrow_mut();
        let Some(i) = pending.iter().position(|p| p.token == token) else {
            return;
        };
        let p = &mut pending[i];
        let result = match p.stage {
            Stage::Hello(s) if s == seq => self.restrict_new(p),
            Stage::Checked(me, s) if s == seq => match self.leak(p.kind, me, &p.shown) {
                None => {
                    let p = pending.remove(i);
                    self.retire(p);
                    return;
                }
                Some(id) => Err(io::Error::other(format!(
                    "the connection still shows object {id}"
                ))),
            },
            _ => return,
        };
        if let Err(e) = result {
            let p = pending.remove(i);
            eprintln!(
                "W/droiduin: PipeWire: no connection for {}: {e}",
                self.package
            );
            let _ = p.reply.send(Err(e));
            self.retire(Pending { fd: None, ..p });
        }
    }

    /// Learns the client behind `p`, then waits for a round trip on the host's own connection,
    /// after which the host knows its daemon's cookie (see [`Self::settled`]).
    fn restrict_new(self: &Rc<Self>, p: &mut Pending) -> io::Result<()> {
        let me = client_id(&p.core)
            .ok_or_else(|| io::Error::other("PipeWire gave the connection no client"))?;
        let seq = self.core.sync(0).map_err(io::Error::other)?.seq();
        p.stage = Stage::Known(me, seq);
        Ok(())
    }

    /// The host's sync `seq` is done: a client it has seen gets its permissions; one whose
    /// permissions it set lists what it sees.
    fn settled(self: &Rc<Self>, seq: i32) {
        let mut pending = self.pending.borrow_mut();
        let Some(i) = pending.iter().position(
            |p| matches!(p.stage, Stage::Known(_, s) | Stage::Restricted(_, s) if s == seq),
        ) else {
            return;
        };
        let p = &mut pending[i];
        if let Stage::Known(me, _) = p.stage {
            // The daemon sends the host its info before answering any later sync, so the
            // host's cookie is known here, whichever socket the loop read first. Permissions
            // go only to a client of the same daemon.
            if p.cookie.get().is_none() || p.cookie.get() != self.cookie.get() {
                let p = pending.remove(i);
                eprintln!(
                    "W/droiduin: PipeWire: no connection for {}: the connection is not to the \
                     daemon the host restricts",
                    self.package
                );
                let _ = p.reply.send(Err(io::Error::other(
                    "the connection is not to the daemon the host restricts",
                )));
                self.retire(Pending { fd: None, ..p });
                return;
            }
            let restricted = self
                .manage(p.kind, me)
                .and_then(|()| self.core.sync(0))
                .map(|seq| p.stage = Stage::Restricted(me, seq.seq()));
            if let Err(e) = restricted {
                let p = pending.remove(i);
                let _ = p.reply.send(Err(io::Error::other(e)));
                self.retire(Pending { fd: None, ..p });
            }
            return;
        }
        let Stage::Restricted(me, _) = p.stage else {
            return;
        };
        let listed = p.core.get_registry_rc().and_then(|registry| {
            let shown = p.shown.clone();
            let listener = registry
                .add_listener_local()
                .global(move |g| shown.borrow_mut().push(g.id))
                .register();
            let seq = p.core.sync(0)?.seq();
            Ok((registry, listener, seq))
        });
        match listed {
            Ok((registry, listener, seq)) => {
                p.view = Some((registry, listener));
                p.stage = Stage::Checked(me, seq);
            }
            Err(e) => {
                let p = pending.remove(i);
                let _ = p.reply.send(Err(io::Error::other(e)));
                self.retire(Pending { fd: None, ..p });
            }
        }
    }

    /// Ends the host's use of `p`'s connection, then (still holding its fd, when it passed)
    /// hands it to the app, from a timer: a core destroyed from within its own or another
    /// core's event stopped the loop's dispatching under load (no event reached the host after
    /// a hand-over), and a core kept past the hand-over would read the app's messages.
    fn retire(&self, p: Pending) {
        self.retired.borrow_mut().push(p);
        if let Some(timer) = self.finish.get() {
            let _ = timer.update_timer(Some(Duration::from_nanos(1)), None);
        }
    }

    /// Closes the host's side of the retired connections and hands over those that passed.
    fn finish(&self) {
        let retired = std::mem::take(&mut *self.retired.borrow_mut());
        for mut p in retired {
            let fd = p.fd.take();
            let reply = p.reply.clone();
            // The app's `hello` starts the connection again.
            drop(p);
            if let Some(fd) = fd {
                let _ = reply.send(Ok(fd));
            }
        }
    }

    /// An object client `me` sees though it may not, if any.
    fn leak(&self, kind: Kind, me: u32, shown: &RefCell<Vec<u32>>) -> Option<u32> {
        let objects = self.objects.borrow();
        let policy = self.policy.get();
        shown.borrow().iter().copied().find(|&id| {
            id != pw::core::PW_ID_CORE && permission(kind, policy, me, id, &objects).is_empty()
        })
    }

    /// Binds app client `id` and gives it its permissions.
    fn manage(self: &Rc<Self>, kind: Kind, id: u32) -> Result<(), pw::Error> {
        let object = pw::registry::GlobalObject {
            id,
            permissions: P::empty(),
            type_: ObjectType::Client,
            version: 3,
            props: None::<&pw::spa::utils::dict::DictRef>,
        };
        let client: Client = self.registry.bind(&object)?;
        let weak = Rc::downgrade(self);
        // A session manager marks the client's access, then sets its default permission.
        let listener = client
            .add_listener_local()
            .info(move |info| {
                if info
                    .change_mask()
                    .contains(pw::client::ClientChangeMask::PROPS)
                    && let Some(state) = weak.upgrade()
                {
                    state.restrict(id);
                }
            })
            .register();
        self.managed.borrow_mut().insert(
            id,
            Managed {
                kind,
                client,
                _listener: listener,
            },
        );
        self.restrict(id);
        Ok(())
    }

    /// Sets every permission of app client `id`.
    fn restrict(&self, id: u32) {
        let managed = self.managed.borrow();
        let Some(m) = managed.get(&id) else { return };
        let objects = self.objects.borrow();
        m.client
            .update_permissions(&all_permissions(m.kind, self.policy.get(), id, &objects));
    }

    /// A new object: each app client gets its permission on it, and what it must not have
    /// goes.
    fn added(&self, id: u32, object: Object) {
        self.objects.borrow_mut().insert(id, object);
        let policy = self.policy.get();
        let objects = self.objects.borrow();
        for (&me, m) in self.managed.borrow().iter() {
            let permission = permission(m.kind, policy, me, id, &objects);
            m.client
                .update_permissions(&[Permission::new(id, permission)]);
            if let Some(why) = unwanted(m.kind, policy, me, id, &objects) {
                eprintln!("W/droiduin: PipeWire: removed {}'s {why}", self.package);
                let _ = self.registry.destroy_global(id);
            }
        }
    }

    fn set_policy(&self, policy: Policy) {
        let before = self.policy.replace(policy);
        if before == policy {
            return;
        }
        let ids: Vec<(u32, Kind)> = self
            .managed
            .borrow()
            .iter()
            .map(|(&id, m)| (id, m.kind))
            .collect();
        for (id, kind) in ids {
            if kind == Kind::Camera && before.camera && !policy.camera {
                // A session manager may grant cameras to a portal's client again: it goes.
                let _ = self.registry.destroy_global(id);
            } else {
                self.restrict(id);
            }
        }
    }
}

/// The global id of the client behind `core`, once the daemon answered its `hello`.
fn client_id(core: &pw::core::CoreRc) -> Option<u32> {
    // SAFETY: `core` is connected; its client proxy lives as long as it does.
    let id = unsafe {
        pw::sys::pw_proxy_get_bound_id(pw::sys::pw_core_get_client(core.as_raw_ptr()).cast())
    };
    (id != pw::sys::PW_ID_ANY).then_some(id)
}

#[cfg(test)]
mod tests {
    use super::*;

    const ME: u32 = 40;
    const OTHER: u32 = 41;

    fn node(client: Option<u32>, class: &str) -> Object {
        Object::Node {
            client,
            class: Some(class.to_owned()),
            camera: false,
        }
    }

    /// A daemon with a sink, a source, a camera, another app's stream and this app's
    /// playback and capture streams.
    fn daemon() -> Objects {
        let mut o = Objects::new();
        o.insert(1, Object::Factory { client_node: true });
        o.insert(2, Object::Factory { client_node: false });
        o.insert(ME, Object::Client);
        o.insert(OTHER, Object::Client);
        o.insert(50, node(None, "Audio/Sink"));
        o.insert(51, node(None, "Audio/Source"));
        o.insert(
            52,
            Object::Node {
                client: None,
                class: Some("Video/Source".into()),
                camera: true,
            },
        );
        o.insert(53, node(Some(OTHER), "Stream/Output/Audio"));
        o.insert(60, node(Some(ME), "Stream/Output/Audio"));
        o.insert(61, node(Some(ME), "Stream/Input/Audio"));
        o.insert(70, Object::Port { node: Some(60) });
        o.insert(71, Object::Port { node: Some(50) });
        o.insert(80, Object::Other);
        o
    }

    fn perm(kind: Kind, policy: Policy, id: u32) -> P {
        permission(kind, policy, ME, id, &daemon())
    }

    const NONE: Policy = Policy {
        microphone: false,
        camera: false,
    };
    const ALL: Policy = Policy {
        microphone: true,
        camera: true,
    };

    #[test]
    fn audio_plays_its_own_streams_and_sees_the_sinks_only() {
        assert_eq!(perm(Kind::Audio, NONE, ME), P::R | P::W | P::X);
        assert_eq!(perm(Kind::Audio, NONE, 1), P::R);
        assert_eq!(perm(Kind::Audio, NONE, 60), P::R | P::W | P::X);
        assert_eq!(perm(Kind::Audio, NONE, 70), P::R | P::W | P::X);
        assert_eq!(perm(Kind::Audio, NONE, 50), P::R);
        for id in [2, OTHER, 51, 52, 53, 71, 80, 99] {
            assert_eq!(perm(Kind::Audio, ALL, id) & !P::R, P::empty(), "{id}");
            assert_eq!(perm(Kind::Audio, NONE, id), P::empty(), "{id}");
        }
    }

    #[test]
    fn the_microphone_shows_the_sources_only_when_allowed() {
        assert_eq!(perm(Kind::Audio, NONE, 51), P::empty());
        assert_eq!(perm(Kind::Audio, ALL, 51), P::R);
        // The camera never shows on an audio connection.
        assert_eq!(perm(Kind::Audio, ALL, 52), P::empty());
    }

    #[test]
    fn the_camera_shows_only_when_allowed_and_no_audio() {
        assert_eq!(perm(Kind::Camera, NONE, 52), P::empty());
        assert_eq!(perm(Kind::Camera, ALL, 52), P::R | P::X);
        for id in [50, 51, 53] {
            assert_eq!(perm(Kind::Camera, ALL, id), P::empty(), "{id}");
        }
    }

    #[test]
    fn every_object_gets_an_entry_and_the_default_is_nothing() {
        let list = all_permissions(Kind::Audio, NONE, ME, &daemon());
        assert_eq!(list[0].id(), pw::sys::PW_ID_ANY);
        assert_eq!(list[0].permission_flags(), P::empty());
        assert_eq!(list.len(), 2 + daemon().len());
        let first_port = list.iter().position(|p| matches!(p.id(), 70 | 71)).unwrap();
        assert!(list[first_port..].iter().all(|p| matches!(p.id(), 70 | 71)));
    }

    #[test]
    fn monitors_and_fake_devices_are_unwanted() {
        let mut o = daemon();
        // A sink's monitor into this app's capture stream.
        o.insert(
            90,
            Object::Link {
                output: 50,
                input: 61,
            },
        );
        // The source into it, the app's playback into the sink, another app's link.
        o.insert(
            91,
            Object::Link {
                output: 51,
                input: 61,
            },
        );
        o.insert(
            92,
            Object::Link {
                output: 60,
                input: 50,
            },
        );
        o.insert(
            93,
            Object::Link {
                output: 53,
                input: 50,
            },
        );
        // Another app's stream into this app's.
        o.insert(
            94,
            Object::Link {
                output: 53,
                input: 61,
            },
        );
        // A sink and an unclassed node of this app's.
        o.insert(95, node(Some(ME), "Audio/Sink"));
        o.insert(
            96,
            Object::Node {
                client: Some(ME),
                class: None,
                camera: false,
            },
        );
        let unwanted = |p, id| unwanted(Kind::Audio, p, ME, id, &o).is_some();
        assert!(unwanted(ALL, 90));
        assert!(unwanted(NONE, 91));
        assert!(!unwanted(ALL, 91));
        assert!(!unwanted(NONE, 92));
        assert!(!unwanted(NONE, 93));
        assert!(unwanted(ALL, 94));
        assert!(unwanted(ALL, 95));
        assert!(unwanted(ALL, 96));
        assert!(!unwanted(NONE, 60));
        assert!(!unwanted(NONE, 61));
    }
}
