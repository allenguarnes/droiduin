package com.example.oauth;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/**
 * Opens the {@code url} extra as a browsable VIEW intent for no app in particular, as an
 * app opens a link it was sent, and finishes: an App Link opens in the app verified for its
 * host, any other in the browser.
 */
public class OpenActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri url = Uri.parse(getIntent().getStringExtra("url"));
        startActivity(new Intent(Intent.ACTION_VIEW, url)
                .addCategory(Intent.CATEGORY_BROWSABLE));
        Log.d(MainActivity.TAG, "opened " + url);
        finish();
    }
}
