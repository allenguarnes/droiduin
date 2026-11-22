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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/DrawableContainer.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;

/**
 * Shows one of several child drawables. Each instance owns its container state (children are
 * cloned from their constant states when a container is created from another's state), as
 * AOSP. Enter/exit fades are stored but not animated: switching is immediate.
 */
public class DrawableContainer extends Drawable implements Drawable.Callback {
    private DrawableContainerState mDrawableContainerState;
    private Rect mHotspotBounds;
    private Drawable mCurrDrawable;
    private int mAlpha = 0xFF;
    private boolean mHasAlpha;
    private int mCurIndex = -1;
    private boolean mMutated;

    public DrawableContainer() {
    }

    @Override
    public void draw(Canvas canvas) {
        if (mCurrDrawable != null) {
            mCurrDrawable.draw(canvas);
        }
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations()
                | mDrawableContainerState.getChangingConfigurations();
    }

    @Override
    public boolean getPadding(Rect padding) {
        final Rect r = mDrawableContainerState.getConstantPadding();
        boolean result;
        if (r != null) {
            padding.set(r);
            result = (r.left | r.top | r.bottom | r.right) != 0;
        } else if (mCurrDrawable != null) {
            result = mCurrDrawable.getPadding(padding);
        } else {
            result = super.getPadding(padding);
        }
        return result;
    }

    @Override
    public void setAlpha(int alpha) {
        if (!mHasAlpha || mAlpha != alpha) {
            mHasAlpha = true;
            mAlpha = alpha;
            if (mCurrDrawable != null) {
                mCurrDrawable.setAlpha(alpha);
            }
        }
    }

    @Override
    public int getAlpha() {
        return mAlpha;
    }

