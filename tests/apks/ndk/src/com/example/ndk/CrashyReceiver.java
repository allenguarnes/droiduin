package com.example.ndk;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.util.Log;

/** A manifest receiver in :crashy: a broadcast to it starts that process in the background. */
public class CrashyReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(MainActivity.TAG, "crashy receiver in " + Process.myProcessName());
    }
}
