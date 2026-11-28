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
// Derived from AOSP frameworks/minikin/libs/minikin/OptimalLineBreaker.cpp and LineBreakerUtil.h @ android-15.0.0_r36 (breakOptimal: candidates and scoring)

package android.text;

import android.graphics.Paint;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;
import android.text.style.TabStopSpan;

/**
 * Text laid out once into lines. Per paragraph: advances come from one shaped measurement
 * (cached natively, so drawing the lines later reuses the shaping), break opportunities from
 * ICU's line break iterator (UAX #14), and bidi levels from ICU (only for paragraphs that can
 * contain right-to-left text). Lines break greedily ({@link #BREAK_STRATEGY_SIMPLE}, or a
 * paragraph with tabs) or with minikin's optimal line breaker scoring (high quality and
 * balanced), without hyphenation; a word wider than the line breaks between clusters. Line
 * metrics, padding, spacing, maxLines (lines past it are still generated unless the last
 * visible one is ellipsized) and ellipsizing follow AOSP's {@code generate()}, {@code out()}
 * and {@code calculateEllipsis()}.
 *
 * <p>Spanned text is measured per {@link MetricAffectingSpan} run as AOSP's
 * {@code MeasuredParagraph} does (a {@link ReplacementSpan} is one object of its
 * {@code getSize}), a line takes the font metrics of the runs on it, {@link LineHeightSpan}s
 * adjust them, and leading margins narrow the paragraph. Tabs advance to the next tab stop,
 * placed from the paragraph start while breaking (minikin places them per line).
 *
 * <p>A line's extent is measured as {@link Layout} measures it (each line's own letter spacing
 * edges, drawing bounds with {@code useBoundsForWidth}) on first use and kept.
 */
