/*
 * Copyright (C) 2010 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/text/TextLine.java @ android-15.0.0_r36

package android.text;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Paint.FontMetricsInt;
import android.graphics.RectF;
import android.text.style.CharacterStyle;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;

/**
 * One line of styled text, measured and drawn in visual order: bidi runs, split at tabs, then at
 * {@link MetricAffectingSpan} boundaries (shaping context), then at {@link CharacterStyle}
 * boundaries (paint changes). Each piece is drawn with {@link Canvas#drawTextRun} in a work
 * paint the spans updated; {@link ReplacementSpan}s measure and draw themselves; backgrounds,
 * underlines and strike-throughs are drawn as rectangles so they join across pieces.
 *
 * <p>Instances come from a small pool ({@link #obtain}, {@link #recycle}); their paints and span
 * sets are reused, so a line without decorations allocates nothing once warm. Pieces at the
 * line's left or right edge carry {@link Paint#TEXT_RUN_FLAG_LEFT_EDGE} /
 * {@link Paint#TEXT_RUN_FLAG_RIGHT_EDGE}, so letter spacing leaves out the half spacing outside
 * the line, as in AOSP. {@link #metrics(FontMetricsInt, RectF, boolean)} also gives the line's
 * drawing bounds, from each piece's glyph bounds ({@code useBoundsForWidth} layouts).
 * A line's hyphen edits ({@link #setHyphenEdits}) apply to the pieces at its logical start
 * and end, shaped together with the text there, as AOSP's paint hyphen edits do. Justification
 * is not supported.
 */
final class TextLine {
    private static final char TAB_CHAR = '\t';

    private TextPaint mPaint;
    private CharSequence mText;
    private int mStart;
    private int mLen;
    private int mDir;
    private int[] mDirections;
    private boolean mHasTabs;
    private Layout.TabStops mTabs;
    private char[] mChars;
    private boolean mCharsValid;
    private Spanned mSpanned;
    // The ellipsized range, relative to the line; replacement and metric spans inside it are
    // ignored.
    private int mEllipsisStart;
    private int mEllipsisEnd;
    private int mStartHyphenEdit;
    private int mEndHyphenEdit;
    /**
     * The piece being handled with hyphen edits applied: {@link #mEditBuf} holds the edits'
     * text around the piece's chars, {@link #mEditPrefix} chars before them; -1 when the
     * piece has no edits.
     */
    private int mEditLen = -1;
    private int mEditPrefix;
    private int mEditStart;
    private char[] mEditBuf;

    private final TextPaint mWorkPaint = new TextPaint();
    private final TextPaint mActivePaint = new TextPaint();
    private final SpanSet<MetricAffectingSpan> mMetricAffectingSpanSpanSet =
            new SpanSet<>(MetricAffectingSpan.class);
    private final SpanSet<CharacterStyle> mCharacterStyleSpanSet =
            new SpanSet<>(CharacterStyle.class);
    private final SpanSet<ReplacementSpan> mReplacementSpanSpanSet =
            new SpanSet<>(ReplacementSpan.class);

    private final DecorationInfo mDecorationInfo = new DecorationInfo();
    /** Decorations of the active piece: the first {@link #mDecorationCount} are in use. */
    private DecorationInfo[] mDecorations = new DecorationInfo[0];
    private int mDecorationCount;

    /** Scratch for {@link #metrics(FontMetricsInt, RectF, boolean)} and a piece's bounds. */
    private RectF mTmpRectForMeasure;
    private RectF mTmpRectForPaintAPI;

    private static final TextLine[] sCached = new TextLine[3];

    /** A TextLine from the pool. */
    static TextLine obtain() {
        synchronized (sCached) {
            for (int i = sCached.length; --i >= 0;) {
                if (sCached[i] != null) {
                    TextLine tl = sCached[i];
                    sCached[i] = null;
                    return tl;
                }
            }
        }
        return new TextLine();
    }

    /** Returns {@code tl} to the pool; returns null. */
    static TextLine recycle(TextLine tl) {
        tl.mText = null;
        tl.mPaint = null;
        tl.mDirections = null;
        tl.mSpanned = null;
        tl.mTabs = null;
        tl.mMetricAffectingSpanSpanSet.recycle();
        tl.mCharacterStyleSpanSet.recycle();
        tl.mReplacementSpanSpanSet.recycle();
        synchronized (sCached) {
            for (int i = 0; i < sCached.length; ++i) {
                if (sCached[i] == null) {
                    sCached[i] = tl;
                    break;
                }
            }
        }
        return null;
    }

