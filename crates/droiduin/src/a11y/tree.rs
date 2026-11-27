//! The bridge's view of the app's accessibility tree: node snapshots fetched from the UI
//! thread on demand and cached until the app draws its next frame (or sends an event), the
//! object paths nodes are exported at, and what was last reported of each node.
//!
//! A stale cache is dropped only by [`Tree::refresh`], once at the start of each call or
//! event, never while one is answered: a node that answered a call's first lookup stays
//! cached until its answer is sent, however many frames the app draws meanwhile.

use std::{
    collections::HashMap,
    sync::atomic::{AtomicU32, Ordering},
};

use super::{
    Host,
    events::Reported,
    node::{self, APP, Node},
    roles,
};

/// Bumped when the app draws a frame while an assistive technology is around, and on
/// every accessibility event: cached snapshots are stale after that.
static GENERATION: AtomicU32 = AtomicU32::new(0);

/// Marks every cached snapshot stale.
pub(crate) fn invalidate() {
    GENERATION.fetch_add(1, Ordering::Relaxed);
}

pub(crate) const ROOT_PATH: &str = "/org/a11y/atspi/accessible/root";
const NODE_PATH: &str = "/org/a11y/atspi/accessible/";
pub(crate) const NULL_PATH: &str = "/org/a11y/atspi/null";

/// The object path of node `id`.
pub(crate) fn path(id: u64) -> String {
    if id == APP {
        ROOT_PATH.into()
    } else {
        format!("{NODE_PATH}{id}")
    }
}

/// The node exported at `path`.
pub(crate) fn id_of(path: &str) -> Option<u64> {
    if path == ROOT_PATH {
        return Some(APP);
    }
    path.strip_prefix(NODE_PATH)?
        .parse()
        .ok()
        .filter(|&id| id != APP)
}

/// Bound on remembered reports: ids of recycled views pile up otherwise.
const MAX_REPORTED: usize = 20_000;

pub(crate) struct Tree {
    host: Host,
    nodes: HashMap<u64, Node>,
    generation: u32,
    reported: HashMap<u64, Reported>,
    /// The last snapshot request timed out: the UI thread is busy, nodes it did not
    /// return may still exist.
    busy: bool,
}

impl Tree {
    pub(crate) fn new(host: Host) -> Tree {
        Tree {
            host,
            nodes: HashMap::new(),
            generation: GENERATION.load(Ordering::Relaxed),
            reported: HashMap::new(),
            busy: false,
        }
    }

    pub(crate) fn host(&self) -> &Host {
        &self.host
    }

    /// Drops the cached snapshots if the app drew or sent an event since they were taken.
    pub(crate) fn refresh(&mut self) {
        let now = GENERATION.load(Ordering::Relaxed);
        if now != self.generation {
            self.generation = now;
            self.nodes.clear();
        }
    }

    /// Fetches the snapshots of `ids` not cached yet, with their children's (an assistive
    /// technology walking the tree asks for those next).
    pub(crate) fn ensure(&mut self, ids: &[u64]) {
        let missing: Vec<u64> = ids
            .iter()
            .copied()
            .filter(|id| *id != node::NONE && !self.nodes.contains_key(id))
            .collect();
        if !missing.is_empty() {
            self.fetch(&missing, true);
        }
    }

    /// Snapshots `ids` now, bypassing the cache.
    pub(crate) fn fetch(&mut self, ids: &[u64], children: bool) {
        let Some(bytes) = (self.host.snapshot)(ids, children) else {
            self.busy = true;
            return;
        };
        self.busy = false;
        match node::decode(&bytes) {
            Ok(nodes) => {
                for n in nodes {
                    self.nodes.insert(n.id, n);
                }
            }
            Err(e) => eprintln!("W/droiduin: accessibility snapshot not read: {e}"),
        }
    }

    /// Node `id`, fetched when not cached; `None` once it is gone (defunct), or when the UI
    /// thread did not answer ([`Tree::busy`]).
    pub(crate) fn get(&mut self, id: u64) -> Option<&Node> {
        self.ensure(&[id]);
        self.nodes.get(&id)
    }

    /// A cached node (after [`Tree::ensure`]).
    pub(crate) fn cached(&self, id: u64) -> Option<&Node> {
        self.nodes.get(&id)
    }

    /// Whether the last snapshot request timed out.
    pub(crate) fn busy(&self) -> bool {
        self.busy
    }

