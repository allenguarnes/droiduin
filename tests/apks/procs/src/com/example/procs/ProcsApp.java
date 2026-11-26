package com.example.procs;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

/**
 * Logs each process's start; the main process's crashes open CrashActivity in :crash. :ping
 * and :pong bind each other's service, and :ping sends :pong's receiver a broadcast.
 */
public class ProcsApp extends Application {
    /** Per process: never shared across processes. */
    static int sCounter;

    static void log(String msg) {
        Log.d("Procs", msg);
    }

    private void bind(final Class<?> service) {
        bindService(new Intent(this, service), new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                log("bound " + service.getSimpleName());
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                log("disconnected " + service.getSimpleName());
            }
        }, BIND_AUTO_CREATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        String name = getProcessName();
        log("app onCreate process=" + name + " pid=" + Process.myPid()
                + " named=" + name.equals(Process.myProcessName()));
        if (name.endsWith(":ping")) {
            // :ping and :pong bind each other for good: neither keeps the other once idle.
            bind(PongService.class);
            sendBroadcast(new Intent("com.example.procs.HELLO").setPackage(getPackageName()));
        } else if (name.endsWith(":pong")) {
            bind(PingService.class);
        }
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
