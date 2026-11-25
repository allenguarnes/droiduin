package com.example.gl;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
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
        setContentView(root);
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
