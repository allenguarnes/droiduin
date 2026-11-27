//! The app's accessibility tree on the AT-SPI2 accessibility bus, so desktop screen readers
//! and other assistive technologies see Android apps like native ones.
//!
//! One thread per process owns a connection to the accessibility bus (`AT_SPI_BUS_ADDRESS`,
//! else `org.a11y.Bus.GetAddress` on the session bus, asked only while the desktop's bus
//! launcher already runs: it is never started from here). It embeds the application root in
//! the registry's desktop (`Socket.Embed`) and serves one object per accessibility node
//! ([`objects`]). Nothing is built ahead: a query fetches the node snapshots it needs from
//! the UI thread ([`Host::snapshot`], with a timeout on the framework side) and keeps them
//! until the app draws again. The framework only sends `AccessibilityEvent`s while someone
//! listens: the registry's event listeners decide the event types it must send
//! ([`events::Listeners::mask`]), which [`Host::state`] hands to it.
//!
//! Spec: <https://gitlab.gnome.org/GNOME/at-spi2-core/-/tree/main/xml>.

mod events;
mod node;
mod objects;
mod roles;
mod text;
mod tree;

use std::{env, io, time::Duration};

use dbus_lite::{Arg, Connection, Value};

use crate::bus_thread::{BusThread, Inbox};
use events::{Change, Listeners, kind};
use node::APP;
use objects::App;
use tree::Tree;

pub(crate) use tree::invalidate;

const REGISTRY: &str = "org.a11y.atspi.Registry";
const REGISTRY_PATH: &str = "/org/a11y/atspi/registry";
const SOCKET: &str = "org.a11y.atspi.Socket";
/// How often a window change the busy UI thread could not report yet is tried again.
const WINDOWS_RETRY: Duration = Duration::from_millis(100);

/// An action for the framework to perform on a node (`performAccessibilityAction`), with
/// its arguments: selection bounds or a progress value's bits in `i0`/`i1`, new text.
pub(crate) struct Perform<'a> {
    pub id: u64,
    pub action: i32,
    pub i0: i32,
    pub i1: i32,
    pub text: Option<&'a str>,
}

/// Fetches encoded snapshots of nodes (and optionally their children) from the UI thread.
pub(crate) type SnapshotFn = Box<dyn Fn(&[u64], bool) -> Option<Vec<u8>> + Send>;

/// The framework, as the bus thread calls it.
pub(crate) struct Host {
    /// Encoded snapshots ([`node::decode`]) of nodes `ids`, and of their children when
    /// asked; `None` when the UI thread did not answer in time.
    pub snapshot: SnapshotFn,
    /// Performs an action on the UI thread; whether the node handled it.
    pub perform: Box<dyn Fn(Perform) -> bool + Send>,
    /// Tells the framework whether assistive technologies listen to events, the
    /// `AccessibilityEvent` types to send, and whether one ever asked for the tree.
    pub state: Box<dyn Fn(bool, u32, bool) + Send>,
}

/// An `AccessibilityEvent`, as much of it as the bridge needs.
pub(crate) struct Event {
    pub kind: u32,
    pub source: u64,
    /// Text changes: UTF-16 index and counts; selections: start and end.
    pub from: i32,
    pub to: i32,
    pub added: i32,
    pub removed: i32,
    /// The text after a change (or an announcement), and before it.
    pub text: Option<String>,
    pub before: Option<String>,
}

pub(crate) enum Request {
    /// The app's name and locale, once its first window is up.
    Start {
        name: String,
        locale: String,
    },
    Event(Box<Event>),
    /// Windows were added or removed.
    Windows,
    /// A window root gained or lost window focus.
    WindowFocus(u64, bool),
}

/// The queue into the accessibility thread.
pub(crate) struct Bridge(BusThread<Request>);

impl Bridge {
    pub(crate) fn start(host: Host) -> io::Result<Bridge> {
        BusThread::spawn("a11y", move |inbox| run(&inbox, host)).map(Bridge)
    }

    pub(crate) fn send(&self, request: Request) {
        self.0.send(request);
    }
}

