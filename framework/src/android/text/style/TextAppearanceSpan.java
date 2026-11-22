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
// Derived from AOSP frameworks/base/core/java/android/text/style/TextAppearanceSpan.java @ android-15.0.0_r36

package android.text.style;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.fonts.FontStyle;
import android.os.LocaleList;
import android.os.Parcel;
import android.text.ParcelableSpan;
import android.text.TextPaint;
import android.text.TextUtils;

/**
 * Sets the text appearance (color, size, typeface, shadow, spacing, font settings) from a
 * TextAppearance style or explicit values.
 */
public class TextAppearanceSpan extends MetricAffectingSpan implements ParcelableSpan {
    private final String mFamilyName;
    private final int mStyle;
    private final int mTextSize;
    private final ColorStateList mTextColor;
    private final ColorStateList mTextColorLink;
    private final Typeface mTypeface;

    private final int mTextFontWeight;
    private final LocaleList mTextLocales;

    private final float mShadowRadius;
    private final float mShadowDx;
    private final float mShadowDy;
    private final int mShadowColor;

    private final boolean mHasElegantTextHeight;
    private final boolean mElegantTextHeight;
    private final boolean mHasLetterSpacing;
    private final float mLetterSpacing;

    private final String mFontFeatureSettings;
    private final String mFontVariationSettings;

    /**
     * Uses the specified TextAppearance resource to determine the
     * text appearance.  The <code>appearance</code> should be, for example,
     * <code>android.R.style.TextAppearance_Small</code>.
     */
    public TextAppearanceSpan(Context context, int appearance) {
        this(context, appearance, -1);
    }

    /**
     * Uses the specified TextAppearance resource to determine the
     * text appearance, and the specified text color resource
     * to determine the color.  The <code>appearance</code> should be,
     * for example, <code>android.R.style.TextAppearance_Small</code>,
     * and the <code>colorList</code> should be, for example,
     * <code>android.R.styleable.Theme_textColorPrimary</code>.
     */
    public TextAppearanceSpan(Context context, int appearance, int colorList) {
        ColorStateList textColor;

        final droiduin.view.PrivateRes.Styleable s = droiduin.view.PrivateRes.styleable(
                context.getResources(), "textColor", "textColorLink", "textSize", "textStyle",
                "fontFamily", "typeface", "textFontWeight", "textLocale", "shadowRadius",
                "shadowDx", "shadowDy", "shadowColor", "elegantTextHeight", "letterSpacing",
                "fontFeatureSettings", "fontVariationSettings");
        TypedArray a = context.obtainStyledAttributes(appearance, s.ids);

        textColor = a.getColorStateList(s.index("textColor"));
        mTextColorLink = a.getColorStateList(s.index("textColorLink"));
        mTextSize = a.getDimensionPixelSize(s.index("textSize"), -1);

        mStyle = a.getInt(s.index("textStyle"), 0);
        mTypeface = a.getFont(s.index("fontFamily"));
        if (mTypeface != null) {
            mFamilyName = null;
        } else {
            String family = a.getString(s.index("fontFamily"));
            if (family != null) {
                mFamilyName = family;
            } else {
                int tf = a.getInt(s.index("typeface"), 0);

                switch (tf) {
                    case 1:
                        mFamilyName = "sans";
                        break;

                    case 2:
                        mFamilyName = "serif";
                        break;

                    case 3:
                        mFamilyName = "monospace";
                        break;

                    default:
                        mFamilyName = null;
                        break;
                }
            }
        }

        mTextFontWeight = a.getInt(s.index("textFontWeight"), /*defValue*/ FontStyle.FONT_WEIGHT_UNSPECIFIED);

        final String localeString = a.getString(s.index("textLocale"));
        if (localeString != null) {
            LocaleList localeList = LocaleList.forLanguageTags(localeString);
            if (!localeList.isEmpty()) {
                mTextLocales = localeList;
            } else {
                mTextLocales = null;
            }
        } else {
            mTextLocales = null;
        }

        mShadowRadius = a.getFloat(s.index("shadowRadius"), 0.0f);
        mShadowDx = a.getFloat(s.index("shadowDx"), 0.0f);
        mShadowDy = a.getFloat(s.index("shadowDy"), 0.0f);
        mShadowColor = a.getInt(s.index("shadowColor"), 0);

        mHasElegantTextHeight = a.hasValue(s.index("elegantTextHeight"));
        mElegantTextHeight = a.getBoolean(s.index("elegantTextHeight"), false);

        mHasLetterSpacing = a.hasValue(s.index("letterSpacing"));
        mLetterSpacing = a.getFloat(s.index("letterSpacing"), 0.0f);

        mFontFeatureSettings = a.getString(s.index("fontFeatureSettings"));

        mFontVariationSettings = a.getString(s.index("fontVariationSettings"));

        a.recycle();

        if (colorList >= 0) {
            // An index into the private Theme styleable, whose layout we don't reproduce.
            throw new droiduin.NotImplemented(
                    "android.text.style.TextAppearanceSpan#<init>(android.content.Context,int,int)"
                            + " with a color list");
        }

        mTextColor = textColor;
    }

