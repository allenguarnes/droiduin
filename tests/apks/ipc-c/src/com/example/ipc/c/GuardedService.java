package com.example.ipc.c;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/** Needs a signature permission ipc-a doesn't hold: binding it is refused. */
public class GuardedService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        Log.e(EchoService.TAG, "GuardedService bound");
        return new Binder();
    }
}
