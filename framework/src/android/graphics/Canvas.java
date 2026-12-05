package android.graphics;

import droiduin.Internal;
import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;
import java.util.Arrays;

/**
 * A recording canvas: every op appends to its {@link DisplayList} with no native call. The
 * matrix, save stack and a conservative device clip rectangle are mirrored in Java so
 * {@link #getClipBounds}, {@link #quickReject} and {@link #getSaveCount} answer without a
 * round trip. Clips that are not rectangle intersections (difference, paths) leave the mirrored
 * bounds as a superset of the real clip.
 *
 * <p>A canvas made with {@link #Canvas()} or {@link #Canvas(Bitmap)} draws into its bitmap (or
 * nowhere): it records into a list of its own and replays the pending ops over the pixels in one
 * native call only when something observes them (a pixel read, a copy, the bitmap drawn
 * elsewhere, see {@link Bitmap#syncPending}), when the canvas is re-targeted, or when the list
 * grows past {@link #FLUSH_BYTES}. The live save/clip/matrix state is kept as a log of ops
 * ({@link #mLog}) and re-recorded at the head of the next batch, so clips (paths, differences)
 * stay exact across batches. A layer open across a flush continues as a plain save.
 *
 * <p>Ops lock {@link #mLock}: the target bitmap for a bitmap canvas, so one thread may draw
 * while another reads the pixels; the canvas itself otherwise (never contended).
 */
public class Canvas {
    public static final int ALL_SAVE_FLAG = 31;

    /** A bitmap canvas flushes once its pending list is this large, observed or not. */
    private static final int FLUSH_BYTES = 256 * 1024;

    private static final float[] NO_FLOATS = {};
    private static final int[] NO_INTS = {};

    private final DisplayList mList;
    private int mWidth;
    private int mHeight;
    private int mDensity;

    /** Current matrix, Android order. */
    private final float[] mMatrix = new float[9];
    /** Device clip bounds, integer-valued as Skia's device clip. */
    private float mClipL, mClipT, mClipR, mClipB;
    /**
     * Saved states: matrix (9) and clip (4) per level. Made on the first save: every render
     * node keeps a canvas, and most never save deeper than a few levels, if at all.
     */
    private float[] mStack = NO_FLOATS;
    private int mSaveCount;
    private boolean mZEnabled;
    /** In a reorder section: where its REORDER_BEGIN offset goes, and its nodes' entries. */
    private int mZPatch;
    private int mZCount;
    private int[] mZNodes = NO_INTS;
    private float[] mZMatrices = NO_FLOATS;
    /** The draw filter applied to paints (null when none or a no-op), and the one set. */
    private DrawFilter mDrawFilter;
    private DrawFilter mFilterSet;
    /** A paint with the draw filter applied; made on first use. */
    private Paint mFilterPaint;
    private final float[] mTmp = new float[9];

    /** Draws go to {@link #mBitmap} (or nowhere), not into a frame's list. */
    private final boolean mDirect;
    private Bitmap mBitmap;
    private Object mLock = this;
    /** The list holds draws not yet replayed into {@link #mBitmap}. */
    private boolean mPending;
    /**
     * Bitmap canvases: ops that rebuild the live state from identity and no clip ({@code
     * SET_MATRIX} + {@code SAVE} per save level, {@code SET_MATRIX} + the clip op per clip), in
     * {@link DisplayList} format; {@link #mLogAt} is its length at each save level.
     */
    private java.nio.ByteBuffer mLog;
    private int[] mLogAt;

    /** A canvas recording into {@code list}; created once per list by {@link DisplayList}. */
    @Internal
    public Canvas(DisplayList list) {
        mList = list;
        mDirect = false;
    }

    /** A canvas with no bitmap: draws go nowhere until {@link #setBitmap}. */
    public Canvas() {
        mList = new DisplayList(this);
        mDirect = true;
        mLog = java.nio.ByteBuffer.allocate(256).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        mLogAt = new int[8];
        beginList(0, 0);
    }

    public Canvas(Bitmap bitmap) {
        this();
        setBitmap(bitmap);
    }

    /** Draws into {@code bitmap} (null: nowhere) from an identity matrix and no clip. */
    public void setBitmap(Bitmap bitmap) {
        if (!mDirect) {
            throw new UnsupportedOperationException("Can't set a bitmap device on a display list");
        }
        if (bitmap != null) {
            if (!bitmap.isMutable()) {
                throw new IllegalStateException("Immutable bitmap passed to Canvas constructor");
            }
            bitmap.checkDrawable();
            mDensity = bitmap.getDensity();
        }
        synchronized (mLock) {
            flush();
        }
        mBitmap = bitmap;
        mLock = bitmap == null ? this : bitmap;
        synchronized (mLock) {
            mList.reset();
            beginList(bitmap == null ? 0 : bitmap.getWidth(),
                    bitmap == null ? 0 : bitmap.getHeight());
        }
    }

    /** After a draw: a bitmap canvas now has pending ops for its bitmap. Lock held. */
    private void drawn() {
        if (mDirect) {
            if (!mPending && mBitmap != null) {
                mPending = true;
                mBitmap.addWriter(this);
            }
            if (mList.size() > FLUSH_BYTES) {
                flush();
            }
        }
    }

    /**
     * Replays the pending ops into the bitmap, then restarts the list with the live state.
     * {@link #mLock} held.
     */
    void flush() {
        DisplayList dl = mList;
        Bitmap target = mBitmap;
        if (mPending) {
            mPending = false;
            target.dropWriter(this);
            if (!target.isRecycled()) {
                dl.replayInto(target);
                target.touched();
            }
        }
        dl.reset();
        int n = mLog.position();
        if (n > 0) {
            dl.ensure(n);
            dl.buffer().put(mLog.array(), 0, n);
        }
        if (!isIdentity(mMatrix)) {
            dl.op(Op.SET_MATRIX, 0, 36);
            dl.floats(mMatrix, 0, 9);
        }
    }

    /** Replays the pending ops now: a bitmap they read is about to change or be freed. */
    void flushPending() {
        synchronized (mLock) {
            flush();
        }
    }

    /** Drops the pending ops (the bitmap is being recycled). {@link #mLock} held. */
    void discard() {
        mPending = false;
        mList.reset();
        beginList(mWidth, mHeight);
    }

