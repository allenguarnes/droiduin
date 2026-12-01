package com.example.interactive;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;

/**
 * A video player whose video surface is above its window ({@code setZOrderOnTop}), filling
 * it, with the controls as views of the window: a Play Button in the middle and a Full Button
 * at the bottom right, which goes fullscreen as video players do (landscape, system bars
 * hidden through the immersive flags, FLAG_FULLSCREEN and the insets controller). As on
 * Android, a surface takes no input: presses on it reach the window's views at that place
 * (the SurfaceView's own click listener off the Buttons). Logs clicks, touches, size and
 * orientation changes.
 */
public class FullscreenVideo extends Activity {
    private static final String TAG = "Fullscreen";
    private int plays;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        SurfaceView video = new SurfaceView(this);
        video.setZOrderOnTop(true);
        video.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "video click");
            }
        });
        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {}

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                Canvas c = holder.lockCanvas();
                if (c != null) {
                    c.drawColor(Color.rgb(0x20, 0x40, 0x80));
                    holder.unlockCanvasAndPost(c);
                }
                Log.d(TAG, "surface " + width + "x" + height);
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {}
        });
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));

        Button play = new Button(this);
        play.setText("Play");
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "play " + ++plays);
            }
        });
        root.addView(play, new FrameLayout.LayoutParams(160, 80, Gravity.CENTER));
        Button full = new Button(this);
        full.setText("Full");
        full.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "full");
                enterFullscreen();
            }
        });
        root.addView(full, new FrameLayout.LayoutParams(120, 80, Gravity.BOTTOM | Gravity.RIGHT));
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot,
                    int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) {
                    Log.d(TAG, "size " + (r - l) + "x" + (b - t));
                }
            }
        });
        setContentView(root);
    }

    private void enterFullscreen() {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        WindowInsetsController c = getWindow().getInsetsController();
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        Log.d(TAG, "orientation " + newConfig.orientation);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        Log.d(TAG, "touch " + MotionEvent.actionToString(ev.getActionMasked()) + " "
                + (int) ev.getX() + "," + (int) ev.getY());
        return super.dispatchTouchEvent(ev);
    }
}
