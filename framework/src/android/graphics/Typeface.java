package android.graphics;

/**
 * A font family at a weight and slant, backed by a Skia typeface: the bundled Roboto
 * (sans-serif, sans-serif-condensed, at any weight) and Droid Sans Mono (monospace), mapped as in
 * AOSP fonts.xml, else the system font manager (fontconfig), or font files the app loads (assets,
 * files, {@code Font}s), whose family name is {@code "\0"} and their native face ids. Each file
 * loads once per source (cached as AOSP's dynamic typeface cache). Rust keeps the typefaces in a table;
 * {@link #mId} indexes it, and one Java object exists per id, so typefaces compare by identity as
 * in Android. A typeface at other variation axes ({@link #createFromTypefaceWithVariation}, what
 * {@link Paint#setFontVariationSettings} gives a paint) is a face of its own.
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

    /** Index into the native typeface table. */
    @droiduin.Internal
    public int nativeId() {
        return mId;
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
        return mFamily.startsWith("\0") ? null : mFamily;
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
        return intern(nCreate(family, weight, italic), family, base, weight, italic);
    }

    /** The one object of native face {@code id}, created with these fields if there is none. */
    private static synchronized Typeface intern(int id, String family, int base, int weight,
            boolean italic) {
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

    /**
     * The typeface of native face {@code id} as it is (a font shaping picked, see
     * {@code Font.ofFace}): the existing object for that id, else one of its own family.
     */
    @droiduin.Internal
    public static Typeface ofFace(int id, int weight, boolean italic) {
        return intern(id, "\0" + id, weight, weight, italic);
    }

    /**
     * AOSP's hidden {@code createFromTypefaceWithVariation} (without the per-root cache flag,
     * off in Android 15): {@code family} (DEFAULT for null) with variation {@code axes} changed
     * over its own, keeping its style. Axes the font lacks are dropped; null when none remain
     * (AOSP's {@code Paint} checks {@code isSupportedAxes} first), {@code family} itself for no
     * axes. One object per derived face (AOSP makes a new one per call), which the native table
     * shares.
     */
    static Typeface createFromTypefaceWithVariation(Typeface family,
            android.graphics.fonts.FontVariationAxis[] axes) {
        final Typeface base = family == null ? DEFAULT : family;
        if (axes.length == 0) {
            return base;
        }
        final int[] tags = new int[axes.length];
        final float[] values = new float[axes.length];
        for (int i = 0; i < axes.length; i++) {
            tags[i] = tag(axes[i]);
            values[i] = axes[i].getStyleValue();
        }
        final int id = nVariation(base.mId, tags, values);
        return id < 0 ? null
                : intern(id, "\0" + id, base.mBaseWeight, base.mWeight, base.mItalic);
    }

    /** The OpenType tag of {@code axis} as an int (AOSP's hidden {@code getOpenTypeTagValue}). */
    private static int tag(android.graphics.fonts.FontVariationAxis axis) {
        final String t = axis.getTag();
        return t.charAt(0) << 24 | t.charAt(1) << 16 | t.charAt(2) << 8 | t.charAt(3);
    }

    /** Matches {@code family} at {@code weight}/{@code italic}; returns its table index. */
    private static native int nCreate(String family, int weight, boolean italic);

    /**
     * The table index of face {@code typeface} at the variation axes {@code tags}/{@code values}
     * it has (a face of its own, shared by later requests), or -1 when it has none of them.
     */
    private static native int nVariation(int typeface, int[] tags, float[] values);

    /** Loaded typefaces by source and style, as AOSP's {@code sDynamicTypefaceCache}. */
    private static final java.util.HashMap<String, Typeface> sDynamic = new java.util.HashMap<>();

    /**
     * Registers a font file as a new face ({@code weight} <= 0 and {@code italic} < 0 take the
     * font's own style) and returns it as a typeface; null if it is not a font. The file is
     * {@code source}: a {@code byte[]} or a {@code FileDescriptor} (its bytes
     * {@code [offset, offset + length)}, to the end for a negative {@code length}; the
     * descriptor's offset is left alone), or an {@code InputStream} read to its end.
     */
    @droiduin.Internal
    public static Typeface fromFont(Object source, long offset, long length, int ttcIndex,
            android.graphics.fonts.FontVariationAxis[] axes, int weight, int italic)
            throws java.io.IOException {
        int n = axes == null ? 0 : axes.length;
        int[] tags = new int[n];
        float[] values = new float[n];
        for (int i = 0; i < n; i++) {
            tags[i] = tag(axes[i]);
            values[i] = axes[i].getStyleValue();
        }
        int[] style = new int[2];
        int id = nCreateFromData(source, offset, length, ttcIndex, tags, values, weight, italic,
                style);
        return id < 0 ? null : get("\0" + id, style[0], style[0], style[1] != 0);
    }

    public static android.graphics.Typeface createFromAsset(android.content.res.AssetManager p0, String p1) {
        java.util.Objects.requireNonNull(p0, "mgr");
        java.util.Objects.requireNonNull(p1, "path");
        Typeface t = new Builder(p0, p1).build();
        if (t != null) {
            return t;
        }
        try (java.io.InputStream in = p0.open(p1)) {
            return DEFAULT;
        } catch (java.io.IOException e) {
            throw new RuntimeException("Font asset not found " + p1);
        }
    }
    public static android.graphics.Typeface createFromFile(java.io.File p0) {
        Typeface t = new Builder(p0).build();
        if (t != null) {
            return t;
        }
        if (!p0.exists()) {
            throw new RuntimeException("Font asset not found " + p0.getAbsolutePath());
        }
        return DEFAULT;
    }
    public static android.graphics.Typeface createFromFile(String p0) {
        java.util.Objects.requireNonNull(p0, "path");
        return createFromFile(new java.io.File(p0));
    }
    /** A typeface from one font file; {@link #build} returns null (or the fallback) on failure. */
    public static final class Builder {
        private final android.graphics.fonts.Font.Builder mFont;
        /** The source part of the cache key; null for a descriptor (not cached). */
        private final String mKey;
        private String mFallback;
        private int mWeight = -1;
        private int mItalic = -1;
        private int mTtcIndex;
        private android.graphics.fonts.FontVariationAxis[] mAxes;

        public Builder(java.io.File p0) {
            mFont = new android.graphics.fonts.Font.Builder(p0);
            mKey = "file:" + p0.getAbsolutePath();
        }
        public Builder(java.io.FileDescriptor p0) {
            android.os.ParcelFileDescriptor pfd;
            try {
                pfd = android.os.ParcelFileDescriptor.dup(p0);
            } catch (java.io.IOException e) {
                pfd = null;
            }
            mFont = pfd == null ? null : new android.graphics.fonts.Font.Builder(pfd);
            mKey = null;
        }
        public Builder(String p0) {
            this(new java.io.File(p0));
        }
        public Builder(android.content.res.AssetManager p0, String p1) {
            mFont = new android.graphics.fonts.Font.Builder(p0, p1);
            mKey = "asset:" + System.identityHashCode(p0) + ":" + p1;
        }
        public android.graphics.Typeface build() {
            String key = mKey == null ? null : mKey + "#" + mTtcIndex + "#" + mWeight + "#"
                    + mItalic + "#" + android.graphics.fonts.FontVariationAxis
                            .toFontVariationSettings(mAxes);
            if (key != null) {
                synchronized (sDynamic) {
                    Typeface t = sDynamic.get(key);
                    if (t != null) {
                        return t;
                    }
                }
            }
            Typeface t;
            try {
                if (mFont == null) {
                    throw new java.io.IOException("bad file descriptor");
                }
                mFont.setTtcIndex(mTtcIndex).setFontVariationSettings(mAxes).setSlant(mItalic);
                if (mWeight > 0) {
                    mFont.setWeight(mWeight);
                }
                t = mFont.build().typeface();
            } catch (java.io.IOException | IllegalArgumentException e) {
                if (mFallback == null) {
                    return null;
                }
                int w = mWeight > 0 ? mWeight : 400;
                return create(create(mFallback, NORMAL), w, mItalic == 1);
            }
            if (key != null) {
                synchronized (sDynamic) {
                    sDynamic.put(key, t);
                }
            }
            return t;
        }
        public android.graphics.Typeface.Builder setFallback(String p0) {
            mFallback = p0;
            return this;
        }
        public android.graphics.Typeface.Builder setFontVariationSettings(String p0) {
            mAxes = android.graphics.fonts.FontVariationAxis.fromFontVariationSettings(p0);
            return this;
        }
        public android.graphics.Typeface.Builder setFontVariationSettings(android.graphics.fonts.FontVariationAxis[] p0) {
            mAxes = p0 == null ? null : p0.clone();
            return this;
        }
        public android.graphics.Typeface.Builder setItalic(boolean p0) {
            mItalic = p0 ? 1 : 0;
            return this;
        }
        public android.graphics.Typeface.Builder setTtcIndex(int p0) {
            mTtcIndex = p0;
            return this;
        }
        public android.graphics.Typeface.Builder setWeight(int p0) {
            mWeight = p0;
            return this;
        }
    }
    /**
     * A typeface over a family of loaded fonts: a style picks the closest font and synthesizes
     * what it lacks. ponytail: custom fallback families are kept but not searched (missing glyphs
     * go to the system fallback); search them in shaping if an app relies on one.
     */
    public static final class CustomFallbackBuilder {
        private final android.graphics.fonts.FontFamily mFamily;
        private final java.util.ArrayList<android.graphics.fonts.FontFamily> mFallbacks =
                new java.util.ArrayList<>();
        private android.graphics.fonts.FontStyle mStyle = new android.graphics.fonts.FontStyle();

        public CustomFallbackBuilder(android.graphics.fonts.FontFamily p0) {
            mFamily = java.util.Objects.requireNonNull(p0, "family");
        }
        public android.graphics.Typeface.CustomFallbackBuilder addCustomFallback(android.graphics.fonts.FontFamily p0) {
            java.util.Objects.requireNonNull(p0, "family");
            if (mFallbacks.size() + 1 >= getMaxCustomFallbackCount()) {
                throw new IllegalArgumentException("Custom fallback limit exceeded("
                        + getMaxCustomFallbackCount() + ")");
            }
            mFallbacks.add(p0);
            return this;
        }
        public android.graphics.Typeface build() {
            StringBuilder family = new StringBuilder("\0");
            for (int i = 0; i < mFamily.getSize(); i++) {
                if (i > 0) {
                    family.append(',');
                }
                family.append(mFamily.getFont(i).typeface().mId);
            }
            int w = mStyle.getWeight();
            return get(family.toString(), w, w,
                    mStyle.getSlant() == android.graphics.fonts.FontStyle.FONT_SLANT_ITALIC);
        }
        public static int getMaxCustomFallbackCount() {
            return 64;
        }
        public android.graphics.Typeface.CustomFallbackBuilder setStyle(android.graphics.fonts.FontStyle p0) {
            mStyle = java.util.Objects.requireNonNull(p0, "style");
            return this;
        }
        public android.graphics.Typeface.CustomFallbackBuilder setSystemFallback(String p0) {
            java.util.Objects.requireNonNull(p0, "familyName");
            return this;
        }
    }

    /**
     * Registers the font file {@code source} (as {@link #fromFont}); returns the face id, -1 if
     * it is not a font, and writes {@code [weight, italic]} to {@code outStyle}. Throws the
     * stream's {@code IOException}, or one for a descriptor range it can't read.
     */
    private static native int nCreateFromData(Object source, long offset, long length,
            int ttcIndex, int[] axisTags, float[] axisValues, int weight, int italic,
            int[] outStyle) throws java.io.IOException;
}
