package com.example.signin;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/**
 * First checks for Google Play services as Google's client library does
 * (GoogleApiAvailability: the package is visible, enabled, recent enough and signed with
 * Google's certificate, through microG's spoofing), from an app with no {@code <queries>}, as
 * Instagram: microG's packages are force-queryable system packages. Then adds a Google account through microG's authenticator as Settings would: addAccount for
 * com.google from this activity, which starts microG's LoginActivity (its own process). The
 * options carry an OAuth token as a finished web sign-in would (microG passes them to
 * LoginActivity), so LoginActivity exchanges it with the (fake) auth server without a
 * WebView.
 */
public class MainActivity extends Activity {
    private static final String TAG = "SignIn";
    /** SHA-256 of Google's certificate. */
    private static final String GOOGLE_SHA256 =
            "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83";
    /** The client library version an app built with it requires (12.4.51). */
    private static final long REQUIRED_VERSION = 12451000;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(() -> {
            checkPlayServices();
            signIn();
        }, "sign-in").start();
    }

    private void checkPlayServices() {
        PackageManager pm = getPackageManager();
        for (String pkg : new String[] {"com.google.android.gms", "com.android.vending"}) {
            try {
                PackageInfo info = pm.getPackageInfo(pkg,
                        PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
                boolean google = info.signatures != null && info.signatures.length == 1
                        && GOOGLE_SHA256.equals(sha256(info.signatures[0].toByteArray()))
                        && pm.hasSigningCertificate(pkg, hex(GOOGLE_SHA256),
                                PackageManager.CERT_INPUT_SHA256);
                Log.d(TAG, pkg + " recent=" + (info.getLongVersionCode() >= REQUIRED_VERSION)
                        + " enabled=" + info.applicationInfo.enabled + " google=" + google);
            } catch (Exception e) {
                Log.d(TAG, pkg + " " + e);
            }
        }
    }

    private void signIn() {
        AccountManager am = AccountManager.get(this);
        try {
            Bundle options = new Bundle();
            options.putString("masterToken", "droiduin-fake-oauth");
            long start = System.nanoTime();
            Bundle result = am.addAccount("com.google", null, null, options, this, null, null)
                    .getResult(120, TimeUnit.SECONDS);
            Log.i(TAG, "signed in in " + (System.nanoTime() - start) / 1000000 + " ms");
            Log.d(TAG, "added " + result.getString(AccountManager.KEY_ACCOUNT_NAME) + " "
                    + result.getString(AccountManager.KEY_ACCOUNT_TYPE));
            Account[] accounts = am.getAccountsByType("com.google");
            Log.d(TAG, "visible " + accounts.length);
        } catch (Exception e) {
            Log.d(TAG, "failed " + e);
        }
        runOnUiThread(this::finish);
    }

    private static String sha256(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
            out.append(String.format("%02x", b & 0xff));
        }
        return out.toString();
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
