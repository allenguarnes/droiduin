//! Native layers: the `ASurfaceControl`s of the app's native code
//! (`ndk/shim/surface_control.rs`), a tree of layers under a [`Subsurface`] (their host, a
//! SurfaceView's surface mostly), each showing a buffer the app hands over.
//!
//! The tree lives in the process whose window shows the host, wherever the app's code runs:
//! a [`Call`] made on a host of this process is run here, one on a Surface of another
//! process (`remote.rs`) crosses to it as [`wire`] words over the Surface's Binder. A layer
//! is known by an id its creator picks (random per process, so two processes' ids never
//! meet), and lives while its creator holds it or it has a parent, as on Android.
//!
//! [`compose`] flattens a host's tree as SurfaceFlinger does: a layer's children with a
//! negative z below its own buffer, the others above, by z then by age; positions and scales
//! composed down the tree, crops intersected, alpha multiplied, hidden parents hiding
//! theirs. Each layer with something to show is a synchronized subsurface of the host's
//! surface (`subsurface/layer.rs`); only what changed is committed on each, and the host's
//! own commit then shows it all at once. So a transaction is atomic, runs on the calling
//! thread, and needs no frame of the window. The host moves in its window by the
//! framework's own placement, which tells this module ([`host_moved`]).
//!
//! A layer that doesn't show (hidden, transparent, cropped away, offscreen) keeps its last
//! buffer, which is attached again once it does.
//!
//! ponytail: a host that is a Java buffer layer with no size of its own clips its layers to
//! the window, not to the Java layers' crops above it; and Java layers under the same
//! SurfaceView go around the native ones as a whole, whatever their z.
//!
//! Reference: AOSP `frameworks/native/services/surfaceflinger/FrontEnd`
//! (`RequestedLayerState::getTransform`, `LayerSnapshotBuilder`) @ android-15.0.0_r36.

mod wire;

use std::{
    collections::{HashMap, VecDeque},
    os::fd::{AsFd, OwnedFd},
    sync::{Arc, LazyLock, Mutex, MutexGuard, PoisonError, Weak},
    time::{Duration, Instant},
};

use wayland_client::protocol::wl_output::Transform;

use super::{
    dmabuf::PLANES,
    remote::{MAX_SIDE, Mapping},
    subsurface::{LayerPlace, Live, Settle, Subsurface},
    window::px_to_logical_signed,
};

/// Transactions whose completion nobody waited for yet; older ones are forgotten.
const UNSETTLED: usize = 256;
/// Longest wait for a transaction's frame to show (a covered layer gets no frame callback).
const SHOWN_TIMEOUT: Duration = Duration::from_millis(34);

/// Where a layer hangs.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Parent {
    /// Offscreen.
    None,
    /// The surface the call is made on.
    Host,
    Layer(u64),
}

/// A buffer's memory, RGBA with premultiplied alpha.
#[derive(Debug)]
pub enum Memory {
    /// A sealed memfd of BGRA rows, copied when shown.
    Shared(OwnedFd),
    /// Dmabufs of R, G, B, A bytes, shown as they are: each plane's descriptor, offset and
    /// stride.
    Dmabuf {
        modifier: u64,
        planes: Vec<(OwnedFd, u32, u32)>,
    },
}

#[derive(Debug)]
pub struct Buffer {
    pub size: (i32, i32),
    /// Its format has no alpha.
    pub opaque: bool,
    pub memory: Memory,
}

/// One setter of `ASurfaceTransaction`. Rects are left, top, right, bottom.
#[derive(Debug)]
pub enum What {
    Parent(Parent),
    Buffer(Option<Buffer>),
    Geometry {
        source: [i32; 4],
        dest: [i32; 4],
        transform: i32,
    },
    Transform(i32),
    Crop([i32; 4]),
    Position(f32, f32),
    Scale(f32, f32),
    Visible(bool),
    Z(i32),
    Alpha(f32),
    Opaque(bool),
    /// What changed in the buffer set with it; empty for all of it.
    Damage(Vec<[i32; 4]>),
}

#[derive(Debug)]
pub struct Change {
    pub layer: u64,
    pub what: What,
}