    /** Bitmap canvases: appends {@code SET_MATRIX} (the current matrix) to the state log. */
    private void logMatrix(int extra) {
        java.nio.ByteBuffer log = mLog;
        if (log.remaining() < 40 + extra) {
            mLog = log = java.nio.ByteBuffer.allocate(Math.max(log.capacity() * 2,
                    log.position() + 40 + extra)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .put(log.array(), 0, log.position());
        }
        log.putInt(Op.SET_MATRIX);
        for (float v : mMatrix) {
            log.putFloat(v);
        }
    }

    /** Bitmap canvases: logs the clip op recorded at list bytes {@code [from, size())}. */
    private void logClip(int from) {
        if (mDirect) {
            int n = mList.size() - from;
            logMatrix(n);
            mList.buffer().get(from, mLog.array(), mLog.position(), n);
            mLog.position(mLog.position() + n);
        }
    }

    private static boolean isIdentity(float[] m) {
        return m[0] == 1 && m[1] == 0 && m[2] == 0 && m[3] == 0 && m[4] == 1 && m[5] == 0
                && m[6] == 0 && m[7] == 0 && m[8] == 1;
    }

    /** Resets the state for a new recording of {@code width x height}. */
    @Internal
    public void beginList(int width, int height) {
        mWidth = width;
        mHeight = height;
        mSaveCount = 1;
        if (mDirect) {
            mLog.clear();
        }
        resetMatrix(mMatrix);
        mClipL = 0;
        mClipT = 0;
        mClipR = width;
        mClipB = height;
        mZEnabled = false;
    }

    public int getWidth() {
        return mWidth;
    }

    public int getHeight() {
        return mHeight;
    }

    public boolean isOpaque() {
        return false;
    }

    public boolean isHardwareAccelerated() {
        return false;
    }

    public int getDensity() {
        return mDensity;
    }

    public void setDensity(int density) {
        mDensity = density;
    }

    // ---- save stack ----

    public int save() {
        synchronized (mLock) {
            push();
            mList.op(Op.SAVE, 0, 0);
            return mSaveCount - 1;
        }
    }

    /** Null bounds are the local clip bounds, as AOSP. */
    public int saveLayer(RectF bounds, Paint paint) {
        if (bounds == null) {
            bounds = new RectF(getClipBounds());
        }
        return layer(bounds.left, bounds.top, bounds.right, bounds.bottom, paint);
    }

    @Deprecated
    public int saveLayer(RectF bounds, Paint paint, int saveFlags) {
        return saveLayer(bounds, paint);
    }

    public int saveLayer(float left, float top, float right, float bottom, Paint paint) {
        return layer(left, top, right, bottom, paint);
    }

    @Deprecated
    public int saveLayer(float left, float top, float right, float bottom, Paint paint,
            int saveFlags) {
        return layer(left, top, right, bottom, paint);
    }

    /** Null bounds are the local clip bounds, as AOSP. */
    public int saveLayerAlpha(RectF bounds, int alpha) {
        if (bounds == null) {
            bounds = new RectF(getClipBounds());
        }
        return layerAlpha(bounds.left, bounds.top, bounds.right, bounds.bottom, alpha);
    }

    @Deprecated
    public int saveLayerAlpha(RectF bounds, int alpha, int saveFlags) {
        return saveLayerAlpha(bounds, alpha);
    }

    public int saveLayerAlpha(float left, float top, float right, float bottom, int alpha) {
        return layerAlpha(left, top, right, bottom, alpha);
    }

    @Deprecated
    public int saveLayerAlpha(float left, float top, float right, float bottom, int alpha,
            int saveFlags) {
        return layerAlpha(left, top, right, bottom, alpha);
    }

    private int layer(float l, float t, float r, float b, Paint paint) {
        synchronized (mLock) {
            int slot = paint == null ? 0 : slot(paint) + 1;
            push();
            clipDevice(l, t, r, b, true);
            DisplayList dl = mList;
            dl.op(Op.SAVE_LAYER, slot, 20);
            dl.f(l);
            dl.f(t);
            dl.f(r);
            dl.f(b);
            dl.i(1);
            return mSaveCount - 1;
        }
    }

    private int layerAlpha(float l, float t, float r, float b, int alpha) {
        synchronized (mLock) {
            push();
            clipDevice(l, t, r, b, true);
            DisplayList dl = mList;
            dl.op(Op.SAVE_LAYER_ALPHA, 0, 24);
            dl.f(l);
            dl.f(t);
            dl.f(r);
            dl.f(b);
            dl.i(1);
            dl.i(Math.min(Math.max(alpha, 0), 255));
            return mSaveCount - 1;
        }
    }

    public void restore() {
        synchronized (mLock) {
            if (mSaveCount <= 1) {
                throw new IllegalStateException("Underflow in restore - more restores than saves");
            }
            pop(mSaveCount - 1);
            mList.op(Op.RESTORE, 0, 0);
        }
    }

    public void restoreToCount(int saveCount) {
        synchronized (mLock) {
            if (saveCount < 1) {
                throw new IllegalArgumentException(
                        "Underflow in restoreToCount - more restores than saves");
            }
            if (saveCount >= mSaveCount) {
                return;
            }
            pop(saveCount);
            mList.op(Op.RESTORE_TO_COUNT, 0, 4);
            mList.i(saveCount);
        }
    }

    public int getSaveCount() {
        return mSaveCount;
    }

    private void push() {
        int at = (mSaveCount - 1) * 13;
        if (at + 13 > mStack.length) {
            mStack = Arrays.copyOf(mStack, Math.max(13 * 4, mStack.length * 2));
        }
        System.arraycopy(mMatrix, 0, mStack, at, 9);
        mStack[at + 9] = mClipL;
        mStack[at + 10] = mClipT;
        mStack[at + 11] = mClipR;
        mStack[at + 12] = mClipB;
        if (mDirect) {
            if (mSaveCount > mLogAt.length) {
                mLogAt = Arrays.copyOf(mLogAt, mLogAt.length * 2);
            }
            mLogAt[mSaveCount - 1] = mLog.position();
            logMatrix(4);
            mLog.putInt(Op.SAVE);
        }
        mSaveCount++;
    }

    /** Restores the state saved when the save count was {@code saveCount}. */
    private void pop(int saveCount) {
        int at = (saveCount - 1) * 13;
        System.arraycopy(mStack, at, mMatrix, 0, 9);
        mClipL = mStack[at + 9];
        mClipT = mStack[at + 10];
        mClipR = mStack[at + 11];
        mClipB = mStack[at + 12];
        mSaveCount = saveCount;
        if (mDirect) {
            mLog.position(mLogAt[saveCount - 1]);
        }
    }

    // ---- matrix ----

    public void translate(float dx, float dy) {
        synchronized (mLock) {
            if (dx == 0 && dy == 0) {
                return;
            }
            float[] m = mMatrix;
            m[2] += m[0] * dx + m[1] * dy;
            m[5] += m[3] * dx + m[4] * dy;
            m[8] += m[6] * dx + m[7] * dy;
            DisplayList dl = mList;
            dl.op(Op.TRANSLATE, 0, 8);
            dl.f(dx);
            dl.f(dy);
        }
    }

    public void scale(float sx, float sy) {
        synchronized (mLock) {
            if (sx == 1 && sy == 1) {
                return;
            }
            float[] m = mMatrix;
            m[0] *= sx;
            m[3] *= sx;
            m[6] *= sx;
            m[1] *= sy;
            m[4] *= sy;
            m[7] *= sy;
            DisplayList dl = mList;
            dl.op(Op.SCALE, 0, 8);
            dl.f(sx);
            dl.f(sy);
        }
    }

    public final void scale(float sx, float sy, float px, float py) {
        if (sx == 1 && sy == 1) {
            return;
        }
        translate(px, py);
        scale(sx, sy);
        translate(-px, -py);
    }

    public void rotate(float degrees) {
        synchronized (mLock) {
            if (degrees == 0) {
                return;
            }
            double r = Math.toRadians(degrees);
            float c = (float) Math.cos(r), s = (float) Math.sin(r);
            preConcat(c, -s, 0, s, c, 0);
            DisplayList dl = mList;
            dl.op(Op.ROTATE, 0, 4);
            dl.f(degrees);
        }
    }

    public final void rotate(float degrees, float px, float py) {
        if (degrees == 0) {
            return;
        }
        translate(px, py);
        rotate(degrees);
        translate(-px, -py);
    }

    public void skew(float sx, float sy) {
        synchronized (mLock) {
            if (sx == 0 && sy == 0) {
                return;
            }
            preConcat(1, sx, 0, sy, 1, 0);
            DisplayList dl = mList;
            dl.op(Op.SKEW, 0, 8);
            dl.f(sx);
            dl.f(sy);
        }
    }

    public void concat(Matrix matrix) {
        synchronized (mLock) {
            if (matrix == null || matrix.isIdentity()) {
                return;
            }
            Matrix.multiply(mMatrix, matrix.mValues, mMatrix);
            DisplayList dl = mList;
            dl.op(Op.CONCAT, 0, 36);
            dl.floats(matrix.mValues, 0, 9);
        }
    }

    /** Replaces the matrix (relative to the list's origin, as in a RenderNode). */
    public void setMatrix(Matrix matrix) {
        synchronized (mLock) {
            float[] v = matrix == null ? Matrix.IDENTITY_MATRIX.mValues : matrix.mValues;
            System.arraycopy(v, 0, mMatrix, 0, 9);
            DisplayList dl = mList;
            dl.op(Op.SET_MATRIX, 0, 36);
            dl.floats(v, 0, 9);
        }
    }

    public void getMatrix(Matrix ctm) {
        System.arraycopy(mMatrix, 0, ctm.mValues, 0, 9);
    }

    @Deprecated
    public final Matrix getMatrix() {
        Matrix m = new Matrix();
        getMatrix(m);
        return m;
    }

    private void preConcat(float a, float b, float c, float d, float e, float f) {
        float[] t = mTmp;
        t[0] = a; t[1] = b; t[2] = c; t[3] = d; t[4] = e; t[5] = f; t[6] = 0; t[7] = 0; t[8] = 1;
        Matrix.multiply(mMatrix, t, mMatrix);
    }

    private static void resetMatrix(float[] m) {
        Arrays.fill(m, 0);
        m[0] = m[4] = m[8] = 1;
    }

    // ---- clips ----

    public boolean clipRect(RectF rect) {
        return clipRect(rect.left, rect.top, rect.right, rect.bottom);
    }

    public boolean clipRect(Rect rect) {
        return clipRect(rect.left, rect.top, rect.right, rect.bottom);
    }

    public boolean clipRect(int left, int top, int right, int bottom) {
        return clipRect((float) left, top, right, bottom);
    }

    public boolean clipRect(float left, float top, float right, float bottom) {
        return clip(left, top, right, bottom, true);
    }

    @Deprecated
    public boolean clipRect(RectF rect, Region.Op op) {
        return clip(rect.left, rect.top, rect.right, rect.bottom, intersect(op));
    }

    @Deprecated
    public boolean clipRect(Rect rect, Region.Op op) {
        return clip(rect.left, rect.top, rect.right, rect.bottom, intersect(op));
    }

    @Deprecated
    public boolean clipRect(float left, float top, float right, float bottom, Region.Op op) {
        return clip(left, top, right, bottom, intersect(op));
    }

    public boolean clipOutRect(RectF rect) {
        return clip(rect.left, rect.top, rect.right, rect.bottom, false);
    }

    public boolean clipOutRect(Rect rect) {
        return clip(rect.left, rect.top, rect.right, rect.bottom, false);
    }

    public boolean clipOutRect(float left, float top, float right, float bottom) {
        return clip(left, top, right, bottom, false);
    }

    public boolean clipOutRect(int left, int top, int right, int bottom) {
        return clip(left, top, right, bottom, false);
    }

    public boolean clipPath(Path path) {
        return clipPath(path, true);
    }

    @Deprecated
    public boolean clipPath(Path path, Region.Op op) {
        return clipPath(path, intersect(op));
    }

    public boolean clipOutPath(Path path) {
        return clipPath(path, false);
    }

    private boolean clipPath(Path path, boolean intersect) {
        synchronized (mLock) {
            if (intersect && !path.isInverseFillType()) {
                float[] b = path.bounds(mTmp);
                clipDevice(b[0], b[1], b[2], b[3], false);
            }
            DisplayList dl = mList;
            int from = dl.size();
            dl.op(Op.CLIP_PATH, 0, 4);
            dl.i(intersect ? 1 : 0);
            path.write(dl);
            logClip(from);
            return !clipEmpty();
        }
    }

    private boolean clip(float l, float t, float r, float b, boolean intersect) {
        synchronized (mLock) {
            if (intersect) {
                clipDevice(l, t, r, b, true);
            }
            DisplayList dl = mList;
            int from = dl.size();
            dl.op(Op.CLIP_RECT, 0, 20);
            dl.f(l);
            dl.f(t);
            dl.f(r);
            dl.f(b);
            dl.i(intersect ? 1 : 0);
            logClip(from);
            return !clipEmpty();
        }
    }

    private static boolean intersect(Region.Op op) {
        if (op == Region.Op.INTERSECT) {
            return true;
        }
        if (op == Region.Op.DIFFERENCE) {
            return false;
        }
        throw new IllegalArgumentException("Invalid Region.Op - only INTERSECT and DIFFERENCE are"
                + " allowed");
    }

    /**
     * Intersects the mirrored device clip with the local rect's device bounds: rounded for a
     * non-antialiased rect clip (as Skia), rounded out otherwise.
     */
    private void clipDevice(float l, float t, float r, float b, boolean round) {
        float[] p = mapCorners(mMatrix, l, t, r, b);
        float dl = p[0], dt = p[1], dr = p[2], db = p[3];
        if (round) {
            dl = Math.round(dl);
            dt = Math.round(dt);
            dr = Math.round(dr);
            db = Math.round(db);
        } else {
            dl = (float) Math.floor(dl);
            dt = (float) Math.floor(dt);
            dr = (float) Math.ceil(dr);
            db = (float) Math.ceil(db);
        }
        mClipL = Math.max(mClipL, dl);
        mClipT = Math.max(mClipT, dt);
        mClipR = Math.min(mClipR, dr);
        mClipB = Math.min(mClipB, db);
    }

    private boolean clipEmpty() {
        return !(mClipL < mClipR && mClipT < mClipB);
    }

    /** Device bounds of a local rect as {@code mTmp[0..4]} = l, t, r, b. */
    private float[] mapCorners(float[] m, float l, float t, float r, float b) {
        float[] o = mTmp;
        float minX = Float.POSITIVE_INFINITY, minY = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX;
        for (int k = 0; k < 4; k++) {
            float x = (k & 1) == 0 ? l : r, y = k < 2 ? t : b;
            float w = m[6] * x + m[7] * y + m[8];
            float iw = w == 0 ? 0 : 1 / w;
            float dx = (m[0] * x + m[1] * y + m[2]) * iw, dy = (m[3] * x + m[4] * y + m[5]) * iw;
            minX = Math.min(minX, dx);
            minY = Math.min(minY, dy);
            maxX = Math.max(maxX, dx);
            maxY = Math.max(maxY, dy);
        }
        o[0] = minX;
        o[1] = minY;
        o[2] = maxX;
        o[3] = maxY;
        return o;
    }

    /** The clip's bounds in local coordinates, rounded; false if the clip is empty. */
    public boolean getClipBounds(Rect bounds) {
        boolean empty = clipEmpty();
        Matrix inv = new Matrix();
        System.arraycopy(mMatrix, 0, inv.mValues, 0, 9);
        if (empty || !inv.invert(inv)) {
            if (bounds != null) {
                bounds.left = bounds.top = bounds.right = bounds.bottom = 0;
            }
            return false;
        }
        if (bounds != null) {
            float[] p = mapCorners(inv.mValues, mClipL, mClipT, mClipR, mClipB);
            bounds.left = Math.round(p[0]);
            bounds.top = Math.round(p[1]);
            bounds.right = Math.round(p[2]);
            bounds.bottom = Math.round(p[3]);
        }
        return true;
    }

    public final Rect getClipBounds() {
        Rect r = new Rect();
        getClipBounds(r);
        return r;
    }

    public boolean quickReject(RectF rect) {
        return quickReject(rect.left, rect.top, rect.right, rect.bottom);
    }

    public boolean quickReject(Path path) {
        float[] b = path.bounds(mTmp);
        return quickReject(b[0], b[1], b[2], b[3]);
    }

    public boolean quickReject(float left, float top, float right, float bottom) {
        if (clipEmpty() || !(left < right && top < bottom)) {
            return true;
        }
        float[] p = mapCorners(mMatrix, left, top, right, bottom);
        return p[2] <= mClipL || p[0] >= mClipR || p[3] <= mClipT || p[1] >= mClipB;
    }

    // ---- fills ----

    public void drawColor(int color) {
        color(color, BlendMode.SRC_OVER);
    }

    public void drawColor(int color, PorterDuff.Mode mode) {
        color(color, mode.blend);
    }

    public void drawColor(int color, BlendMode mode) {
        color(color, mode);
    }

    public void drawARGB(int a, int r, int g, int b) {
        drawColor((a & 0xFF) << 24 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | (b & 0xFF));
    }

    public void drawRGB(int r, int g, int b) {
        drawARGB(0xFF, r, g, b);
    }

    private void color(int color, BlendMode mode) {
        synchronized (mLock) {
            DisplayList dl = mList;
            dl.op(Op.DRAW_COLOR, 0, 8);
            dl.i(color);
            dl.i(mode.ordinal());
            drawn();
        }
    }

    /**
     * AOSP's hidden {@code Canvas.punchHole}: erases the round rect from this canvas (by
     * {@code alpha}) and, in a window's frame, from what the compositing layers around the
     * drawing view are drawn onto, so a surface below the window shows through.
     */
    @droiduin.Internal
    public void punchHole(float left, float top, float right, float bottom, float radiusX,
            float radiusY, float alpha) {
        synchronized (mLock) {
            DisplayList dl = mList;
            dl.op(Op.PUNCH_HOLE, 0, 28);
            dl.f(left);
            dl.f(top);
            dl.f(right);
            dl.f(bottom);
            dl.f(radiusX);
            dl.f(radiusY);
            dl.f(alpha);
            dl.markHoles();
            drawn();
        }
    }

    public void drawPaint(Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            mList.op(Op.DRAW_PAINT, s, 0);
            drawn();
        }
    }

