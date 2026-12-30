package droiduin.security;

import java.math.BigInteger;
import java.security.Key;
import java.security.PrivateKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.security.spec.ECParameterSpec;

import javax.crypto.SecretKey;

/**
 * What apps get for a keystore key that needs user authentication: as on Android a key without
 * its material (no encoding, no private interface), which the JDK's providers therefore refuse.
 * The ciphers, signatures, MACs and key agreements of {@link KeystoreProvider} take it, once
 * the user authenticated ({@link UserAuth}).
 */
abstract sealed class AuthBoundKey implements Key {
    // Never serialized: the material must not leave the process that way either.
    private final transient Key mMaterial;
    private final transient int mSeconds;
    private final transient int mType;

    private AuthBoundKey(Key material, KeyLimits limits) {
        mMaterial = material;
        mSeconds = limits.userAuthenticationValidityDurationSeconds();
        mType = limits.userAuthenticationType();
    }

    /** {@code key} as apps get it: itself unless {@code limits} ask for authentication. */
    static Key handle(Key key, KeyLimits limits) {
        if (key == null || !limits.userAuthenticationRequired()) return key;
        if (key instanceof SecretKey) return new Secret(key, limits);
        return key instanceof RSAKey ? new Rsa(key, limits) : new Ec(key, limits);
    }

    /** The JDK's key; only for use after {@link UserAuth.Gate#check}. */
    final Key material() {
        return mMaterial;
    }

    /** How long an authentication lasts, or 0 or less when each operation needs its own. */
    final int authSeconds() {
        return mSeconds;
    }

    /** The {@code KeyProperties.AUTH_*} bits that unlock it. */
    final int authType() {
        return mType;
    }

    @Override
    public final String getAlgorithm() {
        return mMaterial.getAlgorithm();
    }

    @Override
    public final String getFormat() {
        return null;
    }

    @Override
    public final byte[] getEncoded() {
        return null;
    }

    @Override
    public final boolean equals(Object o) {
        return o instanceof AuthBoundKey k && mMaterial.equals(k.mMaterial)
                && mSeconds == k.mSeconds && mType == k.mType;
    }

    @Override
    public final int hashCode() {
        return mMaterial.hashCode();
    }

    /** Not private: the subclasses inherit it. */
    final Object writeReplace() throws java.io.ObjectStreamException {
        throw new java.io.NotSerializableException("Android Keystore key");
    }

    static final class Secret extends AuthBoundKey implements SecretKey {
        private Secret(Key material, KeyLimits limits) {
            super(material, limits);
        }
    }

    static final class Rsa extends AuthBoundKey implements PrivateKey, RSAKey {
        private Rsa(Key material, KeyLimits limits) {
            super(material, limits);
        }

        @Override
        public BigInteger getModulus() {
            return ((RSAKey) material()).getModulus();
        }
    }

    static final class Ec extends AuthBoundKey implements PrivateKey, ECKey {
        private Ec(Key material, KeyLimits limits) {
            super(material, limits);
        }

        @Override
        public ECParameterSpec getParams() {
            return ((ECKey) material()).getParams();
        }
    }
}
