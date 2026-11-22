package com.example.content;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.util.Log;

import java.security.MessageDigest;
import java.util.Arrays;

/**
 * The app's own signatures (stored at install): GET_SIGNATURES, GET_SIGNING_CERTIFICATES,
 * Signature text round trips, checkSignatures and hasSigningCertificate. The certificate is
 * logged as its SHA-256, which the test compares with the test key's.
 */
final class Signatures {
    private Signatures() {}

    static void log(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            String me = context.getPackageName();
            Signature[] sigs = pm.getPackageInfo(me, PackageManager.GET_SIGNATURES).signatures;
            PackageInfo info = pm.getPackageInfo(me, PackageManager.GET_SIGNING_CERTIFICATES);
            SigningInfo si = info.signingInfo;
            byte[] der = sigs[0].toByteArray();
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(der);
            Signature copy = new Signature(sigs[0].toCharsString());
            int[] len = new int[1];
            char[] chars = sigs[0].toChars(new char[4], len);
            Log.d(MainActivity.TAG, "signatures n=" + sigs.length + " sha256=" + hex(sha)
                    + " copy=" + (copy.equals(sigs[0]) && copy.hashCode() == sigs[0].hashCode())
                    + " chars=" + (chars.length == 2 * der.length) + "," + (len[0] == der.length)
                    + " none=" + (pm.getPackageInfo(me, 0).signatures == null)
                    + " scheme=" + si.getSchemeVersion() + " multiple=" + si.hasMultipleSigners()
                    + " past=" + si.hasPastSigningCertificates()
                    + " signers=" + Arrays.equals(si.getApkContentsSigners(), sigs)
                    + " history=" + Arrays.equals(si.getSigningCertificateHistory(), sigs)
                    + " keys=" + si.getPublicKeys().size()
                    + " check=" + pm.checkSignatures(me, me) + ","
                    + pm.checkSignatures(me, "com.example.other") + ","
                    + pm.checkSignatures(android.os.Process.myUid(), android.os.Process.myUid())
                    + " has=" + pm.hasSigningCertificate(me, der, PackageManager.CERT_INPUT_RAW_X509)
                    + "," + pm.hasSigningCertificate(me, sha, PackageManager.CERT_INPUT_SHA256)
                    + "," + pm.hasSigningCertificate(me, new byte[] {1},
                            PackageManager.CERT_INPUT_RAW_X509)
                    + "," + pm.hasSigningCertificate("com.example.other", der,
                            PackageManager.CERT_INPUT_RAW_X509));
        } catch (Exception e) {
            Log.d(MainActivity.TAG, "signatures " + e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