    // ---- shapes ----

    public void drawRect(RectF rect, Paint paint) {
        rect(Op.DRAW_RECT, rect.left, rect.top, rect.right, rect.bottom, paint);
    }

    public void drawRect(Rect r, Paint paint) {
        rect(Op.DRAW_RECT, r.left, r.top, r.right, r.bottom, paint);
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        rect(Op.DRAW_RECT, left, top, right, bottom, paint);
    }

    public void drawOval(RectF oval, Paint paint) {
        rect(Op.DRAW_OVAL, oval.left, oval.top, oval.right, oval.bottom, paint);
    }

    public void drawOval(float left, float top, float right, float bottom, Paint paint) {
        rect(Op.DRAW_OVAL, left, top, right, bottom, paint);
    }

    private void rect(int op, float l, float t, float r, float b, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(op, s, 16);
            dl.f(l);
            dl.f(t);
            dl.f(r);
            dl.f(b);
            drawn();
        }
    }

    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint);
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx,
            float ry, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_RRECT, s, 24);
            dl.f(left);
            dl.f(top);
            dl.f(right);
            dl.f(bottom);
            dl.f(rx);
            dl.f(ry);
            drawn();
        }
    }

    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_CIRCLE, s, 12);
            dl.f(cx);
            dl.f(cy);
            dl.f(radius);
            drawn();
        }
    }

    public void drawArc(RectF oval, float startAngle, float sweepAngle, boolean useCenter,
            Paint paint) {
        drawArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, useCenter,
                paint);
    }

    public void drawArc(float left, float top, float right, float bottom, float startAngle,
            float sweepAngle, boolean useCenter, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_ARC, s, 28);
            dl.f(left);
            dl.f(top);
            dl.f(right);
            dl.f(bottom);
            dl.f(startAngle);
            dl.f(sweepAngle);
            dl.i(useCenter ? 1 : 0);
            drawn();
        }
    }

    public void drawLine(float startX, float startY, float stopX, float stopY, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_LINE, s, 16);
            dl.f(startX);
            dl.f(startY);
            dl.f(stopX);
            dl.f(stopY);
            drawn();
        }
    }

    /** {@code count} floats from {@code offset}, each 4 a line. */
    public void drawLines(float[] pts, int offset, int count, Paint paint) {
        points(1, pts, offset, count & ~3, paint);
    }

    public void drawLines(float[] pts, Paint paint) {
        drawLines(pts, 0, pts.length, paint);
    }

    public void drawPoint(float x, float y, Paint paint) {
        points(0, new float[] {x, y}, 0, 2, paint);
    }

    public void drawPoints(float[] pts, int offset, int count, Paint paint) {
        points(0, pts, offset, count & ~1, paint);
    }

    public void drawPoints(float[] pts, Paint paint) {
        drawPoints(pts, 0, pts.length, paint);
    }

    private void points(int mode, float[] pts, int offset, int n, Paint paint) {
        synchronized (mLock) {
            if ((offset | n | (pts.length - offset - n)) < 0) {
                throw new ArrayIndexOutOfBoundsException();
            }
            if (n == 0) {
                return;
            }
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_POINTS, s, 8 + 4 * n);
            dl.i(mode);
            dl.i(n);
            dl.floats(pts, offset, n);
            drawn();
        }
    }

    public void drawPath(Path path, Paint paint) {
        synchronized (mLock) {
            int s = slot(paint);
            mList.op(Op.DRAW_PATH, s, 0);
            path.write(mList);
            drawn();
        }
    }

    // ---- text ----

    public void drawText(char[] text, int index, int count, float x, float y, Paint paint) {
        synchronized (mLock) {
            if ((index | count | (text.length - index - count)) < 0) {
                throw new IndexOutOfBoundsException();
            }
            DisplayList dl = textOp(count, x, y, Paint.BIDI_DEFAULT_LTR, paint);
            dl.chars(text, index, count);
            drawn();
        }
    }

    public void drawText(String text, float x, float y, Paint paint) {
        drawText((CharSequence) text, 0, text.length(), x, y, paint);
    }

    public void drawText(String text, int start, int end, float x, float y, Paint paint) {
        drawText((CharSequence) text, start, end, x, y, paint);
    }

    public void drawText(CharSequence text, int start, int end, float x, float y, Paint paint) {
        synchronized (mLock) {
            if ((start | end | (end - start) | (text.length() - end)) < 0) {
                throw new IndexOutOfBoundsException();
            }
            DisplayList dl = textOp(end - start, x, y, Paint.BIDI_DEFAULT_LTR, paint);
            dl.chars(text, start, end - start);
            drawn();
        }
    }

    /** Draws one directional run; the context range is not used for shaping. */
    public void drawTextRun(char[] text, int index, int count, int contextIndex,
            int contextCount, float x, float y, boolean isRtl, Paint paint) {
        synchronized (mLock) {
            if ((index | count | (text.length - index - count)) < 0) {
                throw new IndexOutOfBoundsException();
            }
            DisplayList dl = textOp(count, x, y,
                    isRtl ? Paint.BIDI_FORCE_RTL : Paint.BIDI_FORCE_LTR, paint);
            dl.chars(text, index, count);
            drawn();
        }
    }

    /** Draws one directional run; the context range is not used for shaping. */
    public void drawTextRun(CharSequence text, int start, int end, int contextStart,
            int contextEnd, float x, float y, boolean isRtl, Paint paint) {
        synchronized (mLock) {
            if ((start | end | (end - start) | (text.length() - end)) < 0) {
                throw new IndexOutOfBoundsException();
            }
            DisplayList dl = textOp(end - start, x, y,
                    isRtl ? Paint.BIDI_FORCE_RTL : Paint.BIDI_FORCE_LTR, paint);
            dl.chars(text, start, end - start);
            drawn();
        }
    }

    private DisplayList textOp(int n, float x, float y, int bidi, Paint paint) {
        int s = slot(paint);
        DisplayList dl = mList;
        dl.op(Op.DRAW_TEXT, s, 16 + ((2 * n + 3) & ~3));
        dl.f(x);
        dl.f(y);
        dl.i(bidi);
        dl.i(n);
        return dl;
    }

    // ---- bitmaps ----

    /**
     * Draws at the bitmap's size, scaled from its density to the canvas density when both are
     * set (AOSP).
     */
    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        float dw = w;
        float dh = h;
        int bd = bitmap.getDensity();
        if (mDensity != 0 && bd != 0 && bd != mDensity) {
            dw = (float) w * mDensity / bd;
            dh = (float) h * mDensity / bd;
        }
        image(bitmap, 0, 0, w, h, left, top, left + dw, top + dh, paint);
    }

    public void drawBitmap(Bitmap bitmap, Rect src, RectF dst, Paint paint) {
        if (src == null) {
            image(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), dst.left, dst.top,
                    dst.right, dst.bottom, paint);
        } else {
            image(bitmap, src.left, src.top, src.right, src.bottom, dst.left, dst.top, dst.right,
                    dst.bottom, paint);
        }
    }

    public void drawBitmap(Bitmap bitmap, Rect src, Rect dst, Paint paint) {
        if (src == null) {
            image(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), dst.left, dst.top,
                    dst.right, dst.bottom, paint);
        } else {
            image(bitmap, src.left, src.top, src.right, src.bottom, dst.left, dst.top, dst.right,
                    dst.bottom, paint);
        }
    }

    public void drawBitmap(Bitmap bitmap, Matrix matrix, Paint paint) {
        int count = save();
        concat(matrix);
        image(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), 0, 0, bitmap.getWidth(),
                bitmap.getHeight(), paint);
        restoreToCount(count);
    }

    /**
     * AOSP {@code throwIfHwBitmapInSwMode}: a canvas drawing straight into a bitmap (software
     * rendering) can't draw a HARDWARE bitmap, whose pixels are on the GPU.
     */
    private void checkSoftware(Bitmap bitmap) {
        if (mDirect && bitmap.getConfig() == Bitmap.Config.HARDWARE) {
            throw new IllegalArgumentException("Software rendering doesn't support hardware "
                    + "bitmaps");
        }
    }

    private void image(Bitmap bitmap, float sl, float st, float sr, float sb, float dl, float dt,
            float dr, float db, Paint paint) {
        synchronized (mLock) {
            bitmap.checkDrawable();
            checkSoftware(bitmap);
            DisplayList list = mList;
            int s = imageSlot(paint);
            int obj = list.object(bitmap);
            list.op(Op.DRAW_IMAGE_RECT, s, 36);
            list.i(obj);
            list.f(sl);
            list.f(st);
            list.f(sr);
            list.f(sb);
            list.f(dl);
            list.f(dt);
            list.f(dr);
            list.f(db);
            drawn();
        }
    }

    public void drawPatch(NinePatch patch, Rect dst, Paint paint) {
        patch.draw(this, dst, paint);
    }

    public void drawPatch(NinePatch patch, RectF dst, Paint paint) {
        patch.draw(this, new Rect(Math.round(dst.left), Math.round(dst.top),
                Math.round(dst.right), Math.round(dst.bottom)), paint);
    }

    /**
     * Records a nine-patch draw: {@code divs[0, nx)} are the x stretch pairs and
     * {@code divs[nx, nx + ny)} the y pairs of {@code bitmap}, stretched into the destination.
     */
    @Internal
    public void drawLattice(Bitmap bitmap, int[] divs, int nx, int ny, float l, float t, float r,
            float b, Paint paint) {
        synchronized (mLock) {
            bitmap.checkDrawable();
            checkSoftware(bitmap);
            DisplayList dl = mList;
            int s = imageSlot(paint);
            int obj = dl.object(bitmap);
            dl.op(Op.DRAW_IMAGE_LATTICE, s, 28 + 4 * (nx + ny));
            dl.i(obj);
            dl.i(nx);
            dl.i(ny);
            dl.f(l);
            dl.f(t);
            dl.f(r);
            dl.f(b);
            dl.ints(divs, nx + ny);
            drawn();
        }
    }

    // ---- paints ----

    /**
     * The slot + 1 of an image draw's paint, or 0 for none; under a draw filter a missing
     * paint is a default one ({@code Paint()} in hwui, no flags) with the filter applied.
     */
    private int imageSlot(Paint paint) {
        if (paint == null) {
            if (mDrawFilter == null) {
                return 0;
            }
            if (mFilterPaint == null) {
                mFilterPaint = new Paint();
            }
            mFilterPaint.reset();
            mFilterPaint.setFlags(0);
            paint = mFilterPaint;
        }
        return slot(paint) + 1;
    }

    /**
     * The list's slot for {@code paint} (with the draw filter applied), writing a PAINT op first
     * when it is new or changed.
     */
    private int slot(Paint paint) {
        DrawFilter filter = mDrawFilter;
        if (filter != null) {
            int flags = paint.getFlags();
            int filtered = filter.filterFlags(flags);
            if (filtered != flags) {
                if (mFilterPaint == null) {
                    mFilterPaint = new Paint();
                }
                if (mFilterPaint != paint) {
                    mFilterPaint.set(paint);
                }
                mFilterPaint.setFlags(filtered);
                paint = mFilterPaint;
            }
        }
        DisplayList dl = mList;
        int s = dl.paintSlot(paint, paint.version());
        if (s < 0) {
            s = -1 - s;
            dl.op(Op.PAINT, s, 0);
            paint.write(dl);
        }
        return s;
    }

    /**
     * Clips to the shader's coverage (its alpha); the mirrored clip bounds are unchanged.
     * ponytail: a bitmap canvas does not re-apply a shader clip after flushing its pending
     * draws (a pixel read or 256 KB of ops), since the logged op would name a bitmap of the
     * flushed list; log the shader's objects too if an app clips by shader across reads.
     */
    public void clipShader(android.graphics.Shader p0) {
        clipShader(p0, true);
    }

    public void clipOutShader(android.graphics.Shader p0) {
        clipShader(p0, false);
    }

    private void clipShader(Shader shader, boolean intersect) {
        synchronized (mLock) {
            DisplayList dl = mList;
            dl.op(Op.CLIP_SHADER, 0, 4);
            dl.i(intersect ? 1 : 0);
            shader.write(dl);
        }
    }

    /**
     * Pre-concatenates a 4x4 matrix ({@link Op#CONCAT_44}, as hwui's {@code SkM44::RowMajor});
     * the mirrored 3x3 matrix takes its x, y and w rows and columns, as Skia's
     * {@code SkM44::asM33}. ponytail: a bitmap canvas's state log keeps only that 3x3, so a
     * 3D transform loses its z terms after the canvas flushes (a pixel read mid-drawing).
     */
    public void concat(android.graphics.Matrix44 m) {
        if (m == null) {
            return;
        }
        synchronized (mLock) {
            float[] a = m.mBackingArray;
            float[] t = mTmp;
            t[0] = a[0]; t[1] = a[1]; t[2] = a[3];
            t[3] = a[4]; t[4] = a[5]; t[5] = a[7];
            t[6] = a[12]; t[7] = a[13]; t[8] = a[15];
            Matrix.multiply(mMatrix, t, mMatrix);
            DisplayList dl = mList;
            dl.op(Op.CONCAT_44, 0, 64);
            dl.floats(a, 0, 16);
        }
    }
    /** Ends a reorder section ({@link #enableZ}): its REORDER_END op, patched into its begin. */
    public void disableZ() {
        if (!mZEnabled) {
            return;
        }
        mZEnabled = false;
        if (mDirect) {
            return;
        }
        DisplayList dl = mList;
        int at = dl.size();
        dl.op(Op.REORDER_END, 0, 4 + 40 * mZCount);
        dl.i(mZCount);
        for (int i = 0; i < mZCount; i++) {
            dl.i(mZNodes[i]);
            dl.floats(mZMatrices, 9 * i, 9);
        }
        dl.patchInt(mZPatch, at);
    }
    /**
     * The bitmap stretched over a {@code meshWidth x meshHeight} grid of vertices, as hwui:
     * two triangles per cell sampling the bitmap, modulated by the vertex colors if any.
     */
    public void drawBitmapMesh(android.graphics.Bitmap p0, int p1, int p2, float[] p3, int p4, int[] p5, int p6, android.graphics.Paint p7) {
        if ((p1 | p2 | p4 | p6) < 0) {
            throw new ArrayIndexOutOfBoundsException();
        }
        if (p1 == 0 || p2 == 0) {
            return;
        }
        int count = (p1 + 1) * (p2 + 1);
        checkRange(p3.length, p4, count * 2);
        if (p5 != null) {
            checkRange(p5.length, p6, count);
        }
        float[] texs = new float[count * 2];
        float w = p0.getWidth(), h = p0.getHeight(), dx = w / p1, dy = h / p2;
        int t = 0;
        float y = 0;
        for (int i = 0; i <= p2; i++) {
            if (i == p2) {
                y = h; // as hwui: hit h exactly
            }
            float x = 0;
            for (int j = 0; j < p1; j++) {
                texs[t++] = x;
                texs[t++] = y;
                x += dx;
            }
            texs[t++] = w;
            texs[t++] = y;
            y += dy;
        }
        short[] indices = new short[p1 * p2 * 6];
        int k = 0;
        int index = 0;
        for (int i = 0; i < p2; i++) {
            for (int j = 0; j < p1; j++) {
                indices[k++] = (short) index;
                indices[k++] = (short) (index + p1 + 1);
                indices[k++] = (short) (index + p1 + 2);
                indices[k++] = (short) index;
                indices[k++] = (short) (index + p1 + 2);
                indices[k++] = (short) (index + 1);
                index++;
            }
            index++;
        }
        vertices(VertexMode.TRIANGLES, count, p3, p4, texs, 0, p5, p6, indices, 0,
                indices.length, p0, p7);
    }

    /** AOSP {@code checkRange}. */
    private static void checkRange(int length, int offset, int count) {
        if ((offset | count) < 0 || offset + count > length) {
            throw new ArrayIndexOutOfBoundsException();
        }
    }

    /**
     * Records {@link Op#DRAW_VERTICES}: {@code n} vertices from {@code verts[vo]} (and texture
     * coordinates, colors when non-null), drawn with {@code image}'s shader when non-null, else
     * the paint's shader (only with texture coordinates, as hwui).
     */
    private void vertices(VertexMode mode, int n, float[] verts, int vo, float[] texs, int to,
            int[] colors, int co, short[] indices, int io, int ni, Bitmap image, Paint paint) {
        synchronized (mLock) {
            if (image != null) {
                image.checkDrawable();
                checkSoftware(image);
            }
            DisplayList dl = mList;
            int s = imageSlot(paint);
            int obj = image == null ? -1 : dl.object(image);
            int flags = (texs != null ? 1 : 0) | (colors != null ? 2 : 0);
            int bytes = 20 + 8 * n + (texs != null ? 8 * n : 0) + (colors != null ? 4 * n : 0)
                    + ((2 * ni + 3) & ~3);
            dl.op(Op.DRAW_VERTICES, s, bytes);
            dl.i(mode.ordinal());
            dl.i(n);
            dl.i(ni);
            dl.i(flags);
            dl.i(obj);
            dl.floats(verts, vo, 2 * n);
            if (texs != null) {
                dl.floats(texs, to, 2 * n);
            }
            if (colors != null) {
                dl.ints(colors, co, n);
            }
            dl.shorts(indices, io, ni);
            drawn();
        }
    }
    public void drawColor(long p0) {
        drawColor(Color.toArgb(p0), BlendMode.SRC_OVER);
    }
    public void drawColor(long p0, android.graphics.BlendMode p1) {
        drawColor(Color.toArgb(p0), p1);
    }
    public void drawDoubleRoundRect(android.graphics.RectF p0, float p1, float p2, android.graphics.RectF p3, float p4, float p5, android.graphics.Paint p6) {
        drawDoubleRoundRect(p0, new float[] {p1, p2, p1, p2, p1, p2, p1, p2}, p3,
                new float[] {p4, p5, p4, p5, p4, p5, p4, p5}, p6);
    }
    /**
     * The area between two round rects (Skia's drawDRRect) as an even-odd path of both:
     * nothing is drawn unless the inner one lies inside the outer, as Skia.
     */
    public void drawDoubleRoundRect(android.graphics.RectF p0, float[] p1, android.graphics.RectF p2, float[] p3, android.graphics.Paint p4) {
        if (p3 == null || p1 == null || p3.length != 8 || p1.length != 8) {
            throw new IllegalArgumentException("Both inner and outer radii arrays must contain "
                    + "exactly 8 values");
        }
        if (p2.isEmpty()) {
            Path path = new Path();
            path.addRoundRect(p0, p1, Path.Direction.CW);
            drawPath(path, p4);
            return;
        }
        if (!(p0.left <= p2.left && p0.top <= p2.top && p0.right >= p2.right
                && p0.bottom >= p2.bottom)) {
            return;
        }
        Path path = new Path();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addRoundRect(p0, p1, Path.Direction.CW);
        path.addRoundRect(p2, p3, Path.Direction.CCW);
        drawPath(path, p4);
    }
    /**
     * Draws glyphs of {@code font} at the paint's size, scale, skew and flags (the paint's
     * typeface is not used), each at its (x, y) in {@code positions}.
     */
    public void drawGlyphs(int[] glyphIds, int glyphIdOffset, float[] positions,
            int positionOffset, int glyphCount, android.graphics.fonts.Font font, Paint paint) {
        java.util.Objects.requireNonNull(glyphIds, "glyph IDs must not be null.");
        java.util.Objects.requireNonNull(positions, "positions must not be null.");
        java.util.Objects.requireNonNull(font, "font must not be null.");
        java.util.Objects.requireNonNull(paint, "paint must not be null.");
        if (glyphCount < 0) {
            throw new IllegalArgumentException("glyphCount must be non-negative.");
        }
        if ((glyphIdOffset | positionOffset) < 0 || glyphIdOffset + glyphCount > glyphIds.length
                || positionOffset + 2L * glyphCount > positions.length) {
            throw new IndexOutOfBoundsException();
        }
        synchronized (mLock) {
            int s = slot(paint);
            DisplayList dl = mList;
            dl.op(Op.DRAW_GLYPHS, s, 8 + ((2 * glyphCount + 3) & ~3) + 8 * glyphCount);
            dl.i(font.typeface().mId);
            dl.i(glyphCount);
            java.nio.ByteBuffer b = dl.buffer();
            for (int i = glyphIdOffset, end = glyphIdOffset + glyphCount; i < end; i++) {
                b.putShort((short) glyphIds[i]);
            }
            b.position(b.position() + ((2 * glyphCount) & 2));
            dl.floats(positions, positionOffset, 2 * glyphCount);
            drawn();
        }
    }
    public void drawMesh(android.graphics.Mesh p0, android.graphics.BlendMode p1, android.graphics.Paint p2) {
        throw new droiduin.NotImplemented("android.graphics.Canvas#drawMesh(android.graphics.Mesh,android.graphics.BlendMode,android.graphics.Paint)");
    }
    /** As AOSP: ends the picture's recording and replays it in a save/restore. */
    public void drawPicture(android.graphics.Picture p0) {
        p0.endRecording();
        int count = save();
        p0.draw(this);
        restoreToCount(count);
    }
    /** The picture scaled into {@code p1}, as AOSP. */
    public void drawPicture(android.graphics.Picture p0, android.graphics.RectF p1) {
        drawPictureIn(p0, p1.left, p1.top, p1.width(), p1.height());
    }
    public void drawPicture(android.graphics.Picture p0, android.graphics.Rect p1) {
        drawPictureIn(p0, p1.left, p1.top, p1.width(), p1.height());
    }

    private void drawPictureIn(Picture picture, float left, float top, float width,
            float height) {
        int count = save();
        translate(left, top);
        if (picture.getWidth() > 0 && picture.getHeight() > 0) {
            scale(width / picture.getWidth(), height / picture.getHeight());
        }
        drawPicture(picture);
        restoreToCount(count);
    }
    /** As Skia: a rect region as a rect, else its boundary path. */
    public void drawRegion(android.graphics.Region p0, android.graphics.Paint p1) {
        if (p0.isRect()) {
            drawRect(p0.getBounds(), p1);
        } else if (!p0.isEmpty()) {
            drawPath(p0.getBoundaryPath(), p1);
        }
    }
    /**
     * Records a reference to {@code renderNode}: its recording and properties as they are when
     * this canvas's frame is handed over (or, for a bitmap canvas, at this draw's flush). Unlike
     * AOSP, software (bitmap) canvases support it too.
     */
    public void drawRenderNode(RenderNode renderNode) {
        DisplayList dl = mList;
        // Arg 1: drawn in a reorder section, so the node casts its shadow.
        dl.op(Op.DRAW_RENDER_NODE, mZEnabled ? 1 : 0, 4);
        int node = dl.node(renderNode);
        dl.i(node);
        if (mZEnabled) {
            if (mZCount == mZNodes.length) {
                final int n = Math.max(4, mZCount * 2);
                mZNodes = Arrays.copyOf(mZNodes, n);
                mZMatrices = Arrays.copyOf(mZMatrices, n * 9);
            }
            mZNodes[mZCount] = node;
            System.arraycopy(mMatrix, 0, mZMatrices, 9 * mZCount, 9);
            mZCount++;
        }
        drawn();
    }

    /**
     * Saves, then multiplies the alpha of every draw's paint by {@code alpha} until that save is
     * restored ({@link Op#MODULATE_ALPHA}): a view without overlapping rendering faded without
     * a layer, as hwui's {@code AlphaFilterCanvas}. Returns the count to restore to.
     */
    @Internal
    public int saveModulatingAlpha(float alpha) {
        synchronized (mLock) {
            int count = save();
            DisplayList dl = mList;
            dl.op(Op.MODULATE_ALPHA, 0, 4);
            dl.f(alpha);
            return count;
        }
    }

    /**
     * Saves a layer over {@code [l, t, r, b]} drawn back through {@code effect} (a view's
     * render effect): one {@link Op#SAVE_LAYER_EFFECT}.
     */
    @Internal
    public int saveLayerForEffect(float l, float t, float r, float b, RenderEffect effect) {
        synchronized (mLock) {
            push();
            writeEffectLayer(mList, l, t, r, b, 255, effect);
            return mSaveCount - 1;
        }
    }

    /**
     * Appends a {@link Op#SAVE_LAYER_EFFECT}: a layer whose content is clipped to
     * {@code [l, t, r, b]}, composited with {@code alpha} through {@code effect}'s image filter
     * (null: none), which may draw past those bounds.
     */
    static void writeEffectLayer(DisplayList dl, float l, float t, float r, float b,
            int alpha, RenderEffect effect) {
        dl.op(Op.SAVE_LAYER_EFFECT, 0, 40);
        dl.f(l);
        dl.f(t);
        dl.f(r);
        dl.f(b);
        writeLayerPaint(dl, alpha, null, effect);
    }

    /**
     * Appends a {@link Op#LAYER}: a render node's cached layer of {@code w x h}, composited
     * with {@code alpha} and {@code paint}'s blend mode and color filter through
     * {@code effect}'s image filter (nulls: none); drawn in place every frame when layers
     * are not kept ({@link droiduin.graphics.Debug#KEEP_LAYERS}).
     */
    static void writeLayer(DisplayList dl, boolean software, float w, float h, int alpha,
            Paint paint, RenderEffect effect) {
        dl.op(Op.LAYER, !droiduin.graphics.Debug.KEEP_LAYERS ? 3 : software ? 2 : 1, 40);
        dl.f(0);
        dl.f(0);
        dl.f(w);
        dl.f(h);
        writeLayerPaint(dl, alpha, paint, effect);
    }

    private static void writeLayerPaint(DisplayList dl, int alpha, Paint paint,
            RenderEffect effect) {
        dl.i(alpha);
        BlendMode mode = paint != null ? paint.getBlendMode() : null;
        dl.i(mode != null ? mode.ordinal() + 1 : 0);
        ColorFilter filter = paint != null ? paint.getColorFilter() : null;
        if (filter != null) {
            filter.write(dl);
        } else {
            dl.i(0);
        }
        RenderEffect.write(effect, dl);
    }

    /**
     * Records the ambient and spot shadow {@code outline} casts at height {@code z} (a view's
     * elevation shadow, hwui {@code EndReorderBarrierDrawable::drawShadow}): one
     * {@link Op#DRAW_SHADOW}, replayed with Skia's shadow utils. The light is in device px;
     * the colors are final (alpha already scaled).
     */
    @Internal
    public void drawShadow(Outline outline, float z, float lightX, float lightY, float lightZ,
            float lightRadius, int ambientColor, int spotColor, boolean transparentOccluder) {
        synchronized (mLock) {
            DisplayList dl = mList;
            final boolean path = outline.mMode == Outline.MODE_PATH;
            dl.op(Op.DRAW_SHADOW, 0, path ? 36 : 56);
            dl.f(lightX);
            dl.f(lightY);
            dl.f(lightZ);
            dl.f(lightRadius);
            dl.f(z);
            dl.i(ambientColor);
            dl.i(spotColor);
            dl.i(transparentOccluder ? 1 : 0);
            dl.i(path ? 1 : 0);
            if (path) {
                outline.mPath.write(dl);
            } else {
                Rect r = outline.mRect;
                dl.f(r.left);
                dl.f(r.top);
                dl.f(r.right);
                dl.f(r.bottom);
                dl.f(Math.max(outline.mRadius, 0));
            }
            drawn();
        }
    }

    public void drawTextOnPath(char[] p0, int p1, int p2, android.graphics.Path p3, float p4, float p5, android.graphics.Paint p6) {
        if ((p1 | p2 | (p1 + p2) | (p0.length - p1 - p2)) < 0) {
            throw new ArrayIndexOutOfBoundsException();
        }
        drawTextOnPath(new String(p0, p1, p2), p3, p4, p5, p6);
    }

    /**
     * Each character upright on the path at its advance (as Android places glyphs): centered at
     * {@code hOffset} plus the advance so far along the path (shifted by the paint's alignment
     * against the path's length), turned to the path's tangent there and moved {@code vOffset}
     * along its normal. Characters past either end of the path are not drawn. Characters are
     * drawn one by one, so there is no shaping across them.
     */
    public void drawTextOnPath(String p0, android.graphics.Path p1, float p2, float p3, android.graphics.Paint p4) {
        if (p0.isEmpty()) {
            return;
        }
        final float[] widths = new float[p0.length()];
        p4.getTextWidths(p0, widths);
        float total = 0;
        for (float w : widths) {
            total += w;
        }
        final PathMeasure measure = new PathMeasure(p1, false);
        final float length = measure.getLength();
        float x = p2;
        final Paint.Align align = p4.getTextAlign();
        if (align == Paint.Align.CENTER) {
            x += (length - total) / 2;
        } else if (align == Paint.Align.RIGHT) {
            x += length - total;
        }
        final float[] pos = new float[2];
        final float[] tan = new float[2];
        p4.setTextAlign(Paint.Align.CENTER);
        try {
            for (int i = 0; i < p0.length(); ) {
                final int n = Character.charCount(p0.codePointAt(i));
                float w = 0;
                for (int j = i; j < i + n; j++) {
                    w += widths[j];
                }
                final float mid = x + w / 2;
                if (mid >= 0 && mid <= length && measure.getPosTan(mid, pos, tan)) {
                    final int save = save();
                    translate(pos[0], pos[1]);
                    rotate((float) Math.toDegrees(Math.atan2(tan[1], tan[0])));
                    drawText(p0, i, i + n, 0, p3, p4);
                    restoreToCount(save);
                }
                x += w;
                i += n;
            }
        } finally {
            p4.setTextAlign(align);
        }
    }
    /** Draws {@code [start, end)} of the measured text as one directional run in {@code paint}. */
    public void drawTextRun(android.graphics.text.MeasuredText text, int start, int end,
            int contextStart, int contextEnd, float x, float y, boolean isRtl, Paint paint) {
        java.util.Objects.requireNonNull(text, "text must not be null");
        java.util.Objects.requireNonNull(paint, "paint must not be null");
        if ((start | end | contextStart | contextEnd | start - contextStart | end - start
                | contextEnd - end) < 0) {
            throw new IndexOutOfBoundsException();
        }
        char[] chars = text.chars();
        drawTextRun(chars, start, end - start, contextStart, contextEnd - contextStart, x, y,
                isRtl, paint);
    }
    /**
     * {@code p1} is the float count (two per vertex), as AOSP. Like hwui, texture coordinates
     * are read from {@code p3} (the vertex offset), not {@code p5}.
     */
    public void drawVertices(android.graphics.Canvas.VertexMode p0, int p1, float[] p2, int p3, float[] p4, int p5, int[] p6, int p7, short[] p8, int p9, int p10, android.graphics.Paint p11) {
        checkRange(p2.length, p3, p1);
        if (p4 != null) {
            checkRange(p4.length, p5, p1);
        }
        if (p6 != null) {
            checkRange(p6.length, p7, p1 / 2);
        }
        if (p8 != null) {
            checkRange(p8.length, p9, p10);
        }
        int n = p1 >> 1;
        if (p4 != null) {
            checkRange(p4.length, p3, 2 * n);
        }
        vertices(p0, n, p2, p3, p4, p3, p6, p7, p8, p9, p8 == null ? 0 : p10, null, p11);
    }
    /**
     * Starts a reorder section (hwui reorder barrier): render nodes drawn until
     * {@link #disableZ} cast their elevation shadows and draw sorted by Z, as hwui: negative Z
     * first, then the section's other content in order, then positive Z ({@link Op}). A
     * section left open draws its nodes in order. Inside a section this does nothing, and the
     * next {@link #disableZ} ends it (hwui {@code SkiaRecordingCanvas::enableZ}).
     */
    public void enableZ() {
        if (mZEnabled) {
            return;
        }
        mZEnabled = true;
        mZCount = 0;
        if (mDirect) {
            return;
        }
        DisplayList dl = mList;
        dl.op(Op.REORDER_BEGIN, 0, 4);
        mZPatch = dl.size();
        dl.i(-1);
    }
    public android.graphics.DrawFilter getDrawFilter() {
        return mFilterSet;
    }
    /** AOSP's software canvas limit (Skia's), for every canvas here. */
    public int getMaximumBitmapHeight() {
        return MAXIMUM_BITMAP_SIZE;
    }
    public int getMaximumBitmapWidth() {
        return MAXIMUM_BITMAP_SIZE;
    }
    private static final int MAXIMUM_BITMAP_SIZE = 32766;
    /**
     * Applied to every paint recorded from now on (bitmaps drawn without a paint draw with a
     * default one under a filter), as hwui's {@code SkiaCanvas::filterPaint}.
     */
    public void setDrawFilter(android.graphics.DrawFilter p0) {
        mDrawFilter = p0 == null || p0.isNoOp() ? null : p0;
        mFilterSet = p0;
    }
    /** AOSP order (Skia's): ordinals are the replay's vertex modes. */
    public enum VertexMode {
        TRIANGLES, TRIANGLE_STRIP, TRIANGLE_FAN;
    }

    /** The colors as a temporary bitmap (as hwui), drawn at its size. */
    @Deprecated public void drawBitmap(int[] p0, int p1, int p2, float p3, float p4, int p5, int p6, boolean p7, android.graphics.Paint p8) {
        if (p5 < 0) {
            throw new IllegalArgumentException("width must be >= 0");
        }
        if (p6 < 0) {
            throw new IllegalArgumentException("height must be >= 0");
        }
        if (Math.abs(p2) < p5) {
            throw new IllegalArgumentException("abs(stride) must be >= width");
        }
        int lastScanline = p1 + (p6 - 1) * p2;
        if (p1 < 0 || (p1 + p5 > p0.length) || lastScanline < 0
                || (lastScanline + p5 > p0.length)) {
            throw new ArrayIndexOutOfBoundsException();
        }
        if (p5 == 0 || p6 == 0) {
            return;
        }
        Bitmap b = Bitmap.createBitmap(p0, p1, p2, p5, p6,
                p7 ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565);
        b.setDensity(Bitmap.DENSITY_NONE);
        drawBitmap(b, p3, p4, p8);
    }
    @Deprecated public void drawBitmap(int[] p0, int p1, int p2, int p3, int p4, int p5, int p6, boolean p7, android.graphics.Paint p8) {
        drawBitmap(p0, p1, p2, (float) p3, (float) p4, p5, p6, p7, p8);
    }
    /** As AOSP: each char drawn alone at its position. */
    @Deprecated public void drawPosText(char[] p0, int p1, int p2, float[] p3, android.graphics.Paint p4) {
        if (p1 < 0 || p1 + p2 > p0.length || p2 * 2 > p3.length) {
            throw new IndexOutOfBoundsException();
        }
        for (int i = 0; i < p2; i++) {
            drawText(p0, p1 + i, 1, p3[i * 2], p3[i * 2 + 1], p4);
        }
    }
    @Deprecated public void drawPosText(String p0, float[] p1, android.graphics.Paint p2) {
        drawPosText(p0.toCharArray(), 0, p0.length(), p1, p2);
    }
    @Deprecated public boolean quickReject(android.graphics.RectF p0, android.graphics.Canvas.EdgeType p1) {
        return quickReject(p0);
    }
    @Deprecated public boolean quickReject(android.graphics.Path p0, android.graphics.Canvas.EdgeType p1) {
        return quickReject(p0);
    }
    @Deprecated public boolean quickReject(float p0, float p1, float p2, float p3, android.graphics.Canvas.EdgeType p4) {
        return quickReject(p0, p1, p2, p3);
    }
    @Deprecated public enum EdgeType {
        @Deprecated AA, @Deprecated BW;
    }
}
