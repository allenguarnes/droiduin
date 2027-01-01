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

// Derived from AOSP frameworks/base/core/java/android/text/StaticLayout.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.text.LineBreaker;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.text.style.TabStopSpan;

/**
 * Text laid out once into lines. Per paragraph: advances come from one shaped measurement
 * (cached natively, so drawing the lines later reuses the shaping), lines from
 * {@link LineBreaker} (minikin's greedy and optimal breakers over its word breaker and
 * hyphenator: locale and LineBreakConfig styles, e-mail and URL rules, hyphenation by the
 * builder's frequency), and bidi levels from ICU (only for paragraphs that can contain
 * right-to-left text). Line metrics, padding, spacing, maxLines (lines past it are still
 * generated unless the last visible one is ellipsized) and ellipsizing follow AOSP's
 * {@code generate()}, {@code out()} and {@code calculateEllipsis()}; each line keeps its hyphen
 * edits, which {@link Layout} draws.
 *
 * <p>Spanned text is measured per {@link MetricAffectingSpan} run as AOSP's
 * {@code MeasuredParagraph} does (a {@link ReplacementSpan} is one object of its
 * {@code getSize}, inside which lines do not break), a line takes the font metrics of the runs
 * on it, {@link LineHeightSpan}s adjust them, and leading margins narrow the paragraph. Tabs
 * advance to the next tab stop of their line.
 *
 * <p>A line's extent is measured as {@link Layout} measures it (each line's own letter spacing
 * edges, hyphen edits, drawing bounds with {@code useBoundsForWidth}) on first use and kept.
 */
public class StaticLayout extends Layout {
    // Line table columns.
    private static final int START = 0;
    private static final int TOP = 1;
    private static final int DESCENT = 2;
    private static final int DIR = 3; // DIR_* in the low bits, TAB_FLAG, hyphen edits
    private static final int ELLIPSIS_START = 4;
    private static final int ELLIPSIS_COUNT = 5;
    private static final int EXTRA = 6;
    private static final int COLUMNS = 7;
    private static final int TAB_FLAG = 1 << 4;
    /** The line's hyphen edits (start {@code << 3} | end) in the DIR column. */
    private static final int HYPHEN_SHIFT = 5;
    private static final int HYPHEN_MASK = 0xFF;
    private static final double EXTRA_ROUNDING = 0.5;

    private int mLineCount;
    private int mTopPadding;
    private int mBottomPadding;
    /** The builder's maxLines (AOSP {@code mMaximumVisibleLineCount}). */
    private int mMaximumVisibleLineCount = Integer.MAX_VALUE;
    /** A line was ellipsized; generation stops at the last visible line. */
    private boolean mEllipsized;
    /**
     * Height of the first maxLines lines as if the last of them ended the text (its bottom
     * padding, no line spacing), when more lines follow; else -1.
     */
    private int mMaxLineHeight = DEFAULT_MAX_LINE_HEIGHT;
    private static final int DEFAULT_MAX_LINE_HEIGHT = -1;
    private int[] mLines = new int[COLUMNS * 4];
    private Directions[] mLineDirections = new Directions[2];
    /** Each line's {@link #lineExtent}, NaN until measured. */
    private float[] mLineWidths = new float[2];
    /** {@link #computeDrawingBoundingBox}, computed on first use. */
    private android.graphics.RectF mDrawingBounds;

    @Deprecated
    public StaticLayout(CharSequence source, TextPaint paint, int width, Layout.Alignment align,
            float spacingmult, float spacingadd, boolean includepad) {
        this(source, 0, source.length(), paint, width, align, spacingmult, spacingadd,
                includepad, null, 0);
    }

    @Deprecated
    public StaticLayout(CharSequence source, int bufstart, int bufend, TextPaint paint,
            int outerwidth, Layout.Alignment align, float spacingmult, float spacingadd,
            boolean includepad) {
        this(source, bufstart, bufend, paint, outerwidth, align, spacingmult, spacingadd,
                includepad, null, 0);
    }

    @Deprecated
    public StaticLayout(CharSequence source, int bufstart, int bufend, TextPaint paint,
            int outerwidth, Layout.Alignment align, float spacingmult, float spacingadd,
            boolean includepad, TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        this(Builder.obtain(source, bufstart, bufend, paint, outerwidth).setAlignment(align)
                .setLineSpacing(spacingadd, spacingmult).setIncludePad(includepad)
                .setEllipsize(ellipsize).setEllipsizedWidth(ellipsizedWidth));
    }

    private StaticLayout(Builder b) {
        super(b.mEllipsize == null ? b.mText : b.mText instanceof Spanned sp
                ? new SpannedEllipsizer(sp) : new Ellipsizer(b.mText), b.mPaint, b.mWidth,
                b.mAlignment, b.mTextDir, b.mSpacingMult, b.mSpacingAdd);
        mEllipsize = b.mEllipsize;
        mEllipsizedWidth = b.mEllipsizedWidth;
        mMaxLines = b.mMaxLines;
        mMaximumVisibleLineCount = b.mMaxLines;
        mBreakStrategy = b.mBreakStrategy;
        mHyphenationFrequency = b.mHyphenationFrequency;
        mJustificationMode = b.mJustificationMode;
        mIncludePad = b.mIncludePad;
        mFallbackLineSpacing = b.mFallbackLineSpacing;
        mLeftIndents = b.mLeftIndents;
        mRightIndents = b.mRightIndents;
        mUseBoundsForWidth = b.mUseBoundsForWidth;
        mShiftDrawingOffsetForStartOverhang = b.mShiftDrawingOffsetForStartOverhang;
        generate(b);
        if (getText() instanceof Ellipsizer e) {
            e.mLayout = this;
        }
    }

