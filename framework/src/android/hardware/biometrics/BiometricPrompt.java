package android.hardware.biometrics;

import android.hardware.biometrics.BiometricManager.Authenticators;

/**
 * The system biometric dialog, as AOSP's auth service answers on a device without biometric
 * sensors and without a screen lock (see {@link BiometricManager}). The builder checks what
 * AOSP checks; {@code authenticate} shows nothing and reports, on the app's executor,
 * {@link #BIOMETRIC_ERROR_HW_NOT_PRESENT} when only biometrics are allowed or
 * {@link #BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL} when the device credential is, with AOSP's
 * messages. A cancelled signal reports nothing.
 */
public class BiometricPrompt {
    private static final String TAG = "BiometricPrompt";

    public static final int AUTHENTICATION_RESULT_TYPE_BIOMETRIC = 2;
    public static final int AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL = 1;
    public static final int BIOMETRIC_ACQUIRED_GOOD = 0;
    public static final int BIOMETRIC_ACQUIRED_IMAGER_DIRTY = 3;
    public static final int BIOMETRIC_ACQUIRED_INSUFFICIENT = 2;
    public static final int BIOMETRIC_ACQUIRED_PARTIAL = 1;
    public static final int BIOMETRIC_ACQUIRED_TOO_FAST = 5;
    public static final int BIOMETRIC_ACQUIRED_TOO_SLOW = 4;
    public static final int BIOMETRIC_ERROR_CANCELED = 5;
    public static final int BIOMETRIC_ERROR_HW_NOT_PRESENT = 12;
    public static final int BIOMETRIC_ERROR_HW_UNAVAILABLE = 1;
    public static final int BIOMETRIC_ERROR_IDENTITY_CHECK_NOT_ACTIVE = 20;
    public static final int BIOMETRIC_ERROR_LOCKOUT = 7;
    public static final int BIOMETRIC_ERROR_LOCKOUT_PERMANENT = 9;
    public static final int BIOMETRIC_ERROR_NOT_ENABLED_FOR_APPS = 21;
    public static final int BIOMETRIC_ERROR_NO_BIOMETRICS = 11;
    public static final int BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL = 14;
    public static final int BIOMETRIC_ERROR_NO_SPACE = 4;
    public static final int BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED = 15;
    public static final int BIOMETRIC_ERROR_TIMEOUT = 3;
    public static final int BIOMETRIC_ERROR_UNABLE_TO_PROCESS = 2;
    public static final int BIOMETRIC_ERROR_USER_CANCELED = 10;
    public static final int BIOMETRIC_ERROR_VENDOR = 8;
    public static final long BIOMETRIC_NO_AUTHENTICATION = -1L;

    private CharSequence mTitle;
    private CharSequence mSubtitle;
    private CharSequence mDescription;
    private CharSequence mNegativeButtonText;
    private boolean mConfirmationRequired = true;
    private boolean mDeviceCredentialAllowed;
    private int mAuthenticators;
    private android.hardware.biometrics.PromptContentView mContentView;
    private android.graphics.Bitmap mLogoBitmap;
    private int mLogoRes;
    private String mLogoDescription;

    BiometricPrompt() {
    }

    public void authenticate(CryptoObject crypto, android.os.CancellationSignal cancel,
            java.util.concurrent.Executor executor, AuthenticationCallback callback) {
        if (crypto == null) {
            throw new IllegalArgumentException("Must supply a crypto object");
        }
        checkArguments(cancel, executor, callback);
        int authenticators = mAuthenticators == 0 ? Authenticators.BIOMETRIC_STRONG
                : mAuthenticators;
        if ((authenticators & Authenticators.BIOMETRIC_WEAK & ~Authenticators.BIOMETRIC_STRONG)
                != 0) {
            throw new IllegalArgumentException("Only Strong biometrics supported with crypto");
        }
        fail(authenticators, cancel, executor, callback);
    }

    public void authenticate(android.os.CancellationSignal cancel,
            java.util.concurrent.Executor executor, AuthenticationCallback callback) {
        checkArguments(cancel, executor, callback);
        fail(mAuthenticators, cancel, executor, callback);
    }