    /**
     * Prepares the line {@code text[start, limit)} in paragraph direction {@code dir} with the
     * visual runs {@code directions}; {@code tabStops} may be null for default stops every 20px.
     * {@code [ellipsisStart, ellipsisEnd)} is relative to the line, empty for none.
     */
    void set(TextPaint paint, CharSequence text, int start, int limit, int dir,
            Layout.Directions directions, boolean hasTabs, Layout.TabStops tabStops,
            int ellipsisStart, int ellipsisEnd) {
        mPaint = paint;
        mText = text;
        mStart = start;
        mLen = limit - start;
        mDir = dir;
        mDirections = directions.mDirections;
        mHasTabs = hasTabs;
        mSpanned = null;

        boolean hasReplacement = false;
        if (text instanceof Spanned) {
            mSpanned = (Spanned) text;
            mReplacementSpanSpanSet.init(mSpanned, start, limit);
            hasReplacement = mReplacementSpanSpanSet.numberOfSpans > 0;
        }

        mCharsValid = hasReplacement;
        if (mCharsValid) {
            if (mChars == null || mChars.length < mLen) {
                mChars = new char[Math.max(mLen, 16)];
            }
            TextUtils.getChars(text, start, limit, mChars, 0);
            // The first char of each replacement becomes U+FFFC and the rest zero-width
            // no-break spaces, which caret movement skips.
            char[] chars = mChars;
            for (int i = start, inext; i < limit; i = inext) {
                inext = mReplacementSpanSpanSet.getNextTransition(i, limit);
                if (mReplacementSpanSpanSet.hasSpansIntersecting(i, inext)
                        && (i - start >= ellipsisEnd || inext - start <= ellipsisStart)) {
                    chars[i - start] = '￼';
                    for (int j = i - start + 1, e = inext - start; j < e; ++j) {
                        chars[j] = '﻿';
                    }
                }
            }
        }
        mTabs = tabStops;
        mEllipsisStart = ellipsisStart != ellipsisEnd ? ellipsisStart : 0;
        mEllipsisEnd = ellipsisStart != ellipsisEnd ? ellipsisEnd : 0;
        mStartHyphenEdit = Paint.START_HYPHEN_EDIT_NO_EDIT;
        mEndHyphenEdit = Paint.END_HYPHEN_EDIT_NO_EDIT;
    }

    /**
     * The line's hyphen edits (AOSP sets them on the line's paint): {@code start} inserts a
     * hyphen or ZWJ before the line's first piece, {@code end} adds a hyphen after (or in place
     * of the last char of) its last.
     */
    void setHyphenEdits(int start, int end) {
        mStartHyphenEdit = start;
        mEndHyphenEdit = end;
    }

    /**
     * Fills {@link #mEditBuf} with {@code [start, end)} and the edits that apply to it (the
     * start edit at the line start, the end edit at the line end); false if none does.
     */
    private boolean applyHyphenEdits(int start, int end) {
        int startEdit = start == 0 ? mStartHyphenEdit : Paint.START_HYPHEN_EDIT_NO_EDIT;
        int endEdit = end == mLen ? mEndHyphenEdit : Paint.END_HYPHEN_EDIT_NO_EDIT;
        if (startEdit == Paint.START_HYPHEN_EDIT_NO_EDIT
                && endEdit == Paint.END_HYPHEN_EDIT_NO_EDIT) {
            return false;
        }
        String before = android.graphics.text.LineBreaker.hyphenString(startEdit,
                Paint.END_HYPHEN_EDIT_NO_EDIT);
        String after = android.graphics.text.LineBreaker.hyphenString(
                Paint.START_HYPHEN_EDIT_NO_EDIT, endEdit);
        int keep = endEdit == Paint.END_HYPHEN_EDIT_REPLACE_WITH_HYPHEN ? end - start - 1
                : end - start;
        int n = before.length() + keep + after.length();
        if (mEditBuf == null || mEditBuf.length < n) {
            mEditBuf = new char[Math.max(n, 32)];
        }
        before.getChars(0, before.length(), mEditBuf, 0);
        for (int i = 0; i < keep; i++) {
            mEditBuf[before.length() + i] = charAt(start + i);
        }
        after.getChars(0, after.length(), mEditBuf, before.length() + keep);
        mEditPrefix = before.length();
        mEditStart = start;
        mEditLen = n;
        return true;
    }

    /** The index in {@link #mEditBuf} of line offset {@code offset} (the piece end: all). */
    private int editIndex(int offset, int end) {
        return offset >= end ? mEditLen : Math.min(mEditPrefix + offset - mEditStart, mEditLen);
    }

    private char charAt(int i) {
        return mCharsValid ? mChars[i] : mText.charAt(i + mStart);
    }

    /** Whether the caret may stop before line offset {@code i} (not inside a replacement). */
    boolean isCaretStop(int i) {
        if (i <= 0 || i >= mLen) {
            return true;
        }
        char c = charAt(i);
        return !(mCharsValid && c == '﻿') && !Character.isLowSurrogate(c);
    }

