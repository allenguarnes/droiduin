package android.os;

/**
 * A reference to a {@link Handler} that another component can send messages to. Droiduin: in
 * process only; the binder is a local one carrying the handler.
 */
public final class Messenger implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.Messenger> CREATOR = null;
    public Messenger(android.os.Handler p0) {
        mHandler = java.util.Objects.requireNonNull(p0, "handler");
        mBinder = new HandlerBinder(p0);
    }
    public Messenger(android.os.IBinder p0) {
        if (!(p0 instanceof HandlerBinder binder)) {
            throw new IllegalArgumentException("Not a Messenger binder: " + p0);
        }
        mHandler = binder.mTarget;
        mBinder = binder;
    }
    public int describeContents() {
        return 0;
    }
    public android.os.IBinder getBinder() {
        return mBinder;
    }
    public static android.os.Messenger readMessengerOrNullFromParcel(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.os.Messenger#readMessengerOrNullFromParcel(android.os.Parcel)");
    }
    public void send(android.os.Message p0) throws android.os.RemoteException {
        mHandler.sendMessage(p0);
    }
    public static void writeMessengerOrNullToParcel(android.os.Messenger p0, android.os.Parcel p1) {
        throw new droiduin.NotImplemented("android.os.Messenger#writeMessengerOrNullToParcel(android.os.Messenger,android.os.Parcel)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.os.Messenger#writeToParcel(android.os.Parcel,int)");
    }

    private final Handler mHandler;
    private final HandlerBinder mBinder;

    /** The binder of a Messenger: the target handler. */
    private static final class HandlerBinder extends Binder {
        final Handler mTarget;

        HandlerBinder(Handler target) {
            mTarget = target;
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Messenger m && m.mBinder == mBinder;
    }

    @Override
    public int hashCode() {
        return mBinder.hashCode();
    }
}
