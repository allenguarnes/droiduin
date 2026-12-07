package com.example.credentials.provider;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * What the vault's entries start, as Bitwarden's CredentialProviderActivity: a translucent,
 * {@code singleTop} activity with no screen of its own, which keeps the system's request for
 * {@link VaultActivity}, starts that for a result and passes its result on as its own.
 */
public class TrampolineActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            hand(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        hand(intent);
    }

    private void hand(Intent intent) {
        Log.d(KeysService.TAG, "vault trampoline " + intent.getStringExtra("mode"));
        Vault.sPending = intent;
        startActivityForResult(new Intent(this, VaultActivity.class).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(KeysService.TAG, "vault trampoline result " + resultCode);
        setResult(resultCode, data);
        finish();
    }
}
