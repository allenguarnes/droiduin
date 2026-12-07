package com.example.credentials.client;

import android.app.Activity;
import android.credentials.CredentialManager;
import android.credentials.CredentialOption;
import android.credentials.GetCredentialException;
import android.credentials.GetCredentialRequest;
import android.credentials.GetCredentialResponse;
import android.credentials.PrepareGetCredentialResponse;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;
import android.util.Log;
import android.widget.TextView;

/**
 * Asks for a passkey of the provider's locked vault (its site, "vault.example") as apps
 * with an automatic passkey prompt do (ChatGPT): prepares the request, asks what the
 * providers found (the app declares {@code CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS}),
 * then shows the prepared request. Logs the answers, an error with its type.
 */
public class VaultActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView text = new TextView(this);
        text.setText("Fixture Shop: sign in with the vault");
        setContentView(text);
        Bundle passkey = new Bundle();
        passkey.putString("androidx.credentials.BUNDLE_KEY_SUBTYPE",
                "androidx.credentials.BUNDLE_VALUE_SUBTYPE_GET_PUBLIC_KEY_CREDENTIAL_OPTION");
        passkey.putString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON",
                "{\"challenge\":\"vault\",\"rpId\":\"vault.example\"}");
        GetCredentialRequest request = new GetCredentialRequest.Builder(new Bundle())
                .addCredentialOption(new CredentialOption.Builder(
                        GetActivity.TYPE_PASSKEY, passkey, passkey).build())
                .build();
        CredentialManager cm = getSystemService(CredentialManager.class);
        cm.prepareGetCredential(request, new CancellationSignal(), getMainExecutor(),
                new OutcomeReceiver<PrepareGetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(PrepareGetCredentialResponse r) {
                        Log.d(GetActivity.TAG, "vault prepared: passkeys "
                                + r.hasCredentialResults(GetActivity.TYPE_PASSKEY)
                                + " passwords " + r.hasCredentialResults(
                                        "android.credentials.TYPE_PASSWORD_CREDENTIAL")
                                + " unlock " + r.hasAuthenticationResults()
                                + " remote " + r.hasRemoteResults());
                        show(cm, r.getPendingGetCredentialHandle());
                    }

                    @Override
                    public void onError(GetCredentialException e) {
                        Log.d(GetActivity.TAG, "vault prepare error " + e.getType());
                        finish();
                    }
                });
    }

    private void show(CredentialManager cm,
            PrepareGetCredentialResponse.PendingGetCredentialHandle handle) {
        cm.getCredential(this, handle, new CancellationSignal(), getMainExecutor(),
                new OutcomeReceiver<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse r) {
                        Log.d(GetActivity.TAG, "vault got " + r.getCredential().getData()
                                .getString("androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON"));
                        finish();
                    }

                    @Override
                    public void onError(GetCredentialException e) {
                        Log.d(GetActivity.TAG, "vault error " + e.getType() + ": "
                                + e.getMessage());
                        finish();
                    }
                });
    }
}
