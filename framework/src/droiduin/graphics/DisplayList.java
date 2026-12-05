package droiduin.graphics;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RenderNode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * A recorded frame: {@link Canvas} ops appended to an off-heap little-endian buffer, replayed into
 * Skia by Rust in one native call ({@link #recordPicture}). Ops are 4-byte aligned; each starts
 * with a header word {@code op | arg << 8} (arg is the paint slot for draw ops) followed by the
 * op's fixed words and, for paths, text and point lists, a variable tail. {@link Op} lists them.
 * Strings and paths are copied into the buffer at record time, so later mutation of the source
 * objects does not change the frame and replay needs no JNI calls.
 *
 * <p>Paints are deduplicated per list: a draw op names one of {@link #PAINT_SLOTS} slots, and a
 * {@link Op#PAINT} op (re)defines a slot only when the paint is new to the list or changed since
 * it was last written. Views reuse a handful of paints, so most draw ops carry no paint data.
 *
 * <p>Bitmaps go into a per-recording object table: ops name an index, and replay receives the
 * table as native bitmap handles in the same call, so a frame copies no pixels. A bitmap caches
 * its index for the current recording, so drawing it again costs no lookup.
 *
 * <p>{@link RenderNode}s drawn into the list go into a node table the same way. Native replay
 * keeps the nodes' lists and properties between frames; the nodes that changed since the last
 * hand-off go with the list in one {@link Frame}, so a frame crosses JNI once and sends only
 * what changed.
 *
 * <p>Not thread-safe: record on one thread, then hand the buffer (or the Picture) over.
 */
public final class DisplayList {
    /** Number of paint slots replay keeps. */
    public static final int PAINT_SLOTS = 16;

    /**
     * Guards native bitmap handles: held while a replay reads the object table and while a
     * bitmap frees its handle, so a concurrent {@code recycle()} cannot free a handle in use.
     */
    public static final Object HANDLE_LOCK = new Object();

    /** Ids and recording versions, unique in the process (lists record on any thread). */
    private static final AtomicInteger sIds = new AtomicInteger();
    private static final AtomicInteger sVersions = new AtomicInteger();

    /** Names the list to replay's layer cache: a node's layer is keyed by its list. */
    private final int mId = sIds.incrementAndGet();
    /** Changes with every {@link #reset}: replay knows a layer's content is unchanged. */
    private int mVersion = sVersions.incrementAndGet();
    private ByteBuffer mBuf;
    private final Canvas mCanvas;
    /** A bitmap canvas's own list: its bitmaps learn it reads them until the next reset. */
    private final boolean mBitmapCanvas;
    private boolean mRecording;
    /** The recording punches holes ({@code Canvas.punchHole}). */
    private boolean mHoles;
    private int mWidth;
    private int mHeight;

    private Bitmap[] mObjects = new Bitmap[8];
    private int mObjectCount;
    private RenderNode[] mNodes = NO_NODES;
    private int mNodeCount;
    /** Bumped per recording; keys the bitmaps' and nodes' cached table indices. */
    private int mGeneration;
    /** Hand-off scratch, made on first use. */
    private Frame mFrame;

    private static final RenderNode[] NO_NODES = {};

    private final Object[] mSlotKey = new Object[PAINT_SLOTS];
    private final int[] mSlotVersion = new int[PAINT_SLOTS];
    private int mEvict;

    public DisplayList() {
        mBuf = ByteBuffer.allocateDirect(16 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        mCanvas = new Canvas(this);
        mBitmapCanvas = false;
    }

    /**
     * The list of a window's frames: its canvas reports hardware acceleration, so views and
     * Compose draw render nodes into it instead of their software fallbacks.
     */
    public static DisplayList forWindow() {
        return new DisplayList(android.graphics.RecordingCanvas::create, 16 * 1024);
    }

    /** A list recording through the canvas {@code canvasFactory} makes for it (render nodes). */
    public DisplayList(Function<DisplayList, Canvas> canvasFactory) {
        this(canvasFactory, 1024);
    }

    private DisplayList(Function<DisplayList, Canvas> canvasFactory, int capacity) {
        mBuf = ByteBuffer.allocateDirect(capacity).order(ByteOrder.LITTLE_ENDIAN);
        mCanvas = canvasFactory.apply(this);
        mBitmapCanvas = false;
    }

    /**
     * A list owned by a bitmap-backed {@code canvas}, which manages its own state and replays
     * the list with {@link #replayInto}; {@link #beginRecording} is not used.
     */
    public DisplayList(Canvas canvas) {
        mBuf = ByteBuffer.allocateDirect(1024).order(ByteOrder.LITTLE_ENDIAN);
        mCanvas = canvas;
        mBitmapCanvas = true;
    }

    /**
     * Clears the list and returns its (reused) canvas, sized {@code width x height} with an
     * identity matrix and a clip of the whole area.
     */
    public Canvas beginRecording(int width, int height) {
        if (mRecording) {
            throw new IllegalStateException("already recording");
        }
        mRecording = true;
        mWidth = width;
        mHeight = height;
        reset();
        mCanvas.beginList(width, height);
        return mCanvas;
    }

    /**
     * Drops the recorded ops, object and node tables and paint slots; the canvas state is
     * untouched.
     */
    public void reset() {
        mBuf.clear();
        if (mBitmapCanvas) {
            for (int i = 0; i < mObjectCount; i++) {
                mObjects[i].removeReader(mCanvas);
            }
        }
        java.util.Arrays.fill(mObjects, 0, mObjectCount, null);
        mObjectCount = 0;
        mHoles = false;
        java.util.Arrays.fill(mNodes, 0, mNodeCount, null);
        mNodeCount = 0;
        mGeneration++;
        mVersion = sVersions.incrementAndGet();
        java.util.Arrays.fill(mSlotKey, null);
        mEvict = 0;
    }

    /** Replays the recording over the pixels of {@code target}, without clearing them. */
    public void replayInto(Bitmap target) {
        syncObjects();
        synchronized (HANDLE_LOCK) {
            target.checkDrawable();
            Frame f = frame(false);
            try {
                nReplayInto(f.buffers, f.lists, f.listCount, f.refs, f.handles, f.handleCount,
                        f.propsBuffer(), f.propsSize(), f.sync, target.nativeHandle());
            } finally {
                f.release();
            }
        }
    }

    /** Ends recording; the canvas must not be used until the next {@link #beginRecording}. */
    public void endRecording() {
        if (!mRecording) {
            throw new IllegalStateException("not recording");
        }
        mRecording = false;
    }

    /** Notes that the recording punches a hole ({@link Op#PUNCH_HOLE}). */
    public void markHoles() {
        mHoles = true;
    }

    /** Whether the recording punches holes. */
    boolean hasHoles() {
        return mHoles;
    }

    /** Recorded bytes. */
    public int size() {
        return mBuf.position();
    }

    /** The op buffer; bytes {@code [0, size())} are the recording. */
    public ByteBuffer buffer() {
        return mBuf;
    }

    /**
     * Replays the recording into a new {@code skia_safe::Picture} with cull rect
     * {@code (0, 0, width, height)} and returns its handle (a {@code Box<Picture>} pointer) for
     * the render thread. Free it with {@link #freePicture} unless ownership is handed over.
     *
     * @throws IllegalArgumentException if the buffer is malformed
     */
    public long recordPicture() {
        syncObjects();
        synchronized (HANDLE_LOCK) {
            boolean dump = FrameDump.ON && FrameDump.due(mId);
            Frame f = frame(dump);
            try {
                if (dump) {
                    FrameDump.write(f, mId, mWidth, mHeight);
                }
                return nRecordPicture(f.buffers, f.lists, f.listCount, f.refs, f.handles,
                        f.handleCount, f.propsBuffer(), f.propsSize(), f.sync, mWidth, mHeight);
            } finally {
                f.release();
            }
        }
    }

    /**
     * Flushes bitmap canvases' pending draws into the bitmaps of this list and the render nodes
     * it draws, before a replay reads them. Call without {@link #HANDLE_LOCK} held.
     */
    public void syncObjects() {
        // Skips walking every list of the frame when no bitmap has pending draws.
        if (Bitmap.hasPendingWriters()) {
            syncObjects(0);
        }
    }

    // ponytail: revisits shared nodes; depth-capped like the native replay (cycles end there).
    private void syncObjects(int depth) {
        for (int i = 0; i < mObjectCount; i++) {
            mObjects[i].syncPending();
        }
        if (depth < 64) {
            for (int j = 0, n = nodeCount(); j < n; j++) {
                DisplayList l = nodeAt(j).frameList();
                if (l != null) {
                    l.syncObjects(depth + 1);
                }
            }
        }
    }

    /**
     * Gathers this list and the nodes to sync ({@link Frame#build}; with {@code all}, every
     * node it draws) into its (reused) frame scratch. Call with {@link #HANDLE_LOCK} held,
     * keep it held until the native call using the frame returns, then {@link Frame#release}
     * it.
     */
    Frame frame(boolean all) {
        Frame f = mFrame;
        if (f == null) {
            f = mFrame = new Frame();
        }
        f.build(this, all);
        return f;
    }

    int id() {
        return mId;
    }

    int version() {
        return mVersion;
    }

    /** Recorded object table entries. */
    int objectCount() {
        return mObjectCount;
    }

    /** Object table entry {@code i}. */
    Bitmap objectAt(int i) {
        return mObjects[i];
    }

    /** Recorded node table entries. */
    public int nodeCount() {
        return mNodeCount;
    }

    /** Node table entry {@code i}. */
    public RenderNode nodeAt(int i) {
        return mNodes[i];
    }

    /** Object table index of {@code bitmap} in this recording, adding it if new. */
    public int object(Bitmap bitmap) {
        int i = bitmap.listIndex(this, mGeneration);
        if (i >= 0) {
            return i;
        }
        i = mObjectCount++;
        if (i == mObjects.length) {
            mObjects = java.util.Arrays.copyOf(mObjects, i * 2);
        }
        mObjects[i] = bitmap;
        bitmap.setListIndex(this, mGeneration, i);
        if (mBitmapCanvas) {
            bitmap.addReader(mCanvas);
        }
        return i;
    }

    /** Node table index of {@code node} in this recording, adding it if new. */
    public int node(RenderNode node) {
        int i = node.listIndex(this, mGeneration);
        if (i >= 0) {
            return i;
        }
        i = mNodeCount++;
        if (i == mNodes.length) {
            mNodes = java.util.Arrays.copyOf(mNodes, Math.max(4, i * 2));
        }
        mNodes[i] = node;
        node.setListIndex(this, mGeneration, i);
        return i;
    }

    public static void freePicture(long picture) {
        nFreePicture(picture);
    }

    // ---- writers, used by android.graphics while recording ----

    /** Overwrites the int at byte {@code position} of the recording. */
    public void patchInt(int position, int value) {
        mBuf.putInt(position, value);
    }

    /** Ensures room for {@code bytes} more bytes and writes an op header. */
    public void op(int op, int arg, int bytes) {
        ensure(bytes + 4);
        mBuf.putInt(op | arg << 8);
    }

    /** Ensures room for {@code bytes} more bytes. */
    public void ensure(int bytes) {
        ByteBuffer b = mBuf;
        if (b.remaining() < bytes) {
            int cap = Math.max(b.capacity() * 2, b.position() + bytes);
            ByteBuffer n = ByteBuffer.allocateDirect(cap).order(ByteOrder.LITTLE_ENDIAN);
            b.flip();
            n.put(b);
            mBuf = n;
        }
    }

    public void i(int v) {
        mBuf.putInt(v);
    }

    public void f(float v) {
        mBuf.putFloat(v);
    }

    /** Writes {@code n} floats of {@code a} from {@code off}. Room must be ensured. */
    public void floats(float[] a, int off, int n) {
        // A loop, not asFloatBuffer(): that allocates a view per call (every Canvas.concat).
        ByteBuffer b = mBuf;
        for (int i = off, end = off + n; i < end; i++) {
            b.putFloat(a[i]);
        }
    }

    /** Writes {@code n} ints of {@code a}. Room must be ensured. */
    public void ints(int[] a, int n) {
        ByteBuffer b = mBuf;
        for (int i = 0; i < n; i++) {
            b.putInt(a[i]);
        }
    }

    /** Writes {@code n} ints of {@code a} from {@code off}. Room must be ensured. */
    public void ints(int[] a, int off, int n) {
        ByteBuffer b = mBuf;
        for (int i = off, end = off + n; i < end; i++) {
            b.putInt(a[i]);
        }
    }

    /** Writes {@code n} shorts of {@code a} from {@code off}, padded to 4. Room must be ensured. */
    public void shorts(short[] a, int off, int n) {
        ByteBuffer b = mBuf;
        for (int i = off, end = off + n; i < end; i++) {
            b.putShort(a[i]);
        }
        b.position(b.position() + ((2 * n) & 2));
    }

    /** Writes {@code n} bytes of {@code a}, padded to 4. Room must be ensured. */
    public void bytes(byte[] a, int n) {
        mBuf.put(a, 0, n);
        mBuf.position(mBuf.position() + (-n & 3));
    }

    /** Writes UTF-16 code units {@code [start, start + n)} of {@code s}, padded to 4. */
    public void chars(CharSequence s, int start, int n) {
        ByteBuffer b = mBuf;
        int p = b.position();
        for (int k = 0; k < n; k++) {
            b.putChar(p + 2 * k, s.charAt(start + k));
        }
        b.position(p + ((2 * n + 3) & ~3));
    }

    /** Writes UTF-16 code units {@code [start, start + n)} of {@code a}, padded to 4. */
    public void chars(char[] a, int start, int n) {
        ByteBuffer b = mBuf;
        int p = b.position();
        b.asCharBuffer().put(a, start, n);
        b.position(p + ((2 * n + 3) & ~3));
    }

    /** Slot of {@code key} at {@code version}, or {@code -1 - slot} for a slot to (re)define. */
    public int paintSlot(Object key, int version) {
        Object[] keys = mSlotKey;
        for (int s = 0; s < PAINT_SLOTS; s++) {
            if (keys[s] == key) {
                if (mSlotVersion[s] == version) {
                    return s;
                }
                mSlotVersion[s] = version;
                return -1 - s;
            }
            if (keys[s] == null) {
                keys[s] = key;
                mSlotVersion[s] = version;
                return -1 - s;
            }
        }
        // ponytail: full table evicts the oldest-defined slot round-robin; LRU if views thrash it.
        int s = mEvict;
        mEvict = (s + 1) % PAINT_SLOTS;
        keys[s] = key;
        mSlotVersion[s] = version;
        return -1 - s;
    }

    // Frame arguments: see Frame.

    private static native long nRecordPicture(Object[] buffers, int[] lists, int listCount,
            int[] refs, long[] handles, int handleCount, ByteBuffer props, int propsSize,
            int[] sync, int width, int height);

    private static native void nFreePicture(long picture);

    private static native void nReplayInto(Object[] buffers, int[] lists, int listCount,
            int[] refs, long[] handles, int handleCount, ByteBuffer props, int propsSize,
            int[] sync, long bitmap);
}
