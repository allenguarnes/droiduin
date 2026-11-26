package com.example.signin;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

import java.util.concurrent.TimeUnit;

/**
 * Adds a Google account through microG's authenticator as Settings would: addAccount for
 * com.google from this activity, which starts microG's LoginActivity (its own process). The
 * options carry an OAuth token as a finished web sign-in would (microG passes them to
 * LoginActivity), so LoginActivity exchanges it with the (fake) auth server without a
 * WebView.
 */
public class MainActivity extends Activity {
    private static final String TAG = "SignIn";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(this::signIn, "sign-in").start();
    }

    private void signIn() {
        AccountManager am = AccountManager.get(this);
        try {
            Bundle options = new Bundle();
            options.putString("masterToken", "droiduin-fake-oauth");
            long start = System.nanoTime();
            Bundle result = am.addAccount("com.google", null, null, options, this, null, null)
                    .getResult(120, TimeUnit.SECONDS);
            Log.i(TAG, "signed in in " + (System.nanoTime() - start) / 1000000 + " ms");
            Log.d(TAG, "added " + result.getString(AccountManager.KEY_ACCOUNT_NAME) + " "
                    + result.getString(AccountManager.KEY_ACCOUNT_TYPE));
            Account[] accounts = am.getAccountsByType("com.google");
            Log.d(TAG, "visible " + accounts.length);
        } catch (Exception e) {
            Log.d(TAG, "failed " + e);
        }
        runOnUiThread(this::finish);
    }
}
