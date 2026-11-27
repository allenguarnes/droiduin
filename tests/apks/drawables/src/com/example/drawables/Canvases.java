package com.example.drawables;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Matrix44;
import android.graphics.Paint;
import android.graphics.PaintFlagsDrawFilter;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.util.Log;

/**
 * Graphics primitives without resources, one log line per area: regions and xfermodes, Matrix
 * math (SkMatrix results), a Canvas drawing into a bitmap, Canvas gaps (draw filters,
 * Matrix44, drawDoubleRoundRect), batched bitmap canvases (one timing
 * I/ line), long colors and color spaces, Path.op, ColorMatrix math and its color filter.
 */
final class Canvases {
    private static final String TAG = MainActivity.TAG;

    private Canvases() {}

    static void run() {
        Region region = new Region(0, 0, 10, 10);
        region.op(new Rect(5, 5, 20, 20), Region.Op.INTERSECT);
        Paint paint = new Paint();
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        Log.d(TAG, "graphics region=" + region.getBounds().toShortString()
                + " xfermode=" + (paint.getXfermode() != null));
        matrix();
        canvas();
        canvasGaps();
        canvasBatch();
        longColors();
        pathOp();
        pathShapes();
        colorMatrix();
    }

    private static String values(Matrix m) {
        float[] v = new float[9];
        m.getValues(v);
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < 9; i++) {
            float r = Math.round(v[i] * 1000) / 1000f;
            b.append(i == 0 ? "" : ",").append(r == 0 ? "0" : Float.toString(r).replace(".0", ""));
        }
        return b.append("]").toString();
    }

    /** SkMatrix results: rect-to-rect fits, poly-to-poly, inverse, mapped rects and vectors. */
    private static void matrix() {
        RectF src = new RectF(0, 0, 100, 50);
        RectF dst = new RectF(0, 0, 200, 200);
        Matrix m = new Matrix();
        StringBuilder line = new StringBuilder("matrix");
        for (Matrix.ScaleToFit stf : Matrix.ScaleToFit.values()) {
            m.setRectToRect(src, dst, stf);
            line.append(' ').append(stf).append('=').append(values(m));
        }
        boolean empty = m.setRectToRect(new RectF(), dst, Matrix.ScaleToFit.FILL);
        line.append(" empty=").append(empty).append(m.isIdentity());
        m.setPolyToPoly(new float[] {0, 0, 1, 0}, 0, new float[] {0, 0, 0, 2}, 0, 2);
        line.append(" poly2=").append(values(m));
        m.setPolyToPoly(new float[] {0, 0, 1, 0, 0, 1}, 0, new float[] {1, 1, 3, 1, 2, 4}, 0, 3);
        line.append(" poly3=").append(values(m));
        float[] quad = {0, 0, 10, 0, 8, 10, 2, 10};
        boolean ok4 = m.setPolyToPoly(new float[] {0, 0, 10, 0, 10, 10, 0, 10}, 0, quad, 0, 4);
        float[] pts = {0, 0, 10, 0, 10, 10, 0, 10};
        m.mapPoints(pts);
        boolean hit = true;
        for (int i = 0; i < 8; i++) {
            hit &= Math.abs(pts[i] - quad[i]) < 1e-3f;
        }
        line.append(" poly4=").append(ok4).append(hit).append(m.isAffine())
                .append(" poly5=");
        try {
            m.setPolyToPoly(new float[10], 0, new float[10], 0, 5);
            line.append("accepted");
        } catch (IllegalArgumentException e) {
            line.append("IllegalArgument");
        }
        Matrix a = new Matrix();
        a.setScale(2, 4);
        a.postTranslate(10, 20);
        Matrix inv = new Matrix();
        line.append(" inv=").append(a.invert(inv)).append(values(inv));
        a.setRotate(90);
        RectF r = new RectF(0, 0, 10, 20);
        line.append(" mapRect=").append(a.mapRect(r)).append(r.toShortString());
        a.setSkew(1, 0);
        r.set(0, 0, 10, 10);
        line.append(" skew=").append(a.mapRect(r)).append(r.toShortString());
        a.setSinCos(1, 0, 5, 5);
        line.append(" sincos=").append(values(a));
        float[] vec = {1, 0};
        a.setTranslate(5, 5);
        a.mapVectors(vec);
        Matrix z = new Matrix();
        z.setValues(new float[] {-0f, 0, 0, 0, 1, 0, 0, 0, 1});
        Matrix zero = new Matrix();
        zero.setScale(0, 1);
        line.append(" vec=").append(vec[0]).append(',').append(vec[1])
                .append(" eq=").append(z.equals(zero)).append(z.hashCode() == zero.hashCode())
                .append(" stays=").append(zero.rectStaysRect());
        Log.d(TAG, line.toString());
    }

    private static void canvas() {
        Canvas c = new Canvas();
        String empty = c.getWidth() + "x" + c.getHeight();
        c.drawColor(0xff000000);
        Bitmap bm = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        c.setBitmap(bm);
        c.drawColor(0xff0000ff);
        Paint p = new Paint();
        p.setColor(0xffff0000);
        c.save();
        c.translate(2, 0);
        c.drawRect(0, 0, 2, 2, p);
        c.restore();
        c.translate(0, 2);
        c.clipRect(0, 0, 1, 2);
        c.drawColor(0xff00ff00);
        p.setColor(0xffffff00);
        c.drawRect(0, 0, 4, 2, p);
        StringBuilder px = new StringBuilder();
        for (int[] at : new int[][] {{0, 0}, {2, 0}, {3, 1}, {1, 1}, {0, 2}, {1, 2}, {0, 3}}) {
            px.append(' ').append(Integer.toHexString(bm.getPixel(at[0], at[1])));
        }
        Bitmap small = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        new Canvas(small).drawBitmap(bm, -1, -1, null);
        px.append(" small=").append(Integer.toHexString(small.getPixel(0, 0)));
        String immutable;
        try {
            new Canvas(Bitmap.createBitmap(bm, 0, 0, 2, 2).copy(Bitmap.Config.ARGB_8888, false));
            immutable = "ok";
        } catch (IllegalStateException e) {
            immutable = "IllegalState";
        }
        // asShared: an immutable bitmap is itself, a mutable one an immutable copy.
        Bitmap frozen = bm.copy(Bitmap.Config.ARGB_8888, false);
        Bitmap sharedCopy = bm.asShared();
        String shared = (frozen.asShared() == frozen) + "," + (sharedCopy != bm) + ","
                + sharedCopy.isMutable() + "," + Integer.toHexString(sharedCopy.getPixel(2, 0));
        Log.d(TAG, "canvas empty=" + empty + " size=" + c.getWidth() + "x" + c.getHeight()
                + " pixels" + px + " immutable=" + immutable + " shared=" + shared);
    }

    /**
     * A bitmap canvas is not hardware accelerated; drawDoubleRoundRect with one radius per
     * rect draws the ring between them; a PaintFlagsDrawFilter clearing ANTI_ALIAS_FLAG leaves
     * a circle's edge hard (only empty or full pixels); concat(Matrix44) of a 90 degree turn
     * about the center moves a top band to the right.
     */
    private static void canvasGaps() {
        Bitmap bm = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        boolean accelerated = c.isHardwareAccelerated();
        Paint p = new Paint();
        p.setColor(0xffff0000);
        c.drawDoubleRoundRect(new RectF(0, 0, 20, 20), 4, 4, new RectF(5, 5, 15, 15), 2, 2, p);
        String ring = Integer.toHexString(bm.getPixel(2, 10)) + ","
                + Integer.toHexString(bm.getPixel(10, 10)) + ","
                + Integer.toHexString(bm.getPixel(0, 0));

        Paint aa = new Paint(Paint.ANTI_ALIAS_FLAG);
        aa.setColor(0xff0000ff);
        bm.eraseColor(0);
        c.drawCircle(10, 10, 7.5f, aa);
        boolean softEdge = hasPartialAlpha(bm);
        PaintFlagsDrawFilter noAa = new PaintFlagsDrawFilter(Paint.ANTI_ALIAS_FLAG, 0);
        c.setDrawFilter(noAa);
        bm.eraseColor(0);
        c.drawCircle(10, 10, 7.5f, aa);
        boolean filteredSoft = hasPartialAlpha(bm);
        boolean kept = c.getDrawFilter() == noAa && aa.isAntiAlias();
        c.setDrawFilter(null);

        bm.eraseColor(0);
        Matrix44 m = new Matrix44();
        m.translate(10, 10, 0).rotate(90, 0, 0, 1).translate(-10, -10, 0);
        c.save();
        c.concat(m);
        c.drawRect(0, 0, 20, 5, p);
        Matrix mirrored = c.getMatrix();
        c.restore();
        String turned = Integer.toHexString(bm.getPixel(18, 10)) + ","
                + Integer.toHexString(bm.getPixel(10, 2));
        float[] v = new float[9];
        mirrored.getValues(v);
        Log.d(TAG, "canvas gaps accelerated=" + accelerated + " doubleRoundRect=" + ring
                + " drawFilter aa=" + softEdge + " filtered=" + filteredSoft + " kept=" + kept
                + " matrix44=" + turned + " mirrored=" + Math.round(v[0]) + "," + Math.round(v[1])
                + "," + Math.round(v[2]));
    }

    private static boolean hasPartialAlpha(Bitmap bm) {
        for (int y = 0; y < bm.getHeight(); y++) {
            for (int x = 0; x < bm.getWidth(); x++) {
                int a = bm.getPixel(x, y) >>> 24;
                if (a != 0 && a != 255) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Bitmap canvases batch their draws until the pixels are read: many draws then a read, a
     * path clip and a difference clip that stay exact across reads (also inside a save), the
     * generation id, a worker thread drawing while this one reads. Times a 500-op draw + read.
     */
    private static void canvasBatch() {
        Bitmap bm = Bitmap.createBitmap(25, 20, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint();
        long best = Long.MAX_VALUE;
        int last = 0;
        for (int rep = 0; rep < 30; rep++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < 500; i++) {
                p.setColor(0xff000000 | i);
                c.drawRect(i % 25, i / 25, i % 25 + 1, i / 25 + 1, p);
            }
            last = bm.getPixel(24, 19);
            best = Math.min(best, System.nanoTime() - t0);
        }
        String many = Integer.toHexString(bm.getPixel(0, 0)) + "," + Integer.toHexString(last);

        Bitmap clip = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        clip.eraseColor(0xffffffff);
        int gen0 = clip.getGenerationId();
        Canvas cc = new Canvas(clip);
        android.graphics.Path circle = new android.graphics.Path();
        circle.addCircle(10, 10, 8, android.graphics.Path.Direction.CW);
        cc.clipPath(circle);
        cc.clipOutRect(9, 9, 11, 11);
        p.setColor(0xffff0000);
        for (int i = 0; i < 50; i++) {
            cc.drawPaint(p);
        }
        int genPending = clip.getGenerationId();
        String first = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(10, 10)) + ","
                + Integer.toHexString(clip.getPixel(10, 5));
        int gen1 = clip.getGenerationId();
        cc.save();
        cc.translate(1, 0);
        cc.clipRect(0, 0, 10, 20);
        p.setColor(0xff0000ff);
        cc.drawPaint(p);
        String inSave = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(6, 10));
        cc.drawPaint(p);
        cc.restore();
        p.setColor(0xff00ff00);
        cc.drawPaint(p);
        String after = Integer.toHexString(clip.getPixel(3, 3)) + ","
                + Integer.toHexString(clip.getPixel(10, 10)) + ","
                + Integer.toHexString(clip.getPixel(14, 10));

        final Bitmap shared = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        final Canvas wc = new Canvas(shared);
        final int[] errors = {0};
        Thread worker = new Thread(() -> {
            Paint wp = new Paint();
            for (int i = 0; i < 2000; i++) {
                wp.setColor(0xff000000 | (i & 0xff));
                wc.save();
                wc.clipRect(0, 0, 4, 8);
                wc.drawRect(0, 0, 8, 8, wp);
                wc.restore();
            }
            wp.setColor(0xff123456);
            wc.drawPaint(wp);
        });
        worker.start();
        int reads = 0;
        while (worker.isAlive()) {
            try {
                int px = shared.getPixel(6, 0);
                if (px != 0 && px != 0xff123456) {
                    errors[0]++;
                }
            } catch (RuntimeException e) {
                errors[0]++;
            }
            reads++;
        }
        try {
            worker.join();
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "canvas batch many=" + many + " clip=" + first + " inSave=" + inSave
                + " after=" + after + " gen pending=" + (genPending == gen0) + " flushed="
                + (gen1 != gen0) + " worker=" + Integer.toHexString(shared.getPixel(1, 1))
                + "," + Integer.toHexString(shared.getPixel(6, 1)) + " errors=" + errors[0]);
        Log.i(TAG, "canvas batch 500 ops + read " + best / 1000 + " us (best of 30), worker reads "
                + reads);
    }

    /** Long colors and color spaces (AOSP math), a long paint color and a drawn shadow layer. */
    private static void longColors() {
        android.graphics.ColorSpace srgb =
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
        android.graphics.ColorSpace p3 =
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3);
        long packed = android.graphics.Color.pack(0xff336699);
        long red = android.graphics.Color.pack(1f, 0f, 0f, 1f, p3);
        float[] lin = android.graphics.ColorSpace.connect(srgb,
                android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.LINEAR_SRGB))
                .transform(0.5f, 0.5f, 0.5f);
        Paint p = new Paint();
        p.setColor(red);
        String paint = Integer.toHexString(p.getColor()) + "," + (p.getColorLong() == red);
        p.setColor(0xff00ff00);
        paint += "," + (p.getColorLong() == android.graphics.Color.pack(0xff00ff00));
        Bitmap bm = Bitmap.createBitmap(20, 12, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        p.setColor(0xffff0000);
        p.setShadowLayer(1, 8, 0, android.graphics.Color.pack(0xff0000ff));
        c.drawRect(2, 4, 8, 8, p);
        String shadow = p.getShadowLayerRadius() + "," + p.getShadowLayerDx() + ","
                + Integer.toHexString(p.getShadowLayerColor()) + " drawn="
                + Integer.toHexString(bm.getPixel(5, 6)) + "," + Integer.toHexString(bm.getPixel(13, 6))
                + "," + Integer.toHexString(bm.getPixel(5, 1));
        p.clearShadowLayer();
        Log.d(TAG, "colors srgb=" + android.graphics.Color.isSrgb(packed) + " red="
                + android.graphics.Color.red(packed) + " argb="
                + Integer.toHexString(android.graphics.Color.toArgb(packed)) + " p3="
                + android.graphics.Color.colorSpace(red).getName() + ","
                + android.graphics.Color.isSrgb(red) + ","
                + android.graphics.Color.isWideGamut(red) + " p3red="
                + Integer.toHexString(android.graphics.Color.toArgb(red)) + " valueOf="
                + android.graphics.Color.valueOf(red).getColorSpace().getId() + " convert="
                + android.graphics.Color.valueOf(android.graphics.Color.convert(0xffff0000, p3))
                + " linear=" + String.format(java.util.Locale.ROOT, "%.4f", lin[0])
                + " paint=" + paint + " shadow=" + shadow + " cleared="
                + p.getShadowLayerRadius());
    }

    /**
     * Path.isConvex (a rect, a concave L, two contours), a gradient of long colors (as their
     * sRGB values) and text drawn along a vertical path (its glyphs turned to the right of it,
     * none on the left).
     */
    private static void pathShapes() {
        Path rect = new Path();
        rect.addRect(0, 0, 10, 10, Path.Direction.CW);
        Path l = new Path();
        l.moveTo(0, 0);
        l.lineTo(10, 0);
        l.lineTo(10, 5);
        l.lineTo(5, 5);
        l.lineTo(5, 10);
        l.lineTo(0, 10);
        l.close();
        Path two = new Path(rect);
        two.addRect(20, 0, 30, 10, Path.Direction.CW);
        Bitmap bm = Bitmap.createBitmap(40, 120, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint();
        p.setShader(new android.graphics.LinearGradient(0, 0, 40, 0,
                new long[] {android.graphics.Color.pack(0xffff0000),
                        android.graphics.Color.pack(0xff0000ff)}, null,
                android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 40, 4, p);
        String gradient = Integer.toHexString(bm.getPixel(0, 2)) + ","
                + Integer.toHexString(bm.getPixel(39, 2));
        Paint text = new Paint();
        text.setColor(0xff000000);
        text.setTextSize(16);
        Path down = new Path();
        down.moveTo(20, 10);
        down.lineTo(20, 110);
        c.drawTextOnPath("IIII", down, 0, 0, text);
        boolean along = false;
        boolean beside = false;
        for (int y = 10; y < 110; y++) {
            along |= ink(bm, 18, 34, y);
            beside |= ink(bm, 0, 14, y);
        }
        Log.d(TAG, "pathShapes convex=" + rect.isConvex() + "," + l.isConvex() + ","
                + two.isConvex() + " longGradient=" + gradient + " textOnPath=" + along + ","
                + beside + "," + text.getTextAlign());
    }

    /** Whether any pixel of row {@code y} in [{@code x0}, {@code x1}) has ink. */
    private static boolean ink(Bitmap bm, int x0, int x1, int y) {
        for (int x = x0; x < x1; x++) {
            if (bm.getPixel(x, y) != 0) {
                return true;
            }
        }
        return false;
    }

    /** Path.op bounds and a drawn difference. */
    private static void pathOp() {
        StringBuilder sb = new StringBuilder("pathOp");
        Path a = new Path();
        a.addRect(0, 0, 4, 4, Path.Direction.CW);
        Path b = new Path();
        b.addRect(2, 2, 6, 6, Path.Direction.CW);
        RectF bounds = new RectF();
        Path r = new Path();
        sb.append(" intersect=").append(r.op(a, b, Path.Op.INTERSECT));
        r.computeBounds(bounds, true);
        sb.append(bounds.toShortString());
        Path diff = new Path(a);
        diff.op(b, Path.Op.DIFFERENCE);
        diff.computeBounds(bounds, true);
        sb.append(" difference=").append(bounds.toShortString());
        Path union = new Path(a);
        union.op(b, Path.Op.UNION);
        union.computeBounds(bounds, true);
        sb.append(" union=").append(bounds.toShortString());
        Path far = new Path(b);
        far.offset(10, 0);
        Path none = new Path(a);
        none.op(far, Path.Op.INTERSECT);
        Path circle = new Path();
        circle.addCircle(3, 3, 3, Path.Direction.CW);
        Path xor = new Path();
        xor.op(circle, a, Path.Op.XOR);
        xor.computeBounds(bounds, true);
        sb.append(" empty=").append(none.isEmpty()).append(" xor=").append(bounds.toShortString());
        Bitmap bm = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888);
        Paint fill = new Paint();
        fill.setColor(0xff00ff00);
        new Canvas(bm).drawPath(diff, fill);
        sb.append(" pixels ").append(Integer.toHexString(bm.getPixel(1, 1))).append(' ')
                .append(Integer.toHexString(bm.getPixel(3, 3))).append(' ')
                .append(Integer.toHexString(bm.getPixel(3, 1)));
        Log.d(TAG, sb.toString());
    }

    /**
     * ColorMatrix math (concat order, rotate, YUV round trip) and its filter drawn into a
     * bitmap: saturation 0 turns red gray, scale halves green, an inverting matrix (translation
     * 255) turns red cyan.
     */
    private static void colorMatrix() {
        StringBuilder sb = new StringBuilder("colorMatrix");
        ColorMatrix scale = new ColorMatrix();
        scale.setScale(2, 1, 1, 1);
        ColorMatrix shift = new ColorMatrix(new float[] {
                1, 0, 0, 0, 10, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0});
        ColorMatrix post = new ColorMatrix(scale);
        post.postConcat(shift); // scale, then shift: r*2 + 10
        ColorMatrix pre = new ColorMatrix(scale);
        pre.preConcat(shift); // shift, then scale: (r + 10)*2
        sb.append(" post=").append(post.getArray()[0]).append(',').append(post.getArray()[4])
                .append(" pre=").append(pre.getArray()[0]).append(',').append(pre.getArray()[4]);
        ColorMatrix rot = new ColorMatrix();
        rot.setRotate(2, 90);
        sb.append(" rotate=").append(Math.round(rot.getArray()[1])).append(',')
                .append(Math.round(rot.getArray()[5]));
        ColorMatrix yuv = new ColorMatrix();
        yuv.setRGB2YUV();
        ColorMatrix rgb = new ColorMatrix();
        rgb.setYUV2RGB();
        rgb.preConcat(yuv);
        sb.append(" yuvRoundTrip=").append(Math.abs(rgb.getArray()[0] - 1) < 1e-3
                && Math.abs(rgb.getArray()[1]) < 1e-3);
        sb.append(" equals=").append(new ColorMatrix().equals(new ColorMatrix(new ColorMatrix())));
        ColorMatrix gray = new ColorMatrix();
        gray.setSaturation(0);
        ColorMatrix half = new ColorMatrix();
        half.setScale(1, 0.5f, 1, 1);
        float[] invert = {-1, 0, 0, 0, 255, 0, -1, 0, 0, 255, 0, 0, -1, 0, 255, 0, 0, 0, 1, 0};
        ColorMatrixColorFilter[] filters = {new ColorMatrixColorFilter(gray),
                new ColorMatrixColorFilter(half), new ColorMatrixColorFilter(invert)};
        int[] colors = {0xffff0000, 0xff00ff00, 0xffff0000};
        sb.append(" pixels");
        for (int i = 0; i < filters.length; i++) {
            Bitmap bm = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            Paint p = new Paint();
            p.setColor(colors[i]);
            p.setColorFilter(filters[i]);
            new Canvas(bm).drawRect(0, 0, 4, 4, p);
            sb.append(' ').append(Integer.toHexString(bm.getPixel(2, 2)));
        }
        ColorMatrix back = new ColorMatrix();
        filters[0].getColorMatrix(back);
        sb.append(" get=").append(back.equals(gray));
        Log.d(TAG, sb.toString());
    }
}
