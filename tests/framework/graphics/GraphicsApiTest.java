import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.Gainmap;
import android.graphics.ImageDecoder;
import android.graphics.ImageFormat;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.Region;
import android.graphics.RegionIterator;
import android.graphics.Shader;
import android.graphics.YuvImage;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.ColorStateListDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.fonts.Font;
import android.graphics.text.MeasuredText;
import android.graphics.text.PositionedGlyphs;
import android.graphics.text.TextRunShaper;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.RenderParams;
import android.hardware.HardwareBuffer;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;

/**
 * Graphics API beyond the core canvas, checked on bitmap canvases (pixels) and values: path
 * regions, the extra Canvas draws (vertices, bitmap mesh, region, double round rect, positioned
 * text, int[] bitmaps, shader clips), Paint text and fill paths, Bitmap pixels, configs, color
 * spaces and parceling, the 3D Camera, Movie, glyph-level text (TextRunShaper, drawGlyphs,
 * MeasuredText), AnimatedImageDrawable, ImageDecoder EXIF orientation, decoded color spaces
 * (a Display P3 PNG, display-p3.png from regen-fixtures.py), PdfDocument and
 * PdfRenderer, BitmapRegionDecoder regions and samples, YuvImage NV21 to JPEG,
 * ColorStateListDrawable, Gainmap, HARDWARE bitmaps' rules (no GPU here: their pixels stay on
 * the CPU, read through the same paths),
 * LightingColorFilter and HardwareBuffer's unsupported-device answers.
 */
public class GraphicsApiTest {
    static int failures;

    public static void main(String[] args) throws Exception {
        regions();
        canvasDraws();
        paintPaths();
        conicalGradient();
        bitmaps();
        camera();
        movie();
        glyphs();
        glyphBounds();
        textAdvances();
        animatedImage();
        exifOrientation();
        decodedColorSpaces();
        pdf();
        pdfRenderer();
        regionDecoder();
        decodeIntoBitmap();
        decodeSources();
        hardwareBitmaps();
        yuvImage();
        drawables();
        if (failures > 0) {
            System.out.println(failures + " FAILED");
            System.exit(1);
        }
        System.out.println("graphics api: all checks passed");
    }

    static void regions() {
        Path circle = new Path();
        circle.addCircle(20, 20, 10, Path.Direction.CW);
        Region r = new Region();
        r.setPath(circle, new Region(0, 0, 100, 100));
        check("setPath circle " + r.getBounds(), r.getBounds().equals(new Rect(10, 10, 30, 30))
                && r.isComplex() && r.contains(20, 20) && !r.contains(11, 11));
        r.setPath(circle, new Region(0, 0, 20, 100));
        check("setPath clipped " + r.getBounds(), r.getBounds().right == 20);
        Region two = new Region(0, 0, 10, 10);
        two.op(20, 0, 30, 10, Region.Op.UNION);
        RegionIterator it = new RegionIterator(two);
        Rect rect = new Rect();
        int n = 0;
        while (it.next(rect)) {
            n++;
        }
        RectF b = new RectF();
        Path boundary = two.getBoundaryPath();
        boundary.computeBounds(b, true);
        check("region iterator " + n + " boundary " + b, n == 2
                && b.equals(new RectF(0, 0, 30, 10)) && !new Region().getBoundaryPath(boundary)
                && boundary.isEmpty());
        Parcel p = Parcel.obtain();
        two.writeToParcel(p, 0);
        p.setDataPosition(0);
        Region back = Region.CREATOR.createFromParcel(p);
        check("region parcel", back.contains(25, 5) && !back.contains(15, 5));
    }

    static void canvasDraws() {
        Bitmap bm = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint red = new Paint();
        red.setColor(Color.RED);
        Region region = new Region(0, 0, 10, 10);
        region.op(20, 0, 30, 10, Region.Op.UNION);
        c.drawRegion(region, red);
        check("drawRegion", bm.getPixel(5, 5) == Color.RED && bm.getPixel(25, 5) == Color.RED
                && bm.getPixel(15, 5) == 0);

        bm.eraseColor(0);
        c.drawDoubleRoundRect(new RectF(0, 0, 40, 40), 4, 4, new RectF(10, 10, 30, 30), 2, 2,
                red);
        check("drawDoubleRoundRect", bm.getPixel(5, 20) == Color.RED
                && bm.getPixel(20, 20) == 0 && bm.getPixel(45, 20) == 0);

        bm.eraseColor(0);
        float[] tri = {0, 0, 40, 0, 0, 40};
        int[] colors = {Color.BLUE, Color.BLUE, Color.BLUE, 0, 0, 0};
        c.drawVertices(Canvas.VertexMode.TRIANGLES, tri.length, tri, 0, null, 0, colors, 0,
                null, 0, 0, red);
        check("drawVertices " + Integer.toHexString(bm.getPixel(5, 5)),
                bm.getPixel(5, 5) == Color.BLUE && bm.getPixel(35, 35) == 0);

        Bitmap quad = Bitmap.createBitmap(new int[] {Color.RED, Color.GREEN, Color.BLUE,
                Color.WHITE}, 2, 2, Bitmap.Config.ARGB_8888);
        bm.eraseColor(0);
        float[] mesh = {0, 0, 40, 0, 0, 40, 40, 40};
        c.drawBitmapMesh(quad, 1, 1, mesh, 0, null, 0, null);
        check("drawBitmapMesh " + Integer.toHexString(bm.getPixel(5, 5)) + " "
                + Integer.toHexString(bm.getPixel(35, 35)), bm.getPixel(5, 5) == Color.RED
                && bm.getPixel(35, 5) == Color.GREEN && bm.getPixel(35, 35) == Color.WHITE
                && bm.getPixel(50, 50) == 0);

        bm.eraseColor(0);
        c.drawBitmap(new int[] {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE}, 0, 2, 10, 20,
                2, 2, true, null);
        check("drawBitmap(int[])", bm.getPixel(10, 20) == Color.RED
                && bm.getPixel(11, 21) == Color.WHITE && bm.getPixel(9, 20) == 0);

        bm.eraseColor(0);
        c.save();
        c.clipShader(new LinearGradient(0, 0, 60, 0, Color.BLACK, Color.TRANSPARENT,
                Shader.TileMode.CLAMP));
        c.drawColor(Color.RED);
        c.restore();
        check("clipShader " + Integer.toHexString(bm.getPixel(1, 5)) + " "
                + Integer.toHexString(bm.getPixel(59, 5)), Color.alpha(bm.getPixel(1, 5)) > 240
                && Color.alpha(bm.getPixel(59, 5)) < 16);

        bm.eraseColor(0);
        Paint text = new Paint();
        text.setTextSize(20);
        c.drawPosText("II", new float[] {5, 30, 40, 30}, text);
        check("drawPosText", ink(bm, 0, 10, 15, 32) && ink(bm, 35, 10, 50, 32)
                && !ink(bm, 18, 10, 32, 32));

        bm.eraseColor(Color.WHITE);
        Paint lit = new Paint();
        lit.setColorFilter(new LightingColorFilter(0x808080, 0x002000));
        lit.setColor(Color.WHITE);
        c.drawRect(0, 0, 10, 10, lit);
        int px = bm.getPixel(5, 5);
        check("LightingColorFilter " + Integer.toHexString(px), near(Color.red(px), 0x80)
                && near(Color.green(px), 0xa0) && near(Color.blue(px), 0x80));
    }

