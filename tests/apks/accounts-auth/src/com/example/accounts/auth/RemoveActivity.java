package com.example.accounts.auth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** Cleanup: removes bob through the authenticator (removal allowed), ada and carol explicitly. */
public class RemoveActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final AccountManager am = AccountManager.get(this);
        am.removeAccount(new Account("bob", Authenticator.TYPE), this, future -> {
            boolean removed;
            try {
                removed = future.getResult().getBoolean(AccountManager.KEY_BOOLEAN_RESULT);
            } catch (Exception e) {
                Log.d("AccountsAuth", "removeAccount failed " + e);
                removed = false;
            }
            Log.d("AccountsAuth", "removed bob " + removed + " left "
                    + am.getAccountsByType(Authenticator.TYPE).length);
            boolean ada = am.removeAccountExplicitly(new Account("ada", Authenticator.TYPE));
            boolean carol = am.removeAccountExplicitly(new Account("carol", Authenticator.TYPE));
            Log.d("AccountsAuth", "removed ada " + ada + " carol " + carol + " left "
                    + am.getAccountsByType(Authenticator.TYPE).length);
            finish();
        }, null);
    }
}
