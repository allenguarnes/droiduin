import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlendMode;
import android.graphics.BlendModeColorFilter;
import android.graphics.ComposeShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.BlurMaskFilter;
import android.graphics.ComposePathEffect;
import android.graphics.CornerPathEffect;
import android.graphics.DashPathEffect;
import android.graphics.DiscretePathEffect;
import android.graphics.ImageDecoder;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathDashPathEffect;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.SumPathEffect;
import android.graphics.Typeface;
import android.os.ParcelFileDescriptor;
import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import javax.imageio.ImageIO;

/**
 * Records shapes, a path, gradients, clipped content and text through android.graphics.Canvas,
 * renders the list to a PNG through the debug entry, and probes pixels at known coordinates.
 * Also checks Picture recording and replay, Java-side canvas state, text measurement and
 * ImageDecoder, and prints timings.
 * Args: output directory.
 */
public class GraphicsTest {
    static int failures;

    public static void main(String[] args) throws Exception {
        File out = new File(args[0], "graphics.png");
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(200, 200);
        check("size", c.getWidth() == 200 && c.getHeight() == 200);
        check("save count starts at 1", c.getSaveCount() == 1);

        c.drawColor(Color.WHITE);
        Paint red = new Paint();
        red.setColor(Color.RED);
        c.drawRect(10, 10, 60, 60, red);

        Paint blue = new Paint();
        blue.setColor(0xFF0000FF);
        c.drawCircle(150, 40, 30, blue);

        Path tri = new Path();
        tri.moveTo(10, 110);
        tri.lineTo(60, 110);
        tri.lineTo(10, 160);
        tri.close();
        Paint green = new Paint();
        green.setColor(Color.GREEN);
        c.drawPath(tri, green);

        Path oval = new Path();
        oval.addOval(110, 110, 190, 150, Path.Direction.CW);
        Paint magenta = new Paint();
        magenta.setColor(Color.MAGENTA);
        c.drawPath(oval, magenta);

        Paint grad = new Paint();
        grad.setShader(new LinearGradient(0, 0, 100, 0, Color.RED, Color.BLUE,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 170, 100, 200, grad);
        // A fade from Color.TRANSPARENT (transparent black) to white over white: colors
        // interpolate premultiplied, as hwui makes gradients, so no gray middle.
        Paint fade = new Paint();
        fade.setShader(new LinearGradient(0, 0, 200, 0, Color.TRANSPARENT, Color.WHITE,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 200, 6, fade);

        int saved = c.save();
        check("save returns previous count", saved == 1 && c.getSaveCount() == 2);
        c.clipRect(120, 160, 160, 200);
        Rect clip = rect();
        check("clip bounds after clipRect", c.getClipBounds(clip)
                && clip.left == 120 && clip.top == 160 && clip.right == 160 && clip.bottom == 200);
        Paint black = new Paint();
        black.setColor(Color.BLACK);
        c.drawRect(100, 160, 200, 200, black);
        c.restore();
        c.getClipBounds(clip);
        check("clip restored", c.getSaveCount() == 1 && clip.left == 0 && clip.right == 200);

        c.save();
        c.translate(10, 20);
        c.getClipBounds(clip);
        check("clip bounds are local", clip.left == -10 && clip.top == -20
                && clip.right == 190 && clip.bottom == 180);
        check("quickReject", c.quickReject(-100, -100, -20, -30)
                && !c.quickReject(0, 0, 5, 5));
        c.restore();

        // A filtered paint: blue tinted to yellow with SRC_IN.
        Paint tinted = new Paint();
        tinted.setColor(0xFF0000FF);
        tinted.setColorFilter(new PorterDuffColorFilter(Color.YELLOW, PorterDuff.Mode.SRC_IN));
        c.drawRect(180, 80, 195, 95, tinted);

        Paint text = new Paint();
        text.setColor(Color.BLACK);
        text.setTextSize(30);
        c.drawText("Hi", 70, 95, text);
        dl.endRecording();

        Debug.renderPng(dl, 200, 200, out.getPath());
        BufferedImage img = ImageIO.read(out);
        probe(img, 35, 35, Color.RED, "rect");
        probe(img, 5, 5, Color.WHITE, "background");
        probe(img, 150, 40, 0xFF0000FF, "circle center");
        probe(img, 150 + 28, 40 + 28, Color.WHITE, "outside circle");
        probe(img, 20, 120, Color.GREEN, "triangle");
        probe(img, 55, 155, Color.WHITE, "outside triangle");
        probe(img, 150, 130, Color.MAGENTA, "oval");
        probe(img, 112, 112, Color.WHITE, "oval corner");
        probe(img, 140, 180, Color.BLACK, "clipped rect inside clip");
        probe(img, 110, 180, Color.WHITE, "clipped rect left of clip");
        probe(img, 180, 180, Color.WHITE, "clipped rect right of clip");
        probe(img, 187, 87, Color.YELLOW, "color filter");
        int fadeMid = img.getRGB(100, 3);
        check("premultiplied fade " + hex(fadeMid), Color.red(fadeMid) > 245
                && Color.green(fadeMid) > 245 && Color.blue(fadeMid) > 245);
        int left = img.getRGB(2, 185), right = img.getRGB(97, 185);
        check("gradient red to blue " + hex(left) + " " + hex(right),
                Color.red(left) > 200 && Color.blue(left) < 50
                        && Color.blue(right) > 200 && Color.red(right) < 50);

        // Text: ink inside getTextBounds at the origin, none just outside.
        Rect tb = rect();
        text.getTextBounds("Hi", 0, 2, tb);
        int ink = 0, stray = 0;
        for (int y = 60; y < 105; y++) {
            for (int x = 65; x < 130; x++) {
                int px = img.getRGB(x, y);
                boolean dark = Color.red(px) < 128 && Color.blue(px) < 128;
                boolean inside = x >= 70 + tb.left - 1 && x < 70 + tb.right + 1
                        && y >= 95 + tb.top - 1 && y < 95 + tb.bottom + 1;
                if (dark && inside) {
                    ink++;
                } else if (dark) {
                    stray++;
                }
            }
        }
        check("text ink " + ink + " stray " + stray + " bounds " + tb.left + "," + tb.top + ","
                + tb.right + "," + tb.bottom, ink > 50 && stray == 0);

        checkMeasurement(text);
        checkHelpers();
        pathEffects(new File(args[0], "patheffects.png"));
        picture(new File(args[0], "picture.png"));
        runtimeShaders(new File(args[0], "runtime.png"));
        layers(new File(args[0], "layers.png"));
        shadows(new File(args[0], "shadows.png"));
        imageDecoder(new File(args[0], "decoder.webp"));
        bench();

        if (failures > 0) {
            System.out.println(failures + " FAILED");
            System.exit(1);
        }
        System.out.println("graphics: all checks passed");
    }

    /** Path effects drawn: dashes, rounded corners, stamped shapes; then a blur mask filter. */
    static void pathEffects(File out) throws Exception {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(100, 140);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        DashPathEffect dash = new DashPathEffect(new float[] {10, 10}, 0);
        p.setPathEffect(dash);
        c.drawLine(0, 10, 100, 10, p);
        // Composed and summed effects replay as Skia's (no probes: Skia's own semantics).
        p.setPathEffect(new ComposePathEffect(new CornerPathEffect(4), dash));
        c.drawLine(0, 20, 100, 20, p);
        p.setPathEffect(new SumPathEffect(dash, new DiscretePathEffect(5, 1)));
        c.drawLine(0, 26, 100, 26, p);
        p.setPathEffect(new CornerPathEffect(20));
        c.drawRect(20, 40, 80, 100, p);
        Path stamp = new Path();
        stamp.addRect(-2, -2, 2, 2, Path.Direction.CW);
        p.setPathEffect(new PathDashPathEffect(stamp, 20, 0, PathDashPathEffect.Style.TRANSLATE));
        c.drawLine(0, 120, 100, 120, p);
        p.setPathEffect(null);
        c.drawLine(0, 130, 100, 130, p);
        // A filled square with BlurMaskFilter(6, NORMAL): soft past its edge, solid inside.
        Paint blur = new Paint();
        blur.setColor(Color.BLACK);
        blur.setMaskFilter(new BlurMaskFilter(6, BlurMaskFilter.Blur.NORMAL));
        c.drawRect(60, 40, 90, 70, blur);
        dl.endRecording();
        Debug.renderPng(dl, 100, 140, out.getPath());
        BufferedImage img = ImageIO.read(out);
        probe(img, 5, 10, Color.BLACK, "dash on");
        probe(img, 15, 10, Color.WHITE, "dash off");
        probe(img, 25, 10, Color.BLACK, "dash on again");
        probe(img, 50, 40, Color.BLACK, "rounded rect edge");
        probe(img, 21, 41, Color.WHITE, "rounded rect corner");
        probe(img, 20, 120, Color.BLACK, "stamp");
        probe(img, 10, 120, Color.WHITE, "between stamps");
        probe(img, 15, 130, Color.BLACK, "no effect after clearing");
        probe(img, 75, 55, Color.BLACK, "blurred square inside");
        int edge = img.getRGB(58, 55) & 0xFF;
        check("blur past the edge: " + hex(img.getRGB(58, 55)), edge > 0x20 && edge < 0xE0);
        boolean refused;
        try {
            new BlurMaskFilter(0, BlurMaskFilter.Blur.NORMAL);
            refused = false;
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("blur radius 0 refused", refused);
    }

    /**
     * AGSL runtime shaders, one 10x10 cell each: a color uniform, a float4 and an int uniform,
     * a bitmap child (swizzled, so the shader must have run) through setInputShader and
     * setInputBuffer, a uniform changed after the paint was drawn (the next draw shows it), a
     * runtime shader inside a ComposeShader, and a RenderEffect over a render node's content;
     * then compile and uniform errors.
     */
    static void runtimeShaders(File out) throws Exception {
        DisplayList dl = DisplayList.forWindow();
        Canvas c = dl.beginRecording(90, 10);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();

        RuntimeShader color = new RuntimeShader(
                "layout(color) uniform half4 tint; half4 main(float2 xy) { return tint; }");
        color.setColorUniform("tint", Color.RED);
        p.setShader(color);
        c.drawRect(0, 0, 10, 10, p);

        RuntimeShader floats = new RuntimeShader(
                "uniform float4 c; half4 main(float2 xy) { return half4(c); }");
        floats.setFloatUniform("c", 0, 0, 1, 1);
        p.setShader(floats);
        c.drawRect(10, 0, 20, 10, p);

        RuntimeShader ints = new RuntimeShader("uniform int mode; half4 main(float2 xy) {"
                + " return mode == 2 ? half4(0, 1, 0, 1) : half4(1, 0, 0, 1); }");
        ints.setIntUniform("mode", 2);
        p.setShader(ints);
        c.drawRect(20, 0, 30, 10, p);

        Bitmap bm = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        bm.eraseColor(Color.RED);
        String swizzle = "uniform shader img; half4 main(float2 xy) { return img.eval(xy).bgra; }";
        RuntimeShader input = new RuntimeShader(swizzle);
        BitmapShader bs = new BitmapShader(bm, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        input.setInputShader("img", bs);
        p.setShader(input);
        c.drawRect(30, 0, 40, 10, p);
        RuntimeShader buffer = new RuntimeShader(swizzle);
        buffer.setInputBuffer("img", bs);
        p.setShader(buffer);
        c.drawRect(40, 0, 50, 10, p);

        // Same paint and shader, uniform changed between draws.
        p.setShader(floats);
        c.drawRect(50, 0, 60, 10, p);
        floats.setFloatUniform("c", new float[] {0, 1, 0, 1});
        c.drawRect(60, 0, 70, 10, p);

        p.setShader(new ComposeShader(ints, color, BlendMode.DST_OVER));
        c.drawRect(70, 0, 80, 10, p);

        RenderNode node = new RenderNode("effect");
        node.setPosition(80, 0, 90, 10);
        Canvas nc = node.beginRecording();
        nc.drawColor(Color.RED);
        node.endRecording();
        RuntimeShader content = new RuntimeShader(
                "uniform shader content; uniform float k;"
                + " half4 main(float2 xy) { return content.eval(xy).bgra * k; }");
        content.setFloatUniform("k", 1);
        node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(content, "content"));
        content.setFloatUniform("k", 0); // after creation: the effect keeps k = 1, as on Android
        c.drawRenderNode(node);
        dl.endRecording();

        Debug.renderPng(dl, 90, 10, out.getPath());
        BufferedImage img = ImageIO.read(out);
        probe(img, 5, 5, Color.RED, "runtime color uniform");
        probe(img, 15, 5, 0xFF0000FF, "runtime float4 uniform");
        probe(img, 25, 5, Color.GREEN, "runtime int uniform");
        probe(img, 35, 5, 0xFF0000FF, "runtime input shader");
        probe(img, 45, 5, 0xFF0000FF, "runtime input buffer");
        probe(img, 55, 5, 0xFF0000FF, "runtime uniform before change");
        probe(img, 65, 5, Color.GREEN, "runtime uniform after change");
        probe(img, 75, 5, Color.GREEN, "runtime shader in ComposeShader");
        probe(img, 85, 5, 0xFF0000FF, "runtime shader RenderEffect");

        String[] bad = {null, null, null, null};
        try {
            new RuntimeShader("half4 main(float2 xy) { return undefined; }");
        } catch (IllegalArgumentException e) {
            bad[0] = e.getMessage();
        }
        try {
            floats.setFloatUniform("missing", 1);
        } catch (IllegalArgumentException e) {
            bad[1] = e.getMessage();
        }
        try {
            floats.setFloatUniform("c", 1);
        } catch (IllegalArgumentException e) {
            bad[2] = e.getMessage();
        }
        try {
            color.setFloatUniform("tint", 1, 0, 0, 1);
        } catch (IllegalArgumentException e) {
            bad[3] = e.getMessage();
        }
        check("runtime compile error " + bad[0], bad[0] != null && bad[0].contains("undefined"));
        check("runtime unknown uniform " + bad[1], "unable to find uniform named missing".equals(bad[1]));
        check("runtime uniform size " + bad[2], bad[2] != null && bad[2].startsWith("mismatch"));
        check("runtime color via float API " + bad[3], bad[3] != null && bad[3].contains("color"));
    }

    /** Picture: recorded once, replayed at two offsets of a list and into a bitmap canvas. */
    static void picture(File out) throws Exception {
        android.graphics.Picture pic = new android.graphics.Picture();
        Canvas rec = pic.beginRecording(10, 10);
        check("picture canvas is software", !rec.isHardwareAccelerated());
        Paint red = new Paint();
        red.setColor(Color.RED);
        rec.drawRect(0, 0, 10, 10, red);
        pic.endRecording();
        check("picture size", pic.getWidth() == 10 && pic.getHeight() == 10
                && !pic.requiresHardwareAcceleration());
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(60, 30);
        c.drawColor(Color.WHITE);
        c.translate(10, 10);
        pic.draw(c);
        c.translate(30, 0);
        pic.draw(c);
        dl.endRecording();
        Debug.renderPng(dl, 60, 30, out.getPath());
        BufferedImage img = ImageIO.read(out);
        probe(img, 15, 15, Color.RED, "picture first");
        probe(img, 45, 15, Color.RED, "picture second");
        probe(img, 25, 15, Color.WHITE, "between pictures");
        probe(img, 5, 5, Color.WHITE, "picture offset");
        android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(20, 20,
                android.graphics.Bitmap.Config.ARGB_8888);
        Canvas bc = new Canvas(bm);
        bc.translate(5, 5);
        pic.draw(bc);
        check("picture into bitmap " + Integer.toHexString(bm.getPixel(7, 7)) + " "
                + Integer.toHexString(bm.getPixel(2, 2)),
                bm.getPixel(7, 7) == Color.RED && bm.getPixel(2, 2) == 0);
        // Canvas.drawPicture: as is, scaled into a RectF (2x) and into a Rect (half size).
        android.graphics.Bitmap dp = android.graphics.Bitmap.createBitmap(60, 20,
                android.graphics.Bitmap.Config.ARGB_8888);
        Canvas dc = new Canvas(dp);
        dc.drawPicture(pic);
        dc.drawPicture(pic, new android.graphics.RectF(20, 0, 40, 20));
        dc.drawPicture(pic, new android.graphics.Rect(45, 0, 50, 5));
        check("drawPicture " + dc.getSaveCount(), dc.getSaveCount() == 1
                && dp.getPixel(9, 9) == Color.RED && dp.getPixel(10, 10) == 0
                && dp.getPixel(39, 19) == Color.RED && dp.getPixel(19, 19) == 0
                && dp.getPixel(49, 4) == Color.RED && dp.getPixel(50, 5) == 0
                && dp.getPixel(45, 6) == 0);
    }

    static void checkMeasurement(Paint p) {
        float hi = p.measureText("Hi");
        float hihi = p.measureText("HiHi");
        check("measureText > 0: " + hi, hi > 10 && hi < 60);
        check("measureText additive", Math.abs(hihi - 2 * hi) < 0.01f);
        check("measureText ranges agree", p.measureText("xHiHix", 1, 5) == hihi
                && p.measureText("HiHi".toCharArray(), 0, 4) == hihi
                && p.measureText(new StringBuilder("HiHi"), 0, 4) == hihi);
        float[] w = new float[4];
        p.getTextWidths("HiHi", w);
        check("getTextWidths sums to measureText",
                Math.abs(w[0] + w[1] + w[2] + w[3] - hihi) < 0.01f && w[0] == w[2]);
        float[] measured = new float[1];
        int n = p.breakText("HiHiHi", true, hihi + 0.01f, measured);
        check("breakText fits 4: " + n, n == 4 && Math.abs(measured[0] - hihi) < 0.01f);
        check("breakText backwards", p.breakText("HiHiHi", false, hi + 0.01f, null) == 2);
        Rect b = rect();
        p.getTextBounds("Hi", 0, 2, b);
        check("getTextBounds sane", b.left >= 0 && b.top < -15 && b.bottom <= 1
                && b.right > b.left && b.right <= Math.ceil(hi) + 1);
        Paint.FontMetrics fm = p.getFontMetrics();
        check("font metrics", fm.top < 0 && fm.ascent < 0 && fm.descent > 0
                && fm.bottom > 0);
        Paint.FontMetricsInt fmi = p.getFontMetricsInt();
        check("font metrics int", fmi.ascent == Math.round(fm.ascent)
                && p.getFontSpacing() == fm.descent - fm.ascent + fm.leading
                && p.getFontSpacing() > 25);
        p.setLetterSpacing(0.1f);
        // Two letters' spacing, less the halves outside the line (measureText measures one).
        check("letter spacing", Math.abs(p.measureText("Hi") - hi - 0.1f * 30) < 0.01f);
        p.setLetterSpacing(0);
        Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        check("typeface identity", bold == Typeface.DEFAULT_BOLD && bold.isBold()
                && Typeface.create("sans-serif", Typeface.NORMAL) == Typeface.DEFAULT
                && Typeface.MONOSPACE != Typeface.DEFAULT);
        Paint mono = new Paint(p);
        mono.setTypeface(Typeface.MONOSPACE);
        check("monospace widths equal", mono.measureText("iiii") == mono.measureText("WWWW"));
    }

    static void checkHelpers() {
        check("parseColor", Color.parseColor("#80ff0000") == 0x80FF0000
                && Color.parseColor("#00ff00") == Color.GREEN
                && Color.parseColor("navy") == 0xFF000080);
        float[] hsv = new float[3];
        Color.colorToHSV(0xFF336699, hsv);
        check("hsv round trip", Color.HSVToColor(hsv) == 0xFF336699);
        Matrix m = new Matrix();
        m.setRotate(90);
        m.postTranslate(10, 0);
        float[] pt = {1, 0};
        m.mapPoints(pt);
        Matrix inv = new Matrix();
        check("matrix map " + pt[0] + "," + pt[1], Math.abs(pt[0] - 10) < 1e-5
                && Math.abs(pt[1] - 1) < 1e-5 && m.invert(inv));
        inv.mapPoints(pt);
        check("matrix invert", Math.abs(pt[0] - 1) < 1e-5 && Math.abs(pt[1]) < 1e-5);
    }

    /** One frame of mixed ops: ~1000 ops over a 1080x2000 surface. */
    static void frame(Canvas c, Paint[] paints, Path path) {
        c.drawColor(Color.WHITE);
        for (int k = 0; k < 125; k++) {
            float x = (k % 10) * 108, y = (k / 10) * 160;
            Paint p = paints[k & 3];
            c.save();
            c.translate(x, y);
            c.clipRect(0, 0, 100, 150);
            c.drawRect(2, 2, 98, 40, p);
            c.drawRoundRect(2, 44, 98, 80, 8, 8, paints[(k + 1) & 3]);
            c.drawPath(path, paints[(k + 2) & 3]);
            c.drawText("Label", 4, 140, paints[4]);
            c.restore();
        }
    }

    static void bench() {
        Paint[] paints = new Paint[5];
        int[] colors = {0xFF2196F3, 0xFFE91E63, 0xFF4CAF50, 0xFFFFC107};
        for (int k = 0; k < 4; k++) {
            paints[k] = new Paint();
            paints[k].setColor(colors[k]);
        }
        paints[2].setStyle(Paint.Style.STROKE);
        paints[2].setStrokeWidth(3);
        paints[4] = new Paint();
        paints[4].setTextSize(28);
        Path path = new Path();
        path.addCircle(50, 110, 20, Path.Direction.CW);
        DisplayList dl = new DisplayList();
        int ops = 1 + 125 * 8;
        for (int warm = 0; warm < 2000; warm++) {
            frame(dl.beginRecording(1080, 2000), paints, path);
            dl.endRecording();
        }
        int frames = 2000;
        long t = System.nanoTime();
        for (int f = 0; f < frames; f++) {
            frame(dl.beginRecording(1080, 2000), paints, path);
            dl.endRecording();
        }
        double nsPerOp = (System.nanoTime() - t) / (double) frames / ops;
        System.out.printf("record: %.1f ns/op, %d ops, %d bytes (%.1f bytes/op)%n", nsPerOp, ops,
                dl.size(), dl.size() / (double) ops);
        long replay = Debug.rasterReplayNanos(dl, 1080, 2000, 50);
        System.out.printf("raster replay 1080x2000: %.2f ms/frame%n", replay / 1e6);
        long t2 = System.nanoTime();
        for (int k = 0; k < 50; k++) {
            DisplayList.freePicture(dl.recordPicture());
        }
        System.out.printf("recordPicture: %.3f ms/frame%n", (System.nanoTime() - t2) / 50 / 1e6);
        Paint p = paints[4];
        float sink = 0;
        for (int k = 0; k < 100_000; k++) {
            sink += p.measureText("Hello, world");
        }
        long t3 = System.nanoTime();
        for (int k = 0; k < 1_000_000; k++) {
            sink += p.measureText("Hello, world");
        }
        System.out.printf("measureText(12 chars): %.0f ns (%s)%n",
                (System.nanoTime() - t3) / 1e6, sink > 0 ? "ok" : "?");
    }

    /**
     * ImageDecoder on PNG, JPEG and WebP from each kind of in-memory or file source: header
     * info, a target size with a HARDWARE allocator (as image loaders ask), crop, a post
     * processor, and malformed data.
     */
    static void imageDecoder(File file) throws Exception {
        Bitmap src = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888);
        src.eraseColor(0xff3050d0);
        Bitmap.CompressFormat[] formats = {Bitmap.CompressFormat.PNG,
                Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.WEBP_LOSSY};
        String[] mimes = {"image/png", "image/jpeg", "image/webp"};
        for (int i = 0; i < formats.length; i++) {
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            src.compress(formats[i], 95, encoded);
            byte[] data = encoded.toByteArray();
            Files.write(file.toPath(), data);
            ImageDecoder.Source[] sources = {ImageDecoder.createSource(data),
                    ImageDecoder.createSource(ByteBuffer.wrap(data)),
                    ImageDecoder.createSource(file)};
            for (ImageDecoder.Source source : sources) {
                String[] mime = new String[1];
                Bitmap bm = ImageDecoder.decodeBitmap(source, (decoder, info, s) -> {
                    mime[0] = info.getMimeType() + " " + info.getSize();
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_HARDWARE);
                    decoder.setTargetSize(15, 25);
                });
                // HARDWARE: read back through a software copy, as on Android.
                int px = bm.copy(Bitmap.Config.ARGB_8888, false).getPixel(7, 12);
                check("ImageDecoder " + mime[0] + " " + bm.getWidth() + "x" + bm.getHeight()
                        + " " + bm.getConfig() + " " + hex(px), mime[0].equals(mimes[i] + " 40x60")
                        && bm.getConfig() == Bitmap.Config.HARDWARE
                        && bm.getWidth() == 15 && bm.getHeight() == 25
                        && Math.abs(Color.red(px) - 0x30) < 8
                        && Math.abs(Color.green(px) - 0x50) < 8
                        && Math.abs(Color.blue(px) - 0xd0) < 8);
            }
        }
        imageDecoderInputs(file);
        Bitmap cropped = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (d, i, s) -> {
            d.setTargetSampleSize(2);
            d.setCrop(new Rect(5, 5, 15, 25));
            d.setPostProcessor(canvas -> {
                canvas.drawColor(Color.RED);
                return PixelFormat.OPAQUE;
            });
        });
        int croppedPx = cropped.copy(Bitmap.Config.ARGB_8888, false).getPixel(3, 3);
        check("ImageDecoder crop + post processor " + cropped.getWidth() + "x"
                + cropped.getHeight() + " " + hex(croppedPx),
                cropped.getWidth() == 10 && cropped.getHeight() == 20
                        && croppedPx == Color.RED && !cropped.hasAlpha());
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(new byte[] {1, 2, 3, 4}));
            check("ImageDecoder rejects malformed data", false);
        } catch (ImageDecoder.DecodeException e) {
            check("ImageDecoder malformed error " + e.getError(),
                    e.getError() == ImageDecoder.DecodeException.SOURCE_MALFORMED_DATA);
        }
    }

    /**
     * ImageDecoder over each way a source is read (the WebP in {@code file}): a file source
     * decoded twice (sources are reusable), a descriptor from its offset and a slice of a longer
     * file, a pipe (not seekable), a buffer at a position in its array, and a direct buffer.
     */
    static void imageDecoderInputs(File file) throws Exception {
        byte[] data = Files.readAllBytes(file.toPath());
        byte[] padded = new byte[7 + data.length + 9];
        System.arraycopy(data, 0, padded, 7, data.length);
        File longer = new File(file.getParentFile(), "decoder-padded.bin");
        Files.write(longer.toPath(), padded);
        ByteBuffer direct = ByteBuffer.allocateDirect(data.length).put(data);
        direct.flip();
        ImageDecoder.Source reused = ImageDecoder.createSource(file);
        ImageDecoder.Source[] sources = {reused, reused,
                ImageDecoder.createSource(() -> new AssetFileDescriptor(ParcelFileDescriptor.open(
                        file, ParcelFileDescriptor.MODE_READ_ONLY), 0,
                        AssetFileDescriptor.UNKNOWN_LENGTH)),
                ImageDecoder.createSource(() -> new AssetFileDescriptor(ParcelFileDescriptor.open(
                        longer, ParcelFileDescriptor.MODE_READ_ONLY), 7, data.length)),
                ImageDecoder.createSource(() -> {
                    ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(
                            pipe[1])) {
                        out.write(data); // fits in the pipe's buffer
                    }
                    return new AssetFileDescriptor(pipe[0], 0,
                            AssetFileDescriptor.UNKNOWN_LENGTH);
                }),
                ImageDecoder.createSource(ByteBuffer.wrap(padded, 7, data.length)),
                ImageDecoder.createSource(direct)};
        String[] names = {"file", "file again", "descriptor", "descriptor slice", "pipe",
                "buffer at position", "direct buffer"};
        for (int i = 0; i < sources.length; i++) {
            String[] mime = new String[1];
            Bitmap bm = ImageDecoder.decodeBitmap(sources[i], (decoder, info, s) -> {
                mime[0] = info.getMimeType() + " " + info.getSize();
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            int px = bm.getPixel(20, 30);
            check("ImageDecoder from " + names[i] + ": " + mime[0] + " " + hex(px),
                    mime[0].equals("image/webp 40x60") && bm.getWidth() == 40
                            && Math.abs(Color.red(px) - 0x30) < 8
                            && Math.abs(Color.blue(px) - 0xd0) < 8);
        }
        longer.delete();
    }

    /** A Rect, even while android.graphics.Rect is still a generated stub. */
    static Rect rect() {
        try {
            return new Rect();
        } catch (droiduin.NotImplemented e) {
            try {
                java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                return (Rect) ((sun.misc.Unsafe) f.get(null)).allocateInstance(Rect.class);
            } catch (ReflectiveOperationException r) {
                throw new AssertionError(r);
            }
        }
    }

    /**
     * Kept layers: an 80x40 frame drawing a 40x40 compositing-layer node (blue) that draws a
     * 20x20 one (red) at its origin. Each step renders the same frame list again and counts
     * layer renders and reuses (Debug.layerStats): a layer is drawn in place when its content
     * changed, rendered into its kept image when seen again, then only composited.
     */
    static void layers(File out) throws Exception {
        RenderNode inner = new RenderNode("inner");
        inner.setPosition(0, 0, 20, 20);
        inner.beginRecording().drawColor(Color.RED);
        inner.endRecording();
        inner.setUseCompositingLayer(true, null);
        RenderNode outer = new RenderNode("outer");
        outer.setPosition(0, 0, 40, 40);
        Canvas oc = outer.beginRecording();
        oc.drawColor(0xFF0000FF);
        oc.drawRenderNode(inner);
        outer.endRecording();
        outer.setUseCompositingLayer(true, null);
        DisplayList dl = new DisplayList();
        dl.beginRecording(80, 40).drawRenderNode(outer);
        dl.endRecording();

        BufferedImage img = layerFrame(dl, out, 2, 0, "first frame, in place");
        probe(img, 10, 10, Color.RED, "layer: nested content");
        probe(img, 30, 30, 0xFF0000FF, "layer: outer content");
        layerFrame(dl, out, 2, 0, "seen again, rendered");
        outer.setTranslationX(40);
        img = layerFrame(dl, out, 0, 1, "moved: outer image reused");
        probe(img, 50, 10, Color.RED, "layer: moved");
        probe(img, 10, 10, 0, "layer: moved away");

        inner.beginRecording().drawColor(Color.GREEN);
        inner.endRecording();
        img = layerFrame(dl, out, 2, 0, "nested content changed");
        probe(img, 50, 10, Color.GREEN, "layer: nested content refreshed");

        Paint yellow = new Paint();
        yellow.setColorFilter(new PorterDuffColorFilter(Color.YELLOW, PorterDuff.Mode.SRC_IN));
        outer.setUseCompositingLayer(true, yellow);
        layerFrame(dl, out, 2, 0, "rendered with a layer paint");
        img = layerFrame(dl, out, 0, 1, "layer paint: reused");
        probe(img, 50, 10, Color.YELLOW, "layer: color filter at composite");
        probe(img, 70, 30, Color.YELLOW, "layer: color filter on all of it");
        outer.setAlpha(0.5f);
        img = layerFrame(dl, out, 0, 1, "faded: reused");
        int half = img.getRGB(70, 30);
        check("layer: faded " + hex(half), Math.abs((half >>> 24) - 0x80) <= 2
                && (half & 0xFFFFFF) == 0xFFFF00);

        inner.setSoftwareLayer(true);
        layerFrame(dl, out, 2, 0, "nested layer now software");
        layerFrame(dl, out, 2, 0, "software layer rendered");
        img = layerFrame(dl, out, 0, 1, "software: reused");
        probe(img, 50, 10, 0x80FFFF00, "layer: software nested layer");
    }

    /**
     * Drop shadows follow the drawing's alpha and spread past its node, one cell each on
     * white: text drawn with a shadow-layer paint (and a bitmap, whose shadow is itself); Lottie's render-node
     * drop shadow (the content drawn again through a node whose effect blurs a SRC_IN color
     * filter); Compose's shape shadow (a disc blurred by a BlurMaskFilter into an ALPHA_8
     * bitmap, drawn tinted at a negative offset from an unclipped node); a decal-blurred node;
     * and Compose's GraphicsLayer shadow (the content drawn through an unclipped node with a
     * black SRC_IN layer color filter, alpha and a decal blur), drawn again so its kept layer
     * is reused. Pixels next to each shape are darkened; inside its bounding box but away
     * from the shape, they are not.
     */
    static void shadows(File out) throws Exception {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(300, 60);
        c.drawColor(Color.WHITE);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(40);
        text.setShadowLayer(4, 3, 3, 0xFF000000);
        c.drawText("I", 20, 45, text);

        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setColor(Color.WHITE);
        Bitmap disc = Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888);
        new Canvas(disc).drawCircle(15, 15, 8, white);
        Paint shadowed = new Paint();
        shadowed.setShadowLayer(4, 3, 3, 0xFF000000);
        c.drawBitmap(disc, 75, 15, shadowed);

        RenderNode content = new RenderNode("content");
        content.setPosition(0, 0, 30, 30);
        content.beginRecording().drawCircle(15, 15, 8, white);
        content.endRecording();
        RenderNode shadow = new RenderNode("shadow");
        shadow.setPosition(0, 0, 30, 30);
        shadow.setRenderEffect(RenderEffect.createBlurEffect(3, 3,
                RenderEffect.createColorFilterEffect(
                        new PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)),
                Shader.TileMode.CLAMP));
        Canvas sc = shadow.beginRecording(30, 30);
        sc.translate(3, 3);
        sc.drawRenderNode(content);
        shadow.endRecording();
        c.save();
        c.translate(135, 15);
        c.drawRenderNode(shadow);
        c.drawRenderNode(content);
        c.restore();

        Bitmap blurred = Bitmap.createBitmap(null, 40, 40, Bitmap.Config.ALPHA_8, true,
                ColorSpace.get(ColorSpace.Named.SRGB));
        Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        mask.setMaskFilter(new BlurMaskFilter(6, BlurMaskFilter.Blur.NORMAL));
        new Canvas(blurred).drawCircle(20, 20, 8, mask);
        Paint tint = new Paint();
        tint.setColorFilter(new PorterDuffColorFilter(0xC0000000, PorterDuff.Mode.SRC_IN));
        RenderNode button = new RenderNode("button");
        button.setPosition(200, 20, 220, 40);
        button.setClipToBounds(false);
        button.beginRecording().drawBitmap(blurred, -10, -10, tint);
        button.endRecording();
        c.drawRenderNode(button);

        RenderNode scrim = new RenderNode("scrim");
        scrim.setPosition(255, 20, 275, 40);
        scrim.setClipToBounds(false);
        scrim.setRenderEffect(RenderEffect.createBlurEffect(6, 6, Shader.TileMode.DECAL));
        scrim.beginRecording().drawColor(Color.BLACK);
        scrim.endRecording();
        c.drawRenderNode(scrim);
        dl.endRecording();
        Debug.renderPng(dl, 300, 60, out.getPath());
        BufferedImage img = ImageIO.read(out);
        darker(img, 23, 47, "text shadow below the glyph");
        probe(img, 40, 15, Color.WHITE, "text shadow: away from the glyph");
        // hwui draws a color bitmap's shadow layer as the bitmap itself (the shadow color only
        // sets the alpha), offset, its rect's edges blurred: a white disc's shadow is white.
        probe(img, 98, 33, Color.WHITE, "bitmap shadow: the white disc again, not dark");
        probe(img, 77, 17, Color.WHITE, "bitmap shadow: bitmap corner, away from the disc");
        darker(img, 158, 33, "render node shadow next to the disc");
        probe(img, 137, 17, Color.WHITE, "render node shadow: node corner, away from the disc");
        darker(img, 210, 30, "shape shadow at its center");
        darker(img, 197, 30, "shape shadow past its unclipped node");
        probe(img, 191, 12, Color.WHITE, "shape shadow: bitmap corner, away from the disc");
        darker(img, 252, 30, "decal blur past its unclipped node");

        RenderNode icon = new RenderNode("icon");
        icon.setPosition(40, 40, 80, 80);
        icon.setClipToBounds(false);
        icon.beginRecording().drawCircle(20, 20, 8, white);
        icon.endRecording();
        RenderNode glow = new RenderNode("glow");
        glow.setPosition(40, 40, 80, 80);
        glow.setClipToBounds(false);
        Paint black = new Paint();
        black.setColorFilter(new BlendModeColorFilter(Color.BLACK, BlendMode.SRC_IN));
        glow.setUseCompositingLayer(true, black);
        glow.setAlpha(0.7f);
        glow.setTranslationY(4);
        glow.setRenderEffect(RenderEffect.createBlurEffect(20, 20, Shader.TileMode.DECAL));
        Canvas gc = glow.beginRecording();
        gc.translate(-40, -40);
        gc.drawRenderNode(icon);
        glow.endRecording();
        DisplayList layered = new DisplayList();
        Canvas lc = layered.beginRecording(120, 120);
        lc.drawColor(Color.WHITE);
        lc.drawRenderNode(glow);
        lc.drawRenderNode(icon);
        layered.endRecording();
        for (String frame : new String[] {"in place", "rendered", "kept"}) {
            Debug.renderPng(layered, 120, 120, out.getPath());
            img = ImageIO.read(out);
            darker(img, 60, 74, "layer shadow below the disc, " + frame);
            darker(img, 37, 64, "layer shadow past its unclipped node, " + frame);
            probe(img, 60, 60, Color.WHITE, "layer shadow: the disc on top, " + frame);
        }
        hwuiShadows(out);
    }

    /**
     * Shadows as hwui draws them, on white: a faded node (alpha 0.5) without overlapping
     * rendering has its alpha multiplied into each draw, with no layer, so the shadow layer of
     * a dot inside it spreads past the node, half dark; with overlapping rendering, the node's
     * layer is its size and cuts it (RenderNodeDrawable::setViewProperties). A half-transparent
     * draw's opaque shadow layer stays opaque (BlurDrawLooper replaces the color). A blurred
     * ALPHA_8 bitmap is soft at its edge: drawn to a window, its destination rect is blurred
     * (Ganesh); on a bitmap canvas, its alpha (Android's software canvas).
     */
    static void hwuiShadows(File out) throws Exception {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(200, 60);
        c.drawColor(Color.WHITE);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(Color.WHITE);
        dot.setShadowLayer(2, 12, 0, Color.BLACK);
        for (int i = 0; i < 2; i++) {
            RenderNode faded = new RenderNode("faded");
            faded.setPosition(20 + 60 * i, 20, 40 + 60 * i, 40);
            faded.setClipToBounds(false);
            faded.setAlpha(0.5f);
            faded.setHasOverlappingRendering(i == 1);
            faded.beginRecording().drawCircle(10, 10, 6, dot);
            faded.endRecording();
            c.drawRenderNode(faded);
        }
        Paint half = new Paint();
        half.setColor(0x80FF0000);
        half.setShadowLayer(1, 0, 12, Color.BLACK);
        c.drawRect(130, 10, 150, 25, half);

        Bitmap solid = Bitmap.createBitmap(20, 20, Bitmap.Config.ALPHA_8);
        solid.eraseColor(Color.BLACK);
        Paint blur = new Paint();
        blur.setColor(Color.BLACK);
        blur.setMaskFilter(new BlurMaskFilter(4, BlurMaskFilter.Blur.NORMAL));
        c.drawBitmap(solid, 170, 20, blur);
        dl.endRecording();
        Debug.renderPng(dl, 200, 60, out.getPath());
        BufferedImage img = ImageIO.read(out);
        int faded = img.getRGB(45, 30) & 0xFF;
        check("unlayered faded node: its shadow past the node, half dark: " + hex(faded),
                faded >= 0x70 && faded <= 0x90);
        probe(img, 105, 30, Color.WHITE, "layered faded node: its shadow cut at the node");
        int opaque = img.getRGB(140, 33);
        check("half-transparent draw: opaque shadow layer: " + hex(opaque),
                (opaque & 0xFFFFFF) == 0);
        darker(img, 168, 30, "blurred ALPHA_8 bitmap: past its edge");
        check("blurred ALPHA_8 bitmap: soft inside its edge",
                (img.getRGB(171, 30) & 0xFF) > 0x10);
        probe(img, 180, 30, 0xFF000000, "blurred ALPHA_8 bitmap: its middle");

        Bitmap square = Bitmap.createBitmap(40, 40, Bitmap.Config.ALPHA_8);
        Paint opaqueFill = new Paint();
        opaqueFill.setColor(Color.BLACK);
        new Canvas(square).drawRect(14, 14, 26, 26, opaqueFill);
        Bitmap software = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
        software.eraseColor(Color.WHITE);
        new Canvas(software).drawBitmap(square, 0, 0, blur);
        int past = software.getPixel(12, 20) & 0xFF;
        int inside = software.getPixel(15, 20) & 0xFF;
        check("software canvas: a blurred ALPHA_8 bitmap's alpha spreads: " + hex(past),
                past < 0xF0);
        check("software canvas: a blurred ALPHA_8 bitmap's alpha softens: " + hex(inside),
                inside > 0x10);
    }

    /** Checks that the pixel at {@code x, y} is darker than white (a shadow reaches it). */
    static void darker(BufferedImage img, int x, int y, String what) {
        int got = img.getRGB(x, y);
        check(what + " at " + x + "," + y + ": " + hex(got), (got & 0xFF) < 0xFA);
    }

    /** Renders {@code dl} and checks the layer renders and reuses it took. */
    static BufferedImage layerFrame(DisplayList dl, File out, long rendered, long reused,
            String what) throws Exception {
        long[] before = Debug.layerStats();
        Debug.renderPng(dl, 80, 40, out.getPath());
        long[] after = Debug.layerStats();
        check("layer: " + what + ": rendered " + (after[0] - before[0]) + " reused "
                + (after[1] - before[1]),
                after[0] - before[0] == rendered && after[1] - before[1] == reused);
        return ImageIO.read(out);
    }

    static void probe(BufferedImage img, int x, int y, int want, String what) {
        int got = img.getRGB(x, y);
        check(what + " at " + x + "," + y + ": " + hex(got) + " want " + hex(want), got == want);
    }

    static String hex(int c) {
        return String.format("%08x", c);
    }

    static void check(String what, boolean ok) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }
}