    /**
     * A two-point conical RadialGradient: about red at the start circle's center (t is a
     * little above 0 there: the cone's circles grow), blue at the end one's.
     */
    static void conicalGradient() {
        Bitmap b = Bitmap.createBitmap(40, 10, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setShader(new RadialGradient(5, 5, 2, 35, 5, 4,
                new long[] {Color.pack(Color.RED), Color.pack(Color.BLUE)}, null,
                Shader.TileMode.CLAMP));
        new Canvas(b).drawPaint(p);
        int start = b.getPixel(5, 5), mid = b.getPixel(20, 5), end = b.getPixel(35, 5);
        check("two-point gradient " + Integer.toHexString(start) + " " + Integer.toHexString(mid)
                + " " + Integer.toHexString(end), Color.red(start) > 200 && Color.blue(start) < 40
                && end == Color.BLUE
                && Color.red(mid) > 60 && Color.blue(mid) > 60);
    }

    static void paintPaths() {
        Paint p = new Paint();
        p.setTextSize(40);
        Path path = new Path();
        p.getTextPath("Hi", 0, 2, 10, 50, path);
        RectF b = new RectF();
        path.computeBounds(b, true);
        Rect tb = new Rect();
        p.getTextBounds("Hi", 0, 2, tb);
        tb.offset(10, 50);
        // getTextBounds rounds the ink bounds out (and Skia's glyph bounds are conservative).
        check("getTextPath " + b + " vs " + tb, !path.isEmpty()
                && Math.abs(b.left - tb.left) <= 1.5f && Math.abs(b.bottom - tb.bottom) <= 1.5f
                && Math.abs(b.right - tb.right) <= 1.5f && Math.abs(b.top - tb.top) <= 1.5f);
        p.setTextAlign(Paint.Align.CENTER);
        Path centered = new Path();
        p.getTextPath("Hi".toCharArray(), 0, 2, 10, 50, centered);
        RectF cb = new RectF();
        centered.computeBounds(cb, true);
        float shift = p.measureText("Hi") / 2;
        check("getTextPath centered", Math.abs(cb.left - (b.left - shift)) < 0.5f);

        Path line = new Path();
        line.moveTo(0, 0);
        line.lineTo(100, 0);
        Paint stroke = new Paint();
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(10);
        Path fill = new Path();
        boolean filled = stroke.getFillPath(line, fill);
        fill.computeBounds(b, true);
        check("getFillPath " + b, filled && b.equals(new RectF(0, -5, 100, 5)));
        stroke.setStrokeWidth(0);
        check("getFillPath hairline", !stroke.getFillPath(line, fill));

        // reset() keeps the fill type (AOSP restores it around the native reset) and rewind()
        // does not: a frame drawn as an even-odd rect around a round rect, rebuilt after
        // reset() on each bounds change as Facebook's rounded-corner foreground is, leaves
        // what is inside it showing.
        Path frame = new Path();
        frame.setFillType(Path.FillType.EVEN_ODD);
        frame.reset();
        frame.addRect(0, 0, 40, 40, Path.Direction.CW);
        frame.addRoundRect(new RectF(0, 0, 40, 40), 8, 8, Path.Direction.CW);
        Bitmap bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
        Paint red = new Paint();
        red.setColor(0xffff0000);
        new Canvas(bitmap).drawPath(frame, red);
        check("reset keeps the fill type: " + frame.getFillType() + " "
                + Integer.toHexString(bitmap.getPixel(20, 20)) + " "
                + Integer.toHexString(bitmap.getPixel(0, 0)),
                frame.getFillType() == Path.FillType.EVEN_ODD && bitmap.getPixel(20, 20) == 0
                && bitmap.getPixel(0, 0) == 0xffff0000);
        frame.rewind();
        check("rewind resets the fill type", frame.getFillType() == Path.FillType.WINDING);

        p.setWordSpacing(3);
        p.setStartHyphenEdit(Paint.START_HYPHEN_EDIT_INSERT_HYPHEN);
        Paint copy = new Paint(p);
        check("word spacing and hyphen edits stored", copy.getWordSpacing() == 3
                && copy.getStartHyphenEdit() == Paint.START_HYPHEN_EDIT_INSERT_HYPHEN
                && copy.getEndHyphenEdit() == 0);
        float[] adv = new float[3];
        char[] abc = "abc".toCharArray();
        float to2 = p.getRunCharacterAdvance(abc, 0, 3, 0, 3, false, 2, adv, 0);
        check("getRunCharacterAdvance", Math.abs(to2 - p.getRunAdvance(abc, 0, 3, 0, 3, false, 2))
                < 0.01f && Math.abs(adv[0] - p.measureText("a")) < 0.01f);
    }

    static void bitmaps() {
        Picture pic = new Picture();
        pic.beginRecording(10, 20).drawColor(Color.RED);
        pic.endRecording();
        Bitmap fromPic = Bitmap.createBitmap(pic);
        check("createBitmap(Picture)", fromPic.getWidth() == 10 && fromPic.getHeight() == 20
                && fromPic.getPixel(5, 15) == Color.RED && !fromPic.isMutable());

        // Decoding into a pooled bitmap (Fresco's decoders require the same object back).
        Bitmap enc = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888);
        enc.eraseColor(Color.GREEN);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        enc.compress(Bitmap.CompressFormat.PNG, 100, encoded);
        byte[] png3x2 = encoded.toByteArray();
        Bitmap pooled = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        BitmapFactory.Options reuse = new BitmapFactory.Options();
        reuse.inBitmap = pooled;
        reuse.inMutable = true;
        Bitmap into = BitmapFactory.decodeByteArray(png3x2, 0, png3x2.length, reuse);
        check("decode into inBitmap", into == pooled && into.getWidth() == 3
                && into.getHeight() == 2 && into.getPixel(2, 1) == Color.GREEN
                && into.getAllocationByteCount() == 64 && into.isMutable());
        reuse.inBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        boolean tooSmall = false;
        try {
            BitmapFactory.decodeByteArray(png3x2, 0, png3x2.length, reuse);
        } catch (IllegalArgumentException e) {
            tooSmall = true;
        }
        check("decode into a too small inBitmap throws", tooSmall);

        Bitmap src = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888);
        src.setPixel(0, 0, Color.RED);
        Matrix rot = new Matrix();
        rot.setRotate(90);
        Bitmap rotated = Bitmap.createBitmap(src, 0, 0, 4, 2, rot, false);
        check("createBitmap rotated " + rotated.getWidth() + "x" + rotated.getHeight() + " "
                + Integer.toHexString(rotated.getPixel(1, 0)), rotated.getWidth() == 2
                && rotated.getHeight() == 4 && rotated.getPixel(1, 0) == Color.RED);

