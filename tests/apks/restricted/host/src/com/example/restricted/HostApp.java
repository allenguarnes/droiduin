package com.example.restricted;

import android.app.Application;
import android.content.Intent;
import android.util.Log;

/** Starts its service both ways as it is created, as a messenger's Application does. */
public class HostApp extends Application {
    static void log(String s) {
        Log.d("Restricted", s);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Intent service = new Intent(this, IdleService.class);
        log("startService " + startService(service));
        log("startForegroundService " + startForegroundService(service));
    }
}
