package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;

public class CrashService extends Service {
    @Override
    public void onCreate() {
        ProcsApp.log("CrashService onCreate process=" + Process.myProcessName() + " pid="
                + Process.myPid());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
