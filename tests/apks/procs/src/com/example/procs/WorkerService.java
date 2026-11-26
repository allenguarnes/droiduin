package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;

import java.util.ArrayList;

/**
 * Runs in :worker, a process without activities, started for the main process's binding.
 * Its binder answers with this process's pid. Once started (by the main process, with its
 * pid), restarts the app through PhoenixActivity, which kills the main process, and stops:
 * with its only client gone and nothing started, :worker exits idle.
 */
public class WorkerService extends Service {
    @Override
    public void onCreate() {
        ProcsApp.log("WorkerService onCreate process=" + Process.myProcessName() + " pid="
                + Process.myPid());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ArrayList<Intent> restart = new ArrayList<>();
        restart.add(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        startActivity(new Intent(this, PhoenixActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putParcelableArrayListExtra("restart", restart)
                .putExtra("pid", intent.getIntExtra("pid", -1)));
        stopSelf();
        return START_NOT_STICKY;
    }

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
