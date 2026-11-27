package com.example.accounts.auth;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;

/**
 * microG's UnpackingRedirectActivity (exported, in the ":ui" process): starts the PendingIntent
 * in its "target" extra (an activity of this app's that isn't exported) for its result and
 * passes that result on to whoever started this.
 */
public class RedirectActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        PendingIntent target = getIntent().getParcelableExtra("target");
        if (target == null || !getPackageName().equals(target.getCreatorPackage())) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        try {
            startIntentSenderForResult(target.getIntentSender(), 1, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException e) {
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        setResult(resultCode, data);
        finish();
    }
}
