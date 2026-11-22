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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/RotateDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.TypedValue;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

/**
 * Rotates its drawable by the level (0 to 10000) between {@code fromDegrees} and
 * {@code toDegrees} about a pivot, absolute or a fraction of the bounds: spinners and
 * expand arrows. Theme attributes are resolved at inflation only.
 */
public class RotateDrawable extends DrawableWrapper {
    private static final int MAX_LEVEL = 10000;
    private static final int[] ATTRS = {
        android.R.attr.fromDegrees,
        android.R.attr.toDegrees,
        android.R.attr.pivotX,
        android.R.attr.pivotY,
    };

    private RotateState mState;

    public RotateDrawable() {
        this(new RotateState(null, null), null);
    }

    private RotateDrawable(RotateState state, Resources res) {
        super(state, res);
        mState = state;
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        if (getDrawable() == null) {
            throw new XmlPullParserException(parser.getPositionDescription()
                    + ": <rotate> tag requires a 'drawable' attribute or "
                    + "child tag defining a drawable");
        }
    }

    @Override
    void inflateAttributes(Resources r, Resources.Theme theme, AttributeSet attrs) {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final RotateState state = mState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        if (a.hasValue(2)) {
            final TypedValue tv = a.peekValue(2);
            state.mPivotXRel = tv.type == TypedValue.TYPE_FRACTION;
            state.mPivotX = state.mPivotXRel ? tv.getFraction(1.0f, 1.0f) : tv.getFloat();
        }
        if (a.hasValue(3)) {
            final TypedValue tv = a.peekValue(3);
            state.mPivotYRel = tv.type == TypedValue.TYPE_FRACTION;
            state.mPivotY = state.mPivotYRel ? tv.getFraction(1.0f, 1.0f) : tv.getFloat();
        }
        state.mFromDegrees = a.getFloat(0, state.mFromDegrees);
        state.mToDegrees = a.getFloat(1, state.mToDegrees);
        state.mCurrentDegrees = state.mFromDegrees;
        a.recycle();
    }

    @Override
    public void draw(Canvas canvas) {
        final Drawable d = getDrawable();
        final Rect bounds = d.getBounds();
        final int w = bounds.right - bounds.left;
        final int h = bounds.bottom - bounds.top;
        final RotateState st = mState;
        final float px = st.mPivotXRel ? (w * st.mPivotX) : st.mPivotX;
        final float py = st.mPivotYRel ? (h * st.mPivotY) : st.mPivotY;
        final int saveCount = canvas.save();
        canvas.rotate(st.mCurrentDegrees, px + bounds.left, py + bounds.top);
        d.draw(canvas);
        canvas.restoreToCount(saveCount);
    }

    public void setFromDegrees(float p0) {
        if (mState.mFromDegrees != p0) {
            mState.mFromDegrees = p0;
            invalidateSelf();
        }
    }

    public float getFromDegrees() {
        return mState.mFromDegrees;
    }

    public void setToDegrees(float p0) {
        if (mState.mToDegrees != p0) {
            mState.mToDegrees = p0;
            invalidateSelf();
        }
    }

    public float getToDegrees() {
        return mState.mToDegrees;
    }

    public void setPivotX(float p0) {
        if (mState.mPivotX != p0) {
            mState.mPivotX = p0;
            invalidateSelf();
        }
    }

    public float getPivotX() {
        return mState.mPivotX;
    }

    public void setPivotXRelative(boolean p0) {
        if (mState.mPivotXRel != p0) {
            mState.mPivotXRel = p0;
            invalidateSelf();
        }
    }

    public boolean isPivotXRelative() {
        return mState.mPivotXRel;
    }

    public void setPivotY(float p0) {
        if (mState.mPivotY != p0) {
            mState.mPivotY = p0;
            invalidateSelf();
        }
    }

    public float getPivotY() {
        return mState.mPivotY;
    }

    public void setPivotYRelative(boolean p0) {
        if (mState.mPivotYRel != p0) {
            mState.mPivotYRel = p0;
            invalidateSelf();
        }
    }

    public boolean isPivotYRelative() {
        return mState.mPivotYRel;
    }

    @Override
    protected boolean onLevelChange(int level) {
        super.onLevelChange(level);
        final float value = level / (float) MAX_LEVEL;
        mState.mCurrentDegrees = mState.mFromDegrees
                + (mState.mToDegrees - mState.mFromDegrees) * value;
        invalidateSelf();
        return true;
    }

    @Override
    DrawableWrapperState mutateConstantState() {
        mState = new RotateState(mState, null);
        return mState;
    }

    static final class RotateState extends DrawableWrapper.DrawableWrapperState {
        boolean mPivotXRel = true;
        float mPivotX = 0.5f;
        boolean mPivotYRel = true;
        float mPivotY = 0.5f;
        float mFromDegrees = 0.0f;
        float mToDegrees = 360.0f;
        float mCurrentDegrees = 0.0f;

        RotateState(RotateState orig, Resources res) {
            super(orig, res);
            if (orig != null) {
                mPivotXRel = orig.mPivotXRel;
                mPivotX = orig.mPivotX;
                mPivotYRel = orig.mPivotYRel;
                mPivotY = orig.mPivotY;
                mFromDegrees = orig.mFromDegrees;
                mToDegrees = orig.mToDegrees;
                mCurrentDegrees = orig.mCurrentDegrees;
            }
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new RotateDrawable(this, res);
        }
    }
}
