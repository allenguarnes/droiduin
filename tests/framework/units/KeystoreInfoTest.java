import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Security;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Date;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.SecretKeySpec;

import droiduin.security.KeystoreProvider;

/**
 * {@link KeyInfo} of {@code AndroidKeyStore} keys through its key factories: what a key was
 * generated or imported with, also after a reload from disk; everything for a store written
 * before that was kept; and no key material, nor keys from outside the store.
 */
public class KeystoreInfoTest {
    private static final String STORE = "AndroidKeyStore";

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static void list(String[] got, String... want) {
        check(Arrays.equals(got, want), Arrays.toString(got) + " != " + Arrays.toString(want));
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory(Path.of("target/unittest"), "keystore-info").toFile();
        KeystoreProvider.init(dir);
        Security.addProvider(new KeystoreProvider());
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);

        KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA", STORE);
        pairs.initialize(new KeyGenParameterSpec.Builder("rsa",
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                .setKeyValidityStart(new Date(5000)).build());
        KeyPair rsa = pairs.generateKeyPair();
        KeyGenerator macs = KeyGenerator.getInstance("HmacSHA256", STORE);
        macs.init(new KeyGenParameterSpec.Builder("mac", KeyProperties.PURPOSE_SIGN).build());
        macs.generateKey();
        store.setEntry("aes", new KeyStore.SecretKeyEntry(new SecretKeySpec(new byte[32], "AES")),
                new KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        store.setCertificateEntry("cert", store.getCertificate("rsa")); // an entry with no key

        KeystoreProvider.init(dir); // read back from disk
        KeyFactory factory = KeyFactory.getInstance("RSA", STORE);
        PrivateKey key = (PrivateKey) store.getKey("rsa", null);
        KeyInfo info = factory.getKeySpec(key, KeyInfo.class);
        check(info.getKeystoreAlias().equals("rsa") && info.getKeySize() == 2048
                && info.getOrigin() == KeyProperties.ORIGIN_GENERATED
                && info.getPurposes() == 3, "rsa");
        list(info.getEncryptionPaddings(), KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1);
        list(info.getSignaturePaddings());
        list(info.getDigests(), KeyProperties.DIGEST_SHA256);
        check(info.getKeyValidityStart().getTime() == 5000
                && info.getKeyValidityForConsumptionEnd() == null, "validity");
        check(!info.isUserAuthenticationRequired() && info.isInsideSecureHardware()
                && info.getSecurityLevel() == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
                "security level");
        list(secret(store, "mac").getDigests(), KeyProperties.DIGEST_SHA256);
        KeyInfo aes = secret(store, "aes");
        check(aes.getOrigin() == KeyProperties.ORIGIN_IMPORTED && aes.getKeySize() == 256, "aes");
        list(aes.getBlockModes(), KeyProperties.BLOCK_MODE_GCM);

        check(Arrays.equals(factory.getKeySpec(rsa.getPublic(), X509EncodedKeySpec.class)
                .getEncoded(), rsa.getPublic().getEncoded()), "public key spec");
        refused(factory, key, PKCS8EncodedKeySpec.class);
        KeyPair other = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        refused(factory, other.getPrivate(), KeyInfo.class);
        // The platform's own factory still comes first for ordinary keys.
        KeyFactory plain = KeyFactory.getInstance("RSA");
        check(plain.generatePrivate(new PKCS8EncodedKeySpec(other.getPrivate().getEncoded()))
                .equals(other.getPrivate()), "ordinary factory");

        // A store from before limits were kept: the file ends before them.
        Path file = dir.toPath().resolve(".droiduin_keystore");
        byte[] all = Files.readAllBytes(file);
        int end = new String(all, "ISO-8859-1").lastIndexOf("LIMS");
        check(end > 0, "limits in the file");
        Files.write(file, Arrays.copyOf(all, end));
        KeystoreProvider.init(dir);
        info = factory.getKeySpec((PrivateKey) store.getKey("rsa", null), KeyInfo.class);
        check(info.getOrigin() == KeyProperties.ORIGIN_UNKNOWN && info.getPurposes() == 3, "old");
        check(Arrays.asList(info.getEncryptionPaddings())
                .contains(KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1), "old paddings");
        System.out.println("ok keystore key info");
    }

    private static KeyInfo secret(KeyStore store, String alias) throws Exception {
        SecretKey key = (SecretKey) store.getKey(alias, null);
        return (KeyInfo) SecretKeyFactory.getInstance(key.getAlgorithm(), STORE)
                .getKeySpec(key, KeyInfo.class);
    }

    private static void refused(KeyFactory factory, PrivateKey key,
            Class<? extends java.security.spec.KeySpec> spec) {
        try {
            factory.getKeySpec(key, spec);
            check(false, spec + " given");
        } catch (InvalidKeySpecException expected) {
        }
    }
}
