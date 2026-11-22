package android.graphics.text;

/**
 * Line-break style, word style and hyphenation for text layout (value object). Our line
 * breaker uses the JDK's break iterator, so the values are kept but do not change breaks.
 */
public final class LineBreakConfig implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.graphics.text.LineBreakConfig> CREATOR = null;
    public static final int HYPHENATION_DISABLED = 0;
    public static final int HYPHENATION_ENABLED = 1;
    public static final int HYPHENATION_UNSPECIFIED = -1;
    public static final int LINE_BREAK_STYLE_AUTO = 5;
    public static final int LINE_BREAK_STYLE_LOOSE = 1;
    public static final int LINE_BREAK_STYLE_NONE = 0;
    public static final int LINE_BREAK_STYLE_NORMAL = 2;
    public static final int LINE_BREAK_STYLE_NO_BREAK = 4;
    public static final int LINE_BREAK_STYLE_STRICT = 3;
    public static final int LINE_BREAK_STYLE_UNSPECIFIED = -1;
    public static final int LINE_BREAK_WORD_STYLE_AUTO = 2;
    public static final int LINE_BREAK_WORD_STYLE_NONE = 0;
    public static final int LINE_BREAK_WORD_STYLE_PHRASE = 1;
    public static final int LINE_BREAK_WORD_STYLE_UNSPECIFIED = -1;

    private int mLineBreakStyle = LINE_BREAK_STYLE_UNSPECIFIED;
    private int mLineBreakWordStyle = LINE_BREAK_WORD_STYLE_UNSPECIFIED;
    private int mHyphenation = HYPHENATION_UNSPECIFIED;

    LineBreakConfig() {
    }
    public int describeContents() {
        return 0;
    }
    public int getHyphenation() {
        return mHyphenation;
    }
    public int getLineBreakStyle() {
        return mLineBreakStyle;
    }
    public int getLineBreakWordStyle() {
        return mLineBreakWordStyle;
    }
    /** AOSP: the other config's specified values win. */
    public LineBreakConfig merge(LineBreakConfig p0) {
        return new Builder().merge(this).merge(p0).build();
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.graphics.text.LineBreakConfig#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof LineBreakConfig c && c.mLineBreakStyle == mLineBreakStyle
                && c.mLineBreakWordStyle == mLineBreakWordStyle && c.mHyphenation == mHyphenation;
    }

    @Override
    public int hashCode() {
        return (mLineBreakStyle * 31 + mLineBreakWordStyle) * 31 + mHyphenation;
    }

    public static final class Builder {
        private int mLineBreakStyle = LINE_BREAK_STYLE_UNSPECIFIED;
        private int mLineBreakWordStyle = LINE_BREAK_WORD_STYLE_UNSPECIFIED;
        private int mHyphenation = HYPHENATION_UNSPECIFIED;

        public Builder() {
        }
        public LineBreakConfig build() {
            LineBreakConfig c = new LineBreakConfig();
            c.mLineBreakStyle = mLineBreakStyle;
            c.mLineBreakWordStyle = mLineBreakWordStyle;
            c.mHyphenation = mHyphenation;
            return c;
        }
        public Builder merge(LineBreakConfig p0) {
            if (p0.mLineBreakStyle != LINE_BREAK_STYLE_UNSPECIFIED) {
                mLineBreakStyle = p0.mLineBreakStyle;
            }
            if (p0.mLineBreakWordStyle != LINE_BREAK_WORD_STYLE_UNSPECIFIED) {
                mLineBreakWordStyle = p0.mLineBreakWordStyle;
            }
            if (p0.mHyphenation != HYPHENATION_UNSPECIFIED) {
                mHyphenation = p0.mHyphenation;
            }
            return this;
        }
        public Builder setHyphenation(int p0) {
            mHyphenation = p0;
            return this;
        }
        public Builder setLineBreakStyle(int p0) {
            mLineBreakStyle = p0;
            return this;
        }
        public Builder setLineBreakWordStyle(int p0) {
            mLineBreakWordStyle = p0;
            return this;
        }
    }
}
