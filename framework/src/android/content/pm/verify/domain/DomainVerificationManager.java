package android.content.pm.verify.domain;

/**
 * Domain verification of the app's web links. Nothing verifies domains here (no verifier
 * agent, no network check) and links open in the desktop's handler, so every web host the
 * app declares is in {@link DomainVerificationUserState#DOMAIN_STATE_NONE}. Only the app's
 * own state is visible, as for an app without {@code DOMAIN_VERIFICATION_AGENT}.
 */
public final class DomainVerificationManager {
    private final String mPackageName;
    private final java.util.function.Supplier<java.util.Set<String>> mHosts;

    DomainVerificationManager(String packageName,
            java.util.function.Supplier<java.util.Set<String>> hosts) {
        mPackageName = packageName;
        mHosts = hosts;
    }

    /** The service of app {@code packageName}, whose declared web hosts {@code hosts} gives. */
    @droiduin.Internal
    public static DomainVerificationManager create(String packageName,
            java.util.function.Supplier<java.util.Set<String>> hosts) {
        return new DomainVerificationManager(packageName, hosts);
    }

    public android.content.pm.verify.domain.DomainVerificationUserState getDomainVerificationUserState(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        if (!mPackageName.equals(p0)) {
            throw new android.content.pm.PackageManager.NameNotFoundException(p0);
        }
        java.util.LinkedHashMap<String, Integer> states = new java.util.LinkedHashMap<>();
        for (String host : mHosts.get()) {
            states.put(host, DomainVerificationUserState.DOMAIN_STATE_NONE);
        }
        return new DomainVerificationUserState(p0, states);
    }
}
