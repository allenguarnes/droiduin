package com.example.vpn;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;
import android.util.Log;

/**
 * com.example.vpn.START: prepares the VPN (asking the user when VpnService.prepare returns
 * an intent), then starts TestVpn with this intent's extras. Logs (tag "Vpn") what prepare
 * returned, the consent's result, and its own pauses, stops and resumes. Stays open, so the
 * app keeps running.
 */
public class MainActivity extends Activity {
    static final String TAG = "Vpn";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent consent = VpnService.prepare(this);
        Log.d(TAG, "prepare " + (consent == null ? "granted"
                : consent.getComponent().flattenToShortString()));
        if (consent == null) {
            start();
        } else {
            startActivityForResult(consent, 1);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.d(TAG, "consent " + (result == RESULT_OK ? "ok" : "cancelled"));
        if (result == RESULT_OK) {
            start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, "resume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(TAG, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(TAG, "stop");
    }

    private void start() {
        startService(new Intent(this, TestVpn.class).putExtras(getIntent()));
    }
}
