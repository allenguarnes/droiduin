package com.example.procs;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Process;

/**
 * Starts ChannelService in :channel, as a push channel's process is started; with the extra
 * exit=kill, then ends its own (main) process with Process.killProcess while the service
 * runs, 3 s after it asked for the service.
 */
public class ChannelActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ProcsApp.log("channel activity pid=" + Process.myPid());
        startService(new Intent(this, ChannelService.class));
        if ("kill".equals(getIntent().getStringExtra("exit"))) {
            new Handler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    ProcsApp.log("main killing itself");
                    Process.killProcess(Process.myPid());
                }
            }, 3000);
        }
    }
}
