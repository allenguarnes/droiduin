package android.security.keystore;

/**
 * The parameters of a key generated in the Android Keystore: its alias, purposes, sizes,
 * modes and the self-signed certificate of a key pair. A data class; arrays and dates are
 * copied in and out. Certificate fields left unset take Android's defaults (subject
 * {@code CN=fake}, or {@code CN=Android Keystore Key} with an attestation challenge, serial 1,
 * valid from 1970-01-01 to 2048-01-01).
 */
public final class KeyGenParameterSpec implements java.security.spec.AlgorithmParameterSpec {
    private static final String[] EMPTY = new String[0];
    private static final javax.security.auth.x500.X500Principal DEFAULT_SUBJECT =
            new javax.security.auth.x500.X500Principal("CN=fake");
    private static final javax.security.auth.x500.X500Principal DEFAULT_ATTESTATION_SUBJECT =
            new javax.security.auth.x500.X500Principal("CN=Android Keystore Key");
    private static final java.math.BigInteger DEFAULT_SERIAL = java.math.BigInteger.ONE;
    private static final long DEFAULT_NOT_BEFORE = 0L; // 1970-01-01
    private static final long DEFAULT_NOT_AFTER = 2461449600000L; // 2048-01-01

    private final String mKeystoreAlias;
    private final int mPurposes;
    private final java.security.spec.AlgorithmParameterSpec mAlgorithmParameterSpec;
    private final String mAttestKeyAlias;
    private final byte[] mAttestationChallenge;
    private final String[] mBlockModes;
    private final java.util.Date mCertificateNotAfter;
    private final java.util.Date mCertificateNotBefore;
    private final java.math.BigInteger mCertificateSerialNumber;
    private final javax.security.auth.x500.X500Principal mCertificateSubject;
    private final String[] mDigests;
    private final String[] mEncryptionPaddings;
    private final int mKeySize;
    private final java.util.Date mKeyValidityForConsumptionEnd;
    private final java.util.Date mKeyValidityForOriginationEnd;
    private final java.util.Date mKeyValidityStart;
    private final int mMaxUsageCount;
    private final java.util.Set<String> mMgf1Digests;
    private final String[] mSignaturePaddings;
    private final int mUserAuthenticationType;
    private final int mUserAuthenticationValidityDurationSeconds;
    private final boolean mDevicePropertiesAttestationIncluded;
    private final boolean mInvalidatedByBiometricEnrollment;
    private final boolean mRandomizedEncryptionRequired;
    private final boolean mStrongBoxBacked;
    private final boolean mUnlockedDeviceRequired;
    private final boolean mUserAuthenticationRequired;
    private final boolean mUserAuthenticationValidWhileOnBody;
    private final boolean mUserConfirmationRequired;
    private final boolean mUserPresenceRequired;

    private KeyGenParameterSpec(Builder b) {
        mKeystoreAlias = b.mKeystoreAlias;
        mPurposes = b.mPurposes;
        mAlgorithmParameterSpec = b.mAlgorithmParameterSpec;
        mAttestKeyAlias = b.mAttestKeyAlias;
        mAttestationChallenge = b.mAttestationChallenge;
        mBlockModes = b.mBlockModes == null ? EMPTY : b.mBlockModes;
        mCertificateNotAfter = b.mCertificateNotAfter;
        mCertificateNotBefore = b.mCertificateNotBefore;
        mCertificateSerialNumber = b.mCertificateSerialNumber;
        mCertificateSubject = b.mCertificateSubject;
        mDigests = b.mDigests;
        mEncryptionPaddings = b.mEncryptionPaddings == null ? EMPTY : b.mEncryptionPaddings;
        mKeySize = b.mKeySize;
        mKeyValidityForConsumptionEnd = b.mKeyValidityForConsumptionEnd;
        mKeyValidityForOriginationEnd = b.mKeyValidityForOriginationEnd;
        mKeyValidityStart = b.mKeyValidityStart;
        mMaxUsageCount = b.mMaxUsageCount;
        mMgf1Digests = b.mMgf1Digests;
        mSignaturePaddings = b.mSignaturePaddings == null ? EMPTY : b.mSignaturePaddings;
        mUserAuthenticationType = b.mUserAuthenticationType;
        mUserAuthenticationValidityDurationSeconds = b.mUserAuthenticationValidityDurationSeconds;
        mDevicePropertiesAttestationIncluded = b.mDevicePropertiesAttestationIncluded;
        mInvalidatedByBiometricEnrollment = b.mInvalidatedByBiometricEnrollment;
        mRandomizedEncryptionRequired = b.mRandomizedEncryptionRequired;
        mStrongBoxBacked = b.mStrongBoxBacked;
        mUnlockedDeviceRequired = b.mUnlockedDeviceRequired;
        mUserAuthenticationRequired = b.mUserAuthenticationRequired;
        mUserAuthenticationValidWhileOnBody = b.mUserAuthenticationValidWhileOnBody;
        mUserConfirmationRequired = b.mUserConfirmationRequired;
        mUserPresenceRequired = b.mUserPresenceRequired;
        if (getCertificateNotAfter().before(getCertificateNotBefore())) {
            throw new IllegalArgumentException("certificateNotAfter < certificateNotBefore");
        }
    }

