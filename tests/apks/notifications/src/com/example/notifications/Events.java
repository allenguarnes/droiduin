package com.example.notifications;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Receives the notifications' PendingIntent broadcasts. */
public class Events extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String what = intent.getStringExtra("what");
        Log.d(MainActivity.TAG, "receiver " + what);
        if ("delete".equals(what)) {
            MainActivity.finishTest();
        }
    }
}
