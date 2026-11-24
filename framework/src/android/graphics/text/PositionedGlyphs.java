package android.graphics.text;

import android.graphics.fonts.Font;

/**
 * A shaped run from {@link TextRunShaper}: glyph ids, positions and the font of each glyph
 * (fallback fonts included), in visual order. Holds the packed array the native shaper returns
 * ({@code [n, advance, ascent, descent, nFonts, nFonts x (face id, flags), n x (glyph, font
 * index, x, y)]}, floats as bits) and reads it per call; fonts resolve on first use.
 */
public final class PositionedGlyphs {
    public static final float NO_OVERRIDE = Float.MIN_VALUE;

    private final int[] mPacked;
    private final int mGlyphs;
    private final float mXOffset;
    private final float mYOffset;

    PositionedGlyphs(int[] packed, float xOffset, float yOffset) {
        mPacked = packed;
        mGlyphs = 5 + 2 * packed[4];
        mXOffset = xOffset;
        mYOffset = yOffset;
    }

    public int glyphCount() {
        return mPacked[0];
    }

    public float getAdvance() {
        return Float.intBitsToFloat(mPacked[1]);
    }

    public float getAscent() {
        return Float.intBitsToFloat(mPacked[2]);
    }

    public float getDescent() {
        return Float.intBitsToFloat(mPacked[3]);
    }

    public float getOffsetX() {
        return mXOffset;
    }

    public float getOffsetY() {
        return mYOffset;
    }

    public int getGlyphId(int index) {
        return mPacked[glyph(index)];
    }

    public float getGlyphX(int index) {
        return Float.intBitsToFloat(mPacked[glyph(index) + 2]) + mXOffset;
    }

    public float getGlyphY(int index) {
        return Float.intBitsToFloat(mPacked[glyph(index) + 3]) + mYOffset;
    }

    public Font getFont(int index) {
        return Font.ofFace(mPacked[font(index)]);
    }

    public boolean getFakeBold(int index) {
        return (mPacked[font(index) + 1] & 1) != 0;
    }

    public boolean getFakeItalic(int index) {
        return (mPacked[font(index) + 1] & 2) != 0;
    }

    /** No variable-font weight or slant overrides are applied by shaping here. */
    public float getWeightOverride(int index) {
        glyph(index);
        return NO_OVERRIDE;
    }

    public float getItalicOverride(int index) {
        glyph(index);
        return NO_OVERRIDE;
    }

    private int glyph(int index) {
        if (index < 0 || index >= mPacked[0]) {
            throw new IllegalArgumentException(
                    "index is out of range [0, " + (mPacked[0] - 1) + "]: " + index);
        }
        return mGlyphs + 4 * index;
    }

    /** Index of the glyph's (face id, flags) pair. */
    private int font(int index) {
        return 5 + 2 * mPacked[glyph(index) + 1];
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof PositionedGlyphs g && g.mXOffset == mXOffset
                && g.mYOffset == mYOffset && java.util.Arrays.equals(g.mPacked, mPacked);
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(mPacked) * 31 + Float.hashCode(mXOffset) * 17
                + Float.hashCode(mYOffset);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("PositionedGlyphs{glyphs=[");
        for (int i = 0, n = glyphCount(); i < n; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(getGlyphId(i)).append('@').append(getGlyphX(i)).append(',')
                    .append(getGlyphY(i));
        }
        return sb.append("], advance=").append(getAdvance()).append('}').toString();
    }
}
