package com.example.legacy;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** A sticky started service with nothing to do. */
public class StickyService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        LegacyApp.log("sticky started");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        LegacyApp.log("sticky destroyed");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
