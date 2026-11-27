package droiduin.security;

import java.security.Provider;
import java.util.function.Supplier;

/**
 * The {@code AndroidKeyStore} security provider: the app's key store ({@link KeystoreSpi})
 * and the generators that create keys in it ({@link KeyGeneration}): RSA and EC key pairs,
 * AES and HMAC-SHA* secret keys. Ciphers, signatures and MACs on its keys are the JDK's.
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
        add("KeyGenerator", "AES", () -> new KeyGeneration.Secret("AES", 128));
        add("KeyGenerator", "HmacSHA1", () -> new KeyGeneration.Secret("HmacSHA1", 160));
        add("KeyGenerator", "HmacSHA224", () -> new KeyGeneration.Secret("HmacSHA224", 224));
        add("KeyGenerator", "HmacSHA256", () -> new KeyGeneration.Secret("HmacSHA256", 256));
        add("KeyGenerator", "HmacSHA384", () -> new KeyGeneration.Secret("HmacSHA384", 384));
        add("KeyGenerator", "HmacSHA512", () -> new KeyGeneration.Secret("HmacSHA512", 512));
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
