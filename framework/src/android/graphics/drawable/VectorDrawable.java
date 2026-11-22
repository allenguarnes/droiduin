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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/VectorDrawable.java,
// libs/hwui/VectorDrawable.cpp and core/java/android/content/res/GradientColor.java
// @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.FloatProperty;
import android.util.IntProperty;
import android.util.LayoutDirection;
import android.util.PathParser;
import android.util.Property;
import android.util.TypedValue;

import droiduin.graphics.DisplayList;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A {@code <vector>} drawable: a tree of groups (transforms), clip paths and paths (fill and
 * stroke with solid colors, color state lists or {@code <gradient>}s, trims).
 *
 * <p>As in hwui, the tree is rasterized into a cached bitmap at the drawn size (the bounds
 * times the canvas scale, at most 2048 px a side), and a draw records one bitmap draw whose
 * paint applies the root alpha and the tint or color filter. In raster, replaying the paths of
 * a tinted 48 px Material icon took 10.5 us against 5.3 us for its tinted rendition, and a GPU
 * backend uploads a bitmap once while it would tessellate the paths every frame. The
 * renditions and their paint live in the shared constant state,
 * {@value VectorDrawableState#RENDITIONS} sizes at most, so icons repeated in a list share
 * one bitmap and one paint record; they are redrawn only when a color changes (a stateful
 * color list), never for tint, alpha or filters. Path data is parsed once per string
 * ({@link PathParser}); trims and group matrices are computed at inflation.
 *
 * <p>A rendition is never drawn over: a content change rasterizes a new bitmap, since recorded
 * frames (which the render thread may be replaying) still draw the old one. While an
 * {@link AnimatedVectorDrawable} animates the tree, the tree is drawn directly (its paths are
 * recorded): re-rasterizing every frame would cost the main thread a raster per frame and churn
 * bitmaps. Named groups, paths and the root are its animation targets; their animatable
 * attributes are {@link Property} objects ({@link VNode#getProperty}).
 *
 * <p>Themes resolve while inflating; {@code ?attr} references that no theme resolves are left
 * at their defaults.
 */
public class VectorDrawable extends Drawable {
    private static final int[] VECTOR_ATTRS = {
        android.R.attr.name,
        android.R.attr.tint,
        android.R.attr.height,
        android.R.attr.width,
        android.R.attr.alpha,
        android.R.attr.autoMirrored,
        android.R.attr.tintMode,
        android.R.attr.viewportWidth,
        android.R.attr.viewportHeight,
        android.R.attr.opticalInsetLeft,
        android.R.attr.opticalInsetTop,
        android.R.attr.opticalInsetRight,
        android.R.attr.opticalInsetBottom,
    };
    private static final int[] GROUP_ATTRS = {
        android.R.attr.name,
        android.R.attr.pivotX,
        android.R.attr.pivotY,
        android.R.attr.scaleX,
        android.R.attr.scaleY,
        android.R.attr.rotation,
        android.R.attr.translateX,
        android.R.attr.translateY,
    };
    private static final int[] PATH_ATTRS = {
        android.R.attr.name,
        android.R.attr.fillColor,
        android.R.attr.pathData,
        android.R.attr.strokeColor,
        android.R.attr.strokeWidth,
        android.R.attr.strokeAlpha,
        android.R.attr.fillAlpha,
        android.R.attr.strokeLineCap,
        android.R.attr.strokeLineJoin,
        android.R.attr.strokeMiterLimit,
        android.R.attr.trimPathStart,
        android.R.attr.trimPathEnd,
        android.R.attr.trimPathOffset,
        android.R.attr.fillType,
    };
    private static final int[] CLIP_PATH_ATTRS = {android.R.attr.name, android.R.attr.pathData};
    private static final int[] GRADIENT_ATTRS = {
        android.R.attr.startColor,
        android.R.attr.centerColor,
        android.R.attr.endColor,
        android.R.attr.type,
        android.R.attr.gradientRadius,
        android.R.attr.centerX,
        android.R.attr.centerY,
        android.R.attr.startX,
        android.R.attr.startY,
        android.R.attr.endX,
        android.R.attr.endY,
        android.R.attr.tileMode,
    };
    private static final int[] GRADIENT_ITEM_ATTRS = {android.R.attr.color, android.R.attr.offset};

    /** Records renditions; one per thread, reused. */
    private static final ThreadLocal<DisplayList> sRecorder =
            ThreadLocal.withInitial(DisplayList::new);

    private VectorDrawableState mVectorState;
    private boolean mMutated;
    private ColorFilter mColorFilter;
    /** Draws the rendition with {@link #mColorFilter}; created when one is set. */
    private Paint mFilterPaint;
    private final Matrix mTmpMatrix = new Matrix();
    private final float[] mTmpValues = new float[9];
    private final Rect mTmpRect = new Rect();

    /** While an AnimatedVectorDrawable animates this tree: drawn directly, not cached. */
    private boolean mAnimating;

    private int mTargetDensity;
    private int mDpiScaledWidth;
    private int mDpiScaledHeight;
    private Insets mDpiScaledInsets = Insets.NONE;
    private boolean mDpiScaledDirty = true;

    public VectorDrawable() {
        this(new VectorDrawableState(), null);
    }

    private VectorDrawable(VectorDrawableState state, Resources res) {
        mVectorState = state;
        updateLocalState(res);
    }

    private void updateLocalState(Resources res) {
        final int density = resolveDensity(res, mVectorState.mDensity);
        if (mTargetDensity != density) {
            mTargetDensity = density;
            mDpiScaledDirty = true;
        }
        updateTint();
    }

    /**
     * The tint filter for this drawable's state. It lives in the constant state: instances that
     * share it are in the same state, since a stateful tint mutates the drawable first.
     */
    private void updateTint() {
        final VectorDrawableState state = mVectorState;
        state.mTintFilter = updateTintFilter(state.mTintFilter, state.mTint, state.mTintMode);
    }

    // ---- drawing ----

    @Override
    public void draw(Canvas canvas) {
        final Rect b = getBounds();
        final int w = b.width();
        final int h = b.height();
        final VectorDrawableState state = mVectorState;
        final int alpha = (int) (state.mRootAlpha * 255);
        if (w <= 0 || h <= 0 || alpha <= 0 || state.mRootGroup == null) {
            return;
        }
        // The rendition follows the canvas scale unless it rotates or skews (hwui).
        final float[] v = mTmpValues;
        canvas.getMatrix(mTmpMatrix);
        mTmpMatrix.getValues(v);
        float sx = 1;
        float sy = 1;
        if (v[Matrix.MSKEW_X] == 0 && v[Matrix.MSKEW_Y] == 0) {
            sx = Math.abs(v[Matrix.MSCALE_X]);
            sy = Math.abs(v[Matrix.MSCALE_Y]);
        }
        final int rw = Math.min(VectorDrawableState.MAX_RENDITION, (int) (w * sx));
        final int rh = Math.min(VectorDrawableState.MAX_RENDITION, (int) (h * sy));
        if (rw <= 0 || rh <= 0) {
            return;
        }
        if (mAnimating) {
            drawTree(canvas, b, alpha);
            return;
        }
        final Bitmap rendition = state.rendition(rw, rh);
        // Color filters override tint filters (AOSP). Without one, every instance of the state
        // draws with the state's paint, so icons repeated in a list share one paint record.
        final ColorFilter filter;
        final Paint p;
        if (mColorFilter != null) {
            filter = mColorFilter;
            if (mFilterPaint == null) {
                mFilterPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
            }
            p = mFilterPaint;
        } else {
            filter = state.mTintFilter;
            p = state.mPaint;
        }
        if (p.getAlpha() != alpha) {
            p.setAlpha(alpha);
        }
        if (p.getColorFilter() != filter) {
            p.setColorFilter(filter);
        }
        if (isAutoMirrored() && getLayoutDirection() == LayoutDirection.RTL) {
            final int save = canvas.save();
            canvas.translate(b.right, b.top);
            canvas.scale(-1f, 1f);
            mTmpRect.set(0, 0, w, h);
            canvas.drawBitmap(rendition, null, mTmpRect, p);
            canvas.restoreToCount(save);
        } else {
            canvas.drawBitmap(rendition, null, b, p);
        }
    }

    /**
     * Draws the tree into {@code canvas} at {@code b}: a layer applies the root alpha and the
     * tint or color filter, as the rendition's paint does.
     */
    private void drawTree(Canvas canvas, Rect b, int alpha) {
        final VectorDrawableState state = mVectorState;
        final ColorFilter filter = mColorFilter != null ? mColorFilter : state.mTintFilter;
        final int save = canvas.save();
        if (alpha < 255 || filter != null) {
            final Paint p = state.mPaint;
            p.setAlpha(alpha);
            p.setColorFilter(filter);
            canvas.saveLayer(b.left, b.top, b.right, b.bottom, p);
        }
        canvas.clipRect(b);
        if (isAutoMirrored() && getLayoutDirection() == LayoutDirection.RTL) {
            canvas.translate(b.right, b.top);
            canvas.scale(-1f, 1f);
        } else {
            canvas.translate(b.left, b.top);
        }
        canvas.scale(b.width() / state.mViewportWidth, b.height() / state.mViewportHeight);
        state.mRootGroup.prepare();
        state.mRootGroup.drawChildren(canvas);
        canvas.restoreToCount(save);
    }

    /**
     * Set by AnimatedVectorDrawable while its animators run. When the animation stops, the
     * cached renditions are redrawn with the final values.
     */
    void setAnimating(boolean animating) {
        if (mAnimating && !animating) {
            mVectorState.mContent++;
        }
        mAnimating = animating;
    }

    /** The node named {@code name} (or the state, for the root's name), or null. */
    Object getTargetByName(String name) {
        return mVectorState.getTargetByName(name);
    }

    // ---- alpha, filters, tint, state ----

    @Override
    public int getAlpha() {
        return (int) (mVectorState.mRootAlpha * 255);
    }

    @Override
    public void setAlpha(int alpha) {
        final float a = alpha / 255f;
        if (mVectorState.mRootAlpha != a) {
            mVectorState.mRootAlpha = a;
            invalidateSelf();
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        mColorFilter = colorFilter;
        invalidateSelf();
    }

    @Override
    public ColorFilter getColorFilter() {
        return mColorFilter;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        if (mVectorState.mTint != tint) {
            mVectorState.mTint = tint;
            updateTint();
            invalidateSelf();
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        final PorterDuff.Mode mode = porterDuff(blendMode);
        if (mVectorState.mTintMode != mode) {
            mVectorState.mTintMode = mode;
            updateTint();
            invalidateSelf();
        }
    }

    @Override
    public boolean isStateful() {
        return mVectorState.isStateful();
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        // A stateful tree is mutated so the state change does not reach shared instances.
        if (isStateful()) {
            mutate();
        }
        final VectorDrawableState state = mVectorState;
        boolean changed = state.mRootGroup != null && state.mRootGroup.onStateChange(stateSet);
        if (changed) {
            state.mContent++;
        }
        if (state.mTint != null && state.mTintMode != null) {
            updateTint();
            changed = true;
        }
        return changed;
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mVectorState.mAutoMirrored != mirrored) {
            mVectorState.mAutoMirrored = mirrored;
            invalidateSelf();
        }
    }

    @Override
    public boolean isAutoMirrored() {
        return mVectorState.mAutoMirrored;
    }

    @Override
    public int getOpacity() {
        return getAlpha() == 0 ? PixelFormat.TRANSPARENT : PixelFormat.TRANSLUCENT;
    }

    // ---- size ----

    @Override
    public int getIntrinsicWidth() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledHeight;
    }

    @Override
    public Insets getOpticalInsets() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledInsets;
    }

    /** Sizes at the inflation density scaled to the target density (AOSP). */
    private void computeVectorSize() {
        final VectorDrawableState state = mVectorState;
        final Insets insets = state.mOpticalInsets;
        final int source = state.mDensity;
        final int target = mTargetDensity;
        if (target != source) {
            mDpiScaledWidth = scaleFromDensity(state.mBaseWidth, source, target, true);
            mDpiScaledHeight = scaleFromDensity(state.mBaseHeight, source, target, true);
            mDpiScaledInsets = Insets.of(scaleFromDensity(insets.left, source, target, false),
                    scaleFromDensity(insets.top, source, target, false),
                    scaleFromDensity(insets.right, source, target, false),
                    scaleFromDensity(insets.bottom, source, target, false));
        } else {
            mDpiScaledWidth = state.mBaseWidth;
            mDpiScaledHeight = state.mBaseHeight;
            mDpiScaledInsets = insets;
        }
        mDpiScaledDirty = false;
    }

    /** AOSP {@code Drawable.scaleFromDensity}. */
    private static int scaleFromDensity(int pixels, int sourceDensity, int targetDensity,
            boolean isSize) {
        if (pixels == 0 || sourceDensity == targetDensity) {
            return pixels;
        }
        final float result = pixels * targetDensity / (float) sourceDensity;
        if (!isSize) {
            return (int) result;
        }
        final int rounded = Math.round(result);
        if (rounded != 0) {
            return rounded;
        }
        return pixels > 0 ? 1 : -1;
    }

    // ---- state sharing ----

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mVectorState = new VectorDrawableState(mVectorState);
            mMutated = true;
        }
        return this;
    }

    @Override
    public ConstantState getConstantState() {
        mVectorState.mChangingConfigurations = getChangingConfigurations();
        return mVectorState;
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mVectorState.mChangingConfigurations;
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final VectorDrawableState state = mVectorState;
        state.mRootGroup = new VGroup();
        state.mContent++;
        state.mDensity = resolveDensity(r, 0);

        final TypedArray a = obtainAttributes(r, theme, attrs, VECTOR_ATTRS);
        try {
            updateStateFromTypedArray(a);
        } finally {
            a.recycle();
        }
        mDpiScaledDirty = true;
        inflateChildElements(r, parser, attrs, theme);
        updateLocalState(r);
    }

    private void updateStateFromTypedArray(TypedArray a) throws XmlPullParserException {
        final VectorDrawableState state = mVectorState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        final String name = a.getString(0);
        if (name != null) {
            state.mRootName = name;
        }
        final int tintMode = a.getInt(6, -1);
        if (tintMode != -1) {
            state.mTintMode = parseTintMode(tintMode, PorterDuff.Mode.SRC_IN);
        }
        final ColorStateList tint = colorStateList(a, 1);
        if (tint != null) {
            state.mTint = tint;
        }
        state.mAutoMirrored = a.getBoolean(5, state.mAutoMirrored);
        state.mViewportWidth = a.getFloat(7, state.mViewportWidth);
        state.mViewportHeight = a.getFloat(8, state.mViewportHeight);
        if (state.mViewportWidth <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires viewportWidth > 0");
        } else if (state.mViewportHeight <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires viewportHeight > 0");
        }
        state.mBaseWidth = a.getDimensionPixelSize(3, state.mBaseWidth);
        state.mBaseHeight = a.getDimensionPixelSize(2, state.mBaseHeight);
        if (state.mBaseWidth <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires width > 0");
        } else if (state.mBaseHeight <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires height > 0");
        }
        final Insets i = state.mOpticalInsets;
        state.mOpticalInsets = Insets.of(a.getDimensionPixelOffset(9, i.left),
                a.getDimensionPixelOffset(10, i.top), a.getDimensionPixelOffset(11, i.right),
                a.getDimensionPixelOffset(12, i.bottom));
        state.mRootAlpha = a.getFloat(4, state.mRootAlpha);
    }

    private void inflateChildElements(Resources res, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final VectorDrawableState state = mVectorState;
        boolean noPathTag = true;
        // The top of the stack is the current group.
        final ArrayList<VGroup> groups = new ArrayList<>();
        groups.add(state.mRootGroup);
        int eventType = parser.getEventType();
        final int innerDepth = parser.getDepth() + 1;
        while (eventType != XmlPullParser.END_DOCUMENT
                && (parser.getDepth() >= innerDepth || eventType != XmlPullParser.END_TAG)) {
            if (eventType == XmlPullParser.START_TAG) {
                final String tagName = parser.getName();
                final VGroup current = groups.get(groups.size() - 1);
                if ("path".equals(tagName)) {
                    final VFullPath path = new VFullPath();
                    path.inflate(res, attrs, theme);
                    current.mChildren.add(path);
                    noPathTag = false;
                    state.mChangingConfigurations |= path.mChangingConfigurations;
                } else if ("clip-path".equals(tagName)) {
                    final VClipPath path = new VClipPath();
                    path.inflate(res, attrs, theme);
                    current.mChildren.add(path);
                    current.mHasClip = true;
                } else if ("group".equals(tagName)) {
                    final VGroup group = new VGroup();
                    group.inflate(res, attrs, theme);
                    current.mChildren.add(group);
                    groups.add(group);
                    state.mChangingConfigurations |= group.mChangingConfigurations;
                }
            } else if (eventType == XmlPullParser.END_TAG && "group".equals(parser.getName())) {
                groups.remove(groups.size() - 1);
            }
            eventType = parser.next();
        }
        if (noPathTag) {
            throw new XmlPullParserException("no path defined");
        }
    }

    /** A color attribute; transparent when unset or an unresolved theme attribute. */
    private static int color(TypedArray a, int index) {
        final TypedValue v = a.peekValue(index);
        return v == null || v.type == TypedValue.TYPE_ATTRIBUTE ? 0 : a.getColor(index, 0);
    }

    /** A color state list attribute, or null when unset or an unresolved theme attribute. */
    private static ColorStateList colorStateList(TypedArray a, int index) {
        final TypedValue v = a.peekValue(index);
        if (v == null || v.type == TypedValue.TYPE_ATTRIBUTE) {
            return null;
        }
        return a.getColorStateList(index);
    }

    /**
     * A color attribute: a {@link ColorStateList}, a {@link Gradient} (a {@code <gradient>}
     * resource, as {@code <aapt:attr>} inlines), or null when unset or an unresolved theme
     * attribute (AOSP {@code TypedArray.getComplexColor}).
     */
    static Object complexColor(Resources r, Resources.Theme theme, TypedArray a, int index)
            throws XmlPullParserException, IOException {
        final TypedValue v = a.peekValue(index);
        if (v == null || v.type == TypedValue.TYPE_ATTRIBUTE) {
            return null;
        }
        if (v.type == TypedValue.TYPE_STRING && v.resourceId != 0 && v.string != null
                && v.string.toString().endsWith(".xml")) {
            try (XmlResourceParser p = r.getXml(v.resourceId)) {
                int type;
                while ((type = p.next()) != XmlPullParser.START_TAG
                        && type != XmlPullParser.END_DOCUMENT) {
                    // Find the root element.
                }
                if (type == XmlPullParser.START_TAG && "gradient".equals(p.getName())) {
                    return Gradient.inflate(r, theme, p, p);
                }
            }
        }
        return a.getColorStateList(index);
    }

    // ---- the tree ----

    /** A {@code <gradient>} color: its shader, and its first color as the default. */
    static final class Gradient {
        final Shader mShader;
        final int mDefaultColor;

        private Gradient(Shader shader, int[] colors) {
            mShader = shader;
            mDefaultColor = colors[0];
        }

        /** AOSP {@code GradientColor.inflate}: root attributes, then {@code <item>} stops. */
        static Gradient inflate(Resources r, Resources.Theme theme, XmlPullParser parser,
                AttributeSet attrs) throws XmlPullParserException, IOException {
            final TypedArray a = obtainAttributes(r, theme, attrs, GRADIENT_ATTRS);
            final int startColor = color(a, 0);
            final boolean hasCenterColor = a.hasValue(1);
            final int centerColor = color(a, 1);
            final int endColor = color(a, 2);
            final int type = a.getInt(3, GradientDrawable.LINEAR_GRADIENT);
            final float radius = a.getFloat(4, 0);
            final float cx = a.getFloat(5, 0);
            final float cy = a.getFloat(6, 0);
            final float x0 = a.getFloat(7, 0);
            final float y0 = a.getFloat(8, 0);
            final float x1 = a.getFloat(9, 0);
            final float y1 = a.getFloat(10, 0);
            final int tileMode = a.getInt(11, 0);
            a.recycle();
            if (radius <= 0 && type == GradientDrawable.RADIAL_GRADIENT) {
                throw new XmlPullParserException(
                        "<gradient> tag requires 'gradientRadius' attribute with radial type");
            }

            int[] colors = new int[4];
            float[] offsets = new float[4];
            int n = 0;
            final int innerDepth = parser.getDepth() + 1;
            int t;
            int depth;
            while ((t = parser.next()) != XmlPullParser.END_DOCUMENT
                    && ((depth = parser.getDepth()) >= innerDepth
                            || t != XmlPullParser.END_TAG)) {
                if (t != XmlPullParser.START_TAG || depth > innerDepth
                        || !"item".equals(parser.getName())) {
                    continue;
                }
                final TypedArray item = obtainAttributes(r, theme, attrs, GRADIENT_ITEM_ATTRS);
                if (!item.hasValue(0) || !item.hasValue(1)) {
                    item.recycle();
                    throw new XmlPullParserException(parser.getPositionDescription()
                            + ": <item> tag requires a 'color' attribute and a 'offset' "
                            + "attribute!");
                }
                if (n == colors.length) {
                    colors = java.util.Arrays.copyOf(colors, n * 2);
                    offsets = java.util.Arrays.copyOf(offsets, n * 2);
                }
                colors[n] = color(item, 0);
                offsets[n] = item.getFloat(1, 0);
                n++;
                item.recycle();
            }
            if (n > 0) {
                colors = java.util.Arrays.copyOf(colors, n);
                offsets = java.util.Arrays.copyOf(offsets, n);
            } else if (hasCenterColor) {
                colors = new int[] {startColor, centerColor, endColor};
                offsets = new float[] {0f, 0.5f, 1f};
            } else {
                colors = new int[] {startColor, endColor};
                offsets = null;
            }
            if (colors.length < 2) {
                // Skia needs two stops; one stop is a solid color.
                colors = new int[] {colors[0], colors[0]};
                offsets = null;
            }
            final Shader.TileMode tile = tileMode == 1 ? Shader.TileMode.REPEAT
                    : tileMode == 2 ? Shader.TileMode.MIRROR : Shader.TileMode.CLAMP;
            final Shader shader;
            if (type == GradientDrawable.LINEAR_GRADIENT) {
                shader = new LinearGradient(x0, y0, x1, y1, colors, offsets, tile);
            } else if (type == GradientDrawable.RADIAL_GRADIENT) {
                shader = new RadialGradient(cx, cy, radius, colors, offsets, tile);
            } else {
                shader = new SweepGradient(cx, cy, colors, offsets);
            }
            return new Gradient(shader, colors);
        }
    }

    /**
     * A tree node. Copies share immutable data (parsed paths, shaders, color lists). Named
     * nodes are AnimatedVectorDrawable targets: their animatable attributes have setters and
     * {@link Property} objects ({@link #getProperty}), which animators use instead of
     * reflection.
     */
    abstract static class VNode {
        int mChangingConfigurations;
        String mName;

        abstract VNode copy();

        /** The animatable property {@code name} of this node, or null. */
        Property getProperty(String name) {
            return null;
        }

        /** Adds this node and its named descendants to {@code targets}. */
        void collectTargets(HashMap<String, Object> targets) {
            if (mName != null) {
                targets.put(mName, this);
            }
        }

        abstract boolean isStateful();

        abstract boolean onStateChange(int[] state);

        /** Updates the paints from the current colors. */
        abstract void prepare();

        abstract void draw(Canvas canvas);
    }

    static final class VGroup extends VNode {
        /** Animatable attributes, indexed as in {@link #getFloat}. */
        private static final String[] PROPERTY_NAMES = {"translateX", "translateY", "scaleX",
            "scaleY", "pivotX", "pivotY", "rotation"};
        private static final Property[] PROPERTIES = new Property[PROPERTY_NAMES.length];

        static {
            for (int i = 0; i < PROPERTIES.length; i++) {
                final int index = i;
                PROPERTIES[i] = new FloatProperty<VGroup>(PROPERTY_NAMES[i]) {
                    @Override
                    public void setValue(VGroup g, float v) {
                        g.setFloat(index, v);
                    }

                    @Override
                    public Float get(VGroup g) {
                        return g.getFloat(index);
                    }
                };
            }
        }

        final ArrayList<VNode> mChildren;
        float mPivotX;
        float mPivotY;
        float mScaleX = 1;
        float mScaleY = 1;
        float mRotate;
        float mTranslateX;
        float mTranslateY;
        /** The group transform, null when identity; owned by this node. */
        Matrix mMatrix;
        /** Whether a child is a clip path, whose clip ends with the group. */
        boolean mHasClip;

        VGroup() {
            mChildren = new ArrayList<>();
        }

        private VGroup(VGroup g) {
            mChildren = new ArrayList<>(g.mChildren.size());
            for (VNode n : g.mChildren) {
                mChildren.add(n.copy());
            }
            mName = g.mName;
            mPivotX = g.mPivotX;
            mPivotY = g.mPivotY;
            mScaleX = g.mScaleX;
            mScaleY = g.mScaleY;
            mRotate = g.mRotate;
            mTranslateX = g.mTranslateX;
            mTranslateY = g.mTranslateY;
            mMatrix = g.mMatrix != null ? new Matrix(g.mMatrix) : null;
            mHasClip = g.mHasClip;
            mChangingConfigurations = g.mChangingConfigurations;
        }

        @Override
        VNode copy() {
            return new VGroup(this);
        }

        void inflate(Resources res, AttributeSet attrs, Resources.Theme theme) {
            final TypedArray a = obtainAttributes(res, theme, attrs, GROUP_ATTRS);
            mChangingConfigurations |= a.getChangingConfigurations();
            mName = a.getString(0);
            mPivotX = a.getFloat(1, 0);
            mPivotY = a.getFloat(2, 0);
            mScaleX = a.getFloat(3, 1);
            mScaleY = a.getFloat(4, 1);
            mRotate = a.getFloat(5, 0);
            mTranslateX = a.getFloat(6, 0);
            mTranslateY = a.getFloat(7, 0);
            a.recycle();
            updateLocalMatrix();
        }

        /** hwui {@code Group::getLocalMatrix}; reuses this node's matrix. */
        private void updateLocalMatrix() {
            Matrix m = mMatrix;
            if (m == null) {
                m = new Matrix();
            } else {
                m.reset();
            }
            m.postTranslate(-mPivotX, -mPivotY);
            m.postScale(mScaleX, mScaleY);
            m.postRotate(mRotate, 0, 0);
            m.postTranslate(mTranslateX + mPivotX, mTranslateY + mPivotY);
            // An identity matrix is dropped, unless it is being animated (kept to reuse).
            mMatrix = m.isIdentity() && mMatrix == null ? null : m;
        }

        @Override
        Property getProperty(String name) {
            for (int i = 0; i < PROPERTY_NAMES.length; i++) {
                if (PROPERTY_NAMES[i].equals(name)) {
                    return PROPERTIES[i];
                }
            }
            return null;
        }

        @Override
        void collectTargets(HashMap<String, Object> targets) {
            super.collectTargets(targets);
            for (int i = 0, n = mChildren.size(); i < n; i++) {
                mChildren.get(i).collectTargets(targets);
            }
        }

        float getFloat(int index) {
            switch (index) {
                case 0: return mTranslateX;
                case 1: return mTranslateY;
                case 2: return mScaleX;
                case 3: return mScaleY;
                case 4: return mPivotX;
                case 5: return mPivotY;
                default: return mRotate;
            }
        }

        /** Sets an attribute of {@link #PROPERTY_NAMES} and updates the matrix. */
        void setFloat(int index, float v) {
            switch (index) {
                case 0: mTranslateX = v; break;
                case 1: mTranslateY = v; break;
                case 2: mScaleX = v; break;
                case 3: mScaleY = v; break;
                case 4: mPivotX = v; break;
                case 5: mPivotY = v; break;
                default: mRotate = v; break;
            }
            updateLocalMatrix();
        }

        @Override
        boolean isStateful() {
            for (VNode n : mChildren) {
                if (n.isStateful()) {
                    return true;
                }
            }
            return false;
        }

        @Override
        boolean onStateChange(int[] state) {
            boolean changed = false;
            for (VNode n : mChildren) {
                changed |= n.onStateChange(state);
            }
            return changed;
        }

        @Override
        void prepare() {
            for (int i = 0, n = mChildren.size(); i < n; i++) {
                mChildren.get(i).prepare();
            }
        }

        @Override
        void draw(Canvas canvas) {
            if (mMatrix == null && !mHasClip) {
                drawChildren(canvas);
                return;
            }
            final int save = canvas.save();
            if (mMatrix != null) {
                canvas.concat(mMatrix);
            }
            drawChildren(canvas);
            canvas.restoreToCount(save);
        }

        void drawChildren(Canvas canvas) {
            for (int i = 0, n = mChildren.size(); i < n; i++) {
                mChildren.get(i).draw(canvas);
            }
        }
    }

    /**
     * The path data of a clip path or path. The parsed path is shared through the parser cache
     * until {@code pathData} is animated; then the node resolves its morphed data into a path
     * of its own.
     */
    abstract static class VPath extends VNode {
        static final Property<VPath, PathParser.PathData> PATH_DATA =
                new Property<VPath, PathParser.PathData>(PathParser.PathData.class, "pathData") {
                    @Override
                    public void set(VPath p, PathParser.PathData data) {
                        p.setPathData(data);
                    }

                    @Override
                    public PathParser.PathData get(VPath p) {
                        return p.getPathData();
                    }
                };

        String mPathString;
        /** The path drawn or clipped to; {@link #mOwnsPath} when it may be mutated. */
        Path mPath;
        boolean mOwnsPath;
        /** The animated data, created when {@code pathData} is first animated. */
        PathParser.PathData mPathData;

        VPath() {}

        VPath(VPath p) {
            mName = p.mName;
            mPathString = p.mPathString;
            mOwnsPath = p.mOwnsPath;
            mPath = p.mOwnsPath ? new Path(p.mPath) : p.mPath;
            mPathData = p.mPathData != null ? new PathParser.PathData(p.mPathData) : null;
            mChangingConfigurations = p.mChangingConfigurations;
        }

        void setPathString(String data) {
            mPathString = data;
            mPath = data != null ? PathParser.sharedPath(data) : new Path();
        }

        @Override
        Property getProperty(String name) {
            return "pathData".equals(name) ? PATH_DATA : null;
        }

        PathParser.PathData getPathData() {
            if (mPathData == null) {
                mPathData = mPathString != null ? new PathParser.PathData(mPathString)
                        : new PathParser.PathData();
            }
            return mPathData;
        }

        void setPathData(PathParser.PathData data) {
            if (mPathData == null) {
                mPathData = new PathParser.PathData(data);
            } else {
                mPathData.setPathData(data);
            }
            if (!mOwnsPath) {
                mPath = new Path();
                mOwnsPath = true;
            }
            PathParser.createPathFromPathData(mPath, mPathData);
            onPathChanged();
        }

        /** Rebuilds what derives from {@link #mPath}. */
        void onPathChanged() {}
    }

    static final class VClipPath extends VPath {
        VClipPath() {}

        private VClipPath(VClipPath c) {
            super(c);
        }

        @Override
        VNode copy() {
            return new VClipPath(this);
        }

        void inflate(Resources r, AttributeSet attrs, Resources.Theme theme) {
            final TypedArray a = obtainAttributes(r, theme, attrs, CLIP_PATH_ATTRS);
            mName = a.getString(0);
            setPathString(a.getString(1));
            a.recycle();
        }

        @Override
        boolean isStateful() {
            return false;
        }

        @Override
        boolean onStateChange(int[] state) {
            return false;
        }

        @Override
        void prepare() {}

        @Override
        void draw(Canvas canvas) {
            canvas.clipPath(mPath);
        }
    }

    static final class VFullPath extends VPath {
        /** Animatable attributes, indexed as in {@link #getFloat}; colors are ints. */
        private static final String[] PROPERTY_NAMES = {"strokeWidth", "strokeColor",
            "strokeAlpha", "fillColor", "fillAlpha", "trimPathStart", "trimPathEnd",
            "trimPathOffset"};
        private static final Property[] PROPERTIES = new Property[PROPERTY_NAMES.length];

        static {
            for (int i = 0; i < PROPERTIES.length; i++) {
                final int index = i;
                PROPERTIES[i] = index == 1 || index == 3
                        ? new IntProperty<VFullPath>(PROPERTY_NAMES[i]) {
                            @Override
                            public void setValue(VFullPath p, int v) {
                                if (index == 1) {
                                    p.setStrokeColor(v);
                                } else {
                                    p.setFillColor(v);
                                }
                            }

                            @Override
                            public Integer get(VFullPath p) {
                                return index == 1 ? p.mStrokeColor : p.mFillColor;
                            }
                        }
                        : new FloatProperty<VFullPath>(PROPERTY_NAMES[i]) {
                            @Override
                            public void setValue(VFullPath p, float v) {
                                p.setFloat(index, v);
                            }

                            @Override
                            public Float get(VFullPath p) {
                                return p.getFloat(index);
                            }
                        };
            }
        }

        /**
         * The path drawn: {@link #mPath} trimmed and with the fill type (a path of this node's
         * own, rebuilt in place), or {@link #mPath} itself.
         */
        Path mRenderPath;
        /** The render path when it is not {@link #mPath}; reused across rebuilds. */
        private Path mBuffer;
        /** Measures {@link #mPath} for trims; created on the first trim. */
        private PathMeasure mMeasure;
        private Path mMeasured;
        /** Color state lists kept only when stateful. */
        ColorStateList mFillColors;
        ColorStateList mStrokeColors;
        Gradient mFillGradient;
        Gradient mStrokeGradient;
        int mFillColor = Color.TRANSPARENT;
        int mStrokeColor = Color.TRANSPARENT;
        float mFillAlpha = 1;
        float mStrokeAlpha = 1;
        float mStrokeWidth;
        int mCap;
        int mJoin;
        float mMiter = 4;
        float mTrimStart;
        float mTrimEnd = 1;
        float mTrimOffset;
        int mFillType;
        final Paint mFillPaint;
        final Paint mStrokePaint;

        VFullPath() {
            mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        }

        private VFullPath(VFullPath p) {
            super(p);
            if (p.mRenderPath == p.mPath) {
                mRenderPath = mPath;
            } else {
                mBuffer = new Path(p.mRenderPath);
                mRenderPath = mBuffer;
            }
            mFillColors = p.mFillColors;
            mStrokeColors = p.mStrokeColors;
            mFillGradient = p.mFillGradient;
            mStrokeGradient = p.mStrokeGradient;
            mFillColor = p.mFillColor;
            mStrokeColor = p.mStrokeColor;
            mFillAlpha = p.mFillAlpha;
            mStrokeAlpha = p.mStrokeAlpha;
            mStrokeWidth = p.mStrokeWidth;
            mCap = p.mCap;
            mJoin = p.mJoin;
            mMiter = p.mMiter;
            mTrimStart = p.mTrimStart;
            mTrimEnd = p.mTrimEnd;
            mTrimOffset = p.mTrimOffset;
            mFillType = p.mFillType;
            mFillPaint = new Paint(p.mFillPaint);
            mStrokePaint = new Paint(p.mStrokePaint);
        }

        @Override
        VNode copy() {
            return new VFullPath(this);
        }

        void inflate(Resources r, AttributeSet attrs, Resources.Theme theme)
                throws XmlPullParserException, IOException {
            final TypedArray a = obtainAttributes(r, theme, attrs, PATH_ATTRS);
            try {
                mChangingConfigurations |= a.getChangingConfigurations();
                mName = a.getString(0);
                setPathString(a.getString(2));
                final Object fill = complexColor(r, theme, a, 1);
                if (fill instanceof Gradient g) {
                    mFillGradient = g;
                    mFillColor = g.mDefaultColor;
                } else if (fill instanceof ColorStateList csl) {
                    mFillColors = csl.isStateful() ? csl : null;
                    mFillColor = csl.getDefaultColor();
                }
                final Object stroke = complexColor(r, theme, a, 3);
                if (stroke instanceof Gradient g) {
                    mStrokeGradient = g;
                    mStrokeColor = g.mDefaultColor;
                } else if (stroke instanceof ColorStateList csl) {
                    mStrokeColors = csl.isStateful() ? csl : null;
                    mStrokeColor = csl.getDefaultColor();
                }
                mFillAlpha = a.getFloat(6, mFillAlpha);
                mCap = a.getInt(7, mCap);
                mJoin = a.getInt(8, mJoin);
                mMiter = a.getFloat(9, mMiter);
                mStrokeAlpha = a.getFloat(5, mStrokeAlpha);
                mStrokeWidth = a.getFloat(4, mStrokeWidth);
                mTrimEnd = a.getFloat(11, mTrimEnd);
                mTrimOffset = a.getFloat(12, mTrimOffset);
                mTrimStart = a.getFloat(10, mTrimStart);
                mFillType = a.getInt(13, mFillType);
            } finally {
                a.recycle();
            }
            buildRenderPath();
            buildPaints();
        }

        @Override
        Property getProperty(String name) {
            for (int i = 0; i < PROPERTY_NAMES.length; i++) {
                if (PROPERTY_NAMES[i].equals(name)) {
                    return PROPERTIES[i];
                }
            }
            return super.getProperty(name);
        }

        @Override
        void onPathChanged() {
            mMeasured = null;
            buildRenderPath();
        }

        /**
         * hwui {@code FullPath::getUpdatedPath}: the trim ({@code applyTrim} over a path
         * measure of the first contour), then the fill type.
         */
        private void buildRenderPath() {
            final boolean trimmed = mTrimStart != 0f || mTrimEnd != 1f;
            final Path.FillType fillType = mFillType == 1 ? Path.FillType.EVEN_ODD
                    : Path.FillType.WINDING;
            if (!trimmed && fillType == mPath.getFillType()) {
                mRenderPath = mPath;
                return;
            }
            if (mBuffer == null) {
                mBuffer = new Path();
            }
            final Path out = mBuffer;
            mRenderPath = out;
            if (!trimmed) {
                out.set(mPath);
            } else {
                out.rewind();
                if (mTrimStart != mTrimEnd) {
                    if (mMeasure == null) {
                        mMeasure = new PathMeasure();
                    }
                    if (mMeasured != mPath) {
                        mMeasure.setPath(mPath, false);
                        mMeasured = mPath;
                    }
                    final PathMeasure m = mMeasure;
                    final float len = m.getLength();
                    final float start = len * ((mTrimStart + mTrimOffset) % 1f);
                    final float end = len * ((mTrimEnd + mTrimOffset) % 1f);
                    if (start > end) {
                        m.getSegment(start, len, out, true);
                        if (end > 0) {
                            m.getSegment(0, end, out, true);
                        }
                    } else {
                        m.getSegment(start, end, out, true);
                    }
                }
            }
            out.setFillType(fillType);
        }

        private void buildPaints() {
            mFillPaint.setStyle(Paint.Style.FILL);
            mFillPaint.setShader(mFillGradient != null ? mFillGradient.mShader : null);
            final Paint s = mStrokePaint;
            s.setStyle(Paint.Style.STROKE);
            s.setShader(mStrokeGradient != null ? mStrokeGradient.mShader : null);
            s.setStrokeWidth(mStrokeWidth);
            s.setStrokeCap(Paint.Cap.values()[Math.min(Math.max(mCap, 0), 2)]);
            s.setStrokeJoin(Paint.Join.values()[Math.min(Math.max(mJoin, 0), 2)]);
            s.setStrokeMiter(mMiter);
        }

        // ---- animatable attributes ----

        float getFloat(int index) {
            switch (index) {
                case 0: return mStrokeWidth;
                case 2: return mStrokeAlpha;
                case 4: return mFillAlpha;
                case 5: return mTrimStart;
                case 6: return mTrimEnd;
                default: return mTrimOffset;
            }
        }

        /** Sets a float attribute of {@link #PROPERTY_NAMES}. */
        void setFloat(int index, float v) {
            switch (index) {
                case 0:
                    mStrokeWidth = v;
                    mStrokePaint.setStrokeWidth(v);
                    return;
                case 2:
                    mStrokeAlpha = v;
                    return;
                case 4:
                    mFillAlpha = v;
                    return;
                case 5:
                    mTrimStart = v;
                    break;
                case 6:
                    mTrimEnd = v;
                    break;
                default:
                    mTrimOffset = v;
                    break;
            }
            buildRenderPath();
        }

        /** A solid stroke color; replaces a gradient. */
        void setStrokeColor(int strokeColor) {
            mStrokeColor = strokeColor;
            if (mStrokeGradient != null) {
                mStrokeGradient = null;
                mStrokePaint.setShader(null);
            }
        }

        /** A solid fill color; replaces a gradient. */
        void setFillColor(int fillColor) {
            mFillColor = fillColor;
            if (mFillGradient != null) {
                mFillGradient = null;
                mFillPaint.setShader(null);
            }
        }

        /** The fill paint color before root alpha, 0 when nothing is filled (hwui). */
        int fillColor() {
            if (mFillGradient != null) {
                return applyAlpha(Color.BLACK, mFillAlpha);
            }
            return mFillColor != Color.TRANSPARENT ? applyAlpha(mFillColor, mFillAlpha) : 0;
        }

        int strokeColor() {
            if (mStrokeGradient != null) {
                return applyAlpha(Color.BLACK, mStrokeAlpha);
            }
            return mStrokeColor != Color.TRANSPARENT ? applyAlpha(mStrokeColor, mStrokeAlpha)
                    : 0;
        }

        @Override
        boolean isStateful() {
            return (mFillColors != null && mFillColors.isStateful())
                    || (mStrokeColors != null && mStrokeColors.isStateful());
        }

        @Override
        boolean onStateChange(int[] state) {
            boolean changed = false;
            if (mFillColors != null) {
                final int c = mFillColors.getColorForState(state, mFillColor);
                changed = c != mFillColor;
                mFillColor = c;
            }
            if (mStrokeColors != null) {
                final int c = mStrokeColors.getColorForState(state, mStrokeColor);
                changed |= c != mStrokeColor;
                mStrokeColor = c;
            }
            return changed;
        }

        @Override
        void prepare() {
            mFillPaint.setColor(fillColor());
            mStrokePaint.setColor(strokeColor());
        }

        @Override
        void draw(Canvas canvas) {
            if (Color.alpha(fillColor()) != 0) {
                canvas.drawPath(mRenderPath, mFillPaint);
            }
            if (Color.alpha(strokeColor()) != 0) {
                canvas.drawPath(mRenderPath, mStrokePaint);
            }
        }

        /** hwui {@code applyAlpha}: the color's alpha scaled by {@code alpha}, truncated. */
        private static int applyAlpha(int color, float alpha) {
            final int a = (int) (Color.alpha(color) * alpha);
            return (color & 0xFFFFFF) | Math.min(Math.max(a, 0), 255) << 24;
        }
    }

    /** Replays {@code size} bytes of ops over the pixels of bitmap {@code bitmap}. */
    private static native void nRasterize(ByteBuffer ops, int size, long bitmap);

    static final class VectorDrawableState extends ConstantState {
        int mChangingConfigurations;
        ColorStateList mTint;
        PorterDuff.Mode mTintMode = DEFAULT_TINT_MODE;
        boolean mAutoMirrored;
        int mBaseWidth;
        int mBaseHeight;
        float mViewportWidth;
        float mViewportHeight;
        Insets mOpticalInsets = Insets.NONE;
        int mDensity = DisplayMetrics.DENSITY_DEFAULT;
        float mRootAlpha = 1f;
        VGroup mRootGroup;
        String mRootName;
        /** Named nodes (and the root name to this state): AnimatedVectorDrawable targets. */
        HashMap<String, Object> mTargets;

        PorterDuffColorFilter mTintFilter;
        /** Draws the renditions: bilinear (as hwui), root alpha, tint filter. */
        final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        /** Bumped when the tree's colors change, so renditions redraw. */
        int mContent;
        /** Cached renditions by size, least recently used replaced first. */
        static final int RENDITIONS = 2;
        static final int MAX_RENDITION = 2048;
        private final Bitmap[] mRenditions = new Bitmap[RENDITIONS];
        private final int[] mRenditionContent = new int[RENDITIONS];
        private final long[] mRenditionUse = new long[RENDITIONS];
        private long mUses;

        VectorDrawableState() {}

        VectorDrawableState(VectorDrawableState copy) {
            mChangingConfigurations = copy.mChangingConfigurations;
            mTint = copy.mTint;
            mTintMode = copy.mTintMode;
            mTintFilter = copy.mTintFilter;
            mAutoMirrored = copy.mAutoMirrored;
            mBaseWidth = copy.mBaseWidth;
            mBaseHeight = copy.mBaseHeight;
            mViewportWidth = copy.mViewportWidth;
            mViewportHeight = copy.mViewportHeight;
            mOpticalInsets = copy.mOpticalInsets;
            mDensity = copy.mDensity;
            mRootAlpha = copy.mRootAlpha;
            mRootGroup = copy.mRootGroup != null ? new VGroup(copy.mRootGroup) : null;
            mRootName = copy.mRootName;
        }

        /** AOSP {@code VectorDrawableState} root {@code alpha} (0 to 1), animatable. */
        static final Property<VectorDrawableState, Float> ALPHA =
                new FloatProperty<VectorDrawableState>("alpha") {
                    @Override
                    public void setValue(VectorDrawableState state, float value) {
                        state.setAlpha(value);
                    }

                    @Override
                    public Float get(VectorDrawableState state) {
                        return state.getAlpha();
                    }
                };

        Property getProperty(String name) {
            return "alpha".equals(name) ? ALPHA : null;
        }

        float getAlpha() {
            return mRootAlpha;
        }

        void setAlpha(float alpha) {
            mRootAlpha = alpha;
        }

        /** The node named {@code name}, this state for the root name, or null. */
        Object getTargetByName(String name) {
            if (mTargets == null) {
                mTargets = new HashMap<>();
                if (mRootGroup != null) {
                    mRootGroup.collectTargets(mTargets);
                }
                if (mRootName != null) {
                    mTargets.put(mRootName, this);
                }
            }
            return mTargets.get(name);
        }

        boolean isStateful() {
            return (mTint != null && mTint.isStateful())
                    || (mRootGroup != null && mRootGroup.isStateful());
        }

        /** The tree rasterized at {@code w x h}, from the cache when current. */
        Bitmap rendition(int w, int h) {
            int slot = -1;
            for (int i = 0; i < RENDITIONS; i++) {
                final Bitmap b = mRenditions[i];
                if (b != null && b.getWidth() == w && b.getHeight() == h) {
                    slot = i;
                    break;
                }
            }
            if (slot < 0) {
                slot = 0;
                for (int i = 1; i < RENDITIONS; i++) {
                    if (mRenditionUse[i] < mRenditionUse[slot]) {
                        slot = i;
                    }
                }
            } else if (mRenditionContent[slot] == mContent) {
                mRenditionUse[slot] = ++mUses;
                return mRenditions[slot];
            }
            // A new bitmap, never drawn over: a recorded frame (which the render thread may be
            // replaying) can still draw the replaced one, which is left to the GC.
            final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mRenditions[slot] = b;
            rasterize(b, w, h);
            mRenditionContent[slot] = mContent;
            mRenditionUse[slot] = ++mUses;
            return b;
        }

        /** hwui {@code Tree::updateBitmapCache}: the viewport scaled onto the bitmap. */
        private void rasterize(Bitmap b, int w, int h) {
            final DisplayList dl = sRecorder.get();
            final Canvas c = dl.beginRecording(w, h);
            c.scale(w / mViewportWidth, h / mViewportHeight);
            mRootGroup.prepare();
            mRootGroup.drawChildren(c);
            dl.endRecording();
            synchronized (DisplayList.HANDLE_LOCK) {
                nRasterize(dl.buffer(), dl.size(), b.nativeHandle());
            }
        }

        @Override
        public Drawable newDrawable() {
            return new VectorDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new VectorDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
