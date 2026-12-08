/*
 * Copyright (c) 2000-2015 The Legion of the Bouncy Castle Inc. (http://www.bouncycastle.org)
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
// Derived from AOSP external/bouncycastle/repackaged/bcprov/src/main/java/com/android/org/bouncycastle/jcajce/provider/keystore/bc/BcKeyStoreSpi.java @ android-15.0.0_r36
package droiduin.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyStoreException;
import java.security.KeyStoreSpi;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.UnrecoverableKeyException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Android's {@code BC} security provider, as far as apps reach it without bundling their own
 * Bouncy Castle: the {@code BKS} key store, Android's {@code KeyStore.getDefaultType()} (apps
 * keep trusted CAs in BKS files, often under {@code res/raw}, or make an empty one to add
 * certificates to), and password-based encryption ({@link BcPbe}): the PKCS#12 and OpenSSL
 * AES ciphers and key factories with their parameters, and the PBKDF2 key factories. Android's
 * BC also offers the {@code BouncyCastle} (UBER), {@code BCFKS} and its own {@code PKCS12}
 * stores, the older PBE ciphers (DES, RC2, RC4, Twofish, 3DES), and ciphers, digests and key
 * factories the JDK's providers cover under the same names; those are left out.
 *
 * <p>The BKS format (versions 1 and 2, read; version 2, written): a big-endian version,
 * salt and iteration count, the entries, then an HMAC-SHA1 over the entries whose key is
 * derived from the password by PKCS#12 (RFC 7292 appendix B, SHA-1, ID 3; 20 bytes in
 * version 2, 2 bytes in version 1). The MAC is checked only when a password is given. A key
 * entry is sealed with PKCS#12 {@code PBEWithSHAAnd3-KeyTripleDES-CBC} under its own salt and
 * count. Bouncy Castle's fallbacks for keys sealed by its long-gone broken ciphers are left out.
 */
public final class BcProvider extends Provider {
    /** Made by the JDK's provider list ({@code META-INF/droiduin/java.security}). */
    @droiduin.Internal
    public BcProvider() {
        super("BC", "1.68", "BouncyCastle Security Provider v1.68");
        service("KeyStore", "BKS", List.of(), BksSpi::new);
        pbeAes();
        pbkdf2();
    }

    /** A service of this provider whose instances {@code make} makes. */
    private void service(String type, String algorithm, List<String> aliases,
            Supplier<Object> make) {
        putService(new Service(this, type, algorithm, BcProvider.class.getName(), aliases,
                null) {
            @Override
            public Object newInstance(Object constructorParameter) {
                return make.get();
            }
        });
    }

