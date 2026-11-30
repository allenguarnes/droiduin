package android.graphics;

/** A 3x3 transform in pure Java (row-major, Android's {@code MSCALE_X..MPERSP_2} order). */
public class Matrix {
    public static final int MSCALE_X = 0;
    public static final int MSKEW_X = 1;
    public static final int MTRANS_X = 2;
    public static final int MSKEW_Y = 3;
    public static final int MSCALE_Y = 4;
    public static final int MTRANS_Y = 5;
    public static final int MPERSP_0 = 6;
    public static final int MPERSP_1 = 7;
    public static final int MPERSP_2 = 8;

    // ponytail: mutable, unlike AOSP's throwing subclass; callers must not modify it.
    public static final Matrix IDENTITY_MATRIX = new Matrix();

    final float[] mValues = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    /** Scratch of the operations that compose or invert; made on first use. */
    private float[] mTmp;

    private float[] tmp() {
        float[] t = mTmp;
        if (t == null) {
            t = mTmp = new float[9];
        }
        return t;
    }

    public Matrix() {}

    public Matrix(Matrix src) {
        set(src);
    }

    public boolean isIdentity() {
        float[] v = mValues;
        return v[0] == 1 && v[1] == 0 && v[2] == 0 && v[3] == 0 && v[4] == 1 && v[5] == 0
                && isAffine();
    }

    public boolean isAffine() {
        return mValues[6] == 0 && mValues[7] == 0 && mValues[8] == 1;
    }

    public boolean rectStaysRect() {
        float[] v = mValues;
        return isAffine() && ((v[1] == 0 && v[3] == 0 && v[0] != 0 && v[4] != 0)
                || (v[0] == 0 && v[4] == 0 && v[1] != 0 && v[3] != 0));
    }

    public void set(Matrix src) {
        if (src == null) {
            reset();
        } else {
            System.arraycopy(src.mValues, 0, mValues, 0, 9);
        }
    }

    public void reset() {
        load(1, 0, 0, 0, 1, 0);
    }

    public void getValues(float[] values) {
        System.arraycopy(mValues, 0, values, 0, 9);
    }

    public void setValues(float[] values) {
        System.arraycopy(values, 0, mValues, 0, 9);
    }

    // ---- set ----

    public void setTranslate(float dx, float dy) {
        load(1, 0, dx, 0, 1, dy);
    }

    public void setScale(float sx, float sy, float px, float py) {
        load(sx, 0, px - sx * px, 0, sy, py - sy * py);
    }

    public void setScale(float sx, float sy) {
        load(sx, 0, 0, 0, sy, 0);
    }

    public void setRotate(float degrees, float px, float py) {
        double r = Math.toRadians(degrees);
        setSinCos(snapToZero((float) Math.sin(r)), snapToZero((float) Math.cos(r)), px, py);
    }

    public void setRotate(float degrees) {
        setRotate(degrees, 0, 0);
    }

    public void setSinCos(float sinValue, float cosValue, float px, float py) {
        load(cosValue, -sinValue, px - cosValue * px + sinValue * py,
                sinValue, cosValue, py - sinValue * px - cosValue * py);
    }

    public void setSinCos(float sinValue, float cosValue) {
        setSinCos(sinValue, cosValue, 0, 0);
    }

    public void setSkew(float kx, float ky, float px, float py) {
        load(1, kx, -kx * py, ky, 1, -ky * px);
    }

    public void setSkew(float kx, float ky) {
        load(1, kx, 0, ky, 1, 0);
    }

    public boolean setConcat(Matrix a, Matrix b) {
        multiply(a.mValues, b.mValues, mValues);
        return true;
    }

    // ---- pre (this = this * m) / post (this = m * this) ----

    public boolean preTranslate(float dx, float dy) {
        return pre(1, 0, dx, 0, 1, dy);
    }

    public boolean preScale(float sx, float sy, float px, float py) {
        return pre(sx, 0, px - sx * px, 0, sy, py - sy * py);
    }

    public boolean preScale(float sx, float sy) {
        return pre(sx, 0, 0, 0, sy, 0);
    }