/// A call on a host surface. Answers are negative when it failed.
#[derive(Debug)]
pub enum Call {
    /// A new layer, held by the caller: 1.
    Create { id: u64, parent: Parent },
    /// The caller lets go of a layer, which stays while it has a parent.
    Release { id: u64 },
    /// Changes shown at once: a number to [`Call::Wait`] for.
    Apply(Vec<Change>),
    /// Returns once the transaction is on screen (or could be) and the buffers it replaced
    /// are the app's again.
    Wait(u64),
    /// Whether the compositor shows dmabufs of this layout: 1 or 0.
    Takes { format: u32, modifier: u64 },
}

/// The answer of a failed call.
pub const FAILED: i64 = -1;

/// Makes `call` on `host` for process `client`, in the process that shows it.
pub fn call(host: &Arc<Subsurface>, client: u64, call: Call) -> i64 {
    if host.is_remote() {
        let (words, fds) = wire::encode(&call);
        return host.call_layers(client, &words, &fds);
    }
    run(Some(host), client, call)
}

/// Runs a call another process made on `host` (`None`: its Surface has no native surface).
pub fn receive(
    host: Option<&Arc<Subsurface>>,
    client: u64,
    words: &[i32],
    fds: Vec<OwnedFd>,
) -> i64 {
    match wire::decode(words, fds) {
        Some(call) => run(host, client, call),
        None => FAILED,
    }
}

/// Process `client` died: it holds no layer any more. Those with a parent stay on screen, as
/// on Android.
pub fn client_gone(client: u64) {
    let mut tree = tree();
    let held: Vec<u64> = tree
        .nodes
        .iter()
        .filter(|(_, n)| n.holder == Some(client))
        .map(|(&id, _)| id)
        .collect();
    for id in held {
        tree.release(id);
    }
}

fn run(host: Option<&Arc<Subsurface>>, client: u64, call: Call) -> i64 {
    match call {
        Call::Create { id, parent } => {
            let host = match (parent, host) {
                (Parent::Host, None) => return FAILED,
                (Parent::Host, Some(h)) if !h.can_host() => return FAILED,
                (_, host) => host,
            };
            tree().create(host, client, id, parent)
        }
        Call::Release { id } => {
            tree().release(id);
            1
        }
        Call::Apply(changes) => tree().apply(host, changes) as i64,
        Call::Wait(n) => {
            let settles = {
                let mut tree = tree();
                let i = tree.unsettled.iter().position(|(m, _)| *m == n);
                i.and_then(|i| tree.unsettled.remove(i))
            };
            let shown_by = Instant::now() + SHOWN_TIMEOUT;
            for settle in settles.iter().flat_map(|(_, s)| s) {
                settle.wait(shown_by);
            }
            1
        }
        Call::Takes { format, modifier } => {
            host.is_some_and(|h| h.takes_layout(format, modifier)) as i64
        }
    }
}

/// A layer's last buffer, ready to attach.
pub(super) struct Content {
    pub size: (i32, i32),
    opaque: bool,
    pub pixels: Pixels,
}

pub(super) enum Pixels {
    Shared(Mapping),
    Dmabuf {
        modifier: u64,
        planes: Vec<(OwnedFd, u32, u32)>,
    },
}

impl Content {
    fn new(buffer: Buffer) -> Option<Content> {
        let (w, h) = buffer.size;
        let pixels = match buffer.memory {
            Memory::Shared(fd) => match Mapping::of(fd.as_fd(), w as usize * h as usize * 4) {
                Ok(map) => Pixels::Shared(map),
                Err(e) => {
                    eprintln!("E/droiduin: layer buffer: {e}");
                    return None;
                }
            },
            Memory::Dmabuf { modifier, planes } => Pixels::Dmabuf { modifier, planes },
        };
        Some(Content {
            size: buffer.size,
            opaque: buffer.opaque,
            pixels,
        })
    }
}

/// A host by the address of its [`Subsurface`], which its [`Weak`] keeps from being reused.
type HostKey = usize;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Up {
    None,
    Host(HostKey),
    Layer(u64),
}

