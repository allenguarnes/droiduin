package com.example.credentials.client;

import android.app.Activity;
import android.credentials.CreateCredentialException;
import android.credentials.CreateCredentialRequest;
import android.credentials.CreateCredentialResponse;
import android.credentials.CredentialManager;
import android.os.Bundle;
import android.os.OutcomeReceiver;
import android.util.Log;

/** Creates a passkey (as androidx's CreatePublicKeyCredentialRequest puts it), once. */
public class CreateActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle data = new Bundle();
        data.putString("androidx.credentials.BUNDLE_KEY_SUBTYPE",
                "androidx.credentials.BUNDLE_VALUE_SUBTYPE_CREATE_PUBLIC_KEY_CREDENTIAL_REQUEST");
        data.putString("androidx.credentials.BUNDLE_KEY_REQUEST_JSON",
                "{\"challenge\":\"bmV3\",\"rp\":{\"id\":\"example.com\"},\"user\":{\"name\":\"alice@example\"}}");
        Bundle query = new Bundle(data);
        CreateCredentialRequest request = new CreateCredentialRequest.Builder(
                GetActivity.TYPE_PASSKEY, data, query).build();
        getSystemService(CredentialManager.class).createCredential(this, request, null,
                getMainExecutor(),
                new OutcomeReceiver<CreateCredentialResponse, CreateCredentialException>() {
                    @Override
                    public void onResult(CreateCredentialResponse r) {
                        Log.d(GetActivity.TAG, "created " + r.getData().getString(
                                "androidx.credentials.BUNDLE_KEY_REGISTRATION_RESPONSE_JSON"));
                        finish();
                    }

                    @Override
                    public void onError(CreateCredentialException e) {
                        Log.d(GetActivity.TAG, "create error " + e.getType() + ": "
                                + e.getMessage());
                        finish();
                    }
                });
    }
}
