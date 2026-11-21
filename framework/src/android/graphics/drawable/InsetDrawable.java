/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/InsetDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.TypedValue;

/**
 * {@code <inset>}: draws its child inside its bounds shrunk by insets, each a dimension or a
 * fraction of the bounds; the insets add to the child's padding and intrinsic size.
 */
public class InsetDrawable extends DrawableWrapper {
    private static final int[] ATTRS = {
        android.R.attr.inset,
        android.R.attr.insetLeft,
        android.R.attr.insetRight,
        android.R.attr.insetTop,
        android.R.attr.insetBottom,
    };

    private final Rect mTmpRect = new Rect();
    private InsetState mState;

    InsetDrawable() {
        this(new InsetState(null, null), null);
    }

    public InsetDrawable(Drawable drawable, int inset) {
        this(drawable, inset, inset, inset, inset);
    }

    public InsetDrawable(Drawable drawable, float inset) {
        this(drawable, inset, inset, inset, inset);
    }

    public InsetDrawable(Drawable drawable, int insetLeft, int insetTop, int insetRight,
            int insetBottom) {
        this(new InsetState(null, null), null);
        mState.mInsetLeft = new InsetValue(0f, insetLeft);
        mState.mInsetTop = new InsetValue(0f, insetTop);
        mState.mInsetRight = new InsetValue(0f, insetRight);
        mState.mInsetBottom = new InsetValue(0f, insetBottom);
        setDrawable(drawable);
    }

    public InsetDrawable(Drawable drawable, float insetLeftFraction, float insetTopFraction,
            float insetRightFraction, float insetBottomFraction) {
        this(new InsetState(null, null), null);
        mState.mInsetLeft = new InsetValue(insetLeftFraction, 0);
        mState.mInsetTop = new InsetValue(insetTopFraction, 0);
        mState.mInsetRight = new InsetValue(insetRightFraction, 0);
        mState.mInsetBottom = new InsetValue(insetBottomFraction, 0);
        setDrawable(drawable);
    }

    private InsetDrawable(InsetState state, Resources res) {
        super(state, res);
        mState = state;
    }

    @Override
    void inflateAttributes(Resources r, Resources.Theme theme, AttributeSet attrs) {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final InsetState state = mState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        if (a.hasValue(0)) {
            final InsetValue inset = getInset(a, 0, new InsetValue());
            state.mInsetLeft = inset;
            state.mInsetTop = inset;
            state.mInsetRight = inset;
            state.mInsetBottom = inset;
        }
        state.mInsetLeft = getInset(a, 1, state.mInsetLeft);
        state.mInsetRight = getInset(a, 2, state.mInsetRight);
        state.mInsetTop = getInset(a, 3, state.mInsetTop);
        state.mInsetBottom = getInset(a, 4, state.mInsetBottom);
        a.recycle();
    }

    private static InsetValue getInset(TypedArray a, int index, InsetValue defaultValue) {
        if (a.hasValue(index)) {
            TypedValue tv = a.peekValue(index);
            if (tv.type == TypedValue.TYPE_FRACTION) {
                float f = tv.getFraction(1.0f, 1.0f);
                if (f >= 1f) {
                    throw new IllegalStateException("Fraction cannot be larger than 1");
                }
                return new InsetValue(f, 0);
            }
            int dimension = a.getDimensionPixelOffset(index, 0);
            if (dimension != 0) {
                return new InsetValue(0, dimension);
            }
        }
        return defaultValue;
    }

    private void getInsets(Rect out) {
        final Rect b = getBounds();
        out.left = mState.mInsetLeft.getDimension(b.width());
        out.right = mState.mInsetRight.getDimension(b.width());
        out.top = mState.mInsetTop.getDimension(b.height());
        out.bottom = mState.mInsetBottom.getDimension(b.height());
    }