struct Node {
    /// The process holding it.
    holder: Option<u64>,
    up: Up,
    /// Oldest first.
    children: Vec<u64>,
    z: i32,
    position: (f32, f32),
    scale: (f32, f32),
    crop: Option<[i32; 4]>,
    /// The part of the buffer shown, and where (`setGeometry`).
    source: Option<[i32; 4]>,
    dest: Option<[i32; 4]>,
    /// `NATIVE_WINDOW_TRANSFORM_*` flips and rotation.
    transform: i32,
    alpha: f32,
    opaque: bool,
    visible: bool,
    content: Option<Content>,
    /// The content or damage since it was last attached.
    fresh: bool,
    damage: Vec<[i32; 4]>,
    /// Its surface, from the first time it shows; the host whose subsurface it is; and how
    /// it shows there while a buffer is attached.
    sub: Option<Arc<Subsurface>>,
    mounted: Option<HostKey>,
    placed: Option<LayerPlace>,
}

impl Node {
    fn new(holder: u64) -> Node {
        Node {
            holder: Some(holder),
            up: Up::None,
            children: Vec::new(),
            z: 0,
            position: (0.0, 0.0),
            scale: (1.0, 1.0),
            crop: None,
            source: None,
            dest: None,
            transform: 0,
            alpha: 1.0,
            opaque: false,
            visible: true,
            content: None,
            fresh: false,
            damage: Vec::new(),
            sub: None,
            mounted: None,
            placed: None,
        }
    }

    /// The buffer's size once transformed.
    fn buffer_size(&self) -> Option<(i32, i32)> {
        let (w, h) = self.content.as_ref()?.size;
        Some(if self.transform & ROT_90 != 0 {
            (h, w)
        } else {
            (w, h)
        })
    }

    /// Its offset and scale in its parent (AOSP `RequestedLayerState::getTransform`): a
    /// destination frame overrides position and scale.
    fn geometry(&self) -> ((f32, f32), (f32, f32)) {
        let Some([l, t, r, b]) = self.dest else {
            return (self.position, self.scale);
        };
        let at = (l.max(0) as f32, t.max(0) as f32);
        match self.buffer_size() {
            Some((w, h)) => (at, ((r - l) as f32 / w as f32, (b - t) as f32 / h as f32)),
            None => (at, (1.0, 1.0)),
        }
    }

    fn set(&mut self, what: What) {
        match what {
            What::Parent(_) => unreachable!("the tree reparents"),
            What::Buffer(None) => {
                self.content = None;
                self.damage.clear();
            }
            What::Buffer(Some(buffer)) => {
                // One that can't be mapped changes nothing.
                if let Some(content) = Content::new(buffer) {
                    self.content = Some(content);
                    self.damage.clear();
                    self.fresh = true;
                }
            }
            What::Geometry {
                source: [l, t, r, b],
                dest,
                transform,
            } => {
                self.source = rect([l.max(0), t.max(0), r, b]);
                self.dest = rect(dest);
                self.transform = transform;
            }
            What::Transform(t) => self.transform = t,
            What::Crop(c) => self.crop = rect(c),
            What::Position(x, y) => self.position = (x, y),
            What::Scale(x, y) => self.scale = (x.max(0.0), y.max(0.0)),
            What::Visible(v) => self.visible = v,
            What::Z(z) => self.z = z,
            What::Alpha(a) => self.alpha = a.clamp(0.0, 1.0),
            What::Opaque(v) => self.opaque = v,
            What::Damage(rects) => self.damage = rects,
        }
    }
}

/// `r` unless it is empty.
fn rect(r: [i32; 4]) -> Option<[i32; 4]> {
    (r[2] > r[0] && r[3] > r[1]).then_some(r)
}

fn intersect(a: [i32; 4], b: [i32; 4]) -> [i32; 4] {
    [
        a[0].max(b[0]),
        a[1].max(b[1]),
        a[2].min(b[2]),
        a[3].min(b[3]),
    ]
}

const FLIP_H: i32 = 1;
const FLIP_V: i32 = 2;
const ROT_90: i32 = 4;

