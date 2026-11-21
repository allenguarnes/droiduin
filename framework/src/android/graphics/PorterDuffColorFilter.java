package android.graphics;

import droiduin.graphics.DisplayList;

public class PorterDuffColorFilter extends ColorFilter {
    private final int mColor;
    private final PorterDuff.Mode mMode;

    public PorterDuffColorFilter(int color, PorterDuff.Mode mode) {
        mColor = color;
        mMode = mode;
    }

    @Override
    void write(DisplayList dl) {
        dl.i(1);
        dl.i(mColor);
        dl.i(mMode.blend.ordinal());
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PorterDuffColorFilter f && f.mColor == mColor && f.mMode == mMode;
    }

    @Override
    public int hashCode() {
        return 31 * mMode.hashCode() + mColor;
    }
}
