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
 * token of type "interactive" (the user must sign in again). A token of a type starting with
 * "consent" needs the user's grant first, asked as microG asks it (AskPackageOverrideActivity):
 * the intent is RedirectActivity carrying a PendingIntent for ConsentActivity, which stores
 * the grant in the account's user data and answers.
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
        if (authTokenType.startsWith("consent")) {
            return consent(response, account, authTokenType);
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

    /** The user data key of the user's grant for {@code tokenType}. */
    static String grantKey(String tokenType) {
        return "grant." + tokenType;
    }

    /** The token of {@code tokenType} once granted. */
    static String consentToken(String tokenType) {
        return "granted-" + tokenType;
    }

    private Bundle consent(AccountAuthenticatorResponse response, Account account,
            String tokenType) {
        Bundle b = new Bundle();
        if (AccountManager.get(mContext).getUserData(account, grantKey(tokenType)) != null) {
            b.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
            b.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
            b.putString(AccountManager.KEY_AUTHTOKEN, consentToken(tokenType));
            return b;
        }
        Intent ask = new Intent(mContext, ConsentActivity.class)
                .putExtra(AccountManager.KEY_ACCOUNT_AUTHENTICATOR_RESPONSE, response)
                .putExtra(AccountManager.KEY_ACCOUNT_NAME, account.name)
                .putExtra(AccountManager.KEY_AUTHTOKEN, tokenType)
                .setData(android.net.Uri.fromParts("identifier", tokenType, null));
        android.app.PendingIntent target = android.app.PendingIntent.getActivity(mContext, 0,
                ask, android.app.PendingIntent.FLAG_ONE_SHOT
                        | android.app.PendingIntent.FLAG_CANCEL_CURRENT
                        | android.app.PendingIntent.FLAG_IMMUTABLE);
        b.putParcelable(AccountManager.KEY_INTENT, new Intent(mContext, RedirectActivity.class)
                .putExtra("target", target));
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
