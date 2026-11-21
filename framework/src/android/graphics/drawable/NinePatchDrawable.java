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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/NinePatchDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.NinePatch;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.DisplayMetrics;

import java.io.IOException;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A stretchable bitmap ({@code .9.png} or {@code <nine-patch>}), drawn as one Skia image
 * lattice op. Its padding comes from the chunk; divs and padding were scaled with the pixels
 * at decode time, so no density scaling happens at draw time.
 */
public class NinePatchDrawable extends Drawable {
    private static final int[] ATTRS = {
        android.R.attr.src,
        android.R.attr.dither,
        android.R.attr.tint,
        android.R.attr.tintMode,
        android.R.attr.alpha,
    };

    private NinePatchState mNinePatchState;
    private PorterDuffColorFilter mTintFilter;
    private Paint mPaint;
    private int mTargetDensity = DisplayMetrics.DENSITY_DEFAULT;
    private boolean mMutated;

    NinePatchDrawable() {
        mNinePatchState = new NinePatchState();
    }

    @Deprecated
    public NinePatchDrawable(Bitmap bitmap, byte[] chunk, Rect padding, String srcName) {
        this(new NinePatchState(new NinePatch(bitmap, chunk, srcName), padding), null);
    }

    public NinePatchDrawable(Resources res, Bitmap bitmap, byte[] chunk, Rect padding,
            String srcName) {
        this(new NinePatchState(new NinePatch(bitmap, chunk, srcName), padding), res);
    }

    @Deprecated
    public NinePatchDrawable(NinePatch patch) {
        this(new NinePatchState(patch, new Rect()), null);
    }

    public NinePatchDrawable(Resources res, NinePatch patch) {
        this(new NinePatchState(patch, new Rect()), res);
    }

    private NinePatchDrawable(NinePatchState state, Resources res) {
        mNinePatchState = state;
        updateLocalState(res);
    }

    private void updateLocalState(Resources res) {
        final NinePatchState state = mNinePatchState;
        mTargetDensity = resolveDensity(res, state.mTargetDensity);
        mTintFilter = updateTintFilter(mTintFilter, state.mTint, state.mTintMode);
    }

    public void setTargetDensity(Canvas canvas) {
        setTargetDensity(canvas.getDensity());
    }

    public void setTargetDensity(DisplayMetrics metrics) {
        setTargetDensity(metrics.densityDpi);
    }

    public void setTargetDensity(int density) {
        if (density == 0) {
            density = DisplayMetrics.DENSITY_DEFAULT;
        }
        if (mTargetDensity != density) {
            mTargetDensity = density;
            invalidateSelf();
        }
    }

    @Override
    public void draw(Canvas canvas) {
        final NinePatchState state = mNinePatchState;
        if (state.mNinePatch == null) {
            return;
        }
        final Paint paint = getPaint();
        final ColorFilter filter = paint.getColorFilter();
        final boolean clearColorFilter = mTintFilter != null && filter == null;
        if (clearColorFilter) {
            paint.setColorFilter(mTintFilter);
        }
        final int restoreAlpha;
        if (state.mBaseAlpha != 1.0f) {
            restoreAlpha = paint.getAlpha();
            paint.setAlpha((int) (restoreAlpha * state.mBaseAlpha + 0.5f));
        } else {
            restoreAlpha = -1;
        }
        state.mNinePatch.draw(canvas, getBounds(), paint);
        if (clearColorFilter) {
            paint.setColorFilter(null);
        }
        if (restoreAlpha >= 0) {
            paint.setAlpha(restoreAlpha);
        }
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mNinePatchState.getChangingConfigurations();
    }

    @Override
    public boolean getPadding(Rect padding) {
        final Rect pad = mNinePatchState.mPadding;
        if (pad != null) {
            padding.set(pad);
            return (padding.left | padding.top | padding.right | padding.bottom) != 0;
        }
        return super.getPadding(padding);
    }

