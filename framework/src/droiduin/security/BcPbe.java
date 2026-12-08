/*
 * Copyright (c) 2000-2021 The Legion of the Bouncy Castle Inc. (http://www.bouncycastle.org)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software
 * and associated documentation files (the "Software"), to deal in the Software without
 * restriction, including without limitation the rights to use, copy, modify, merge, publish,
 * distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the
 * Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or
 * substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING
 * BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
 * DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/symmetric/util/BaseBlockCipher.java @ android-15.0.0_r36
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/symmetric/util/BCPBEKey.java @ android-15.0.0_r36
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/symmetric/util/PBESecretKeyFactory.java @ android-15.0.0_r36
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/symmetric/PBEPBKDF2.java @ android-15.0.0_r36
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/symmetric/PBEPKCS12.java @ android-15.0.0_r36
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/crypto/generators/OpenSSLPBEParametersGenerator.java @ android-15.0.0_r36
package droiduin.security;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.AlgorithmParametersSpi;
import java.security.GeneralSecurityException;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.InvalidParameterException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.AlgorithmParameterSpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.InvalidParameterSpecException;
import java.security.spec.KeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.CipherSpi;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.Mac;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactorySpi;
import javax.crypto.ShortBufferException;
import javax.crypto.interfaces.PBEKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.PBEParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.security.auth.Destroyable;

/**
 * Password-based encryption of Android's {@code BC} provider: the PKCS#12 AES family
 * ({@code PBEWITHSHAAND128BITAES-CBC-BC} and its SHA-256 and 192/256-bit siblings), OpenSSL's
 * {@code PBEWITHMD5AND128BITAES-CBC-OPENSSL} family, the PBKDF2 key factories, and the
 * {@code PKCS12PBE} parameters. Keys behave as Bouncy Castle's {@code BCPBEKey}: made from a
 * spec with a salt, they carry the derived key and IV ({@code getEncoded} is the derived key);
 * from a password alone, {@code getEncoded} is the password's bytes and the cipher derives
 * from a {@link PBEParameterSpec} at init. The cipher is AES/CBC over the JDK's.
 *
 * <p>Key derivation: PKCS#12 (RFC 7292 appendix B.2) with SHA-1 or SHA-256, OpenSSL's
 * {@code EVP_BytesToKey} with MD5 and one iteration, and PBKDF2 (RFC 8018 5.2) over the JDK's
 * HMACs.
 */
final class BcPbe {
    private BcPbe() {}

    // Password conversions (Bouncy Castle's PBE scheme constants).
    /** PKCS#5, low 8 bits of each char. */
    static final int PKCS5S2 = 1;
    /** PKCS#12, a null-terminated big-endian BMPString. */
    static final int PKCS12 = 2;
    /** OpenSSL's {@code EVP_BytesToKey}, low 8 bits of each char. */
    static final int OPENSSL = 3;
    /** PKCS#5 over UTF-8. */
    static final int PKCS5S2_UTF8 = 5;

    // PKCS#12 key derivation IDs (RFC 7292 B.3).
    static final int KDF_KEY = 1;
    static final int KDF_IV = 2;
    static final int KDF_MAC = 3;

    private static final int AES_BLOCK = 16;
    /** The OID Bouncy Castle gives its PBKDF2 keys. */
    private static final String PBKDF2_OID = "1.2.840.113549.1.5.12";

    // ---- password bytes and key derivation ----

    /** {@code password} as the scheme's KDF reads it. */
    static byte[] passwordBytes(int scheme, char[] password) {
        if (password == null) {
            return new byte[0];
        }
        switch (scheme) {
            case PKCS12: {
                // A null-terminated BMPString; none at all is empty.
                if (password.length == 0) {
                    return new byte[0];
                }
                byte[] b = new byte[(password.length + 1) * 2];
                for (int i = 0; i < password.length; i++) {
                    b[i * 2] = (byte) (password[i] >>> 8);
                    b[i * 2 + 1] = (byte) password[i];
                }
                return b;
            }
            case PKCS5S2_UTF8: {
                ByteBuffer buf = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
                byte[] b = new byte[buf.remaining()];
                buf.get(b);
                return b;
            }
            default: {
                byte[] b = new byte[password.length];
                for (int i = 0; i < password.length; i++) {
                    b[i] = (byte) password[i];
                }
                return b;
            }
        }
    }

