package droiduin.runtime;

import java.security.Provider;
import java.security.Security;

/**
 * The stand-in for {@code Security.insertProviderAt}, which the translator redirects app calls
 * to. Google Play services' provider installer puts its Conscrypt first. The JDK's TLS reads
 * the providers once, when its named groups initialize: it asks the most preferred provider
 * for each curve's {@code AlgorithmParameters}, and Conscrypt throws an unchecked
 * {@code InvalidParameterException} for the binary ({@code sect*}) curves, which the JDK
 * expects as a checked exception. The initializer then fails and every later JDK TLS
 * connection of the process with it. So the groups are initialized before the insert, from
 * the providers the JDK ships (as they are when nothing was inserted yet).
 */
public final class SecurityProviders {
    private SecurityProviders() {}

    /** The JDK class whose initializer reads every named group's parameters. */
    private static final String TLS_GROUPS = "sun.security.ssl.NamedGroup$SupportedGroups";

    public static int insertProviderAt(Provider provider, int position) {
        try {
            Class.forName(TLS_GROUPS, true, null);
        } catch (ReflectiveOperationException | LinkageError e) {
            // A JDK without the class reads the providers some other way; insert as asked.
        }
        return Security.insertProviderAt(provider, position);
    }
}
