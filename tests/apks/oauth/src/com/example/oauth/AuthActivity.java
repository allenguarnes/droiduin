package com.example.oauth;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/**
 * AppAuth's AuthorizationManagementActivity (singleTask): its first resume opens the sign-in
 * page in the browser as a Custom Tabs intent (a session extra, the browser's package); the
 * redirect comes back through {@link RedirectActivity} as a new intent, and the next resume
 * takes its code, or counts the sign-in as cancelled without one.
 */
public class AuthActivity extends Activity {
    private static final String STATE = "s7a7e";
    private Intent mAuthIntent;
    private boolean mStarted;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri page = Uri.parse(getIntent().getStringExtra("auth")).buildUpon()
                .appendQueryParameter("redirect_uri", "com.example.oauth:/oauth2redirect")
                .appendQueryParameter("state", STATE)
                .build();
        mAuthIntent = new Intent(Intent.ACTION_VIEW, page)
                .setPackage(getIntent().getStringExtra("browser"));
        Bundle session = new Bundle();
        session.putBinder("android.support.customtabs.extra.SESSION", null);
        mAuthIntent.putExtras(session);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Log.d(MainActivity.TAG, "auth new intent " + intent.getData());
        setIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mStarted) {
            startActivity(mAuthIntent);
            mStarted = true;
            Log.d(MainActivity.TAG, "sign-in page opened");
            return;
        }
        Uri data = getIntent().getData();
        if (data == null) {
            Log.d(MainActivity.TAG, "sign-in cancelled");
        } else {
            Log.d(MainActivity.TAG, "code=" + data.getQueryParameter("code")
                    + " state=" + (STATE.equals(data.getQueryParameter("state")) ? "ok" : "bad"));
        }
        finish();
    }
}
