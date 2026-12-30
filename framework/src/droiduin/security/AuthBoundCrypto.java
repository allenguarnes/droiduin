package droiduin.security;

import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.security.keystore.UserNotAuthenticatedException;

import java.nio.ByteBuffer;
import java.security.AlgorithmParameters;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.InvalidParameterException;
import java.security.Key;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.ProviderException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.SignatureException;
import java.security.SignatureSpi;
import java.security.interfaces.ECKey;
import java.security.spec.AlgorithmParameterSpec;

import javax.crypto.KeyAgreement;
import javax.crypto.KeyAgreementSpi;
import javax.crypto.Mac;
import javax.crypto.MacSpi;
import javax.crypto.SecretKey;
import javax.crypto.ShortBufferException;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signatures, MACs and key agreements with keys that need user authentication
 * ({@link AuthBoundKey}): the JDK's, behind a {@link UserAuth.Gate}. ({@link CipherProvider}'s
 * cipher has one too.) An unauthenticated use fails as in AOSP's
 * {@code AndroidKeyStoreSignatureSpiBase} and {@code AndroidKeyStoreHmacSpi}: these methods
 * can't throw {@link UserNotAuthenticatedException} itself, so it is the cause of the exception
 * they declare.
 */
final class AuthBoundCrypto {
    private AuthBoundCrypto() {
    }

    static final class Sign extends SignatureSpi {
        private final Signature jdk;
        private final UserAuth.Gate gate = new UserAuth.Gate();

        Sign(String algorithm) throws NoSuchAlgorithmException {
            jdk = Signature.getInstance(algorithm);
        }

        @Override
        protected void engineInitVerify(PublicKey key) throws InvalidKeyException {
            gate.begin(key);
            jdk.initVerify(key);
        }

        @Override
        protected void engineInitSign(PrivateKey key) throws InvalidKeyException {
            PrivateKey material = (PrivateKey) gate.begin(key);
            if (appRandom != null) {
                jdk.initSign(material, appRandom);
            } else {
                jdk.initSign(material);
            }
        }

        private void check() throws SignatureException {
            try {
                gate.check();
            } catch (UserNotAuthenticatedException e) {
                throw new SignatureException(e);
            }
        }

        @Override
        protected void engineUpdate(byte b) throws SignatureException {
            check();
            jdk.update(b);
        }

        @Override
        protected void engineUpdate(byte[] b, int off, int len) throws SignatureException {
            check();
            jdk.update(b, off, len);
        }

        @Override
        protected void engineUpdate(ByteBuffer input) {
            try {
                check();
                jdk.update(input);
            } catch (SignatureException e) {
                throw new ProviderException("update() failed", e); // as SignatureSpi
            }
        }

        @Override
        protected byte[] engineSign() throws SignatureException {
            check();
            try {
                return jdk.sign();
            } finally {
                gate.end();
            }
        }

        @Override
        protected boolean engineVerify(byte[] signature) throws SignatureException {
            return jdk.verify(signature);
        }

        @Override
        protected void engineSetParameter(AlgorithmParameterSpec params)
                throws InvalidAlgorithmParameterException {
            jdk.setParameter(params);
        }

        @Override
        protected AlgorithmParameters engineGetParameters() {
            gate.answer();
            return jdk.getParameters();
        }

        @Deprecated
        @Override
        protected void engineSetParameter(String param, Object value) {
            throw new InvalidParameterException(param);
        }

        @Deprecated
        @Override
        protected Object engineGetParameter(String param) {
            throw new InvalidParameterException(param);
        }
    }

    static final class Hmac extends MacSpi {
        private final Mac jdk;
        private final UserAuth.Gate gate = new UserAuth.Gate();

        Hmac(String algorithm) throws NoSuchAlgorithmException {
            jdk = Mac.getInstance(algorithm);
        }

        @Override
        protected int engineGetMacLength() {
            gate.answer();
            return jdk.getMacLength();
        }