    /**
     * Bouncy Castle's {@code AES.Mappings} for password-based encryption, with its names,
     * aliases and OIDs: the PKCS#12 ciphers and key factories over SHA-1 and SHA-256, their
     * {@code PKCS12PBE} parameters, and OpenSSL's MD5 ones.
     */
    private void pbeAes() {
        List<String> parameterAliases = new ArrayList<>();
        // BCObjectIdentifiers: bc_pbe_sha1_pkcs12 and bc_pbe_sha256_pkcs12, then aes{128,192,256}_cbc.
        String[] oidPrefixes = {"1.3.6.1.4.1.22554.1.1.2.1.", "1.3.6.1.4.1.22554.1.2.1.2.1."};
        String[] oidSuffixes = {"2", "22", "42"};
        int[] sizes = {128, 192, 256};
        for (int d = 0; d < 2; d++) {
            boolean sha1 = d == 0;
            String digest = sha1 ? "SHA-1" : "SHA-256";
            for (int s = 0; s < sizes.length; s++) {
                int bits = sizes[s];
                String name = (sha1 ? "PBEWITHSHAAND" : "PBEWITHSHA256AND") + bits
                        + "BITAES-CBC-BC";
                String keyName = (sha1 ? "PBEWithSHA1And" : "PBEWithSHA256And") + bits
                        + "BitAES-CBC-BC";
                String oid = oidPrefixes[d] + oidSuffixes[s];
                String cbc = bits + "BITAES-CBC-BC";
                String bc = bits + "BITAES-BC";
                List<String> cipherAliases;
                List<String> factoryAliases;
                List<String> paramsAliases;
                if (sha1) {
                    cipherAliases = List.of("PBEWITHSHA1AND" + cbc, "PBEWITHSHA-1AND" + cbc,
                            "PBEWITHSHAAND" + bc, "PBEWITHSHA1AND" + bc, "PBEWITHSHA-1AND" + bc,
                            oid, "OID." + oid);
                    factoryAliases = List.of("PBEWITHSHA1AND" + cbc, "PBEWITHSHA-1AND" + cbc,
                            oid, "OID." + oid);
                    paramsAliases = List.of(name, "PBEWITHSHA1AND" + cbc,
                            "PBEWITHSHA-1AND" + cbc, oid);
                } else {
                    cipherAliases = List.of("PBEWITHSHA-256AND" + cbc, "PBEWITHSHA256AND" + bc,
                            "PBEWITHSHA-256AND" + bc, oid, "OID." + oid);
                    factoryAliases = List.of("PBEWITHSHA-256AND" + cbc, "PBEWITHSHA-256AND" + bc,
                            oid, "OID." + oid);
                    paramsAliases = List.of(name, "PBEWITHSHA-256AND" + cbc, oid);
                }
                service("Cipher", name, cipherAliases,
                        () -> new BcPbe.AesCipher(true, digest, bits));
                service("SecretKeyFactory", name, factoryAliases,
                        () -> new BcPbe.PbeKeyFactory(keyName, BcPbe.PKCS12, digest, bits));
                parameterAliases.addAll(paramsAliases);
            }
        }
        service("AlgorithmParameters", "PKCS12PBE", parameterAliases,
                BcPbe.Pkcs12Parameters::new);
        for (int bits : sizes) {
            String name = "PBEWITHMD5AND" + bits + "BITAES-CBC-OPENSSL";
            String keyName = "PBEWithMD5And" + bits + "BitAES-CBC-OpenSSL";
            service("Cipher", name, List.of(), () -> new BcPbe.AesCipher(false, null, 0));
            service("SecretKeyFactory", name, List.of(),
                    () -> new BcPbe.PbeKeyFactory(keyName, BcPbe.OPENSSL, "MD5", bits));
        }
    }

    /** Bouncy Castle's {@code PBEPBKDF2.Mappings}, less its PBES2 key factories. */
    private void pbkdf2() {
        for (String sha : new String[] {"SHA1", "SHA224", "SHA256", "SHA384", "SHA512"}) {
            String name = "PBKDF2WithHmac" + sha;
            service("SecretKeyFactory", name,
                    sha.equals("SHA1") ? List.of("PBKDF2WithHmacSHA1AndUTF8") : List.of(),
                    () -> new BcPbe.Pbkdf2KeyFactory(name, BcPbe.PKCS5S2_UTF8, "Hmac" + sha));
        }
        service("SecretKeyFactory", "PBKDF2WithHmacSHA1And8BIT",
                List.of("PBKDF2with8BIT", "PBKDF2withASCII"),
                () -> new BcPbe.Pbkdf2KeyFactory("PBKDF2WithHmacSHA1And8bit", BcPbe.PKCS5S2,
                        "HmacSHA1"));
    }

    private static final class BksSpi extends KeyStoreSpi {
        private static final int STORE_VERSION = 2;
        private static final int SALT_SIZE = 20;
        private static final int MIN_ITERATIONS = 1024;
        private static final int MAC_SIZE = 20;

        // Entry types.
        private static final int NULL = 0;
        private static final int CERTIFICATE = 1;
        private static final int KEY = 2;
        private static final int SECRET = 3;
        private static final int SEALED = 4;

        // Key types inside a KEY or SEALED entry.
        private static final int KEY_PRIVATE = 0;
        private static final int KEY_PUBLIC = 1;
        private static final int KEY_SECRET = 2;

        private static final int KDF_KEY = BcPbe.KDF_KEY;
        private static final int KDF_IV = BcPbe.KDF_IV;
        private static final int KDF_MAC = BcPbe.KDF_MAC;

        private static final SecureRandom RANDOM = new SecureRandom();

        /**
         * A store entry. {@code obj} is the {@link Certificate} of a CERTIFICATE entry, the
         * {@link Key} of a KEY entry, the sealed bytes of a SEALED one and the caller's bytes
         * of a SECRET one.
         */
        private static final class Entry {
            final int type;
            final Date date;
            final Certificate[] chain;
            Object obj;

            Entry(int type, Date date, Object obj, Certificate[] chain) {
                this.type = type;
                this.date = date;
                this.obj = obj;
                this.chain = chain;
            }
        }

        private final Map<String, Entry> entries = new LinkedHashMap<>();

        // ---- the store ----