    @Override
    public boolean getPadding(Rect padding) {
        final boolean pad = super.getPadding(padding);
        getInsets(mTmpRect);
        padding.left += mTmpRect.left;
        padding.right += mTmpRect.right;
        padding.top += mTmpRect.top;
        padding.bottom += mTmpRect.bottom;
        return pad || (mTmpRect.left | mTmpRect.right | mTmpRect.top | mTmpRect.bottom) != 0;
    }

    @Override
    public Insets getOpticalInsets() {
        final Insets contentInsets = super.getOpticalInsets();
        getInsets(mTmpRect);
        return Insets.of(contentInsets.left + mTmpRect.left, contentInsets.top + mTmpRect.top,
                contentInsets.right + mTmpRect.right, contentInsets.bottom + mTmpRect.bottom);
    }

    @Override
    public int getOpacity() {
        final InsetState state = mState;
        final int opacity = getDrawable() != null ? getDrawable().getOpacity()
                : PixelFormat.TRANSPARENT;
        getInsets(mTmpRect);
        if (opacity == PixelFormat.OPAQUE
                && (mTmpRect.left > 0 || mTmpRect.top > 0 || mTmpRect.right > 0
                        || mTmpRect.bottom > 0)) {
            return PixelFormat.TRANSLUCENT;
        }
        return opacity;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        final Rect r = mTmpRect;
        r.set(bounds);
        r.left += mState.mInsetLeft.getDimension(bounds.width());
        r.top += mState.mInsetTop.getDimension(bounds.height());
        r.right -= mState.mInsetRight.getDimension(bounds.width());
        r.bottom -= mState.mInsetBottom.getDimension(bounds.height());
        super.onBoundsChange(r);
    }

    @Override
    public int getIntrinsicWidth() {
        final int childWidth = getDrawable() != null ? getDrawable().getIntrinsicWidth() : -1;
        final float fraction = mState.mInsetLeft.mFraction + mState.mInsetRight.mFraction;
        if (childWidth < 0 || fraction >= 1) {
            return -1;
        }
        return (int) (childWidth / (1 - fraction)) + mState.mInsetLeft.mDimension
                + mState.mInsetRight.mDimension;
    }

    @Override
    public int getIntrinsicHeight() {
        final int childHeight = getDrawable() != null ? getDrawable().getIntrinsicHeight() : -1;
        final float fraction = mState.mInsetTop.mFraction + mState.mInsetBottom.mFraction;
        if (childHeight < 0 || fraction >= 1) {
            return -1;
        }
        return (int) (childHeight / (1 - fraction)) + mState.mInsetTop.mDimension
                + mState.mInsetBottom.mDimension;
    }

    @Override
    DrawableWrapperState mutateConstantState() {
        mState = new InsetState(mState, null);
        return mState;
    }

    /** A fraction of the bounds plus a pixel dimension. */
    static final class InsetValue implements Cloneable {
        final float mFraction;
        int mDimension;

        InsetValue() {
            this(0f, 0);
        }

        InsetValue(float fraction, int dimension) {
            mFraction = fraction;
            mDimension = dimension;
        }

        int getDimension(int boundSize) {
            return (int) (boundSize * mFraction) + mDimension;
        }
    }

    static final class InsetState extends DrawableWrapper.DrawableWrapperState {
        InsetValue mInsetLeft;
        InsetValue mInsetTop;
        InsetValue mInsetRight;
        InsetValue mInsetBottom;

        InsetState(InsetState orig, Resources res) {
            super(orig, res);
            if (orig != null) {
                mInsetLeft = orig.mInsetLeft;
                mInsetTop = orig.mInsetTop;
                mInsetRight = orig.mInsetRight;
                mInsetBottom = orig.mInsetBottom;
            } else {
                mInsetLeft = new InsetValue();
                mInsetTop = new InsetValue();
                mInsetRight = new InsetValue();
                mInsetBottom = new InsetValue();
            }
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new InsetDrawable(new InsetState(this, res), res);
        }
    }
}
