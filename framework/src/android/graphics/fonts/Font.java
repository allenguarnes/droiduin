package android.graphics.fonts;

/**
 * One font file (or collection face) at a style, registered with the native typeface table
 * when built; its {@link #typeface} is what families and {@code Typeface} build on.
 *
 * <p>Fonts that text shaping picked ({@code PositionedGlyphs.getFont}) come from
 * {@link #ofFace}: one object per native face, with the system file (or, for fonts loaded from
 * memory, the bytes read on first {@link #getBuffer}).
 *
 * <p>Font bytes live once, in the native face (Skia's copy); this object keeps only the file
 * it came from, if any.
 */
public final class Font {
    /** {@link #ofFace} results by native face id. */
    private static Font[] sFaces = new Font[16];

    /** {@link #getBuffer}'s buffer once made. */
    private java.nio.ByteBuffer mBuffer;
    private final java.io.File mFile;
    private final FontStyle mStyle;
    private final int mTtcIndex;
    private final FontVariationAxis[] mAxes;
    private final android.graphics.Typeface mTypeface;
    /** The language tags of the system fallback family this font belongs to, or null. */
    private final String mLocales;

    private Font(java.io.File file, FontStyle style, int ttcIndex,
            FontVariationAxis[] axes, android.graphics.Typeface typeface) {
        this(file, style, ttcIndex, axes, typeface, null);
    }

    private Font(java.io.File file, FontStyle style, int ttcIndex,
            FontVariationAxis[] axes, android.graphics.Typeface typeface, String locales) {
        mLocales = locales;
        mFile = file;
        mStyle = style;
        mTtcIndex = ttcIndex;
        mAxes = axes == null || axes.length == 0 ? null : axes;
        mTypeface = typeface;
    }

    /** The font of native face {@code id} (a font shaping used); null for an unknown id. */
    @droiduin.Internal
    public static synchronized Font ofFace(int id) {
        if (id < sFaces.length && sFaces[id] != null) {
            return sFaces[id];
        }
        int[] info = nInfo(id);
        if (info == null) {
            return null;
        }
        int n = info[3];
        FontVariationAxis[] axes = new FontVariationAxis[n];
        for (int i = 0; i < n; i++) {
            int tag = info[4 + 2 * i];
            String t = new String(new char[] {(char) (tag >>> 24), (char) (tag >>> 16 & 0xff),
                    (char) (tag >>> 8 & 0xff), (char) (tag & 0xff)});
            axes[i] = new FontVariationAxis(t, Float.intBitsToFloat(info[5 + 2 * i]));
        }
        boolean italic = info[1] != 0;
        String path = nFile(id);
        Font f = new Font(path == null ? null : new java.io.File(path),
                new FontStyle(info[0], italic ? FontStyle.FONT_SLANT_ITALIC
                        : FontStyle.FONT_SLANT_UPRIGHT),
                info[2], axes, android.graphics.Typeface.ofFace(id, info[0], italic));
        if (id >= sFaces.length) {
            sFaces = java.util.Arrays.copyOf(sFaces, Math.max(id + 1, sFaces.length * 2));
        }
        sFaces[id] = f;
        return f;
    }

    /** This font as a member of a fallback family for language tags {@code locales}. */
    Font withLocales(String locales) {
        return new Font(mFile, mStyle, mTtcIndex, mAxes, mTypeface, locales);
    }

    private static native int[] nInfo(int id);
    private static native String nFile(int id);
    private static native byte[] nData(int id);

    /** This font alone, at its own style. */
    @droiduin.Internal
    public android.graphics.Typeface typeface() {
        return mTypeface;
    }
    public android.graphics.fonts.FontVariationAxis[] getAxes() {
        return mAxes == null ? null : mAxes.clone();
    }
    /** The font file: the file mapped read-only, else the native face's bytes. */
    public java.nio.ByteBuffer getBuffer() {
        java.nio.ByteBuffer b;
        synchronized (this) {
            b = mBuffer;
            if (b == null) {
                b = mBuffer = buffer();
            }
        }
        return b.duplicate();
    }

