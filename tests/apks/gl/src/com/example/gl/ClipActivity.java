package com.example.gl;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;

/**
 * A SurfaceView larger than its parent and the window: a 200x150 px FrameLayout at (20,20)
 * holds a 600x300 px on-top SurfaceView (window coordinates; run at density 1). Its frame is
 * blue for x < 100, orange for 100..200 and magenta beyond, drawn once. Only the parent's part
 * may show, uncropped (blue then orange). Space scrolls the parent by 100 px (orange then
 * magenta), again by 400 px down (nothing shows), then back to the start.
 */
public class ClipActivity extends Activity {
    FrameLayout parent;
    int step;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfffafafa);
        parent = new FrameLayout(this);
        parent.setBackgroundColor(0xff9e9e9e);
        FrameLayout.LayoutParams box = new FrameLayout.LayoutParams(200, 150);
        box.setMargins(20, 20, 0, 0);
        root.addView(parent, box);
        SurfaceView view = new SurfaceView(this);
        view.setZOrderOnTop(true);
        view.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                Canvas c = holder.lockCanvas();
                Paint p = new Paint();
                c.drawColor(0xffe91e63);
                p.setColor(0xff1565c0);
                c.drawRect(0, 0, 100, h, p);
                p.setColor(0xffff9800);
                c.drawRect(100, 0, 200, h, p);
                holder.unlockCanvasAndPost(c);
                Log.d(MainActivity.TAG, "clip drawn " + w + "x" + h);
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
            }
        });
        parent.addView(view, new FrameLayout.LayoutParams(600, 300));
        setContentView(root);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode != KeyEvent.KEYCODE_SPACE) {
            return super.onKeyDown(keyCode, event);
        }
        int[][] scrolls = {{100, 0}, {100, 400}, {0, 0}};
        int[] s = scrolls[step++ % scrolls.length];
        parent.scrollTo(s[0], s[1]);
        Log.d(MainActivity.TAG, "clip scrolled " + s[0] + "," + s[1]);
        return true;
    }
}
