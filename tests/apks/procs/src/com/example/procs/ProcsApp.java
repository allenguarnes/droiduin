package com.example.procs;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;

/**
 * Logs each process's start; the main process's crashes open CrashActivity in :crash. :ping
 * and :pong bind each other's service, and :ping sends :pong's receiver a broadcast, which
 * answers with one for the receivers both registered (HelloReceiver).
 */
public class ProcsApp extends Application {
    /** Per process: never shared across processes. */
    static int sCounter;

    static void log(String msg) {
        Log.d("Procs", msg);
    }

    /** A receiver of this process only, as far as other apps go, for :pong's answer. */
    private void listen() {
        BroadcastReceiver heard = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                log("heard " + intent.getStringExtra("from") + " in " + getProcessName());
            }
        };
        registerReceiver(heard, new IntentFilter("com.example.procs.HEARD"),
                RECEIVER_NOT_EXPORTED);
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
            listen();
            sendBroadcast(new Intent("com.example.procs.HELLO").setPackage(getPackageName()));
        } else if (name.endsWith(":pong")) {
            bind(PingService.class);
            listen();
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
