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
// Derived from AOSP frameworks/base/core/java/android/content/res/GradientColor.java and
// core/java/android/content/res/TypedArray.java (getComplexColor) @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.util.TypedValue;

import java.io.IOException;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A {@code <gradient>} color of a vector path (AOSP {@code GradientColor}): its shader, and its
 * first color as the default. Also resolves a path's color attributes to a gradient or a
 * {@link ColorStateList}.
 */
final class VectorGradient {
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

    final Shader mShader;
    final int mDefaultColor;

    private VectorGradient(Shader shader, int[] colors) {
        mShader = shader;
        mDefaultColor = colors[0];
    }

    /** AOSP {@code GradientColor.inflate}: root attributes, then {@code <item>} stops. */
    static VectorGradient inflate(Resources r, Resources.Theme theme, XmlPullParser parser,
            AttributeSet attrs) throws XmlPullParserException, IOException {
        final TypedArray a = Drawable.obtainAttributes(r, theme, attrs, GRADIENT_ATTRS);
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
            final TypedArray item = Drawable.obtainAttributes(r, theme, attrs, GRADIENT_ITEM_ATTRS);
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
        return new VectorGradient(shader, colors);
    }

    /**
     * A color attribute: a {@link ColorStateList}, a {@link VectorGradient} (a {@code <gradient>}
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
                    return inflate(r, theme, p, p);
                }
            }
        }
        return a.getColorStateList(index);
    }

    /** A color attribute; transparent when unset or an unresolved theme attribute. */
    static int color(TypedArray a, int index) {
        final TypedValue v = a.peekValue(index);
        return v == null || v.type == TypedValue.TYPE_ATTRIBUTE ? 0 : a.getColor(index, 0);
    }
}
