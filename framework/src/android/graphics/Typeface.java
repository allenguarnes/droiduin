package android.graphics;

/**
 * A font family at a weight and slant, backed by a Skia typeface the system font manager
 * (fontconfig) matches. Rust keeps the typefaces in a table; {@link #mId} indexes it, and one
 * Java object exists per id, so typefaces compare by identity as in Android.
 */
public class Typeface {
    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;

    private static Typeface[] sById = new Typeface[8];

    public static final Typeface DEFAULT;
    public static final Typeface DEFAULT_BOLD;
    public static final Typeface SANS_SERIF;
    public static final Typeface SERIF;
    public static final Typeface MONOSPACE;

    // Ids 0..4 are seeded by the native table in this order. No native call here: JNI FindClass
    // runs this initializer before the natives are registered.
    static {
        DEFAULT = seed(0, "sans-serif", 400, 400);
        DEFAULT_BOLD = seed(1, "sans-serif", 400, 700);
        SANS_SERIF = DEFAULT;
        SERIF = seed(2, "serif", 400, 400);
        MONOSPACE = seed(3, "monospace", 400, 400);
    }

    private static Typeface seed(int id, String family, int baseWeight, int weight) {
        return sById[id] = new Typeface(id, family, baseWeight, weight, false);
    }

    /** Index into the Rust typeface table; recorded in paint records and measure calls. */
    final int mId;
    private final String mFamily;
    private final int mBaseWeight;
    private final int mWeight;
    private final boolean mItalic;

    private Typeface(int id, String family, int baseWeight, int weight, boolean italic) {
        mId = id;
        mFamily = family;
        mBaseWeight = baseWeight;
        mWeight = weight;
        mItalic = italic;
    }

    public static Typeface create(String familyName, int style) {
        if (familyName == null) {
            return defaultFromStyle(style);
        }
        String family = familyName;
        int base = 400;
        // Android's weight-suffixed aliases of sans-serif (fonts.xml).
        int dash = familyName.lastIndexOf('-');
        if (dash > 0) {
            int w = suffixWeight(familyName.substring(dash + 1));
            if (w != 0) {
                family = familyName.substring(0, dash);
                base = w;
            }
        }
        if (family.equals("sans-serif-condensed")) {
            family = "sans-serif"; // ponytail: no condensed width until fonts are bundled
        }
        return get(family, base, styled(base, style), (style & ITALIC) != 0);
    }

    public static Typeface create(Typeface family, int style) {
        Typeface f = family == null ? DEFAULT : family;
        return get(f.mFamily, f.mBaseWeight, styled(f.mBaseWeight, style), (style & ITALIC) != 0);
    }

    public static Typeface create(Typeface family, int weight, boolean italic) {
        if (weight < 1 || weight > 1000) {
            throw new IllegalArgumentException("weight must be in [1, 1000]: " + weight);
        }
        Typeface f = family == null ? DEFAULT : family;
        return get(f.mFamily, f.mBaseWeight, weight, italic);
    }

    public static Typeface defaultFromStyle(int style) {
        return create(DEFAULT, style);
    }

    public int getStyle() {
        return (mWeight >= 600 ? BOLD : 0) | (mItalic ? ITALIC : 0);
    }

    public int getWeight() {
        return mWeight;
    }

    public final boolean isBold() {
        return mWeight >= 600;
    }

    public final boolean isItalic() {
        return mItalic;
    }

    public final String getSystemFontFamilyName() {
        return mFamily;
    }

    private static int styled(int base, int style) {
        return (style & BOLD) != 0 ? Math.min(base + 300, 1000) : base;
    }

    private static int suffixWeight(String s) {
        switch (s) {
            case "thin": return 100;
            case "light": return 300;
            case "medium": return 500;
            case "black": return 900;
            default: return 0;
        }
    }

    private static synchronized Typeface get(String family, int base, int weight, boolean italic) {
        int id = nCreate(family, weight, italic);
        if (id >= sById.length) {
            sById = java.util.Arrays.copyOf(sById, Math.max(id + 1, sById.length * 2));
        }
        Typeface t = sById[id];
        if (t == null) {
            t = new Typeface(id, family, base, weight, italic);
            sById[id] = t;
        }
        return t;
    }

    /** Matches {@code family} at {@code weight}/{@code italic}; returns its table index. */
    private static native int nCreate(String family, int weight, boolean italic);

    // Not implemented yet.
    public static android.graphics.Typeface createFromAsset(android.content.res.AssetManager p0, String p1) {
        throw new droiduin.NotImplemented("android.graphics.Typeface#createFromAsset(android.content.res.AssetManager,java.lang.String)");
    }
    public static android.graphics.Typeface createFromFile(java.io.File p0) {
        throw new droiduin.NotImplemented("android.graphics.Typeface#createFromFile(java.io.File)");
    }
    public static android.graphics.Typeface createFromFile(String p0) {
        throw new droiduin.NotImplemented("android.graphics.Typeface#createFromFile(java.lang.String)");
    }
    public static final class Builder {
        public Builder(java.io.File p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#<init>(java.io.File)");
        }
        public Builder(java.io.FileDescriptor p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#<init>(java.io.FileDescriptor)");
        }
        public Builder(String p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#<init>(java.lang.String)");
        }
        public Builder(android.content.res.AssetManager p0, String p1) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#<init>(android.content.res.AssetManager,java.lang.String)");
        }
        public android.graphics.Typeface build() {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#build()");
        }
        public android.graphics.Typeface.Builder setFallback(String p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setFallback(java.lang.String)");
        }
        public android.graphics.Typeface.Builder setFontVariationSettings(String p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setFontVariationSettings(java.lang.String)");
        }
        public android.graphics.Typeface.Builder setFontVariationSettings(android.graphics.fonts.FontVariationAxis[] p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setFontVariationSettings(android.graphics.fonts.FontVariationAxis[])");
        }
        public android.graphics.Typeface.Builder setItalic(boolean p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setItalic(boolean)");
        }
        public android.graphics.Typeface.Builder setTtcIndex(int p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setTtcIndex(int)");
        }
        public android.graphics.Typeface.Builder setWeight(int p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.Builder#setWeight(int)");
        }
    }
    public static final class CustomFallbackBuilder {
        public CustomFallbackBuilder(android.graphics.fonts.FontFamily p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#<init>(android.graphics.fonts.FontFamily)");
        }
        public android.graphics.Typeface.CustomFallbackBuilder addCustomFallback(android.graphics.fonts.FontFamily p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#addCustomFallback(android.graphics.fonts.FontFamily)");
        }
        public android.graphics.Typeface build() {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#build()");
        }
        public static int getMaxCustomFallbackCount() {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#getMaxCustomFallbackCount()");
        }
        public android.graphics.Typeface.CustomFallbackBuilder setStyle(android.graphics.fonts.FontStyle p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#setStyle(android.graphics.fonts.FontStyle)");
        }
        public android.graphics.Typeface.CustomFallbackBuilder setSystemFallback(String p0) {
            throw new droiduin.NotImplemented("android.graphics.Typeface.CustomFallbackBuilder#setSystemFallback(java.lang.String)");
        }
    }
}