        @Override
        public synchronized void engineLoad(InputStream stream, char[] password)
                throws IOException {
            entries.clear();
            if (stream == null) {
                return;
            }
            DataInputStream in = new DataInputStream(stream);
            int version = in.readInt();
            if (version != STORE_VERSION && version != 0 && version != 1) {
                throw new IOException("Wrong version of key store.");
            }
            int saltLength = in.readInt();
            if (saltLength <= 0) {
                throw new IOException("Invalid salt detected");
            }
            byte[] salt = in.readNBytes(saltLength);
            if (salt.length != saltLength) {
                throw new java.io.EOFException();
            }
            int iterations = in.readInt();
            if (password == null || password.length == 0) {
                readEntries(in);
                in.readFully(new byte[MAC_SIZE]);
                return;
            }
            Mac mac = storeMac(password, salt, iterations, version);
            readEntries(new DataInputStream(new MacInput(in, mac)));
            byte[] expected = in.readNBytes(MAC_SIZE);
            if (!MessageDigest.isEqual(mac.doFinal(), expected)) {
                entries.clear();
                throw new IOException("KeyStore integrity check failed.");
            }
        }

        @Override
        public synchronized void engineStore(OutputStream stream, char[] password)
                throws IOException {
            byte[] salt = new byte[SALT_SIZE];
            RANDOM.nextBytes(salt);
            int iterations = MIN_ITERATIONS + (RANDOM.nextInt() & 0x3ff);
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(STORE_VERSION);
            out.writeInt(salt.length);
            out.write(salt);
            out.writeInt(iterations);
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            writeEntries(new DataOutputStream(body));
            byte[] bytes = body.toByteArray();
            out.write(bytes);
            out.write(storeMac(password, salt, iterations, STORE_VERSION).doFinal(bytes));
            out.flush();
        }

        private void readEntries(DataInputStream in) throws IOException {
            for (int type = in.read(); type > NULL; type = in.read()) {
                String alias = in.readUTF();
                Date date = new Date(in.readLong());
                int chainLength = in.readInt();
                Certificate[] chain = null;
                if (chainLength != 0) {
                    chain = new Certificate[chainLength];
                    for (int i = 0; i < chainLength; i++) {
                        chain[i] = readCertificate(in);
                    }
                }
                Object obj = switch (type) {
                    case CERTIFICATE -> readCertificate(in);
                    case KEY -> readKey(in);
                    case SECRET, SEALED -> {
                        byte[] b = new byte[in.readInt()];
                        in.readFully(b);
                        yield b;
                    }
                    default -> throw new IOException("Unknown object type in store.");
                };
                entries.put(alias, new Entry(type, date, obj, chain));
            }
        }

        private void writeEntries(DataOutputStream out) throws IOException {
            for (Map.Entry<String, Entry> e : entries.entrySet()) {
                Entry entry = e.getValue();
                out.write(entry.type);
                out.writeUTF(e.getKey());
                out.writeLong(entry.date.getTime());
                out.writeInt(entry.chain == null ? 0 : entry.chain.length);
                if (entry.chain != null) {
                    for (Certificate c : entry.chain) {
                        writeCertificate(c, out);
                    }
                }
                switch (entry.type) {
                    case CERTIFICATE -> writeCertificate((Certificate) entry.obj, out);
                    case KEY -> writeKey((Key) entry.obj, out);
                    default -> {
                        byte[] b = (byte[]) entry.obj;
                        out.writeInt(b.length);
                        out.write(b);
                    }
                }
            }
            out.write(NULL);
        }

        private static Certificate readCertificate(DataInputStream in) throws IOException {
            String type = in.readUTF();
            byte[] encoded = new byte[in.readInt()];
            in.readFully(encoded);
            try {
                return CertificateFactory.getInstance(type)
                        .generateCertificate(new ByteArrayInputStream(encoded));
            } catch (CertificateException e) {
                throw new IOException(e.toString(), e);
            }
        }

        private static void writeCertificate(Certificate cert, DataOutputStream out)
                throws IOException {
            try {
                byte[] encoded = cert.getEncoded();
                out.writeUTF(cert.getType());
                out.writeInt(encoded.length);
                out.write(encoded);
            } catch (CertificateException e) {
                throw new IOException(e.toString(), e);
            }
        }

