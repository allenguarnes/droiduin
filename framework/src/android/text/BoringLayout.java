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

// Derived from AOSP frameworks/base/core/java/android/text/BoringLayout.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;
import android.graphics.RectF;

/**
 * A single line of left-to-right text without tabs or line feeds. As in AOSP, line spacing does
 * not apply; an ellipsized line keeps its length, with the cut range replaced by an ellipsis and
 * zero-width fillers. Spanned text without paragraph styles is boring too: it is measured (width
 * and font metrics) through {@link TextLine}, and ellipsizing keeps its spans but places the cut
 * by unstyled advances. {@link Metrics} carry the line's drawing bounds; with
 * {@code useBoundsForWidth} the line's extent covers them (AOSP).
 */
public class BoringLayout extends Layout implements TextUtils.EllipsizeCallback {
    private int mBottom;
    private int mDesc;
    private int mTopPadding;
    private int mBottomPadding;
    private float mMax;
    private int mEllipsizedStart;
    private int mEllipsizedCount;
    private final RectF mDrawingBounds = new RectF();

    public BoringLayout(CharSequence source, TextPaint paint, int outerwidth, Alignment align,
            float spacingMult, float spacingAdd, Metrics metrics, boolean includePad) {
        super(source, paint, outerwidth, align, spacingMult, spacingAdd);
        mEllipsizedWidth = outerwidth;
        init(metrics, includePad, true);
    }

    public BoringLayout(CharSequence source, TextPaint paint, int outerwidth, Alignment align,
            float spacingMult, float spacingAdd, Metrics metrics, boolean includePad,
            TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        this(source, paint, outerwidth, align, spacingMult, spacingAdd, metrics, includePad,
                ellipsize, ellipsizedWidth, false);
    }

    public BoringLayout(CharSequence source, TextPaint paint, int outerwidth, Alignment align,
            float spacingMult, float spacingAdd, Metrics metrics, boolean includePad,
            TextUtils.TruncateAt ellipsize, int ellipsizedWidth, boolean useFallbackLineSpacing) {
        super(source, paint, outerwidth, align, spacingMult, spacingAdd);
        boolean trust = ellipsize(source, paint, outerwidth, align, spacingMult, spacingAdd,
                ellipsize, ellipsizedWidth);
        init(metrics, includePad, trust);
    }

    /** AOSP's hidden constructor, with the bounds options TextView passes. */
    @droiduin.Internal
    public BoringLayout(CharSequence text, TextPaint paint, int width, Alignment align,
            float spacingMult, float spacingAdd, boolean includePad, boolean fallbackLineSpacing,
            int ellipsizedWidth, TextUtils.TruncateAt ellipsize, Metrics metrics,
            boolean useBoundsForWidth, boolean shiftDrawingOffsetForStartOverhang,
            Paint.FontMetrics minimumFontMetrics) {
        super(text, paint, width, align, spacingMult, spacingAdd);
        mUseBoundsForWidth = useBoundsForWidth;
        mShiftDrawingOffsetForStartOverhang = shiftDrawingOffsetForStartOverhang;
        boolean trust = ellipsize(text, paint, width, align, spacingMult, spacingAdd, ellipsize,
                ellipsizedWidth);
        init(metrics, includePad, trust);
    }

    /**
     * Applies {@code ellipsize} to fit {@code ellipsizedWidth}; returns whether the metrics
     * width still holds (nothing was cut).
     */
    private boolean ellipsize(CharSequence source, TextPaint paint, int outerwidth,
            Alignment align, float spacingMult, float spacingAdd, TextUtils.TruncateAt where,
            int ellipsizedWidth) {
        mEllipsize = where;
        mEllipsizedStart = 0;
        mEllipsizedCount = 0;
        if (where == null || where == TextUtils.TruncateAt.MARQUEE) {
            mEllipsizedWidth = outerwidth;
            return true;
        }
        mEllipsizedWidth = ellipsizedWidth;
        int len = source.length();
        float[] widths = new float[len];
        paint.getTextWidths(source, 0, len, widths);
        float total = 0;
        for (float w : widths) {
            total += w;
        }
        int[] e = ellipsis(widths, 0, len, total, ellipsizedWidth,
                paint.measureText(ELLIPSIS_STRING), where, true, false);
        if (e[1] == 0) {
            return true;
        }
        ellipsized(e[0], e[0] + e[1]);
        char[] c = new char[len];
        for (int i = 0; i < len; i++) {
            c[i] = source.charAt(i);
        }
        c[e[0]] = ELLIPSIS_NORMAL;
        java.util.Arrays.fill(c, e[0] + 1, e[0] + e[1], ELLIPSIS_FILLER);
        CharSequence cut = new String(c);
        if (source instanceof Spanned sp) {
            SpannableString ss = new SpannableString(cut);
            TextUtils.copySpansFrom(sp, 0, len, Object.class, ss, 0);
            cut = ss;
        }
        replaceWith(cut, paint, outerwidth, align, spacingMult, spacingAdd);
        return false;
    }