    private int runCount() {
        return mDirections.length >> 1;
    }

    private int runStart(int run) {
        return mDirections[run << 1];
    }

    private int runLength(int run) {
        return mDirections[(run << 1) + 1] & Layout.RUN_LENGTH_MASK;
    }

    private boolean isRunRtl(int run) {
        return (mDirections[(run << 1) + 1] & Layout.RUN_RTL_FLAG) != 0;
    }

    /**
     * Draws the line; {@code x} is the leading margin position (the left edge for a
     * left-to-right paragraph, the right edge otherwise), {@code y} the baseline.
     */
    void draw(Canvas c, float x, int top, int y, int bottom) {
        float h = 0;
        final int runCount = runCount();
        for (int runIndex = 0; runIndex < runCount; runIndex++) {
            final int runStart = runStart(runIndex);
            if (runStart > mLen) {
                break;
            }
            final int runLimit = Math.min(runStart + runLength(runIndex), mLen);
            final boolean runIsRtl = isRunRtl(runIndex);
            final int runFlag = calculateRunFlag(runIndex, runCount, mDir);
            int segStart = runStart;
            for (int j = mHasTabs ? runStart : runLimit; j <= runLimit; j++) {
                if (j == runLimit || charAt(j) == TAB_CHAR) {
                    h += drawRun(c, segStart, j, runIsRtl, x + h, top, y, bottom,
                            runIndex != (runCount - 1) || j != mLen, runFlag);
                    if (j != runLimit) { // a tab
                        h = mDir * nextTab(h * mDir);
                    }
                    segStart = j + 1;
                }
            }
        }
    }

    /** The signed width of the line; {@code fmi} (may be null) is widened to its metrics. */
    float metrics(FontMetricsInt fmi) {
        return measure(mLen, false, fmi, null);
    }

    /**
     * The signed width of the line (AOSP {@code metrics}); {@code fmi} (may be null) is widened
     * to its metrics and {@code drawBounds} (may be null) receives its drawing bounds. With
     * {@code returnDrawWidth}, the width also covers the drawing bounds (glyphs overhanging
     * the advances, as italics do).
     */
    float metrics(FontMetricsInt fmi, RectF drawBounds, boolean returnDrawWidth) {
        if (returnDrawWidth) {
            if (drawBounds == null) {
                if (mTmpRectForMeasure == null) {
                    mTmpRectForMeasure = new RectF();
                }
                drawBounds = mTmpRectForMeasure;
            }
            drawBounds.setEmpty();
            float w = measure(mLen, false, fmi, drawBounds);
            float boundsWidth;
            if (w >= 0) {
                boundsWidth = Math.max(drawBounds.right, w) - Math.min(0, drawBounds.left);
            } else {
                boundsWidth = Math.max(drawBounds.right, 0) - Math.min(w, drawBounds.left);
            }
            if (Math.abs(w) > boundsWidth) {
                return w;
            } else {
                // bounds width is always positive but output of measure is signed width.
                // To be able to use bounds width as signed width, use the sign of the width.
                return Math.signum(w) * boundsWidth;
            }
        } else {
            return measure(mLen, false, fmi, drawBounds);
        }
    }

    /**
     * The signed offset from the leading margin to the caret before line offset
     * {@code offset}; at a bidi run boundary, {@code trailing} picks the edge of the run that
     * ends there.
     */
    float measure(int offset, boolean trailing, FontMetricsInt fmi) {
        return measure(offset, trailing, fmi, null);
    }

    /**
     * {@link #measure(int, boolean, FontMetricsInt)}, unioning the drawing bounds into
     * {@code drawBounds} (may be null).
     */
    private float measure(int offset, boolean trailing, FontMetricsInt fmi, RectF drawBounds) {
        if (offset > mLen) {
            throw new IndexOutOfBoundsException(
                    "offset(" + offset + ") should be less than line limit(" + mLen + ")");
        }
        final int target = trailing ? offset - 1 : offset;
        if (target < 0) {
            return 0;
        }
        float h = 0;
        final int runCount = runCount();
        for (int runIndex = 0; runIndex < runCount; runIndex++) {
            final int runStart = runStart(runIndex);
            if (runStart > mLen) {
                break;
            }
            final int runLimit = Math.min(runStart + runLength(runIndex), mLen);
            final boolean runIsRtl = isRunRtl(runIndex);
            final int runFlag = calculateRunFlag(runIndex, runCount, mDir);
            int segStart = runStart;
            for (int j = mHasTabs ? runStart : runLimit; j <= runLimit; j++) {
                if (j == runLimit || charAt(j) == TAB_CHAR) {
                    final boolean targetIsInThisSegment = target >= segStart && target < j;
                    final boolean sameDirection = (mDir == Layout.DIR_RIGHT_TO_LEFT) == runIsRtl;
                    if (targetIsInThisSegment && sameDirection) {
                        return h + measureRun(segStart, offset, j, runIsRtl, fmi, drawBounds, h,
                                runFlag);
                    }
                    final float segmentWidth = measureRun(segStart, j, j, runIsRtl, fmi,
                            drawBounds, h, runFlag);
                    h += sameDirection ? segmentWidth : -segmentWidth;
                    if (targetIsInThisSegment) {
                        return h + measureRun(segStart, offset, j, runIsRtl, null, null, h,
                                runFlag);
                    }
                    if (j != runLimit) { // a tab
                        if (offset == j) {
                            return h;
                        }
                        h = mDir * nextTab(h * mDir);
                        if (target == j) {
                            return h;
                        }
                    }
                    segStart = j + 1;
                }
            }
        }
        return h;
    }

