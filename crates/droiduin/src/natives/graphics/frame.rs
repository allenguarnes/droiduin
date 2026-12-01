//! The frame hand-off (`droiduin.graphics.Frame`) and the render nodes replay keeps between
//! frames, as hwui's render thread keeps its `RenderNode` tree while the UI thread syncs only
//! the nodes that changed. Each render node a frame ever drew has a slot (`NodeSync` on the
//! Java side) holding a copy of its last complete recording (ops, the bitmaps it draws, the
//! slots of the nodes it draws), its property prologue and Z. A hand-off carries the root list
//! plus the nodes whose recording or properties changed since the last one; a recording is
//! copied only when its list id or version differs from the kept one. Replay then reads every
//! node from here, so a frame's cost on the main thread follows what changed and what is on
//! screen, not how many nodes the window has.
//!
//! Slots are dropped when Java collects their node (`sync`'s freed slots, applied first). A
//! kept recording holds counts of its bitmaps ([`bitmap::keep`]); their images are taken
//! once per replay, so a mutated bitmap draws its new pixels.
//!
//! Replay sees slot `k` as frame list `k`, the root at 0, and node tables as slots. A slot whose
//! node draws nothing (none sent yet, a discarded recording, a transparent node) is an empty
//! list: drawn, it draws nothing.

use std::ops::Range;
use std::sync::{Arc, Mutex, MutexGuard};

use jni::JNIEnv;
use jni::objects::{JByteBuffer, JIntArray, JLongArray, JObjectArray};
use jni::sys::{jint, jlong};
use skia_safe::{Image, Point3};

use super::bitmap::{self, NativeBitmap};
use super::ops;
use super::replay::{Light, List};

/// The JNI arguments describing a `droiduin.graphics.Frame`.
pub(super) struct FrameArgs<'l> {
    pub buffers: JObjectArray<'l>,
    pub lists: JIntArray<'l>,
    pub list_count: jint,
    pub refs: JIntArray<'l>,
    pub handles: JLongArray<'l>,
    pub handle_count: jint,
    pub props: JByteBuffer<'l>,
    pub props_size: jint,
    pub sync: JIntArray<'l>,
}

/// Ints per entry in `Frame.lists`.
const STRIDE: usize = 12;
/// `Frame.DRAWN`.
const DRAWN: jint = 1;
/// `Frame.SYNC_HEADER`.
const SYNC_HEADER: usize = 8;
/// Slots beyond this are a malformed table, not a window's nodes.
const MAX_SLOTS: usize = 1 << 22;

/// A render node as replay keeps it; empty (the default) while it draws nothing.
#[derive(Default)]
struct Node {
    ops: Vec<u8>,
    bitmaps: Vec<Option<Arc<NativeBitmap>>>,
    /// Their images, taken again for every replay.
    images: Vec<Option<Image>>,
    /// The slots of its node table.
    nodes: Vec<i32>,
    prologue: Vec<u8>,
    z: f32,
    /// The recording's list id and version (0 for none).
    id: i32,
    version: i32,
}

/// The kept nodes, by slot (slot 0, the root's, is never one).
static NODES: Mutex<Vec<Node>> = Mutex::new(Vec::new());

/// Hand-off scratch, reused across frames on a thread.
#[derive(Default)]
struct Scratch {
    /// `Frame.lists`, `Frame.refs`, `Frame.sync`, `Frame.handles`.
    meta: Vec<jint>,
    refs: Vec<jint>,
    sync: Vec<jint>,
    raw: Vec<jlong>,
    /// The root's images.
    images: Vec<Option<Image>>,
    /// Always empty between replays; keeps its allocation.
    lists: Vec<List<'static>>,
}

thread_local! {
    static SCRATCH: std::cell::RefCell<Scratch> = std::cell::RefCell::default();
}

/// Reuses `v`'s allocation for another element type of the same layout; empty on return.
fn recycle<T, U>(mut v: Vec<T>) -> Vec<U> {
    v.clear();
    v.into_iter().map(|_| unreachable!()).collect()
}

fn bad() -> Option<String> {
    Some("malformed frame tables".to_owned())
}

