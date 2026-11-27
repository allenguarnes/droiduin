package com.example.accounts.auth;

import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * microG's AskPackageOverrideActivity (not exported, in the ":ui" process, reached through
 * RedirectActivity): the user allows after a moment, the grant is stored in the account's
 * user data, and the request is answered both ways microG does: the authenticator response
 * (with the token) and the activity result.
 */
public class ConsentActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Handler(Looper.getMainLooper()).postDelayed(this::allow, 1000);
    }

    private void allow() {
        Intent in = getIntent();
        AccountAuthenticatorResponse response =
                in.getParcelableExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        Account account = new Account(in.getStringExtra(AccountManager.KEY_ACCOUNT_NAME),
                Authenticator.TYPE);
        String tokenType = in.getStringExtra(AccountManager.KEY_AUTHTOKEN);
        AccountManager.get(this).setUserData(account, Authenticator.grantKey(tokenType), "1");
        Log.d("AccountsAuth", "ConsentActivity allowed " + tokenType);
        Bundle result = new Bundle();
        result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
        result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
        result.putString(AccountManager.KEY_AUTHTOKEN, Authenticator.consentToken(tokenType));
        if (response != null) {
            response.onResult(result);
        }
        setResult(RESULT_OK, new Intent().putExtra("retry", true));
        finish();
    }
}
