package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * Paint state in plain Java fields. Recording writes it as a compact paint record (see
 * {@link #write}); text measurement calls synchronous natives that measure with a cached Skia
 * {@code Font} for the same (typeface, size, scale, skew, flags) the replay draws with.
 */
public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1;
    public static final int FILTER_BITMAP_FLAG = 2;
    public static final int DITHER_FLAG = 4;
    public static final int UNDERLINE_TEXT_FLAG = 8;
    public static final int STRIKE_THRU_TEXT_FLAG = 16;
    public static final int FAKE_BOLD_TEXT_FLAG = 32;
    public static final int LINEAR_TEXT_FLAG = 64;
    public static final int SUBPIXEL_TEXT_FLAG = 128;
    public static final int DEV_KERN_TEXT_FLAG = 256;
    public static final int EMBEDDED_BITMAP_TEXT_FLAG = 1024;
    public static final int VERTICAL_TEXT_FLAG = 4096;
    public static final int TEXT_RUN_FLAG_LEFT_EDGE = 8192;
    public static final int TEXT_RUN_FLAG_RIGHT_EDGE = 16384;
    public static final int HINTING_OFF = 0;
    public static final int HINTING_ON = 1;
    public static final int CURSOR_AFTER = 0;
    public static final int CURSOR_AT_OR_AFTER = 1;
    public static final int CURSOR_BEFORE = 2;
    public static final int CURSOR_AT_OR_BEFORE = 3;
    public static final int CURSOR_AT = 4;
    public static final int START_HYPHEN_EDIT_NO_EDIT = 0;
    public static final int START_HYPHEN_EDIT_INSERT_HYPHEN = 1;
    public static final int START_HYPHEN_EDIT_INSERT_ZWJ = 2;
    public static final int END_HYPHEN_EDIT_NO_EDIT = 0;
    public static final int END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN = 1;
    public static final int END_HYPHEN_EDIT_INSERT_HYPHEN = 2;
    public static final int END_HYPHEN_EDIT_INSERT_ARMENIAN_HYPHEN = 3;
    public static final int END_HYPHEN_EDIT_INSERT_MAQAF = 4;
    public static final int END_HYPHEN_EDIT_INSERT_UCAS_HYPHEN = 5;
    public static final int END_HYPHEN_EDIT_INSERT_ZWJ_AND_HYPHEN = 6;

    // Flags every Android Paint carries (AOSP Paint.HIDDEN_DEFAULT_PAINT_FLAGS).
    private static final int HIDDEN_DEFAULT_FLAGS =
            DEV_KERN_TEXT_FLAG | EMBEDDED_BITMAP_TEXT_FLAG | FILTER_BITMAP_FLAG;

    private int mFlags;
    private int mColor;
    private Style mStyle;
    private Cap mCap;
    private Join mJoin;
    private Align mAlign;
    private float mStrokeWidth;
    private float mMiter;
    private float mTextSize;
    private float mScaleX;
    private float mSkewX;
    private float mLetterSpacing;
    private Typeface mTypeface;
    private Shader mShader;
    private ColorFilter mColorFilter;
    private BlendMode mBlendMode;
    /** Bumped by every setter; with the shader's version, keys the display list paint slots. */
    private int mVersion;
    private char[] mChars;
    private float[] mMetrics;

    public Paint() {
        this(ANTI_ALIAS_FLAG);
    }

    public Paint(int flags) {
        reset();
        mFlags = flags | HIDDEN_DEFAULT_FLAGS;
    }

    public Paint(Paint paint) {
        set(paint);
    }

    public void reset() {
        mFlags = HIDDEN_DEFAULT_FLAGS | ANTI_ALIAS_FLAG;
        mColor = 0xFF000000;
        mStyle = Style.FILL;
        mCap = Cap.BUTT;
        mJoin = Join.MITER;
        mAlign = Align.LEFT;
        mStrokeWidth = 0;
        mMiter = 4;
        mTextSize = 12;
        mScaleX = 1;
        mSkewX = 0;
        mLetterSpacing = 0;
        mTypeface = null;
        mShader = null;
        mColorFilter = null;
        mBlendMode = null;
        mVersion++;
    }

    public void set(Paint src) {
        if (src == this) {
            return;
        }
        mFlags = src.mFlags;
        mColor = src.mColor;
        mStyle = src.mStyle;
        mCap = src.mCap;
        mJoin = src.mJoin;
        mAlign = src.mAlign;
        mStrokeWidth = src.mStrokeWidth;
        mMiter = src.mMiter;
        mTextSize = src.mTextSize;
        mScaleX = src.mScaleX;
        mSkewX = src.mSkewX;
        mLetterSpacing = src.mLetterSpacing;
        mTypeface = src.mTypeface;
        mShader = src.mShader;
        mColorFilter = src.mColorFilter;
        mBlendMode = src.mBlendMode;
        mVersion++;
    }

    // ---- flags ----

    public int getFlags() {
        return mFlags;
    }

    public void setFlags(int flags) {
        mFlags = flags;
        mVersion++;
    }

    private void flag(int f, boolean on) {
        setFlags(on ? mFlags | f : mFlags & ~f);
    }

    public final boolean isAntiAlias() {
        return (mFlags & ANTI_ALIAS_FLAG) != 0;
    }

    public void setAntiAlias(boolean aa) {
        flag(ANTI_ALIAS_FLAG, aa);
    }

    public final boolean isDither() {
        return (mFlags & DITHER_FLAG) != 0;
    }

    public void setDither(boolean dither) {
        flag(DITHER_FLAG, dither);
    }

    public final boolean isFilterBitmap() {
        return (mFlags & FILTER_BITMAP_FLAG) != 0;
    }

    public void setFilterBitmap(boolean filter) {
        flag(FILTER_BITMAP_FLAG, filter);
    }

    public final boolean isFakeBoldText() {
        return (mFlags & FAKE_BOLD_TEXT_FLAG) != 0;
    }

    public void setFakeBoldText(boolean fakeBoldText) {
        flag(FAKE_BOLD_TEXT_FLAG, fakeBoldText);
    }

    public final boolean isLinearText() {
        return (mFlags & LINEAR_TEXT_FLAG) != 0;
    }

    public void setLinearText(boolean linearText) {
        flag(LINEAR_TEXT_FLAG, linearText);
    }

    public final boolean isSubpixelText() {
        return (mFlags & SUBPIXEL_TEXT_FLAG) != 0;
    }

    public void setSubpixelText(boolean subpixelText) {
        flag(SUBPIXEL_TEXT_FLAG, subpixelText);
    }

    public final boolean isUnderlineText() {
        return (mFlags & UNDERLINE_TEXT_FLAG) != 0;
    }

    public void setUnderlineText(boolean underlineText) {
        flag(UNDERLINE_TEXT_FLAG, underlineText);
    }

    public final boolean isStrikeThruText() {
        return (mFlags & STRIKE_THRU_TEXT_FLAG) != 0;
    }

    public void setStrikeThruText(boolean strikeThruText) {
        flag(STRIKE_THRU_TEXT_FLAG, strikeThruText);
    }

    // ---- color and compositing ----

    public int getColor() {
        return mColor;
    }

    public void setColor(int color) {
        mColor = color;
        mVersion++;
    }

    public int getAlpha() {
        return mColor >>> 24;
    }

    public void setAlpha(int a) {
        setColor((mColor & 0x00FFFFFF) | (a & 0xFF) << 24);
    }

    public void setARGB(int a, int r, int g, int b) {
        setColor((a & 0xFF) << 24 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | (b & 0xFF));
    }

    public Shader getShader() {
        return mShader;
    }

    public Shader setShader(Shader shader) {
        mShader = shader;
        mVersion++;
        return shader;
    }

    public ColorFilter getColorFilter() {
        return mColorFilter;
    }

    public ColorFilter setColorFilter(ColorFilter filter) {
        mColorFilter = filter;
        mVersion++;
        return filter;
    }

    public BlendMode getBlendMode() {
        return mBlendMode;
    }

    public void setBlendMode(BlendMode blendmode) {
        mBlendMode = blendmode;
        mVersion++;
    }

    // ---- stroke ----

    public Style getStyle() {
        return mStyle;
    }

    public void setStyle(Style style) {
        mStyle = style;
        mVersion++;
    }

    public float getStrokeWidth() {
        return mStrokeWidth;
    }

    public void setStrokeWidth(float width) {
        mStrokeWidth = width;
        mVersion++;
    }

    public float getStrokeMiter() {
        return mMiter;
    }

    public void setStrokeMiter(float miter) {
        mMiter = miter;
        mVersion++;
    }

    public Cap getStrokeCap() {
        return mCap;
    }

    public void setStrokeCap(Cap cap) {
        mCap = cap;
        mVersion++;
    }

    public Join getStrokeJoin() {
        return mJoin;
    }

    public void setStrokeJoin(Join join) {
        mJoin = join;
        mVersion++;
    }

    // ---- text attributes ----

    public Typeface getTypeface() {
        return mTypeface;
    }

    public Typeface setTypeface(Typeface typeface) {
        mTypeface = typeface;
        mVersion++;
        return typeface;
    }

    public Align getTextAlign() {
        return mAlign;
    }

    public void setTextAlign(Align align) {
        mAlign = align;
        mVersion++;
    }

    public float getTextSize() {
        return mTextSize;
    }

    public void setTextSize(float textSize) {
        if (textSize > 0) {
            mTextSize = textSize;
            mVersion++;
        }
    }

    public float getTextScaleX() {
        return mScaleX;
    }

    public void setTextScaleX(float scaleX) {
        mScaleX = scaleX;
        mVersion++;
    }

    public float getTextSkewX() {
        return mSkewX;
    }

    public void setTextSkewX(float skewX) {
        mSkewX = skewX;
        mVersion++;
    }

    public float getLetterSpacing() {
        return mLetterSpacing;
    }

    public void setLetterSpacing(float letterSpacing) {
        mLetterSpacing = letterSpacing;
        mVersion++;
    }

    // ---- measurement ----

    public float measureText(char[] text, int index, int count) {
        checkRange(text.length, index, index + count);
        return nMeasure(text, index, count, tf(), mTextSize, mScaleX, mSkewX, mFlags,
                mLetterSpacing);
    }

    public float measureText(String text, int start, int end) {
        return measureText((CharSequence) text, start, end);
    }

    public float measureText(String text) {
        return measureText((CharSequence) text, 0, text.length());
    }

    public float measureText(CharSequence text, int start, int end) {
        checkRange(text.length(), start, end);
        return nMeasure(chars(text, start, end), 0, end - start, tf(), mTextSize, mScaleX, mSkewX,
                mFlags, mLetterSpacing);
    }

    public int getTextWidths(char[] text, int index, int count, float[] widths) {
        checkRange(text.length, index, index + count);
        if (widths.length < count) {
            throw new ArrayIndexOutOfBoundsException();
        }
        nWidths(text, index, count, tf(), mTextSize, mScaleX, mSkewX, mFlags, mLetterSpacing,
                widths);
        return count;
    }

    public int getTextWidths(CharSequence text, int start, int end, float[] widths) {
        checkRange(text.length(), start, end);
        return getTextWidths(chars(text, start, end), 0, end - start, widths);
    }

    public int getTextWidths(String text, int start, int end, float[] widths) {
        return getTextWidths((CharSequence) text, start, end, widths);
    }

    public int getTextWidths(String text, float[] widths) {
        return getTextWidths((CharSequence) text, 0, text.length(), widths);
    }

    /** A negative {@code count} measures backwards from {@code index + |count|}. */
    public int breakText(char[] text, int index, int count, float maxWidth,
            float[] measuredWidth) {
        boolean forwards = count >= 0;
        int n = Math.abs(count);
        checkRange(text.length, index, index + n);
        return breakChars(text, index, n, forwards, maxWidth, measuredWidth);
    }

    public int breakText(CharSequence text, int start, int end, boolean measureForwards,
            float maxWidth, float[] measuredWidth) {
        checkRange(text.length(), start, end);
        return breakChars(chars(text, start, end), 0, end - start, measureForwards, maxWidth,
                measuredWidth);
    }

    public int breakText(String text, boolean measureForwards, float maxWidth,
            float[] measuredWidth) {
        return breakText(text, 0, text.length(), measureForwards, maxWidth, measuredWidth);
    }

    private int breakChars(char[] text, int start, int count, boolean forwards, float maxWidth,
            float[] measuredWidth) {
        float[] m = metricsScratch();
        int n = nBreak(text, start, count, forwards, maxWidth, tf(), mTextSize, mScaleX, mSkewX,
                mFlags, mLetterSpacing, m);
        if (measuredWidth != null && measuredWidth.length > 0) {
            measuredWidth[0] = m[0];
        }
        return n;
    }

    public void getTextBounds(String text, int start, int end, Rect bounds) {
        getTextBounds((CharSequence) text, start, end, bounds);
    }

    public void getTextBounds(CharSequence text, int start, int end, Rect bounds) {
        checkRange(text.length(), start, end);
        getTextBounds(chars(text, start, end), 0, end - start, bounds);
    }

    public void getTextBounds(char[] text, int index, int count, Rect bounds) {
        checkRange(text.length, index, index + count);
        float[] m = metricsScratch();
        nBounds(text, index, count, tf(), mTextSize, mScaleX, mSkewX, mFlags, mLetterSpacing, m);
        bounds.left = (int) Math.floor(m[0]);
        bounds.top = (int) Math.floor(m[1]);
        bounds.right = (int) Math.ceil(m[2]);
        bounds.bottom = (int) Math.ceil(m[3]);
    }

    public float getFontMetrics(FontMetrics metrics) {
        float[] m = fontMetrics();
        if (metrics != null) {
            metrics.top = m[0];
            metrics.ascent = m[1];
            metrics.descent = m[2];
            metrics.bottom = m[3];
            metrics.leading = m[4];
        }
        return m[2] - m[1] + m[4];
    }

    public FontMetrics getFontMetrics() {
        FontMetrics fm = new FontMetrics();
        getFontMetrics(fm);
        return fm;
    }

    public int getFontMetricsInt(FontMetricsInt fmi) {
        float[] m = fontMetrics();
        int ascent = Math.round(m[1]), descent = Math.round(m[2]), leading = Math.round(m[4]);
        if (fmi != null) {
            fmi.top = (int) Math.floor(m[0]);
            fmi.ascent = ascent;
            fmi.descent = descent;
            fmi.bottom = (int) Math.ceil(m[3]);
            fmi.leading = leading;
        }
        return descent - ascent + leading;
    }

    public FontMetricsInt getFontMetricsInt() {
        FontMetricsInt fmi = new FontMetricsInt();
        getFontMetricsInt(fmi);
        return fmi;
    }

    public float getFontSpacing() {
        return getFontMetrics(null);
    }

    public float ascent() {
        return fontMetrics()[1];
    }

    public float descent() {
        return fontMetrics()[2];
    }

    private float[] fontMetrics() {
        float[] m = metricsScratch();
        nMetrics(tf(), mTextSize, mScaleX, mSkewX, mFlags, m);
        return m;
    }

    private float[] metricsScratch() {
        float[] m = mMetrics;
        return m != null ? m : (mMetrics = new float[5]);
    }

    private int tf() {
        return (mTypeface != null ? mTypeface : Typeface.DEFAULT).mId;
    }

    /** {@code text[start, end)} copied into a reused scratch array from index 0. */
    private char[] chars(CharSequence text, int start, int end) {
        int n = end - start;
        char[] c = mChars;
        if (c == null || c.length < n) {
            c = mChars = new char[Math.max(n, 32)];
        }
        if (text instanceof String s) {
            s.getChars(start, end, c, 0);
        } else {
            for (int k = 0; k < n; k++) {
                c[k] = text.charAt(start + k);
            }
        }
        return c;
    }

    private static void checkRange(int length, int start, int end) {
        if ((start | end | (end - start) | (length - end)) < 0) {
            throw new IndexOutOfBoundsException();
        }
    }

    // ---- recording ----

    /** Slot key version: this paint's state plus its shader's. */
    int version() {
        return mVersion * 31 + (mShader == null ? 0 : mShader.mVersion);
    }

    /**
     * Appends the paint record: color, flags, packed enums (style | cap << 2 | join << 4 |
     * align << 6 | (blendMode + 1) << 8), strokeWidth, miter, textSize, textScaleX, textSkewX,
     * letterSpacing, typeface id, then the shader and color filter records. 44 bytes without a
     * shader or filter.
     */
    void write(DisplayList dl) {
        dl.ensure(52);
        dl.i(mColor);
        dl.i(mFlags);
        dl.i(mStyle.ordinal() | mCap.ordinal() << 2 | mJoin.ordinal() << 4 | mAlign.ordinal() << 6
                | (mBlendMode == null ? 0 : mBlendMode.ordinal() + 1) << 8);
        dl.f(mStrokeWidth);
        dl.f(mMiter);
        dl.f(mTextSize);
        dl.f(mScaleX);
        dl.f(mSkewX);
        dl.f(mLetterSpacing);
        dl.i(tf());
        if (mShader == null) {
            dl.i(0);
        } else {
            mShader.write(dl);
        }
        dl.ensure(12);
        if (mColorFilter == null) {
            dl.i(0);
        } else {
            mColorFilter.write(dl);
        }
    }

    // ---- natives: text arguments are (typeface id, size, scaleX, skewX, flags[, spacing]) ----

    private static native float nMeasure(char[] text, int start, int count, int typeface,
            float size, float scaleX, float skewX, int flags, float letterSpacing);

    private static native void nWidths(char[] text, int start, int count, int typeface,
            float size, float scaleX, float skewX, int flags, float letterSpacing, float[] widths);

    /** Returns chars that fit; {@code out[0]} gets their width. */
    private static native int nBreak(char[] text, int start, int count, boolean forwards,
            float maxWidth, int typeface, float size, float scaleX, float skewX, int flags,
            float letterSpacing, float[] out);

    /** {@code out[0..4]} gets the ink bounds left, top, right, bottom. */
    private static native void nBounds(char[] text, int start, int count, int typeface,
            float size, float scaleX, float skewX, int flags, float letterSpacing, float[] out);

    /** {@code out[0..5]} gets top, ascent, descent, bottom, leading. */
    private static native void nMetrics(int typeface, float size, float scaleX, float skewX,
            int flags, float[] out);

    /** Ordinals match {@code SkPaint::Style}. */
    public enum Style {
        FILL, STROKE, FILL_AND_STROKE
    }

    /** Ordinals match {@code SkPaint::Cap}. */
    public enum Cap {
        BUTT, ROUND, SQUARE
    }

    /** Ordinals match {@code SkPaint::Join}. */
    public enum Join {
        MITER, ROUND, BEVEL
    }

    public enum Align {
        LEFT, CENTER, RIGHT
    }

    public static class FontMetrics {
        public float top;
        public float ascent;
        public float descent;
        public float bottom;
        public float leading;

        public FontMetrics() {}
    }

    public static class FontMetricsInt {
        public int top;
        public int ascent;
        public int descent;
        public int bottom;
        public int leading;

        public FontMetricsInt() {}

        public void set(FontMetricsInt fmi) {
            top = fmi.top;
            ascent = fmi.ascent;
            descent = fmi.descent;
            bottom = fmi.bottom;
            leading = fmi.leading;
        }

        public void set(FontMetrics fm) {
            top = (int) Math.floor(fm.top);
            ascent = Math.round(fm.ascent);
            descent = Math.round(fm.descent);
            bottom = (int) Math.ceil(fm.bottom);
            leading = Math.round(fm.leading);
        }

        @Override
        public String toString() {
            return "FontMetricsInt: top=" + top + " ascent=" + ascent + " descent=" + descent
                    + " bottom=" + bottom + " leading=" + leading;
        }
    }

    // Not implemented yet.
    public void clearShadowLayer() {
        throw new droiduin.NotImplemented("android.graphics.Paint#clearShadowLayer()");
    }
    public boolean equalsForTextMeasurement(android.graphics.Paint p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#equalsForTextMeasurement(android.graphics.Paint)");
    }
    public long getColorLong() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getColorLong()");
    }
    public int getEndHyphenEdit() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getEndHyphenEdit()");
    }
    public boolean getFillPath(android.graphics.Path p0, android.graphics.Path p1) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFillPath(android.graphics.Path,android.graphics.Path)");
    }
    public String getFontFeatureSettings() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontFeatureSettings()");
    }
    public void getFontMetricsForLocale(android.graphics.Paint.FontMetrics p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontMetricsForLocale(android.graphics.Paint.FontMetrics)");
    }
    public void getFontMetricsInt(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, android.graphics.Paint.FontMetricsInt p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontMetricsInt(java.lang.CharSequence,int,int,int,int,boolean,android.graphics.Paint.FontMetricsInt)");
    }
    public void getFontMetricsInt(char[] p0, int p1, int p2, int p3, int p4, boolean p5, android.graphics.Paint.FontMetricsInt p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontMetricsInt(char[],int,int,int,int,boolean,android.graphics.Paint.FontMetricsInt)");
    }
    public void getFontMetricsIntForLocale(android.graphics.Paint.FontMetricsInt p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontMetricsIntForLocale(android.graphics.Paint.FontMetricsInt)");
    }
    public String getFontVariationSettings() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getFontVariationSettings()");
    }
    public int getHinting() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getHinting()");
    }
    public android.graphics.MaskFilter getMaskFilter() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getMaskFilter()");
    }
    public int getOffsetForAdvance(char[] p0, int p1, int p2, int p3, int p4, boolean p5, float p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getOffsetForAdvance(char[],int,int,int,int,boolean,float)");
    }
    public int getOffsetForAdvance(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, float p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getOffsetForAdvance(java.lang.CharSequence,int,int,int,int,boolean,float)");
    }
    public android.graphics.PathEffect getPathEffect() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getPathEffect()");
    }
    public float getRunAdvance(char[] p0, int p1, int p2, int p3, int p4, boolean p5, int p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getRunAdvance(char[],int,int,int,int,boolean,int)");
    }
    public float getRunAdvance(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, int p6) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getRunAdvance(java.lang.CharSequence,int,int,int,int,boolean,int)");
    }
    public float getRunCharacterAdvance(char[] p0, int p1, int p2, int p3, int p4, boolean p5, int p6, float[] p7, int p8) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getRunCharacterAdvance(char[],int,int,int,int,boolean,int,float[],int)");
    }
    public float getRunCharacterAdvance(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, int p6, float[] p7, int p8) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getRunCharacterAdvance(java.lang.CharSequence,int,int,int,int,boolean,int,float[],int)");
    }
    public int getShadowLayerColor() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getShadowLayerColor()");
    }
    public long getShadowLayerColorLong() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getShadowLayerColorLong()");
    }
    public float getShadowLayerDx() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getShadowLayerDx()");
    }
    public float getShadowLayerDy() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getShadowLayerDy()");
    }
    public float getShadowLayerRadius() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getShadowLayerRadius()");
    }
    public int getStartHyphenEdit() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getStartHyphenEdit()");
    }
    public float getStrikeThruPosition() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getStrikeThruPosition()");
    }
    public float getStrikeThruThickness() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getStrikeThruThickness()");
    }
    public java.util.Locale getTextLocale() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextLocale()");
    }
    public android.os.LocaleList getTextLocales() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextLocales()");
    }
    public void getTextPath(char[] p0, int p1, int p2, float p3, float p4, android.graphics.Path p5) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextPath(char[],int,int,float,float,android.graphics.Path)");
    }
    public void getTextPath(String p0, int p1, int p2, float p3, float p4, android.graphics.Path p5) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextPath(java.lang.String,int,int,float,float,android.graphics.Path)");
    }
    public float getTextRunAdvances(char[] p0, int p1, int p2, int p3, int p4, boolean p5, float[] p6, int p7) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextRunAdvances(char[],int,int,int,int,boolean,float[],int)");
    }
    public int getTextRunCursor(char[] p0, int p1, int p2, boolean p3, int p4, int p5) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextRunCursor(char[],int,int,boolean,int,int)");
    }
    public int getTextRunCursor(CharSequence p0, int p1, int p2, boolean p3, int p4, int p5) {
        throw new droiduin.NotImplemented("android.graphics.Paint#getTextRunCursor(java.lang.CharSequence,int,int,boolean,int,int)");
    }
    public float getUnderlinePosition() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getUnderlinePosition()");
    }
    public float getUnderlineThickness() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getUnderlineThickness()");
    }
    public float getWordSpacing() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getWordSpacing()");
    }
    public android.graphics.Xfermode getXfermode() {
        throw new droiduin.NotImplemented("android.graphics.Paint#getXfermode()");
    }
    public boolean hasGlyph(String p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#hasGlyph(java.lang.String)");
    }
    public void setColor(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setColor(long)");
    }
    public void setEndHyphenEdit(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setEndHyphenEdit(int)");
    }
    public void setFontFeatureSettings(String p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setFontFeatureSettings(java.lang.String)");
    }
    public boolean setFontVariationSettings(String p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setFontVariationSettings(java.lang.String)");
    }
    public void setHinting(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setHinting(int)");
    }
    public android.graphics.MaskFilter setMaskFilter(android.graphics.MaskFilter p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setMaskFilter(android.graphics.MaskFilter)");
    }
    public android.graphics.PathEffect setPathEffect(android.graphics.PathEffect p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setPathEffect(android.graphics.PathEffect)");
    }
    public void setShadowLayer(float p0, float p1, float p2, int p3) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setShadowLayer(float,float,float,int)");
    }
    public void setShadowLayer(float p0, float p1, float p2, long p3) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setShadowLayer(float,float,float,long)");
    }
    public void setStartHyphenEdit(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setStartHyphenEdit(int)");
    }
    public void setTextLocale(java.util.Locale p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setTextLocale(java.util.Locale)");
    }
    public void setTextLocales(android.os.LocaleList p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setTextLocales(android.os.LocaleList)");
    }
    public void setWordSpacing(float p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setWordSpacing(float)");
    }
    public android.graphics.Xfermode setXfermode(android.graphics.Xfermode p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setXfermode(android.graphics.Xfermode)");
    }

    // Not implemented yet.
    @Deprecated public boolean isElegantTextHeight() {
        throw new droiduin.NotImplemented("android.graphics.Paint#isElegantTextHeight()");
    }
    @Deprecated public void setElegantTextHeight(boolean p0) {
        throw new droiduin.NotImplemented("android.graphics.Paint#setElegantTextHeight(boolean)");
    }
}
