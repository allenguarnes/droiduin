package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

public class LinearGradient extends Shader {
    private final float[] mGeom;
    private final int[] mColors;
    private final float[] mPositions;
    private final TileMode mTile;

    public LinearGradient(float x0, float y0, float x1, float y1, int[] colors, float[] positions, TileMode tile) {
        checkColors(colors, positions);
        mGeom = new float[] {x0, y0, x1, y1};
        mColors = colors.clone();
        mPositions = positions == null ? null : positions.clone();
        mTile = tile;
    }

    public LinearGradient(float x0, float y0, float x1, float y1, int color0, int color1, TileMode tile) {
        this(x0, y0, x1, y1, new int[] {color0, color1}, null, tile);
    }

    @Override
    void write(DisplayList dl) {
        writeGradient(dl, Op.SHADER_LINEAR, mTile, mGeom[0], mGeom[1], mGeom[2], mGeom[3], mColors,
                mPositions);
    }

    // Not implemented yet.
    public LinearGradient(float p0, float p1, float p2, float p3, long[] p4, float[] p5, android.graphics.Shader.TileMode p6) {
        throw new droiduin.NotImplemented("android.graphics.LinearGradient#<init>(float,float,float,float,long[],float[],android.graphics.Shader.TileMode)");
    }
    public LinearGradient(float p0, float p1, float p2, float p3, long p4, long p5, android.graphics.Shader.TileMode p6) {
        throw new droiduin.NotImplemented("android.graphics.LinearGradient#<init>(float,float,float,float,long,long,android.graphics.Shader.TileMode)");
    }
}
