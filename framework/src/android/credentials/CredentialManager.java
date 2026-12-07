package android.credentials;

import static java.util.Objects.requireNonNull;

import android.content.ComponentName;
import android.content.Context;
import android.os.CancellationSignal;
import android.os.OutcomeReceiver;
import android.os.Parcelable;
import android.util.Log;

import droiduin.credentials.ClientRequest;
import droiduin.credentials.CredentialProviders;

import java.util.concurrent.Executor;

/**
 * Credential Manager (Android 14+): passwords and passkeys from the credential providers the
 * user enabled in the Hub's "Passwords & passkeys" page ({@link CredentialProviders}). Each
 * request goes to every enabled provider ({@code droiduin.credentials.ClientRequest});
 * Droiduin's selector, a window outside the app, shows their entries, and the app gets the
 * response of the provider whose entry the user picked, or AOSP's errors: no provider or no
 * entry ({@code TYPE_NO_CREDENTIAL}, {@code TYPE_NO_CREATE_OPTIONS}), the user cancelling
 * ({@code TYPE_USER_CANCELED}), the provider's own. A cancelled request ends without an
 * answer.
 *
 * <p>An app that declares {@code CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS} (a normal
 * permission) may ask a prepared response what the providers found; for any other app those
 * queries throw {@link SecurityException}. A request with an origin
 * ({@code CREDENTIAL_MANAGER_SET_ORIGIN}, privileged browsers) is refused with one. Credential
 * descriptions (registry-based providers) are off, as AOSP's default device config has them.
 */
public final class CredentialManager {
    private static final String TAG = "CredentialManager";

    private final Context mContext;

    /** @hide */
    @droiduin.Internal
    public CredentialManager(Context context) {
        mContext = context;
    }

    public void clearCredentialState(ClearCredentialStateRequest p0, CancellationSignal p1, Executor p2, OutcomeReceiver<Void, ClearCredentialStateException> p3) {
        requireNonNull(p0, "request must not be null");
        requireNonNull(p2, "executor must not be null");
        requireNonNull(p3, "callback must not be null");
        if (p1 != null && p1.isCanceled()) {
            Log.w(TAG, "clearCredentialState already canceled");
            return;
        }
        start(ClientRequest.CLEAR, 0, false, d -> p0.writeToParcel(d, 0), p1,
                new ClientRequest.Listener() {
                    @Override
                    public void onResult(Parcelable response) {
                        p2.execute(() -> p3.onResult(null));
                    }

                    @Override
                    public void onError(String type, String message) {
                        p2.execute(() -> p3.onError(new ClearCredentialStateException(type, message)));
                    }
                });
    }

    public void createCredential(Context p0, CreateCredentialRequest p1, CancellationSignal p2, Executor p3, OutcomeReceiver<CreateCredentialResponse, CreateCredentialException> p4) {
        requireNonNull(p1, "request must not be null");
        requireNonNull(p0, "context must not be null");
        requireNonNull(p3, "executor must not be null");
        requireNonNull(p4, "callback must not be null");
        if (p2 != null && p2.isCanceled()) {
            Log.w(TAG, "createCredential already canceled");
            return;
        }
        checkOrigin(p1.getOrigin());
        start(ClientRequest.CREATE, ClientRequest.createKind(p1.getType()), false,
                d -> p1.writeToParcel(d, 0), p2, new ClientRequest.Listener() {
                    @Override
                    public void onResult(Parcelable response) {
                        p3.execute(() -> p4.onResult((CreateCredentialResponse) response));
                    }

                    @Override
                    public void onError(String type, String message) {
                        p3.execute(() -> p4.onError(new CreateCredentialException(type, message)));
                    }
                });
    }

    public void getCredential(Context p0, GetCredentialRequest p1, CancellationSignal p2, Executor p3, OutcomeReceiver<GetCredentialResponse, GetCredentialException> p4) {
        requireNonNull(p1, "request must not be null");
        requireNonNull(p0, "context must not be null");
        requireNonNull(p3, "executor must not be null");
        requireNonNull(p4, "callback must not be null");
        if (p2 != null && p2.isCanceled()) {
            Log.w(TAG, "getCredential already canceled");
            return;
        }
        checkOrigin(p1.getOrigin());
        start(ClientRequest.GET, 0, false, d -> p1.writeToParcel(d, 0), p2, getListener(p3, p4));
    }

