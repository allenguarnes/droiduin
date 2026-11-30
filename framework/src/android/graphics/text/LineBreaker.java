/*
 * Copyright (C) 2018 The Android Open Source Project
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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/text/LineBreaker.java @ android-15.0.0_r36
// Derived from AOSP frameworks/minikin/libs/minikin/GreedyLineBreaker.cpp, OptimalLineBreaker.cpp,
// LineBreakerUtil.h (CharProcessor, populateHyphenationPoints), MeasuredText.cpp (hyphenation
// points), Hyphenator.cpp (hyphen edits) and include/minikin/AndroidLineBreakerHelper.h
// (AndroidLineWidth) @ android-15.0.0_r36

package android.graphics.text;

import android.graphics.Paint;

/**
 * Minikin's line breaker in Java: the greedy breaker ({@link #BREAK_STRATEGY_SIMPLE}, or a
 * paragraph with tabs) and the optimal one (high quality and balanced: dynamic programming over
 * the break candidates minimizing squared slack), with minikin's word breaker and hyphenator
 * underneath ({@code natives/graphics/text}: ICU line breaks by locale and line-break options,
 * e-mail and URL rules, Liang hyphenation). Both follow minikin step for step: e-mail and URL
 * breaks are penalized, words too wide for a line are hyphenated (greedy: only then; optimal:
 * as candidates with a penalty), broken at the word breaker's fallback points (phrase styles) or
 * at grapheme boundaries, line widths leave out half the letter spacing at each edge, and with
 * {@code useBoundsForWidth} a line also breaks before a glyph overhang would cross the width.
 *
 * <p>{@link android.text.StaticLayout} breaks its paragraphs through {@link Paragraph} (its own
 * measured advances and style runs); the public API breaks a {@link MeasuredText}.
 */
public class LineBreaker {
    public static final int BREAK_STRATEGY_BALANCED = 2;
    public static final int BREAK_STRATEGY_HIGH_QUALITY = 1;
    public static final int BREAK_STRATEGY_SIMPLE = 0;
    public static final int HYPHENATION_FREQUENCY_FULL = 2;
    public static final int HYPHENATION_FREQUENCY_NONE = 0;
    public static final int HYPHENATION_FREQUENCY_NORMAL = 1;
    public static final int JUSTIFICATION_MODE_INTER_CHARACTER = 2;
    public static final int JUSTIFICATION_MODE_INTER_WORD = 1;
    public static final int JUSTIFICATION_MODE_NONE = 0;

    private final int mBreakStrategy;
    private final int mHyphenationFrequency;
    private final int mJustificationMode;
    private final int[] mIndents;
    private final boolean mUseBoundsForWidth;

    private LineBreaker(int breakStrategy, int hyphenationFrequency, int justificationMode,
            int[] indents, boolean useBoundsForWidth) {
        mBreakStrategy = breakStrategy;
        mHyphenationFrequency = hyphenationFrequency;
        mJustificationMode = justificationMode;
        mIndents = indents;
        mUseBoundsForWidth = useBoundsForWidth;
    }

    public int getBreakStrategy() {
        return mBreakStrategy;
    }

    public int getHyphenationFrequency() {
        return mHyphenationFrequency;
    }

    public int[] getIndents() {
        return mIndents;
    }

    public int getJustificationMode() {
        return mJustificationMode;
    }

    public boolean getUseBoundsForWidth() {
        return mUseBoundsForWidth;
    }

    /** Breaks {@code measuredPara} into lines; {@code lineNumber} offsets into the indents. */
    public Result computeLineBreaks(MeasuredText measuredPara, ParagraphConstraints constraints,
            int lineNumber) {
        Paragraph p = new Paragraph();
        char[] chars = measuredPara.chars();
        p.chars = chars;
        p.widths = measuredPara.widths();
        p.length = chars.length;
        int[] ends = measuredPara.runEnds();
        Paint[] paints = measuredPara.runPaints();
        int[] configs = measuredPara.runConfigs();
        for (int r = 0; r < ends.length; r++) {
            p.addRun(ends[r], paints[r], configs[r] | (measuredPara.computesHyphenation()
                    ? Paragraph.OPTION_HYPHENATE : 0));
        }
        p.strategy = mBreakStrategy;
        p.frequency = mHyphenationFrequency;
        p.justified = mJustificationMode == JUSTIFICATION_MODE_INTER_WORD;
        p.useBoundsForWidth = mUseBoundsForWidth;
        if (mIndents != null) {
            p.indents = new float[mIndents.length];
            for (int i = 0; i < mIndents.length; i++) {
                p.indents[i] = mIndents[i];
            }
        }
        p.indentsOffset = lineNumber;
        p.firstWidth = constraints.mFirstWidth;
        p.firstWidthLineCount = constraints.mFirstWidthLineCount;
        p.restWidth = constraints.mWidth;
        p.tabStops = constraints.mVariableTabStops;
        p.defaultTabStop = constraints.mDefaultTabStop;
        if (mUseBoundsForWidth) {
            p.bounds = (start, end) -> {
                android.graphics.Rect r = new android.graphics.Rect();
                measuredPara.getBounds(start, end, r);
                return r.width();
            };
        }
        breakParagraph(p);
        Result res = new Result(p.lineCount);
        Paint.FontMetricsInt fm = new Paint.FontMetricsInt();
        int start = 0;
        for (int i = 0; i < p.lineCount; i++) {
            int end = p.breaks[i];
            res.mBreaks[i] = end;
            res.mWidths[i] = p.lineWidths[i];
            res.mFlags[i] = p.flags[i];
            measuredPara.getFontMetricsInt(start, end, fm);
            res.mAscents[i] = fm.ascent;
            res.mDescents[i] = fm.descent;
            start = end;
        }
        return res;
    }

    public static final class Builder {
        private int mBreakStrategy = BREAK_STRATEGY_SIMPLE;
        private int mHyphenationFrequency = HYPHENATION_FREQUENCY_NONE;
        private int mJustificationMode = JUSTIFICATION_MODE_NONE;
        private int[] mIndents;
        private boolean mUseBoundsForWidth;

        public Builder() {
        }

        public LineBreaker build() {
            return new LineBreaker(mBreakStrategy, mHyphenationFrequency, mJustificationMode,
                    mIndents, mUseBoundsForWidth);
        }

        public Builder setBreakStrategy(int breakStrategy) {
            mBreakStrategy = breakStrategy;
            return this;
        }

        public Builder setHyphenationFrequency(int hyphenationFrequency) {
            mHyphenationFrequency = hyphenationFrequency;
            return this;
        }

        public Builder setIndents(int[] indents) {
            mIndents = indents;
            return this;
        }

        public Builder setJustificationMode(int justificationMode) {
            mJustificationMode = justificationMode;
            return this;
        }

        public Builder setUseBoundsForWidth(boolean useBoundsForWidth) {
            mUseBoundsForWidth = useBoundsForWidth;
            return this;
        }
    }

