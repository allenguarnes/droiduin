/*
 * Copyright (C) 2017 The Android Open Source Project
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


// Derived from AOSP frameworks/base/core/java/android/text/PrecomputedText.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.text.LineBreakConfig;
import android.text.style.MetricAffectingSpan;

import java.util.ArrayList;
import java.util.Objects;

/**
 * Text with its paragraph boundaries and measurement parameters, as AOSP keeps it for layout
 * off the UI thread. There is no Minikin MeasuredParagraph cache here: widths, bounds and font
 * metrics are measured on demand with the params' paint (widths through {@link Layout}, so
 * metric-affecting spans count), and layouts simply read the wrapped text.
 */
public class PrecomputedText implements Spannable {
    private static final char LINE_FEED = '\n';

    /** The information required for building {@link PrecomputedText}. */
    public static final class Params {
        private final TextPaint mPaint;
        private final TextDirectionHeuristic mTextDir;
        private final int mBreakStrategy;
        private final int mHyphenationFrequency;
        private final LineBreakConfig mLineBreakConfig;

        /** A builder for creating {@link Params}. */
        public static class Builder {
            private final TextPaint mPaint;
            private TextDirectionHeuristic mTextDir = TextDirectionHeuristics.FIRSTSTRONG_LTR;
            private int mBreakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY;
            private int mHyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NORMAL;
            private LineBreakConfig mLineBreakConfig = new LineBreakConfig.Builder().build();

            public Builder(TextPaint paint) {
                mPaint = paint;
            }

            public Builder(Params params) {
                mPaint = params.mPaint;
                mTextDir = params.mTextDir;
                mBreakStrategy = params.mBreakStrategy;
                mHyphenationFrequency = params.mHyphenationFrequency;
                mLineBreakConfig = params.mLineBreakConfig;
            }

            public Builder setBreakStrategy(int strategy) {
                mBreakStrategy = strategy;
                return this;
            }

            public Builder setHyphenationFrequency(int frequency) {
                mHyphenationFrequency = frequency;
                return this;
            }

            public Builder setTextDirection(TextDirectionHeuristic textDir) {
                mTextDir = textDir;
                return this;
            }

            public Builder setLineBreakConfig(LineBreakConfig lineBreakConfig) {
                mLineBreakConfig = lineBreakConfig;
                return this;
            }

            public Params build() {
                return new Params(mPaint, mLineBreakConfig, mTextDir, mBreakStrategy,
                        mHyphenationFrequency);
            }
        }

        Params(TextPaint paint, LineBreakConfig lineBreakConfig, TextDirectionHeuristic textDir,
                int strategy, int frequency) {
            mPaint = paint;
            mTextDir = textDir;
            mBreakStrategy = strategy;
            mHyphenationFrequency = frequency;
            mLineBreakConfig = lineBreakConfig;
        }

        public TextPaint getTextPaint() {
            return mPaint;
        }

        public TextDirectionHeuristic getTextDirection() {
            return mTextDir;
        }

        public int getBreakStrategy() {
            return mBreakStrategy;
        }

        public int getHyphenationFrequency() {
            return mHyphenationFrequency;
        }

        public LineBreakConfig getLineBreakConfig() {
            return mLineBreakConfig;
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            if (!(o instanceof Params)) {
                return false;
            }
            Params param = (Params) o;
            return mBreakStrategy == param.mBreakStrategy
                    && mHyphenationFrequency == param.mHyphenationFrequency
                    && mLineBreakConfig.equals(param.mLineBreakConfig)
                    && mPaint.equalsForTextMeasurement(param.mPaint)
                    && mTextDir == param.mTextDir;
        }

        @Override
        public int hashCode() {
            return Objects.hash(mPaint.getTextSize(), mPaint.getTextScaleX(), mPaint.getTextSkewX(),
                    mPaint.getLetterSpacing(), mPaint.getFlags(), mPaint.getTextLocales(),
                    mPaint.getTypeface(), mPaint.getFontVariationSettings(), mTextDir,
                    mBreakStrategy, mHyphenationFrequency, mLineBreakConfig);
        }

        @Override
        public String toString() {
            return "{"
                + "textSize=" + mPaint.getTextSize()
                + ", textScaleX=" + mPaint.getTextScaleX()
                + ", textSkewX=" + mPaint.getTextSkewX()
                + ", letterSpacing=" + mPaint.getLetterSpacing()
                + ", textLocale=" + mPaint.getTextLocales()
                + ", typeface=" + mPaint.getTypeface()
                + ", variationSettings=" + mPaint.getFontVariationSettings()
                + ", textDir=" + mTextDir
                + ", breakStrategy=" + mBreakStrategy
                + ", hyphenationFrequency=" + mHyphenationFrequency
                + ", lineBreakStyle=" + mLineBreakConfig.getLineBreakStyle()
                + ", lineBreakWordStyle=" + mLineBreakConfig.getLineBreakWordStyle()
                + "}";
        }
    }

    private final SpannableString mText;
    private final Params mParams;
    /** Exclusive paragraph ends; each paragraph includes its line feed. */
    private final int[] mParagraphEnds;

    PrecomputedText() {
        this("", new Params.Builder(new TextPaint()).build());
    }