    private static void checkArguments(android.os.CancellationSignal cancel,
            java.util.concurrent.Executor executor, AuthenticationCallback callback) {
        if (cancel == null) {
            throw new IllegalArgumentException("Must supply a cancellation signal");
        }
        if (executor == null) {
            throw new IllegalArgumentException("Must supply an executor");
        }
        if (callback == null) {
            throw new IllegalArgumentException("Must supply a callback");
        }
    }

    /** What AOSP's auth service answers without sensors or screen lock. */
    private void fail(int authenticators, android.os.CancellationSignal cancel,
            java.util.concurrent.Executor executor, AuthenticationCallback callback) {
        if (cancel.isCanceled()) {
            android.util.Log.w(TAG, "Authentication already canceled");
            return;
        }
        boolean credential = mDeviceCredentialAllowed
                || (authenticators & Authenticators.DEVICE_CREDENTIAL) != 0;
        int error = credential ? BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL
                : BIOMETRIC_ERROR_HW_NOT_PRESENT;
        String message = credential ? "No screen lock set" : "Biometric hardware unavailable";
        executor.execute(() -> callback.onAuthenticationError(error, message));
    }

    public int getAllowedAuthenticators() {
        return mAuthenticators;
    }

    public android.hardware.biometrics.PromptContentView getContentView() {
        return mContentView;
    }

    public CharSequence getDescription() {
        return mDescription;
    }

    public android.graphics.Bitmap getLogoBitmap() {
        return mLogoBitmap;
    }

    public String getLogoDescription() {
        return mLogoDescription;
    }

    public int getLogoRes() {
        return mLogoRes;
    }

    public CharSequence getNegativeButtonText() {
        return mNegativeButtonText;
    }

    public CharSequence getSubtitle() {
        return mSubtitle;
    }

    public CharSequence getTitle() {
        return mTitle;
    }

    public boolean isConfirmationRequired() {
        return mConfirmationRequired;
    }

    public abstract static class AuthenticationCallback {
        public AuthenticationCallback() {
        }
        public void onAuthenticationError(int errorCode, CharSequence errString) {
        }
        public void onAuthenticationFailed() {
        }
        public void onAuthenticationHelp(int helpCode, CharSequence helpString) {
        }
        public void onAuthenticationSucceeded(AuthenticationResult result) {
        }
    }

    /** Never made here (nothing authenticates); kept for the API. */
    public static class AuthenticationResult {
        private CryptoObject mCryptoObject;
        private int mAuthenticationType;

        AuthenticationResult() {
        }

        public int getAuthenticationType() {
            return mAuthenticationType;
        }

        public CryptoObject getCryptoObject() {
            return mCryptoObject;
        }
    }

    public static class Builder {
        private final BiometricPrompt mPrompt = new BiometricPrompt();

        public Builder(android.content.Context context) {
        }

        /** Checks what AOSP checks: a title, and either a negative button or the credential. */
        public BiometricPrompt build() {
            BiometricPrompt p = mPrompt;
            boolean credential = p.mDeviceCredentialAllowed
                    || (p.mAuthenticators & Authenticators.DEVICE_CREDENTIAL) != 0;
            boolean negative = !android.text.TextUtils.isEmpty(p.mNegativeButtonText);
            if (android.text.TextUtils.isEmpty(p.mTitle)) {
                throw new IllegalArgumentException("Title must be set and non-empty");
            } else if (!negative && !credential) {
                throw new IllegalArgumentException("Negative text must be set and non-empty");
            } else if (negative && credential) {
                throw new IllegalArgumentException("Can't have both negative button behavior"
                        + " and device credential enabled");
            }
            BiometricPrompt copy = new BiometricPrompt();
            copy.mTitle = p.mTitle;
            copy.mSubtitle = p.mSubtitle;
            copy.mDescription = p.mDescription;
            copy.mNegativeButtonText = p.mNegativeButtonText;
            copy.mConfirmationRequired = p.mConfirmationRequired;
            copy.mDeviceCredentialAllowed = p.mDeviceCredentialAllowed;
            copy.mAuthenticators = p.mAuthenticators;
            copy.mContentView = p.mContentView;
            copy.mLogoBitmap = p.mLogoBitmap;
            copy.mLogoRes = p.mLogoRes;
            copy.mLogoDescription = p.mLogoDescription;
            return copy;
        }

        public Builder setAllowedAuthenticators(int authenticators) {
            mPrompt.mAuthenticators = authenticators;
            return this;
        }