    @Override
    public void setDither(boolean dither) {
        if (mDrawableContainerState.mDither != dither) {
            mDrawableContainerState.mDither = dither;
            if (mCurrDrawable != null) {
                mCurrDrawable.setDither(dither);
            }
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        final DrawableContainerState state = mDrawableContainerState;
        state.mHasColorFilter = true;
        if (state.mColorFilter != colorFilter) {
            state.mColorFilter = colorFilter;
            if (mCurrDrawable != null) {
                mCurrDrawable.setColorFilter(colorFilter);
            }
        }
    }

    @Override
    public void setTintList(android.content.res.ColorStateList tint) {
        final DrawableContainerState state = mDrawableContainerState;
        state.mHasTintList = true;
        if (state.mTintList != tint) {
            state.mTintList = tint;
            if (mCurrDrawable != null) {
                mCurrDrawable.setTintList(tint);
            }
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        final DrawableContainerState state = mDrawableContainerState;
        state.mHasTintMode = true;
        if (state.mBlendMode != blendMode) {
            state.mBlendMode = blendMode;
            if (mCurrDrawable != null) {
                mCurrDrawable.setTintBlendMode(blendMode);
            }
        }
    }

    public void setEnterFadeDuration(int ms) {
        mDrawableContainerState.mEnterFadeDuration = ms;
    }

    public void setExitFadeDuration(int ms) {
        mDrawableContainerState.mExitFadeDuration = ms;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        if (mCurrDrawable != null) {
            mCurrDrawable.setBounds(bounds);
        }
    }

    @Override
    public boolean isStateful() {
        return mDrawableContainerState.isStateful();
    }

    @Override
    public boolean hasFocusStateSpecified() {
        return mCurrDrawable != null && mCurrDrawable.hasFocusStateSpecified();
    }

    @Override
    public void jumpToCurrentState() {
        if (mCurrDrawable != null) {
            mCurrDrawable.jumpToCurrentState();
        }
    }

    @Override
    public void setHotspot(float x, float y) {
        if (mCurrDrawable != null) {
            mCurrDrawable.setHotspot(x, y);
        }
    }

    @Override
    public void setHotspotBounds(int left, int top, int right, int bottom) {
        if (mHotspotBounds == null) {
            mHotspotBounds = new Rect(left, top, right, bottom);
        } else {
            mHotspotBounds.set(left, top, right, bottom);
        }
        if (mCurrDrawable != null) {
            mCurrDrawable.setHotspotBounds(left, top, right, bottom);
        }
    }

    @Override
    public void getHotspotBounds(Rect outRect) {
        if (mHotspotBounds != null) {
            outRect.set(mHotspotBounds);
        } else {
            super.getHotspotBounds(outRect);
        }
    }

    @Override
    protected boolean onStateChange(int[] state) {
        return mCurrDrawable != null && mCurrDrawable.setState(state);
    }

    @Override
    protected boolean onLevelChange(int level) {
        return mCurrDrawable != null && mCurrDrawable.setLevel(level);
    }

    @Override
    public int getIntrinsicWidth() {
        if (mDrawableContainerState.isConstantSize()) {
            return mDrawableContainerState.getConstantWidth();
        }
        return mCurrDrawable != null ? mCurrDrawable.getIntrinsicWidth() : -1;
    }

    @Override
    public int getIntrinsicHeight() {
        if (mDrawableContainerState.isConstantSize()) {
            return mDrawableContainerState.getConstantHeight();
        }
        return mCurrDrawable != null ? mCurrDrawable.getIntrinsicHeight() : -1;
    }

    @Override
    public int getMinimumWidth() {
        if (mDrawableContainerState.isConstantSize()) {
            return mDrawableContainerState.getConstantMinimumWidth();
        }
        return mCurrDrawable != null ? mCurrDrawable.getMinimumWidth() : 0;
    }

    @Override
    public int getMinimumHeight() {
        if (mDrawableContainerState.isConstantSize()) {
            return mDrawableContainerState.getConstantMinimumHeight();
        }
        return mCurrDrawable != null ? mCurrDrawable.getMinimumHeight() : 0;
    }

    @Override
    public void invalidateDrawable(Drawable who) {
        if (who == mCurrDrawable && getCallback() != null) {
            getCallback().invalidateDrawable(this);
        }
    }

    @Override
    public void scheduleDrawable(Drawable who, Runnable what, long when) {
        if (who == mCurrDrawable && getCallback() != null) {
            getCallback().scheduleDrawable(this, what, when);
        }
    }

    @Override
    public void unscheduleDrawable(Drawable who, Runnable what) {
        if (who == mCurrDrawable && getCallback() != null) {
            getCallback().unscheduleDrawable(this, what);
        }
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (mCurrDrawable != null) {
            mCurrDrawable.setVisible(visible, restart);
        }
        return changed;
    }

    @Override
    public void getOutline(android.graphics.Outline outline) {
        if (mCurrDrawable != null) {
            mCurrDrawable.getOutline(outline);
        }
    }

    @Override
    public int getOpacity() {
        return mCurrDrawable == null || !mCurrDrawable.isVisible() ? PixelFormat.TRANSPARENT
                : mDrawableContainerState.getOpacity();
    }

    @Override
    public Drawable getCurrent() {
        return mCurrDrawable;
    }

    /** The index of the child shown, or -1; AOSP {@code @hide}. */
    int getCurrentIndex() {
        return mCurIndex;
    }

    /** Shows child {@code index}: the property animated by frame transitions; AOSP {@code @hide}. */
    @droiduin.Internal
    public void setCurrentIndex(int index) {
        selectDrawable(index);
    }

    /** Shows child {@code index} (or none for a negative index); false if already shown. */
    public boolean selectDrawable(int index) {
        if (index == mCurIndex) {
            return false;
        }
        if (mCurrDrawable != null) {
            mCurrDrawable.setVisible(false, false);
        }
        if (index >= 0 && index < mDrawableContainerState.mNumChildren) {
            final Drawable d = mDrawableContainerState.getChild(index);
            mCurrDrawable = d;
            mCurIndex = index;
            if (d != null) {
                initializeDrawableForDisplay(d);
            }
        } else {
            mCurrDrawable = null;
            mCurIndex = -1;
        }
        invalidateSelf();
        return true;
    }

    private void initializeDrawableForDisplay(Drawable d) {
        final DrawableContainerState s = mDrawableContainerState;
        if (mHasAlpha) {
            d.setAlpha(mAlpha);
        }
        if (s.mHasColorFilter) {
            d.setColorFilter(s.mColorFilter);
        } else {
            if (s.mHasTintList) {
                d.setTintList(s.mTintList);
            }
            if (s.mHasTintMode) {
                d.setTintBlendMode(s.mBlendMode);
            }
        }
        d.setVisible(isVisible(), true);
        d.setDither(s.mDither);
        d.setState(getState());
        d.setLevel(getLevel());
        d.setBounds(getBounds());
        d.setLayoutDirection(getLayoutDirection());
        if (mHotspotBounds != null) {
            d.setHotspotBounds(mHotspotBounds.left, mHotspotBounds.top, mHotspotBounds.right,
                    mHotspotBounds.bottom);
        }
        d.setCallback(this);
    }

    @Override
    public ConstantState getConstantState() {
        if (mDrawableContainerState.canConstantState()) {
            mDrawableContainerState.mChangingConfigurations = getChangingConfigurations();
            return mDrawableContainerState;
        }
        return null;
    }

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            final DrawableContainerState clone = cloneConstantState();
            clone.mutate();
            setConstantState(clone);
            mMutated = true;
        }
        return this;
    }

