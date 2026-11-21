package droiduin.graphics;

import android.graphics.Canvas;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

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
 * <p>Not thread-safe: record on one thread, then hand the buffer (or the Picture) over.
 */
public final class DisplayList {
    /** Number of paint slots replay keeps. */
    public static final int PAINT_SLOTS = 16;

    private ByteBuffer mBuf;
    private final Canvas mCanvas;
    private boolean mRecording;
    private int mWidth;
    private int mHeight;

    private final Object[] mSlotKey = new Object[PAINT_SLOTS];
    private final int[] mSlotVersion = new int[PAINT_SLOTS];
    private int mEvict;

    public DisplayList() {
        mBuf = ByteBuffer.allocateDirect(16 * 1024).order(ByteOrder.LITTLE_ENDIAN);
        mCanvas = new Canvas(this);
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
        mBuf.clear();
        java.util.Arrays.fill(mSlotKey, null);
        mEvict = 0;
        mCanvas.beginList(width, height);
        return mCanvas;
    }

    /** Ends recording; the canvas must not be used until the next {@link #beginRecording}. */
    public void endRecording() {
        if (!mRecording) {
            throw new IllegalStateException("not recording");
        }
        mRecording = false;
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
        return nRecordPicture(mBuf, mBuf.position(), mWidth, mHeight);
    }

    public static void freePicture(long picture) {
        nFreePicture(picture);
    }

    // ---- writers, used by android.graphics while recording ----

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
        mBuf.asFloatBuffer().put(a, off, n);
        mBuf.position(mBuf.position() + n * 4);
    }

    /** Writes {@code n} ints of {@code a}. Room must be ensured. */
    public void ints(int[] a, int n) {
        mBuf.asIntBuffer().put(a, 0, n);
        mBuf.position(mBuf.position() + n * 4);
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

    private static native long nRecordPicture(ByteBuffer ops, int size, int width, int height);

    private static native void nFreePicture(long picture);
}
