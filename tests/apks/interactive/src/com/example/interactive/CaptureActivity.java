package com.example.interactive;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * Pointer capture (tag {@code Capture}), as a game turning its camera with the mouse: a
 * window-filling focused view. C asks for capture, R releases it, H logs whether the view has
 * it. Captured events are logged with their action, source, X/Y, relative axes, button
 * state, action button and scroll axes; capture changes as the view and the Activity hear
 * them; window focus changes; and every other key, Escape included (handled here, so it never
 * becomes Back). Uncaptured, it takes mouse clicks as engines drawing their own UI do (Roblox):
 * the touch listener's DOWN/UP and the generic motion listener's BUTTON_PRESS/RELEASE are
 * logged as {@code pointer} lines with the source and action button, and a drag's MOVEs as
 * {@code drag} lines with their position.
 */
public class CaptureActivity extends Activity {
    private static final String TAG = "Capture";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final View view = new View(this) {
            @Override
            public void onPointerCaptureChange(boolean hasCapture) {
                Log.d(TAG, "view capture " + hasCapture);
            }

            @Override
            public boolean onKeyDown(int keyCode, KeyEvent event) {
                switch (keyCode) {
                    case KeyEvent.KEYCODE_C:
                        Log.d(TAG, "request");
                        requestPointerCapture();
                        break;
                    case KeyEvent.KEYCODE_R:
                        Log.d(TAG, "release");
                        releasePointerCapture();
                        break;
                    case KeyEvent.KEYCODE_H:
                        Log.d(TAG, "has " + hasPointerCapture());
                        break;
                    default:
                        Log.d(TAG, "key " + keyCode);
                        break;
                }
                return true;
            }
        };
        view.setBackgroundColor(0xff3366aa);
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setOnCapturedPointerListener(new View.OnCapturedPointerListener() {
            @Override
            public boolean onCapturedPointer(View v, MotionEvent e) {
                Log.d(TAG, MotionEvent.actionToString(e.getAction())
                        + " src=0x" + Integer.toHexString(e.getSource())
                        + " x=" + e.getX() + " y=" + e.getY()
                        + " rx=" + e.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
                        + " ry=" + e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
                        + " buttons=" + e.getButtonState() + " ab=" + e.getActionButton()
                        + " v=" + e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                        + " tool=" + e.getToolType(0));
                return true;
            }
        });
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                logPointer(e);
                return true;
            }
        });
        view.setOnGenericMotionListener(new View.OnGenericMotionListener() {
            @Override
            public boolean onGenericMotion(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_BUTTON_PRESS:
                    case MotionEvent.ACTION_BUTTON_RELEASE:
                        logPointer(e);
                        return true;
                    default:
                        return false;
                }
            }
        });
        setContentView(view);
        view.requestFocus();
    }

    private static void logPointer(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
            Log.d(TAG, "drag " + e.getX() + "," + e.getY());
        } else {
            Log.d(TAG, "pointer " + MotionEvent.actionToString(e.getActionMasked())
                    + " src=0x" + Integer.toHexString(e.getSource())
                    + " ab=" + e.getActionButton());
        }
    }

    @Override
    public void onPointerCaptureChanged(boolean hasCapture) {
        Log.d(TAG, "activity capture " + hasCapture);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        Log.d(TAG, "focus " + hasFocus);
    }
}
