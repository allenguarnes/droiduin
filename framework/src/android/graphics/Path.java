package android.graphics;

import static droiduin.graphics.Op.VERB_CLOSE;
import static droiduin.graphics.Op.VERB_CONIC;
import static droiduin.graphics.Op.VERB_CUBIC;
import static droiduin.graphics.Op.VERB_LINE;
import static droiduin.graphics.Op.VERB_MOVE;
import static droiduin.graphics.Op.VERB_QUAD;

import droiduin.graphics.DisplayList;
import java.util.Arrays;

/**
 * Geometry recorded in Java as Skia's primitive verbs (move, line, quad, conic, cubic, close).
 * Rectangles, ovals, round rects and arcs are lowered to lines and conics here, exactly as Skia
 * builds them, so bounds, offsets and transforms stay pure Java and replay only rebuilds a
 * {@code skia_safe::Path} from verbs.
 */
public class Path {
    private static final float CONIC_45 = 0.70710677f;

    private byte[] mVerbs = new byte[8];
    private int mVerbCount;
    private float[] mCoords = new float[16];
    private int mCoordCount;
    private FillType mFillType = FillType.WINDING;
    private float mLastX, mLastY, mMoveX, mMoveY;

    public Path() {}

    public Path(Path src) {
        set(src);
    }

    /** Empties the path and keeps its fill type, as AOSP's does around the native reset. */
    public void reset() {
        mVerbCount = 0;
        mCoordCount = 0;
        mLastX = mLastY = mMoveX = mMoveY = 0;
    }

    /** Empties the path; the fill type is winding again (SkPath::rewind resets its fields). */
    public void rewind() {
        reset();
        mFillType = FillType.WINDING;
    }

    public void set(Path src) {
        if (src == this) {
            return;
        }
        // Reuses this path's arrays when they are large enough (animated vector paths).
        if (mVerbs.length < src.mVerbCount) {
            mVerbs = new byte[src.mVerbCount];
        }
        System.arraycopy(src.mVerbs, 0, mVerbs, 0, src.mVerbCount);
        mVerbCount = src.mVerbCount;
        if (mCoords.length < src.mCoordCount) {
            mCoords = new float[src.mCoordCount];
        }
        System.arraycopy(src.mCoords, 0, mCoords, 0, src.mCoordCount);
        mCoordCount = src.mCoordCount;
        mFillType = src.mFillType;
        mLastX = src.mLastX;
        mLastY = src.mLastY;
        mMoveX = src.mMoveX;
        mMoveY = src.mMoveY;
    }

    public FillType getFillType() {
        return mFillType;
    }

    public void setFillType(FillType ft) {
        mFillType = ft;
    }

    public boolean isInverseFillType() {
        return mFillType == FillType.INVERSE_WINDING || mFillType == FillType.INVERSE_EVEN_ODD;
    }

    public void toggleInverseFillType() {
        mFillType = FillType.values()[mFillType.ordinal() ^ 2];
    }

    public boolean isEmpty() {
        return mVerbCount == 0;
    }

    public void incReserve(int extraPtCount) {}

    // ---- contours ----

    public void moveTo(float x, float y) {
        verb(VERB_MOVE);
        coords(x, y);
        mMoveX = mLastX = x;
        mMoveY = mLastY = y;
    }

    public void rMoveTo(float dx, float dy) {
        moveTo(mLastX + dx, mLastY + dy);
    }

    public void lineTo(float x, float y) {
        injectMove();
        verb(VERB_LINE);
        coords(x, y);
        last(x, y);
    }

    public void rLineTo(float dx, float dy) {
        lineTo(mLastX + dx, mLastY + dy);
    }

    public void quadTo(float x1, float y1, float x2, float y2) {
        injectMove();
        verb(VERB_QUAD);
        coords(x1, y1);
        coords(x2, y2);
        last(x2, y2);
    }

    public void rQuadTo(float dx1, float dy1, float dx2, float dy2) {
        float x = mLastX, y = mLastY;
        quadTo(x + dx1, y + dy1, x + dx2, y + dy2);
    }

    public void conicTo(float x1, float y1, float x2, float y2, float weight) {
        injectMove();
        verb(VERB_CONIC);
        coords(x1, y1);
        coords(x2, y2);
        coord(weight);
        last(x2, y2);
    }

