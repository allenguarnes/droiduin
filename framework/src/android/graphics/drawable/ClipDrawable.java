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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/ClipDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.Gravity;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

/**
 * Clips its drawable to a share of its bounds set by the level (0 to 10000), from the
 * gravity side: a progress bar's fill. Theme attributes are resolved at inflation only.
 */
public class ClipDrawable extends DrawableWrapper {
    public static final int HORIZONTAL = 1;
    public static final int VERTICAL = 2;

    private static final int MAX_LEVEL = 10000;
    private static final int[] ATTRS = {android.R.attr.clipOrientation, android.R.attr.gravity};

    private final Rect mTmpRect = new Rect();
    private ClipState mState;

    ClipDrawable() {
        this(new ClipState(null, null), null);
    }

    public ClipDrawable(Drawable drawable, int gravity, int orientation) {
        this(new ClipState(null, null), null);
        mState.mGravity = gravity;
        mState.mOrientation = orientation;
        setDrawable(drawable);
    }

    private ClipDrawable(ClipState state, Resources res) {
        super(state, res);
        mState = state;
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        if (getDrawable() == null) {
            throw new XmlPullParserException(parser.getPositionDescription()
                    + ": <clip> tag requires a 'drawable' attribute or "
                    + "child tag defining a drawable");
        }
    }

    @Override
    void inflateAttributes(Resources r, Resources.Theme theme, AttributeSet attrs) {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final ClipState state = mState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        state.mOrientation = a.getInt(0, state.mOrientation);
        state.mGravity = a.getInt(1, state.mGravity);
        a.recycle();
    }

    @Override
    protected boolean onLevelChange(int level) {
        super.onLevelChange(level);
        invalidateSelf();
        return true;
    }

    @Override
    public int getOpacity() {
        final Drawable dr = getDrawable();
        final int opacity = dr.getOpacity();
        if (opacity == PixelFormat.TRANSPARENT || dr.getLevel() == 0) {
            return PixelFormat.TRANSPARENT;
        }
        final int level = getLevel();
        if (level >= MAX_LEVEL) {
            return dr.getOpacity();
        }
        // Some portion of non-transparent drawable is showing.
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public void draw(Canvas canvas) {
        final Drawable dr = getDrawable();
        if (dr.getLevel() == 0) {
            return;
        }
        final Rect r = mTmpRect;
        final Rect bounds = getBounds();
        final int level = getLevel();
        int w = bounds.width();
        if ((mState.mOrientation & HORIZONTAL) != 0) {
            w -= w * (MAX_LEVEL - level) / MAX_LEVEL;
        }
        int h = bounds.height();
        if ((mState.mOrientation & VERTICAL) != 0) {
            h -= h * (MAX_LEVEL - level) / MAX_LEVEL;
        }
        Gravity.apply(mState.mGravity, w, h, bounds, r, getLayoutDirection());
        if (w > 0 && h > 0) {
            canvas.save();
            canvas.clipRect(r);
            dr.draw(canvas);
            canvas.restore();
        }
    }

    @Override
    DrawableWrapperState mutateConstantState() {
        mState = new ClipState(mState, null);
        return mState;
    }

    static final class ClipState extends DrawableWrapper.DrawableWrapperState {
        int mOrientation = HORIZONTAL;
        int mGravity = Gravity.LEFT;

        ClipState(ClipState orig, Resources res) {
            super(orig, res);
            if (orig != null) {
                mOrientation = orig.mOrientation;
                mGravity = orig.mGravity;
            }
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new ClipDrawable(this, res);
        }
    }
}
