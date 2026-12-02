package com.example.interactive;

import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

import java.lang.reflect.Method;

/**
 * Touch motion batching (system property {@code interactive.multitouch}): no compositor the
 * tests run offers a virtual touchscreen, so this feeds the display bridge's touch upcall
 * ({@code droiduin.display.Bridge.onTouch}, what a Wayland touch event becomes) as the
 * compositor's frames would arrive, and logs each touch event the Activity gets (tag
 * {@code Touch}): its action, pointer count, history size and every sample's points, relative
 * to the first DOWN. Two fingers move in two frames (each frame's motions share a time) within
 * one app frame: one MOVE with both points and the first frame as history. Then one finger
 * lifts and the other moves three times before lifting in the same round: one MOVE with two
 * historical samples, dispatched before the UP. Then the Activity finishes.
 */
final class MultiTouch {
    static final String TAG = "Touch";
    private static float sOriginX = Float.NaN;
    private static float sOriginY;

    private MultiTouch() {}

    static void start(final Activity activity) {
        final View decor = activity.getWindow().getDecorView();
        decor.postDelayed(new Runnable() {
            @Override
            public void run() {
                drive(activity, decor);
            }
        }, 500);
    }

    private static void drive(final Activity activity, final View decor) {
        final Method touch;
        final int window;
        try {
            Class<?> bridge = Class.forName("droiduin.display.Bridge");
            Method idOf = bridge.getDeclaredMethod("windowIdOf",
                    Class.forName("droiduin.view.ViewRoot"));
            idOf.setAccessible(true);
            window = (Integer) idOf.invoke(null,
                    View.class.getMethod("getViewRootImpl").invoke(decor));
            touch = bridge.getDeclaredMethod("onTouch", int.class, int.class, int.class,
                    float.class, float.class, long.class);
            touch.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            Log.d(TAG, "no bridge: " + e);
            return;
        }
        final long t = SystemClock.uptimeMillis();
        // {kind (0 down, 1 motion, 2 up), Wayland id, x, y, time offset}
        send(touch, window, t, new int[][] {
            {0, 5, 100, 100, 0}, {0, 6, 300, 100, 0},
            {1, 5, 110, 102, 8}, {1, 6, 290, 98, 8},
            {1, 5, 120, 104, 16}, {1, 6, 280, 96, 16},
        });
        decor.postDelayed(new Runnable() {
            @Override
            public void run() {
                send(touch, window, t, new int[][] {
                    {2, 6, 280, 96, 24},
                    {1, 5, 130, 104, 32}, {1, 5, 140, 104, 40}, {1, 5, 150, 104, 48},
                    {2, 5, 150, 104, 56},
                });
                Log.d(TAG, "done");
                activity.finish();
            }
        }, 300);
    }

    private static void send(Method touch, int window, long t, int[][] events) {
        for (int[] e : events) {
            try {
                touch.invoke(null, window, e[0], e[1], (float) e[2], (float) e[3], t + e[4]);
            } catch (ReflectiveOperationException x) {
                Log.d(TAG, "onTouch failed: " + x.getCause());
            }
        }
    }

    /** Logs a touch event the Activity got (class comment). */
    static void log(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            sOriginX = e.getX();
            sOriginY = e.getY();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("action=").append(e.getActionMasked()).append(" count=")
                .append(e.getPointerCount()).append(" history=").append(e.getHistorySize());
        for (int h = 0; h <= e.getHistorySize(); h++) {
            sb.append(h == e.getHistorySize() ? " now" : " was");
            for (int p = 0; p < e.getPointerCount(); p++) {
                float x = h == e.getHistorySize() ? e.getX(p) : e.getHistoricalX(p, h);
                float y = h == e.getHistorySize() ? e.getY(p) : e.getHistoricalY(p, h);
                sb.append(' ').append(Math.round(x - sOriginX)).append(',')
                        .append(Math.round(y - sOriginY));
            }
        }
        Log.d(TAG, sb.toString());
    }
}