/// `start..start + len` if both are non-negative.
fn range(start: jint, len: jint) -> Option<Range<usize>> {
    let start = usize::try_from(start).ok()?;
    Some(start..start.checked_add(usize::try_from(len).ok()?)?)
}

/// Applies the hand-off `a` to the kept nodes, then runs `f` on the frame (the root at 0, every
/// slot after it) and its light; `gpu`: the frame goes to the render thread (HARDWARE bitmaps
/// draw their textures), else it is drawn on the CPU here. `Err(None)` if reading it raised a
/// Java exception, `Err(Some(_))` if it is inconsistent.
pub(super) fn with_frame<R>(
    env: &mut JNIEnv,
    a: &FrameArgs,
    gpu: bool,
    f: impl FnOnce(&[List], Option<Light>) -> R,
) -> Result<R, Option<String>> {
    SCRATCH.with_borrow_mut(|s| {
        let n = usize::try_from(a.list_count).map_err(|_| bad())?;
        if n == 0 {
            return Err(bad());
        }
        s.meta.resize(n * STRIDE, 0);
        env.get_int_array_region(&a.lists, 0, &mut s.meta)
            .map_err(|_| None)?;
        read_ints(env, &a.refs, &mut s.refs)?;
        read_ints(env, &a.sync, &mut s.sync)?;
        s.raw
            .resize(usize::try_from(a.handle_count).map_err(|_| bad())?, 0);
        if !s.raw.is_empty() {
            env.get_long_array_region(&a.handles, 0, &mut s.raw)
                .map_err(|_| None)?;
        }
        let props: &[u8] = if a.props_size == 0 {
            &[]
        } else {
            ops(env, &a.props, a.props_size).ok_or(None)?
        };
        let header = s.sync.get(..SYNC_HEADER).ok_or_else(bad)?;
        let light = (header[0] != 0).then(|| Light {
            pos: Point3::new(
                f32::from_bits(header[1] as u32),
                f32::from_bits(header[2] as u32),
                f32::from_bits(header[3] as u32),
            ),
            radius: f32::from_bits(header[4] as u32),
            ambient_alpha: header[5],
            spot_alpha: header[6],
        });
        let freed = usize::try_from(header[7])
            .ok()
            .and_then(|k| s.sync.get(SYNC_HEADER..SYNC_HEADER.checked_add(k)?))
            .ok_or_else(bad)?;

        let mut nodes = NODES.lock().unwrap_or_else(|e| e.into_inner());
        for &slot in freed {
            if let Some(node) = usize::try_from(slot).ok().and_then(|i| nodes.get_mut(i)) {
                *node = Node::default();
            }
        }
        let meta = s.meta.as_chunks::<STRIDE>().0;
        for (k, m) in meta.iter().enumerate().skip(1) {
            sync_node(env, a, k, m, &s.refs, &s.raw, props, &mut nodes)?;
        }

        let root = &meta[0];
        let buf = env
            .get_object_array_element(&a.buffers, 0)
            .map(JByteBuffer::from)
            .map_err(|_| None)?;
        let root_ops = ops(env, &buf, root[0]);
        let _ = env.delete_local_ref(buf);
        let root_ops = root_ops.ok_or(None)?;
        let root_raw = range(root[1], root[2])
            .and_then(|r| s.raw.get(r))
            .ok_or_else(bad)?;
        let root_refs = range(root[3], root[4])
            .and_then(|r| s.refs.get(r))
            .ok_or_else(bad)?;
        cover(&mut nodes, root_refs)?;
        // SAFETY: Java holds the display list handle lock across this call, so no handle in
        // the table is freed (recycled) meanwhile.
        unsafe { bitmap::collect_images(root_raw, &mut s.images, gpu) };
        for node in nodes.iter_mut().filter(|n| !n.bitmaps.is_empty()) {
            node.images.clear();
            node.images.extend(
                node.bitmaps
                    .iter()
                    .map(|b| b.as_ref().and_then(|b| b.replay_image(gpu))),
            );
        }

        let mut lists: Vec<List> = recycle(std::mem::take(&mut s.lists));
        lists.push(List {
            ops: root_ops,
            images: &s.images,
            nodes: root_refs,
            prologue: &[],
            z: 0.0,
            id: root[8],
            version: root[9],
        });
        lists.extend(nodes.iter().skip(1).map(|node| List {
            ops: &node.ops,
            images: &node.images,
            nodes: &node.nodes,
            prologue: &node.prologue,
            z: node.z,
            id: node.id,
            version: node.version,
        }));
        let r = f(&lists, light);
        s.lists = recycle(lists);
        s.images.clear();
        Ok(r)
    })
}

