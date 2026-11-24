package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * An effect applied to everything a render node or view draws, as a Skia image filter on an
 * offscreen layer (hwui: the node becomes a layer drawn with the filter). Blur, offset,
 * color filter, chain and runtime-shader effects are drawn; bitmap, shader and blend-mode
 * effects are kept but draw their input unchanged. A runtime shader effect samples only the
 * layer's content: its other children draw as unset.
 */
public final class RenderEffect {
    private static final int KIND_INPUT = 0;
    private static final int KIND_BLUR = 1;
    private static final int KIND_OFFSET = 2;
    private static final int KIND_COLOR_FILTER = 3;
    private static final int KIND_CHAIN = 4;
    /** Kept but not drawn: replays as its input (bitmap, shader, blend mode). */
    private static final int KIND_UNSUPPORTED = 5;
    private static final int KIND_RUNTIME_SHADER = 6;

    private final int mKind;
    private final float mX, mY;
    private final Shader.TileMode mTile;
    private final ColorFilter mColorFilter;
    private final RenderEffect mInput;
    private final RenderEffect mSecond;
    /** The runtime shader record ({@link RuntimeShader#effectRecord}). */
    private int[] mRuntime;

    private RenderEffect(int kind, float x, float y, Shader.TileMode tile, ColorFilter filter,
            RenderEffect input, RenderEffect second) {
        mKind = kind;
        mX = x;
        mY = y;
        mTile = tile;
        mColorFilter = filter;
        mInput = input;
        mSecond = second;
    }

    private static RenderEffect unsupported(RenderEffect input) {
        return new RenderEffect(KIND_UNSUPPORTED, 0, 0, null, null, input, null);
    }

    public static RenderEffect createBitmapEffect(Bitmap p0) {
        java.util.Objects.requireNonNull(p0);
        return unsupported(null);
    }
    public static RenderEffect createBitmapEffect(Bitmap p0, Rect p1, Rect p2) {
        java.util.Objects.requireNonNull(p0);
        return unsupported(null);
    }
    public static RenderEffect createBlendModeEffect(RenderEffect p0, RenderEffect p1, BlendMode p2) {
        return unsupported(p0);
    }
    public static RenderEffect createBlurEffect(float p0, float p1, RenderEffect p2, Shader.TileMode p3) {
        return new RenderEffect(KIND_BLUR, p0, p1, p3, null, p2, null);
    }
    public static RenderEffect createBlurEffect(float p0, float p1, Shader.TileMode p2) {
        return createBlurEffect(p0, p1, null, p2);
    }
    public static RenderEffect createChainEffect(RenderEffect p0, RenderEffect p1) {
        return new RenderEffect(KIND_CHAIN, 0, 0, null, null, p0, p1);
    }
    public static RenderEffect createColorFilterEffect(ColorFilter p0, RenderEffect p1) {
        return new RenderEffect(KIND_COLOR_FILTER, 0, 0, null, java.util.Objects.requireNonNull(p0), p1, null);
    }
    public static RenderEffect createColorFilterEffect(ColorFilter p0) {
        return createColorFilterEffect(p0, null);
    }
    public static RenderEffect createOffsetEffect(float p0, float p1) {
        return createOffsetEffect(p0, p1, null);
    }
    public static RenderEffect createOffsetEffect(float p0, float p1, RenderEffect p2) {
        return new RenderEffect(KIND_OFFSET, p0, p1, null, null, p2, null);
    }
    public static RenderEffect createRuntimeShaderEffect(RuntimeShader shader,
            String uniformShaderName) {
        java.util.Objects.requireNonNull(uniformShaderName);
        RenderEffect e = new RenderEffect(KIND_RUNTIME_SHADER, 0, 0, null, null, null, null);
        e.mRuntime = shader.effectRecord(uniformShaderName);
        return e;
    }
    public static RenderEffect createShaderEffect(Shader p0) {
        return unsupported(null);
    }

    /**
     * Appends the effect record ({@code droiduin.graphics.Op}): {@code i kind}, then blur
     * {@code f rx ry, i tile, input}; offset {@code f dx dy, input}; color filter
     * {@code colorFilter, input}; chain {@code outer, inner}; runtime shader {@code i effect,
     * i child, i n, i[n] uniforms}; input (0) and unsupported (5, then its input) nothing
     * more. A null effect is the layer's own content (kind 0).
     */
    static void write(RenderEffect e, DisplayList dl) {
        dl.ensure(16);
        if (e == null) {
            dl.i(KIND_INPUT);
            return;
        }
        dl.i(e.mKind);
        switch (e.mKind) {
            case KIND_BLUR -> {
                dl.f(e.mX);
                dl.f(e.mY);
                dl.i(e.mTile.ordinal());
                write(e.mInput, dl);
            }
            case KIND_OFFSET -> {
                dl.f(e.mX);
                dl.f(e.mY);
                write(e.mInput, dl);
            }
            case KIND_COLOR_FILTER -> {
                dl.ensure(16);
                e.mColorFilter.write(dl);
                write(e.mInput, dl);
            }
            case KIND_CHAIN -> {
                write(e.mInput, dl);
                write(e.mSecond, dl);
            }
            case KIND_RUNTIME_SHADER -> {
                dl.ensure(4 * e.mRuntime.length);
                dl.ints(e.mRuntime, e.mRuntime.length);
            }
            default -> write(e.mInput, dl);
        }
    }
}
