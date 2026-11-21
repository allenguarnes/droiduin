package android.graphics;

import java.util.Arrays;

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
    private final float[] mTmp = new float[9];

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
        setSinCos((float) Math.sin(r), (float) Math.cos(r), px, py);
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
        float[] o = mTmp;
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

    // ponytail: vectors ignore perspective; Skia subtracts the mapped origin.
    public void mapVectors(float[] dst, int dstIndex, float[] src, int srcIndex, int vectorCount) {
        float[] v = mValues;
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
        float[] p = {src.left, src.top, src.right, src.top, src.right, src.bottom, src.left,
            src.bottom};
        mapPoints(p);
        dst.left = Math.min(Math.min(p[0], p[2]), Math.min(p[4], p[6]));
        dst.top = Math.min(Math.min(p[1], p[3]), Math.min(p[5], p[7]));
        dst.right = Math.max(Math.max(p[0], p[2]), Math.max(p[4], p[6]));
        dst.bottom = Math.max(Math.max(p[1], p[3]), Math.max(p[5], p[7]));
        return rectStaysRect();
    }

    public boolean mapRect(RectF rect) {
        return mapRect(rect, rect);
    }

    public float mapRadius(float radius) {
        float[] v = mValues;
        double d0 = Math.hypot(v[0] * radius, v[3] * radius);
        double d1 = Math.hypot(v[1] * radius, v[4] * radius);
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

    @Override
    public boolean equals(Object o) {
        return o instanceof Matrix m && Arrays.equals(mValues, m.mValues);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(mValues);
    }

    // ---- internals ----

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
        float[] t = mTmp;
        t[0] = a; t[1] = b; t[2] = c; t[3] = d; t[4] = e; t[5] = f; t[6] = 0; t[7] = 0; t[8] = 1;
        multiply(mValues, t, mValues);
        return true;
    }

    private boolean post(float a, float b, float c, float d, float e, float f) {
        float[] t = mTmp;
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

    // Not implemented yet.
    public boolean setPolyToPoly(float[] p0, int p1, float[] p2, int p3, int p4) {
        throw new droiduin.NotImplemented("android.graphics.Matrix#setPolyToPoly(float[],int,float[],int,int)");
    }
    public boolean setRectToRect(android.graphics.RectF p0, android.graphics.RectF p1, android.graphics.Matrix.ScaleToFit p2) {
        throw new droiduin.NotImplemented("android.graphics.Matrix#setRectToRect(android.graphics.RectF,android.graphics.RectF,android.graphics.Matrix.ScaleToFit)");
    }
}
