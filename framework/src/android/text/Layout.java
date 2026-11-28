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

// Derived from AOSP frameworks/base/core/java/android/text/Layout.java @ android-15.0.0_r36

package android.text;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.method.TextKeyListener;
import android.text.style.AlignmentSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.ParagraphStyle;
import android.text.style.TabStopSpan;

/**
 * Base of laid-out text: line metrics come from the subclass, and this class answers geometry
 * queries and draws. A plain line is drawn as its bidi runs in visual order, each shaped and drawn
 * with {@link Canvas#drawTextRun}; trailing whitespace takes no room except on the last line
 * (AOSP's {@link #getLineVisibleEnd}). Lines of {@link Spanned} text and lines with tabs go
 * through {@link TextLine} (styled runs, replacements, tab stops), with paragraph styles
 * applied here as AOSP does: alignment, leading margins (drawn first),
 * tab stops and line backgrounds; so do lines whose bidi runs need their own letter spacing
 * edges ({@link TextLine#calculateRunFlag}).
 *
 * <p>Line extents follow AOSP: {@link #getLineMax} leaves out trailing whitespace,
 * {@link #getLineWidth} keeps it, both measured through {@link TextLine} (line-edge letter
 * spacing) and, with {@code useBoundsForWidth}, widened to the glyphs' drawing bounds.
 *
 * <p>Line directions use AOSP's encoding: pairs of (start relative to the line, length |
 * level {@code << RUN_LEVEL_SHIFT}) in visual order.
 */
public abstract class Layout {
    public static final int BREAK_STRATEGY_BALANCED = 2;
    public static final int BREAK_STRATEGY_HIGH_QUALITY = 1;
    public static final int BREAK_STRATEGY_SIMPLE = 0;
    public static final float DEFAULT_LINESPACING_ADDITION = 0.0f;
    public static final float DEFAULT_LINESPACING_MULTIPLIER = 1.0f;
    public static final int DIR_LEFT_TO_RIGHT = 1;
    public static final int DIR_RIGHT_TO_LEFT = -1;
    public static final int HYPHENATION_FREQUENCY_FULL = 2;
    public static final int HYPHENATION_FREQUENCY_FULL_FAST = 4;
    public static final int HYPHENATION_FREQUENCY_NONE = 0;
    public static final int HYPHENATION_FREQUENCY_NORMAL = 1;
    public static final int HYPHENATION_FREQUENCY_NORMAL_FAST = 3;
    public static final TextInclusionStrategy INCLUSION_STRATEGY_ANY_OVERLAP =
            (segment, area) -> android.graphics.RectF.intersects(segment, area);
    public static final TextInclusionStrategy INCLUSION_STRATEGY_CONTAINS_ALL =
            (segment, area) -> area.contains(segment);
    public static final TextInclusionStrategy INCLUSION_STRATEGY_CONTAINS_CENTER =
            (segment, area) -> area.contains(segment.centerX(), segment.centerY());
    public static final int JUSTIFICATION_MODE_INTER_CHARACTER = 2;
    public static final int JUSTIFICATION_MODE_INTER_WORD = 1;
    public static final int JUSTIFICATION_MODE_NONE = 0;

    static final int RUN_LENGTH_MASK = 0x03ffffff;
    static final int RUN_LEVEL_SHIFT = 26;
    static final int RUN_LEVEL_MASK = 0x3f;
    static final int RUN_RTL_FLAG = 1 << RUN_LEVEL_SHIFT;

    static final Directions DIRS_ALL_LEFT_TO_RIGHT = new Directions(new int[] {0, RUN_LENGTH_MASK});
    static final Directions DIRS_ALL_RIGHT_TO_LEFT =
            new Directions(new int[] {0, RUN_LENGTH_MASK | RUN_RTL_FLAG});

    static final char ELLIPSIS_NORMAL = '…';
    static final char ELLIPSIS_FILLER = '﻿';
    static final String ELLIPSIS_STRING = "…";

    private CharSequence mText;
    private TextPaint mPaint;
    private int mWidth;
    private Alignment mAlignment;
    private float mSpacingMult;
    private float mSpacingAdd;
    private TextDirectionHeuristic mTextDir;
    private boolean mSpannedText;
    /** Copy of the paint handed to leading margin spans; created on the first styled draw. */
    private TextPaint mWorkPaint;
    private SpanSet<LineBackgroundSpan> mLineBackgroundSpans;
    // Builder state reported by the getters; set by subclasses.
    TextUtils.TruncateAt mEllipsize;
    int mEllipsizedWidth;
    int mMaxLines = Integer.MAX_VALUE;
    int mBreakStrategy;
    int mHyphenationFrequency;
    int mJustificationMode;
    boolean mIncludePad = true;
    boolean mFallbackLineSpacing;
    int[] mLeftIndents;
    int[] mRightIndents;
    boolean mUseBoundsForWidth;
    boolean mShiftDrawingOffsetForStartOverhang;

    protected Layout(CharSequence text, TextPaint paint, int width, Alignment align,
            float spacingMult, float spacingAdd) {
        this(text, paint, width, align, TextDirectionHeuristics.FIRSTSTRONG_LTR, spacingMult,
                spacingAdd);
    }

    Layout(CharSequence text, TextPaint paint, int width, Alignment align,
            TextDirectionHeuristic textDir, float spacingMult, float spacingAdd) {
        if (width < 0) {
            throw new IllegalArgumentException("Layout: " + width + " < 0");
        }
        mText = text;
        mPaint = paint;
        mWidth = width;
        mAlignment = align;
        mSpacingMult = spacingMult;
        mSpacingAdd = spacingAdd;
        mTextDir = textDir;
        mSpannedText = text instanceof Spanned;
        mEllipsizedWidth = width;
    }

    /** Replaces the text and parameters (BoringLayout.replaceOrMake). */
    void replaceWith(CharSequence text, TextPaint paint, int width, Alignment align,
            float spacingMult, float spacingAdd) {
        if (width < 0) {
            throw new IllegalArgumentException("Layout: " + width + " < 0");
        }
        mText = text;
        mPaint = paint;
        mWidth = width;
        mAlignment = align;
        mSpacingMult = spacingMult;
        mSpacingAdd = spacingAdd;
        mSpannedText = text instanceof Spanned;
    }

    // ---- line metrics the subclass provides ----

    public abstract int getLineCount();

    public abstract int getLineTop(int line);

    public abstract int getLineDescent(int line);

    public abstract int getLineStart(int line);

    public abstract int getParagraphDirection(int line);

    public abstract boolean getLineContainsTab(int line);

    public abstract Directions getLineDirections(int line);

    public abstract int getTopPadding();

    public abstract int getBottomPadding();

    public abstract int getEllipsisStart(int line);

    public abstract int getEllipsisCount(int line);

    /**
     * The unsigned extent of {@code line} without trailing whitespace or leading margin, with
     * any ellipsis (AOSP {@code getLineExtent(line, false)}); subclasses that know it override.
     */
    float lineExtent(int line) {
        return Math.abs(getLineExtent(line, false));
    }

    /**
     * The signed extent of {@code line} without its leading margin; {@code full} keeps the
     * trailing whitespace (AOSP {@code getLineExtent(int, boolean)}).
     */
    private float getLineExtent(int line, boolean full) {
        final int start = getLineStart(line);
        final int end = full ? getLineEnd(line) : getLineVisibleEnd(line);
        final Directions directions = getLineDirections(line);
        // Returned directions can actually be null
        if (directions == null) {
            return 0f;
        }
        final TextLine tl = obtainLine(line, start, end);
        final float width = tl.metrics(null, null, mUseBoundsForWidth);
        TextLine.recycle(tl);
        return width;
    }