        private static Key readKey(DataInputStream in) throws IOException {
            int keyType = in.read();
            String format = in.readUTF();
            String algorithm = in.readUTF();
            byte[] encoded = new byte[in.readInt()];
            in.readFully(encoded);
            if (format.equals("RAW")) {
                return new SecretKeySpec(encoded, algorithm);
            }
            boolean pkcs8 = format.equals("PKCS#8") || format.equals("PKCS8");
            if (!pkcs8 && !format.equals("X.509") && !format.equals("X509")) {
                throw new IOException("Key format " + format + " not recognised!");
            }
            if (keyType != (pkcs8 ? KEY_PRIVATE : KEY_PUBLIC)) {
                throw new IOException("Key type " + keyType + " not recognised!");
            }
            try {
                KeyFactory factory = KeyFactory.getInstance(keyFactoryAlgorithm(algorithm));
                return pkcs8 ? factory.generatePrivate(new PKCS8EncodedKeySpec(encoded))
                        : factory.generatePublic(new X509EncodedKeySpec(encoded));
            } catch (GeneralSecurityException e) {
                throw new IOException("Exception creating key: " + e, e);
            }
        }

        /** Bouncy Castle names its EC keys by their use; the JDK's factory is "EC". */
        private static String keyFactoryAlgorithm(String algorithm) {
            return switch (algorithm) {
                case "ECDSA", "ECDH", "ECDHC", "ECMQV" -> "EC";
                default -> algorithm;
            };
        }

        private static void writeKey(Key key, DataOutputStream out) throws IOException {
            byte[] encoded = key.getEncoded();
            if (encoded == null) {
                throw new IOException("key " + key.getAlgorithm() + " has no encoding");
            }
            out.write(key instanceof PrivateKey ? KEY_PRIVATE
                    : key instanceof PublicKey ? KEY_PUBLIC : KEY_SECRET);
            out.writeUTF(key.getFormat());
            out.writeUTF(key.getAlgorithm());
            out.writeInt(encoded.length);
            out.write(encoded);
        }

        // ---- PKCS#12 password-based crypto ----

        /** The store's MAC; Bouncy Castle's version 1 asked for a 20-bit (2-byte) key. */
        private static Mac storeMac(char[] password, byte[] salt, int iterations, int version)
                throws IOException {
            int keyBytes = version < 2 ? MAC_SIZE / 8 : MAC_SIZE;
            byte[] key = pkcs12Kdf(password, salt, iterations, KDF_MAC, keyBytes);
            try {
                Mac mac = Mac.getInstance("HmacSHA1");
                mac.init(new SecretKeySpec(key, "HmacSHA1"));
                return mac;
            } catch (GeneralSecurityException e) {
                throw new IOException(e.toString(), e);
            }
        }

        /** {@code PBEWithSHAAnd3-KeyTripleDES-CBC}: a 24-byte key and 8-byte IV. */
        private static Cipher keyCipher(int mode, char[] password, byte[] salt, int iterations)
                throws GeneralSecurityException {
            byte[] key = pkcs12Kdf(password, salt, iterations, KDF_KEY, 24);
            byte[] iv = pkcs12Kdf(password, salt, iterations, KDF_IV, 8);
            Cipher cipher = Cipher.getInstance("DESede/CBC/PKCS5Padding");
            cipher.init(mode, new SecretKeySpec(key, "DESede"), new IvParameterSpec(iv));
            return cipher;
        }

        /** RFC 7292 appendix B.2 with SHA-1. */
        private static byte[] pkcs12Kdf(char[] password, byte[] salt, int iterations, int id,
                int n) {
            byte[] pass = BcPbe.passwordBytes(BcPbe.PKCS12, password);
            byte[] out = BcPbe.pkcs12Kdf("SHA-1", pass, salt, iterations, id, n);
            java.util.Arrays.fill(pass, (byte) 0);
            return out;
        }

        private static byte[] seal(Key key, char[] password) throws IOException {
            byte[] salt = new byte[SALT_SIZE];
            RANDOM.nextBytes(salt);
            int iterations = MIN_ITERATIONS + (RANDOM.nextInt() & 0x3ff);
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            writeKey(key, new DataOutputStream(plain));
            ByteArrayOutputStream sealed = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(sealed);
            out.writeInt(salt.length);
            out.write(salt);
            out.writeInt(iterations);
            try {
                out.write(keyCipher(Cipher.ENCRYPT_MODE, password, salt, iterations)
                        .doFinal(plain.toByteArray()));
            } catch (GeneralSecurityException e) {
                throw new IOException(e.toString(), e);
            }
            return sealed.toByteArray();
        }