/// The Wayland transform that shows a buffer as Android does with `transform` (flips, then
/// a clockwise quarter turn): Wayland's names what was done to the buffer, which the
/// compositor undoes.
fn wayland_transform(transform: i32) -> Transform {
    match transform & (FLIP_H | FLIP_V | ROT_90) {
        1 => Transform::Flipped,
        2 => Transform::Flipped180,
        3 => Transform::_180,
        4 => Transform::_90,
        5 => Transform::Flipped270,
        6 => Transform::Flipped90,
        7 => Transform::_270,
        _ => Transform::Normal,
    }
}

/// `r` of a buffer of `size`, where `transform` puts it in the transformed buffer.
fn transformed(r: [i32; 4], (w, h): (i32, i32), transform: i32) -> [i32; 4] {
    let [mut l, mut t, mut r, mut b] = r;
    if transform & FLIP_H != 0 {
        (l, r) = (w - r, w - l);
    }
    if transform & FLIP_V != 0 {
        (t, b) = (h - b, h - t);
    }
    if transform & ROT_90 != 0 {
        (l, t, r, b) = (h - b, l, h - t, r);
    }
    [l, t, r, b]
}

struct Host {
    sub: Weak<Subsurface>,
    children: Vec<u64>,
    /// The layers shown by the last composition, bottom first, and how many of them are
    /// below the host's own content.
    shown: Vec<u64>,
    below: usize,
}

#[derive(Default)]
struct Tree {
    nodes: HashMap<u64, Node>,
    hosts: HashMap<HostKey, Host>,
    applied: u64,
    unsettled: VecDeque<(u64, Vec<Settle>)>,
}

fn tree() -> MutexGuard<'static, Tree> {
    static TREE: LazyLock<Mutex<Tree>> = LazyLock::new(Mutex::default);
    TREE.lock().unwrap_or_else(PoisonError::into_inner)
}

/// `host` was placed anew in its window: its layers follow.
pub(super) fn host_moved(host: &Arc<Subsurface>) {
    let mut settles = Vec::new();
    tree().compose(Arc::as_ptr(host) as HostKey, &mut settles);
}

/// `host` was destroyed: its layers are offscreen, and those nobody holds go.
pub(super) fn host_gone(host: &Subsurface) {
    if !host.is_host() {
        return;
    }
    let mut tree = tree();
    let Some(gone) = tree.hosts.remove(&(std::ptr::from_ref(host) as HostKey)) else {
        return;
    };
    for id in gone.shown {
        tree.unmount(id);
    }
    for id in gone.children {
        if let Some(n) = tree.nodes.get_mut(&id) {
            n.up = Up::None;
        }
        tree.drop_if_gone(id);
    }
}

/// A layer to show, from the flattened tree.
struct Shown {
    id: u64,
    place: LayerPlace,
}

/// What a layer inherits from those above it, in window px.
#[derive(Clone, Copy)]
struct Above {
    at: (f32, f32),
    scale: (f32, f32),
    clip: [i32; 4],
    alpha: f32,
}

impl Tree {
    fn create(
        &mut self,
        host: Option<&Arc<Subsurface>>,
        holder: u64,
        id: u64,
        parent: Parent,
    ) -> i64 {
        if id == 0 || self.nodes.contains_key(&id) {
            return FAILED;
        }
        if let Parent::Layer(p) = parent
            && !self.nodes.contains_key(&p)
        {
            return FAILED;
        }
        self.nodes.insert(id, Node::new(holder));
        self.attach(host, id, parent);
        1
    }

    fn release(&mut self, id: u64) {
        if let Some(n) = self.nodes.get_mut(&id) {
            n.holder = None;
        }
        self.drop_if_gone(id);
    }

    /// Removes a layer nobody holds and that has no parent, and so its children that nobody
    /// holds; the others stay offscreen.
    fn drop_if_gone(&mut self, id: u64) {
        let gone = |n: &Node| n.holder.is_none() && n.up == Up::None;
        if !self.nodes.get(&id).is_some_and(gone) {
            return;
        }
        self.unmount(id);
        let children = self.nodes.remove(&id).map_or(Vec::new(), |n| n.children);
        for child in children {
            if let Some(n) = self.nodes.get_mut(&child) {
                n.up = Up::None;
            }
            self.drop_if_gone(child);
        }
    }

