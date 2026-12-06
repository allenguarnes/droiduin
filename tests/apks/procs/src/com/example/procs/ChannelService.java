package com.example.procs;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;

/**
 * Runs in :channel: a sticky started service with a thread of its own that never ends, as a
 * push channel keeps its connection.
 */
public class ChannelService extends Service {
    private Thread mThread;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (mThread == null) {
            mThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        try {
                            Thread.sleep(60_000);
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
            }, "channel");
            mThread.start();
            ProcsApp.log("channel running pid=" + Process.myPid());
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
