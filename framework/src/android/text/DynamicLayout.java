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
// Derived from AOSP frameworks/base/core/java/android/text/DynamicLayout.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;
import android.graphics.text.LineBreakConfig;
import android.text.style.UpdateLayout;
import java.lang.ref.WeakReference;

/**
 * A layout of text that updates when its base {@link Spannable} changes: edits and changes of
 * {@link UpdateLayout} spans mark it stale, and the next query lays the display text out again
 * as a {@link StaticLayout}, which answers every line query.
 *
 * <p>ponytail: whole-text reflow on the first query after an edit, where AOSP reflows only the
 * paragraphs an edit touched and caches drawing per block; port the block reflow if long
 * editable texts show it.
 */
public class DynamicLayout extends Layout {
    private final CharSequence mBase;
    private final CharSequence mDisplay;
    private final StaticLayout.Builder mBuilder;
    private ChangeWatcher mWatcher;
    private StaticLayout mLayout;

    @Deprecated
    public DynamicLayout(CharSequence base, TextPaint paint, int width, Layout.Alignment align,
            float spacingmult, float spacingadd, boolean includepad) {
        this(base, base, paint, width, align, spacingmult, spacingadd, includepad);
    }

    @Deprecated
    public DynamicLayout(CharSequence base, CharSequence display, TextPaint paint, int width,
            Layout.Alignment align, float spacingmult, float spacingadd, boolean includepad) {
        this(base, display, paint, width, align, spacingmult, spacingadd, includepad, null, 0);
    }

    @Deprecated
    public DynamicLayout(CharSequence base, CharSequence display, TextPaint paint, int width,
            Layout.Alignment align, float spacingmult, float spacingadd, boolean includepad,
            TextUtils.TruncateAt ellipsize, int ellipsizedWidth) {
        this(Builder.obtain(base, paint, width).setDisplayText(display).setAlignment(align)
                .setLineSpacing(spacingadd, spacingmult).setIncludePad(includepad)
                .setEllipsize(ellipsize).setEllipsizedWidth(ellipsizedWidth));
    }

    private DynamicLayout(Builder b) {
        super(b.mEllipsize == null ? b.mDisplay : b.mDisplay instanceof Spanned sp
                ? new SpannedEllipsizer(sp) : new Ellipsizer(b.mDisplay), b.mPaint, b.mWidth,
                b.mAlignment, b.mTextDir, b.mSpacingMult, b.mSpacingAdd);
        mBase = b.mBase;
        mDisplay = b.mDisplay;
        mEllipsize = b.mEllipsize;
        mEllipsizedWidth = b.mEllipsizedWidth;
        mBreakStrategy = b.mBreakStrategy;
        mHyphenationFrequency = b.mHyphenationFrequency;
        mJustificationMode = b.mJustificationMode;
        mIncludePad = b.mIncludePad;
        mFallbackLineSpacing = b.mFallbackLineSpacing;
        mUseBoundsForWidth = b.mUseBoundsForWidth;
        mShiftDrawingOffsetForStartOverhang = b.mShiftDrawingOffsetForStartOverhang;
        mBuilder = StaticLayout.Builder.obtain(mDisplay, 0, mDisplay.length(), b.mPaint, b.mWidth)
                .setAlignment(b.mAlignment).setTextDirection(b.mTextDir)
                .setLineSpacing(b.mSpacingAdd, b.mSpacingMult).setIncludePad(b.mIncludePad)
                .setUseLineSpacingFromFallbacks(b.mFallbackLineSpacing)
                .setEllipsize(b.mEllipsize).setEllipsizedWidth(b.mEllipsizedWidth)
                .setBreakStrategy(b.mBreakStrategy)
                .setHyphenationFrequency(b.mHyphenationFrequency)
                .setJustificationMode(b.mJustificationMode)
                .setLineBreakConfig(b.mLineBreakConfig)
                .setUseBoundsForWidth(b.mUseBoundsForWidth)
                .setShiftDrawingOffsetForStartOverhang(b.mShiftDrawingOffsetForStartOverhang)
                .setMinimumFontMetrics(b.mMinimumFontMetrics);
        if (getText() instanceof Ellipsizer e) {
            e.mLayout = this;
        }
        if (mBase instanceof Spannable sp) {
            mWatcher = new ChangeWatcher(this);
            // As AOSP: one DynamicLayout follows a text; others stop.
            for (ChangeWatcher w : sp.getSpans(0, sp.length(), ChangeWatcher.class)) {
                sp.removeSpan(w);
            }
            sp.setSpan(mWatcher, 0, sp.length(), Spannable.SPAN_INCLUSIVE_INCLUSIVE
                    | (PRIORITY << Spannable.SPAN_PRIORITY_SHIFT));
        }
    }

    /** Span priority of the watcher, as AOSP: before others see the change. */
    private static final int PRIORITY = 128;

    /** The current line table: laid out again after the text changed. */
    private StaticLayout layout() {
        StaticLayout l = mLayout;
        if (l == null) {
            l = mBuilder.setText(mDisplay).build();
            mLayout = l;
        }
        return l;
    }

    @Override
    float lineExtent(int line) {
        return layout().lineExtent(line);
    }

    @Override
    public int getLineCount() {
        return layout().getLineCount();
    }

    @Override
    public int getLineTop(int line) {
        return layout().getLineTop(line);
    }

