package com.example.legacy;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Intent;
import android.util.Log;

/** :svc starts its sticky service. */
public class LegacyApp extends Application {
    static void log(String msg) {
        Log.d("Legacy", msg);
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
