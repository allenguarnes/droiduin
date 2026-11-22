/*
 * Copyright (C) 2006 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/view/animation/Transformation.java @ android-15.0.0_r36

package android.view.animation;

import android.graphics.Matrix;

/**
 * Defines the transformation to be applied at one point in time of an Animation: a matrix and
 * an alpha. The hidden clip rect and insets (window animations only) are left out.
 */
public class Transformation {
    /** Indicates a transformation that has no effect (alpha = 1 and identity matrix.) */
    public static final int TYPE_IDENTITY = 0x0;
    /** Indicates a transformation that applies an alpha only (uses an identity matrix.) */
    public static final int TYPE_ALPHA = 0x1;
    /** Indicates a transformation that applies a matrix only (alpha = 1.) */
    public static final int TYPE_MATRIX = 0x2;
    /** Indicates a transformation that applies an alpha and a matrix. */
    public static final int TYPE_BOTH = TYPE_ALPHA | TYPE_MATRIX;

    protected Matrix mMatrix;
    protected float mAlpha;
    protected int mTransformationType;

    /** Creates a new transformation with alpha = 1 and the identity matrix. */
    public Transformation() {
        clear();
    }

    /**
     * Reset the transformation to a state that leaves the object being animated in an
     * unmodified state. The transformation type is {@link #TYPE_BOTH} by default.
     */
    public void clear() {
        if (mMatrix == null) {
            mMatrix = new Matrix();
        } else {
            mMatrix.reset();
        }
        mAlpha = 1.0f;
        mTransformationType = TYPE_BOTH;
    }

    public int getTransformationType() {
        return mTransformationType;
    }

    public void setTransformationType(int transformationType) {
        mTransformationType = transformationType;
    }

    /** Clones the specified transformation. */
    public void set(Transformation t) {
        mAlpha = t.getAlpha();
        mMatrix.set(t.getMatrix());
        mTransformationType = t.getTransformationType();
    }

    /**
     * Apply this Transformation to an existing Transformation, e.g. apply a scale effect to
     * something that has already been rotated.
     */
    public void compose(Transformation t) {
        mAlpha *= t.getAlpha();
        mMatrix.preConcat(t.getMatrix());
    }

    /**
     * Like {@link #compose(Transformation)} but does this.postConcat(t) of the transformation
     * matrix.
     */
    @droiduin.Internal
    public void postCompose(Transformation t) {
        mAlpha *= t.getAlpha();
        mMatrix.postConcat(t.getMatrix());
    }

    public Matrix getMatrix() {
        return mMatrix;
    }

    public void setAlpha(float alpha) {
        mAlpha = alpha;
    }

    public float getAlpha() {
        return mAlpha;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(64);
        sb.append("Transformation");
        toShortString(sb);
        return sb.toString();
    }

    /** Return a string representation of the transformation in a compact form. */
    public String toShortString() {
        StringBuilder sb = new StringBuilder(64);
        toShortString(sb);
        return sb.toString();
    }

    private void toShortString(StringBuilder sb) {
        sb.append("{alpha=").append(mAlpha);
        sb.append(" matrix=").append(mMatrix.toShortString());
        sb.append('}');
    }
}
