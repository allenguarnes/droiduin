package com.example.activities;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;

/** Logs every lifecycle step as "<Name>.<step>"; subclasses script what happens next. */
public abstract class LoggingActivity extends Activity {
    /** Set by activities.sh's live phase: no script; real clicks and Escape drive it. */
    static final boolean LIVE = System.getProperty("droiduin.activities_live") != null;
    /** Set by activities.sh's up phase: Main builds a parent stack instead of its script. */
    static final boolean UP = System.getProperty("activities.up") != null;
    /** Set by activities.sh's misc phase: Main starts MiscActivity's checks, then Back. */
    static final boolean MISC = System.getProperty("activities.misc") != null;
    /** The up phase's progress, across Activity instances. */
    static int sUpStep;
    final Handler mHandler = new Handler(Looper.getMainLooper());
    int mResumes;

    /** The color filling this Activity's window in the live phase. */
    abstract int color();

    /** The Activity a click on this one starts in the live phase. */
    Class<?> clickTarget() {
        return SecondActivity.class;
    }

    void log(String step) {
        Log.d(ActivitiesApp.TAG, getClass().getSimpleName().replace("Activity", "") + "."
                + step);
    }

    /** Runs {@code r} from the loop, after the current lifecycle call returns. */
    void later(Runnable r) {
        if (!LIVE) {
            mHandler.post(r);
        }
    }

    /**
     * Presses and releases Back, as the window's Escape key does, once the decor is attached
     * (key tracking needs its dispatcher state, as real input always finds).
     */
    void pressBack() {
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK));
                dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
            }
        });
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent i = getIntent();
        log("onCreate root=" + isTaskRoot() + " caller="
                + (getCallingActivity() != null ? getCallingActivity().getShortClassName()
                        : null) + " cmp=" + i.getComponent().getShortClassName()
                + " extra=" + i.getStringExtra("q")
                // The task's root has the home screen's flags (NEW_TASK, RESET_TASK_IF_NEEDED).
                + (isTaskRoot() ? " flags=" + Integer.toHexString(i.getFlags()) : ""));
        if (LIVE) {
            android.view.View content = new android.view.View(this);
            content.setBackgroundColor(color());
            content.setOnClickListener(new android.view.View.OnClickListener() {
                @Override
                public void onClick(android.view.View v) {
                    startActivity(new Intent(LoggingActivity.this, clickTarget())
                            .putExtra("q", "live"));
                }
            });
            setContentView(content);
        }
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        log("onRestart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        log("onStart");
    }

    @Override
    protected void onResume() {
        super.onResume();
        mResumes++;
        log("onResume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        log("onPause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        log("onStop");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        log("onDestroy");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        log("onNewIntent extra=" + intent.getStringExtra("q"));
    }
}
