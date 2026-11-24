package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

/**
 * A shader over a bitmap's native image, recorded as an object table reference (no pixel
 * copy). {@link #FILTER_MODE_DEFAULT} samples bilinearly, as Android's default paint does.
 */
public class BitmapShader extends Shader {
    public static final int FILTER_MODE_DEFAULT = 0;
    public static final int FILTER_MODE_LINEAR = 2;
    public static final int FILTER_MODE_NEAREST = 1;

    private final Bitmap mBitmap;
    private final TileMode mTileX;
    private final TileMode mTileY;
    private int mFilterMode;
    private int mMaxAnisotropy;
    private Matrix mTmpMatrix;

    public BitmapShader(Bitmap bitmap, TileMode tileX, TileMode tileY) {
        if (bitmap == null) {
            throw new IllegalArgumentException("Bitmap must be non-null");
        }
        mBitmap = bitmap;
        mTileX = tileX;
        mTileY = tileY;
    }

    public int getFilterMode() {
        return mFilterMode;
    }

    public void setFilterMode(int mode) {
        if (mode != mFilterMode) {
            mFilterMode = mode;
            mVersion++;
        }
    }

    public int getMaxAnisotropy() {
        return mMaxAnisotropy;
    }

    public void setMaxAnisotropy(int maxAnisotropy) {
        mMaxAnisotropy = maxAnisotropy;
    }

    @Override
    void write(DisplayList dl) {
        write(dl, false);
    }

    /**
     * kind, object, tileX, tileY, filter, hasMatrix [, matrix[9]]; {@code raw} samples the
     * pixels without color conversion ({@link RuntimeShader#setInputBuffer}).
     */
    void write(DisplayList dl, boolean raw) {
        mBitmap.checkDrawable();
        if (mTmpMatrix == null) {
            mTmpMatrix = new Matrix();
        }
        boolean hasMatrix = getLocalMatrix(mTmpMatrix);
        dl.ensure(4 * 15);
        dl.i(raw ? Op.SHADER_IMAGE_RAW : Op.SHADER_IMAGE);
        dl.i(dl.object(mBitmap));
        dl.i(mTileX.ordinal());
        dl.i(mTileY.ordinal());
        dl.i(mFilterMode == FILTER_MODE_NEAREST ? 0 : 1);
        dl.i(hasMatrix ? 1 : 0);
        if (hasMatrix) {
            dl.floats(mTmpMatrix.mValues, 0, 9);
        }
    }

    // Not implemented yet.
    public void setOverrideGainmap(android.graphics.Gainmap p0) {
        throw new droiduin.NotImplemented("android.graphics.BitmapShader#setOverrideGainmap(android.graphics.Gainmap)");
    }
}
