package com.example.credentials.provider;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.credentials.CredentialManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

/** Asks to be enabled (as password managers do on first run), then exits. */
public class MainActivity extends Activity {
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
        finish();
    }

    private boolean enabled() {
        return getSystemService(CredentialManager.class).isEnabledCredentialProviderService(
                new ComponentName(this, KeysService.class));
    }
}
