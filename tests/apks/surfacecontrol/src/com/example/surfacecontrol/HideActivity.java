package com.example.surfacecontrol;

import android.app.Activity;
import android.graphics.Canvas;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Surfaces hidden without being destroyed must not show (tests/framework/surfacecontrol.sh,
 * live): a SurfaceView above the window ({@code setZOrderOnTop}) at window (20,20) 300x200,
 * drawn red (#e53935) once in surfaceCreated, over the window's #fafafa. Each Space applies
 * one step and logs "hide step N": 1 parent INVISIBLE, 2 parent VISIBLE, 3 alpha 0, 4 alpha
 * 1, 5 size zero, 6 size back, 7 FOLLOWS_ATTACHMENT and the view INVISIBLE, 8 VISIBLE. The
 * odd steps hide the surface (the window shows), the even ones show its old frame again with
 * no new surfaceCreated. Escape logs "hide: created C destroyed D" and finishes.
 *
 * <p>A second SurfaceView below the window (the default) at window (20,300) 300x200, drawn
 * blue (#1565c0), has alpha 0 from before its surface exists, as Google Maps keeps its map
 * until it has drawn: the window's hole takes the view's alpha, so the window shows there
 * until step 4 sets its alpha to 1 too, and the surface from then on.
 */
public class HideActivity extends Activity implements SurfaceHolder.Callback {
    static final String TAG = "ScHide";

    private FrameLayout mParent;
    private SurfaceView mView;
    private SurfaceView mBelow;
    private int mStep;
    private int mCreated;
    private int mDestroyed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfffafafa);
        mParent = new FrameLayout(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(300, 200);
        lp.leftMargin = 20;
        lp.topMargin = 20;
        root.addView(mParent, lp);
        mView = new SurfaceView(this);
        mView.setZOrderOnTop(true);
        mView.getHolder().addCallback(this);
        mParent.addView(mView, new FrameLayout.LayoutParams(300, 200));
        mBelow = new SurfaceView(this);
        mBelow.setAlpha(0f);
        mBelow.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                Canvas c = holder.lockCanvas();
                c.drawColor(0xff1565c0);
                holder.unlockCanvasAndPost(c);
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
            }
        });
        lp = new FrameLayout.LayoutParams(300, 200);
        lp.leftMargin = 20;
        lp.topMargin = 300;
        root.addView(mBelow, lp);
        setContentView(root);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        mCreated++;
        Canvas c = holder.lockCanvas();
        c.drawColor(0xffe53935);
        holder.unlockCanvasAndPost(c);
        Log.d(TAG, "drawn");
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        mDestroyed++;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            Log.d(TAG, "hide: created " + mCreated + " destroyed " + mDestroyed);
            finish();
            return true;
        }
        if (keyCode != KeyEvent.KEYCODE_SPACE) {
            return super.onKeyDown(keyCode, event);
        }
        switch (++mStep) {
            case 1: mParent.setVisibility(View.INVISIBLE); break;
            case 2: mParent.setVisibility(View.VISIBLE); break;
            case 3: mView.setAlpha(0f); break;
            case 4:
                mView.setAlpha(1f);
                mBelow.setAlpha(1f);
                break;
            case 5: mView.setLayoutParams(new FrameLayout.LayoutParams(0, 0)); break;
            case 6: mView.setLayoutParams(new FrameLayout.LayoutParams(300, 200)); break;
            case 7:
                mView.setSurfaceLifecycle(SurfaceView.SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT);
                mView.setVisibility(View.INVISIBLE);
                break;
            case 8: mView.setVisibility(View.VISIBLE); break;
            default: break;
        }
        final int step = mStep;
        mView.postDelayed(() -> Log.d(TAG, "hide step " + step), 100);
        return true;
    }
}
