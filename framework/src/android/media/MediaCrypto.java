package android.media;

/** No DRM schemes (see MediaDrm): construction fails, so instance members are unreachable. */
public final class MediaCrypto {
    public MediaCrypto(java.util.UUID p0, byte[] p1) throws android.media.MediaCryptoException {
        throw new MediaCryptoException("Failed to instantiate crypto object.");
    }
    protected void finalize() {
    }
    public static boolean isCryptoSchemeSupported(java.util.UUID p0) {
        return false;
    }
    public void release() {
    }
    public boolean requiresSecureDecoderComponent(String p0) {
        throw new IllegalStateException("no DRM schemes: no MediaCrypto instance exists");
    }
    public void setMediaDrmSession(byte[] p0) throws android.media.MediaCryptoException {
        throw new IllegalStateException("no DRM schemes: no MediaCrypto instance exists");
    }
}
