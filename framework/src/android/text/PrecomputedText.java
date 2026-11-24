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

// Derived from AOSP frameworks/base/core/java/android/text/PrecomputedText.java @ android-15.0.0_r36 (Params)

package android.text;

/**
 * Text with its measurement precomputed. Only {@link Params} (TextView's text metrics
 * parameters) is implemented; precomputing text itself is not.
 */
public class PrecomputedText implements android.text.Spannable {
    PrecomputedText() {
    }
    public char charAt(int p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#charAt(int)");
    }
    public static android.text.PrecomputedText create(CharSequence p0, android.text.PrecomputedText.Params p1) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#create(java.lang.CharSequence,android.text.PrecomputedText.Params)");
    }
    public void getBounds(int p0, int p1, android.graphics.Rect p2) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getBounds(int,int,android.graphics.Rect)");
    }
    public void getFontMetricsInt(int p0, int p1, android.graphics.Paint.FontMetricsInt p2) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getFontMetricsInt(int,int,android.graphics.Paint.FontMetricsInt)");
    }
    public int getParagraphCount() {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getParagraphCount()");
    }
    public int getParagraphEnd(int p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getParagraphEnd(int)");
    }
    public int getParagraphStart(int p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getParagraphStart(int)");
    }
    public android.text.PrecomputedText.Params getParams() {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getParams()");
    }
    public int getSpanEnd(Object p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getSpanEnd(java.lang.Object)");
    }
    public int getSpanFlags(Object p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getSpanFlags(java.lang.Object)");
    }
    public int getSpanStart(Object p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getSpanStart(java.lang.Object)");
    }
    public <T> T[] getSpans(int p0, int p1, Class<T> p2) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getSpans(int,int,java.lang.Class)");
    }
    public float getWidth(int p0, int p1) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#getWidth(int,int)");
    }
    public int length() {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#length()");
    }
    public int nextSpanTransition(int p0, int p1, Class p2) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#nextSpanTransition(int,int,java.lang.Class)");
    }
    public void removeSpan(Object p0) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#removeSpan(java.lang.Object)");
    }
    public void setSpan(Object p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#setSpan(java.lang.Object,int,int,int)");
    }
    public CharSequence subSequence(int p0, int p1) {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#subSequence(int,int)");
    }
    public String toString() {
        throw new droiduin.NotImplemented("android.text.PrecomputedText#toString()");
    }
    /** The text measurement parameters (AOSP). */
    public static final class Params {
        private final TextPaint mPaint;
        private final TextDirectionHeuristic mTextDir;
        private final int mBreakStrategy;
        private final int mHyphenationFrequency;
        private final android.graphics.text.LineBreakConfig mLineBreakConfig;

        Params(TextPaint paint, android.graphics.text.LineBreakConfig lineBreakConfig,
                TextDirectionHeuristic textDir, int strategy, int frequency) {
            mPaint = paint;
            mTextDir = textDir;
            mBreakStrategy = strategy;
            mHyphenationFrequency = frequency;
            mLineBreakConfig = lineBreakConfig;
        }
        public int getBreakStrategy() {
            return mBreakStrategy;
        }
        public int getHyphenationFrequency() {
            return mHyphenationFrequency;
        }
        public android.graphics.text.LineBreakConfig getLineBreakConfig() {
            return mLineBreakConfig;
        }
        public android.text.TextDirectionHeuristic getTextDirection() {
            return mTextDir;
        }
        public android.text.TextPaint getTextPaint() {
            return mPaint;
        }

        @Override
        public boolean equals(Object o) {
            if (o == this) {
                return true;
            }
            if (!(o instanceof Params p)) {
                return false;
            }
            return mBreakStrategy == p.mBreakStrategy
                    && mHyphenationFrequency == p.mHyphenationFrequency
                    && mLineBreakConfig.equals(p.mLineBreakConfig)
                    && mPaint.equalsForTextMeasurement(p.mPaint) && mTextDir == p.mTextDir;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(mPaint.getTextSize(), mPaint.getTextScaleX(),
                    mPaint.getTextSkewX(), mPaint.getLetterSpacing(), mPaint.getFlags(),
                    mPaint.getTextLocales(), mPaint.getTypeface(),
                    mPaint.getFontVariationSettings(), mPaint.isElegantTextHeight(), mTextDir,
                    mBreakStrategy, mHyphenationFrequency, mLineBreakConfig);
        }

        @Override
        public String toString() {
            return "{textSize=" + mPaint.getTextSize() + ", textScaleX=" + mPaint.getTextScaleX()
                    + ", textSkewX=" + mPaint.getTextSkewX()
                    + ", letterSpacing=" + mPaint.getLetterSpacing()
                    + ", textLocale=" + mPaint.getTextLocales()
                    + ", typeface=" + mPaint.getTypeface()
                    + ", variationSettings=" + mPaint.getFontVariationSettings()
                    + ", elegantTextHeight=" + mPaint.isElegantTextHeight()
                    + ", textDir=" + mTextDir + ", breakStrategy=" + mBreakStrategy
                    + ", hyphenationFrequency=" + mHyphenationFrequency
                    + ", lineBreakStyle=" + mLineBreakConfig.getLineBreakStyle()
                    + ", lineBreakWordStyle=" + mLineBreakConfig.getLineBreakWordStyle() + "}";
        }

        public static class Builder {
            private final TextPaint mPaint;
            private TextDirectionHeuristic mTextDir = TextDirectionHeuristics.FIRSTSTRONG_LTR;
            private int mBreakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY;
            private int mHyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NORMAL;
            private android.graphics.text.LineBreakConfig mLineBreakConfig =
                    new android.graphics.text.LineBreakConfig.Builder().build();

            public Builder(android.text.TextPaint p0) {
                mPaint = p0;
            }
            public Builder(android.text.PrecomputedText.Params p0) {
                mPaint = p0.mPaint;
                mTextDir = p0.mTextDir;
                mBreakStrategy = p0.mBreakStrategy;
                mHyphenationFrequency = p0.mHyphenationFrequency;
                mLineBreakConfig = p0.mLineBreakConfig;
            }
            public android.text.PrecomputedText.Params build() {
                return new Params(mPaint, mLineBreakConfig, mTextDir, mBreakStrategy,
                        mHyphenationFrequency);
            }
            public android.text.PrecomputedText.Params.Builder setBreakStrategy(int p0) {
                mBreakStrategy = p0;
                return this;
            }
            public android.text.PrecomputedText.Params.Builder setHyphenationFrequency(int p0) {
                mHyphenationFrequency = p0;
                return this;
            }
            public android.text.PrecomputedText.Params.Builder setLineBreakConfig(android.graphics.text.LineBreakConfig p0) {
                mLineBreakConfig = p0;
                return this;
            }
            public android.text.PrecomputedText.Params.Builder setTextDirection(android.text.TextDirectionHeuristic p0) {
                mTextDir = p0;
                return this;
            }
        }
    }
}
