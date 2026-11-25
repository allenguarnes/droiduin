package com.example.ipc.c;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Logs "woken <n>", finishing asynchronously (goAsync) a moment later. */
public class WakeReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final PendingResult result = goAsync();
        final int n = intent.getIntExtra("n", -1);
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                Log.d(EchoService.TAG, "woken " + n);
                result.finish();
            }
        }, 200);
    }
}
