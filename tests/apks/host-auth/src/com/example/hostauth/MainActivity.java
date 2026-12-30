package com.example.hostauth;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Confirms the device credential three times, one after the other, through
 * KeyguardManager.createConfirmDeviceCredentialIntent, then finishes; finishes at once when it
 * returns null. Logs (tag "HostAuth") each result, its own pauses and resumes, and that its main
 * loop runs while the user is asked. Logs first (tag "HostAuthFeatures") whether the package
 * manager has FEATURE_FINGERPRINT and lists it. {@link Keys} uses keystore keys that need authentication
 * before, between and after.
 */
public class MainActivity extends Activity {
    private static final String TAG = "HostAuth";
    private static final int TIMES = 3;

    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        logFeatures(getPackageManager());
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        Log.d(TAG, "secure " + km.isDeviceSecure());
        Keys.create();
        confirm(1);
    }

    private static void logFeatures(PackageManager pm) {
        boolean listed = false;
        for (FeatureInfo f : pm.getSystemAvailableFeatures()) {
            listed |= PackageManager.FEATURE_FINGERPRINT.equals(f.name);
        }
        Log.d("HostAuthFeatures", "fingerprint "
                + pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) + " listed " + listed);
    }

    @SuppressWarnings("deprecation")
    private void confirm(int request) {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        Intent intent = km.createConfirmDeviceCredentialIntent("Unlock", "Show the notes");
        if (intent == null) {
            Log.d(TAG, "no intent");
            finish();
            return;
        }
        startActivityForResult(intent, request);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Log.d(TAG, "result " + request + " "
                + (result == RESULT_OK ? "ok" : result == RESULT_CANCELED ? "canceled" : result)
                + " data=" + data + " main=" + (Looper.myLooper() == Looper.getMainLooper()));
        if (request == 1) {
            Keys.useTimed("after");
        }
        if (request < TIMES) {
            confirm(request + 1);
        } else {
            Keys.usePerUse(this, this::finish);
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
        if (!isFinishing()) {
            main.postDelayed(() -> Log.d(TAG, "main loop runs"), 100);
        }
    }
}
