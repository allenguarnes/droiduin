package com.example.drawables;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Outline;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.NinePatchDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipFile;

/**
 * Loads drawables from resources (density variants, XML shapes, selectors, layer lists, a
 * nine-patch, a tiled bitmap), draws them and the theme's default Button into a recording
 * canvas, replays that to a PNG with {@link Debug#renderPng},
 * decodes the PNG back and logs pixel probes, and the same for a RenderNode drawn into another
 * list. Then the resource-free graphics checks ({@link Canvases}), then times decoding, the
 * drawable cache and bitmap replay, and finishes. Expects density 2 (xhdpi).
 */
public class MainActivity extends Activity {
    static final String TAG = "Drawables";
    private static final int W = 500;
    private static final int H = 260;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                try {
                    check();
                    checkRenderNode();
                    checkAdaptiveIcon();
                    Canvases.run();
                    Levels.check(getResources());
                    ViewDrawing.check(MainActivity.this,
                            System.getProperty("drawables.out").replace(".png", ""), () -> {
                                try {
                                    time();
                                } catch (Exception e) {
                                    Log.e(TAG, "failed", e);
                                }
                                finish();
                            });
                } catch (Exception e) {
                    Log.e(TAG, "failed", e);
                    finish();
                }
            }
        });
    }

    private static String hex(int c) {
        return String.format("%08x", c);
    }

    private static String size(Drawable d) {
        return d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight();
    }

    private void check() throws Exception {
        final Resources res = getResources();
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        c.drawColor(Color.WHITE);

        // Density selection (xhdpi variant) and scaling (mdpi-only, 2x).
        BitmapDrawable dot = (BitmapDrawable) getDrawable(R.drawable.dot);
        Log.d(TAG, "dot " + size(dot) + " density=" + dot.getBitmap().getDensity()
                + " pixel=" + hex(dot.getBitmap().getPixel(3, 3)));
        BitmapDrawable mdpi = (BitmapDrawable) getDrawable(R.drawable.only_mdpi);
        Log.d(TAG, "only_mdpi " + size(mdpi) + " bitmap=" + mdpi.getBitmap().getWidth()
                + "x" + mdpi.getBitmap().getHeight());
        BitmapDrawable dot2 = (BitmapDrawable) getDrawable(R.drawable.dot);
        Log.d(TAG, "cache shared state=" + (dot2.getConstantState() == dot.getConstantState())
                + " bitmap=" + (dot2.getBitmap() == dot.getBitmap()) + " distinct="
                + (dot2 != dot));
        Bitmap unscaled = decodeUnscaled(res, R.drawable.only_mdpi);
        Bitmap scaled = BitmapFactory.decodeResource(res, R.drawable.only_mdpi);
        Log.d(TAG, "decodeResource scaled=" + scaled.getWidth() + " density="
                + scaled.getDensity() + " unscaled=" + unscaled.getWidth() + " density="
                + unscaled.getDensity());
        // inSampleSize first (a 5 px PNG rounds down to 2), then the density (2x).
        BitmapFactory.Options half = new BitmapFactory.Options();
        half.inSampleSize = 2;
        Bitmap sampled = BitmapFactory.decodeResource(res, R.drawable.only_mdpi, half);
        half.inScaled = false;
        Bitmap sampledUnscaled = BitmapFactory.decodeResource(res, R.drawable.only_mdpi, half);
        Log.d(TAG, "decodeResource sampled=" + sampled.getWidth() + "x" + sampled.getHeight()
                + " density=" + sampled.getDensity() + " out=" + half.outWidth + " unscaled="
                + sampledUnscaled.getWidth() + " density=" + sampledUnscaled.getDensity()
                + " pixel=" + hex(sampled.getPixel(1, 1)));
        // AOSP swallows what the open and the decode throw and returns null: an id no package
        // has (Google Maps' imagery viewer passes such ids from native code, where a pending
        // exception aborts the process), null Resources, a resource that is no image file (a
        // color, a shape XML), a null or missing path. Only inBitmap complains.
        BitmapFactory.Options into = new BitmapFactory.Options();
        into.inBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        String intoResult;
        try {
            intoResult = String.valueOf(BitmapFactory.decodeResource(res, 0xd1571ecf, into));
        } catch (IllegalArgumentException e) {
            intoResult = e.getMessage();
        }
        Log.d(TAG, "decode failures unknown=" + BitmapFactory.decodeResource(res, 0xd1571ecf)
                + " nullRes=" + BitmapFactory.decodeResource(null, R.drawable.only_mdpi)
                + " color=" + BitmapFactory.decodeResource(res, android.R.color.black)
                + " xml=" + BitmapFactory.decodeResource(res, R.drawable.rounded)
                + " nullPath=" + BitmapFactory.decodeFile(null)
                + " missing=" + BitmapFactory.decodeFile(getFilesDir() + "/missing.png")
                + " inBitmap=" + intoResult);
        // ImageDecoder over resources (an asset stream, read again for each decode): one
        // source decoded twice, an mdpi image not scaled up (AOSP, apps targeting P and later),
        // and a nine-patch kept at its density with its chunk.
        ImageDecoder.Source mdpiSource = ImageDecoder.createSource(res, R.drawable.only_mdpi);
        Bitmap decoded = ImageDecoder.decodeBitmap(mdpiSource);
        Bitmap again = ImageDecoder.decodeBitmap(mdpiSource);
        Drawable decodedPatch = ImageDecoder.decodeDrawable(
                ImageDecoder.createSource(res, R.drawable.patch));
        Rect decodedPad = new Rect();
        decodedPatch.getPadding(decodedPad);
        Log.d(TAG, "ImageDecoder only_mdpi " + decoded.getWidth() + "x" + decoded.getHeight()
                + " density=" + decoded.getDensity() + " again=" + again.getWidth() + "x"
                + again.getHeight() + " patch " + decodedPatch.getClass().getSimpleName() + " "
                + size(decodedPatch) + " padding " + decodedPad);
        alphaMasks(res);
        dot.setBounds(0, 0, 8, 8);
        dot.draw(c);
        mdpi.setBounds(20, 0, 20 + mdpi.getIntrinsicWidth(), mdpi.getIntrinsicHeight());
        mdpi.draw(c);

        // <shape>: rounded corners, stroke, padding.
        Drawable rounded = getDrawable(R.drawable.rounded);
        Rect pad = new Rect();
        rounded.getPadding(pad);
        Log.d(TAG, "rounded " + rounded.getClass().getSimpleName() + " padding " + pad);
        rounded.setBounds(40, 0, 120, 80);
        rounded.draw(c);
        // A dashed stroke on rounded corners: AOSP strokes through a DashPathEffect, so every
        // shape is dashed, not only lines and square rectangles.
        android.graphics.drawable.GradientDrawable dashed =
                new android.graphics.drawable.GradientDrawable();
        dashed.setCornerRadius(10);
        dashed.setStroke(4, 0xFF0000FF, 8, 8);
        dashed.setBounds(250, 50, 330, 90);
        dashed.draw(c);

        // A theme attribute the theme doesn't set reads as unset, as AOSP's extractThemeAttrs.
        Drawable unset = getDrawable(R.drawable.unset_attr);
        Log.d(TAG, "unsetAttr " + unset.getClass().getSimpleName() + " color="
                + ((android.graphics.drawable.GradientDrawable) unset).getColor());

        // <selector>: two instances from one cached state keep separate states.
        StateListDrawable normal = (StateListDrawable) getDrawable(R.drawable.selector);
        StateListDrawable pressed = (StateListDrawable) getDrawable(R.drawable.selector);
        pressed.setState(new int[] {android.R.attr.state_pressed, android.R.attr.state_enabled});
        Log.d(TAG, "selector stateful=" + normal.isStateful() + " states="
                + normal.getStateCount() + " current normal=" + current(normal) + " pressed="
                + current(pressed));
        normal.setBounds(130, 0, 150, 20);
        normal.draw(c);
        pressed.setBounds(160, 0, 180, 20);
        pressed.draw(c);

        // <layer-list> with item insets, a sized bottom-gravity layer, an id and ?attr color.
        LayerDrawable layers = (LayerDrawable) getDrawable(R.drawable.layers);
        TypedValue accent = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorAccent, accent, true);
        Drawable strip = layers.findDrawableByLayerId(R.id.strip);
        Log.d(TAG, "layers count=" + layers.getNumberOfLayers() + " strip found="
                + (strip != null) + " accent resolved=" + (accent.data != 0));
        layers.setBounds(190, 0, 230, 40);
        layers.draw(c);

        // Nine-patch: chunk padding and a stretched center.
        NinePatchDrawable patch = (NinePatchDrawable) getDrawable(R.drawable.patch);
        patch.getPadding(pad);
        Log.d(TAG, "patch " + size(patch) + " padding " + pad);
        patch.setBounds(240, 0, 280, 20);
        patch.draw(c);
        // A chunk built in code with zero offsets (Telegram, NinePatchBitmapFactory): Android
        // ignores the stored offsets.
        java.nio.ByteBuffer chunk = java.nio.ByteBuffer.allocate(32 + 4 * 4 + 9 * 4)
                .order(java.nio.ByteOrder.nativeOrder());
        chunk.put((byte) 1).put((byte) 2).put((byte) 2).put((byte) 9);
        chunk.putInt(0).putInt(0);
        chunk.putInt(1).putInt(3).putInt(2).putInt(4); // padding left, right, top, bottom
        chunk.putInt(0);
        chunk.putInt(3).putInt(5).putInt(2).putInt(6); // x divs, y divs
        for (int i = 0; i < 9; i++) {
            chunk.putInt(1); // NO_COLOR
        }
        Bitmap patchBitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        NinePatchDrawable built = new NinePatchDrawable(getResources(), patchBitmap,
                chunk.array(), new Rect(1, 2, 3, 4), null);
        built.getPadding(pad);
        Log.d(TAG, "built patch chunk=" + android.graphics.NinePatch.isNinePatchChunk(chunk.array())
                + " " + size(built) + " padding " + pad);

        // A created bitmap, drawn scaled with the nearest sampling of a null paint.
        Bitmap bm = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        bm.eraseColor(0xFF00FFFF);
        bm.setPixel(0, 0, 0xFFFF00FF);
        bm.setPixel(3, 3, 0x80000000);
        int[] px = new int[16];
        bm.getPixels(px, 0, 4, 0, 0, 4, 4);
        Log.d(TAG, "bitmap pixel00=" + hex(bm.getPixel(0, 0)) + " pixel33=" + hex(px[15])
                + " pixel12=" + hex(px[6]) + " bytes=" + bm.getByteCount());
        Bitmap alpha = bm.extractAlpha();
        Log.d(TAG, "extractAlpha " + alpha.getConfig() + " " + hex(alpha.getPixel(3, 3)) + ","
                + hex(alpha.getPixel(0, 0)));
        c.drawBitmap(bm, null, new Rect(290, 0, 330, 40), null);

        // A bitmap canvas drawn as a source with its draws still pending: the replay flushes
        // them, including the ones made after the frame recorded the bitmap.
        Bitmap batched = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        Canvas bc = new Canvas(batched);
        android.graphics.Paint bp = new android.graphics.Paint();
        bp.setColor(0xFFFF0000);
        for (int i = 0; i < 100; i++) {
            bc.drawRect(0, 0, 10, 10, bp);
        }
        c.drawBitmap(batched, 390, 0, null);
        bp.setColor(0xFF00FF00);
        bc.drawRect(5, 0, 10, 10, bp);

        // Shape drawables: an oval, a PaintDrawable with round corners, an arc ring.
        android.graphics.drawable.ShapeDrawable oval = new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.OvalShape());
        oval.getPaint().setColor(0xFF0000FF);
        oval.setIntrinsicWidth(40);
        oval.setPadding(1, 2, 3, 4);
        oval.setBounds(410, 0, 450, 40);
        oval.draw(c);
        android.graphics.drawable.PaintDrawable paintD =
                new android.graphics.drawable.PaintDrawable(0xFFFF0000);
        paintD.setCornerRadius(10);
        paintD.setBounds(455, 0, 495, 40);
        paintD.draw(c);
        android.graphics.drawable.ShapeDrawable rect = new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.RectShape());
        rect.getPaint().setColor(0xFF00FF00);
        rect.setAlpha(0);
        rect.setBounds(455, 0, 495, 40);
        rect.draw(c);
        Rect shapePad = new Rect();
        Log.d(TAG, "shapes oval width=" + oval.getIntrinsicWidth() + " padding="
                + oval.getPadding(shapePad) + shapePad.toShortString() + " paint shape="
                + paintD.getShape().getClass().getSimpleName() + " mutate="
                + (oval.mutate().getConstantState().newDrawable() instanceof
                        android.graphics.drawable.ShapeDrawable));

        // <bitmap tileMode="repeat">: a 2x2 checker through a BitmapShader.
        Drawable tiles = getDrawable(R.drawable.tiles);
        tiles.setBounds(340, 0, 380, 40);
        tiles.draw(c);

        // An oval <shape> with no fill color, tinted by a color list of theme attributes:
        // the tint colors the whole oval, unpressed and pressed (Spotify's play button).
        Resources.Theme tintTheme = getResources().newTheme();
        tintTheme.applyStyle(R.style.TintTheme, true);
        android.content.res.ColorStateList tint =
                getResources().getColorStateList(R.color.themed_tint, tintTheme);
        Drawable bareOval = getDrawable(R.drawable.bare_oval).mutate();
        bareOval.setTintList(tint);
        bareOval.setBounds(340, 50, 380, 90);
        bareOval.draw(c);
        bareOval.setState(new int[] {android.R.attr.state_pressed});
        bareOval.setBounds(390, 50, 430, 90);
        bareOval.draw(c);

        // The theme's Button.
        View button = findViewById(R.id.button);
        Drawable bg = button.getBackground();
        StringBuilder chain = new StringBuilder(bg.getClass().getSimpleName());
        if (bg instanceof LayerDrawable && ((LayerDrawable) bg).getNumberOfLayers() > 0) {
            Drawable inner = ((LayerDrawable) bg).getDrawable(0);
            chain.append(" > ").append(inner.getClass().getSimpleName());
            if (inner instanceof android.graphics.drawable.DrawableWrapper) {
                chain.append(" > ").append(((android.graphics.drawable.DrawableWrapper) inner)
                        .getDrawable().getClass().getSimpleName());
            }
        }
        Log.d(TAG, "button background " + chain + " padding " + button.getPaddingLeft() + ","
                + button.getPaddingTop() + "," + button.getPaddingRight() + ","
                + button.getPaddingBottom() + " size " + button.getWidth() + "x"
                + button.getHeight());
        c.save();
        c.translate(0, 100);
        button.draw(c);
        c.restore();

        // A View with a selector background follows its pressed state.
        View sel = findViewById(R.id.sel);
        sel.setPressed(true);
        String selPressed = current((StateListDrawable) sel.getBackground());
        sel.setPressed(false);
        Log.d(TAG, "view selector pressed=" + selPressed + " released="
                + current((StateListDrawable) sel.getBackground()));
        View padded = findViewById(R.id.padded);
        Log.d(TAG, "view padding from background " + padded.getPaddingLeft() + ","
                + padded.getPaddingTop() + "," + padded.getPaddingRight() + ","
                + padded.getPaddingBottom());
        dl.endRecording();

        String out = System.getProperty("drawables.out");
        Debug.renderPng(dl, W, H, out);
        Bitmap png = BitmapFactory.decodeFile(out);
        Log.d(TAG, "png " + png.getWidth() + "x" + png.getHeight());
        probe(png, "dot", 4, 4);
        probe(png, "only_mdpi inside", 29, 9);
        probe(png, "only_mdpi outside", 31, 9);
        probe(png, "rounded corner", 41, 1);
        probe(png, "rounded stroke", 41, 40);
        probe(png, "rounded fill", 80, 40);
        int dashes = 0;
        boolean on = false;
        for (int x = 262; x < 318; x++) {
            boolean blue = png.getPixel(x, 51) == 0xFF0000FF;
            dashes += blue && !on ? 1 : 0;
            on = blue;
        }
        Log.d(TAG, "dashed rounded stroke dashes on the top edge=" + dashes);
        probe(png, "selector normal", 140, 10);
        probe(png, "selector pressed", 170, 10);
        probe(png, "layers edge", 191, 1);
        probe(png, "layers inset", 210, 20);
        probe(png, "layers strip", 210, 39, accent.data);
        probe(png, "patch corner", 241, 1);
        probe(png, "patch fixed row", 241, 10);
        probe(png, "patch center", 260, 10);
        probe(png, "patch far corner", 278, 18);
        probe(png, "bitmap 0,0", 295, 5);
        probe(png, "bitmap 1,2", 305, 25);
        probe(png, "canvas bitmap drawn", 392, 5);
        probe(png, "canvas bitmap later", 397, 5);
        probe(png, "oval center", 430, 20);
        probe(png, "oval corner", 411, 1);
        probe(png, "paint center", 475, 20);
        probe(png, "paint corner", 456, 1);
        probe(png, "tiles 0,0", 340, 0);
        probe(png, "tiles 1,0", 341, 0);
        probe(png, "tiles 1,1", 341, 1);
        probe(png, "tinted bare oval center", 360, 70);
        probe(png, "tinted bare oval corner", 341, 51);
        probe(png, "tinted bare oval pressed", 410, 70);
        probe(png, "button inset", 4, 148);
        // The pressed ripple is checked in the animation test (it needs frames and a hardware
        // canvas, as on Android).
        probe(png, "button normal", 40, 148);
    }

    /**
     * A RenderNode (translated, scaled to half width about its center, half transparent,
     * clipped to a circular outline) drawn twice into a list at different offsets; then only
     * the node is re-recorded, then its recording discarded. The list is recorded once.
     */
    /**
     * An adaptive icon is cut to framework-res's config_icon_mask (stock AOSP: a rounded square
     * with corners of 8% of the side, not a circle): its layers are 108/72 of the bounds,
     * centered, drawn over black, then filled through the mask.
     */
    private void checkAdaptiveIcon() {
        android.graphics.drawable.AdaptiveIconDrawable icon =
                new android.graphics.drawable.AdaptiveIconDrawable(
                        new android.graphics.drawable.ColorDrawable(0xffff0000),
                        new android.graphics.drawable.ColorDrawable(0x800000ff));
        icon.setBounds(0, 0, 100, 100);
        Bitmap bm = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        icon.draw(new Canvas(bm));
        android.graphics.RectF mask = new android.graphics.RectF();
        icon.getIconMask().computeBounds(mask, true);
        Rect layer = icon.getBackground().getBounds();
        Log.d(TAG, "adaptive icon mask=" + mask.toShortString() + " layer=" + layer.toShortString()
                + " corner=" + hex(bm.getPixel(1, 1)) + " near corner=" + hex(bm.getPixel(10, 10))
                + " edge=" + hex(bm.getPixel(50, 1)));
    }

    private void checkRenderNode() {
        RenderNode node = new RenderNode("tile");
        node.setPosition(0, 0, 40, 40);
        node.setTranslationX(10);
        node.setTranslationY(5);
        node.setScaleX(0.5f);
        node.setAlpha(0.5f);
        Outline outline = new Outline();
        outline.setRoundRect(0, 0, 40, 40, 20);
        node.setOutline(outline);
        node.setClipToOutline(true);
        RecordingCanvas rc = node.beginRecording();
        rc.drawColor(Color.RED);
        node.endRecording();
        Log.d(TAG, "rendernode valid=" + node.hasDisplayList() + " accelerated="
                + rc.isHardwareAccelerated() + " ids distinct="
                + (node.getUniqueId() != new RenderNode("other").getUniqueId()) + " memory="
                + (node.computeApproximateMemoryUsage() > 0));

        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(200, 60);
        c.drawColor(Color.WHITE);
        c.drawRenderNode(node);
        c.translate(100, 0);
        c.drawRenderNode(node);
        dl.endRecording();

        String out = System.getProperty("drawables.out").replace(".png", "-node.png");
        Debug.renderPng(dl, 200, 60, out);
        Bitmap png = BitmapFactory.decodeFile(out);
        // Node center (20, 20) + translation = (30, 25); half width: x radius 10.
        probe(png, "node a center", 30, 25);
        probe(png, "node a outline corner", 22, 7);
        probe(png, "node a scaled away", 44, 25);
        probe(png, "node b center", 130, 25);

        rc = node.beginRecording();
        rc.drawColor(Color.BLUE);
        node.endRecording();
        Debug.renderPng(dl, 200, 60, out);
        png = BitmapFactory.decodeFile(out);
        probe(png, "node re-recorded a center", 30, 25);
        probe(png, "node re-recorded b center", 130, 25);

        node.discardDisplayList();
        Debug.renderPng(dl, 200, 60, out);
        png = BitmapFactory.decodeFile(out);
        Log.d(TAG, "rendernode discarded valid=" + node.hasDisplayList());
        probe(png, "node discarded b center", 130, 25);
    }

    /**
     * A grayscale PNG decoded as ALPHA_8 is a mask of its gray levels (WhatsApp's tinted icons):
     * a color filter colors the shape, not the whole square. A color image stays ARGB_8888.
     */
    private static void alphaMasks(Resources res) throws java.io.IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ALPHA_8;
        Bitmap mask = BitmapFactory.decodeResource(res, R.drawable.mask, o);
        Bitmap color = BitmapFactory.decodeResource(res, R.drawable.only_mdpi, o);
        Bitmap decoded = ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(res, R.drawable.mask), (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setDecodeAsAlphaMaskEnabled(true);
                });
        Bitmap out = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        BitmapDrawable icon = new BitmapDrawable(res, mask);
        icon.setTint(Color.BLUE);
        icon.setBounds(0, 0, 16, 16);
        icon.draw(new Canvas(out));
        Log.d(TAG, "alpha mask " + mask.getConfig() + " " + mask.getWidth() + "x"
                + mask.getHeight() + " tinted=" + hex(out.getPixel(2, 8)) + ","
                + hex(out.getPixel(13, 8)) + " color image=" + color.getConfig()
                + " ImageDecoder=" + decoded.getConfig() + " " + hex(decoded.getPixel(1, 4))
                + "," + hex(decoded.getPixel(6, 4)));
    }

    private static Bitmap decodeUnscaled(Resources res, int id) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(res, id, o);
    }

    private static String current(StateListDrawable d) {
        Drawable cur = d.getCurrent();
        return cur instanceof android.graphics.drawable.ColorDrawable
                ? hex(((android.graphics.drawable.ColorDrawable) cur).getColor())
                : String.valueOf(cur);
    }

    private static void probe(Bitmap png, String name, int x, int y) {
        Log.d(TAG, "probe " + name + " = " + hex(png.getPixel(x, y)));
    }

    private static void probe(Bitmap png, String name, int x, int y, int expected) {
        Log.d(TAG, "probe " + name + " matches=" + (png.getPixel(x, y) == expected));
    }

    /** Timings (I/ lines): decode, cache hit, record and replay of bitmap draws. */
    private void time() throws Exception {
        final Resources res = getResources();
        byte[] icon = readFromApk("res/drawable-nodpi-v4/icon.png");
        BitmapFactory.decodeByteArray(icon, 0, icon.length);
        int n = 50;
        long t = System.nanoTime();
        Bitmap decoded = null;
        for (int i = 0; i < n; i++) {
            decoded = BitmapFactory.decodeByteArray(icon, 0, icon.length);
            decoded.recycle();
        }
        long decodeUs = (System.nanoTime() - t) / n / 1000;
        decoded = BitmapFactory.decodeByteArray(icon, 0, icon.length);
        Log.i(TAG, "decode " + decoded.getWidth() + "x" + decoded.getHeight() + " icon ("
                + icon.length + " bytes PNG): " + decodeUs + " us, " + decoded.getByteCount()
                + " bytes decoded");

        t = System.nanoTime();
        Drawable first = res.getDrawable(R.drawable.icon, getTheme());
        long coldUs = (System.nanoTime() - t) / 1000;
        int hits = 10000;
        t = System.nanoTime();
        for (int i = 0; i < hits; i++) {
            res.getDrawable(R.drawable.icon, getTheme());
        }
        long hitNs = (System.nanoTime() - t) / hits;
        t = System.nanoTime();
        for (int i = 0; i < 1000; i++) {
            res.getDrawable(R.drawable.rounded, getTheme());
        }
        long xmlHitNs = (System.nanoTime() - t) / 1000;
        Log.i(TAG, "getDrawable icon: first " + coldUs + " us, cache hit " + hitNs
                + " ns; rounded.xml cache hit " + xmlHitNs + " ns (" + first.getIntrinsicWidth()
                + " px)");

        // 100 bitmap draws: record cost, picture cost (no pixel copy, so independent of the
        // bitmap size), and raster replay.
        Bitmap big = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888);
        for (Bitmap b : new Bitmap[] {decoded, big}) {
            DisplayList dl = new DisplayList();
            Rect dst = new Rect();
            int draws = 100;
            long record = 0;
            for (int k = 0; k < 400; k++) {
                long r0 = System.nanoTime();
                Canvas c = dl.beginRecording(1080, 2000);
                for (int i = 0; i < draws; i++) {
                    dst.set(i % 10 * 100, i / 10 * 100, i % 10 * 100 + 96, i / 10 * 100 + 96);
                    c.drawBitmap(b, null, dst, null);
                }
                dl.endRecording();
                if (k >= 200) {
                    record += (System.nanoTime() - r0) / 200;
                }
            }
            long p0 = System.nanoTime();
            int pics = 200;
            for (int i = 0; i < pics; i++) {
                DisplayList.freePicture(dl.recordPicture());
            }
            long pictureNs = (System.nanoTime() - p0) / pics;
            long replayNs = Debug.rasterReplayNanos(dl, 1080, 2000, 20);
            Log.i(TAG, "drawBitmap x" + draws + " of " + b.getWidth() + "x" + b.getHeight()
                    + ": record " + record / draws + " ns/op, recordPicture "
                    + pictureNs / draws + " ns/op, raster replay " + replayNs / draws
                    + " ns/op, " + dl.size() / draws + " bytes/op");
        }
    }

    private byte[] readFromApk(String entry) throws Exception {
        try (ZipFile zip = new ZipFile(System.getProperty("drawables.apk"));
                InputStream in = zip.getInputStream(zip.getEntry(entry))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
