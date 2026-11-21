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

    // Not implemented yet.
    public SweepGradient(float p0, float p1, long[] p2, float[] p3) {
        throw new droiduin.NotImplemented("android.graphics.SweepGradient#<init>(float,float,long[],float[])");
    }
    public SweepGradient(float p0, float p1, long p2, long p3) {
        throw new droiduin.NotImplemented("android.graphics.SweepGradient#<init>(float,float,long,long)");
    }
}
