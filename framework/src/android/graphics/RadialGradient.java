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
        writeGradient(dl, Op.SHADER_RADIAL, mTile, mGeom[0], mGeom[1], mGeom[2], mGeom[3], mColors,
                mPositions);
    }

    // Not implemented yet.
    public RadialGradient(float p0, float p1, float p2, long[] p3, float[] p4, android.graphics.Shader.TileMode p5) {
        throw new droiduin.NotImplemented("android.graphics.RadialGradient#<init>(float,float,float,long[],float[],android.graphics.Shader.TileMode)");
    }
    public RadialGradient(float p0, float p1, float p2, float p3, float p4, float p5, long[] p6, float[] p7, android.graphics.Shader.TileMode p8) {
        throw new droiduin.NotImplemented("android.graphics.RadialGradient#<init>(float,float,float,float,float,float,long[],float[],android.graphics.Shader.TileMode)");
    }
    public RadialGradient(float p0, float p1, float p2, long p3, long p4, android.graphics.Shader.TileMode p5) {
        throw new droiduin.NotImplemented("android.graphics.RadialGradient#<init>(float,float,float,long,long,android.graphics.Shader.TileMode)");
    }
}