/// The accessibility bus address: never looked up through the desktop's session bus under
/// `DROIDUIN_HOST=none`, and never by starting the bus launcher.
pub(crate) fn address() -> io::Result<String> {
    if let Some(address) = env::var("AT_SPI_BUS_ADDRESS")
        .ok()
        .filter(|a| !a.is_empty())
    {
        return Ok(address);
    }
    if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return Err(io::Error::other(
            "DROIDUIN_HOST=none and no AT_SPI_BUS_ADDRESS",
        ));
    }
    let mut session = Connection::session()?;
    let bus = "org.freedesktop.DBus";
    let owned = session.call(
        bus,
        "/org/freedesktop/DBus",
        bus,
        "NameHasOwner",
        &[Arg::Str("org.a11y.Bus")],
    )?;
    if owned.first() != Some(&Value::Bool(true)) {
        return Err(io::Error::other("the desktop runs no accessibility bus"));
    }
    match session
        .call(
            "org.a11y.Bus",
            "/org/a11y/bus",
            "org.a11y.Bus",
            "GetAddress",
            &[],
        )?
        .pop()
    {
        Some(Value::Str(address)) if !address.is_empty() => Ok(address),
        _ => Err(io::Error::other("no accessibility bus address")),
    }
}

/// The thread's state.
struct Bridged {
    conn: Connection,
    tree: Tree,
    app: App,
    listeners: Listeners,
    /// The node that last reported input focus.
    focused: u64,
    /// Someone asked for the tree.
    queried: bool,
    /// What [`Host::state`] last said.
    told: (bool, u32, bool),
    /// The windows announced (`Window:Create`), in the root's order. Kept here rather than
    /// taken from the root's last report, which answering a call on the root updates too.
    windows: Vec<u64>,
    /// Windows came or went while the UI thread was too busy to say which: reported as
    /// soon as it answers, else `Window:Create` would never be sent for them.
    windows_pending: bool,
}

fn run(inbox: &Inbox<Request>, host: Host) {
    // Wait for the app's first window: only then is there a name to show.
    let (name, locale) = loop {
        match inbox.next() {
            Some(Request::Start { name, locale }) => break (name, locale),
            Some(_) => {}
            None => inbox.wait(None),
        }
    };
    let mut bridged = match connect(host, name, locale) {
        Ok(bridged) => bridged,
        Err(e) => {
            eprintln!("I/droiduin: accessibility tools do not see this app: {e}");
            return;
        }
    };
    loop {
        bridged.requests(inbox);
        let (signals, calls) = match bridged.conn.drain() {
            Ok(drained) => drained,
            Err(e) => {
                eprintln!("W/droiduin: accessibility bus went away: {e}");
                return;
            }
        };
        for signal in signals {
            bridged.registry_signal(&signal);
        }
        for call in calls {
            if !bridged.queried {
                bridged.queried = true;
                bridged.tell();
            }
            let b = &mut bridged;
            if let Err(e) = objects::answer(&mut b.conn, &mut b.tree, &mut b.app, &call) {
                eprintln!("W/droiduin: AT-SPI call {} not answered: {e}", call.member);
            }
            // Events an action caused go out before later calls see the new state.
            bridged.requests(inbox);
        }
        let retry = bridged.windows_pending.then_some(WINDOWS_RETRY);
        inbox.wait_for(Some(&bridged.conn), retry);
    }
}

fn connect(host: Host, name: String, locale: String) -> io::Result<Bridged> {
    let mut conn = Connection::open(&address()?)?;
    conn.add_match(&format!(
        "type='signal',sender='{REGISTRY}',interface='{REGISTRY}'"
    ))?;
    let bus = conn.unique_name().to_owned();
    let desktop = conn.call(
        REGISTRY,
        tree::ROOT_PATH,
        SOCKET,
        "Embed",
        &[Arg::Struct(vec![
            Arg::Str(&bus),
            Arg::ObjectPath(tree::ROOT_PATH),
        ])],
    )?;
    let desktop = match desktop.first() {
        Some(Value::Struct(r)) => match (r.first(), r.get(1)) {
            (Some(Value::Str(bus)), Some(Value::Str(path))) => (bus.clone(), path.clone()),
            _ => (String::new(), tree::NULL_PATH.into()),
        },
        _ => (String::new(), tree::NULL_PATH.into()),
    };
    let mut listeners = Listeners::default();
    let events = conn.call(
        REGISTRY,
        REGISTRY_PATH,
        REGISTRY,
        "GetRegisteredEvents",
        &[],
    )?;
    if let Some(Value::Array(entries)) = events.first() {
        for entry in entries {
            if let Value::Struct(pair) = entry
                && let (Some(Value::Str(bus)), Some(Value::Str(event))) =
                    (pair.first(), pair.get(1))
            {
                listeners.add(bus, event);
            }
        }
    }
    let mut bridged = Bridged {
        conn,
        tree: Tree::new(host),
        app: App {
            bus,
            desktop,
            name,
            locale,
            id: 0,
        },
        listeners,
        focused: node::NONE,
        queried: false,
        told: (false, 0, false),
        windows: Vec::new(),
        windows_pending: false,
    };
    bridged.tell();
    Ok(bridged)
}

