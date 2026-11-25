package com.example.gl;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.os.Bundle;
import android.util.Log;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Drawing that leaves alpha in an opaque window (run at density 1), 100x100 px panels on a
 * teal (#00897b) root:
 * <ul>
 * <li>(20,20) a hardware-layer view filling red and erasing its middle 50x50 with CLEAR: the
 * layer keeps the erase to the view, so teal shows there;
 * <li>(140,20) the same view without a layer: the erase reaches the window, which shows black
 * there as on Android (never what is behind the window);
 * <li>(260,20) a RenderNode with a compositing layer and no paint (Compose's offscreen
 * strategy), filled red, its middle cut with DST_OUT: teal there;
 * <li>(140,140) a SurfaceView never drawn into: its hole shows black;
 * <li>(260,140) a TextureView never drawn into: teal.
 * </ul>
 * Kept layers, white panels at y 260, each with a 60x60 child at (20,20):
 * <ul>
 * <li>(20,260) a hardware-layer panel, its child red (#e53935);
 * <li>(140,260) a hardware-layer panel with a yellow SRC_IN color filter as its layer paint:
 * all yellow;
 * <li>(260,260) an indigo (#3949ab) hardware-layer panel whose child is a hardware-layer
 * view, red.
 * </ul>
 * After the first frame the first panel slides and fades for 30 frames, back where it was;
 * from the third, the layer renders and reuses (droiduin.graphics.Debug.layerStats) are
 * logged ("layer moved rendered=R reused=U": nothing changed, so R is 0), then the first
 * panel's child turns blue (#1e88e5) and the nested child green (#43a047) ("layer changed").
 */
public class AlphaActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff00897b);
        View layered = new Eraser(this, PorterDuff.Mode.CLEAR);
        layered.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        add(root, layered, 20, 20);
        add(root, new Eraser(this, PorterDuff.Mode.CLEAR), 140, 20);
        add(root, new NodeView(this), 260, 20);
        add(root, new SurfaceView(this), 140, 140);
        add(root, new TextureView(this), 260, 140);
        final View moved = panel(root, 20, 0xffffffff, View.LAYER_TYPE_HARDWARE, null);
        final View movedChild = ((FrameLayout) moved).getChildAt(0);
        movedChild.setBackgroundColor(0xffe53935);
        Paint yellow = new Paint();
        yellow.setColorFilter(new PorterDuffColorFilter(0xffffff00, PorterDuff.Mode.SRC_IN));
        ((FrameLayout) panel(root, 140, 0xffffffff, View.LAYER_TYPE_HARDWARE, yellow))
                .getChildAt(0).setBackgroundColor(0xffe53935);
        FrameLayout outer = panel(root, 260, 0xff3949ab, View.LAYER_TYPE_HARDWARE, null);
        final View nested = outer.getChildAt(0);
        nested.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        final View nestedChild = new View(this);
        nestedChild.setBackgroundColor(0xffe53935);
        ((FrameLayout) nested).addView(nestedChild);
        setContentView(root);
        root.postOnAnimation(new Runnable() {
            int frame;
            long[] start;

            @Override
            public void run() {
                if (frame == 2) {
                    start = layerStats();
                }
                if (frame < 31) {
                    moved.setTranslationX(frame < 30 ? (frame % 10) * 3 : 0);
                    moved.setAlpha(frame < 30 ? 0.5f + (frame % 5) * 0.1f : 1f);
                    frame++;
                    moved.postOnAnimation(this);
                    return;
                }
                long[] end = layerStats();
                Log.d(MainActivity.TAG, "layer moved rendered=" + (end[0] - start[0])
                        + " reused=" + (end[1] - start[1]));
                movedChild.setBackgroundColor(0xff1e88e5);
                nestedChild.setBackgroundColor(0xff43a047);
                moved.postOnAnimation(new Runnable() {
                    @Override
                    public void run() {
                        Log.d(MainActivity.TAG, "layer changed");
                    }
                });
            }
        });
    }

    /** A 100x100 panel of {@code color} at (x, 260) with a layer and a 60x60 child at 20,20. */
    private FrameLayout panel(FrameLayout root, int x, int color, int layer, Paint paint) {
        FrameLayout panel = new FrameLayout(this);
        panel.setBackgroundColor(color);
        panel.setLayerType(layer, paint);
        FrameLayout child = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(60, 60);
        lp.setMargins(20, 20, 0, 0);
        panel.addView(child, lp);
        add(root, panel, x, 260);
        return panel;
    }

    /** droiduin's layer counters, read by reflection (no SDK API). */
    private static long[] layerStats() {
        try {
            return (long[]) Class.forName("droiduin.graphics.Debug").getMethod("layerStats")
                    .invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static void add(FrameLayout root, View v, int x, int y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(100, 100);
        lp.setMargins(x, y, 0, 0);
        root.addView(v, lp);
    }

    /** Fills red, then draws its middle 50x50 with {@code mode}. */
    static class Eraser extends View {
        final Paint red = new Paint();
        final Paint erase = new Paint();

        Eraser(Context context, PorterDuff.Mode mode) {
            super(context);
            red.setColor(0xffe53935);
            erase.setColor(0xff000000);
            erase.setXfermode(new PorterDuffXfermode(mode));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawRect(0, 0, getWidth(), getHeight(), red);
            canvas.drawRect(25, 25, 75, 75, erase);
            if (getLayerType() == LAYER_TYPE_NONE) {
                Log.d(MainActivity.TAG, "alpha drawn");
            }
        }
    }

    /** Draws a RenderNode with a compositing layer, red with its middle cut by DST_OUT. */
    static class NodeView extends View {
        final RenderNode node = new RenderNode("alpha");

        NodeView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            // Recorded once, as a Compose layer is until its content changes.
            if (node.hasDisplayList() && node.getWidth() == getWidth()) {
                canvas.drawRenderNode(node);
                return;
            }
            node.setPosition(0, 0, getWidth(), getHeight());
            node.setUseCompositingLayer(true, null);
            RecordingCanvas c = node.beginRecording();
            Paint p = new Paint();
            p.setColor(0xffe53935);
            c.drawRect(0, 0, getWidth(), getHeight(), p);
            p.setColor(0xff000000);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            c.drawRect(25, 25, 75, 75, p);
            node.endRecording();
            canvas.drawRenderNode(node);
        }
    }
}
