package android.graphics.fonts;

/** One axis of a variable font: a 4-character OpenType tag and its value. */
public final class FontVariationAxis {
    private final String mTag;
    private final float mStyleValue;

    public FontVariationAxis(String p0, float p1) {
        if (p0 == null || p0.length() != 4 || !p0.chars().allMatch(c -> c >= 0x20 && c <= 0x7e)) {
            throw new IllegalArgumentException("Illegal tag pattern: " + p0);
        }
        mTag = p0;
        mStyleValue = p1;
    }
    /**
     * Parses CSS {@code font-variation-settings} ({@code "'wght' 700, 'slnt' -10"}); null for
     * a null or empty string.
     */
    public static android.graphics.fonts.FontVariationAxis[] fromFontVariationSettings(String p0) {
        if (p0 == null || p0.isEmpty()) {
            return null;
        }
        String[] parts = p0.split(",");
        FontVariationAxis[] axes = new FontVariationAxis[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String s = parts[i].trim();
            char q = s.isEmpty() ? 0 : s.charAt(0);
            if ((q != '\'' && q != '"') || s.length() < 7 || s.charAt(5) != q) {
                throw new IllegalArgumentException("Illegal font variation settings: " + p0);
            }
            try {
                axes[i] = new FontVariationAxis(s.substring(1, 5),
                        Float.parseFloat(s.substring(6).trim()));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Illegal font variation settings: " + p0, e);
            }
        }
        return axes;
    }
    public float getStyleValue() {
        return mStyleValue;
    }
    public String getTag() {
        return mTag;
    }
    /** The axes as {@code font-variation-settings}; "" for null. */
    public static String toFontVariationSettings(android.graphics.fonts.FontVariationAxis[] p0) {
        if (p0 == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (FontVariationAxis a : p0) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(a);
        }
        return sb.toString();
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof FontVariationAxis a && a.mTag.equals(mTag)
                && Float.compare(a.mStyleValue, mStyleValue) == 0;
    }
    @Override
    public int hashCode() {
        return mTag.hashCode() * 31 + Float.hashCode(mStyleValue);
    }
    @Override
    public String toString() {
        return "'" + mTag + "' " + mStyleValue;
    }
}
