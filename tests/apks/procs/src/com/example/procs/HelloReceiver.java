package com.example.procs;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Runs in :pong for the broadcast :ping sends (ProcsApp). */
public class HelloReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        ProcsApp.log("hello received in " + android.app.Application.getProcessName());
    }
}
