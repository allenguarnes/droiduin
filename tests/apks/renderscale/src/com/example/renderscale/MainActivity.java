package com.example.renderscale;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * A layout in dp for tests/framework/renderscale.sh, which runs it at each render scale and
 * expects the same picture and the same hits every time: on a #fafafa background, a
 * SurfaceView at (40,40) 200x120 dp filled orange (#ff9800), a blue (#1565c0) tap target
 * "first" at (40,200) 200x80 dp and a second one, "second", at (40,320), each turning green
 * (#43a047) when tapped, and a red (#e53935) 40x40 dp marker in the window's bottom right
 * corner. Logs the display's metrics once laid out, the surface's size, and each tap with
 * its place in px.
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "RenderScale";
    private float mDensity;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        mDensity = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfffafafa);
        SurfaceView surface = new SurfaceView(this);
        surface.getHolder().addCallback(this);
        root.addView(surface, at(40, 40, 200, 120));
        root.addView(target("first"), at(40, 200, 200, 80));
        root.addView(target("second"), at(40, 320, 200, 80));
        View marker = new View(this);
        marker.setBackgroundColor(0xffe53935);
        root.addView(marker, new FrameLayout.LayoutParams(px(40), px(40),
                Gravity.BOTTOM | Gravity.END));
        setContentView(root);
        root.post(this::logMetrics);
    }

    private int px(int dp) {
        return Math.round(dp * mDensity);
    }

    private FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(w), px(h));
        lp.leftMargin = px(x);
        lp.topMargin = px(y);
        return lp;
    }

    private View target(String name) {
        View v = new View(this);
        v.setBackgroundColor(0xff1565c0);
        v.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                Log.d(TAG, "tap " + name + " at " + Math.round(e.getRawX()) + ","
                        + Math.round(e.getRawY()) + " px");
                view.setBackgroundColor(0xff43a047);
            }
            return true;
        });
        return v;
    }

    private void logMetrics() {
        DisplayMetrics m = getResources().getDisplayMetrics();
        Configuration c = getResources().getConfiguration();
        Rect bounds = getWindowManager().getCurrentWindowMetrics().getBounds();
        Display.Mode mode = getDisplay().getMode();
        Log.d(TAG, "metrics " + m.widthPixels + "x" + m.heightPixels + " px, " + m.densityDpi
                + " dpi, density " + m.density + ", " + c.screenWidthDp + "x" + c.screenHeightDp
                + " dp, window " + bounds.width() + "x" + bounds.height() + " px, mode "
                + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight());
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        Canvas c = holder.lockCanvas();
        c.drawColor(0xffff9800);
        holder.unlockCanvasAndPost(c);
        Log.d(TAG, "surface " + width + "x" + height + " px");
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }
}
