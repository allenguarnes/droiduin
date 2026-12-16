/*
 * Copyright (C) 2009 The Android Open Source Project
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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/AnimatedRotateDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

/**
 * {@code <animated-rotate>}: spins its drawable about a pivot in {@code framesCount} steps of
 * {@code frameDuration} ms while started, as old progress spinners do. Hidden in AOSP, so
 * package-private here; apps reach it as a {@link Drawable} and {@link Animatable}.
 * shortcut: framesCount and frameDuration are private framework attributes an app's XML
 * can't name, so AOSP's defaults (12 frames, 150 ms) always apply.
 */
class AnimatedRotateDrawable extends DrawableWrapper implements Animatable {
    private static final int[] ATTRS = {
        android.R.attr.pivotX,
        android.R.attr.pivotY,
    };

    private AnimatedRotateState mState;
    private float mCurrentDegrees;
    private float mIncrement;
    private boolean mRunning;

    private final Runnable mNextFrame = () -> {
        mCurrentDegrees += mIncrement;
        if (mCurrentDegrees > 360.0f - mIncrement) {
            mCurrentDegrees = 0.0f;
        }
        invalidateSelf();
        nextFrame();
    };

    AnimatedRotateDrawable() {
        this(new AnimatedRotateState(null, null), null);
    }

    private AnimatedRotateDrawable(AnimatedRotateState state, Resources res) {
        super(state, res);
        mState = state;
        updateLocalState();
    }

    @Override
    public void draw(Canvas canvas) {
        final Drawable d = getDrawable();
        final Rect bounds = d.getBounds();
        final int w = bounds.right - bounds.left;
        final int h = bounds.bottom - bounds.top;
        final AnimatedRotateState st = mState;
        final float px = st.mPivotXRel ? (w * st.mPivotX) : st.mPivotX;
        final float py = st.mPivotYRel ? (h * st.mPivotY) : st.mPivotY;
        final int saveCount = canvas.save();
        canvas.rotate(mCurrentDegrees, px + bounds.left, py + bounds.top);
        d.draw(canvas);
        canvas.restoreToCount(saveCount);
    }

    @Override
    public void start() {
        if (!mRunning) {
            mRunning = true;
            nextFrame();
        }
    }

    @Override
    public void stop() {
        mRunning = false;
        unscheduleSelf(mNextFrame);
    }

    @Override
    public boolean isRunning() {
        return mRunning;
    }

    private void nextFrame() {
        unscheduleSelf(mNextFrame);
        scheduleSelf(mNextFrame, SystemClock.uptimeMillis() + mState.mFrameDuration);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        if (visible) {
            if (changed || restart) {
                mCurrentDegrees = 0.0f;
                nextFrame();
            }
        } else {
            unscheduleSelf(mNextFrame);
        }
        return changed;
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        if (getDrawable() == null) {
            throw new XmlPullParserException(parser.getPositionDescription()
                    + ": <animated-rotate> tag requires a 'drawable' attribute or "
                    + "child tag defining a drawable");
        }
        updateLocalState();
    }

    @Override
    void inflateAttributes(Resources r, Resources.Theme theme, AttributeSet attrs) {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final AnimatedRotateState state = mState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        if (a.hasValue(0)) {
            final TypedValue tv = a.peekValue(0);
            state.mPivotXRel = tv.type == TypedValue.TYPE_FRACTION;
            state.mPivotX = state.mPivotXRel ? tv.getFraction(1.0f, 1.0f) : tv.getFloat();
        }
        if (a.hasValue(1)) {
            final TypedValue tv = a.peekValue(1);
            state.mPivotYRel = tv.type == TypedValue.TYPE_FRACTION;
            state.mPivotY = state.mPivotYRel ? tv.getFraction(1.0f, 1.0f) : tv.getFloat();
        }
        a.recycle();
    }

    public void setFramesCount(int framesCount) {
        mState.mFramesCount = framesCount;
        mIncrement = 360.0f / framesCount;
    }

    public void setFramesDuration(int framesDuration) {
        mState.mFrameDuration = framesDuration;
    }

    /** Smooth rotation: the wrapped drawable filters and anti-aliases. */
    private void updateLocalState() {
        mIncrement = 360.0f / mState.mFramesCount;
        final Drawable d = getDrawable();
        if (d != null) {
            d.setFilterBitmap(true);
            if (d instanceof BitmapDrawable b) {
                b.setAntiAlias(true);
            }
        }
    }

    @Override
    DrawableWrapperState mutateConstantState() {
        mState = new AnimatedRotateState(mState, null);
        return mState;
    }

    static final class AnimatedRotateState extends DrawableWrapper.DrawableWrapperState {
        boolean mPivotXRel = false;
        float mPivotX = 0;
        boolean mPivotYRel = false;
        float mPivotY = 0;
        int mFrameDuration = 150;
        int mFramesCount = 12;

        AnimatedRotateState(AnimatedRotateState orig, Resources res) {
            super(orig, res);
            if (orig != null) {
                mPivotXRel = orig.mPivotXRel;
                mPivotX = orig.mPivotX;
                mPivotYRel = orig.mPivotYRel;
                mPivotY = orig.mPivotY;
                mFramesCount = orig.mFramesCount;
                mFrameDuration = orig.mFrameDuration;
            }
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new AnimatedRotateDrawable(this, res);
        }
    }
}