    // ---- generation ----

    /** Per-build scratch. */
    private char[] mChars = new char[0];
    private float[] mWidths = new float[0];
    private byte[] mLevels = new byte[0];
    /** Metric runs of a spanned paragraph: ends (paragraph-relative), then top, ascent, descent,
     * bottom per run. */
    private int[] mRunEnds = new int[4];
    private int[] mRunFm = new int[16];
    private TextPaint mWorkPaint;
    /** The paragraph being broken, its style runs and the line breaker's results. */
    private LineBreaker.Paragraph mPara;
    /** Line break options of the builder's LineBreakConfig ({@link LineBreaker.Paragraph}). */
    private int mRunOptions;
    /**
     * The text, paragraph start, bidi levels (null when the paragraph is all at its level)
     * and paragraph level the line breaker's bounds callback measures.
     */
    private CharSequence mBoundsText;
    private int mBoundsParaStart;
    private byte[] mBoundsLevels;
    private int mBoundsParaLevel;
    private RectF mBoundsRect;
    private final Paint.FontMetricsInt mLineFm = new Paint.FontMetricsInt();
    private final Paint.FontMetricsInt mFallbackFm = new Paint.FontMetricsInt();
    private final Paint.FontMetricsInt mExtentFm = new Paint.FontMetricsInt();

