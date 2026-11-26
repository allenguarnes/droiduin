package com.example.accounts.auth;

import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/**
 * The "sign-in screen" (its own process): adds the account named in the request's options
 * (bob by default, visible to the client), and answers the request.
 */
public class AuthActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AccountAuthenticatorResponse response =
                getIntent().getParcelableExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE);
        AccountManager am = AccountManager.get(this);
        String name = getIntent().getStringExtra("name");
        Account bob = new Account(name != null ? name : "bob", Authenticator.TYPE);
        boolean added = am.addAccountExplicitly(bob, "pw", null);
        if (name == null) {
            am.setAccountVisibility(bob, "com.example.accounts.client",
                    AccountManager.VISIBILITY_VISIBLE);
        }
        Log.d("AccountsAuth", "AuthActivity added " + added + " response " + (response != null));
        Bundle result = new Bundle();
        result.putString(AccountManager.KEY_ACCOUNT_NAME, bob.name);
        result.putString(AccountManager.KEY_ACCOUNT_TYPE, bob.type);
        result.putInt("callerUid", getIntent().getIntExtra("callerUid", -1));
        if (response != null) {
            response.onResult(result);
        }
        finish();
    }
}