    public java.security.spec.AlgorithmParameterSpec getAlgorithmParameterSpec() {
        return mAlgorithmParameterSpec;
    }
    public String getAttestKeyAlias() {
        return mAttestKeyAlias;
    }
    public byte[] getAttestationChallenge() {
        return mAttestationChallenge == null ? null : mAttestationChallenge.clone();
    }
    public String[] getBlockModes() {
        return mBlockModes.clone();
    }
    public java.util.Date getCertificateNotAfter() {
        return new java.util.Date(mCertificateNotAfter != null ? mCertificateNotAfter.getTime() : DEFAULT_NOT_AFTER);
    }
    public java.util.Date getCertificateNotBefore() {
        return new java.util.Date(mCertificateNotBefore != null ? mCertificateNotBefore.getTime() : DEFAULT_NOT_BEFORE);
    }
    public java.math.BigInteger getCertificateSerialNumber() {
        return mCertificateSerialNumber != null ? mCertificateSerialNumber : DEFAULT_SERIAL;
    }
    public javax.security.auth.x500.X500Principal getCertificateSubject() {
        if (mCertificateSubject != null) return mCertificateSubject;
        return mAttestationChallenge == null ? DEFAULT_SUBJECT : DEFAULT_ATTESTATION_SUBJECT;
    }
    /** The digests; throws when none were set ({@link #isDigestsSpecified}). */
    public String[] getDigests() {
        if (mDigests == null) throw new IllegalStateException("Digests not specified");
        return mDigests.clone();
    }
    public String[] getEncryptionPaddings() {
        return mEncryptionPaddings.clone();
    }
    public int getKeySize() {
        return mKeySize;
    }
    public java.util.Date getKeyValidityForConsumptionEnd() {
        return mKeyValidityForConsumptionEnd == null ? null : (java.util.Date) mKeyValidityForConsumptionEnd.clone();
    }
    public java.util.Date getKeyValidityForOriginationEnd() {
        return mKeyValidityForOriginationEnd == null ? null : (java.util.Date) mKeyValidityForOriginationEnd.clone();
    }
    public java.util.Date getKeyValidityStart() {
        return mKeyValidityStart == null ? null : (java.util.Date) mKeyValidityStart.clone();
    }
    public String getKeystoreAlias() {
        return mKeystoreAlias;
    }
    public int getMaxUsageCount() {
        return mMaxUsageCount;
    }
    /** The MGF1 digests; throws when none were set ({@link #isMgf1DigestsSpecified}). */
    public java.util.Set<java.lang.String> getMgf1Digests() {
        if (mMgf1Digests.isEmpty()) {
            throw new IllegalStateException("Mask generation function (MGF) not specified");
        }
        return new java.util.HashSet<>(mMgf1Digests);
    }
    public int getPurposes() {
        return mPurposes;
    }
    public String[] getSignaturePaddings() {
        return mSignaturePaddings.clone();
    }
    public int getUserAuthenticationType() {
        return mUserAuthenticationType;
    }
    public int getUserAuthenticationValidityDurationSeconds() {
        return mUserAuthenticationValidityDurationSeconds;
    }
    public boolean isDevicePropertiesAttestationIncluded() {
        return mDevicePropertiesAttestationIncluded;
    }
    public boolean isDigestsSpecified() {
        return mDigests != null;
    }
    public boolean isInvalidatedByBiometricEnrollment() {
        return mInvalidatedByBiometricEnrollment;
    }
    public boolean isMgf1DigestsSpecified() {
        return !mMgf1Digests.isEmpty();
    }
    public boolean isRandomizedEncryptionRequired() {
        return mRandomizedEncryptionRequired;
    }
    public boolean isStrongBoxBacked() {
        return mStrongBoxBacked;
    }
    public boolean isUnlockedDeviceRequired() {
        return mUnlockedDeviceRequired;
    }
    public boolean isUserAuthenticationRequired() {
        return mUserAuthenticationRequired;
    }
    public boolean isUserAuthenticationValidWhileOnBody() {
        return mUserAuthenticationValidWhileOnBody;
    }
    public boolean isUserConfirmationRequired() {
        return mUserConfirmationRequired;
    }
    public boolean isUserPresenceRequired() {
        return mUserPresenceRequired;
    }