    /** Draws one directional run; returns its signed width per the paragraph direction. */
    private float drawRun(Canvas c, int start, int limit, boolean runIsRtl, float x, int top,
            int y, int bottom, boolean needWidth, int runFlag) {
        if ((mDir == Layout.DIR_LEFT_TO_RIGHT) == runIsRtl) {
            float w = -measureRun(start, limit, limit, runIsRtl, null, null, 0, runFlag);
            handleRun(start, limit, limit, runIsRtl, c, x + w, top, y, bottom, null, null, false,
                    runFlag);
            return w;
        }
        return handleRun(start, limit, limit, runIsRtl, c, x, top, y, bottom, null, null,
                needWidth, runFlag);
    }

    /**
     * The signed width of {@code [start, offset)} of the run {@code [start, limit)};
     * {@code drawBounds} (may be null) receives the run's drawing bounds with the run at
     * {@code x}.
     */
    private float measureRun(int start, int offset, int limit, boolean runIsRtl,
            FontMetricsInt fmi, RectF drawBounds, float x, int runFlag) {
        if (drawBounds != null && (mDir == Layout.DIR_LEFT_TO_RIGHT) == runIsRtl) {
            float w = -measureRun(start, offset, limit, runIsRtl, null, null, 0, runFlag);
            return handleRun(start, offset, limit, runIsRtl, null, x + w, 0, 0, 0, fmi,
                    drawBounds, true, runFlag);
        }
        return handleRun(start, offset, limit, runIsRtl, null, x, 0, 0, 0, fmi, drawBounds,
                true, runFlag);
    }

    /**
     * The edge flags of bidi run {@code bidiRunIndex} of {@code bidiRunCount}: the runs are in
     * visual order, reversed for a right-to-left line.
     */
    static int calculateRunFlag(int bidiRunIndex, int bidiRunCount, int lineDirection) {
        if (bidiRunCount == 1) {
            return Paint.TEXT_RUN_FLAG_LEFT_EDGE | Paint.TEXT_RUN_FLAG_RIGHT_EDGE;
        }
        if (bidiRunIndex != 0 && bidiRunIndex != (bidiRunCount - 1)) {
            return 0;
        }
        int runFlag = 0;
        if (bidiRunIndex == 0) {
            runFlag |= lineDirection == Layout.DIR_LEFT_TO_RIGHT
                    ? Paint.TEXT_RUN_FLAG_LEFT_EDGE : Paint.TEXT_RUN_FLAG_RIGHT_EDGE;
        }
        if (bidiRunIndex == (bidiRunCount - 1)) {
            runFlag |= lineDirection == Layout.DIR_LEFT_TO_RIGHT
                    ? Paint.TEXT_RUN_FLAG_RIGHT_EDGE : Paint.TEXT_RUN_FLAG_LEFT_EDGE;
        }
        return runFlag;
    }

    /**
     * The edge flags of the piece {@code [spanStart, spanEnd)} of a run {@code [runStart,
     * runEnd)} with flags {@code runFlag}: only a piece at the run's visual left or right end
     * keeps that edge.
     */
    static int resolveRunFlagForSubSequence(int runFlag, boolean isRtlRun, int runStart,
            int runEnd, int spanStart, int spanEnd) {
        if (runFlag == 0) {
            return 0;
        }
        int localRunFlag = runFlag;
        if ((runFlag & Paint.TEXT_RUN_FLAG_LEFT_EDGE) != 0
                && (isRtlRun ? spanEnd != runEnd : spanStart != runStart)) {
            localRunFlag &= ~Paint.TEXT_RUN_FLAG_LEFT_EDGE;
        }
        if ((runFlag & Paint.TEXT_RUN_FLAG_RIGHT_EDGE) != 0
                && (isRtlRun ? spanStart != runStart : spanEnd != runEnd)) {
            localRunFlag &= ~Paint.TEXT_RUN_FLAG_RIGHT_EDGE;
        }
        return localRunFlag;
    }

