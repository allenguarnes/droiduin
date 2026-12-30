import android.hardware.biometrics.BiometricManager.Authenticators;
import android.hardware.biometrics.BiometricPrompt;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import android.security.keystore.UserNotAuthenticatedException;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.PrivateKey;
import java.security.ProviderException;
import java.security.Security;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import droiduin.security.CipherProvider;
import droiduin.security.KeystoreProvider;

/**
 * {@code AndroidKeyStore} keys that need user authentication, over {@link HostAuthTest}'s
 * stand-in for the desktop's: refused on a device that isn't secure, described by their
 * {@link KeyInfo} (also from disk, and from a file written before that was kept), without
 * material, and usable only once the user authenticated: within the validity duration, or for
 * the one operation {@code BiometricPrompt} authenticated.
 */
public class AuthKeystoreTest {
    private static final String STORE = "AndroidKeyStore";
    private static final int CREDENTIAL = KeyProperties.AUTH_DEVICE_CREDENTIAL;
    private static final int BIOMETRIC = KeyProperties.AUTH_BIOMETRIC_STRONG;
    private static final int EITHER = CREDENTIAL | BIOMETRIC;
    private static final byte[] NOTE = "note".getBytes();

    private static KeyStore sStore;

    interface Step {
        void run() throws Exception;
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    /** {@code step} throws a {@code type} that is or is caused by the missing authentication. */
    static void unauthenticated(Class<? extends Exception> type, String what, Step step)
            throws Exception {
        try {
            step.run();
        } catch (Exception e) {
            Throwable root = e;
            while (root.getCause() != null) root = root.getCause();
            if (type.isInstance(e) && root instanceof UserNotAuthenticatedException) return;
            throw new AssertionError(what, e);
        }
        check(false, what + ": not refused");
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory(Path.of("target/unittest"), "keystore-auth").toFile();
        KeystoreProvider.init(dir);
        // As in an app: ours before the JDK's ciphers, the keystore last.
        Security.insertProviderAt(new CipherProvider(), 1);
        Security.addProvider(new KeystoreProvider());
        sStore = KeyStore.getInstance(STORE);
        sStore.load(null);

        insecure();
        HostAuthTest.mock();
        HostAuthTest.available = HostAuthTest.CREDENTIAL | HostAuthTest.BIOMETRIC;
        timed();
        perUseCipher();
        perUseCbc();
        perUseRsa();
        perUseSignature("EC", "SHA256withECDSA");
        perUseSignature("RSA", "SHA256withRSA");
        perUseSignature("RSA", "NONEwithRSA");
        perUseMac();
        agreement();
        timedAgreement();
        perUseAgreement();
        types();
        imported();
        opaque();
        stored(dir);
        ordinary();
        HostAuthTest.available = HostAuthTest.BIOMETRIC;
        secret("finger", "AES", 0, BIOMETRIC); // an enrolled finger will do
        System.out.println("ok keystore user authentication");
    }

    private static KeyGenParameterSpec spec(String alias, int purposes, int seconds, int types) {
        return new KeyGenParameterSpec.Builder(alias, purposes)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(seconds, types).build();
    }

    private static SecretKey secret(String alias, String algorithm, int seconds, int types)
            throws Exception {
        KeyGenerator g = KeyGenerator.getInstance(algorithm, STORE);
        g.init(spec(alias, 15, seconds, types));
        return g.generateKey();
    }

    private static KeyPair pair(String alias, String algorithm, int seconds) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(algorithm, STORE);
        g.initialize(spec(alias, 15, seconds, EITHER));
        return g.generateKeyPair();
    }

