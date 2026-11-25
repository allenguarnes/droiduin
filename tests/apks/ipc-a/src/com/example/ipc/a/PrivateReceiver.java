package com.example.ipc.a;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Not exported: only ipc-a itself reaches it, so a PendingIntent ipc-c sent acted as ipc-a. */
public class PrivateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d("IpcA", "private receiver got " + intent.getStringExtra("via"));
        ComponentsActivity.sPrivate.countDown();
    }
}
