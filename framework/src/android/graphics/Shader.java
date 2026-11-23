package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;

/** Base shader; the gradients Droiduin replays override {@link #write}. */
public class Shader {
    private Matrix mLocalMatrix;
    int mVersion;

    @Deprecated
    public Shader() {}

    public boolean getLocalMatrix(Matrix localM) {
        if (mLocalMatrix == null || mLocalMatrix.isIdentity()) {
            localM.reset();
            return false;
        }
        localM.set(mLocalMatrix);
        return true;
    }

    public void setLocalMatrix(Matrix localM) {
        mLocalMatrix = localM == null || localM.isIdentity() ? null : new Matrix(localM);
        mVersion++;
    }

    /** The recording version: changes whenever {@link #write}'s output would. */
    int version() {
        return mVersion;
    }

    /** Appends {@code kind, ...} in the paint record layout: 0 for none (unsupported shaders). */
    void write(DisplayList dl) {
        dl.i(Op.SHADER_NONE);
    }

    /** kind, tile, n, geometry[4], hasMatrix [, matrix[9]], colors[n], hasPos [, pos[n]]. */
    final void writeGradient(DisplayList dl, int kind, TileMode tile, float g0, float g1, float g2,
            float g3, int[] colors, float[] positions) {
        int n = colors.length;
        dl.ensure(4 * (n * 2 + 20));
        dl.i(kind);
        dl.i(tile.ordinal());
        dl.i(n);
        dl.f(g0);
        dl.f(g1);
        dl.f(g2);
        dl.f(g3);
        dl.i(mLocalMatrix == null ? 0 : 1);
        if (mLocalMatrix != null) {
            dl.floats(mLocalMatrix.mValues, 0, 9);
        }
        dl.ints(colors, n);
        dl.i(positions == null ? 0 : 1);
        if (positions != null) {
            dl.floats(positions, 0, n);
        }
    }

    /**
     * Long colors as sRGB ints: gradients are drawn in sRGB, so a wide-gamut color is clamped
     * to its nearest sRGB value.
     */
    static int[] toArgb(long[] colors) {
        final int[] argb = new int[colors.length];
        for (int i = 0; i < colors.length; i++) {
            argb[i] = Color.toArgb(colors[i]);
        }
        return argb;
    }

    static void checkColors(int[] colors, float[] positions) {
        if (colors.length < 2) {
            throw new IllegalArgumentException("needs >= 2 number of colors");
        }
        if (positions != null && colors.length != positions.length) {
            throw new IllegalArgumentException("color and position arrays must be of equal length");
        }
    }

    /** Ordinals match {@code SkTileMode}. */
    public enum TileMode {
        CLAMP, REPEAT, MIRROR, DECAL
    }
}
