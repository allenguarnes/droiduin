package com.example.ipc.a;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Not exported: only ipc-a itself reaches it, so a PendingIntent another app sent acted as
 * ipc-a. Logs the "via" extra, and the "v" and filled-in "fill" extras when set.
 */
public class PrivateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String v = intent.getStringExtra("v");
        String fill = intent.getStringExtra("fill");
        Log.d("IpcA", "private receiver got " + intent.getStringExtra("via")
                + (v != null ? " v" + v : "") + (fill != null ? " fill " + fill : ""));
        ComponentsActivity.sPrivate.countDown();
    }
}