    public static class ParagraphConstraints {
        private float mWidth = 0;
        private float mFirstWidth = 0;
        private int mFirstWidthLineCount = 0;
        private float[] mVariableTabStops = null;
        private float mDefaultTabStop = 0;

        public ParagraphConstraints() {
        }

        public float getDefaultTabStop() {
            return mDefaultTabStop;
        }

        public float getFirstWidth() {
            return mFirstWidth;
        }

        public int getFirstWidthLineCount() {
            return mFirstWidthLineCount;
        }

        public float[] getTabStops() {
            return mVariableTabStops;
        }

        public float getWidth() {
            return mWidth;
        }

        public void setIndent(float firstWidth, int firstWidthLineCount) {
            mFirstWidth = firstWidth;
            mFirstWidthLineCount = firstWidthLineCount;
        }

        public void setTabStops(float[] tabStops, float defaultTabStop) {
            mVariableTabStops = tabStops;
            mDefaultTabStop = defaultTabStop;
        }

        public void setWidth(float width) {
            mWidth = width;
        }
    }

    public static class Result {
        // Same as minikin's
        private static final int TAB_MASK = 0x20000000;
        private static final int START_HYPHEN_MASK = 0x18; // 0b11000
        private static final int END_HYPHEN_MASK = 0x7; // 0b00111
        private static final int START_HYPHEN_BITS_SHIFT = 3;

        private final int[] mBreaks;
        private final float[] mWidths;
        private final float[] mAscents;
        private final float[] mDescents;
        private final int[] mFlags;

        Result(int count) {
            mBreaks = new int[count];
            mWidths = new float[count];
            mAscents = new float[count];
            mDescents = new float[count];
            mFlags = new int[count];
        }

        public int getEndLineHyphenEdit(int lineIndex) {
            return mFlags[lineIndex] & END_HYPHEN_MASK;
        }

        public float getLineAscent(int lineIndex) {
            return mAscents[lineIndex];
        }

        public int getLineBreakOffset(int lineIndex) {
            return mBreaks[lineIndex];
        }

        public int getLineCount() {
            return mBreaks.length;
        }

        public float getLineDescent(int lineIndex) {
            return mDescents[lineIndex];
        }

        public float getLineWidth(int lineIndex) {
            return mWidths[lineIndex];
        }

        public int getStartLineHyphenEdit(int lineIndex) {
            return (mFlags[lineIndex] & START_HYPHEN_MASK) >> START_HYPHEN_BITS_SHIFT;
        }

        public boolean hasLineTab(int lineIndex) {
            return (mFlags[lineIndex] & TAB_MASK) != 0;
        }
    }

    // ---- droiduin: the breaking itself ----

    /** A line's flag: it has a tab (minikin's TAB_BIT). */
    @droiduin.Internal
    public static final int FLAG_TAB = 1 << 29;

    /** The drawing-bounds width of a paragraph range, for {@code useBoundsForWidth}. */
    @droiduin.Internal
    public interface Bounds {
        /** The width of the glyphs' drawing bounds of {@code [start, end)}. */
        float width(int start, int end);
    }

    /**
     * One paragraph to break, with its results ({@link #breakParagraph}). The caller fills the
     * text, advances (one per char, 0 inside a cluster) and style runs, the widths and options;
     * instances may be reused for the next paragraph after {@link #reset}.
     */
    @droiduin.Internal
    public static final class Paragraph {
        /** Run option: words of the run may be hyphenated. */
        public static final int OPTION_HYPHENATE = 1 << 8;

        public char[] chars;
        public float[] widths;
        public int length;
        public int runCount;
        /** Run ends (paragraph-relative). */
        public int[] runEnds = new int[4];
        /** Each run's paint, null for a replacement (no break or hyphenation inside). */
        public Paint[] runPaints = new Paint[4];
        /**
         * Each run's options: {@code LineBreakConfig} line break style, word style
         * {@code << 4}, {@code 1 << 8} if its words may be hyphenated.
         */
        public int[] runOptions = new int[4];
        public float firstWidth;
        public int firstWidthLineCount;
        public float restWidth;
        /** Indents (left plus right) by line number from {@link #indentsOffset}; or null. */
        public float[] indents;
        public int indentsOffset;
        /** Variable tab stops (sorted) or null, and the default tab stop interval. */
        public float[] tabStops;
        public float defaultTabStop;
        public int strategy;
        public int frequency;
        /**
         * AOSP's fast hyphenation frequencies: the optimal breaker sums advances for the
         * hyphenated pieces instead of shaping them.
         */
        public boolean fastHyphenation;
        public boolean justified;
        public boolean useBoundsForWidth;
        /** Glyph bounds, with {@link #useBoundsForWidth}. */
        public Bounds bounds;

        /** Results: the line count, then per line its end, width and flags. */
        public int lineCount;
        public int[] breaks = new int[8];
        public float[] lineWidths = new float[8];
        /** Hyphen edits (start {@code << 3} | end) and {@link #FLAG_TAB}. */
        public int[] flags = new int[8];

        // Word breaks (offset | BAD_BREAK, word start, word end) and hyphenation points
        // (offset << 4 | type) from the natives; scratch reused across paragraphs.
        int[] mWords = new int[24];
        int mWordCount;
        int[] mHyphens = new int[8];
        int mHyphenCount;
        int[] mNativeRuns = new int[12];

        /** Clears the runs and results for the next paragraph. */
        public void reset() {
            runCount = 0;
            lineCount = 0;
        }

        /** Appends a style run ending at {@code end}. */
        public void addRun(int end, Paint paint, int options) {
            if (runCount == runEnds.length) {
                int n = runCount * 2;
                runEnds = java.util.Arrays.copyOf(runEnds, n);
                runPaints = java.util.Arrays.copyOf(runPaints, n);
                runOptions = java.util.Arrays.copyOf(runOptions, n);
            }
            runEnds[runCount] = end;
            runPaints[runCount] = paint;
            runOptions[runCount] = options;
            runCount++;
        }

        void addLine(int end, float width, int flag) {
            if (lineCount == breaks.length) {
                int n = lineCount * 2;
                breaks = java.util.Arrays.copyOf(breaks, n);
                lineWidths = java.util.Arrays.copyOf(lineWidths, n);
                flags = java.util.Arrays.copyOf(flags, n);
            }
            breaks[lineCount] = end;
            lineWidths[lineCount] = width;
            flags[lineCount] = flag;
            lineCount++;
        }

        /** AndroidLineWidth.getAt. */
        float widthAt(int lineNo) {
            float width = lineNo < firstWidthLineCount ? firstWidth : restWidth;
            return Math.max(0f, width - indent(lineNo));
        }

        private float indent(int lineNo) {
            if (indents == null || indents.length == 0) {
                return 0;
            }
            int index = lineNo + indentsOffset;
            return index < indents.length ? indents[index] : indents[indents.length - 1];
        }

