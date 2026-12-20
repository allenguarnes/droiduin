package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;

/**
 * Runs in :far, the app's 20th process name, past the 16 processes an app runs at once: it
 * still gets a process of its own. Its binder answers with this process's pid.
 */
public class FarService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                reply.writeInt(Process.myPid());
                return true;
            }
        };
    }
}
