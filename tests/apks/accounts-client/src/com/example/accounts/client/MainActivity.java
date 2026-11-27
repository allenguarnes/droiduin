package com.example.accounts.client;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.OnAccountsUpdateListener;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Uses com.example.accounts.auth's accounts: what it may not see or touch, adding one through
 * the authenticator's activity, tokens with the caller identity the system gave the
 * authenticator, the token cache, a token the user must grant first (as microG asks for
 * Aurora Store's), features, and change notices ({@link ChooseActivity}: the account chooser).
 */
public class MainActivity extends Activity {
    static final String TYPE = "com.example.accounts";
    private volatile int mBroadcasts;
    private volatile boolean mHeardBob;
    /** The consent activity's result code, once it came. */
    private final java.util.concurrent.ArrayBlockingQueue<Integer> mConsent =
            new java.util.concurrent.ArrayBlockingQueue<>(1);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mBroadcasts++;
            }
        }, new IntentFilter(AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION),
                Context.RECEIVER_EXPORTED);
        AccountManager.get(this).addOnAccountsUpdatedListener(new OnAccountsUpdateListener() {
            @Override
            public void onAccountsUpdated(Account[] accounts) {
                if (!mHeardBob && Arrays.asList(accounts).contains(new Account("bob", TYPE))) {
                    mHeardBob = true;
                }
            }
        }, null, false);
        Thread t = new Thread(this::steps, "steps");
        t.start();
    }

    private void steps() {
        AccountManager am = AccountManager.get(this);
        Account ada = new Account("ada", TYPE);
        Account bob = new Account("bob", TYPE);
        try {
            log("visible before " + am.getAccountsByType(TYPE).length + " all "
                    + am.getAccounts().length);
            try {
                am.getPassword(ada);
                log("password read");
            } catch (SecurityException e) {
                log("password denied");
            }
            try {
                am.removeAccountExplicitly(ada);
                log("removed");
            } catch (SecurityException e) {
                log("remove denied");
            }
            Bundle added = am.addAccount(TYPE, "scope", null, null, this, null, null)
                    .getResult(30, TimeUnit.SECONDS);
            log("added " + added.getString(AccountManager.KEY_ACCOUNT_NAME) + " "
                    + added.getString(AccountManager.KEY_ACCOUNT_TYPE) + " caller uid mine "
                    + (added.getInt("callerUid") == Process.myUid()));
            log("visible after " + Arrays.toString(am.getAccountsByType(TYPE)) + " listed for auth "
                    + am.getAccountsByTypeForPackage(TYPE, "com.example.accounts.auth").length);
            Bundle forged = new Bundle();
            forged.putInt(AccountManager.KEY_CALLER_UID, 4242);
            forged.putString(AccountManager.KEY_ANDROID_PACKAGE_NAME, "com.example.forged");
            String t1 = am.getAuthToken(bob, "scope", forged, this, null, null)
                    .getResult(30, TimeUnit.SECONDS).getString(AccountManager.KEY_AUTHTOKEN);
            String[] f = t1.split(":");
            log("token " + f[0] + " uid mine " + (Integer.parseInt(f[1]) == Process.myUid())
                    + " package " + f[2] + " pid set " + (Integer.parseInt(f[3]) > 0));
            String t2 = am.blockingGetAuthToken(bob, "scope", true);
            log("token cached " + t1.equals(t2));
            am.invalidateAuthToken(TYPE, t1);
            String t3 = am.blockingGetAuthToken(bob, "scope", true);
            log("token after invalidate " + t3.split(":")[0]);
            // The user must sign in: without an activity the intent comes back and nothing
            // opens; with notifyAuthFailure the user gets a notification too.
            Bundle quiet = am.getAuthToken(bob, "interactive", null, (android.app.Activity) null,
                    null, null).getResult(30, TimeUnit.SECONDS);
            Bundle notify = am.getAuthToken(bob, "interactive", null, true, null, null)
                    .getResult(30, TimeUnit.SECONDS);
            log("interactive intent " + (quiet.getParcelable(AccountManager.KEY_INTENT) != null)
                    + " token " + quiet.getString(AccountManager.KEY_AUTHTOKEN)
                    + " notifying intent "
                    + (notify.getParcelable(AccountManager.KEY_INTENT) != null));
            log("features f1 " + am.hasFeatures(bob, new String[] {"f1"}, null, null).getResult()
                    + " by f2 " + am.getAccountsByTypeAndFeatures(TYPE, new String[] {"f2"}, null,
                            null).getResult().length);
            consent(am, bob);
            try {
                am.removeAccount(bob, null, null, null);
                log("removeAccount allowed");
            } catch (SecurityException e) {
                log("removeAccount denied");
            }
            Thread.sleep(500);
            log("heard bob " + mHeardBob + " broadcasts " + (mBroadcasts > 0));
        } catch (Exception e) {
            Log.e("AccountsClient", "failed", e);
            log("failed " + e);
        }
        runOnUiThread(this::finish);
    }

    /**
     * A token the user must grant first. As Aurora Store asks microG: without an activity, the
     * intent comes back; this app starts it for its result and asks again once the user
     * answered. Then with an activity: the authenticator's consent activity answers the
     * request itself, the first time.
     */
    private void consent(AccountManager am, Account bob) throws Exception {
        Bundle first = am.getAuthToken(bob, "consent-retry", null, false, null, null)
                .getResult(30, TimeUnit.SECONDS);
        Intent ask = first.getParcelable(AccountManager.KEY_INTENT);
        runOnUiThread(() -> startActivityForResult(ask, 9));
        Integer code = mConsent.poll(30, TimeUnit.SECONDS);
        Bundle retry = am.getAuthToken(bob, "consent-retry", null, false, null, null)
                .getResult(30, TimeUnit.SECONDS);
        log("consent intent " + (ask != null) + " result " + code + " retry token "
                + retry.getString(AccountManager.KEY_AUTHTOKEN));
        Bundle direct = am.getAuthToken(bob, "consent-activity", null, this, null, null)
                .getResult(30, TimeUnit.SECONDS);
        log("consent with activity token " + direct.getString(AccountManager.KEY_AUTHTOKEN)
                + " intent " + (direct.getParcelable(AccountManager.KEY_INTENT) != null));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == 9) {
            mConsent.offer(resultCode);
        }
    }

    private static void log(String s) {
        Log.d("AccountsClient", s);
    }
}
