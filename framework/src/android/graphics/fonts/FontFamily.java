package android.graphics.fonts;

/** Fonts of one family; a style request picks the closest of them. */
public final class FontFamily {
    private final Font[] mFonts;

    private FontFamily(Font[] fonts) {
        mFonts = fonts;
    }
    public android.graphics.fonts.Font getFont(int p0) {
        return mFonts[p0];
    }
    public int getSize() {
        return mFonts.length;
    }
    public static final class Builder {
        private final java.util.ArrayList<Font> mFonts = new java.util.ArrayList<>();

        public Builder(android.graphics.fonts.Font p0) {
            mFonts.add(java.util.Objects.requireNonNull(p0, "font"));
        }
        public android.graphics.fonts.FontFamily.Builder addFont(android.graphics.fonts.Font p0) {
            java.util.Objects.requireNonNull(p0, "font");
            for (Font f : mFonts) {
                if (f.getStyle().equals(p0.getStyle())) {
                    throw new IllegalArgumentException(
                            "A font with the same style already exists: " + p0.getStyle());
                }
            }
            mFonts.add(p0);
            return this;
        }
        public android.graphics.fonts.FontFamily build() {
            return new FontFamily(mFonts.toArray(new Font[0]));
        }
        public android.graphics.fonts.FontFamily buildVariableFamily() {
            throw new droiduin.NotImplemented("android.graphics.fonts.FontFamily.Builder#buildVariableFamily()");
        }
    }
}
