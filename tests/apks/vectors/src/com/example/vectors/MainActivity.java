package com.example.vectors;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.AnimatedVectorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.util.PathParser;
import android.view.View;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;

/**
 * Inflates vector drawables (arcs and smooth curves, fill types, group transforms, linear,
 * radial and sweep gradients, trims, clip paths, a theme tint, a stateful color list under root
 * alpha, an animated-vector) and four framework vectors, draws them into a recording canvas,
 * replays it to a PNG with {@link Debug#renderPng}, decodes it and logs pixel probes. Then
 * times parsing, inflation and drawing, and finishes. Expects density 2 (xhdpi).
 */
public class MainActivity extends Activity {
    static final String TAG = "Vectors";
    private static final int W = 500;
    private static final int H = 200;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(new View(this));
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                try {
                    check();
                    time();
                } catch (Throwable e) {
                    Log.e(TAG, "failed", e);
                }
                finish();
            }
        });
    }

    private static String hex(int c) {
        return String.format("%08x", c);
    }

    private Drawable place(Canvas c, int id, int x, int y) {
        Drawable d = getDrawable(id);
        d.setBounds(x, y, x + d.getIntrinsicWidth(), y + d.getIntrinsicHeight());
        d.draw(c);
        return d;
    }

    private int frameworkId(String name) {
        return getResources().getIdentifier(name, "drawable", "android");
    }

    /** The theme's color for {@code attr} in {@code state}. */
    private int themeColor(int attr, int[] state) {
        TypedArray a = getTheme().obtainStyledAttributes(new int[] {attr});
        ColorStateList csl = a.getColorStateList(0);
        a.recycle();
        return csl.getColorForState(state, csl.getDefaultColor());
    }

    private void check() throws Exception {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(W, H);
        Paint white = new Paint();
        white.setColor(Color.WHITE);
        c.drawRect(0, 0, W, 120, white);

        // Row 1 (48 px cells): app vectors.
        Drawable icon = place(c, R.drawable.icon, 0, 0);
        Log.d(TAG, "icon " + icon.getClass().getSimpleName() + " " + icon.getIntrinsicWidth()
                + "x" + icon.getIntrinsicHeight() + " alpha=" + icon.getAlpha()
                + " stateful=" + icon.isStateful());
        tintOnce();
        Drawable icon2 = getDrawable(R.drawable.icon);
        Log.d(TAG, "cache shared state=" + (icon2.getConstantState() == icon.getConstantState())
                + " mutated distinct=" + (icon2.mutate().getConstantState()
                        != icon.getConstantState()));
        place(c, R.drawable.wave, 60, 0);
        place(c, R.drawable.group, 120, 0);
        place(c, R.drawable.gradient, 180, 0);
        place(c, R.drawable.trim, 240, 0);
        place(c, R.drawable.clip, 300, 0);
        place(c, R.drawable.tinted, 360, 0);
        AnimatedVectorDrawable avd = (AnimatedVectorDrawable) getDrawable(R.drawable.spinner);
        boolean before = avd.isRunning();
        avd.start();
        Log.d(TAG, "animated " + avd.getIntrinsicWidth() + "x" + avd.getIntrinsicHeight()
                + " running before=" + before + " after start=" + avd.isRunning());
        avd.stop();
        avd.setBounds(420, 0, 468, 48);
        avd.draw(c);

        // Row 2: a stateful color list under root alpha 0.5, normal and pressed; the two
        // overlapping squares must blend as one layer. Then the icon at 2x and mirrored.
        Drawable normal = getDrawable(R.drawable.stateful);
        Drawable pressed = getDrawable(R.drawable.stateful);
        pressed.setState(new int[] {android.R.attr.state_pressed});
        Log.d(TAG, "stateful=" + normal.isStateful() + " alpha=" + normal.getAlpha()
                + " shared after press=" + (normal.getConstantState()
                        == pressed.getConstantState()));
        normal.setBounds(0, 60, 48, 108);
        normal.draw(c);
        pressed.setBounds(60, 60, 108, 108);
        pressed.draw(c);
        Drawable wave = getDrawable(R.drawable.wave);
        wave.setAutoMirrored(true);
        wave.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        wave.setBounds(120, 60, 168, 108);
        wave.draw(c);
        Drawable big = getDrawable(R.drawable.group);
        big.setBounds(180, 60, 276, 156);
        big.setAlpha(255);
        big.draw(c);

        // Row 3 (transparent): framework vectors through the theme.
        String[] fw = {"ic_menu_copy_material", "btn_checkbox_checked_mtrl", "btn_radio_on_mtrl",
            "btn_checkbox_unchecked_to_checked_mtrl_animation"};
        int[] xs = {0, 290, 360, 430};
        int[] checked = {android.R.attr.state_checked, android.R.attr.state_enabled};
        for (int i = 0; i < fw.length; i++) {
            String name = fw[i];
            int x = xs[i];
            Drawable d = getDrawable(frameworkId(name));
            d.setState(name.endsWith("unchecked_to_checked_mtrl_animation")
                    ? new int[] {android.R.attr.state_enabled} : checked);
            d.setBounds(x, 120, x + d.getIntrinsicWidth(), 120 + d.getIntrinsicHeight());
            d.draw(c);
            Log.d(TAG, "framework " + name + " " + d.getClass().getSimpleName() + " "
                    + d.getIntrinsicWidth() + "x" + d.getIntrinsicHeight() + " at " + x);
        }
        dl.endRecording();

        String out = System.getProperty("vectors.out");
        Debug.renderPng(dl, W, H, out);
        Bitmap png = BitmapFactory.decodeFile(out);
        Log.d(TAG, "png " + png.getWidth() + "x" + png.getHeight());
        // icon: a circle of radius 10 around (12, 12), 2 px per unit.
        probe(png, "icon center", 24, 24);
        probe(png, "icon inside top", 24, 6);
        probe(png, "icon outside top", 24, 2);
        probe(png, "icon corner", 3, 3);
        // wave: Q crest at (7, 7), T trough at (17, 17); an even-odd ring at (1..7, 1..7).
        probe(png, "wave below crest", 60 + 14, 18);
        probe(png, "wave above crest", 60 + 14, 10);
        probe(png, "wave below trough", 60 + 34, 40);
        probe(png, "wave above trough", 60 + 34, 30);
        probe(png, "ring", 60 + 4, 4);
        probe(png, "ring hole", 60 + 8, 8);
        // group: a bar rotated 45 degrees about the center; a square scaled 0.5 at (18, 18).
        probe(png, "group bar center", 120 + 24, 24);
        probe(png, "group bar rotated", 120 + 36, 12);
        probe(png, "group bar unrotated top", 120 + 24, 6);
        probe(png, "group scaled", 120 + 36, 36);
        probe(png, "group scaled outside", 120 + 36, 44);
        // gradient: linear red to blue, radial green to black, sweep red to blue.
        int left = png.getPixel(180 + 1, 8);
        int right = png.getPixel(180 + 46, 8);
        Log.d(TAG, "probe gradient linear left red=" + (Color.red(left) > 230
                && Color.blue(left) < 25) + " right blue=" + (Color.blue(right) > 230
                && Color.red(right) < 25));
        int center = png.getPixel(180 + 24, 24);
        int edge = png.getPixel(180 + 4, 24);
        Log.d(TAG, "probe gradient radial center green=" + (Color.green(center) > 230)
                + " edge black=" + (edge == 0xFF000000));
        int below = png.getPixel(180 + 24, 46);
        Log.d(TAG, "probe gradient sweep below mixed=" + (Color.red(below) > 150
                && Color.blue(below) > 30 && Color.blue(below) < 100));
        // trim: first half; a wrapped range [0.75, 1] + [0, 0.25]; a negative offset, not wrapped
        // ([0, 0.25] only); the middle of a curve.
        probe(png, "trim half on", 240 + 8, 12);
        probe(png, "trim half off", 240 + 36, 12);
        probe(png, "trim wrap start", 240 + 8, 28);
        probe(png, "trim wrap middle", 240 + 24, 28);
        probe(png, "trim wrap end", 240 + 40, 28);
        probe(png, "trim negative offset start", 240 + 8, 20);
        probe(png, "trim negative offset middle", 240 + 18, 20);
        probe(png, "trim negative offset end", 240 + 40, 20);
        probe(png, "trim curve middle", 240 + 24, 46);
        probe(png, "trim curve start", 240 + 9, 41);
        // clip: the left half of a red rect, the clip ended with its group.
        probe(png, "clip inside", 300 + 12, 30);
        probe(png, "clip outside", 300 + 36, 30);
        probe(png, "clip after group", 300 + 36, 8);
        // tinted: two squares tinted with the accent.
        int accent = themeColor(android.R.attr.colorAccent, new int[0]);
        probe(png, "tinted outer", 360 + 12, 12, accent);
        probe(png, "tinted inner", 360 + 24, 24, accent);
        // animated-vector: started and stopped, so at the animator's end (bar rotated 90).
        probe(png, "animated bar ended", 420 + 4, 24);
        probe(png, "animated scaled", 420 + 36, 36);
        // stateful under alpha 0.5.
        probe(png, "stateful normal outer", 12, 72);
        probe(png, "stateful normal inner", 24, 84);
        probe(png, "stateful pressed outer", 72, 72);
        probe(png, "stateful pressed inner", 84, 84);
        // mirrored wave: the crest is now at x = 17.
        probe(png, "mirrored below crest", 120 + 34, 60 + 18);
        probe(png, "mirrored ring", 120 + 44, 60 + 4);
        // group at 2x: the scaled square at (72, 72).
        probe(png, "big scaled", 180 + 72, 60 + 72);
        probe(png, "big bar rotated", 180 + 72, 60 + 24);
        // framework vectors.
        int normalColor = themeColor(android.R.attr.colorControlNormal, new int[0]);
        int activated = themeColor(android.R.attr.colorControlActivated, new int[0]);
        probe(png, "fw copy bar", 6, 120 + 28, normalColor);
        probe(png, "fw copy outside", 2, 120 + 4, 0);
        probe(png, "fw checkbox box", 290 + 46, 120 + 18, activated);
        probe(png, "fw checkbox outside", 290 + 4, 120 + 4, 0);
        probe(png, "fw radio dot", 360 + 32, 120 + 32, activated);
        probe(png, "fw radio gap", 360 + 32, 120 + 19, 0);
        probe(png, "fw radio ring", 360 + 32, 120 + 14, activated);
        probe(png, "fw avd box edge", 430 + 15, 120 + 32, normalColor);
        probe(png, "fw avd box inside", 430 + 32, 120 + 32, 0);
    }

    private static void probe(Bitmap png, String name, int x, int y) {
        Log.d(TAG, "probe " + name + " = " + hex(png.getPixel(x, y)));
    }

    /** Within 8 per channel of {@code expected}; logs the pixel when not. */
    private static void probe(Bitmap png, String name, int x, int y, int expected) {
        int got = png.getPixel(x, y);
        boolean ok = true;
        for (int s = 0; s < 32; s += 8) {
            ok &= Math.abs((got >>> s & 0xff) - (expected >>> s & 0xff)) <= 8;
        }
        Log.d(TAG, "probe " + name + " matches=" + ok + (ok ? "" : " (" + hex(got) + ", want "
                + hex(expected) + ")"));
    }

    /**
     * Tinting with the same color twice invalidates once: single-color lists are shared per
     * color, so a view that re-tints from invalidate() (fossify clock) doesn't recurse.
     */
    private void tintOnce() {
        Drawable d = getDrawable(R.drawable.icon).mutate();
        final int[] invalidations = {0};
        d.setCallback(new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                if (++invalidations[0] < 5) {
                    who.setTint(0xff00ff00); // re-tint on every invalidation
                }
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {
            }

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {
            }
        });
        d.setTint(0xff00ff00);
        Log.d(TAG, "tint invalidations=" + invalidations[0] + " shared="
                + (android.content.res.ColorStateList.valueOf(0xff123456)
                        == android.content.res.ColorStateList.valueOf(0xff123456)));
    }

    /** Timings (I/ lines): path parsing, inflation, drawing, and memory. */
    private void time() throws Exception {
        final Resources res = getResources();
        // A typical Material icon (ic_menu_copy_material).
        String data = "M18,21L4,21L4,7L2,7v14c0,1.1 0.9,2 2,2h14v-2zM21,17L21,3c0,-1.1 -0.9,-2 "
                + "-2,-2L8,1c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2zM19,17"
                + "L8,17L8,3h11v14z";
        for (int i = 0; i < 20000; i++) {
            PathParser.createPathFromPathData("M0," + i + " " + data);
        }
        int n = 5000;
        long t = System.nanoTime();
        for (int i = 0; i < n; i++) {
            PathParser.createPathFromPathData("M1," + i + " " + data);
        }
        long parseNs = (System.nanoTime() - t) / n;
        t = System.nanoTime();
        for (int i = 0; i < n; i++) {
            PathParser.sharedPath(data);
        }
        long hitNs = (System.nanoTime() - t) / n;
        Log.i(TAG, "parse Material icon path (" + data.length() + " chars): " + parseNs
                + " ns, cached " + hitNs + " ns");

        int cutId = frameworkId("ic_menu_cut_material");
        t = System.nanoTime();
        Drawable cut = getDrawable(cutId);
        long coldUs = (System.nanoTime() - t) / 1000;
        t = System.nanoTime();
        for (int i = 0; i < 10000; i++) {
            getDrawable(cutId);
        }
        long cachedNs = (System.nanoTime() - t) / 10000;
        Log.i(TAG, "inflate ic_menu_cut_material: first " + coldUs + " us, cache hit "
                + cachedNs + " ns (" + cut.getIntrinsicWidth() + " px)");

        // 100 tinted 48 px icons per frame: the first draw (which rasterizes the rendition),
        // then the steady record cost and raster replay of the cached renditions.
        int copyId = frameworkId("ic_menu_copy_material");
        DisplayList dl = new DisplayList();
        Drawable[] icons = new Drawable[100];
        for (int i = 0; i < icons.length; i++) {
            icons[i] = getDrawable(copyId);
            icons[i].setBounds(i % 10 * 50, i / 10 * 50, i % 10 * 50 + 48, i / 10 * 50 + 48);
        }
        Canvas c = dl.beginRecording(500, 500);
        long first = 0;
        String[] names = {"ic_menu_paste_material", "ic_menu_share_material",
            "ic_menu_selectall_material", "ic_menu_redo_material"};
        for (String name : names) {
            Drawable fresh = getDrawable(frameworkId(name));
            fresh.setBounds(0, 0, 48, 48);
            t = System.nanoTime();
            fresh.draw(c);
            first += System.nanoTime() - t;
        }
        dl.endRecording();
        long record = 0;
        for (int k = 0; k < 2000; k++) {
            long r0 = System.nanoTime();
            c = dl.beginRecording(500, 500);
            for (Drawable d : icons) {
                d.draw(c);
            }
            dl.endRecording();
            if (k >= 1000) {
                record += System.nanoTime() - r0;
            }
        }
        long recordNs = record / 1000 / icons.length;
        int bytes = dl.size() / icons.length;
        long replayNs = Debug.rasterReplayNanos(dl, 500, 500, 50) / icons.length;
        Log.i(TAG, "draw 48 px tinted icon: first draw " + first / names.length / 1000
                + " us (rasterizes), cached draw record " + recordNs + " ns (" + bytes
                + " bytes), raster replay " + replayNs + " ns; rendition " + 48 * 48 * 4
                + " bytes");

        // Memory: shared instances (one tree) and mutated copies (a tree each).
        Drawable.ConstantState cs = getDrawable(copyId).getConstantState();
        Object[] keep = new Object[2000];
        long shared = heapPerObject(keep, cs, false);
        long mutated = heapPerObject(keep, cs, true);
        Log.i(TAG, "memory per instance: shared " + shared + " bytes, mutated tree " + mutated
                + " bytes; parsed path " + pathBytes(PathParser.sharedPath(data)) + " bytes");
    }

    private static long heapPerObject(Object[] keep, Drawable.ConstantState cs,
            boolean mutate) {
        Runtime rt = Runtime.getRuntime();
        java.util.Arrays.fill(keep, null);
        System.gc();
        long before = rt.totalMemory() - rt.freeMemory();
        for (int i = 0; i < keep.length; i++) {
            Drawable d = cs.newDrawable();
            keep[i] = mutate ? d.mutate() : d;
        }
        System.gc();
        long after = rt.totalMemory() - rt.freeMemory();
        return (after - before) / keep.length;
    }

    /** Approximate retained size of a parsed path: its verb and coordinate arrays. */
    private static int pathBytes(Path p) {
        DisplayList dl = new DisplayList();
        Canvas c = dl.beginRecording(1, 1);
        c.drawPath(p, new Paint());
        dl.endRecording();
        return dl.size();
    }
}
