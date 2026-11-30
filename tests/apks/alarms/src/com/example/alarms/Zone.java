package com.example.alarms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** TIMEZONE_CHANGED, to a receiver that isn't exported: the system's broadcasts reach it. */
public class Zone extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(MainActivity.TAG, "zone " + intent.getStringExtra(Intent.EXTRA_TIMEZONE)
                + " fresh=" + !MainActivity.sStarted);
    }
}
