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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/GradientDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.util.TypedValue;

import java.io.IOException;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A shape ({@code <shape>}): rectangle (with uniform or per-corner radii), oval, line or ring,
 * filled with a solid color (state list) or a linear, radial or sweep gradient, with an
 * optional stroke. Dashed strokes are drawn for lines and square-cornered rectangles; other
 * shapes draw dashed strokes solid (path effects are not recorded yet).
 */
public class GradientDrawable extends Drawable {
    public static final int RECTANGLE = 0;
    public static final int OVAL = 1;
    public static final int LINE = 2;
    public static final int RING = 3;

    public static final int LINEAR_GRADIENT = 0;
    public static final int RADIAL_GRADIENT = 1;
    public static final int SWEEP_GRADIENT = 2;

    private static final int RADIUS_TYPE_PIXELS = 0;
    private static final int RADIUS_TYPE_FRACTION = 1;
    private static final int RADIUS_TYPE_FRACTION_PARENT = 2;

    private static final float DEFAULT_INNER_RADIUS_RATIO = 3.0f;
    private static final float DEFAULT_THICKNESS_RATIO = 9.0f;

    // <shape>
    private static final int[] SHAPE_ATTRS = {
        android.R.attr.visible,
        android.R.attr.shape,
        android.R.attr.innerRadiusRatio,
        android.R.attr.thicknessRatio,
        android.R.attr.innerRadius,
        android.R.attr.thickness,
        android.R.attr.useLevel,
        android.R.attr.dither,
        android.R.attr.tint,
        android.R.attr.tintMode,
    };
    private static final int[] SIZE_ATTRS = {android.R.attr.width, android.R.attr.height};
    private static final int[] GRADIENT_ATTRS = {
        android.R.attr.startColor,
        android.R.attr.centerColor,
        android.R.attr.endColor,
        android.R.attr.useLevel,
        android.R.attr.angle,
        android.R.attr.type,
        android.R.attr.centerX,
        android.R.attr.centerY,
        android.R.attr.gradientRadius,
    };
    private static final int[] SOLID_ATTRS = {android.R.attr.color};
    private static final int[] STROKE_ATTRS = {
        android.R.attr.width,
        android.R.attr.color,
        android.R.attr.dashWidth,
        android.R.attr.dashGap,
    };
    private static final int[] CORNERS_ATTRS = {
        android.R.attr.radius,
        android.R.attr.topLeftRadius,
        android.R.attr.topRightRadius,
        android.R.attr.bottomLeftRadius,
        android.R.attr.bottomRightRadius,
    };
    private static final int[] PADDING_ATTRS = {
        android.R.attr.left,
        android.R.attr.top,
        android.R.attr.right,
        android.R.attr.bottom,
    };

    private GradientState mGradientState;
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Paint mStrokePaint;
    private Paint mLayerPaint;
    private ColorFilter mColorFilter;
    private PorterDuffColorFilter mTintFilter;
    private int mAlpha = 0xFF;
    private Rect mPadding;

    private final RectF mRect = new RectF();
    private final Path mPath = new Path();
    private boolean mPathIsDirty = true;
    private boolean mGradientIsDirty;
    private boolean mMutated;
    private Path mRingPath;
    /** Dash segments (x0 y0 x1 y1 each) and the pattern phase carried between edges. */
    private float[] mDashPoints;
    private float mDashPhase;

    public GradientDrawable() {
        this(new GradientState(Orientation.TOP_BOTTOM, null), null);
    }

    public GradientDrawable(Orientation orientation, int[] colors) {
        this(new GradientState(orientation, colors), null);
    }

    private GradientDrawable(GradientState state, Resources res) {
        mGradientState = state;
        updateLocalState();
    }

    /** Paints and filters from the (possibly shared) state. */
    private void updateLocalState() {
        final GradientState state = mGradientState;
        if (state.mSolidColors != null) {
            mFillPaint.setColor(state.mSolidColors.getColorForState(getState(), 0));
        } else if (state.mGradientColors == null) {
            mFillPaint.setColor(0);
        } else {
            mFillPaint.setColor(Color.BLACK);
        }
        mPadding = state.mPadding;
        if (state.mStrokeWidth >= 0) {
            ensureStrokePaint().setStrokeWidth(state.mStrokeWidth);
            mStrokePaint.setColor(state.mStrokeColors != null
                    ? state.mStrokeColors.getColorForState(getState(), 0) : 0);
        }
        mTintFilter = updateTintFilter(mTintFilter, state.mTint, state.mTintMode);
        mGradientIsDirty = true;
        mPathIsDirty = true;
    }

    private Paint ensureStrokePaint() {
        if (mStrokePaint == null) {
            mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mStrokePaint.setStyle(Paint.Style.STROKE);
        }
        return mStrokePaint;
    }

    // ---- drawing ----

    private int modulateAlpha(int alpha) {
        int scale = mAlpha + (mAlpha >> 7);
        return alpha * scale >> 8;
    }