    /// Takes a layer's surface off its host at once.
    fn unmount(&mut self, id: u64) {
        if let Some(n) = self.nodes.get_mut(&id) {
            if let Some(sub) = n.sub.as_ref().filter(|_| n.mounted.is_some()) {
                sub.unmount();
            }
            n.mounted = None;
            n.placed = None;
        }
    }

    fn children(&mut self, up: Up) -> Option<&mut Vec<u64>> {
        match up {
            Up::None => None,
            Up::Host(key) => self.hosts.get_mut(&key).map(|h| &mut h.children),
            Up::Layer(id) => self.nodes.get_mut(&id).map(|n| &mut n.children),
        }
    }

    /// Moves layer `id` under `parent` (`Parent::Host`: `host`).
    fn attach(&mut self, host: Option<&Arc<Subsurface>>, id: u64, parent: Parent) {
        let up = match (parent, host) {
            (Parent::Host, Some(host)) if host.can_host() => {
                let key = Arc::as_ptr(host) as HostKey;
                self.hosts.entry(key).or_insert_with(|| Host {
                    sub: Arc::downgrade(host),
                    children: Vec::new(),
                    shown: Vec::new(),
                    below: 0,
                });
                host.set_host();
                Up::Host(key)
            }
            (Parent::Layer(p), _) if self.nodes.contains_key(&p) => {
                // Never under itself.
                let mut at = Up::Layer(p);
                while let Up::Layer(a) = at {
                    if a == id {
                        eprintln!("W/droiduin: a layer can't be its own ancestor");
                        return;
                    }
                    at = self.nodes.get(&a).map_or(Up::None, |n| n.up);
                }
                Up::Layer(p)
            }
            _ => Up::None,
        };
        let Some(old) = self.nodes.get(&id).map(|n| n.up) else {
            return;
        };
        if old == up {
            return;
        }
        if let Some(siblings) = self.children(old) {
            siblings.retain(|&c| c != id);
        }
        if let Some(siblings) = self.children(up) {
            siblings.push(id);
        }
        if let Some(n) = self.nodes.get_mut(&id) {
            n.up = up;
        }
    }

    /// The host above layer `id`, if it isn't offscreen.
    fn host_of(&self, id: u64) -> Option<HostKey> {
        let mut up = Up::Layer(id);
        loop {
            match up {
                Up::None => return None,
                Up::Host(key) => return Some(key),
                Up::Layer(id) => up = self.nodes.get(&id)?.up,
            }
        }
    }

    /// Applies `changes` in order and shows them; the transaction's number.
    fn apply(&mut self, host: Option<&Arc<Subsurface>>, changes: Vec<Change>) -> u64 {
        let mut dirty: Vec<HostKey> = Vec::new();
        let mut parted = Vec::new();
        for Change { layer, what } in changes {
            let mut touch = |key: Option<HostKey>| {
                if let Some(key) = key.filter(|k| !dirty.contains(k)) {
                    dirty.push(key);
                }
            };
            touch(self.host_of(layer));
            match what {
                What::Parent(parent) => {
                    self.attach(host, layer, parent);
                    touch(self.host_of(layer));
                    parted.push(layer);
                }
                what => {
                    if let Some(n) = self.nodes.get_mut(&layer) {
                        n.set(what);
                    }
                }
            }
        }
        let mut settles = Vec::new();
        for key in dirty {
            self.compose(key, &mut settles);
        }
        for id in parted {
            self.drop_if_gone(id);
        }
        self.applied += 1;
        if self.unsettled.len() >= UNSETTLED {
            self.unsettled.pop_front();
        }
        self.unsettled.push_back((self.applied, settles));
        self.applied
    }

