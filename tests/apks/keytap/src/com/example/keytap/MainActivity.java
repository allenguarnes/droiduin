package com.example.keytap;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * Logs what a touch-only game would see (tests/framework/keytap.sh, keystick.sh,
 * keygesture.sh): every touch event with its pointers, every key event, a game controller's
 * sticks, the mouse wheel, and its view's size. With the system property
 * {@code keytap.timing} each touch line ends with the event's time, in ms since the first
 * touch event. With {@code keytap.history} a touch event's historical samples come first,
 * a {@code path} line each, with the same pointers. The Q key finishes it.
 */
public class MainActivity extends Activity {
    private static final String TAG = "KeyTap";
    private static final boolean TIMING = System.getProperty("keytap.timing") != null;
    private static final boolean HISTORY = System.getProperty("keytap.history") != null;
    /** The time of the first touch event; -1 before it. */
    private long mFirst = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View view = new View(this) {
            @Override
            protected void onSizeChanged(int w, int h, int oldw, int oldh) {
                Log.d(TAG, "size " + w + "x" + h);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                for (int h = 0; HISTORY && h < ev.getHistorySize(); h++) {
                    StringBuilder path = new StringBuilder("path");
                    for (int i = 0; i < ev.getPointerCount(); i++) {
                        path.append(" [id=").append(ev.getPointerId(i)).append(String.format(
                                " %.0f,%.0f]", ev.getHistoricalX(i, h), ev.getHistoricalY(i, h)));
                    }
                    Log.d(TAG, path.toString());
                }
                StringBuilder sb = new StringBuilder("touch ")
                        .append(action(ev.getActionMasked()))
                        .append(" index=").append(ev.getActionIndex())
                        .append(" source=0x").append(Integer.toHexString(ev.getSource()))
                        .append(" buttons=").append(ev.getButtonState());
                for (int i = 0; i < ev.getPointerCount(); i++) {
                    sb.append(" [id=").append(ev.getPointerId(i))
                            .append(" tool=").append(ev.getToolType(i))
                            .append(String.format(" %.0f,%.0f]", ev.getX(i), ev.getY(i)));
                }
                if (TIMING) {
                    if (mFirst < 0) {
                        mFirst = ev.getEventTime();
                    }
                    sb.append(" t=").append(ev.getEventTime() - mFirst);
                }
                Log.d(TAG, sb.toString());
                return true;
            }
        };
        view.setBackgroundColor(0xff204060);
        setContentView(view);
    }

    private static String action(int action) {
        switch (action) {
            case MotionEvent.ACTION_DOWN: return "DOWN";
            case MotionEvent.ACTION_UP: return "UP";
            case MotionEvent.ACTION_MOVE: return "MOVE";
            case MotionEvent.ACTION_CANCEL: return "CANCEL";
            case MotionEvent.ACTION_POINTER_DOWN: return "POINTER_DOWN";
            case MotionEvent.ACTION_POINTER_UP: return "POINTER_UP";
            default: return Integer.toString(action);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        Log.d(TAG, "key down " + KeyEvent.keyCodeToString(keyCode) + " repeat="
                + event.getRepeatCount());
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        Log.d(TAG, "key up " + KeyEvent.keyCodeToString(keyCode));
        if (keyCode == KeyEvent.KEYCODE_Q) {
            Log.d(TAG, "done");
            finish();
        }
        return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent ev) {
        if ((ev.getSource() & android.view.InputDevice.SOURCE_JOYSTICK)
                == android.view.InputDevice.SOURCE_JOYSTICK) {
            Log.d(TAG, String.format("joystick X=%.2f Y=%.2f Z=%.2f HAT=%.0f,%.0f",
                    ev.getAxisValue(MotionEvent.AXIS_X), ev.getAxisValue(MotionEvent.AXIS_Y),
                    ev.getAxisValue(MotionEvent.AXIS_Z), ev.getAxisValue(MotionEvent.AXIS_HAT_X),
                    ev.getAxisValue(MotionEvent.AXIS_HAT_Y)));
        } else if (ev.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            Log.d(TAG, String.format("scroll %.0f", ev.getAxisValue(MotionEvent.AXIS_VSCROLL)));
        }
        return true;
    }
}
