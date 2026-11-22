package android.graphics.fonts;

/**
 * One font file (or collection face) at a style, registered with the native typeface table
 * when built; its {@link #typeface} is what families and {@code Typeface} build on.
 */
public final class Font {
    private final byte[] mData;
    private final java.io.File mFile;
    private final FontStyle mStyle;
    private final int mTtcIndex;
    private final FontVariationAxis[] mAxes;
    private final android.graphics.Typeface mTypeface;

    private Font(byte[] data, java.io.File file, FontStyle style, int ttcIndex,
            FontVariationAxis[] axes, android.graphics.Typeface typeface) {
        mData = data;
        mFile = file;
        mStyle = style;
        mTtcIndex = ttcIndex;
        mAxes = axes;
        mTypeface = typeface;
    }

    /** This font alone, at its own style. */
    @droiduin.Internal
    public android.graphics.Typeface typeface() {
        return mTypeface;
    }
    public android.graphics.fonts.FontVariationAxis[] getAxes() {
        return mAxes == null ? null : mAxes.clone();
    }
    public java.nio.ByteBuffer getBuffer() {
        return java.nio.ByteBuffer.wrap(mData).asReadOnlyBuffer();
    }
    public java.io.File getFile() {
        return mFile;
    }
    public float getGlyphBounds(int p0, android.graphics.Paint p1, android.graphics.RectF p2) {
        throw new droiduin.NotImplemented("android.graphics.fonts.Font#getGlyphBounds(int,android.graphics.Paint,android.graphics.RectF)");
    }
    public android.os.LocaleList getLocaleList() {
        return android.os.LocaleList.getEmptyLocaleList();
    }
    public void getMetrics(android.graphics.Paint p0, android.graphics.Paint.FontMetrics p1) {
        throw new droiduin.NotImplemented("android.graphics.fonts.Font#getMetrics(android.graphics.Paint,android.graphics.Paint.FontMetrics)");
    }
    public int getSourceIdentifier() {
        throw new droiduin.NotImplemented("android.graphics.fonts.Font#getSourceIdentifier()");
    }
    public android.graphics.fonts.FontStyle getStyle() {
        return mStyle;
    }
    public int getTtcIndex() {
        return mTtcIndex;
    }
    @Override
    public String toString() {
        return "Font {path=" + mFile + ", style=" + mStyle + ", ttcIndex=" + mTtcIndex
                + ", axes=" + FontVariationAxis.toFontVariationSettings(mAxes) + "}";
    }

    /** Reads its source when built; a failed read surfaces as {@link #build}'s IOException. */
    public static final class Builder {
        private interface Source {
            byte[] read() throws java.io.IOException;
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
            this(() -> java.nio.file.Files.readAllBytes(p0.toPath()), p0);
        }
        public Builder(android.os.ParcelFileDescriptor p0) {
            this(p0, 0, -1);
        }
        public Builder(android.os.ParcelFileDescriptor p0, long p1, long p2) {
            this(() -> readRange(p0.getFileDescriptor(), p1, p2), null);
        }
        public Builder(android.content.res.AssetManager p0, String p1) {
            this(() -> {
                try (java.io.InputStream in = p0.open(p1)) {
                    return in.readAllBytes();
                }
            }, null);
        }
        public Builder(android.content.res.Resources p0, int p1) {
            this(() -> {
                try (java.io.InputStream in = p0.openRawResource(p1)) {
                    return in.readAllBytes();
                } catch (android.content.res.Resources.NotFoundException e) {
                    throw new java.io.IOException(e);
                }
            }, null);
        }
        public Builder(android.graphics.fonts.Font p0) {
            this(() -> p0.mData, p0.mFile);
            mWeight = p0.mStyle.getWeight();
            mSlant = p0.mStyle.getSlant();
            mTtcIndex = p0.mTtcIndex;
            mAxes = p0.mAxes;
        }

        private static Source bytes(java.nio.ByteBuffer buffer) {
            java.nio.ByteBuffer b = buffer.duplicate();
            byte[] data = new byte[b.remaining()];
            b.get(data);
            return () -> data;
        }

        /** Bytes {@code [offset, offset + length)} of {@code fd}, to its end for length < 0. */
        static byte[] readRange(java.io.FileDescriptor fd, long offset, long length)
                throws java.io.IOException {
            // Not closed: the descriptor belongs to the caller.
            java.nio.channels.FileChannel ch = new java.io.FileInputStream(fd).getChannel();
            long n = length >= 0 ? length : ch.size() - offset;
            if (n < 0 || n > Integer.MAX_VALUE) {
                throw new java.io.IOException("bad font range");
            }
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate((int) n);
            while (buf.hasRemaining()) {
                if (ch.read(buf, offset + buf.position()) < 0) {
                    throw new java.io.EOFException();
                }
            }
            return buf.array();
        }

        public android.graphics.fonts.Font build() throws java.io.IOException {
            byte[] data = mSource.read();
            android.graphics.Typeface t = android.graphics.Typeface.fromFontData(
                    data, mTtcIndex, mAxes, mWeight, mSlant);
            if (t == null) {
                throw new java.io.IOException("Failed to read font: not a font");
            }
            FontStyle style = new FontStyle(t.getWeight(),
                    t.isItalic() ? FontStyle.FONT_SLANT_ITALIC : FontStyle.FONT_SLANT_UPRIGHT);
            return new Font(data, mFile, style, mTtcIndex, mAxes, t);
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