        @Override
        protected void engineInit(Key key, AlgorithmParameterSpec params)
                throws InvalidKeyException, InvalidAlgorithmParameterException {
            jdk.init(gate.begin(key), params);
        }

        private void check() {
            try {
                gate.check();
            } catch (UserNotAuthenticatedException e) {
                throw new ProviderException("Keystore operation failed", e);
            }
        }

        @Override
        protected void engineUpdate(byte input) {
            check();
            jdk.update(input);
        }

        @Override
        protected void engineUpdate(byte[] input, int offset, int len) {
            check();
            jdk.update(input, offset, len);
        }

        @Override
        protected byte[] engineDoFinal() {
            check();
            try {
                return jdk.doFinal();
            } finally {
                gate.end();
            }
        }

        /** Also called by {@code Mac.doFinal}; drops the operation, as AOSP's. */
        @Override
        protected void engineReset() {
            gate.end();
            jdk.reset();
        }
    }

    /**
     * ECDH with the store's EC keys that have {@code PURPOSE_AGREE_KEY}, whether or not they
     * need user authentication. As AOSP's {@code AndroidKeyStoreKeyAgreementSpi}, it takes no
     * other keys and gives the secret as a key of any algorithm.
     */
    static final class Ecdh extends KeyAgreementSpi {
        private final KeyAgreement jdk;
        private final UserAuth.Gate gate = new UserAuth.Gate();
        /** False after a refused key too: {@link #jdk} may still have the one before. */
        private boolean initialized;

        Ecdh() throws NoSuchAlgorithmException {
            jdk = KeyAgreement.getInstance("ECDH");
        }

        @Override
        protected void engineInit(Key key, SecureRandom random) throws InvalidKeyException {
            initialized = false;
            if (key == null) throw new InvalidKeyException("key == null");
            KeyInfo info = key instanceof PrivateKey && key instanceof ECKey
                    ? Keystore.get().info(key) : null;
            if (info == null) {
                throw new InvalidKeyException("Only Android KeyStore EC private keys supported");
            }
            if ((info.getPurposes() & KeyProperties.PURPOSE_AGREE_KEY) == 0) {
                throw new InvalidKeyException("Key not authorized for PURPOSE_AGREE_KEY");
            }
            jdk.init(gate.begin(key), random);
            initialized = true;
        }

        @Override
        protected void engineInit(Key key, AlgorithmParameterSpec params, SecureRandom random)
                throws InvalidKeyException, InvalidAlgorithmParameterException {
            if (params != null) {
                initialized = false;
                throw new InvalidAlgorithmParameterException(
                        "Unsupported algorithm parameters: " + params);
            }
            engineInit(key, random);
        }

        private void check() {
            if (!initialized) throw new IllegalStateException("Not initialized");
            try {
                gate.check();
            } catch (UserNotAuthenticatedException e) {
                throw new ProviderException("Keystore operation failed", e);
            }
        }

        @Override
        protected Key engineDoPhase(Key key, boolean lastPhase) throws InvalidKeyException {
            check();
            return jdk.doPhase(key, lastPhase);
        }

        @Override
        protected byte[] engineGenerateSecret() {
            check();
            byte[] secret = jdk.generateSecret();
            gate.end();
            return secret;
        }

        @Override
        protected int engineGenerateSecret(byte[] secret, int offset)
                throws ShortBufferException {
            check();
            int length = jdk.generateSecret(secret, offset);
            gate.end();
            return length;
        }

        /** With no algorithm, {@link UserAuth#operation}'s question: gives no secret. */
        @Override
        protected SecretKey engineGenerateSecret(String algorithm)
                throws NoSuchAlgorithmException {
            if (algorithm == null) {
                gate.answer();
                throw new NoSuchAlgorithmException("algorithm == null");
            }
            return new SecretKeySpec(engineGenerateSecret(), algorithm);
        }
    }
}
