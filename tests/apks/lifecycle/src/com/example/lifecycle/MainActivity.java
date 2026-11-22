package com.example.lifecycle;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

/**
 * Logs every lifecycle step and the window's system bar state (theme attrs, setters, insets
 * controller); finishes itself 50 ms after onCreate.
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
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, "postDelayed fired, finishing");
                finish();
                Log.d(TAG, "finish() returned, isFinishing=" + isFinishing());
            }
        }, 50);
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
    protected void onPause() {
        super.onPause();
        Log.d(TAG, "onPause isFinishing=" + isFinishing());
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
    }
}