    private void init(Metrics metrics, boolean includePad, boolean trustWidth) {
        int spacing;
        if (includePad) {
            spacing = metrics.bottom - metrics.top;
            mDesc = metrics.bottom;
        } else {
            spacing = metrics.descent - metrics.ascent;
            mDesc = metrics.descent;
        }
        mBottom = spacing;
        mIncludePad = includePad;
        CharSequence text = getText();
        mMax = trustWidth ? metrics.width : text instanceof Spanned
                ? styledWidth(text, getPaint(), null, null)
                : getPaint().measureText(text, 0, text.length());
        if (includePad) {
            mTopPadding = metrics.top - metrics.ascent;
            mBottomPadding = metrics.bottom - metrics.descent;
        }
        mDrawingBounds.set(metrics.mDrawingBounds);
        mDrawingBounds.offset(0, mBottom - mDesc);
    }

    public static BoringLayout make(CharSequence source, TextPaint paint, int outerwidth,
            Alignment align, float spacingMult, float spacingAdd, Metrics metrics,
            boolean includePad) {
        return new BoringLayout(source, paint, outerwidth, align, spacingMult, spacingAdd,
                metrics, includePad);
    }

    public static BoringLayout make(CharSequence source, TextPaint paint, int outerwidth,
            Alignment align, float spacingmult, float spacingadd, Metrics metrics,
            boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        return new BoringLayout(source, paint, outerwidth, align, spacingmult, spacingadd,
                metrics, includePad, ellipsize, ellipsizedWidth);
    }