    /// The node's snapshot now, as it is to be reported, and what was reported before
    /// (`None` if it never was). The new report is remembered.
    pub(crate) fn report(&mut self, id: u64) -> Option<(Option<Reported>, Reported)> {
        self.refresh();
        self.nodes.remove(&id);
        self.fetch(&[id], false);
        let n = self.nodes.get(&id)?;
        let parent = self.nodes.get(&n.parent);
        let now = reported(n, parent);
        if self.reported.len() >= MAX_REPORTED {
            self.reported.clear();
        }
        let before = self.reported.insert(id, now.clone());
        Some((before, now))
    }

    /// For an event: what was reported of node `id` before and its snapshot now, the new
    /// report remembered; `None` for a node no assistive technology was told about, without
    /// fetching it. Such a node has nothing to compare, and fetching it alone would build an
    /// app's node info for a child before its parent's, which apps may rely on (Compose
    /// records its children's drawing order while it builds a parent's info, as
    /// `AccessibilityNodeInfo.setDrawingOrder` takes it from the parent's traversal).
    pub(crate) fn changes(&mut self, id: u64) -> Option<(Reported, Reported)> {
        if !self.reported.contains_key(&id) {
            return None;
        }
        match self.report(id)? {
            (Some(before), now) => Some((before, now)),
            (None, _) => None,
        }
    }

    /// Remembers what an assistive technology was told about node `id`.
    pub(crate) fn remember(&mut self, id: u64) {
        if self.reported.len() >= MAX_REPORTED {
            self.reported.clear();
        }
        if let Some(n) = self.nodes.get(&id) {
            let now = reported(n, self.nodes.get(&n.parent));
            self.reported.insert(id, now);
        }
    }
}

fn reported(n: &Node, parent: Option<&Node>) -> Reported {
    Reported {
        states: roles::states(n, parent),
        name: n.name().to_owned(),
        description: n.description().to_owned(),
        value: n.range.as_ref().map(|r| r.current),
        children: n.children.clone(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn paths_round_trip() {
        assert_eq!(path(APP), ROOT_PATH);
        assert_eq!(id_of(ROOT_PATH), Some(APP));
        let id = 0xffff_ffff_0000_002a;
        assert_eq!(id_of(&path(id)), Some(id));
        assert_eq!(id_of("/org/a11y/atspi/accessible/0"), None);
        assert_eq!(id_of("/org/a11y/atspi/accessible/x"), None);
        assert_eq!(id_of("/org/mpris/MediaPlayer2"), None);
    }

    /// A tree over a fixed app: node 1 with children 2 and 3; `None` snapshots when `busy`.
    fn tree(busy: bool) -> Tree {
        const NODES: [(u64, u64, &[u64]); 3] = [(1, APP, &[2, 3]), (2, 1, &[]), (3, 1, &[])];
        Tree::new(Host {
            snapshot: Box::new(move |ids, children| {
                let wanted =
                    |n: &(u64, u64, &[u64])| ids.contains(&n.0) || children && ids.contains(&n.1);
                let nodes: Vec<_> = NODES.into_iter().filter(wanted).collect();
                (!busy).then(|| node::tests::encode(&nodes))
            }),
            perform: Box::new(|_| false),
            state: Box::new(|_, _, _| {}),
        })
    }

    #[test]
    fn nodes_stay_cached_until_the_next_refresh() {
        let mut t = tree(false);
        t.refresh();
        assert!(t.get(1).is_some());
        // The app draws a frame while a call is answered: the call keeps its node.
        invalidate();
        t.ensure(&[2]);
        assert!(t.cached(1).is_some());
        t.refresh();
        assert!(t.cached(1).is_none());
        assert!(t.get(1).is_some() && !t.busy());
        assert!(t.get(9).is_none() && !t.busy());
    }

    #[test]
    fn events_fetch_only_nodes_an_assistive_technology_saw() {
        use std::sync::{Arc, atomic::AtomicUsize};
        let fetched = Arc::new(AtomicUsize::new(0));
        let counter = fetched.clone();
        let mut t = Tree::new(Host {
            snapshot: Box::new(move |ids, _| {
                counter.fetch_add(1, Ordering::Relaxed);
                let nodes: Vec<(u64, u64, &[u64])> =
                    ids.iter().map(|&id| (id, APP, &[][..])).collect();
                Some(node::tests::encode(&nodes))
            }),
            perform: Box::new(|_| false),
            state: Box::new(|_, _, _| {}),
        });
        assert!(t.changes(7).is_none());
        assert_eq!(fetched.load(Ordering::Relaxed), 0);
        assert!(t.get(7).is_some());
        t.remember(7);
        assert!(t.changes(7).is_some());
        assert_eq!(fetched.load(Ordering::Relaxed), 2);
    }

    #[test]
    fn a_busy_ui_thread_is_not_a_gone_node() {
        let mut t = tree(true);
        assert!(t.get(1).is_none());
        assert!(t.busy());
    }
}
