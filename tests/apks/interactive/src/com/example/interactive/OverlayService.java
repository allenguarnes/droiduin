package com.example.interactive;

import android.app.AppOpsManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * The service of {@code interactive.overlay} (tag {@code Overlay}): logs whether "display over
 * other apps" is granted (canDrawOverlays, the app op, the permission), then adds a 200x120 dp
 * {@code TYPE_APPLICATION_OVERLAY} window, blue, from its own context (no Activity window),
 * logging the density it inflates at, and finishes {@link MainActivity} once it is drawn (with
 * {@code interactive.overlay=background}, {@link App} starts it in a process with no Activity
 * window). A second later it logs that the window is still attached. A press nudges the window
 * by 2 px, as a chat head bounces under the finger; a drag moves it the way apps move floating
 * windows (new {@code x}/{@code y} through {@code updateViewLayout}); a click removes it and
 * stops the service. Each size the window is laid out at after the first is logged with the
 * size in its attributes, which the window manager reports there.
 */
public class OverlayService extends Service {
    private static final String TAG = "Overlay";
    /** The Activity to finish once the overlay is drawn. */
    static MainActivity activity;
    private static OverlayService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View view;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        Log.d(TAG, "canDrawOverlays=" + android.provider.Settings.canDrawOverlays(this)
                + " op=" + ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        android.os.Process.myUid(), getPackageName())
                + " permission=" + checkSelfPermission(
                        android.Manifest.permission.SYSTEM_ALERT_WINDOW));
        if (view == null) {
            addOverlay();
        }
        return START_NOT_STICKY;
    }

    private void addOverlay() {
        wm = getSystemService(WindowManager.class);
        final float density = getResources().getDisplayMetrics().density;
        Log.d(TAG, "density=" + density);
        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                Math.round(200 * density), Math.round(120 * density),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = 40;
        params.y = 60;
        view = new View(this);
        view.setBackgroundColor(0xff3366cc);
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        dragged = false;
                        params.y += 2;
                        wm.updateViewLayout(view, params);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - downX) + Math.abs(e.getRawY() - downY) > 8) {
                            dragged = true;
                            params.x = 40 + (int) (e.getRawX() - downX);
                            params.y = 60 + (int) (e.getRawY() - downY);
                            wm.updateViewLayout(view, params);
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        Log.d(TAG, "drag cancelled");
                        break;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            wm.removeView(view);
                            Log.d(TAG, "removed attached=" + view.isAttachedToWindow());
                            stopSelf();
                        }
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
        view.getViewTreeObserver().addOnDrawListener(new android.view.ViewTreeObserver
                .OnDrawListener() {
            private boolean logged;

            @Override
            public void onDraw() {
                if (logged) {
                    return;
                }
                logged = true;
                handler.post(() -> {
                    Log.d(TAG, "shown " + view.getWidth() + "x" + view.getHeight());
                    if (activity != null) {
                        activity.finish();
                    }
                });
            }
        });
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (ol == or || (r - l == or - ol && b - t == ob - ot)) {
                return;
            }
            Log.d(TAG, "resized " + (r - l) + "x" + (b - t) + " params " + params.width + "x"
                    + params.height);
        });
        wm.addView(view, params);
    }

    /** The Activity is gone: a second later, logs whether the overlay is still attached. */
    static void activityDestroyed() {
        Log.d(TAG, "activity destroyed");
        final OverlayService s = instance;
        if (s != null) {
            s.handler.postDelayed(() -> Log.d(TAG, "after activity attached="
                    + (s.view != null && s.view.isAttachedToWindow())), 1000);
        }
    }

    @Override
    public void onCreate() {
        instance = this;
    }

    @Override
    public void onDestroy() {
        instance = null;
        Log.d(TAG, "service destroyed");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