        /** AndroidLineWidth.getMin. */
        float minWidth() {
            float min = Math.min(widthAt(0), widthAt(firstWidthLineCount));
            for (int lineNo = 1; indents != null && lineNo + indentsOffset < indents.length;
                    lineNo++) {
                min = Math.min(min, widthAt(lineNo));
            }
            return min;
        }

        int runStart(int r) {
            return r == 0 ? 0 : runEnds[r - 1];
        }

        /** The run containing {@code [start, end)} entirely, or -1. */
        int runOf(int start, int end) {
            for (int r = 0; r < runCount; r++) {
                if (runStart(r) <= start && end <= runEnds[r]) {
                    return r;
                }
            }
            return -1;
        }

        /** Minikin's {@code Run::getLetterSpacingInPx}. */
        float letterSpacing(int r) {
            Paint p = runPaints[r];
            return p == null ? 0 : p.getLetterSpacing() * p.getTextSize() * p.getTextScaleX();
        }

        boolean canHyphenate(int r) {
            return runPaints[r] != null && (runOptions[r] & Paragraph.OPTION_HYPHENATE) != 0;
        }

        /** The advance of the hyphen edit strings in run {@code r}'s paint (minikin's FAST). */
        float hyphenStringWidth(int r, int startEdit, int endEdit) {
            String s = hyphenString(startEdit, endEdit);
            Paint p = runPaints[r];
            return s.isEmpty() || p == null ? 0 : p.getRunAdvance(s, 0, s.length(), 0, s.length(),
                    false, s.length());
        }

        /**
         * Minikin's {@code measureHyphenPiece}: {@code [start, end)} shaped as one run in run
         * {@code r}'s paint with the edits applied (the end edit {@code REPLACE_WITH_HYPHEN}
         * replaces the last char).
         */
        float measurePiece(int r, int start, int end, int startEdit, int endEdit) {
            String before = hyphenString(startEdit, Paint.END_HYPHEN_EDIT_NO_EDIT);
            String after = hyphenString(Paint.START_HYPHEN_EDIT_NO_EDIT, endEdit);
            int keep = endEdit == Paint.END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN && end > start
                    ? end - start - 1 : end - start;
            int n = before.length() + keep + after.length();
            if (mPiece.length < n) {
                mPiece = new char[Math.max(n, 2 * mPiece.length)];
            }
            before.getChars(0, before.length(), mPiece, 0);
            System.arraycopy(chars, start, mPiece, before.length(), keep);
            after.getChars(0, after.length(), mPiece, before.length() + keep);
            return runPaints[r].getRunAdvance(mPiece, 0, n, 0, n, false, n);
        }

        /**
         * Minikin's hyphenation piece with {@code ignoreKerning} (the fast frequencies): the
         * advances of {@code [start, end)} plus the edits' strings.
         */
        float sumPiece(int r, int start, int end, int startEdit, int endEdit) {
            float w = 0;
            for (int i = start; i < end; i++) {
                w += widths[i];
            }
            return w + hyphenStringWidth(r, startEdit, endEdit);
        }

        private char[] mPiece = new char[32];

        /**
         * Word breaks with the natives: {@code from} the paragraph start or a word's start,
         * {@code wordStyle} overriding the runs' (-1 keeps them), hyphenation points if asked.
         * Returns whether an auto word style asks for a retry with phrases.
         */
        boolean wordBreaks(int from, int wordStyle, boolean forcePhrase, boolean hyphens,
                boolean wordRanges) {
            if (mNativeRuns.length < runCount * 3) {
                mNativeRuns = new int[runCount * 3];
            }
            for (int r = 0; r < runCount; r++) {
                int options = runOptions[r];
                if (wordStyle >= 0) {
                    options = options & ~0xF0 | wordStyle << 4;
                }
                mNativeRuns[3 * r] = runEnds[r];
                mNativeRuns[3 * r + 1] = runPaints[r] != null ? runPaints[r].textStyleId()
                        : r > 0 && runPaints[r - 1] != null ? runPaints[r - 1].textStyleId() : 0;
                // Replacement runs break as the text before them (minikin keeps the word
                // breaker's locale across runs without a paint).
                mNativeRuns[3 * r + 2] = runPaints[r] != null ? options
                        : r > 0 ? mNativeRuns[3 * r - 1] & ~Paragraph.OPTION_HYPHENATE : options;
            }
            int need = 3 * (length + 1);
            if (mWords.length < need) {
                mWords = new int[need];
            }
            if (hyphens && mHyphens.length < length) {
                mHyphens = new int[length];
            }
            long r = nWordBreaks(chars, 0, length, from, mNativeRuns, runCount,
                    (forcePhrase ? 1 : 0) | (hyphens ? 2 : 0) | (wordRanges ? 4 : 0), mWords,
                    mHyphens);
            mWordCount = (int) r;
            mHyphenCount = hyphens ? (int) (r >>> 32) & 0x3FFFFFFF : 0;
            return (r & (1L << 62)) != 0;
        }
    }

    private static native long nWordBreaks(char[] text, int start, int end, int from,
            int[] runs, int runCount, int flags, int[] out, int[] hyphens);

    static final int BAD_BREAK = 0x80000000;
    private static final int OFFSET_MASK = 0x7FFFFFFF;

    // HyphenationType (minikin Hyphenator.h).
    private static final int DONT_BREAK = 0;
    private static final int BREAK_AND_INSERT_HYPHEN = 1;
    private static final int BREAK_AND_INSERT_ARMENIAN_HYPHEN = 2;
    private static final int BREAK_AND_INSERT_MAQAF = 3;
    private static final int BREAK_AND_INSERT_UCAS_HYPHEN = 4;
    private static final int BREAK_AND_DONT_INSERT_HYPHEN = 5;
    private static final int BREAK_AND_REPLACE_WITH_HYPHEN = 6;
    private static final int BREAK_AND_INSERT_HYPHEN_AT_NEXT_LINE = 7;
    private static final int BREAK_AND_INSERT_HYPHEN_AND_ZWJ = 8;

    /** Minikin's {@code editForThisLine}: the end hyphen edit of the line before a break. */
    static int editForThisLine(int type) {
        switch (type) {
            case BREAK_AND_INSERT_HYPHEN:
                return Paint.END_HYPHEN_EDIT_INSERT_HYPHEN;
            case BREAK_AND_INSERT_ARMENIAN_HYPHEN:
                return Paint.END_HYPHEN_EDIT_INSERT_ARMENIAN_HYPHEN;
            case BREAK_AND_INSERT_MAQAF:
                return Paint.END_HYPHEN_EDIT_INSERT_MAQAF;
            case BREAK_AND_INSERT_UCAS_HYPHEN:
                return Paint.END_HYPHEN_EDIT_INSERT_UCAS_HYPHEN;
            case BREAK_AND_REPLACE_WITH_HYPHEN:
                return Paint.END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN;
            case BREAK_AND_INSERT_HYPHEN_AND_ZWJ:
                return Paint.END_HYPHEN_EDIT_INSERT_ZWJ_AND_HYPHEN;
            default:
                return Paint.END_HYPHEN_EDIT_NO_EDIT;
        }
    }

