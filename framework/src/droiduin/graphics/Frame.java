package droiduin.graphics;

import android.graphics.RenderNode;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * One hand-off of a {@link DisplayList} to native replay ({@code natives/graphics/frame.rs}):
 * the list, plus the render nodes whose recording or properties changed since the last
 * hand-off ({@link NodeSync}), flattened into arrays for a single native call. Native replay
 * keeps every node it was sent, by slot, and replays the root over those it keeps. Reused per
 * root list; built and used under {@link DisplayList#HANDLE_LOCK}, so nothing here allocates
 * once the arrays have grown.
 *
 * <p>Entry 0 is the root list; every other entry syncs one node. For entry {@code k}:
 * <ul>
 * <li>{@code buffers[k]}: its op buffer;
 * <li>{@code lists[k * STRIDE ..]}: op bytes, first handle, handle count, first ref, ref count,
 *     prologue start, prologue end, the node's Z (elevation + translationZ, float bits; 0 for
 *     the root), the list's id and its recording's version (keys of replay's layer cache, and
 *     native replay copies a node's recording only when they change), the node's slot (0 for
 *     the root), and {@link #DRAWN} when the node draws its list (else it draws nothing and
 *     the rest is empty);
 * <li>{@code refs[first ref + j]}: the slot of its node table entry {@code j};
 * <li>{@code handles[first handle ..]}: the native handles of its object table (bitmaps);
 * <li>{@code props[prologue start, prologue end)}: for a node, the ops applying its properties
 *     ({@link RenderNode#writeProperties}), replayed before its ops, after {@link Op#HOLES}
 *     when its list punches holes.
 * </ul>
 * {@code sync}: [0] 1 when there is a frame light (node shadows are drawn under it), [1..4]
 * its x, y, z and radius (float bits, device px), [5] and [6] its ambient and spot alpha
 * (0..255), [7] the number n of slots freed since the last hand-off and [8, 8 + n) those slots,
 * which native replay drops first.
 *
 * <p>A node is sent once per frame however often it is drawn. A node being recorded keeps the
 * recording it had (as hwui's staging display list), except a node never sent before, which
 * draws nothing yet.
 */
final class Frame {
    static final int STRIDE = 12;
    /** Entry flag: the node draws its list. */
    static final int DRAWN = 1;
    /** Leading ints of {@link #sync} before the freed slots. */
    static final int SYNC_HEADER = 8;
    /** Keys the nodes' frame indices; only touched under the handle lock. */
    private static int sStamp;

    Object[] buffers = new Object[4];
    int[] lists = new int[4 * STRIDE];
    int listCount;
    int[] refs = new int[8];
    long[] handles = new long[8];
    int handleCount;
    int[] sync = new int[SYNC_HEADER];
    /** Prologue writer, made when a frame first sends a node. */
    DisplayList props;

    private DisplayList[] mLists = new DisplayList[4];
    /** The node of each entry (null for the root). */
    private RenderNode[] mNodes = new RenderNode[4];
    private RenderNode[] mQueued = new RenderNode[16];
    private final int[] mCount = new int[1];
    private int mFreedCount;

    /**
     * Builds the hand-off of {@code root}; with {@code all}, every node it draws transitively
     * is sent, changed or not (frame dumps list them).
     */
    void build(DisplayList root, boolean all) {
        int stamp = ++sStamp;
        if (stamp == 0) {
            stamp = sStamp = 1;
        }
        listCount = 0;
        handleCount = 0;
        if (props != null) {
            props.reset();
        }
        writeLight();
        sync = NodeSync.drainFreed(sync, SYNC_HEADER, mCount);
        mFreedCount = mCount[0];
        sync[SYNC_HEADER - 1] = mFreedCount;
        add(root, null);
        mQueued = NodeSync.drain(mQueued, mCount);
        for (int i = 0, n = mCount[0]; i < n; i++) {
            RenderNode node = mQueued[i];
            mQueued[i] = null;
            // A node being recorded keeps what native replay has; its end queues it again.
            if (!node.isRecording()) {
                send(node, stamp);
            }
        }
        int refCount = 0;
        for (int k = 0; k < listCount; k++) {
            DisplayList l = mLists[k];
            int o = k * STRIDE;
            if (l == null) {
                Arrays.fill(lists, o, o + 7, 0);
                continue;
            }
            int objects = l.objectCount();
            if (handleCount + objects > handles.length) {
                handles = Arrays.copyOf(handles, Math.max(handles.length * 2,
                        handleCount + objects));
            }
            lists[o] = l.size();
            lists[o + 1] = handleCount;
            lists[o + 2] = objects;
            for (int i = 0; i < objects; i++) {
                handles[handleCount++] = l.objectAt(i).nativeHandle();
            }
            int nodes = l.nodeCount();
            if (refCount + nodes > refs.length) {
                refs = Arrays.copyOf(refs, Math.max(refs.length * 2, refCount + nodes));
            }
            lists[o + 3] = refCount;
            lists[o + 4] = nodes;
            int at = refCount;
            refCount += nodes;
            for (int j = 0; j < nodes; j++) {
                RenderNode child = l.nodeAt(j);
                int slot = child.syncSlot();
                if (slot == 0) {
                    // First drawn: native replay has nothing for it, so it is sent now.
                    slot = NodeSync.allocate(child);
                    send(child, stamp);
                } else if (all && !child.isRecording()) {
                    send(child, stamp);
                }
                refs[at + j] = slot;
            }
        }
    }

    /** Entry {@code k}'s list, or null for a node that draws nothing. */
    DisplayList listAt(int k) {
        return mLists[k];
    }

    /** Entry {@code k}'s render node, or null for the root. */
    RenderNode nodeAt(int k) {
        return mNodes[k];
    }

    /** The prologue buffer, or null when no node is sent. */
    ByteBuffer propsBuffer() {
        return props == null ? null : props.buffer();
    }

    int propsSize() {
        return props == null ? 0 : props.size();
    }

    /**
     * After the native call: drops the references to the lists, and makes the slots it
     * dropped reusable.
     */
    void release() {
        Arrays.fill(buffers, 0, listCount, null);
        Arrays.fill(mLists, 0, listCount, null);
        Arrays.fill(mNodes, 0, listCount, null);
        NodeSync.recycle(sync, SYNC_HEADER, mFreedCount);
        mFreedCount = 0;
        sync[SYNC_HEADER - 1] = 0;
    }

    private void writeLight() {
        ShadowLight light = ShadowLight.frameLight();
        int[] s = sync;
        if (light == null) {
            Arrays.fill(s, 0, SYNC_HEADER - 1, 0);
            return;
        }
        s[0] = 1;
        s[1] = Float.floatToRawIntBits(ShadowLight.frameX());
        s[2] = Float.floatToRawIntBits(ShadowLight.frameY());
        s[3] = Float.floatToRawIntBits(ShadowLight.frameZ());
        s[4] = Float.floatToRawIntBits(light.radius);
        s[5] = light.ambientAlpha;
        s[6] = light.spotAlpha;
    }

    /** Adds an entry syncing {@code node}, once per frame. */
    private void send(RenderNode node, int stamp) {
        if (node.frameIndex(stamp) < 0) {
            node.setFrameIndex(stamp, add(node.frameList(), node));
        }
    }

    private int add(DisplayList list, RenderNode node) {
        int k = listCount++;
        if (k == mLists.length) {
            mLists = Arrays.copyOf(mLists, k * 2);
            mNodes = Arrays.copyOf(mNodes, k * 2);
            buffers = Arrays.copyOf(buffers, k * 2);
            lists = Arrays.copyOf(lists, k * 2 * STRIDE);
        }
        mLists[k] = list;
        mNodes[k] = node;
        buffers[k] = list == null ? null : list.buffer();
        int o = k * STRIDE;
        lists[o + 8] = list == null ? 0 : list.id();
        lists[o + 9] = list == null ? 0 : list.version();
        if (node == null) {
            lists[o + 5] = 0;
            lists[o + 6] = 0;
            lists[o + 7] = 0;
            lists[o + 10] = 0;
            lists[o + 11] = DRAWN;
        } else {
            lists[o + 7] = Float.floatToRawIntBits(node.getElevation() + node.getTranslationZ());
            lists[o + 10] = node.syncSlot();
            lists[o + 11] = list == null ? 0 : DRAWN;
            if (props == null) {
                props = new DisplayList(l -> null);
            }
            lists[o + 5] = props.size();
            if (list != null) {
                if (list.hasHoles()) {
                    props.op(Op.HOLES, 0, 0);
                }
                node.writeProperties(props);
            }
            lists[o + 6] = props.size();
        }
        return k;
    }
}
