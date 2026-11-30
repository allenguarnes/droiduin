package com.example.alarms;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** An alarm's broadcast, with its delivery count (none for an immutable PendingIntent). */
public class Fired extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(MainActivity.TAG, "fired " + intent.getStringExtra("which")
                + " fresh=" + !MainActivity.sStarted
                + " count=" + intent.getIntExtra(Intent.EXTRA_ALARM_COUNT, -1));
    }
}