    /** Minikin's {@code editForNextLine}: the start hyphen edit of the line after a break. */
    static int editForNextLine(int type) {
        switch (type) {
            case BREAK_AND_INSERT_HYPHEN_AT_NEXT_LINE:
                return Paint.START_HYPHEN_EDIT_INSERT_HYPHEN;
            case BREAK_AND_INSERT_HYPHEN_AND_ZWJ:
                return Paint.START_HYPHEN_EDIT_INSERT_ZWJ;
            default:
                return Paint.START_HYPHEN_EDIT_NO_EDIT;
        }
    }

    /** The text the hyphen edits add (minikin's {@code getHyphenString}): U+2010 HYPHEN etc. */
    @droiduin.Internal
    public static String hyphenString(int startEdit, int endEdit) {
        String start = startEdit == Paint.START_HYPHEN_EDIT_INSERT_HYPHEN ? "‐"
                : startEdit == Paint.START_HYPHEN_EDIT_INSERT_ZWJ ? "‍" : "";
        String end;
        switch (endEdit) {
            case Paint.END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN:
            case Paint.END_HYPHEN_EDIT_INSERT_HYPHEN:
                end = "‐";
                break;
            case Paint.END_HYPHEN_EDIT_INSERT_ARMENIAN_HYPHEN:
                end = "֊";
                break;
            case Paint.END_HYPHEN_EDIT_INSERT_MAQAF:
                end = "־";
                break;
            case Paint.END_HYPHEN_EDIT_INSERT_UCAS_HYPHEN:
                end = "᐀";
                break;
            case Paint.END_HYPHEN_EDIT_INSERT_ZWJ_AND_HYPHEN:
                end = "‍‐";
                break;
            default:
                end = "";
        }
        return start.isEmpty() ? end : end.isEmpty() ? start : start + end;
    }

    private static int packHyphenEdit(int start, int end) {
        return start << 3 | end;
    }

    /** Minikin's isLineEndSpace: spaces that disappear at a line end, and '\n'. */
    static boolean isLineEndSpace(char c) {
        return c == '\n' || c == ' ' || c == 0x1680 || (0x2000 <= c && c <= 0x200A && c != 0x2007)
                || c == 0x205F || c == 0x3000;
    }

    private static boolean isWordSpace(char c) {
        return c == ' ' || c == ' ';
    }

    /** Minikin's LBW_AUTO_HEURISTICS_LINE_COUNT. */
    private static final int AUTO_HEURISTICS_LINE_COUNT = 5;

    /**
     * Breaks {@code p} into lines (minikin's {@code breakIntoLines}): greedy for the simple
     * strategy or a paragraph with tabs, else optimal; with an auto word style for Japanese,
     * again with phrases if both results have fewer than 5 lines.
     */
    @droiduin.Internal
    public static void breakParagraph(Paragraph p) {
        p.lineCount = 0;
        if (p.length == 0) {
            return;
        }
        boolean hasTab = false;
        for (int i = 0; i < p.length && !hasTab; i++) {
            hasTab = p.chars[i] == '\t';
        }
        boolean greedy = p.strategy == BREAK_STRATEGY_SIMPLE || hasTab;
        boolean hyphenate = p.frequency != HYPHENATION_FREQUENCY_NONE;
        // The greedy breaker hyphenates only words that do not fit, by their ranges.
        boolean retry = p.wordBreaks(0, -1, false, hyphenate && !greedy, hyphenate && greedy);
        if (greedy) {
            new Greedy(p, hyphenate).process();
        } else {
            Optimal.run(p);
        }
        if (!retry || p.lineCount >= AUTO_HEURISTICS_LINE_COUNT) {
            return;
        }
        int count = p.lineCount;
        int[] breaks = java.util.Arrays.copyOf(p.breaks, count);
        float[] widths = java.util.Arrays.copyOf(p.lineWidths, count);
        int[] flags = java.util.Arrays.copyOf(p.flags, count);
        p.lineCount = 0;
        p.wordBreaks(0, -1, true, hyphenate && !greedy, hyphenate && greedy);
        if (greedy) {
            new Greedy(p, hyphenate).process();
        } else {
            Optimal.run(p);
        }
        if (p.lineCount >= AUTO_HEURISTICS_LINE_COUNT) {
            p.lineCount = 0;
            for (int i = 0; i < count; i++) {
                p.addLine(breaks[i], widths[i], flags[i]);
            }
        }
    }

    /** Whether run {@code r}'s word style is phrase (or auto resolved to it). */
    private static boolean phraseRun(Paragraph p, int r) {
        return (p.runOptions[r] >> 4 & 0xF) != LineBreakConfig.LINE_BREAK_WORD_STYLE_NONE;
    }

    // ---- GreedyLineBreaker.cpp ----

    private static final int NOWHERE = -1;

    private static final class Greedy {
        final Paragraph p;
        final boolean mEnableHyphenation;
        // Info about the line being processed.
        int mLineNum;
        double mLineWidth;
        double mSumOfCharWidths;
        double mLineWidthLimit;
        int mStartHyphenEdit;
        // Previous word break point info.
        int mPrevWordBoundsOffset = NOWHERE;
        double mLineWidthAtPrevWordBoundary;
        double mSumOfCharWidthsAtPrevWordBoundary;
        boolean mIsPrevWordBreakIsInEmailOrUrl;
        float mLineStartLetterSpacing;
        float mCurrentLetterSpacing;
        int mPrevLineBreakOffset;
        // The current word break (index into p.mWords).
        int mWord;
        float mMaxCharWidth;

        Greedy(Paragraph p, boolean enableHyphenation) {
            this.p = p;
            mEnableHyphenation = enableHyphenation;
            mLineWidthLimit = p.widthAt(0);
        }

        void breakLineAt(int offset, double lineWidth, double remainingNextLineWidth,
                double remainingNextSumOfCharWidths, int thisLineEndHyphen,
                int nextLineStartHyphen) {
            float edgeLetterSpacing = (mLineStartLetterSpacing + mCurrentLetterSpacing) / 2.0f;
            // First, push the break to result.
            int flag = packHyphenEdit(mStartHyphenEdit, thisLineEndHyphen);
            for (int i = mPrevLineBreakOffset; i < offset; i++) {
                if (p.chars[i] == '\t') {
                    flag |= FLAG_TAB;
                    break;
                }
            }
            p.addLine(offset, (float) (lineWidth - edgeLetterSpacing), flag);
            mPrevLineBreakOffset = offset;
            // Update the current line info.
            mLineWidthLimit = p.widthAt(++mLineNum);
            mLineWidth = remainingNextLineWidth;
            mSumOfCharWidths = remainingNextSumOfCharWidths;
            mStartHyphenEdit = nextLineStartHyphen;
            mPrevWordBoundsOffset = NOWHERE;
            mLineWidthAtPrevWordBoundary = 0;
            mSumOfCharWidthsAtPrevWordBoundary = 0;
            mIsPrevWordBreakIsInEmailOrUrl = false;
            mLineStartLetterSpacing = mCurrentLetterSpacing;
        }