    private static MessageDigest digest(String name) {
        try {
            return MessageDigest.getInstance(name);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** RFC 7292 appendix B.2: {@code n} bytes of material {@code id} from {@code pass}. */
    static byte[] pkcs12Kdf(String digestName, byte[] pass, byte[] salt, int iterations, int id,
            int n) {
        MessageDigest md = digest(digestName);
        final int u = md.getDigestLength();
        final int v = u > 32 ? 128 : 64;
        int sLen = v * ((salt.length + v - 1) / v);
        int pLen = v * ((pass.length + v - 1) / v);
        byte[] i = new byte[sLen + pLen];
        for (int k = 0; k < sLen; k++) {
            i[k] = salt[k % salt.length];
        }
        for (int k = 0; k < pLen; k++) {
            i[sLen + k] = pass[k % pass.length];
        }
        byte[] d = new byte[v];
        Arrays.fill(d, (byte) id);
        byte[] out = new byte[n];
        byte[] b = new byte[v];
        for (int done = 0; done < n; ) {
            md.update(d);
            md.update(i);
            byte[] a = md.digest();
            for (int r = 1; r < iterations; r++) {
                a = md.digest(a);
            }
            System.arraycopy(a, 0, out, done, Math.min(u, n - done));
            done += u;
            if (done >= n) {
                break;
            }
            for (int k = 0; k < v; k++) {
                b[k] = a[k % u];
            }
            // I_j = (I_j + B + 1) mod 2^(8v), for each v-byte block of I.
            for (int j = 0; j < i.length; j += v) {
                int carry = 1;
                for (int k = v - 1; k >= 0; k--) {
                    int sum = (i[j + k] & 0xff) + (b[k] & 0xff) + carry;
                    i[j + k] = (byte) sum;
                    carry = sum >>> 8;
                }
            }
        }
        Arrays.fill(i, (byte) 0);
        return out;
    }

    /** OpenSSL's {@code EVP_BytesToKey} with MD5 and one iteration. */
    private static byte[] openSslKdf(byte[] pass, byte[] salt, int n) {
        MessageDigest md = digest("MD5");
        byte[] out = new byte[n];
        byte[] buf = new byte[0];
        for (int done = 0; done < n; ) {
            md.update(buf);
            md.update(pass);
            md.update(salt);
            buf = md.digest();
            int len = Math.min(buf.length, n - done);
            System.arraycopy(buf, 0, out, done, len);
            done += len;
        }
        return out;
    }

    /** RFC 8018 5.2 over the JDK's {@code hmac}. */
    private static byte[] pbkdf2(String hmac, byte[] pass, byte[] salt, int iterations, int n) {
        try {
            Mac mac = Mac.getInstance(hmac);
            mac.init(new SecretKeySpec(pass, hmac));
            int h = mac.getMacLength();
            byte[] out = new byte[n];
            byte[] u = new byte[h];
            byte[] t = new byte[h];
            for (int block = 1, done = 0; done < n; block++) {
                mac.update(salt);
                mac.update(new byte[] {
                    (byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8),
                    (byte) block});
                mac.doFinal(u, 0);
                System.arraycopy(u, 0, t, 0, h);
                for (int r = 1; r < iterations; r++) {
                    mac.update(u);
                    mac.doFinal(u, 0);
                    for (int k = 0; k < h; k++) {
                        t[k] ^= u[k];
                    }
                }
                int len = Math.min(h, n - done);
                System.arraycopy(t, 0, out, done, len);
                done += len;
            }
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The cipher key and IV ({@code null} when {@code ivBits} is 0) for a PBE scheme. */
    private static byte[][] derive(int scheme, String digest, byte[] pass, byte[] salt,
            int iterations, int keyBits, int ivBits) {
        int keyBytes = keyBits / 8;
        int ivBytes = ivBits / 8;
        if (scheme == OPENSSL) {
            byte[] both = openSslKdf(pass, salt, keyBytes + ivBytes);
            return new byte[][] {Arrays.copyOf(both, keyBytes),
                ivBytes == 0 ? null : Arrays.copyOfRange(both, keyBytes, keyBytes + ivBytes)};
        }
        return new byte[][] {pkcs12Kdf(digest, pass, salt, iterations, KDF_KEY, keyBytes),
            ivBytes == 0 ? null : pkcs12Kdf(digest, pass, salt, iterations, KDF_IV, ivBytes)};
    }

    // ---- keys ----

    /** Bouncy Castle's {@code BCPBEKey}. */
    static final class PbeKey implements PBEKey, Destroyable {
        private static final long serialVersionUID = 1L;

        final String algorithm;
        /** What the cipher names its parameters by: the OID, else the algorithm. */
        final String parametersName;
        final int scheme;
        final String digest;
        final int keyBits;
        final int ivBits;
        private final char[] password;
        private final byte[] salt;
        private final int iterations;
        /** The derived key and IV; both {@code null} for a key made from a password alone. */
        final byte[] key;
        final byte[] iv;
        private volatile boolean destroyed;

        PbeKey(String algorithm, String oid, int scheme, String digest, int keyBits, int ivBits,
                PBEKeySpec spec, byte[] key, byte[] iv) {
            this.algorithm = algorithm;
            this.parametersName = oid != null ? oid : algorithm;
            this.scheme = scheme;
            this.digest = digest;
            this.keyBits = keyBits;
            this.ivBits = ivBits;
            this.password = spec.getPassword();
            this.salt = spec.getSalt();
            this.iterations = spec.getIterationCount();
            this.key = key;
            this.iv = iv;
        }

        private void checkDestroyed() {
            if (destroyed) {
                throw new IllegalStateException("key has been destroyed");
            }
        }

        @Override
        public String getAlgorithm() {
            checkDestroyed();
            return algorithm;
        }

        @Override
        public String getFormat() {
            return "RAW";
        }

        @Override
        public byte[] getEncoded() {
            checkDestroyed();
            return key != null ? key.clone() : passwordBytes(scheme, password);
        }

        @Override
        public char[] getPassword() {
            checkDestroyed();
            if (password == null) {
                throw new IllegalStateException("no password available");
            }
            return password.clone();
        }

        @Override
        public byte[] getSalt() {
            checkDestroyed();
            return salt == null ? null : salt.clone();
        }

        @Override
        public int getIterationCount() {
            checkDestroyed();
            return iterations;
        }

        @Override
        public void destroy() {
            if (!destroyed) {
                destroyed = true;
                if (password != null) {
                    Arrays.fill(password, (char) 0);
                }
                if (salt != null) {
                    Arrays.fill(salt, (byte) 0);
                }
            }
        }

        @Override
        public boolean isDestroyed() {
            return destroyed;
        }
    }

    /** Bouncy Castle's {@code BaseSecretKeyFactory} key spec and translation. */
    private abstract static class BaseKeyFactory extends SecretKeyFactorySpi {
        final String algorithm;

        BaseKeyFactory(String algorithm) {
            this.algorithm = algorithm;
        }

        @Override
        protected KeySpec engineGetKeySpec(SecretKey key, Class<?> keySpec)
                throws InvalidKeySpecException {
            if (keySpec == null) {
                throw new InvalidKeySpecException("keySpec parameter is null");
            }
            if (key == null) {
                throw new InvalidKeySpecException("key parameter is null");
            }
            if (SecretKeySpec.class.isAssignableFrom(keySpec)) {
                return new SecretKeySpec(key.getEncoded(), algorithm);
            }
            try {
                Constructor<?> c = keySpec.getConstructor(byte[].class);
                return (KeySpec) c.newInstance((Object) key.getEncoded());
            } catch (Exception e) {
                throw new InvalidKeySpecException(e.toString());
            }
        }

        @Override
        protected SecretKey engineTranslateKey(SecretKey key) throws InvalidKeyException {
            if (key == null) {
                throw new InvalidKeyException("key parameter is null");
            }
            if (!key.getAlgorithm().equalsIgnoreCase(algorithm)) {
                throw new InvalidKeyException("Key not of type " + algorithm + ".");
            }
            return new SecretKeySpec(key.getEncoded(), algorithm);
        }
    }

    /** Bouncy Castle's {@code PBESecretKeyFactory} for a cipher's PBE scheme. */
    static final class PbeKeyFactory extends BaseKeyFactory {
        private final int scheme;
        private final String digest;
        private final int keyBits;

        PbeKeyFactory(String algorithm, int scheme, String digest, int keyBits) {
            super(algorithm);
            this.scheme = scheme;
            this.digest = digest;
            this.keyBits = keyBits;
        }

        @Override
        protected SecretKey engineGenerateSecret(KeySpec keySpec)
                throws InvalidKeySpecException {
            if (!(keySpec instanceof PBEKeySpec spec)) {
                throw new InvalidKeySpecException("Invalid KeySpec");
            }
            int ivBits = AES_BLOCK * 8;
            if (spec.getSalt() == null) {
                return new PbeKey(algorithm, null, scheme, digest, keyBits, ivBits, spec, null,
                        null);
            }
            byte[] pass = passwordBytes(scheme, spec.getPassword());
            byte[][] derived = derive(scheme, digest, pass, spec.getSalt(),
                    spec.getIterationCount(), keyBits, ivBits);
            Arrays.fill(pass, (byte) 0);
            return new PbeKey(algorithm, null, scheme, digest, keyBits, ivBits, spec, derived[0],
                    derived[1]);
        }
    }

    /** Bouncy Castle's {@code PBEPBKDF2.BasePBKDF2} over the JDK's {@code hmac}. */
    static final class Pbkdf2KeyFactory extends BaseKeyFactory {
        private final int scheme;
        private final String hmac;

        Pbkdf2KeyFactory(String algorithm, int scheme, String hmac) {
            super(algorithm);
            this.scheme = scheme;
            this.hmac = hmac;
        }

        @Override
        protected SecretKey engineGenerateSecret(KeySpec keySpec)
                throws InvalidKeySpecException {
            if (!(keySpec instanceof PBEKeySpec spec)) {
                throw new InvalidKeySpecException("Invalid KeySpec");
            }
            if (spec.getSalt() == null) {
                throw new InvalidKeySpecException("missing required salt");
            }
            if (spec.getIterationCount() <= 0) {
                throw new InvalidKeySpecException("positive iteration count required: "
                        + spec.getIterationCount());
            }
            if (spec.getKeyLength() <= 0) {
                throw new InvalidKeySpecException("positive key length required: "
                        + spec.getKeyLength());
            }
            char[] password = spec.getPassword();
            if (password.length == 0) {
                throw new IllegalArgumentException("password empty");
            }
            byte[] pass = passwordBytes(scheme, password);
            byte[] key = pbkdf2(hmac, pass, spec.getSalt(), spec.getIterationCount(),
                    (spec.getKeyLength() + 7) / 8);
            Arrays.fill(pass, (byte) 0);
            return new PbeKey(algorithm, PBKDF2_OID, scheme, null, spec.getKeyLength(), -1,
                    spec, key, null);
        }
    }

    // ---- the cipher ----

    /**
     * Bouncy Castle's {@code BaseBlockCipher} over AES/CBC for its PBE ciphers: with
     * {@code pkcs12} the {@code PBEWithSHA*AES-CBC} ones (PKCS#12 derivation with the given
     * digest and key size, a 128-bit IV), without it {@code PBEWithAESCBC}, the OpenSSL ones,
     * which take the key's own derivation or a plain AES key.
     */
    static final class AesCipher extends CipherSpi {
        private static final SecureRandom RANDOM = new SecureRandom();

        private final boolean pkcs12;
        private final String digest;
        private final int keyBits;
        private boolean padded = true;
        private Cipher jdk;
        private byte[] iv;
        private PBEParameterSpec pbeSpec;
        private String pbeAlgorithm;
        private AlgorithmParameters engineParams;

        AesCipher(boolean pkcs12, String digest, int keyBits) {
            this.pkcs12 = pkcs12;
            this.digest = digest;
            this.keyBits = keyBits;
        }

        @Override
        protected void engineSetMode(String mode) throws NoSuchAlgorithmException {
            if (!mode.equalsIgnoreCase("CBC")) {
                throw new NoSuchAlgorithmException("can't support mode " + mode);
            }
        }

        @Override
        protected void engineSetPadding(String padding) throws NoSuchPaddingException {
            switch (padding.toUpperCase(java.util.Locale.ROOT)) {
                case "NOPADDING" -> padded = false;
                case "PKCS5PADDING", "PKCS7PADDING" -> padded = true;
                default -> throw new NoSuchPaddingException("Padding " + padding + " unknown.");
            }
        }

        @Override
        protected int engineGetBlockSize() {
            return AES_BLOCK;
        }

        @Override
        protected int engineGetOutputSize(int inputLen) {
            if (jdk == null) {
                return padded ? (inputLen / AES_BLOCK + 1) * AES_BLOCK : inputLen;
            }
            return jdk.getOutputSize(inputLen);
        }

        @Override
        protected byte[] engineGetIV() {
            return iv == null ? null : iv.clone();
        }

        @Override
        protected int engineGetKeySize(Key key) {
            return key.getEncoded().length * 8;
        }

        @Override
        protected AlgorithmParameters engineGetParameters() {
            if (engineParams == null) {
                try {
                    if (pbeSpec != null) {
                        // Bouncy Castle names them by the key's algorithm, which only a
                        // password-only key gives; else it has none.
                        if (pbeAlgorithm == null) {
                            return null;
                        }
                        engineParams = AlgorithmParameters.getInstance(pbeAlgorithm);
                        engineParams.init(pbeSpec);
                    } else if (iv != null) {
                        engineParams = AlgorithmParameters.getInstance("AES");
                        engineParams.init(new IvParameterSpec(iv));
                    }
                } catch (GeneralSecurityException e) {
                    engineParams = null;
                }
            }
            return engineParams;
        }

        @Override
        protected void engineInit(int opmode, Key key, SecureRandom random)
                throws InvalidKeyException {
            try {
                engineInit(opmode, key, (AlgorithmParameterSpec) null, random);
            } catch (InvalidAlgorithmParameterException e) {
                throw new InvalidKeyException(e.getMessage());
            }
        }

        @Override
        protected void engineInit(int opmode, Key key, AlgorithmParameters params,
                SecureRandom random) throws InvalidKeyException,
                InvalidAlgorithmParameterException {
            AlgorithmParameterSpec spec = null;
            if (params != null) {
                for (Class<? extends AlgorithmParameterSpec> c : java.util.List.of(
                        IvParameterSpec.class, PBEParameterSpec.class)) {
                    try {
                        spec = params.getParameterSpec(c);
                        break;
                    } catch (InvalidParameterSpecException e) {
                        // Try the next.
                    }
                }
                if (spec == null) {
                    throw new InvalidAlgorithmParameterException("can't handle parameter "
                            + params);
                }
            }
            engineInit(opmode, key, spec, random);
            engineParams = params;
        }

        @Override
        protected void engineInit(int opmode, Key key, AlgorithmParameterSpec params,
                SecureRandom random) throws InvalidKeyException,
                InvalidAlgorithmParameterException {
            pbeSpec = null;
            pbeAlgorithm = null;
            engineParams = null;
            iv = null;
            if (!(key instanceof SecretKey)) {
                throw new InvalidKeyException("Key for algorithm "
                        + (key != null ? key.getAlgorithm() : null)
                        + " not suitable for symmetric enryption.");
            }
            boolean pbeKeyWithoutIv = key instanceof PbeKey p && p.iv == null;
            byte[] k;
            if (pkcs12 && !pbeKeyWithoutIv) {
                if (params instanceof PBEParameterSpec p) {
                    pbeSpec = p;
                }
                if (key instanceof PBEKey p && pbeSpec == null) {
                    if (p.getSalt() == null) {
                        throw new InvalidAlgorithmParameterException(
                                "PBEKey requires parameters to specify salt");
                    }
                    pbeSpec = new PBEParameterSpec(p.getSalt(), p.getIterationCount());
                }
                if (pbeSpec == null && !(key instanceof PBEKey)) {
                    throw new InvalidKeyException("Algorithm requires a PBE key");
                }
                if (key instanceof PbeKey p) {
                    k = p.key;
                    iv = p.iv;
                } else {
                    if (pbeSpec == null) {
                        throw new InvalidAlgorithmParameterException(
                                "Need a PBEParameter spec with a PBE key.");
                    }
                    byte[][] derived = derive(PKCS12, digest, key.getEncoded(),
                            pbeSpec.getSalt(), pbeSpec.getIterationCount(), keyBits,
                            AES_BLOCK * 8);
                    k = derived[0];
                    iv = derived[1];
                }
            } else if (key instanceof PbeKey p) {
                pbeAlgorithm = p.parametersName;
                if (p.key != null) {
                    k = p.key;
                    iv = p.iv;
                } else if (params instanceof PBEParameterSpec spec) {
                    pbeSpec = spec;
                    byte[] pass = p.getEncoded();
                    byte[][] derived = derive(p.scheme, p.digest, pass, spec.getSalt(),
                            spec.getIterationCount(), p.keyBits, p.ivBits);
                    Arrays.fill(pass, (byte) 0);
                    k = derived[0];
                    iv = derived[1];
                } else {
                    throw new InvalidAlgorithmParameterException(
                            "PBE requires PBE parameters to be set.");
                }
            } else if (key instanceof PBEKey) {
                // Bouncy Castle's PBEWithAESCBC has no scheme to derive a foreign PBE key by.
                throw new InvalidKeyException("Algorithm requires a PBE key suitable for PKCS12");
            } else {
                k = key.getEncoded();
            }
            if (params instanceof IvParameterSpec p) {
                if (p.getIV().length != AES_BLOCK) {
                    throw new InvalidAlgorithmParameterException("IV must be " + AES_BLOCK
                            + " bytes long.");
                }
                iv = p.getIV();
            }
            if (iv == null) {
                if ((opmode == Cipher.ENCRYPT_MODE || opmode == Cipher.WRAP_MODE)
                        && !pbeKeyWithoutIv) {
                    iv = new byte[AES_BLOCK];
                    (random != null ? random : RANDOM).nextBytes(iv);
                } else {
                    throw new InvalidAlgorithmParameterException(
                            "No IV set when using PBE key");
                }
            }
            int mode = switch (opmode) {
                case Cipher.ENCRYPT_MODE, Cipher.WRAP_MODE -> Cipher.ENCRYPT_MODE;
                case Cipher.DECRYPT_MODE, Cipher.UNWRAP_MODE -> Cipher.DECRYPT_MODE;
                default -> throw new InvalidParameterException("unknown opmode " + opmode
                        + " passed");
            };
            try {
                jdk = Cipher.getInstance(padded ? "AES/CBC/PKCS5Padding" : "AES/CBC/NoPadding",
                        "SunJCE");
                jdk.init(mode, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new InvalidKeyException(e.getMessage(), e);
            }
        }

        private Cipher jdk() {
            if (jdk == null) {
                throw new IllegalStateException("Cipher not initialized");
            }
            return jdk;
        }

        @Override
        protected byte[] engineUpdate(byte[] input, int offset, int len) {
            return jdk().update(input, offset, len);
        }

        @Override
        protected int engineUpdate(byte[] input, int offset, int len, byte[] output,
                int outputOffset) throws ShortBufferException {
            return jdk().update(input, offset, len, output, outputOffset);
        }

        @Override
        protected byte[] engineDoFinal(byte[] input, int offset, int len)
                throws IllegalBlockSizeException, BadPaddingException {
            return jdk().doFinal(input, offset, len);
        }

        @Override
        protected int engineDoFinal(byte[] input, int offset, int len, byte[] output,
                int outputOffset) throws ShortBufferException, IllegalBlockSizeException,
                BadPaddingException {
            return jdk().doFinal(input, offset, len, output, outputOffset);
        }

        @Override
        protected byte[] engineWrap(Key key) throws IllegalBlockSizeException,
                InvalidKeyException {
            byte[] encoded = key.getEncoded();
            if (encoded == null) {
                throw new InvalidKeyException("Cannot wrap key, null encoding.");
            }
            try {
                return jdk().doFinal(encoded);
            } catch (BadPaddingException e) {
                throw new IllegalBlockSizeException(e.getMessage());
            }
        }

        @Override
        protected Key engineUnwrap(byte[] wrapped, String algorithm, int type)
                throws InvalidKeyException, NoSuchAlgorithmException {
            byte[] encoded;
            try {
                encoded = jdk().doFinal(wrapped);
            } catch (GeneralSecurityException e) {
                throw new InvalidKeyException(e.getMessage());
            }
            try {
                return switch (type) {
                    case Cipher.SECRET_KEY -> new SecretKeySpec(encoded, algorithm);
                    case Cipher.PUBLIC_KEY -> KeyFactory.getInstance(algorithm)
                            .generatePublic(new X509EncodedKeySpec(encoded));
                    case Cipher.PRIVATE_KEY -> KeyFactory.getInstance(algorithm)
                            .generatePrivate(new PKCS8EncodedKeySpec(encoded));
                    default -> throw new InvalidKeyException("Unknown key type " + type);
                };
            } catch (InvalidKeySpecException e) {
                throw new InvalidKeyException("Unknown key type " + e.getMessage());
            }
        }
    }

    // ---- parameters ----

    /** {@code PKCS12PBE}: DER {@code SEQUENCE { OCTET STRING salt, INTEGER iterations }}. */
    static final class Pkcs12Parameters extends AlgorithmParametersSpi {
        private byte[] salt;
        private int iterations;

        private static boolean isAsn1(String format) {
            return format == null || format.equals("ASN.1");
        }

        @Override
        protected void engineInit(AlgorithmParameterSpec paramSpec)
                throws InvalidParameterSpecException {
            if (!(paramSpec instanceof PBEParameterSpec spec)) {
                throw new InvalidParameterSpecException("PBEParameterSpec required to initialise"
                        + " a PKCS12 PBE parameters algorithm parameters object");
            }
            salt = spec.getSalt();
            iterations = spec.getIterationCount();
        }

        @Override
        protected void engineInit(byte[] params) throws IOException {
            int[] pos = {0};
            byte[] seq = readTlv(params, pos, 0x30);
            if (pos[0] != params.length) {
                throw new IOException("extra data after PKCS12 PBE parameters");
            }
            pos[0] = 0;
            byte[] s = readTlv(seq, pos, 0x04);
            byte[] count = readTlv(seq, pos, 0x02);
            if (pos[0] != seq.length || count.length == 0) {
                throw new IOException("malformed PKCS12 PBE parameters");
            }
            salt = s;
            iterations = new BigInteger(count).intValue();
        }

        @Override
        protected void engineInit(byte[] params, String format) throws IOException {
            if (!isAsn1(format)) {
                throw new IOException("Unknown parameters format in PKCS12 PBE parameters"
                        + " object");
            }
            engineInit(params);
        }

        @Override
        protected <T extends AlgorithmParameterSpec> T engineGetParameterSpec(Class<T> paramSpec)
                throws InvalidParameterSpecException {
            if (paramSpec == null) {
                throw new NullPointerException("argument to getParameterSpec must not be null");
            }
            if (paramSpec == PBEParameterSpec.class || paramSpec == AlgorithmParameterSpec.class) {
                return paramSpec.cast(new PBEParameterSpec(salt, iterations));
            }
            throw new InvalidParameterSpecException(
                    "unknown parameter spec passed to PKCS12 PBE parameters object.");
        }

        @Override
        protected byte[] engineGetEncoded() {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            writeTlv(body, 0x04, salt);
            writeTlv(body, 0x02, BigInteger.valueOf(iterations).toByteArray());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writeTlv(out, 0x30, body.toByteArray());
            return out.toByteArray();
        }

        @Override
        protected byte[] engineGetEncoded(String format) {
            return isAsn1(format) ? engineGetEncoded() : null;
        }

        @Override
        protected String engineToString() {
            return "PKCS12 PBE Parameters";
        }

        private static void writeTlv(ByteArrayOutputStream out, int tag, byte[] value) {
            out.write(tag);
            int len = value.length;
            if (len < 0x80) {
                out.write(len);
            } else {
                int bytes = (32 - Integer.numberOfLeadingZeros(len) + 7) / 8;
                out.write(0x80 | bytes);
                for (int i = bytes - 1; i >= 0; i--) {
                    out.write(len >>> (8 * i));
                }
            }
            out.write(value, 0, value.length);
        }

        private static byte[] readTlv(byte[] in, int[] pos, int tag) throws IOException {
            int p = pos[0];
            if (p + 2 > in.length || (in[p] & 0xff) != tag) {
                throw new IOException("malformed PKCS12 PBE parameters");
            }
            int len = in[p + 1] & 0xff;
            p += 2;
            if (len >= 0x80) {
                int bytes = len & 0x7f;
                if (bytes == 0 || bytes > 4 || p + bytes > in.length) {
                    throw new IOException("malformed PKCS12 PBE parameters");
                }
                len = 0;
                for (int i = 0; i < bytes; i++) {
                    len = (len << 8) | (in[p++] & 0xff);
                }
            }
            if (len < 0 || p + len > in.length) {
                throw new IOException("malformed PKCS12 PBE parameters");
            }
            pos[0] = p + len;
            return Arrays.copyOfRange(in, p, p + len);
        }
    }
}