    public void getCredential(Context p0, PrepareGetCredentialResponse.PendingGetCredentialHandle p1, CancellationSignal p2, Executor p3, OutcomeReceiver<GetCredentialResponse, GetCredentialException> p4) {
        requireNonNull(p1, "pendingGetCredentialHandle must not be null");
        requireNonNull(p0, "context must not be null");
        requireNonNull(p3, "executor must not be null");
        requireNonNull(p4, "callback must not be null");
        if (p2 != null && p2.isCanceled()) {
            Log.w(TAG, "getCredential already canceled");
            return;
        }
        p1.show(p2, getListener(p3, p4));
    }

    /** Whether {@code p0}, one of the caller's own services, is an enabled provider. */
    public boolean isEnabledCredentialProviderService(ComponentName p0) {
        requireNonNull(p0, "componentName must not be null");
        return p0.getPackageName().equals(mContext.getPackageName())
                && CredentialProviders.enabled().contains(p0);
    }

    public void prepareGetCredential(GetCredentialRequest p0, CancellationSignal p1, Executor p2, OutcomeReceiver<PrepareGetCredentialResponse, GetCredentialException> p3) {
        requireNonNull(p0, "request must not be null");
        requireNonNull(p2, "executor must not be null");
        requireNonNull(p3, "callback must not be null");
        if (p1 != null && p1.isCanceled()) {
            Log.w(TAG, "prepareGetCredential already canceled");
            return;
        }
        checkOrigin(p0.getOrigin());
        PrepareGetCredentialResponse.PendingGetCredentialHandle handle =
                new PrepareGetCredentialResponse.PendingGetCredentialHandle();
        // A normal permission: an app that declares it holds it (AOSP PermissionUtils).
        final boolean mayQuery = mContext.checkSelfPermission(
                android.Manifest.permission.CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        ClientRequest r = start(ClientRequest.GET, 0, true, d -> p0.writeToParcel(d, 0), p1,
                new ClientRequest.Listener() {
                    @Override
                    public void onPrepared(java.util.Set<String> credentialTypes,
                            boolean hasAuthentication) {
                        p2.execute(() -> p3.onResult(new PrepareGetCredentialResponse(handle,
                                mayQuery, credentialTypes, hasAuthentication)));
                    }

                    @Override
                    public void onResult(Parcelable response) {
                        handle.result(response, null, null);
                    }

                    @Override
                    public void onError(String type, String message) {
                        if (!handle.result(null, type, message)) {
                            // Before any handle was handed out: the prepare itself fails, or
                            // (nothing to offer) answers with an empty response.
                            if (GetCredentialException.TYPE_NO_CREDENTIAL.equals(type)) {
                                p2.execute(() -> p3.onResult(new PrepareGetCredentialResponse(
                                        handle.empty(), mayQuery, null, false)));
                            } else {
                                p2.execute(() -> p3.onError(new GetCredentialException(type, message)));
                            }
                        }
                    }
                });
        handle.request = r;
    }

    /** Off, as AOSP's default device config ({@code enable_credential_description_api}). */
    public void registerCredentialDescription(RegisterCredentialDescriptionRequest p0) {
        requireNonNull(p0, "request must not be null");
        throw new UnsupportedOperationException("This API is not currently supported.");
    }

    /** Off, as {@link #registerCredentialDescription}. */
    public void unregisterCredentialDescription(UnregisterCredentialDescriptionRequest p0) {
        requireNonNull(p0, "request must not be null");
        throw new UnsupportedOperationException("This API is not currently supported.");
    }

    private ClientRequest start(int kind, int selectKind, boolean prepare,
            java.util.function.Consumer<android.os.Parcel> request, CancellationSignal signal,
            ClientRequest.Listener listener) {
        ClientRequest r = ClientRequest.start(mContext, kind, selectKind, prepare, request,
                listener);
        if (signal != null) {
            signal.setOnCancelListener(r::cancel);
        }
        return r;
    }

    private static ClientRequest.Listener getListener(Executor executor,
            OutcomeReceiver<GetCredentialResponse, GetCredentialException> callback) {
        return new ClientRequest.Listener() {
            @Override
            public void onResult(Parcelable response) {
                executor.execute(() -> callback.onResult((GetCredentialResponse) response));
            }

            @Override
            public void onError(String type, String message) {
                executor.execute(() -> callback.onError(new GetCredentialException(type, message)));
            }
        };
    }

    /** An origin needs {@code CREDENTIAL_MANAGER_SET_ORIGIN}, which no app holds here. */
    private static void checkOrigin(String origin) {
        if (origin != null) {
            throw new SecurityException(
                    "Caller is missing permission: CREDENTIAL_MANAGER_SET_ORIGIN");
        }
    }
}
