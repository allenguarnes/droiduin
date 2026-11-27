package com.example.accounts.client;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.util.Arrays;

/**
 * The account chooser (newChooseAccountIntent), which the user answers: it offers ada, an
 * account of the authenticator's that this app doesn't see, and picking it makes ada visible
 * to this app.
 */
public class ChooseActivity extends Activity {
    private final Account mAda = new Account("ada", MainActivity.TYPE);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        log("ada visible before " + adaVisible());
        startActivityForResult(AccountManager.newChooseAccountIntent(null, null,
                new String[] {MainActivity.TYPE}, null, null, null, null), 7);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        log("picked " + resultCode + " " + (data != null
                ? data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) : null)
                + " ada visible " + adaVisible());
        finish();
    }

    private boolean adaVisible() {
        return Arrays.asList(AccountManager.get(this).getAccountsByType(MainActivity.TYPE))
                .contains(mAda);
    }

    private static void log(String s) {
        Log.d("AccountsClient", s);
    }
}
