package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

public class RadialGradient extends Shader {
    private final float[] mGeom;
    private final int[] mColors;
    private final float[] mPositions;
    private final TileMode mTile;

    public RadialGradient(float centerX, float centerY, float radius, int[] colors, float[] positions, TileMode tile) {
        if (radius <= 0) {
            throw new IllegalArgumentException("radius must be > 0");
        }
        checkColors(colors, positions);
        mGeom = new float[] {centerX, centerY, radius, 0};
        mColors = colors.clone();
        mPositions = positions == null ? null : positions.clone();
        mTile = tile;
    }

    public RadialGradient(float centerX, float centerY, float radius, int color0, int color1, TileMode tile) {
        this(centerX, centerY, radius, new int[] {color0, color1}, null, tile);
    }

    @Override
    void write(DisplayList dl) {
        writeGradient(dl, mGeom.length == 6 ? Op.SHADER_TWO_POINT_CONICAL : Op.SHADER_RADIAL,
                mTile, mGeom, mColors, mPositions);
    }

    /** Long colors are drawn as their sRGB values ({@link Shader#toArgb}). */
    public RadialGradient(float centerX, float centerY, float radius, long[] colors, float[] positions, TileMode tile) {
        this(centerX, centerY, radius, toArgb(colors), positions, tile);
    }

    public RadialGradient(float centerX, float centerY, float radius, long color0, long color1, TileMode tile) {
        this(centerX, centerY, radius, toArgb(new long[] {color0, color1}), null, tile);
    }

    /**
     * A two-point conical gradient (AOSP: Skia's, between the start and end circles); long
     * colors are drawn as their sRGB values ({@link Shader#toArgb}).
     */
    public RadialGradient(float startX, float startY, float startRadius, float endX, float endY,
            float endRadius, long[] colors, float[] positions, TileMode tileMode) {
        if (startRadius < 0 || endRadius < 0) {
            throw new IllegalArgumentException("radius must be >= 0");
        }
        int[] argb = toArgb(colors);
        checkColors(argb, positions);
        mGeom = new float[] {startX, startY, startRadius, endX, endY, endRadius};
        mColors = argb;
        mPositions = positions == null ? null : positions.clone();
        mTile = tileMode;
    }
}
