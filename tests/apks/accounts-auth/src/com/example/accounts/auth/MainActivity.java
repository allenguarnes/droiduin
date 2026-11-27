package com.example.accounts.auth;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.lang.reflect.Field;
import java.security.KeyStore;
import java.util.Map;

/**
 * Setup: the owner adds ada explicitly, with a password, user data and a cached token, then
 * carol through its own authenticator from this activity (AuthActivity, in another process),
 * then starts ConsentActivity (in another process too) for its result.
 * First, the reflection microG's DroidGuard does (Android has no module encapsulation): a
 * private field of a core class (the AndroidKeyStore {@code KeyStore}'s {@code keyStoreSpi}),
 * and an entry put in the hidden {@code ServiceManager.sCache}, which getService then answers.
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        log("reflection keyStoreSpi " + keyStoreSpi() + " sCache " + serviceCache());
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
                + am.getAccountVisibility(ada, "com.example.accounts.client") + " listed for client "
                + am.getAccountsByTypeForPackage(Authenticator.TYPE,
                        "com.example.accounts.client").length);
        Bundle options = new Bundle();
        options.putString("name", "carol");
        am.addAccount(Authenticator.TYPE, null, null, options, this, future -> {
            try {
                log("in-app added " + future.getResult().getString(AccountManager.KEY_ACCOUNT_NAME)
                        + " accounts " + am.getAccountsByType(Authenticator.TYPE).length);
            } catch (Exception e) {
                log("in-app add failed " + e);
            }
            startActivityForResult(new android.content.Intent(this, ConsentActivity.class)
                    .putExtra(AccountManager.KEY_ACCOUNT_NAME, "ada")
                    .putExtra(AccountManager.KEY_AUTHTOKEN, "consent-in-app"), 3);
        }, null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        log("in-app consent " + requestCode + " result " + resultCode + " retry "
                + (data != null && data.getBooleanExtra("retry", false)));
        finish();
    }

    private static String keyStoreSpi() {
        try {
            Field f = KeyStore.class.getDeclaredField("keyStoreSpi");
            f.setAccessible(true);
            return String.valueOf(f.get(KeyStore.getInstance("AndroidKeyStore")) != null);
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    @SuppressWarnings("unchecked")
    private static String serviceCache() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Field f = sm.getDeclaredField("sCache");
            f.setAccessible(true);
            android.os.IBinder proxy = new android.os.Binder();
            ((Map<String, android.os.IBinder>) f.get(null)).put("accounts.test", proxy);
            Object got = sm.getDeclaredMethod("getService", String.class).invoke(null, "accounts.test");
            return String.valueOf(got == proxy);
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static void log(String s) {
        Log.d("AccountsAuth", s);
    }
}
