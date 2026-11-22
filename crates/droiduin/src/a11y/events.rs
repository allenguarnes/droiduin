//! AT-SPI events: which ones assistive technologies listen to (the registry's event
//! listeners), which Android `AccessibilityEvent` types the framework must send for them,
//! and the signals a change of a node's reported state turns into.
//!
//! Event names are `class:major:minor` (`object:state-changed:checked`); a listener matches
//! every event its non-empty components prefix, as at-spi2-atk's bridge decides.
//!
//! Spec: at-spi2-core `xml/Event.xml`, `atspi-event-listener.c`.

use super::roles::state;

/// `AccessibilityEvent` types.
pub(crate) mod kind {
    pub const VIEW_CLICKED: u32 = 1;
    pub const VIEW_SELECTED: u32 = 4;
    pub const VIEW_FOCUSED: u32 = 8;
    pub const VIEW_TEXT_CHANGED: u32 = 16;
    pub const WINDOW_STATE_CHANGED: u32 = 32;
    pub const WINDOW_CONTENT_CHANGED: u32 = 2048;
    pub const VIEW_SCROLLED: u32 = 4096;
    pub const VIEW_TEXT_SELECTION_CHANGED: u32 = 8192;
    pub const ANNOUNCEMENT: u32 = 16384;
}

pub(crate) const OBJECT: &str = "org.a11y.atspi.Event.Object";
pub(crate) const FOCUS: &str = "org.a11y.atspi.Event.Focus";
pub(crate) const WINDOW: &str = "org.a11y.atspi.Event.Window";

/// The AT-SPI events each Android event type can turn into, besides the changes found by
/// comparing a node's new snapshot with what was last reported ([`DIFFED`]).
const SOURCES: [(u32, &[&str]); 6] = [
    (
        kind::VIEW_FOCUSED,
        &["focus:focus", "object:state-changed:focused"],
    ),
    (kind::VIEW_TEXT_CHANGED, &["object:text-changed"]),
    (
        kind::VIEW_TEXT_SELECTION_CHANGED,
        &["object:text-caret-moved", "object:text-selection-changed"],
    ),
    (
        kind::WINDOW_STATE_CHANGED,
        &["object:children-changed", "window"],
    ),
    (kind::VIEW_SCROLLED, &["object:visible-data-changed"]),
    (kind::ANNOUNCEMENT, &["object:announcement"]),
];

/// The event types whose source node is compared with its last report.
const DIFFED: u32 = kind::VIEW_CLICKED
    | kind::VIEW_SELECTED
    | kind::VIEW_FOCUSED
    | kind::VIEW_TEXT_CHANGED
    | kind::WINDOW_CONTENT_CHANGED
    | kind::VIEW_SCROLLED;

/// The registry's event listeners (other processes' `RegisterEvent`s).
#[derive(Default)]
pub(crate) struct Listeners {
    /// (bus name, event split into normalized components).
    entries: Vec<(String, Vec<String>)>,
}

impl Listeners {
    pub(crate) fn add(&mut self, bus: &str, event: &str) {
        self.entries.push((bus.to_owned(), split(event)));
    }

    /// Drops one registration of `event` by `bus`.
    pub(crate) fn remove(&mut self, bus: &str, event: &str) {
        let event = split(event);
        if let Some(i) = self
            .entries
            .iter()
            .position(|(b, e)| b == bus && *e == event)
        {
            self.entries.remove(i);
        }
    }

    pub(crate) fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// Someone listens to event `name` (`class:major:minor`, components may be left out).
    pub(crate) fn wants(&self, name: &str) -> bool {
        let needle: Vec<&str> = name.split(':').collect();
        self.entries.iter().any(|(_, listener)| {
            listener
                .iter()
                .take_while(|c| !c.is_empty())
                .enumerate()
                .all(|(i, c)| needle.get(i).is_none_or(|n| n == c))
        })
    }

    /// The `AccessibilityEvent` types the framework must send: those that can become an
    /// event someone listens to.
    pub(crate) fn mask(&self) -> u32 {
        let mask = SOURCES
            .iter()
            .filter(|(_, names)| names.iter().any(|n| self.wants(n)))
            .fold(0, |mask, (kind, _)| mask | kind);
        let diffed = SIGNALED
            .iter()
            .any(|(_, state)| self.wants(&format!("object:state-changed:{state}")))
            || self.wants("object:property-change")
            || self.wants("object:children-changed");
        if diffed { mask | DIFFED } else { mask }
    }
}

/// `Object:StateChanged:Focused` or `object:state-changed:focused` → normalized components.
fn split(event: &str) -> Vec<String> {
    event
        .splitn(3, ':')
        .map(|c| {
            let mut out = String::with_capacity(c.len() + 4);
            for (i, ch) in c.chars().enumerate() {
                if ch.is_ascii_uppercase() {
                    if i > 0 {
                        out.push('-');
                    }
                    out.push(ch.to_ascii_lowercase());
                } else {
                    out.push(ch);
                }
            }
            out
        })
        .collect()
}

