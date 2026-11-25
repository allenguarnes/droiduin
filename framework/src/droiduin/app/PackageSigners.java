package droiduin.app;

import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * A package's signer certificates as {@code droiduin install} stored them beside the APK, in
 * {@code signatures}: a {@code scheme <n>} line, {@code signer <hex DER>} lines and, after a
 * v3 key rotation, {@code history <hex DER>} lines (original first). Nothing was verified;
 * the installed APK is trusted. An APK run in place (never installed) or unsigned has none:
 * {@link #scheme} is 0 and the lists are empty. An APK file's ({@link #ofArchive}) are read
 * from it in the same format.
 *
 * <p>microG's signature rule ({@link #microg}): its packages present Google's certificate,
 * as on a ROM with signature spoofing, but only when Droiduin Hub installed them.
 */
final class PackageSigners {
    private static final String TAG = "PackageManager";

    final int scheme;
    final Signature[] signers;
    /** The lineage, original first; empty without a rotation. */
    final Signature[] history;

    private PackageSigners(int scheme, Signature[] signers, Signature[] history) {
        this.scheme = scheme;
        this.signers = signers;
        this.history = history;
    }

    /** Reads the store beside {@code apkPath}. */
    static PackageSigners read(String packageName, String apkPath) {
        File file = new File(new File(apkPath).getParentFile(), "signatures");
        try {
            return parse(Files.readAllLines(file.toPath()));
        } catch (IOException | IllegalArgumentException e) {
            Log.w(TAG, packageName + ": no signer certificates (" + file
                    + "; APKs run in place and unsigned ones have none): " + e);
            return parse(java.util.List.of());
        }
    }

    /** The signers of APK file {@code path}, read from its signing block or v1 signature. */
    static PackageSigners ofArchive(String path) {
        String text = InstalledPackages.signers(path);
        try {
            return parse(text != null ? java.util.List.of(text.split("\n"))
                    : java.util.List.of());
        } catch (IllegalArgumentException e) {
            Log.w(TAG, path + ": unreadable signer certificates: " + e);
            return parse(java.util.List.of());
        }
    }

    /** The permission a package requests to present the certificate of its meta-data. */
    static final String FAKE_PACKAGE_SIGNATURE = "android.permission.FAKE_PACKAGE_SIGNATURE";
    /** SHA-1 of Google's certificate: the only one {@link #microg} presents. */
    private static final String GOOGLE_CERT_SHA1 = "38918a453d07199354f8b19af05ec6562ced5788";

    /**
     * The signers every caller (microG itself too) sees for installed package
     * {@code packageName} with manifest {@code res}: Google's certificate, from the
     * package's {@code fake-signature} meta-data, when all of these hold, else these
     * signers. It is microG's GmsCore or Companion (com.google.android.gms,
     * com.android.vending) that Droiduin Hub's Components page installed (the installer
     * recorded at install); its one signer is microG's pinned certificate (the install
     * checked it too); it requests {@code FAKE_PACKAGE_SIGNATURE}; and the meta-data is
     * Google's certificate.
     */
    PackageSigners microg(String packageName, android.content.res.Resources res) {
        if (signers.length != 1 || history.length != 0 || res == null) {
            return this;
        }
        String pin = InstalledPackages.microgCertPin(packageName);
        if (pin == null || !pin.equals(hex(digest("SHA-256", signers[0].toByteArray())))
                || !ManifestInfo.requestedPermissions(res).contains(FAKE_PACKAGE_SIGNATURE)) {
            return this;
        }
        android.os.Bundle meta = ManifestInfo.applicationMetaData(res);
        Object fake = meta != null ? meta.get("fake-signature") : null;
        Signature google;
        try {
            google = new Signature(String.valueOf(fake));
        } catch (IllegalArgumentException e) {
            Log.w(TAG, packageName + ": unreadable fake-signature: " + e);
            return this;
        }
        if (fake == null || !GOOGLE_CERT_SHA1.equals(hex(digest("SHA-1", google.toByteArray())))) {
            Log.w(TAG, packageName + ": fake-signature is not Google's certificate");
            return this;
        }
        Log.i(TAG, packageName + ": presenting Google's certificate (microG)");
        return new PackageSigners(scheme, new Signature[] {google}, new Signature[0]);
    }

    private static byte[] digest(String algorithm, byte[] data) {
        try {
            return MessageDigest.getInstance(algorithm).digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return out.toString();
    }

    /** The store's lines. */
    private static PackageSigners parse(java.util.List<String> lines) {
        int scheme = 0;
        ArrayList<Signature> signers = new ArrayList<>();
        ArrayList<Signature> history = new ArrayList<>();
        for (String line : lines) {
            int space = line.indexOf(' ');
            String kind = space < 0 ? line : line.substring(0, space);
            String value = line.substring(space + 1);
            switch (kind) {
                case "scheme" -> scheme = Integer.parseInt(value);
                case "signer" -> signers.add(new Signature(value));
                case "history" -> history.add(new Signature(value));
                default -> { }
            }
        }
        return new PackageSigners(scheme, signers.toArray(new Signature[0]),
                history.toArray(new Signature[0]));
    }

    /**
     * {@code PackageInfo.signatures} as AOSP fills it: the original certificate after a
     * rotation, else the signers.
     */
    Signature[] signatures() {
        return history.length > 0 ? new Signature[] {history[0]} : signers.clone();
    }

    SigningInfo signingInfo() {
        return new SigningInfo(scheme, Arrays.asList(signers), null, Arrays.asList(history));
    }

    /**
     * AOSP {@code SigningDetails.hasCertificate}: a past certificate of the lineage, or the
     * only signer. {@code type} is {@link PackageManager#CERT_INPUT_RAW_X509} or
     * {@link PackageManager#CERT_INPUT_SHA256}.
     */
    boolean hasCertificate(byte[] certificate, int type) {
        if (type != PackageManager.CERT_INPUT_RAW_X509
                && type != PackageManager.CERT_INPUT_SHA256) {
            throw new IllegalArgumentException("Unknown cert input type " + type);
        }
        for (int i = 0; i < history.length - 1; i++) {
            if (matches(history[i], certificate, type)) {
                return true;
            }
        }
        return signers.length == 1 && matches(signers[0], certificate, type);
    }

    private static boolean matches(Signature s, byte[] certificate, int type) {
        byte[] der = s.toByteArray();
        if (type == PackageManager.CERT_INPUT_RAW_X509) {
            return Arrays.equals(der, certificate);
        }
        return Arrays.equals(digest("SHA-256", der), certificate);
    }
}