    /// Shows the tree under host `key` as it is now, all at once.
    fn compose(&mut self, key: HostKey, settles: &mut Vec<Settle>) {
        let Some(host) = self.hosts.get(&key) else {
            return;
        };
        let Some(sub) = host.sub.upgrade() else {
            return;
        };
        let (order, below) = match sub.live() {
            Some(live) => self.flatten(host, &live, sub.is_bare()),
            // In no window yet, or headless.
            None => (Vec::new(), 0),
        };
        let (old, old_below) = (host.shown.clone(), host.below);
        if order.is_empty() && old.is_empty() {
            return;
        }
        let mut changed = false;
        // Gone from the host, or hidden: no buffer from the commit below on.
        let mut left = Vec::new();
        for &id in old.iter().filter(|id| order.iter().all(|s| s.id != **id)) {
            let elsewhere = self.host_of(id) != Some(key);
            if let Some(n) = self.nodes.get_mut(&id)
                && n.mounted == Some(key)
                && let Some(layer) = &n.sub
            {
                layer.hide_layer();
                n.placed = None;
                changed = true;
                if elsewhere {
                    left.push(id);
                }
            }
        }
        if !order.is_empty() {
            sub.ensure_base();
        }
        let mut stack = below != old_below || order.iter().map(|s| s.id).ne(old.iter().copied());
        let mut subs = Vec::with_capacity(order.len());
        for Shown { id, place } in &order {
            let Some(n) = self.nodes.get_mut(id) else {
                continue;
            };
            let Some(content) = &n.content else { continue };
            if n.sub.is_none() {
                n.sub = sub.new_layer();
            }
            let Some(layer) = &n.sub else { continue };
            if n.mounted != Some(key) {
                layer.mount(&sub);
                n.mounted = Some(key);
                n.placed = None;
                stack = true;
            }
            let post = n.fresh || n.placed.is_none_or(|p| p.opaque != place.opaque);
            if n.placed != Some(*place) {
                layer.place_layer(place);
            } else if !post {
                subs.push(layer.clone());
                continue;
            }
            // Attached anew, all of the buffer is damaged.
            let damage = if n.placed.is_some() {
                &n.damage[..]
            } else {
                &[]
            };
            if !post {
                layer.commit_layer();
            } else if let Some(settle) = layer.post_layer(content, damage) {
                settles.push(settle);
            }
            n.fresh = false;
            n.damage.clear();
            n.placed = Some(*place);
            changed = true;
            subs.push(layer.clone());
        }
        if stack {
            sub.stack_layers(&subs, below.min(subs.len()));
        }
        if changed || stack {
            sub.commit_layers();
        }
        for id in left {
            self.unmount(id);
        }
        if let Some(host) = self.hosts.get_mut(&key) {
            host.shown = order.iter().map(|s| s.id).collect();
            host.below = below;
        }
    }

    /// The layers of `host` that show, bottom first, and how many go below its own content.
    /// A `bare` host has none to go below of.
    fn flatten(&self, host: &Host, live: &Live, bare: bool) -> (Vec<Shown>, usize) {
        let place = &live.place;
        let [x, y, w, h] = place.rect;
        let sized = place.buffer.0 > 1 || place.buffer.1 > 1;
        let above = if sized {
            let [cx, cy, cw, ch] = place.clip;
            Above {
                at: (x as f32, y as f32),
                scale: (
                    w as f32 / place.buffer.0 as f32,
                    h as f32 / place.buffer.1 as f32,
                ),
                clip: [cx, cy, cx + cw, cy + ch],
                alpha: place.alpha,
            }
        } else {
            Above {
                at: (x as f32, y as f32),
                scale: (1.0, 1.0),
                clip: [0, 0, live.window.0, live.window.1],
                alpha: place.alpha,
            }
        };
        let mut order = Vec::new();
        let (under, over) = self.by_z(&host.children);
        for id in under {
            self.visit(id, above, live, &mut order);
        }
        let below = if bare { 0 } else { order.len() };
        for id in over {
            self.visit(id, above, live, &mut order);
        }
        (order, below)
    }

    /// `children` by z then age: those below their parent's content, and those above.
    fn by_z(&self, children: &[u64]) -> (Vec<u64>, Vec<u64>) {
        let z = |id: &u64| self.nodes.get(id).map_or(0, |n| n.z);
        let mut sorted = children.to_vec();
        sorted.sort_by_key(z);
        sorted.into_iter().partition(|id| z(id) < 0)
    }

