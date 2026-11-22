/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/graphics/java/android/graphics/PathMeasure.java
// @ android-15.0.0_r36

package android.graphics;

import static droiduin.graphics.Op.VERB_CLOSE;
import static droiduin.graphics.Op.VERB_CONIC;
import static droiduin.graphics.Op.VERB_CUBIC;
import static droiduin.graphics.Op.VERB_LINE;
import static droiduin.graphics.Op.VERB_MOVE;
import static droiduin.graphics.Op.VERB_QUAD;

import java.util.Arrays;

/**
 * Measures a {@link Path} contour by contour, in Java over the path's verbs (Skia's
 * {@code SkContourMeasureIter} semantics): contours of zero length are skipped, and
 * {@code forceClosed} measures each open contour as if closed. Lines are exact; quads and
 * cubics are measured by 16 subdivisions each and split exactly (de Casteljau); conics are
 * flattened to 16 lines. The path is measured when set; changing it afterwards needs another
 * {@link #setPath}.
 *
 * <p>Measuring allocates per contour; querying and {@link #getSegment} do not allocate (beyond
 * growing {@code dst}), so a vector trim can be re-cut every animation frame.
 */
public class PathMeasure {
    public static final int POSITION_MATRIX_FLAG = 0x01;
    public static final int TANGENT_MATRIX_FLAG = 0x02;

    private static final int STEPS = 16;

    private Contour[] mContours = new Contour[0];
    private int mContourCount;
    private int mCurrent;
    /** Scratch: a segment's control points, a split parameter, a point and a tangent. */
    private final float[] mQ = new float[8];
    private final float[] mT = new float[1];
    private final float[] mPt = new float[2];
    private final float[] mTan = new float[2];

    public PathMeasure() {
    }

    public PathMeasure(Path path, boolean forceClosed) {
        setPath(path, forceClosed);
    }

