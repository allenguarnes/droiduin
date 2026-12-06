package com.example.ipc.c;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** Not exported: no other app may start it (ipc-a tries); it would log and finish. */
public class HiddenActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.e(EchoService.TAG, "hidden activity started by " + getCallingPackage());
        finish();
    }
}
