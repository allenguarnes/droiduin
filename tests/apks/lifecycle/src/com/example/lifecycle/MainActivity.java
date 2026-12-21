package com.example.lifecycle;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

/**
 * Logs every lifecycle step and the window's system bar state (theme attrs, setters, insets
 * controller); checks that a layout requested in a frame's animation phase is done in that
 * frame; then finishes itself 50 ms later.
 */
public class MainActivity extends Activity {
    private static final String TAG = LifecycleApp.TAG;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        Log.d(TAG, "onCreate " + intent.getAction() + " "
                + intent.hasCategory(Intent.CATEGORY_LAUNCHER) + " "
                + getComponentName().flattenToShortString()
                + " app=" + getApplication().getClass().getSimpleName()
                + " files=" + getFilesDir().getName());
        android.util.TypedValue background = new android.util.TypedValue();
        Log.d(TAG, "resources " + getString(android.R.string.ok) + " theme="
                + getTheme().resolveAttribute(android.R.attr.windowBackground, background, true));
        systemBars();
        sameFrameLayout(new Runnable() {
            @Override
            public void run() {
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        Log.d(TAG, "postDelayed fired, finishing");
                        finish();
                        Log.d(TAG, "finish() returned, isFinishing=" + isFinishing());
                    }
                }, 50);
            }
        });
    }

    /**
     * A layout requested from {@code View.postOnAnimation} and from a frame callback is laid out
     * by the same frame's traversal (AOSP: animation callbacks run before traversals). The
     * animation clock reads the frame's time throughout a frame, so equal readings in the
     * callback and in {@code onLayout} mean the same frame. Runs {@code then} when done.
     */
    private void sameFrameLayout(final Runnable then) {
        final long[] laidOut = {-1};
        final View probe = new View(this) {
            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                laidOut[0] = AnimationUtils.currentAnimationTimeMillis();
            }
        };
        FrameLayout content = new FrameLayout(this);
        content.addView(probe, new FrameLayout.LayoutParams(10, 10));
        setContentView(content);
        final StringBuilder result = new StringBuilder("same-frame layout");
        // Runs once attached, after the first traversal.
        probe.post(new Runnable() {
            @Override
            public void run() {
                probe.postOnAnimation(new Runnable() {
                    @Override
                    public void run() {
                        final long frame = AnimationUtils.currentAnimationTimeMillis();
                        probe.setLayoutParams(new FrameLayout.LayoutParams(20, 20));
                        Choreographer.getInstance().postFrameCallback(
                                new Choreographer.FrameCallback() {
                            @Override
                            public void doFrame(long frameTimeNanos) {
                                result.append(" postOnAnimation=").append(laidOut[0] == frame)
                                        .append(",").append(probe.getWidth());
                                final long frame2 = AnimationUtils.currentAnimationTimeMillis();
                                probe.setLayoutParams(new FrameLayout.LayoutParams(30, 30));
                                Choreographer.getInstance().postFrameCallback(
                                        new Choreographer.FrameCallback() {
                                    @Override
                                    public void doFrame(long frameTimeNanos) {
                                        result.append(" frameCallback=")
                                                .append(laidOut[0] == frame2).append(",")
                                                .append(probe.getWidth());
                                        Log.d(TAG, result.toString());
                                        then.run();
                                    }
                                });
                            }
                        });
                    }
                });
            }
        });
    }

    private void systemBars() {
        Window w = getWindow();
        View decor = w.getDecorView();
        Log.d(TAG, "bars theme status=" + Integer.toHexString(w.getStatusBarColor())
                + " nav=" + Integer.toHexString(w.getNavigationBarColor())
                + " divider=" + Integer.toHexString(w.getNavigationBarDividerColor())
                + " appearance=" + w.getInsetsController().getSystemBarsAppearance()
                + " contrast=" + w.isStatusBarContrastEnforced() + ","
                + w.isNavigationBarContrastEnforced());
        w.setStatusBarColor(0x80000000);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.setNavigationBarDividerColor(1);
        w.setStatusBarContrastEnforced(true);
        w.setNavigationBarContrastEnforced(false);
        w.setDecorFitsSystemWindows(false);
        WindowInsetsController c = w.getInsetsController();
        // Legacy flags set the light bars until the app sets the appearance itself.
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        int legacy = c.getSystemBarsAppearance();
        c.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        c.hide(WindowInsets.Type.statusBars());
        c.show(WindowInsets.Type.statusBars());
        final int[] controllable = {-1};
        c.addOnControllableInsetsChangedListener(
                new WindowInsetsController.OnControllableInsetsChangedListener() {
                    @Override
                    public void onControllableInsetsChanged(WindowInsetsController controller,
                            int types) {
                        controllable[0] = types;
                    }
                });
        Log.d(TAG, "bars set status=" + Integer.toHexString(w.getStatusBarColor())
                + " nav=" + Integer.toHexString(w.getNavigationBarColor())
                + " divider=" + w.getNavigationBarDividerColor()
                + " contrast=" + w.isStatusBarContrastEnforced() + ","
                + w.isNavigationBarContrastEnforced()
                + " legacy=" + legacy + " appearance=" + c.getSystemBarsAppearance()
                + " behavior=" + c.getSystemBarsBehavior() + " controllable=" + controllable[0]
                + " sysui=" + Integer.toHexString(decor.getSystemUiVisibility())
                + " same=" + (decor.getWindowInsetsController() == c));
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(TAG, "onStart");
    }

    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        Log.d(TAG, "onPostCreate");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, "onResume");
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        Log.d(TAG, "onPostResume");
    }

    @Override
    public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        Log.d(TAG, "onTopResumedActivityChanged " + top);
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(TAG, "onPause isFinishing=" + isFinishing() + " front=" + frontActivity());
    }

    /**
     * The Activity in front as libraries find it on Android: the first record of
     * ActivityThread.mActivities that is not paused (this one, until onPause has returned).
     */
    private static String frontActivity() {
        try {
            Class<?> c = Class.forName("android.app.ActivityThread");
            Object thread = c.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Field f = c.getDeclaredField("mActivities");
            f.setAccessible(true);
            java.util.Map<?, ?> records = (java.util.Map<?, ?>) f.get(thread);
            for (Object r : records.values()) {
                java.lang.reflect.Field paused = r.getClass().getDeclaredField("paused");
                paused.setAccessible(true);
                if (!paused.getBoolean(r)) {
                    java.lang.reflect.Field activity = r.getClass().getDeclaredField("activity");
                    activity.setAccessible(true);
                    return activity.get(r).getClass().getSimpleName() + "/" + records.size();
                }
            }
            return "none/" + records.size();
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, "onStop");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "onDestroy isDestroyed=" + isDestroyed());
        // The main Looper quits once its queue is idle after the last Activity is destroyed:
        // posts made until then still run; a post after the quit is refused (one warning,
        // not one per post).
        final Handler main = new Handler(Looper.getMainLooper());
        main.post(new Runnable() {
            @Override
            public void run() {
                Runnable late = new Runnable() {
                    @Override
                    public void run() {
                        Log.d(TAG, "late post ran");
                    }
                };
                Log.d(TAG, "late posts accepted=" + main.post(late) + "," + main.post(late));
            }
        });
        new Thread(new Runnable() {
            @Override
            public void run() {
                Runnable nop = new Runnable() {
                    @Override
                    public void run() {
                    }
                };
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (System.nanoTime() < deadline) {
                    if (!main.post(nop)) {
                        Log.d(TAG, "post after quit refused");
                        if (!main.post(nop)) {
                            return;
                        }
                    }
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                Log.d(TAG, "main looper still running after 5 s");
            }
        }, "late-poster").start();
    }
}
