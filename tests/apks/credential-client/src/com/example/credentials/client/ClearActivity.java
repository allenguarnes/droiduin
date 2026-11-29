package com.example.credentials.client;

import android.app.Activity;
import android.credentials.ClearCredentialStateException;
import android.credentials.ClearCredentialStateRequest;
import android.credentials.CredentialManager;
import android.os.Bundle;
import android.os.OutcomeReceiver;
import android.util.Log;

/** Clears the credential state (the user signed out), once. */
public class ClearActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getSystemService(CredentialManager.class).clearCredentialState(
                new ClearCredentialStateRequest(new Bundle()), null, getMainExecutor(),
                new OutcomeReceiver<Void, ClearCredentialStateException>() {
                    @Override
                    public void onResult(Void r) {
                        Log.d(GetActivity.TAG, "cleared");
                        finish();
                    }

                    @Override
                    public void onError(ClearCredentialStateException e) {
                        Log.d(GetActivity.TAG, "clear error " + e.getType());
                        finish();
                    }
                });
    }
}
