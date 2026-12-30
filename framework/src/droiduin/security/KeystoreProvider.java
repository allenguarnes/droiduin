package droiduin.security;

import java.security.NoSuchAlgorithmException;
import java.security.Provider;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The {@code AndroidKeyStore} security provider: the app's key store ({@link KeystoreSpi})
 * and the generators that create keys in it ({@link KeyGeneration}): RSA and EC key pairs,
 * AES and HMAC-SHA* secret keys; the factories only describe its keys
 * ({@link KeystoreKeyFactory}). Ciphers, signatures, MACs and key agreements on its keys are
 * the JDK's, except with keys that need user authentication ({@link AuthBoundKey}): only this
 * provider's take those, so {@code Cipher.getInstance(transformation)} comes to them when it is
 * initialized.
 * Listed in the JDK's provider list ({@code META-INF/droiduin/java.security}); the app's data
 * dir, which holds the store, is set at process start ({@link #init}).
 */
public final class KeystoreProvider extends Provider {
    private static final String NAME = "AndroidKeyStore";

    /** Made by the JDK's provider list ({@code META-INF/droiduin/java.security}). */
    @droiduin.Internal
    public KeystoreProvider() {
        super(NAME, "1.0", "Android Keystore (app data dir)");
        add("KeyStore", NAME, KeystoreSpi::new);
        add("KeyPairGenerator", "RSA", () -> new KeyGeneration.Pair("RSA"));
        add("KeyPairGenerator", "EC", () -> new KeyGeneration.Pair("EC"));
        add("KeyFactory", "RSA", () -> new KeystoreKeyFactory.Pair());
        add("KeyFactory", "EC", () -> new KeystoreKeyFactory.Pair());
        for (String algorithm : new String[] {"AES", "HmacSHA1", "HmacSHA224", "HmacSHA256",
                "HmacSHA384", "HmacSHA512"}) {
            add("SecretKeyFactory", algorithm, () -> new KeystoreKeyFactory.Secret());
        }
        add("KeyGenerator", "AES", () -> new KeyGeneration.Secret("AES", 128));
        add("KeyGenerator", "HmacSHA1", () -> new KeyGeneration.Secret("HmacSHA1", 160));
        add("KeyGenerator", "HmacSHA224", () -> new KeyGeneration.Secret("HmacSHA224", 224));
        add("KeyGenerator", "HmacSHA256", () -> new KeyGeneration.Secret("HmacSHA256", 256));
        add("KeyGenerator", "HmacSHA384", () -> new KeyGeneration.Secret("HmacSHA384", 384));
        add("KeyGenerator", "HmacSHA512", () -> new KeyGeneration.Secret("HmacSHA512", 512));
        authBound();
    }

    /** The operations with keys that need user authentication, as Android's keystore has them. */
    private void authBound() {
        for (String cipher : new String[] {"AES", "DESede"}) {
            for (String mode : new String[] {"ECB", "CBC"}) {
                for (String padding : new String[] {"NoPadding", "PKCS5Padding", "PKCS7Padding"}) {
                    cipher(cipher, cipher + "/" + mode + "/" + padding);
                }
            }
        }
        cipher("AES", "AES/CTR/NoPadding");
        cipher("AES", "AES/GCM/NoPadding");
        for (String padding : new String[] {"NoPadding", "PKCS1Padding", "OAEPPadding",
                "OAEPWithSHA-1AndMGF1Padding", "OAEPWithSHA-224AndMGF1Padding",
                "OAEPWithSHA-256AndMGF1Padding", "OAEPWithSHA-384AndMGF1Padding",
                "OAEPWithSHA-512AndMGF1Padding"}) {
            cipher("RSA", "RSA/ECB/" + padding);
        }
        for (String digest : new String[] {"NONE", "MD5", "SHA1", "SHA224", "SHA256", "SHA384",
                "SHA512"}) {
            String rsa = digest + "withRSA";
            operation("Signature", rsa, k -> k instanceof AuthBoundKey.Rsa,
                    () -> new AuthBoundCrypto.Sign(rsa));
            if (digest.equals("MD5")) continue;
            String ecdsa = digest + "withECDSA";
            operation("Signature", ecdsa, k -> k instanceof AuthBoundKey.Ec,
                    () -> new AuthBoundCrypto.Sign(ecdsa));
        }
        for (String digest : new String[] {"1", "224", "256", "384", "512"}) {
            String hmac = "HmacSHA" + digest;
            operation("Mac", hmac, k -> k instanceof AuthBoundKey.Secret,
                    () -> new AuthBoundCrypto.Hmac(hmac));
        }
        // Asked for by this provider's name it takes the store's ordinary EC keys too.
        operation("KeyAgreement", "ECDH", k -> k instanceof AuthBoundKey.Ec,
                AuthBoundCrypto.Ecdh::new);
    }

    private void cipher(String algorithm, String transformation) {
        operation("Cipher", transformation, k -> k instanceof AuthBoundKey bound
                        && algorithm.equals(bound.getAlgorithm()),
                () -> new CipherProvider.Spi(transformation,
                        transformation.replace("PKCS7Padding", "PKCS5Padding")));
    }

    private interface Factory {
        Object make() throws NoSuchAlgorithmException;
    }

    private void operation(String type, String algorithm, Predicate<Object> keys,
            Factory factory) {
        putService(new Service(this, type, algorithm, factory.getClass().getName(), null, null) {
            @Override
            public Object newInstance(Object constructorParameter)
                    throws NoSuchAlgorithmException {
                return factory.make();
            }

            @Override
            public boolean supportsParameter(Object key) {
                return keys.test(key);
            }
        });
    }

    /** Sets the store to that of the app whose data lives in {@code dataDir}. */
    @droiduin.Internal
    public static void init(java.io.File dataDir) {
        Keystore.init(dataDir);
    }

    private void add(String type, String algorithm, Supplier<Object> factory) {
        putService(new Service(this, type, algorithm, factory.getClass().getName(), null, null) {
            @Override
            public Object newInstance(Object constructorParameter) {
                return factory.get();
            }
        });
    }
}