    @Override
    public void draw(Canvas canvas) {
        if (!ensureValidRect()) {
            return;
        }
        final GradientState st = mGradientState;
        final int prevFillAlpha = mFillPaint.getAlpha();
        final int prevStrokeAlpha = mStrokePaint != null ? mStrokePaint.getAlpha() : 0;
        final int currFillAlpha = modulateAlpha(prevFillAlpha);
        final int currStrokeAlpha = modulateAlpha(prevStrokeAlpha);
        final boolean haveStroke = currStrokeAlpha > 0 && mStrokePaint != null
                && mStrokePaint.getStrokeWidth() > 0;
        final boolean haveFill = currFillAlpha > 0;
        final ColorFilter colorFilter = mColorFilter != null ? mColorFilter : mTintFilter;
        // A stroke over a fill with partial alpha composites in a layer, as AOSP.
        final boolean useLayer = haveStroke && haveFill && st.mShape != LINE
                && currStrokeAlpha < 255 && (mAlpha < 255 || colorFilter != null);
        if (useLayer) {
            if (mLayerPaint == null) {
                mLayerPaint = new Paint();
            }
            mLayerPaint.setAlpha(mAlpha);
            mLayerPaint.setColorFilter(colorFilter);
            float rad = mStrokePaint.getStrokeWidth();
            canvas.saveLayer(mRect.left - rad, mRect.top - rad, mRect.right + rad,
                    mRect.bottom + rad, mLayerPaint);
            mFillPaint.setColorFilter(null);
            mStrokePaint.setColorFilter(null);
        } else {
            mFillPaint.setAlpha(currFillAlpha);
            mFillPaint.setColorFilter(colorFilter);
            if (haveStroke) {
                mStrokePaint.setAlpha(currStrokeAlpha);
                mStrokePaint.setColorFilter(colorFilter);
            }
        }
        final RectF r = mRect;
        switch (st.mShape) {
            case RECTANGLE:
                if (st.mRadiusArray != null) {
                    buildPathIfDirty();
                    canvas.drawPath(mPath, mFillPaint);
                    if (haveStroke) {
                        canvas.drawPath(mPath, mStrokePaint);
                    }
                } else if (st.mRadius > 0.0f) {
                    float rad = Math.min(st.mRadius, Math.min(r.width(), r.height()) * 0.5f);
                    canvas.drawRoundRect(r, rad, rad, mFillPaint);
                    if (haveStroke) {
                        canvas.drawRoundRect(r, rad, rad, mStrokePaint);
                    }
                } else {
                    if (mFillPaint.getColor() != 0 || colorFilter != null
                            || mFillPaint.getShader() != null) {
                        canvas.drawRect(r, mFillPaint);
                    }
                    if (haveStroke) {
                        if (st.mStrokeDashWidth > 0) {
                            drawDashedRect(canvas, r);
                        } else {
                            canvas.drawRect(r, mStrokePaint);
                        }
                    }
                }
                break;
            case OVAL:
                canvas.drawOval(r, mFillPaint);
                if (haveStroke) {
                    canvas.drawOval(r, mStrokePaint);
                }
                break;
            case LINE:
                if (haveStroke) {
                    float y = r.centerY();
                    if (st.mStrokeDashWidth > 0) {
                        int n = dashes(r.left, y, r.right, y, 0, 0);
                        canvas.drawLines(mDashPoints, 0, n, mStrokePaint);
                    } else {
                        canvas.drawLine(r.left, y, r.right, y, mStrokePaint);
                    }
                }
                break;
            case RING:
                Path path = buildRing(st);
                canvas.drawPath(path, mFillPaint);
                if (haveStroke) {
                    canvas.drawPath(path, mStrokePaint);
                }
                break;
        }
        if (useLayer) {
            canvas.restore();
        } else {
            mFillPaint.setAlpha(prevFillAlpha);
            if (haveStroke) {
                mStrokePaint.setAlpha(prevStrokeAlpha);
            }
        }
    }

    /**
     * Appends dash segments of the line {@code (x0, y0) -> (x1, y1)} to {@link #mDashPoints}
     * from float index {@code n}, starting {@code phase} pixels into the pattern; returns the
     * new float count. The phase at the line's end is left in {@link #mDashPhase}.
     */
    private int dashes(float x0, float y0, float x1, float y1, int n, float phase) {
        final GradientState st = mGradientState;
        final float on = st.mStrokeDashWidth;
        final float period = on + Math.max(0, st.mStrokeDashGap);
        final float len = (float) Math.hypot(x1 - x0, y1 - y0);
        if (len <= 0 || period <= 0) {
            mDashPhase = phase;
            return n;
        }
        final float ux = (x1 - x0) / len;
        final float uy = (y1 - y0) / len;
        float t = -phase;
        while (t < len) {
            float a = Math.max(t, 0);
            float b = Math.min(t + on, len);
            if (b > a) {
                if (mDashPoints == null || mDashPoints.length < n + 4) {
                    mDashPoints = java.util.Arrays.copyOf(
                            mDashPoints == null ? new float[0] : mDashPoints,
                            Math.max(64, (n + 4) * 2));
                }
                mDashPoints[n++] = x0 + ux * a;
                mDashPoints[n++] = y0 + uy * a;
                mDashPoints[n++] = x0 + ux * b;
                mDashPoints[n++] = y0 + uy * b;
            }
            t += period;
        }
        mDashPhase = (len + phase) % period;
        return n;
    }