impl Bridged {
    /// Hands the framework the listening state when it changed.
    fn tell(&mut self) {
        let now = (
            !self.listeners.is_empty(),
            self.listeners.mask(),
            self.queried,
        );
        if now != self.told {
            self.told = now;
            (self.tree.host().state)(now.0, now.1, now.2);
        }
    }

    fn registry_signal(&mut self, signal: &dbus_lite::Signal) {
        let (Some(Value::Str(bus)), Some(Value::Str(event))) =
            (signal.body.first(), signal.body.get(1))
        else {
            return;
        };
        match signal.member.as_str() {
            "EventListenerRegistered" => self.listeners.add(bus, event),
            "EventListenerDeregistered" => self.listeners.remove(bus, event),
            _ => return,
        }
        self.tell();
    }

    fn requests(&mut self, inbox: &Inbox<Request>) {
        if self.windows_pending {
            // Before the requests: a window's Create goes out before what happens to it next.
            if let Err(e) = self.windows() {
                eprintln!("W/droiduin: accessibility event not sent: {e}");
            }
        }
        while let Some(request) = inbox.next() {
            let result = match request {
                Request::Start { .. } => Ok(()),
                Request::Event(event) => self.event(&event),
                Request::Windows => self.windows(),
                Request::WindowFocus(root, focused) => self.window_focus(root, focused),
            };
            if let Err(e) = result {
                eprintln!("W/droiduin: accessibility event not sent: {e}");
            }
        }
    }

    /// Emits an `org.a11y.atspi.Event.*` signal on node `id` if someone listens to it.
    fn emit(
        &mut self,
        id: u64,
        interface: &str,
        member: &str,
        detail: &str,
        (d1, d2): (i32, i32),
        data: Arg,
    ) -> io::Result<()> {
        if !self
            .listeners
            .wants(&events::name(interface, member, detail))
        {
            return Ok(());
        }
        self.conn.emit(
            None,
            &tree::path(id),
            interface,
            member,
            &[
                Arg::Str(detail),
                Arg::I32(d1),
                Arg::I32(d2),
                Arg::Variant(Box::new(data)),
                Arg::Dict(Vec::new()),
            ],
        )
    }

    fn event(&mut self, e: &Event) -> io::Result<()> {
        tree::invalidate();
        let id = e.source;
        let object = events::OBJECT;
        match e.kind {
            kind::VIEW_TEXT_CHANGED => {
                let before = e.before.as_deref().unwrap_or("");
                let after = e.text.as_deref().unwrap_or("");
                let at = text::char_offset(before, e.from);
                if e.removed > 0 {
                    let removed = utf16_slice(before, e.from, e.from + e.removed);
                    let len = text::char_count(&removed);
                    self.emit(
                        id,
                        object,
                        "TextChanged",
                        "delete",
                        (at, len),
                        Arg::Str(&removed),
                    )?;
                }
                if e.added > 0 {
                    let added = utf16_slice(after, e.from, e.from + e.added);
                    let len = text::char_count(&added);
                    self.emit(
                        id,
                        object,
                        "TextChanged",
                        "insert",
                        (at, len),
                        Arg::Str(&added),
                    )?;
                }
                self.report(id)
            }
            kind::VIEW_TEXT_SELECTION_CHANGED => {
                let text = e.text.as_deref().unwrap_or("");
                let caret = text::char_offset(text, e.to);
                self.emit(id, object, "TextCaretMoved", "", (caret, 0), Arg::I32(0))?;
                self.emit(id, object, "TextSelectionChanged", "", (0, 0), Arg::I32(0))
            }
            kind::VIEW_FOCUSED => {
                let previous = std::mem::replace(&mut self.focused, id);
                if previous != node::NONE && previous != id {
                    self.emit(
                        previous,
                        object,
                        "StateChanged",
                        "focused",
                        (0, 0),
                        Arg::I32(0),
                    )?;
                }
                self.emit(id, events::FOCUS, "Focus", "", (0, 0), Arg::I32(0))?;
                self.emit(id, object, "StateChanged", "focused", (1, 0), Arg::I32(0))?;
                self.report(id)
            }
            kind::ANNOUNCEMENT => {
                let text = e.text.as_deref().unwrap_or("");
                // AT-SPI politeness 1: polite, as TalkBack speaks announcements.
                self.emit(id, object, "Announcement", "", (1, 0), Arg::Str(text))
            }
            kind::VIEW_SCROLLED => {
                self.emit(id, object, "VisibleDataChanged", "", (0, 0), Arg::I32(0))?;
                self.report(id)
            }
            kind::WINDOW_STATE_CHANGED => self.windows(),
            // Clicks, selections and content changes: whatever changed in the node.
            _ => self.report(id),
        }
    }

