package android.graphics;

import droiduin.graphics.DisplayList;
import droiduin.graphics.Op;
import java.util.Objects;

/**
 * A shader written in AGSL (Skia's SkSL), compiled natively once per distinct source and named
 * in records by its effect id, so drawing never recompiles. Uniforms live here as the effect's
 * uniform block (little-endian words) and children as Java objects; both are copied into the
 * display list when a paint using the shader is recorded, so changes show on the next draw.
 * Uniform checks (name, color flag, byte size) and their messages follow hwui.
 */
public class RuntimeShader extends Shader {
    /** {@code SkRuntimeEffect::ChildType}. */
    private static final int CHILD_SHADER = 0;
    private static final int CHILD_COLOR_FILTER = 1;
    /** {@code SkRuntimeEffect::Uniform::kColor_Flag}. */
    private static final int FLAG_COLOR = 2;

    private final int mEffect;
    private final String[] mUniformNames;
    /** Per uniform: byte offset, byte size, flags. */
    private final int[] mUniformInfo;
    private final String[] mChildNames;
    private final int[] mChildTypes;
    /** The uniform block as little-endian words (uniforms are 4-byte floats and ints). */
    private final int[] mUniforms;
    /** Per child: its {@link Shader} or {@link ColorFilter}, or null while unset. */
    private final Object[] mChildren;
    /** Per child: set through {@link #setInputBuffer} (sampled without color conversion). */
    private final boolean[] mRawBuffer;
    private Matrix mTmpMatrix;

    public RuntimeShader(String shader) {
        Objects.requireNonNull(shader, "RuntimeShader requires a non-null AGSL string");
        Object[] r = nCompile(shader);
        int[] info = (int[]) r[0];
        String[] names = (String[]) r[1];
        int nu = info[2], nc = info[3];
        mEffect = info[0];
        mUniforms = new int[info[1] / 4];
        mUniformNames = java.util.Arrays.copyOf(names, nu);
        mUniformInfo = java.util.Arrays.copyOfRange(info, 4, 4 + 3 * nu);
        mChildNames = java.util.Arrays.copyOfRange(names, nu, nu + nc);
        mChildTypes = java.util.Arrays.copyOfRange(info, 4 + 3 * nu, 4 + 3 * nu + nc);
        mChildren = new Object[nc];
        mRawBuffer = new boolean[nc];
    }

    public void setColorUniform(String uniformName, int color) {
        int o = uniform(uniformName, 16, true);
        put(o, Color.red(color) / 255f);
        put(o + 1, Color.green(color) / 255f);
        put(o + 2, Color.blue(color) / 255f);
        put(o + 3, Color.alpha(color) / 255f);
    }

    public void setColorUniform(String uniformName, long color) {
        setColorUniform(uniformName, Color.valueOf(color));
    }