    private void generate(Builder b) {
        CharSequence text = b.mText;
        TextPaint paint = b.mPaint;
        int bufStart = b.mStart;
        int bufEnd = b.mEnd;
        Paint.FontMetricsInt fm = paint.getFontMetricsInt();
        float ellipsisWidth = b.mEllipsize == null ? 0 : paint.measureText(ELLIPSIS_STRING);
        int v = 0;
        boolean needMultiply = b.mSpacingMult != 1 || b.mSpacingAdd != 0;
        Spanned spanned = text instanceof Spanned sp ? sp : null;
        int[] chooseHtv = null;
        mLineCount = 0;
        mEllipsized = false;
        initLineBreaker(b);
        mMaxLineHeight = mMaximumVisibleLineCount < 1 ? 0 : DEFAULT_MAX_LINE_HEIGHT;

        // As AOSP: without ellipsizing, every line is generated (getLineCount() counts lines
        // past maxLines); an ellipsized last visible line ends the layout.
        paragraphs:
        for (int paraStart = bufStart; paraStart < bufEnd; ) {
            int nl = indexOf(text, '\n', paraStart, bufEnd);
            int paraEnd = nl < bufEnd ? nl + 1 : bufEnd;
            int len = paraEnd - paraStart;
            char[] chars = chars(text, paraStart, paraEnd);
            float[] widths = widthScratch(len);
            mPara.reset();
            int runCount = 0;
            if (spanned != null) {
                runCount = measureSpanned(spanned, paraStart, paraEnd, paint, chars, widths);
            } else {
                paint.getTextRunWidths(chars, 0, len, widths, 0);
            }

            int firstWidth = b.mWidth;
            int restWidth = b.mWidth;
            int firstWidthLineCount = 1;
            LineHeightSpan[] chooseHt = null;
            boolean paraHasTab = false;
            for (int i = 0; i < len && !paraHasTab; i++) {
                paraHasTab = chars[i] == '\t';
            }
            TabStops tabStops = null;
            if (spanned != null) {
                for (LeadingMarginSpan lms : getParagraphSpans(spanned, paraStart, paraEnd,
                        LeadingMarginSpan.class)) {
                    firstWidth -= lms.getLeadingMargin(true);
                    restWidth -= lms.getLeadingMargin(false);
                    // A LeadingMarginSpan2's count applies to all margins of the paragraph.
                    if (lms instanceof LeadingMarginSpan.LeadingMarginSpan2 lms2) {
                        firstWidthLineCount = Math.max(firstWidthLineCount,
                                lms2.getLeadingMarginLineCount());
                    }
                }
                chooseHt = getParagraphSpans(spanned, paraStart, paraEnd, LineHeightSpan.class);
                if (chooseHt.length == 0) {
                    chooseHt = null;
                } else {
                    if (chooseHtv == null || chooseHtv.length < chooseHt.length) {
                        chooseHtv = new int[chooseHt.length];
                    }
                    for (int i = 0; i < chooseHt.length; i++) {
                        int o = spanned.getSpanStart(chooseHt[i]);
                        // The top of the span's first line: an earlier line, or this one.
                        chooseHtv[i] = o < paraStart ? getLineTop(getLineForOffset(o)) : v;
                    }
                }
                if (paraHasTab) {
                    TabStopSpan[] tabs = getParagraphSpans(spanned, paraStart, paraEnd,
                            TabStopSpan.class);
                    if (tabs.length > 0) {
                        tabStops = new TabStops(TAB_INCREMENT, tabs);
                    }
                }
            }
            if (paraHasTab) {
                float h = 0;
                for (int i = 0; i < len; i++) {
                    if (chars[i] == '\t') {
                        float next = tabStops != null ? tabStops.nextTab(h)
                                : TabStops.nextDefaultStop(h, TAB_INCREMENT);
                        widths[i] = next - h;
                    }
                    h += widths[i];
                }
            }

            // Bidi, unless the paragraph is left-to-right without any char that could change it.
            int icuDir = TextDirectionHeuristics.icuLevel(b.mTextDir, chars, 0, len);
            int paraLevel = icuDir == 1 || icuDir == 0xFF ? 1 : 0;
            byte[] levels = null;
            if (paraLevel == 1 || couldAffectRtl(chars, len)) {
                levels = levelScratch(len);
                int l = nBidi(chars, 0, len, icuDir, levels);
                if (l >= 0) {
                    paraLevel = l;
                } else {
                    levels = null;
                }
            }
            boolean allLtr = paraLevel == 0 && (levels == null || maxLevel(levels, len) == 0);

            LineBreaker.Paragraph para = mPara;
            if (spanned == null) {
                para.addRun(len, paint, mRunOptions);
            }
            para.chars = chars;
            para.widths = widths;
            para.length = len;
            para.firstWidth = firstWidth;
            para.firstWidthLineCount = firstWidthLineCount;
            para.restWidth = restWidth;
            para.indentsOffset = mLineCount;
            para.tabStops = tabStops != null ? tabStops.stops() : null;
            para.defaultTabStop = TAB_INCREMENT;
            if (b.mUseBoundsForWidth) {
                mBoundsText = text;
                mBoundsParaStart = paraStart;
                mBoundsLevels = allLtr ? null : levels;
                mBoundsParaLevel = paraLevel;
            }
            LineBreaker.breakParagraph(para);
            int breakCount = para.lineCount;
            int[] breaks = para.breaks;
            float[] lineWidths = para.lineWidths;
            int[] lineFlags = para.flags;

            // With END ellipsizing (or any on a single line), the rest of the paragraph goes
            // on the last visible line, to be ellipsized there.
            int remaining = mMaximumVisibleLineCount - mLineCount;
            boolean ellipsisMayApply = b.mEllipsize != null
                    && (b.mEllipsize == TextUtils.TruncateAt.END
                    || mMaximumVisibleLineCount == 1
                            && b.mEllipsize != TextUtils.TruncateAt.MARQUEE);
            if (ellipsisMayApply && 0 < remaining && remaining < breakCount) {
                // Calculate width
                float width = 0;
                for (int i = remaining - 1; i < breakCount; i++) {
                    if (i == breakCount - 1) {
                        width += lineWidths[i];
                    } else {
                        for (int j = (i == 0 ? 0 : breaks[i - 1]); j < breaks[i]; j++) {
                            width += widths[j];
                        }
                    }
                }
                // Treat the last line and overflowed lines as a single line.
                breaks[remaining - 1] = breaks[breakCount - 1];
                lineWidths[remaining - 1] = width;
                breakCount = remaining;
            }

            // Lines need their own extents only if the paragraph uses a font taller than its
            // runs' primary fonts (its shaping is cached from measuring it).
            boolean paraFallback = b.mFallbackLineSpacing
                    && usesTallerFont(chars, len, spanned, paraStart, paint, fm, runCount);
            int here = 0;
            for (int k = 0; k < breakCount; k++) {
                int end = breaks[k];
                boolean hasTab = false;
                for (int i = here; i < end && !hasTab; i++) {
                    hasTab = chars[i] == '\t';
                }
                Directions dirs = allLtr ? DIRS_ALL_LEFT_TO_RIGHT
                        : levels == null ? DIRS_ALL_RIGHT_TO_LEFT
                        : directions(text, paraStart, levels, here, end, paraLevel);
                Paint.FontMetricsInt lfm = spanned == null || end == here ? fm
                        : lineMetrics(here, end, runCount);
                if (paraFallback) {
                    lfm = fallbackMetrics(lfm, chars, here, end, spanned, paraStart, paint,
                            runCount);
                }
                v = out(paraStart + here, paraStart + end, lfm, v, b, needMultiply, bufEnd,
                        paraLevel == 1 ? DIR_RIGHT_TO_LEFT : DIR_LEFT_TO_RIGHT, hasTab, dirs,
                        lineWidths[k], widths, here, ellipsisWidth, chooseHt,
                        chooseHtv, text, paint, paraStart, paraStart + end < bufEnd,
                        lineFlags[k] & HYPHEN_MASK);
                here = end;
                if (mLineCount >= mMaximumVisibleLineCount && mEllipsized) {
                    break paragraphs;
                }
            }
            paraStart = paraEnd;
        }

        if ((bufEnd == bufStart || text.charAt(bufEnd - 1) == '\n')
                && mLineCount < b.mMaxLines) {
            int dir = TextDirectionHeuristics.icuLevel(b.mTextDir, new char[0], 0, 0) == 1
                    ? DIR_RIGHT_TO_LEFT : DIR_LEFT_TO_RIGHT;
            out(bufEnd, bufEnd, fm, v, b, needMultiply, bufEnd, dir, false,
                    dir == DIR_LEFT_TO_RIGHT ? DIRS_ALL_LEFT_TO_RIGHT : DIRS_ALL_RIGHT_TO_LEFT,
                    0, null, 0, ellipsisWidth, null, null, text, paint, bufStart, false, 0);
        }
        mChars = null;
        mWidths = null;
        mLevels = null;
        mPara = null;
        mBoundsText = null;
        mBoundsLevels = null;
        mRunEnds = null;
        mRunFm = null;
        mWorkPaint = null;
    }