        public Builder setConfirmationRequired(boolean requireConfirmation) {
            mPrompt.mConfirmationRequired = requireConfirmation;
            return this;
        }

        public Builder setContentView(android.hardware.biometrics.PromptContentView view) {
            mPrompt.mContentView = view;
            return this;
        }

        public Builder setDescription(CharSequence description) {
            mPrompt.mDescription = description;
            return this;
        }

        @Deprecated public Builder setDeviceCredentialAllowed(boolean allowed) {
            mPrompt.mDeviceCredentialAllowed = allowed;
            return this;
        }

        public Builder setLogoBitmap(android.graphics.Bitmap logoBitmap) {
            if (mPrompt.mLogoRes != 0) {
                throw new IllegalStateException(
                        "Exclusively one of logo resource or logo bitmap can be set");
            }
            mPrompt.mLogoBitmap = logoBitmap;
            return this;
        }

        public Builder setLogoDescription(String logoDescription) {
            if (logoDescription == null || logoDescription.isEmpty()) {
                throw new IllegalArgumentException("Logo description passed in can not be null");
            }
            mPrompt.mLogoDescription = logoDescription;
            return this;
        }

        public Builder setLogoRes(int logoRes) {
            if (mPrompt.mLogoBitmap != null) {
                throw new IllegalStateException(
                        "Exclusively one of logo resource or logo bitmap can be set");
            }
            mPrompt.mLogoRes = logoRes;
            return this;
        }

        public Builder setNegativeButton(CharSequence text,
                java.util.concurrent.Executor executor,
                android.content.DialogInterface.OnClickListener listener) {
            if (android.text.TextUtils.isEmpty(text)) {
                throw new IllegalArgumentException("Text must be set and non-empty");
            }
            if (executor == null) {
                throw new IllegalArgumentException("Executor must not be null");
            }
            if (listener == null) {
                throw new IllegalArgumentException("Listener must not be null");
            }
            mPrompt.mNegativeButtonText = text;
            return this;
        }

        public Builder setSubtitle(CharSequence subtitle) {
            mPrompt.mSubtitle = subtitle;
            return this;
        }

        public Builder setTitle(CharSequence title) {
            mPrompt.mTitle = title;
            return this;
        }
    }

    /** One of the objects it wraps, or an operation handle; nothing ever unlocks it here. */
    public static final class CryptoObject {
        private final Object mCrypto;
        private final long mOperationHandle;

        private CryptoObject(Object crypto, long operationHandle) {
            mCrypto = crypto;
            mOperationHandle = operationHandle;
        }

        public CryptoObject(java.security.Signature signature) {
            this(signature, 0);
        }

        public CryptoObject(javax.crypto.Cipher cipher) {
            this(cipher, 0);
        }

        public CryptoObject(javax.crypto.Mac mac) {
            this(mac, 0);
        }

        @Deprecated public CryptoObject(android.security.identity.IdentityCredential credential) {
            this(credential, 0);
        }

        public CryptoObject(android.security.identity.PresentationSession session) {
            this(session, 0);
        }

        public CryptoObject(javax.crypto.KeyAgreement keyAgreement) {
            this(keyAgreement, 0);
        }

        public CryptoObject(long operationHandle) {
            this(null, operationHandle);
        }

        private <T> T as(Class<T> type) {
            return type.isInstance(mCrypto) ? type.cast(mCrypto) : null;
        }

        public javax.crypto.Cipher getCipher() {
            return as(javax.crypto.Cipher.class);
        }

        @Deprecated public android.security.identity.IdentityCredential getIdentityCredential() {
            return as(android.security.identity.IdentityCredential.class);
        }

        public javax.crypto.KeyAgreement getKeyAgreement() {
            return as(javax.crypto.KeyAgreement.class);
        }

        public javax.crypto.Mac getMac() {
            return as(javax.crypto.Mac.class);
        }

        /** The handle given, else 0: keystore has no operation for the others here. */
        public long getOperationHandle() {
            return mOperationHandle;
        }

        public android.security.identity.PresentationSession getPresentationSession() {
            return as(android.security.identity.PresentationSession.class);
        }

        public java.security.Signature getSignature() {
            return as(java.security.Signature.class);
        }
    }
}
