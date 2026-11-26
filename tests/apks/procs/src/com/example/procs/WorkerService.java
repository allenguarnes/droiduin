package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;

import java.util.ArrayList;

/**
 * Runs in the main process (:worker declares no activity). Once created, restarts the app
 * through PhoenixActivity, which kills this process: started from here, the kill can't come
 * before this service's creation is logged (startService is asynchronous).
 */
public class WorkerService extends Service {
    @Override
    public void onCreate() {
        ProcsApp.log("WorkerService onCreate process=" + Process.myProcessName() + " pid="
                + Process.myPid());
        ArrayList<Intent> restart = new ArrayList<>();
        restart.add(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        startActivity(new Intent(this, PhoenixActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putParcelableArrayListExtra("restart", restart)
                .putExtra("pid", Process.myPid()));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