    private void drawDashedRect(Canvas canvas, RectF r) {
        int n = dashes(r.left, r.top, r.right, r.top, 0, 0);
        n = dashes(r.right, r.top, r.right, r.bottom, n, mDashPhase);
        n = dashes(r.right, r.bottom, r.left, r.bottom, n, mDashPhase);
        n = dashes(r.left, r.bottom, r.left, r.top, n, mDashPhase);
        canvas.drawLines(mDashPoints, 0, n, mStrokePaint);
    }

    private void buildPathIfDirty() {
        final GradientState st = mGradientState;
        if (mPathIsDirty) {
            ensureValidRect();
            mPath.reset();
            mPath.addRoundRect(mRect, st.mRadiusArray, Path.Direction.CW);
            mPathIsDirty = false;
        }
    }

    private Path buildRing(GradientState st) {
        if (mRingPath != null && (!st.mUseLevelForShape || !mPathIsDirty)) {
            return mRingPath;
        }
        mPathIsDirty = false;
        float sweep = st.mUseLevelForShape ? (360.0f * getLevel() / 10000.0f) : 360f;
        RectF bounds = new RectF(mRect);
        float x = bounds.centerX();
        float y = bounds.centerY();
        float thickness = st.mThickness != -1 ? st.mThickness
                : bounds.width() / st.mThicknessRatio;
        float radius = st.mInnerRadius != -1 ? st.mInnerRadius
                : bounds.width() / st.mInnerRadiusRatio;
        RectF innerBounds = new RectF(x - radius, y - radius, x + radius, y + radius);
        bounds = new RectF(innerBounds);
        bounds.inset(-thickness, -thickness);
        if (mRingPath == null) {
            mRingPath = new Path();
        } else {
            mRingPath.reset();
        }
        final Path ringPath = mRingPath;
        if (sweep < 360 && sweep > -360) {
            ringPath.setFillType(Path.FillType.EVEN_ODD);
            ringPath.moveTo(x + radius, y);
            ringPath.lineTo(x + radius + thickness, y);
            ringPath.arcTo(bounds, 0.0f, sweep, false);
            ringPath.arcTo(innerBounds, sweep, -sweep, false);
            ringPath.close();
        } else {
            ringPath.addOval(bounds, Path.Direction.CW);
            ringPath.addOval(innerBounds, Path.Direction.CCW);
        }
        return ringPath;
    }

    /** Insets the bounds by half the stroke and builds the gradient shader if needed. */
    private boolean ensureValidRect() {
        if (mGradientIsDirty) {
            mGradientIsDirty = false;
            Rect bounds = getBounds();
            float inset = 0;
            if (mStrokePaint != null) {
                inset = mStrokePaint.getStrokeWidth() * 0.5f;
            }
            final GradientState st = mGradientState;
            mRect.set(bounds.left + inset, bounds.top + inset,
                    bounds.right - inset, bounds.bottom - inset);
            final int[] gradientColors = st.mGradientColors;
            if (gradientColors != null) {
                final RectF r = mRect;
                float x0, x1, y0, y1;
                if (st.mGradient == LINEAR_GRADIENT) {
                    final float level = st.mUseLevel ? getLevel() / 10000.0f : 1.0f;
                    switch (st.mOrientation) {
                        case TOP_BOTTOM:
                            x0 = r.left; y0 = r.top;
                            x1 = x0; y1 = level * r.bottom;
                            break;
                        case TR_BL:
                            x0 = r.right; y0 = r.top;
                            x1 = level * r.left; y1 = level * r.bottom;
                            break;
                        case RIGHT_LEFT:
                            x0 = r.right; y0 = r.top;
                            x1 = level * r.left; y1 = y0;
                            break;
                        case BR_TL:
                            x0 = r.right; y0 = r.bottom;
                            x1 = level * r.left; y1 = level * r.top;
                            break;
                        case BOTTOM_TOP:
                            x0 = r.left; y0 = r.bottom;
                            x1 = x0; y1 = level * r.top;
                            break;
                        case BL_TR:
                            x0 = r.left; y0 = r.bottom;
                            x1 = level * r.right; y1 = level * r.top;
                            break;
                        case LEFT_RIGHT:
                            x0 = r.left; y0 = r.top;
                            x1 = level * r.right; y1 = y0;
                            break;
                        default: /* TL_BR */
                            x0 = r.left; y0 = r.top;
                            x1 = level * r.right; y1 = level * r.bottom;
                            break;
                    }
                    mFillPaint.setShader(new LinearGradient(x0, y0, x1, y1, gradientColors,
                            st.mPositions, Shader.TileMode.CLAMP));
                } else if (st.mGradient == RADIAL_GRADIENT) {
                    x0 = r.left + (r.right - r.left) * st.mCenterX;
                    y0 = r.top + (r.bottom - r.top) * st.mCenterY;
                    float radius = st.mGradientRadius;
                    if (st.mGradientRadiusType == RADIUS_TYPE_FRACTION) {
                        final float width = st.mWidth >= 0 ? st.mWidth : r.width();
                        final float height = st.mHeight >= 0 ? st.mHeight : r.height();
                        radius *= Math.min(width, height);
                    } else if (st.mGradientRadiusType == RADIUS_TYPE_FRACTION_PARENT) {
                        radius *= Math.min(r.width(), r.height());
                    }
                    if (st.mUseLevel) {
                        radius *= getLevel() / 10000.0f;
                    }
                    if (radius <= 0) {
                        radius = 0.001f;
                    }
                    mFillPaint.setShader(new RadialGradient(x0, y0, radius, gradientColors,
                            st.mPositions, Shader.TileMode.CLAMP));
                } else {
                    x0 = r.left + (r.right - r.left) * st.mCenterX;
                    y0 = r.top + (r.bottom - r.top) * st.mCenterY;
                    int[] colors = gradientColors;
                    float[] positions = st.mPositions;
                    if (st.mUseLevel) {
                        final int length = gradientColors.length;
                        colors = java.util.Arrays.copyOf(gradientColors, length + 1);
                        colors[length] = gradientColors[length - 1];
                        positions = new float[length + 1];
                        final float level = getLevel() / 10000.0f;
                        final float fraction = 1.0f / (length - 1);
                        for (int i = 0; i < length; i++) {
                            positions[i] = i * fraction * level;
                        }
                        positions[length] = 1.0f;
                    }
                    mFillPaint.setShader(new SweepGradient(x0, y0, colors, positions));
                }
                if (st.mSolidColors == null) {
                    mFillPaint.setColor(Color.BLACK);
                }
            }
        }
        return !mRect.isEmpty();
    }