    private float runWidth(int start, int end, boolean rtl) {
        return mPaint.getRunAdvance(mText, start, end, start, end, rtl, end);
    }

    /** A pooled {@link TextLine} set up for {@code line}'s {@code [start, end)}; recycle it. */
    private TextLine obtainLine(int line, int start, int end) {
        boolean hasTab = getLineContainsTab(line);
        TextLine tl = TextLine.obtain();
        int es = getEllipsisStart(line);
        tl.set(mPaint, mText, start, end, getParagraphDirection(line), getLineDirections(line),
                hasTab, hasTab ? tabStops(start, end) : null, es, es + getEllipsisCount(line));
        tl.setHyphenEdits(getStartHyphenEdit(line), getEndHyphenEdit(line));
        return tl;
    }

    /** The hyphen edit at the start of {@code line} (a {@code Paint.START_HYPHEN_EDIT_*}). */
    int getStartHyphenEdit(int line) {
        return Paint.START_HYPHEN_EDIT_NO_EDIT;
    }

    /** The hyphen edit at the end of {@code line} (a {@code Paint.END_HYPHEN_EDIT_*}). */
    int getEndHyphenEdit(int line) {
        return Paint.END_HYPHEN_EDIT_NO_EDIT;
    }

    /** The paragraph's {@link TabStopSpan} stops, null for the default ones. */
    private TabStops tabStops(int start, int end) {
        if (!mSpannedText) {
            return null;
        }
        TabStopSpan[] tabs = getParagraphSpans((Spanned) mText, start, end, TabStopSpan.class);
        return tabs.length > 0 ? new TabStops(TAB_INCREMENT, tabs) : null;
    }

    /**
     * Whether {@code line} is drawn and measured by {@link TextLine} rather than the plain run
     * loop: spans, tabs, or letter spacing on a line that isn't one left-to-right run (each bidi
     * run then has its own letter spacing edges).
     */
    private boolean isStyledLine(int line) {
        return mSpannedText || getLineContainsTab(line)
                || getStartHyphenEdit(line) != Paint.START_HYPHEN_EDIT_NO_EDIT
                || getEndHyphenEdit(line) != Paint.END_HYPHEN_EDIT_NO_EDIT
                || mPaint.getLetterSpacing() != 0
                        && getLineDirections(line) != DIRS_ALL_LEFT_TO_RIGHT;
    }

    // ---- simple getters ----

    public final CharSequence getText() {
        return mText;
    }

    public final TextPaint getPaint() {
        return mPaint;
    }

    public final int getWidth() {
        return mWidth;
    }

    public int getEllipsizedWidth() {
        return mEllipsizedWidth;
    }

    public final void increaseWidthTo(int wid) {
        if (wid < mWidth) {
            throw new RuntimeException("attempted to reduce Layout width");
        }
        mWidth = wid;
    }

    public int getHeight() {
        return getLineTop(getLineCount());
    }

    /**
     * AOSP's hidden {@code getHeight(boolean cap)}: with {@code cap}, a layout with more lines
     * than maxLines may report the height of the visible ones (StaticLayout does).
     */
    @droiduin.Internal
    public int getHeight(boolean cap) {
        return getHeight();
    }

    public final Alignment getAlignment() {
        return mAlignment;
    }

    /** The layout's alignment, or the last {@link AlignmentSpan} of the line's paragraph. */
    public final Alignment getParagraphAlignment(int line) {
        Alignment align = mAlignment;
        if (mSpannedText) {
            AlignmentSpan[] spans = getParagraphSpans((Spanned) mText, getLineStart(line),
                    getLineEnd(line), AlignmentSpan.class);
            if (spans.length > 0) {
                align = spans[spans.length - 1].getAlignment();
            }
        }
        return align;
    }

    public final float getSpacingMultiplier() {
        return mSpacingMult;
    }

    public final float getLineSpacingMultiplier() {
        return mSpacingMult;
    }

    public final float getSpacingAdd() {
        return mSpacingAdd;
    }

    public final float getLineSpacingAmount() {
        return mSpacingAdd;
    }

    public final TextDirectionHeuristic getTextDirectionHeuristic() {
        return mTextDir;
    }

    public final TextUtils.TruncateAt getEllipsize() {
        return mEllipsize;
    }

    public final int getMaxLines() {
        return mMaxLines;
    }

    public final int getBreakStrategy() {
        return mBreakStrategy;
    }

    public final int getHyphenationFrequency() {
        return mHyphenationFrequency;
    }

    public final int getJustificationMode() {
        return mJustificationMode;
    }

    public final boolean isFontPaddingIncluded() {
        return mIncludePad;
    }

    public boolean isFallbackLineSpacingEnabled() {
        return mFallbackLineSpacing;
    }

    public final int[] getLeftIndents() {
        return mLeftIndents;
    }

    public final int[] getRightIndents() {
        return mRightIndents;
    }

    public boolean getUseBoundsForWidth() {
        return mUseBoundsForWidth;
    }

    public boolean getShiftDrawingOffsetForStartOverhang() {
        return mShiftDrawingOffsetForStartOverhang;
    }

    protected final boolean isSpanned() {
        return mSpannedText;
    }

    // ---- line geometry ----

    public final int getLineEnd(int line) {
        return getLineStart(line + 1);
    }

    public final int getLineBottom(int line) {
        return getLineTop(line + 1);
    }

    public int getLineBottom(int line, boolean includeLineSpacing) {
        if (includeLineSpacing) {
            return getLineTop(line + 1);
        } else {
            return getLineTop(line + 1) - getLineExtra(line);
        }
    }

    /** The line spacing added below {@code line} (AOSP's hidden {@code getLineExtra}). */
    int getLineExtra(int line) {
        return 0;
    }

    public final int getLineBaseline(int line) {
        return getLineTop(line + 1) - getLineDescent(line);
    }

    public final int getLineAscent(int line) {
        return getLineTop(line) - (getLineTop(line + 1) - getLineDescent(line));
    }

    public int getLineBounds(int line, Rect bounds) {
        if (bounds != null) {
            bounds.left = 0;
            bounds.top = getLineTop(line);
            bounds.right = mWidth;
            bounds.bottom = getLineTop(line + 1);
        }
        return getLineBaseline(line);
    }

    /**
     * The end of {@code line} without trailing whitespace or its line feed; the last line keeps
     * its trailing whitespace (AOSP).
     */
    public int getLineVisibleEnd(int line) {
        int start = getLineStart(line);
        int end = getLineStart(line + 1);
        // Historically, trailing spaces at the last line is counted as visible. However, this
        // doesn't work well for justification.
        if (line == getLineCount() - 1) {
            return end;
        }
        CharSequence text = mText;
        for (; end > start; end--) {
            char ch = text.charAt(end - 1);
            if (ch == '\n') {
                return end - 1;
            }
            if (!isLineEndSpace(ch)) {
                break;
            }
        }
        return end;
    }

    /** Whitespace that takes no room at the end of a line (AOSP TextLine.isLineEndSpace). */
    static boolean isLineEndSpace(char ch) {
        return ch == ' ' || ch == '\t' || ch == 0x1680
                || (0x2000 <= ch && ch <= 0x200A && ch != 0x2007)
                || ch == 0x205F || ch == 0x3000;
    }

    /**
     * Gets the unsigned horizontal extent of the specified line, including
     * leading margin indent, but excluding trailing whitespace.
     */
    public float getLineMax(int line) {
        return getParagraphLeadingMargin(line) + lineExtent(line);
    }

