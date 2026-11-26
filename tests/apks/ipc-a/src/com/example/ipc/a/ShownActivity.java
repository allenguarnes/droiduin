package com.example.ipc.a;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** Not exported, no UI: opened by ipc-a's own PendingIntent, sent by another app. */
public class ShownActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d("IpcA", "shown for " + getIntent().getStringExtra("via"));
        finish();
    }
}