    /**
     * Makes text be drawn with the specified typeface, size, style,
     * and colors.
     */
    public TextAppearanceSpan(String family, int style, int size,
                              ColorStateList color, ColorStateList linkColor) {
        mFamilyName = family;
        mStyle = style;
        mTextSize = size;
        mTextColor = color;
        mTextColorLink = linkColor;
        mTypeface = null;

        mTextFontWeight = FontStyle.FONT_WEIGHT_UNSPECIFIED;
        mTextLocales = null;

        mShadowRadius = 0.0f;
        mShadowDx = 0.0f;
        mShadowDy = 0.0f;
        mShadowColor = 0;

        mHasElegantTextHeight = false;
        mElegantTextHeight = false;
        mHasLetterSpacing = false;
        mLetterSpacing = 0.0f;

        mFontFeatureSettings = null;
        mFontVariationSettings = null;
    }

    public TextAppearanceSpan(Parcel src) {
        this(/* familyName= */ src.readString(),
                /* style= */ src.readInt(),
                /* textSize= */ src.readInt(),
                /* textColor= */ (src.readInt() != 0)
                        ? ColorStateList.CREATOR.createFromParcel(src) : null,
                /* textColorLink= */ (src.readInt() != 0)
                        ? ColorStateList.CREATOR.createFromParcel(src) : null,
                /* typeface= */ readTypeface(src),
                /* textFontWeight= */ src.readInt(),
                /* textLocales= */
                src.readParcelable(LocaleList.class.getClassLoader(), LocaleList.class),
                /* shadowRadius= */ src.readFloat(),
                /* shadowDx= */ src.readFloat(),
                /* shadowDy= */ src.readFloat(),
                /* shadowColor= */ src.readInt(),
                /* hasElegantTextHeight= */ src.readBoolean(),
                /* elegantTextHeight= */ src.readBoolean(),
                /* hasLetterSpacing= */ src.readBoolean(),
                /* letterSpacing= */ src.readFloat(),
                /* fontFeatureSettings= */ src.readString(),
                /* fontVariationSettings= */ src.readString());
    }

    private TextAppearanceSpan(String familyName, int style, int textSize,
            ColorStateList textColor, ColorStateList textColorLink,
            Typeface typeface,
            int textFontWeight, LocaleList textLocales, float shadowRadius,
            float shadowDx, float shadowDy, int shadowColor, boolean hasElegantTextHeight,
            boolean elegantTextHeight, boolean hasLetterSpacing, float letterSpacing,
            String fontFeatureSettings, String fontVariationSettings) {
        mFamilyName = familyName;
        mStyle = style;
        mTextSize = textSize;
        mTextColor = textColor;
        mTextColorLink = textColorLink;
        mTypeface = typeface;

        mTextFontWeight = textFontWeight;
        mTextLocales = textLocales;

        mShadowRadius = shadowRadius;
        mShadowDx = shadowDx;
        mShadowDy = shadowDy;
        mShadowColor = shadowColor;

        mHasElegantTextHeight = hasElegantTextHeight;
        mElegantTextHeight = elegantTextHeight;
        mHasLetterSpacing = hasLetterSpacing;
        mLetterSpacing = letterSpacing;

        mFontFeatureSettings = fontFeatureSettings;
        mFontVariationSettings = fontVariationSettings;
    }

