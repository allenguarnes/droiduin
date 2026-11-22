package android.security;

/**
 * The app's network security policy. Network security configuration files are not read:
 * cleartext traffic is permitted everywhere and certificate transparency never required.
 */
public class NetworkSecurityPolicy {
    private static final NetworkSecurityPolicy INSTANCE = new NetworkSecurityPolicy();

    NetworkSecurityPolicy() {
    }
    public static android.security.NetworkSecurityPolicy getInstance() {
        return INSTANCE;
    }
    public boolean isCertificateTransparencyVerificationRequired(String p0) {
        return false;
    }
    public boolean isCleartextTrafficPermitted() {
        return true;
    }
    public boolean isCleartextTrafficPermitted(String p0) {
        return true;
    }
}
