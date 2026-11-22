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

    public void reset() {
        rewind();
        mFillType = FillType.WINDING;
    }

    public void rewind() {
        mVerbCount = 0;
        mCoordCount = 0;
        mLastX = mLastY = mMoveX = mMoveY = 0;
    }

    public void set(Path src) {
        if (src == this) {
            return;
        }
        mVerbs = Arrays.copyOf(src.mVerbs, Math.max(8, src.mVerbCount));
        mVerbCount = src.mVerbCount;
        mCoords = Arrays.copyOf(src.mCoords, Math.max(16, src.mCoordCount));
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

    // ---- trimming ----

    /**
     * Writes into {@code dst} (reset first) the part of this path's first non-empty contour
     * between fractions {@code start} and {@code end} of its length, both shifted by
     * {@code offset} and wrapped modulo 1, as VectorDrawable's trimPathStart/End/Offset (hwui
     * {@code applyTrim} over {@code SkPathMeasure}): later contours are dropped, and a range
     * that wraps past the end continues from the contour start. Curves are measured by 16
     * subdivisions each and split exactly (de Casteljau); conics are flattened to lines.
     * {@code dst} keeps this path's fill type.
     */
    @droiduin.Internal
    public void trim(float start, float end, float offset, Path dst) {
        dst.reset();
        dst.mFillType = mFillType;
        if (start == end) {
            return;
        }
        Contour c = Contour.first(this);
        if (c == null) {
            return;
        }
        float len = c.length();
        float s = len * ((start + offset) % 1f);
        float e = len * ((end + offset) % 1f);
        if (s > e) {
            c.segment(s, len, dst);
            if (e > 0) {
                c.segment(0, e, dst);
            }
        } else {
            c.segment(s, e, dst);
        }
    }

    /** One measured contour: its segments as Bézier control points plus a distance table. */
    private static final class Contour {
        private static final int STEPS = 16;
        /** Segment degree (1 line, 2 quad, 3 cubic) and its 4 control points (x, y). */
        private int[] mDegree = new int[8];
        private float[] mPts = new float[64];
        /** Cumulative distance at t = i / STEPS of each curve; one entry per line. */
        private float[] mDist = new float[64];
        private int[] mDistStart = new int[8];
        private int mCount;
        private int mDistCount;

        /** The first contour of {@code p} with a positive length, or null. */
        static Contour first(Path p) {
            int c = 0;
            int v = 0;
            while (v < p.mVerbCount) {
                // A contour: a move, then segments up to the next move.
                Contour k = new Contour();
                float mx = 0, my = 0, x = 0, y = 0;
                boolean closed = false;
                if (p.mVerbs[v] == VERB_MOVE) {
                    mx = x = p.mCoords[c];
                    my = y = p.mCoords[c + 1];
                    c += 2;
                    v++;
                }
                for (; v < p.mVerbCount && p.mVerbs[v] != VERB_MOVE; v++) {
                    float[] q = p.mCoords;
                    switch (p.mVerbs[v]) {
                        case VERB_LINE:
                            k.add(1, x, y, q[c], q[c + 1], 0, 0, 0, 0);
                            x = q[c];
                            y = q[c + 1];
                            c += 2;
                            break;
                        case VERB_QUAD:
                            k.add(2, x, y, q[c], q[c + 1], q[c + 2], q[c + 3], 0, 0);
                            x = q[c + 2];
                            y = q[c + 3];
                            c += 4;
                            break;
                        case VERB_CUBIC:
                            k.add(3, x, y, q[c], q[c + 1], q[c + 2], q[c + 3], q[c + 4],
                                    q[c + 5]);
                            x = q[c + 4];
                            y = q[c + 5];
                            c += 6;
                            break;
                        case VERB_CONIC: {
                            float w = q[c + 4];
                            for (int i = 1; i <= STEPS; i++) {
                                float t = i / (float) STEPS, u = 1 - t;
                                float d = u * u + 2 * w * t * u + t * t;
                                float nx = (u * u * x + 2 * w * t * u * q[c] + t * t * q[c + 2]) / d;
                                float ny = (u * u * y + 2 * w * t * u * q[c + 1] + t * t * q[c + 3])
                                        / d;
                                k.add(1, x, y, nx, ny, 0, 0, 0, 0);
                                x = nx;
                                y = ny;
                            }
                            c += 5;
                            break;
                        }
                        case VERB_CLOSE:
                            closed = true;
                            break;
                        default:
                            break;
                    }
                }
                if (closed && (x != mx || y != my)) {
                    k.add(1, x, y, mx, my, 0, 0, 0, 0);
                }
                if (k.length() > 0) {
                    return k;
                }
            }
            return null;
        }

        private void add(int degree, float x0, float y0, float x1, float y1, float x2, float y2,
                float x3, float y3) {
            int i = mCount++;
            if (i == mDegree.length) {
                mDegree = Arrays.copyOf(mDegree, i * 2);
                mDistStart = Arrays.copyOf(mDistStart, i * 2);
                mPts = Arrays.copyOf(mPts, i * 16);
            }
            mDegree[i] = degree;
            float[] p = mPts;
            int o = i * 8;
            p[o] = x0;
            p[o + 1] = y0;
            p[o + 2] = x1;
            p[o + 3] = y1;
            p[o + 4] = x2;
            p[o + 5] = y2;
            p[o + 6] = x3;
            p[o + 7] = y3;
            float d = mDistCount == 0 ? 0 : mDist[mDistCount - 1];
            int steps = degree == 1 ? 1 : STEPS;
            if (mDistCount + steps > mDist.length) {
                mDist = Arrays.copyOf(mDist, Math.max(mDist.length * 2, mDistCount + steps));
            }
            mDistStart[i] = mDistCount;
            float px = x0, py = y0;
            float[] pt = new float[2];
            for (int k = 1; k <= steps; k++) {
                eval(i, k / (float) steps, pt);
                d += (float) Math.hypot(pt[0] - px, pt[1] - py);
                px = pt[0];
                py = pt[1];
                mDist[mDistCount++] = d;
            }
        }

        float length() {
            return mDistCount == 0 ? 0 : mDist[mDistCount - 1];
        }

        /** Point of segment {@code i} at {@code t}, into {@code out}. */
        private void eval(int i, float t, float[] out) {
            float[] p = mPts;
            int o = i * 8;
            float u = 1 - t;
            switch (mDegree[i]) {
                case 1:
                    out[0] = u * p[o] + t * p[o + 2];
                    out[1] = u * p[o + 1] + t * p[o + 3];
                    break;
                case 2:
                    out[0] = u * u * p[o] + 2 * u * t * p[o + 2] + t * t * p[o + 4];
                    out[1] = u * u * p[o + 1] + 2 * u * t * p[o + 3] + t * t * p[o + 5];
                    break;
                default:
                    out[0] = u * u * u * p[o] + 3 * u * u * t * p[o + 2] + 3 * u * t * t * p[o + 4]
                            + t * t * t * p[o + 6];
                    out[1] = u * u * u * p[o + 1] + 3 * u * u * t * p[o + 3]
                            + 3 * u * t * t * p[o + 5] + t * t * t * p[o + 7];
                    break;
            }
        }

        /** Segment index containing distance {@code d}, its parameter in {@code t[0]}. */
        private int locate(float d, float[] t) {
            int i = 0;
            while (i < mCount - 1 && mDist[mDistStart[i] + steps(i) - 1] < d) {
                i++;
            }
            int s = mDistStart[i], n = steps(i);
            float prev = s == 0 ? 0 : mDist[s - 1];
            int k = 0;
            while (k < n - 1 && mDist[s + k] < d) {
                prev = mDist[s + k];
                k++;
            }
            float span = mDist[s + k] - prev;
            float f = span > 0 ? Math.min(Math.max((d - prev) / span, 0), 1) : 0;
            t[0] = (k + f) / n;
            return i;
        }

        private int steps(int i) {
            return mDegree[i] == 1 ? 1 : STEPS;
        }

        /** Appends distances [startD, stopD] as a new contour of {@code dst} (SkContourMeasure). */
        void segment(float startD, float stopD, Path dst) {
            float len = length();
            startD = Math.max(startD, 0);
            stopD = Math.min(stopD, len);
            if (!(startD <= stopD) || mCount == 0) {
                return;
            }
            float[] t = new float[1];
            int s0 = locate(startD, t);
            float t0 = t[0];
            int s1 = locate(stopD, t);
            float t1 = t[0];
            float[] pt = new float[2];
            eval(s0, t0, pt);
            dst.moveTo(pt[0], pt[1]);
            if (s0 == s1) {
                if (t0 == t1) {
                    // Zero length: a degenerate line, so stroke caps still draw.
                    dst.lineTo(pt[0], pt[1]);
                } else {
                    emit(s0, t0, t1, dst);
                }
                return;
            }
            emit(s0, t0, 1, dst);
            for (int i = s0 + 1; i < s1; i++) {
                emit(i, 0, 1, dst);
            }
            emit(s1, 0, t1, dst);
        }

        /** Appends segment {@code i} between {@code t0} and {@code t1} (its start is drawn). */
        private void emit(int i, float t0, float t1, Path dst) {
            float[] q = new float[8];
            System.arraycopy(mPts, i * 8, q, 0, 8);
            int deg = mDegree[i];
            if (t1 < 1) {
                split(q, deg, t1, true);
            }
            if (t0 > 0) {
                split(q, deg, t1 > 0 ? t0 / t1 : 0, false);
            }
            switch (deg) {
                case 1:
                    dst.lineTo(q[2], q[3]);
                    break;
                case 2:
                    dst.quadTo(q[2], q[3], q[4], q[5]);
                    break;
                default:
                    dst.cubicTo(q[2], q[3], q[4], q[5], q[6], q[7]);
                    break;
            }
        }

        /** De Casteljau split of {@code q} at {@code t}: keeps the first part, or the second. */
        private static void split(float[] q, int deg, float t, boolean first) {
            // Reverse to keep the second part with the same code path.
            if (!first) {
                reverse(q, deg);
                t = 1 - t;
            }
            for (int level = 1; level <= deg; level++) {
                // After each level, point `level` of the first part is final.
                for (int j = deg; j >= level; j--) {
                    q[2 * j] = q[2 * j - 2] + (q[2 * j] - q[2 * j - 2]) * t;
                    q[2 * j + 1] = q[2 * j - 1] + (q[2 * j + 1] - q[2 * j - 1]) * t;
                }
            }
            if (!first) {
                reverse(q, deg);
            }
        }

        private static void reverse(float[] q, int deg) {
            for (int a = 0, b = deg; a < b; a++, b--) {
                float x = q[2 * a], y = q[2 * a + 1];
                q[2 * a] = q[2 * b];
                q[2 * a + 1] = q[2 * b + 1];
                q[2 * b] = x;
                q[2 * b + 1] = y;
            }
        }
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
    public float[] approximate(float p0) {
        throw new droiduin.NotImplemented("android.graphics.Path#approximate(float)");
    }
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
    public boolean op(android.graphics.Path p0, android.graphics.Path.Op p1) {
        throw new droiduin.NotImplemented("android.graphics.Path#op(android.graphics.Path,android.graphics.Path.Op)");
    }
    public boolean op(android.graphics.Path p0, android.graphics.Path p1, android.graphics.Path.Op p2) {
        throw new droiduin.NotImplemented("android.graphics.Path#op(android.graphics.Path,android.graphics.Path,android.graphics.Path.Op)");
    }

    // Not implemented yet.
    @Deprecated public boolean isConvex() {
        throw new droiduin.NotImplemented("android.graphics.Path#isConvex()");
    }
}