    /** A copy of this container's state for {@link #mutate}; subclasses copy their own. */
    DrawableContainerState cloneConstantState() {
        return mDrawableContainerState;
    }

    protected void setConstantState(DrawableContainerState state) {
        mDrawableContainerState = state;
        if (mCurIndex >= 0) {
            mCurrDrawable = state.getChild(mCurIndex);
            if (mCurrDrawable != null) {
                initializeDrawableForDisplay(mCurrDrawable);
            }
        }
    }

    /**
     * Children plus their constant geometry. A state created from another's ({@code orig})
     * holds new children from the original children's constant states.
     */
    public abstract static class DrawableContainerState extends ConstantState {
        final DrawableContainer mOwner;
        Resources mSourceRes;
        int mDensity;
        int mChangingConfigurations;
        int mChildrenChangingConfigurations;
        Drawable[] mDrawables;
        int mNumChildren;
        boolean mVariablePadding = false;
        boolean mCheckedPadding;
        Rect mConstantPadding;
        boolean mConstantSize = false;
        boolean mCheckedConstantSize;
        int mConstantWidth;
        int mConstantHeight;
        int mConstantMinimumWidth;
        int mConstantMinimumHeight;
        boolean mCheckedOpacity;
        int mOpacity;
        boolean mCheckedStateful;
        boolean mStateful;
        boolean mCheckedConstantState;
        boolean mCanConstantState;
        boolean mDither = true;
        boolean mMutated;
        int mEnterFadeDuration;
        int mExitFadeDuration;
        ColorFilter mColorFilter;
        boolean mHasColorFilter;
        android.content.res.ColorStateList mTintList;
        android.graphics.BlendMode mBlendMode;
        boolean mHasTintList;
        boolean mHasTintMode;

