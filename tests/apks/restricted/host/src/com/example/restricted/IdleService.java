package com.example.restricted;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** A sticky started service: started, it keeps the process past its idle time. */
public class IdleService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        HostApp.log("service started");
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
