//! The bridge's view of the app's accessibility tree: node snapshots fetched from the UI
//! thread on demand and cached until the app draws its next frame (or sends an event), the
//! object paths nodes are exported at, and what was last reported of each node.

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
}

impl Tree {
    pub(crate) fn new(host: Host) -> Tree {
        Tree {
            host,
            nodes: HashMap::new(),
            generation: GENERATION.load(Ordering::Relaxed),
            reported: HashMap::new(),
        }
    }

    pub(crate) fn host(&self) -> &Host {
        &self.host
    }

    fn sync(&mut self) {
        let now = GENERATION.load(Ordering::Relaxed);
        if now != self.generation {
            self.generation = now;
            self.nodes.clear();
        }
    }

    /// Fetches the snapshots of `ids` not cached yet, with their children's (an assistive
    /// technology walking the tree asks for those next).
    pub(crate) fn ensure(&mut self, ids: &[u64]) {
        self.sync();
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
            return;
        };
        match node::decode(&bytes) {
            Ok(nodes) => {
                for n in nodes {
                    self.nodes.insert(n.id, n);
                }
            }
            Err(e) => eprintln!("W/droiduin: accessibility snapshot not read: {e}"),
        }
    }

    /// Node `id`, fetched when not cached; `None` once it is gone (defunct).
    pub(crate) fn get(&mut self, id: u64) -> Option<&Node> {
        self.ensure(&[id]);
        self.nodes.get(&id)
    }

    /// A cached node (after [`Tree::ensure`]).
    pub(crate) fn cached(&self, id: u64) -> Option<&Node> {
        self.nodes.get(&id)
    }

    /// The node's snapshot now, as it is to be reported, and what was reported before
    /// (`None` if it never was). The new report is remembered.
    pub(crate) fn report(&mut self, id: u64) -> Option<(Option<Reported>, Reported)> {
        self.sync();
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
}
