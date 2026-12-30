package android.hardware.fingerprint;

/**
 * The fingerprint reader. A desktop has none Android can use, so {@code
 * Context.FINGERPRINT_SERVICE} is null, as AOSP gives on a device without
 * {@code FEATURE_FINGERPRINT} for apps targeting O or later, and apps (and androidx
 * {@code FingerprintManagerCompat}) take their no-fingerprint path. Older apps get an instance
 * (AOSP looks the missing service up without throwing for them), which answers as AOSP's
 * manager does without its service: no hardware, nothing enrolled, and {@code authenticate}
 * starts nothing. The crypto and result value classes work.
 */
@Deprecated public class FingerprintManager {
    @Deprecated public static final int FINGERPRINT_ACQUIRED_GOOD = 0;
    @Deprecated public static final int FINGERPRINT_ACQUIRED_IMAGER_DIRTY = 3;
    @Deprecated public static final int FINGERPRINT_ACQUIRED_INSUFFICIENT = 2;
    @Deprecated public static final int FINGERPRINT_ACQUIRED_PARTIAL = 1;
    @Deprecated public static final int FINGERPRINT_ACQUIRED_TOO_FAST = 5;
    @Deprecated public static final int FINGERPRINT_ACQUIRED_TOO_SLOW = 4;
    @Deprecated public static final int FINGERPRINT_ERROR_CANCELED = 5;
    @Deprecated public static final int FINGERPRINT_ERROR_HW_NOT_PRESENT = 12;
    @Deprecated public static final int FINGERPRINT_ERROR_HW_UNAVAILABLE = 1;
    @Deprecated public static final int FINGERPRINT_ERROR_LOCKOUT = 7;
    @Deprecated public static final int FINGERPRINT_ERROR_LOCKOUT_PERMANENT = 9;
    @Deprecated public static final int FINGERPRINT_ERROR_NO_FINGERPRINTS = 11;
    @Deprecated public static final int FINGERPRINT_ERROR_NO_SPACE = 4;
    @Deprecated public static final int FINGERPRINT_ERROR_TIMEOUT = 3;
    @Deprecated public static final int FINGERPRINT_ERROR_UNABLE_TO_PROCESS = 2;
    @Deprecated public static final int FINGERPRINT_ERROR_USER_CANCELED = 10;
    @Deprecated public static final int FINGERPRINT_ERROR_VENDOR = 8;

    FingerprintManager() {
    }

    /** {@code Context.FINGERPRINT_SERVICE} for an app targeting {@code targetSdk}. */
    @droiduin.Internal
    public static FingerprintManager forTarget(int targetSdk) {
        if (android.hardware.biometrics.BiometricManager.hasBiometric()) {
            return new FingerprintManager();
        }
        return targetSdk >= android.os.Build.VERSION_CODES.O ? null : new FingerprintManager();
    }

    @Deprecated public void authenticate(CryptoObject crypto, android.os.CancellationSignal cancel,
            int flags, AuthenticationCallback callback, android.os.Handler handler) {
        if (callback == null) {
            throw new IllegalArgumentException("Must supply an authentication callback");
        }
        if (!android.hardware.biometrics.BiometricManager.hasBiometric()) {
            return;
        }
        android.hardware.biometrics.BiometricPrompt.CryptoObject wrapped = null;
        if (crypto != null) {
            if (crypto.getCipher() != null) {
                wrapped = new android.hardware.biometrics.BiometricPrompt.CryptoObject(
                        crypto.getCipher());
            } else if (crypto.getSignature() != null) {
                wrapped = new android.hardware.biometrics.BiometricPrompt.CryptoObject(
                        crypto.getSignature());
            } else if (crypto.getMac() != null) {
                wrapped = new android.hardware.biometrics.BiometricPrompt.CryptoObject(
                        crypto.getMac());
            }
        }
        android.os.Handler target = handler != null ? handler
                : new android.os.Handler(android.os.Looper.getMainLooper());
        java.util.concurrent.Executor exec = target::post;
        android.hardware.biometrics.BiometricPrompt prompt =
                new android.hardware.biometrics.BiometricPrompt.Builder(null)
                        .setTitle("")
                        .setAllowedAuthenticators(
                                android.hardware.biometrics.BiometricManager.Authenticators
                                        .BIOMETRIC_STRONG)
                        .build();
        android.hardware.biometrics.BiometricPrompt.AuthenticationCallback cb =
                new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationError(int errorCode, CharSequence errString) {
                        callback.onAuthenticationError(errorCode, errString);
                    }
                    @Override
                    public void onAuthenticationFailed() {
                        callback.onAuthenticationFailed();
                    }
                    @Override
                    public void onAuthenticationSucceeded(
                            android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) {
                        callback.onAuthenticationSucceeded(new AuthenticationResult(crypto));
                    }
                };
        if (wrapped != null) {
            prompt.authenticate(wrapped, cancel, exec, cb);
        } else {
            prompt.authenticate(cancel, exec, cb);
        }
    }

    @Deprecated public boolean hasEnrolledFingerprints() {
        return android.hardware.biometrics.BiometricManager.hasBiometric();
    }

    @Deprecated public boolean isHardwareDetected() {
        return android.hardware.biometrics.BiometricManager.hasBiometric();
    }

    @Deprecated public abstract static class AuthenticationCallback {
        @Deprecated public AuthenticationCallback() {
        }
        @Deprecated public void onAuthenticationError(int errorCode, CharSequence errString) {
        }
        @Deprecated public void onAuthenticationFailed() {
        }
        @Deprecated public void onAuthenticationHelp(int helpCode, CharSequence helpString) {
        }
        @Deprecated public void onAuthenticationSucceeded(AuthenticationResult result) {
        }
    }

    @Deprecated public static class AuthenticationResult {
        private CryptoObject mCryptoObject;

        AuthenticationResult() {
        }

        AuthenticationResult(CryptoObject crypto) {
            mCryptoObject = crypto;
        }

        @Deprecated public CryptoObject getCryptoObject() {
            return mCryptoObject;
        }
    }

    @Deprecated public static final class CryptoObject {
        private final Object mCrypto;

        @Deprecated public CryptoObject(java.security.Signature signature) {
            mCrypto = signature;
        }

        @Deprecated public CryptoObject(javax.crypto.Cipher cipher) {
            mCrypto = cipher;
        }

        @Deprecated public CryptoObject(javax.crypto.Mac mac) {
            mCrypto = mac;
        }

        @Deprecated public javax.crypto.Cipher getCipher() {
            return mCrypto instanceof javax.crypto.Cipher c ? c : null;
        }

        @Deprecated public javax.crypto.Mac getMac() {
            return mCrypto instanceof javax.crypto.Mac m ? m : null;
        }

        @Deprecated public java.security.Signature getSignature() {
            return mCrypto instanceof java.security.Signature s ? s : null;
        }
    }
}
