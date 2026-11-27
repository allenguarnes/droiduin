package android.content.pm.verify.domain;

/**
 * Domain verification of the app's web links (App Links). {@code droiduin install} verifies
 * the hosts of the app's {@code android:autoVerify} filters against their sites' Digital
 * Asset Links files, and retries later what got no answer (crates/droiduin/src/app_links.rs);
 * the user's "Open by default" choices come from the permissions file. Each web host the app
 * declares is reported {@link DomainVerificationUserState#DOMAIN_STATE_VERIFIED},
 * {@link DomainVerificationUserState#DOMAIN_STATE_SELECTED} or
 * {@link DomainVerificationUserState#DOMAIN_STATE_NONE}. Only the app's own state is
 * visible, as for an app without {@code DOMAIN_VERIFICATION_AGENT}.
 */
public final class DomainVerificationManager {
    private final String mPackageName;
    private final java.util.function.Supplier<java.util.Set<String>> mHosts;
    private final java.util.function.BiFunction<String, String[], int[]> mStates;

    DomainVerificationManager(String packageName,
            java.util.function.Supplier<java.util.Set<String>> hosts,
            java.util.function.BiFunction<String, String[], int[]> states) {
        mPackageName = packageName;
        mHosts = hosts;
        mStates = states;
    }

    /**
     * The service of app {@code packageName}, whose declared web hosts {@code hosts} gives,
     * and {@code states} their states (link handling allowed 1 or 0, then each host's state;
     * null when unknown).
     */
    @droiduin.Internal
    public static DomainVerificationManager create(String packageName,
            java.util.function.Supplier<java.util.Set<String>> hosts,
            java.util.function.BiFunction<String, String[], int[]> states) {
        return new DomainVerificationManager(packageName, hosts, states);
    }

    public android.content.pm.verify.domain.DomainVerificationUserState getDomainVerificationUserState(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        if (!mPackageName.equals(p0)) {
            throw new android.content.pm.PackageManager.NameNotFoundException(p0);
        }
        String[] hosts = mHosts.get().toArray(new String[0]);
        int[] found = mStates.apply(p0, hosts);
        boolean known = found != null && found.length == hosts.length + 1;
        java.util.LinkedHashMap<String, Integer> states = new java.util.LinkedHashMap<>();
        for (int i = 0; i < hosts.length; i++) {
            states.put(hosts[i],
                    known ? found[i + 1] : DomainVerificationUserState.DOMAIN_STATE_NONE);
        }
        return new DomainVerificationUserState(p0, states, !known || found[0] != 0);
    }
}
