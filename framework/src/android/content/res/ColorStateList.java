/*
 * Copyright (C) 2007 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/content/res/ColorStateList.java @ android-15.0.0_r36

package android.content.res;

import android.util.AttributeSet;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.Arrays;

/**
 * Colors per view state, inflated from {@code <selector>} XML or built from
 * a single color. Droiduin subset: no theme re-application after inflation,
 * no {@code android:lStar} modulation, no parceling.
 */
public class ColorStateList implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.res.ColorStateList> CREATOR =
            new android.os.Parcelable.Creator<ColorStateList>() {
                @Override
                public ColorStateList createFromParcel(android.os.Parcel source) {
                    final int n = source.readInt();
                    final int[][] stateSpecs = new int[n][];
                    for (int i = 0; i < n; i++) {
                        stateSpecs[i] = source.createIntArray();
                    }
                    final int[] colors = source.createIntArray();
                    return new ColorStateList(stateSpecs, colors);
                }

                @Override
                public ColorStateList[] newArray(int size) {
                    return new ColorStateList[size];
                }
            };

    private static final int DEFAULT_COLOR = 0xFFFF0000; // Color.RED
    private static final int MAGENTA = 0xFFFF00FF;
    private static final int[][] EMPTY = new int[][] { new int[0] };
    /** Lists made by {@link #valueOf}, by color. */
    private static final android.util.SparseArray<java.lang.ref.WeakReference<ColorStateList>>
            sCache = new android.util.SparseArray<>();

    /** {@code R.styleable.ColorStateListItem}: color, alpha, lStar (sorted by id). */
    private static final int[] ITEM_ATTRS = {
        android.R.attr.color, android.R.attr.alpha, android.R.attr.lStar,
    };
    private static final int ITEM_COLOR = 0;
    private static final int ITEM_ALPHA = 1;

    private int mChangingConfigurations;
    private int[][] mStateSpecs;
    private int[] mColors;
    private int mDefaultColor;
    private boolean mIsOpaque;

    private ColorStateList() {
    }

    public ColorStateList(int[][] states, int[] colors) {
        mStateSpecs = states;
        mColors = colors;
        onColorsChanged();
    }

    /**
     * A single-color list, one shared instance per color while it is referenced (as AOSP), so
     * repeated {@code setTint(color)} calls pass drawables the same list and don't invalidate.
     */
    public static ColorStateList valueOf(int color) {
        synchronized (sCache) {
            final int index = sCache.indexOfKey(color);
            if (index >= 0) {
                final ColorStateList cached = sCache.valueAt(index).get();
                if (cached != null) {
                    return cached;
                }

                // Prune missing entry.
                sCache.removeAt(index);
            }

            // Prune the cache before adding new items.
            final int n = sCache.size();
            for (int i = n - 1; i >= 0; i--) {
                if (sCache.valueAt(i).refersTo(null)) {
                    sCache.removeAt(i);
                }
            }

            final ColorStateList csl = new ColorStateList(EMPTY, new int[] { color });
            sCache.put(color, new java.lang.ref.WeakReference<>(csl));
            return csl;
        }
    }

    @Deprecated public static android.content.res.ColorStateList createFromXml(android.content.res.Resources r, org.xmlpull.v1.XmlPullParser parser) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        return createFromXml(r, parser, null);
    }

    public static ColorStateList createFromXml(Resources r, XmlPullParser parser,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final AttributeSet attrs = (AttributeSet) parser;
        int type;
        while ((type = parser.next()) != XmlPullParser.START_TAG
                   && type != XmlPullParser.END_DOCUMENT) {
            // Seek parser to start tag.
        }
        if (type != XmlPullParser.START_TAG) {
            throw new XmlPullParserException("No start tag found");
        }
        final String name = parser.getName();
        if (!name.equals("selector")) {
            throw new XmlPullParserException(
                    parser.getPositionDescription() + ": invalid color state list tag " + name);
        }
        final ColorStateList colorStateList = new ColorStateList();
        colorStateList.inflate(r, parser, attrs, theme);
        return colorStateList;
    }

    private void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final int innerDepth = parser.getDepth()+1;
        int depth;
        int type;

        int changingConfigurations = 0;
        int defaultColor = DEFAULT_COLOR;

        int[][] stateSpecList = new int[20][];
        int[] colorList = new int[stateSpecList.length];
        int listSize = 0;

        while ((type = parser.next()) != XmlPullParser.END_DOCUMENT
               && ((depth = parser.getDepth()) >= innerDepth || type != XmlPullParser.END_TAG)) {
            if (type != XmlPullParser.START_TAG || depth > innerDepth
                    || !parser.getName().equals("item")) {
                continue;
            }

            final TypedArray a = theme == null
                    ? r.obtainAttributes(attrs, ITEM_ATTRS)
                    : theme.obtainStyledAttributes(attrs, ITEM_ATTRS, 0, 0);
            // A theme attribute the theme doesn't resolve keeps the default, as Android's
            // extractThemeAttrs leaves it (for an applyTheme Droiduin doesn't do).
            final int baseColor = a.getType(ITEM_COLOR) == android.util.TypedValue.TYPE_ATTRIBUTE
                    ? MAGENTA : a.getColor(ITEM_COLOR, MAGENTA);
            final float alphaMod = a.getFloat(ITEM_ALPHA, 1.0f);

            changingConfigurations |= a.getChangingConfigurations();

            a.recycle();

            // Parse all unrecognized attributes as state specifiers.
            int j = 0;
            final int numAttrs = attrs.getAttributeCount();
            int[] stateSpec = new int[numAttrs];
            for (int i = 0; i < numAttrs; i++) {
                final int stateResId = attrs.getAttributeNameResource(i);
                if (stateResId == android.R.attr.color || stateResId == android.R.attr.alpha
                        || stateResId == android.R.attr.lStar) {
                    // Recognized attribute, ignore.
                    continue;
                }
                stateSpec[j++] = attrs.getAttributeBooleanValue(i, false)
                        ? stateResId : -stateResId;
            }
            stateSpec = Arrays.copyOf(stateSpec, j);

            final int color = modulateColor(baseColor, alphaMod);

            if (listSize == 0 || stateSpec.length == 0) {
                defaultColor = color;
            }

            if (listSize == colorList.length) {
                colorList = Arrays.copyOf(colorList, listSize * 2);
                stateSpecList = Arrays.copyOf(stateSpecList, listSize * 2);
            }
            colorList[listSize] = color;
            stateSpecList[listSize] = stateSpec;
            listSize++;
        }

        mChangingConfigurations = changingConfigurations;
        mDefaultColor = defaultColor;
        mColors = Arrays.copyOf(colorList, listSize);
        mStateSpecs = Arrays.copyOf(stateSpecList, listSize);

        onColorsChanged();
    }

    private static int modulateColor(int baseColor, float alphaMod) {
        if (alphaMod == 1.0f) {
            return baseColor;
        }
        final int baseAlpha = baseColor >>> 24;
        final int alpha = Math.max(0, Math.min(255, (int) (baseAlpha * alphaMod + 0.5f)));
        return (baseColor & 0xFFFFFF) | (alpha << 24);
    }

    private void onColorsChanged() {
        int defaultColor = DEFAULT_COLOR;
        boolean isOpaque = true;

        final int[][] states = mStateSpecs;
        final int[] colors = mColors;
        final int N = states.length;
        if (N > 0) {
            defaultColor = colors[0];

            for (int i = N - 1; i > 0; i--) {
                if (states[i].length == 0) {
                    defaultColor = colors[i];
                    break;
                }
            }

            for (int i = 0; i < N; i++) {
                if ((colors[i] >>> 24) != 0xFF) {
                    isOpaque = false;
                    break;
                }
            }
        }

        mDefaultColor = defaultColor;
        mIsOpaque = isOpaque;
    }

    public int describeContents() {
        return 0;
    }
    public int getChangingConfigurations() {
        return mChangingConfigurations;
    }
    /** Whether any of the state specs names {@code state} (as required or excluded). */
    @droiduin.Internal
    public boolean hasState(int state) {
        for (int[] stateSpec : mStateSpecs) {
            for (int spec : stateSpec) {
                if (spec == state || spec == ~state) {
                    return true;
                }
            }
        }
        return false;
    }

    public int getColorForState(int[] stateSet, int defaultColor) {
        final int setLength = mStateSpecs.length;
        for (int i = 0; i < setLength; i++) {
            final int[] stateSpec = mStateSpecs[i];
            if (stateSetMatches(stateSpec, stateSet)) {
                return mColors[i];
            }
        }
        return defaultColor;
    }
    public int getDefaultColor() {
        return mDefaultColor;
    }
    public boolean isOpaque() {
        return mIsOpaque;
    }
    public boolean isStateful() {
        return mStateSpecs.length >= 1 && mStateSpecs[0].length > 0;
    }
    public ColorStateList withAlpha(int alpha) {
        final int[] colors = new int[mColors.length];
        final int len = colors.length;
        for (int i = 0; i < len; i++) {
            colors[i] = (mColors[i] & 0xFFFFFF) | (alpha << 24);
        }
        return new ColorStateList(mStateSpecs, colors);
    }
    public android.content.res.ColorStateList withLStar(float p0) {
        throw new droiduin.NotImplemented("android.content.res.ColorStateList#withLStar(float)");
    }
    public void writeToParcel(android.os.Parcel dest, int flags) {
        final int n = mStateSpecs.length;
        dest.writeInt(n);
        for (int i = 0; i < n; i++) {
            dest.writeIntArray(mStateSpecs[i]);
        }
        dest.writeIntArray(mColors);
    }

    @Override
    public String toString() {
        return "ColorStateList{mStateSpecs=" + Arrays.deepToString(mStateSpecs)
                + "mColors=" + Arrays.toString(mColors)
                + "mDefaultColor=" + mDefaultColor + '}';
    }

    // From AOSP android.util.StateSet#stateSetMatches(int[], int[]).
    private static boolean stateSetMatches(int[] stateSpec, int[] stateSet) {
        if (stateSet == null) {
            return (stateSpec == null || stateSpec.length == 0 || stateSpec[0] == 0);
        }
        int stateSpecSize = stateSpec.length;
        int stateSetSize = stateSet.length;
        for (int i = 0; i < stateSpecSize; i++) {
            int stateSpecState = stateSpec[i];
            if (stateSpecState == 0) {
                // We've reached the end of the cases to match against.
                return true;
            }
            final boolean mustMatch;
            if (stateSpecState > 0) {
                mustMatch = true;
            } else {
                // We use negative values to indicate must-NOT-match states.
                mustMatch = false;
                stateSpecState = -stateSpecState;
            }
            boolean found = false;
            for (int j = 0; j < stateSetSize; j++) {
                final int state = stateSet[j];
                if (state == 0) {
                    // We've reached the end of states to match.
                    if (mustMatch) {
                        // We didn't find this must-match state.
                        return false;
                    } else {
                        // Continue checking other must-not-match states.
                        break;
                    }
                }
                if (state == stateSpecState) {
                    if (mustMatch) {
                        found = true;
                        // Continue checking other other must-match states.
                        break;
                    } else {
                        // Any match of a must-not-match state returns false.
                        return false;
                    }
                }
            }
            if (mustMatch && !found) {
                // We've reached the end of states to match and we didn't
                // find a must-match state.
                return false;
            }
        }
        return true;
    }
}
