package android.util;

/** An immutable floating-point width and height. */
public final class SizeF implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.util.SizeF> CREATOR =
            new android.os.Parcelable.Creator<SizeF>() {
                @Override
                public SizeF createFromParcel(android.os.Parcel in) {
                    float w = in.readFloat();
                    return new SizeF(w, in.readFloat());
                }

                @Override
                public SizeF[] newArray(int size) {
                    return new SizeF[size];
                }
            };
    private final float mWidth;
    private final float mHeight;

    public SizeF(float p0, float p1) {
        if (Float.isNaN(p0) || Float.isNaN(p1) || p0 < 0 || p1 < 0) {
            throw new IllegalArgumentException("width and height must be finite and >= 0");
        }
        mWidth = p0;
        mHeight = p1;
    }
    public int describeContents() {
        return 0;
    }
    public float getHeight() {
        return mHeight;
    }
    public float getWidth() {
        return mWidth;
    }
    public static android.util.SizeF parseSizeF(String p0) throws java.lang.NumberFormatException {
        int sep = Size.separator(p0);
        return new SizeF(Float.parseFloat(p0.substring(0, sep)),
                Float.parseFloat(p0.substring(sep + 1)));
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeFloat(mWidth);
        p0.writeFloat(mHeight);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SizeF && ((SizeF) o).mWidth == mWidth
                && ((SizeF) o).mHeight == mHeight;
    }

    @Override
    public int hashCode() {
        return Float.floatToIntBits(mWidth) ^ Float.floatToIntBits(mHeight);
    }

    @Override
    public String toString() {
        return mWidth + "x" + mHeight;
    }
}
