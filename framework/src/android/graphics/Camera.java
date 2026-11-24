/*
 * Copyright 2006 The Android Open Source Project
 *
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */
// Derived from AOSP external/skia/src/utils/SkCamera.cpp @ android-15.0.0_r36

package android.graphics;

/**
 * A 3D view (Skia's {@code Sk3DView}, which AOSP wraps natively) ported to Java: a stack of
 * 4x4 transforms seen through a camera 8 inches (576 pt) in front of the canvas, mapped to the
 * 2D perspective matrix it projects to. The math, including its quirks ({@link #dotWithNormal}'s
 * cross product), is Skia's.
 */
public class Camera {
    /** Row-major 4x4 transform per save level; {@code mDepth} is the current one. */
    private float[] mStack = new float[16 * 4];
    private int mDepth;
    private float mLocX, mLocY, mLocZ = -576;
    private float mObsZ = -576;

    public Camera() {
        mStack[0] = mStack[5] = mStack[10] = mStack[15] = 1;
    }

    public void save() {
        int at = 16 * mDepth;
        if (at + 32 > mStack.length) {
            mStack = java.util.Arrays.copyOf(mStack, mStack.length * 2);
        }
        System.arraycopy(mStack, at, mStack, at + 16, 16);
        mDepth++;
    }

    /** Like Skia, restoring past the initial state is a no-op. */
    public void restore() {
        if (mDepth > 0) {
            mDepth--;
        }
    }

    public void translate(float x, float y, float z) {
        float[] m = mStack;
        int o = 16 * mDepth;
        for (int r = 0; r < 4; r++) {
            int row = o + 4 * r;
            m[row + 3] += m[row] * x + m[row + 1] * y + m[row + 2] * z;
        }
    }

    public void rotateX(float deg) {
        rotate(1, 0, 0, deg);
    }

    public void rotateY(float deg) {
        rotate(0, -1, 0, deg);
    }

    public void rotateZ(float deg) {
        rotate(0, 0, 1, deg);
    }

    public void rotate(float x, float y, float z) {
        rotateX(x);
        rotateY(y);
        rotateZ(z);
    }

    /** Pre-concatenates the rotation about the unit {@code axis} (SkM44::Rotate). */
    private void rotate(float x, float y, float z, float deg) {
        double rad = deg * Math.PI / 180;
        float s = snap((float) Math.sin(rad));
        float c = snap((float) Math.cos(rad));
        float t = 1 - c;
        float[] r = {
            t * x * x + c, t * x * y - s * z, t * x * z + s * y,
            t * x * y + s * z, t * y * y + c, t * y * z - s * x,
            t * x * z - s * y, t * y * z + s * x, t * z * z + c,
        };
        float[] m = mStack;
        int o = 16 * mDepth;
        for (int row = 0; row < 4; row++) {
            int at = o + 4 * row;
            float a = m[at], b = m[at + 1], d = m[at + 2];
            for (int col = 0; col < 3; col++) {
                m[at + col] = a * r[col] + b * r[3 + col] + d * r[6 + col];
            }
        }
    }

    /** SkScalarSinSnapToZero / CosSnapToZero. */
    private static float snap(float v) {
        return Math.abs(v) <= 1f / (1 << 12) ? 0 : v;
    }

    public float getLocationX() {
        return mLocX / 72;
    }

    public float getLocationY() {
        return mLocY / 72;
    }

    public float getLocationZ() {
        return mLocZ / 72;
    }

    /** The location is in inches (72 pt each), as Android's. */
    public void setLocation(float x, float y, float z) {
        mLocX = x * 72;
        mLocY = y * 72;
        mLocZ = z * 72;
        mObsZ = mLocZ;
    }

    public float dotWithNormal(float dx, float dy, float dz) {
        float[] m = mStack;
        int o = 16 * mDepth;
        // The patch's U = M * (1, 0, 0) and V = M * (0, -1, 0).
        float ux = m[o], uy = m[o + 4], uz = m[o + 8];
        float vx = -m[o + 1], vy = -m[o + 5], vz = -m[o + 9];
        float cx = uy * vz - uz * vy;
        float cy = uz * vx - ux * vy;
        float cz = ux * vy - uy * vx;
        return cx * dx + cy * dy + cz * dz;
    }

    public void getMatrix(Matrix matrix) {
        if (matrix != null) {
            float[] v = new float[9];
            toMatrix(v);
            matrix.setValues(v);
        }
    }

    public void applyToCanvas(Canvas canvas) {
        Matrix matrix = new Matrix();
        getMatrix(matrix);
        canvas.concat(matrix);
    }

    /** SkCamera3D::patchToMatrix of the current transform's patch, in Android matrix order. */
    private void toMatrix(float[] out) {
        // Camera orientation (doUpdate): axis (0, 0, 1), zenith (0, -1, 0), cross = axis x
        // zenith = (1, 0, 0); the observer sits at (0, 0, mObsZ).
        float z = mObsZ;
        float[] o = {-z, 0, 0, 0, z, 0, 0, 0, 1};
        float[] m = mStack;
        int at = 16 * mDepth;
        float[] patch = {
            m[at], m[at + 4], m[at + 8],
            -m[at + 1], -m[at + 5], -m[at + 9],
            m[at + 3] - mLocX, m[at + 7] - mLocY, m[at + 11] - mLocZ,
        };
        float dot = patch[6] * o[6] + patch[7] * o[7] + patch[8] * o[8];
        for (int k = 0; k < 3; k++) {
            float px = patch[3 * k], py = patch[3 * k + 1], pz = patch[3 * k + 2];
            // Column k of [U V diff] through the orientation rows.
            float r0 = (px * o[0] + py * o[1] + pz * o[2]) / dot;
            float r1 = (px * o[3] + py * o[4] + pz * o[5]) / dot;
            float r2 = (px * o[6] + py * o[7] + pz * o[8]) / dot;
            out[k] = r0;
            out[3 + k] = r1;
            out[6 + k] = r2;
        }
        out[8] = 1;
    }
}