        boolean tryLineBreakWithWordBreak() {
            if (mPrevWordBoundsOffset == NOWHERE) {
                return false; // No word break point before.
            }
            breakLineAt(mPrevWordBoundsOffset, mLineWidthAtPrevWordBoundary,
                    mLineWidth - mSumOfCharWidthsAtPrevWordBoundary,
                    mSumOfCharWidths - mSumOfCharWidthsAtPrevWordBoundary,
                    Paint.END_HYPHEN_EDIT_NO_EDIT, Paint.START_HYPHEN_EDIT_NO_EDIT);
            return true;
        }

        /**
         * Breaks the too-long word at its hyphenation points: the longest piece that fits
         * each line, until the rest fits.
         */
        boolean tryLineBreakWithHyphenation(int rangeStart, int rangeEnd) {
            if (!mEnableHyphenation) {
                return false;
            }
            int run = p.runOf(rangeStart, rangeEnd);
            if (run < 0) {
                return false; // The range may lie on several runs: unable to hyphenate.
            }
            int wordStart = p.mWords[3 * mWord + 1];
            int wordEnd = p.mWords[3 * mWord + 2];
            if (!(rangeStart <= wordStart && wordEnd <= rangeEnd) || !p.canHyphenate(run)) {
                return false;
            }
            byte[] types = hyphenate(p, run, wordStart, wordEnd);
            if (types == null) {
                return false;
            }
            int contextStart = rangeStart;
            int prevOffset = NOWHERE;
            float prevWidth = 0;
            // Look up the hyphenation point from the beginning.
            for (int i = wordStart; i < wordEnd; i++) {
                int hyph = types[i - wordStart];
                if (hyph == DONT_BREAK) {
                    continue; // Not a hyphenation point.
                }
                float width = p.measurePiece(run, contextStart, i, mStartHyphenEdit,
                        editForThisLine(hyph));
                if (width <= mLineWidthLimit) {
                    // There is still room: remember this offset and look up the next point.
                    prevOffset = i;
                    prevWidth = width;
                    continue;
                }
                if (prevOffset == NOWHERE) {
                    // Even with hyphenation, the piece is too long for the line. Give up and
                    // break in character bounds.
                    doLineBreakWithGraphemeBounds(contextStart, rangeEnd);
                } else {
                    // The previous offset is the longest hyphenation piece. Break with it.
                    breakAtHyphen(run, types, wordStart, contextStart, rangeEnd, prevOffset,
                            prevWidth);
                }
                if (mLineWidth <= mLineWidthLimit) {
                    // The remaining piece fits the line. No more hyphenation is needed.
                    return true;
                }
                // Even after the break, the remaining piece is still too long. Keep
                // hyphenating the rest.
                i = mPrevLineBreakOffset;
                contextStart = i;
                prevOffset = NOWHERE;
            }
            // Do the same line break at the end of the text.
            if (prevOffset == NOWHERE) {
                doLineBreakWithGraphemeBounds(contextStart, rangeEnd);
            } else {
                breakAtHyphen(run, types, wordStart, contextStart, rangeEnd, prevOffset,
                        prevWidth);
            }
            return true;
        }

        private void breakAtHyphen(int run, byte[] types, int wordStart, int contextStart,
                int contextEnd, int offset, float width) {
            int hyph = types[offset - wordStart];
            int nextLineStartHyphenEdit = editForNextLine(hyph);
            float remainingCharWidths = p.measurePiece(run, offset, contextEnd,
                    nextLineStartHyphenEdit, Paint.END_HYPHEN_EDIT_NO_EDIT);
            breakLineAt(offset, width, remainingCharWidths - (mSumOfCharWidths - mLineWidth),
                    remainingCharWidths, editForThisLine(hyph), nextLineStartHyphenEdit);
        }

        /**
         * Breaks at the first grapheme boundary past which the line would not fit (only once,
         * the rest of the word may hyphenate). Returns true if not even one cluster fits and
         * the range was put on the line whole.
         */
        boolean doLineBreakWithGraphemeBounds(int rangeStart, int rangeEnd) {
            double width = p.widths[rangeStart];
            float estimatedLetterSpacing = (mLineStartLetterSpacing + mCurrentLetterSpacing) * 0.5f;
            // Starting from + 1 since at least one character needs to be assigned to a line.
            for (int i = rangeStart + 1; i < rangeEnd; i++) {
                float w = p.widths[i];
                if (w == 0) {
                    continue; // w == 0 means here is not a grapheme bounds. Don't break here.
                }
                if (width + w - estimatedLetterSpacing > mLineWidthLimit
                        || overhangExceedLineLimit(rangeStart, i + 1)) {
                    // Okay, here is the longest position.
                    breakLineAt(i, width, mLineWidth - width, mSumOfCharWidths - width,
                            Paint.END_HYPHEN_EDIT_NO_EDIT, Paint.START_HYPHEN_EDIT_NO_EDIT);
                    // Only the first longest offset: the rest of the word may hyphenate.
                    return false;
                } else {
                    width += w;
                }
            }
            // Not even one character (or cluster) fits the line. Give up and break at the
            // end of this range.
            breakLineAt(rangeEnd, mLineWidth, 0, 0, Paint.END_HYPHEN_EDIT_NO_EDIT,
                    Paint.START_HYPHEN_EDIT_NO_EDIT);
            return true;
        }

        /** Breaks at the word style none breaks inside a phrase that does not fit. */
        boolean doLineBreakWithFallback(int rangeStart, int rangeEnd) {
            int run = p.runOf(rangeStart, rangeEnd);
            if (run < 0 || !phraseRun(p, run)) {
                return false; // Several runs, or nothing to fall back to.
            }
            int[] fallback = fallbackBreaks(p, rangeStart);
            int k = 0;
            int next = k < fallback.length ? fallback[k] : Integer.MAX_VALUE;
            if (!(rangeStart <= next && next < rangeEnd)) {
                return false; // No fallback break points.
            }
            int prevBreak = -1;
            float wordWidth = 0;
            float preBreakWidth = 0;
            for (int i = rangeStart; i < rangeEnd; i++) {
                float w = p.widths[i];
                if (w == 0) {
                    continue; // Not a grapheme boundary.
                }
                if (i == next) {
                    if (preBreakWidth + wordWidth > mLineWidthLimit) {
                        if (prevBreak == -1) {
                            return false; // No candidate before this point. Give up.
                        }
                        breakLineAt(prevBreak, preBreakWidth, mLineWidth - preBreakWidth,
                                mSumOfCharWidths - preBreakWidth, Paint.END_HYPHEN_EDIT_NO_EDIT,
                                Paint.START_HYPHEN_EDIT_NO_EDIT);
                        return true;
                    }
                    prevBreak = i;
                    k++;
                    next = k < fallback.length ? fallback[k] : Integer.MAX_VALUE;
                    preBreakWidth += wordWidth;
                    wordWidth = w;
                } else {
                    wordWidth += w;
                }
            }
            if (preBreakWidth <= mLineWidthLimit) {
                breakLineAt(prevBreak, preBreakWidth, mLineWidth - preBreakWidth,
                        mSumOfCharWidths - preBreakWidth, Paint.END_HYPHEN_EDIT_NO_EDIT,
                        Paint.START_HYPHEN_EDIT_NO_EDIT);
                return true;
            }
            return false;
        }

