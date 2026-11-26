package com.example.procs;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Runs in :pong for the broadcast :ping sends (ProcsApp), and answers with one for the
 * receivers :ping and :pong registered at runtime.
 */
public class HelloReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String process = android.app.Application.getProcessName();
        ProcsApp.log("hello received in " + process);
        context.sendBroadcast(new Intent("com.example.procs.HEARD")
                .setPackage(context.getPackageName()).putExtra("from", process));
    }
}
