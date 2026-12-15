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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/Drawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.StateSet;
import android.util.TypedValue;

import java.io.IOException;
import java.lang.ref.WeakReference;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * Base drawable: bounds, state, level, visibility, callback, and XML inflation by tag
 * ({@link #createFromXmlInner}). Themes resolve {@code ?attr/} references while inflating (the
 * theme passed to {@code inflate}); {@link #applyTheme} later is a no-op, unlike AOSP's
 * deferred theming.
 *
 * <p>Supported tags: {@code selector}, {@code shape}, {@code layer-list}, {@code inset},
 * {@code ripple}, {@code bitmap}, {@code nine-patch}, {@code color}, {@code adaptive-icon},
 * {@code vector}, {@code animated-vector}, {@code animated-selector}, {@code animation-list}
 * and {@code transition}. Others (level lists, clip/scale/rotate) throw.
 */
public abstract class Drawable {
    private static final Rect ZERO_BOUNDS_RECT = new Rect();

    /** {@code android:visible} of the base {@code Drawable} styleable. */
    private static final int[] DRAWABLE_ATTRS = {android.R.attr.visible};

    static final PorterDuff.Mode DEFAULT_TINT_MODE = PorterDuff.Mode.SRC_IN;

    private int[] mStateSet = StateSet.WILD_CARD;
    private int mLevel = 0;
    private int mChangingConfigurations = 0;
    private Rect mBounds = ZERO_BOUNDS_RECT;
    private WeakReference<Callback> mCallback = null;
    private boolean mVisible = true;
    private int mLayoutDirection;

    public Drawable() {
    }

    public abstract void draw(Canvas canvas);

    // ---- bounds ----

    public void setBounds(int left, int top, int right, int bottom) {
        Rect oldBounds = mBounds;
        if (oldBounds == ZERO_BOUNDS_RECT) {
            oldBounds = mBounds = new Rect();
        }
        if (oldBounds.left != left || oldBounds.top != top
                || oldBounds.right != right || oldBounds.bottom != bottom) {
            mBounds.set(left, top, right, bottom);
            onBoundsChange(mBounds);
        }
    }

    public void setBounds(Rect bounds) {
        setBounds(bounds.left, bounds.top, bounds.right, bounds.bottom);
    }

    public final void copyBounds(Rect bounds) {
        bounds.set(mBounds);
    }

    public final Rect copyBounds() {
        return new Rect(mBounds);
    }

    public final Rect getBounds() {
        if (mBounds == ZERO_BOUNDS_RECT) {
            mBounds = new Rect();
        }
        return mBounds;
    }

    public Rect getDirtyBounds() {
        return getBounds();
    }

    protected void onBoundsChange(Rect bounds) {
    }

    // ---- configuration, callback ----

    public void setChangingConfigurations(int configs) {
        mChangingConfigurations = configs;
    }

    public int getChangingConfigurations() {
        return mChangingConfigurations;
    }

    @Deprecated
    public void setDither(boolean dither) {
    }

    public void setFilterBitmap(boolean filter) {
    }

    public boolean isFilterBitmap() {
        return false;
    }

    public final void setCallback(Callback cb) {
        mCallback = cb != null ? new WeakReference<>(cb) : null;
    }

    public Callback getCallback() {
        return mCallback != null ? mCallback.get() : null;
    }

    public void invalidateSelf() {
        final Callback callback = getCallback();
        if (callback != null) {
            callback.invalidateDrawable(this);
        }
    }

    public void scheduleSelf(Runnable what, long when) {
        final Callback callback = getCallback();
        if (callback != null) {
            callback.scheduleDrawable(this, what, when);
        }
    }

    public void unscheduleSelf(Runnable what) {
        final Callback callback = getCallback();
        if (callback != null) {
            callback.unscheduleDrawable(this, what);
        }
    }

    public int getLayoutDirection() {
        return mLayoutDirection;
    }

    public final boolean setLayoutDirection(int layoutDirection) {
        if (mLayoutDirection != layoutDirection) {
            mLayoutDirection = layoutDirection;
            return onLayoutDirectionChanged(layoutDirection);
        }
        return false;
    }

    public boolean onLayoutDirectionChanged(int layoutDirection) {
        return false;
    }

    // ---- alpha, filters, tint ----

    public abstract void setAlpha(int alpha);

    public int getAlpha() {
        return 0xFF;
    }

    public abstract void setColorFilter(ColorFilter colorFilter);

    @Deprecated
    public void setColorFilter(int color, PorterDuff.Mode mode) {
        if (getColorFilter() instanceof PorterDuffColorFilter existing
                && existing.equals(new PorterDuffColorFilter(color, mode))) {
            return;
        }
        setColorFilter(new PorterDuffColorFilter(color, mode));
    }

    public ColorFilter getColorFilter() {
        return null;
    }

    public void clearColorFilter() {
        setColorFilter(null);
    }

    public void setTint(int tintColor) {
        setTintList(ColorStateList.valueOf(tintColor));
    }

    public void setTintList(ColorStateList tint) {
    }

    public void setTintMode(PorterDuff.Mode tintMode) {
        if (tintMode != null) {
            setTintBlendMode(blendOf(tintMode));
        }
    }

    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
    }

    /**
     * The tint filter for the current state, reusing {@code tintFilter} when unchanged (AOSP
     * {@code updateTintFilter}); null without a tint.
     */
    PorterDuffColorFilter updateTintFilter(PorterDuffColorFilter tintFilter,
            ColorStateList tint, PorterDuff.Mode tintMode) {
        if (tint == null || tintMode == null) {
            return null;
        }
        final PorterDuffColorFilter f = new PorterDuffColorFilter(
                tint.getColorForState(getState(), Color.TRANSPARENT), tintMode);
        return f.equals(tintFilter) ? tintFilter : f;
    }

    /** AOSP {@code Drawable.parseTintMode} (hidden there; widgets parse their tint modes). */
    @droiduin.Internal
    public static PorterDuff.Mode parseTintMode(int value, PorterDuff.Mode defaultMode) {
        switch (value) {
            case 3: return PorterDuff.Mode.SRC_OVER;
            case 5: return PorterDuff.Mode.SRC_IN;
            case 9: return PorterDuff.Mode.SRC_ATOP;
            case 14: return PorterDuff.Mode.MULTIPLY;
            case 15: return PorterDuff.Mode.SCREEN;
            case 16: return PorterDuff.Mode.ADD;
            default: return defaultMode;
        }
    }

    /** The {@code BlendMode} Skia applies for a Porter-Duff mode (AOSP's hidden fromValue). */
    @droiduin.Internal
    public static android.graphics.BlendMode blendOf(PorterDuff.Mode mode) {
        switch (mode) {
            case MULTIPLY:
                return android.graphics.BlendMode.MODULATE;
            case ADD:
                return android.graphics.BlendMode.PLUS;
            default:
                return android.graphics.BlendMode.valueOf(mode.name());
        }
    }

    /** {@code PorterDuff.Mode} of a {@code BlendMode}, for drawables that tint with PorterDuff. */
    @droiduin.Internal
    public static PorterDuff.Mode porterDuff(android.graphics.BlendMode mode) {
        for (PorterDuff.Mode m : PorterDuff.Mode.values()) {
            if (blendOf(m) == mode) {
                return m;
            }
        }
        return DEFAULT_TINT_MODE;
    }

    public void setHotspot(float x, float y) {
    }

    public void setHotspotBounds(int left, int top, int right, int bottom) {
    }

    public void getHotspotBounds(Rect outRect) {
        outRect.set(getBounds());
    }

    public boolean isProjected() {
        return false;
    }

    // ---- state, level, visibility ----

    public boolean isStateful() {
        return false;
    }

    public boolean hasFocusStateSpecified() {
        return false;
    }

    public boolean setState(final int[] stateSet) {
        if (!java.util.Arrays.equals(mStateSet, stateSet)) {
            mStateSet = stateSet;
            return onStateChange(stateSet);
        }
        return false;
    }

    public int[] getState() {
        return mStateSet;
    }

    public void jumpToCurrentState() {
    }

    public Drawable getCurrent() {
        return this;
    }

    public final boolean setLevel(int level) {
        if (mLevel != level) {
            mLevel = level;
            return onLevelChange(level);
        }
        return false;
    }

    public final int getLevel() {
        return mLevel;
    }

    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = mVisible != visible;
        if (changed) {
            mVisible = visible;
            invalidateSelf();
        }
        return changed;
    }

    public final boolean isVisible() {
        return mVisible;
    }

    public void setAutoMirrored(boolean mirrored) {
    }

    public boolean isAutoMirrored() {
        return false;
    }

    public void applyTheme(Resources.Theme t) {
    }

    public boolean canApplyTheme() {
        return false;
    }

    @Deprecated
    public abstract int getOpacity();

    public static int resolveOpacity(int op1, int op2) {
        if (op1 == op2) {
            return op1;
        }
        if (op1 == PixelFormat.UNKNOWN || op2 == PixelFormat.UNKNOWN) {
            return PixelFormat.UNKNOWN;
        }
        if (op1 == PixelFormat.TRANSLUCENT || op2 == PixelFormat.TRANSLUCENT) {
            return PixelFormat.TRANSLUCENT;
        }
        if (op1 == PixelFormat.TRANSPARENT || op2 == PixelFormat.TRANSPARENT) {
            return PixelFormat.TRANSPARENT;
        }
        return PixelFormat.OPAQUE;
    }

    public android.graphics.Region getTransparentRegion() {
        return null;
    }

    protected boolean onStateChange(int[] state) {
        return false;
    }

    protected boolean onLevelChange(int level) {
        return false;
    }

    // ---- size, padding ----

    public int getIntrinsicWidth() {
        return -1;
    }

    public int getIntrinsicHeight() {
        return -1;
    }

    public int getMinimumWidth() {
        final int intrinsicWidth = getIntrinsicWidth();
        return intrinsicWidth > 0 ? intrinsicWidth : 0;
    }

    public int getMinimumHeight() {
        final int intrinsicHeight = getIntrinsicHeight();
        return intrinsicHeight > 0 ? intrinsicHeight : 0;
    }

    public boolean getPadding(Rect padding) {
        padding.set(0, 0, 0, 0);
        return false;
    }

    public Insets getOpticalInsets() {
        return Insets.NONE;
    }

    public Drawable mutate() {
        return this;
    }

    public ConstantState getConstantState() {
        return null;
    }

    // ---- creation ----

    public static Drawable createFromStream(java.io.InputStream is, String srcName) {
        return createFromResourceStream(null, null, is, srcName, null);
    }

    public static Drawable createFromResourceStream(Resources res, TypedValue value,
            java.io.InputStream is, String srcName) {
        return createFromResourceStream(res, value, is, srcName, null);
    }

    @Deprecated
    public static Drawable createFromResourceStream(Resources res, TypedValue value,
            java.io.InputStream is, String srcName, BitmapFactory.Options opts) {
        if (is == null) {
            return null;
        }
        if (opts == null) {
            opts = new BitmapFactory.Options();
        }
        Rect pad = new Rect();
        opts.inScreenDensity = res != null ? res.getDisplayMetrics().densityDpi
                : android.util.DisplayMetrics.DENSITY_DEFAULT;
        android.graphics.Bitmap bm = BitmapFactory.decodeResourceStream(res, value, is, pad,
                opts);
        if (bm == null) {
            return null;
        }
        byte[] np = bm.getNinePatchChunk();
        if (np != null && android.graphics.NinePatch.isNinePatchChunk(np)) {
            return new NinePatchDrawable(res, bm, np, pad, srcName);
        }
        return new BitmapDrawable(res, bm);
    }

    public static Drawable createFromPath(String pathName) {
        if (pathName == null) {
            return null;
        }
        android.graphics.Bitmap bm = BitmapFactory.decodeFile(pathName);
        return bm != null ? new BitmapDrawable(null, bm) : null;
    }

    public static Drawable createFromXml(Resources r, XmlPullParser parser)
            throws XmlPullParserException, IOException {
        return createFromXml(r, parser, null);
    }

    public static Drawable createFromXml(Resources r, XmlPullParser parser, Resources.Theme theme)
            throws XmlPullParserException, IOException {
        AttributeSet attrs = parser instanceof AttributeSet set ? set
                : android.util.Xml.asAttributeSet(parser);
        int type;
        while ((type = parser.next()) != XmlPullParser.START_TAG
                && type != XmlPullParser.END_DOCUMENT) {
            // Empty loop.
        }
        if (type != XmlPullParser.START_TAG) {
            throw new XmlPullParserException("No start tag found");
        }
        Drawable drawable = createFromXmlInner(r, parser, attrs, theme);
        if (drawable == null) {
            throw new RuntimeException("Unknown initial tag: " + parser.getName());
        }
        return drawable;
    }

    public static Drawable createFromXmlInner(Resources r, XmlPullParser parser,
            AttributeSet attrs) throws XmlPullParserException, IOException {
        return createFromXmlInner(r, parser, attrs, null);
    }

    /** Creates the drawable for the current tag and inflates it (AOSP {@code DrawableInflater}). */
    public static Drawable createFromXmlInner(Resources r, XmlPullParser parser,
            AttributeSet attrs, Resources.Theme theme)
            throws XmlPullParserException, IOException {
        String name = parser.getName();
        if (name.equals("drawable")) {
            name = attrs.getAttributeValue(null, "class");
            if (name == null) {
                throw new android.view.InflateException(
                        "<drawable> tag must specify class attribute");
            }
        }
        final Object made = newForTag(name);
        final Drawable drawable =
                made != null ? (Drawable) made : inflateFromClass(r, parser, name);
        drawable.inflate(r, parser, attrs, theme);
        return drawable;
    }

    /**
     * A new framework drawable for XML tag {@code name}, or null for another class. Typed
     * {@code Object}, not {@code Drawable}: checking each class against a {@code Drawable}
     * result would have the verifier load every drawable class here when {@code Drawable}
     * links, used or not, and each class loaded at startup costs every app's AOT cache.
     */
    private static Object newForTag(String name) {
        switch (name) {
            case "selector":
                return new StateListDrawable();
            case "shape":
                return new GradientDrawable();
            case "layer-list":
                return new LayerDrawable();
            case "inset":
                return new InsetDrawable();
            case "clip":
                return new ClipDrawable();
            case "scale":
                return new ScaleDrawable();
            case "rotate":
                return new RotateDrawable();
            case "animated-rotate":
                return new AnimatedRotateDrawable();
            case "level-list":
                return new LevelListDrawable();
            case "ripple":
                return new RippleDrawable();
            case "bitmap":
                return new BitmapDrawable();
            case "nine-patch":
                return new NinePatchDrawable();
            case "color":
                return new ColorDrawable();
            case "adaptive-icon":
                return new AdaptiveIconDrawable();
            case "vector":
                return new VectorDrawable();
            case "animated-vector":
                return new AnimatedVectorDrawable();
            case "animated-selector":
                return new AnimatedStateListDrawable();
            case "animation-list":
                return new AnimationDrawable();
            case "transition":
                return new TransitionDrawable();
            case AnimationScaleListDrawable.TAG_NAME:
                return new AnimationScaleListDrawable();
            default:
                return null;
        }
    }

    /**
     * An app drawable class named by a tag or {@code class} attribute (AOSP
     * {@code DrawableInflater.inflateFromClass}): a public no-argument constructor, loaded
     * through the resources' class loader, else the app's.
     */
    private static Drawable inflateFromClass(Resources r, XmlPullParser parser, String name)
            throws XmlPullParserException {
        ClassLoader loader = r != null ? r.getClassLoader() : null;
        if (loader == null) {
            android.app.Application app = droiduin.app.Services.application();
            loader = app != null ? app.getClassLoader() : Drawable.class.getClassLoader();
        }
        try {
            Class<? extends Drawable> type =
                    Class.forName(name, false, loader).asSubclass(Drawable.class);
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException e) {
            XmlPullParserException failure = new XmlPullParserException(
                    parser.getPositionDescription() + ": invalid drawable tag " + name);
            failure.initCause(e);
            throw failure;
        }
    }

    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs)
            throws XmlPullParserException, IOException {
        inflate(r, parser, attrs, null);
    }

    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final TypedArray a = obtainAttributes(r, theme, attrs, DRAWABLE_ATTRS);
        mVisible = a.getBoolean(0, mVisible);
        a.recycle();
    }

    /** The {@code android:visible} attribute of the current tag, for subclass inflaters. */
    void inflateWithAttributes(TypedArray attrs, int visibleAttr) {
        mVisible = attrs.getBoolean(visibleAttr, mVisible);
    }

    /**
     * Attributes of the current tag, resolved through {@code theme} when there is one. As
     * AOSP's inflaters do with {@link TypedArray#extractThemeAttrs}, theme attributes left
     * unresolved read as unset (AOSP resolves them in a later {@link #applyTheme}).
     */
    static TypedArray obtainAttributes(Resources res, Resources.Theme theme, AttributeSet set,
            int[] attrs) {
        final TypedArray a = theme == null ? res.obtainAttributes(set, attrs)
                : theme.obtainStyledAttributes(set, attrs, 0, 0);
        a.extractThemeAttrs();
        return a;
    }

    /**
     * The next child drawable of the current tag: its first start tag inflated, or null at the
     * tag's end.
     */
    static Drawable inflateChild(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        int type;
        while ((type = parser.next()) == XmlPullParser.TEXT) {
            // Skip whitespace.
        }
        if (type != XmlPullParser.START_TAG) {
            throw new XmlPullParserException(parser.getPositionDescription()
                    + ": <item> tag requires a 'drawable' attribute or child tag defining a "
                    + "drawable");
        }
        return createFromXmlInner(r, parser, attrs, theme);
    }

    /** The density drawables from {@code r} draw at (AOSP {@code Drawable.resolveDensity}). */
    static int resolveDensity(Resources r, int parentDensity) {
        final int densityDpi = r == null ? parentDensity : r.getDisplayMetrics().densityDpi;
        return densityDpi == 0 ? android.util.DisplayMetrics.DENSITY_DEFAULT : densityDpi;
    }

    public static interface Callback {
        public void invalidateDrawable(Drawable who);

        public void scheduleDrawable(Drawable who, Runnable what, long when);

        public void unscheduleDrawable(Drawable who, Runnable what);
    }

    public abstract static class ConstantState {
        public ConstantState() {
        }

        public abstract Drawable newDrawable();

        public Drawable newDrawable(Resources res) {
            return newDrawable();
        }

        public Drawable newDrawable(Resources res, Resources.Theme theme) {
            return newDrawable(res);
        }

        public abstract int getChangingConfigurations();

        public boolean canApplyTheme() {
            return false;
        }
    }

    // Not implemented yet.
    /**
     * The outline used for shadows and outline clipping (AOSP): the bounds, alpha 0 (so no
     * shadow) unless a subclass knows it is opaque over its shape.
     */
    public void getOutline(android.graphics.Outline outline) {
        outline.setRect(getBounds());
        outline.setAlpha(0);
    }
}
