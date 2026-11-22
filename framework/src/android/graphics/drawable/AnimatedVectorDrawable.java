/*
 * Copyright (C) 2014 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/AnimatedVectorDrawable.java
// @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Rect;
import android.util.AttributeSet;

import java.io.IOException;
import java.util.ArrayList;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * An {@code <animated-vector>}: a {@link VectorDrawable} plus {@code <target>} animators. The
 * targets are inflated as names and animator resource ids only, and the vector draws statically
 * in its initial state: animators need the animation framework, which Droiduin does not have
 * yet. {@link #start} and {@link #stop} do nothing and {@link #isRunning} is false.
 */
public class AnimatedVectorDrawable extends Drawable implements Animatable2 {
    private static final int[] ANIMATED_VECTOR_ATTRS = {android.R.attr.drawable};
    private static final int[] TARGET_ATTRS = {android.R.attr.name, android.R.attr.animation};

    private AnimatedVectorDrawableState mState;
    private boolean mMutated;
    private ArrayList<AnimationCallback> mCallbacks;

    /** Forwards the vector's invalidations as this drawable's. */
    private final Callback mCallback = new Callback() {
        @Override
        public void invalidateDrawable(Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(Drawable who, Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(Drawable who, Runnable what) {
            unscheduleSelf(what);
        }
    };

    public AnimatedVectorDrawable() {
        this(null, null);
    }

    private AnimatedVectorDrawable(AnimatedVectorDrawableState state, Resources res) {
        mState = new AnimatedVectorDrawableState(state, mCallback, res);
    }

    // ---- Animatable2: no animation framework yet ----

    @Override
    public void start() {}

    @Override
    public void stop() {}

    /** Resets to the initial state, which is the only one drawn. */
    public void reset() {}

    @Override
    public boolean isRunning() {
        return false;
    }

    @Override
    public void registerAnimationCallback(AnimationCallback callback) {
        if (callback == null) {
            return;
        }
        if (mCallbacks == null) {
            mCallbacks = new ArrayList<>();
        }
        mCallbacks.add(callback);
    }

    @Override
    public boolean unregisterAnimationCallback(AnimationCallback callback) {
        return mCallbacks != null && callback != null && mCallbacks.remove(callback);
    }

    @Override
    public void clearAnimationCallbacks() {
        if (mCallbacks != null) {
            mCallbacks.clear();
        }
    }

    // ---- drawing, delegated to the vector ----

    @Override
    public void draw(Canvas canvas) {
        final VectorDrawable vd = mState.mVectorDrawable;
        if (vd != null) {
            vd.draw(canvas);
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setBounds(bounds);
        }
    }

    @Override
    protected boolean onStateChange(int[] state) {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.setState(state);
    }

    @Override
    protected boolean onLevelChange(int level) {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.setLevel(level);
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        return mState.mVectorDrawable != null
                && mState.mVectorDrawable.setLayoutDirection(layoutDirection);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setVisible(visible, restart);
        }
        return super.setVisible(visible, restart);
    }

    @Override
    public int getAlpha() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getAlpha() : 0xFF;
    }

    @Override
    public void setAlpha(int alpha) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setAlpha(alpha);
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setColorFilter(colorFilter);
        }
    }

    @Override
    public ColorFilter getColorFilter() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getColorFilter() : null;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setTintList(tint);
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setTintBlendMode(blendMode);
        }
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setAutoMirrored(mirrored);
        }
    }

    @Override
    public boolean isAutoMirrored() {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.isAutoMirrored();
    }

    @Override
    public boolean isStateful() {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.isStateful();
    }

    @Override
    public int getOpacity() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getOpacity()
                : android.graphics.PixelFormat.TRANSPARENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getIntrinsicWidth() : -1;
    }

    @Override
    public int getIntrinsicHeight() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getIntrinsicHeight() : -1;
    }

    @Override
    public Insets getOpticalInsets() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getOpticalInsets()
                : Insets.NONE;
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mState.mChangingConfigurations;
    }

    // ---- state sharing ----

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mState = new AnimatedVectorDrawableState(mState, mCallback, null);
            mMutated = true;
        }
        return this;
    }

    @Override
    public ConstantState getConstantState() {
        mState.mChangingConfigurations = getChangingConfigurations();
        return mState;
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources res, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final AnimatedVectorDrawableState state = mState;
        int eventType = parser.getEventType();
        final int innerDepth = parser.getDepth() + 1;
        while (eventType != XmlPullParser.END_DOCUMENT
                && (parser.getDepth() >= innerDepth || eventType != XmlPullParser.END_TAG)) {
            if (eventType == XmlPullParser.START_TAG) {
                final String tagName = parser.getName();
                if ("animated-vector".equals(tagName)) {
                    final TypedArray a = obtainAttributes(res, theme, attrs,
                            ANIMATED_VECTOR_ATTRS);
                    final int drawableRes = a.getResourceId(0, 0);
                    state.mChangingConfigurations |= a.getChangingConfigurations();
                    a.recycle();
                    if (drawableRes != 0) {
                        final VectorDrawable vd =
                                (VectorDrawable) res.getDrawable(drawableRes, theme).mutate();
                        vd.setCallback(mCallback);
                        if (state.mVectorDrawable != null) {
                            state.mVectorDrawable.setCallback(null);
                        }
                        state.mVectorDrawable = vd;
                    }
                } else if ("target".equals(tagName)) {
                    final TypedArray a = obtainAttributes(res, theme, attrs, TARGET_ATTRS);
                    state.mTargetNames.add(a.getString(0));
                    state.mTargetAnimators.add(a.getResourceId(1, 0));
                    a.recycle();
                }
            }
            eventType = parser.next();
        }
        if (state.mVectorDrawable != null) {
            state.mVectorDrawable.setBounds(getBounds());
        }
    }

    static final class AnimatedVectorDrawableState extends ConstantState {
        int mChangingConfigurations;
        VectorDrawable mVectorDrawable;
        /** {@code <target>} names and their animator resource ids (not loaded). */
        final ArrayList<String> mTargetNames;
        final ArrayList<Integer> mTargetAnimators;

        AnimatedVectorDrawableState(AnimatedVectorDrawableState copy, Callback owner,
                Resources res) {
            if (copy == null) {
                mTargetNames = new ArrayList<>();
                mTargetAnimators = new ArrayList<>();
                return;
            }
            mChangingConfigurations = copy.mChangingConfigurations;
            mTargetNames = copy.mTargetNames;
            mTargetAnimators = copy.mTargetAnimators;
            if (copy.mVectorDrawable != null) {
                final ConstantState cs = copy.mVectorDrawable.getConstantState();
                mVectorDrawable = (VectorDrawable) (res != null ? cs.newDrawable(res)
                        : cs.newDrawable()).mutate();
                mVectorDrawable.setCallback(owner);
                mVectorDrawable.setLayoutDirection(copy.mVectorDrawable.getLayoutDirection());
                mVectorDrawable.setBounds(copy.mVectorDrawable.getBounds());
            }
        }

        @Override
        public Drawable newDrawable() {
            return new AnimatedVectorDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new AnimatedVectorDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