    private static void expandMetricsFromPaint(FontMetricsInt fmi, TextPaint wp) {
        final int previousTop = fmi.top;
        final int previousAscent = fmi.ascent;
        final int previousDescent = fmi.descent;
        final int previousBottom = fmi.bottom;
        final int previousLeading = fmi.leading;
        wp.getFontMetricsInt(fmi);
        updateMetrics(fmi, previousTop, previousAscent, previousDescent, previousBottom,
                previousLeading);
    }

    static void updateMetrics(FontMetricsInt fmi, int previousTop, int previousAscent,
            int previousDescent, int previousBottom, int previousLeading) {
        fmi.top = Math.min(fmi.top, previousTop);
        fmi.ascent = Math.min(fmi.ascent, previousAscent);
        fmi.descent = Math.max(fmi.descent, previousDescent);
        fmi.bottom = Math.max(fmi.bottom, previousBottom);
        fmi.leading = Math.max(fmi.leading, previousLeading);
    }

    private static void drawStroke(TextPaint wp, Canvas c, int color, float position,
            float thickness, float xleft, float xright, float baseline) {
        final float strokeTop = baseline + wp.baselineShift + position;
        final int previousColor = wp.getColor();
        final Paint.Style previousStyle = wp.getStyle();
        final boolean previousAntiAlias = wp.isAntiAlias();
        wp.setStyle(Paint.Style.FILL);
        wp.setAntiAlias(true);
        wp.setColor(color);
        c.drawRect(xleft, strokeTop, xright, strokeTop + thickness, wp);
        wp.setStyle(previousStyle);
        wp.setColor(previousColor);
        wp.setAntiAlias(previousAntiAlias);
    }

    private float getRunAdvance(TextPaint wp, int start, int end, boolean runIsRtl,
            int offset, RectF drawingBounds) {
        if (mEditLen >= 0) {
            int o = editIndex(offset, end);
            if (drawingBounds != null) {
                return wp.getRunCharacterAdvance(mEditBuf, 0, mEditLen, 0, mEditLen, runIsRtl,
                        o, null, 0, drawingBounds, null);
            }
            return wp.getRunAdvance(mEditBuf, 0, mEditLen, 0, mEditLen, runIsRtl, o);
        }
        if (drawingBounds != null) {
            if (mCharsValid) {
                return wp.getRunCharacterAdvance(mChars, start, end, start, end, runIsRtl,
                        offset, null, 0, drawingBounds, null);
            }
            final int delta = mStart;
            return wp.getRunCharacterAdvance(mText, delta + start, delta + end, delta + start,
                    delta + end, runIsRtl, delta + offset, null, 0, drawingBounds, null);
        }
        if (mCharsValid) {
            return wp.getRunAdvance(mChars, start, end, start, end, runIsRtl, offset);
        }
        final int delta = mStart;
        return wp.getRunAdvance(mText, delta + start, delta + end, delta + start, delta + end,
                runIsRtl, delta + offset);
    }

    /**
     * Measures and draws {@code [start, end)} (no tabs) in {@code wp}; {@code x} is the run edge
     * closest to the leading margin. Returns the signed width per the run direction, valid if
     * {@code needWidth}; {@code offset} is where measuring stops.
     */
    private float handleText(TextPaint wp, int start, int end, boolean runIsRtl, Canvas c,
            float x, int top, int y, int bottom, FontMetricsInt fmi, RectF drawBounds,
            boolean needWidth, int offset, int numDecorations, int runFlag) {
        if (fmi != null) {
            expandMetricsFromPaint(fmi, wp);
        }
        if (end == start) {
            return 0f;
        }
        final int edges = Paint.TEXT_RUN_FLAG_LEFT_EDGE | Paint.TEXT_RUN_FLAG_RIGHT_EDGE;
        wp.setFlags(wp.getFlags() & ~edges | runFlag & edges);
        boolean edited = applyHyphenEdits(start, end);
        try {
            return handleTextPiece(wp, start, end, runIsRtl, c, x, top, y, bottom, drawBounds,
                    needWidth || edited, offset, numDecorations);
        } finally {
            mEditLen = -1;
        }
    }

