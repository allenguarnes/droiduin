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

import com.android.internal.graphics.ColorUtils;
import com.android.internal.graphics.cam.Cam;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.util.Arrays;

/**
 * Colors per view state, inflated from {@code <selector>} XML or built from a single color,
 * with AOSP's alpha and {@code android:lStar} (CAM16 tone) modulation and theme
 * re-application ({@link #obtainForTheme}). Not ported: the ComplexColor base class and
 * proto serialization.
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
    private static final int ITEM_LSTAR = 2;

    private int[][] mThemeAttrs;
    private int mChangingConfigurations;
    private int[][] mStateSpecs;
    private int[] mColors;
    private int mDefaultColor;
    private boolean mIsOpaque;

    private ColorStateList() {
    }

    /** Creates a ColorStateList that is a deep copy of {@code orig} (AOSP). */
    private ColorStateList(ColorStateList orig) {
        if (orig != null) {
            mChangingConfigurations = orig.mChangingConfigurations;
            mStateSpecs = orig.mStateSpecs;
            mDefaultColor = orig.mDefaultColor;
            mIsOpaque = orig.mIsOpaque;

            // Deep copy, these may change due to applyTheme().
            mThemeAttrs = orig.mThemeAttrs.clone();
            mColors = orig.mColors.clone();
        }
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

        boolean hasUnresolvedAttrs = false;

        int[][] stateSpecList = new int[20][];
        int[][] themeAttrsList = new int[stateSpecList.length][];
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
            final int[] themeAttrs = a.extractThemeAttrs();
            final int baseColor = a.getColor(ITEM_COLOR, MAGENTA);
            final float alphaMod = a.getFloat(ITEM_ALPHA, 1.0f);
            final float lStar = a.getFloat(ITEM_LSTAR, -1.0f);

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

            // Apply alpha and luma modulation. If we couldn't resolve the color or
            // alpha yet, the default values leave us enough information to
            // modulate again during applyTheme().
            final int color = modulateColor(baseColor, alphaMod, lStar);

            if (listSize == 0 || stateSpec.length == 0) {
                defaultColor = color;
            }

            if (themeAttrs != null) {
                hasUnresolvedAttrs = true;
            }

            if (listSize == colorList.length) {
                colorList = Arrays.copyOf(colorList, listSize * 2);
                themeAttrsList = Arrays.copyOf(themeAttrsList, listSize * 2);
                stateSpecList = Arrays.copyOf(stateSpecList, listSize * 2);
            }
            colorList[listSize] = color;
            themeAttrsList[listSize] = themeAttrs;
            stateSpecList[listSize] = stateSpec;
            listSize++;
        }

        mChangingConfigurations = changingConfigurations;
        mDefaultColor = defaultColor;

        if (hasUnresolvedAttrs) {
            mThemeAttrs = Arrays.copyOf(themeAttrsList, listSize);
        } else {
            mThemeAttrs = null;
        }

        mColors = Arrays.copyOf(colorList, listSize);
        mStateSpecs = Arrays.copyOf(stateSpecList, listSize);

        onColorsChanged();
    }

    /**
     * Whether theme attributes are left to resolve ({@link #obtainForTheme}); AOSP's hidden
     * {@code ComplexColor} method.
     */
    @droiduin.Internal
    public boolean canApplyTheme() {
        return mThemeAttrs != null;
    }

    private void applyTheme(Resources.Theme t) {
        if (mThemeAttrs == null) {
            return;
        }

        boolean hasUnresolvedAttrs = false;

        final int[][] themeAttrsList = mThemeAttrs;
        final int N = themeAttrsList.length;
        for (int i = 0; i < N; i++) {
            if (themeAttrsList[i] != null) {
                final TypedArray a = t.resolveAttributes(themeAttrsList[i], ITEM_ATTRS);

                final float defaultAlphaMod;
                if (themeAttrsList[i][ITEM_COLOR] != 0) {
                    // If the base color hasn't been resolved yet, the current
                    // color's alpha channel is either full-opacity (if we
                    // haven't resolved the alpha modulation yet) or
                    // pre-modulated. Either is okay as a default value.
                    defaultAlphaMod = (mColors[i] >>> 24) / 255.0f;
                } else {
                    // Otherwise, the only correct default value is 1. Even if
                    // nothing is resolved during this call, we can apply this
                    // multiple times without losing of information.
                    defaultAlphaMod = 1.0f;
                }

                // Extract the theme attributes, if any, before attempting to
                // read from the typed array. This prevents a crash if we have
                // unresolved attrs.
                themeAttrsList[i] = a.extractThemeAttrs(themeAttrsList[i]);
                if (themeAttrsList[i] != null) {
                    hasUnresolvedAttrs = true;
                }

                final int baseColor = a.getColor(ITEM_COLOR, mColors[i]);
                final float alphaMod = a.getFloat(ITEM_ALPHA, defaultAlphaMod);
                final float lStar = a.getFloat(ITEM_LSTAR, -1.0f);
                mColors[i] = modulateColor(baseColor, alphaMod, lStar);

                // Account for any configuration changes.
                mChangingConfigurations |= a.getChangingConfigurations();

                a.recycle();
            }
        }

        if (!hasUnresolvedAttrs) {
            mThemeAttrs = null;
        }

        onColorsChanged();
    }

    /**
     * This list with its theme attributes resolved through {@code t} (a copy), or this list
     * when it has none; AOSP's hidden {@code ComplexColor} method.
     */
    @droiduin.Internal
    public ColorStateList obtainForTheme(Resources.Theme t) {
        if (t == null || !canApplyTheme()) {
            return this;
        }

        final ColorStateList clone = new ColorStateList(this);
        clone.applyTheme(t);
        return clone;
    }

    private int modulateColor(int baseColor, float alphaMod, float lStar) {
        final boolean validLStar = lStar >= 0.0f && lStar <= 100.0f;
        if (alphaMod == 1.0f && !validLStar) {
            return baseColor;
        }

        final int baseAlpha = baseColor >>> 24;
        final int alpha = android.util.MathUtils.constrain(
                (int) (baseAlpha * alphaMod + 0.5f), 0, 255);

        if (validLStar) {
            final Cam baseCam = ColorUtils.colorToCAM(baseColor);
            baseColor = ColorUtils.CAMToColor(baseCam.getHue(), baseCam.getChroma(), lStar);
        }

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
    public ColorStateList withLStar(float lStar) {
        final int[] colors = new int[mColors.length];
        final int len = colors.length;
        for (int i = 0; i < len; i++) {
            colors[i] = modulateColor(mColors[i], 1.0f /* alphaMod */, lStar);
        }

        return new ColorStateList(mStateSpecs, colors);
    }

    /** Whether a state spec names {@code state_focused} (AOSP's hidden method). */
    @droiduin.Internal
    public boolean hasFocusStateSpecified() {
        // StateSet.containsAttribute
        for (int[] spec : mStateSpecs) {
            if (spec == null) {
                break;
            }
            for (int specAttr : spec) {
                if (specAttr == android.R.attr.state_focused
                        || -specAttr == android.R.attr.state_focused) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The state specs (AOSP's hidden accessor, used by apps through reflection). */
    @droiduin.Internal
    public int[][] getStates() {
        return mStateSpecs;
    }

    /** The colors, one per state spec (AOSP's hidden accessor). */
    @droiduin.Internal
    public int[] getColors() {
        return mColors;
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
        return "ColorStateList{" +
               "mThemeAttrs=" + Arrays.deepToString(mThemeAttrs) +
               "mChangingConfigurations=" + mChangingConfigurations +
               "mStateSpecs=" + Arrays.deepToString(mStateSpecs)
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