    fn visit(&self, id: u64, above: Above, live: &Live, order: &mut Vec<Shown>) {
        let Some(n) = self.nodes.get(&id) else {
            return;
        };
        let alpha = above.alpha * n.alpha;
        if !n.visible || alpha <= 0.0 {
            return;
        }
        let ((x, y), (sx, sy)) = n.geometry();
        let at = (
            above.at.0 + x * above.scale.0,
            above.at.1 + y * above.scale.1,
        );
        let scale = (above.scale.0 * sx, above.scale.1 * sy);
        let map = |[l, t, r, b]: [i32; 4]| {
            [
                (at.0 + l as f32 * scale.0).round() as i32,
                (at.1 + t as f32 * scale.1).round() as i32,
                (at.0 + r as f32 * scale.0).round() as i32,
                (at.1 + b as f32 * scale.1).round() as i32,
            ]
        };
        let clip = n.crop.map_or(above.clip, |c| intersect(above.clip, map(c)));
        let inherited = Above {
            at,
            scale,
            clip,
            alpha,
        };
        let (under, over) = self.by_z(&n.children);
        for child in under {
            self.visit(child, inherited, live, order);
        }
        if let (Some(content), Some((bw, bh))) = (&n.content, n.buffer_size()) {
            let rect = map([0, 0, bw, bh]);
            if let Some(shown) = self::rect(intersect(rect, clip)) {
                order.push(Shown {
                    id,
                    place: place(n, content, live, rect, shown, alpha),
                });
            }
        }
        for child in over {
            self.visit(child, inherited, live, order);
        }
    }
}

