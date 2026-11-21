package android.graphics;

import droiduin.graphics.DisplayList;

public final class BlendModeColorFilter extends ColorFilter {
    private final int mColor;
    private final BlendMode mMode;

    public BlendModeColorFilter(int color, BlendMode mode) {
        mColor = color;
        mMode = mode;
    }

    public int getColor() {
        return mColor;
    }

    public BlendMode getMode() {
        return mMode;
    }

    @Override
    void write(DisplayList dl) {
        dl.i(1);
        dl.i(mColor);
        dl.i(mMode.ordinal());
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof BlendModeColorFilter f && f.mColor == mColor && f.mMode == mMode;
    }

    @Override
    public int hashCode() {
        return 31 * mMode.hashCode() + mColor;
    }
}
