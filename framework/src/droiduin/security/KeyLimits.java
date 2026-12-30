package droiduin.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.Key;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.util.Date;

/**
 * What a keystore key was created for besides its purposes, as its {@link KeyInfo} reports it:
 * digests, paddings and block modes, validity dates and origin. Nothing enforces these (the
 * JDK's ciphers and signatures run on the keys), but apps pick a cipher by them (Microsoft's
 * sign-in library reads the encryption paddings). Only user authentication is enforced
 * ({@link AuthBoundKey}); its duration and type are 0 when it isn't required.
 */
record KeyLimits(int origin, String[] digests, String[] encryptionPaddings,
        String[] signaturePaddings, String[] blockModes, Date start, Date originationEnd,
        Date consumptionEnd, boolean unlockedDeviceRequired, int maxUsageCount,
        boolean userAuthenticationRequired, int userAuthenticationValidityDurationSeconds,
        int userAuthenticationType) {
    private static final String[] NONE = {};
    /** Every {@code KeyProperties.PURPOSE_*} bit. */
    private static final int ALL_PURPOSES = KeyProperties.PURPOSE_ENCRYPT
            | KeyProperties.PURPOSE_DECRYPT | KeyProperties.PURPOSE_SIGN
            | KeyProperties.PURPOSE_VERIFY | KeyProperties.PURPOSE_WRAP_KEY
            | KeyProperties.PURPOSE_AGREE_KEY | KeyProperties.PURPOSE_ATTEST_KEY;

    KeyLimits {
        if (!userAuthenticationRequired) {
            userAuthenticationValidityDurationSeconds = 0;
            userAuthenticationType = 0;
        }
    }

    /** Those of a key of {@code algorithm} generated with {@code spec}. */
    static KeyLimits generated(String algorithm, KeyGenParameterSpec spec) {
        return new KeyLimits(KeyProperties.ORIGIN_GENERATED,
                digests(algorithm, spec.isDigestsSpecified() ? spec.getDigests() : NONE),
                spec.getEncryptionPaddings(), spec.getSignaturePaddings(), spec.getBlockModes(),
                spec.getKeyValidityStart(), spec.getKeyValidityForOriginationEnd(),
                spec.getKeyValidityForConsumptionEnd(), spec.isUnlockedDeviceRequired(),
                spec.getMaxUsageCount(), spec.isUserAuthenticationRequired(),
                spec.getUserAuthenticationValidityDurationSeconds(),
                spec.getUserAuthenticationType());
    }

    /** Those of a key of {@code algorithm} imported with {@code protection}. */
    static KeyLimits imported(String algorithm, KeyProtection protection) {
        return new KeyLimits(KeyProperties.ORIGIN_IMPORTED,
                digests(algorithm,
                        protection.isDigestsSpecified() ? protection.getDigests() : NONE),
                protection.getEncryptionPaddings(), protection.getSignaturePaddings(),
                protection.getBlockModes(), protection.getKeyValidityStart(),
                protection.getKeyValidityForOriginationEnd(),
                protection.getKeyValidityForConsumptionEnd(),
                protection.isUnlockedDeviceRequired(), protection.getMaxUsageCount(),
                protection.isUserAuthenticationRequired(),
                protection.getUserAuthenticationValidityDurationSeconds(),
                protection.getUserAuthenticationType());
    }

    /**
     * Everything {@code algorithm} can do: a key imported without protection parameters
     * (AOSP's getLegacyKeyProtectionParameter), and one whose limits weren't kept.
     */
    static KeyLimits any(String algorithm, int origin) {
        String[] encryption = NONE;
        String[] signature = NONE;
        String[] modes = NONE;
        String[] digests = NONE;
        switch (algorithm) {
            case "RSA" -> {
                encryption = new String[] {KeyProperties.ENCRYPTION_PADDING_NONE,
                    KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1,
                    KeyProperties.ENCRYPTION_PADDING_RSA_OAEP};
                signature = new String[] {KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                    KeyProperties.SIGNATURE_PADDING_RSA_PSS};
                digests = new String[] {KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_MD5,
                    KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA224,
                    KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                    KeyProperties.DIGEST_SHA512};
            }
            case "EC" -> digests = new String[] {KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA224,
                KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512};
            case "AES" -> {
                encryption = new String[] {KeyProperties.ENCRYPTION_PADDING_NONE,
                    KeyProperties.ENCRYPTION_PADDING_PKCS7};
                modes = new String[] {KeyProperties.BLOCK_MODE_ECB, KeyProperties.BLOCK_MODE_CBC,
                    KeyProperties.BLOCK_MODE_CTR, KeyProperties.BLOCK_MODE_GCM};
            }
            case "DESede" -> {
                encryption = new String[] {KeyProperties.ENCRYPTION_PADDING_NONE,
                    KeyProperties.ENCRYPTION_PADDING_PKCS7};
                modes = new String[] {KeyProperties.BLOCK_MODE_ECB, KeyProperties.BLOCK_MODE_CBC};
            }
            default -> {
            }
        }
        return new KeyLimits(origin, digests(algorithm, digests), encryption, signature, modes,
                null, null, null, false, KeyProperties.UNRESTRICTED_USAGE_COUNT,
                false, 0, 0);
    }

    /** An HMAC key has the one digest its algorithm names; others keep {@code given}. */
    private static String[] digests(String algorithm, String[] given) {
        String sha = "HmacSHA";
        return algorithm.regionMatches(true, 0, sha, 0, sha.length())
                ? new String[] {"SHA-" + algorithm.substring(sha.length())} : given;
    }

    /** The {@link KeyInfo} of {@code entry}, a key with these limits, stored as {@code alias}. */
    KeyInfo info(String alias, Keystore.Entry entry) {
        // Reported as TEE keys, though there is no TEE: apps that require platform-protected
        // keys refuse others (docs/security.md).
        return new KeyInfo(alias, true, origin, size(entry.key()), start, originationEnd,
                consumptionEnd, entry.purposes() & ALL_PURPOSES, encryptionPaddings,
                signaturePaddings, digests, blockModes, userAuthenticationRequired,
                userAuthenticationValidityDurationSeconds, userAuthenticationType, false, false,
                unlockedDeviceRequired, false, false, false,
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, maxUsageCount);
    }

    private static int size(Key key) {
        if (key instanceof RSAKey rsa) return rsa.getModulus().bitLength();
        if (key instanceof ECKey ec) return ec.getParams().getCurve().getField().getFieldSize();
        return key.getEncoded().length * 8;
    }

    /** All but the user authentication, which has its own part of the file. */
    void write(DataOutputStream out) throws IOException {
        out.writeByte(origin);
        for (String[] list : new String[][] {digests, encryptionPaddings, signaturePaddings,
                blockModes}) {
            out.writeByte(list.length);
            for (String s : list) out.writeUTF(s);
        }
        for (Date d : new Date[] {start, originationEnd, consumptionEnd}) {
            out.writeBoolean(d != null);
            if (d != null) out.writeLong(d.getTime());
        }
        out.writeBoolean(unlockedDeviceRequired);
        out.writeInt(maxUsageCount);
    }

    static KeyLimits read(DataInputStream in) throws IOException {
        return new KeyLimits(in.readByte(), strings(in), strings(in), strings(in), strings(in),
                date(in), date(in), date(in), in.readBoolean(), in.readInt(), false, 0, 0);
    }

    void writeAuthentication(DataOutputStream out) throws IOException {
        out.writeBoolean(userAuthenticationRequired);
        out.writeInt(userAuthenticationValidityDurationSeconds);
        out.writeInt(userAuthenticationType);
    }

    /** These limits with the user authentication {@link #writeAuthentication} wrote. */
    KeyLimits readAuthentication(DataInputStream in) throws IOException {
        return new KeyLimits(origin, digests, encryptionPaddings, signaturePaddings, blockModes,
                start, originationEnd, consumptionEnd, unlockedDeviceRequired, maxUsageCount,
                in.readBoolean(), in.readInt(), in.readInt());
    }

    private static String[] strings(DataInputStream in) throws IOException {
        String[] list = new String[in.readUnsignedByte()];
        for (int i = 0; i < list.length; i++) list[i] = in.readUTF();
        return list;
    }

    private static Date date(DataInputStream in) throws IOException {
        return in.readBoolean() ? new Date(in.readLong()) : null;
    }
}
