import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;

import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/**
 * A package's signers as PackageManager reports them (droiduin.app.PackageSigners, from the
 * install's {@code signatures} store), against AOSP's rules for a v3/v3.1 key rotation:
 * {@code signatures} is the lineage's original certificate (what microG's FIDO hashes for an
 * app's origin), {@code signingInfo} the current signer and the lineage,
 * {@code hasSigningCertificate} any certificate of the lineage, and {@code checkSignatures}
 * falls back to the original certificates.
 */
public class PackageSignersTest {
    private static final String A = "aa01", B = "bb02", C = "cc03", D = "dd04";

    public static void main(String[] args) throws Exception {
        Class<?> cls = Class.forName("droiduin.app.PackageSigners");
        Method parse = cls.getDeclaredMethod("parse", List.class);
        Method signatures = cls.getDeclaredMethod("signatures");
        Method signingInfo = cls.getDeclaredMethod("signingInfo");
        Method has = cls.getDeclaredMethod("hasCertificate", byte[].class, int.class);
        Method compare = cls.getDeclaredMethod("compare", cls);
        for (Method m : new Method[] {parse, signatures, signingInfo, has, compare}) {
            m.setAccessible(true);
        }
        // Rotated a -> b (as Threads: 5367... -> 8f38...).
        Object rotated = parse.invoke(null, List.of("scheme 3", "signer " + B, "history " + A,
                "history " + B));
        Object plain = parse.invoke(null, List.of("scheme 2", "signer " + A));
        Object other = parse.invoke(null, List.of("scheme 3", "signer " + D, "history " + C,
                "history " + D));
        Object unsigned = parse.invoke(null, List.of());

        check(Arrays.equals((Signature[]) signatures.invoke(rotated), sigs(A)),
                "signatures of a rotation: its original certificate");
        check(Arrays.equals((Signature[]) signatures.invoke(plain), sigs(A)), "signatures");
        SigningInfo si = (SigningInfo) signingInfo.invoke(rotated);
        check(si.getSchemeVersion() == 3, "scheme");
        check(Arrays.equals(si.getApkContentsSigners(), sigs(B)), "contents signers: current");
        check(Arrays.equals(si.getSigningCertificateHistory(), sigs(A, B)), "history");
        check(si.hasPastSigningCertificates() && !si.hasMultipleSigners(), "past, one signer");
        SigningInfo pi = (SigningInfo) signingInfo.invoke(plain);
        check(Arrays.equals(pi.getSigningCertificateHistory(), sigs(A))
                && !pi.hasPastSigningCertificates(), "history without a rotation");

        int raw = PackageManager.CERT_INPUT_RAW_X509, sha = PackageManager.CERT_INPUT_SHA256;
        check((boolean) has.invoke(rotated, hex(A), raw), "has the past certificate");
        check((boolean) has.invoke(rotated, hex(B), raw), "has the current certificate");
        check((boolean) has.invoke(rotated, sha256(hex(A)), sha), "has it by SHA-256");
        check(!(boolean) has.invoke(rotated, hex(C), raw), "has no other certificate");
        check(!(boolean) has.invoke(rotated, hex(A), 7), "an unknown input type matches nothing");

        check((int) compare.invoke(rotated, plain) == PackageManager.SIGNATURE_MATCH,
                "a rotation matches its original signer");
        check((int) compare.invoke(plain, rotated) == PackageManager.SIGNATURE_MATCH,
                "and the other way round");
        Object current = parse.invoke(null, List.of("scheme 2", "signer " + B));
        check((int) compare.invoke(rotated, current) == PackageManager.SIGNATURE_MATCH,
                "a rotation matches its current signer");
        check((int) compare.invoke(rotated, other) == PackageManager.SIGNATURE_NO_MATCH,
                "other lineages don't match");
        check((int) compare.invoke(unsigned, plain) == PackageManager.SIGNATURE_FIRST_NOT_SIGNED
                && (int) compare.invoke(plain, unsigned)
                        == PackageManager.SIGNATURE_SECOND_NOT_SIGNED
                && (int) compare.invoke(unsigned, unsigned)
                        == PackageManager.SIGNATURE_NEITHER_SIGNED, "unsigned");
        System.out.println("ok: PackageSigners");
    }

    private static Signature[] sigs(String... hex) {
        return Arrays.stream(hex).map(Signature::new).toArray(Signature[]::new);
    }

    private static byte[] hex(String s) {
        return new Signature(s).toByteArray();
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
