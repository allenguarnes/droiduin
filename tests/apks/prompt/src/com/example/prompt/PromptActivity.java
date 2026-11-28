package com.example.prompt;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A dialog-themed prompt: logs the display it sees and where its window is, and where a press
 * lands; a click (or the O key, or the int extra "openAfter" ms after it is created) opens
 * MainActivity and finishes (or only finishes when MainActivity opened it, extra "fromApp");
 * with the int extra "finishAfter" it finishes that many ms after it is created.
 */
public class PromptActivity extends Activity {
    private static final String TAG = "Prompt";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final float d = getResources().getDisplayMetrics().density;
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final TextView message = new TextView(this);
        message.setText("Open the app?");
        root.addView(message, new LinearLayout.LayoutParams(Math.round(300 * d),
                Math.round(120 * d)));
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    Log.d(TAG, "touch " + Math.round(e.getX()) + "," + Math.round(e.getY()));
                    open();
                }
                return true;
            }
        });
        setContentView(root);
        final int finishAfter = getIntent().getIntExtra("finishAfter", 0);
        if (finishAfter > 0) {
            root.postDelayed(new Runnable() {
                @Override
                public void run() {
                    finish();
                }
            }, finishAfter);
        }
        final int openAfter = getIntent().getIntExtra("openAfter", 0);
        if (openAfter > 0) {
            root.postDelayed(new Runnable() {
                @Override
                public void run() {
                    open();
                }
            }, openAfter);
        }
        root.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        View decor = getWindow().getDecorView();
                        int[] at = new int[2];
                        decor.getLocationOnScreen(at);
                        Log.d(TAG, "display " + Math.round(
                                getResources().getDisplayMetrics().widthPixels / d) + "x"
                                + Math.round(getResources().getDisplayMetrics().heightPixels / d)
                                + " dp, window " + decor.getWidth() + "x" + decor.getHeight()
                                + " at " + at[0] + "," + at[1]);
                    }
                });
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_O) {
            open();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void open() {
        if (!getIntent().getBooleanExtra("fromApp", false)) {
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "destroyed");
    }
}
