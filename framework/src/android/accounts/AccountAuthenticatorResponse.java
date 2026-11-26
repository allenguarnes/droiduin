package android.accounts;

/**
 * Where an authenticator answers a request: a binder of the requester (the session host in
 * the authenticator's own process, which forwards to the calling app's AccountManager),
 * called one way with the result, an error, or "continued". Parcelable, so the
 * authenticator's activity gets it in its intent ({@link AccountManager#KEY_ACCOUNT_AUTHENTICATOR_RESPONSE}).
 */
public class AccountAuthenticatorResponse implements android.os.Parcelable {
    private static final String TAG = "AccountAuthenticator";
    /** The binder's calls: a result Bundle; an error code and message; nothing. */
    @droiduin.Internal public static final int ON_RESULT = 1;
    @droiduin.Internal public static final int ON_ERROR = 2;
    @droiduin.Internal public static final int ON_CONTINUED = 3;

    public static final android.os.Parcelable.Creator<android.accounts.AccountAuthenticatorResponse> CREATOR =
            new android.os.Parcelable.Creator<AccountAuthenticatorResponse>() {
                @Override
                public AccountAuthenticatorResponse createFromParcel(android.os.Parcel in) {
                    return new AccountAuthenticatorResponse(in);
                }

                @Override
                public AccountAuthenticatorResponse[] newArray(int size) {
                    return new AccountAuthenticatorResponse[size];
                }
            };

    private final android.os.IBinder mTarget;

    /** A response answering {@code target}. */
    @droiduin.Internal
    public AccountAuthenticatorResponse(android.os.IBinder target) {
        mTarget = target;
    }

    public AccountAuthenticatorResponse(android.os.Parcel p0) {
        mTarget = p0.readStrongBinder();
    }

    public int describeContents() {
        return 0;
    }

    public void onError(int p0, String p1) {
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeInt(p0);
        p.writeString(p1);
        send(ON_ERROR, p);
    }

    public void onRequestContinued() {
        send(ON_CONTINUED, android.os.Parcel.obtain());
    }

    public void onResult(android.os.Bundle p0) {
        android.os.Parcel p = android.os.Parcel.obtain();
        p.writeBundle(p0);
        send(ON_RESULT, p);
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeStrongBinder(mTarget);
    }

    private void send(int code, android.os.Parcel p) {
        try {
            if (mTarget != null) {
                mTarget.transact(code, p, null, android.os.IBinder.FLAG_ONEWAY);
            }
        } catch (android.os.RemoteException | RuntimeException e) {
            android.util.Log.w(TAG, "Response not delivered: " + e);
        } finally {
            p.recycle();
        }
    }
}
