package com.example.ipc.c;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** No UI: logs the display it was started on, and finishes. */
public class EnvActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(EchoService.TAG, "display " + System.getenv("WAYLAND_DISPLAY"));
        finish();
    }
}