        void updateLineWidth(char c, float width) {
            if (c == '\t') {
                mSumOfCharWidths = nextTab(p, (float) mSumOfCharWidths);
                mLineWidth = mSumOfCharWidths;
            } else {
                mSumOfCharWidths += width;
                if (!isLineEndSpace(c)) {
                    mLineWidth = mSumOfCharWidths;
                }
            }
        }

        boolean overhangExceedLineLimit(int rangeStart, int rangeEnd) {
            if (!p.useBoundsForWidth || p.bounds == null) {
                return false;
            }
            int end = rangeEnd;
            while (end > rangeStart && isLineEndSpace(p.chars[end - 1])) {
                end--;
            }
            if (end == rangeStart) {
                return false;
            }
            // droiduin: minikin first checks its per-character overhang flags; an overhang
            // only matters within about two characters of the limit, so far shorter lines
            // skip measuring their bounds.
            if (mLineWidthLimit - mLineWidth > 2 * mMaxCharWidth) {
                return false;
            }
            return p.bounds.width(rangeStart, end) > mLineWidthLimit;
        }

        boolean isWidthExceeded() {
            // The letter spacing at the left and right edges is removed from the line: use
            // the spacing of the line start and of the current break (minikin's estimate).
            float estimatedLetterSpacing = (mLineStartLetterSpacing + mCurrentLetterSpacing) * 0.5f;
            return (mLineWidth - estimatedLetterSpacing) > mLineWidthLimit;
        }

        void processLineBreak(int offset, boolean doHyphenation) {
            while (isWidthExceeded() || overhangExceedLineLimit(mPrevLineBreakOffset, offset)) {
                if (tryLineBreakWithWordBreak()) {
                    continue; // The word in the new line may still be too long.
                }
                if (doHyphenation && tryLineBreakWithHyphenation(mPrevLineBreakOffset, offset)) {
                    continue;
                }
                if (doLineBreakWithFallback(mPrevLineBreakOffset, offset)) {
                    continue;
                }
                if (doLineBreakWithGraphemeBounds(mPrevLineBreakOffset, offset)) {
                    return;
                }
            }
            // There is still room: remember this word break as a candidate, wait for the next.
            boolean isInEmailOrUrl = (p.mWords[3 * mWord] & BAD_BREAK) != 0;
            if (mPrevWordBoundsOffset == NOWHERE || mIsPrevWordBreakIsInEmailOrUrl
                    | !isInEmailOrUrl) {
                mPrevWordBoundsOffset = offset;
                mLineWidthAtPrevWordBoundary = mLineWidth;
                mSumOfCharWidthsAtPrevWordBoundary = mSumOfCharWidths;
                mIsPrevWordBreakIsInEmailOrUrl = isInEmailOrUrl;
            }
        }

        void process() {
            for (int i = 0; i < p.length; i++) {
                mMaxCharWidth = Math.max(mMaxCharWidth, p.widths[i]);
            }
            mWord = 0;
            int next = p.mWordCount > 0 ? p.mWords[0] & OFFSET_MASK : NOWHERE;
            for (int r = 0; r < p.runCount; r++) {
                mCurrentLetterSpacing = p.letterSpacing(r);
                if (r == 0) {
                    mLineStartLetterSpacing = mCurrentLetterSpacing;
                }
                int start = p.runStart(r);
                int end = p.runEnds[r];
                boolean canBreak = p.runPaints[r] != null;
                for (int i = start; i < end; i++) {
                    updateLineWidth(p.chars[i], p.widths[i]);
                    if (i + 1 == next) {
                        // Only process line break at word boundary and the run can break.
                        if (canBreak || next == end) {
                            processLineBreak(i + 1, canBreak);
                        }
                        mWord++;
                        next = mWord < p.mWordCount ? p.mWords[3 * mWord] & OFFSET_MASK
                                : NOWHERE;
                    }
                }
            }
            if (mPrevLineBreakOffset != p.length && mPrevWordBoundsOffset != NOWHERE) {
                // The remaining words in the last line.
                breakLineAt(mPrevWordBoundsOffset, mLineWidth, 0, 0,
                        Paint.END_HYPHEN_EDIT_NO_EDIT, Paint.START_HYPHEN_EDIT_NO_EDIT);
            }
        }
    }

    /** Minikin's TabStops.nextTab. */
    private static float nextTab(Paragraph p, float widthSoFar) {
        if (p.tabStops != null) {
            for (float stop : p.tabStops) {
                if (stop > widthSoFar) {
                    return stop;
                }
            }
        }
        if (p.defaultTabStop == 0) {
            return 0;
        }
        return (float) Math.floor(widthSoFar / p.defaultTabStop + 1) * p.defaultTabStop;
    }

    /**
     * Minikin's {@code hyphenate(word, hyphenator)} for word {@code [wordStart, wordEnd)} of
     * run {@code r} with its locale's hyphenator: one type per char; null if none breaks.
     */
    private static byte[] hyphenate(Paragraph p, int r, int wordStart, int wordEnd) {
        byte[] types = new byte[wordEnd - wordStart];
        return nHyphenate(p.chars, wordStart, wordEnd, p.runPaints[r].textStyleId(), types)
                ? types : null;
    }

    private static native boolean nHyphenate(char[] text, int start, int end, int textStyle,
            byte[] out);

    /** The word style none breaks after {@code from} (minikin's fallback word breaker). */
    private static int[] fallbackBreaks(Paragraph p, int from) {
        int saved = p.mWordCount;
        int[] words = p.mWords;
        p.mWords = new int[3 * (p.length + 1)];
        p.wordBreaks(from, LineBreakConfig.LINE_BREAK_WORD_STYLE_NONE, false, false, false);
        int[] out = new int[p.mWordCount];
        for (int i = 0; i < out.length; i++) {
            out[i] = p.mWords[3 * i] & OFFSET_MASK;
        }
        p.mWords = words;
        p.mWordCount = saved;
        return out;
    }

    // ---- OptimalLineBreaker.cpp ----

    // Large scores in a hierarchy; we prefer desperate breaks to an overfull line. All these
    // constants are larger than any reasonable actual width score.
    private static final float SCORE_INFTY = Float.MAX_VALUE;
    private static final float SCORE_OVERFULL = 1e12f;
    private static final float SCORE_DESPERATE = 1e10f;
    private static final float SCORE_FALLBACK = 1e6f;
    // Multiplier for hyphen penalty on last line.
    private static final float LAST_LINE_PENALTY_MULTIPLIER = 4.0f;
    // Penalty assigned to each line break (to try to minimize number of lines)
    private static final float LINE_PENALTY_MULTIPLIER = 2.0f;
    // Penalty assigned to shrinking the whitepsace.
    private static final float SHRINK_PENALTY_MULTIPLIER = 4.0f;
    // Maximum amount that spaces can shrink, in justified text.
    private static final float SHRINKABILITY = (float) (1.0 / 3.0);

