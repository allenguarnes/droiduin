package android.graphics.text;

import android.graphics.Paint;
import android.graphics.Rect;

/**
 * Text measured per style run: each run's advances come from its paint as one directional run
 * ({@code Paint.getTextRunAdvances}), a cluster's advance on its first char; a replacement run
 * puts its whole width on its first char. The runs' line-break settings and whether to
 * hyphenate are kept for {@link LineBreaker}; no layout is cached: {@code Canvas.drawTextRun}
 * reshapes (from its cache).
 */
public class MeasuredText {
    private final char[] mChars;
    private final float[] mWidths;
    /** Per run: its end offset and paint (null for a replacement run). */
    private final int[] mRunEnds;
    private final Paint[] mRunPaints;
    /** Each run's line break style and word style {@code << 4} ({@link LineBreaker}). */
    private final int[] mRunConfigs;
    private final boolean mComputeHyphenation;

    private MeasuredText(char[] chars, float[] widths, int[] runEnds, Paint[] runPaints,
            int[] runConfigs, boolean computeHyphenation) {
        mChars = chars;
        mWidths = widths;
        mRunEnds = runEnds;
        mRunPaints = runPaints;
        mRunConfigs = runConfigs;
        mComputeHyphenation = computeHyphenation;
    }

    float[] widths() {
        return mWidths;
    }

    int[] runEnds() {
        return mRunEnds;
    }

    /** Each run's paint, null for a replacement run. */
    Paint[] runPaints() {
        return mRunPaints;
    }

    int[] runConfigs() {
        return mRunConfigs;
    }

    boolean computesHyphenation() {
        return mComputeHyphenation;
    }

    /** The measured characters; for {@code Canvas.drawTextRun}. */
    @droiduin.Internal
    public char[] chars() {
        return mChars;
    }

    private void checkRange(int start, int end) {
        if (start < 0 || start > end || end > mChars.length) {
            throw new IllegalArgumentException(
                    "range [" + start + ", " + end + ") out of [0, " + mChars.length + "]");
        }
    }

    public float getWidth(int start, int end) {
        checkRange(start, end);
        float w = 0;
        for (int i = start; i < end; i++) {
            w += mWidths[i];
        }
        return w;
    }

    public float getCharWidthAt(int offset) {
        if (offset < 0 || offset >= mChars.length) {
            throw new IllegalArgumentException("offset out of range: " + offset);
        }
        return mWidths[offset];
    }

    /** Union of the style runs' ink bounds over {@code [start, end)}, each at its advance. */
    public void getBounds(int start, int end, Rect rect) {
        checkRange(start, end);
        java.util.Objects.requireNonNull(rect);
        rect.setEmpty();
        Rect r = new Rect();
        float x = 0;
        int runStart = 0;
        for (int k = 0; k < mRunEnds.length; k++) {
            int s = Math.max(runStart, start);
            int e = Math.min(mRunEnds[k], end);
            if (s < e && mRunPaints[k] != null) {
                mRunPaints[k].getTextBounds(mChars, s, e - s, r);
                r.offset((int) x, 0);
                rect.union(r);
            }
            if (s < e) {
                x += getWidth(s, e);
            }
            runStart = mRunEnds[k];
        }
    }

    /** The extremes of the metrics of every style run over {@code [start, end)}. */
    public void getFontMetricsInt(int start, int end, Paint.FontMetricsInt out) {
        checkRange(start, end);
        java.util.Objects.requireNonNull(out);
        boolean first = true;
        Paint.FontMetricsInt m = new Paint.FontMetricsInt();
        int runStart = 0;
        for (int k = 0; k < mRunEnds.length; k++) {
            if (Math.max(runStart, start) < Math.min(mRunEnds[k], end)
                    && mRunPaints[k] != null) {
                mRunPaints[k].getFontMetricsInt(m);
                if (first) {
                    out.top = m.top;
                    out.ascent = m.ascent;
                    out.descent = m.descent;
                    out.bottom = m.bottom;
                    out.leading = m.leading;
                    first = false;
                } else {
                    out.top = Math.min(out.top, m.top);
                    out.ascent = Math.min(out.ascent, m.ascent);
                    out.descent = Math.max(out.descent, m.descent);
                    out.bottom = Math.max(out.bottom, m.bottom);
                    out.leading = Math.max(out.leading, m.leading);
                }
            }
            runStart = mRunEnds[k];
        }
        if (first) {
            out.top = out.ascent = out.descent = out.bottom = out.leading = 0;
        }
    }