/// What was last reported of a node, to turn its next snapshot into change events.
#[derive(Clone, Debug, Default, PartialEq)]
pub(crate) struct Reported {
    pub states: u64,
    pub name: String,
    pub description: String,
    pub value: Option<f32>,
    pub children: Vec<u64>,
}

/// A change to signal on a node.
#[derive(Debug, PartialEq)]
pub(crate) enum Change {
    State(&'static str, bool),
    Name,
    Description,
    Value,
    /// A child added at an index (`children-changed:add`).
    ChildAdded(i32, u64),
    ChildRemoved(i32, u64),
}

/// States whose changes are signaled, with their event detail names.
const SIGNALED: [(u32, &str); 11] = [
    (state::CHECKED, "checked"),
    (state::INDETERMINATE, "indeterminate"),
    (state::SELECTED, "selected"),
    (state::ENABLED, "enabled"),
    (state::SENSITIVE, "sensitive"),
    (state::EXPANDED, "expanded"),
    (state::COLLAPSED, "collapsed"),
    (state::SHOWING, "showing"),
    (state::VISIBLE, "visible"),
    (state::INVALID_ENTRY, "invalid-entry"),
    (state::ACTIVE, "active"),
];

/// The changes from `old` to `new`.
pub(crate) fn changes(old: &Reported, new: &Reported) -> Vec<Change> {
    let mut out = Vec::new();
    for (s, name) in SIGNALED {
        let (was, is) = (old.states >> s & 1 != 0, new.states >> s & 1 != 0);
        if was != is {
            out.push(Change::State(name, is));
        }
    }
    if old.name != new.name {
        out.push(Change::Name);
    }
    if old.description != new.description {
        out.push(Change::Description);
    }
    if old.value != new.value {
        out.push(Change::Value);
    }
    for (i, child) in old.children.iter().enumerate() {
        if !new.children.contains(child) {
            out.push(Change::ChildRemoved(i as i32, *child));
        }
    }
    for (i, child) in new.children.iter().enumerate() {
        if !old.children.contains(child) {
            out.push(Change::ChildAdded(i as i32, *child));
        }
    }
    out
}

/// The event name of a signal, for listener matching: `Object`, `StateChanged`, `checked`
/// → `object:state-changed:checked`.
pub(crate) fn name(interface: &str, member: &str, detail: &str) -> String {
    let class = interface.rsplit('.').next().unwrap_or("");
    let mut parts = split(&format!("{class}:{member}"));
    parts.push(detail.to_owned());
    parts.join(":")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn listeners_match_by_component_prefix() {
        let mut l = Listeners::default();
        assert_eq!(l.mask(), 0);
        l.add(":1.9", "object:state-changed:focused");
        assert!(l.wants("object:state-changed:focused"));
        assert!(!l.wants("object:state-changed:checked"));
        assert!(!l.wants("object:text-changed:insert"));
        assert_eq!(l.mask(), kind::VIEW_FOCUSED);
        l.add(":1.9", "object:state-changed:checked");
        assert_eq!(l.mask(), DIFFED);
        l.remove(":1.9", "object:state-changed:checked");

        l.add(":1.9", "Object:TextChanged");
        assert!(l.wants("object:text-changed:insert"));
        assert!(l.wants("object:text-changed"));
        l.add(":1.10", "object:");
        assert!(l.wants("object:children-changed:add"));
        assert!(!l.wants("focus:focus"));
        let all_object = l.mask();
        assert_eq!(all_object & kind::VIEW_FOCUSED, kind::VIEW_FOCUSED);
        assert_eq!(all_object & kind::ANNOUNCEMENT, kind::ANNOUNCEMENT);

        l.remove(":1.10", "object:");
        l.remove(":1.9", "Object:TextChanged");
        assert_eq!(l.mask(), kind::VIEW_FOCUSED);
        l.remove(":1.9", "object:state-changed:focused");
        assert!(l.is_empty());
        l.add(":1.11", "focus:");
        assert_eq!(l.mask(), kind::VIEW_FOCUSED);
    }

    #[test]
    fn signal_names_follow_libatspi() {
        assert_eq!(
            name(OBJECT, "StateChanged", "checked"),
            "object:state-changed:checked"
        );
        assert_eq!(name(FOCUS, "Focus", ""), "focus:focus:");
        assert_eq!(name(WINDOW, "Activate", ""), "window:activate:");
    }

    #[test]
    fn snapshots_diff_into_changes() {
        let old = Reported {
            states: 1 << state::ENABLED,
            name: "Wi-Fi".into(),
            children: vec![1, 2, 3],
            ..Reported::default()
        };
        let new = Reported {
            states: 1 << state::ENABLED | 1 << state::CHECKED,
            name: "Wi-Fi on".into(),
            value: Some(3.0),
            children: vec![1, 3, 4],
            ..Reported::default()
        };
        assert_eq!(
            changes(&old, &new),
            [
                Change::State("checked", true),
                Change::Name,
                Change::Value,
                Change::ChildRemoved(1, 2),
                Change::ChildAdded(2, 4),
            ]
        );
        assert!(changes(&new, &new).is_empty());
    }
}