    /**
     * Advances of the spanned paragraph {@code [paraStart, paraEnd)} into {@code widths}, per
     * metric affecting run (AOSP MeasuredParagraph); a replacement's chars become U+FFFC and
     * zero-width no-break spaces in {@code chars} for breaking and bidi. Records the runs' ends
     * and font metrics; returns the run count.
     */
    private int measureSpanned(Spanned sp, int paraStart, int paraEnd, TextPaint paint,
            char[] chars, float[] widths) {
        if (mWorkPaint == null) {
            mWorkPaint = new TextPaint();
        }
        TextPaint wp = mWorkPaint;
        Paint.FontMetricsInt rfm = mLineFm;
        float[] tmp = null;
        int runs = 0;
        for (int i = paraStart, next; i < paraEnd; i = next) {
            next = sp.nextSpanTransition(i, paraEnd, MetricAffectingSpan.class);
            ReplacementSpan replacement = runPaint(sp, i, next, paint, wp);
            wp.getFontMetricsInt(rfm);
            int off = i - paraStart;
            int n = next - i;
            if (replacement != null) {
                widths[off] = replacement.getSize(wp, sp, i, next, rfm);
                chars[off] = '\ufffc';
                for (int k = off + 1; k < off + n; k++) {
                    widths[k] = 0;
                    chars[k] = '\ufeff';
                }
            } else {
                if (tmp == null || tmp.length < n) {
                    tmp = new float[Math.max(n, 16)];
                }
                wp.getTextRunWidths(chars, off, n, tmp, 0);
                System.arraycopy(tmp, 0, widths, off, n);
            }
            if (runs == mRunEnds.length) {
                mRunEnds = java.util.Arrays.copyOf(mRunEnds, runs * 2);
                mRunFm = java.util.Arrays.copyOf(mRunFm, runs * 8);
            }
            mRunEnds[runs] = next - paraStart;
            mPara.addRun(next - paraStart, replacement != null ? null : new TextPaint(wp),
                    mRunOptions);
            mRunFm[4 * runs] = rfm.top;
            mRunFm[4 * runs + 1] = rfm.ascent;
            mRunFm[4 * runs + 2] = rfm.descent;
            mRunFm[4 * runs + 3] = rfm.bottom;
            runs++;
        }
        return runs;
    }

    /**
     * Sets {@code wp} to {@code paint} with the metric affecting spans of the run
     * {@code [start, end)} applied; returns the run's replacement span, if any.
     */
    private static ReplacementSpan runPaint(Spanned sp, int start, int end, TextPaint paint,
            TextPaint wp) {
        wp.set(paint);
        ReplacementSpan replacement = null;
        for (MetricAffectingSpan span : sp.getSpans(start, end, MetricAffectingSpan.class)) {
            if (sp.getSpanStart(span) == sp.getSpanEnd(span)) {
                continue;
            }
            if (span instanceof ReplacementSpan r) {
                replacement = r;
            } else {
                span.updateMeasureState(wp);
            }
        }
        return replacement;
    }

    /**
     * With fallback line spacing (minikin's line extent), {@code lfm} widened so the
     * paragraph-relative line {@code [start, end)}'s ascent and descent cover every font its
     * text is drawn with; returns the widened metrics (a scratch copy) or {@code lfm}.
     */
    private Paint.FontMetricsInt fallbackMetrics(Paint.FontMetricsInt lfm, char[] chars,
            int start, int end, Spanned sp, int paraStart, TextPaint paint, int runCount) {
        while (end > start && (isLineEndSpace(chars[end - 1]) || chars[end - 1] == '\n')) {
            end--;
        }
        if (end == start) {
            return lfm;
        }
        Paint.FontMetricsInt out = mFallbackFm;
        out.top = lfm.top;
        out.ascent = lfm.ascent;
        out.descent = lfm.descent;
        out.bottom = lfm.bottom;
        out.leading = lfm.leading;
        Paint.FontMetricsInt efm = mExtentFm;
        if (sp == null) {
            paint.getFontMetricsInt(chars, start, end - start, start, end - start, false, efm);
            widen(out, efm);
            return out;
        }
        for (int r = 0, runStart = 0; r < runCount; runStart = mRunEnds[r++]) {
            int s = Math.max(start, runStart);
            int e = Math.min(end, mRunEnds[r]);
            if (s >= e || runPaint(sp, paraStart + s, paraStart + e, paint, mWorkPaint) != null) {
                continue;
            }
            mWorkPaint.getFontMetricsInt(chars, s, e - s, s, e - s, false, efm);
            widen(out, efm);
        }
        return out;
    }

