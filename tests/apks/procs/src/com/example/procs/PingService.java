package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/** Bound by the Application of the other one of :ping and :pong (ProcsApp). */
public class PingService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return new Binder();
    }
}
