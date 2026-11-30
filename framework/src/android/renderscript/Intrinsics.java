package android.renderscript;

import java.nio.ByteBuffer;

/**
 * Runs the intrinsic scripts' kernels: {@link RenderScript#nScriptForEach} hands each launch
 * here with the script's variables (set by the AOSP intrinsic classes through
 * {@link Script#setVar}) and the launch rectangle; the arithmetic is in Rust
 * ({@code natives/renderscript.rs}). Scripts without a kernel here (compiled scripts never
 * get created) fail with {@link RSRuntimeException}.
 */
final class Intrinsics {
    static {
        droiduin.Native.bind(Intrinsics.class);
    }

    private Intrinsics() {}

    static void forEach(Script s, int slot, Allocation[] ins, Allocation out, int[] limits) {
        Allocation in = ins == null || ins.length == 0 ? null : ins[0];
        if (out == null) {
            throw new RSIllegalArgumentException("Intrinsics need an output allocation.");
        }
        Type t = out.mType;
        int w = t.getX(), h = Math.max(t.getY(), 1);
        int x0 = 0, x1 = w, y0 = 0, y1 = h;
        if (limits != null) {
            if (limits[1] > 0) {
                x0 = limits[0];
                x1 = Math.min(limits[1], w);
            }
            if (limits[3] > 0) {
                y0 = limits[2];
                y1 = Math.min(limits[3], h);
            }
        }
        Element e = t.getElement();
        if (s instanceof ScriptIntrinsicBlur) {
            Allocation src = input(s, 1);
            checkSameSize(src, out);
            nBlur(distinct(src, out), out.mData, w, h, e.getVectorSize() == 4 ? 4 : 1,
                    s.getVarF(0), x0, x1, y0, y1);
        } else if (s instanceof ScriptIntrinsicConvolve3x3
                || s instanceof ScriptIntrinsicConvolve5x5) {
            Allocation src = input(s, 1);
            checkSameSize(src, out);
            int size = s instanceof ScriptIntrinsicConvolve3x3 ? 3 : 5;
            nConvolve(distinct(src, out), out.mData, w, h, e.getVectorSize(), isFloat(e),
                    floats(s, 0, size * size), size, x0, x1, y0, y1);
        } else if (s instanceof ScriptIntrinsicColorMatrix) {
            float[] m = floats(s, 0, 16), add = floats(s, 1, 4);
            Element ie = in.mType.getElement();
            nColorMatrix(in.mData, out.mData, w, h, x0, x1, y0, y1, ie.getVectorSize(),
                    isFloat(ie), e.getVectorSize(), isFloat(e), m, add);
        } else if (s instanceof ScriptIntrinsicResize) {
            Allocation src = input(s, 0);
            Type st = src.mType;
            nResize(src.mData, out.mData, st.getX(), Math.max(st.getY(), 1), w, h,
                    e.getVectorSize(), isFloat(e), x0, x1, y0, y1);
        } else if (s instanceof ScriptIntrinsicYuvToRGB) {
            Allocation src = input(s, 0);
            nYuvToRgb(src.mData, out.mData, w, h, src.mType.getYuv(), x0, x1, y0, y1);
        } else if (s instanceof ScriptIntrinsicBlend) {
            nBlend(in.mData, out.mData, w, slot, x0, x1, y0, y1);
        } else if (s instanceof ScriptIntrinsicLUT) {
            Allocation table = input(s, 0);
            byte[] t1024 = new byte[1024];
            table.mData.get(0, t1024);
            nLut(in.mData, out.mData, w, t1024, x0, x1, y0, y1);
        } else {
            throw new RSRuntimeException("Script has no kernel " + slot);
        }
    }

    /** The input allocation the script holds in variable {@code slot}. */
    private static Allocation input(Script s, int slot) {
        if (!(s.mVars.get(slot) instanceof Allocation a)) {
            throw new RSIllegalArgumentException("Input allocation not set.");
        }
        RenderScript.pull(a);
        return a;
    }

    private static void checkSameSize(Allocation in, Allocation out) {
        if (in.mType.getX() != out.mType.getX() || in.mType.getY() != out.mType.getY()) {
            throw new RSIllegalArgumentException("Input and output sizes differ.");
        }
    }

    /** {@code in}'s cells, copied when the kernel writes them while reading neighbors. */
    private static ByteBuffer distinct(Allocation in, Allocation out) {
        if (in != out) {
            return in.mData;
        }
        ByteBuffer copy = Allocation.newData(in.mData.capacity());
        copy.put(0, in.mData, 0, in.mData.capacity());
        return copy;
    }

    private static boolean isFloat(Element e) {
        return e.getDataType() == Element.DataType.FLOAT_32;
    }

    /** The first {@code n} floats of a packed variable (zeros until set). */
    private static float[] floats(Script s, int slot, int n) {
        float[] f = new float[n];
        if (s.mVars.get(slot) instanceof byte[] b) {
            ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    .get(f, 0, Math.min(n, b.length / 4));
        }
        return f;
    }

    private static native void nBlur(ByteBuffer in, ByteBuffer out, int w, int h, int channels,
            float radius, int x0, int x1, int y0, int y1);

    private static native void nConvolve(ByteBuffer in, ByteBuffer out, int w, int h, int vec,
            boolean isFloat, float[] coeffs, int size, int x0, int x1, int y0, int y1);

    private static native void nColorMatrix(ByteBuffer in, ByteBuffer out, int w, int h, int x0,
            int x1, int y0, int y1, int inVec, boolean inFloat, int outVec, boolean outFloat,
            float[] matrix, float[] add);

    private static native void nResize(ByteBuffer in, ByteBuffer out, int inW, int inH,
            int outW, int outH, int vec, boolean isFloat, int x0, int x1, int y0, int y1);

    private static native void nYuvToRgb(ByteBuffer in, ByteBuffer out, int w, int h,
            int format, int x0, int x1, int y0, int y1);

    private static native void nBlend(ByteBuffer in, ByteBuffer out, int w, int mode, int x0,
            int x1, int y0, int y1);

    private static native void nLut(ByteBuffer in, ByteBuffer out, int w, byte[] table, int x0,
            int x1, int y0, int y1);
}