    /** Whether a run of the paragraph is drawn with a font taller than its primary font. */
    private boolean usesTallerFont(char[] chars, int len, Spanned sp, int paraStart,
            TextPaint paint, Paint.FontMetricsInt fm, int runCount) {
        Paint.FontMetricsInt efm = mExtentFm;
        if (sp == null) {
            paint.getTextFontMetricsInt(chars, 0, len, efm);
            return efm.ascent < fm.ascent || efm.descent > fm.descent;
        }
        for (int r = 0, runStart = 0; r < runCount; runStart = mRunEnds[r++]) {
            if (runPaint(sp, paraStart + runStart, paraStart + mRunEnds[r], paint, mWorkPaint)
                    != null) {
                continue;
            }
            mWorkPaint.getTextFontMetricsInt(chars, runStart, mRunEnds[r] - runStart, efm);
            if (efm.ascent < mRunFm[4 * r + 1] || efm.descent > mRunFm[4 * r + 2]) {
                return true;
            }
        }
        return false;
    }

    private static void widen(Paint.FontMetricsInt out, Paint.FontMetricsInt by) {
        out.top = Math.min(out.top, by.top);
        out.ascent = Math.min(out.ascent, by.ascent);
        out.descent = Math.max(out.descent, by.descent);
        out.bottom = Math.max(out.bottom, by.bottom);
    }

    /** Font metrics of the paragraph-relative line {@code [start, end)}: its runs' extremes. */
    private Paint.FontMetricsInt lineMetrics(int start, int end, int runCount) {
        Paint.FontMetricsInt lfm = mLineFm;
        lfm.top = lfm.ascent = lfm.descent = lfm.bottom = lfm.leading = 0;
        for (int r = 0, runStart = 0; r < runCount; runStart = mRunEnds[r++]) {
            if (mRunEnds[r] <= start || runStart >= end) {
                continue;
            }
            lfm.top = Math.min(lfm.top, mRunFm[4 * r]);
            lfm.ascent = Math.min(lfm.ascent, mRunFm[4 * r + 1]);
            lfm.descent = Math.max(lfm.descent, mRunFm[4 * r + 2]);
            lfm.bottom = Math.max(lfm.bottom, mRunFm[4 * r + 3]);
        }
        return lfm;
    }

    /**
     * Sets up the line breaker for this build: AOSP's base hyphenation frequency (the fast
     * variants measure hyphenated pieces by summing advances), the LineBreakConfig's options,
     * indents (left plus right per line) and the drawing bounds of {@code useBoundsForWidth}.
     */
    private void initLineBreaker(Builder b) {
        LineBreaker.Paragraph para = new LineBreaker.Paragraph();
        para.strategy = b.mBreakStrategy;
        switch (b.mHyphenationFrequency) {
            case HYPHENATION_FREQUENCY_FULL:
            case HYPHENATION_FREQUENCY_FULL_FAST:
                para.frequency = LineBreaker.HYPHENATION_FREQUENCY_FULL;
                break;
            case HYPHENATION_FREQUENCY_NORMAL:
            case HYPHENATION_FREQUENCY_NORMAL_FAST:
                para.frequency = LineBreaker.HYPHENATION_FREQUENCY_NORMAL;
                break;
            default:
                para.frequency = LineBreaker.HYPHENATION_FREQUENCY_NONE;
        }
        para.fastHyphenation = b.mHyphenationFrequency == HYPHENATION_FREQUENCY_FULL_FAST
                || b.mHyphenationFrequency == HYPHENATION_FREQUENCY_NORMAL_FAST;
        para.justified = b.mJustificationMode == JUSTIFICATION_MODE_INTER_WORD;
        para.useBoundsForWidth = b.mUseBoundsForWidth;
        if (b.mUseBoundsForWidth) {
            para.bounds = this::paragraphBoundsWidth;
        }
        if (mLeftIndents != null || mRightIndents != null) {
            int leftLen = mLeftIndents == null ? 0 : mLeftIndents.length;
            int rightLen = mRightIndents == null ? 0 : mRightIndents.length;
            float[] indents = new float[Math.max(leftLen, rightLen)];
            for (int i = 0; i < indents.length; i++) {
                int left = leftLen == 0 ? 0 : mLeftIndents[Math.min(i, leftLen - 1)];
                int right = rightLen == 0 ? 0 : mRightIndents[Math.min(i, rightLen - 1)];
                indents[i] = left + right;
            }
            para.indents = indents;
        }
        // AOSP's default config is LineBreakConfig.NONE: no styles, hyphenation enabled.
        android.graphics.text.LineBreakConfig config = b.mLineBreakConfig;
        mRunOptions = config == null ? LineBreaker.Paragraph.OPTION_HYPHENATE
                : android.graphics.text.LineBreakConfig.getResolvedLineBreakStyle(config)
                | android.graphics.text.LineBreakConfig.getResolvedLineBreakWordStyle(config) << 4
                | (android.graphics.text.LineBreakConfig.getResolvedHyphenation(config)
                        == android.graphics.text.LineBreakConfig.HYPHENATION_ENABLED
                        ? LineBreaker.Paragraph.OPTION_HYPHENATE : 0);
        mPara = para;
    }

