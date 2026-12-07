package com.example.credentials.provider;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;

/** The vault's master password prompt: confirmed by a click. */
public class VerifyActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(KeysService.TAG, "vault verify");
        Button button = new Button(this);
        button.setText("Confirm master password");
        button.setOnClickListener(v -> {
            setResult(RESULT_OK);
            finish();
        });
        setContentView(button);
    }
}
