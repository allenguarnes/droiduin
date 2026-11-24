package com.example.procs;

import android.app.Application;
import android.content.Intent;
import android.os.Process;
import android.util.Log;

/** Logs each process's start; the main process's crashes open CrashActivity in :crash. */
public class ProcsApp extends Application {
    /** Per process: never shared across processes. */
    static int sCounter;

    static void log(String msg) {
        Log.d("Procs", msg);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        String name = getProcessName();
        log("app onCreate process=" + name + " pid=" + Process.myPid()
                + " named=" + name.equals(Process.myProcessName()));
        if (!name.equals(getPackageName())) {
            return;
        }
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                log("crashed: " + e.getMessage());
                startActivity(new Intent(ProcsApp.this, CrashActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                System.exit(10);
            }
        });
    }
}
