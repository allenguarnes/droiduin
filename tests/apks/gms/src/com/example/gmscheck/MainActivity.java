package com.example.gmscheck;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Checks for Google Play services the way Google's client library does
 * (GoogleApiAvailability.isGooglePlayServicesAvailable: the package, signed with Google's
 * certificate, recent enough, enabled), written from its documented behavior, and what
 * PackageManager says of the package's signature and of another package asking for the same
 * spoof. Step {@code session} instead commits a package named com.google.android.gms
 * (assets/gms.apk) through PackageInstaller, which must be refused.
 */
public class MainActivity extends Activity {
    private static final String TAG = "GmsCheck";
    private static final String GMS = "com.google.android.gms";
    private static final String SPOOFER = "com.example.spoofer";
    private static final String STATUS = "com.example.gmscheck.STATUS";
    /** SHA-256 of Google's certificate. */
    private static final String GOOGLE_SHA256 =
            "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83";
    /** The client library version the check requires (12.4.51), as an app built with it. */
    private static final int REQUIRED_VERSION = 12451000;
    // ConnectionResult codes.
    private static final int SUCCESS = 0;
    private static final int SERVICE_MISSING = 1;
    private static final int SERVICE_VERSION_UPDATE_REQUIRED = 2;
    private static final int SERVICE_DISABLED = 3;
    private static final int SERVICE_INVALID = 9;

    private final BlockingQueue<Intent> mStatuses = new LinkedBlockingQueue<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                mStatuses.add(intent);
            }
        }, new IntentFilter(STATUS), Context.RECEIVER_EXPORTED);
        String step = getIntent().getStringExtra("step");
        new Thread(() -> {
            try {
                if ("session".equals(step)) {
                    session();
                } else {
                    check();
                }
            } catch (Throwable e) {
                Log.e(TAG, "failed", e);
            }
            runOnUiThread(this::finish);
        }).start();
    }

    private void check() throws Exception {
        PackageManager pm = getPackageManager();
        byte[] google = hex(GOOGLE_SHA256);
        for (String pkg : new String[] {GMS, SPOOFER}) {
            PackageInfo info;
            try {
                info = pm.getPackageInfo(pkg,
                        PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
            } catch (PackageManager.NameNotFoundException e) {
                Log.d(TAG, pkg + " missing");
                continue;
            }
            Signature[] signers = info.signingInfo.getApkContentsSigners();
            Log.d(TAG, pkg + " signatures=" + names(info.signatures)
                    + " signers=" + names(signers)
                    + " multiple=" + info.signingInfo.hasMultipleSigners()
                    + " has=" + pm.hasSigningCertificate(pkg, google,
                            PackageManager.CERT_INPUT_SHA256)
                    + " installer=" + pm.getInstallerPackageName(pkg));
        }
        Log.d(TAG, "checkSignatures " + pm.checkSignatures(GMS, SPOOFER));
        Log.d(TAG, "availability " + availability(pm));
    }

    /** GoogleApiAvailability.isGooglePlayServicesAvailable's result, as documented. */
    private static int availability(PackageManager pm) throws Exception {
        PackageInfo info;
        try {
            info = pm.getPackageInfo(GMS, PackageManager.GET_SIGNATURES);
        } catch (PackageManager.NameNotFoundException e) {
            return SERVICE_MISSING;
        }
        if (info.signatures == null || info.signatures.length != 1
                || !GOOGLE_SHA256.equals(sha256(info.signatures[0].toByteArray()))) {
            return SERVICE_INVALID;
        }
        if (info.versionCode / 1000 < REQUIRED_VERSION / 1000) {
            return SERVICE_VERSION_UPDATE_REQUIRED;
        }
        ApplicationInfo app = info.applicationInfo != null ? info.applicationInfo
                : pm.getApplicationInfo(GMS, 0);
        return app.enabled ? SUCCESS : SERVICE_DISABLED;
    }

    /** Commits assets/gms.apk through PackageInstaller. */
    private void session() throws Exception {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id);
                InputStream in = getAssets().open("gms.apk");
                OutputStream out = session.openWrite("gms.apk", 0, -1)) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            session.fsync(out);
            out.close();
            session.commit(PendingIntent.getBroadcast(this, id,
                    new Intent(STATUS).setPackage(getPackageName()),
                    PendingIntent.FLAG_MUTABLE).getIntentSender());
        }
        Intent done = mStatuses.poll(120, TimeUnit.SECONDS);
        Log.d(TAG, "session status " + done.getIntExtra(PackageInstaller.EXTRA_STATUS, 99)
                + " " + done.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }

    /** "google" or "other" per certificate. */
    private static String names(Signature[] signatures) throws Exception {
        StringBuilder out = new StringBuilder("[");
        for (Signature s : signatures != null ? signatures : new Signature[0]) {
            out.append(out.length() > 1 ? " " : "")
                    .append(GOOGLE_SHA256.equals(sha256(s.toByteArray())) ? "google" : "other");
        }
        return out.append(']').toString();
    }

    private static String sha256(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) {
            out.append(String.format("%02x", b));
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
