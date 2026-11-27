package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

/**
 * A shader over a bitmap's native image, recorded as an object table reference (no pixel
 * copy). Sampling follows AOSP: {@link #FILTER_MODE_DEFAULT} takes the drawing paint's
 * {@link Paint#FILTER_BITMAP_FLAG} (as a compose or runtime shader's child: nearest), and a
 * max anisotropy replaces the filter mode.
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
            mMaxAnisotropy = 0;
            mVersion++;
        }
    }

    public int getMaxAnisotropy() {
        return mMaxAnisotropy;
    }

    public void setMaxAnisotropy(int maxAnisotropy) {
        if (mMaxAnisotropy != maxAnisotropy && maxAnisotropy > 0) {
            mMaxAnisotropy = maxAnisotropy;
            mFilterMode = FILTER_MODE_DEFAULT;
            mVersion++;
        }
    }

    @Override
    void write(DisplayList dl) {
        write(dl, false);
    }

    /**
     * kind, object, tileX, tileY, filter mode, max anisotropy, hasMatrix [, matrix[9]];
     * {@code raw} samples the
     * pixels without color conversion ({@link RuntimeShader#setInputBuffer}).
     */
    void write(DisplayList dl, boolean raw) {
        mBitmap.checkDrawable();
        if (mTmpMatrix == null) {
            mTmpMatrix = new Matrix();
        }
        boolean hasMatrix = getLocalMatrix(mTmpMatrix);
        dl.ensure(4 * 16);
        dl.i(raw ? Op.SHADER_IMAGE_RAW : Op.SHADER_IMAGE);
        dl.i(dl.object(mBitmap));
        dl.i(mTileX.ordinal());
        dl.i(mTileY.ordinal());
        dl.i(mFilterMode);
        dl.i(mMaxAnisotropy);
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