public class StaticLayout extends Layout {
    // Line table columns.
    private static final int START = 0;
    private static final int TOP = 1;
    private static final int DESCENT = 2;
    private static final int DIR = 3; // DIR_* in the low bits, TAB_FLAG
    private static final int ELLIPSIS_START = 4;
    private static final int ELLIPSIS_COUNT = 5;
    private static final int EXTRA = 6;
    private static final int COLUMNS = 7;
    private static final int TAB_FLAG = 1 << 4;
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
    private int[] mBreaks = new int[16];
    /** Metric runs of a spanned paragraph: ends (paragraph-relative), then top, ascent, descent,
     * bottom per run. */
    private int[] mRunEnds = new int[4];
    private int[] mRunFm = new int[16];
    private TextPaint mWorkPaint;
    /** Largest text size times scale x of a breakable run of the spanned paragraph. */
    private float mPenaltySize;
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
            int runCount = 0;
            if (spanned != null) {
                runCount = measureSpanned(spanned, paraStart, paraEnd, paint, chars, widths);
            } else {
                paint.getTextWidths(chars, 0, len, widths);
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

            int nb = nLineBreaks(chars, 0, len, mBreaks);
            if (nb < 0) {
                mBreaks = new int[-nb];
                nb = nLineBreaks(chars, 0, len, mBreaks);
            }
            float[] prefix = new float[len + 1];
            for (int i = 0; i < len; i++) {
                prefix[i + 1] = prefix[i] + widths[i];
            }
            // As minikin: greedy for the simple strategy or a paragraph with tabs.
            int[] lineEnds = b.mBreakStrategy == BREAK_STRATEGY_SIMPLE || paraHasTab
                    ? breakGreedy(chars, prefix, len, mBreaks, nb, firstWidth,
                            firstWidthLineCount, restWidth)
                    : breakOptimal(chars, widths, prefix, len, mBreaks, nb, firstWidth,
                            firstWidthLineCount, restWidth,
                            b.mBreakStrategy == BREAK_STRATEGY_BALANCED,
                            b.mJustificationMode == JUSTIFICATION_MODE_INTER_WORD,
                            spanned != null ? mPenaltySize
                                    : paint.getTextSize() * paint.getTextScaleX(),
                            b.mHyphenationFrequency);
            int breakCount = lineEnds[0];

            // With END ellipsizing (or any on a single line), the rest of the paragraph goes
            // on the last visible line, to be ellipsized there.
            int remaining = b.mMaxLines - mLineCount;
            boolean ellipsisMayApply = b.mEllipsize != null
                    && (b.mEllipsize == TextUtils.TruncateAt.END
                    || b.mMaxLines == 1 && b.mEllipsize != TextUtils.TruncateAt.MARQUEE);
            if (ellipsisMayApply && remaining > 0 && remaining < breakCount) {
                lineEnds[remaining] = len;
                breakCount = remaining;
            }

            // Lines need their own extents only if the paragraph uses a font taller than its
            // runs' primary fonts (its shaping is cached from measuring it).
            boolean paraFallback = b.mFallbackLineSpacing
                    && usesTallerFont(chars, len, spanned, paraStart, paint, fm, runCount);
            int here = 0;
            for (int k = 1; k <= breakCount; k++) {
                int end = lineEnds[k];
                int visEnd = end;
                while (visEnd > here && (isLineEndSpace(chars[visEnd - 1])
                        || chars[visEnd - 1] == '\n')) {
                    visEnd--;
                }
                float lineWidth = prefix[visEnd] - prefix[here];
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
                        lineWidth, widths, here, ellipsisWidth, chooseHt,
                        chooseHtv, text, paint, paraStart, paraStart + end < bufEnd);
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
                    0, null, 0, ellipsisWidth, null, null, text, paint, bufStart, false);
        }
        mChars = null;
        mWidths = null;
        mLevels = null;
        mBreaks = null;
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
        mPenaltySize = 0;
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
                mPenaltySize = Math.max(mPenaltySize, wp.getTextSize() * wp.getTextScaleX());
                if (tmp == null || tmp.length < n) {
                    tmp = new float[Math.max(n, 16)];
                }
                wp.getTextWidths(chars, off, n, tmp);
                System.arraycopy(tmp, 0, widths, off, n);
            }
            if (runs == mRunEnds.length) {
                mRunEnds = java.util.Arrays.copyOf(mRunEnds, runs * 2);
                mRunFm = java.util.Arrays.copyOf(mRunFm, runs * 8);
            }
            mRunEnds[runs] = next - paraStart;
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
     * Greedy breaking, the first {@code firstCount} lines {@code firstWidth} wide and the rest
     * {@code restWidth}; returns {count, end1, end2, ...} (paragraph-relative).
     */
    private static int[] breakGreedy(char[] chars, float[] prefix, int len, int[] breaks,
            int nb, float firstWidth, int firstCount, float restWidth) {
        int[] ends = new int[8];
        int count = 0;
        int s = 0;
        int k = 0;
        while (s < len) {
            float width = count < firstCount ? firstWidth : restWidth;
            int best = -1;
            while (k < nb && breaks[k] <= s) {
                k++;
            }
            int j = k;
            while (j < nb && lineWidth(chars, prefix, s, breaks[j]) <= width) {
                best = breaks[j];
                j++;
            }
            if (best < 0) {
                // The next word alone is too wide: break it between clusters.
                int wordEnd = k < nb ? breaks[k] : len;
                best = desperateEnd(prefix, s, wordEnd, width);
            }
            if (++count == ends.length) {
                ends = java.util.Arrays.copyOf(ends, count * 2);
            }
            ends[count] = best;
            s = best;
        }
        ends[0] = count;
        return ends;
    }

    // Scores of minikin's OptimalLineBreaker. Large scores in a hierarchy; we prefer desperate
    // breaks to an overfull line. All these constants are larger than any reasonable actual
    // width score.
    private static final float SCORE_INFTY = Float.MAX_VALUE;
    private static final float SCORE_OVERFULL = 1e12f;
    private static final float SCORE_DESPERATE = 1e10f;
    // Multiplier for hyphen penalty on last line.
    private static final float LAST_LINE_PENALTY_MULTIPLIER = 4.0f;
    // Penalty assigned to each line break (to try to minimize number of lines)
    private static final float LINE_PENALTY_MULTIPLIER = 2.0f;
    // Penalty assigned to shrinking the whitepsace.
    private static final float SHRINK_PENALTY_MULTIPLIER = 4.0f;
    // Maximum amount that spaces can shrink, in justified text.
    private static final float SHRINKABILITY = (float) (1.0 / 3.0);

    /**
     * Minikin's {@code breakLineOptimal} (OptimalLineBreaker.cpp): candidates are the word
     * breaks plus, inside a word wider than the narrowest line, every cluster boundary as a
     * desperate break; dynamic programming minimizes the squared slack of each line (the last
     * one is free unless {@code balanced}), with a per-line penalty of
     * {@code textSize * scaleX * width} (times 4 for normal hyphenation; none when justified).
     * The first {@code firstCount} lines are {@code firstWidth} wide, the rest
     * {@code restWidth}. {@code penaltySize} is the largest text size times scale x of the
     * paragraph's breakable runs. Returns {count, end1, end2, ...} (paragraph-relative).
     *
     * <p>Not ported: hyphenation (and its penalties), the word breaker's e-mail/URL handling
     * (word-break penalty and fallback break points), phrase-based breaking for
     * {@code lineBreakWordStyle} auto, letter-spacing edge adjustment and bounds-based widths.
     */
    private static int[] breakOptimal(char[] chars, float[] widths, float[] prefix, int len,
            int[] breaks, int nb, float firstWidth, int firstCount, float restWidth,
            boolean balanced, boolean justified, float penaltySize, int hyphenationFrequency) {
        // ---- populateCandidates ----
        final float minLineWidth = Math.min(firstWidth, restWidth);
        int cap = nb + 2;
        int[] offset = new int[cap];
        float[] preBreak = new float[cap];
        float[] postBreak = new float[cap];
        float[] penalty = new float[cap];
        int[] preSpaces = new int[cap];
        int[] postSpaces = new int[cap];
        int n = 1; // candidate 0: the paragraph start
        // a heuristic that seems to perform well
        float hyphenPenalty = (float) (0.5 * penaltySize * firstWidth);
        if (hyphenationFrequency == HYPHENATION_FREQUENCY_NORMAL
                || hyphenationFrequency == HYPHENATION_FREQUENCY_NORMAL_FAST) {
            hyphenPenalty *= 4.0f;
        }
        float linePenalty;
        if (justified) {
            // Line penalty is zero for justified text.
            linePenalty = 0;
        } else {
            linePenalty = hyphenPenalty * LINE_PENALTY_MULTIPLIER;
        }
        int rawSpaceCount = 0;
        int effectiveSpaceCount = 0;
        float sumOfCharWidths = 0;
        float effectiveWidth = 0;
        float spaceWidth = 0;
        int prevWordBreak = 0;
        int k = 0;
        while (k < nb && breaks[k] <= 0) {
            k++;
        }
        for (int i = 0; i < len; i++) {
            char c = chars[i];
            if (c == ' ' || c == '\u00a0') {
                rawSpaceCount++;
                spaceWidth = widths[i];
            }
            sumOfCharWidths += widths[i];
            if (!(isLineEndSpace(c) || c == '\n')) {
                effectiveSpaceCount = rawSpaceCount;
                effectiveWidth = sumOfCharWidths;
            }
            int next = k < nb ? Math.min(breaks[k], len) : len;
            if (i + 1 != next) {
                continue; // Wait until word break point.
            }
            float sumAtPrevWordBreak = prefix[prevWordBreak];
            if (effectiveWidth - sumAtPrevWordBreak > minLineWidth) {
                // Desperate break points: every grapheme boundary inside the word.
                float width = widths[prevWordBreak];
                for (int j = prevWordBreak + 1; j < next; j++) {
                    float w = widths[j];
                    if (w == 0) {
                        continue; // not a grapheme boundary
                    }
                    if (n == offset.length) {
                        int c2 = n * 2;
                        offset = java.util.Arrays.copyOf(offset, c2);
                        preBreak = java.util.Arrays.copyOf(preBreak, c2);
                        postBreak = java.util.Arrays.copyOf(postBreak, c2);
                        penalty = java.util.Arrays.copyOf(penalty, c2);
                        preSpaces = java.util.Arrays.copyOf(preSpaces, c2);
                        postSpaces = java.util.Arrays.copyOf(postSpaces, c2);
                    }
                    offset[n] = j;
                    preBreak[n] = postBreak[n] = sumAtPrevWordBreak + width;
                    penalty[n] = SCORE_DESPERATE;
                    preSpaces[n] = postSpaces[n] = effectiveSpaceCount;
                    n++;
                    width += w;
                }
            }
            if (n == offset.length) {
                int c2 = n * 2;
                offset = java.util.Arrays.copyOf(offset, c2);
                preBreak = java.util.Arrays.copyOf(preBreak, c2);
                postBreak = java.util.Arrays.copyOf(postBreak, c2);
                penalty = java.util.Arrays.copyOf(penalty, c2);
                preSpaces = java.util.Arrays.copyOf(preSpaces, c2);
                postSpaces = java.util.Arrays.copyOf(postSpaces, c2);
            }
            offset[n] = next;
            preBreak[n] = sumOfCharWidths;
            postBreak[n] = effectiveWidth;
            penalty[n] = 0; // hyphenPenalty * wordBreakPenalty (e-mail/URL only)
            preSpaces[n] = rawSpaceCount;
            postSpaces[n] = effectiveSpaceCount;
            n++;
            prevWordBreak = next;
            k++;
        }

        // ---- LineBreakOptimizer::computeBreaks ----
        int active = 0;
        final float maxShrink = justified ? SHRINKABILITY * spaceWidth : 0.0f;
        float[] score = new float[n];
        int[] prev = new int[n];
        int[] lineNumber = new int[n];
        for (int i = 1; i < n; i++) {
            final boolean atEnd = i == n - 1;
            float best = SCORE_INFTY;
            int bestPrev = 0;
            int lineNumberLast = lineNumber[active];
            float width = lineNumberLast < firstCount ? firstWidth : restWidth;
            float leftEdge = postBreak[i] - width;
            float bestHope = 0;
            for (int j = active; j < i; j++) {
                final int ln = lineNumber[j];
                if (ln != lineNumberLast) {
                    final float widthNew = ln < firstCount ? firstWidth : restWidth;
                    if (widthNew != width) {
                        leftEdge = postBreak[i] - width;
                        bestHope = 0;
                        width = widthNew;
                    }
                    lineNumberLast = ln;
                }
                final float jScore = score[j];
                if (jScore + bestHope >= best) continue;
                float delta = preBreak[j] - leftEdge;
                float widthScore = 0.0f;
                float additionalPenalty = 0.0f;
                if ((atEnd || !justified) && delta < 0) {
                    widthScore = SCORE_OVERFULL;
                } else if (atEnd && !balanced) {
                    // increase penalty for hyphen on last line
                    additionalPenalty = LAST_LINE_PENALTY_MULTIPLIER * penalty[j];
                } else {
                    widthScore = delta * delta;
                    if (delta < 0) {
                        if (-delta < maxShrink * (postSpaces[i] - preSpaces[j])) {
                            widthScore *= SHRINK_PENALTY_MULTIPLIER;
                        } else {
                            widthScore = SCORE_OVERFULL;
                        }
                    }
                }
                if (delta < 0) {
                    active = j + 1;
                } else {
                    bestHope = widthScore;
                }
                final float sc = jScore + widthScore + additionalPenalty;
                if (sc <= best) {
                    best = sc;
                    bestPrev = j;
                }
            }
            score[i] = best + penalty[i] + linePenalty;
            prev[i] = bestPrev;
            lineNumber[i] = lineNumber[bestPrev] + 1;
        }
        int count = 0;
        for (int j = n - 1; j > 0; j = prev[j]) {
            count++;
        }
        int[] ends = new int[count + 1];
        ends[0] = count;
        int e = count;
        for (int j = n - 1; j > 0; j = prev[j]) {
            ends[e--] = offset[j];
        }
        return ends;
    }

    /** Width of {@code [s, e)} without trailing whitespace. */
    private static float lineWidth(char[] chars, float[] prefix, int s, int e) {
        while (e > s && (isLineEndSpace(chars[e - 1]) || chars[e - 1] == '\n')) {
            e--;
        }
        return prefix[e] - prefix[s];
    }

    /** End of the longest cluster run from {@code s} within {@code end} that fits (at least one). */
    private static int desperateEnd(float[] prefix, int s, int end, float width) {
        int e = s + 1;
        while (e < end && prefix[e + 1] - prefix[s] <= width) {
            e++;
        }
        // Do not end inside a cluster (continuations have no advance).
        while (e < end && prefix[e + 1] == prefix[e]) {
            e++;
        }
        return e;
    }

    /**
     * Appends a line (AOSP {@code out()}); returns the next line top. {@code widthStart} is the
     * paragraph start, {@code moreChars} whether text follows the line.
     */
    private int out(int start, int end, Paint.FontMetricsInt fm, int v, Builder b,
            boolean needMultiply, int bufEnd, int dir, boolean hasTab, Directions dirs,
            float lineWidth, float[] widths, int widthsStart, float ellipsisWidth,
            LineHeightSpan[] chooseHt, int[] chooseHtv, CharSequence text, TextPaint paint,
            int widthStart, boolean moreChars) {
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
        mLines[off + DIR] = dir & 0x3 | (hasTab ? TAB_FLAG : 0);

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

        /** Hyphenation is not supported; the frequency is only reported back. */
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
         * advances. ponytail: line breaking still fits advances (minikin also breaks before an
         * overhang that would cross the width).
         */
        public Builder setUseBoundsForWidth(boolean useBoundsForWidth) {
            mUseBoundsForWidth = useBoundsForWidth;
            return this;
        }
    }
}
