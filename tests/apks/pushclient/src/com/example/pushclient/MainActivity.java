package com.example.pushclient;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** Asks Google Play services for a push registration token, logs the answer and exits. */
public class MainActivity extends Activity {
    private static final String TAG = "PushClient";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(() -> {
            Bundle request = new Bundle();
            request.putString("sender", "123456789");
            request.putString("subtype", "123456789");
            request.putString("scope", "*");
            Bundle answer = Gms.call(getApplicationContext(), Gms.REGISTER, request);
            Bundle data = answer == null ? null : answer.getBundle("data");
            Log.d(TAG, data == null ? "no answer" : "token "
                    + data.getString("registration_id") + " error " + data.getString("error"));
            runOnUiThread(this::finishAndRemoveTask);
        }, "register").start();
    }
}
