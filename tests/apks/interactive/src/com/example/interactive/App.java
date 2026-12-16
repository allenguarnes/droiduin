package com.example.interactive;

import android.app.Application;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

/**
 * With {@code interactive.overlay=background}, starts {@link OverlayService} with the process.
 * With {@code interactive.slowstart}, takes 6 s in {@link #onCreate}, as a heavy app's first
 * cold start does.
 */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        if (System.getProperty("interactive.slowstart") != null) {
            Log.d("Busy", "starting");
            SystemClock.sleep(6000);
            Log.d("Busy", "started");
        }
        if ("background".equals(System.getProperty("interactive.overlay"))) {
            startService(new Intent(this, OverlayService.class));
        }
    }
}
