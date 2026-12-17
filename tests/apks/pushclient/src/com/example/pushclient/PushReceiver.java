package com.example.pushclient;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * A push message, as the Firebase library's receiver takes it: acknowledged to Google Play
 * services off the main thread, then handed to the app's service.
 */
public class PushReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d("PushClient", "message " + intent.getStringExtra("text") + " from "
                + intent.getStringExtra("from") + " ordered " + isOrderedBroadcast());
        PendingResult result = goAsync();
        new Thread(() -> {
            Bundle ack = new Bundle();
            ack.putString("google.message_id", intent.getStringExtra("google.message_id"));
            Bundle answer = Gms.call(context.getApplicationContext(), Gms.ACK, ack);
            Log.d("PushClient", "acknowledged " + (answer != null && answer.getBoolean("ack")));
            context.startService(new Intent(intent).setClass(context, PushService.class));
            result.finish();
        }, "ack").start();
    }
}
