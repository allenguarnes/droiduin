package droiduin.credentials;

/**
 * The calls between an app's {@link ClientRequest} and a credential provider's
 * {@link ProviderHost}: AOSP's {@code ICredentialManager} (app to system_server) and
 * {@code ICredentialProviderService} (system_server to provider) folded into one, here between
 * the app and each enabled or system provider's process through droiduin-system, which stamps every call
 * with the caller's uid. All calls are one-way.
 *
 * <p>App to host: {@link #BEGIN_GET} (the request's callback binder, its id, the
 * {@code android.credentials.GetCredentialRequest}), {@link #BEGIN_CREATE} (callback, id, the
 * {@code CreateCredentialRequest}), {@link #CLEAR} (callback, id, the
 * {@code ClearCredentialStateRequest}), {@link #SELECT} (id, the index of the entry the user
 * picked in Droiduin's selector) and {@link #END} (id: the request is over, its entries go).
 *
 * <p>Host to app (the callback binder): {@link #ENTRIES} (id, the selector token, the number of
 * entries of each kind, the credential types of its credential entries; again after an
 * unlock),
 * {@link #FAILED} (id, the exception type and message), {@link #RESULT} (id, the final
 * {@code GetCredentialResponse} or {@code CreateCredentialResponse}) and {@link #CLEARED} (id).
 *
 * <p>The entries' text never reaches the app: the host writes it into a file of its own
 * ({@link Selection}) that only Droiduin's selector, outside the app, reads.
 */
final class Wire {
    private Wire() {}

    static final String SERVICE_INTERFACE =
            "android.service.credentials.CredentialProviderService";
    /**
     * AOSP's {@code CredentialProviderService.SYSTEM_SERVICE_INTERFACE} (a system API): a system
     * package's provider, which apps bind without the user enabling it. system_server binds
     * those with {@link #SERVICE_INTERFACE} too; here the action tells droiduin-system to allow
     * the binding only for a system package's provider.
     */
    static final String SYSTEM_SERVICE_INTERFACE =
            "android.service.credentials.system.CredentialProviderService";

    // app -> host
    static final int BEGIN_GET = 1;
    static final int BEGIN_CREATE = 2;
    static final int CLEAR = 3;
    static final int SELECT = 4;
    static final int END = 5;

    // host -> app
    static final int ENTRIES = 1;
    static final int FAILED = 2;
    static final int RESULT = 3;
    static final int CLEARED = 4;
}
