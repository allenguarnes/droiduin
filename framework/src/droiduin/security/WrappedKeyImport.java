package droiduin.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.security.keystore.WrappedKeyEntry;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyStoreException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EllipticCurve;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Date;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import javax.security.auth.x500.X500Principal;

/**
 * Secure key import ({@code KeyStore.setEntry(alias, new WrappedKeyEntry(...), null)}), as
 * AOSP's {@code AndroidKeyStoreSpi.setWrappedKeyEntry} and KeyMint's {@code import_wrapped_key}
 * do it: the {@code SecureKeyWrapper} (DER) carries an AES-256 transport key encrypted with
 * the RSA wrapping key already in the keystore (OAEP, SHA-256, MGF1 SHA-1), and the key to
 * import encrypted with that transport key (AES-GCM, the DER of its {@code KeyDescription} as
 * associated data). The unwrapped key is stored under the alias like any imported key: a
 * secret key as is, a private key with a self-signed certificate as KeyMint makes one.
 *
 * <p>The wrapping key needs the {@code WRAP_KEY} purpose. Of the imported key's authorization
 * list our keystore keeps only the purposes (as with {@code KeyProtection}). Failures carry
 * KeyMint's error codes in AOSP's messages.
 *
 * <pre>
 * SecureKeyWrapper ::= SEQUENCE { version INTEGER (0), encryptedTransportKey OCTET STRING,
 *     initializationVector OCTET STRING, keyDescription KeyDescription,
 *     encryptedKey OCTET STRING, tag OCTET STRING }
 * KeyDescription ::= SEQUENCE { keyFormat INTEGER, keyParams AuthorizationList }
 * </pre>
 */
final class WrappedKeyImport {
    // KeyMint error codes (hardware/interfaces/security/keymint ErrorCode.aidl).
    private static final int INCOMPATIBLE_PURPOSE = -3;
    private static final int UNSUPPORTED_ALGORITHM = -4;
    private static final int UNSUPPORTED_KEY_SIZE = -6;
    private static final int INCOMPATIBLE_PADDING_MODE = -11;
    private static final int UNSUPPORTED_DIGEST = -12;
    private static final int INCOMPATIBLE_DIGEST = -13;
    private static final int UNSUPPORTED_KEY_FORMAT = -17;
    private static final int VERIFICATION_FAILED = -30;
    private static final int INVALID_ARGUMENT = -38;
    private static final int UNKNOWN_ERROR = -1000;
    /** Keystore2's {@code ResponseCode.KEY_NOT_FOUND}. */
    private static final int KEY_NOT_FOUND = 7;

    // KeyMint enums.
    private static final int FORMAT_PKCS8 = 1;
    private static final int FORMAT_RAW = 3;
    private static final int ALGORITHM_RSA = 1;
    private static final int ALGORITHM_EC = 3;
    private static final int ALGORITHM_AES = 32;
    private static final int ALGORITHM_3DES = 33;
    private static final int ALGORITHM_HMAC = 128;
    private static final int TAG_PURPOSE = 1;
    private static final int TAG_ALGORITHM = 2;
    private static final int TAG_DIGEST = 5;

    private WrappedKeyImport() {
    }

