package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

public class SweepGradient extends Shader {
    private final float[] mGeom;
    private final int[] mColors;
    private final float[] mPositions;
    private final TileMode mTile;

    public SweepGradient(float cx, float cy, int[] colors, float[] positions) {
        checkColors(colors, positions);
        mGeom = new float[] {cx, cy, 0, 0};
        mColors = colors.clone();
        mPositions = positions == null ? null : positions.clone();
        mTile = TileMode.CLAMP;
    }

    public SweepGradient(float cx, float cy, int color0, int color1) {
        this(cx, cy, new int[] {color0, color1}, null);
    }

    @Override
    void write(DisplayList dl) {
        writeGradient(dl, Op.SHADER_SWEEP, mTile, mGeom[0], mGeom[1], mGeom[2], mGeom[3], mColors,
                mPositions);
    }

    /** Long colors are drawn as their sRGB values ({@link Shader#toArgb}). */
    public SweepGradient(float cx, float cy, long[] colors, float[] positions) {
        this(cx, cy, toArgb(colors), positions);
    }

    public SweepGradient(float cx, float cy, long color0, long color1) {
        this(cx, cy, toArgb(new long[] {color0, color1}), null);
    }
}