    public boolean preRotate(float degrees, float px, float py) {
        Matrix m = new Matrix();
        m.setRotate(degrees, px, py);
        return preConcat(m);
    }

    public boolean preRotate(float degrees) {
        return preRotate(degrees, 0, 0);
    }

    public boolean preSkew(float kx, float ky, float px, float py) {
        return pre(1, kx, -kx * py, ky, 1, -ky * px);
    }

    public boolean preSkew(float kx, float ky) {
        return pre(1, kx, 0, ky, 1, 0);
    }

    public boolean preConcat(Matrix other) {
        multiply(mValues, other.mValues, mValues);
        return true;
    }

    public boolean postTranslate(float dx, float dy) {
        return post(1, 0, dx, 0, 1, dy);
    }

    public boolean postScale(float sx, float sy, float px, float py) {
        return post(sx, 0, px - sx * px, 0, sy, py - sy * py);
    }

    public boolean postScale(float sx, float sy) {
        return post(sx, 0, 0, 0, sy, 0);
    }

    public boolean postRotate(float degrees, float px, float py) {
        Matrix m = new Matrix();
        m.setRotate(degrees, px, py);
        return postConcat(m);
    }

    public boolean postRotate(float degrees) {
        return postRotate(degrees, 0, 0);
    }

    public boolean postSkew(float kx, float ky, float px, float py) {
        return post(1, kx, -kx * py, ky, 1, -ky * px);
    }

    public boolean postSkew(float kx, float ky) {
        return post(1, kx, 0, ky, 1, 0);
    }

    public boolean postConcat(Matrix other) {
        multiply(other.mValues, mValues, mValues);
        return true;
    }

    // ---- inverse and mapping ----

    public boolean invert(Matrix inverse) {
        float[] v = mValues;
        double a = v[4] * (double) v[8] - v[5] * (double) v[7];
        double b = v[5] * (double) v[6] - v[3] * (double) v[8];
        double c = v[3] * (double) v[7] - v[4] * (double) v[6];
        double det = v[0] * a + v[1] * b + v[2] * c;
        if (det == 0 || !Double.isFinite(det)) {
            return false;
        }
        double s = 1 / det;
        float[] o = tmp();
        o[0] = (float) (a * s);
        o[1] = (float) ((v[2] * (double) v[7] - v[1] * (double) v[8]) * s);
        o[2] = (float) ((v[1] * (double) v[5] - v[2] * (double) v[4]) * s);
        o[3] = (float) (b * s);
        o[4] = (float) ((v[0] * (double) v[8] - v[2] * (double) v[6]) * s);
        o[5] = (float) ((v[2] * (double) v[3] - v[0] * (double) v[5]) * s);
        o[6] = (float) (c * s);
        o[7] = (float) ((v[1] * (double) v[6] - v[0] * (double) v[7]) * s);
        o[8] = (float) ((v[0] * (double) v[4] - v[1] * (double) v[3]) * s);
        if (inverse != null) {
            System.arraycopy(o, 0, inverse.mValues, 0, 9);
        }
        return true;
    }

    public void mapPoints(float[] dst, int dstIndex, float[] src, int srcIndex, int pointCount) {
        float[] v = mValues;
        for (int k = 0; k < pointCount; k++) {
            float x = src[srcIndex + 2 * k], y = src[srcIndex + 2 * k + 1];
            float w = v[6] * x + v[7] * y + v[8];
            float iw = w == 0 ? 0 : 1 / w;
            dst[dstIndex + 2 * k] = (v[0] * x + v[1] * y + v[2]) * iw;
            dst[dstIndex + 2 * k + 1] = (v[3] * x + v[4] * y + v[5]) * iw;
        }
    }