    /** {@link #handleText} past the metrics and run flags, with any hyphen edits applied. */
    private float handleTextPiece(TextPaint wp, int start, int end, boolean runIsRtl, Canvas c,
            float x, int top, int y, int bottom, RectF drawBounds, boolean needWidth,
            int offset, int numDecorations) {
        float totalWidth = 0;
        if (needWidth || (c != null && (wp.bgColor != 0 || numDecorations != 0 || runIsRtl))) {
            if (drawBounds != null && mTmpRectForPaintAPI == null) {
                mTmpRectForPaintAPI = new RectF();
            }
            totalWidth = getRunAdvance(wp, start, end, runIsRtl, offset,
                    drawBounds == null ? null : mTmpRectForPaintAPI);
            if (drawBounds != null) {
                if (runIsRtl) {
                    mTmpRectForPaintAPI.offset(x - totalWidth, 0);
                } else {
                    mTmpRectForPaintAPI.offset(x, 0);
                }
                drawBounds.union(mTmpRectForPaintAPI);
            }
        }
        final float leftX, rightX;
        if (runIsRtl) {
            leftX = x - totalWidth;
            rightX = x;
        } else {
            leftX = x;
            rightX = x + totalWidth;
        }
        if (c != null) {
            if (wp.bgColor != 0) {
                int previousColor = wp.getColor();
                Paint.Style previousStyle = wp.getStyle();
                wp.setColor(wp.bgColor);
                wp.setStyle(Paint.Style.FILL);
                c.drawRect(leftX, top, rightX, bottom, wp);
                wp.setStyle(previousStyle);
                wp.setColor(previousColor);
            }
            drawTextRun(c, wp, start, end, runIsRtl, leftX, y + wp.baselineShift);
            for (int i = 0; i < numDecorations; i++) {
                final DecorationInfo info = mDecorations[i];
                final int decorationStart = Math.max(info.start, start);
                final int decorationEnd = Math.min(info.end, offset);
                float decorationStartAdvance =
                        getRunAdvance(wp, start, end, runIsRtl, decorationStart, null);
                float decorationEndAdvance =
                        getRunAdvance(wp, start, end, runIsRtl, decorationEnd, null);
                final float decorationXLeft, decorationXRight;
                if (runIsRtl) {
                    decorationXLeft = rightX - decorationEndAdvance;
                    decorationXRight = rightX - decorationStartAdvance;
                } else {
                    decorationXLeft = leftX + decorationStartAdvance;
                    decorationXRight = leftX + decorationEndAdvance;
                }
                // Both underlines are drawn when both kinds were asked for, the custom one
                // first (AOSP keeps this for compatibility).
                if (info.underlineColor != 0) {
                    drawStroke(wp, c, info.underlineColor, wp.getUnderlinePosition(),
                            info.underlineThickness, decorationXLeft, decorationXRight, y);
                }
                if (info.isUnderlineText) {
                    final float thickness = Math.max(wp.getUnderlineThickness(), 1.0f);
                    drawStroke(wp, c, wp.getColor(), wp.getUnderlinePosition(), thickness,
                            decorationXLeft, decorationXRight, y);
                }
                if (info.isStrikeThruText) {
                    final float thickness = Math.max(wp.getStrikeThruThickness(), 1.0f);
                    drawStroke(wp, c, wp.getColor(), wp.getStrikeThruPosition(), thickness,
                            decorationXLeft, decorationXRight, y);
                }
            }
        }
        return runIsRtl ? -totalWidth : totalWidth;
    }

    /** Measures and draws a replacement span; returns its signed width per the run direction. */
    private float handleReplacement(ReplacementSpan replacement, TextPaint wp, int start,
            int limit, boolean runIsRtl, Canvas c, float x, int top, int y, int bottom,
            FontMetricsInt fmi, boolean needWidth) {
        float ret = 0;
        int textStart = mStart + start;
        int textLimit = mStart + limit;
        if (needWidth || (c != null && runIsRtl)) {
            int previousTop = 0;
            int previousAscent = 0;
            int previousDescent = 0;
            int previousBottom = 0;
            int previousLeading = 0;
            boolean needUpdateMetrics = fmi != null;
            if (needUpdateMetrics) {
                previousTop = fmi.top;
                previousAscent = fmi.ascent;
                previousDescent = fmi.descent;
                previousBottom = fmi.bottom;
                previousLeading = fmi.leading;
            }
            ret = replacement.getSize(wp, mText, textStart, textLimit, fmi);
            if (needUpdateMetrics) {
                updateMetrics(fmi, previousTop, previousAscent, previousDescent, previousBottom,
                        previousLeading);
            }
        }
        if (c != null) {
            if (runIsRtl) {
                x -= ret;
            }
            replacement.draw(c, mText, textStart, textLimit, x, top, y, bottom, wp);
        }
        return runIsRtl ? -ret : ret;
    }

    /** Underline and strike-through of a piece, drawn by hand instead of by the paint. */
    private static final class DecorationInfo {
        boolean isStrikeThruText;
        boolean isUnderlineText;
        int underlineColor;
        float underlineThickness;
        int start = -1;
        int end = -1;

        boolean hasDecoration() {
            return isStrikeThruText || isUnderlineText || underlineColor != 0;
        }
    }

