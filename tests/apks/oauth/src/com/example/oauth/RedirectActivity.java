package com.example.oauth;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** AppAuth's RedirectUriReceiverActivity: hands the redirect to {@link AuthActivity}. */
public class RedirectActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(MainActivity.TAG, "redirect " + getIntent().getData());
        startActivity(new Intent(this, AuthActivity.class).setData(getIntent().getData())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
}
