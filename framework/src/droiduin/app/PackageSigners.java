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
 * the installed APK is trusted. An APK run in place (never installed) has no store: its
 * signers are read from the APK ({@link #ofArchive}, the same format). An unsigned APK has
 * none: {@link #scheme} is 0 and the lists are empty.
 *
 * <p>The component signature rule ({@link #component}): a package Droiduin installed as a
 * component may present Google's certificate, as on a ROM with signature spoofing. For
 * microG's packages the rule is what it has always been — only with microG's real (pinned)
 * signer; any other component (the Play Integrity component) needs only the manifest's
 * permission and meta-data.
 */
final class PackageSigners {
    private static final String TAG = "PackageManager";

    final int scheme;
    final Signature[] signers;
    /** The lineage, original first; empty without a rotation. */
    final Signature[] history;

    /**
     * The platform's certificate (package {@code android}): self-signed and fixed, made for
     * Droiduin, since apps only compare it (androidx.media's caller checks match callers
     * against it). It signs nothing.
     */
    private static final String PLATFORM_CERTIFICATE =
              "3082034d30820235a003020102020101300d06092a864886f70d01010b0500304f310b3009060355"
            + "0406130255533111300f060355040a0c0844726f696475696e3111300f060355040b0c0844726f69"
            + "6475696e311a301806035504030c1144726f696475696e20506c6174666f726d3020170d32363131"
            + "32353233323634375a180f32313236313130313233323634375a304f310b30090603550406130255"
            + "533111300f060355040a0c0844726f696475696e3111300f060355040b0c0844726f696475696e31"
            + "1a301806035504030c1144726f696475696e20506c6174666f726d30820122300d06092a864886f7"
            + "0d01010105000382010f003082010a0282010100dbdee5e1f9ef6637abfefebf80dddbbbc3d4272c"
            + "1d5c00260398598597d4c12c5e1f65747265a70b80f00dd5c89cfc102c7aa4b5c1e39254edc9432d"
            + "7f41670573d17676e93f4578aaf32527a611d30ce604a1592d2c12f439c5cabd5019868be81bbcea"
            + "21bb2a5a785e23c222dcf0b21bc38623143ef2ec02e74d8c37f565dfdda0b0110afe4ea2777d8ce9"
            + "70cdf33ea4616ebd84985b637ac496cb767cd88c80774d21798e0899cb193a541f728e8fbc7bd0f5"
            + "f356dce0a23236ba19f3842416e72d4a10077714d24cafadc0e7d62af5a850d8974a272374659f76"
            + "865c49bdbfb90cce40abce8975ad271c3d085306ab93b75677615158f2f9ffaa1340725502030100"
            + "01a3323030301d0603551d0e0416041471c2de85bfbc0276ee7fb3c7443ddcb1dbbb2ef2300f0603"
            + "551d130101ff040530030101ff300d06092a864886f70d01010b050003820101005a923af7e10822"
            + "134057e6181f9b25df1f1561944266b2f50874974251a9c0ff9e755926a778de63687726d7202c3f"
            + "6e9c778a55748291da6829fdcf727d60690b8e237c806e3b3d8e17dc6015a9eac955585c209269cf"
            + "14ec9ef4d23f195b09b97a3de8a47503395c935c68fcfbb19abc2229ebcb59daf4cf624e7424dd9f"
            + "a64dd034fe409c8ffc21eb85ecf0ad62d26e7688e7582c0a488e60482ec9916f66c7e4bd1d490228"
            + "874ddaa3bc40058b62377332d7d5a862c98f1ae7e426a5a116de22d8f8bc117e7cc85ad9d3b5ad57"
            + "9fc953601ea6ccc2764999733c9774267074999a713b0d9e3f14d8fbbb0aae33994e09faa8b9274a"
            + "61ee74d03476c2329f";

    private PackageSigners(int scheme, Signature[] signers, Signature[] history) {
        this.scheme = scheme;
        this.signers = signers;
        this.history = history;
    }

    /**
     * Reads the store beside {@code apkPath}; without one (an APK run in place), the APK's
     * own signers, as Android always has a package's (apps check them at startup: Breezy
     * Weather's {@code onCreate} reads {@code getSigningCertificateHistory}).
     */
    static PackageSigners read(String packageName, String apkPath) {
        File file = new File(new File(apkPath).getParentFile(), "signatures");
        try {
            return parse(Files.readAllLines(file.toPath()));
        } catch (java.nio.file.NoSuchFileException e) {
            return ofArchive(apkPath);
        } catch (IOException | IllegalArgumentException e) {
            Log.w(TAG, packageName + ": unreadable signer certificates (" + file + "): " + e);
            return parse(java.util.List.of());
        }
    }

    /** The signers of the platform package {@code android}: its fixed certificate (v2). */
    static PackageSigners platform() {
        return new PackageSigners(2, new Signature[] {new Signature(PLATFORM_CERTIFICATE)},
                new Signature[0]);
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
    /** SHA-1 of Google's certificate: the only one {@link #component} presents. */
    private static final String GOOGLE_CERT_SHA1 = "38918a453d07199354f8b19af05ec6562ced5788";

    /**
     * The signers every caller (microG itself too) sees for installed package
     * {@code packageName} with manifest {@code res}: Google's certificate, from the
     * package's {@code fake-signature} meta-data, when all of these hold, else these
     * signers. Droiduin installed the package as a component (the installer recorded at
     * install); it is one of microG's packages only with its pinned certificate (the install
     * checked it too; any other component's own certificate is good enough); it requests
     * {@code FAKE_PACKAGE_SIGNATURE}; and the meta-data is Google's certificate.
     */
    PackageSigners component(String packageName, android.content.res.Resources res) {
        if (signers.length != 1 || history.length != 0 || res == null
                || !InstalledPackages.installedByComponent(packageName)) {
            return this;
        }
        String pin = InstalledPackages.microgCertPin(packageName);
        if (pin != null && !pin.equals(hex(digest("SHA-256", signers[0].toByteArray())))) {
            return this;
        }
        if (!ManifestInfo.requestedPermissions(res).contains(FAKE_PACKAGE_SIGNATURE)) {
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
        Log.i(TAG, packageName + ": presenting Google's certificate (component)");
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

    /**
     * AOSP {@code ComputerEngine.checkSignaturesInternal}: the {@code PackageManager.SIGNATURE_*}
     * comparison of these signers with {@code other}'s. The same signer sets match; when
     * either package rotated its key, so do their {@link #signatures} (the oldest certificate
     * of a lineage), for callers that predate key rotation.
     */
    int compare(PackageSigners other) {
        if (signers.length == 0 || other.signers.length == 0) {
            return signers.length == 0 && other.signers.length == 0
                    ? PackageManager.SIGNATURE_NEITHER_SIGNED
                    : signers.length == 0 ? PackageManager.SIGNATURE_FIRST_NOT_SIGNED
                    : PackageManager.SIGNATURE_SECOND_NOT_SIGNED;
        }
        return sameSet(signers, other.signers) || sameSet(signatures(), other.signatures())
                ? PackageManager.SIGNATURE_MATCH : PackageManager.SIGNATURE_NO_MATCH;
    }

    /** AOSP {@code compareSignatureArrays}: the same certificates, in any order. */
    private static boolean sameSet(Signature[] a, Signature[] b) {
        return new java.util.HashSet<>(Arrays.asList(a))
                .equals(new java.util.HashSet<>(Arrays.asList(b)));
    }

    SigningInfo signingInfo() {
        return new SigningInfo(scheme, Arrays.asList(signers), null, Arrays.asList(history));
    }

    /**
     * AOSP {@code SigningDetails.hasCertificate}: a past certificate of the lineage, or the
     * only signer. {@code type} is {@link PackageManager#CERT_INPUT_RAW_X509} or
     * {@link PackageManager#CERT_INPUT_SHA256}; any other matches nothing, as AOSP's
     * {@code ComputerEngine.hasSigningCertificate}.
     */
    boolean hasCertificate(byte[] certificate, int type) {
        if (type != PackageManager.CERT_INPUT_RAW_X509
                && type != PackageManager.CERT_INPUT_SHA256) {
            return false;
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
