package com.example.ipc.a;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/** A music player's playback service: in the foreground, it outlives ipc-a's window. */
public class PlayerService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("player", "Player",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "player").setContentTitle("Playing")
                .setSmallIcon(android.R.drawable.ic_media_play).build());
        Log.d("IpcA", "player in the foreground");
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
