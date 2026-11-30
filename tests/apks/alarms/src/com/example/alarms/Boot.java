package com.example.alarms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** BOOT_COMPLETED at the session's start. */
public class Boot extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(MainActivity.TAG, "boot " + intent.getAction() + " fresh=" + !MainActivity.sStarted);
    }
}