        DrawableContainerState(DrawableContainerState orig, DrawableContainer owner,
                Resources res) {
            mOwner = owner;
            mSourceRes = res != null ? res : orig != null ? orig.mSourceRes : null;
            mDensity = resolveDensity(res, orig != null ? orig.mDensity : 0);
            if (orig != null) {
                mChangingConfigurations = orig.mChangingConfigurations;
                mChildrenChangingConfigurations = orig.mChildrenChangingConfigurations;
                mCheckedConstantState = true;
                mCanConstantState = true;
                mVariablePadding = orig.mVariablePadding;
                mConstantSize = orig.mConstantSize;
                mDither = orig.mDither;
                mMutated = orig.mMutated;
                mEnterFadeDuration = orig.mEnterFadeDuration;
                mExitFadeDuration = orig.mExitFadeDuration;
                mColorFilter = orig.mColorFilter;
                mHasColorFilter = orig.mHasColorFilter;
                mTintList = orig.mTintList;
                mBlendMode = orig.mBlendMode;
                mHasTintList = orig.mHasTintList;
                mHasTintMode = orig.mHasTintMode;
                if (orig.mDensity == mDensity) {
                    if (orig.mCheckedPadding) {
                        mConstantPadding = orig.mConstantPadding != null
                                ? new Rect(orig.mConstantPadding) : null;
                        mCheckedPadding = true;
                    }
                    if (orig.mCheckedConstantSize) {
                        mConstantWidth = orig.mConstantWidth;
                        mConstantHeight = orig.mConstantHeight;
                        mConstantMinimumWidth = orig.mConstantMinimumWidth;
                        mConstantMinimumHeight = orig.mConstantMinimumHeight;
                        mCheckedConstantSize = true;
                    }
                }
                if (orig.mCheckedOpacity) {
                    mOpacity = orig.mOpacity;
                    mCheckedOpacity = true;
                }
                if (orig.mCheckedStateful) {
                    mStateful = orig.mStateful;
                    mCheckedStateful = true;
                }
                mDrawables = new Drawable[orig.mDrawables.length];
                mNumChildren = orig.mNumChildren;
                for (int i = 0; i < mNumChildren; i++) {
                    final Drawable od = orig.mDrawables[i];
                    final ConstantState cs = od != null ? od.getConstantState() : null;
                    mDrawables[i] = cs != null ? prepareDrawable(cs.newDrawable(res)) : od;
                }
            } else {
                mDrawables = new Drawable[10];
                mNumChildren = 0;
            }
        }

        DrawableContainerState() {
            this(null, null, null);
        }

        private Drawable prepareDrawable(Drawable child) {
            child.setLayoutDirection(mOwner != null ? mOwner.getLayoutDirection() : 0);
            child = child.mutate();
            child.setCallback(mOwner);
            return child;
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations | mChildrenChangingConfigurations;
        }

        public final int addChild(Drawable dr) {
            final int pos = mNumChildren;
            if (pos >= mDrawables.length) {
                growArray(pos, pos + 10);
            }
            dr.mutate();
            dr.setVisible(false, true);
            dr.setCallback(mOwner);
            mDrawables[pos] = dr;
            mNumChildren++;
            mChildrenChangingConfigurations |= dr.getChangingConfigurations();
            invalidateCache();
            mConstantPadding = null;
            mCheckedPadding = false;
            mCheckedConstantSize = false;
            mCheckedConstantState = false;
            return pos;
        }

        void invalidateCache() {
            mCheckedOpacity = false;
            mCheckedStateful = false;
        }

        public final int getChildCount() {
            return mNumChildren;
        }

        public final Drawable[] getChildren() {
            return mDrawables;
        }

        public final Drawable getChild(int index) {
            return mDrawables[index];
        }

        final void mutate() {
            for (int i = 0; i < mNumChildren; i++) {
                if (mDrawables[i] != null) {
                    mDrawables[i].mutate();
                }
            }
            mMutated = true;
        }

        public final void setVariablePadding(boolean variable) {
            mVariablePadding = variable;
        }

