package android.credentials;

import android.os.Parcelable;

import droiduin.credentials.ClientRequest;

/**
 * The providers' answer to {@link CredentialManager#prepareGetCredential}: the request waits,
 * its providers bound and their entries kept, until the app passes the handle to {@link
 * CredentialManager#getCredential(android.content.Context, PendingGetCredentialHandle,
 * android.os.CancellationSignal, java.util.concurrent.Executor, android.os.OutcomeReceiver)},
 * which shows Droiduin's selector. Querying what was found needs
 * {@code CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS}, a normal permission an app holds by
 * declaring it: the queries answer for such an app and throw {@link SecurityException} for
 * any other, as AOSP's {@code PrepareGetCredentialResponseInternal}. No provider offers a
 * remote entry here.
 */
public final class PrepareGetCredentialResponse {
    /** A pending get-credential operation. */
    public static final class PendingGetCredentialHandle {
        ClientRequest request;
        private ClientRequest.Listener mListener;
        private boolean mPrepared;
        /** A result that came before {@link #show}: response, type, message. */
        private Object[] mEarly;

        PendingGetCredentialHandle() {
        }

        /** The handle of a request with nothing to offer. */
        PendingGetCredentialHandle empty() {
            request = null;
            mPrepared = true;
            return this;
        }

        void show(android.os.CancellationSignal signal, ClientRequest.Listener listener) {
            mListener = listener;
            if (mEarly != null) {
                deliver((Parcelable) mEarly[0], (String) mEarly[1], (String) mEarly[2]);
            } else if (request == null) {
                listener.onError(GetCredentialException.TYPE_NO_CREDENTIAL,
                        "No credentials available on this device.");
            } else {
                if (signal != null) {
                    signal.setOnCancelListener(request::cancel);
                }
                request.show();
            }
        }

        /** The request's end: false before the prepare was answered (the prepare's own). */
        boolean result(Parcelable response, String type, String message) {
            if (mListener != null) {
                deliver(response, type, message);
                return true;
            }
            if (mPrepared) {
                mEarly = new Object[] {response, type, message};
                return true;
            }
            return false;
        }

        private void deliver(Parcelable response, String type, String message) {
            if (type != null) {
                mListener.onError(type, message);
            } else {
                mListener.onResult(response);
            }
        }
    }

    private final PendingGetCredentialHandle mHandle;
    private final boolean mHasQueryApiPermission;
    /** The credential types the providers offer entries of; null when none. */
    private final java.util.Set<String> mCredentialResultTypes;
    private final boolean mHasAuthenticationResults;

    PrepareGetCredentialResponse(PendingGetCredentialHandle handle, boolean hasQueryApiPermission,
            java.util.Set<String> credentialResultTypes, boolean hasAuthenticationResults) {
        mHandle = handle;
        mHasQueryApiPermission = hasQueryApiPermission;
        mCredentialResultTypes = credentialResultTypes;
        mHasAuthenticationResults = hasAuthenticationResults;
        handle.mPrepared = true;
    }

    public PendingGetCredentialHandle getPendingGetCredentialHandle() {
        return mHandle;
    }

    public boolean hasAuthenticationResults() {
        if (!mHasQueryApiPermission) {
            throw new SecurityException(
                    "caller doesn't have the permission to query authentication results");
        }
        return mHasAuthenticationResults;
    }

    public boolean hasCredentialResults(String p0) {
        if (!mHasQueryApiPermission) {
            throw new SecurityException(
                    "caller doesn't have the permission to query credential results");
        }
        return mCredentialResultTypes != null && mCredentialResultTypes.contains(p0);
    }

    public boolean hasRemoteResults() {
        if (!mHasQueryApiPermission) {
            throw new SecurityException(
                    "caller doesn't have the permission to query remote results");
        }
        return false;
    }
}
