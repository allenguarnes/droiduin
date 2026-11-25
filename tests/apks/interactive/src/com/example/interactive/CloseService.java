package com.example.interactive;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/**
 * A started service of {@code interactive.close}, declared {@code android:stopWithTask}: logs
 * {@code onTaskRemoved} and {@code onDestroy} (tag {@code Close}).
 */
public class CloseService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d("Close", "service started");
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        Log.d("Close", "service task removed " + (rootIntent != null ? rootIntent.getAction()
                : null));
    }

    @Override
    public void onDestroy() {
        Log.d("Close", "service destroyed");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
