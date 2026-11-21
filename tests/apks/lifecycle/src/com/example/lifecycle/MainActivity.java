package com.example.lifecycle;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Logs every lifecycle step; finishes itself 50 ms after onCreate. */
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
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, "postDelayed fired, finishing");
                finish();
                Log.d(TAG, "finish() returned, isFinishing=" + isFinishing());
            }
        }, 50);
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