    public void setColorUniform(String uniformName, Color color) {
        Objects.requireNonNull(color, "The color parameter must not be null");
        float[] c = color.convert(ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)).getComponents();
        setFloats(uniformName, c, true);
    }

    public void setFloatUniform(String uniformName, float value) {
        put(uniform(uniformName, 4, false), value);
    }

    public void setFloatUniform(String uniformName, float value1, float value2) {
        int o = uniform(uniformName, 8, false);
        put(o, value1);
        put(o + 1, value2);
    }

    public void setFloatUniform(String uniformName, float value1, float value2, float value3) {
        int o = uniform(uniformName, 12, false);
        put(o, value1);
        put(o + 1, value2);
        put(o + 2, value3);
    }

    public void setFloatUniform(String uniformName, float value1, float value2, float value3,
            float value4) {
        int o = uniform(uniformName, 16, false);
        put(o, value1);
        put(o + 1, value2);
        put(o + 2, value3);
        put(o + 3, value4);
    }

    public void setFloatUniform(String uniformName, float[] values) {
        Objects.requireNonNull(values, "The uniform values parameter must not be null");
        setFloats(uniformName, values, false);
    }

    public void setIntUniform(String uniformName, int value) {
        mUniforms[uniform(uniformName, 4, false)] = value;
    }

    public void setIntUniform(String uniformName, int value1, int value2) {
        int o = uniform(uniformName, 8, false);
        mUniforms[o] = value1;
        mUniforms[o + 1] = value2;
    }

    public void setIntUniform(String uniformName, int value1, int value2, int value3) {
        int o = uniform(uniformName, 12, false);
        mUniforms[o] = value1;
        mUniforms[o + 1] = value2;
        mUniforms[o + 2] = value3;
    }

    public void setIntUniform(String uniformName, int value1, int value2, int value3,
            int value4) {
        int o = uniform(uniformName, 16, false);
        mUniforms[o] = value1;
        mUniforms[o + 1] = value2;
        mUniforms[o + 2] = value3;
        mUniforms[o + 3] = value4;
    }

    public void setIntUniform(String uniformName, int[] values) {
        Objects.requireNonNull(values, "The uniform values parameter must not be null");
        int o = uniform(uniformName, 4 * values.length, false);
        System.arraycopy(values, 0, mUniforms, o, values.length);
    }

    public void setInputShader(String shaderName, Shader shader) {
        Objects.requireNonNull(shader, "The shader parameter must not be null");
        setChild(shaderName, CHILD_SHADER, shader, false);
    }

    public void setInputBuffer(String shaderName, BitmapShader shader) {
        Objects.requireNonNull(shader, "The shader parameter must not be null");
        setChild(shaderName, CHILD_SHADER, shader, true);
    }

    public void setInputColorFilter(String filterName, ColorFilter colorFilter) {
        Objects.requireNonNull(colorFilter, "The colorFilter parameter must not be null");
        setChild(filterName, CHILD_COLOR_FILTER, colorFilter, false);
    }

    // Not implemented yet: RuntimeXfermode children.
    public void setInputXfermode(String p0, android.graphics.RuntimeXfermode p1) {
        throw new droiduin.NotImplemented("android.graphics.RuntimeShader#setInputXfermode(java.lang.String,android.graphics.RuntimeXfermode)");
    }

    /** Word offset of uniform {@code name}, checked as hwui does; bumps the version. */
    private int uniform(String name, int bytes, boolean color) {
        Objects.requireNonNull(name, "The uniformName parameter must not be null");
        for (int i = 0; i < mUniformNames.length; i++) {
            if (!mUniformNames[i].equals(name)) {
                continue;
            }
            int size = mUniformInfo[3 * i + 1];
            boolean isColor = (mUniformInfo[3 * i + 2] & FLAG_COLOR) != 0;
            if (isColor != color) {
                throw new IllegalArgumentException(color
                        ? "attempting to set a non-color uniform using the setColorUniform APIs: "
                                + name
                        : "attempting to set a color uniform using the non-color specific APIs: "
                                + name);
            }
            if (size != bytes) {
                throw new IllegalArgumentException("mismatch in byte size for uniform [expected: "
                        + size + " actual: " + bytes + "]");
            }
            mVersion++;
            return mUniformInfo[3 * i] / 4;
        }
        throw new IllegalArgumentException("unable to find uniform named " + name);
    }

    private void setFloats(String name, float[] values, boolean color) {
        int o = uniform(name, 4 * values.length, color);
        for (int i = 0; i < values.length; i++) {
            put(o + i, values[i]);
        }
    }

    private void put(int word, float v) {
        mUniforms[word] = Float.floatToRawIntBits(v);
    }

    private void setChild(String name, int type, Object child, boolean raw) {
        Objects.requireNonNull(name, "The shaderName parameter must not be null");
        int i = child(name, type);
        if (i < 0) {
            throw new IllegalArgumentException("unable to find "
                    + (type == CHILD_SHADER ? "shader" : "colorFilter") + " named " + name);
        }
        mChildren[i] = child;
        mRawBuffer[i] = raw;
        mVersion++;
    }

    /** Index of the child {@code name} of {@code type}, or -1. */
    private int child(String name, int type) {
        for (int i = 0; i < mChildNames.length; i++) {
            if (mChildTypes[i] == type && mChildNames[i].equals(name)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    int version() {
        int v = mVersion;
        for (Object c : mChildren) {
            v = v * 31 + (c instanceof Shader s ? s.version() : 0);
        }
        return v;
    }

    /** kind, effect, hasMatrix [, matrix[9]], n, uniforms[n], then each child's record. */
    @Override
    void write(DisplayList dl) {
        if (mTmpMatrix == null) {
            mTmpMatrix = new Matrix();
        }
        boolean hasMatrix = getLocalMatrix(mTmpMatrix);
        dl.ensure(4 * (13 + mUniforms.length));
        dl.i(Op.SHADER_RUNTIME);
        dl.i(mEffect);
        dl.i(hasMatrix ? 1 : 0);
        if (hasMatrix) {
            dl.floats(mTmpMatrix.mValues, 0, 9);
        }
        dl.i(mUniforms.length);
        dl.ints(mUniforms, mUniforms.length);
        for (int i = 0; i < mChildren.length; i++) {
            Object c = mChildren[i];
            dl.ensure(16);
            if (mChildTypes[i] == CHILD_SHADER) {
                if (c == null) {
                    dl.i(Op.SHADER_NONE);
                } else if (mRawBuffer[i]) {
                    ((BitmapShader) c).write(dl, true);
                } else {
                    ((Shader) c).write(dl);
                }
            } else if (mChildTypes[i] == CHILD_COLOR_FILTER) {
                if (c == null) {
                    dl.i(0);
                } else {
                    ((ColorFilter) c).write(dl);
                }
            }
        }
    }

    /**
     * The record of {@link RenderEffect#createRuntimeShaderEffect}, taken when the effect is
     * made (as on Android): effect, the index of shader child {@code name} (-1 if none), n,
     * uniforms[n].
     */
    int[] effectRecord(String name) {
        int[] r = new int[3 + mUniforms.length];
        r[0] = mEffect;
        r[1] = child(name, CHILD_SHADER);
        r[2] = mUniforms.length;
        System.arraycopy(mUniforms, 0, r, 3, mUniforms.length);
        return r;
    }

    private static native Object[] nCompile(String sksl);
}