        /** The largest padding of all children, or null with variable padding. */
        public final Rect getConstantPadding() {
            if (mVariablePadding) {
                return null;
            }
            if (mConstantPadding != null || mCheckedPadding) {
                return mConstantPadding;
            }
            Rect r = null;
            final Rect t = new Rect();
            for (int i = 0; i < mNumChildren; i++) {
                if (mDrawables[i] != null && mDrawables[i].getPadding(t)) {
                    if (r == null) {
                        r = new Rect(0, 0, 0, 0);
                    }
                    if (t.left > r.left) r.left = t.left;
                    if (t.top > r.top) r.top = t.top;
                    if (t.right > r.right) r.right = t.right;
                    if (t.bottom > r.bottom) r.bottom = t.bottom;
                }
            }
            mCheckedPadding = true;
            return (mConstantPadding = r);
        }

        public final void setConstantSize(boolean constant) {
            mConstantSize = constant;
        }

        public final boolean isConstantSize() {
            return mConstantSize;
        }

        public final int getConstantWidth() {
            if (!mCheckedConstantSize) {
                computeConstantSize();
            }
            return mConstantWidth;
        }

        public final int getConstantHeight() {
            if (!mCheckedConstantSize) {
                computeConstantSize();
            }
            return mConstantHeight;
        }

        public final int getConstantMinimumWidth() {
            if (!mCheckedConstantSize) {
                computeConstantSize();
            }
            return mConstantMinimumWidth;
        }

        public final int getConstantMinimumHeight() {
            if (!mCheckedConstantSize) {
                computeConstantSize();
            }
            return mConstantMinimumHeight;
        }

        protected void computeConstantSize() {
            mCheckedConstantSize = true;
            mConstantWidth = mConstantHeight = -1;
            mConstantMinimumWidth = mConstantMinimumHeight = 0;
            for (int i = 0; i < mNumChildren; i++) {
                final Drawable dr = mDrawables[i];
                if (dr == null) {
                    continue;
                }
                mConstantWidth = Math.max(mConstantWidth, dr.getIntrinsicWidth());
                mConstantHeight = Math.max(mConstantHeight, dr.getIntrinsicHeight());
                mConstantMinimumWidth = Math.max(mConstantMinimumWidth, dr.getMinimumWidth());
                mConstantMinimumHeight = Math.max(mConstantMinimumHeight,
                        dr.getMinimumHeight());
            }
        }

        public final void setEnterFadeDuration(int duration) {
            mEnterFadeDuration = duration;
        }

        public final int getEnterFadeDuration() {
            return mEnterFadeDuration;
        }

        public final void setExitFadeDuration(int duration) {
            mExitFadeDuration = duration;
        }

        public final int getExitFadeDuration() {
            return mExitFadeDuration;
        }

        public final int getOpacity() {
            if (mCheckedOpacity) {
                return mOpacity;
            }
            int op = mNumChildren > 0 && mDrawables[0] != null ? mDrawables[0].getOpacity()
                    : PixelFormat.TRANSPARENT;
            for (int i = 1; i < mNumChildren; i++) {
                if (mDrawables[i] != null) {
                    op = Drawable.resolveOpacity(op, mDrawables[i].getOpacity());
                }
            }
            mOpacity = op;
            mCheckedOpacity = true;
            return op;
        }

        public final boolean isStateful() {
            if (mCheckedStateful) {
                return mStateful;
            }
            boolean stateful = false;
            for (int i = 0; i < mNumChildren; i++) {
                if (mDrawables[i] != null && mDrawables[i].isStateful()) {
                    stateful = true;
                    break;
                }
            }
            mStateful = stateful;
            mCheckedStateful = true;
            return stateful;
        }

        public void growArray(int oldSize, int newSize) {
            mDrawables = java.util.Arrays.copyOf(mDrawables, newSize);
        }

        public boolean canConstantState() {
            if (mCheckedConstantState) {
                return mCanConstantState;
            }
            mCanConstantState = true;
            for (int i = 0; i < mNumChildren; i++) {
                if (mDrawables[i] != null && mDrawables[i].getConstantState() == null) {
                    mCanConstantState = false;
                    break;
                }
            }
            mCheckedConstantState = true;
            return mCanConstantState;
        }
    }
}