/// How `n` shows with its buffer in `rect`, of which `shown` is visible (window px).
fn place(
    n: &Node,
    content: &Content,
    live: &Live,
    rect: [i32; 4],
    shown: [i32; 4],
    alpha: f32,
) -> LayerPlace {
    let logical = |v: i32| px_to_logical_signed(v, live.scale);
    // Both edges are rounded, so that adjoining layers adjoin on screen too.
    let edge = |i: usize| logical(shown[i]);
    let (left, top) = (edge(0), edge(1));
    let (w, h) = content.size;
    let source = n.source.map(|s| intersect(s, [0, 0, w, h]));
    let region = source.and_then(self::rect).map(|s| {
        let [l, t, r, b] = transformed(s, content.size, n.transform);
        [l, t, r - l, b - t]
    });
    LayerPlace {
        at: (left - logical(live.origin.0), top - logical(live.origin.1)),
        size: ((edge(2) - left).max(1), (edge(3) - top).max(1)),
        part: (
            [
                shown[0] - rect[0],
                shown[1] - rect[1],
                shown[2] - shown[0],
                shown[3] - shown[1],
            ],
            (rect[2] - rect[0], rect[3] - rect[1]),
        ),
        region,
        transform: wayland_transform(n.transform),
        opaque: n.opaque || content.opaque,
        alpha,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::display::SubPlacement;

    fn live() -> Live {
        Live {
            place: SubPlacement {
                rect: [20, 20, 300, 200],
                buffer: (300, 200),
                above: false,
                opaque: true,
                clip: [20, 20, 300, 200],
                alpha: 1.0,
            },
            origin: (20, 20),
            scale: 120,
            window: (420, 900),
        }
    }

    fn buffer(w: i32, h: i32) -> What {
        let (fd, _) = Mapping::create(c"droiduin-test", (w * h * 4) as usize).unwrap();
        What::Buffer(Some(Buffer {
            size: (w, h),
            opaque: false,
            memory: Memory::Shared(fd),
        }))
    }

    /// A tree of its own with a headless host, and layers 1.. under the parents given.
    fn tree_of(parents: &[Parent]) -> (Tree, Arc<Subsurface>) {
        let host = Subsurface::headless(300, 200);
        let mut tree = Tree::default();
        for (i, &p) in parents.iter().enumerate() {
            assert_eq!(tree.create(Some(&host), 5, i as u64 + 1, p), 1);
        }
        (tree, host)
    }

    fn set(tree: &mut Tree, host: &Arc<Subsurface>, changes: Vec<(u64, What)>) {
        let changes = changes
            .into_iter()
            .map(|(layer, what)| Change { layer, what })
            .collect();
        tree.apply(Some(host), changes);
    }

    fn shown(tree: &Tree) -> (Vec<Shown>, usize) {
        tree.flatten(tree.hosts.values().next().unwrap(), &live(), false)
    }

    fn ids(tree: &Tree) -> Vec<u64> {
        shown(tree).0.iter().map(|s| s.id).collect()
    }

    #[test]
    fn layers_stack_by_z_around_their_parents() {
        use Parent::*;
        let (mut t, h) = tree_of(&[Host, Host, Layer(1), Layer(1), Host]);
        let all = (1..=5).map(|id| (id, buffer(10, 10))).collect();
        set(&mut t, &h, all);
        assert_eq!(ids(&t), [1, 3, 4, 2, 5]);
        set(
            &mut t,
            &h,
            vec![(1, What::Z(2)), (3, What::Z(-1)), (5, What::Z(-7))],
        );
        // 5 is below the host's content.
        assert_eq!(ids(&t), [5, 2, 3, 1, 4]);
        assert_eq!(shown(&t).1, 1);
        // A hidden or transparent layer takes its children along; a reparented one moves.
        set(
            &mut t,
            &h,
            vec![(1, What::Visible(false)), (4, What::Parent(Host))],
        );
        assert_eq!(ids(&t), [5, 2, 4]);
        set(
            &mut t,
            &h,
            vec![(4, What::Alpha(0.0)), (2, What::Buffer(Option::None))],
        );
        assert_eq!(ids(&t), [5]);
        // Never under itself.
        set(&mut t, &h, vec![(1, What::Parent(Layer(3)))]);
        assert_eq!(t.nodes[&1].up, Up::Host(Arc::as_ptr(&h) as HostKey));
    }

    #[test]
    fn geometry_composes_down_the_tree() {
        let (mut t, h) = tree_of(&[Parent::Host, Parent::Layer(1)]);
        set(
            &mut t,
            &h,
            vec![
                (1, What::Position(10.0, 20.0)),
                (1, What::Scale(2.0, 2.0)),
                (1, What::Crop([0, 0, 50, 50])),
                (1, What::Alpha(0.5)),
                (2, buffer(64, 32)),
                (
                    2,
                    What::Geometry {
                        source: [0, 0, 32, 32],
                        dest: [40, 0, 56, 16],
                        transform: 0,
                    },
                ),
            ],
        );
        let place = shown(&t).0[0].place;
        // In the window: from (20+10+80, 20+20) 32x32, cut at x = 20+10+100; the host is at 20.
        assert_eq!((place.at, place.size), ((90, 20), (20, 32)));
        assert_eq!(place.part, ([0, 0, 20, 32], (32, 32)));
        assert_eq!(place.region, Some([0, 0, 32, 32]));
        assert_eq!(place.alpha, 0.5);
        // Cropped away.
        set(&mut t, &h, vec![(1, What::Crop([0, 0, 40, 50]))]);
        assert!(ids(&t).is_empty());
    }

    #[test]
    fn a_layer_lives_while_held_or_parented() {
        use Parent::*;
        let (mut t, h) = tree_of(&[Host, Layer(1), Layer(1)]);
        t.release(1);
        t.release(2);
        assert_eq!(t.nodes.len(), 3);
        // Detached: gone with the child nobody holds; the held one is offscreen.
        set(&mut t, &h, vec![(1, What::Parent(None))]);
        assert_eq!(t.nodes.keys().collect::<Vec<_>>(), [&3]);
        assert_eq!(t.nodes[&3].up, Up::None);
        t.release(3);
        assert!(t.nodes.is_empty());
    }

    #[test]
    fn a_source_rect_turns_with_its_buffer() {
        // The left 10 px of a 100x40 buffer.
        let left = [0, 0, 10, 40];
        assert_eq!(transformed(left, (100, 40), 0), left);
        assert_eq!(transformed(left, (100, 40), FLIP_H), [90, 0, 100, 40]);
        // Clockwise, the left side is on top.
        assert_eq!(transformed(left, (100, 40), ROT_90), [0, 0, 40, 10]);
        assert_eq!(transformed(left, (100, 40), 7), [0, 90, 40, 100]);
    }
}