        private static Key unseal(byte[] sealed, char[] password)
                throws UnrecoverableKeyException {
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(sealed));
                byte[] salt = new byte[in.readInt()];
                in.readFully(salt);
                int iterations = in.readInt();
                byte[] plain = keyCipher(Cipher.DECRYPT_MODE, password, salt, iterations)
                        .doFinal(in.readAllBytes());
                return readKey(new DataInputStream(new ByteArrayInputStream(plain)));
            } catch (IOException | GeneralSecurityException | RuntimeException e) {
                UnrecoverableKeyException u = new UnrecoverableKeyException("no match");
                u.initCause(e);
                throw u;
            }
        }

        // ---- entries ----

        @Override
        public synchronized Key engineGetKey(String alias, char[] password)
                throws UnrecoverableKeyException {
            Entry entry = entries.get(alias);
            if (entry == null || entry.type == CERTIFICATE) {
                return null;
            }
            if (entry.obj instanceof Key key) {
                return key;
            }
            if (entry.type == SEALED) {
                return unseal((byte[]) entry.obj, password);
            }
            // A SECRET entry holds the caller's own encoding, which Bouncy Castle can't open.
            throw new UnrecoverableKeyException("key " + alias + " is stored as bytes");
        }

        @Override
        public synchronized Certificate[] engineGetCertificateChain(String alias) {
            Entry entry = entries.get(alias);
            return entry == null ? null : entry.chain;
        }

        @Override
        public synchronized Certificate engineGetCertificate(String alias) {
            Entry entry = entries.get(alias);
            if (entry == null) {
                return null;
            }
            if (entry.type == CERTIFICATE) {
                return (Certificate) entry.obj;
            }
            return entry.chain == null ? null : entry.chain[0];
        }

        @Override
        public synchronized Date engineGetCreationDate(String alias) {
            Entry entry = entries.get(alias);
            return entry == null ? null : entry.date;
        }

        @Override
        public synchronized void engineSetKeyEntry(String alias, Key key, char[] password,
                Certificate[] chain) throws KeyStoreException {
            if (key instanceof PrivateKey && chain == null) {
                throw new KeyStoreException("no certificate chain for private key");
            }
            try {
                entries.put(alias, new Entry(SEALED, new Date(), seal(key, password), chain));
            } catch (IOException e) {
                throw new KeyStoreException(e.toString(), e);
            }
        }

        @Override
        public synchronized void engineSetKeyEntry(String alias, byte[] key,
                Certificate[] chain) {
            entries.put(alias, new Entry(SECRET, new Date(), key.clone(), chain));
        }

        @Override
        public synchronized void engineSetCertificateEntry(String alias, Certificate cert)
                throws KeyStoreException {
            Entry entry = entries.get(alias);
            if (entry != null && entry.type != CERTIFICATE) {
                throw new KeyStoreException("key store already has a key entry with alias "
                        + alias);
            }
            entries.put(alias, new Entry(CERTIFICATE, new Date(), cert, null));
        }

        @Override
        public synchronized void engineDeleteEntry(String alias) {
            entries.remove(alias);
        }

        @Override
        public synchronized Enumeration<String> engineAliases() {
            return Collections.enumeration(new ArrayList<>(entries.keySet()));
        }

        @Override
        public synchronized boolean engineContainsAlias(String alias) {
            return entries.containsKey(alias);
        }

        @Override
        public synchronized int engineSize() {
            return entries.size();
        }

        @Override
        public synchronized boolean engineIsKeyEntry(String alias) {
            Entry entry = entries.get(alias);
            return entry != null && entry.type != CERTIFICATE;
        }

        @Override
        public synchronized boolean engineIsCertificateEntry(String alias) {
            Entry entry = entries.get(alias);
            return entry != null && entry.type == CERTIFICATE;
        }

        @Override
        public synchronized String engineGetCertificateAlias(Certificate cert) {
            for (Map.Entry<String, Entry> e : entries.entrySet()) {
                Entry entry = e.getValue();
                Certificate c = entry.type == CERTIFICATE ? (Certificate) entry.obj
                        : entry.chain == null ? null : entry.chain[0];
                if (cert.equals(c)) {
                    return e.getKey();
                }
            }
            return null;
        }
    }

    /** Feeds what is read through it to a MAC. */
    private static final class MacInput extends java.io.FilterInputStream {
        private final Mac mac;

        MacInput(InputStream in, Mac mac) {
            super(in);
            this.mac = mac;
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) {
                mac.update((byte) b);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) {
                mac.update(b, off, n);
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            throw new IOException("skip");
        }
    }
}