        Bitmap px = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        px.setPixel(0, 0, Color.RED);
        px.setPixel(1, 0, 0x80000000);
        ByteBuffer bytes = ByteBuffer.allocate(8);
        px.copyPixelsToBuffer(bytes);
        byte[] raw = bytes.array();
        check("copyPixelsToBuffer RGBA " + Arrays.toString(raw), bytes.position() == 8
                && raw[0] == (byte) 0xff && raw[1] == 0 && raw[2] == 0 && raw[3] == (byte) 0xff
                && raw[7] == (byte) 0x80);
        Bitmap back = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888);
        IntBuffer ints = ByteBuffer.wrap(raw).order(ByteOrder.nativeOrder()).asIntBuffer();
        back.copyPixelsFromBuffer(ints);
        check("copyPixelsFromBuffer", back.getPixel(0, 0) == Color.RED
                && back.getPixel(1, 0) == 0x80000000 && ints.position() == 2);
        boolean small = false;
        try {
            back.copyPixelsToBuffer(ByteBuffer.allocate(4));
        } catch (RuntimeException e) {
            small = e.getMessage().contains("not large enough");
        }
        check("copyPixelsToBuffer too small", small);

        Bitmap alpha = px.extractAlpha();
        check("extractAlpha", alpha.getConfig() == Bitmap.Config.ALPHA_8
                && Color.alpha(alpha.getPixel(0, 0)) == 0xff
                && Color.alpha(alpha.getPixel(1, 0)) == 0x80 && alpha.getColorSpace() == null);
        Paint blur = new Paint();
        blur.setMaskFilter(new BlurMaskFilter(4, BlurMaskFilter.Blur.NORMAL));
        int[] offset = new int[2];
        Bitmap glow = px.extractAlpha(blur, offset);
        check("extractAlpha blurred " + Arrays.toString(offset), offset[0] < 0
                && offset[0] == offset[1] && glow.getWidth() == 2 - 2 * offset[0]);

        // A glyph tinted by SRC_IN over a solid-color bitmap shader whose bitmap is recycled
        // (or changed) before anything reads the glyph: the pending draw replays first.
        Bitmap glyph = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        Canvas gc = new Canvas(glyph);
        gc.drawCircle(10, 10, 8, new Paint());
        Bitmap tint = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        new Canvas(tint).drawColor(Color.WHITE);
        Paint srcIn = new Paint();
        srcIn.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        srcIn.setShader(new BitmapShader(tint, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        gc.drawRect(0, 0, 20, 20, srcIn);
        tint.recycle();
        Bitmap stamp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        stamp.eraseColor(Color.RED);
        gc.drawBitmap(stamp, 0, 0, null);
        stamp.eraseColor(Color.BLUE);
        check("source recycled or changed after a pending draw "
                + Integer.toHexString(glyph.getPixel(10, 10)) + " "
                + Integer.toHexString(glyph.getPixel(1, 1)),
                glyph.getPixel(10, 10) == Color.WHITE && glyph.getPixel(1, 1) == Color.RED);

        Bitmap pool = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        pool.reconfigure(5, 5, Bitmap.Config.RGB_565);
        boolean grew = false;
        try {
            pool.reconfigure(20, 20, Bitmap.Config.ARGB_8888);
        } catch (IllegalArgumentException e) {
            grew = true;
        }
        pool.setPixel(1, 1, Color.BLUE);
        check("reconfigure", pool.getWidth() == 5 && pool.getConfig() == Bitmap.Config.RGB_565
                && pool.getAllocationByteCount() == 400 && grew
                && pool.getPixel(1, 1) == Color.BLUE);

        check("color spaces", px.getColorSpace() == ColorSpace.get(ColorSpace.Named.SRGB)
                && Bitmap.createBitmap(1, 1, Bitmap.Config.RGBA_F16).getColorSpace()
                        == ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB)
                && px.getColor(0, 0).toArgb() == Color.RED);
        boolean noBuffer = false;
        try {
            px.getHardwareBuffer();
        } catch (IllegalStateException e) {
            noBuffer = true;
        }
        // A software bitmap has no buffer; buffers themselves are CPU-backed and can be made.
        HardwareBuffer hb = HardwareBuffer.create(4, 4, HardwareBuffer.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
        check("hardware buffers", noBuffer && hb.getWidth() == 4
                && hb.getFormat() == HardwareBuffer.RGBA_8888
                && HardwareBuffer.isSupported(4, 4, HardwareBuffer.RGBA_8888, 1,
                        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE));
        hb.close();

        Gainmap gm = new Gainmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8));
        gm.setRatioMax(4, 4, 4);
        px.setGainmap(gm);
        Parcel p = Parcel.obtain();
        px.writeToParcel(p, 0);
        p.setDataPosition(0);
        Bitmap parceled = Bitmap.CREATOR.createFromParcel(p);
        check("bitmap parcel with gainmap", parceled.getWidth() == 2
                && parceled.getPixel(0, 0) == Color.RED && parceled.hasGainmap()
                && parceled.getGainmap().getRatioMax()[0] == 4
                && parceled.getGainmap().getRatioMin()[0] == 1
                && parceled.getGainmap().getDisplayRatioForFullHdr() == 2);
    }

    static void camera() {
        Camera cam = new Camera();
        Matrix m = new Matrix();
        cam.getMatrix(m);
        check("camera identity", m.isIdentity() && cam.getLocationZ() == -8);
        cam.save();
        cam.rotateX(90);
        cam.getMatrix(m);
        float[] v = new float[9];
        m.getValues(v);
        // CTS CameraTest.testRotateX.
        check("camera rotateX " + Arrays.toString(v), close(v, new float[] {1, 0, 0, 0, 0, 0,
                0, -0.0017361111f, 1}));
        cam.restore();
        cam.rotateZ(90);
        cam.getMatrix(m);
        m.getValues(v);
        check("camera rotateZ " + Arrays.toString(v), close(v, new float[] {0, 1, 0, -1, 0, 0,
                0, 0, 1}));
        Bitmap bm = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        c.translate(10, 10);
        cam.applyToCanvas(c);
        Paint red = new Paint();
        red.setColor(Color.RED);
        c.drawRect(0, 0, 5, 2, red);
        check("camera applyToCanvas", bm.getPixel(11, 7) == Color.RED
                && bm.getPixel(13, 11) == 0);
    }

    static void movie() throws Exception {
        byte[] gif = gif();
        Movie movie = Movie.decodeByteArray(gif, 0, gif.length);
        check("movie " + (movie == null ? null : movie.width() + "x" + movie.height() + " "
                + movie.duration()), movie != null && movie.width() == 8
                && movie.height() == 8 && movie.duration() == 200);
        Bitmap bm = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        boolean first = movie.setTime(50);
        movie.draw(c, 0, 0);
        int a = bm.getPixel(4, 4);
        boolean second = movie.setTime(150);
        movie.draw(c, 0, 0);
        int b = bm.getPixel(4, 4);
        check("movie frames " + first + " " + Integer.toHexString(a) + " " + second + " "
                + Integer.toHexString(b), !first && second && a == Color.RED && b == Color.BLUE);
        check("movie rejects junk", Movie.decodeByteArray(new byte[] {1, 2, 3}, 0, 3) == null);
    }

    /**
     * Font.getGlyphBounds and getMetrics of a shaped font: per glyph id, the advance and ink
     * bounds Paint gives for the character (getRunAdvance, getTextBounds) at two sizes, with
     * scale X, skew and fake bold; the paint's typeface ignored; AOSP's argument handling; the
     * cost of a call. {@link #textAdvances} derives the advances themselves.
     */
    static void glyphBounds() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        String text = "Hg/";
        PositionedGlyphs g = TextRunShaper.shapeTextRun(text, 0, 3, 0, 3, 0, 0, false, p);
        Font f = g.getFont(0);
        RectF b = new RectF();
        Rect want = new Rect();
        for (float size : new float[] {20, 37}) {
            p.setTextSize(size);
            for (float[] style : new float[][] {{1, 0, 0}, {2, 0, 0}, {1, -0.25f, 0}, {1, 0, 1}}) {
                p.setTextScaleX(style[0]);
                p.setTextSkewX(style[1]);
                p.setFakeBoldText(style[2] != 0);
                for (int i = 0; i < 3; i++) {
                    float adv = f.getGlyphBounds(g.getGlyphId(i), p, b);
                    // The same Skia advance minikin lays a one-glyph run out with (whole sizes:
                    // the same layout size), through HarfBuzz's 24.8 fixed point.
                    float run = p.getRunAdvance(text, i, i + 1, i, i + 1, false, i + 1);
                    p.getTextBounds(text, i, i + 1, want);
                    check("glyph bounds " + size + Arrays.toString(style) + " " + text.charAt(i)
                            + " " + adv + " " + b + " / " + run + " " + want,
                            run == hbFixed(adv) && b.left == want.left && b.top == want.top
                            && b.right == want.right && b.bottom == want.bottom);
                }
            }
        }
        p.setTextScaleX(1);
        p.setTextSkewX(0);
        p.setFakeBoldText(false);
        int h = g.getGlyphId(0);
        float plain = f.getGlyphBounds(h, p, b);
        RectF upright = new RectF(b);
        p.setTextScaleX(2);
        float wide = f.getGlyphBounds(h, p, b);
        check("glyph scaleX " + plain + " " + upright + " / " + wide + " " + b,
                Math.abs(wide - 2 * plain) <= 1 && b.width() > 1.8f * upright.width());
        p.setTextScaleX(1);
        p.setLinearText(true);
        float unhinted = f.getGlyphBounds(h, p, null);
        p.setLinearText(false);
        p.setTextSkewX(-0.5f);
        float skewed = f.getGlyphBounds(h, p, b);
        // Skew turns Skia's hinting off: the unhinted advance.
        check("glyph skew " + skewed + " " + b + " / " + upright + " " + unhinted,
                skewed == unhinted && skewed != plain && b.left == upright.left
                && b.right > upright.right + 5 && Math.abs(b.top - upright.top) <= 1);
        p.setTextSkewX(0);
        p.setTypeface(Typeface.MONOSPACE);
        p.setFontVariationSettings("'wght' 900");
        check("glyph paint typeface ignored", f.getGlyphBounds(h, p, b) == plain
                && b.equals(upright));
        Paint.FontMetrics fm = new Paint.FontMetrics();
        f.getMetrics(p, fm);
        f.getMetrics(p, null);
        p.setTypeface(null);
        p.setFontVariationSettings(null);
        Paint.FontMetrics pm = p.getFontMetrics();
        check("font metrics " + fm.ascent + " " + fm.descent + " / " + pm.ascent + " "
                + pm.descent, fm.top == pm.top && fm.ascent == pm.ascent
                && fm.descent == pm.descent && fm.bottom == pm.bottom && fm.leading == pm.leading);
        check("glyph without box", f.getGlyphBounds(h, p, null) == plain);
        b.set(1, 2, 3, 4);
        // Glyph ids are 16-bit natively: -1 is 65535, past the font's glyphs.
        check("glyph out of range " + b, f.getGlyphBounds(-1, p, b) == 0 && b.isEmpty()
                && f.getGlyphBounds(65536 + h, p, b) == plain);
        try {
            f.getGlyphBounds(h, null, b);
            check("glyph null paint throws", false);
        } catch (NullPointerException expected) {
        }
        int n = 1_000_000;
        float sum = 0;
        for (int k = 0; k < 2; k++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
                sum += f.getGlyphBounds(g.getGlyphId(i % 3), p, b);
            }
            if (k == 1) {
                System.out.println("getGlyphBounds " + (System.nanoTime() - t0) / n + " ns/call "
                        + (sum > 0));
            }
        }
    }

    /** minikin's HBFloatToFixed and back (HbUtils.h): 24.8 fixed point, truncated. */
    static float hbFixed(float v) {
        return (int) (v * 256) / 256f;
    }

    /**
     * Android's run advance of one Roboto glyph advancing {@code units} of its 2048-unit em
     * (hmtx), AOSP @ android-15.0.0_r36:
     * <ol>
     * <li>minikin lays out at the paint's size, truncated unless linear text (hwui
     * MinikinUtils.cpp 41-42);
     * <li>Skia sizes FreeType at the text matrix scale {@code size × scaleX}, in 26.6 truncated
     * (SkScalerContext.cpp computeMatrices, kFull; SkFontHost_FreeType.cpp 1035-1037);
     * <li>hinting is off for skewed text (isAxisAligned, 711-715, 840-844), HINTING_OFF and
     * linear text, which measure FreeType's linearHoriAdvance, {@code FT_MulDiv(units,
     * x_scale, 64)} in 16.16, times the remaining matrix's x scale, {@code a × (1 / a)} when
     * skewed (computeMatrices 961-964) and 1 otherwise (958-964, 1371-1374);
     * <li>hinted, FreeType loads TrueType at the integer ppem Roboto's head flags ask for
     * (ttobjs.c 1416-1428; ppem = 26.6 size rounded, ftobjs.c 3353-3364) and rounds the
     * advance, {@code FT_PIX_ROUND(FT_MulFix(units, x_scale))} (ftobjs.c 889);
     * <li>minikin hands it to HarfBuzz in 24.8 fixed point, truncated (LayoutCore.cpp 71-94).
     * </ol>
     * Subpixel positioning and fake bold leave it alone.
     */
    static float androidAdvance(int units, float size, float scaleX, float skewX, boolean linear,
            boolean hintingOff) {
        float layout = linear ? size : (int) size;
        float a = layout * scaleX;
        int p64 = (int) (a * 64);
        if (skewX != 0 || linear || hintingOff) {
            long xScale = (p64 * 65536L + 1024) / 2048;  // FT_DivFix(p64, upem)
            long lin = (units * xScale + 32) / 64;  // FT_MulDiv(units, x_scale, 64)
            return hbFixed(lin / 65536f * (skewX != 0 ? a * (1 / a) : 1));
        }
        long ppem = (p64 + 32) >> 6;
        long xScale = (ppem * 64 * 65536L + 1024) / 2048;
        long adv = (units * xScale + 0x8000) >> 16;  // FT_MulFix
        return hbFixed(((adv + 32) & ~63) / 64f);
    }

    /**
     * Text advances under scale X, skew, fake bold, linear text, subpixel positioning and
     * HINTING_OFF at two whole sizes and a fractional one, against {@link #androidAdvance} for
     * Roboto's 'n' (1131 units) and 'H' (1461): getRunAdvance per glyph and of "nH" (no
     * kerning between them), getTextWidths, measureText (the sum's ceiling) and, at whole sizes,
     * Font.getGlyphBounds (Skia's advance, before HarfBuzz's fixed point).
     */
    static void textAdvances() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PositionedGlyphs shaped = TextRunShaper.shapeTextRun("nH", 0, 2, 0, 2, 0, 0, false, p);
        Font f = shaped.getFont(0);
        int nGlyph = shaped.getGlyphId(0);
        int[] units = {1131, 1461};
        float[] widths = new float[2];
        int cases = 0;
        for (float size : new float[] {20, 37, 13.7f}) {
            for (float scaleX : new float[] {1, 0.5f, 2, 1.3f}) {
                for (float skewX : new float[] {0, -0.25f, 0.5f}) {
                    for (int flags : new int[] {0, Paint.LINEAR_TEXT_FLAG,
                            Paint.SUBPIXEL_TEXT_FLAG, Paint.FAKE_BOLD_TEXT_FLAG,
                            Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG, -1}) {
                        boolean hintingOff = flags == -1;
                        p.setFlags(Paint.ANTI_ALIAS_FLAG | (hintingOff ? 0 : flags));
                        p.setHinting(hintingOff ? Paint.HINTING_OFF : Paint.HINTING_ON);
                        p.setTextSize(size);
                        p.setTextScaleX(scaleX);
                        p.setTextSkewX(skewX);
                        boolean linear = (flags & Paint.LINEAR_TEXT_FLAG) != 0 && !hintingOff;
                        float n = androidAdvance(units[0], size, scaleX, skewX, linear,
                                hintingOff);
                        float h = androidAdvance(units[1], size, scaleX, skewX, linear,
                                hintingOff);
                        p.getTextWidths("nH", widths);
                        float runN = p.getRunAdvance("n", 0, 1, 0, 1, false, 1);
                        float runH = p.getRunAdvance("H", 0, 1, 0, 1, false, 1);
                        float runNH = p.getRunAdvance("nH", 0, 2, 0, 2, false, 2);
                        boolean ok = runN == n && runH == h && runNH == n + h
                                && widths[0] == n && widths[1] == h
                                && p.measureText("nH") == (float) Math.ceil(n + h);
                        if (size == (int) size) {
                            // Skia's own advance, rounded or not, before the 24.8 conversion.
                            ok &= hbFixed(f.getGlyphBounds(nGlyph, p, null)) == n;
                        }
                        check("advance " + size + " x" + scaleX + " skew " + skewX + " flags "
                                + flags + ": " + runN + " " + runH + " " + runNH + " "
                                + Arrays.toString(widths) + " / " + n + " " + h, ok);
                        cases++;
                    }
                }
            }
        }
        p.setFlags(Paint.ANTI_ALIAS_FLAG);
        p.setHinting(Paint.HINTING_ON);
        p.setTextSkewX(0);
        // A single glyph's run at scale X carries no shaping residue (was 6.005 for 'g').
        p.setTextSize(8);
        p.setTextScaleX(1.3f);
        float g = p.getRunAdvance("g", 0, 1, 0, 1, false, 1);
        check("advance residue " + g, g == (int) g);
        System.out.println("text advances: " + cases + " cases");
    }

    /**
     * Glyph-level text: TextRunShaper's glyphs and fonts (a fallback font for CJK when the
     * system has one), drawGlyphs of them drawing exactly what drawText draws, and MeasuredText
     * widths and drawTextRun. {@link #glyphBounds} checks Font's per-glyph measurement.
     */
    static void glyphs() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(20);
        String text = "Hi \u4e2d";
        PositionedGlyphs g = TextRunShaper.shapeTextRun(text, 0, text.length(), 0,
                text.length(), 10, 30, false, p);
        Font f0 = g.getFont(0);
        Font last = g.getFont(g.glyphCount() - 1);
        check("shapeTextRun " + g, g.glyphCount() == 4 && g.getGlyphX(0) == 10
                && g.getGlyphY(0) == 30 && g.getOffsetX() == 10
                && Math.abs(g.getAdvance() - p.measureText(text)) < 0.01f
                && g.getAscent() < 0 && g.getDescent() > 0 && g.getGlyphId(0) != 0
                && g.getGlyphX(1) > g.getGlyphX(0) && !g.getFakeBold(0));
        check("glyph fonts " + f0 + " / " + last, f0 != null && last != null
                && f0 == g.getFont(1) && f0.equals(g.getFont(2))
                && f0.getStyle().getWeight() == 400 && f0.getBuffer().remaining() > 1000
                && f0.getBuffer().getInt(0) != 0 && f0.hashCode() == g.getFont(1).hashCode());
        Bitmap a = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888);
        Bitmap b = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888);
        new Canvas(a).drawText(text, 10, 30, p);
        Canvas cb = new Canvas(b);
        // One drawGlyphs per font run, as Compose and Telegram draw shaped text.
        int n = g.glyphCount();
        for (int i = 0; i < n; ) {
            Font f = g.getFont(i);
            int j = i;
            while (j < n && g.getFont(j) == f) {
                j++;
            }
            int[] ids = new int[j - i];
            float[] pos = new float[2 * (j - i)];
            for (int k = i; k < j; k++) {
                ids[k - i] = g.getGlyphId(k);
                pos[2 * (k - i)] = g.getGlyphX(k);
                pos[2 * (k - i) + 1] = g.getGlyphY(k);
            }
            cb.drawGlyphs(ids, 0, pos, 0, ids.length, f, p);
            i = j;
        }
        check("drawGlyphs as drawText", a.sameAs(b) && ink(b, 10, 10, 30, 32));
        try {
            cb.drawGlyphs(new int[1], 0, new float[1], 0, 1, f0, p);
            check("drawGlyphs short positions throw", false);
        } catch (IndexOutOfBoundsException expected) {
        }

        MeasuredText mt = new MeasuredText.Builder("Hello".toCharArray())
                .appendStyleRun(p, 3, false).appendReplacementRun(p, 2, 7).build();
        check("MeasuredText widths", Math.abs(mt.getWidth(0, 3) - p.measureText("Hel")) < 0.01f
                && mt.getCharWidthAt(3) == 7 && mt.getCharWidthAt(4) == 0
                && mt.getWidth(0, 5) == mt.getWidth(0, 3) + 7);
        Rect r = new Rect();
        mt.getBounds(0, 3, r);
        Paint.FontMetricsInt fm = new Paint.FontMetricsInt();
        mt.getFontMetricsInt(0, 5, fm);
        check("MeasuredText bounds " + r + " " + fm, r.width() > 20 && r.top < 0
                && fm.ascent == p.getFontMetricsInt().ascent);
        a.eraseColor(0);
        b.eraseColor(0);
        new Canvas(a).drawText("Hel", 5, 30, p);
        new Canvas(b).drawTextRun(mt, 0, 3, 0, 5, 5, 30, false, p);
        check("drawTextRun(MeasuredText)", a.sameAs(b) && ink(b, 5, 10, 30, 32));
        try {
            new MeasuredText.Builder("ab".toCharArray()).appendStyleRun(p, 1, false).build();
            check("MeasuredText incomplete throws", false);
        } catch (IllegalStateException expected) {
        }
    }

    /**
     * ImageDecoder gives an AnimatedImageDrawable for an animated GIF: it reports animation in
     * the header, starts only when asked, advances frames with time on draws, and ends after its
     * repetitions with the callbacks told.
     */
    static void animatedImage() throws Exception {
        byte[] gif = gif();
        boolean[] animated = new boolean[1];
        Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(gif)),
                (decoder, info, src) -> animated[0] = info.isAnimated());
        check("decodeDrawable animated " + d, animated[0] && d instanceof AnimatedImageDrawable
                && d.getIntrinsicWidth() == 8 && d.getIntrinsicHeight() == 8);
        AnimatedImageDrawable ad = (AnimatedImageDrawable) d;
        int[] events = new int[2];
        ad.registerAnimationCallback(new Animatable2.AnimationCallback() {
            @Override
            public void onAnimationStart(Drawable drawable) {
                events[0]++;
            }

            @Override
            public void onAnimationEnd(Drawable drawable) {
                events[1]++;
            }
        });
        ad.setBounds(0, 0, 16, 16);
        Bitmap bm = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        ad.draw(c);
        int still = bm.getPixel(12, 12);
        ad.setRepeatCount(0);
        ad.start();
        boolean running = ad.isRunning();
        ad.draw(c);
        int first = bm.getPixel(12, 12);
        Thread.sleep(130);
        ad.draw(c);
        int second = bm.getPixel(12, 12);
        Thread.sleep(130);
        ad.draw(c);
        int end = bm.getPixel(12, 12);
        check("animated frames " + Integer.toHexString(still) + " " + Integer.toHexString(first)
                + " " + Integer.toHexString(second) + " " + Integer.toHexString(end) + " events "
                + events[0] + "/" + events[1], still == Color.RED && running
                && first == Color.RED && second == Color.BLUE && end == Color.BLUE
                && !ad.isRunning() && events[0] == 1 && events[1] == 1
                && ad.getRepeatCount() == 0);
        ad.start();
        ad.draw(c);
        check("animated restarts at frame 0", bm.getPixel(12, 12) == Color.RED && ad.isRunning());
        ad.stop();
        check("animated stop", !ad.isRunning() && events[1] == 2);
        // Software pixels, to read them (the default allocator gives HARDWARE, as on Android).
        Bitmap still2 = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(gif)),
                (dec, info, src) -> dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
        check("decodeBitmap of animated GIF", still2.getPixel(4, 4) == Color.RED);
        // From a file, read through its descriptor: the drawable takes the file's bytes, and the
        // source opens again for a bitmap.
        java.io.File file = java.io.File.createTempFile("animated", ".gif");
        file.deleteOnExit();
        java.nio.file.Files.write(file.toPath(), gif);
        ImageDecoder.Source fileSource = ImageDecoder.createSource(file);
        Drawable fromFile = ImageDecoder.decodeDrawable(fileSource,
                (decoder, info, src) -> animated[0] = !info.isAnimated());
        Bitmap stillFromFile = ImageDecoder.decodeBitmap(fileSource,
                (dec, info, src) -> dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
        check("animated GIF from a file " + fromFile, !animated[0]
                && fromFile instanceof AnimatedImageDrawable
                && stillFromFile.getPixel(4, 4) == Color.RED);
        file.delete();
        animatedSources(gif);
    }

    /**
     * An animated GIF read natively from where it is: a declared-length descriptor range
     * (openRawResourceFd), a stored and a deflated asset; and bounds-only decodes of the same
     * sources, which read only the header.
     */
    static void animatedSources(byte[] gif) throws Exception {
        java.io.File padded = java.io.File.createTempFile("animated", ".bin");
        padded.deleteOnExit();
        byte[] withPadding = new byte[5 + gif.length + 7];
        System.arraycopy(gif, 0, withPadding, 5, gif.length);
        java.nio.file.Files.write(padded.toPath(), withPadding);
        java.io.File apk = java.io.File.createTempFile("animated", ".zip");
        apk.deleteOnExit();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(
                new java.io.FileOutputStream(apk))) {
            java.util.zip.ZipEntry stored = new java.util.zip.ZipEntry("assets/stored.gif");
            stored.setMethod(java.util.zip.ZipEntry.STORED);
            stored.setSize(gif.length);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(gif);
            stored.setCrc(crc.getValue());
            zip.putNextEntry(stored);
            zip.write(gif);
            zip.putNextEntry(new java.util.zip.ZipEntry("assets/deflated.gif"));
            zip.write(gif);
        }
        android.content.res.AssetManager assets =
                android.content.res.AssetManager.openApks(apk.getPath());
        ImageDecoder.Source[] sources = {
            ImageDecoder.createSource(() -> new android.content.res.AssetFileDescriptor(
                    android.os.ParcelFileDescriptor.open(padded,
                            android.os.ParcelFileDescriptor.MODE_READ_ONLY), 5, gif.length)),
            ImageDecoder.createSource(assets, "stored.gif"),
            ImageDecoder.createSource(assets, "deflated.gif"),
        };
        StringBuilder got = new StringBuilder();
        boolean ok = true;
        for (ImageDecoder.Source source : sources) {
            boolean[] animated = new boolean[1];
            Drawable d = ImageDecoder.decodeDrawable(source,
                    (decoder, info, src) -> animated[0] = info.isAnimated());
            Bitmap bm = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 8, 8);
            d.draw(new Canvas(bm));
            got.append(d.getClass().getSimpleName()).append(' ').append(animated[0]).append(' ')
                    .append(Integer.toHexString(bm.getPixel(4, 4))).append("; ");
            ok &= d instanceof AnimatedImageDrawable && animated[0]
                    && bm.getPixel(4, 4) == Color.RED;
        }
        check("animated GIF from a descriptor range and assets: " + got, ok);

        String bounds = "";
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        for (String name : new String[] {"stored.gif", "deflated.gif"}) {
            try (java.io.InputStream in = assets.open(name)) {
                in.mark(Integer.MAX_VALUE);
                BitmapFactory.decodeStream(in, null, o);
                bounds += o.outWidth + "x" + o.outHeight + " " + o.outMimeType + ", ";
                in.reset();
                Bitmap full = BitmapFactory.decodeStream(in);
                bounds += "full " + (full != null ? Integer.toHexString(full.getPixel(4, 4)) : null)
                        + ", ";
            }
        }
        BitmapFactory.decodeStream(new java.io.BufferedInputStream(
                new java.io.ByteArrayInputStream(gif)), null, o);
        bounds += "stream " + o.outWidth + "x" + o.outHeight + " " + o.outMimeType + ", ";
        try (java.io.FileInputStream in = new java.io.FileInputStream(padded)) {
            in.skipNBytes(5);
            BitmapFactory.decodeFileDescriptor(in.getFD(), null, o);
            bounds += "fd " + o.outWidth + "x" + o.outHeight + " at " + in.getChannel().position();
        }
        check("bounds of asset, stream and descriptor sources: " + bounds, bounds.equals(
                "8x8 image/gif, full ffff0000, 8x8 image/gif, full ffff0000, "
                + "stream 8x8 image/gif, fd 8x8 at 5"));
        assets.close();
        padded.delete();
        apk.delete();
    }

    /** Whether {@code px} is opaque {@code (r, g, b)} within 2 levels. */
    static boolean rgbNear(int px, int r, int g, int b) {
        return Color.alpha(px) == 255 && Math.abs(Color.red(px) - r) <= 2
                && Math.abs(Color.green(px) - g) <= 2 && Math.abs(Color.blue(px) - b) <= 2;
    }

    /** The first pixel's stored bytes (RGBA order) as an int, as {@code rgbNear} reads it. */
    static int stored(Bitmap bm) {
        java.nio.ByteBuffer raw = java.nio.ByteBuffer.allocate(bm.getByteCount());
        bm.copyPixelsToBuffer(raw);
        return Color.argb(raw.get(3) & 0xFF, raw.get(0) & 0xFF, raw.get(1) & 0xFF,
                raw.get(2) & 0xFF);
    }

    /**
     * A PNG of Display P3 (200, 100, 50) with its ICC profile, as AOSP decodes it: the pixels
     * stay in P3 (the embedded space; {@code outColorSpace} and {@code getColorSpace} say so),
     * {@code getPixel} and drawing into an sRGB bitmap convert to sRGB (littleCMS gives
     * (215, 93, 31)); {@code inPreferredColorSpace} sRGB converts the pixels themselves;
     * ImageDecoder reports the header's space and converts into a target space; a bitmap
     * created in P3 is erased with sRGB colors converted; setColorSpace only retags.
     */
    static void decodedColorSpaces() throws Exception {
        byte[] png = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                System.getProperty("graphics.fixtures"), "display-p3.png"));
        ColorSpace p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3);
        ColorSpace srgb = ColorSpace.get(ColorSpace.Named.SRGB);
        BitmapFactory.Options o = new BitmapFactory.Options();
        Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        int px = bm.getPixel(0, 0);
        int raw = stored(bm);
        check("decode keeps Display P3: " + bm.getColorSpace() + " out " + o.outColorSpace
                + " pixel " + Integer.toHexString(px) + " stored " + Integer.toHexString(raw),
                bm.getColorSpace() == p3 && o.outColorSpace == p3 && rgbNear(px, 215, 93, 31)
                && rgbNear(raw, 200, 100, 50));

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(png, 0, png.length, bounds);
        check("bounds report the color space " + bounds.outColorSpace, bounds.outColorSpace == p3);

        Bitmap drawn = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        new Canvas(drawn).drawBitmap(bm, 0, 0, null);
        check("a P3 bitmap draws as sRGB " + Integer.toHexString(drawn.getPixel(4, 4)),
                rgbNear(drawn.getPixel(4, 4), 215, 93, 31));

        BitmapFactory.Options toSrgb = new BitmapFactory.Options();
        toSrgb.inPreferredColorSpace = srgb;
        Bitmap converted = BitmapFactory.decodeByteArray(png, 0, png.length, toSrgb);
        check("inPreferredColorSpace sRGB converts " + converted.getColorSpace() + " stored "
                + Integer.toHexString(stored(converted)), converted.getColorSpace() == srgb
                && toSrgb.outColorSpace == srgb && rgbNear(stored(converted), 215, 93, 31));
        boolean lab = false;
        try {
            BitmapFactory.Options bad = new BitmapFactory.Options();
            bad.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.CIE_LAB);
            BitmapFactory.decodeByteArray(png, 0, png.length, bad);
        } catch (IllegalArgumentException e) {
            lab = true;
        }
        check("inPreferredColorSpace Lab throws", lab);

        ColorSpace adobe = ColorSpace.get(ColorSpace.Named.ADOBE_RGB);
        ColorSpace[] header = new ColorSpace[1];
        Bitmap decoded = ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(java.nio.ByteBuffer.wrap(png)), (d, info, src) -> {
                    header[0] = info.getColorSpace();
                    d.setTargetColorSpace(adobe);
                    d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        check("ImageDecoder header " + header[0] + ", target " + decoded.getColorSpace() + " "
                + Integer.toHexString(decoded.getPixel(0, 0)), header[0] == p3
                && decoded.getColorSpace() == adobe && rgbNear(decoded.getPixel(0, 0), 215, 93, 31));

        Bitmap made = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888, true, p3);
        made.eraseColor(Color.rgb(215, 93, 31));
        check("created in P3 " + Integer.toHexString(stored(made)),
                made.getColorSpace() == p3 && rgbNear(stored(made), 200, 100, 50)
                && rgbNear(made.getPixel(0, 0), 215, 93, 31));
        Bitmap retag = converted.copy(Bitmap.Config.ARGB_8888, true);
        retag.setColorSpace(p3);
        check("setColorSpace retags " + Integer.toHexString(retag.getPixel(0, 0)),
                retag.getColorSpace() == p3 && rgbNear(stored(retag), 215, 93, 31)
                && !rgbNear(retag.getPixel(0, 0), 215, 93, 31));
    }

    /**
     * ImageDecoder applies a JPEG's EXIF orientation (6: rotate 90 clockwise) and reports the
     * oriented size; BitmapFactory, as on Android, does not.
     */
    static void exifOrientation() throws Exception {
        BufferedImage img = new BufferedImage(16, 8, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 16; x++) {
                img.setRGB(x, y, x < 8 ? 0xff0000 : 0x0000ff);
            }
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "jpeg", bos);
        byte[] jpeg = bos.toByteArray();
        // APP1 Exif: little-endian TIFF, one IFD entry Orientation (0x0112, SHORT) = 6.
        byte[] app1 = {(byte) 0xff, (byte) 0xe1, 0, 34, 'E', 'x', 'i', 'f', 0, 0,
                'I', 'I', 42, 0, 8, 0, 0, 0, 1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0,
                0, 0, 0, 0};
        byte[] data = new byte[jpeg.length + app1.length];
        data[0] = jpeg[0];
        data[1] = jpeg[1];
        System.arraycopy(app1, 0, data, 2, app1.length);
        System.arraycopy(jpeg, 2, data, 2 + app1.length, jpeg.length - 2);
        int[] size = new int[2];
        Bitmap bm = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data)),
                (decoder, info, src) -> {
                    size[0] = info.getSize().getWidth();
                    size[1] = info.getSize().getHeight();
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        int top = bm.getPixel(4, 2);
        int bottom = bm.getPixel(4, 13);
        check("EXIF rotated " + size[0] + "x" + size[1] + " " + bm.getWidth() + "x"
                + bm.getHeight() + " " + Integer.toHexString(top) + " "
                + Integer.toHexString(bottom), size[0] == 8 && size[1] == 16
                && bm.getWidth() == 8 && bm.getHeight() == 16 && Color.red(top) > 200
                && Color.blue(top) < 60 && Color.blue(bottom) > 200 && Color.red(bottom) < 60);
        ImageDecoder.Source half = ImageDecoder.createSource(ByteBuffer.wrap(data));
        Bitmap scaled = ImageDecoder.decodeBitmap(half,
                (decoder, info, src) -> {
                    decoder.setTargetSize(4, 8);
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
        check("EXIF rotated and scaled", scaled.getWidth() == 4 && scaled.getHeight() == 8
                && Color.red(scaled.getPixel(2, 1)) > 200 && Color.blue(scaled.getPixel(2, 6)) > 200);
        Bitmap raw = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length);
        check("BitmapFactory ignores EXIF", raw.getWidth() == 16 && raw.getHeight() == 8);
    }

    /** An 8x8 two-frame GIF: red then blue, 100 ms each. */
    static byte[] gif() throws Exception {
        ImageWriter w = ImageIO.getImageWritersByFormatName("gif").next();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            w.setOutput(ios);
            w.prepareWriteSequence(null);
            for (int color : new int[] {0xffff0000, 0xff0000ff}) {
                BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < 8; y++) {
                    for (int x = 0; x < 8; x++) {
                        img.setRGB(x, y, color);
                    }
                }
                IIOMetadata md = w.getDefaultImageMetadata(
                        ImageTypeSpecifier.createFromRenderedImage(img), null);
                String format = md.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) md.getAsTree(format);
                IIOMetadataNode gce = new IIOMetadataNode("GraphicControlExtension");
                gce.setAttribute("disposalMethod", "none");
                gce.setAttribute("userInputFlag", "FALSE");
                gce.setAttribute("transparentColorFlag", "FALSE");
                gce.setAttribute("delayTime", "10");
                gce.setAttribute("transparentColorIndex", "0");
                root.appendChild(gce);
                md.setFromTree(format, root);
                w.writeToSequence(new IIOImage(img, null, md), null);
            }
            w.endWriteSequence();
        }
        return bos.toByteArray();
    }

    static void pdf() throws Exception {
        PdfDocument doc = new PdfDocument();
        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(200, 300, 1)
                .setContentRect(new Rect(10, 10, 190, 290)).create();
        PdfDocument.Page page = doc.startPage(info);
        Canvas c = page.getCanvas();
        Paint p = new Paint();
        c.drawRect(0, 0, 50, 50, p);
        p.setTextSize(20);
        c.drawText("Droiduin", 10, 100, p);
        boolean sizeOk = c.getWidth() == 180 && c.getHeight() == 280;
        doc.finishPage(page);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.writeTo(out);
        doc.close();
        String head = new String(out.toByteArray(), 0, 5, "ISO-8859-1");
        String all = new String(out.toByteArray(), "ISO-8859-1");
        check("pdf " + head + " " + out.size(), head.equals("%PDF-") && sizeOk
                && page.getCanvas() == null && doc.getPages().size() == 1
                && all.contains("/MediaBox [0 0 200 300]"));
        boolean closed = false;
        try {
            doc.startPage(info);
        } catch (IllegalStateException e) {
            closed = true;
        }
        check("pdf closed", closed);
    }

    /** Renders a PdfDocument-written file back: sizes, pixels, transform, clip, state checks. */
    static void pdfRenderer() throws Exception {
        PdfDocument doc = new PdfDocument();
        PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(200, 300, 1).create());
        Paint p = new Paint();
        p.setColor(Color.RED);
        page.getCanvas().drawRect(20, 30, 80, 90, p);
        p.setColor(Color.BLACK);
        p.setTextSize(30);
        page.getCanvas().drawText("Droiduin", 20, 200, p);
        doc.finishPage(page);
        page = doc.startPage(new PdfDocument.PageInfo.Builder(400, 100, 2).create());
        page.getCanvas().drawColor(Color.BLUE);
        doc.finishPage(page);
        File file = new File("target/graphicstest/renderer.pdf");
        try (FileOutputStream out = new FileOutputStream(file)) {
            doc.writeTo(out);
        }
        doc.close();

        PdfRenderer r = new PdfRenderer(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY));
        check("pdf renderer count " + r.getPageCount(), r.getPageCount() == 2);
        check("pdf renderer print scaling", r.shouldScaleForPrinting());
        PdfRenderer.Page p0 = r.openPage(0);
        check("pdf page size " + p0.getWidth() + "x" + p0.getHeight(),
                p0.getWidth() == 200 && p0.getHeight() == 300 && p0.getIndex() == 0);
        check("pdf one page open", throwsIse(() -> r.openPage(1)));

        // No clip, no transform: the page fills the bitmap, drawn over its pixels.
        Bitmap b = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        p0.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        check("pdf rect " + Integer.toHexString(b.getPixel(50, 60)), b.getPixel(50, 60) == Color.RED
                && b.getPixel(15, 60) == Color.WHITE && b.getPixel(85, 60) == Color.WHITE
                && b.getPixel(50, 95) == Color.WHITE);
        int ink = 0;
        for (int y = 175; y < 205; y++) {
            for (int x = 20; x < 180; x++) {
                ink += b.getPixel(x, y) != Color.WHITE ? 1 : 0;
            }
        }
        check("pdf text ink " + ink, ink > 300 && b.getPixel(100, 250) == Color.WHITE);

        // A transform scales the page 2x into a larger bitmap.
        Bitmap big = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setScale(2, 2);
        p0.render(big, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
        check("pdf transform", big.getPixel(150, 170) == Color.RED
                && big.getPixel(30, 50) == Color.TRANSPARENT
                && big.getPixel(165, 185) == Color.TRANSPARENT);

        // A clip without a transform stretches the page into the clip only.
        Bitmap clipped = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888);
        clipped.eraseColor(Color.GREEN);
        p0.render(clipped, new Rect(100, 0, 200, 300), null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        check("pdf clip", clipped.getPixel(125, 60) == Color.RED
                && clipped.getPixel(50, 60) == Color.GREEN
                && clipped.getPixel(105, 60) == Color.GREEN);
        check("pdf bad clip", throwsIae(() -> p0.render(b, new Rect(0, 0, 201, 10), null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)));
        check("pdf bad config", throwsIae(() -> p0.render(
                Bitmap.createBitmap(10, 10, Bitmap.Config.RGB_565), null, null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)));

        // Release-build render time for a typical screen-sized page (1080 px wide).
        Bitmap screen = Bitmap.createBitmap(1080, 1620, Bitmap.Config.ARGB_8888);
        Matrix fit = new Matrix();
        fit.setScale(5.4f, 5.4f);
        int runs = 20;
        long t0 = System.nanoTime();
        for (int i = 0; i < runs; i++) {
            p0.render(screen, null, fit, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        }
        System.out.printf("pdf render 1080x1620: %.2f ms/page%n",
                (System.nanoTime() - t0) / 1e6 / runs);

        p0.close();
        check("pdf page closed", throwsIse(() -> p0.render(b, null, null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)) && throwsIse(p0::close));
        PdfRenderer.Page p1 = r.openPage(1);
        Bitmap wide = Bitmap.createBitmap(400, 100, Bitmap.Config.ARGB_8888);
        p1.render(wide, null, null, new RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY)
                .setRenderFlags(RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS).build());
        check("pdf page 2", p1.getWidth() == 400 && p1.getHeight() == 100
                && wide.getPixel(390, 90) == Color.BLUE);
        check("pdf close with page open", throwsIse(r::close));
        p1.close();
        r.close();
        check("pdf renderer closed", throwsIse(r::getPageCount) && throwsIse(() -> r.openPage(0)));

        File junk = new File("target/graphicstest/junk.pdf");
        try (FileOutputStream out = new FileOutputStream(junk)) {
            out.write("not a pdf".getBytes("US-ASCII"));
        }
        boolean ioe = false;
        try {
            new PdfRenderer(ParcelFileDescriptor.open(junk, ParcelFileDescriptor.MODE_READ_ONLY));
        } catch (IOException e) {
            ioe = true;
        }
        check("pdf junk", ioe);
    }

    static boolean throwsIse(Runnable r) {
        try {
            r.run();
        } catch (IllegalStateException e) {
            return true;
        }
        return false;
    }

    static boolean throwsIae(Runnable r) {
        try {
            r.run();
        } catch (IllegalArgumentException e) {
            return true;
        }
        return false;
    }

    static void drawables() {
        ColorStateList csl = new ColorStateList(
                new int[][] {{android.R.attr.state_pressed}, {}},
                new int[] {Color.RED, Color.BLUE});
        ColorStateListDrawable d = new ColorStateListDrawable(csl);
        d.setBounds(0, 0, 4, 4);
        Bitmap bm = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        d.draw(c);
        int idle = bm.getPixel(1, 1);
        boolean changed = d.setState(new int[] {android.R.attr.state_pressed});
        d.draw(c);
        check("ColorStateListDrawable " + Integer.toHexString(idle), idle == Color.BLUE
                && changed && bm.getPixel(1, 1) == Color.RED && d.isStateful()
                && d.getColorStateList() == csl);
        d.setAlpha(0x80);
        check("ColorStateListDrawable alpha", d.getAlpha() == 0x80);
    }

    static boolean ink(Bitmap bm, int l, int t, int r, int b) {
        for (int y = t; y < b; y++) {
            for (int x = l; x < r; x++) {
                if (Color.alpha(bm.getPixel(x, y)) > 128) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean near(int a, int b) {
        return Math.abs(a - b) <= 2;
    }

    static boolean close(float[] a, float[] b) {
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > 1e-6f) {
                return false;
            }
        }
        return true;
    }

    /** A PNG of four 8x8 quadrants (red, green / blue, white), cut by BitmapRegionDecoder. */
    static void regionDecoder() throws Exception {
        Bitmap src = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(src);
        Paint p = new Paint();
        int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE};
        for (int i = 0; i < 4; i++) {
            p.setColor(colors[i]);
            c.drawRect((i % 2) * 8, (i / 2) * 8, (i % 2) * 8 + 8, (i / 2) * 8 + 8, p);
        }
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        src.compress(Bitmap.CompressFormat.PNG, 100, png);
        BitmapRegionDecoder d = BitmapRegionDecoder.newInstance(
                new java.io.ByteArrayInputStream(png.toByteArray()));
        check("region size", d.getWidth() == 16 && d.getHeight() == 16);
        Bitmap green = d.decodeRegion(new Rect(8, 0, 16, 8), null);
        check("region green " + Integer.toHexString(green.getPixel(4, 4)),
                green.getWidth() == 8 && green.getPixel(4, 4) == Color.GREEN);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        Bitmap half = d.decodeRegion(new Rect(0, 8, 16, 16), o);
        check("region sampled " + half.getWidth() + "x" + half.getHeight(),
                half.getWidth() == 8 && half.getHeight() == 4
                        && half.getPixel(1, 2) == Color.BLUE && half.getPixel(6, 2) == Color.WHITE
                        && o.outWidth == 8);
        Bitmap past = d.decodeRegion(new Rect(12, 12, 20, 20), null);
        check("region past the edge", past.getWidth() == 8 && past.getPixel(1, 1) == Color.WHITE
                && Color.alpha(past.getPixel(6, 6)) == 0);
        // Into an existing bitmap: it keeps its size, the region lands at its top left.
        BitmapFactory.Options into = new BitmapFactory.Options();
        into.inBitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        into.inBitmap.eraseColor(Color.BLACK);
        Bitmap reused = d.decodeRegion(new Rect(8, 0, 16, 8), into);
        check("region into inBitmap " + reused.getWidth(), reused == into.inBitmap
                && reused.getWidth() == 10 && reused.getHeight() == 10
                && reused.getPixel(7, 7) == Color.GREEN && reused.getPixel(8, 8) == Color.BLACK
                && into.outWidth == 8);
        // One it doesn't fit in is filled as far as it goes; so is one past the image's edge.
        into.inBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        reused = d.decodeRegion(new Rect(0, 8, 16, 16), into);
        check("region clipped to inBitmap", reused == into.inBitmap && reused.getWidth() == 4
                && reused.getPixel(3, 3) == Color.BLUE);
        into.inBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        into.inBitmap.eraseColor(Color.BLACK);
        reused = d.decodeRegion(new Rect(12, 12, 20, 20), into);
        check("region past the edge into inBitmap", reused == into.inBitmap
                && reused.getPixel(1, 1) == Color.WHITE && Color.alpha(reused.getPixel(6, 6)) == 0);
        String outside;
        try {
            d.decodeRegion(new Rect(16, 0, 20, 4), null);
            outside = "none";
        } catch (IllegalArgumentException e) {
            outside = "IllegalArgument";
        }
        d.recycle();
        String recycled;
        try {
            d.getWidth();
            recycled = "none";
        } catch (IllegalStateException e) {
            recycled = "IllegalState";
        }
        check("region errors " + outside + "," + recycled, outside.equals("IllegalArgument")
                && recycled.equals("IllegalState") && d.isRecycled());
        String notImage;
        try {
            BitmapRegionDecoder.newInstance(new byte[] {1, 2, 3, 4}, 0, 4);
            notImage = "none";
        } catch (java.io.IOException e) {
            notImage = "IOException";
        }
        check("region of non-image " + notImage, notImage.equals("IOException"));
    }

    /** A 101x51 image, left half red and right half blue, in {@code format}. */
    static byte[] halves(Bitmap.CompressFormat format) {
        Bitmap src = Bitmap.createBitmap(101, 51, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(src);
        Paint p = new Paint();
        p.setColor(Color.RED);
        c.drawRect(0, 0, 50, 51, p);
        p.setColor(Color.BLUE);
        c.drawRect(50, 0, 101, 51, p);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        src.compress(format, 100, out);
        return out.toByteArray();
    }

    /**
     * BitmapFactory's file and stream sources decode natively (no Java copy of the image) to
     * the same pixels and outputs as a byte array; decodeFileDescriptor keeps the descriptor's
     * offset (AOSP), decodeStream reads the stream to its end; a failing stream gives null.
     */
    static void decodeSources() throws Exception {
        byte[] data = halves(Bitmap.CompressFormat.JPEG);
        byte[] prefixed = new byte[data.length + 7];
        System.arraycopy(data, 0, prefixed, 7, data.length);
        File file = new File("target/graphicstest/source.jpg");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(prefixed);
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        Bitmap expected = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        check("decodeByteArray outMimeType " + o.outMimeType, "image/jpeg".equals(o.outMimeType));
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            in.skip(7);
            BitmapFactory.Options f = new BitmapFactory.Options();
            f.inSampleSize = 2;
            Bitmap b = BitmapFactory.decodeFileDescriptor(in.getFD(), null, f);
            check("decodeFileDescriptor pixels, offset kept", b.sameAs(expected)
                    && in.getChannel().position() == 7 && "image/jpeg".equals(f.outMimeType)
                    && f.outWidth == expected.getWidth());
            b = BitmapFactory.decodeStream(in, null, f);
            check("decodeStream(FileInputStream) pixels, read to the end", b.sameAs(expected)
                    && in.read() == -1);
        }
        // Any other stream goes through a small buffer, inTempStorage when given.
        BitmapFactory.Options t = new BitmapFactory.Options();
        t.inSampleSize = 2;
        t.inTempStorage = new byte[100];
        java.io.InputStream in = new java.io.ByteArrayInputStream(prefixed, 7, data.length);
        Bitmap b = BitmapFactory.decodeStream(in, null, t);
        check("decodeStream(stream) pixels through inTempStorage", b.sameAs(expected)
                && in.read() == -1 && "image/jpeg".equals(t.outMimeType));
        BitmapFactory.Options bad = new BitmapFactory.Options();
        b = BitmapFactory.decodeStream(new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}),
                null, bad);
        check("decodeStream(not an image)", b == null && bad.outMimeType == null
                && bad.outWidth == -1);
        java.io.InputStream failing = new java.io.InputStream() {
            int n;
            @Override public int read() throws java.io.IOException {
                if (n++ < 100) {
                    return data[n - 1] & 0xff;
                }
                throw new java.io.IOException("gone");
            }
        };
        check("decodeStream(failing stream) is null",
                BitmapFactory.decodeStream(failing) == null);
        file.delete();
    }

    /**
     * BitmapFactory.Options.inBitmap as image loaders' bitmap pools use it (Glide sizes the
     * pooled bitmap from the size it expects of inSampleSize and the densities): the decode
     * lays the bitmap's allocation out again and writes into it.
     */
    static void decodeIntoBitmap() {
        Bitmap.CompressFormat[] formats = {Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG,
                Bitmap.CompressFormat.WEBP_LOSSLESS};
        // AOSP's sizes at inSampleSize 2: PNG rounds down, JPEG up, WebP to nearest.
        int[][] sampled = {{50, 25}, {51, 26}, {51, 26}};
        for (int i = 0; i < formats.length; i++) {
            String name = "inBitmap " + formats[i] + " ";
            byte[] data = halves(formats[i]);
            Bitmap fresh = BitmapFactory.decodeByteArray(data, 0, data.length);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inMutable = true;
            o.inBitmap = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888);
            int allocation = o.inBitmap.getAllocationByteCount();
            Bitmap into = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            check(name + "larger " + into.getWidth() + "x" + into.getHeight(), into == o.inBitmap
                    && into.getWidth() == 101 && into.getHeight() == 51 && into.sameAs(fresh)
                    && into.getAllocationByteCount() == allocation
                    && into.getByteCount() == 101 * 51 * 4 && into.isMutable()
                    && o.outWidth == 101);

            // The same bitmap again, sampled: the size a pool computes ahead, exactly.
            o.inSampleSize = 2;
            BitmapFactory.Options plain = new BitmapFactory.Options();
            plain.inSampleSize = 2;
            Bitmap half = BitmapFactory.decodeByteArray(data, 0, data.length, plain);
            into = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            check(name + "sampled " + into.getWidth() + "x" + into.getHeight(),
                    into == o.inBitmap && into.getWidth() == sampled[i][0]
                    && into.getHeight() == sampled[i][1] && into.sameAs(half)
                    && into.getAllocationByteCount() == allocation
                    && Color.red(into.getPixel(10, 10)) > 240
                    && Color.blue(into.getPixel(40, 10)) > 240);
            o.inBitmap = Bitmap.createBitmap(sampled[i][0], sampled[i][1],
                    Bitmap.Config.ARGB_8888);
            check(name + "exact fit", BitmapFactory.decodeByteArray(data, 0, data.length, o)
                    .sameAs(half));

            // Sampled, then scaled by the densities, as AOSP: int(size * 1.5 + 0.5).
            o.inDensity = 160;
            o.inTargetDensity = 240;
            int w = (int) (sampled[i][0] * 1.5f + 0.5f);
            int h = (int) (sampled[i][1] * 1.5f + 0.5f);
            o.inBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            into = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            check(name + "sampled and scaled " + into.getWidth() + "x" + into.getHeight(),
                    into == o.inBitmap && into.getWidth() == w && into.getHeight() == h
                    && into.getDensity() == 240);
            o.inDensity = 0;
            o.inTargetDensity = 0;

            // One pixel too few: AOSP's IllegalArgumentException, the bitmap untouched.
            o.inBitmap = Bitmap.createBitmap(sampled[i][0], sampled[i][1] - 1,
                    Bitmap.Config.ARGB_8888);
            o.inBitmap.eraseColor(Color.GREEN);
            String thrown = "none";
            try {
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
            } catch (IllegalArgumentException e) {
                thrown = e.getMessage();
            }
            check(name + "too small: " + thrown,
                    "Problem decoding into existing bitmap".equals(thrown)
                    && o.inBitmap.getHeight() == sampled[i][1] - 1
                    && o.inBitmap.getPixel(1, 1) == Color.GREEN);
        }

        // Glide's Downsampler: a power-of-two inSampleSize, then the rest of the scale as
        // densities near Integer.MAX_VALUE, into a pooled bitmap of exactly the size it expects.
        byte[] image = halves(Bitmap.CompressFormat.PNG);
        BitmapFactory.Options g = new BitmapFactory.Options();
        double factor = 34 / 50.0;
        g.inSampleSize = 2;
        g.inScaled = true;
        g.inDensity = (int) Math.round(Integer.MAX_VALUE * factor);
        g.inTargetDensity = (int) Math.round(g.inDensity * factor);
        g.inBitmap = Bitmap.createBitmap(34, 17, Bitmap.Config.ARGB_8888);
        Bitmap pooled = BitmapFactory.decodeByteArray(image, 0, image.length, g);
        check("inBitmap as Glide sizes it " + pooled.getWidth() + "x" + pooled.getHeight(),
                pooled == g.inBitmap && pooled.getWidth() == 34 && pooled.getHeight() == 17
                && Color.red(pooled.getPixel(5, 5)) > 240 && Color.blue(pooled.getPixel(30, 5)) > 240);

        // RGB_565 for an opaque image, in a pooled RGB_565 bitmap's bytes; an image with alpha
        // stays ARGB_8888 and no longer fits them.
        byte[] jpeg = halves(Bitmap.CompressFormat.JPEG);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        o.inBitmap = Bitmap.createBitmap(101, 51, Bitmap.Config.RGB_565);
        Bitmap into = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        check("inBitmap RGB_565 " + into.getConfig(), into == o.inBitmap
                && into.getConfig() == Bitmap.Config.RGB_565 && o.outConfig == Bitmap.Config.RGB_565
                && into.getByteCount() == 101 * 51 * 2 && !into.hasAlpha()
                && Color.red(into.getPixel(10, 10)) > 240 && Color.blue(into.getPixel(90, 10)) > 240);
        byte[] png = halves(Bitmap.CompressFormat.PNG);
        boolean threw = false;
        try {
            BitmapFactory.decodeByteArray(png, 0, png.length, o);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("inBitmap RGB_565 too small for alpha", threw);
        o.inBitmap = null;
        Bitmap fresh565 = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        check("inPreferredConfig RGB_565", fresh565.getConfig() == Bitmap.Config.RGB_565
                && BitmapFactory.decodeByteArray(png, 0, png.length, o).getConfig()
                        == Bitmap.Config.ARGB_8888);

        // AOSP throws whenever a decode with inBitmap set returns nothing, and refuses a
        // recycled one; an immutable one is ignored.
        o = new BitmapFactory.Options();
        o.inBitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888);
        String errors = "";
        try {
            BitmapFactory.decodeByteArray(new byte[] {1, 2, 3, 4}, 0, 4, o);
        } catch (IllegalArgumentException e) {
            errors += "garbage,";
        }
        o.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeByteArray(png, 0, png.length, o);
        } catch (IllegalArgumentException e) {
            errors += "bounds:" + o.outWidth + ",";
        }
        o.inJustDecodeBounds = false;
        Bitmap kept = o.inBitmap;
        o.inBitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888);
        o.inBitmap.recycle();
        try {
            BitmapFactory.decodeByteArray(png, 0, png.length, o);
        } catch (IllegalArgumentException e) {
            errors += "recycled";
        }
        o.inBitmap = BitmapFactory.decodeByteArray(png, 0, png.length);
        Bitmap other = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        check("inBitmap errors " + errors, errors.equals("garbage,bounds:101,recycled")
                && kept.getWidth() == 200 && other != o.inBitmap && other.getWidth() == 101);

        // reconfigure keeps the allocation: its bytes read back in the new layout.
        Bitmap pool = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        pool.setPixel(1, 1, Color.BLUE);
        pool.reconfigure(8, 2, Bitmap.Config.ARGB_8888);
        check("reconfigure in place", pool.getPixel(5, 0) == Color.BLUE
                && pool.getAllocationByteCount() == 64);
    }

    /** A 4x4 NV21 frame, left half black and right half white, compressed to a JPEG. */
    static void yuvImage() throws Exception {
        byte[] nv21 = new byte[4 * 4 * 3 / 2];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                nv21[y * 4 + x] = (byte) (x < 2 ? 0 : 255);
            }
        }
        java.util.Arrays.fill(nv21, 16, nv21.length, (byte) 128);
        YuvImage yuv = new YuvImage(nv21, ImageFormat.NV21, 4, 4, null);
        check("yuv strides", java.util.Arrays.equals(yuv.getStrides(), new int[] {4, 4}));
        java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
        check("yuv compress", yuv.compressToJpeg(new Rect(0, 0, 4, 4), 95, jpeg));
        Bitmap b = BitmapFactory.decodeByteArray(jpeg.toByteArray(), 0, jpeg.size());
        check("yuv jpeg " + (b == null ? null : Integer.toHexString(b.getPixel(0, 1)) + ","
                + Integer.toHexString(b.getPixel(3, 1))), b != null && b.getWidth() == 4
                && Color.red(b.getPixel(0, 1)) < 40 && Color.red(b.getPixel(3, 1)) > 215);
    }

    /**
     * HARDWARE bitmaps as AOSP: asked for from BitmapFactory and ImageDecoder's default
     * allocator (not its software one), immutable, no direct pixel access (getPixel, getPixels,
     * copyPixelsToBuffer throw IllegalStateException), no empty or mutable ones, not drawable
     * by a software canvas; copy, createBitmap, sameAs, compress and parceling read them.
     */
    static void hardwareBitmaps() throws Exception {
        Bitmap src = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888);
        src.eraseColor(Color.BLUE);
        src.setPixel(1, 2, Color.RED);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        src.compress(Bitmap.CompressFormat.PNG, 100, encoded);
        byte[] png = encoded.toByteArray();

        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.HARDWARE;
        Bitmap hw = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        check("BitmapFactory HARDWARE " + hw.getConfig() + " " + o.outConfig,
                hw.getConfig() == Bitmap.Config.HARDWARE && o.outConfig == Bitmap.Config.HARDWARE
                && !hw.isMutable());
        check("HARDWARE getPixel throws", throwsIse(() -> hw.getPixel(0, 0)));
        check("HARDWARE getPixels throws",
                throwsIse(() -> hw.getPixels(new int[12], 0, 4, 0, 0, 4, 3)));
        check("HARDWARE copyPixelsToBuffer throws",
                throwsIse(() -> hw.copyPixelsToBuffer(ByteBuffer.allocate(48))));
        check("HARDWARE setPixel throws", throwsIse(() -> hw.setPixel(0, 0, 0)));
        check("Canvas over HARDWARE throws", throwsIse(() -> new Canvas(hw)));
        check("software canvas drawing HARDWARE throws", throwsIae(() ->
                new Canvas(Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888))
                        .drawBitmap(hw, 0, 0, null)));
        check("createBitmap(w, h, HARDWARE) throws",
                throwsIae(() -> Bitmap.createBitmap(4, 3, Bitmap.Config.HARDWARE)));
        check("copy(HARDWARE, mutable) throws",
                throwsIae(() -> src.copy(Bitmap.Config.HARDWARE, true)));

        Bitmap back = hw.copy(Bitmap.Config.ARGB_8888, false);
        check("HARDWARE copy reads back", back.getConfig() == Bitmap.Config.ARGB_8888
                && back.getPixel(1, 2) == Color.RED && back.getPixel(3, 0) == Color.BLUE);
        Bitmap hw2 = src.copy(Bitmap.Config.HARDWARE, false);
        check("copy to HARDWARE", hw2.getConfig() == Bitmap.Config.HARDWARE && hw2.sameAs(hw));
        Bitmap sub = Bitmap.createBitmap(hw, 1, 1, 2, 2);
        check("createBitmap of HARDWARE stays HARDWARE",
                sub.getConfig() == Bitmap.Config.HARDWARE
                && sub.copy(Bitmap.Config.ARGB_8888, false).getPixel(0, 1) == Color.RED);
        Bitmap scaled = Bitmap.createScaledBitmap(hw, 8, 6, false);
        check("createScaledBitmap of HARDWARE stays HARDWARE",
                scaled.getConfig() == Bitmap.Config.HARDWARE);
        ByteArrayOutputStream again = new ByteArrayOutputStream();
        check("HARDWARE compress", hw.compress(Bitmap.CompressFormat.PNG, 100, again)
                && BitmapFactory.decodeByteArray(again.toByteArray(), 0, again.size())
                        .getPixel(1, 2) == Color.RED);
        android.os.Parcel parcel = android.os.Parcel.obtain();
        hw.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        Bitmap unparceled = Bitmap.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        check("HARDWARE parcels", unparceled.getConfig() == Bitmap.Config.HARDWARE
                && unparceled.sameAs(hw));

        Bitmap byDefault = ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(ByteBuffer.wrap(png)));
        Bitmap software = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(png)),
                (d, info, s) -> d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
        Bitmap mutableDecode = ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(ByteBuffer.wrap(png)), (d, info, s) -> d.setMutableRequired(true));
        check("ImageDecoder allocators: default " + byDefault.getConfig() + ", software "
                + software.getConfig() + ", mutable " + mutableDecode.getConfig(),
                byDefault.getConfig() == Bitmap.Config.HARDWARE
                && software.getConfig() == Bitmap.Config.ARGB_8888
                && mutableDecode.getConfig() == Bitmap.Config.ARGB_8888
                && software.getPixel(1, 2) == Color.RED);
    }

    static void check(String what, boolean ok) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }
}
