package android.util;

/** An immutable width and height in pixels. */
public final class Size {
    private final int mWidth;
    private final int mHeight;

    public Size(int p0, int p1) {
        mWidth = p0;
        mHeight = p1;
    }
    public int getHeight() {
        return mHeight;
    }
    public int getWidth() {
        return mWidth;
    }
    /** Parses {@code "WxH"} or {@code "W*H"}. */
    public static android.util.Size parseSize(String p0) throws java.lang.NumberFormatException {
        int sep = separator(p0);
        return new Size(Integer.parseInt(p0.substring(0, sep)),
                Integer.parseInt(p0.substring(sep + 1)));
    }

    static int separator(String s) {
        if (s == null) {
            throw new NullPointerException("string must not be null");
        }
        int sep = s.indexOf('*');
        if (sep < 0) {
            sep = s.indexOf('x');
        }
        if (sep < 0) {
            throw new NumberFormatException("Invalid Size: \"" + s + "\"");
        }
        return sep;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Size && ((Size) o).mWidth == mWidth && ((Size) o).mHeight == mHeight;
    }

    @Override
    public int hashCode() {
        return mHeight ^ ((mWidth << (Integer.SIZE / 2)) | (mWidth >>> (Integer.SIZE / 2)));
    }

    @Override
    public String toString() {
        return mWidth + "x" + mHeight;
    }
}
