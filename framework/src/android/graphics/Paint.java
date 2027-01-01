package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * Paint state in plain Java fields. Recording writes it as a compact paint record (see
 * {@link #write}); text measurement calls synchronous natives that shape with HarfBuzz (kerning,
 * ligatures, complex scripts, bidi) through the same cached shaping the replay draws with, so a
 * measured string draws without reshaping. Text runs are shaped on their own: the context range
 * of the {@code *TextRun*} methods is not used.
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

    /** The text natives' flag bit for {@link #HINTING_OFF} (Android keeps it in the SkFont). */
    private static final int HINTING_OFF_TEXT = 0x10000;

    /** Both run edge flags: measureText and getTextWidths measure a whole line (AOSP). */
    private static final int WHOLE_LINE = TEXT_RUN_FLAG_LEFT_EDGE | TEXT_RUN_FLAG_RIGHT_EDGE;

    // Bidi modes of the text natives (AOSP's hidden Paint.BIDI_*). Measurement and drawText
    // resolve the direction from the first strong character, defaulting to left-to-right.
    static final int BIDI_DEFAULT_LTR = 2;
    static final int BIDI_FORCE_LTR = 4;
    static final int BIDI_FORCE_RTL = 5;

    private int mFlags;
    /** The sRGB color drawn. */
    private int mColor;
    /** The color as set by {@link #setColor(long)}; 0 when {@link #mColor} was set as an int. */
    private long mColorLong;
    /** Shadow layer: none when the radius is 0; the color is drawn converted to sRGB. */
    private float mShadowRadius;
    private float mShadowDx;
    private float mShadowDy;
    private long mShadowColor;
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
    private String mFontFeatureSettings;
    /**
     * Native id of the text style extras: {@link #mFontFeatureSettings}, the text locales and
     * {@link #mWordSpacing}; 0 for none, -1 until computed ({@link #textStyle}).
     */
    private int mFeatures;
    private Shader mShader;
    private ColorFilter mColorFilter;
    private BlendMode mBlendMode;
    private Xfermode mXfermode;
    /** Bumped by every setter; with the shader's version, keys the display list paint slots. */
    private int mVersion;
    private char[] mChars;
    private float[] mMetrics;
    private float[] mAdvances;
    /** As AOSP: the settings last applied, whose typeface {@link #mTypeface} then became. */
    private String mFontVariationSettings;
    private int mHinting;
    private PathEffect mPathEffect;
    private MaskFilter mMaskFilter;
    private android.os.LocaleList mLocales;
    private boolean mElegantTextHeight;
    private float mWordSpacing;
    /** Stored for the getters; hyphen edits are not applied to text. */
    private int mStartHyphenEdit;
    private int mEndHyphenEdit;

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
        mColorLong = 0;
        mShadowRadius = 0;
        mShadowDx = 0;
        mShadowDy = 0;
        mShadowColor = 0;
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
        mFontFeatureSettings = null;
        mFeatures = -1;
        mShader = null;
        mColorFilter = null;
        mBlendMode = null;
        mXfermode = null;
        mFontVariationSettings = null;
        mHinting = HINTING_ON;
        mPathEffect = null;
        mMaskFilter = null;
        mLocales = null; // the default locales
        mElegantTextHeight = false;
        mWordSpacing = 0;
        mStartHyphenEdit = 0;
        mEndHyphenEdit = 0;
        mVersion++;
    }

    public void set(Paint src) {
        if (src == this) {
            return;
        }
        mFlags = src.mFlags;
        mColor = src.mColor;
        mColorLong = src.mColorLong;
        mShadowRadius = src.mShadowRadius;
        mShadowDx = src.mShadowDx;
        mShadowDy = src.mShadowDy;
        mShadowColor = src.mShadowColor;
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
        mFontFeatureSettings = src.mFontFeatureSettings;
        mFeatures = src.mFeatures;
        mShader = src.mShader;
        mColorFilter = src.mColorFilter;
        mBlendMode = src.mBlendMode;
        mXfermode = src.mXfermode;
        mFontVariationSettings = src.mFontVariationSettings;
        mHinting = src.mHinting;
        mPathEffect = src.mPathEffect;
        mMaskFilter = src.mMaskFilter;
        mLocales = src.mLocales;
        mElegantTextHeight = src.mElegantTextHeight;
        mWordSpacing = src.mWordSpacing;
        mStartHyphenEdit = src.mStartHyphenEdit;
        mEndHyphenEdit = src.mEndHyphenEdit;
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
        mColorLong = 0;
        mVersion++;
    }

    /** Colors outside sRGB are drawn converted to sRGB (clamped). */
    public void setColor(long color) {
        mColor = Color.toArgb(color);
        mColorLong = color;
        mVersion++;
    }

    public long getColorLong() {
        return mColorLong != 0 ? mColorLong : Color.pack(mColor);
    }

    public void setShadowLayer(float radius, float dx, float dy, int shadowColor) {
        setShadowLayer(radius, dx, dy, Color.pack(shadowColor));
    }

    /** The shadow is drawn behind every draw of this paint, blurred as hwui (sigma from radius). */
    public void setShadowLayer(float radius, float dx, float dy, long shadowColor) {
        if (radius <= 0) {
            radius = 0;
            dx = dy = 0;
            shadowColor = 0;
        }
        mShadowRadius = radius;
        mShadowDx = dx;
        mShadowDy = dy;
        mShadowColor = shadowColor;
        mVersion++;
    }

    public void clearShadowLayer() {
        setShadowLayer(0, 0, 0, 0);
    }

    public float getShadowLayerRadius() {
        return mShadowRadius;
    }

    public float getShadowLayerDx() {
        return mShadowDx;
    }

    public float getShadowLayerDy() {
        return mShadowDy;
    }

    public int getShadowLayerColor() {
        return Color.toArgb(mShadowColor);
    }

    public long getShadowLayerColorLong() {
        return mShadowColor;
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
        mXfermode = null;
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

    public String getFontFeatureSettings() {
        return mFontFeatureSettings;
    }

    /** CSS {@code font-feature-settings} syntax, e.g. {@code "smcp", "liga" 0}. */
    public void setFontFeatureSettings(String settings) {
        if (settings != null && settings.isEmpty()) {
            settings = null;
        }
        if (java.util.Objects.equals(settings, mFontFeatureSettings)) {
            return;
        }
        mFontFeatureSettings = settings;
        mFeatures = -1;
        mVersion++;
    }

    public boolean equalsForTextMeasurement(Paint other) {
        return other == this || other.textFlags() == textFlags() && other.mTextSize == mTextSize
                && other.mScaleX == mScaleX && other.mSkewX == mSkewX
                && other.mLetterSpacing == mLetterSpacing && other.mTypeface == mTypeface
                && other.tf() == tf() && other.textStyle() == textStyle();
    }

    /**
     * The flags the text natives and the paint record get, {@link #HINTING_OFF} as
     * {@link #HINTING_OFF_TEXT}: unhinted advances, as Skia's unhinted fonts measure on Android,
     * at the size truncated as for hinted text (hwui's MinikinUtils truncates unless linear).
     */
    private int textFlags() {
        return mHinting == HINTING_OFF ? mFlags | HINTING_OFF_TEXT : mFlags;
    }

    /**
     * The native id of this paint's text style extras (features, locales, word spacing), for
     * the line breaker's locale.
     */
    @droiduin.Internal
    public int textStyleId() {
        return textStyle();
    }

    /** The native id of the text style extras, computed on first use after a change. */
    private int textStyle() {
        if (mFeatures < 0) {
            mFeatures = nTextStyle(mFontFeatureSettings, getTextLocales().toLanguageTags(),
                    mWordSpacing);
        }
        return mFeatures;
    }

    // ---- measurement ----

    /**
     * The advance rounded up to whole pixels, measured as a whole line (letter spacing has no
     * half spacing outside the first and last character), as AOSP measures.
     */
    public float measureText(char[] text, int index, int count) {
        checkRange(text.length, index, index + count);
        if (count == 0) {
            return 0;
        }
        return (float) Math.ceil(nMeasure(text, index, count, BIDI_DEFAULT_LTR, tf(), mTextSize,
                mScaleX, mSkewX, textFlags() | WHOLE_LINE, mLetterSpacing, textStyle()));
    }

    public float measureText(String text, int start, int end) {
        return measureText((CharSequence) text, start, end);
    }

    public float measureText(String text) {
        return measureText((CharSequence) text, 0, text.length());
    }

    public float measureText(CharSequence text, int start, int end) {
        checkRange(text.length(), start, end);
        return measureText(chars(text, start, end), 0, end - start);
    }

    public int getTextWidths(char[] text, int index, int count, float[] widths) {
        checkRange(text.length, index, index + count);
        if (widths.length < count) {
            throw new ArrayIndexOutOfBoundsException();
        }
        nWidths(text, index, count, BIDI_DEFAULT_LTR, tf(), mTextSize, mScaleX, mSkewX,
                textFlags() | WHOLE_LINE, mLetterSpacing, textStyle(), widths, 0);
        return count;
    }

    /**
     * As {@link #getTextWidths(char[], int, int, float[])} without the whole-line edge flags,
     * for {@link android.text.StaticLayout} (whose line breaker applies the line edges itself).
     */
    @droiduin.Internal
    public void getTextRunWidths(char[] text, int index, int count, float[] widths,
            int advancesIndex) {
        checkRange(text.length, index, index + count);
        if (widths.length - advancesIndex < count) {
            throw new ArrayIndexOutOfBoundsException();
        }
        nWidths(text, index, count, BIDI_DEFAULT_LTR, tf(), mTextSize, mScaleX, mSkewX,
                textFlags(), mLetterSpacing, textStyle(), widths, advancesIndex);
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
        int n = nBreak(text, start, count, forwards, maxWidth, BIDI_DEFAULT_LTR, tf(), mTextSize,
                mScaleX, mSkewX, textFlags(), mLetterSpacing, textStyle(), m);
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
        nBounds(text, index, count, BIDI_DEFAULT_LTR, tf(), mTextSize, mScaleX, mSkewX, textFlags(),
                mLetterSpacing, textStyle(), m);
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

    /**
     * Advances of {@code text[index, index + count)} shaped as one run in the given direction,
     * written to {@code advances} from {@code advancesIndex} (a cluster's advance on its first
     * char, 0 on the rest). Returns the run's advance.
     */
    public float getTextRunAdvances(char[] chars, int index, int count, int contextIndex,
            int contextCount, boolean isRtl, float[] advances, int advancesIndex) {
        checkRange(chars.length, index, index + count);
        if (advances != null && (advancesIndex | advances.length - advancesIndex - count) < 0) {
            throw new IndexOutOfBoundsException();
        }
        float[] out = advances;
        if (out == null) {
            out = advanceScratch(count);
            advancesIndex = 0;
        }
        return nWidths(chars, index, count, isRtl ? BIDI_FORCE_RTL : BIDI_FORCE_LTR, tf(),
                mTextSize, mScaleX, mSkewX, textFlags(), mLetterSpacing, textStyle(), out, advancesIndex);
    }

    public float getRunAdvance(char[] text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, int offset) {
        checkRange(text.length, start, end);
        if (offset < start || offset > end) {
            throw new IndexOutOfBoundsException();
        }
        float[] adv = advanceScratch(end - start);
        float total = getTextRunAdvances(text, start, end - start, contextStart,
                contextEnd - contextStart, isRtl, adv, 0);
        if (offset == end) {
            return total;
        }
        float sum = 0;
        for (int i = 0; i < offset - start; i++) {
            sum += adv[i];
        }
        return sum;
    }

    public float getRunAdvance(CharSequence text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, int offset) {
        checkRange(text.length(), start, end);
        return getRunAdvance(chars(text, start, end), 0, end - start, 0, end - start, isRtl,
                offset - start);
    }

    /** The cluster boundary in {@code [start, end]} closest to {@code advance}. */
    public int getOffsetForAdvance(char[] text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, float advance) {
        checkRange(text.length, start, end);
        float[] adv = advanceScratch(end - start);
        getTextRunAdvances(text, start, end - start, contextStart, contextEnd - contextStart,
                isRtl, adv, 0);
        float sum = 0;
        for (int i = start; i < end; i++) {
            float w = adv[i - start];
            if (w == 0) {
                continue; // inside a cluster
            }
            if (sum + w / 2 > advance) {
                return i;
            }
            sum += w;
        }
        return end;
    }

    public int getOffsetForAdvance(CharSequence text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, float advance) {
        checkRange(text.length(), start, end);
        return start + getOffsetForAdvance(chars(text, start, end), 0, end - start, 0,
                end - start, isRtl, advance);
    }

    private float[] advanceScratch(int n) {
        float[] a = mAdvances;
        return a != null && a.length >= n ? a : (mAdvances = new float[Math.max(n, 32)]);
    }

    /** Distance from the baseline to the top of the underline; positive below. */
    public float getUnderlinePosition() {
        return fontMetrics()[5];
    }

    public float getUnderlineThickness() {
        return fontMetrics()[6];
    }

    /** Distance from the baseline to the top of the strike-through; negative above. */
    public float getStrikeThruPosition() {
        return fontMetrics()[7];
    }

    public float getStrikeThruThickness() {
        return fontMetrics()[8];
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
        nMetrics(tf(), mTextSize, mScaleX, mSkewX, textFlags(), m);
        return m;
    }

    private float[] metricsScratch() {
        float[] m = mMetrics;
        return m != null ? m : (mMetrics = new float[9]);
    }

    /** The native face of the typeface. */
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
        return mVersion * 31 + (mShader == null ? 0 : mShader.version());
    }

    /**
     * Appends the paint record: color, flags, packed enums (style | cap << 2 | join << 4 |
     * align << 6 | (blendMode + 1) << 8), strokeWidth, miter, textSize, textScaleX, textSkewX,
     * letterSpacing, typeface id, font features id, then the shader and color filter records, then
     * the shadow: f radius (0: none), else f dx dy, i argb, then the path effect and mask filter
     * records. 60 bytes without a shader, filter, shadow, path effect or mask filter.
     */
    void write(DisplayList dl) {
        dl.ensure(56);
        dl.i(mColor);
        dl.i(textFlags());
        dl.i(mStyle.ordinal() | mCap.ordinal() << 2 | mJoin.ordinal() << 4 | mAlign.ordinal() << 6
                | (mBlendMode == null ? 0 : mBlendMode.ordinal() + 1) << 8);
        dl.f(mStrokeWidth);
        dl.f(mMiter);
        dl.f(mTextSize);
        dl.f(mScaleX);
        dl.f(mSkewX);
        dl.f(mLetterSpacing);
        dl.i(tf());
        dl.i(textStyle());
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
        dl.ensure(16);
        dl.f(mShadowRadius);
        if (mShadowRadius > 0) {
            dl.f(mShadowDx);
            dl.f(mShadowDy);
            dl.i(Color.toArgb(mShadowColor));
        }
        if (mPathEffect == null) {
            dl.ensure(4);
            dl.i(0);
        } else {
            mPathEffect.write(dl);
        }
        if (mMaskFilter == null) {
            dl.ensure(4);
            dl.i(0);
        } else {
            mMaskFilter.write(dl);
        }
    }

    // ---- natives: text arguments are (text, start, count, bidi mode, typeface id, size,
    // scaleX, skewX, flags, letter spacing, features id) ----

    /**
     * {@code text[start, start + count)} shaped as one directional run, packed as
     * {@code natives/graphics/text} {@code glyphs} documents; for {@code TextRunShaper}.
     */
    @droiduin.Internal
    public int[] shapeGlyphs(char[] text, int start, int count, boolean isRtl) {
        checkRange(text.length, start, start + count);
        return nGlyphs(text, start, count, isRtl ? BIDI_FORCE_RTL : BIDI_FORCE_LTR, tf(),
                mTextSize, mScaleX, mSkewX, textFlags(), mLetterSpacing, textStyle());
    }

    private static native int[] nGlyphs(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float spacing,
            int features);

    private static native float nMeasure(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float letterSpacing,
            int features);

    /** Writes per-char advances to {@code widths} from {@code offset}; returns the advance. */
    private static native float nWidths(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float letterSpacing,
            int features, float[] widths, int offset);

    /** Returns chars that fit; {@code out[0]} gets their width. */
    private static native int nBreak(char[] text, int start, int count, boolean forwards,
            float maxWidth, int bidi, int typeface, float size, float scaleX, float skewX,
            int flags, float letterSpacing, int features, float[] out);

    /** {@code out[0..4]} gets the ink bounds left, top, right, bottom; {@code out[4]} the
     * cluster count. */
    private static native void nBounds(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float letterSpacing,
            int features, float[] out);

    /**
     * {@code out[0..2]} gets the lowest ascent and highest descent over the fonts the text is
     * shaped with (fallback fonts included); false (and nothing written) without glyphs.
     */
    private static native boolean nExtent(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float letterSpacing,
            int features, float[] out);

    /**
     * {@code out[0..9]} gets top, ascent, descent, bottom, leading, underline position and
     * thickness, strike-through position and thickness.
     */
    private static native void nMetrics(int typeface, float size, float scaleX, float skewX,
            int flags, float[] out);

    /** The face id of {@code typeface} at the variation axes; -1 if it has none of them. */

    /** Interns a font feature settings string; returns its id (0 if it has no features). */
    private static native int nTextStyle(String features, String locales, float wordSpacing);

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

    public int getEndHyphenEdit() {
        return mEndHyphenEdit;
    }
    /**
     * {@code p1} becomes {@code p0}'s fill equivalent under this paint's stroke and path
     * effect (Skia); false when the result is a hairline, to be stroked.
     */
    public boolean getFillPath(android.graphics.Path p0, android.graphics.Path p1) {
        // Only stroke and path effect matter; a bitmap shader could not be written here.
        Paint stroke = new Paint(this);
        stroke.setShader(null);
        stroke.setColorFilter(null);
        stroke.setMaskFilter(null);
        stroke.clearShadowLayer();
        droiduin.graphics.DisplayList dl = Path.scratch();
        stroke.write(dl);
        p0.write(dl);
        byte[] record = nFillPath(dl.buffer(), dl.size());
        boolean fill = (record[1] & 1) == 0;
        record[1] &= ~1;
        p1.setRecord(record);
        return fill;
    }
    private static native byte[] nFillPath(java.nio.ByteBuffer buf, int size);
    /** The paint's own metrics: fonts are not chosen by locale here. */
    public void getFontMetricsForLocale(android.graphics.Paint.FontMetrics p0) {
        getFontMetrics(p0);
    }
    public void getFontMetricsInt(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, android.graphics.Paint.FontMetricsInt p6) {
        if (p0 == null) {
            throw new IllegalArgumentException("text must not be null");
        }
        checkContext(p0.length(), p1, p2, p3, p4);
        getFontMetricsInt(chars(p0, p1, p1 + p2), 0, p2, 0, p2, p5, p6);
    }

    /**
     * The font metrics for laying out {@code text}: ascent and descent cover every font the
     * text is drawn with, fallback fonts included (AOSP doFontExtent); top, bottom and leading
     * are this paint's, top and bottom widened to the ascent and descent. The context is not
     * used for shaping.
     */
    public void getFontMetricsInt(char[] p0, int p1, int p2, int p3, int p4, boolean p5, android.graphics.Paint.FontMetricsInt p6) {
        if (p0 == null) {
            throw new IllegalArgumentException("text must not be null");
        }
        if (p6 == null) {
            throw new IllegalArgumentException("outMetrics must not be null");
        }
        checkContext(p0.length, p1, p2, p3, p4);
        extent(p0, p1, p2, p5 ? BIDI_FORCE_RTL : BIDI_FORCE_LTR, p6);
    }

    /**
     * {@link #getFontMetricsInt(char[], int, int, int, int, boolean, FontMetricsInt)} for text
     * shaped as {@link #getTextWidths(char[], int, int, float[])} shapes it (default bidi), so
     * a run it measured is not shaped again.
     */
    @droiduin.Internal
    public void getTextFontMetricsInt(char[] text, int start, int count, FontMetricsInt out) {
        checkRange(text.length, start, start + count);
        extent(text, start, count, BIDI_DEFAULT_LTR, out);
    }

    private void extent(char[] text, int start, int count, int bidi, FontMetricsInt out) {
        getFontMetricsInt(out);
        float[] e = metricsScratch();
        if (nExtent(text, start, count, bidi, tf(), mTextSize, mScaleX, mSkewX, textFlags(),
                mLetterSpacing, textStyle(), e)) {
            out.ascent = Math.round(e[0]);
            out.descent = Math.round(e[1]);
            out.top = Math.min(out.top, out.ascent);
            out.bottom = Math.max(out.bottom, out.descent);
        }
    }

    /** AOSP's range checks of the text-metrics calls. */
    private static void checkContext(int length, int start, int count, int ctxStart,
            int ctxCount) {
        if (start < 0 || count < 0 || start + count > length || ctxStart < 0 || ctxCount < 0
                || ctxStart + ctxCount > length || start < ctxStart
                || start + count > ctxStart + ctxCount) {
            throw new IndexOutOfBoundsException("start=" + start + " count=" + count
                    + " ctxStart=" + ctxStart + " ctxCount=" + ctxCount + " length=" + length);
        }
    }
    public void getFontMetricsIntForLocale(android.graphics.Paint.FontMetricsInt p0) {
        getFontMetricsInt(p0);
    }
    public String getFontVariationSettings() {
        return mFontVariationSettings;
    }
    public int getHinting() {
        return mHinting;
    }
    public android.graphics.MaskFilter getMaskFilter() {
        return mMaskFilter;
    }
    public android.graphics.PathEffect getPathEffect() {
        return mPathEffect;
    }
    /**
     * The advance up to {@code p6}, and each char's advance of {@code [p1, p2)} into
     * {@code p7} from {@code p8} (as {@link #getTextRunAdvances}); AOSP's checks.
     */
    public float getRunCharacterAdvance(char[] p0, int p1, int p2, int p3, int p4, boolean p5, int p6, float[] p7, int p8) {
        if (p0 == null) {
            throw new IllegalArgumentException("text cannot be null");
        }
        checkRunCharacter(p0.length, p1, p2, p3, p4, p6, p7, p8);
        if (p2 == p1) {
            return 0.0f;
        }
        float[] adv = p7 != null ? p7 : advanceScratch(p2 - p1);
        int at = p7 != null ? p8 : 0;
        float total = getTextRunAdvances(p0, p1, p2 - p1, p3, p4 - p3, p5, adv, at);
        if (p6 == p2) {
            return total;
        }
        float sum = 0;
        for (int i = 0; i < p6 - p1; i++) {
            sum += adv[at + i];
        }
        return sum;
    }
    public float getRunCharacterAdvance(CharSequence p0, int p1, int p2, int p3, int p4, boolean p5, int p6, float[] p7, int p8) {
        return getRunCharacterAdvance(p0, p1, p2, p3, p4, p5, p6, p7, p8, null, null);
    }

    /**
     * AOSP's hidden overload: also the ink bounds of {@code [start, end)} shaped as one run
     * (relative to its origin, glyph bounds at the layout size, line-edge letter spacing per
     * this paint's run flags), and its cluster count, for {@code useBoundsForWidth} layouts.
     */
    @droiduin.Internal
    public float getRunCharacterAdvance(char[] text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, int offset, float[] advances, int advancesIndex,
            RectF drawBounds, RunInfo runInfo) {
        float advance = getRunCharacterAdvance(text, start, end, contextStart, contextEnd, isRtl,
                offset, advances, advancesIndex);
        if (drawBounds == null && runInfo == null) {
            return advance;
        }
        float[] m = metricsScratch();
        if (end > start) {
            nBounds(text, start, end - start, isRtl ? BIDI_FORCE_RTL : BIDI_FORCE_LTR, tf(),
                    mTextSize, mScaleX, mSkewX, textFlags(), mLetterSpacing, textStyle(), m);
        } else {
            java.util.Arrays.fill(m, 0, 5, 0);
        }
        if (drawBounds != null) {
            drawBounds.set(m[0], m[1], m[2], m[3]);
        }
        if (runInfo != null) {
            runInfo.setClusterCount((int) m[4]);
        }
        return advance;
    }

    /** As the {@code char[]} overload. */
    @droiduin.Internal
    public float getRunCharacterAdvance(CharSequence text, int start, int end, int contextStart,
            int contextEnd, boolean isRtl, int offset, float[] advances, int advancesIndex,
            RectF drawBounds, RunInfo runInfo) {
        if (text == null) {
            throw new IllegalArgumentException("text cannot be null");
        }
        checkRunCharacter(text.length(), start, end, contextStart, contextEnd, offset, advances,
                advancesIndex);
        return getRunCharacterAdvance(chars(text, contextStart, contextEnd), start - contextStart,
                end - contextStart, 0, contextEnd - contextStart, isRtl, offset - contextStart,
                advances, advancesIndex, drawBounds, runInfo);
    }

    /** A shaped run's information {@link #getRunCharacterAdvance} reports (AOSP, hidden). */
    @droiduin.Internal
    public static final class RunInfo {
        private int mClusterCount = 0;

        public int getClusterCount() {
            return mClusterCount;
        }

        public void setClusterCount(int clusterCount) {
            mClusterCount = clusterCount;
        }
    }
    private static void checkRunCharacter(int length, int start, int end, int contextStart,
            int contextEnd, int offset, float[] advances, int advancesIndex) {
        if (contextStart < 0 || contextEnd > length) {
            throw new IndexOutOfBoundsException("Invalid Context Range: " + contextStart + ", "
                    + contextEnd + " must be in 0, " + length);
        }
        if (start < contextStart || contextEnd < end) {
            throw new IndexOutOfBoundsException("Invalid start/end range: " + start + ", " + end
                    + " must be in " + contextStart + ", " + contextEnd);
        }
        if (offset < start || end < offset) {
            throw new IndexOutOfBoundsException("Invalid offset position: " + offset
                    + " must be in " + start + ", " + end);
        }
        if (advances != null && advances.length < advancesIndex - start + end) {
            throw new IndexOutOfBoundsException("Given array doesn't have enough space to receive "
                    + "the result, advances.length: " + advances.length + " advanceIndex: "
                    + advancesIndex + " needed space: " + (offset - start));
        }
    }
    public int getStartHyphenEdit() {
        return mStartHyphenEdit;
    }
    public java.util.Locale getTextLocale() {
        return getTextLocales().get(0);
    }
    public android.os.LocaleList getTextLocales() {
        return mLocales != null ? mLocales : android.os.LocaleList.getDefault();
    }
    /** The glyph outlines of the text drawn at ({@code p3}, {@code p4}), aligned as drawn. */
    public void getTextPath(char[] p0, int p1, int p2, float p3, float p4, android.graphics.Path p5) {
        if ((p1 | p2) < 0 || p1 + p2 > p0.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        float x = p3;
        if (mAlign != Align.LEFT && p2 > 0) {
            float w = nMeasure(p0, p1, p2, BIDI_DEFAULT_LTR, tf(), mTextSize, mScaleX, mSkewX,
                    textFlags(), mLetterSpacing, textStyle());
            x -= mAlign == Align.CENTER ? w / 2 : w;
        }
        p5.setRecord(nTextPath(p0, p1, p2, BIDI_DEFAULT_LTR, tf(), mTextSize, mScaleX, mSkewX,
                textFlags(), mLetterSpacing, textStyle(), x, p4));
    }
    public void getTextPath(String p0, int p1, int p2, float p3, float p4, android.graphics.Path p5) {
        if ((p1 | p2 | (p2 - p1) | (p0.length() - p2)) < 0) {
            throw new IndexOutOfBoundsException();
        }
        getTextPath(chars(p0, p1, p2), 0, p2 - p1, p3, p4, p5);
    }
    private static native byte[] nTextPath(char[] text, int start, int count, int bidi,
            int typeface, float size, float scaleX, float skewX, int flags, float spacing,
            int features, float x, float y);
    public int getTextRunCursor(char[] p0, int p1, int p2, boolean p3, int p4, int p5) {
        return getTextRunCursor(java.nio.CharBuffer.wrap(p0), p1, p1 + p2, p3, p4, p5);
    }
    /**
     * The cursor position next to {@code offset} within {@code [contextStart, contextEnd)}, on
     * grapheme cluster boundaries (java.text character iterator; Android asks HarfBuzz).
     */
    public int getTextRunCursor(CharSequence p0, int p1, int p2, boolean p3, int p4, int p5) {
        if (p4 < p1 || p4 > p2 || p5 < CURSOR_AFTER || p5 > CURSOR_AT) {
            throw new IndexOutOfBoundsException("offset " + p4 + " outside [" + p1 + ", " + p2 + "]");
        }
        java.text.BreakIterator it = java.text.BreakIterator.getCharacterInstance();
        it.setText(p0.subSequence(p1, p2).toString());
        int offset = p4 - p1;
        int result;
        switch (p5) {
            case CURSOR_AFTER:
                result = offset >= p2 - p1 ? java.text.BreakIterator.DONE : it.following(offset);
                break;
            case CURSOR_BEFORE:
                result = offset <= 0 ? java.text.BreakIterator.DONE : it.preceding(offset);
                break;
            case CURSOR_AT_OR_AFTER:
                result = it.isBoundary(offset) ? offset : it.following(offset);
                break;
            case CURSOR_AT_OR_BEFORE:
                result = it.isBoundary(offset) ? offset : it.preceding(offset);
                break;
            default:
                result = it.isBoundary(offset) ? offset : java.text.BreakIterator.DONE;
                break;
        }
        return result == java.text.BreakIterator.DONE ? -1 : result + p1;
    }
    public float getWordSpacing() {
        return mWordSpacing;
    }
    public android.graphics.Xfermode getXfermode() {
        return mXfermode;
    }
    /**
     * Whether the font draws {@code string} as one glyph. ponytail: true for any one grapheme;
     * font coverage is not checked (Skia's fallback finds a font for most characters).
     */
    public boolean hasGlyph(String p0) {
        if (p0 == null || p0.isEmpty()) {
            return false;
        }
        java.text.BreakIterator it = java.text.BreakIterator.getCharacterInstance();
        it.setText(p0);
        return it.next() == p0.length();
    }
    public void setEndHyphenEdit(int p0) {
        mEndHyphenEdit = p0;
    }
    /**
     * Applies variable font axes to the typeface for measuring and drawing (over its own axis
     * values); false, changing nothing, when the typeface has none of the axes (AOSP). A later
     * typeface gets the same settings.
     */
    /**
     * As AOSP (without the font variation store of later releases): the paint's typeface becomes
     * the current one at the axes of {@code p0} it has ({@code
     * Typeface.createFromTypefaceWithVariation}), which callers read back with {@link
     * #getTypeface} (Compose applies a font's variation settings this way); false, and nothing
     * changes, when it has none of them. Null or empty settings keep the typeface (its axes
     * stay). The same settings again change nothing, even over another typeface.
     */
    public boolean setFontVariationSettings(String p0) {
        final String settings = p0 == null || p0.isEmpty() ? null : p0;
        if (java.util.Objects.equals(settings, mFontVariationSettings)) {
            return true;
        }
        if (settings == null) {
            mFontVariationSettings = null;
            setTypeface(Typeface.createFromTypefaceWithVariation(mTypeface,
                    new android.graphics.fonts.FontVariationAxis[0]));
            return true;
        }
        final Typeface varied = Typeface.createFromTypefaceWithVariation(mTypeface,
                android.graphics.fonts.FontVariationAxis.fromFontVariationSettings(settings));
        if (varied == null) {
            return false;
        }
        mFontVariationSettings = settings;
        setTypeface(varied);
        return true;
    }
    public void setHinting(int p0) {
        mHinting = p0;
        mVersion++;
    }
    public android.graphics.MaskFilter setMaskFilter(android.graphics.MaskFilter p0) {
        mMaskFilter = p0;
        mVersion++;
        return p0;
    }
    public android.graphics.PathEffect setPathEffect(android.graphics.PathEffect p0) {
        mPathEffect = p0;
        mVersion++;
        return p0;
    }
    public void setStartHyphenEdit(int p0) {
        mStartHyphenEdit = p0;
    }
    public void setTextLocale(java.util.Locale p0) {
        setTextLocales(new android.os.LocaleList(java.util.Objects.requireNonNull(p0)));
    }
    public void setTextLocales(android.os.LocaleList p0) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("locales cannot be null or empty");
        }
        mLocales = p0;
        mFeatures = -1;
        mVersion++;
    }
    public void setWordSpacing(float p0) {
        mWordSpacing = p0;
        mFeatures = -1;
        mVersion++;
    }
    public android.graphics.Xfermode setXfermode(android.graphics.Xfermode p0) {
        setBlendMode(p0 != null ? p0.blend : null);
        mXfermode = p0;
        return p0;
    }

    @Deprecated public boolean isElegantTextHeight() {
        return mElegantTextHeight;
    }
    @Deprecated public void setElegantTextHeight(boolean p0) {
        mElegantTextHeight = p0;
    }
}
