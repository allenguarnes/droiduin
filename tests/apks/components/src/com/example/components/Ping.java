package com.example.components;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** A manifest receiver: a new instance per broadcast. */
public class Ping extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(App.TAG, "receiver " + intent.getAction() + " context=App:"
                + (context instanceof App) + " n=" + intent.getIntExtra("n", -1));
        MainActivity.next();
    }
}
