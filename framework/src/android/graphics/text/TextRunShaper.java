package android.graphics.text;

import android.graphics.Paint;

/** Shapes one directional run with the paint's text style; see {@link PositionedGlyphs}. */
public class TextRunShaper {
    TextRunShaper() {
    }

    /** The context range is not used for shaping (as {@code Canvas.drawTextRun} here). */
    public static PositionedGlyphs shapeTextRun(char[] text, int start, int count,
            int contextStart, int contextCount, float xOffset, float yOffset, boolean isRtl,
            Paint paint) {
        java.util.Objects.requireNonNull(text);
        java.util.Objects.requireNonNull(paint);
        if ((start | count | contextStart | contextCount | start - contextStart
                | contextStart + contextCount - start - count
                | text.length - contextStart - contextCount) < 0) {
            throw new IndexOutOfBoundsException();
        }
        return new PositionedGlyphs(paint.shapeGlyphs(text, start, count, isRtl), xOffset,
                yOffset);
    }

    public static PositionedGlyphs shapeTextRun(CharSequence text, int start, int count,
            int contextStart, int contextCount, float xOffset, float yOffset, boolean isRtl,
            Paint paint) {
        java.util.Objects.requireNonNull(text);
        if ((start | count | text.length() - start - count) < 0) {
            throw new IndexOutOfBoundsException();
        }
        char[] chars = new char[count];
        android.text.TextUtils.getChars(text, start, start + count, chars, 0);
        return shapeTextRun(chars, 0, count, 0, count, xOffset, yOffset, isRtl, paint);
    }
}