    /** Measures {@code path}; the first contour becomes current. */
    public void setPath(Path path, boolean forceClosed) {
        mContourCount = 0;
        mCurrent = 0;
        if (path == null) {
            return;
        }
        final byte[] verbs = path.verbs();
        final float[] q = path.coords();
        final int verbCount = path.verbCount();
        int c = 0;
        int v = 0;
        while (v < verbCount) {
            // A contour: a move, then segments up to the next move.
            final Contour k = new Contour();
            float mx = 0, my = 0, x = 0, y = 0;
            boolean closed = false;
            if (verbs[v] == VERB_MOVE) {
                mx = x = q[c];
                my = y = q[c + 1];
                c += 2;
                v++;
            }
            for (; v < verbCount && verbs[v] != VERB_MOVE; v++) {
                switch (verbs[v]) {
                    case VERB_LINE:
                        k.add(1, x, y, q[c], q[c + 1], 0, 0, 0, 0, mPt);
                        x = q[c];
                        y = q[c + 1];
                        c += 2;
                        break;
                    case VERB_QUAD:
                        k.add(2, x, y, q[c], q[c + 1], q[c + 2], q[c + 3], 0, 0, mPt);
                        x = q[c + 2];
                        y = q[c + 3];
                        c += 4;
                        break;
                    case VERB_CUBIC:
                        k.add(3, x, y, q[c], q[c + 1], q[c + 2], q[c + 3], q[c + 4], q[c + 5],
                                mPt);
                        x = q[c + 4];
                        y = q[c + 5];
                        c += 6;
                        break;
                    case VERB_CONIC: {
                        final float w = q[c + 4];
                        for (int i = 1; i <= STEPS; i++) {
                            final float t = i / (float) STEPS, u = 1 - t;
                            final float d = u * u + 2 * w * t * u + t * t;
                            final float nx = (u * u * x + 2 * w * t * u * q[c] + t * t * q[c + 2])
                                    / d;
                            final float ny = (u * u * y + 2 * w * t * u * q[c + 1]
                                    + t * t * q[c + 3]) / d;
                            k.add(1, x, y, nx, ny, 0, 0, 0, 0, mPt);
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
            if ((closed || forceClosed) && (x != mx || y != my)) {
                k.add(1, x, y, mx, my, 0, 0, 0, 0, mPt);
            }
            k.mClosed = closed || forceClosed;
            if (k.length() > 0) {
                if (mContourCount == mContours.length) {
                    mContours = Arrays.copyOf(mContours, Math.max(4, mContourCount * 2));
                }
                mContours[mContourCount++] = k;
            }
        }
    }

    /** The length of the current contour, or 0. */
    public float getLength() {
        return mCurrent < mContourCount ? mContours[mCurrent].length() : 0;
    }

    public boolean getPosTan(float distance, float[] pos, float[] tan) {
        if (pos != null && pos.length < 2 || tan != null && tan.length < 2) {
            throw new ArrayIndexOutOfBoundsException();
        }
        if (mCurrent >= mContourCount) {
            return false;
        }
        final Contour k = mContours[mCurrent];
        final float d = Math.min(Math.max(distance, 0), k.length());
        final int seg = k.locate(d, mT);
        if (pos != null) {
            k.eval(seg, mT[0], mPt);
            pos[0] = mPt[0];
            pos[1] = mPt[1];
        }
        if (tan != null) {
            k.tangent(seg, mT[0], mTan);
            tan[0] = mTan[0];
            tan[1] = mTan[1];
        }
        return true;
    }

    public boolean getMatrix(float distance, Matrix matrix, int flags) {
        final float[] pos = mPt;
        final float[] tan = mTan;
        if (mCurrent >= mContourCount) {
            return false;
        }
        final Contour k = mContours[mCurrent];
        final float d = Math.min(Math.max(distance, 0), k.length());
        final int seg = k.locate(d, mT);
        k.eval(seg, mT[0], pos);
        k.tangent(seg, mT[0], tan);
        matrix.reset();
        if ((flags & TANGENT_MATRIX_FLAG) != 0) {
            matrix.setSinCos(tan[1], tan[0]);
        }
        if ((flags & POSITION_MATRIX_FLAG) != 0) {
            matrix.postTranslate(pos[0], pos[1]);
        }
        return true;
    }

    /**
     * Appends the current contour between distances {@code startD} and {@code stopD} to
     * {@code dst}; false when the range is empty.
     */
    public boolean getSegment(float startD, float stopD, Path dst, boolean startWithMoveTo) {
        final float length = getLength();
        if (startD < 0) {
            startD = 0;
        }
        if (stopD > length) {
            stopD = length;
        }
        if (startD >= stopD) {
            return false;
        }
        final Contour k = mContours[mCurrent];
        final int s0 = k.locate(startD, mT);
        final float t0 = mT[0];
        final int s1 = k.locate(stopD, mT);
        final float t1 = mT[0];
        k.eval(s0, t0, mPt);
        if (startWithMoveTo) {
            dst.moveTo(mPt[0], mPt[1]);
        }
        if (s0 == s1) {
            emit(k, s0, t0, t1, dst);
            return true;
        }
        emit(k, s0, t0, 1, dst);
        for (int i = s0 + 1; i < s1; i++) {
            emit(k, i, 0, 1, dst);
        }
        emit(k, s1, 0, t1, dst);
        return true;
    }

    public boolean isClosed() {
        return mCurrent < mContourCount && mContours[mCurrent].mClosed;
    }

    /** Moves to the next contour; false when there is none. */
    public boolean nextContour() {
        if (mCurrent < mContourCount) {
            mCurrent++;
        }
        return mCurrent < mContourCount;
    }

    /** Appends segment {@code i} of {@code k} between {@code t0} and {@code t1}. */
    private void emit(Contour k, int i, float t0, float t1, Path dst) {
        final float[] q = mQ;
        System.arraycopy(k.mPts, i * 8, q, 0, 8);
        final int deg = k.mDegree[i];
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
            final float x = q[2 * a], y = q[2 * a + 1];
            q[2 * a] = q[2 * b];
            q[2 * a + 1] = q[2 * b + 1];
            q[2 * b] = x;
            q[2 * b + 1] = y;
        }
    }

    /**
     * {@link Path#approximate}: points along {@code path} as (length fraction, x, y) triples,
     * lines exact and curves split so the polyline stays within {@code acceptableError}. A
     * contour start repeats the fraction of the previous end.
     */
    static float[] approximate(Path path, float acceptableError) {
        final PathMeasure pm = new PathMeasure(path, false);
        float total = 0;
        for (int i = 0; i < pm.mContourCount; i++) {
            total += pm.mContours[i].length();
        }
        float[] out = new float[48];
        int n = 0;
        float base = 0;
        final float[] pt = pm.mPt;
        for (int ci = 0; ci < pm.mContourCount; ci++) {
            final Contour k = pm.mContours[ci];
            for (int s = 0; s < k.mCount; s++) {
                final int steps = k.mDegree[s] == 1 ? 1 : k.flatteningSteps(s, acceptableError);
                final int first = s == 0 ? 0 : 1;
                for (int i = first; i <= steps; i++) {
                    final float t = i / (float) steps;
                    k.eval(s, t, pt);
                    final float d = base + k.distanceAt(s, t);
                    if (n + 3 > out.length) {
                        out = Arrays.copyOf(out, out.length * 2);
                    }
                    out[n++] = total > 0 ? Math.min(d / total, 1f) : 0;
                    out[n++] = pt[0];
                    out[n++] = pt[1];
                }
            }
            base += k.length();
        }
        if (n == 0) {
            // An empty path: one point at the origin, as Skia.
            return new float[] {0, 0, 0, 1, 0, 0};
        }
        return Arrays.copyOf(out, n);
    }

    /** One measured contour: its segments as Bézier control points plus a distance table. */
    private static final class Contour {
        /** Segment degree (1 line, 2 quad, 3 cubic) and its 4 control points (x, y). */
        int[] mDegree = new int[8];
        float[] mPts = new float[64];
        /** Cumulative distance at t = i / STEPS of each curve; one entry per line. */
        private float[] mDist = new float[64];
        private int[] mDistStart = new int[8];
        int mCount;
        private int mDistCount;
        boolean mClosed;

        void add(int degree, float x0, float y0, float x1, float y1, float x2, float y2,
                float x3, float y3, float[] pt) {
            final int i = mCount++;
            if (i == mDegree.length) {
                mDegree = Arrays.copyOf(mDegree, i * 2);
                mDistStart = Arrays.copyOf(mDistStart, i * 2);
                mPts = Arrays.copyOf(mPts, i * 16);
            }
            mDegree[i] = degree;
            final float[] p = mPts;
            final int o = i * 8;
            p[o] = x0;
            p[o + 1] = y0;
            p[o + 2] = x1;
            p[o + 3] = y1;
            p[o + 4] = x2;
            p[o + 5] = y2;
            p[o + 6] = x3;
            p[o + 7] = y3;
            float d = mDistCount == 0 ? 0 : mDist[mDistCount - 1];
            final int steps = degree == 1 ? 1 : STEPS;
            if (mDistCount + steps > mDist.length) {
                mDist = Arrays.copyOf(mDist, Math.max(mDist.length * 2, mDistCount + steps));
            }
            mDistStart[i] = mDistCount;
            float px = x0, py = y0;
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
        void eval(int i, float t, float[] out) {
            final float[] p = mPts;
            final int o = i * 8;
            final float u = 1 - t;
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
                    out[0] = u * u * u * p[o] + 3 * u * u * t * p[o + 2]
                            + 3 * u * t * t * p[o + 4] + t * t * t * p[o + 6];
                    out[1] = u * u * u * p[o + 1] + 3 * u * u * t * p[o + 3]
                            + 3 * u * t * t * p[o + 5] + t * t * t * p[o + 7];
                    break;
            }
        }

        /** Unit tangent of segment {@code i} at {@code t}, into {@code out}. */
        void tangent(int i, float t, float[] out) {
            final float[] p = mPts;
            final int o = i * 8;
            final float u = 1 - t;
            float dx;
            float dy;
            switch (mDegree[i]) {
                case 1:
                    dx = p[o + 2] - p[o];
                    dy = p[o + 3] - p[o + 1];
                    break;
                case 2:
                    dx = 2 * (u * (p[o + 2] - p[o]) + t * (p[o + 4] - p[o + 2]));
                    dy = 2 * (u * (p[o + 3] - p[o + 1]) + t * (p[o + 5] - p[o + 3]));
                    break;
                default:
                    dx = 3 * (u * u * (p[o + 2] - p[o]) + 2 * u * t * (p[o + 4] - p[o + 2])
                            + t * t * (p[o + 6] - p[o + 4]));
                    dy = 3 * (u * u * (p[o + 3] - p[o + 1]) + 2 * u * t * (p[o + 5] - p[o + 3])
                            + t * t * (p[o + 7] - p[o + 5]));
                    break;
            }
            final float len = (float) Math.hypot(dx, dy);
            out[0] = len > 0 ? dx / len : 1;
            out[1] = len > 0 ? dy / len : 0;
        }

        /** Segment index containing distance {@code d}, its parameter in {@code t[0]}. */
        int locate(float d, float[] t) {
            int i = 0;
            while (i < mCount - 1 && mDist[mDistStart[i] + steps(i) - 1] < d) {
                i++;
            }
            final int s = mDistStart[i], n = steps(i);
            float prev = s == 0 ? 0 : mDist[s - 1];
            int k = 0;
            while (k < n - 1 && mDist[s + k] < d) {
                prev = mDist[s + k];
                k++;
            }
            final float span = mDist[s + k] - prev;
            final float f = span > 0 ? Math.min(Math.max((d - prev) / span, 0), 1) : 0;
            t[0] = (k + f) / n;
            return i;
        }

        /** Distance from the contour start to parameter {@code t} of segment {@code i}. */
        float distanceAt(int i, float t) {
            final int s = mDistStart[i], n = steps(i);
            final float start = s == 0 ? 0 : mDist[s - 1];
            final float x = t * n;
            final int k = Math.min((int) x, n - 1);
            final float d0 = k == 0 ? start : mDist[s + k - 1];
            return d0 + (mDist[s + k] - d0) * (x - k);
        }

        /** Lines needed so a curve's polyline stays within {@code error} (second differences). */
        int flatteningSteps(int i, float error) {
            final float[] p = mPts;
            final int o = i * 8;
            float ddx;
            float ddy;
            if (mDegree[i] == 2) {
                ddx = 2 * Math.abs(p[o] - 2 * p[o + 2] + p[o + 4]);
                ddy = 2 * Math.abs(p[o + 1] - 2 * p[o + 3] + p[o + 5]);
            } else {
                ddx = 6 * Math.max(Math.abs(p[o] - 2 * p[o + 2] + p[o + 4]),
                        Math.abs(p[o + 2] - 2 * p[o + 4] + p[o + 6]));
                ddy = 6 * Math.max(Math.abs(p[o + 1] - 2 * p[o + 3] + p[o + 5]),
                        Math.abs(p[o + 3] - 2 * p[o + 5] + p[o + 7]));
            }
            final double dd = Math.hypot(ddx, ddy);
            final int n = (int) Math.ceil(Math.sqrt(dd / (8 * Math.max(error, 1e-6f))));
            return Math.min(Math.max(n, 1), 1024);
        }

        private int steps(int i) {
            return mDegree[i] == 1 ? 1 : STEPS;
        }
    }
}
