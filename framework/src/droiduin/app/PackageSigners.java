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
        try {
            return Arrays.equals(MessageDigest.getInstance("SHA-256").digest(der), certificate);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
