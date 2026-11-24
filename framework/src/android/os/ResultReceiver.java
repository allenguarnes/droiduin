package android.os;

/**
 * A callback for results, delivered on the creator's {@link Handler} (or the sending thread
 * without one). A copy read from a {@link Parcel} forwards {@link #send} to the original, as
 * AOSP's binder does; parcels here never leave the process, so the original is reached
 * through the parcel's object table instead of an {@code IResultReceiver}.
 */
public class ResultReceiver implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.ResultReceiver> CREATOR =
            new Parcelable.Creator<ResultReceiver>() {
                public ResultReceiver createFromParcel(Parcel in) {
                    return new ResultReceiver(in);
                }
                public ResultReceiver[] newArray(int size) {
                    return new ResultReceiver[size];
                }
            };

    private final Handler mHandler;
    /** The receiver a parceled copy forwards to; null for the original. */
    private final ResultReceiver mTarget;
    private Token mToken;

    public ResultReceiver(android.os.Handler p0) {
        mHandler = p0;
        mTarget = null;
    }

    private ResultReceiver(Parcel in) {
        mHandler = null;
        IBinder b = in.readStrongBinder();
        mTarget = b instanceof Token ? ((Token) b).mOwner : null;
    }

    public void send(int p0, android.os.Bundle p1) {
        if (mTarget != null) {
            mTarget.send(p0, p1);
        } else if (mHandler != null) {
            mHandler.post(() -> onReceiveResult(p0, p1));
        } else {
            onReceiveResult(p0, p1);
        }
    }

    protected void onReceiveResult(int p0, android.os.Bundle p1) {
    }

    public int describeContents() {
        return 0;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        if (mTarget != null) {
            mTarget.writeToParcel(p0, p1);
            return;
        }
        synchronized (this) {
            if (mToken == null) {
                mToken = new Token(this);
            }
        }
        p0.writeStrongBinder(mToken);
    }

    /** The binder a parcel carries for the original receiver. */
    private static final class Token extends Binder {
        final ResultReceiver mOwner;

        Token(ResultReceiver owner) {
            mOwner = owner;
        }
    }
}
