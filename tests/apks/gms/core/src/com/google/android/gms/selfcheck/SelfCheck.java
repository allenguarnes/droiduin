package com.google.android.gms.selfcheck;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

import java.security.MessageDigest;

/** What the stand-in GmsCore sees of its own signature, as microG checks it. */
public class SelfCheck extends Activity {
    private static final String GOOGLE_SHA256 =
            "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            PackageManager pm = getPackageManager();
            PackageInfo info = pm.getPackageInfo(getPackageName(),
                    PackageManager.GET_SIGNATURES);
            byte[] google = hex(GOOGLE_SHA256);
            Log.d("GmsSelf", "self signer=" + (info.signatures.length == 1
                    && GOOGLE_SHA256.equals(sha256(info.signatures[0].toByteArray()))
                    ? "google" : "other")
                    + " byName=" + pm.hasSigningCertificate(getPackageName(), google,
                            PackageManager.CERT_INPUT_SHA256)
                    + " byUid=" + pm.hasSigningCertificate(android.os.Process.myUid(), google,
                            PackageManager.CERT_INPUT_SHA256));
        } catch (Exception e) {
            Log.e("GmsSelf", "failed", e);
        }
        finish();
    }

    static String sha256(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
