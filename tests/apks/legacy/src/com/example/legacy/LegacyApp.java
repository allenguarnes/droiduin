package com.example.legacy;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

/**
 * :svc starts its sticky service. Every process installs, before its providers are created,
 * a default uncaught exception handler that swallows what reaches it and runs the main
 * looper itself, as some apps' crash guards do.
 */
public class LegacyApp extends Application {
    static void log(String msg) {
        Log.d("Legacy", msg);
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                log("swallowed " + e + " on " + t.getName());
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    Looper.loop();
                }
            }
        });
    }

    @Override
    public void onCreate() {
        super.onCreate();
        String name = getProcessName();
        log("app onCreate process=" + name + " restricted="
                + ((ActivityManager) getSystemService(ACTIVITY_SERVICE))
                        .isBackgroundRestricted());
        if (name.endsWith(":svc")) {
            startService(new Intent(this, StickyService.class));
        }
    }
}
