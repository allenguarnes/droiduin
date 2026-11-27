package com.example.accounts.auth;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Answers with what the system told it: tokens name the call count and the caller's uid,
 * package and pid (KEY_CALLER_UID, KEY_ANDROID_PACKAGE_NAME, KEY_CALLER_PID); adding an
 * account goes through AuthActivity (KEY_INTENT), as real authenticators do, and so does a
 * token of type "interactive" (the user must sign in again).
 */
final class Authenticator extends AbstractAccountAuthenticator {
    static final String TYPE = "com.example.accounts";
    private static int sTokens;
    private final Context mContext;

    Authenticator(Context context) {
        super(context);
        mContext = context;
    }

    @Override
    public Bundle addAccount(AccountAuthenticatorResponse response, String accountType,
            String authTokenType, String[] requiredFeatures, Bundle options) {
        int uid = options.getInt(AccountManager.KEY_CALLER_UID);
        Log.d("AccountsAuth", "addAccount " + accountType + " from "
                + mContext.getPackageManager().getNameForUid(uid));
        Intent intent = new Intent(mContext, AuthActivity.class)
                .putExtras(options)
                .putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, response)
                .putExtra("callerUid", uid);
        Bundle b = new Bundle();
        b.putParcelable(AccountManager.KEY_INTENT, intent);
        return b;
    }

    @Override
    public Bundle getAuthToken(AccountAuthenticatorResponse response, Account account,
            String authTokenType, Bundle options) {
        if ("interactive".equals(authTokenType)) {
            Bundle b = new Bundle();
            b.putParcelable(AccountManager.KEY_INTENT, new Intent(mContext, AuthActivity.class)
                    .putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, response));
            return b;
        }
        int n;
        synchronized (Authenticator.class) {
            n = ++sTokens;
        }
        Bundle b = new Bundle();
        b.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
        b.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
        b.putString(AccountManager.KEY_AUTHTOKEN, "tok" + n + ":"
                + options.getInt(AccountManager.KEY_CALLER_UID) + ":"
                + options.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME) + ":"
                + options.getInt(AccountManager.KEY_CALLER_PID));
        return b;
    }

    @Override
    public Bundle hasFeatures(AccountAuthenticatorResponse response, Account account,
            String[] features) {
        boolean all = true;
        for (String f : features) {
            all &= "f1".equals(f);
        }
        Bundle b = new Bundle();
        b.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, all);
        return b;
    }

    @Override
    public Bundle editProperties(AccountAuthenticatorResponse response, String accountType) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Bundle confirmCredentials(AccountAuthenticatorResponse response, Account account,
            Bundle options) {
        return null;
    }

    @Override
    public String getAuthTokenLabel(String authTokenType) {
        return authTokenType;
    }

    @Override
    public Bundle updateCredentials(AccountAuthenticatorResponse response, Account account,
            String authTokenType, Bundle options) {
        throw new UnsupportedOperationException();
    }
}