    private java.nio.ByteBuffer buffer() {
        if (mFile != null) {
            try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(
                    mFile.toPath())) {
                return ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, ch.size());
            } catch (java.io.IOException e) {
                // Fall back to the bytes Skia holds.
            }
        }
        return java.nio.ByteBuffer.wrap(faceBytes()).asReadOnlyBuffer();
    }

    /** The native face's font file bytes (empty if it has none). */
    private byte[] faceBytes() {
        byte[] data = nData(mTypeface.nativeId());
        return data == null ? new byte[0] : data;
    }
    public java.io.File getFile() {
        return mFile;
    }
    /**
     * The advance of glyph {@code glyphId} at the paint's text size, scale X, skew, fake bold,
     * hinting and other font flags (the paint's typeface and variation settings ignored), and
     * its ink bounds into {@code outBoundingBox} when not null.
     */
    public float getGlyphBounds(int glyphId, android.graphics.Paint paint,
            android.graphics.RectF outBoundingBox) {
        return nGlyphBounds(mTypeface.nativeId(), glyphId, paint.getTextSize(),
                paint.getTextScaleX(), paint.getTextSkewX(), fontFlags(paint), outBoundingBox);
    }
    public android.os.LocaleList getLocaleList() {
        return android.os.LocaleList.forLanguageTags(mLocales);
    }
    /**
     * The metrics of this font at the paint's font settings (its typeface ignored) into
     * {@code outMetrics} when not null.
     */
    public void getMetrics(android.graphics.Paint paint,
            android.graphics.Paint.FontMetrics outMetrics) {
        nMetrics(mTypeface.nativeId(), paint.getTextSize(), paint.getTextScaleX(),
                paint.getTextSkewX(), fontFlags(paint), outMetrics);
    }

    /** The paint's flags as its font sees them: hinting off measures as linear text. */
    private static int fontFlags(android.graphics.Paint paint) {
        int flags = paint.getFlags();
        return paint.getHinting() == android.graphics.Paint.HINTING_OFF
                ? flags | android.graphics.Paint.LINEAR_TEXT_FLAG : flags;
    }

    private static native float nGlyphBounds(int face, int glyph, float size, float scaleX,
            float skewX, int flags, android.graphics.RectF out);
    private static native void nMetrics(int face, float size, float scaleX, float skewX,
            int flags, android.graphics.Paint.FontMetrics out);
    /** Equal for fonts of the same file; else the native face's id. */
    public int getSourceIdentifier() {
        return mFile != null ? mFile.getPath().hashCode() : mTypeface.nativeId();
    }
    public android.graphics.fonts.FontStyle getStyle() {
        return mStyle;
    }
    public int getTtcIndex() {
        return mTtcIndex;
    }
    /** As AOSP: the same font data, collection index, style and axes. */
    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (!(o instanceof Font f) || mTtcIndex != f.mTtcIndex || !mStyle.equals(f.mStyle)
                || !java.util.Arrays.equals(mAxes, f.mAxes)
                || !java.util.Objects.equals(mLocales, f.mLocales)) {
            return false;
        }
        if (mTypeface == f.mTypeface || mFile != null && mFile.equals(f.mFile)) {
            return true;
        }
        return getBuffer().equals(f.getBuffer());
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mStyle, mTtcIndex, java.util.Arrays.hashCode(mAxes),
                mLocales);
    }

    @Override
    public String toString() {
        return "Font {path=" + mFile + ", style=" + mStyle + ", ttcIndex=" + mTtcIndex
                + ", axes=" + FontVariationAxis.toFontVariationSettings(mAxes)
                + (mLocales == null ? "" : ", localeList=" + mLocales) + "}";
    }

    /** Reads its source when built; a failed read surfaces as {@link #build}'s IOException. */
    public static final class Builder {
        /**
         * The font file, as {@code Typeface.fromFont} reads it: a {@code byte[]}, a
         * {@code FileDescriptor} range or an {@code InputStream} (read natively, never copied
         * into a Java array).
         */
        private interface Source {
            android.graphics.Typeface load(int ttcIndex, FontVariationAxis[] axes, int weight,
                    int slant) throws java.io.IOException;
        }

        private final Source mSource;
        private final java.io.File mFile;
        private int mWeight = FontStyle.FONT_WEIGHT_UNSPECIFIED;
        private int mSlant = -1;
        private int mTtcIndex;
        private FontVariationAxis[] mAxes;

        private Builder(Source source, java.io.File file) {
            mSource = source;
            mFile = file;
        }
        public Builder(java.nio.ByteBuffer p0) {
            this(bytes(p0), null);
        }
        public Builder(java.io.File p0) {
            this((ttc, axes, weight, slant) -> {
                try (java.io.FileInputStream in = new java.io.FileInputStream(p0)) {
                    return android.graphics.Typeface.fromFont(in.getFD(), 0, -1, ttc, axes,
                            weight, slant);
                }
            }, p0);
        }
        public Builder(android.os.ParcelFileDescriptor p0) {
            this(p0, 0, -1);
        }
        public Builder(android.os.ParcelFileDescriptor p0, long p1, long p2) {
            this((ttc, axes, weight, slant) -> android.graphics.Typeface.fromFont(
                    p0.getFileDescriptor(), p1, p2, ttc, axes, weight, slant), null);
        }
        public Builder(android.content.res.AssetManager p0, String p1) {
            this((ttc, axes, weight, slant) -> {
                try (java.io.InputStream in = p0.open(p1)) {
                    return android.graphics.Typeface.fromFont(in, 0, -1, ttc, axes, weight,
                            slant);
                }
            }, null);
        }
        public Builder(android.content.res.Resources p0, int p1) {
            this((ttc, axes, weight, slant) -> {
                try (java.io.InputStream in = p0.openRawResource(p1)) {
                    return android.graphics.Typeface.fromFont(in, 0, -1, ttc, axes, weight,
                            slant);
                } catch (android.content.res.Resources.NotFoundException e) {
                    throw new java.io.IOException(e);
                }
            }, null);
        }
        public Builder(android.graphics.fonts.Font p0) {
            this(bytes(p0.faceBytes()), p0.mFile);
            mWeight = p0.mStyle.getWeight();
            mSlant = p0.mStyle.getSlant();
            mTtcIndex = p0.mTtcIndex;
            mAxes = p0.mAxes;
        }

        private static Source bytes(java.nio.ByteBuffer buffer) {
            java.nio.ByteBuffer b = buffer.duplicate();
            byte[] data = new byte[b.remaining()];
            b.get(data);
            return bytes(data);
        }

        private static Source bytes(byte[] data) {
            return (ttc, axes, weight, slant) -> android.graphics.Typeface.fromFont(data, 0,
                    data.length, ttc, axes, weight, slant);
        }

        public android.graphics.fonts.Font build() throws java.io.IOException {
            android.graphics.Typeface t = mSource.load(mTtcIndex, mAxes, mWeight, mSlant);
            if (t == null) {
                throw new java.io.IOException("Failed to read font: not a font");
            }
            FontStyle style = new FontStyle(t.getWeight(),
                    t.isItalic() ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT);
            return new Font(mFile, style, mTtcIndex, mAxes, t);
        }
        public android.graphics.fonts.Font.Builder setFontVariationSettings(String p0) {
            mAxes = FontVariationAxis.fromFontVariationSettings(p0);
            return this;
        }
        public android.graphics.fonts.Font.Builder setFontVariationSettings(android.graphics.fonts.FontVariationAxis[] p0) {
            mAxes = p0 == null ? null : p0.clone();
            return this;
        }
        public android.graphics.fonts.Font.Builder setSlant(int p0) {
            mSlant = p0;
            return this;
        }
        public android.graphics.fonts.Font.Builder setTtcIndex(int p0) {
            mTtcIndex = p0;
            return this;
        }
        public android.graphics.fonts.Font.Builder setWeight(int p0) {
            if (p0 < FontStyle.FONT_WEIGHT_MIN || p0 > FontStyle.FONT_WEIGHT_MAX) {
                throw new IllegalArgumentException("weight must be in [1, 1000]: " + p0);
            }
            mWeight = p0;
            return this;
        }
    }
}