    @Override
    protected void onBoundsChange(Rect r) {
        super.onBoundsChange(r);
        mRingPath = null;
        mPathIsDirty = true;
        mGradientIsDirty = true;
    }

    @Override
    protected boolean onLevelChange(int level) {
        super.onLevelChange(level);
        mGradientIsDirty = true;
        mPathIsDirty = true;
        invalidateSelf();
        return true;
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        boolean invalidateSelf = false;
        final GradientState s = mGradientState;
        if (s.mSolidColors != null) {
            final int newColor = s.mSolidColors.getColorForState(stateSet, 0);
            if (mFillPaint.getColor() != newColor) {
                mFillPaint.setColor(newColor);
                invalidateSelf = true;
            }
        }
        if (mStrokePaint != null && s.mStrokeColors != null) {
            final int newColor = s.mStrokeColors.getColorForState(stateSet, 0);
            if (mStrokePaint.getColor() != newColor) {
                mStrokePaint.setColor(newColor);
                invalidateSelf = true;
            }
        }
        if (s.mTint != null && s.mTintMode != null) {
            PorterDuffColorFilter f = updateTintFilter(mTintFilter, s.mTint, s.mTintMode);
            if (f != mTintFilter) {
                mTintFilter = f;
                invalidateSelf = true;
            }
        }
        if (invalidateSelf) {
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public boolean isStateful() {
        final GradientState s = mGradientState;
        return super.isStateful()
                || (s.mSolidColors != null && s.mSolidColors.isStateful())
                || (s.mStrokeColors != null && s.mStrokeColors.isStateful())
                || (s.mTint != null && s.mTint.isStateful());
    }

    // ---- properties ----

    @Override
    public boolean getPadding(Rect padding) {
        if (mPadding != null) {
            padding.set(mPadding);
            return true;
        }
        return super.getPadding(padding);
    }

    public void setCornerRadii(float[] radii) {
        mGradientState.setCornerRadii(radii);
        mPathIsDirty = true;
        invalidateSelf();
    }

    public float[] getCornerRadii() {
        float[] radii = mGradientState.mRadiusArray;
        return radii == null ? null : radii.clone();
    }

    public void setCornerRadius(float radius) {
        mGradientState.setCornerRadius(radius);
        mPathIsDirty = true;
        invalidateSelf();
    }

    public float getCornerRadius() {
        return mGradientState.mRadius;
    }

    public void setStroke(int width, int color) {
        setStroke(width, color, 0, 0);
    }

    public void setStroke(int width, ColorStateList colorStateList) {
        setStroke(width, colorStateList, 0, 0);
    }

    public void setStroke(int width, int color, float dashWidth, float dashGap) {
        setStroke(width, ColorStateList.valueOf(color), dashWidth, dashGap);
    }

    public void setStroke(int width, ColorStateList colorStateList, float dashWidth,
            float dashGap) {
        mGradientState.setStroke(width, colorStateList, dashWidth, dashGap);
        Paint p = ensureStrokePaint();
        p.setStrokeWidth(width);
        p.setColor(colorStateList != null ? colorStateList.getColorForState(getState(), 0) : 0);
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public void setSize(int width, int height) {
        mGradientState.setSize(width, height);
        mPathIsDirty = true;
        invalidateSelf();
    }

    public void setShape(int shape) {
        mRingPath = null;
        mPathIsDirty = true;
        mGradientState.setShape(shape);
        invalidateSelf();
    }

    public int getShape() {
        return mGradientState.mShape;
    }

    public void setGradientType(int gradient) {
        mGradientState.mGradient = gradient;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public int getGradientType() {
        return mGradientState.mGradient;
    }

    public void setGradientCenter(float x, float y) {
        mGradientState.mCenterX = x;
        mGradientState.mCenterY = y;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public float getGradientCenterX() {
        return mGradientState.mCenterX;
    }

    public float getGradientCenterY() {
        return mGradientState.mCenterY;
    }

    public void setGradientRadius(float gradientRadius) {
        mGradientState.mGradientRadius = gradientRadius;
        mGradientState.mGradientRadiusType = RADIUS_TYPE_PIXELS;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public float getGradientRadius() {
        if (mGradientState.mGradient != RADIAL_GRADIENT) {
            return 0;
        }
        ensureValidRect();
        return mGradientState.mGradientRadius;
    }

    public void setUseLevel(boolean useLevel) {
        mGradientState.mUseLevel = useLevel;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public boolean getUseLevel() {
        return mGradientState.mUseLevel;
    }

    public Orientation getOrientation() {
        return mGradientState.mOrientation;
    }

    public void setOrientation(Orientation orientation) {
        mGradientState.mOrientation = orientation;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public void setColors(int[] colors) {
        setColors(colors, null);
    }

    public void setColors(int[] colors, float[] offsets) {
        mGradientState.setGradientColors(colors);
        mGradientState.mPositions = offsets;
        mGradientIsDirty = true;
        invalidateSelf();
    }

    public int[] getColors() {
        return mGradientState.mGradientColors == null ? null
                : mGradientState.mGradientColors.clone();
    }

    public void setColor(int argb) {
        mGradientState.setSolidColors(ColorStateList.valueOf(argb));
        mFillPaint.setColor(argb);
        invalidateSelf();
    }

    public void setColor(ColorStateList colorStateList) {
        if (colorStateList == null) {
            setColor(Color.TRANSPARENT);
        } else {
            mGradientState.setSolidColors(colorStateList);
            mFillPaint.setColor(colorStateList.getColorForState(getState(), 0));
            invalidateSelf();
        }
    }

    public ColorStateList getColor() {
        return mGradientState.mSolidColors;
    }

    public void setPadding(int left, int top, int right, int bottom) {
        if (mGradientState.mPadding == null) {
            mGradientState.mPadding = new Rect();
        }
        mGradientState.mPadding.set(left, top, right, bottom);
        mPadding = mGradientState.mPadding;
        invalidateSelf();
    }

    public void setInnerRadiusRatio(float innerRadiusRatio) {
        if (innerRadiusRatio <= 0) {
            throw new IllegalArgumentException("Ratio must be greater than zero");
        }
        mGradientState.mInnerRadiusRatio = innerRadiusRatio;
        mPathIsDirty = true;
        invalidateSelf();
    }

    public float getInnerRadiusRatio() {
        return mGradientState.mInnerRadiusRatio;
    }

    public void setInnerRadius(int innerRadius) {
        mGradientState.mInnerRadius = innerRadius;
        mPathIsDirty = true;
        invalidateSelf();
    }

    public int getInnerRadius() {
        return mGradientState.mInnerRadius;
    }

    public void setThicknessRatio(float thicknessRatio) {
        if (thicknessRatio <= 0) {
            throw new IllegalArgumentException("Ratio must be greater than zero");
        }
        mGradientState.mThicknessRatio = thicknessRatio;
        mPathIsDirty = true;
        invalidateSelf();
    }

    public float getThicknessRatio() {
        return mGradientState.mThicknessRatio;
    }

    public void setThickness(int thickness) {
        mGradientState.mThickness = thickness;
        mPathIsDirty = true;
        invalidateSelf();
    }

    public int getThickness() {
        return mGradientState.mThickness;
    }

    @Override
    public void setDither(boolean dither) {
        if (dither != mGradientState.mDither) {
            mGradientState.mDither = dither;
            invalidateSelf();
        }
    }

    @Override
    public void setAlpha(int alpha) {
        if (alpha != mAlpha) {
            mAlpha = alpha;
            invalidateSelf();
        }
    }

    @Override
    public int getAlpha() {
        return mAlpha;
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (colorFilter != mColorFilter) {
            mColorFilter = colorFilter;
            invalidateSelf();
        }
    }

    @Override
    public ColorFilter getColorFilter() {
        return mColorFilter;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        mGradientState.mTint = tint;
        mTintFilter = updateTintFilter(mTintFilter, tint, mGradientState.mTintMode);
        invalidateSelf();
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        mGradientState.mTintMode = porterDuff(blendMode);
        mTintFilter = updateTintFilter(mTintFilter, mGradientState.mTint,
                mGradientState.mTintMode);
        invalidateSelf();
    }

    @Override
    public void getOutline(android.graphics.Outline outline) {
        final GradientState st = mGradientState;
        final Rect bounds = getBounds();
        // only report non-zero alpha if shape being drawn has consistent opacity over shape.
        // Must either not have a stroke, or have same stroke/fill opacity
        boolean useFillOpacity = isOpaqueOverShape(st) && (st.mStrokeWidth <= 0
                || mStrokePaint == null
                || mStrokePaint.getAlpha() == mFillPaint.getAlpha());
        outline.setAlpha(useFillOpacity ? modulateAlpha(mFillPaint.getAlpha()) / 255.0f : 0.0f);

        switch (st.mShape) {
            case RECTANGLE:
                if (st.mRadiusArray != null) {
                    buildPathIfDirty();
                    outline.setPath(mPath);
                    return;
                }
                float rad = 0;
                if (st.mRadius > 0.0f) {
                    // clamp the radius based on width & height, matching behavior in draw()
                    rad = Math.min(st.mRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
                }
                outline.setRoundRect(bounds, rad);
                return;
            case OVAL:
                outline.setOval(bounds);
                return;
            case LINE:
                // Hairlines (0-width stroke) must have a non-empty outline for
                // shadows to draw correctly, so we'll use a very small width.
                final float halfStrokeWidth = mStrokePaint == null
                        ? 0.0001f : mStrokePaint.getStrokeWidth() * 0.5f;
                final float centerY = bounds.centerY();
                final int top = (int) Math.floor(centerY - halfStrokeWidth);
                final int bottom = (int) Math.ceil(centerY + halfStrokeWidth);
                outline.setRect(bounds.left, top, bounds.right, bottom);
                return;
            default:
                // TODO: support more complex shapes
        }
    }

    /** AOSP {@code GradientState.mOpaqueOverShape}: filled, with only opaque colors. */
    private static boolean isOpaqueOverShape(GradientState st) {
        if (st.mGradientColors != null) {
            return allOpaque(st.mGradientColors);
        }
        return st.mSolidColors != null && st.mSolidColors.isOpaque();
    }

    @Override
    public int getOpacity() {
        final GradientState st = mGradientState;
        boolean opaque = mAlpha == 255 && mColorFilter == null && mTintFilter == null
                && st.mShape == RECTANGLE && st.mRadius <= 0 && st.mRadiusArray == null
                && (st.mStrokeWidth <= 0 || (mStrokePaint != null
                        && (mStrokePaint.getColor() >>> 24) == 255))
                && (st.mGradientColors != null ? allOpaque(st.mGradientColors)
                        : (mFillPaint.getColor() >>> 24) == 255);
        return opaque ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT;
    }

    private static boolean allOpaque(int[] colors) {
        for (int c : colors) {
            if ((c >>> 24) != 255) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int getIntrinsicWidth() {
        return mGradientState.mWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        return mGradientState.mHeight;
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mGradientState.getChangingConfigurations();
    }

    @Override
    public ConstantState getConstantState() {
        mGradientState.mChangingConfigurations = getChangingConfigurations();
        return mGradientState;
    }

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mGradientState = new GradientState(mGradientState);
            updateLocalState();
            mMutated = true;
        }
        return this;
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final GradientState st = mGradientState;
        final TypedArray a = obtainAttributes(r, theme, attrs, SHAPE_ATTRS);
        inflateWithAttributes(a, 0);
        st.mChangingConfigurations |= a.getChangingConfigurations();
        st.mShape = a.getInt(1, st.mShape);
        st.mDither = a.getBoolean(7, st.mDither);
        if (st.mShape == RING) {
            st.mInnerRadius = a.getDimensionPixelSize(4, st.mInnerRadius);
            if (st.mInnerRadius == -1) {
                st.mInnerRadiusRatio = a.getFloat(2, st.mInnerRadiusRatio);
            }
            st.mThickness = a.getDimensionPixelSize(5, st.mThickness);
            if (st.mThickness == -1) {
                st.mThicknessRatio = a.getFloat(3, st.mThicknessRatio);
            }
            st.mUseLevelForShape = a.getBoolean(6, st.mUseLevelForShape);
        }
        final int tintMode = a.getInt(9, -1);
        if (tintMode != -1) {
            st.mTintMode = parseTintMode(tintMode, PorterDuff.Mode.SRC_IN);
        }
        final ColorStateList tint = a.getColorStateList(8);
        if (tint != null) {
            st.mTint = tint;
        }
        a.recycle();

        int type;
        final int innerDepth = parser.getDepth() + 1;
        int depth;
        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                && ((depth = parser.getDepth()) >= innerDepth
                        || type != XmlPullParser.END_TAG)) {
            if (type != XmlPullParser.START_TAG || depth > innerDepth) {
                continue;
            }
            final String name = parser.getName();
            final TypedArray t;
            switch (name) {
                case "size":
                    t = obtainAttributes(r, theme, attrs, SIZE_ATTRS);
                    st.setSize(t.getDimensionPixelSize(0, -1), t.getDimensionPixelSize(1, -1));
                    break;
                case "gradient":
                    t = obtainAttributes(r, theme, attrs, GRADIENT_ATTRS);
                    inflateGradient(t);
                    break;
                case "solid":
                    t = obtainAttributes(r, theme, attrs, SOLID_ATTRS);
                    final ColorStateList solid = t.getColorStateList(0);
                    if (solid != null) {
                        st.setSolidColors(solid);
                    }
                    break;
                case "stroke":
                    t = obtainAttributes(r, theme, attrs, STROKE_ATTRS);
                    final int width = t.getDimensionPixelSize(0, st.mStrokeWidth);
                    final float dashWidth = t.getDimension(2, st.mStrokeDashWidth);
                    final float dashGap = dashWidth != 0 ? t.getDimension(3, st.mStrokeDashGap)
                            : st.mStrokeDashGap;
                    ColorStateList stroke = t.getColorStateList(1);
                    if (stroke == null) {
                        stroke = st.mStrokeColors;
                    }
                    st.setStroke(width, stroke, dashWidth, dashGap);
                    break;
                case "corners":
                    t = obtainAttributes(r, theme, attrs, CORNERS_ATTRS);
                    final int radius = t.getDimensionPixelSize(0, (int) st.mRadius);
                    st.setCornerRadius(radius);
                    final int topLeft = t.getDimensionPixelSize(1, radius);
                    final int topRight = t.getDimensionPixelSize(2, radius);
                    final int bottomLeft = t.getDimensionPixelSize(3, radius);
                    final int bottomRight = t.getDimensionPixelSize(4, radius);
                    if (topLeft != radius || topRight != radius || bottomLeft != radius
                            || bottomRight != radius) {
                        st.setCornerRadii(new float[] {topLeft, topLeft, topRight, topRight,
                                bottomRight, bottomRight, bottomLeft, bottomLeft});
                    }
                    break;
                case "padding":
                    t = obtainAttributes(r, theme, attrs, PADDING_ATTRS);
                    if (st.mPadding == null) {
                        st.mPadding = new Rect();
                    }
                    st.mPadding.set(t.getDimensionPixelOffset(0, st.mPadding.left),
                            t.getDimensionPixelOffset(1, st.mPadding.top),
                            t.getDimensionPixelOffset(2, st.mPadding.right),
                            t.getDimensionPixelOffset(3, st.mPadding.bottom));
                    break;
                default:
                    android.util.Log.w("drawable", "Bad element under <shape>: " + name);
                    continue;
            }
            st.mChangingConfigurations |= t.getChangingConfigurations();
            t.recycle();
        }
        updateLocalState();
    }

    private void inflateGradient(TypedArray a) throws XmlPullParserException {
        final GradientState st = mGradientState;
        final boolean hasCenterColor = a.hasValue(1);
        final int startColor = a.getColor(0, 0);
        final int centerColor = a.getColor(1, 0);
        final int endColor = a.getColor(2, 0);
        if (hasCenterColor) {
            st.mGradientColors = new int[] {startColor, centerColor, endColor};
            st.mPositions = new float[] {0.0f, st.mCenterX != 0.5f ? st.mCenterX : st.mCenterY,
                    1f};
        } else {
            st.mGradientColors = new int[] {startColor, endColor};
        }
        st.mCenterX = floatOrFraction(a, 6, st.mCenterX);
        st.mCenterY = floatOrFraction(a, 7, st.mCenterY);
        if (hasCenterColor) {
            st.mPositions[1] = st.mCenterX != 0.5f ? st.mCenterX : st.mCenterY;
        }
        st.mUseLevel = a.getBoolean(3, st.mUseLevel);
        st.mGradient = a.getInt(5, st.mGradient);
        int angle = (int) a.getFloat(4, st.mAngle);
        st.mAngle = ((angle % 360) + 360) % 360;
        switch (st.mAngle) {
            case 0: st.mOrientation = Orientation.LEFT_RIGHT; break;
            case 45: st.mOrientation = Orientation.BL_TR; break;
            case 90: st.mOrientation = Orientation.BOTTOM_TOP; break;
            case 135: st.mOrientation = Orientation.BR_TL; break;
            case 180: st.mOrientation = Orientation.RIGHT_LEFT; break;
            case 225: st.mOrientation = Orientation.TR_BL; break;
            case 270: st.mOrientation = Orientation.TOP_BOTTOM; break;
            case 315: st.mOrientation = Orientation.TL_BR; break;
            default: break;
        }
        final TypedValue tv = a.peekValue(8);
        if (tv != null) {
            if (tv.type == TypedValue.TYPE_FRACTION) {
                st.mGradientRadius = tv.getFraction(1.0f, 1.0f);
                final int unit = (tv.data >> TypedValue.COMPLEX_UNIT_SHIFT)
                        & TypedValue.COMPLEX_UNIT_MASK;
                st.mGradientRadiusType = unit == TypedValue.COMPLEX_UNIT_FRACTION_PARENT
                        ? RADIUS_TYPE_FRACTION_PARENT : RADIUS_TYPE_FRACTION;
            } else if (tv.type == TypedValue.TYPE_DIMENSION) {
                st.mGradientRadius = tv.getDimension(a.getResources().getDisplayMetrics());
                st.mGradientRadiusType = RADIUS_TYPE_PIXELS;
            } else {
                st.mGradientRadius = tv.getFloat();
                st.mGradientRadiusType = RADIUS_TYPE_PIXELS;
            }
        } else if (st.mGradient == RADIAL_GRADIENT) {
            st.mGradientRadius = 0.5f;
            st.mGradientRadiusType = RADIUS_TYPE_FRACTION;
        }
    }

    private static float floatOrFraction(TypedArray a, int index, float defaultValue) {
        TypedValue tv = a.peekValue(index);
        if (tv == null) {
            return defaultValue;
        }
        return tv.type == TypedValue.TYPE_FRACTION ? tv.getFraction(1.0f, 1.0f) : tv.getFloat();
    }

    public enum Orientation {
        TOP_BOTTOM, TR_BL, RIGHT_LEFT, BR_TL, BOTTOM_TOP, BL_TR, LEFT_RIGHT, TL_BR,
    }

    static final class GradientState extends ConstantState {
        int mChangingConfigurations;
        int mShape = RECTANGLE;
        int mGradient = LINEAR_GRADIENT;
        int mAngle = 0;
        Orientation mOrientation;
        ColorStateList mSolidColors;
        ColorStateList mStrokeColors;
        int[] mGradientColors;
        float[] mPositions;
        int mStrokeWidth = -1;
        float mStrokeDashWidth = 0.0f;
        float mStrokeDashGap = 0.0f;
        float mRadius = 0.0f;
        float[] mRadiusArray = null;
        Rect mPadding = null;
        int mWidth = -1;
        int mHeight = -1;
        float mInnerRadiusRatio = DEFAULT_INNER_RADIUS_RATIO;
        float mThicknessRatio = DEFAULT_THICKNESS_RATIO;
        int mInnerRadius = -1;
        int mThickness = -1;
        boolean mDither = false;
        float mCenterX = 0.5f;
        float mCenterY = 0.5f;
        float mGradientRadius = 0.5f;
        int mGradientRadiusType = RADIUS_TYPE_PIXELS;
        boolean mUseLevel = false;
        boolean mUseLevelForShape = true;
        ColorStateList mTint;
        PorterDuff.Mode mTintMode = DEFAULT_TINT_MODE;

        GradientState(Orientation orientation, int[] gradientColors) {
            mOrientation = orientation;
            setGradientColors(gradientColors);
        }

        GradientState(GradientState orig) {
            mChangingConfigurations = orig.mChangingConfigurations;
            mShape = orig.mShape;
            mGradient = orig.mGradient;
            mAngle = orig.mAngle;
            mOrientation = orig.mOrientation;
            mSolidColors = orig.mSolidColors;
            if (orig.mGradientColors != null) {
                mGradientColors = orig.mGradientColors.clone();
            }
            if (orig.mPositions != null) {
                mPositions = orig.mPositions.clone();
            }
            mStrokeColors = orig.mStrokeColors;
            mStrokeWidth = orig.mStrokeWidth;
            mStrokeDashWidth = orig.mStrokeDashWidth;
            mStrokeDashGap = orig.mStrokeDashGap;
            mRadius = orig.mRadius;
            if (orig.mRadiusArray != null) {
                mRadiusArray = orig.mRadiusArray.clone();
            }
            if (orig.mPadding != null) {
                mPadding = new Rect(orig.mPadding);
            }
            mWidth = orig.mWidth;
            mHeight = orig.mHeight;
            mInnerRadiusRatio = orig.mInnerRadiusRatio;
            mThicknessRatio = orig.mThicknessRatio;
            mInnerRadius = orig.mInnerRadius;
            mThickness = orig.mThickness;
            mDither = orig.mDither;
            mCenterX = orig.mCenterX;
            mCenterY = orig.mCenterY;
            mGradientRadius = orig.mGradientRadius;
            mGradientRadiusType = orig.mGradientRadiusType;
            mUseLevel = orig.mUseLevel;
            mUseLevelForShape = orig.mUseLevelForShape;
            mTint = orig.mTint;
            mTintMode = orig.mTintMode;
        }

        void setShape(int shape) {
            mShape = shape;
        }

        void setGradientColors(int[] colors) {
            mGradientColors = colors;
            mSolidColors = null;
        }

        void setSolidColors(ColorStateList colors) {
            mGradientColors = null;
            mSolidColors = colors;
        }

        void setStroke(int width, ColorStateList colors, float dashWidth, float dashGap) {
            mStrokeWidth = width;
            mStrokeColors = colors;
            mStrokeDashWidth = dashWidth;
            mStrokeDashGap = dashGap;
        }

        void setCornerRadius(float radius) {
            if (radius < 0) {
                radius = 0;
            }
            mRadius = radius;
            mRadiusArray = null;
        }

        void setCornerRadii(float[] radii) {
            mRadiusArray = radii;
            if (radii == null) {
                mRadius = 0;
            }
        }

        void setSize(int width, int height) {
            mWidth = width;
            mHeight = height;
        }

        @Override
        public Drawable newDrawable() {
            return new GradientDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new GradientDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
