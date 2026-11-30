package com.example.credentials.client;

import android.app.Activity;
import android.credentials.Credential;
import android.credentials.CredentialManager;
import android.credentials.CredentialOption;
import android.credentials.GetCredentialException;
import android.credentials.GetCredentialRequest;
import android.credentials.GetCredentialResponse;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.OutcomeReceiver;
import android.util.Log;
import android.widget.TextView;

/**
 * Asks for a password or a passkey (both options in one request, with the bundle keys
 * androidx's GetPasswordOption and GetPublicKeyCredentialOption write, so androidx-based
 * providers read them back), again after each answer, until
 * an error ends it (the user cancelling, no credential) or {@link #MAX} answers came. Logs
 * its own lifecycle under {@link #LIFE}.
 */
public class GetActivity extends Activity {
    static final String TAG = "Shop";
    static final String TYPE_PASSKEY = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL";
    static final String LIFE = "ShopLife";
    private static final int MAX = 5;
    private int mAsked;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView text = new TextView(this);
        text.setText("Fixture Shop: sign in");
        setContentView(text);
        ask();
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

    private void ask() {
        mAsked++;
        Bundle password = new Bundle();
        password.putBoolean("androidx.credentials.BUNDLE_KEY_IS_AUTO_SELECT_ALLOWED", false);
        Bundle passkey = new Bundle();
        passkey.putString("androidx.credentials.BUNDLE_KEY_SUBTYPE",
                "androidx.credentials.BUNDLE_VALUE_SUBTYPE_GET_PUBLIC_KEY_CREDENTIAL_OPTION");
        passkey.putString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON",
                "{\"challenge\":\"ask" + mAsked + "\",\"rpId\":\"example.com\"}");
        GetCredentialRequest request = new GetCredentialRequest.Builder(new Bundle())
                .addCredentialOption(new CredentialOption.Builder(
                        Credential.TYPE_PASSWORD_CREDENTIAL, password, password).build())
                .addCredentialOption(new CredentialOption.Builder(
                        TYPE_PASSKEY, passkey, passkey).build())
                .build();
        CredentialManager cm = getSystemService(CredentialManager.class);
        Log.d(TAG, "asking " + mAsked + (cm == null ? " without a credential manager" : ""));
        cm.getCredential(this, request, new CancellationSignal(), getMainExecutor(),
                new OutcomeReceiver<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse r) {
                        Credential c = r.getCredential();
                        Bundle d = c.getData();
                        if (Credential.TYPE_PASSWORD_CREDENTIAL.equals(c.getType())) {
                            Log.d(TAG, "got password " + d.getString("androidx.credentials.BUNDLE_KEY_ID")
                                    + " " + d.getString("androidx.credentials.BUNDLE_KEY_PASSWORD"));
                        } else {
                            Log.d(TAG, "got " + c.getType() + " " + d.getString(
                                    "androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON"));
                        }
                        if (mAsked < MAX) {
                            new Handler(Looper.getMainLooper()).postDelayed(
                                    GetActivity.this::ask, 500);
                        } else {
                            finish();
                        }
                    }

                    @Override
                    public void onError(GetCredentialException e) {
                        Log.d(TAG, "error " + e.getType() + ": " + e.getMessage());
                        finish();
                    }
                });
    }
}
