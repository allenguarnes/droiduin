/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/RippleDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;

import java.io.IOException;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * {@code <ripple>}, drawn statically: the content layers, and while the drawable is enabled
 * and pressed, focused or hovered, the ripple color over the mask (the {@code android:id/mask}
 * layer, else the content; with neither, a circle of {@code android:radius} or half the bounds'
 * diagonal). The expanding ripple and fade animations are not implemented yet.
 */
public class RippleDrawable extends LayerDrawable {
    public static final int RADIUS_AUTO = -1;

    private static final int[] ATTRS = {android.R.attr.color, android.R.attr.radius};

    private RippleState mState;
    private boolean mHighlight;
    private Paint mPaint;

    RippleDrawable() {
        this(null, null);
    }

    public RippleDrawable(ColorStateList color, Drawable content, Drawable mask) {
        this(null, null);
        if (color == null) {
            throw new IllegalArgumentException("RippleDrawable requires a non-null color");
        }
        if (content != null) {
            addLayer(content);
        }
        if (mask != null) {
            setId(addLayer(mask), android.R.id.mask);
        }
        setColor(color);
        ensurePadding();
        refreshPadding();
    }

    private RippleDrawable(RippleState state, Resources res) {
        super(state, res);
        mState = (RippleState) mLayerState;
    }

    @Override
    LayerState createConstantState(LayerState state, Resources res) {
        return new RippleState(state, this, res);
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final ColorStateList color = a.getColorStateList(0);
        if (color != null) {
            mState.mColor = color;
        }
        mState.mMaxRadius = a.getDimensionPixelSize(1, mState.mMaxRadius);
        mState.mChangingConfigurations |= a.getChangingConfigurations();
        a.recycle();
        super.inflate(r, parser, attrs, theme);
    }

    public void setColor(ColorStateList color) {
        if (color == null) {
            throw new IllegalArgumentException("color cannot be null");
        }
        mState.mColor = color;
        invalidateSelf();
    }

    public void setEffectColor(ColorStateList color) {
        if (color == null) {
            throw new IllegalArgumentException("color cannot be null");
        }
        mState.mEffectColor = color;
        invalidateSelf();
    }

    public ColorStateList getEffectColor() {
        return mState.mEffectColor;
    }

    public void setRadius(int radius) {
        mState.mMaxRadius = radius;
        invalidateSelf();
    }

    public int getRadius() {
        return mState.mMaxRadius;
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    public boolean hasFocusStateSpecified() {
        return true;
    }

    @Override
    public boolean isProjected() {
        return getNumberOfLayers() == 0;
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        boolean changed = super.onStateChange(stateSet);
        boolean enabled = false;
        boolean active = false;
        for (int state : stateSet) {
            if (state == android.R.attr.state_enabled) {
                enabled = true;
            } else if (state == android.R.attr.state_pressed
                    || state == android.R.attr.state_focused
                    || state == android.R.attr.state_hovered) {
                active = true;
            }
        }
        final boolean highlight = enabled && active;
        if (highlight != mHighlight) {
            mHighlight = highlight;
            invalidateSelf();
            changed = true;
        }
        return changed;
    }

    @Override
    public void draw(Canvas canvas) {
        final int maskIndex = findIndexByLayerId(android.R.id.mask);
        final int n = getNumberOfLayers();
        boolean hasContent = false;
        for (int i = 0; i < n; i++) {
            final Drawable dr = getDrawable(i);
            if (i != maskIndex && dr != null) {
                dr.draw(canvas);
                hasContent = true;
            }
        }
        if (mHighlight) {
            drawHighlight(canvas, maskIndex >= 0 ? getDrawable(maskIndex) : null, hasContent,
                    maskIndex);
        }
    }

    private void drawHighlight(Canvas canvas, Drawable mask, boolean hasContent,
            int maskIndex) {
        final int color = mState.mColor.getColorForState(getState(), Color.BLACK);
        final Rect b = getBounds();
        if (mask != null || hasContent) {
            final int count = canvas.saveLayer(b.left, b.top, b.right, b.bottom, null);
            if (mask != null) {
                mask.draw(canvas);
            } else {
                for (int i = 0, n = getNumberOfLayers(); i < n; i++) {
                    final Drawable dr = getDrawable(i);
                    if (i != maskIndex && dr != null) {
                        dr.draw(canvas);
                    }
                }
            }
            canvas.drawColor(color, BlendMode.SRC_IN);
            canvas.restoreToCount(count);
        } else {
            if (mPaint == null) {
                mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            }
            mPaint.setColor(color);
            final float radius = mState.mMaxRadius != RADIUS_AUTO ? mState.mMaxRadius
                    : (float) Math.hypot(b.width(), b.height()) / 2f;
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), radius, mPaint);
        }
    }

    static final class RippleState extends LayerState {
        ColorStateList mColor = ColorStateList.valueOf(Color.MAGENTA);
        ColorStateList mEffectColor = ColorStateList.valueOf(0x8D000000);
        int mMaxRadius = RADIUS_AUTO;

        RippleState(LayerState orig, RippleDrawable owner, Resources res) {
            super(orig, owner, res);
            if (orig instanceof RippleState origs) {
                mColor = origs.mColor;
                mEffectColor = origs.mEffectColor;
                mMaxRadius = origs.mMaxRadius;
            }
        }

        @Override
        public Drawable newDrawable() {
            return new RippleDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new RippleDrawable(this, res);
        }
    }
}