    /** Moves the paint's decorations into {@code info} and clears them from the paint. */
    private static void extractDecorationInfo(TextPaint paint, DecorationInfo info) {
        info.isStrikeThruText = paint.isStrikeThruText();
        if (info.isStrikeThruText) {
            paint.setStrikeThruText(false);
        }
        info.isUnderlineText = paint.isUnderlineText();
        if (info.isUnderlineText) {
            paint.setUnderlineText(false);
        }
        info.underlineColor = paint.underlineColor;
        info.underlineThickness = paint.underlineThickness;
        paint.underlineColor = 0;
        paint.underlineThickness = 0;
    }

    private void addDecoration(DecorationInfo from, int start, int end) {
        if (mDecorationCount == mDecorations.length) {
            mDecorations = java.util.Arrays.copyOf(mDecorations, mDecorationCount * 2 + 2);
        }
        DecorationInfo d = mDecorations[mDecorationCount];
        if (d == null) {
            d = mDecorations[mDecorationCount] = new DecorationInfo();
        }
        d.isStrikeThruText = from.isStrikeThruText;
        d.isUnderlineText = from.isUnderlineText;
        d.underlineColor = from.underlineColor;
        d.underlineThickness = from.underlineThickness;
        d.start = start;
        d.end = end;
        mDecorationCount++;
    }

    /**
     * Measures and draws the directional run {@code [start, limit)} (no tabs) up to
     * {@code measureLimit}; returns the signed width per the run direction, valid if
     * {@code needWidth}.
     */
    private float handleRun(int start, int measureLimit, int limit, boolean runIsRtl, Canvas c,
            float x, int top, int y, int bottom, FontMetricsInt fmi, RectF drawBounds,
            boolean needWidth, int runFlag) {
        if (measureLimit < start || measureLimit > limit) {
            throw new IndexOutOfBoundsException("measureLimit (" + measureLimit + ") is out of "
                    + "start (" + start + ") and limit (" + limit + ") bounds");
        }
        // An empty line still takes the paint's metrics.
        if (start == measureLimit) {
            final TextPaint wp = mWorkPaint;
            wp.set(mPaint);
            if (fmi != null) {
                expandMetricsFromPaint(fmi, wp);
            }
            if (drawBounds != null) {
                if (fmi == null) {
                    FontMetricsInt tmpFmi = new FontMetricsInt();
                    expandMetricsFromPaint(tmpFmi, wp);
                    fmi = tmpFmi;
                }
                drawBounds.union(0f, fmi.top, 0f, fmi.bottom);
            }
            return 0f;
        }

        final boolean needsSpanMeasurement;
        if (mSpanned == null) {
            needsSpanMeasurement = false;
        } else {
            mMetricAffectingSpanSpanSet.init(mSpanned, mStart + start, mStart + limit);
            mCharacterStyleSpanSet.init(mSpanned, mStart + start, mStart + limit);
            needsSpanMeasurement = mMetricAffectingSpanSpanSet.numberOfSpans != 0
                    || mCharacterStyleSpanSet.numberOfSpans != 0;
        }
        if (!needsSpanMeasurement) {
            final TextPaint wp = mWorkPaint;
            wp.set(mPaint);
            return handleText(wp, start, limit, runIsRtl, c, x, top, y, bottom, fmi, drawBounds,
                    needWidth, measureLimit, 0, runFlag);
        }

        // Shaping takes context up to metric boundaries, while drawing changes paint at
        // character style boundaries: iterate metric runs, and within each the style runs.
        final float originalX = x;
        for (int i = start, inext; i < measureLimit; i = inext) {
            final TextPaint wp = mWorkPaint;
            wp.set(mPaint);
            inext = mMetricAffectingSpanSpanSet.getNextTransition(mStart + i, mStart + limit)
                    - mStart;
            int mlimit = Math.min(inext, measureLimit);
            ReplacementSpan replacement = null;
            for (int j = 0; j < mMetricAffectingSpanSpanSet.numberOfSpans; j++) {
                // Span and piece are both non-empty, hence >= and <=.
                if ((mMetricAffectingSpanSpanSet.spanStarts[j] >= mStart + mlimit)
                        || (mMetricAffectingSpanSpanSet.spanEnds[j] <= mStart + i)) {
                    continue;
                }
                boolean insideEllipsis =
                        mStart + mEllipsisStart <= mMetricAffectingSpanSpanSet.spanStarts[j]
                        && mMetricAffectingSpanSpanSet.spanEnds[j] <= mStart + mEllipsisEnd;
                final MetricAffectingSpan span = mMetricAffectingSpanSpanSet.spans[j];
                if (span instanceof ReplacementSpan) {
                    replacement = !insideEllipsis ? (ReplacementSpan) span : null;
                } else {
                    // A replacement may use the draw state, so it is applied in full.
                    span.updateDrawState(wp);
                }
            }
            if (replacement != null) {
                x += handleReplacement(replacement, wp, i, mlimit, runIsRtl, c, x, top, y,
                        bottom, fmi, needWidth || mlimit < measureLimit);
                continue;
            }

            final TextPaint activePaint = mActivePaint;
            activePaint.set(mPaint);
            int activeStart = i;
            int activeEnd = mlimit;
            final DecorationInfo decorationInfo = mDecorationInfo;
            mDecorationCount = 0;
            for (int j = i, jnext; j < mlimit; j = jnext) {
                jnext = mCharacterStyleSpanSet.getNextTransition(mStart + j, mStart + inext)
                        - mStart;
                final int offset = Math.min(jnext, mlimit);
                wp.set(mPaint);
                for (int k = 0; k < mCharacterStyleSpanSet.numberOfSpans; k++) {
                    if ((mCharacterStyleSpanSet.spanStarts[k] >= mStart + offset)
                            || (mCharacterStyleSpanSet.spanEnds[k] <= mStart + j)) {
                        continue;
                    }
                    mCharacterStyleSpanSet.spans[k].updateDrawState(wp);
                }
                extractDecorationInfo(wp, decorationInfo);
                if (j == i) {
                    // The first piece: keep its paint to compare with the next.
                    activePaint.set(wp);
                } else if (!equalAttributes(wp, activePaint)) {
                    // A different style: flush the active piece and start a new one.
                    x += handleText(activePaint, activeStart, activeEnd, runIsRtl, c, x, top, y,
                            bottom, fmi, drawBounds, needWidth || activeEnd < measureLimit,
                            Math.min(activeEnd, mlimit), mDecorationCount,
                            resolveRunFlagForSubSequence(runFlag, runIsRtl, start, measureLimit,
                                    activeStart, activeEnd));
                    activeStart = j;
                    activePaint.set(wp);
                    mDecorationCount = 0;
                }
                activeEnd = jnext;
                if (decorationInfo.hasDecoration()) {
                    addDecoration(decorationInfo, j, jnext);
                }
            }
            x += handleText(activePaint, activeStart, activeEnd, runIsRtl, c, x, top, y, bottom,
                    fmi, drawBounds, needWidth || activeEnd < measureLimit,
                    Math.min(activeEnd, mlimit),
                    mDecorationCount, resolveRunFlagForSubSequence(runFlag, runIsRtl, start,
                            measureLimit, activeStart, activeEnd));
        }
        return x - originalX;
    }