/// Reads all of `array` into `out`.
fn read_ints(
    env: &mut JNIEnv,
    array: &JIntArray,
    out: &mut Vec<jint>,
) -> Result<(), Option<String>> {
    let len = usize::try_from(env.get_array_length(array).map_err(|_| None)?).map_err(|_| bad())?;
    out.resize(len, 0);
    if len > 0 {
        env.get_int_array_region(array, 0, out).map_err(|_| None)?;
    }
    Ok(())
}

/// Applies entry `k` (`m`, its `Frame.lists` ints) to its node's slot.
#[allow(clippy::too_many_arguments)]
fn sync_node(
    env: &mut JNIEnv,
    a: &FrameArgs,
    k: usize,
    m: &[jint; STRIDE],
    refs: &[jint],
    raw: &[jlong],
    props: &[u8],
    nodes: &mut MutexGuard<Vec<Node>>,
) -> Result<(), Option<String>> {
    let slot = usize::try_from(m[10])
        .ok()
        .filter(|&s| s > 0 && s < MAX_SLOTS)
        .ok_or_else(bad)?;
    if slot >= nodes.len() {
        nodes.resize_with(slot + 1, Node::default);
    }
    if m[11] & DRAWN == 0 {
        nodes[slot] = Node::default();
        return Ok(());
    }
    let table = range(m[3], m[4])
        .and_then(|r| refs.get(r))
        .ok_or_else(bad)?;
    cover(nodes, table)?;
    let node = &mut nodes[slot];
    let prologue = usize::try_from(m[5])
        .ok()
        .zip(usize::try_from(m[6]).ok())
        .and_then(|(start, end)| props.get(start..end))
        .ok_or_else(bad)?;
    node.prologue.clear();
    node.prologue.extend_from_slice(prologue);
    node.z = f32::from_bits(m[7] as u32);
    if node.id == m[8] && node.version == m[9] && node.ops.len() == m[0] as usize {
        return Ok(());
    }
    let handles = range(m[1], m[2]).and_then(|r| raw.get(r)).ok_or_else(bad)?;
    let buf = env
        .get_object_array_element(&a.buffers, k as jint)
        .map(JByteBuffer::from)
        .map_err(|_| None)?;
    let recording = ops(env, &buf, m[0]);
    let _ = env.delete_local_ref(buf);
    let recording = recording.ok_or(None)?;
    node.ops.clear();
    node.ops.extend_from_slice(recording);
    node.bitmaps.clear();
    // SAFETY: Java holds the display list handle lock across this call, so every handle in
    // the table is live.
    node.bitmaps
        .extend(handles.iter().map(|&h| unsafe { bitmap::keep(h) }));
    node.nodes.clear();
    node.nodes.extend_from_slice(table);
    node.id = m[8];
    node.version = m[9];
    Ok(())
}

/// Makes room for every slot `table` names (a slot no node was sent for yet draws nothing):
/// replay reads a node table's slots as frame lists.
fn cover(nodes: &mut Vec<Node>, table: &[jint]) -> Result<(), Option<String>> {
    let Some(&max) = table.iter().max() else {
        return Ok(());
    };
    let max = usize::try_from(max)
        .ok()
        .filter(|&s| s < MAX_SLOTS)
        .ok_or_else(bad)?;
    if max >= nodes.len() {
        nodes.resize_with(max + 1, Node::default);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn node_tables_reach_only_kept_slots() {
        let mut nodes = Vec::new();
        nodes.resize_with(2, Node::default);
        assert_eq!(cover(&mut nodes, &[1, 7, 3]), Ok(()));
        assert_eq!(nodes.len(), 8);
        assert_eq!(cover(&mut nodes, &[]), Ok(()));
        assert_eq!(nodes.len(), 8);
        assert!(cover(&mut nodes, &[1, MAX_SLOTS as i32]).is_err());
        assert!(cover(&mut nodes, &[-1]).is_err());
    }
}
