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
 * to this app. The chooser's own broker calls, made directly by this app, are refused. Logs
 * its own lifecycle around the chooser, and finishes once resumed after the answer.
 */
public class ChooseActivity extends Activity {
    private final Account mAda = new Account("ada", MainActivity.TYPE);
    private boolean mAnswered;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        log("ada visible before " + adaVisible());
        // The chooser's broker calls, made by the app itself as a malicious one would: the
        // broker takes them from the system alone.
        log("direct choosable " + direct(38, null) + " chosen " + direct(39, mAda)
                + " ada visible " + adaVisible());
        startActivityForResult(AccountManager.newChooseAccountIntent(null, null,
                new String[] {MainActivity.TYPE}, null, null, null, null), 7);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        log("picked " + resultCode + " " + (data != null
                ? data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) : null)
                + " ada visible " + adaVisible());
        mAnswered = true;
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        log("restart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        log("start");
    }

    @Override
    protected void onResume() {
        super.onResume();
        log("resume");
        if (mAnswered) {
            finish();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        log("pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        log("stop");
    }

    private boolean adaVisible() {
        return Arrays.asList(AccountManager.get(this).getAccountsByType(MainActivity.TYPE))
                .contains(mAda);
    }

    /** Calls droiduin-system's activity manager directly (reflection): the reply's int. */
    private int direct(int code, Account a) {
        android.os.Parcel p = android.os.Parcel.obtain();
        try {
            p.writeString(getPackageName());
            if (a != null) {
                p.writeString(a.name);
                p.writeString(a.type);
            }
            android.os.Parcel reply = (android.os.Parcel) Class.forName("droiduin.app.AmClient")
                    .getMethod("call", int.class, android.os.Parcel.class)
                    .invoke(null, code, p);
            try {
                return reply.readInt();
            } finally {
                reply.recycle();
            }
        } catch (ReflectiveOperationException e) {
            return -100;
        } finally {
            p.recycle();
        }
    }

    private static void log(String s) {
        Log.d("AccountsClient", s);
    }
}
