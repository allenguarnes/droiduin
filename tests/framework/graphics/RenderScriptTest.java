import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.renderscript.Allocation;
import android.renderscript.Element;
import android.renderscript.Float4;
import android.renderscript.Matrix4f;
import android.renderscript.RSRuntimeException;
import android.renderscript.RenderScript;
import android.renderscript.Script;
import android.renderscript.ScriptC;
import android.renderscript.ScriptIntrinsicBlend;
import android.renderscript.ScriptIntrinsicBlur;
import android.renderscript.ScriptIntrinsicColorMatrix;
import android.renderscript.ScriptIntrinsicConvolve3x3;
import android.renderscript.ScriptIntrinsicConvolve5x5;
import android.renderscript.ScriptIntrinsicLUT;
import android.renderscript.ScriptIntrinsicResize;
import android.renderscript.ScriptIntrinsicYuvToRGB;
import android.renderscript.Type;
import java.nio.ByteBuffer;

/**
 * RenderScript on the CPU driver: allocations over bitmaps and arrays, the intrinsic kernels'
 * pixels against the reference driver's arithmetic (blur against a Java Gaussian of AOSP's
 * weights), launch options, compiled scripts failing as without a driver, then blur timings
 * (1080x1920 at radius 25).
 */
public class RenderScriptTest {
    static int failures;

    public static void main(String[] args) throws Exception {
        RenderScript rs = RenderScript.create(new App());
        allocations(rs);
        blur(rs);
        kernels(rs);
        scriptC(rs);
        perf(rs);
        if (failures > 0) {
            System.out.println(failures + " FAILED");
            System.exit(1);
        }
        System.out.println("renderscript: all checks passed");
    }

    /** An application context targeting API 35. */
    static class App extends ContextWrapper {
        App() {
            super(null);
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public ApplicationInfo getApplicationInfo() {
            ApplicationInfo info = new ApplicationInfo();
            info.targetSdkVersion = 35;
            return info;
        }
    }

    static void allocations(RenderScript rs) {
        check("element sizes", Element.U8_4(rs).getBytesSize() == 4
                && Element.U8_3(rs).getBytesSize() == 4 && Element.F32_3(rs).getBytesSize() == 16
                && Element.RGB_565(rs).getBytesSize() == 2 && Element.U8_4(rs) == Element.U8_4(rs)
                && Element.RGBA_8888(rs).isCompatible(Element.U8_4(rs)));
        Type t = new Type.Builder(rs, Element.I32(rs)).setX(4).setY(3).create();
        Allocation a = Allocation.createTyped(rs, t);
        int[] in = new int[12];
        for (int i = 0; i < in.length; i++) {
            in[i] = i * 7 - 20;
        }
        a.copyFrom(in);
        int[] out = new int[12];
        a.copyTo(out);
        int[] row = new int[2];
        a.copy2DRangeTo(1, 2, 2, 1, row);
        check("int round trip " + java.util.Arrays.toString(out) + " row " + row[0],
                java.util.Arrays.equals(in, out) && row[0] == in[9] && row[1] == in[10]);
        check("type", a.getType().getX() == 4 && a.getType().getY() == 3
                && a.getType().getCount() == 12 && a.getBytesSize() == 48);
        ByteBuffer bb = a.getByteBuffer();
        check("byte buffer " + bb.order(java.nio.ByteOrder.nativeOrder()).getInt(4 * 5),
                bb.getInt(4 * 5) == in[5] && a.getStride() == 16);

        // float3 cells are padded to 4; auto padding packs arrays as 3 components.
        Allocation f3 = Allocation.createSized(rs, Element.F32_3(rs), 2);
        f3.setAutoPadding(true);
        f3.copyFrom(new float[] {1, 2, 3, 4, 5, 6});
        float[] back = new float[6];
        f3.copyTo(back);
        check("vec3 padding " + java.util.Arrays.toString(back),
                back[3] == 4 && back[5] == 6 && f3.getByteBuffer().getFloat(16) == 4);

        Bitmap b = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888);
        b.setPixel(1, 1, 0xff102030);
        Allocation ab = Allocation.createFromBitmap(rs, b);
        byte[] px = new byte[24];
        ab.copyTo(px);
        check("bitmap as RGBA", ab.getElement().isCompatible(Element.RGBA_8888(rs))
                && px[16] == 0x10 && px[17] == 0x20 && px[18] == 0x30 && px[19] == (byte) 0xff);
        // A shared allocation writes through to its bitmap.
        ab.copy1DRangeFrom(0, 1, new byte[] {(byte) 0xff, 0, 0, (byte) 0xff});
        check("shared write-through " + Integer.toHexString(b.getPixel(0, 0)),
                b.getPixel(0, 0) == 0xffff0000);
        ab.destroy();
        boolean threw = false;
        try {
            ab.copyTo(px);
        } catch (RuntimeException expected) {
            threw = true;
        }
        check("destroyed", threw);
    }