    private static final class Optimal {
        /**
         * One breaker kept for the next paragraph, with the arrays it grew (as TextUtils keeps
         * a char buffer): a list row's text is laid out per bind, each a paragraph.
         */
        private static final java.util.concurrent.atomic.AtomicReference<Optimal> sSpare =
                new java.util.concurrent.atomic.AtomicReference<>();
        /** A breaker that grew past this many candidates is not kept. */
        private static final int SPARE_CANDIDATES = 1024;

        Paragraph p;
        // Candidates.
        int n;
        int[] offset = new int[16];
        float[] preBreak = new float[16];
        float[] postBreak = new float[16];
        float[] penalty = new float[16];
        int[] preSpaces = new int[16];
        int[] postSpaces = new int[16];
        int[] hyphenType = new int[16];
        float linePenalty;
        float spaceWidth;
        float maxCharWidth;

        // computeBreaks' scratch.
        float[] score = new float[16];
        int[] prev = new int[16];
        int[] lineNumber = new int[16];
        int[] path = new int[8];

        /** Breaks {@code p} into lines. */
        static void run(Paragraph p) {
            Optimal o = sSpare.getAndSet(null);
            if (o == null) {
                o = new Optimal();
            }
            o.p = p;
            o.n = 0;
            o.linePenalty = 0;
            o.spaceWidth = 0;
            o.maxCharWidth = 0;
            try {
                o.run();
            } finally {
                o.p = null;
                if (o.offset.length <= SPARE_CANDIDATES) {
                    sSpare.lazySet(o);
                }
            }
        }

        void push(int off, float pre, float post, float pen, int preSp, int postSp, int type,
                float letterSpacing) {
            if (n == offset.length) {
                int c = n * 2;
                offset = java.util.Arrays.copyOf(offset, c);
                preBreak = java.util.Arrays.copyOf(preBreak, c);
                postBreak = java.util.Arrays.copyOf(postBreak, c);
                penalty = java.util.Arrays.copyOf(penalty, c);
                preSpaces = java.util.Arrays.copyOf(preSpaces, c);
                postSpaces = java.util.Arrays.copyOf(postSpaces, c);
                hyphenType = java.util.Arrays.copyOf(hyphenType, c);
            }
            // Half the letter spacing of each edge comes off the line: added to preBreak and
            // taken from postBreak (the line start's and end's spacing, minikin's estimate).
            float half = letterSpacing * 0.5f;
            offset[n] = off;
            preBreak[n] = pre + half;
            postBreak[n] = post - half;
            penalty[n] = pen;
            preSpaces[n] = preSp;
            postSpaces[n] = postSp;
            hyphenType[n] = type;
            n++;
        }

        void run() {
            populateCandidates();
            computeBreaks();
        }

        void populateCandidates() {
            final float minLineWidth = p.minWidth();
            push(0, 0, 0, 0, 0, 0, DONT_BREAK, p.runCount > 0 ? p.letterSpacing(0) : 0);
            boolean doHyphenation = p.frequency != HYPHENATION_FREQUENCY_NONE;
            boolean fast = false;
            // CharProcessor.
            int rawSpaceCount = 0;
            int effectiveSpaceCount = 0;
            float sumOfCharWidths = 0;
            float effectiveWidth = 0;
            float sumOfCharWidthsAtPrevWordBreak = 0;
            int prevWordBreak = 0;
            int word = 0;
            int nextWordBreak = p.mWordCount > 0 ? p.mWords[0] & OFFSET_MASK : NOWHERE;
            int hy = 0;
            for (int r = 0; r < p.runCount; r++) {
                int start = p.runStart(r);
                int end = p.runEnds[r];
                float letterSpacing = p.letterSpacing(r);
                boolean runCanBreak = p.runPaints[r] != null;
                // computePenalties.
                float hyphenPenalty = 0;
                if (runCanBreak) {
                    Paint paint = p.runPaints[r];
                    // a heuristic that seems to perform well
                    hyphenPenalty = (float) (0.5 * paint.getTextSize() * paint.getTextScaleX()
                            * p.widthAt(0));
                    if (p.frequency == HYPHENATION_FREQUENCY_NORMAL) {
                        hyphenPenalty *= 4.0f;
                    }
                    float runLinePenalty = 0;
                    if (p.justified) {
                        // More aggressive hyphenation for justified text ("normal" when
                        // justified is "full" in ragged-right); no line penalty.
                        hyphenPenalty *= 0.25f;
                    } else {
                        runLinePenalty = hyphenPenalty * LINE_PENALTY_MULTIPLIER;
                    }
                    linePenalty = Math.max(runLinePenalty, linePenalty);
                }
                for (int i = start; i < end; i++) {
                    char c = p.chars[i];
                    float w = p.widths[i];
                    // feedChar: even if the run cannot break, its end is a candidate.
                    boolean canBreakHere = runCanBreak || i + 1 == end;
                    if (i == nextWordBreak) {
                        if (canBreakHere) {
                            prevWordBreak = nextWordBreak;
                            sumOfCharWidthsAtPrevWordBreak = sumOfCharWidths;
                        }
                        word++;
                        nextWordBreak = word < p.mWordCount ? p.mWords[3 * word] & OFFSET_MASK
                                : NOWHERE;
                    }
                    if (isWordSpace(c)) {
                        rawSpaceCount++;
                        spaceWidth = w;
                    }
                    sumOfCharWidths += w;
                    maxCharWidth = Math.max(maxCharWidth, w);
                    if (!isLineEndSpace(c)) {
                        effectiveSpaceCount = rawSpaceCount;
                        effectiveWidth = sumOfCharWidths;
                    }
                    int nextCharOffset = i + 1;
                    if (nextCharOffset != nextWordBreak) {
                        continue; // Wait until word break point.
                    }
                    // Hyphenation and desperate break points.
                    int contextStart = prevWordBreak;
                    int contextEnd = nextWordBreak;
                    int beginHy = hy;
                    while (hy < p.mHyphenCount && (p.mHyphens[hy] >>> 4) < contextEnd) {
                        hy++;
                    }
                    float[] desperate = null;
                    if (effectiveWidth - sumOfCharWidthsAtPrevWordBreak > minLineWidth) {
                        desperate = desperatePoints(contextStart, contextEnd, r);
                    }
                    boolean doHyphenationRun = doHyphenation && p.canHyphenate(r);
                    appendWithMerging(beginHy, doHyphenationRun ? hy : beginHy, desperate,
                            contextStart, contextEnd, r, sumOfCharWidths,
                            sumOfCharWidthsAtPrevWordBreak, effectiveSpaceCount, hyphenPenalty,
                            letterSpacing);
                    // Skip breaks for zero-width characters inside replacement spans.
                    if (runCanBreak || nextCharOffset == end || p.widths[nextCharOffset] > 0) {
                        boolean bad = (p.mWords[3 * (word)] & BAD_BREAK) != 0;
                        float pen = bad ? hyphenPenalty : 0;
                        push(nextCharOffset, sumOfCharWidths, effectiveWidth, pen, rawSpaceCount,
                                effectiveSpaceCount, DONT_BREAK, letterSpacing);
                    }
                }
            }
        }