    @Override
    public int getLineDescent(int line) {
        return layout().getLineDescent(line);
    }

    @Override
    int getLineExtra(int line) {
        return layout().getLineExtra(line);
    }

    @Override
    public int getLineStart(int line) {
        return layout().getLineStart(line);
    }

    @Override
    public boolean getLineContainsTab(int line) {
        return layout().getLineContainsTab(line);
    }

    @Override
    int getStartHyphenEdit(int line) {
        return layout().getStartHyphenEdit(line);
    }

    @Override
    int getEndHyphenEdit(int line) {
        return layout().getEndHyphenEdit(line);
    }

    @Override
    public int getParagraphDirection(int line) {
        return layout().getParagraphDirection(line);
    }

    @Override
    public final Directions getLineDirections(int line) {
        return layout().getLineDirections(line);
    }

    @Override
    public int getTopPadding() {
        return layout().getTopPadding();
    }

    @Override
    public int getBottomPadding() {
        return layout().getBottomPadding();
    }

    @Override
    public int getEllipsisStart(int line) {
        return mEllipsize == null ? 0 : layout().getEllipsisStart(line);
    }

    @Override
    public int getEllipsisCount(int line) {
        return mEllipsize == null ? 0 : layout().getEllipsisCount(line);
    }

    /** Marks the line table stale; the watcher calls it as the text changes. */
    private void invalidate() {
        mLayout = null;
    }

    public static final class Builder {
        CharSequence mBase;
        CharSequence mDisplay;
        TextPaint mPaint;
        int mWidth;
        Alignment mAlignment = Alignment.ALIGN_NORMAL;
        TextDirectionHeuristic mTextDir = TextDirectionHeuristics.FIRSTSTRONG_LTR;
        float mSpacingMult = DEFAULT_LINESPACING_MULTIPLIER;
        float mSpacingAdd = DEFAULT_LINESPACING_ADDITION;
        boolean mIncludePad = true;
        boolean mFallbackLineSpacing;
        int mEllipsizedWidth;
        TextUtils.TruncateAt mEllipsize;
        int mBreakStrategy = BREAK_STRATEGY_SIMPLE;
        int mHyphenationFrequency = HYPHENATION_FREQUENCY_NONE;
        int mJustificationMode = JUSTIFICATION_MODE_NONE;
        LineBreakConfig mLineBreakConfig;
        boolean mUseBoundsForWidth;
        boolean mShiftDrawingOffsetForStartOverhang;
        Paint.FontMetrics mMinimumFontMetrics;

        Builder() {
        }

        public static Builder obtain(CharSequence base, TextPaint paint, int width) {
            Builder b = new Builder();
            b.mBase = base;
            b.mDisplay = base;
            b.mPaint = paint;
            b.mWidth = width;
            b.mEllipsizedWidth = width;
            return b;
        }

        public Builder setDisplayText(CharSequence display) {
            mDisplay = display;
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

        public Builder setBreakStrategy(int breakStrategy) {
            mBreakStrategy = breakStrategy;
            return this;
        }

        public Builder setHyphenationFrequency(int hyphenationFrequency) {
            mHyphenationFrequency = hyphenationFrequency;
            return this;
        }

        public Builder setJustificationMode(int justificationMode) {
            mJustificationMode = justificationMode;
            return this;
        }

        public Builder setLineBreakConfig(LineBreakConfig lineBreakConfig) {
            mLineBreakConfig = lineBreakConfig;
            return this;
        }

        public Builder setUseBoundsForWidth(boolean useBoundsForWidth) {
            mUseBoundsForWidth = useBoundsForWidth;
            return this;
        }

        public Builder setShiftDrawingOffsetForStartOverhang(
                boolean shiftDrawingOffsetForStartOverhang) {
            mShiftDrawingOffsetForStartOverhang = shiftDrawingOffsetForStartOverhang;
            return this;
        }

        public Builder setMinimumFontMetrics(Paint.FontMetrics minimumFontMetrics) {
            mMinimumFontMetrics = minimumFontMetrics;
            return this;
        }

        public DynamicLayout build() {
            return new DynamicLayout(this);
        }
    }

    /** Marks its layout stale on edits and layout-changing span changes. */
    private static final class ChangeWatcher implements TextWatcher, SpanWatcher, NoCopySpan {
        private final WeakReference<DynamicLayout> mLayout;

        ChangeWatcher(DynamicLayout layout) {
            mLayout = new WeakReference<>(layout);
        }

        private void invalidate(CharSequence s) {
            DynamicLayout l = mLayout.get();
            if (l != null) {
                l.invalidate();
            } else if (s instanceof Spannable sp) {
                sp.removeSpan(this);
            }
        }

        public void beforeTextChanged(CharSequence s, int where, int before, int after) {
        }

        public void onTextChanged(CharSequence s, int where, int before, int after) {
            invalidate(s);
        }

        public void afterTextChanged(Editable s) {
        }

        public void onSpanAdded(Spannable s, Object o, int start, int end) {
            if (o instanceof UpdateLayout) {
                invalidate(s);
            }
        }

        public void onSpanRemoved(Spannable s, Object o, int start, int end) {
            if (o instanceof UpdateLayout) {
                invalidate(s);
            }
        }

        public void onSpanChanged(Spannable s, Object o, int start, int end, int nstart,
                int nend) {
            if (o instanceof UpdateLayout) {
                invalidate(s);
            }
        }
    }
}
