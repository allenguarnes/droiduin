//! Content observers across apps: Android's `ContentService` part of the system server. An
//! app's process registers an observer of a `content://` URI another process serves
//! ([`REGISTER_OBSERVER`](super::REGISTER_OBSERVER): its binder, the URI and whether it also
//! hears changes below it, AOSP's `notifyForDescendants`), and a process that changes data
//! of a provider other processes use says so ([`NOTIFY_CHANGE`](super::NOTIFY_CHANGE)); the
//! broker calls each matching observer of the other connections back ([`ON_CHANGE`]).
//! Calendar Storage's changes reach the calendar apps this way.
//!
//! Matching follows AOSP's `ObserverNode`: a change of a URI reaches observers of that URI,
//! of URIs below it, and of URIs above it registered for descendants. As AOSP's
//! `checkContentProviderAccess`, the notifier must be able to reach the provider, and a change
//! reaches only observers whose uid may read it (the provider's own package, its read
//! permission, or a URI grant); registering checks nothing, so an observer of a provider that
//! doesn't exist simply hears nothing. A process's own observers hear its changes in-process
//! (`android.content.ContentResolver`), so the notifier's connection is skipped.

use system::protocol::Frame;

use super::{
    Caller, RESULT_DENIED, RESULT_OK,
    parcel::{Reader, Writer},
};
use crate::broker::{Broker, Id};

/// The call to an observer's binder: `(uri, flags)`, one-way.
const ON_CHANGE: u32 = 1;
/// Most registrations per connection.
const OBSERVERS_MAX: usize = 1000;
/// Longest URI the broker keeps or matches.
const URI_MAX: usize = 4096;

/// A registered observer of a process.
pub(crate) struct Observer {
    conn: Id,
    /// Its binder (held).
    node: Id,
    uid: u32,
    uri: String,
    descendants: bool,
}

impl Observer {
    /// Whether a change of `changed` reaches it (see the module docs).
    fn hears(&self, changed: &str) -> bool {
        let below = |a: &str, b: &str| {
            a.len() > b.len() && a.starts_with(b) && a[b.len()..].starts_with('/')
        };
        self.uri == changed
            || below(&self.uri, changed)
            || (self.descendants && below(changed, &self.uri))
    }
}

impl Broker {
    /// `REGISTER_OBSERVER(observer, uri, descendants)`: status.
    pub(super) fn am_register_observer(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let index = r.object()?;
        let uri = r.string()??;
        let descendants = r.int()? != 0;
        if uri.len() > URI_MAX {
            return None;
        }
        let node = self.am_node(caller.conn, frame, index)?;
        let mine = self
            .am
            .observers
            .iter()
            .filter(|(_, o)| o.conn == caller.conn);
        let (count, exists) = mine.fold((0, false), |(n, e), (_, o)| {
            (
                n + 1,
                e || (o.node == node && o.uri == uri && o.descendants == descendants),
            )
        });
        if count >= OBSERVERS_MAX || exists {
            self.am_drop_unheld(node);
            let status = if exists { RESULT_OK } else { RESULT_DENIED };
            return Some(Writer::new().int(status).data.clone());
        }
        self.am_hold(node);
        self.am.observers.insert(Observer {
            conn: caller.conn,
            node,
            uid: caller.uid,
            uri,
            descendants,
        });
        Some(Writer::new().int(RESULT_OK).data.clone())
    }

    /// `UNREGISTER_OBSERVER(observer)`: how many registrations went.
    pub(super) fn am_unregister_observer(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let node = self.am_node(caller.conn, frame, r.object()?)?;
        let n = self.am_drop_observers(|o| o.conn == caller.conn && o.node == node);
        self.am_drop_unheld(node);
        Some(Writer::new().int(n as i32).data.clone())
    }

    /// `NOTIFY_CHANGE(uri, flags)` (one-way): calls back the observers it reaches.
    pub(super) fn am_notify_change(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let uri = r.string()??;
        let flags = r.int()?;
        if uri.len() > URI_MAX || !self.am_may_access(caller.uid, &uri, false) {
            return Some(Vec::new());
        }
        let mut targets: Vec<(Id, Id)> = Vec::new();
        for (_, o) in self.am.observers.iter() {
            if o.conn != caller.conn
                && o.hears(&uri)
                && !targets.contains(&(o.conn, o.node))
                && self.am_may_access(o.uid, &uri, false)
            {
                targets.push((o.conn, o.node));
            }
        }
        let head = Writer::new().string(Some(&uri)).int(flags).data.clone();
        for (conn, node) in targets {
            self.am_send(conn, node, ON_CHANGE, &head, &[], None);
        }
        Some(Vec::new())
    }

    /// `conn` closed: its observers go.
    pub(super) fn am_observers_died(&mut self, conn: Id) {
        self.am_drop_observers(|o| o.conn == conn);
    }

    /// Removes the observers `which` selects, giving back their binders: how many.
    fn am_drop_observers(&mut self, which: impl Fn(&Observer) -> bool) -> usize {
        let ids: Vec<Id> = self
            .am
            .observers
            .iter()
            .filter(|(_, o)| which(o))
            .map(|(id, _)| id)
            .collect();
        for id in &ids {
            if let Some(o) = self.am.observers.remove(*id) {
                self.unref(o.node);
            }
        }
        ids.len()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn observer(uri: &str, descendants: bool) -> Observer {
        Observer {
            conn: Id::from_u64(1),
            node: Id::from_u64(2),
            uid: 10_001,
            uri: uri.into(),
            descendants,
        }
    }

    #[test]
    fn changes_reach_the_uri_those_below_and_descendant_observers_above() {
        let events = observer("content://com.android.calendar/events", false);
        assert!(events.hears("content://com.android.calendar/events"));
        // Calendar Storage notifies its root for every change.
        assert!(events.hears("content://com.android.calendar"));
        assert!(!events.hears("content://com.android.calendar/events/7"));
        assert!(!events.hears("content://com.android.calendar/eventsx"));
        assert!(!events.hears("content://com.android.cal"));
        let root = observer("content://com.android.calendar", true);
        assert!(root.hears("content://com.android.calendar/events/7"));
        assert!(!root.hears("content://com.android.calendarx/events"));
        assert!(
            !observer("content://com.android.calendar", false)
                .hears("content://com.android.calendar/events")
        );
    }
}