    public static BoringLayout make(CharSequence source, TextPaint paint, int outerWidth,
            Alignment align, Metrics metrics, boolean includePad,
            TextUtils.TruncateAt ellipsize, int ellipsizedWidth, boolean useFallbackLineSpacing) {
        return new BoringLayout(source, paint, outerWidth, align, 1f, 0f, metrics, includePad,
                ellipsize, ellipsizedWidth, useFallbackLineSpacing);
    }

    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerwidth,
            Alignment align, float spacingMult, float spacingAdd, Metrics metrics,
            boolean includePad) {
        replaceWith(source, paint, outerwidth, align, spacingMult, spacingAdd);
        ellipsize(source, paint, outerwidth, align, spacingMult, spacingAdd, null, outerwidth);
        init(metrics, includePad, true);
        return this;
    }

    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerWidth,
            Alignment align, Metrics metrics, boolean includePad,
            TextUtils.TruncateAt ellipsize, int ellipsizedWidth, boolean useFallbackLineSpacing) {
        return replaceOrMake(source, paint, outerWidth, align, 1f, 0f, metrics, includePad,
                ellipsize, ellipsizedWidth);
    }

    public BoringLayout replaceOrMake(CharSequence source, TextPaint paint, int outerwidth,
            Alignment align, float spacingMult, float spacingAdd, Metrics metrics,
            boolean includePad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        replaceWith(source, paint, outerwidth, align, spacingMult, spacingAdd);
        boolean trust = ellipsize(source, paint, outerwidth, align, spacingMult, spacingAdd,
                ellipsize, ellipsizedWidth);
        init(metrics, includePad, trust);
        return this;
    }

    public static Metrics isBoring(CharSequence text, TextPaint paint) {
        return isBoring(text, paint, TextDirectionHeuristics.FIRSTSTRONG_LTR, false, null);
    }

    public static Metrics isBoring(CharSequence text, TextPaint paint, Metrics metrics) {
        return isBoring(text, paint, TextDirectionHeuristics.FIRSTSTRONG_LTR, false, metrics);
    }

    /**
     * Metrics of {@code text} as one line if it is boring (no line feed, tab or right-to-left
     * text, and {@code textDir} resolves left-to-right), else null.
     */
    public static Metrics isBoring(CharSequence text, TextPaint paint,
            TextDirectionHeuristic textDir, boolean useFallbackLineSpacing, Metrics metrics) {
        int len = text.length();
        if (text instanceof Spanned sp
                && sp.getSpans(0, len, android.text.style.ParagraphStyle.class).length > 0) {
            return null;
        }
        if (hasAnyInterestingChars(text, len)) {
            return null;
        }
        if (textDir != null && textDir.isRtl(text, 0, len)) {
            return null;
        }
        Metrics fm = metrics != null ? metrics : new Metrics();
        fm.mDrawingBounds.setEmpty();
        if (text instanceof Spanned) {
            fm.top = fm.ascent = fm.descent = fm.bottom = fm.leading = 0;
            fm.width = (int) Math.ceil(styledWidth(text, paint, fm, fm.mDrawingBounds));
            return fm;
        }
        if (useFallbackLineSpacing) {
            paint.getFontMetricsInt(text, 0, len, 0, len, false, fm);
        } else {
            paint.getFontMetricsInt(fm);
        }
        if (paint.getLetterSpacing() == 0) {
            // What TextLine measures for one run, without its paint copy: line edges only
            // change letter spacing.
            fm.width = (int) Math.ceil(paint.getRunCharacterAdvance(text, 0, len, 0, len, false,
                    len, null, 0, fm.mDrawingBounds, null));
        } else {
            fm.width = (int) Math.ceil(styledWidth(text, paint, null, fm.mDrawingBounds));
        }
        return fm;
    }

    /** Whether {@code text} has a line feed, a tab or a character that could be right-to-left. */
    private static boolean hasAnyInterestingChars(CharSequence text, int len) {
        // A pooled buffer, as AOSP: this runs for every single-line TextView measure.
        char[] c = TextUtils.obtain(500);
        try {
            for (int start = 0; start < len; start += c.length) {
                int n = Math.min(c.length, len - start);
                for (int i = 0; i < n; i++) {
                    char ch = text.charAt(start + i);
                    if (ch == '\n' || ch == '\t') {
                        return true;
                    }
                    c[i] = ch;
                }
                if (StaticLayout.couldAffectRtl(c, n)) {
                    return true;
                }
            }
            return false;
        } finally {
            TextUtils.recycle(c);
        }
    }

    /**
     * Width of one-line {@code text}; {@code fm} (may be null) widens to its metrics and
     * {@code drawBounds} (may be null) receives its drawing bounds.
     */
    private static float styledWidth(CharSequence text, TextPaint paint,
            Paint.FontMetricsInt fm, RectF drawBounds) {
        TextLine tl = TextLine.obtain();
        tl.set(paint, text, 0, text.length(), DIR_LEFT_TO_RIGHT, DIRS_ALL_LEFT_TO_RIGHT, false,
                null, 0, 0);
        float w = Math.abs(tl.metrics(fm, drawBounds, false));
        TextLine.recycle(tl);
        return w;
    }

    /** Callback of the ellipsizing: {@code [start, end)} was cut. */
    public void ellipsized(int start, int end) {
        mEllipsizedStart = start;
        mEllipsizedCount = end - start;
    }

    @Override
    float lineExtent(int line) {
        return getUseBoundsForWidth() ? super.lineExtent(line) : mMax;
    }

    @Override
    public int getHeight() {
        return mBottom;
    }

    @Override
    public int getLineCount() {
        return 1;
    }

    @Override
    public int getLineTop(int line) {
        return line == 0 ? 0 : mBottom;
    }

    @Override
    public int getLineDescent(int line) {
        return mDesc;
    }

    @Override
    public int getLineStart(int line) {
        return line == 0 ? 0 : getText().length();
    }

    @Override
    public int getParagraphDirection(int line) {
        return DIR_LEFT_TO_RIGHT;
    }

    @Override
    public boolean getLineContainsTab(int line) {
        return false;
    }

    @Override
    public float getLineMax(int line) {
        if (getUseBoundsForWidth()) {
            return super.getLineMax(line);
        } else {
            return mMax;
        }
    }

    @Override
    public float getLineWidth(int line) {
        if (getUseBoundsForWidth()) {
            return super.getLineWidth(line);
        } else {
            return (line == 0 ? mMax : 0);
        }
    }

    @Override
    public final Directions getLineDirections(int line) {
        return DIRS_ALL_LEFT_TO_RIGHT;
    }

    @Override
    public int getTopPadding() {
        return mTopPadding;
    }

    @Override
    public int getBottomPadding() {
        return mBottomPadding;
    }

    @Override
    public int getEllipsisCount(int line) {
        return mEllipsizedCount;
    }

    @Override
    public int getEllipsisStart(int line) {
        return mEllipsizedStart;
    }

    @Override
    public int getEllipsizedWidth() {
        return mEllipsizedWidth;
    }

    @Override
    public RectF computeDrawingBoundingBox() {
        return mDrawingBounds;
    }

    public static class Metrics extends android.graphics.Paint.FontMetricsInt {
        public int width;
        private final RectF mDrawingBounds = new RectF();

        public Metrics() {}

        /** The drawing bounds of the text, relative to its origin on the baseline. */
        public RectF getDrawingBoundingBox() {
            return mDrawingBounds;
        }

        @Override
        public String toString() {
            return super.toString() + " width=" + width + ", drawingBounds = " + mDrawingBounds;
        }
    }
}