    private void drawTextRun(Canvas c, TextPaint wp, int start, int end, boolean runIsRtl,
            float x, int y) {
        if (mEditLen >= 0) {
            c.drawTextRun(mEditBuf, 0, mEditLen, 0, mEditLen, x, y, runIsRtl, wp);
        } else if (mCharsValid) {
            c.drawTextRun(mChars, start, end - start, start, end - start, x, y, runIsRtl, wp);
        } else {
            int delta = mStart;
            c.drawTextRun(mText, delta + start, delta + end, delta + start, delta + end, x, y,
                    runIsRtl, wp);
        }
    }

    /** The (unsigned) tab stop after {@code h}, measured from the leading margin. */
    float nextTab(float h) {
        if (mTabs != null) {
            return mTabs.nextTab(h);
        }
        return Layout.TabStops.nextDefaultStop(h, Layout.TAB_INCREMENT);
    }

    private static boolean equalAttributes(TextPaint lp, TextPaint rp) {
        return lp.getColorFilter() == rp.getColorFilter()
                && lp.getShader() == rp.getShader()
                && lp.getTypeface() == rp.getTypeface()
                && TextUtils.equals(lp.getFontFeatureSettings(), rp.getFontFeatureSettings())
                && lp.getFlags() == rp.getFlags()
                && lp.getStyle() == rp.getStyle()
                && lp.getColor() == rp.getColor()
                && lp.getStrokeWidth() == rp.getStrokeWidth()
                && lp.getStrokeMiter() == rp.getStrokeMiter()
                && lp.getStrokeCap() == rp.getStrokeCap()
                && lp.getStrokeJoin() == rp.getStrokeJoin()
                && lp.getTextAlign() == rp.getTextAlign()
                && lp.getTextSize() == rp.getTextSize()
                && lp.getTextScaleX() == rp.getTextScaleX()
                && lp.getTextSkewX() == rp.getTextSkewX()
                && lp.getLetterSpacing() == rp.getLetterSpacing()
                && lp.getBlendMode() == rp.getBlendMode()
                && lp.bgColor == rp.bgColor
                && lp.baselineShift == rp.baselineShift
                && lp.linkColor == rp.linkColor
                && lp.drawableState == rp.drawableState
                && lp.density == rp.density
                && lp.underlineColor == rp.underlineColor
                && lp.underlineThickness == rp.underlineThickness;
    }
}
