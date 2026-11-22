package android.graphics.fonts;

/** A font weight and slant. */
public final class FontStyle {
    public static final int FONT_SLANT_ITALIC = 1;
    public static final int FONT_SLANT_UPRIGHT = 0;
    public static final int FONT_WEIGHT_BLACK = 900;
    public static final int FONT_WEIGHT_BOLD = 700;
    public static final int FONT_WEIGHT_EXTRA_BOLD = 800;
    public static final int FONT_WEIGHT_EXTRA_LIGHT = 200;
    public static final int FONT_WEIGHT_LIGHT = 300;
    public static final int FONT_WEIGHT_MAX = 1000;
    public static final int FONT_WEIGHT_MEDIUM = 500;
    public static final int FONT_WEIGHT_MIN = 1;
    public static final int FONT_WEIGHT_NORMAL = 400;
    public static final int FONT_WEIGHT_SEMI_BOLD = 600;
    public static final int FONT_WEIGHT_THIN = 100;
    public static final int FONT_WEIGHT_UNSPECIFIED = -1;

    private final int mWeight;
    private final int mSlant;

    public FontStyle() {
        this(FONT_WEIGHT_NORMAL, FONT_SLANT_UPRIGHT);
    }
    public FontStyle(int p0, int p1) {
        if (p0 < FONT_WEIGHT_MIN || p0 > FONT_WEIGHT_MAX) {
            throw new IllegalArgumentException("weight value must be in [1, 1000]: " + p0);
        }
        if (p1 != FONT_SLANT_UPRIGHT && p1 != FONT_SLANT_ITALIC) {
            throw new IllegalArgumentException("Slant must be upright or italic: " + p1);
        }
        mWeight = p0;
        mSlant = p1;
    }
    public int getSlant() {
        return mSlant;
    }
    public int getWeight() {
        return mWeight;
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof FontStyle s && s.mWeight == mWeight && s.mSlant == mSlant;
    }
    @Override
    public int hashCode() {
        return mWeight * 31 + mSlant;
    }
    @Override
    public String toString() {
        return "FontStyle { weight=" + mWeight + ", slant=" + mSlant + "}";
    }
}