    private PrecomputedText(CharSequence text, Params params) {
        mText = new SpannableString(text, true /* ignoreNoCopySpan */);
        mParams = params;
        ArrayList<Integer> ends = new ArrayList<>();
        int end = text.length();
        for (int paraStart = 0, paraEnd; paraStart < end; paraStart = paraEnd) {
            paraEnd = TextUtils.indexOf(text, LINE_FEED, paraStart, end);
            paraEnd = paraEnd < 0 ? end : paraEnd + 1;
            ends.add(paraEnd);
        }
        mParagraphEnds = ends.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Create a new {@link PrecomputedText} which will pre-compute text measurement and glyph
     * positioning information.
     */
    public static PrecomputedText create(CharSequence text, Params params) {
        if (text instanceof PrecomputedText && ((PrecomputedText) text).mParams.equals(params)) {
            return (PrecomputedText) text;
        }
        return new PrecomputedText(text, params);
    }

    /** Returns the parameter used for measuring this text. */
    public Params getParams() {
        return mParams;
    }

    /** Returns the count of paragraphs. */
    public int getParagraphCount() {
        return mParagraphEnds.length;
    }

    /** Returns the paragraph start offset of the text. */
    public int getParagraphStart(int paraIndex) {
        checkParagraph(paraIndex);
        return paraIndex == 0 ? 0 : getParagraphEnd(paraIndex - 1);
    }

    /** Returns the paragraph end offset of the text. */
    public int getParagraphEnd(int paraIndex) {
        checkParagraph(paraIndex);
        return mParagraphEnds[paraIndex];
    }

    private void checkParagraph(int paraIndex) {
        if (paraIndex < 0 || paraIndex >= mParagraphEnds.length) {
            throw new IllegalArgumentException("paraIndex is out of range [0, "
                    + mParagraphEnds.length + ")");
        }
    }

    private int findParaIndex(int pos) {
        for (int i = 0; i < mParagraphEnds.length; ++i) {
            if (pos < mParagraphEnds[i]) {
                return i;
            }
        }
        throw new IndexOutOfBoundsException("pos must be less than "
                + mParagraphEnds[mParagraphEnds.length - 1] + ", gave " + pos);
    }

    /** Checks a range and that it stays within one paragraph. */
    private void checkRange(int start, int end) {
        if (start < 0 || start > mText.length()) {
            throw new IllegalArgumentException("invalid start offset");
        }
        if (end < 0 || end > mText.length()) {
            throw new IllegalArgumentException("invalid end offset");
        }
        if (start > end) {
            throw new IllegalArgumentException("start offset can not be larger than end offset");
        }
        if (start == end) {
            return;
        }
        final int paraIndex = findParaIndex(start);
        final int paraStart = getParagraphStart(paraIndex);
        final int paraEnd = getParagraphEnd(paraIndex);
        if (start < paraStart || paraEnd < end) {
            throw new IllegalArgumentException("Cannot measured across the paragraph:"
                + "para: (" + paraStart + ", " + paraEnd + "), "
                + "request: (" + start + ", " + end + ")");
        }
    }

    /** Returns text width for the given range. */
    public float getWidth(int start, int end) {
        checkRange(start, end);
        return start == end ? 0 : Layout.getDesiredWidth(mText, start, end, mParams.mPaint);
    }

    /** Retrieves the text bounding box for the given range. */
    public void getBounds(int start, int end, Rect bounds) {
        checkRange(start, end);
        Objects.requireNonNull(bounds);
        if (start == end) {
            bounds.set(0, 0, 0, 0);
            return;
        }
        mParams.mPaint.getTextBounds(mText, start, end, bounds);
    }

    /** Retrieves the text font metrics for the given range. */
    public void getFontMetricsInt(int start, int end, Paint.FontMetricsInt outMetrics) {
        checkRange(start, end);
        Objects.requireNonNull(outMetrics);
        if (start == end) {
            mParams.mPaint.getFontMetricsInt(outMetrics);
            return;
        }
        mParams.mPaint.getFontMetricsInt(mText, start, end - start, start, end - start,
                mParams.mTextDir.isRtl(mText, start, end - start), outMetrics);
    }

    /**
     * @throws IllegalArgumentException if {@link MetricAffectingSpan} is specified.
     */
    @Override
    public void setSpan(Object what, int start, int end, int flags) {
        if (what instanceof MetricAffectingSpan) {
            throw new IllegalArgumentException(
                    "MetricAffectingSpan can not be set to PrecomputedText.");
        }
        mText.setSpan(what, start, end, flags);
    }

    /**
     * @throws IllegalArgumentException if {@link MetricAffectingSpan} is specified.
     */
    @Override
    public void removeSpan(Object what) {
        if (what instanceof MetricAffectingSpan) {
            throw new IllegalArgumentException(
                    "MetricAffectingSpan can not be removed from PrecomputedText.");
        }
        mText.removeSpan(what);
    }

    @Override
    public <T> T[] getSpans(int start, int end, Class<T> type) {
        return mText.getSpans(start, end, type);
    }

    @Override
    public int getSpanStart(Object tag) {
        return mText.getSpanStart(tag);
    }

    @Override
    public int getSpanEnd(Object tag) {
        return mText.getSpanEnd(tag);
    }

    @Override
    public int getSpanFlags(Object tag) {
        return mText.getSpanFlags(tag);
    }

    @Override
    public int nextSpanTransition(int start, int limit, Class type) {
        return mText.nextSpanTransition(start, limit, type);
    }

    @Override
    public int length() {
        return mText.length();
    }

    @Override
    public char charAt(int index) {
        return mText.charAt(index);
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return PrecomputedText.create(mText.subSequence(start, end), mParams);
    }

    @Override
    public String toString() {
        return mText.toString();
    }
}