    /// Takes a new snapshot of node `id` and signals what changed since it was last
    /// reported to an assistive technology (nothing, and no snapshot, for a node none has
    /// seen: [`tree::Tree::changes`]).
    fn report(&mut self, id: u64) -> io::Result<()> {
        let Some((before, now)) = self.tree.changes(id) else {
            return Ok(());
        };
        let object = events::OBJECT;
        for change in events::changes(&before, &now) {
            match change {
                Change::State(state, on) => self.emit(
                    id,
                    object,
                    "StateChanged",
                    state,
                    (on as i32, 0),
                    Arg::I32(0),
                )?,
                Change::Name => self.emit(
                    id,
                    object,
                    "PropertyChange",
                    "accessible-name",
                    (0, 0),
                    Arg::Str(&now.name),
                )?,
                Change::Description => self.emit(
                    id,
                    object,
                    "PropertyChange",
                    "accessible-description",
                    (0, 0),
                    Arg::Str(&now.description),
                )?,
                Change::Value => self.emit(
                    id,
                    object,
                    "PropertyChange",
                    "accessible-value",
                    (0, 0),
                    Arg::F64(now.value.unwrap_or(0.0) as f64),
                )?,
                Change::ChildAdded(index, child) | Change::ChildRemoved(index, child) => {
                    let detail = match change {
                        Change::ChildAdded(..) => "add",
                        _ => "remove",
                    };
                    let path = tree::path(child);
                    let bus = self.app.bus.clone();
                    self.emit(
                        id,
                        object,
                        "ChildrenChanged",
                        detail,
                        (index, 0),
                        Arg::Struct(vec![Arg::Str(&bus), Arg::ObjectPath(&path)]),
                    )?
                }
            }
        }
        Ok(())
    }

    /// Windows came or went: the root's children changed, and a window opened or closed.
    fn windows(&mut self) -> io::Result<()> {
        tree::invalidate();
        let report = self.tree.report(APP);
        self.windows_pending = report.is_none() && self.tree.busy();
        let Some((_, now)) = report else {
            return Ok(());
        };
        let before = std::mem::replace(&mut self.windows, now.children.clone());
        for (i, &window) in before.iter().enumerate() {
            if !now.children.contains(&window) {
                self.emit(window, events::WINDOW, "Destroy", "", (0, 0), Arg::Str(""))?;
                let path = tree::path(window);
                let bus = self.app.bus.clone();
                let child = Arg::Struct(vec![Arg::Str(&bus), Arg::ObjectPath(&path)]);
                self.emit(
                    APP,
                    events::OBJECT,
                    "ChildrenChanged",
                    "remove",
                    (i as i32, 0),
                    child,
                )?;
            }
        }
        for (i, &window) in now.children.iter().enumerate() {
            if !before.contains(&window) {
                let path = tree::path(window);
                let bus = self.app.bus.clone();
                let child = Arg::Struct(vec![Arg::Str(&bus), Arg::ObjectPath(&path)]);
                self.emit(
                    APP,
                    events::OBJECT,
                    "ChildrenChanged",
                    "add",
                    (i as i32, 0),
                    child,
                )?;
                let title = self
                    .tree
                    .get(window)
                    .map(|n| n.name().to_owned())
                    .unwrap_or_default();
                self.emit(
                    window,
                    events::WINDOW,
                    "Create",
                    "",
                    (0, 0),
                    Arg::Str(&title),
                )?;
            }
        }
        Ok(())
    }

    fn window_focus(&mut self, root: u64, focused: bool) -> io::Result<()> {
        tree::invalidate();
        let member = if focused { "Activate" } else { "Deactivate" };
        self.tree.refresh();
        let title = self
            .tree
            .get(root)
            .map(|n| n.name().to_owned())
            .unwrap_or_default();
        self.emit(root, events::WINDOW, member, "", (0, 0), Arg::Str(&title))?;
        self.emit(
            root,
            events::OBJECT,
            "StateChanged",
            "active",
            (focused as i32, 0),
            Arg::I32(0),
        )?;
        self.tree.remember(root);
        Ok(())
    }
}

/// UTF-16 units `start..end` of `s`.
fn utf16_slice(s: &str, start: i32, end: i32) -> String {
    let start = text::char_offset(s, start);
    let end = text::char_offset(s, end);
    text::slice(s, start, end).to_owned()
}