    public static final class Builder {
        public static final int HYPHENATION_MODE_FAST = 2;
        public static final int HYPHENATION_MODE_NONE = 0;
        public static final int HYPHENATION_MODE_NORMAL = 1;

        private final char[] mText;
        private final float[] mWidths;
        private int[] mRunEnds = new int[4];
        private Paint[] mRunPaints = new Paint[4];
        private int[] mRunConfigs = new int[4];
        private int mRuns;
        private boolean mComputeHyphenation;
        private int mOffset;
        private boolean mBuilt;

        public Builder(char[] text) {
            java.util.Objects.requireNonNull(text, "text cannot be null");
            mText = text;
            mWidths = new float[text.length];
        }

        /** Re-measures the text of {@code text}. */
        public Builder(MeasuredText text) {
            this(java.util.Objects.requireNonNull(text, "text cannot be null").mChars);
        }

        private void append(Paint paint, int length) {
            append(paint, null, length);
        }

        private void append(Paint paint, LineBreakConfig config, int length) {
            if (mBuilt) {
                throw new IllegalStateException("Builder can not be reused.");
            }
            if (length <= 0 || mOffset + length > mText.length) {
                throw new IllegalArgumentException("length out of range: " + length);
            }
            if (mRuns == mRunEnds.length) {
                mRunEnds = java.util.Arrays.copyOf(mRunEnds, mRuns * 2);
                mRunPaints = java.util.Arrays.copyOf(mRunPaints, mRuns * 2);
                mRunConfigs = java.util.Arrays.copyOf(mRunConfigs, mRuns * 2);
            }
            mOffset += length;
            mRunEnds[mRuns] = mOffset;
            mRunConfigs[mRuns] = LineBreakConfig.getResolvedLineBreakStyle(config)
                    | LineBreakConfig.getResolvedLineBreakWordStyle(config) << 4;
            mRunPaints[mRuns++] = paint == null ? null : new Paint(paint);
        }

        public Builder appendStyleRun(Paint paint, int length, boolean isRtl) {
            java.util.Objects.requireNonNull(paint, "paint cannot be null");
            int start = mOffset;
            append(paint, length);
            paint.getTextRunAdvances(mText, start, length, start, length, isRtl, mWidths, start);
            return this;
        }

        public Builder appendStyleRun(Paint paint, LineBreakConfig lineBreakConfig, int length,
                boolean isRtl) {
            java.util.Objects.requireNonNull(paint, "paint cannot be null");
            int start = mOffset;
            append(paint, lineBreakConfig, length);
            paint.getTextRunAdvances(mText, start, length, start, length, isRtl, mWidths, start);
            return this;
        }

        public Builder appendReplacementRun(Paint paint, int length, float width) {
            java.util.Objects.requireNonNull(paint, "paint cannot be null");
            if (width < 0) {
                throw new IllegalArgumentException("width must be non-negative");
            }
            int start = mOffset;
            append(null, length);
            mWidths[start] = width;
            return this;
        }

        @Deprecated
        public Builder setComputeHyphenation(boolean computeHyphenation) {
            mComputeHyphenation = computeHyphenation;
            return this;
        }

        public Builder setComputeHyphenation(int mode) {
            if (mode < HYPHENATION_MODE_NONE || mode > HYPHENATION_MODE_FAST) {
                throw new IllegalArgumentException("Unknown hyphenation mode: " + mode);
            }
            mComputeHyphenation = mode != HYPHENATION_MODE_NONE;
            return this;
        }

        public Builder setComputeLayout(boolean computeLayout) {
            return this;
        }

        public MeasuredText build() {
            if (mBuilt) {
                throw new IllegalStateException("Builder can not be reused.");
            }
            if (mOffset != mText.length) {
                throw new IllegalStateException("Style info has not been provided for all text.");
            }
            mBuilt = true;
            return new MeasuredText(mText, mWidths, java.util.Arrays.copyOf(mRunEnds, mRuns),
                    java.util.Arrays.copyOf(mRunPaints, mRuns),
                    java.util.Arrays.copyOf(mRunConfigs, mRuns), mComputeHyphenation);
        }
    }
}