    static void importEntry(String alias, WrappedKeyEntry entry,
            java.security.KeyStore.ProtectionParameter param) throws KeyStoreException {
        if (param != null) {
            throw new KeyStoreException("Protection parameters are specified inside wrapped keys");
        }
        String[] parts = entry.getTransformation().split("/");
        if (!KeyProperties.KEY_ALGORITHM_RSA.equalsIgnoreCase(parts[0])) {
            throw new KeyStoreException("Algorithm \"" + parts[0] + "\" not supported for "
                    + "wrapping. Only RSA wrapping keys are supported.");
        }
        KeyGenParameterSpec spec = (KeyGenParameterSpec) entry.getAlgorithmParameterSpec();
        Keystore.Entry wrapping = Keystore.get().entry(entry.getWrappingKeyAlias());
        if (wrapping == null) throw failure(KEY_NOT_FOUND, null);
        if (!(wrapping.key() instanceof PrivateKey wrappingKey)
                || !"RSA".equals(wrappingKey.getAlgorithm())) {
            throw failure(INVALID_ARGUMENT, null);
        }
        if ((wrapping.purposes() & KeyProperties.PURPOSE_WRAP_KEY) == 0) {
            throw failure(INCOMPATIBLE_PURPOSE, null);
        }
        if (parts.length < 3 || !KeyProperties.ENCRYPTION_PADDING_RSA_OAEP
                .equalsIgnoreCase(parts[2])) {
            throw failure(INCOMPATIBLE_PADDING_MODE, null);
        }
        if (!spec.isDigestsSpecified()
                || !KeyProperties.DIGEST_SHA256.equalsIgnoreCase(spec.getDigests()[0])) {
            throw failure(INCOMPATIBLE_DIGEST, null);
        }

        byte[] der = entry.getWrappedKeyBytes();
        try {
            Der wrapper = Der.read(der, 0, der.length);
            if (wrapper.tag != 0x30 || wrapper.end != der.length) throw new BadDer();
            Der version = Der.read(der, wrapper.content, wrapper.end);
            Der transport = version.next(der, wrapper.end);
            Der iv = transport.next(der, wrapper.end);
            Der description = iv.next(der, wrapper.end);
            Der encrypted = description.next(der, wrapper.end);
            Der tag = encrypted.next(der, wrapper.end);
            if (version.tag != 0x02 || transport.tag != 0x04 || iv.tag != 0x04
                    || description.tag != 0x30 || encrypted.tag != 0x04 || tag.tag != 0x04
                    || tag.end != wrapper.end || version.integer(der) != 0) {
                throw new BadDer();
            }
            Der format = Der.read(der, description.content, description.end);
            Der params = format.next(der, description.end);
            if (format.tag != 0x02 || params.tag != 0x30) throw new BadDer();
            if (iv.length() != 12 || tag.length() < 12 || tag.length() > 16) {
                throw failure(INVALID_ARGUMENT, null);
            }

            byte[] transportKey;
            try {
                Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
                rsa.init(Cipher.DECRYPT_MODE, wrappingKey, new OAEPParameterSpec("SHA-256",
                        "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
                transportKey = rsa.doFinal(der, transport.content, transport.length());
            } catch (GeneralSecurityException e) {
                throw failure(UNKNOWN_ERROR, e);
            }
            // The masking key is 32 zero bytes (AOSP passes none): unmasking leaves the key.
            if (transportKey.length != 32) throw failure(INVALID_ARGUMENT, null);

            byte[] material;
            try {
                Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
                gcm.init(Cipher.DECRYPT_MODE, new SecretKeySpec(transportKey, "AES"),
                        new GCMParameterSpec(tag.length() * 8, der, iv.content, iv.length()));
                gcm.updateAAD(der, description.start, description.end - description.start);
                gcm.update(der, encrypted.content, encrypted.length());
                material = gcm.doFinal(der, tag.content, tag.length());
            } catch (GeneralSecurityException e) {
                throw failure(VERIFICATION_FAILED, e);
            } finally {
                Arrays.fill(transportKey, (byte) 0);
            }
            store(alias, (int) format.integer(der), authorizations(der, params), material);
        } catch (BadDer e) {
            throw failure(INVALID_ARGUMENT, null);
        }
    }

    /**
     * What is read of an {@code AuthorizationList}: the algorithm (or -1), the first digest
     * (or -1) and the purposes as {@code KeyProperties.PURPOSE_*} bits.
     */
    private record Authorizations(int algorithm, int digest, int purposes) {
    }

    private static Authorizations authorizations(byte[] der, Der list) throws BadDer {
        int purposes = 0;
        int algorithm = -1;
        int digest = -1;
        for (int at = list.content; at < list.end; ) {
            Der field = Der.read(der, at, list.end);
            at = field.end;
            if ((field.tag & 0xe0) != 0xa0) continue; // [n] EXPLICIT
            Der value = Der.read(der, field.content, field.end);
            if (field.number == TAG_PURPOSE && value.tag == 0x31) {
                for (int p = value.content; p < value.end; ) {
                    Der purpose = Der.read(der, p, value.end);
                    p = purpose.end;
                    long number = purpose.integer(der);
                    if (number < 0 || number > 7) throw new BadDer();
                    purposes |= 1 << number; // KeyProperties' bit of a KeyMint KeyPurpose
                }
            } else if (field.number == TAG_ALGORITHM && value.tag == 0x02) {
                algorithm = (int) value.integer(der);
            } else if (field.number == TAG_DIGEST && value.tag == 0x31
                    && value.length() > 0 && digest == -1) {
                digest = (int) Der.read(der, value.content, value.end).integer(der);
            }
        }
        return new Authorizations(algorithm, digest, purposes);
    }

    private static void store(String alias, int format, Authorizations auths, byte[] material)
            throws KeyStoreException {
        int algorithm = auths.algorithm;
        long now = System.currentTimeMillis();
        try {
            switch (algorithm) {
                case ALGORITHM_AES, ALGORITHM_3DES, ALGORITHM_HMAC -> {
                    int size = material.length;
                    boolean supported = switch (algorithm) {
                        case ALGORITHM_AES -> size == 16 || size == 24 || size == 32;
                        case ALGORITHM_3DES -> size == 24;
                        default -> size >= 8 && size <= 256;
                    };
                    if (!supported) throw failure(UNSUPPORTED_KEY_SIZE, null);
                    if (format != FORMAT_RAW) throw failure(UNSUPPORTED_KEY_FORMAT, null);
                    String name = switch (algorithm) {
                        case ALGORITHM_AES -> "AES";
                        case ALGORITHM_3DES -> "DESede";
                        default -> hmac(auths.digest);
                    };
                    Keystore.get().put(alias, new Keystore.Entry(Keystore.SECRET, now,
                            new SecretKeySpec(material, name), new Certificate[0],
                            auths.purposes));
                }
                case ALGORITHM_RSA, ALGORITHM_EC -> {
                    if (format != FORMAT_PKCS8) throw failure(UNSUPPORTED_KEY_FORMAT, null);
                    String name = algorithm == ALGORITHM_RSA ? "RSA" : "EC";
                    KeyFactory factory = KeyFactory.getInstance(name);
                    PrivateKey key = factory.generatePrivate(new PKCS8EncodedKeySpec(material));
                    PublicKey pub = factory.generatePublic(key instanceof RSAPrivateCrtKey rsa
                            ? new RSAPublicKeySpec(rsa.getModulus(), rsa.getPublicExponent())
                            : publicPoint((ECPrivateKey) key));
                    // KeyMint's defaults for a key imported without certificate tags.
                    Certificate cert = SelfSignedCertificate.create(new KeyPair(pub, key),
                            new X500Principal("CN=Android Keystore Key"), BigInteger.ONE,
                            new Date(0), new Date(253402300799000L));
                    Keystore.get().put(alias, new Keystore.Entry(Keystore.PRIVATE, now, key,
                            new Certificate[] {cert}, auths.purposes));
                }
                default -> throw failure(UNSUPPORTED_ALGORITHM, null);
            }
        } catch (KeyStoreException e) {
            throw e; // a failure() above
        } catch (GeneralSecurityException | ClassCastException e) {
            throw failure(INVALID_ARGUMENT, e);
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    private static String hmac(int digest) throws KeyStoreException {
        return switch (digest) {
            case 2 -> "HmacSHA1";
            case 3 -> "HmacSHA224";
            case 4 -> "HmacSHA256";
            case 5 -> "HmacSHA384";
            case 6 -> "HmacSHA512";
            default -> throw failure(UNSUPPORTED_DIGEST, null);
        };
    }

    /** The public point {@code d·G} of a prime-field EC private key (affine double-and-add). */
    private static ECPublicKeySpec publicPoint(ECPrivateKey key) {
        ECParameterSpec params = key.getParams();
        EllipticCurve curve = params.getCurve();
        BigInteger p = ((ECFieldFp) curve.getField()).getP();
        BigInteger a = curve.getA();
        BigInteger d = key.getS();
        ECPoint result = ECPoint.POINT_INFINITY;
        for (int i = d.bitLength() - 1; i >= 0; i--) {
            result = add(result, result, a, p);
            if (d.testBit(i)) result = add(result, params.getGenerator(), a, p);
        }
        return new ECPublicKeySpec(result, params);
    }

    private static ECPoint add(ECPoint u, ECPoint v, BigInteger a, BigInteger p) {
        if (u.equals(ECPoint.POINT_INFINITY)) return v;
        if (v.equals(ECPoint.POINT_INFINITY)) return u;
        BigInteger x1 = u.getAffineX(), y1 = u.getAffineY();
        BigInteger x2 = v.getAffineX(), y2 = v.getAffineY();
        BigInteger slope;
        if (x1.equals(x2)) {
            if (!y1.equals(y2) || y1.signum() == 0) return ECPoint.POINT_INFINITY;
            slope = x1.pow(2).multiply(BigInteger.valueOf(3)).add(a)
                    .multiply(y1.shiftLeft(1).modInverse(p)).mod(p);
        } else {
            slope = y2.subtract(y1).multiply(x2.subtract(x1).modInverse(p)).mod(p);
        }
        BigInteger x3 = slope.pow(2).subtract(x1).subtract(x2).mod(p);
        BigInteger y3 = slope.multiply(x1.subtract(x3)).subtract(y1).mod(p);
        return new ECPoint(x3, y3);
    }

    private static KeyStoreException failure(int code, Throwable cause) {
        return new KeyStoreException("Failed to import wrapped key. Keystore error code: "
                + code, cause);
    }

    private static final class BadDer extends Exception {
        BadDer() {
            super(null, null, false, false);
        }
    }

    /**
     * One DER element of {@code der}: its first identifier byte, tag number, and the offsets of
     * the element, its contents and its end.
     */
    private record Der(int tag, int number, int start, int content, int end) {
        static Der read(byte[] der, int at, int limit) throws BadDer {
            int start = at;
            if (at >= limit) throw new BadDer();
            int tag = der[at++] & 0xff;
            int number = tag & 0x1f;
            if (number == 0x1f) { // high tag number form
                number = 0;
                int b;
                do {
                    if (at >= limit || number > (1 << 23)) throw new BadDer();
                    b = der[at++] & 0xff;
                    number = (number << 7) | (b & 0x7f);
                } while ((b & 0x80) != 0);
            }
            if (at >= limit) throw new BadDer();
            int length = der[at++] & 0xff;
            if (length > 0x80) {
                int n = length & 0x7f;
                if (n > 3 || at + n > limit) throw new BadDer();
                length = 0;
                while (n-- > 0) length = (length << 8) | (der[at++] & 0xff);
            } else if (length == 0x80) {
                throw new BadDer(); // indefinite length is not DER
            }
            if (length > limit - at) throw new BadDer();
            return new Der(tag, number, start, at, at + length);
        }

        Der next(byte[] der, int limit) throws BadDer {
            return read(der, end, limit);
        }

        int length() {
            return end - content;
        }

        long integer(byte[] der) throws BadDer {
            if (length() == 0 || length() > 8) throw new BadDer();
            return new BigInteger(Arrays.copyOfRange(der, content, end)).longValue();
        }
    }
}
