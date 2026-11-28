package com.example.popup;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/** A local service the action bar mode binds in onCreate (see MainActivity). */
public class BoundService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return new Binder();
    }
}