    public void rConicTo(float dx1, float dy1, float dx2, float dy2, float weight) {
        float x = mLastX, y = mLastY;
        conicTo(x + dx1, y + dy1, x + dx2, y + dy2, weight);
    }

    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        injectMove();
        verb(VERB_CUBIC);
        coords(x1, y1);
        coords(x2, y2);
        coords(x3, y3);
        last(x3, y3);
    }

    public void rCubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        float x = mLastX, y = mLastY;
        cubicTo(x + x1, y + y1, x + x2, y + y2, x + x3, y + y3);
    }

    public void close() {
        if (mVerbCount > 0 && mVerbs[mVerbCount - 1] != VERB_CLOSE) {
            verb(VERB_CLOSE);
            last(mMoveX, mMoveY);
        }
    }

    public void setLastPoint(float dx, float dy) {
        if (mCoordCount == 0) {
            moveTo(dx, dy);
            return;
        }
        // The last verb's end point is its last x, y pair (a conic ends with its weight).
        int end = mVerbs[mVerbCount - 1] == VERB_CONIC ? mCoordCount - 1 : mCoordCount;
        mCoords[end - 2] = dx;
        mCoords[end - 1] = dy;
        last(dx, dy);
    }

    // ---- arcs ----

    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) {
        arcTo(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, forceMoveTo);
    }

    public void arcTo(RectF oval, float startAngle, float sweepAngle) {
        arcTo(oval, startAngle, sweepAngle, false);
    }

    public void arcTo(float left, float top, float right, float bottom, float startAngle,
            float sweepAngle, boolean forceMoveTo) {
        float cx = (left + right) / 2, cy = (top + bottom) / 2;
        float rx = (right - left) / 2, ry = (bottom - top) / 2;
        double a = Math.toRadians(startAngle);
        float sx = cx + (float) (rx * Math.cos(a)), sy = cy + (float) (ry * Math.sin(a));
        if (forceMoveTo || mVerbCount == 0 || mVerbs[mVerbCount - 1] == VERB_CLOSE) {
            moveTo(sx, sy);
        } else {
            lineTo(sx, sy);
        }
        int n = (int) Math.ceil(Math.abs(sweepAngle) / 90f - 1e-4f);
        double d = Math.toRadians(sweepAngle) / Math.max(n, 1);
        for (int k = 0; k < n; k++) {
            double m = a + d / 2, h = d / 2;
            a += d;
            double c = Math.cos(h);
            conicTo(cx + (float) (rx * Math.cos(m) / c), cy + (float) (ry * Math.sin(m) / c),
                    cx + (float) (rx * Math.cos(a)), cy + (float) (ry * Math.sin(a)), (float) c);
        }
    }

    public void addArc(RectF oval, float startAngle, float sweepAngle) {
        addArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle);
    }

    public void addArc(float left, float top, float right, float bottom, float startAngle,
            float sweepAngle) {
        if (Math.abs(sweepAngle) >= 360f) {
            addOval(left, top, right, bottom, Direction.CW);
        } else {
            arcTo(left, top, right, bottom, startAngle, sweepAngle, true);
        }
    }

    // ---- shapes (Skia's start points and windings) ----

    public void addRect(RectF rect, Direction dir) {
        addRect(rect.left, rect.top, rect.right, rect.bottom, dir);
    }

    public void addRect(float left, float top, float right, float bottom, Direction dir) {
        moveTo(left, top);
        if (dir == Direction.CW) {
            lineTo(right, top);
            lineTo(right, bottom);
            lineTo(left, bottom);
        } else {
            lineTo(left, bottom);
            lineTo(right, bottom);
            lineTo(right, top);
        }
        close();
    }

    public void addOval(RectF oval, Direction dir) {
        addOval(oval.left, oval.top, oval.right, oval.bottom, dir);
    }

    public void addOval(float left, float top, float right, float bottom, Direction dir) {
        float cx = (left + right) / 2, cy = (top + bottom) / 2;
        moveTo(right, cy);
        if (dir == Direction.CW) {
            conicTo(right, bottom, cx, bottom, CONIC_45);
            conicTo(left, bottom, left, cy, CONIC_45);
            conicTo(left, top, cx, top, CONIC_45);
            conicTo(right, top, right, cy, CONIC_45);
        } else {
            conicTo(right, top, cx, top, CONIC_45);
            conicTo(left, top, left, cy, CONIC_45);
            conicTo(left, bottom, cx, bottom, CONIC_45);
            conicTo(right, bottom, right, cy, CONIC_45);
        }
        close();
    }

    public void addCircle(float x, float y, float radius, Direction dir) {
        addOval(x - radius, y - radius, x + radius, y + radius, dir);
    }

    public void addRoundRect(RectF rect, float rx, float ry, Direction dir) {
        addRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, dir);
    }

    public void addRoundRect(float left, float top, float right, float bottom, float rx, float ry,
            Direction dir) {
        addRoundRect(left, top, right, bottom, new float[] {rx, ry, rx, ry, rx, ry, rx, ry}, dir);
    }

    public void addRoundRect(RectF rect, float[] radii, Direction dir) {
        addRoundRect(rect.left, rect.top, rect.right, rect.bottom, radii, dir);
    }

    /** {@code radii}: top-left, top-right, bottom-right, bottom-left (x, y) pairs. */
    public void addRoundRect(float l, float t, float r, float b, float[] radii, Direction dir) {
        if (radii.length < 8) {
            throw new ArrayIndexOutOfBoundsException("radii[] needs 8 values");
        }
        float w = r - l, h = b - t;
        // Scale all radii down together when adjacent ones overlap (SkRRect::scaleRadii).
        float s = 1f;
        s = fit(s, w, radii[0], radii[2]);
        s = fit(s, h, radii[3], radii[5]);
        s = fit(s, w, radii[4], radii[6]);
        s = fit(s, h, radii[7], radii[1]);
        float tlx = radii[0] * s, tly = radii[1] * s, trx = radii[2] * s, tryy = radii[3] * s;
        float brx = radii[4] * s, bry = radii[5] * s, blx = radii[6] * s, bly = radii[7] * s;
        moveTo(l + tlx, t);
        if (dir == Direction.CW) {
            lineTo(r - trx, t);
            conicTo(r, t, r, t + tryy, CONIC_45);
            lineTo(r, b - bry);
            conicTo(r, b, r - brx, b, CONIC_45);
            lineTo(l + blx, b);
            conicTo(l, b, l, b - bly, CONIC_45);
            lineTo(l, t + tly);
            conicTo(l, t, l + tlx, t, CONIC_45);
        } else {
            conicTo(l, t, l, t + tly, CONIC_45);
            lineTo(l, b - bly);
            conicTo(l, b, l + blx, b, CONIC_45);
            lineTo(r - brx, b);
            conicTo(r, b, r, b - bry, CONIC_45);
            lineTo(r, t + tryy);
            conicTo(r, t, r - trx, t, CONIC_45);
        }
        close();
    }

    private static float fit(float s, float side, float r1, float r2) {
        float sum = Math.abs(r1) + Math.abs(r2);
        return sum > side && sum > 0 ? Math.min(s, side / sum) : s;
    }

    // ---- whole-path edits ----

    public void addPath(Path src) {
        addPath(src, 0, 0);
    }

    public void addPath(Path src, float dx, float dy) {
        append(src, 1, 0, dx, 0, 1, dy);
    }

    public void addPath(Path src, Matrix matrix) {
        float[] m = matrix.mValues;
        append(src, m[0], m[1], m[2], m[3], m[4], m[5]);
    }

    public void offset(float dx, float dy) {
        transformInPlace(1, 0, dx, 0, 1, dy);
    }

    public void offset(float dx, float dy, Path dst) {
        if (dst != null && dst != this) {
            dst.set(this);
            dst.offset(dx, dy);
        } else {
            offset(dx, dy);
        }
    }

    public void transform(Matrix matrix) {
        float[] m = matrix.mValues;
        transformInPlace(m[0], m[1], m[2], m[3], m[4], m[5]);
    }

    public void transform(Matrix matrix, Path dst) {
        if (dst != null && dst != this) {
            dst.set(this);
            dst.transform(matrix);
        } else {
            transform(matrix);
        }
    }

    /**
     * Control-point bounds, as {@code SkPath::getBounds}. {@code exact} is ignored, as in
     * Android.
     */
    public void computeBounds(RectF bounds, boolean exact) {
        computeBounds(bounds);
    }

    public void computeBounds(RectF bounds) {
        float[] b = bounds(new float[4]);
        bounds.left = b[0];
        bounds.top = b[1];
        bounds.right = b[2];
        bounds.bottom = b[3];
    }

    /** Control-point bounds into {@code out[0..4]} (l, t, r, b); returns {@code out}. */
    float[] bounds(float[] out) {
        float l = Float.POSITIVE_INFINITY, t = l, r = Float.NEGATIVE_INFINITY, b = r;
        int c = 0;
        for (int v = 0; v < mVerbCount; v++) {
            int pts = points(mVerbs[v]);
            for (int k = 0; k < pts; k++, c += 2) {
                float x = mCoords[c], y = mCoords[c + 1];
                l = Math.min(l, x);
                t = Math.min(t, y);
                r = Math.max(r, x);
                b = Math.max(b, y);
            }
            if (mVerbs[v] == VERB_CONIC) {
                c++;
            }
        }
        if (c == 0) {
            l = t = r = b = 0;
        }
        out[0] = l;
        out[1] = t;
        out[2] = r;
        out[3] = b;
        return out;
    }

    // ---- boolean ops (Skia PathOps) ----

    /** Operand scratch: both paths in the display list layout, one native call per op. */
    private static final ThreadLocal<DisplayList> sOpBuffer =
            ThreadLocal.withInitial(() -> new DisplayList((android.graphics.Canvas) null));

    public boolean op(Path path, Op op) {
        return op(this, path, op);
    }

    /** {@code path1 op path2} into this path; false (this path unchanged) if Skia fails. */
    public boolean op(Path path1, Path path2, Op op) {
        DisplayList dl = scratch();
        path1.write(dl);
        path2.write(dl);
        byte[] result = nOp(dl.buffer(), dl.size(), op.ordinal());
        if (result == null) {
            return false;
        }
        setRecord(result);
        return true;
    }

    /** Replaces this path with {@code record}, a path in the display list layout. */
    void setRecord(byte[] record) {
        java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(record)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        FillType fill = FillType.values()[in.getInt()];
        int verbs = in.getInt();
        in.position(12 + ((verbs + 3) & ~3));
        rewind();
        mFillType = fill;
        // Coordinates in verb order; Java evaluates arguments left to right.
        for (int v = 0; v < verbs; v++) {
            switch (record[12 + v]) {
                case VERB_MOVE -> moveTo(in.getFloat(), in.getFloat());
                case VERB_LINE -> lineTo(in.getFloat(), in.getFloat());
                case VERB_QUAD -> quadTo(in.getFloat(), in.getFloat(), in.getFloat(),
                        in.getFloat());
                case VERB_CONIC -> conicTo(in.getFloat(), in.getFloat(), in.getFloat(),
                        in.getFloat(), in.getFloat());
                case VERB_CUBIC -> cubicTo(in.getFloat(), in.getFloat(), in.getFloat(),
                        in.getFloat(), in.getFloat(), in.getFloat());
                default -> close();
            }
        }
    }

    /** The calling thread's operand scratch, reset: write paths into it for a native call. */
    static DisplayList scratch() {
        DisplayList dl = sOpBuffer.get();
        dl.reset();
        return dl;
    }

    private static native byte[] nOp(java.nio.ByteBuffer buf, int size, int op);

    // ---- measuring (PathMeasure) ----

    byte[] verbs() {
        return mVerbs;
    }

    int verbCount() {
        return mVerbCount;
    }

    float[] coords() {
        return mCoords;
    }

    public float[] approximate(float acceptableError) {
        if (acceptableError < 0) {
            throw new IllegalArgumentException("AcceptableError must be greater than or equal to 0");
        }
        return PathMeasure.approximate(this, acceptableError);
    }

    // ---- recording ----

    /** Appends this path in the {@link DisplayList} path layout. */
    void write(DisplayList dl) {
        dl.ensure(12 + ((mVerbCount + 3) & ~3) + 4 * mCoordCount);
        dl.i(mFillType.ordinal());
        dl.i(mVerbCount);
        dl.i(mCoordCount);
        dl.bytes(mVerbs, mVerbCount);
        dl.floats(mCoords, 0, mCoordCount);
    }

    // ---- internals ----

    private static int points(int verb) {
        switch (verb) {
            case VERB_MOVE:
            case VERB_LINE:
                return 1;
            case VERB_QUAD:
            case VERB_CONIC:
                return 2;
            case VERB_CUBIC:
                return 3;
            default:
                return 0;
        }
    }

    private void append(Path src, float a, float b, float c, float d, float e, float f) {
        if (src == this) {
            src = new Path(this);
        }
        int sc = 0;
        for (int v = 0; v < src.mVerbCount; v++) {
            int verb = src.mVerbs[v];
            verb(verb);
            for (int k = points(verb); k > 0; k--, sc += 2) {
                float x = src.mCoords[sc], y = src.mCoords[sc + 1];
                coords(a * x + b * y + c, d * x + e * y + f);
            }
            if (verb == VERB_CONIC) {
                coord(src.mCoords[sc++]);
            }
            if (verb == VERB_MOVE) {
                mMoveX = mCoords[mCoordCount - 2];
                mMoveY = mCoords[mCoordCount - 1];
            }
        }
        if (src.mVerbCount > 0) {
            if (mVerbs[mVerbCount - 1] == VERB_CLOSE) {
                last(mMoveX, mMoveY);
            } else {
                int end = mVerbs[mVerbCount - 1] == VERB_CONIC ? mCoordCount - 1 : mCoordCount;
                last(mCoords[end - 2], mCoords[end - 1]);
            }
        }
    }

    private void transformInPlace(float a, float b, float c, float d, float e, float f) {
        int co = 0;
        for (int v = 0; v < mVerbCount; v++) {
            for (int k = points(mVerbs[v]); k > 0; k--, co += 2) {
                float x = mCoords[co], y = mCoords[co + 1];
                mCoords[co] = a * x + b * y + c;
                mCoords[co + 1] = d * x + e * y + f;
            }
            if (mVerbs[v] == VERB_CONIC) {
                co++;
            }
        }
        float x = mLastX, y = mLastY;
        mLastX = a * x + b * y + c;
        mLastY = d * x + e * y + f;
        x = mMoveX;
        y = mMoveY;
        mMoveX = a * x + b * y + c;
        mMoveY = d * x + e * y + f;
    }

    /** Skia starts a contour at the last move point when a segment follows close or nothing. */
    private void injectMove() {
        if (mVerbCount == 0 || mVerbs[mVerbCount - 1] == VERB_CLOSE) {
            float x = mMoveX, y = mMoveY;
            moveTo(x, y);
        }
    }

    private void last(float x, float y) {
        mLastX = x;
        mLastY = y;
    }

    private void verb(int v) {
        if (mVerbCount == mVerbs.length) {
            mVerbs = Arrays.copyOf(mVerbs, mVerbCount * 2);
        }
        mVerbs[mVerbCount++] = (byte) v;
    }

    private void coords(float x, float y) {
        if (mCoordCount + 2 > mCoords.length) {
            mCoords = Arrays.copyOf(mCoords, mCoords.length * 2);
        }
        mCoords[mCoordCount++] = x;
        mCoords[mCoordCount++] = y;
    }

    private void coord(float w) {
        if (mCoordCount == mCoords.length) {
            mCoords = Arrays.copyOf(mCoords, mCoords.length * 2);
        }
        mCoords[mCoordCount++] = w;
    }

    public enum Direction {
        CW, CCW
    }

    /** Ordinals match {@code SkPathFillType}. */
    public enum FillType {
        WINDING, EVEN_ODD, INVERSE_WINDING, INVERSE_EVEN_ODD
    }

    public enum Op {
        DIFFERENCE, INTERSECT, UNION, XOR, REVERSE_DIFFERENCE
    }

    // Not implemented yet.
    public int getGenerationId() {
        throw new droiduin.NotImplemented("android.graphics.Path#getGenerationId()");
    }
    public android.graphics.PathIterator getPathIterator() {
        throw new droiduin.NotImplemented("android.graphics.Path#getPathIterator()");
    }
    public boolean interpolate(android.graphics.Path p0, float p1, android.graphics.Path p2) {
        throw new droiduin.NotImplemented("android.graphics.Path#interpolate(android.graphics.Path,float,android.graphics.Path)");
    }
    public boolean isInterpolatable(android.graphics.Path p0) {
        throw new droiduin.NotImplemented("android.graphics.Path#isInterpolatable(android.graphics.Path)");
    }
    public boolean isRect(android.graphics.RectF p0) {
        throw new droiduin.NotImplemented("android.graphics.Path#isRect(android.graphics.RectF)");
    }

    /** Whether this is one convex contour, decided by Skia as on Android. */
    @Deprecated public boolean isConvex() {
        DisplayList dl = scratch();
        write(dl);
        return nIsConvex(dl.buffer(), dl.size());
    }

    private static native boolean nIsConvex(java.nio.ByteBuffer buf, int size);
}
