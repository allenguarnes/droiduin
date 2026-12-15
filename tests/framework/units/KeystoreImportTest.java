import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import android.security.keystore.WrappedKeyEntry;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

import droiduin.security.KeystoreProvider;

/**
 * Keys imported into the {@code AndroidKeyStore}: a {@link WrappedKeyEntry} (AES and HMAC keys
 * usable after the import and after a reload from disk; refused without the wrapping key, with a
 * key that lacks {@code PURPOSE_WRAP_KEY}, and with malformed wrappers, each with KeyMint's
 * error code and nothing stored), the purposes a key keeps, a store written before purposes were
 * kept, and the protection parameters {@code setEntry} takes.
 */
public class KeystoreImportTest {
    private static final String RSA_OAEP = "RSA/ECB/OAEPPadding";
    private static final int AES = 32;
    private static final int HMAC = 128;
    private static final int RAW = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static KeyStore sStore;

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory(Path.of("target/unittest"), "keystore");
        KeystoreProvider.init(dir.toFile());
        Security.addProvider(new KeystoreProvider());
        sStore = KeyStore.getInstance("AndroidKeyStore");
        sStore.load(null);

        PublicKey wrapping = generate("wrapping", KeyProperties.PURPOSE_WRAP_KEY);
        imports(wrapping, dir.toFile());
        refusals(wrapping);
        purposes(dir);
        protection();
        specChecks();
        System.out.println("ok keystore import");
    }

    private static void imports(PublicKey wrapping, File dir) throws Exception {
        byte[] aes = random(32);
        set("aes", wrap(wrapping, RAW, auths(AES, -1, 0, 1), aes), "wrapping");
        SecretKey key = (SecretKey) sStore.getKey("aes", null);
        check(key.getAlgorithm().equals("AES"), "algorithm " + key.getAlgorithm());
        check(sStore.isKeyEntry("aes") && sStore.getCertificate("aes") == null, "AES entry kind");
        roundTrip(key, aes);

        // From disk, as another process of the app reads it.
        KeystoreProvider.init(dir);
        roundTrip(((KeyStore.SecretKeyEntry) sStore.getEntry("aes", null)).getSecretKey(), aes);

        byte[] hmac = random(32);
        set("hmac", wrap(wrapping, RAW, auths(HMAC, 4, 2, 3), hmac), "wrapping");
        Mac stored = Mac.getInstance("HmacSHA256");
        stored.init(sStore.getKey("hmac", null));
        Mac plain = Mac.getInstance("HmacSHA256");
        plain.init(new SecretKeySpec(hmac, "HmacSHA256"));
        check(Arrays.equals(stored.doFinal(aes), plain.doFinal(aes)), "HMAC of the imported key");
    }

    private static void roundTrip(SecretKey imported, byte[] original) throws Exception {
        byte[] note = "note".getBytes("UTF-8");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, imported);
        byte[] iv = c.getIV();
        byte[] box = c.doFinal(note);
        c.init(Cipher.DECRYPT_MODE, imported, new GCMParameterSpec(128, iv));
        check(Arrays.equals(c.doFinal(box), note), "decrypt with the imported key");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(original, "AES"),
                new GCMParameterSpec(128, iv));
        check(Arrays.equals(c.doFinal(box), note), "decrypt with the original key");
    }

    private static void refusals(PublicKey wrapping) throws Exception {
        byte[] auths = auths(AES, -1, 0, 1);
        byte[] good = wrap(wrapping, RAW, auths, random(16));
        refused(7, good, "nowhere");

        PublicKey decrypting = generate("decrypting",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT);
        refused(-3, wrap(decrypting, RAW, auths, random(16)), "decrypting");

        refused(-38, new byte[0], "wrapping");
        refused(-38, new byte[] {1, 2, 3}, "wrapping");
        refused(-38, Arrays.copyOf(good, good.length - 1), "wrapping");
        refused(-38, Arrays.copyOf(good, good.length + 1), "wrapping");
        byte[] tampered = good.clone();
        tampered[good.length - 1] ^= 1; // the GCM tag
        refused(-30, tampered, "wrapping");
        // Wrapped for another key: the transport key doesn't decrypt.
        refused(-1000, wrap(decrypting, RAW, auths, random(16)), "wrapping");

        refused(-6, wrap(wrapping, RAW, auths, random(15)), "wrapping");
        refused(-6, wrap(wrapping, RAW, auths, new byte[0]), "wrapping");
        refused(-17, wrap(wrapping, 1, auths, random(16)), "wrapping");
        refused(-4, wrap(wrapping, RAW, auths(77, -1, 0), random(16)), "wrapping");
        refused(-12, wrap(wrapping, RAW, auths(HMAC, -1, 2), random(16)), "wrapping");

        try {
            sStore.setEntry("bad", entry(good, "wrapping"),
                    new KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT).build());
            check(false, "protection parameters accepted with a wrapped key");
        } catch (KeyStoreException expected) {
        }
        check(!sStore.containsAlias("bad"), "a refused import left an entry");
    }

    /** {@code setEntry} fails with KeyMint's (or keystore2's) error {@code code}. */
    private static void refused(int code, byte[] wrapped, String wrappingAlias) throws Exception {
        try {
            set("bad", wrapped, wrappingAlias);
        } catch (KeyStoreException e) {
            check(e.getMessage().equals("Failed to import wrapped key. Keystore error code: "
                    + code), "expected " + code + ": " + e.getMessage());
            check(!sStore.containsAlias("bad"), "entry stored after error " + code);
            return;
        }
        check(false, "imported, expected error " + code);
    }

    private static void purposes(Path dir) throws Exception {
        // A key's new certificate chain keeps its purposes.
        PrivateKey key = (PrivateKey) sStore.getKey("wrapping", null);
        Certificate[] chain = sStore.getCertificateChain("wrapping");
        sStore.setKeyEntry("wrapping", key, null, chain);
        PublicKey pub = chain[0].getPublicKey();
        byte[] wrapped = wrap(pub, RAW, auths(AES, -1, 0, 1), random(16));
        set("again", wrapped, "wrapping");

        // The same key imported: to wrap only when its protection says so.
        sStore.setKeyEntry("plain", key, null, chain);
        refused(-3, wrapped, "plain");
        sStore.setEntry("plain", new KeyStore.PrivateKeyEntry(key, chain),
                new KeyProtection.Builder(KeyProperties.PURPOSE_WRAP_KEY).build());
        set("again", wrapped, "plain");

        // A store from before purposes were kept: its keys may be used for anything.
        generate("old", KeyProperties.PURPOSE_DECRYPT);
        PublicKey old = sStore.getCertificate("old").getPublicKey();
        byte[] forOld = wrap(old, RAW, auths(AES, -1, 0, 1), random(16));
        refused(-3, forOld, "old");
        Path file = dir.resolve(".droiduin_keystore");
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(bytes, bytes.length - 4 - 4 * sStore.size()));
        KeystoreProvider.init(dir.toFile());
        set("again", forOld, "old");
    }

    private static void protection() throws Exception {
        SecretKey key = new SecretKeySpec(random(16), "AES");
        KeyStore.SecretKeyEntry entry = new KeyStore.SecretKeyEntry(key);
        KeyStore.ProtectionParameter[] unsupported = {
                null, new KeyStore.PasswordProtection("p".toCharArray())};
        for (KeyStore.ProtectionParameter param : unsupported) {
            try {
                sStore.setEntry("secret", entry, param);
                check(false, "secret key imported with " + param);
            } catch (KeyStoreException expected) {
            }
        }
        sStore.setEntry("secret", entry,
                new KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT).build());
        check(key.equals(sStore.getKey("secret", null)), "secret key import");
        sStore.setKeyEntry("secret", sStore.getKey("secret", null), null, null);
    }

    private static void specChecks() {
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder("a",
                KeyProperties.PURPOSE_SIGN);
        throwsIae(() -> b.setKeySize(-1), "key size");
        throwsIae(() -> b.setMaxUsageCount(0), "usage count");
        throwsIae(() -> new KeyGenParameterSpec.Builder("a", 0)
                .setCertificateNotBefore(new java.util.Date(2))
                .setCertificateNotAfter(new java.util.Date(1)).build(), "certificate dates");
        check(!b.setMgf1Digests().build().isMgf1DigestsSpecified(), "no MGF1 digests");
        check(b.setAttestationChallenge(new byte[1]).build().getCertificateSubject().getName()
                .equals("CN=Android Keystore Key"), "attestation certificate subject");
    }

    private static void throwsIae(Runnable r, String what) {
        try {
            r.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        check(false, what + " accepted");
    }

    private static PublicKey generate(String alias, int purposes) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        g.initialize(new KeyGenParameterSpec.Builder(alias, purposes)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                .build());
        return g.generateKeyPair().getPublic();
    }

    private static void set(String alias, byte[] wrapped, String wrappingAlias)
            throws KeyStoreException {
        sStore.setEntry(alias, entry(wrapped, wrappingAlias), null);
    }

    private static WrappedKeyEntry entry(byte[] wrapped, String wrappingAlias) {
        return new WrappedKeyEntry(wrapped, wrappingAlias, RSA_OAEP,
                new KeyGenParameterSpec.Builder(wrappingAlias, KeyProperties.PURPOSE_WRAP_KEY)
                        .setDigests(KeyProperties.DIGEST_SHA256).build());
    }

    /** An {@code AuthorizationList}: KeyMint purposes, algorithm and digest (-1 for none). */
    private static byte[] auths(int algorithm, int digest, int... purposes) {
        byte[][] set = new byte[purposes.length][];
        for (int i = 0; i < set.length; i++) set[i] = integer(purposes[i]);
        byte[] list = concat(tlv(0xa1, tlv(0x31, set)), tlv(0xa2, integer(algorithm)));
        return tlv(0x30, digest == -1 ? list
                : concat(list, tlv(0xa5, tlv(0x31, integer(digest)))));
    }

    /** A {@code SecureKeyWrapper} of {@code key} for the RSA key {@code wrapping}. */
    private static byte[] wrap(PublicKey wrapping, int format, byte[] auths, byte[] key)
            throws Exception {
        byte[] transport = random(32);
        byte[] iv = random(12);
        Cipher rsa = Cipher.getInstance(RSA_OAEP);
        rsa.init(Cipher.ENCRYPT_MODE, wrapping, new OAEPParameterSpec("SHA-256", "MGF1",
                MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
        byte[] description = tlv(0x30, integer(format), auths);
        Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
        gcm.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(transport, "AES"),
                new GCMParameterSpec(128, iv));
        gcm.updateAAD(description);
        byte[] sealed = gcm.doFinal(key);
        int body = sealed.length - 16;
        return tlv(0x30, integer(0), tlv(4, rsa.doFinal(transport)), tlv(4, iv), description,
                tlv(4, Arrays.copyOf(sealed, body)),
                tlv(4, Arrays.copyOfRange(sealed, body, sealed.length)));
    }

    private static byte[] integer(int value) {
        return tlv(2, java.math.BigInteger.valueOf(value).toByteArray());
    }

    private static byte[] tlv(int tag, byte[]... parts) {
        byte[] body = concat(parts);
        int n = body.length;
        byte[] head = n < 0x80 ? new byte[] {(byte) tag, (byte) n}
                : new byte[] {(byte) tag, (byte) 0x82, (byte) (n >> 8), (byte) n};
        return concat(head, body);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
