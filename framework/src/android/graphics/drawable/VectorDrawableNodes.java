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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/VectorDrawable.java
// and libs/hwui/VectorDrawable.cpp @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.drawable.VectorDrawable.VNode;
import android.graphics.drawable.VectorDrawable.VectorDrawableState;
import android.util.AttributeSet;
import android.util.FloatProperty;
import android.util.IntProperty;
import android.util.PathParser;
import android.util.Property;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParserException;

/**
 * The node tree of a {@link VectorDrawable}: groups (transforms, and the clip of their clip
 * paths), clip paths and full paths (fill and stroke paints, trims), each inflated from its
 * element. Named nodes are AnimatedVectorDrawable targets, with their animatable attributes
 * as {@link Property} objects ({@link VNode#getProperty}).
 */
final class VectorDrawableNodes {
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

    private VectorDrawableNodes() {}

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

        VGroup(VGroup g) {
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
            final TypedArray a = Drawable.obtainAttributes(res, theme, attrs, GROUP_ATTRS);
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
        void collectTargets(HashMap<String, Object> targets, VectorDrawableState owner) {
            super.collectTargets(targets, owner);
            for (int i = 0, n = mChildren.size(); i < n; i++) {
                mChildren.get(i).collectTargets(targets, owner);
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
            if (getFloat(index) == v) {
                return;
            }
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
            changed();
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
            if (mPathData != null && PathParser.equalPathData(mPathData, data)) {
                return;
            }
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
            changed();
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
            final TypedArray a = Drawable.obtainAttributes(r, theme, attrs, CLIP_PATH_ATTRS);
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
        VectorGradient mFillGradient;
        VectorGradient mStrokeGradient;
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
            final TypedArray a = Drawable.obtainAttributes(r, theme, attrs, PATH_ATTRS);
            try {
                mChangingConfigurations |= a.getChangingConfigurations();
                mName = a.getString(0);
                setPathString(a.getString(2));
                final Object fill = VectorGradient.complexColor(r, theme, a, 1);
                if (fill instanceof VectorGradient g) {
                    mFillGradient = g;
                    mFillColor = g.mDefaultColor;
                } else if (fill instanceof ColorStateList csl) {
                    mFillColors = csl.isStateful() ? csl : null;
                    mFillColor = csl.getDefaultColor();
                }
                final Object stroke = VectorGradient.complexColor(r, theme, a, 3);
                if (stroke instanceof VectorGradient g) {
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
            if (getFloat(index) == v) {
                return;
            }
            switch (index) {
                case 0:
                    mStrokeWidth = v;
                    mStrokePaint.setStrokeWidth(v);
                    changed();
                    return;
                case 2:
                    mStrokeAlpha = v;
                    changed();
                    return;
                case 4:
                    mFillAlpha = v;
                    changed();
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
            changed();
        }

        /** A solid stroke color; replaces a gradient. */
        void setStrokeColor(int strokeColor) {
            if (mStrokeColor == strokeColor && mStrokeGradient == null) {
                return;
            }
            mStrokeColor = strokeColor;
            if (mStrokeGradient != null) {
                mStrokeGradient = null;
                mStrokePaint.setShader(null);
            }
            changed();
        }

        /** A solid fill color; replaces a gradient. */
        void setFillColor(int fillColor) {
            if (mFillColor == fillColor && mFillGradient == null) {
                return;
            }
            mFillColor = fillColor;
            if (mFillGradient != null) {
                mFillGradient = null;
                mFillPaint.setShader(null);
            }
            changed();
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
}
