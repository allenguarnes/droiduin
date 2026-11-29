package android.service.credentials;

/**
 * A credential provider (a password manager's passwords and passkeys). Bound by Droiduin (as
 * by system_server on Android) only while the user has it enabled, for the apps that ask
 * Credential Manager: its binder is Droiduin's provider host
 * ({@code droiduin.credentials.ProviderHost}), which runs the requests in this process and
 * calls {@link #onBeginGetCredential}, {@link #onBeginCreateCredential} and
 * {@link #onClearCredentialState} on the main thread, as AOSP's
 * {@code ICredentialProviderService} does.
 */
public abstract class CredentialProviderService extends android.app.Service {
    public static final String EXTRA_BEGIN_GET_CREDENTIAL_REQUEST = "android.service.credentials.extra.BEGIN_GET_CREDENTIAL_REQUEST";
    public static final String EXTRA_BEGIN_GET_CREDENTIAL_RESPONSE = "android.service.credentials.extra.BEGIN_GET_CREDENTIAL_RESPONSE";
    public static final String EXTRA_CREATE_CREDENTIAL_EXCEPTION = "android.service.credentials.extra.CREATE_CREDENTIAL_EXCEPTION";
    public static final String EXTRA_CREATE_CREDENTIAL_REQUEST = "android.service.credentials.extra.CREATE_CREDENTIAL_REQUEST";
    public static final String EXTRA_CREATE_CREDENTIAL_RESPONSE = "android.service.credentials.extra.CREATE_CREDENTIAL_RESPONSE";
    public static final String EXTRA_GET_CREDENTIAL_EXCEPTION = "android.service.credentials.extra.GET_CREDENTIAL_EXCEPTION";
    public static final String EXTRA_GET_CREDENTIAL_REQUEST = "android.service.credentials.extra.GET_CREDENTIAL_REQUEST";
    public static final String EXTRA_GET_CREDENTIAL_RESPONSE = "android.service.credentials.extra.GET_CREDENTIAL_RESPONSE";
    public static final String SERVICE_INTERFACE = "android.service.credentials.CredentialProviderService";
    public static final String SERVICE_META_DATA = "android.credentials.provider";

    private droiduin.credentials.ProviderHost mHost;

    public CredentialProviderService() {
    }
    public abstract void onBeginCreateCredential(android.service.credentials.BeginCreateCredentialRequest p0, android.os.CancellationSignal p1, android.os.OutcomeReceiver<android.service.credentials.BeginCreateCredentialResponse, android.credentials.CreateCredentialException> p2);
    public abstract void onBeginGetCredential(android.service.credentials.BeginGetCredentialRequest p0, android.os.CancellationSignal p1, android.os.OutcomeReceiver<android.service.credentials.BeginGetCredentialResponse, android.credentials.GetCredentialException> p2);
    public final android.os.IBinder onBind(android.content.Intent p0) {
        if (!SERVICE_INTERFACE.equals(p0.getAction())) {
            android.util.Log.w("CredProviderService", "Failed to bind with intent: " + p0);
            return null;
        }
        if (mHost == null) {
            mHost = new droiduin.credentials.ProviderHost(this);
        }
        return mHost;
    }
    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (mHost != null) {
            mHost.unbound();
        }
        return false;
    }
    public abstract void onClearCredentialState(android.service.credentials.ClearCredentialStateRequest p0, android.os.CancellationSignal p1, android.os.OutcomeReceiver<java.lang.Void, android.credentials.ClearCredentialStateException> p2);
}