    /** RenderScript's Gaussian (AOSP weights) of one channel, edges clamped. */
    static double refBlur(int[][] img, int x, int y, float radius) {
        int h = img.length, w = img[0].length, r = (int) Math.ceil(radius);
        double sigma = 0.4 * radius + 0.6, sum = 0;
        double[] k = new double[2 * r + 1];
        for (int i = -r; i <= r; i++) {
            k[i + r] = Math.exp(-(i * i) / (2 * sigma * sigma));
            sum += k[i + r];
        }
        double acc = 0;
        for (int dy = -r; dy <= r; dy++) {
            for (int dx = -r; dx <= r; dx++) {
                int sy = Math.min(Math.max(y + dy, 0), h - 1);
                int sx = Math.min(Math.max(x + dx, 0), w - 1);
                acc += img[sy][sx] * k[dy + r] * k[dx + r];
            }
        }
        return acc / (sum * sum);
    }

    static void blur(RenderScript rs) {
        int w = 40, h = 30;
        Bitmap src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[][] red = new int[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                red[y][x] = x < 20 ? 255 : (y * 8) & 0xff;
                src.setPixel(x, y, Color.argb(255, red[y][x], 0, 0));
            }
        }
        Bitmap dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Allocation in = Allocation.createFromBitmap(rs, src);
        Allocation out = Allocation.createFromBitmap(rs, dst);
        ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
        blur.setRadius(6.5f);
        blur.setInput(in);
        blur.forEach(out);
        out.copyTo(dst);
        int worst = 0;
        for (int[] p : new int[][] {{0, 0}, {19, 10}, {21, 15}, {39, 29}, {10, 5}, {30, 2}}) {
            int got = Color.red(dst.getPixel(p[0], p[1]));
            int want = (int) Math.round(refBlur(red, p[0], p[1], 6.5f));
            worst = Math.max(worst, Math.abs(got - want));
        }
        check("blur vs reference (worst " + worst + ")", worst <= 1
                && Color.alpha(dst.getPixel(5, 5)) == 255);

        // A launch window leaves the cells outside it alone.
        Allocation part = Allocation.createTyped(rs, in.getType());
        blur.forEach(part, new Script.LaunchOptions().setX(0, 10).setY(0, 10));
        byte[] cells = new byte[w * h * 4];
        part.copyTo(cells);
        check("launch window", cells[(5 * w + 5) * 4] != 0 && cells[(20 * w + 30) * 4] == 0);