    @Override
    public void setAlpha(int alpha) {
        if (mPaint == null && alpha == 0xFF) {
            return;
        }
        getPaint().setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public int getAlpha() {
        return mPaint == null ? 0xFF : getPaint().getAlpha();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mPaint == null && colorFilter == null) {
            return;
        }
        getPaint().setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public ColorFilter getColorFilter() {
        return mPaint == null ? null : getPaint().getColorFilter();
    }

    @Override
    public void setTintList(ColorStateList tint) {
        mNinePatchState.mTint = tint;
        mTintFilter = updateTintFilter(mTintFilter, tint, mNinePatchState.mTintMode);
        invalidateSelf();
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        mNinePatchState.mTintMode = porterDuff(blendMode);
        mTintFilter = updateTintFilter(mTintFilter, mNinePatchState.mTint,
                mNinePatchState.mTintMode);
        invalidateSelf();
    }

    @Override
    public void setDither(boolean dither) {
        if (mPaint == null && !dither) {
            return;
        }
        getPaint().setDither(dither);
        invalidateSelf();
    }

    @Override
    public void setFilterBitmap(boolean filter) {
        getPaint().setFilterBitmap(filter);
        invalidateSelf();
    }

    @Override
    public boolean isFilterBitmap() {
        return mPaint != null && getPaint().isFilterBitmap();
    }

    public Paint getPaint() {
        if (mPaint == null) {
            mPaint = new Paint();
            mPaint.setDither(mNinePatchState.mDither);
        }
        return mPaint;
    }

    @Override
    public int getIntrinsicWidth() {
        return mNinePatchState.mNinePatch == null ? -1 : mNinePatchState.mNinePatch.getWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return mNinePatchState.mNinePatch == null ? -1 : mNinePatchState.mNinePatch.getHeight();
    }

    @Override
    public int getOpacity() {
        return mNinePatchState.mNinePatch == null || mNinePatchState.mNinePatch.hasAlpha()
                || (mPaint != null && mPaint.getAlpha() < 255)
                ? PixelFormat.TRANSLUCENT : PixelFormat.OPAQUE;
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final NinePatchState state = mNinePatchState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        state.mDither = a.getBoolean(1, state.mDither);
        final int srcResId = a.getResourceId(0, 0);
        if (srcResId != 0) {
            final Rect padding = new Rect();
            final BitmapFactory.Options options = new BitmapFactory.Options();
            Bitmap bitmap = BitmapFactory.decodeResource(r, srcResId, options);
            final byte[] chunk = bitmap != null ? bitmap.getNinePatchChunk() : null;
            if (chunk == null || !NinePatch.isNinePatchChunk(chunk)) {
                throw new XmlPullParserException(parser.getPositionDescription()
                        + ": <nine-patch> requires a valid 9-patch source image");
            }
            NinePatch.getPadding(bitmap, padding);
            state.mNinePatch = new NinePatch(bitmap, chunk);
            state.mPadding = padding;
        }
        if (state.mNinePatch == null) {
            throw new XmlPullParserException(parser.getPositionDescription()
                    + ": <nine-patch> requires a valid src attribute");
        }
        final int tintMode = a.getInt(3, -1);
        if (tintMode != -1) {
            state.mTintMode = parseTintMode(tintMode, PorterDuff.Mode.SRC_IN);
        }
        final ColorStateList tint = a.getColorStateList(2);
        if (tint != null) {
            state.mTint = tint;
        }
        state.mBaseAlpha = a.getFloat(4, state.mBaseAlpha);
        a.recycle();
        updateLocalState(r);
    }

    @Override
    public boolean isStateful() {
        final NinePatchState s = mNinePatchState;
        return super.isStateful() || (s.mTint != null && s.mTint.isStateful());
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        final NinePatchState state = mNinePatchState;
        if (state.mTint != null && state.mTintMode != null) {
            mTintFilter = updateTintFilter(mTintFilter, state.mTint, state.mTintMode);
            return true;
        }
        return false;
    }

    @Override
    public boolean hasFocusStateSpecified() {
        return false;
    }

    @Override
    public ConstantState getConstantState() {
        mNinePatchState.mChangingConfigurations = getChangingConfigurations();
        return mNinePatchState;
    }

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mNinePatchState = new NinePatchState(mNinePatchState);
            mMutated = true;
        }
        return this;
    }

    static final class NinePatchState extends ConstantState {
        int mChangingConfigurations;
        NinePatch mNinePatch;
        ColorStateList mTint;
        PorterDuff.Mode mTintMode = DEFAULT_TINT_MODE;
        Rect mPadding;
        float mBaseAlpha = 1.0f;
        boolean mDither;
        int mTargetDensity = DisplayMetrics.DENSITY_DEFAULT;

        NinePatchState() {
        }

        NinePatchState(NinePatch ninePatch, Rect padding) {
            mNinePatch = ninePatch;
            mPadding = padding;
        }

        NinePatchState(NinePatchState orig) {
            mChangingConfigurations = orig.mChangingConfigurations;
            mNinePatch = orig.mNinePatch;
            mTint = orig.mTint;
            mTintMode = orig.mTintMode;
            mPadding = orig.mPadding;
            mBaseAlpha = orig.mBaseAlpha;
            mDither = orig.mDither;
            mTargetDensity = orig.mTargetDensity;
        }

        @Override
        public Drawable newDrawable() {
            return new NinePatchDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new NinePatchDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