    private static Cipher encrypt(SecretKey key) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        return c;
    }

    private static void authenticate(int type, BiometricPrompt.CryptoObject crypto)
            throws Exception {
        HostAuthTest.answer = type;
        String result = HostAuthTest.ask(HostAuthTest.prompt(
                Authenticators.BIOMETRIC_STRONG | Authenticators.DEVICE_CREDENTIAL), crypto);
        check(result.equals("ok " + type + " " + (crypto != null)), result);
    }

    private static void insecure() throws Exception {
        for (int seconds : new int[] {0, 60}) {
            try {
                secret("insecure", "AES", seconds, EITHER);
                check(false, "created on an insecure device");
            } catch (InvalidAlgorithmParameterException e) {
                check(e.getCause() instanceof IllegalStateException && e.getCause().getMessage()
                        .startsWith("Secure lock screen must be enabled"), "" + e);
            }
        }
        try {
            importKey("insecure", 60);
            check(false, "imported on an insecure device");
        } catch (KeyStoreException e) {
            check(e.getCause() instanceof IllegalStateException, "" + e);
        }
        check(!sStore.containsAlias("insecure"), "stored on an insecure device");
    }

    private static void timed() throws Exception {
        SecretKey key = secret("timed", "AES", 2, CREDENTIAL);
        SecretKey mac = secret("timed mac", "HmacSHA256", 60, CREDENTIAL);
        KeyPair ec = pair("timed ec", "EC", 60);
        Class<UserNotAuthenticatedException> no = UserNotAuthenticatedException.class;
        unauthenticated(no, "timed cipher", () -> encrypt(key));
        unauthenticated(no, "timed mac", () -> Mac.getInstance("HmacSHA256").init(mac));
        unauthenticated(no, "timed signature",
                () -> Signature.getInstance("SHA256withECDSA").initSign(ec.getPrivate()));

        HostAuthTest.answer = -BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
        HostAuthTest.ask(HostAuthTest.prompt(Authenticators.DEVICE_CREDENTIAL), null);
        unauthenticated(no, "dismissed", () -> encrypt(key));
        authenticate(BIOMETRIC, null);
        unauthenticated(no, "the other type", () -> encrypt(key));
        HostAuthTest.answer = -BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED;
        HostAuthTest.reset();
        check(!BiometricPrompt.confirmDeviceCredential(), "confirmation dismissed");
        unauthenticated(no, "confirmation dismissed", () -> encrypt(key));

        HostAuthTest.answer = CREDENTIAL;
        HostAuthTest.reset();
        check(BiometricPrompt.confirmDeviceCredential(), "confirmed"); // KeyguardManager's
        Cipher begun = encrypt(key);
        byte[] box = begun.doFinal(NOTE);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, begun.getIV()));
        check(Arrays.equals(c.doFinal(box), NOTE), "timed round trip");
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(mac);
        check(m.doFinal(NOTE).length == 32 && m.doFinal(NOTE).length == 32, "timed mac");

        Cipher late = encrypt(key);
        Thread.sleep(2100);
        unauthenticated(no, "expired", () -> encrypt(key));
        // As in KeyMint, the time is checked when an operation begins.
        check(late.doFinal(NOTE).length == NOTE.length + 16, "begun in time");
    }

    private static void perUseCipher() throws Exception {
        SecretKey key = secret("aes", "AES", 0, EITHER);
        authenticate(CREDENTIAL, null); // of no use to it
        Cipher c = encrypt(key);
        Cipher other = encrypt(key);
        unauthenticated(IllegalBlockSizeException.class, "cipher", () -> c.doFinal(NOTE));
        Cipher wrapper = Cipher.getInstance("AES/GCM/NoPadding");
        wrapper.init(Cipher.WRAP_MODE, key);
        unauthenticated(InvalidKeyException.class, "wrap",
                () -> wrapper.wrap(new SecretKeySpec(new byte[16], "AES")));
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(c));
        c.updateAAD(NOTE);
        byte[] start = c.update(NOTE);
        byte[] end = c.doFinal(NOTE);
        unauthenticated(IllegalBlockSizeException.class, "other", () -> other.doFinal(NOTE));

        Cipher d = Cipher.getInstance("AES/GCM/NoPadding");
        d.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, c.getIV()));
        authenticate(BIOMETRIC, new BiometricPrompt.CryptoObject(d));
        d.updateAAD(NOTE);
        if (start != null) d.update(start);
        check(new String(d.doFinal(end)).equals("notenote"), "cipher round trip");

        // Data given before the authentication is never left out silently.
        Cipher early = encrypt(key);
        check(early.update(NOTE) == null, "early update");
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(early));
        unauthenticated(IllegalBlockSizeException.class, "early", () -> early.doFinal(NOTE));

        // Initialized again while the user is asked, or after: another operation.
        Cipher again = encrypt(key);
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(again));
        again.init(Cipher.ENCRYPT_MODE, key);
        unauthenticated(IllegalBlockSizeException.class, "init again", () -> again.doFinal(NOTE));

        // The same cipher with an ordinary key needs nobody.
        again.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(new byte[16], "AES"));
        check(again.doFinal(NOTE).length == NOTE.length + 16, "ordinary key after");
    }

    /** A mode in which the JDK's cipher goes on after its result: one authentication, one use. */
    private static void perUseCbc() throws Exception {
        SecretKey key = secret("cbc", "AES", 0, EITHER);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS7Padding");
        c.init(Cipher.ENCRYPT_MODE, key);
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(c));
        try {
            c.doFinal(NOTE, 0, NOTE.length, new byte[1], 0);
            check(false, "short output taken");
        } catch (javax.crypto.ShortBufferException expected) {
        }
        check(c.doFinal(NOTE).length == 16, "after a short output");
        unauthenticated(IllegalBlockSizeException.class, "twice", () -> c.doFinal(NOTE));
    }

    private static void perUseRsa() throws Exception {
        KeyPair rsa = pair("rsa", "RSA", 0);
        for (String padding : new String[] {"PKCS1Padding", "OAEPWithSHA-256AndMGF1Padding"}) {
            Cipher c = Cipher.getInstance("RSA/ECB/" + padding);
            c.init(Cipher.ENCRYPT_MODE, rsa.getPublic()); // public keys need nobody
            byte[] box = c.doFinal(NOTE);
            Cipher d = Cipher.getInstance("RSA/ECB/" + padding);
            d.init(Cipher.DECRYPT_MODE, rsa.getPrivate());
            unauthenticated(IllegalBlockSizeException.class, padding, () -> d.doFinal(box));
            authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(d));
            check(Arrays.equals(d.doFinal(box), NOTE), padding + " round trip");
        }
    }

    private static void perUseSignature(String algorithm, String name) throws Exception {
        KeyPair pair = pair(name, algorithm, 0);
        PrivateKey key = (PrivateKey) sStore.getKey(name, null);
        check(key.equals(pair.getPrivate()), "stored key");
        Signature s = Signature.getInstance(name);
        s.initSign(key);
        unauthenticated(SignatureException.class, name + " update", () -> s.update(NOTE));
        unauthenticated(SignatureException.class, name + " sign", s::sign);
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(s));
        s.update(NOTE);
        byte[] signed = s.sign();
        Signature v = Signature.getInstance(name);
        v.initVerify(sStore.getCertificate(name));
        v.update(NOTE);
        check(v.verify(signed), name + " verifies");
        unauthenticated(SignatureException.class, name + " twice", () -> s.update(NOTE));
        s.initVerify(pair.getPublic());
        s.update(NOTE);
        check(s.verify(signed), name + " verifies with the same object");
    }

    private static void perUseMac() throws Exception {
        SecretKey key = secret("mac", "HmacSHA256", 0, EITHER);
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(key);
        unauthenticated(ProviderException.class, "mac update", () -> m.update(NOTE));
        unauthenticated(ProviderException.class, "mac", m::doFinal);
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(m));
        m.update(NOTE);
        check(m.doFinal().length == 32, "mac");
        unauthenticated(ProviderException.class, "mac twice", () -> m.doFinal(NOTE));
    }

    private static KeyPair agreeing(String alias, int purposes, int seconds) throws Exception {
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(alias, purposes);
        if (seconds >= 0) {
            b.setUserAuthenticationRequired(true).setUserAuthenticationParameters(seconds, EITHER);
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC", STORE);
        g.initialize(b.build());
        return g.generateKeyPair();
    }

    /** Someone else's key pair on the same curve. */
    private static KeyPair peer() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    /** The secret as the peer computes it. */
    private static byte[] secret(KeyPair peer, KeyPair ours) throws Exception {
        KeyAgreement a = KeyAgreement.getInstance("ECDH");
        a.init(peer.getPrivate());
        a.doPhase(ours.getPublic(), true);
        return a.generateSecret();
    }

    private static void refusedKey(KeyAgreement a, java.security.Key key, String what)
            throws Exception {
        try {
            a.init(key);
        } catch (InvalidKeyException expected) {
            try {
                a.generateSecret();
            } catch (IllegalStateException alsoExpected) {
                return; // not with the key before
            }
        }
        check(false, what + " taken");
    }

    /** Keys that need nobody, by the provider's name and without. */
    private static void agreement() throws Exception {
        KeyPair peer = peer();
        KeyPair ours = agreeing("agree", KeyProperties.PURPOSE_AGREE_KEY, -1);
        byte[] want = secret(peer, ours);
        KeyAgreement a = KeyAgreement.getInstance("ECDH", STORE);
        PrivateKey key = (PrivateKey) sStore.getKey("agree", null);
        a.init(key);
        a.doPhase(peer.getPublic(), true);
        check(Arrays.equals(a.generateSecret(), want), "agreed");
        a.doPhase(peer.getPublic(), true); // still initialized
        SecretKey aes = a.generateSecret("AES");
        check(aes.getAlgorithm().equals("AES") && Arrays.equals(aes.getEncoded(), want),
                "agreed key");
        a.doPhase(peer.getPublic(), true);
        try {
            a.generateSecret(new byte[31], 0);
            check(false, "short output taken");
        } catch (javax.crypto.ShortBufferException expected) {
        }
        byte[] out = new byte[33];
        check(a.generateSecret(out, 1) == 32
                && Arrays.equals(Arrays.copyOfRange(out, 1, 33), want), "agreed into an array");

        a.doPhase(peer.getPublic(), true);
        refusedKey(a, agreeing("sign only", KeyProperties.PURPOSE_SIGN, -1).getPrivate(),
                "a key for signing");
        refusedKey(a, agreeing("sign only", KeyProperties.PURPOSE_SIGN, 0).getPrivate(),
                "an authenticated key for signing");
        refusedKey(a, peer.getPrivate(), "a key from outside the store");
        refusedKey(a, ours.getPublic(), "a public key");

        KeyAgreement plain = KeyAgreement.getInstance("ECDH");
        plain.init(key);
        plain.doPhase(peer.getPublic(), true);
        check(plain.getProvider().getName().equals("SunEC")
                && Arrays.equals(plain.generateSecret(), want), "agreed by the JDK's");
    }

    private static KeyAgreement ecdh(boolean named) throws Exception {
        return named ? KeyAgreement.getInstance("ECDH", STORE) : KeyAgreement.getInstance("ECDH");
    }

    private static void timedAgreement() throws Exception {
        KeyPair peer = peer();
        KeyPair ours = agreeing("timed agree", KeyProperties.PURPOSE_AGREE_KEY, 1);
        Thread.sleep(1100); // past the authentications of the tests before
        for (boolean named : new boolean[] {true, false}) {
            KeyAgreement early = ecdh(named);
            unauthenticated(UserNotAuthenticatedException.class, "timed agreement",
                    () -> early.init(ours.getPrivate()));
            authenticate(CREDENTIAL, null);
            // The JDK tries its providers only once per object that names none.
            KeyAgreement a = named ? early : ecdh(false);
            a.init(ours.getPrivate());
            check(a.getProvider().getName().equals(STORE), "" + a.getProvider());
            Thread.sleep(1100); // the time is checked when an operation begins
            a.doPhase(peer.getPublic(), true);
            check(Arrays.equals(a.generateSecret(), secret(peer, ours)), "timed agreement");
            unauthenticated(ProviderException.class, "timed agreement expired",
                    () -> a.doPhase(peer.getPublic(), true));
        }
    }

    private static void perUseAgreement() throws Exception {
        KeyPair peer = peer();
        KeyPair ours = agreeing("per use agree", KeyProperties.PURPOSE_AGREE_KEY, 0);
        for (boolean named : new boolean[] {true, false}) {
            KeyAgreement a = ecdh(named);
            a.init(ours.getPrivate());
            authenticate(CREDENTIAL, null); // of no use to it
            unauthenticated(ProviderException.class, "agreement phase",
                    () -> a.doPhase(peer.getPublic(), true));
            unauthenticated(ProviderException.class, "agreement", a::generateSecret);
            BiometricPrompt.CryptoObject crypto = new BiometricPrompt.CryptoObject(a);
            check(crypto.getKeyAgreement() == a, "crypto object");
            authenticate(BIOMETRIC, crypto);
            a.doPhase(peer.getPublic(), true);
            check(Arrays.equals(a.generateSecret(), secret(peer, ours)), "per use agreement");
            unauthenticated(ProviderException.class, "agreement twice",
                    () -> a.doPhase(peer.getPublic(), true));

            // Initialized again after the authentication: another operation.
            authenticate(BIOMETRIC, crypto);
            a.init(ours.getPrivate());
            unauthenticated(ProviderException.class, "agreement init again",
                    () -> a.doPhase(peer.getPublic(), true));
        }
    }

    /** The password doesn't unlock a key for biometrics only. */
    private static void types() throws Exception {
        Cipher c = encrypt(secret("biometric", "AES", 0, BIOMETRIC));
        authenticate(CREDENTIAL, new BiometricPrompt.CryptoObject(c));
        unauthenticated(IllegalBlockSizeException.class, "password", () -> c.doFinal(NOTE));
        authenticate(BIOMETRIC, new BiometricPrompt.CryptoObject(c));
        check(c.doFinal(NOTE).length == NOTE.length + 16, "finger");
    }

    private static void importKey(String alias, int seconds) throws Exception {
        sStore.setEntry(alias, new KeyStore.SecretKeyEntry(new SecretKeySpec(new byte[16], "AES")),
                new KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT)
                        .setUserAuthenticationRequired(true)
                        .setUserAuthenticationParameters(seconds, EITHER).build());
    }

    private static void imported() throws Exception {
        importKey("imported", 0);
        SecretKey key = ((KeyStore.SecretKeyEntry) sStore.getEntry("imported", null))
                .getSecretKey();
        Cipher c = encrypt(key);
        unauthenticated(IllegalBlockSizeException.class, "imported", () -> c.doFinal(NOTE));
    }

    /** No material, and no way to drop the requirement by storing the key again. */
    private static void opaque() throws Exception {
        SecretKey key = (SecretKey) sStore.getKey("aes", null);
        check(key.getEncoded() == null && key.getFormat() == null, "secret material");
        PrivateKey rsa = (PrivateKey) sStore.getKey("rsa", null);
        check(rsa.getEncoded() == null
                && !(rsa instanceof java.security.interfaces.RSAPrivateKey), "private material");
        try {
            new java.io.ObjectOutputStream(new java.io.ByteArrayOutputStream()).writeObject(key);
            check(false, "serialized");
        } catch (java.io.NotSerializableException expected) {
        }
        KeyProtection open = new KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT).build();
        for (String alias : new String[] {"aes", "copy"}) {
            try {
                sStore.setEntry(alias, new KeyStore.SecretKeyEntry(key), open);
                check(false, "stored again as " + alias);
            } catch (KeyStoreException expected) {
            }
        }
        java.security.cert.Certificate[] chain = sStore.getCertificateChain("rsa");
        try {
            sStore.setKeyEntry("copy", rsa, null, chain);
            check(false, "private key copied");
        } catch (KeyStoreException expected) {
        }
        sStore.setEntry("rsa", new KeyStore.PrivateKeyEntry(rsa, chain), open);
        check(sStore.getKey("rsa", null).equals(rsa), "a new chain keeps the requirement");
    }

    private static KeyInfo info(String alias) throws Exception {
        SecretKey key = (SecretKey) sStore.getKey(alias, null);
        return (KeyInfo) SecretKeyFactory.getInstance(key.getAlgorithm(), STORE)
                .getKeySpec(key, KeyInfo.class);
    }

    private static void info(String alias, boolean required, int seconds, int type)
            throws Exception {
        KeyInfo info = info(alias);
        check(info.getKeystoreAlias().equals(alias)
                && info.isUserAuthenticationRequired() == required
                && info.getUserAuthenticationValidityDurationSeconds() == seconds
                && info.getUserAuthenticationType() == type
                && !info.isUserAuthenticationRequirementEnforcedBySecureHardware(),
                alias + " " + info.isUserAuthenticationRequired() + " "
                        + info.getUserAuthenticationValidityDurationSeconds() + " "
                        + info.getUserAuthenticationType());
    }

    private static void stored(File dir) throws Exception {
        for (int i = 0; i < 2; i++) {
            info("timed", true, 2, CREDENTIAL);
            info("aes", true, 0, EITHER);
            info("biometric", true, 0, BIOMETRIC);
            info("imported", true, 0, EITHER);
            KeystoreProvider.init(dir); // and once more from disk
        }
        // A file from before this was kept: its keys need nobody, and keep their other limits.
        Path file = dir.toPath().resolve(".droiduin_keystore");
        byte[] all = Files.readAllBytes(file);
        int end = new String(all, "ISO-8859-1").lastIndexOf("AUTH");
        check(end > 0, "authentication in the file");
        Files.write(file, Arrays.copyOf(all, end));
        KeystoreProvider.init(dir);
        info("aes", false, 0, 0);
        check(info("aes").getOrigin() == KeyProperties.ORIGIN_GENERATED, "old limits");
        encrypt((SecretKey) sStore.getKey("aes", null)).doFinal(NOTE);
        Files.write(file, all);
        KeystoreProvider.init(dir);
    }

    /** Ordinary keys still go to the JDK's own implementations. */
    private static void ordinary() throws Exception {
        KeyPair pair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(pair.getPrivate());
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, pair.getPublic());
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        check(s.getProvider().getName().equals("SunRsaSign")
                && c.getProvider().getName().equals("SunJCE")
                && m.getProvider().getName().equals("SunJCE"), "providers " + s.getProvider()
                        + ", " + c.getProvider() + ", " + m.getProvider());
    }
}
