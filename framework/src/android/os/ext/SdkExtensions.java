package android.os.ext;

/**
 * SDK extension levels. Droiduin ships none of the mainline modules that extensions version,
 * so every known extension (R and later, and AD_SERVICES) reports level 0, which apps read as
 * "no extension APIs".
 */
public class SdkExtensions {
    public static final int AD_SERVICES = 1000000;
    SdkExtensions() {
    }
    public static java.util.Map<java.lang.Integer, java.lang.Integer> getAllExtensionVersions() {
        java.util.Map<Integer, Integer> all = new java.util.HashMap<>();
        for (int sdk = android.os.Build.VERSION_CODES.R; sdk <= android.os.Build.VERSION.SDK_INT;
                sdk++) {
            all.put(sdk, 0);
        }
        all.put(AD_SERVICES, 0);
        return java.util.Collections.unmodifiableMap(all);
    }
    public static int getExtensionVersion(int p0) {
        if (p0 < android.os.Build.VERSION_CODES.R) {
            throw new IllegalArgumentException("not a valid extension: " + p0);
        }
        return 0;
    }
}
