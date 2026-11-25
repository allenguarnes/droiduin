package com.example.procs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;

import java.io.File;
import java.nio.file.Files;

/** A crash screen in :crash: starts CrashService, finishes once stage 3 is reached. */
public class CrashActivity extends Activity {
    private final Handler mHandler = new Handler();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ProcsApp.log("crash screen pid=" + Process.myPid() + " counter=" + ProcsApp.sCounter);
        startService(new Intent(this, CrashService.class));
        ProcsApp.log("crash binder " + binder());
        poll();
    }

    /**
     * Whether this secondary process reaches droiduin-system: its connection opens on first
     * use (through the sandbox host when sandboxed), registers a binder and finds it again.
     */
    private String binder() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            android.os.Binder b = new android.os.Binder();
            sm.getMethod("addService", String.class, android.os.IBinder.class)
                    .invoke(null, "crash", b);
            Object found = sm.getMethod("getService", String.class)
                    .invoke(null, getPackageName() + "/crash");
            return "found itself " + (found == b);
        } catch (ReflectiveOperationException e) {
            return "failed: " + e;
        }
    }

    private void poll() {
        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    String stage = new String(Files.readAllBytes(
                            new File(getFilesDir(), "stage").toPath())).trim();
                    if (stage.equals("3")) {
                        ProcsApp.log("crash screen done");
                        finish();
                        return;
                    }
                } catch (java.io.IOException e) {
                    // not yet
                }
                poll();
            }
        }, 100);
    }
}
