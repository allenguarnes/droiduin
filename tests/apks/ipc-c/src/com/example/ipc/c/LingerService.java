package com.example.ipc.c;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/**
 * Started by ipc-c itself for a client (as microG starts its network location service for a
 * location request) and never stopped by it: background limits stop it once ipc-c has been
 * in the background for the settle time. Mode "foreground" runs it as a foreground service,
 * which background limits leave running.
 */
public class LingerService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String mode = intent.getStringExtra("mode");
        Log.d(EchoService.TAG, "LingerService onStartCommand " + mode);
        if ("foreground".equals(mode)) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("linger", "Linger",
                    NotificationManager.IMPORTANCE_LOW));
            startForeground(1, new Notification.Builder(this, "linger")
                    .setContentTitle("Lingering").setSmallIcon(android.R.drawable.ic_media_play)
                    .build());
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        Log.d(EchoService.TAG, "LingerService onDestroy");
    }
}