    /**
     * The width of the glyphs' drawing bounds of the paragraph-relative range
     * {@code [start, end)} (minikin's {@code getBounds}), measured as a line with its bidi runs,
     * each shaped in its own direction as minikin's runs are: shaped left to right, an Arabic
     * word's unjoined glyphs are wider than its measured advances.
     */
    private float paragraphBoundsWidth(int start, int end) {
        if (mBoundsRect == null) {
            mBoundsRect = new RectF();
        }
        RectF r = mBoundsRect;
        r.setEmpty();
        TextLine tl = TextLine.obtain();
        int paraLevel = mBoundsParaLevel;
        Directions dirs = mBoundsLevels != null
                ? directions(mBoundsText, mBoundsParaStart, mBoundsLevels, start, end, paraLevel)
                : paraLevel == 1 ? DIRS_ALL_RIGHT_TO_LEFT : DIRS_ALL_LEFT_TO_RIGHT;
        tl.set(getPaint(), mBoundsText, mBoundsParaStart + start, mBoundsParaStart + end,
                paraLevel == 1 ? DIR_RIGHT_TO_LEFT : DIR_LEFT_TO_RIGHT, dirs, false, null, 0, 0);
        tl.metrics(null, r, false);
        TextLine.recycle(tl);
        return r.width();
    }

    /**
     * Appends a line (AOSP {@code out()}); returns the next line top. {@code widthStart} is the
     * paragraph start, {@code moreChars} whether text follows the line.
     */
    private int out(int start, int end, Paint.FontMetricsInt fm, int v, Builder b,
            boolean needMultiply, int bufEnd, int dir, boolean hasTab, Directions dirs,
            float lineWidth, float[] widths, int widthsStart, float ellipsisWidth,
            LineHeightSpan[] chooseHt, int[] chooseHtv, CharSequence text, TextPaint paint,
            int widthStart, boolean moreChars, int hyphen) {
        int j = mLineCount;
        int off = j * COLUMNS;
        if (off + 2 * COLUMNS >= mLines.length) {
            mLines = java.util.Arrays.copyOf(mLines, Math.max(off + 2 * COLUMNS, mLines.length * 2));
        }
        if (j + 1 >= mLineDirections.length) {
            mLineDirections = java.util.Arrays.copyOf(mLineDirections, (j + 1) * 2);
            mLineWidths = java.util.Arrays.copyOf(mLineWidths, (j + 1) * 2);
        }
        int above = fm.ascent, below = fm.descent, top = fm.top, bottom = fm.bottom;
        if (chooseHt != null) {
            Paint.FontMetricsInt cfm = mLineFm;
            cfm.ascent = above;
            cfm.descent = below;
            cfm.top = top;
            cfm.bottom = bottom;
            for (int i = 0; i < chooseHt.length; i++) {
                if (chooseHt[i] instanceof LineHeightSpan.WithDensity wd) {
                    wd.chooseHeight(text, start, end, chooseHtv[i], v, cfm, paint);
                } else {
                    chooseHt[i].chooseHeight(text, start, end, chooseHtv[i], v, cfm);
                }
            }
            above = cfm.ascent;
            below = cfm.descent;
            top = cfm.top;
            bottom = cfm.bottom;
        }
        mLineDirections[j] = dirs;
        mLineWidths[j] = Float.NaN;
        mLines[off + ELLIPSIS_START] = 0;
        mLines[off + ELLIPSIS_COUNT] = 0;

        boolean firstLine = j == 0;
        boolean currentLineIsTheLastVisibleOne = j + 1 == mMaximumVisibleLineCount;
        TextUtils.TruncateAt ellipsize = b.mEllipsize;
        if (ellipsize != null && widths != null) {
            // If there is only one line, then do any type of ellipsis except when it is MARQUEE
            // if there are multiple lines, just allow END ellipsis on the last line
            boolean forceEllipsis = moreChars && (mLineCount + 1 == mMaximumVisibleLineCount);
            boolean doEllipsis =
                    (((mMaximumVisibleLineCount == 1 && moreChars) || (firstLine && !moreChars))
                            && ellipsize != TextUtils.TruncateAt.MARQUEE)
                    || (!firstLine && (currentLineIsTheLastVisibleOne || !moreChars)
                            && ellipsize == TextUtils.TruncateAt.END);
            if (doEllipsis) {
                calculateEllipsis(j, end - start, widths, widthsStart, lineWidth,
                        b.mEllipsizedWidth - getTotalInsets(j), ellipsisWidth, ellipsize,
                        forceEllipsis);
            }
        }

        final boolean lastLine;
        if (mEllipsized) {
            lastLine = true;
        } else {
            final boolean lastCharIsNewLine = widthStart != bufEnd && bufEnd > 0
                    && text.charAt(bufEnd - 1) == '\n';
            if (end == bufEnd && !lastCharIsNewLine) {
                lastLine = true;
            } else if (start == bufEnd && lastCharIsNewLine) {
                lastLine = true;
            } else {
                lastLine = false;
            }
        }

        if (firstLine) {
            if (b.mIncludePad) {
                mTopPadding = top - above;
                above = top;
            }
        }
        if (lastLine) {
            if (b.mIncludePad) {
                mBottomPadding = bottom - below;
                below = bottom;
            }
        }
        int extra;
        if (needMultiply && !lastLine) {
            double ex = (below - above) * (b.mSpacingMult - 1) + b.mSpacingAdd;
            extra = ex >= 0 ? (int) (ex + EXTRA_ROUNDING) : -(int) (-ex + EXTRA_ROUNDING);
        } else {
            extra = 0;
        }
        mLines[off + START] = start;
        mLines[off + TOP] = v;
        mLines[off + DESCENT] = below + extra;
        mLines[off + EXTRA] = extra;
        mLines[off + DIR] = dir & 0x3 | (hasTab ? TAB_FLAG : 0) | hyphen << HYPHEN_SHIFT;

        // special case for non-ellipsized last visible line when maxLines is set
        // store the height as if it was ellipsized
        if (!mEllipsized && currentLineIsTheLastVisibleOne) {
            // below calculation as if it was the last line
            int maxLineBelow = b.mIncludePad ? bottom : below;
            // similar to the calculation of v below, without the extra.
            mMaxLineHeight = v + (maxLineBelow - above);
        }

        v += (below - above) + extra;
        mLines[off + COLUMNS + START] = end;
        mLines[off + COLUMNS + TOP] = v;
        mLineCount++;
        return v;
    }

