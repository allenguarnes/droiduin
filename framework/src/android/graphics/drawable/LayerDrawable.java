/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/LayerDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.Gravity;

import java.io.IOException;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * {@code <layer-list>}: child drawables drawn in order, each with insets, an optional size and
 * gravity, and an id. Padding nests (each layer inside the previous ones' padding) or stacks.
 * Layout is LTR: start/end insets map to left/right.
 */
public class LayerDrawable extends Drawable implements Drawable.Callback {
    public static final int PADDING_MODE_NEST = 0;
    public static final int PADDING_MODE_STACK = 1;
    public static final int INSET_UNDEFINED = Integer.MIN_VALUE;

    private static final int[] ATTRS = {
        android.R.attr.visible,
        android.R.attr.opacity,
        android.R.attr.paddingMode,
        android.R.attr.paddingLeft,
        android.R.attr.paddingTop,
        android.R.attr.paddingRight,
        android.R.attr.paddingBottom,
        android.R.attr.paddingStart,
        android.R.attr.paddingEnd,
    };
    private static final int[] ITEM_ATTRS = {
        android.R.attr.left,
        android.R.attr.top,
        android.R.attr.right,
        android.R.attr.bottom,
        android.R.attr.start,
        android.R.attr.end,
        android.R.attr.width,
        android.R.attr.height,
        android.R.attr.gravity,
        android.R.attr.drawable,
        android.R.attr.id,
    };

    LayerState mLayerState;
    private int[] mPaddingL;
    private int[] mPaddingT;
    private int[] mPaddingR;
    private int[] mPaddingB;
    private final Rect mTmpRect = new Rect();
    private final Rect mTmpOutRect = new Rect();
    private final Rect mTmpContainer = new Rect();
    private Rect mHotspotBounds;
    private boolean mMutated;
    private boolean mSuspendChildInvalidation;
    private boolean mChildRequestedInvalidation;

    public LayerDrawable(Drawable[] layers) {
        this(layers, null);
    }

    LayerDrawable(Drawable[] layers, LayerState state) {
        this(state, null);
        if (layers == null) {
            throw new IllegalArgumentException("layers must be non-null");
        }
        final int length = layers.length;
        final ChildDrawable[] r = new ChildDrawable[length];
        for (int i = 0; i < length; i++) {
            r[i] = new ChildDrawable(mLayerState.mDensity);
            r[i].mDrawable = layers[i];
            if (layers[i] != null) {
                layers[i].setCallback(this);
                mLayerState.mChildrenChangingConfigurations |= layers[i]
                        .getChangingConfigurations();
            }
        }
        mLayerState.mNumChildren = length;
        mLayerState.mChildren = r;
        ensurePadding();
        refreshPadding();
    }

    LayerDrawable() {
        this((LayerState) null, null);
    }

    LayerDrawable(LayerState state, Resources res) {
        mLayerState = createConstantState(state, res);
        if (mLayerState.mNumChildren > 0) {
            ensurePadding();
            refreshPadding();
        }
    }

    LayerState createConstantState(LayerState state, Resources res) {
        return new LayerState(state, this, res);
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);
        final LayerState state = mLayerState;
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        state.mChangingConfigurations |= a.getChangingConfigurations();
        state.mOpacityOverride = a.getInt(1, state.mOpacityOverride);
        state.mPaddingMode = a.getInt(2, state.mPaddingMode);
        state.mPaddingLeft = a.getDimensionPixelOffset(3, state.mPaddingLeft);
        state.mPaddingTop = a.getDimensionPixelOffset(4, state.mPaddingTop);
        state.mPaddingRight = a.getDimensionPixelOffset(5, state.mPaddingRight);
        state.mPaddingBottom = a.getDimensionPixelOffset(6, state.mPaddingBottom);
        state.mPaddingStart = a.getDimensionPixelOffset(7, state.mPaddingStart);
        state.mPaddingEnd = a.getDimensionPixelOffset(8, state.mPaddingEnd);
        a.recycle();
        inflateLayers(r, parser, attrs, theme);
        ensurePadding();
        refreshPadding();
    }

    /** Inflates the {@code <item>} children; subclasses may handle other tags first. */
    private void inflateLayers(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final LayerState state = mLayerState;
        final int innerDepth = parser.getDepth() + 1;
        int type;
        int depth;
        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
                && ((depth = parser.getDepth()) >= innerDepth
                        || type != XmlPullParser.END_TAG)) {
            if (type != XmlPullParser.START_TAG) {
                continue;
            }
            if (depth > innerDepth || !parser.getName().equals("item")) {
                continue;
            }
            final ChildDrawable layer = new ChildDrawable(state.mDensity);
            final TypedArray a = obtainAttributes(r, theme, attrs, ITEM_ATTRS);
            state.mChildrenChangingConfigurations |= a.getChangingConfigurations();
            layer.mInsetL = a.getDimensionPixelOffset(0, layer.mInsetL);
            layer.mInsetT = a.getDimensionPixelOffset(1, layer.mInsetT);
            layer.mInsetR = a.getDimensionPixelOffset(2, layer.mInsetR);
            layer.mInsetB = a.getDimensionPixelOffset(3, layer.mInsetB);
            layer.mInsetS = a.getDimensionPixelOffset(4, layer.mInsetS);
            layer.mInsetE = a.getDimensionPixelOffset(5, layer.mInsetE);
            layer.mWidth = a.getDimensionPixelSize(6, layer.mWidth);
            layer.mHeight = a.getDimensionPixelSize(7, layer.mHeight);
            layer.mGravity = a.getInteger(8, layer.mGravity);
            layer.mId = a.getResourceId(10, layer.mId);
            final Drawable dr = a.getDrawable(9);
            a.recycle();
            layer.mDrawable = dr != null ? dr : inflateChild(r, parser, attrs, theme);
            addLayer(layer);
        }
    }

    // ---- layers ----

    int addLayer(ChildDrawable layer) {
        final LayerState st = mLayerState;
        final int n = st.mChildren != null ? st.mChildren.length : 0;
        final int i = st.mNumChildren;
        if (i >= n) {
            final ChildDrawable[] nu = new ChildDrawable[n + 10];
            if (i > 0) {
                System.arraycopy(st.mChildren, 0, nu, 0, i);
            }
            st.mChildren = nu;
        }
        st.mChildren[i] = layer;
        st.mNumChildren++;
        st.invalidateCache();
        if (layer.mDrawable != null) {
            layer.mDrawable.setCallback(this);
            layer.mDrawable.setLayoutDirection(getLayoutDirection());
            st.mChildrenChangingConfigurations |= layer.mDrawable.getChangingConfigurations();
        }
        return i;
    }

    public int addLayer(Drawable dr) {
        final ChildDrawable layer = createLayer(dr);
        final int index = addLayer(layer);
        ensurePadding();
        refreshChildPadding(index, layer);
        return index;
    }

    private ChildDrawable createLayer(Drawable dr) {
        final ChildDrawable layer = new ChildDrawable(mLayerState.mDensity);
        layer.mDrawable = dr;
        return layer;
    }

    public Drawable findDrawableByLayerId(int id) {
        final ChildDrawable[] layers = mLayerState.mChildren;
        for (int i = mLayerState.mNumChildren - 1; i >= 0; i--) {
            if (layers[i].mId == id) {
                return layers[i].mDrawable;
            }
        }
        return null;
    }

    public void setId(int index, int id) {
        mLayerState.mChildren[index].mId = id;
    }

    public int getId(int index) {
        if (index >= mLayerState.mNumChildren) {
            throw new IndexOutOfBoundsException();
        }
        return mLayerState.mChildren[index].mId;
    }

    public int getNumberOfLayers() {
        return mLayerState.mNumChildren;
    }

    public boolean setDrawableByLayerId(int id, Drawable drawable) {
        final int index = findIndexByLayerId(id);
        if (index < 0) {
            return false;
        }
        setDrawable(index, drawable);
        return true;
    }

    public int findIndexByLayerId(int id) {
        final ChildDrawable[] layers = mLayerState.mChildren;
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            if (layers[i].mId == id) {
                return i;
            }
        }
        return -1;
    }

    public void setDrawable(int index, Drawable drawable) {
        if (index >= mLayerState.mNumChildren) {
            throw new IndexOutOfBoundsException();
        }
        final ChildDrawable childDrawable = mLayerState.mChildren[index];
        if (childDrawable.mDrawable != null) {
            if (drawable != null) {
                final Rect bounds = childDrawable.mDrawable.getBounds();
                drawable.setBounds(bounds);
            }
            childDrawable.mDrawable.setCallback(null);
        }
        if (drawable != null) {
            drawable.setCallback(this);
        }
        childDrawable.mDrawable = drawable;
        mLayerState.invalidateCache();
        refreshChildPadding(index, childDrawable);
    }

    public Drawable getDrawable(int index) {
        if (index >= mLayerState.mNumChildren) {
            throw new IndexOutOfBoundsException();
        }
        return mLayerState.mChildren[index].mDrawable;
    }

    public void setLayerSize(int index, int w, int h) {
        final ChildDrawable childDrawable = mLayerState.mChildren[index];
        childDrawable.mWidth = w;
        childDrawable.mHeight = h;
    }

    public void setLayerWidth(int index, int w) {
        mLayerState.mChildren[index].mWidth = w;
    }

    public int getLayerWidth(int index) {
        return mLayerState.mChildren[index].mWidth;
    }

    public void setLayerHeight(int index, int h) {
        mLayerState.mChildren[index].mHeight = h;
    }

    public int getLayerHeight(int index) {
        return mLayerState.mChildren[index].mHeight;
    }

    public void setLayerGravity(int index, int gravity) {
        mLayerState.mChildren[index].mGravity = gravity;
    }

    public int getLayerGravity(int index) {
        return mLayerState.mChildren[index].mGravity;
    }

    public void setLayerInset(int index, int l, int t, int r, int b) {
        setLayerInsetInternal(index, l, t, r, b, INSET_UNDEFINED, INSET_UNDEFINED);
    }

    public void setLayerInsetRelative(int index, int s, int t, int e, int b) {
        setLayerInsetInternal(index, 0, t, 0, b, s, e);
    }

    public void setLayerInsetLeft(int index, int l) {
        mLayerState.mChildren[index].mInsetL = l;
    }

    public int getLayerInsetLeft(int index) {
        return mLayerState.mChildren[index].mInsetL;
    }

    public void setLayerInsetRight(int index, int r) {
        mLayerState.mChildren[index].mInsetR = r;
    }

    public int getLayerInsetRight(int index) {
        return mLayerState.mChildren[index].mInsetR;
    }

    public void setLayerInsetTop(int index, int t) {
        mLayerState.mChildren[index].mInsetT = t;
    }

    public int getLayerInsetTop(int index) {
        return mLayerState.mChildren[index].mInsetT;
    }

    public void setLayerInsetBottom(int index, int b) {
        mLayerState.mChildren[index].mInsetB = b;
    }

    public int getLayerInsetBottom(int index) {
        return mLayerState.mChildren[index].mInsetB;
    }

    public void setLayerInsetStart(int index, int s) {
        mLayerState.mChildren[index].mInsetS = s;
    }

    public int getLayerInsetStart(int index) {
        return mLayerState.mChildren[index].mInsetS;
    }

    public void setLayerInsetEnd(int index, int e) {
        mLayerState.mChildren[index].mInsetE = e;
    }

    public int getLayerInsetEnd(int index) {
        return mLayerState.mChildren[index].mInsetE;
    }

    private void setLayerInsetInternal(int index, int l, int t, int r, int b, int s, int e) {
        final ChildDrawable childDrawable = mLayerState.mChildren[index];
        childDrawable.mInsetL = l;
        childDrawable.mInsetT = t;
        childDrawable.mInsetR = r;
        childDrawable.mInsetB = b;
        childDrawable.mInsetS = s;
        childDrawable.mInsetE = e;
    }

    public void setPaddingMode(int mode) {
        if (mLayerState.mPaddingMode != mode) {
            mLayerState.mPaddingMode = mode;
        }
    }

    public int getPaddingMode() {
        return mLayerState.mPaddingMode;
    }

    // ---- callbacks ----

    @Override
    public void invalidateDrawable(Drawable who) {
        if (mSuspendChildInvalidation) {
            mChildRequestedInvalidation = true;
        } else {
            mLayerState.invalidateCache();
            invalidateSelf();
        }
    }

    @Override
    public void scheduleDrawable(Drawable who, Runnable what, long when) {
        scheduleSelf(what, when);
    }

    @Override
    public void unscheduleDrawable(Drawable who, Runnable what) {
        unscheduleSelf(what);
    }

    // ---- drawing ----

    @Override
    public void draw(Canvas canvas) {
        final ChildDrawable[] array = mLayerState.mChildren;
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.draw(canvas);
            }
        }
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mLayerState.getChangingConfigurations();
    }

    @Override
    public boolean getPadding(Rect padding) {
        final LayerState layerState = mLayerState;
        if (layerState.mPaddingMode == PADDING_MODE_NEST) {
            computeNestedPadding(padding);
        } else {
            computeStackedPadding(padding);
        }
        final int paddingT = layerState.mPaddingTop;
        final int paddingB = layerState.mPaddingBottom;
        final int paddingL = layerState.mPaddingStart >= 0 ? layerState.mPaddingStart
                : layerState.mPaddingLeft;
        final int paddingR = layerState.mPaddingEnd >= 0 ? layerState.mPaddingEnd
                : layerState.mPaddingRight;
        if (paddingL >= 0) {
            padding.left = paddingL;
        }
        if (paddingT >= 0) {
            padding.top = paddingT;
        }
        if (paddingR >= 0) {
            padding.right = paddingR;
        }
        if (paddingB >= 0) {
            padding.bottom = paddingB;
        }
        return padding.left != 0 || padding.top != 0 || padding.right != 0
                || padding.bottom != 0;
    }

    public void setPadding(int left, int top, int right, int bottom) {
        final LayerState layerState = mLayerState;
        layerState.mPaddingLeft = left;
        layerState.mPaddingTop = top;
        layerState.mPaddingRight = right;
        layerState.mPaddingBottom = bottom;
        layerState.mPaddingStart = -1;
        layerState.mPaddingEnd = -1;
    }

    public void setPaddingRelative(int start, int top, int end, int bottom) {
        final LayerState layerState = mLayerState;
        layerState.mPaddingStart = start;
        layerState.mPaddingTop = top;
        layerState.mPaddingEnd = end;
        layerState.mPaddingBottom = bottom;
        layerState.mPaddingLeft = -1;
        layerState.mPaddingRight = -1;
    }

    public int getLeftPadding() {
        return mLayerState.mPaddingLeft;
    }

    public int getRightPadding() {
        return mLayerState.mPaddingRight;
    }

    public int getStartPadding() {
        return mLayerState.mPaddingStart;
    }

    public int getEndPadding() {
        return mLayerState.mPaddingEnd;
    }

    public int getTopPadding() {
        return mLayerState.mPaddingTop;
    }

    public int getBottomPadding() {
        return mLayerState.mPaddingBottom;
    }

    private void computeNestedPadding(Rect padding) {
        padding.set(0, 0, 0, 0);
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            refreshChildPadding(i, mLayerState.mChildren[i]);
            padding.left += mPaddingL[i];
            padding.top += mPaddingT[i];
            padding.right += mPaddingR[i];
            padding.bottom += mPaddingB[i];
        }
    }

    private void computeStackedPadding(Rect padding) {
        padding.set(0, 0, 0, 0);
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            refreshChildPadding(i, mLayerState.mChildren[i]);
            padding.left = Math.max(padding.left, mPaddingL[i]);
            padding.top = Math.max(padding.top, mPaddingT[i]);
            padding.right = Math.max(padding.right, mPaddingR[i]);
            padding.bottom = Math.max(padding.bottom, mPaddingB[i]);
        }
    }

    @Override
    public void setHotspot(float x, float y) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setHotspot(x, y);
            }
        }
    }

    @Override
    public void setHotspotBounds(int left, int top, int right, int bottom) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setHotspotBounds(left, top, right, bottom);
            }
        }
        if (mHotspotBounds == null) {
            mHotspotBounds = new Rect(left, top, right, bottom);
        } else {
            mHotspotBounds.set(left, top, right, bottom);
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
    public boolean setVisible(boolean visible, boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setVisible(visible, restart);
            }
        }
        return changed;
    }

    @Override
    public void setDither(boolean dither) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setDither(dither);
            }
        }
    }

    @Override
    public void setAlpha(int alpha) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setAlpha(alpha);
            }
        }
    }

    @Override
    public int getAlpha() {
        final Drawable dr = getFirstNonNullDrawable();
        return dr != null ? dr.getAlpha() : super.getAlpha();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setColorFilter(colorFilter);
            }
        }
    }

    @Override
    public void setTintList(ColorStateList tint) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setTintList(tint);
            }
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.setTintBlendMode(blendMode);
            }
        }
    }

    private Drawable getFirstNonNullDrawable() {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            if (array[i].mDrawable != null) {
                return array[i].mDrawable;
            }
        }
        return null;
    }

    public void setOpacity(int opacity) {
        mLayerState.mOpacityOverride = opacity;
    }

    /** The first layer with a non-empty outline (AOSP). */
    @Override
    public void getOutline(android.graphics.Outline outline) {
        final ChildDrawable[] array = mLayerState.mChildren;
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.getOutline(outline);
                if (!outline.isEmpty()) {
                    return;
                }
            }
        }
    }

    @Override
    public int getOpacity() {
        if (mLayerState.mOpacityOverride != PixelFormat.UNKNOWN) {
            return mLayerState.mOpacityOverride;
        }
        return mLayerState.getOpacity();
    }

    @Override
    public boolean isStateful() {
        return mLayerState.isStateful();
    }

    @Override
    public boolean hasFocusStateSpecified() {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null && dr.hasFocusStateSpecified()) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean changed = false;
        final ChildDrawable[] array = mLayerState.mChildren;
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null && dr.isStateful() && dr.setState(state)) {
                refreshChildPadding(i, array[i]);
                changed = true;
            }
        }
        if (changed) {
            updateLayerBounds(getBounds());
        }
        return changed;
    }

    @Override
    public void jumpToCurrentState() {
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                dr.jumpToCurrentState();
            }
        }
    }

    @Override
    protected boolean onLevelChange(int level) {
        boolean changed = false;
        final ChildDrawable[] array = mLayerState.mChildren;
        final int n = mLayerState.mNumChildren;
        for (int i = 0; i < n; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null && dr.setLevel(level)) {
                refreshChildPadding(i, array[i]);
                changed = true;
            }
        }
        if (changed) {
            updateLayerBounds(getBounds());
        }
        return changed;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        updateLayerBounds(bounds);
    }

    private void updateLayerBounds(Rect bounds) {
        try {
            mSuspendChildInvalidation = true;
            updateLayerBoundsInternal(bounds);
        } finally {
            mSuspendChildInvalidation = false;
        }
        if (mChildRequestedInvalidation) {
            mChildRequestedInvalidation = false;
            invalidateSelf();
        }
    }

    private void updateLayerBoundsInternal(Rect bounds) {
        int paddingL = 0;
        int paddingT = 0;
        int paddingR = 0;
        int paddingB = 0;
        final Rect outRect = mTmpOutRect;
        final boolean nest = mLayerState.mPaddingMode == PADDING_MODE_NEST;
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0, count = mLayerState.mNumChildren; i < count; i++) {
            final ChildDrawable r = array[i];
            final Drawable d = r.mDrawable;
            if (d == null) {
                continue;
            }
            final int insetL = r.mInsetS != INSET_UNDEFINED ? r.mInsetS : r.mInsetL;
            final int insetR = r.mInsetE != INSET_UNDEFINED ? r.mInsetE : r.mInsetR;
            final Rect container = mTmpContainer;
            container.set(bounds.left + insetL + paddingL, bounds.top + r.mInsetT + paddingT,
                    bounds.right - insetR - paddingR, bounds.bottom - r.mInsetB - paddingB);
            final int intrinsicW = d.getIntrinsicWidth();
            final int intrinsicH = d.getIntrinsicHeight();
            final int layerW = r.mWidth;
            final int layerH = r.mHeight;
            final int gravity = resolveGravity(r.mGravity, layerW, layerH, intrinsicW,
                    intrinsicH);
            final int resolvedW = layerW < 0 ? intrinsicW : layerW;
            final int resolvedH = layerH < 0 ? intrinsicH : layerH;
            Gravity.apply(gravity, resolvedW, resolvedH, container, outRect);
            d.setBounds(outRect);
            if (nest) {
                paddingL += mPaddingL[i];
                paddingR += mPaddingR[i];
                paddingT += mPaddingT[i];
                paddingB += mPaddingB[i];
            }
        }
    }

    /** AOSP {@code resolveGravity}: no gravity fills unsized layers and pins sized ones. */
    private static int resolveGravity(int gravity, int width, int height, int intrinsicWidth,
            int intrinsicHeight) {
        if ((gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == 0) {
            if (width < 0) {
                gravity |= Gravity.FILL_HORIZONTAL;
            } else {
                gravity |= Gravity.LEFT;
            }
        }
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == 0) {
            if (height < 0) {
                gravity |= Gravity.FILL_VERTICAL;
            } else {
                gravity |= Gravity.TOP;
            }
        }
        if (width < 0 && intrinsicWidth < 0) {
            gravity |= Gravity.FILL_HORIZONTAL;
        }
        if (height < 0 && intrinsicHeight < 0) {
            gravity |= Gravity.FILL_VERTICAL;
        }
        return gravity;
    }

    @Override
    public int getIntrinsicWidth() {
        int width = -1;
        int padL = 0;
        int padR = 0;
        final boolean nest = mLayerState.mPaddingMode == PADDING_MODE_NEST;
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final ChildDrawable r = array[i];
            if (r.mDrawable == null) {
                continue;
            }
            final int insetL = r.mInsetS != INSET_UNDEFINED ? r.mInsetS : r.mInsetL;
            final int insetR = r.mInsetE != INSET_UNDEFINED ? r.mInsetE : r.mInsetR;
            final int minWidth = r.mWidth < 0 ? r.mDrawable.getIntrinsicWidth() : r.mWidth;
            final int w = minWidth < 0 ? -1 : minWidth + insetL + insetR + padL + padR;
            if (w > width) {
                width = w;
            }
            if (nest) {
                padL += mPaddingL[i];
                padR += mPaddingR[i];
            }
        }
        return width;
    }

    @Override
    public int getIntrinsicHeight() {
        int height = -1;
        int padT = 0;
        int padB = 0;
        final boolean nest = mLayerState.mPaddingMode == PADDING_MODE_NEST;
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final ChildDrawable r = array[i];
            if (r.mDrawable == null) {
                continue;
            }
            final int minHeight = r.mHeight < 0 ? r.mDrawable.getIntrinsicHeight() : r.mHeight;
            final int h = minHeight < 0 ? -1 : minHeight + r.mInsetT + r.mInsetB + padT + padB;
            if (h > height) {
                height = h;
            }
            if (nest) {
                padT += mPaddingT[i];
                padB += mPaddingB[i];
            }
        }
        return height;
    }

    /** Refreshes layer {@code i}'s cached padding; true if it changed. */
    private boolean refreshChildPadding(int i, ChildDrawable r) {
        if (r.mDrawable != null) {
            final Rect rect = mTmpRect;
            r.mDrawable.getPadding(rect);
            if (rect.left != mPaddingL[i] || rect.top != mPaddingT[i]
                    || rect.right != mPaddingR[i] || rect.bottom != mPaddingB[i]) {
                mPaddingL[i] = rect.left;
                mPaddingT[i] = rect.top;
                mPaddingR[i] = rect.right;
                mPaddingB[i] = rect.bottom;
                return true;
            }
        }
        return false;
    }

    void ensurePadding() {
        final int n = mLayerState.mNumChildren;
        if (mPaddingL != null && mPaddingL.length >= n) {
            return;
        }
        mPaddingL = mPaddingL == null ? new int[n] : java.util.Arrays.copyOf(mPaddingL, n);
        mPaddingT = mPaddingT == null ? new int[n] : java.util.Arrays.copyOf(mPaddingT, n);
        mPaddingR = mPaddingR == null ? new int[n] : java.util.Arrays.copyOf(mPaddingR, n);
        mPaddingB = mPaddingB == null ? new int[n] : java.util.Arrays.copyOf(mPaddingB, n);
    }

    void refreshPadding() {
        final int n = mLayerState.mNumChildren;
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < n; i++) {
            refreshChildPadding(i, array[i]);
        }
    }

    @Override
    public ConstantState getConstantState() {
        if (mLayerState.canConstantState()) {
            mLayerState.mChangingConfigurations = getChangingConfigurations();
            return mLayerState;
        }
        return null;
    }

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mLayerState = createConstantState(mLayerState, null);
            final ChildDrawable[] array = mLayerState.mChildren;
            final int n = mLayerState.mNumChildren;
            for (int i = 0; i < n; i++) {
                final Drawable dr = array[i].mDrawable;
                if (dr != null) {
                    dr.mutate();
                }
            }
            mMutated = true;
        }
        return this;
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        boolean changed = false;
        final ChildDrawable[] array = mLayerState.mChildren;
        for (int i = 0; i < mLayerState.mNumChildren; i++) {
            final Drawable dr = array[i].mDrawable;
            if (dr != null) {
                changed |= dr.setLayoutDirection(layoutDirection);
            }
        }
        updateLayerBounds(getBounds());
        return changed;
    }

    /** One layer: its drawable and placement. */
    static class ChildDrawable {
        Drawable mDrawable;
        int mInsetL;
        int mInsetT;
        int mInsetR;
        int mInsetB;
        int mInsetS = INSET_UNDEFINED;
        int mInsetE = INSET_UNDEFINED;
        int mWidth = -1;
        int mHeight = -1;
        int mGravity = Gravity.NO_GRAVITY;
        int mId = android.view.View.NO_ID;
        int mDensity;

        ChildDrawable(int density) {
            mDensity = density;
        }

        /** A copy for {@code owner}, with a new drawable from the original's constant state. */
        ChildDrawable(ChildDrawable orig, LayerDrawable owner, Resources res) {
            final Drawable dr = orig.mDrawable;
            final Drawable clone;
            if (dr != null) {
                final ConstantState cs = dr.getConstantState();
                clone = cs == null ? dr : res != null ? cs.newDrawable(res) : cs.newDrawable();
                clone.setLayoutDirection(dr.getLayoutDirection());
                clone.setBounds(dr.getBounds());
                clone.setLevel(dr.getLevel());
                clone.setCallback(owner);
            } else {
                clone = null;
            }
            mDrawable = clone;
            mInsetL = orig.mInsetL;
            mInsetT = orig.mInsetT;
            mInsetR = orig.mInsetR;
            mInsetB = orig.mInsetB;
            mInsetS = orig.mInsetS;
            mInsetE = orig.mInsetE;
            mWidth = orig.mWidth;
            mHeight = orig.mHeight;
            mGravity = orig.mGravity;
            mId = orig.mId;
            mDensity = resolveDensity(res, orig.mDensity);
        }
    }

    static class LayerState extends ConstantState {
        int mDensity;
        int mNumChildren;
        ChildDrawable[] mChildren;
        int mPaddingTop = -1;
        int mPaddingBottom = -1;
        int mPaddingLeft = -1;
        int mPaddingRight = -1;
        int mPaddingStart = -1;
        int mPaddingEnd = -1;
        int mOpacityOverride = PixelFormat.UNKNOWN;
        int mChangingConfigurations;
        int mChildrenChangingConfigurations;
        private boolean mCheckedOpacity;
        private int mOpacity;
        private boolean mCheckedStateful;
        private boolean mIsStateful;
        int mPaddingMode = PADDING_MODE_NEST;

        LayerState(LayerState orig, LayerDrawable owner, Resources res) {
            mDensity = resolveDensity(res, orig != null ? orig.mDensity : 0);
            if (orig != null) {
                final ChildDrawable[] origChildDrawable = orig.mChildren;
                final int n = orig.mNumChildren;
                mNumChildren = n;
                mChildren = new ChildDrawable[n];
                mChangingConfigurations = orig.mChangingConfigurations;
                mChildrenChangingConfigurations = orig.mChildrenChangingConfigurations;
                for (int i = 0; i < n; i++) {
                    mChildren[i] = new ChildDrawable(origChildDrawable[i], owner, res);
                }
                mCheckedOpacity = orig.mCheckedOpacity;
                mOpacity = orig.mOpacity;
                mCheckedStateful = orig.mCheckedStateful;
                mIsStateful = orig.mIsStateful;
                mPaddingMode = orig.mPaddingMode;
                mPaddingTop = orig.mPaddingTop;
                mPaddingBottom = orig.mPaddingBottom;
                mPaddingLeft = orig.mPaddingLeft;
                mPaddingRight = orig.mPaddingRight;
                mPaddingStart = orig.mPaddingStart;
                mPaddingEnd = orig.mPaddingEnd;
                mOpacityOverride = orig.mOpacityOverride;
            } else {
                mNumChildren = 0;
                mChildren = null;
            }
        }

        @Override
        public Drawable newDrawable() {
            return new LayerDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new LayerDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations | mChildrenChangingConfigurations;
        }

        final int getOpacity() {
            if (mCheckedOpacity) {
                return mOpacity;
            }
            final ChildDrawable[] array = mChildren;
            int op = PixelFormat.TRANSPARENT;
            boolean first = true;
            for (int i = 0; i < mNumChildren; i++) {
                final Drawable dr = array[i].mDrawable;
                if (dr != null) {
                    op = first ? dr.getOpacity() : Drawable.resolveOpacity(op, dr.getOpacity());
                    first = false;
                }
            }
            mOpacity = op;
            mCheckedOpacity = true;
            return op;
        }

        final boolean isStateful() {
            if (mCheckedStateful) {
                return mIsStateful;
            }
            boolean isStateful = false;
            for (int i = 0; i < mNumChildren; i++) {
                final Drawable dr = mChildren[i].mDrawable;
                if (dr != null && dr.isStateful()) {
                    isStateful = true;
                    break;
                }
            }
            mIsStateful = isStateful;
            mCheckedStateful = true;
            return isStateful;
        }

        final boolean canConstantState() {
            for (int i = 0; i < mNumChildren; i++) {
                final Drawable dr = mChildren[i].mDrawable;
                if (dr != null && dr.getConstantState() == null) {
                    return false;
                }
            }
            return true;
        }

        void invalidateCache() {
            mCheckedOpacity = false;
            mCheckedStateful = false;
        }
    }
}