    /**
     * Gets the unsigned horizontal extent of the specified line, including
     * leading margin indent and trailing whitespace.
     */
    public float getLineWidth(int line) {
        float margin = getParagraphLeadingMargin(line);
        float signedExtent = getLineExtent(line, true);
        return margin + (signedExtent >= 0 ? signedExtent : -signedExtent);
    }

    /** Left edge of the line's visible text, per alignment, margins and paragraph direction. */
    public float getLineLeft(int line) {
        return lineLeft(line, lineExtent(line));
    }

    private float lineLeft(int line, float extent) {
        boolean rtl = getParagraphDirection(line) == DIR_RIGHT_TO_LEFT;
        int left = getParagraphLeft(line);
        int right = getParagraphRight(line);
        switch (getParagraphAlignment(line)) {
            case ALIGN_CENTER:
                return left + (float) Math.floor((right - left - extent) / 2);
            case ALIGN_OPPOSITE:
                return rtl ? left : right - extent;
            case ALIGN_LEFT:
                return left;
            case ALIGN_RIGHT:
                return right - extent;
            default:
                return rtl ? right - extent : left;
        }
    }

    public float getLineRight(int line) {
        return getLineLeft(line) + lineExtent(line);
    }

    /** The left edge of the line's paragraph, inset by leading margins in left-to-right text. */
    public final int getParagraphLeft(int line) {
        if (!mSpannedText || getParagraphDirection(line) == DIR_RIGHT_TO_LEFT) {
            return 0;
        }
        return getParagraphLeadingMargin(line);
    }

    /** The right edge of the line's paragraph, inset by leading margins in right-to-left text. */
    public final int getParagraphRight(int line) {
        if (!mSpannedText || getParagraphDirection(line) == DIR_LEFT_TO_RIGHT) {
            return mWidth;
        }
        return mWidth - getParagraphLeadingMargin(line);
    }

    /** The line's leading margin from {@link LeadingMarginSpan}s (AOSP semantics). */
    private int getParagraphLeadingMargin(int line) {
        if (!mSpannedText) {
            return 0;
        }
        Spanned spanned = (Spanned) mText;
        int lineStart = getLineStart(line);
        int lineEnd = getLineEnd(line);
        int spanEnd = spanned.nextSpanTransition(lineStart, lineEnd, LeadingMarginSpan.class);
        LeadingMarginSpan[] spans = getParagraphSpans(spanned, lineStart, spanEnd,
                LeadingMarginSpan.class);
        if (spans.length == 0) {
            return 0;
        }
        boolean useFirstLineMargin = lineStart == 0 || spanned.charAt(lineStart - 1) == '\n';
        for (LeadingMarginSpan span : spans) {
            if (span instanceof LeadingMarginSpan.LeadingMarginSpan2 lms2) {
                int spanLine = getLineForOffset(spanned.getSpanStart(span));
                useFirstLineMargin |= line < spanLine + lms2.getLeadingMarginLineCount();
            }
        }
        int margin = 0;
        for (LeadingMarginSpan span : spans) {
            margin += span.getLeadingMargin(useFirstLineMargin);
        }
        return margin;
    }

    /**
     * {@code text.getSpans(start, end, type)}, except that an empty range past the start yields
     * nothing (the empty last paragraph must not pick up the previous paragraph's styles).
     */
    static <T> T[] getParagraphSpans(Spanned text, int start, int end, Class<T> type) {
        if (start == end && start > 0) {
            return (T[]) java.lang.reflect.Array.newInstance(type, 0);
        }
        return text.getSpans(start, end, type);
    }

    public int getLineForVertical(int vertical) {
        int high = getLineCount(), low = -1, guess;
        while (high - low > 1) {
            guess = (high + low) >>> 1;
            if (getLineTop(guess) > vertical) {
                high = guess;
            } else {
                low = guess;
            }
        }
        return low < 0 ? 0 : low;
    }

    public int getLineForOffset(int offset) {
        int high = getLineCount(), low = -1, guess;
        while (high - low > 1) {
            guess = (high + low) >>> 1;
            if (getLineStart(guess) > offset) {
                high = guess;
            } else {
                low = guess;
            }
        }
        if (low < 0) {
            return 0;
        }
        return Math.min(low, getLineCount() - 1);
    }

    public boolean isRtlCharAt(int offset) {
        int line = getLineForOffset(offset);
        int start = getLineStart(line);
        int[] dirs = getLineDirections(line).mDirections;
        for (int i = 0; i < dirs.length; i += 2) {
            int s = start + dirs[i];
            int e = s + (dirs[i + 1] & RUN_LENGTH_MASK);
            if (offset >= s && offset < e) {
                return ((dirs[i + 1] >>> RUN_LEVEL_SHIFT) & RUN_LEVEL_MASK & 1) != 0;
            }
        }
        return getParagraphDirection(line) == DIR_RIGHT_TO_LEFT;
    }

    /** The x position of the cursor before the character at {@code offset}. */
    public float getPrimaryHorizontal(int offset) {
        return horizontal(getLineForOffset(offset), offset);
    }

    /** The x position of {@code offset} on {@code line} (its visible end past the line). */
    private float horizontal(int line, int offset) {
        int start = getLineStart(line);
        int end = getLineVisibleEnd(line);
        float x = getLineLeft(line);
        boolean paraRtl = getParagraphDirection(line) == DIR_RIGHT_TO_LEFT;
        if (offset >= end) {
            return paraRtl ? x : x + lineExtent(line);
        }
        if (isStyledLine(line)) {
            float origin = paraRtl ? x + lineExtent(line) : x;
            TextLine tl = obtainLine(line, start, end);
            float w = tl.measure(Math.max(0, offset - start), false, null);
            TextLine.recycle(tl);
            return origin + w;
        }
        int[] dirs = getLineDirections(line).mDirections;
        for (int i = 0; i < dirs.length; i += 2) {
            int s = start + dirs[i];
            int e = Math.min(s + (dirs[i + 1] & RUN_LENGTH_MASK), end);
            if (s >= e) {
                continue;
            }
            boolean rtl = (dirs[i + 1] & RUN_RTL_FLAG) != 0;
            float w = runWidth(s, e, rtl);
            if (offset >= s && offset < e) {
                float adv = mPaint.getRunAdvance(mText, s, e, s, e, rtl, offset);
                return rtl ? x + w - adv : x + adv;
            }
            x += w;
        }
        return x;
    }

    public float getSecondaryHorizontal(int offset) {
        return getPrimaryHorizontal(offset);
    }

    /** The character offset on {@code line} closest to {@code horiz}. */
    public int getOffsetForHorizontal(int line, float horiz) {
        int start = getLineStart(line);
        int end = getLineVisibleEnd(line);
        if (end <= start) {
            return start;
        }
        float x = getLineLeft(line);
        if (isStyledLine(line)) {
            return styledOffsetForHorizontal(line, start, end, x, horiz);
        }
        int[] dirs = getLineDirections(line).mDirections;
        int lastS = start, lastE = end;
        boolean lastRtl = false;
        boolean first = true;
        for (int i = 0; i < dirs.length; i += 2) {
            int s = start + dirs[i];
            int e = Math.min(s + (dirs[i + 1] & RUN_LENGTH_MASK), end);
            if (s >= e) {
                continue;
            }
            boolean rtl = (dirs[i + 1] & RUN_RTL_FLAG) != 0;
            if (first && horiz < x) {
                return rtl ? e : s;
            }
            first = false;
            float w = runWidth(s, e, rtl);
            if (horiz < x + w) {
                float adv = rtl ? x + w - horiz : horiz - x;
                return mPaint.getOffsetForAdvance(mText, s, e, s, e, rtl, adv);
            }
            x += w;
            lastS = s;
            lastE = e;
            lastRtl = rtl;
        }
        return lastRtl ? lastS : lastE;
    }

