package com.example.ipc.c;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * An ordered PING: adds one to the result code and ",c" to the data, then broadcasts PONG,
 * which ipc-a's runtime receiver takes.
 */
public class PingReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(EchoService.TAG, "ping ordered " + isOrderedBroadcast());
        setResultCode(getResultCode() + 1);
        setResultData(getResultData() + ",c");
        context.sendBroadcast(new Intent("com.example.ipc.a.PONG").putExtra("from", "c"));
    }
}