    public static final class Builder {
        private final String mKeystoreAlias;
        private int mPurposes;
        private java.security.spec.AlgorithmParameterSpec mAlgorithmParameterSpec = null;
        private String mAttestKeyAlias = null;
        private byte[] mAttestationChallenge = null;
        private String[] mBlockModes = EMPTY;
        private java.util.Date mCertificateNotAfter = null;
        private java.util.Date mCertificateNotBefore = null;
        private java.math.BigInteger mCertificateSerialNumber = null;
        private javax.security.auth.x500.X500Principal mCertificateSubject = null;
        private String[] mDigests = null;
        private String[] mEncryptionPaddings = EMPTY;
        private int mKeySize = -1;
        private java.util.Date mKeyValidityForConsumptionEnd = null;
        private java.util.Date mKeyValidityForOriginationEnd = null;
        private java.util.Date mKeyValidityStart = null;
        private int mMaxUsageCount = KeyProperties.UNRESTRICTED_USAGE_COUNT;
        private java.util.Set<String> mMgf1Digests = java.util.Set.of();
        private String[] mSignaturePaddings = EMPTY;
        private int mUserAuthenticationType = KeyProperties.AUTH_BIOMETRIC_STRONG;
        private int mUserAuthenticationValidityDurationSeconds = 0;
        private boolean mDevicePropertiesAttestationIncluded = false;
        private boolean mInvalidatedByBiometricEnrollment = true;
        private boolean mRandomizedEncryptionRequired = true;
        private boolean mStrongBoxBacked = false;
        private boolean mUnlockedDeviceRequired = false;
        private boolean mUserAuthenticationRequired = false;
        private boolean mUserAuthenticationValidWhileOnBody = false;
        private boolean mUserConfirmationRequired = false;
        private boolean mUserPresenceRequired = false;

