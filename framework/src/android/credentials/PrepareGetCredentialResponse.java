package android.credentials;

import android.os.Parcelable;

import droiduin.credentials.ClientRequest;

/**
 * The providers' answer to {@link CredentialManager#prepareGetCredential}: the request waits,
 * its providers bound and their entries kept, until the app passes the handle to {@link
 * CredentialManager#getCredential(android.content.Context, PendingGetCredentialHandle,
 * android.os.CancellationSignal, java.util.concurrent.Executor, android.os.OutcomeReceiver)},
 * which shows Droiduin's selector. Querying what was found needs
 * {@code CREDENTIAL_MANAGER_QUERY_CANDIDATE_CREDENTIALS}, which no app holds here: the queries
 * throw {@link SecurityException}, as AOSP's for such callers.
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

    PrepareGetCredentialResponse(PendingGetCredentialHandle handle) {
        mHandle = handle;
        handle.mPrepared = true;
    }

    public PendingGetCredentialHandle getPendingGetCredentialHandle() {
        return mHandle;
    }

    public boolean hasAuthenticationResults() {
        throw denied();
    }

    public boolean hasCredentialResults(String p0) {
        throw denied();
    }

    public boolean hasRemoteResults() {
        throw denied();
    }

    private static SecurityException denied() {
        return new SecurityException(
                "caller doesn't have the permission to query credential results");
    }
}