        // A single-channel blur.
        Allocation a8 = Allocation.createSized(rs, Element.U8(rs), 16);
        Type t8 = new Type.Builder(rs, Element.U8(rs)).setX(4).setY(4).create();
        Allocation g = Allocation.createTyped(rs, t8), gb = Allocation.createTyped(rs, t8);
        byte[] cell = new byte[16];
        cell[5] = (byte) 160;
        g.copyFrom(cell);
        ScriptIntrinsicBlur b1 = ScriptIntrinsicBlur.create(rs, Element.U8(rs));
        b1.setRadius(1);
        b1.setInput(g);
        b1.forEach(gb);
        gb.copyTo(cell);
        check("U8 blur keeps the sum", Math.abs(sum(cell) - 160) <= 8 && (cell[5] & 0xff) < 160
                && cell[15] == 0 && a8.getBytesSize() == 16);
    }

    static int sum(byte[] b) {
        int s = 0;
        for (byte v : b) {
            s += v & 0xff;
        }
        return s;
    }

    static Allocation rgba(RenderScript rs, int w, int h, int... pixels) {
        Allocation a = Allocation.createTyped(rs,
                new Type.Builder(rs, Element.U8_4(rs)).setX(w).setY(h).create());
        byte[] b = new byte[w * h * 4];
        for (int i = 0; i < pixels.length; i++) {
            b[i * 4] = (byte) Color.red(pixels[i]);
            b[i * 4 + 1] = (byte) Color.green(pixels[i]);
            b[i * 4 + 2] = (byte) Color.blue(pixels[i]);
            b[i * 4 + 3] = (byte) Color.alpha(pixels[i]);
        }
        a.copyFrom(b);
        return a;
    }

    static String cell(Allocation a, int i) {
        byte[] b = new byte[a.getBytesSize()];
        a.copyTo(b);
        return (b[i * 4] & 0xff) + "," + (b[i * 4 + 1] & 0xff) + "," + (b[i * 4 + 2] & 0xff)
                + "," + (b[i * 4 + 3] & 0xff);
    }

    static void kernels(RenderScript rs) {
        // Grayscale through a color matrix, plus an add vector.
        Allocation in = rgba(rs, 2, 1, 0xff804020, 0x80ffffff);
        Allocation out = Allocation.createTyped(rs, in.getType());
        ScriptIntrinsicColorMatrix cm = ScriptIntrinsicColorMatrix.create(rs);
        cm.setGreyscale();
        cm.forEach(in, out);
        String grey = cell(out, 0);
        cm.setColorMatrix(new Matrix4f());
        cm.setAdd(new Float4(0.1f, 0, 0, 0));
        cm.forEach(in, out);
        check("color matrix grey=" + grey + " add=" + cell(out, 0),
                grey.equals("79,79,79,255") && cell(out, 0).equals("153,64,32,255")
                        && cell(out, 1).equals("255,255,255,128"));

        // Convolutions: identity keeps, a box averages.
        Allocation c3in = rgba(rs, 3, 3, 0, 0, 0, 0, 0xff909090, 0, 0, 0, 0);
        Allocation c3out = Allocation.createTyped(rs, c3in.getType());
        ScriptIntrinsicConvolve3x3 c3 = ScriptIntrinsicConvolve3x3.create(rs, Element.U8_4(rs));
        float[] box = new float[9];
        java.util.Arrays.fill(box, 1 / 9f);
        c3.setCoefficients(box);
        c3.setInput(c3in);
        c3.forEach(c3out);
        ScriptIntrinsicConvolve5x5 c5 = ScriptIntrinsicConvolve5x5.create(rs, Element.U8_4(rs));
        float[] id = new float[25];
        id[12] = 1;
        c5.setCoefficients(id);
        c5.setInput(c3in);
        Allocation c5out = Allocation.createTyped(rs, c3in.getType());
        c5.forEach(c5out);
        check("convolve box=" + cell(c3out, 0) + " id=" + cell(c5out, 4),
                cell(c3out, 0).equals("16,16,16,28") && cell(c5out, 4).equals("144,144,144,255"));

        // Bicubic resize of a flat image stays flat; corners keep their color.
        Allocation small = rgba(rs, 2, 2, 0xff0000ff, 0xff0000ff, 0xff0000ff, 0xff0000ff);
        Allocation big = Allocation.createTyped(rs,
                new Type.Builder(rs, Element.U8_4(rs)).setX(5).setY(3).create());
        ScriptIntrinsicResize resize = ScriptIntrinsicResize.create(rs);
        resize.setInput(small);
        resize.forEach_bicubic(big);
        check("resize " + cell(big, 7), cell(big, 7).equals("0,0,255,255"));

        // NV21 from a camera, as a 1D byte allocation: white then mid gray with chroma.
        int w = 4, h = 2;
        byte[] nv21 = new byte[w * h * 3 / 2];
        java.util.Arrays.fill(nv21, 0, w * h, (byte) 235);
        nv21[1] = 16;
        java.util.Arrays.fill(nv21, w * h, nv21.length, (byte) 128);
        nv21[w * h + 2] = (byte) 200; // V of the second chroma column
        Allocation yuv = Allocation.createSized(rs, Element.U8(rs), nv21.length);
        yuv.copyFrom(nv21);
        Allocation rgb = Allocation.createTyped(rs,
                new Type.Builder(rs, Element.RGBA_8888(rs)).setX(w).setY(h).create());
        ScriptIntrinsicYuvToRGB conv = ScriptIntrinsicYuvToRGB.create(rs, Element.U8_4(rs));
        conv.setInput(yuv);
        conv.forEach(rgb);
        check("yuv " + cell(rgb, 0) + " " + cell(rgb, 1) + " " + cell(rgb, 2),
                cell(rgb, 0).equals("255,255,255,255") && cell(rgb, 1).equals("0,0,0,255")
                        && cell(rgb, 2).equals("255,196,255,255"));

        // Blends: source over, multiply.
        Allocation src = rgba(rs, 1, 1, 0x80800000);
        Allocation dst = rgba(rs, 1, 1, 0xff0000ff);
        ScriptIntrinsicBlend blend = ScriptIntrinsicBlend.create(rs, Element.U8_4(rs));
        blend.forEachSrcOver(src, dst);
        String over = cell(dst, 0);
        Allocation m = rgba(rs, 1, 1, 0xff808080);
        blend.forEachMultiply(src, m);
        check("blend over=" + over + " multiply=" + cell(m, 0),
                over.equals("128,0,126,254") && cell(m, 0).equals("64,0,0,127"));

        // LUT: inverted red.
        ScriptIntrinsicLUT lut = ScriptIntrinsicLUT.create(rs, Element.U8_4(rs));
        for (int i = 0; i < 256; i++) {
            lut.setRed(i, 255 - i);
        }
        Allocation lout = Allocation.createTyped(rs, in.getType());
        lut.forEach(in, lout);
        check("lut " + cell(lout, 0), cell(lout, 0).equals("127,64,32,255"));
    }

    static class Kernel extends ScriptC {
        Kernel(RenderScript rs) {
            super(rs, "kernel", new byte[] {0x42, 0x43}, new byte[] {0x42, 0x43});
        }
    }

    static void scriptC(RenderScript rs) {
        String got = "none";
        try {
            new Kernel(rs);
        } catch (RSRuntimeException e) {
            got = e.getMessage();
        }
        check("ScriptC fails without a driver: " + got,
                got.equals("Loading of ScriptC script failed."));
    }

    static void perf(RenderScript rs) {
        int w = 1080, h = 1920;
        Bitmap src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        src.eraseColor(0xff336699);
        Bitmap dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        ScriptIntrinsicBlur blur = ScriptIntrinsicBlur.create(rs, Element.U8_4(rs));
        blur.setRadius(25);
        long best = Long.MAX_VALUE, bestKernel = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            Allocation in = Allocation.createFromBitmap(rs, src);
            Allocation out = Allocation.createTyped(rs, in.getType());
            blur.setInput(in);
            long t1 = System.nanoTime();
            blur.forEach(out);
            long t2 = System.nanoTime();
            out.copyTo(dst);
            long t3 = System.nanoTime();
            best = Math.min(best, t3 - t0);
            bestKernel = Math.min(bestKernel, t2 - t1);
        }
        check("perf output", dst.getPixel(500, 900) == 0xff336699);
        System.out.printf("renderscript blur 1080x1920 r25: kernel %.1f ms, with bitmap copies"
                + " %.1f ms (best of 5)%n", bestKernel / 1e6, best / 1e6);
    }

    static void check(String what, boolean ok) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }
}
