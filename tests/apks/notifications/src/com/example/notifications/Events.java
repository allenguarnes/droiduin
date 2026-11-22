package com.example.notifications;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Receives the notifications' PendingIntent broadcasts. A click brings MainActivity to the
 * front, as apps do from a notification (with the server's activation token).
 */
public class Events extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String what = intent.getStringExtra("what");
        Log.d(MainActivity.TAG, "receiver " + what);
        if ("click".equals(what)) {
            context.startActivity(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } else if ("delete".equals(what)) {
            MainActivity.finishTest();
        }
    }
}
