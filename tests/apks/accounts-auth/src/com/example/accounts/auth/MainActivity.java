package com.example.accounts.auth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/**
 * Setup: the owner adds ada explicitly, with a password, user data and a cached token, then
 * carol through its own authenticator from this activity (AuthActivity, in another process).
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AccountManager am = AccountManager.get(this);
        Account ada = new Account("ada", Authenticator.TYPE);
        Bundle data = new Bundle();
        data.putString("k", "v");
        boolean added = am.addAccountExplicitly(ada, "secret", data);
        boolean again = am.addAccountExplicitly(ada, "other", null);
        boolean foreign = am.addAccountExplicitly(new Account("eve", "com.example.other"), null,
                null);
        am.setAuthToken(ada, "scope", "cached-ada");
        log("added " + added + " again " + again + " foreign type " + foreign);
        log("password " + am.getPassword(ada) + " data " + am.getUserData(ada, "k")
                + " token " + am.peekAuthToken(ada, "scope"));
        String types = "";
        for (android.accounts.AuthenticatorDescription d : am.getAuthenticatorTypes()) {
            if (d.type.equals(Authenticator.TYPE)) {
                types = d.packageName + " custom " + d.customTokens + " label " + (d.labelId != 0);
            }
        }
        log("authenticator " + types);
        log("accounts " + am.getAccountsByType(Authenticator.TYPE).length + " visibility client "
                + am.getAccountVisibility(ada, "com.example.accounts.client"));
        Bundle options = new Bundle();
        options.putString("name", "carol");
        am.addAccount(Authenticator.TYPE, null, null, options, this, future -> {
            try {
                log("in-app added " + future.getResult().getString(AccountManager.KEY_ACCOUNT_NAME)
                        + " accounts " + am.getAccountsByType(Authenticator.TYPE).length);
            } catch (Exception e) {
                log("in-app add failed " + e);
            }
            finish();
        }, null);
    }

    private static void log(String s) {
        Log.d("AccountsAuth", s);
    }
}