    public int getSpanTypeId() {
        return TextUtils.TEXT_APPEARANCE_SPAN;
    }

    public int describeContents() {
        return 0;
    }

    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(mFamilyName);
        dest.writeInt(mStyle);
        dest.writeInt(mTextSize);
        if (mTextColor != null) {
            dest.writeInt(1);
            mTextColor.writeToParcel(dest, flags);
        } else {
            dest.writeInt(0);
        }
        if (mTextColorLink != null) {
            dest.writeInt(1);
            mTextColorLink.writeToParcel(dest, flags);
        } else {
            dest.writeInt(0);
        }
        dest.writeInt(-1); // ponytail: typefaces are not parceled (AOSP: a process table)

        dest.writeInt(mTextFontWeight);
        dest.writeParcelable(mTextLocales, flags);

        dest.writeFloat(mShadowRadius);
        dest.writeFloat(mShadowDx);
        dest.writeFloat(mShadowDy);
        dest.writeInt(mShadowColor);

        dest.writeBoolean(mHasElegantTextHeight);
        dest.writeBoolean(mElegantTextHeight);
        dest.writeBoolean(mHasLetterSpacing);
        dest.writeFloat(mLetterSpacing);

        dest.writeString(mFontFeatureSettings);
        dest.writeString(mFontVariationSettings);
    }

    /**
     * Returns the typeface family specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public String getFamily() {
        return mFamilyName;
    }

    /**
     * Returns the text color specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public ColorStateList getTextColor() {
        return mTextColor;
    }

    /**
     * Returns the link color specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public ColorStateList getLinkTextColor() {
        return mTextColorLink;
    }

    /**
     * Returns the text size specified by this span, or <code>-1</code>
     * if it does not specify one.
     */
    public int getTextSize() {
        return mTextSize;
    }

    /**
     * Returns the text style specified by this span, or <code>0</code>
     * if it does not specify one.
     */
    public int getTextStyle() {
        return mStyle;
    }

    /**
     * Returns the text font weight specified by this span, or
     * <code>FontStyle.FONT_WEIGHT_UNSPECIFIED</code> if it does not specify one.
     */
    public int getTextFontWeight() {
        return mTextFontWeight;
    }

    /**
     * Returns the {@link android.os.LocaleList} specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public LocaleList getTextLocales() {
        return mTextLocales;
    }

    /**
     * Returns the typeface specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public Typeface getTypeface() {
        return mTypeface;
    }

    /**
     * Returns the color of the text shadow specified by this span, or <code>0</code>
     * if it does not specify one.
     */
    public int getShadowColor() {
        return mShadowColor;
    }

    /**
     * Returns the horizontal offset of the text shadow specified by this span, or <code>0.0f</code>
     * if it does not specify one.
     */
    public float getShadowDx() {
        return mShadowDx;
    }

    /**
     * Returns the vertical offset of the text shadow specified by this span, or <code>0.0f</code>
     * if it does not specify one.
     */
    public float getShadowDy() {
        return mShadowDy;
    }

    /**
     * Returns the blur radius of the text shadow specified by this span, or <code>0.0f</code>
     * if it does not specify one.
     */
    public float getShadowRadius() {
        return mShadowRadius;
    }

    /**
     * Returns the font feature settings specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public String getFontFeatureSettings() {
        return mFontFeatureSettings;
    }

    /**
     * Returns the font variation settings specified by this span, or <code>null</code>
     * if it does not specify one.
     */
    public String getFontVariationSettings() {
        return mFontVariationSettings;
    }

    /**
     * Returns the value of elegant height metrics flag specified by this span,
     * or <code>false</code> if it does not specify one.
     */
    public boolean isElegantTextHeight() {
        return mElegantTextHeight;
    }

    /**
     * Returns the value of letter spacing to be added in em unit.
     * @return a letter spacing amount
     */
    public float getLetterSpacing() {
        return mLetterSpacing;
    }

    @Override
    public void updateDrawState(TextPaint ds) {
        updateMeasureState(ds);

        if (mTextColor != null) {
            ds.setColor(mTextColor.getColorForState(ds.drawableState, 0));
        }

        if (mTextColorLink != null) {
            ds.linkColor = mTextColorLink.getColorForState(ds.drawableState, 0);
        }

        if (mShadowColor != 0) {
            ds.setShadowLayer(mShadowRadius, mShadowDx, mShadowDy, mShadowColor);
        }
    }

    @Override
    public void updateMeasureState(TextPaint ds) {
        final Typeface styledTypeface;
        int style = 0;

        if (mTypeface != null) {
            style = mStyle;
            styledTypeface = Typeface.create(mTypeface, style);
        } else if (mFamilyName != null || mStyle != 0) {
            Typeface tf = ds.getTypeface();

            if (tf != null) {
                style = tf.getStyle();
            }

            style |= mStyle;

            if (mFamilyName != null) {
                styledTypeface = Typeface.create(mFamilyName, style);
            } else if (tf == null) {
                styledTypeface = Typeface.defaultFromStyle(style);
            } else {
                styledTypeface = Typeface.create(tf, style);
            }
        } else {
            styledTypeface = null;
        }

        if (styledTypeface != null) {
            final Typeface readyTypeface;
            if (mTextFontWeight >= 0) {
                final int weight = Math.min(FontStyle.FONT_WEIGHT_MAX, mTextFontWeight);
                final boolean italic = (style & Typeface.ITALIC) != 0;
                readyTypeface = ds.setTypeface(Typeface.create(styledTypeface, weight, italic));
            } else {
                readyTypeface = styledTypeface;
            }

            int fake = style & ~readyTypeface.getStyle();

            if ((fake & Typeface.BOLD) != 0) {
                ds.setFakeBoldText(true);
            }

            if ((fake & Typeface.ITALIC) != 0) {
                ds.setTextSkewX(-0.25f);
            }

            ds.setTypeface(readyTypeface);
        }

        if (mTextSize > 0) {
            ds.setTextSize(mTextSize);
        }

        if (mTextLocales != null) {
            ds.setTextLocales(mTextLocales);
        }

        if (mHasElegantTextHeight) {
            ds.setElegantTextHeight(mElegantTextHeight);
        }

        if (mHasLetterSpacing) {
            ds.setLetterSpacing(mLetterSpacing);
        }

        if (mFontFeatureSettings != null) {
            ds.setFontFeatureSettings(mFontFeatureSettings);
        }

        if (mFontVariationSettings != null) {
            ds.setFontVariationSettings(mFontVariationSettings);
        }
    }

    /** The typeface slot of a parcel: always empty (see {@link #writeToParcel}). */
    private static Typeface readTypeface(Parcel src) {
        src.readInt();
        return null;
    }

    @Override
    public String toString() {
        return "TextAppearanceSpan{"
                + "familyName='" + getFamily() + '\''
                + ", style=" + getTextStyle()
                + ", textSize=" + getTextSize()
                + ", textColor=" + getTextColor()
                + ", textColorLink=" + getLinkTextColor()
                + ", typeface=" + getTypeface()
                + ", textFontWeight=" + getTextFontWeight()
                + ", textLocales=" + getTextLocales()
                + ", shadowRadius=" + getShadowRadius()
                + ", shadowDx=" + getShadowDx()
                + ", shadowDy=" + getShadowDy()
                + ", shadowColor=" + String.format("#%08X", getShadowColor())
                + ", elegantTextHeight=" + isElegantTextHeight()
                + ", letterSpacing=" + getLetterSpacing()
                + ", fontFeatureSettings='" + getFontFeatureSettings() + '\''
                + ", fontVariationSettings='" + getFontVariationSettings() + '\''
                + '}';
    }
}