        /**
         * Grapheme boundaries inside the too-wide word {@code [start, end)}: (offset, width
         * from the word start, score) triples, the word style none breaks as fallback points.
         */
        private float[] desperatePoints(int start, int end, int r) {
            int[] fallback = phraseRun(p, r) ? fallbackBreaks(p, start) : null;
            int k = 0;
            int next = fallback != null && k < fallback.length ? fallback[k] : NOWHERE;
            boolean calculateFallback = start <= next && next < end;
            float[] out = new float[3 * (end - start)];
            int count = 0;
            float width = p.widths[start];
            for (int i = start + 1; i < end; i++) {
                float w = p.widths[i];
                if (w == 0) {
                    continue; // Not a grapheme boundary.
                }
                if (calculateFallback && i == next) {
                    out[3 * count] = i;
                    out[3 * count + 1] = width;
                    out[3 * count + 2] = SCORE_FALLBACK;
                    count++;
                    k++;
                    next = k < fallback.length ? fallback[k] : NOWHERE;
                    if (!(start <= next && next < end)) {
                        break;
                    }
                } else {
                    out[3 * count] = i;
                    out[3 * count + 1] = width;
                    out[3 * count + 2] = SCORE_DESPERATE;
                    count++;
                }
                width += w;
            }
            return java.util.Arrays.copyOf(out, 3 * count);
        }

        /**
         * Appends the word's hyphenation points ({@code p.mHyphens[hyBegin, hyEnd)}) and
         * desperate points by offset, a desperate one first when both share an offset (its
         * line is shorter).
         */
        private void appendWithMerging(int hyBegin, int hyEnd, float[] desperate,
                int contextStart, int contextEnd, int r, float sumOfCharWidths,
                float sumAtPrevWordBreak, int spaceCount, float hyphenPenalty,
                float letterSpacing) {
            int d = 0;
            int dCount = desperate == null ? 0 : desperate.length / 3;
            int hy = hyBegin;
            while (hy < hyEnd || d < dCount) {
                int hyOffset = hy < hyEnd ? p.mHyphens[hy] >>> 4 : Integer.MAX_VALUE;
                if (d < dCount && (hy >= hyEnd || (int) desperate[3 * d] <= hyOffset)) {
                    float w = sumAtPrevWordBreak + desperate[3 * d + 1];
                    push((int) desperate[3 * d], w, w, desperate[3 * d + 2], spaceCount,
                            spaceCount, BREAK_AND_DONT_INSERT_HYPHEN, letterSpacing);
                    d++;
                } else {
                    int type = p.mHyphens[hy] & 0xF;
                    // populateHyphenationPoints: the pieces' widths within the word context.
                    float first = sumAtPrevWordBreak + hyphenPiece(r, contextStart, hyOffset,
                            Paint.START_HYPHEN_EDIT_NO_EDIT, editForThisLine(type));
                    float second = hyphenPiece(r, hyOffset, contextEnd, editForNextLine(type),
                            Paint.END_HYPHEN_EDIT_NO_EDIT);
                    push(hyOffset, sumOfCharWidths - second, first, hyphenPenalty, spaceCount,
                            spaceCount, type, letterSpacing);
                    hy++;
                }
            }
        }

        private float hyphenPiece(int r, int start, int end, int startEdit, int endEdit) {
            return p.fastHyphenation ? p.sumPiece(r, start, end, startEdit, endEdit)
                    : p.measurePiece(r, start, end, startEdit, endEdit);
        }

        void computeBreaks() {
            int active = 0;
            final float maxShrink = p.justified ? SHRINKABILITY * spaceWidth : 0.0f;
            final boolean balanced = p.strategy == BREAK_STRATEGY_BALANCED;
            if (score.length < n) {
                score = new float[offset.length];
                prev = new int[offset.length];
                lineNumber = new int[offset.length];
            }
            final float[] score = this.score;
            final int[] prev = this.prev;
            final int[] lineNumber = this.lineNumber;
            // The first candidate (the paragraph's start) is never scored: as a new array's.
            score[0] = 0;
            prev[0] = 0;
            lineNumber[0] = 0;
            final float deltaMax = maxCharWidth * 2;
            // "i" iterates through candidates for the end of the line.
            for (int i = 1; i < n; i++) {
                final boolean atEnd = i == n - 1;
                float best = SCORE_INFTY;
                int bestPrev = 0;
                int lineNumberLast = lineNumber[active];
                float width = p.widthAt(lineNumberLast);
                float leftEdge = postBreak[i] - width;
                float bestHope = 0;
                // "j" iterates through candidates for the beginning of the line.
                for (int j = active; j < i; j++) {
                    final int ln = lineNumber[j];
                    if (ln != lineNumberLast) {
                        final float widthNew = p.widthAt(ln);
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
                    // Bounds: only when the advances fit, within twice the widest character.
                    if (p.useBoundsForWidth && p.bounds != null && 0 <= delta && delta < deltaMax
                            && hyphenType[i] == DONT_BREAK && hyphenType[j] == DONT_BREAK) {
                        int s = offset[j];
                        int e = offset[i];
                        while (e > s && isLineEndSpace(p.chars[e - 1])) {
                            e--;
                        }
                        if (e > s) {
                            float boundsDelta = width - p.bounds.width(s, e);
                            if (boundsDelta < 0) {
                                delta = boundsDelta;
                            }
                        }
                    }
                    // compute width score for line
                    // Note: the "bestHope" optimization makes the assumption that, when delta
                    // is non-negative, widthScore will increase monotonically as successive
                    // candidate breaks are considered.
                    float widthScore = 0.0f;
                    float additionalPenalty = 0.0f;
                    if ((atEnd || !p.justified) && delta < 0) {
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
            // finishBreaksOptimal: follow the "prev" links.
            int count = 0;
            for (int i = n - 1; i > 0; i = prev[i]) {
                count++;
            }
            if (path.length < count) {
                path = new int[Math.max(count, path.length * 2)];
            }
            final int[] path = this.path;
            int k = count;
            for (int i = n - 1; i > 0; i = prev[i]) {
                path[--k] = i;
            }
            int before = 0;
            for (int idx = 0; idx < count; idx++) {
                int i = path[idx];
                int flag = packHyphenEdit(editForNextLine(hyphenType[before]),
                        editForThisLine(hyphenType[i]));
                p.addLine(offset[i], postBreak[i] - preBreak[before], flag);
                before = i;
            }
        }
    }
}
