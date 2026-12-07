package com.example.credentials.provider;

import android.app.Activity;
import android.content.Intent;
import android.credentials.Credential;
import android.credentials.CredentialOption;
import android.credentials.GetCredentialException;
import android.credentials.GetCredentialResponse;
import android.os.Bundle;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.CredentialProviderService;
import android.service.credentials.GetCredentialRequest;
import android.util.Log;
import android.widget.Button;

/**
 * The vault's own screen for the request {@link TrampolineActivity} kept: "unlock" and
 * "passkey" wait for a click, then for {@link VerifyActivity} (the master password prompt)
 * to be confirmed, and answer in the result, an unlock with the vault's entries; "error"
 * answers at once with an exception, as androidx's PendingIntentHandler writes it.
 */
public class VaultActivity extends Activity {
    /** The master password was confirmed and the screen recreates itself. */
    private static boolean sVerified;
    private String mMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mMode = Vault.sPending.getStringExtra("mode");
        Log.d(KeysService.TAG, "vault screen " + mMode);
        if ("error".equals(mMode)) {
            setResult(RESULT_OK, new Intent().putExtra(
                    CredentialProviderService.EXTRA_GET_CREDENTIAL_EXCEPTION,
                    new GetCredentialException(GetCredentialException.TYPE_UNKNOWN,
                            "The vault's passkey is broken")));
            finish();
            return;
        }
        if (sVerified) {
            // Recreated after the unlock: the new instance answers.
            sVerified = false;
            Log.d(KeysService.TAG, "vault screen recreated");
            new android.os.Handler(getMainLooper()).postDelayed(this::answer, 300);
            return;
        }
        Button button = new Button(this);
        button.setText("Vault: " + mMode);
        button.setOnClickListener(v -> startActivityForResult(
                new Intent(this, VerifyActivity.class), 2));
        setContentView(button);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != RESULT_OK) {
            finish();
            return;
        }
        if ("unlock".equals(mMode)) {
            // As Bitwarden's MainActivity when its vault unlocks (MainEvent.Recreate).
            sVerified = true;
            recreate();
            return;
        }
        answer();
    }

    private void answer() {
        Intent in = Vault.sPending;
        Intent result = new Intent();
        if ("unlock".equals(mMode)) {
            BeginGetCredentialRequest r = in.getParcelableExtra(
                    CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_REQUEST,
                    BeginGetCredentialRequest.class);
            Vault.sUnlocked = true;
            Log.d(KeysService.TAG, "vault unlocked for "
                    + KeysService.caller(r.getCallingAppInfo()));
            result.putExtra(CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_RESPONSE,
                    Vault.answer(this, r));
        } else {
            GetCredentialRequest r = in.getParcelableExtra(
                    CredentialProviderService.EXTRA_GET_CREDENTIAL_REQUEST,
                    GetCredentialRequest.class);
            CredentialOption o = r.getCredentialOptions().get(0);
            Log.d(KeysService.TAG, "vault passkey for "
                    + KeysService.caller(r.getCallingAppInfo()) + " json "
                    + o.getCredentialRetrievalData()
                            .getString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON"));
            Bundle data2 = new Bundle();
            data2.putString("androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON",
                    "{\"id\":\"vault-1\",\"type\":\"public-key\",\"response\":{}}");
            result.putExtra(CredentialProviderService.EXTRA_GET_CREDENTIAL_RESPONSE,
                    new GetCredentialResponse(new Credential(KeysService.TYPE_PASSKEY, data2)));
        }
        setResult(RESULT_OK, result);
        finish();
    }
}
