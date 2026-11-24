package droiduin.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;

import javax.security.auth.x500.X500Principal;

/**
 * The self-signed X.509 v3 certificate the Android Keystore issues for a generated key pair
 * (subject, serial and validity from its {@code KeyGenParameterSpec}), DER-encoded by hand:
 * the JDK's certificate builder is internal. Signed SHA256withRSA or SHA256withECDSA with the
 * pair's own key.
 *
 * <p>Spec: RFC 5280 section 4.1 (certificate fields), X.690 (DER).
 */
final class SelfSignedCertificate {
    private static final byte[] SHA256_WITH_RSA = oid(1, 2, 840, 113549, 1, 1, 11);
    private static final byte[] SHA256_WITH_ECDSA = oid(1, 2, 840, 10045, 4, 3, 2);
    /** UTCTime holds years 1950-2049; GeneralizedTime the rest (RFC 5280 4.1.2.5). */
    private static final DateTimeFormatter UTC_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'");
    private static final DateTimeFormatter GENERALIZED_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'");

    private SelfSignedCertificate() {
    }

    static X509Certificate create(KeyPair pair, X500Principal subject, BigInteger serial,
            Date notBefore, Date notAfter) throws GeneralSecurityException {
        boolean rsa = "RSA".equals(pair.getPublic().getAlgorithm());
        byte[] algorithm = rsa
                ? tlv(0x30, SHA256_WITH_RSA, tlv(0x05))
                : tlv(0x30, SHA256_WITH_ECDSA);
        byte[] name = subject.getEncoded();
        byte[] tbs = tlv(0x30,
                tlv(0xa0, tlv(0x02, new byte[] {2})), // version v3
                tlv(0x02, serial.toByteArray()),
                algorithm,
                name,
                tlv(0x30, time(notBefore), time(notAfter)),
                name,
                pair.getPublic().getEncoded());
        Signature signer = Signature.getInstance(rsa ? "SHA256withRSA" : "SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(tbs);
        byte[] signature = signer.sign();
        byte[] bitString = new byte[signature.length + 1]; // no unused bits
        System.arraycopy(signature, 0, bitString, 1, signature.length);
        byte[] der = tlv(0x30, tbs, algorithm, tlv(0x03, bitString));
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
    }

    private static byte[] time(Date date) {
        ZonedDateTime t = date.toInstant().atZone(ZoneOffset.UTC);
        boolean utc = t.getYear() >= 1950 && t.getYear() < 2050;
        return tlv(utc ? 0x17 : 0x18, (utc ? UTC_TIME : GENERALIZED_TIME).format(t)
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static byte[] oid(long... arcs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write((int) (arcs[0] * 40 + arcs[1]));
        for (int i = 2; i < arcs.length; i++) {
            long v = arcs[i];
            int shift = 63 - Long.numberOfLeadingZeros(v | 1);
            for (int s = shift / 7 * 7; s > 0; s -= 7) out.write((int) ((v >>> s) & 0x7f) | 0x80);
            out.write((int) (v & 0x7f));
        }
        return tlv(0x06, out.toByteArray());
    }

    /** A DER tag-length-value of the concatenated parts. */
    private static byte[] tlv(int tag, byte[]... parts) {
        int length = 0;
        for (byte[] p : parts) length += p.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(length + 6);
        out.write(tag);
        if (length < 0x80) {
            out.write(length);
        } else {
            int bytes = (39 - Integer.numberOfLeadingZeros(length)) / 8;
            out.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) out.write(length >>> (i * 8));
        }
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
