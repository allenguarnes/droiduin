package droiduin.graphics;

import android.graphics.RenderNode;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * One hand-off of a {@link DisplayList} to native replay: the list plus, transitively, the
 * recordings of the {@link RenderNode}s it draws, flattened into arrays for a single native call
 * ({@code natives/graphics/mod.rs}). Reused per root list; built and used under
 * {@link DisplayList#HANDLE_LOCK}, so nothing here allocates once the arrays have grown.
 *
 * <p>Frame list 0 is the root. For frame list {@code k}:
 * <ul>
 * <li>{@code buffers[k]}: its op buffer;
 * <li>{@code lists[k * STRIDE ..]}: op bytes, first handle, handle count, first ref, ref count,
 *     prologue start, prologue end, the node's Z (elevation + translationZ, float bits; 0 for
 *     the root), the list's id and its recording's version (keys of replay's layer cache);
 * <li>{@code refs[first ref + j]}: the frame list of its node table entry {@code j}, or 0 when
 *     that node draws nothing ({@link RenderNode#frameList});
 * <li>{@code handles[first handle ..]}: the native handles of its object table (bitmaps);
 * <li>{@code props[prologue start, prologue end)}: for a node's list, the ops applying the
 *     node's properties ({@link RenderNode#writeProperties}), replayed before the node's ops.
 * </ul>
 * A node drawn several times, or from several lists, is gathered once; a node that draws
 * itself is cut off by native replay's nesting limit.
 */
final class Frame {
    static final int STRIDE = 10;
    /** Keys the nodes' frame indices; only touched under the handle lock. */
    private static int sStamp;

    Object[] buffers = new Object[4];
    int[] lists = new int[4 * STRIDE];
    int listCount;
    int[] refs = new int[8];
    long[] handles = new long[8];
    int handleCount;
    /** Prologue writer, made when a frame first draws a node. */
    DisplayList props;

    private DisplayList[] mLists = new DisplayList[4];
    /** The node of each frame list (null for the root), for frame dumps. */
    private RenderNode[] mNodes = new RenderNode[4];

    void build(DisplayList root) {
        int stamp = ++sStamp;
        if (stamp == 0) {
            stamp = sStamp = 1;
        }
        listCount = 0;
        handleCount = 0;
        if (props != null) {
            props.reset();
        }
        int refCount = 0;
        add(root, null);
        for (int k = 0; k < listCount; k++) {
            DisplayList l = mLists[k];
            int o = k * STRIDE;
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
            lists[o + 8] = l.id();
            lists[o + 9] = l.version();
            int at = refCount;
            refCount += nodes;
            for (int j = 0; j < nodes; j++) {
                refs[at + j] = index(l.nodeAt(j), stamp);
            }
        }
    }

    /** Frame list {@code k}'s list. */
    DisplayList listAt(int k) {
        return mLists[k];
    }

    /** Frame list {@code k}'s render node, or null for the root. */
    RenderNode nodeAt(int k) {
        return mNodes[k];
    }

    /** The prologue buffer, or null when no node is drawn. */
    ByteBuffer propsBuffer() {
        return props == null ? null : props.buffer();
    }

    int propsSize() {
        return props == null ? 0 : props.size();
    }

    /** Drops the references to the lists after the native call. */
    void release() {
        Arrays.fill(buffers, 0, listCount, null);
        Arrays.fill(mLists, 0, listCount, null);
        Arrays.fill(mNodes, 0, listCount, null);
    }

    private int index(RenderNode node, int stamp) {
        int i = node.frameIndex(stamp);
        if (i < 0) {
            DisplayList list = node.frameList();
            i = list == null ? 0 : add(list, node);
            node.setFrameIndex(stamp, i);
        }
        return i;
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
        buffers[k] = list.buffer();
        int o = k * STRIDE;
        if (node == null) {
            lists[o + 5] = 0;
            lists[o + 6] = 0;
            lists[o + 7] = 0;
        } else {
            lists[o + 7] = Float.floatToRawIntBits(node.getElevation() + node.getTranslationZ());
            if (props == null) {
                props = new DisplayList(l -> null);
            }
            lists[o + 5] = props.size();
            node.writeProperties(props);
            lists[o + 6] = props.size();
        }
        return k;
    }
}
