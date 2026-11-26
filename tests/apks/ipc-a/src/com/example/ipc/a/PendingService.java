package com.example.ipc.a;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/** Not exported: started by ipc-a's own PendingIntent, sent by another app. */
public class PendingService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d("IpcA", "pending service started " + intent.getStringExtra("n"));
        stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