    /** The caret stop of a styled line closest to {@code horiz}; {@code x} is the line left. */
    private int styledOffsetForHorizontal(int line, int start, int end, float x, float horiz) {
        boolean paraRtl = getParagraphDirection(line) == DIR_RIGHT_TO_LEFT;
        float origin = paraRtl ? x + lineExtent(line) : x;
        boolean monotonic = !paraRtl && getLineDirections(line) == DIRS_ALL_LEFT_TO_RIGHT;
        TextLine tl = obtainLine(line, start, end);
        int best = start;
        float bestDist = Float.MAX_VALUE;
        for (int i = start; i <= end; i++) {
            if (!tl.isCaretStop(i - start)) {
                continue;
            }
            float dist = Math.abs(origin + tl.measure(i - start, false, null) - horiz);
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            } else if (monotonic) {
                break; // only farther from here on
            }
        }
        TextLine.recycle(tl);
        return best;
    }

    public int getOffsetToLeftOf(int offset) {
        return moveOffset(offset, false);
    }

    public int getOffsetToRightOf(int offset) {
        return moveOffset(offset, true);
    }

    /** One character visually left or right, by logical order within the run's direction. */
    private int moveOffset(int offset, boolean right) {
        int len = mText.length();
        boolean forwards = right != isRtlCharAt(Math.min(offset, Math.max(0, len - 1)));
        if (forwards) {
            return offset >= len ? len
                    : offset + Character.charCount(Character.codePointAt(mText, offset));
        }
        return offset <= 0 ? 0
                : offset - Character.charCount(Character.codePointBefore(mText, offset));
    }

    public static float getDesiredWidth(CharSequence source, TextPaint paint) {
        return getDesiredWidth(source, 0, source.length(), paint);
    }

    /** The widest paragraph of {@code source[start, end)}, unwrapped. */
    public static float getDesiredWidth(CharSequence source, int start, int end, TextPaint paint) {
        return getDesiredWidthWithLimit(source, start, end, paint,
                TextDirectionHeuristics.FIRSTSTRONG_LTR, Float.MAX_VALUE, false);
    }

    /**
     * AOSP's hidden {@code getDesiredWidthWithLimit}: the widest paragraph, or
     * {@code upperLimit} once one is wider.
     */
    @droiduin.Internal
    public static float getDesiredWidthWithLimit(CharSequence source, int start, int end,
            TextPaint paint, TextDirectionHeuristic textDir, float upperLimit,
            boolean useBoundsForWidth) {
        float need = 0;
        for (int i = start, next; i <= end; i = next + 1) {
            next = indexOf(source, '\n', i, end);
            // note, omits trailing paragraph char
            float w = measurePara(paint, source, i, next, textDir, useBoundsForWidth);
            if (w > upperLimit) {
                return upperLimit;
            }
            if (w > need) {
                need = w;
            }
        }
        return need;
    }

    /**
     * Width of one paragraph with its first-line leading margin, through {@link TextLine} with
     * its bidi runs (AOSP measurePara).
     */
    private static float measurePara(TextPaint paint, CharSequence text, int start, int end,
            TextDirectionHeuristic textDir, boolean useBoundsForWidth) {
        final int len = end - start;
        final char[] chars = new char[len];
        TextUtils.getChars(text, start, end, chars, 0);
        final int icuDir = TextDirectionHeuristics.icuLevel(textDir, chars, 0, len);
        int paraLevel = icuDir == 1 || icuDir == 0xFF ? 1 : 0;
        Directions directions = paraLevel == 0 ? DIRS_ALL_LEFT_TO_RIGHT : DIRS_ALL_RIGHT_TO_LEFT;
        if (paraLevel == 1 || StaticLayout.couldAffectRtl(chars, len)) {
            byte[] levels = new byte[len];
            int level = nBidi(chars, 0, len, icuDir, levels);
            if (level >= 0) {
                paraLevel = level;
                directions = directions(text, start, levels, 0, len, paraLevel);
            }
        }
        boolean hasTabs = false;
        TabStops tabStops = null;
        // leading margins should be taken into account when measuring a paragraph
        int margin = 0;
        if (text instanceof Spanned spanned) {
            for (LeadingMarginSpan lms : getParagraphSpans(spanned, start, end,
                    LeadingMarginSpan.class)) {
                margin += lms.getLeadingMargin(true);
            }
        }
        for (int i = 0; i < len; ++i) {
            if (chars[i] == '\t') {
                hasTabs = true;
                if (text instanceof Spanned spanned) {
                    int spanEnd = spanned.nextSpanTransition(start, end, TabStopSpan.class);
                    TabStopSpan[] spans = getParagraphSpans(spanned, start, spanEnd,
                            TabStopSpan.class);
                    if (spans.length > 0) {
                        tabStops = new TabStops(TAB_INCREMENT, spans);
                    }
                }
                break;
            }
        }
        TextLine tl = TextLine.obtain();
        tl.set(paint, text, start, end, paraLevel == 1 ? DIR_RIGHT_TO_LEFT : DIR_LEFT_TO_RIGHT,
                directions, hasTabs, tabStops, 0, 0);
        float w = margin + Math.abs(tl.metrics(null, null, useBoundsForWidth));
        TextLine.recycle(tl);
        return w;
    }

    static int indexOf(CharSequence text, char c, int start, int end) {
        if (text instanceof String s) {
            int i = s.indexOf(c, start);
            return i < 0 || i > end ? end : i;
        }
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == c) {
                return i;
            }
        }
        return end;
    }

    // ---- drawing ----

    public void draw(Canvas canvas) {
        draw(canvas, null, null, 0);
    }

    public void draw(Canvas canvas, android.graphics.Path highlight, Paint highlightPaint,
            int cursorOffsetVertical) {
        draw(canvas, null, null, highlight, highlightPaint, cursorOffsetVertical);
    }

    /**
     * Draws the line backgrounds, highlights (moved down by {@code cursorOffsetVertical}),
     * selection and text, as AOSP's {@code drawWithoutText} and {@code drawText}; with
     * {@code useBoundsForWidth} and {@code shiftDrawingOffsetForStartOverhang}, moved right by
     * any start overhang.
     */
    public void draw(Canvas canvas, java.util.List<android.graphics.Path> highlightPaths,
            java.util.List<Paint> highlightPaints, android.graphics.Path selectionPath,
            Paint selectionPaint, int cursorOffsetVertical) {
        float leftShift = 0;
        if (mUseBoundsForWidth && mShiftDrawingOffsetForStartOverhang) {
            RectF drawingRect = computeDrawingBoundingBox();
            if (drawingRect.left < 0) {
                leftShift = -drawingRect.left;
                canvas.translate(leftShift, 0);
            }
        }
        if (mSpannedText) {
            drawBackground(canvas);
        }
        canvas.translate(0, cursorOffsetVertical);
        if (highlightPaths != null && highlightPaints != null) {
            for (int i = 0; i < highlightPaths.size(); i++) {
                canvas.drawPath(highlightPaths.get(i), highlightPaints.get(i));
            }
        }
        if (selectionPath != null && selectionPaint != null) {
            canvas.drawPath(selectionPath, selectionPaint);
        }
        canvas.translate(0, -cursorOffsetVertical);
        drawText(canvas);
        if (leftShift != 0) {
            // Manually translate back to the original position because of b/324498002, using
            // save/restore disappears the toggle switch drawables.
            canvas.translate(-leftShift, 0);
        }
    }

    /** Draws the {@link LineBackgroundSpan}s of every line, across the full layout width. */
    public void drawBackground(Canvas canvas) {
        if (!mSpannedText) {
            return;
        }
        if (mLineBackgroundSpans == null) {
            mLineBackgroundSpans = new SpanSet<>(LineBackgroundSpan.class);
        }
        Spanned buffer = (Spanned) mText;
        SpanSet<LineBackgroundSpan> set = mLineBackgroundSpans;
        set.init(buffer, 0, buffer.length());
        if (set.numberOfSpans == 0) {
            return;
        }
        int count = getLineCount();
        for (int i = 0; i < count; i++) {
            int start = getLineStart(i);
            int end = getLineStart(i + 1);
            if (start == end && start != 0) {
                continue;
            }
            int ltop = getLineTop(i);
            int lbottom = getLineTop(i + 1);
            int lbaseline = lbottom - getLineDescent(i);
            for (int n = 0; n < set.numberOfSpans; n++) {
                if (set.spanStarts[n] >= end || set.spanEnds[n] <= start) {
                    continue;
                }
                set.spans[n].drawBackground(canvas, mPaint, 0, mWidth, ltop, lbaseline, lbottom,
                        buffer, start, end, i);
            }
        }
        set.recycle();
    }

    /** Draws every line's runs at its baseline. */
    public void drawText(Canvas canvas) {
        if (mSpannedText) {
            drawStyledText(canvas);
            return;
        }
        int count = getLineCount();
        CharSequence text = mText;
        for (int line = 0; line < count; line++) {
            int start = getLineStart(line);
            int end = getLineVisibleEnd(line);
            if (end <= start) {
                continue;
            }
            float x = getLineLeft(line);
            int baseline = getLineBaseline(line);
            if (isStyledLine(line)) {
                TextLine tl = obtainLine(line, start, end);
                boolean rtl = getParagraphDirection(line) == DIR_RIGHT_TO_LEFT;
                tl.draw(canvas, rtl ? x + lineExtent(line) : x, getLineTop(line), baseline,
                        getLineTop(line + 1));
                TextLine.recycle(tl);
                continue;
            }
            int[] dirs = getLineDirections(line).mDirections;
            boolean single = dirs.length == 2;
            for (int i = 0; i < dirs.length; i += 2) {
                int s = start + dirs[i];
                int e = Math.min(s + (dirs[i + 1] & RUN_LENGTH_MASK), end);
                if (s >= e) {
                    continue;
                }
                boolean rtl = (dirs[i + 1] & RUN_RTL_FLAG) != 0;
                canvas.drawTextRun(text, s, e, s, e, x, baseline, rtl, mPaint);
                if (!single) {
                    x += runWidth(s, e, rtl);
                }
            }
        }
    }

    /**
     * Draws spanned text (AOSP {@code drawText(Canvas, int, int)}): per paragraph, its
     * alignment and tab stops; per line, leading margins drawn and applied, then the line
     * through {@link TextLine}.
     */
    private void drawStyledText(Canvas canvas) {
        Spanned sp = (Spanned) mText;
        int textLength = sp.length();
        ParagraphStyle[] spans = null;
        int spanEnd = 0;
        if (mWorkPaint == null) {
            mWorkPaint = new TextPaint();
        }
        final TextPaint paint = mWorkPaint;
        paint.set(mPaint);
        Alignment paraAlign = mAlignment;
        TabStops tabStops = null;
        boolean tabStopsIsInitialized = false;
        TextLine tl = TextLine.obtain();
        int count = getLineCount();
        for (int lineNum = 0; lineNum < count; lineNum++) {
            int start = getLineStart(lineNum);
            int end = getLineVisibleEnd(lineNum);
            int ltop = getLineTop(lineNum);
            int lbottom = getLineTop(lineNum + 1);
            int lbaseline = lbottom - getLineDescent(lineNum);
            int dir = getParagraphDirection(lineNum);
            int left = 0;
            int right = mWidth;
            boolean isFirstParaLine = start == 0 || sp.charAt(start - 1) == '\n';
            // Paragraph styles apply to whole paragraphs: collect those at its start.
            if (start >= spanEnd && (lineNum == 0 || isFirstParaLine)) {
                spanEnd = sp.nextSpanTransition(start, textLength, ParagraphStyle.class);
                spans = getParagraphSpans(sp, start, spanEnd, ParagraphStyle.class);
                paraAlign = mAlignment;
                for (int n = spans.length - 1; n >= 0; n--) {
                    if (spans[n] instanceof AlignmentSpan a) {
                        paraAlign = a.getAlignment();
                        break;
                    }
                }
                tabStopsIsInitialized = false;
            }
            boolean useFirstLineMargin = isFirstParaLine;
            for (ParagraphStyle span : spans) {
                if (span instanceof LeadingMarginSpan.LeadingMarginSpan2 lms2) {
                    int startLine = getLineForOffset(sp.getSpanStart(span));
                    if (lineNum < startLine + lms2.getLeadingMarginLineCount()) {
                        useFirstLineMargin = true;
                        break;
                    }
                }
            }
            for (ParagraphStyle span : spans) {
                if (span instanceof LeadingMarginSpan margin) {
                    if (dir == DIR_RIGHT_TO_LEFT) {
                        margin.drawLeadingMargin(canvas, paint, right, dir, ltop, lbaseline,
                                lbottom, sp, start, end, isFirstParaLine, this);
                        right -= margin.getLeadingMargin(useFirstLineMargin);
                    } else {
                        margin.drawLeadingMargin(canvas, paint, left, dir, ltop, lbaseline,
                                lbottom, sp, start, end, isFirstParaLine, this);
                        left += margin.getLeadingMargin(useFirstLineMargin);
                    }
                }
            }
            if (end <= start) {
                continue;
            }
            boolean hasTab = getLineContainsTab(lineNum);
            if (hasTab && !tabStopsIsInitialized) {
                if (tabStops == null) {
                    tabStops = new TabStops(TAB_INCREMENT, spans);
                } else {
                    tabStops.reset(TAB_INCREMENT, spans);
                }
                tabStopsIsInitialized = true;
            }
            boolean rtl = dir == DIR_RIGHT_TO_LEFT;
            float x; // the leading edge
            if (paraAlign == Alignment.ALIGN_NORMAL) {
                x = rtl ? right : left;
            } else if (paraAlign == Alignment.ALIGN_LEFT) {
                x = rtl ? left + lineExtent(lineNum) : left;
            } else if (paraAlign == Alignment.ALIGN_RIGHT) {
                x = rtl ? right : right - lineExtent(lineNum);
            } else {
                float max = lineExtent(lineNum);
                if (paraAlign == Alignment.ALIGN_OPPOSITE) {
                    x = rtl ? left + max : right - max;
                } else {
                    float l = left + (float) Math.floor((right - left - max) / 2);
                    x = rtl ? l + max : l;
                }
            }
            int es = getEllipsisStart(lineNum);
            tl.set(paint, sp, start, end, dir, getLineDirections(lineNum), hasTab,
                    hasTab ? tabStops : null, es, es + getEllipsisCount(lineNum));
            tl.setHyphenEdits(getStartHyphenEdit(lineNum), getEndHyphenEdit(lineNum));
            tl.draw(canvas, x, ltop, lbaseline, lbottom);
        }
        TextLine.recycle(tl);
    }

    // ---- bidi and ellipsis helpers for the subclasses ----

    /**
     * Visual runs of {@code levels[from, to)} (the line {@code [from, to)} of a paragraph whose
     * levels start at index 0), with trailing whitespace at the paragraph level (UAX #9 L1),
     * reordered per L2.
     */
    static Directions directions(CharSequence text, int paraStart, byte[] levels, int from,
            int to, int paraLevel) {
        int n = to - from;
        if (n <= 0) {
            return (paraLevel & 1) == 0 ? DIRS_ALL_LEFT_TO_RIGHT : DIRS_ALL_RIGHT_TO_LEFT;
        }
        int trail = to;
        while (trail > from && isLineEndSpace(text.charAt(paraStart + trail - 1))
                || trail > from && text.charAt(paraStart + trail - 1) == '\n') {
            trail--;
        }
        int[] runs = new int[2 * n];
        byte[] runLevel = new byte[n];
        int count = 0;
        int i = from;
        while (i < to) {
            int level = i >= trail ? paraLevel : levels[i];
            int j = i + 1;
            while (j < to && (j >= trail ? paraLevel : levels[j]) == level) {
                j++;
            }
            runs[2 * count] = i - from;
            runs[2 * count + 1] = j - i;
            runLevel[count] = (byte) level;
            count++;
            i = j;
        }
        if (count == 1 && runLevel[0] == 0 && n > 0) {
            return DIRS_ALL_LEFT_TO_RIGHT;
        }
        // L2: from the highest level down to the lowest odd level, reverse every maximal
        // sequence of runs at that level or higher.
        int max = 0, minOdd = 63;
        for (int k = 0; k < count; k++) {
            max = Math.max(max, runLevel[k]);
            if ((runLevel[k] & 1) != 0) {
                minOdd = Math.min(minOdd, runLevel[k]);
            }
        }
        int[] order = new int[count];
        for (int k = 0; k < count; k++) {
            order[k] = k;
        }
        for (int lvl = max; lvl >= minOdd; lvl--) {
            for (int k = 0; k < count; ) {
                if (runLevel[order[k]] < lvl) {
                    k++;
                    continue;
                }
                int m = k;
                while (m < count && runLevel[order[m]] >= lvl) {
                    m++;
                }
                for (int a = k, b = m - 1; a < b; a++, b--) {
                    int t = order[a];
                    order[a] = order[b];
                    order[b] = t;
                }
                k = m;
            }
        }
        int[] dirs = new int[2 * count];
        for (int k = 0; k < count; k++) {
            int r = order[k];
            dirs[2 * k] = runs[2 * r];
            dirs[2 * k + 1] = runs[2 * r + 1] | (runLevel[r] & RUN_LEVEL_MASK) << RUN_LEVEL_SHIFT;
        }
        return new Directions(dirs);
    }

    /**
     * Where to ellipsize a line of {@code len} chars with advances {@code widths[off, off + len)}
     * that is {@code textWidth} wide, to fit {@code avail}: returns {start, count} relative to the
     * line, {0, 0} for none. START and MIDDLE apply only to single-line layouts (AOSP
     * StaticLayout.calculateEllipsis).
     */
    static int[] ellipsis(float[] widths, int off, int len, float textWidth, float avail,
            float ellipsisWidth, TextUtils.TruncateAt where, boolean singleLine,
            boolean forceEllipsis) {
        if (textWidth <= avail && !forceEllipsis) {
            return new int[] {0, 0};
        }
        int ellipsisStart = 0;
        int ellipsisCount = 0;
        if (where == TextUtils.TruncateAt.START) {
            if (singleLine) {
                float sum = 0;
                int i;
                for (i = len; i > 0; i--) {
                    float w = widths[i - 1 + off];
                    if (w + sum + ellipsisWidth > avail) {
                        while (i < len && widths[i + off] == 0.0f) {
                            i++;
                        }
                        break;
                    }
                    sum += w;
                }
                ellipsisCount = i;
            }
        } else if (where == TextUtils.TruncateAt.END || where == TextUtils.TruncateAt.MARQUEE) {
            float sum = 0;
            int i;
            for (i = 0; i < len; i++) {
                float w = widths[i + off];
                if (w + sum + ellipsisWidth > avail) {
                    break;
                }
                sum += w;
            }
            // Keep a cluster whole: its continuation chars carry no advance.
            while (i > 0 && i < len && widths[i + off] == 0.0f) {
                i--;
            }
            ellipsisStart = i;
            ellipsisCount = len - i;
            if (forceEllipsis && ellipsisCount == 0 && len > 0) {
                ellipsisStart = len - 1;
                ellipsisCount = 1;
            }
        } else if (singleLine) { // MIDDLE
            float lsum = 0, rsum = 0;
            int left, right;
            float ravail = (avail - ellipsisWidth) / 2;
            for (right = len; right > 0; right--) {
                float w = widths[right - 1 + off];
                if (w + rsum > ravail) {
                    while (right < len && widths[right + off] == 0.0f) {
                        right++;
                    }
                    break;
                }
                rsum += w;
            }
            float lavail = avail - ellipsisWidth - rsum;
            for (left = 0; left < right; left++) {
                float w = widths[left + off];
                if (w + lsum > lavail) {
                    break;
                }
                lsum += w;
            }
            ellipsisStart = left;
            ellipsisCount = right - left;
        }
        return new int[] {ellipsisStart, ellipsisCount};
    }

    /**
     * The text with each line's ellipsized range replaced: an ellipsis at its start and
     * zero-width no-break spaces after it, so offsets keep their meaning (AOSP Ellipsizer).
     */
    static class Ellipsizer implements CharSequence {
        private final CharSequence mSource;
        Layout mLayout;

        Ellipsizer(CharSequence source) {
            mSource = source;
        }

        @Override
        public int length() {
            return mSource.length();
        }

        @Override
        public char charAt(int i) {
            Layout l = mLayout;
            if (l != null) {
                int line = l.getLineForOffset(i);
                int count = l.getEllipsisCount(line);
                if (count > 0) {
                    int es = l.getLineStart(line) + l.getEllipsisStart(line);
                    if (i >= es && i < es + count) {
                        return i == es ? ELLIPSIS_NORMAL : ELLIPSIS_FILLER;
                    }
                }
            }
            return mSource.charAt(i);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            char[] c = new char[end - start];
            for (int i = start; i < end; i++) {
                c[i - start] = charAt(i);
            }
            return new String(c);
        }

        @Override
        public String toString() {
            return subSequence(0, length()).toString();
        }
    }

    /** An {@link Ellipsizer} of spanned text, keeping the spans. */
    static final class SpannedEllipsizer extends Ellipsizer implements Spanned {
        private final Spanned mSpanned;

        SpannedEllipsizer(Spanned source) {
            super(source);
            mSpanned = source;
        }

        @Override
        public <T> T[] getSpans(int start, int end, Class<T> type) {
            return mSpanned.getSpans(start, end, type);
        }

        @Override
        public int getSpanStart(Object tag) {
            return mSpanned.getSpanStart(tag);
        }

        @Override
        public int getSpanEnd(Object tag) {
            return mSpanned.getSpanEnd(tag);
        }

        @Override
        public int getSpanFlags(Object tag) {
            return mSpanned.getSpanFlags(tag);
        }

        @Override
        public int nextSpanTransition(int start, int limit, Class type) {
            return mSpanned.nextSpanTransition(start, limit, type);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            SpannableString ss = new SpannableString(super.subSequence(start, end));
            TextUtils.copySpansFrom(mSpanned, start, end, Object.class, ss, 0);
            return ss;
        }
    }

    // ---- cursor and selection paths (AOSP) ----

    /**
     * Fills in the specified Path with a representation of a cursor
     * at the specified offset.  This will often be a vertical line
     * but can be multiple discontinuous lines in text with multiple
     * directionalities.
     */
    public void getCursorPath(final int point, final Path dest, final CharSequence editingBuffer) {
        dest.reset();

        int line = getLineForOffset(point);
        int top = getLineTop(line);
        int bottom = getLineBottom(line, /* includeLineSpacing= */ false);

        float h1 = getPrimaryHorizontal(point) - 0.5f;

        int caps = TextKeyListener.getMetaState(editingBuffer, TextKeyListener.META_SHIFT_ON)
                | TextKeyListener.getMetaState(editingBuffer, TextKeyListener.META_SELECTING);
        int fn = TextKeyListener.getMetaState(editingBuffer, TextKeyListener.META_ALT_ON);
        int dist = 0;

        if (caps != 0 || fn != 0) {
            dist = (bottom - top) >> 2;

            if (fn != 0)
                top += dist;
            if (caps != 0)
                bottom -= dist;
        }

        if (h1 < 0.5f)
            h1 = 0.5f;

        dest.moveTo(h1, top);
        dest.lineTo(h1, bottom);

        if (caps == 2) {
            dest.moveTo(h1, bottom);
            dest.lineTo(h1 - dist, bottom + dist);
            dest.lineTo(h1, bottom);
            dest.lineTo(h1 + dist, bottom + dist);
        } else if (caps == 1) {
            dest.moveTo(h1, bottom);
            dest.lineTo(h1 - dist, bottom + dist);

            dest.moveTo(h1 - dist, bottom + dist - 0.5f);
            dest.lineTo(h1 + dist, bottom + dist - 0.5f);

            dest.moveTo(h1 + dist, bottom + dist);
            dest.lineTo(h1, bottom);
        }

        if (fn == 2) {
            dest.moveTo(h1, top);
            dest.lineTo(h1 - dist, top - dist);
            dest.lineTo(h1, top);
            dest.lineTo(h1 + dist, top - dist);
        } else if (fn == 1) {
            dest.moveTo(h1, top);
            dest.lineTo(h1 - dist, top - dist);

            dest.moveTo(h1 - dist, top - dist + 0.5f);
            dest.lineTo(h1 + dist, top - dist + 0.5f);

            dest.moveTo(h1 + dist, top - dist);
            dest.lineTo(h1, top);
        }
    }

    /** Adds the rectangles of {@code [start, end)} on {@code line}, one per bidi run. */
    private void addSelection(int line, int start, int end, int top, int bottom, Path dest) {
        int linestart = getLineStart(line);
        int lineend = getLineEnd(line);
        Directions dirs = getLineDirections(line);

        if (lineend > linestart && mText.charAt(lineend - 1) == '\n') {
            lineend--;
        }

        for (int i = 0; i < dirs.mDirections.length; i += 2) {
            int here = linestart + dirs.mDirections[i];
            int there = here + (dirs.mDirections[i + 1] & RUN_LENGTH_MASK);

            if (there > lineend) {
                there = lineend;
            }

            if (start <= there && end >= here) {
                int st = Math.max(start, here);
                int en = Math.min(end, there);

                if (st != en) {
                    float h1 = horizontal(line, st);
                    float h2 = horizontal(line, en);

                    float left = Math.min(h1, h2);
                    float right = Math.max(h1, h2);

                    dest.addRect(left, top, right, bottom, Path.Direction.CW);
                }
            }
        }
    }

    /**
     * Fills in the specified Path with a representation of a highlight
     * between the specified offsets.  This will often be a rectangle
     * or a potentially discontinuous set of rectangles.  If the start
     * and end are the same, the returned path is empty.
     */
    public void getSelectionPath(int start, int end, Path dest) {
        dest.reset();
        if (start == end) {
            return;
        }

        if (end < start) {
            int temp = end;
            end = start;
            start = temp;
        }

        final int startline = getLineForOffset(start);
        final int endline = getLineForOffset(end);

        int top = getLineTop(startline);
        int bottom = getLineBottom(endline, /* includeLineSpacing= */ false);

        if (startline == endline) {
            addSelection(startline, start, end, top, bottom, dest);
        } else {
            final float width = mWidth;

            addSelection(startline, start, getLineEnd(startline),
                    top, getLineBottom(startline), dest);

            if (getParagraphDirection(startline) == DIR_RIGHT_TO_LEFT) {
                dest.addRect(getLineLeft(startline), top, 0, getLineBottom(startline),
                        Path.Direction.CW);
            } else {
                dest.addRect(getLineRight(startline), top, width, getLineBottom(startline),
                        Path.Direction.CW);
            }

            for (int i = startline + 1; i < endline; i++) {
                top = getLineTop(i);
                bottom = getLineBottom(i);
                dest.addRect(0, top, width, bottom, Path.Direction.CW);
            }

            top = getLineTop(endline);
            bottom = getLineBottom(endline, /* includeLineSpacing= */ false);

            addSelection(endline, getLineStart(endline), end, top, bottom, dest);

            if (getParagraphDirection(endline) == DIR_RIGHT_TO_LEFT) {
                dest.addRect(width, top, getLineRight(endline), bottom, Path.Direction.CW);
            } else {
                dest.addRect(0, top, getLineLeft(endline), bottom, Path.Direction.CW);
            }
        }
    }

    /**
     * The bounding box of the glyphs drawn (AOSP): may reach outside the line box, as italic
     * overhangs do.
     */
    public RectF computeDrawingBoundingBox() {
        float left = 0;
        float right = 0;
        float top = 0;
        float bottom = 0;
        TextLine tl = TextLine.obtain();
        RectF rectF = new RectF();
        for (int line = 0; line < getLineCount(); ++line) {
            final int start = getLineStart(line);
            final int end = getLineVisibleEnd(line);
            final boolean hasTabs = getLineContainsTab(line);
            final Directions directions = getLineDirections(line);
            // Returned directions can actually be null
            if (directions == null) {
                continue;
            }
            final int dir = getParagraphDirection(line);
            final int es = getEllipsisStart(line);
            tl.set(mPaint, mText, start, end, dir, directions, hasTabs,
                    hasTabs ? tabStops(start, end) : null, es, es + getEllipsisCount(line));
            // As AOSP: the bounds accumulate over the lines.
            tl.metrics(null, rectF, false);

            float lineLeft = rectF.left;
            float lineRight = rectF.right;
            float lineTop = rectF.top + getLineBaseline(line);
            float lineBottom = rectF.bottom + getLineBaseline(line);
            if (getParagraphDirection(line) == Layout.DIR_RIGHT_TO_LEFT) {
                lineLeft += getWidth();
                lineRight += getWidth();
            }

            if (line == 0) {
                left = lineLeft;
                right = lineRight;
                top = lineTop;
                bottom = lineBottom;
            } else {
                left = Math.min(left, lineLeft);
                right = Math.max(right, lineRight);
                top = Math.min(top, lineTop);
                bottom = Math.max(bottom, lineBottom);
            }
        }
        TextLine.recycle(tl);
        return new RectF(left, top, right, bottom);
    }

    // Not implemented yet.
    public void fillCharacterBounds(int p0, int p1, float[] p2, int p3) {
        throw new droiduin.NotImplemented("android.text.Layout#fillCharacterBounds(int,int,float[],int)");
    }
    public android.graphics.text.LineBreakConfig getLineBreakConfig() {
        throw new droiduin.NotImplemented("android.text.Layout#getLineBreakConfig()");
    }
    public int getLineLetterSpacingUnitCount(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.text.Layout#getLineLetterSpacingUnitCount(int,boolean)");
    }
    public android.graphics.Paint.FontMetrics getMinimumFontMetrics() {
        throw new droiduin.NotImplemented("android.text.Layout#getMinimumFontMetrics()");
    }
    /**
     * The text range whose segments the strategy finds inside {@code area}: every line the area
     * overlaps vertically is walked segment by segment, each segment's box spanning the line
     * height and its offsets' horizontal positions. Returns {start, end} or null.
     */
    public int[] getRangeForRect(android.graphics.RectF p0, android.text.SegmentFinder p1, android.text.Layout.TextInclusionStrategy p2) {
        int start = -1, end = -1;
        android.graphics.RectF box = new android.graphics.RectF();
        for (int line = 0; line < getLineCount(); line++) {
            int top = getLineTop(line), bottom = getLineBottom(line);
            if (bottom <= p0.top || top >= p0.bottom) continue;
            int lineStart = getLineStart(line), lineEnd = getLineEnd(line);
            int seg = p1.previousStartBoundary(lineStart + 1);
            if (seg == SegmentFinder.DONE || seg < lineStart) seg = p1.nextStartBoundary(lineStart);
            while (seg != SegmentFinder.DONE && seg < lineEnd) {
                int segEnd = p1.nextEndBoundary(seg);
                if (segEnd == SegmentFinder.DONE) break;
                int a = seg, b = Math.min(segEnd, lineEnd);
                float x1 = getPrimaryHorizontal(a);
                float x2 = b == lineEnd ? getLineRight(line) : getPrimaryHorizontal(b);
                if (isRtlCharAt(a)) {
                    x2 = b == lineEnd ? getLineLeft(line) : x2;
                }
                box.set(Math.min(x1, x2), top, Math.max(x1, x2), bottom);
                if (p2.isSegmentInside(box, p0)) {
                    if (start < 0 || a < start) start = a;
                    if (b > end) end = b;
                }
                seg = p1.nextStartBoundary(seg);
            }
        }
        return start < 0 ? null : new int[] {start, end};
    }

    // ---- natives (ICU through Skia's prebuilt) ----

    /**
     * Line break opportunities of {@code text[start, end)}: offsets relative to {@code start},
     * the last being {@code end - start}. Returns the count, or minus the count needed when
     * {@code out} is too small.
     */

    /**
     * Bidi levels of the paragraph {@code text[start, end)} into {@code levels}; {@code dir} is
     * 0, 1, 0xFE or 0xFF (first strong, default LTR/RTL). Returns the paragraph level, -1 on
     * failure.
     */
    static native int nBidi(char[] text, int start, int end, int dir, byte[] levels);

    public enum Alignment {
        ALIGN_NORMAL, ALIGN_OPPOSITE, ALIGN_CENTER,
        /** AOSP's hidden absolute alignments (TextView's view-start/end and gravity left/right). */
        @droiduin.Internal ALIGN_LEFT,
        @droiduin.Internal ALIGN_RIGHT;
    }

    static final int TAB_INCREMENT = 20;

    /** Tab stops of a paragraph: its {@link TabStopSpan}s, then every {@code increment} px. */
    static final class TabStops {
        private float[] mStops;
        private int mNumStops;
        private float mIncrement;

        TabStops(float increment, Object[] spans) {
            reset(increment, spans);
        }

        void reset(float increment, Object[] spans) {
            mIncrement = increment;
            int ns = 0;
            if (spans != null) {
                float[] stops = mStops;
                for (Object o : spans) {
                    if (o instanceof TabStopSpan t) {
                        if (stops == null) {
                            stops = new float[10];
                        } else if (ns == stops.length) {
                            stops = java.util.Arrays.copyOf(stops, ns * 2);
                        }
                        stops[ns++] = t.getTabStop();
                    }
                }
                if (ns > 1) {
                    java.util.Arrays.sort(stops, 0, ns);
                }
                mStops = stops;
            }
            mNumStops = ns;
        }

        /** The stops (sorted), or null for none. */
        float[] stops() {
            return mNumStops == 0 ? null : java.util.Arrays.copyOf(mStops, mNumStops);
        }

        float nextTab(float h) {
            for (int i = 0; i < mNumStops; ++i) {
                if (mStops[i] > h) {
                    return mStops[i];
                }
            }
            return nextDefaultStop(h, mIncrement);
        }

        static float nextDefaultStop(float h, float inc) {
            return ((int) ((h + inc) / inc)) * inc;
        }
    }

    /** Visual runs of a line (see the class comment). */
    public static class Directions {
        final int[] mDirections;

        Directions(int[] dirs) {
            mDirections = dirs;
        }
    }

    @FunctionalInterface
    public static interface TextInclusionStrategy {
        public boolean isSegmentInside(android.graphics.RectF segmentBounds,
                android.graphics.RectF area);
    }

    /** Builds a {@link StaticLayout}. */
    public static final class Builder {
        private final StaticLayout.Builder mB;

        public Builder(CharSequence text, int start, int end, TextPaint paint, int width) {
            mB = StaticLayout.Builder.obtain(text, start, end, paint, width);
        }

        public Layout build() {
            return mB.build();
        }

        public Builder setAlignment(Alignment alignment) {
            mB.setAlignment(alignment);
            return this;
        }

        public Builder setBreakStrategy(int breakStrategy) {
            mB.setBreakStrategy(breakStrategy);
            return this;
        }

        public Builder setEllipsize(TextUtils.TruncateAt ellipsize) {
            mB.setEllipsize(ellipsize);
            return this;
        }

        public Builder setEllipsizedWidth(int ellipsizedWidth) {
            mB.setEllipsizedWidth(ellipsizedWidth);
            return this;
        }

        public Builder setFallbackLineSpacingEnabled(boolean enabled) {
            mB.setUseLineSpacingFromFallbacks(enabled);
            return this;
        }

        public Builder setFontPaddingIncluded(boolean includeFontPadding) {
            mB.setIncludePad(includeFontPadding);
            return this;
        }

        public Builder setHyphenationFrequency(int hyphenationFrequency) {
            mB.setHyphenationFrequency(hyphenationFrequency);
            return this;
        }

        public Builder setJustificationMode(int justificationMode) {
            mB.setJustificationMode(justificationMode);
            return this;
        }

        public Builder setLeftIndents(int[] leftIndents) {
            mB.mLeftIndents = leftIndents;
            return this;
        }

        public Builder setRightIndents(int[] rightIndents) {
            mB.mRightIndents = rightIndents;
            return this;
        }

        public Builder setLineBreakConfig(android.graphics.text.LineBreakConfig config) {
            return this;
        }

        public Builder setLineSpacingAmount(float spacingAmount) {
            mB.mSpacingAdd = spacingAmount;
            return this;
        }

        public Builder setLineSpacingMultiplier(float spacingMultiplier) {
            mB.mSpacingMult = spacingMultiplier;
            return this;
        }

        public Builder setMaxLines(int maxLines) {
            mB.setMaxLines(maxLines);
            return this;
        }

        public Builder setMinimumFontMetrics(Paint.FontMetrics minimumFontMetrics) {
            return this;
        }

        public Builder setShiftDrawingOffsetForStartOverhang(boolean shift) {
            mB.setShiftDrawingOffsetForStartOverhang(shift);
            return this;
        }

        public Builder setTextDirectionHeuristic(TextDirectionHeuristic textDirection) {
            mB.setTextDirection(textDirection);
            return this;
        }

        public Builder setUseBoundsForWidth(boolean useBoundsForWidth) {
            mB.setUseBoundsForWidth(useBoundsForWidth);
            return this;
        }
    }
}
