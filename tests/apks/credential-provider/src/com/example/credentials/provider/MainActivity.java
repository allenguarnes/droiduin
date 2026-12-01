package com.example.credentials.provider;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.credentials.CredentialManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

/**
 * Asks to be enabled (as password managers do on first run), then exits once back in the
 * foreground. Logs its own lifecycle around the request.
 */
public class MainActivity extends Activity {
    private static final String LIFE = KeysService.TAG;
    private boolean mAnswered;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(KeysService.TAG, "enabled " + enabled());
        startActivityForResult(new Intent(Settings.ACTION_CREDENTIAL_PROVIDER)
                .setData(Uri.parse("package:" + getPackageName())), 7);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(KeysService.TAG, "enable result " + resultCode + " enabled " + enabled());
        mAnswered = true;
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.d(LIFE, "restart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(LIFE, "start");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(LIFE, "resume");
        if (mAnswered) {
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(LIFE, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(LIFE, "stop");
    }

    /** By the service's manifest name, which the settings hold (not its class: LegacyNames). */
    private boolean enabled() {
        return getSystemService(CredentialManager.class).isEnabledCredentialProviderService(
                new ComponentName(this, getPackageName() + ".legacy.PasskeyService"));
    }
}
