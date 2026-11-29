package com.example.credentials.provider;

import android.app.Activity;
import android.content.Intent;
import android.credentials.CreateCredentialResponse;
import android.credentials.Credential;
import android.credentials.CredentialOption;
import android.credentials.GetCredentialResponse;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.credentials.BeginGetCredentialOption;
import android.service.credentials.BeginGetCredentialRequest;
import android.service.credentials.BeginGetCredentialResponse;
import android.service.credentials.CreateCredentialRequest;
import android.service.credentials.CredentialProviderService;
import android.service.credentials.GetCredentialRequest;
import android.util.Log;
import android.widget.TextView;

/**
 * Every entry's activity, as a password manager's: reads the request the system put in its
 * intent (as androidx's PendingIntentHandler does) and answers in its result. "locked" and
 * "unlock" show an unlock screen for a moment first.
 */
public class EntryActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String mode = getIntent().getStringExtra("mode");
        TextView text = new TextView(this);
        text.setText("Fixture Keys: " + mode);
        setContentView(text);
        boolean slow = "locked".equals(mode) || "unlock".equals(mode);
        new Handler(Looper.getMainLooper()).postDelayed(() -> answer(mode), slow ? 500 : 0);
    }

    private void answer(String mode) {
        Intent in = getIntent();
        Intent result = new Intent();
        if ("create".equals(mode)) {
            CreateCredentialRequest r = in.getParcelableExtra(
                    CredentialProviderService.EXTRA_CREATE_CREDENTIAL_REQUEST,
                    CreateCredentialRequest.class);
            Log.d(KeysService.TAG, "create " + r.getType() + " for "
                    + KeysService.caller(r.getCallingAppInfo()) + " json "
                    + r.getData().getString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON"));
            Bundle data = new Bundle();
            data.putString("androidx.credentials.BUNDLE_KEY_REGISTRATION_RESPONSE_JSON",
                    "{\"id\":\"cred-1\",\"type\":\"public-key\"}");
            result.putExtra(CredentialProviderService.EXTRA_CREATE_CREDENTIAL_RESPONSE,
                    new CreateCredentialResponse(data));
        } else if ("unlock".equals(mode)) {
            BeginGetCredentialRequest r = in.getParcelableExtra(
                    CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_REQUEST,
                    BeginGetCredentialRequest.class);
            Log.d(KeysService.TAG, "unlock for " + KeysService.caller(r.getCallingAppInfo()));
            BeginGetCredentialResponse.Builder b = new BeginGetCredentialResponse.Builder();
            for (BeginGetCredentialOption o : r.getBeginGetCredentialOptions()) {
                if (KeysService.TYPE_PASSWORD.equals(o.getType())) {
                    b.addCredentialEntry(entryFor(o, "carol"));
                }
            }
            result.putExtra(CredentialProviderService.EXTRA_BEGIN_GET_CREDENTIAL_RESPONSE,
                    b.build());
        } else {
            GetCredentialRequest r = in.getParcelableExtra(
                    CredentialProviderService.EXTRA_GET_CREDENTIAL_REQUEST,
                    GetCredentialRequest.class);
            CredentialOption o = r.getCredentialOptions().get(0);
            Log.d(KeysService.TAG, "entry " + mode + " for "
                    + KeysService.caller(r.getCallingAppInfo()) + " option " + o.getType()
                    + " json " + o.getCredentialRetrievalData()
                            .getString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON"));
            Bundle data = new Bundle();
            String type;
            if ("passkey".equals(mode)) {
                type = KeysService.TYPE_PASSKEY;
                data.putString("androidx.credentials.BUNDLE_KEY_AUTHENTICATION_RESPONSE_JSON",
                        "{\"id\":\"cred-1\",\"type\":\"public-key\",\"response\":{}}");
            } else {
                String user = getIntent().getStringExtra("user");
                if (user == null) {
                    user = "locked".equals(mode) ? "bob" : "alice";
                }
                type = Credential.TYPE_PASSWORD_CREDENTIAL;
                data.putString("androidx.credentials.BUNDLE_KEY_ID", user);
                data.putString("androidx.credentials.BUNDLE_KEY_PASSWORD", user + "-pass");
            }
            result.putExtra(CredentialProviderService.EXTRA_GET_CREDENTIAL_RESPONSE,
                    new GetCredentialResponse(new Credential(type, data)));
        }
        setResult(RESULT_OK, result);
        finish();
    }

    /** carol's entry: a password entry whose activity answers with carol. */
    private android.service.credentials.CredentialEntry entryFor(BeginGetCredentialOption o,
            String user) {
        String hint = "androidx.credentials.provider.credentialEntry.";
        android.app.slice.Slice slice = new android.app.slice.Slice.Builder(Uri.EMPTY,
                new android.app.slice.SliceSpec(o.getType(), 1))
                .addText("Password", null,
                        java.util.Collections.singletonList(hint + "SLICE_HINT_TYPE_DISPLAY_NAME"))
                .addText(user, null,
                        java.util.Collections.singletonList(hint + "SLICE_HINT_USER_NAME"))
                .addAction(android.app.PendingIntent.getActivity(this, 100,
                        new Intent(this, EntryActivity.class).putExtra("mode", "password")
                                .putExtra("user", user),
                        android.app.PendingIntent.FLAG_MUTABLE
                                | android.app.PendingIntent.FLAG_UPDATE_CURRENT),
                        new android.app.slice.Slice.Builder(Uri.EMPTY,
                                new android.app.slice.SliceSpec(o.getType(), 1)).build(), null)
                .build();
        return new android.service.credentials.CredentialEntry(o, slice);
    }
}