    /**
     * AOSP {@code calculateEllipsis} for line {@code line} of {@code len} chars whose advances
     * start at {@code widths[widthsStart]}; marks the layout ellipsized unless the line fits.
     */
    private void calculateEllipsis(int line, int len, float[] widths, int widthsStart,
            float textWidth, float avail, float ellipsisWidth, TextUtils.TruncateAt where,
            boolean forceEllipsis) {
        if (textWidth <= avail && !forceEllipsis) {
            // Everything fits!
            return;
        }
        int[] e = ellipsis(widths, widthsStart, len, textWidth, avail, ellipsisWidth, where,
                mMaximumVisibleLineCount == 1, forceEllipsis);
        mEllipsized = true;
        int off = line * COLUMNS;
        mLines[off + ELLIPSIS_START] = e[0];
        mLines[off + ELLIPSIS_COUNT] = e[1];
    }

    private float getTotalInsets(int line) {
        int totalIndent = 0;
        if (mLeftIndents != null) {
            totalIndent = mLeftIndents[Math.min(line, mLeftIndents.length - 1)];
        }
        if (mRightIndents != null) {
            totalIndent += mRightIndents[Math.min(line, mRightIndents.length - 1)];
        }
        return totalIndent;
    }

    private char[] chars(CharSequence text, int start, int end) {
        int n = end - start;
        if (mChars.length < n) {
            mChars = new char[Math.max(n, mChars.length * 2)];
        }
        if (text instanceof String s) {
            s.getChars(start, end, mChars, 0);
        } else {
            for (int i = 0; i < n; i++) {
                mChars[i] = text.charAt(start + i);
            }
        }
        return mChars;
    }

    private float[] widthScratch(int n) {
        if (mWidths.length < n) {
            mWidths = new float[Math.max(n, mWidths.length * 2)];
        }
        return mWidths;
    }

    private byte[] levelScratch(int n) {
        if (mLevels.length < n) {
            mLevels = new byte[Math.max(n, mLevels.length * 2)];
        }
        return mLevels;
    }

    private static int maxLevel(byte[] levels, int n) {
        int m = 0;
        for (int i = 0; i < n; i++) {
            m = Math.max(m, levels[i]);
        }
        return m;
    }

    /** Whether any char could make text right-to-left (AOSP TextUtils.couldAffectRtl). */
    static boolean couldAffectRtl(char[] chars, int len) {
        for (int i = 0; i < len; i++) {
            char c = chars[i];
            if (c >= 0x0590 && ((0x0590 <= c && c <= 0x08FF) || c == 0x200E || c == 0x200F
                    || (0x202A <= c && c <= 0x202E) || (0x2066 <= c && c <= 0x2069)
                    || (0xD800 <= c && c <= 0xDFFF) || (0xFB1D <= c && c <= 0xFDFF)
                    || (0xFE70 <= c && c <= 0xFEFE))) {
                return true;
            }
        }
        return false;
    }

    // ---- line table ----

    /** The line's extent as {@link Layout} measures it, kept: drawing aligns lines by it. */
    @Override
    float lineExtent(int line) {
        float w = mLineWidths[line];
        if (Float.isNaN(w)) {
            w = mLineWidths[line] = super.lineExtent(line);
        }
        return w;
    }

    @Override
    public android.graphics.RectF computeDrawingBoundingBox() {
        // Cache the drawing bounds result because it does not change after created.
        if (mDrawingBounds == null) {
            mDrawingBounds = super.computeDrawingBoundingBox();
        }
        return mDrawingBounds;
    }

    @Override
    public int getLineCount() {
        return mLineCount;
    }

    @Override
    public int getLineTop(int line) {
        return mLines[COLUMNS * line + TOP];
    }

    @Override
    public int getLineDescent(int line) {
        return mLines[COLUMNS * line + DESCENT];
    }

    @Override
    public int getLineStart(int line) {
        return mLines[COLUMNS * line + START];
    }

    @Override
    public int getParagraphDirection(int line) {
        int d = mLines[COLUMNS * line + DIR] & 0x3;
        return d == (DIR_RIGHT_TO_LEFT & 0x3) ? DIR_RIGHT_TO_LEFT : DIR_LEFT_TO_RIGHT;
    }

    @Override
    public boolean getLineContainsTab(int line) {
        return (mLines[COLUMNS * line + DIR] & TAB_FLAG) != 0;
    }

    @Override
    int getStartHyphenEdit(int line) {
        return (mLines[COLUMNS * line + DIR] >> HYPHEN_SHIFT & HYPHEN_MASK) >> 3;
    }

    @Override
    int getEndHyphenEdit(int line) {
        return mLines[COLUMNS * line + DIR] >> HYPHEN_SHIFT & 0x7;
    }

