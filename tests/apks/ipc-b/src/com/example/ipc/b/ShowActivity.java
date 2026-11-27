package com.example.ipc.b;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Starts ipc-c's ColorActivity (tests/framework/ipc.sh, from inside the test's cage while
 * ipc-c runs headless for ipc-a's binding), then finishes after {@code ipc.display_wait_ms}.
 */
public class ShowActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(new Intent().setComponent(
                new ComponentName("com.example.ipc.c", "com.example.ipc.c.ColorActivity")));
        Log.d("IpcB", "show started");
        getWindow().getDecorView().postDelayed(new Runnable() {
            @Override
            public void run() {
                finish();
            }
        }, Long.getLong("ipc.display_wait_ms", 20000));
    }
}