        public Builder(String p0, int p1) {
            if (p0 == null) throw new NullPointerException("keystoreAlias == null");
            if (p0.isEmpty()) throw new IllegalArgumentException("keystoreAlias must not be empty");
            mKeystoreAlias = p0;
            mPurposes = p1;
        }
        public android.security.keystore.KeyGenParameterSpec build() {
            return new KeyGenParameterSpec(this);
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setAlgorithmParameterSpec(java.security.spec.AlgorithmParameterSpec p0) {
            if (p0 == null) throw new NullPointerException("spec == null");
            mAlgorithmParameterSpec = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setAttestKeyAlias(String p0) {
            mAttestKeyAlias = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setAttestationChallenge(byte[] p0) {
            mAttestationChallenge = p0 == null ? null : p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setBlockModes(java.lang.String... p0) {
            mBlockModes = p0 == null ? null : p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setCertificateNotAfter(java.util.Date p0) {
            if (p0 == null) throw new NullPointerException("date == null");
            mCertificateNotAfter = (java.util.Date) p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setCertificateNotBefore(java.util.Date p0) {
            if (p0 == null) throw new NullPointerException("date == null");
            mCertificateNotBefore = (java.util.Date) p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setCertificateSerialNumber(java.math.BigInteger p0) {
            if (p0 == null) throw new NullPointerException("serialNumber == null");
            mCertificateSerialNumber = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setCertificateSubject(javax.security.auth.x500.X500Principal p0) {
            if (p0 == null) throw new NullPointerException("subject == null");
            mCertificateSubject = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setDevicePropertiesAttestationIncluded(boolean p0) {
            mDevicePropertiesAttestationIncluded = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setDigests(java.lang.String... p0) {
            mDigests = p0 == null ? null : p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setEncryptionPaddings(java.lang.String... p0) {
            mEncryptionPaddings = p0 == null ? null : p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setInvalidatedByBiometricEnrollment(boolean p0) {
            mInvalidatedByBiometricEnrollment = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setIsStrongBoxBacked(boolean p0) {
            mStrongBoxBacked = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setKeySize(int p0) {
            if (p0 < 0) throw new IllegalArgumentException("keySize < 0");
            mKeySize = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setKeyValidityEnd(java.util.Date p0) {
            setKeyValidityForOriginationEnd(p0);
            return setKeyValidityForConsumptionEnd(p0);
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setKeyValidityForConsumptionEnd(java.util.Date p0) {
            mKeyValidityForConsumptionEnd = p0 == null ? null : (java.util.Date) p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setKeyValidityForOriginationEnd(java.util.Date p0) {
            mKeyValidityForOriginationEnd = p0 == null ? null : (java.util.Date) p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setKeyValidityStart(java.util.Date p0) {
            mKeyValidityStart = p0 == null ? null : (java.util.Date) p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setMaxUsageCount(int p0) {
            if (p0 != KeyProperties.UNRESTRICTED_USAGE_COUNT && p0 <= 0) {
                throw new IllegalArgumentException("maxUsageCount is not valid");
            }
            mMaxUsageCount = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setMgf1Digests(java.lang.String... p0) {
            mMgf1Digests = java.util.Set.of(p0);
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setRandomizedEncryptionRequired(boolean p0) {
            mRandomizedEncryptionRequired = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setSignaturePaddings(java.lang.String... p0) {
            mSignaturePaddings = p0 == null ? null : p0.clone();
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUnlockedDeviceRequired(boolean p0) {
            mUnlockedDeviceRequired = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUserAuthenticationParameters(int p0, int p1) {
            if (p0 < 0) throw new IllegalArgumentException("timeout must be 0 or larger");
            mUserAuthenticationValidityDurationSeconds = p0;
            mUserAuthenticationType = p1;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUserAuthenticationRequired(boolean p0) {
            mUserAuthenticationRequired = p0;
            return this;
        }
        /** -1: every use needs authentication (biometric); otherwise a timeout in seconds. */
        @Deprecated public android.security.keystore.KeyGenParameterSpec.Builder setUserAuthenticationValidityDurationSeconds(int p0) {
            if (p0 < -1) throw new IllegalArgumentException("seconds must be -1 or larger");
            return p0 == -1
                    ? setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    : setUserAuthenticationParameters(p0, KeyProperties.AUTH_DEVICE_CREDENTIAL
                            | KeyProperties.AUTH_BIOMETRIC_STRONG);
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUserAuthenticationValidWhileOnBody(boolean p0) {
            mUserAuthenticationValidWhileOnBody = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUserConfirmationRequired(boolean p0) {
            mUserConfirmationRequired = p0;
            return this;
        }
        public android.security.keystore.KeyGenParameterSpec.Builder setUserPresenceRequired(boolean p0) {
            mUserPresenceRequired = p0;
            return this;
        }
    }
}