    @Override
    public final Directions getLineDirections(int line) {
        if (line > getLineCount()) {
            throw new ArrayIndexOutOfBoundsException();
        }
        return mLineDirections[line];
    }

    @Override
    int getLineExtra(int line) {
        return mLines[COLUMNS * line + EXTRA];
    }

    /**
     * The height, or with {@code cap} and more lines than maxLines, the height of the first
     * maxLines lines as if the text ended there (AOSP).
     */
    @Override
    @droiduin.Internal
    public int getHeight(boolean cap) {
        return cap && mLineCount > mMaximumVisibleLineCount && mMaxLineHeight != -1
                ? mMaxLineHeight : super.getHeight();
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
        return mLines[COLUMNS * line + ELLIPSIS_COUNT];
    }

    @Override
    public int getEllipsisStart(int line) {
        return mLines[COLUMNS * line + ELLIPSIS_START];
    }

    /** Builds a {@link StaticLayout}; {@link #obtain} starts one. */
    public static final class Builder {
        CharSequence mText;
        int mStart;
        int mEnd;
        TextPaint mPaint;
        int mWidth;
        Alignment mAlignment = Alignment.ALIGN_NORMAL;
        TextDirectionHeuristic mTextDir = TextDirectionHeuristics.FIRSTSTRONG_LTR;
        float mSpacingMult = 1.0f;
        float mSpacingAdd = 0.0f;
        boolean mIncludePad = true;
        boolean mFallbackLineSpacing;
        TextUtils.TruncateAt mEllipsize;
        int mEllipsizedWidth;
        int mMaxLines = Integer.MAX_VALUE;
        int mBreakStrategy = BREAK_STRATEGY_SIMPLE;
        int mHyphenationFrequency = HYPHENATION_FREQUENCY_NONE;
        int mJustificationMode = JUSTIFICATION_MODE_NONE;
        int[] mLeftIndents;
        int[] mRightIndents;
        boolean mUseBoundsForWidth;
        boolean mShiftDrawingOffsetForStartOverhang;
        android.graphics.text.LineBreakConfig mLineBreakConfig;

        Builder() {}

        public static Builder obtain(CharSequence source, int start, int end, TextPaint paint,
                int width) {
            Builder b = new Builder();
            b.mText = source;
            b.mStart = start;
            b.mEnd = end;
            b.mPaint = paint;
            b.mWidth = width;
            b.mEllipsizedWidth = width;
            return b;
        }

        public StaticLayout build() {
            if (mStart < 0 || mEnd < mStart || mEnd > mText.length()) {
                throw new IndexOutOfBoundsException(mStart + ", " + mEnd);
            }
            return new StaticLayout(this);
        }

        public Builder setText(CharSequence source) {
            mText = source;
            mStart = 0;
            mEnd = source.length();
            return this;
        }

        public Builder setAlignment(Alignment alignment) {
            mAlignment = alignment;
            return this;
        }

        public Builder setTextDirection(TextDirectionHeuristic textDir) {
            mTextDir = textDir;
            return this;
        }

        public Builder setLineSpacing(float spacingAdd, float spacingMult) {
            mSpacingAdd = spacingAdd;
            mSpacingMult = spacingMult;
            return this;
        }

        public Builder setIncludePad(boolean includePad) {
            mIncludePad = includePad;
            return this;
        }

        public Builder setUseLineSpacingFromFallbacks(boolean useLineSpacingFromFallbacks) {
            mFallbackLineSpacing = useLineSpacingFromFallbacks;
            return this;
        }

        public Builder setEllipsizedWidth(int ellipsizedWidth) {
            mEllipsizedWidth = ellipsizedWidth;
            return this;
        }

        public Builder setEllipsize(TextUtils.TruncateAt ellipsize) {
            mEllipsize = ellipsize;
            return this;
        }

        public Builder setMaxLines(int maxLines) {
            mMaxLines = maxLines;
            return this;
        }

        public Builder setBreakStrategy(int breakStrategy) {
            mBreakStrategy = breakStrategy;
            return this;
        }

        public Builder setHyphenationFrequency(int hyphenationFrequency) {
            mHyphenationFrequency = hyphenationFrequency;
            return this;
        }

        public Builder setIndents(int[] leftIndents, int[] rightIndents) {
            mLeftIndents = leftIndents;
            mRightIndents = rightIndents;
            return this;
        }

        /** Justification is not supported; the mode is only reported back. */
        public Builder setJustificationMode(int justificationMode) {
            mJustificationMode = justificationMode;
            return this;
        }

        public Builder setLineBreakConfig(android.graphics.text.LineBreakConfig config) {
            mLineBreakConfig = config;
            return this;
        }

        public Builder setMinimumFontMetrics(Paint.FontMetrics minimumFontMetrics) {
            return this;
        }

        public Builder setShiftDrawingOffsetForStartOverhang(boolean shift) {
            mShiftDrawingOffsetForStartOverhang = shift;
            return this;
        }

        /**
         * Line widths and alignment use the glyphs' drawing bounds where they reach past the
         * advances, and lines break before an overhang would cross the width.
         */
        public Builder setUseBoundsForWidth(boolean useBoundsForWidth) {
            mUseBoundsForWidth = useBoundsForWidth;
            return this;
        }
    }
}
