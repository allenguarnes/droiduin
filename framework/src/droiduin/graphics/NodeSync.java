package droiduin.graphics;

import android.graphics.RenderNode;
import droiduin.Internal;
import java.lang.ref.Cleaner;
import java.util.Arrays;

/**
 * What native replay keeps of the render nodes between frames, from Java's side, as hwui's
 * render thread keeps its render nodes and the UI thread syncs only the changed ones. Each node a
 * frame draws gets a slot in native replay's retained nodes (a small dense index); from then
 * on, a change to its recording or properties queues it, and the next {@link Frame} sends only
 * the queued nodes. A frame therefore costs the views that changed, not every node in the
 * window (a long ScrollView has thousands, mostly off screen).
 *
 * <p>A node's slot is freed when the node is collected: its Cleaner queues the slot, the next
 * frame tells native replay to drop it, and only after that call is the slot reused.
 */
public final class NodeSync {
    private static final Object LOCK = new Object();

    // Guarded by LOCK.
    private static RenderNode[] sQueue = new RenderNode[64];
    private static int sQueued;
    private static int[] sFreed = new int[16];
    private static int sFreedCount;

    // Guarded by DisplayList.HANDLE_LOCK (frames are built under it).
    private static int[] sFree = new int[16];
    private static int sFreeCount;
    private static int sNextSlot = 1;
    private static Cleaner sCleaner;

    private NodeSync() {}

    /** Queues {@code node}, which has a slot, for the next frame (once). */
    @Internal
    public static void queue(RenderNode node) {
        synchronized (LOCK) {
            if (node.syncQueued() || node.syncSlot() == 0) {
                return;
            }
            node.setSyncQueued(true);
            if (sQueued == sQueue.length) {
                sQueue = Arrays.copyOf(sQueue, sQueued * 2);
            }
            sQueue[sQueued++] = node;
        }
    }

    /**
     * Moves the queued nodes into {@code into} (grown as needed; returned) and clears their
     * queued flags; {@code count[0]} receives their number. Under the handle lock.
     */
    static RenderNode[] drain(RenderNode[] into, int[] count) {
        synchronized (LOCK) {
            int n = sQueued;
            if (into.length < n) {
                into = new RenderNode[Math.max(n, into.length * 2)];
            }
            for (int i = 0; i < n; i++) {
                RenderNode node = sQueue[i];
                node.setSyncQueued(false);
                into[i] = node;
                sQueue[i] = null;
            }
            sQueued = 0;
            count[0] = n;
            return into;
        }
    }

    /**
     * Appends the slots freed since the last frame to {@code sync} from {@code at} (grown as
     * needed; returned); {@code count[0]} receives their number. Under the handle lock.
     */
    static int[] drainFreed(int[] sync, int at, int[] count) {
        synchronized (LOCK) {
            int n = sFreedCount;
            if (sync.length < at + n) {
                sync = Arrays.copyOf(sync, Math.max(at + n, sync.length * 2));
            }
            System.arraycopy(sFreed, 0, sync, at, n);
            sFreedCount = 0;
            count[0] = n;
            return sync;
        }
    }

    /** Makes {@code n} slots of {@code slots} from {@code at}, which native replay dropped, reusable. */
    static void recycle(int[] slots, int at, int n) {
        if (sFreeCount + n > sFree.length) {
            sFree = Arrays.copyOf(sFree, Math.max(sFreeCount + n, sFree.length * 2));
        }
        System.arraycopy(slots, at, sFree, sFreeCount, n);
        sFreeCount += n;
    }

    /** Gives {@code node} a slot. Under the handle lock. */
    static int allocate(RenderNode node) {
        int slot = sFreeCount > 0 ? sFree[--sFreeCount] : sNextSlot++;
        node.setSyncSlot(slot);
        if (sCleaner == null) {
            sCleaner = Cleaner.create();
        }
        sCleaner.register(node, new Free(slot));
        return slot;
    }

    /** Queues a collected node's slot to be dropped; captures nothing but the slot. */
    private record Free(int slot) implements Runnable {
        @Override
        public void run() {
            synchronized (LOCK) {
                if (sFreedCount == sFreed.length) {
                    sFreed = Arrays.copyOf(sFreed, sFreedCount * 2);
                }
                sFreed[sFreedCount++] = slot;
            }
        }
    }
}