    public void mapPoints(float[] dst, float[] src) {
        if (dst.length != src.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        mapPoints(dst, 0, src, 0, dst.length >> 1);
    }

    public void mapPoints(float[] pts) {
        mapPoints(pts, 0, pts, 0, pts.length >> 1);
    }

    public void mapVectors(float[] dst, int dstIndex, float[] src, int srcIndex, int vectorCount) {
        float[] v = mValues;
        if (!isAffine()) {
            // Skia: map each vector as a point and subtract the mapped origin.
            float iw0 = v[8] == 0 ? 0 : 1 / v[8];
            float ox = v[2] * iw0, oy = v[5] * iw0;
            mapPoints(dst, dstIndex, src, srcIndex, vectorCount);
            for (int k = 0; k < vectorCount; k++) {
                dst[dstIndex + 2 * k] -= ox;
                dst[dstIndex + 2 * k + 1] -= oy;
            }
            return;
        }
        for (int k = 0; k < vectorCount; k++) {
            float x = src[srcIndex + 2 * k], y = src[srcIndex + 2 * k + 1];
            dst[dstIndex + 2 * k] = v[0] * x + v[1] * y;
            dst[dstIndex + 2 * k + 1] = v[3] * x + v[4] * y;
        }
    }

    public void mapVectors(float[] dst, float[] src) {
        if (dst.length != src.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        mapVectors(dst, 0, src, 0, dst.length >> 1);
    }

    public void mapVectors(float[] vecs) {
        mapVectors(vecs, 0, vecs, 0, vecs.length >> 1);
    }

    public boolean mapRect(RectF dst, RectF src) {
        // The four corners as mapPoints maps them, without an array for them: views map a
        // rect per invalidate and per hit test.
        final float[] v = mValues;
        final float l = src.left, t = src.top, r = src.right, b = src.bottom;
        float w = v[6] * l + v[7] * t + v[8];
        float iw = w == 0 ? 0 : 1 / w;
        final float x0 = (v[0] * l + v[1] * t + v[2]) * iw;
        final float y0 = (v[3] * l + v[4] * t + v[5]) * iw;
        w = v[6] * r + v[7] * t + v[8];
        iw = w == 0 ? 0 : 1 / w;
        final float x1 = (v[0] * r + v[1] * t + v[2]) * iw;
        final float y1 = (v[3] * r + v[4] * t + v[5]) * iw;
        w = v[6] * r + v[7] * b + v[8];
        iw = w == 0 ? 0 : 1 / w;
        final float x2 = (v[0] * r + v[1] * b + v[2]) * iw;
        final float y2 = (v[3] * r + v[4] * b + v[5]) * iw;
        w = v[6] * l + v[7] * b + v[8];
        iw = w == 0 ? 0 : 1 / w;
        final float x3 = (v[0] * l + v[1] * b + v[2]) * iw;
        final float y3 = (v[3] * l + v[4] * b + v[5]) * iw;
        dst.left = Math.min(Math.min(x0, x1), Math.min(x2, x3));
        dst.top = Math.min(Math.min(y0, y1), Math.min(y2, y3));
        dst.right = Math.max(Math.max(x0, x1), Math.max(x2, x3));
        dst.bottom = Math.max(Math.max(y0, y1), Math.max(y2, y3));
        return rectStaysRect();
    }

    public boolean mapRect(RectF rect) {
        return mapRect(rect, rect);
    }

    public float mapRadius(float radius) {
        float[] vec = {radius, 0, 0, radius};
        mapVectors(vec);
        double d0 = Math.hypot(vec[0], vec[1]);
        double d1 = Math.hypot(vec[2], vec[3]);
        return (float) Math.sqrt(d0 * d1);
    }

    // ---- Object ----

    public String toShortString() {
        float[] v = mValues;
        return "[" + v[0] + ", " + v[1] + ", " + v[2] + "][" + v[3] + ", " + v[4] + ", " + v[5]
                + "][" + v[6] + ", " + v[7] + ", " + v[8] + "]";
    }

    public final void dump(java.io.PrintWriter pw) {
        pw.print(toShortString());
    }

    @Override
    public String toString() {
        return "Matrix{" + toShortString() + "}";
    }

    /** Element-wise float comparison, as SkMatrix's {@code ==} (so 0 equals -0). */
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Matrix m)) {
            return false;
        }
        for (int i = 0; i < 9; i++) {
            if (mValues[i] != m.mValues[i]) {
                return false;
            }
        }
        return true;
    }

    /** Constant, as AOSP: {@link #equals} treats 0 and -0 alike. */
    @Override
    public int hashCode() {
        return 44;
    }

    // ---- internals ----

    /** Skia's {@code SkScalarSinSnapToZero}: exact 0 for right angles. */
    private static float snapToZero(float v) {
        return Math.abs(v) <= 1f / (1 << 12) ? 0 : v;
    }

    private void load(float a, float b, float c, float d, float e, float f) {
        float[] v = mValues;
        v[0] = a;
        v[1] = b;
        v[2] = c;
        v[3] = d;
        v[4] = e;
        v[5] = f;
        v[6] = 0;
        v[7] = 0;
        v[8] = 1;
    }

    private boolean pre(float a, float b, float c, float d, float e, float f) {
        float[] t = tmp();
        t[0] = a; t[1] = b; t[2] = c; t[3] = d; t[4] = e; t[5] = f; t[6] = 0; t[7] = 0; t[8] = 1;
        multiply(mValues, t, mValues);
        return true;
    }

    private boolean post(float a, float b, float c, float d, float e, float f) {
        float[] t = tmp();
        t[0] = a; t[1] = b; t[2] = c; t[3] = d; t[4] = e; t[5] = f; t[6] = 0; t[7] = 0; t[8] = 1;
        multiply(t, mValues, mValues);
        return true;
    }

    /** {@code out = a * b}; {@code out} may alias either input. */
    static void multiply(float[] a, float[] b, float[] out) {
        float o0 = a[0] * b[0] + a[1] * b[3] + a[2] * b[6];
        float o1 = a[0] * b[1] + a[1] * b[4] + a[2] * b[7];
        float o2 = a[0] * b[2] + a[1] * b[5] + a[2] * b[8];
        float o3 = a[3] * b[0] + a[4] * b[3] + a[5] * b[6];
        float o4 = a[3] * b[1] + a[4] * b[4] + a[5] * b[7];
        float o5 = a[3] * b[2] + a[4] * b[5] + a[5] * b[8];
        float o6 = a[6] * b[0] + a[7] * b[3] + a[8] * b[6];
        float o7 = a[6] * b[1] + a[7] * b[4] + a[8] * b[7];
        float o8 = a[6] * b[2] + a[7] * b[5] + a[8] * b[8];
        out[0] = o0; out[1] = o1; out[2] = o2;
        out[3] = o3; out[4] = o4; out[5] = o5;
        out[6] = o6; out[7] = o7; out[8] = o8;
    }

    public enum ScaleToFit {
        FILL, START, CENTER, END
    }

    /**
     * Skia's {@code setRectToRect}: an empty source resets and returns false, an empty
     * destination yields a zero scale.
     */
    public boolean setRectToRect(RectF src, RectF dst, ScaleToFit stf) {
        if (dst == null || src == null) {
            throw new NullPointerException();
        }
        if (src.isEmpty()) {
            reset();
            return false;
        }
        if (dst.isEmpty()) {
            load(0, 0, 0, 0, 0, 0);
            return true;
        }
        float sx = dst.width() / src.width();
        float sy = dst.height() / src.height();
        boolean xLarger = false;
        if (stf != ScaleToFit.FILL) {
            if (sx > sy) {
                xLarger = true;
                sx = sy;
            } else {
                sy = sx;
            }
        }
        float tx = dst.left - src.left * sx;
        float ty = dst.top - src.top * sy;
        if (stf == ScaleToFit.CENTER || stf == ScaleToFit.END) {
            float diff = xLarger ? dst.width() - src.width() * sy
                    : dst.height() - src.height() * sy;
            if (stf == ScaleToFit.CENTER) {
                diff = diff / 2;
            }
            if (xLarger) {
                tx += diff;
            } else {
                ty += diff;
            }
        }
        load(sx, 0, tx, 0, sy, ty);
        return true;
    }

    /** Skia's {@code setPolyToPoly} for 0 to 4 points; on failure the matrix is unchanged. */
    public boolean setPolyToPoly(float[] src, int srcIndex, float[] dst, int dstIndex,
            int pointCount) {
        if (pointCount > 4) {
            throw new IllegalArgumentException();
        }
        if ((srcIndex | dstIndex | pointCount) < 0 || srcIndex + pointCount * 2 > src.length
                || dstIndex + pointCount * 2 > dst.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        if (pointCount == 0) {
            reset();
            return true;
        }
        if (pointCount == 1) {
            setTranslate(dst[dstIndex] - src[srcIndex], dst[dstIndex + 1] - src[srcIndex + 1]);
            return true;
        }
        float[] from = new float[9];
        float[] to = new float[9];
        if (!polyProc(src, srcIndex, pointCount, from)) {
            return false;
        }
        Matrix inverse = new Matrix();
        System.arraycopy(from, 0, inverse.mValues, 0, 9);
        if (!inverse.invert(inverse) || !polyProc(dst, dstIndex, pointCount, to)) {
            return false;
        }
        multiply(to, inverse.mValues, mValues);
        return true;
    }

    /** The map from the unit square (or triangle, or segment) to {@code count} points. */
    private static boolean polyProc(float[] p, int i, int count, float[] m) {
        float x0p = p[i], y0p = p[i + 1], x1p = p[i + 2], y1p = p[i + 3];
        m[MTRANS_X] = x0p;
        m[MTRANS_Y] = y0p;
        m[MPERSP_2] = 1;
        if (count == 2) {
            m[MSCALE_X] = y1p - y0p;
            m[MSKEW_Y] = x0p - x1p;
            m[MSKEW_X] = x1p - x0p;
            m[MSCALE_Y] = y1p - y0p;
            m[MPERSP_0] = 0;
            m[MPERSP_1] = 0;
            return true;
        }
        float x2p = p[i + 4], y2p = p[i + 5];
        if (count == 3) {
            m[MSCALE_X] = x2p - x0p;
            m[MSKEW_Y] = y2p - y0p;
            m[MSKEW_X] = x1p - x0p;
            m[MSCALE_Y] = y1p - y0p;
            m[MPERSP_0] = 0;
            m[MPERSP_1] = 0;
            return true;
        }
        float x3p = p[i + 6], y3p = p[i + 7];
        float x0 = x2p - x0p, y0 = y2p - y0p;
        float x1 = x2p - x1p, y1 = y2p - y1p;
        float x2 = x2p - x3p, y2 = y2p - y3p;
        float a1, a2;
        if (x2 > 0 ? y2 > 0 ? x2 > y2 : x2 > -y2 : y2 > 0 ? -x2 > y2 : x2 < y2) {
            float denom = x1 * y2 / x2 - y1;
            if (denom * denom == 0) {
                return false;
            }
            a1 = (((x0 - x1) * y2 / x2) - y0 + y1) / denom;
        } else {
            float denom = x1 - y1 * x2 / y2;
            if (denom * denom == 0) {
                return false;
            }
            a1 = (x0 - x1 - (y0 - y1) * x2 / y2) / denom;
        }
        if (x1 > 0 ? y1 > 0 ? x1 > y1 : x1 > -y1 : y1 > 0 ? -x1 > y1 : x1 < y1) {
            float denom = y2 - x2 * y1 / x1;
            if (denom * denom == 0) {
                return false;
            }
            a2 = (y0 - y2 - (x0 - x2) * y1 / x1) / denom;
        } else {
            float denom = y2 * x1 / y1 - x2;
            if (denom * denom == 0) {
                return false;
            }
            a2 = ((y0 - y2) * x1 / y1 - x0 + x2) / denom;
        }
        m[MSCALE_X] = a2 * x3p + x3p - x0p;
        m[MSKEW_Y] = a2 * y3p + y3p - y0p;
        m[MPERSP_0] = a2;
        m[MSKEW_X] = a1 * x1p + x1p - x0p;
        m[MSCALE_Y] = a1 * y1p + y1p - y0p;
        m[MPERSP_1] = a1;
        return true;
    }
}
