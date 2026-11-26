package android.security.identity;

/**
 * Identity credentials, as on an Android device without a credstore service (no identity
 * credential HAL): both stores are null.
 */

public abstract class IdentityCredentialStore {
    public static final int CIPHERSUITE_ECDHE_HKDF_ECDSA_WITH_AES_256_GCM_SHA256 = 1;
    IdentityCredentialStore() {
    }
    public abstract android.security.identity.WritableIdentityCredential createCredential(String p0, String p1) throws android.security.identity.AlreadyPersonalizedException, android.security.identity.DocTypeNotSupportedException;
    public android.security.identity.PresentationSession createPresentationSession(int p0) throws android.security.identity.CipherSuiteNotSupportedException {
        throw new droiduin.NotImplemented("android.security.identity.IdentityCredentialStore#createPresentationSession(int)");
    }
    @Deprecated public abstract byte[] deleteCredentialByName(String p0);
    public abstract android.security.identity.IdentityCredential getCredentialByName(String p0, int p1) throws android.security.identity.CipherSuiteNotSupportedException;
    public static android.security.identity.IdentityCredentialStore getDirectAccessInstance(android.content.Context p0) {
        return null;
    }
    public static android.security.identity.IdentityCredentialStore getInstance(android.content.Context p0) {
        return null;
    }
    public abstract String[] getSupportedDocTypes();
}
